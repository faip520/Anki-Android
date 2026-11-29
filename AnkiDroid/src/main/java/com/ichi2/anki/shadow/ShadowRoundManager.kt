/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import android.content.Context
import anki.decks.FilteredDeckForUpdate
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.libanki.DeckId

/**
 * Coordinates filtered-deck rebuild/empty actions with the local random-round state.
 *
 * Every touched filtered deck is lazily attached to a preset. A rebuild uses
 * the remaining card ids when available, and otherwise falls back to the
 * deck's current settings.
 */
class ShadowRoundManager(
    context: Context,
) {
    private val store = ShadowRoundStore(context)

    data class ShadowDeckPreparation(
        val ready: Boolean,
        val fullRebuild: Boolean,
    )

    data class Snapshot(
        val deckCount: Int,
        val remainingCids: List<Long>,
        val currentSearch: String,
    )

    sealed interface RebuildSource {
        data class CardIds(
            val cids: List<Long>,
        ) : RebuildSource

        data class Search(
            val search: String,
        ) : RebuildSource

        data object CurrentSettings : RebuildSource
    }

    data class RebuildPlan(
        val preset: ShadowPreset,
        val source: RebuildSource,
        val conflicts: List<ShadowConflict>,
    )

    fun presetForDeck(deckId: DeckId): ShadowPreset? = store.findByDeckId(deckId)

    suspend fun ensurePreset(deckId: DeckId): ShadowPreset? {
        val data =
            withCol {
                val deck = decks.getLegacy(deckId)?.takeIf { it.isFiltered } ?: return@withCol null
                val update = sched.getOrCreateFilteredDeck(deckId)
                PresetData(deck.name, update.searchString(), update.config.reschedule)
            } ?: return null
        val existing = store.findByDeckId(deckId)
        if (existing != null) {
            val updated = existing.copy(customDeckName = data.deckName)
            if (updated != existing) store.upsert(updated)
            return updated
        }
        val all = store.load()
        val id = maxOf(TimeManager.time.intTimeMS(), (all.maxOfOrNull { it.id } ?: 0L) + 1)
        val preset =
            ShadowPreset(
                id = id,
                name = data.deckName,
                search = data.search,
                reschedule = data.reschedule,
                deckId = deckId,
                customDeckName = data.deckName,
            )
        store.upsert(preset)
        return preset
    }

    private suspend fun prepareRebuild(deckId: DeckId): RebuildPlan? {
        val preset = ensurePreset(deckId) ?: return null
        val snapshot =
            withCol {
                decks.select(deckId)
                val count = decks.cardCount(deckId)
                val update = sched.getOrCreateFilteredDeck(deckId)
                Snapshot(
                    deckCount = count,
                    remainingCids = if (count > 0) ShadowRoundEngine.remainingCids(this, deckId) else emptyList(),
                    currentSearch = update.searchString().ifBlank { preset.search },
                )
            }
        // Once a checkpoint exists, it is the authoritative remaining set.
        // A non-empty deck without a checkpoint is preserved by the caller
        // instead of being rebuilt from the original search.
        val source =
            when {
                preset.remainingCids.isNotEmpty() ->
                    RebuildSource.CardIds(preset.remainingCids.toList())
                preset.search.isNotBlank() -> RebuildSource.Search(preset.search)
                else -> RebuildSource.CurrentSettings
            }
        val query =
            when (source) {
                is RebuildSource.CardIds -> ShadowRoundEngine.cidSearch(source.cids)
                is RebuildSource.Search -> source.search
                RebuildSource.CurrentSettings -> snapshot.currentSearch
            }
        val conflicts = withCol { ShadowRoundEngine.findConflicts(this, query, deckId) }
        return RebuildPlan(preset, source, conflicts)
    }

    /** Apply a prepared rebuild. When [clearConflicts], owner decks are saved then emptied first. */
    private suspend fun executeRebuild(
        plan: RebuildPlan,
        clearConflicts: Boolean,
    ) {
        if (clearConflicts) {
            saveAndEmptyConflicts(plan.conflicts)
        }
        val deckId = plan.preset.deckId ?: return
        withCol {
            decks.select(deckId)
            when (val source = plan.source) {
                is RebuildSource.CardIds ->
                    ShadowRoundEngine.buildDeck(
                        this,
                        plan.preset,
                        ShadowRoundEngine.cidSearch(source.cids),
                    )
                is RebuildSource.Search ->
                    ShadowRoundEngine.buildDeck(this, plan.preset, source.search)
                RebuildSource.CurrentSettings -> sched.rebuildFilteredDeck(deckId)
            }
        }
        store.setActive(plan.preset.id)
    }

    private suspend fun saveAndEmptyConflicts(conflicts: List<ShadowConflict>) {
        for (conflict in conflicts) {
            val owner = ensurePreset(conflict.deckId) ?: continue
            val remaining = withCol { ShadowRoundEngine.snapshotAndEmpty(this, conflict.deckId) }
            store.upsert(owner.copy(remainingCids = remaining.toSet()))
        }
    }

    suspend fun emptyAndSave(deckId: DeckId): Int {
        val preset = ensurePreset(deckId) ?: return 0
        val remaining =
            withCol {
                decks.select(deckId)
                ShadowRoundEngine.snapshotAndEmpty(this, deckId)
            }
        store.upsert(preset.copy(remainingCids = remaining.toSet()))
        if (store.activePresetId() == preset.id) {
            store.setActive(null)
        }
        return remaining.size
    }

    /** Clear saved progress, but keep the original search definition. */
    fun clearPreset(deckId: DeckId) {
        val preset = store.findByDeckId(deckId) ?: return
        store.upsert(preset.copy(remainingCids = emptySet()))
    }

    fun clearRemaining(deckId: DeckId) {
        val preset = store.findByDeckId(deckId) ?: return
        store.upsert(preset.copy(remainingCids = emptySet()))
    }

    /** Save the search/reschedule from the options screen as the canonical definition. */
    fun updateDefinition(
        deckId: DeckId,
        search: String,
        reschedule: Boolean,
    ) {
        val preset = store.findByDeckId(deckId) ?: return
        if (search.isBlank()) return
        // Never replace a real search with a checkpoint query generated by
        // the resume flow. That would make a clean rebuild impossible.
        if (search.startsWith("cid:") && preset.search.isNotBlank() && !preset.search.startsWith("cid:")) {
            return
        }
        store.upsert(
            preset.copy(
                search = search,
                reschedule = reschedule,
                remainingCids = emptySet(),
            ),
        )
    }

    /** Conflicts which must be reclaimed before this filtered deck is reviewed. */
    suspend fun reviewConflicts(deckId: DeckId): List<ShadowConflict> {
        val preset = ensurePreset(deckId) ?: return emptyList()
        val query =
            if (preset.remainingCids.isNotEmpty()) {
                ShadowRoundEngine.cidSearch(preset.remainingCids.toList())
            } else {
                preset.search
            }
        if (query.isBlank()) return emptyList()
        val actualCount = withCol { ShadowRoundEngine.cardCount(this, deckId) }
        val includeNormal = actualCount == 0 && preset.remainingCids.isNotEmpty()
        return withCol {
            ShadowRoundEngine.findConflicts(this, query, deckId, includeNormalDecks = includeNormal)
        }
    }

    /**
     * Save and empty decks which hold cards for the current filtered round,
     * then rebuild the target with its current cards plus the reclaimed cards.
     */
    suspend fun reclaimForReview(deckId: DeckId): Boolean {
        val preset = ensurePreset(deckId) ?: return false
        val actual = withCol { ShadowRoundEngine.remainingCids(this, deckId) }
        val query =
            when {
                preset.remainingCids.isNotEmpty() ->
                    ShadowRoundEngine.cidSearch(preset.remainingCids.toList())
                preset.search.isNotBlank() -> preset.search
                else -> return false
            }
        val includeNormal = actual.isEmpty() && preset.remainingCids.isNotEmpty()
        val conflicts =
            withCol {
                ShadowRoundEngine.findConflicts(this, query, deckId, includeNormalDecks = includeNormal)
            }
        if (conflicts.isEmpty()) return false
        val conflictCids =
            withCol {
                ShadowRoundEngine.findConflictCids(
                    this,
                    query,
                    deckId,
                    includeNormalDecks = includeNormal,
                )
            }
        saveAndEmptyConflicts(conflicts)
        val desired =
            when {
                actual.isNotEmpty() -> actual + conflictCids
                preset.remainingCids.isNotEmpty() -> preset.remainingCids + conflictCids
                else -> null
            }
        withCol {
            decks.select(deckId)
            if (desired != null) {
                ShadowRoundEngine.buildDeck(this, preset, ShadowRoundEngine.cidSearch(desired))
            } else {
                ShadowRoundEngine.buildDeck(this, preset, preset.search)
            }
        }
        store.upsert(preset.copy(remainingCids = emptySet()))
        store.setActive(preset.id)
        return hasCards(deckId)
    }

    /** A normal filtered answer reached an empty deck: the saved round is complete. */
    suspend fun onFilteredCardAnswered(deckId: DeckId) {
        val preset = store.findByDeckId(deckId) ?: return
        if (preset.remainingCids.isEmpty()) return
        val empty =
            withCol {
                decks.isFiltered(deckId) && ShadowRoundEngine.cardCount(this, deckId) == 0
            }
        if (!empty) return
        store.upsert(preset.copy(remainingCids = emptySet()))
        if (store.activePresetId() == preset.id) store.setActive(null)
    }

    /**
     * Prepare a filtered deck for review without exposing rebuild internals.
     * The caller only sees whether cards are ready and whether this call
     * performed a full rebuild from the original search.
     */
    suspend fun prepareDeckForReview(
        deckId: DeckId,
        forceFullRebuild: Boolean = false,
    ): ShadowDeckPreparation {
        val preset = ensurePreset(deckId) ?: return ShadowDeckPreparation(false, false)
        if (forceFullRebuild) {
            if (preset.search.isBlank()) return ShadowDeckPreparation(false, false)
            val conflicts = withCol { ShadowRoundEngine.findConflicts(this, preset.search, deckId) }
            executeRebuild(
                RebuildPlan(preset, RebuildSource.Search(preset.search), conflicts),
                clearConflicts = true,
            )
            store.upsert(preset.copy(remainingCids = emptySet()))
            return ShadowDeckPreparation(hasCards(deckId), true)
        }
        val count = withCol { ShadowRoundEngine.cardCount(this, deckId) }
        if (count > 0 && preset.remainingCids.isEmpty()) {
            // The deck already contains its current progress, but no checkpoint
            // has been saved yet. Rebuilding from the original search would
            // re-add reviewed cards.
            return ShadowDeckPreparation(true, false)
        }
        val plan = prepareRebuild(deckId) ?: return ShadowDeckPreparation(false, false)
        val fullRebuild = plan.source is RebuildSource.Search
        executeRebuild(plan, clearConflicts = true)
        return ShadowDeckPreparation(hasCards(deckId), fullRebuild)
    }

    /** Boolean readiness check for callers which must not inspect card counts. */
    suspend fun hasCards(deckId: DeckId): Boolean = withCol { ShadowRoundEngine.cardCount(this, deckId) > 0 }

    /** Rebuild for the manual long-press action; returns false when current progress is preserved. */
    suspend fun rebuildForUi(deckId: DeckId): Boolean {
        val preset = ensurePreset(deckId) ?: return false
        val count = withCol { ShadowRoundEngine.cardCount(this, deckId) }
        if (count > 0 && preset.remainingCids.isEmpty()) return false
        val plan = prepareRebuild(deckId) ?: return false
        executeRebuild(plan, clearConflicts = true)
        return true
    }

    /** Complete a newly created filtered deck by reclaiming matching cards held elsewhere. */
    suspend fun completeNewDeck(deckId: DeckId) {
        val preset = ensurePreset(deckId) ?: return
        if (preset.search.isBlank()) return
        val conflicts = withCol { ShadowRoundEngine.findConflicts(this, preset.search, deckId) }
        if (conflicts.isEmpty()) return
        executeRebuild(
            RebuildPlan(preset, RebuildSource.Search(preset.search), conflicts),
            clearConflicts = true,
        )
        store.upsert(preset.copy(remainingCids = emptySet()))
    }

    /** Rebuild from the original preset search, ignoring any CID checkpoint. */
    suspend fun freshRebuild(deckId: DeckId): Boolean = prepareDeckForReview(deckId, forceFullRebuild = true).ready

    private fun FilteredDeckForUpdate.searchString(): String {
        val terms =
            (0 until config.searchTermsCount)
                .map { config.getSearchTerms(it).search.trim() }
                .filter { it.isNotEmpty() }
        return when (terms.size) {
            0 -> ""
            1 -> terms[0]
            else -> terms.joinToString(" or ") { "($it)" }
        }
    }

    private data class PresetData(
        val deckName: String,
        val search: String,
        val reschedule: Boolean,
    )
}
