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

    suspend fun prepareRebuild(deckId: DeckId): RebuildPlan? {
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
    suspend fun executeRebuild(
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

    /**
     * Rebuild for the external intent sequence. A fresh rebuild ignores any
     * saved card checkpoint; a resume rebuild uses it. Conflicting filtered
     * decks have their remaining cards saved before being emptied.
     */
    suspend fun rebuildForSequence(
        deckId: DeckId,
        fresh: Boolean,
    ): Boolean {
        val preset = ensurePreset(deckId) ?: return false
        if (fresh) {
            if (preset.search.isBlank()) return false
            val conflicts = withCol { ShadowRoundEngine.findConflicts(this, preset.search, deckId) }
            executeRebuild(
                RebuildPlan(preset, RebuildSource.Search(preset.search), conflicts),
                clearConflicts = true,
            )
            store.upsert(preset.copy(remainingCids = emptySet()))
        } else {
            val plan = prepareRebuild(deckId) ?: return false
            executeRebuild(plan, clearConflicts = true)
        }
        return withCol { ShadowRoundEngine.cardCount(this, deckId) > 0 }
    }

    /**
     * Rebuild using the same saved progress path as the manual rebuild action,
     * automatically choosing to save and empty conflicting filtered decks.
     */
    suspend fun prepareDeckForReview(deckId: DeckId): ShadowDeckPreparation {
        val preset = ensurePreset(deckId) ?: return ShadowDeckPreparation(false, false)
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
        return ShadowDeckPreparation(
            ready = withCol { ShadowRoundEngine.cardCount(this, deckId) > 0 },
            fullRebuild = fullRebuild,
        )
    }

    suspend fun autoRebuild(deckId: DeckId): Boolean = prepareDeckForReview(deckId).ready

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
    suspend fun freshRebuild(deckId: DeckId): Boolean {
        val preset = ensurePreset(deckId) ?: return false
        if (preset.search.isBlank()) return false
        withCol {
            decks.select(deckId)
            ShadowRoundEngine.buildDeck(this, preset.copy(remainingCids = emptySet()), preset.search)
        }
        store.upsert(preset.copy(remainingCids = emptySet()))
        store.setActive(preset.id)
        return true
    }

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
