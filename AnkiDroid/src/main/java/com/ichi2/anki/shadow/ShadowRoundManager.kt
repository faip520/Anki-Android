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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    suspend fun reviewConflicts(deckId: DeckId): List<ShadowConflict> =
        progressMutex.withLock {
            ShadowLog.i(ShadowLog.TAG, "reviewConflicts deck=$deckId")
            val preset = ensurePreset(deckId) ?: return@withLock emptyList()
            if (preset.remainingCids.isEmpty()) {
                val current = withCol { ShadowRoundEngine.remainingCids(this, deckId) }
                if (current.isNotEmpty()) {
                    store.upsert(preset.copy(remainingCids = current.toSet()))
                }
                return@withLock emptyList()
            }
            val query = ShadowRoundEngine.cidSearch(preset.remainingCids.toList())
            val conflicts =
                withCol {
                    ShadowRoundEngine.findConflicts(
                        this,
                        query,
                        deckId,
                        includeNormalDecks = true,
                    )
                }
            ShadowLog.i(ShadowLog.TAG, "reviewConflicts deck=$deckId count=${conflicts.size}")
            conflicts
        }

    /** A filtered answer happened; update the pending set off the main thread. */
    fun onFilteredCardAnswered(
        deckId: DeckId,
        cardId: Long,
    ) {
        progressScope.launch {
            progressMutex.withLock {
                val preset = store.findByDeckId(deckId) ?: return@withLock
                if (preset.remainingCids.isEmpty()) return@withLock
                val remaining = ShadowRemainingProgress(preset.remainingCids).withoutAnswered(cardId).cids
                if (remaining != preset.remainingCids) {
                    store.upsert(preset.copy(remainingCids = remaining))
                    ShadowLog.d(ShadowLog.TAG, "answered deck=$deckId card=$cardId remaining=${remaining.size}")
                }
            }
        }
    }

    /**
     * Prepare a filtered deck for review without exposing rebuild internals.
     * The caller only sees whether cards are ready and whether this call
     * performed a full rebuild from the original search.
     */
    suspend fun prepareDeckForReview(
        deckId: DeckId,
        forceFullRebuild: Boolean = false,
    ): ShadowDeckPreparation =
        progressMutex.withLock {
            ShadowLog.i(ShadowLog.TAG, "prepareDeckForReview deck=$deckId forceFull=$forceFullRebuild")
            val preset = ensurePreset(deckId) ?: return@withLock ShadowDeckPreparation(false, false)
            if (forceFullRebuild) {
                val built = rebuildFromSearch(preset, deckId)
                return@withLock ShadowDeckPreparation(built.isNotEmpty(), true)
            }

            val actual = withCol { ShadowRoundEngine.remainingCids(this, deckId) }
            if (preset.remainingCids.isEmpty()) {
                if (actual.isNotEmpty()) {
                    store.upsert(preset.copy(remainingCids = actual.toSet()))
                    ShadowLog.i(ShadowLog.TAG, "prepareDeckForReview initialized=${actual.size}")
                    return@withLock ShadowDeckPreparation(true, false)
                }
                val built = rebuildFromSearch(preset, deckId)
                return@withLock ShadowDeckPreparation(built.isNotEmpty(), true)
            }

            val toBuild = ShadowRemainingProgress(preset.remainingCids).mergedWith(actual).cids
            val query = ShadowRoundEngine.cidSearch(toBuild.toList())
            val conflicts = withCol { ShadowRoundEngine.findConflicts(this, query, deckId) }
            executeRebuild(
                RebuildPlan(preset, RebuildSource.CardIds(toBuild.toList()), conflicts),
                clearConflicts = true,
            )
            val built = withCol { ShadowRoundEngine.remainingCids(this, deckId) }
            store.upsert(preset.copy(remainingCids = built.toSet()))
            ShadowLog.i(
                ShadowLog.TAG,
                "prepareDeckForReview toBuild=${toBuild.size} built=${built.size} conflicts=${conflicts.size}",
            )
            if (built.isEmpty() && preset.search.isNotBlank()) {
                // Saved remaining ids can go stale (deleted, moved, or no longer
                // matched by any filtered deck). At entry time, rebuild from
                // the original search instead of declaring this deck empty.
                ShadowLog.i(ShadowLog.TAG, "prepareDeckForReview stale toBuild -> search fallback")
                val fallbackBuilt = rebuildFromSearch(preset, deckId)
                return@withLock ShadowDeckPreparation(fallbackBuilt.isNotEmpty(), true)
            }
            ShadowDeckPreparation(built.isNotEmpty(), false)
        }

    /**
     * Rebuild a filtered deck from its canonical search and persist the result.
     * Caller holds [progressMutex].
     */
    private suspend fun rebuildFromSearch(
        preset: ShadowPreset,
        deckId: DeckId,
    ): List<Long> {
        if (preset.search.isBlank()) return emptyList()
        val conflicts = withCol { ShadowRoundEngine.findConflicts(this, preset.search, deckId) }
        executeRebuild(
            RebuildPlan(preset, RebuildSource.Search(preset.search), conflicts),
            clearConflicts = true,
        )
        val built = withCol { ShadowRoundEngine.remainingCids(this, deckId) }
        store.upsert(preset.copy(remainingCids = built.toSet()))
        ShadowLog.i(
            ShadowLog.TAG,
            "prepareDeckForReview searchRebuild built=${built.size} conflicts=${conflicts.size}",
        )
        return built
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

    private companion object {
        val progressMutex = Mutex()
        val progressScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
