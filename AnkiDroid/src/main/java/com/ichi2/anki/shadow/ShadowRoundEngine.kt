/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import anki.decks.Deck.Filtered.SearchTerm.Order
import anki.decks.DeckKt.FilteredKt.searchTerm
import anki.decks.DeckKt.filtered
import anki.decks.filteredDeckForUpdate
import anki.search.SearchNode
import anki.search.searchNode
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId

/** A filtered deck which currently holds cards that match a round about to be built. */
data class ShadowConflict(
    val deckId: DeckId,
    val deckName: String,
    val cardCount: Int,
)

/**
 * Pure collection-side operations for random rounds.
 *
 * Nothing in this object changes the collection schema. It only coordinates
 * normal filtered decks and reads the card ids that are already in them.
 */
object ShadowRoundEngine {
    const val CARD_LIMIT = 9999

    fun cidSearch(cardIds: Iterable<Long>): String =
        if (cardIds.none()) {
            ""
        } else {
            "cid:${cardIds.joinToString(",")}"
        }

    fun cardCount(
        col: Collection,
        deckId: DeckId?,
    ): Int = deckId?.takeIf { col.decks.have(it) }?.let { col.decks.cardCount(it) } ?: 0

    fun remainingCids(
        col: Collection,
        deckId: DeckId,
    ): List<Long> =
        if (col.decks.isFiltered(deckId)) {
            col.db.queryLongList("SELECT id FROM cards WHERE did = ?", deckId)
        } else {
            emptyList()
        }

    /**
     * Cards matching [query] which are currently held by another filtered deck.
     *
     * Filtered-deck builds internally append `-deck:filtered`, so these cards
     * would silently be skipped. Excluding suspended/buried cards avoids
     * suggesting a clear when the card would still not be eligible.
     */
    fun findConflicts(
        col: Collection,
        query: String,
        targetDeckId: DeckId?,
        includeNormalDecks: Boolean = false,
    ): List<ShadowConflict> {
        if (query.isBlank()) return emptyList()
        val nodes = mutableListOf<Any>(query)
        nodes +=
            searchNode {
                negated = searchNode { cardState = SearchNode.CardState.CARD_STATE_SUSPENDED }
            }
        nodes +=
            searchNode {
                negated = searchNode { cardState = SearchNode.CardState.CARD_STATE_BURIED }
            }
        if (!includeNormalDecks) {
            nodes += searchNode { deck = "filtered" }
        }
        targetDeckId
            ?.let { col.decks.getLegacy(it)?.name }
            ?.let { targetName ->
                nodes +=
                    searchNode {
                        negated = searchNode { deck = targetName }
                    }
            }

        val matching = col.findCards(col.buildSearchString(nodes))
        if (matching.isEmpty()) return emptyList()

        val idList = matching.joinToString(",")
        val conflicts = mutableListOf<ShadowConflict>()
        col.db
            .query("SELECT did, COUNT(*) FROM cards WHERE id IN ($idList) GROUP BY did")
            .use { cursor ->
                while (cursor.moveToNext()) {
                    val did = cursor.getLong(0)
                    if (targetDeckId != null && did == targetDeckId) continue
                    if (!includeNormalDecks && !col.decks.isFiltered(did)) continue
                    val name = col.decks.getLegacy(did)?.name ?: "Deck $did"
                    conflicts += ShadowConflict(did, name, cursor.getInt(1))
                }
            }
        return conflicts.sortedByDescending { it.cardCount }
    }

    /**
     * Card ids matching [query] which are currently held by another filtered deck.
     * Used when reclaiming cards into the target deck.
     */
    fun findConflictCids(
        col: Collection,
        query: String,
        targetDeckId: DeckId,
        includeNormalDecks: Boolean = false,
    ): List<Long> {
        if (query.isBlank()) return emptyList()
        val nodes = mutableListOf<Any>(query)
        nodes +=
            searchNode {
                negated = searchNode { cardState = SearchNode.CardState.CARD_STATE_SUSPENDED }
            }
        nodes +=
            searchNode {
                negated = searchNode { cardState = SearchNode.CardState.CARD_STATE_BURIED }
            }
        if (!includeNormalDecks) {
            nodes += searchNode { deck = "filtered" }
        }
        val targetName = col.decks.getLegacy(targetDeckId)?.name
        if (targetName != null) {
            nodes +=
                searchNode {
                    negated = searchNode { deck = targetName }
                }
        }
        val matching = col.findCards(col.buildSearchString(nodes))
        if (matching.isEmpty()) return emptyList()
        val idList = matching.joinToString(",")
        val cids = mutableListOf<Long>()
        col.db
            .query("SELECT id, did FROM cards WHERE id IN ($idList)")
            .use { cursor ->
                while (cursor.moveToNext()) {
                    val did = cursor.getLong(1)
                    if (did == targetDeckId) continue
                    if (!includeNormalDecks && !col.decks.isFiltered(did)) continue
                    cids += cursor.getLong(0)
                }
            }
        return cids
    }

    /**
     * Filtered decks which currently hold cards whose home deck is [deckId] or
     * one of its subdecks. Used before reviewing a regular deck, whose scheduler
     * view cannot see cards currently borrowed by filtered decks.
     */
    fun findNormalDeckConflicts(
        col: Collection,
        deckId: DeckId,
    ): List<ShadowConflict> {
        val deckIds = col.decks.deckAndChildIds(deckId)
        if (deckIds.isEmpty()) return emptyList()
        val idList = deckIds.joinToString(",")
        val conflicts = mutableListOf<ShadowConflict>()
        col.db
            .query(
                "SELECT did, COUNT(*) FROM cards " +
                    "WHERE odid IN ($idList) AND did != odid AND odid != 0 " +
                    "GROUP BY did",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val did = cursor.getLong(0)
                    if (!col.decks.isFiltered(did)) continue
                    val name = col.decks.getLegacy(did)?.name ?: "Filtered deck $did"
                    conflicts += ShadowConflict(did, name, cursor.getInt(1))
                }
            }
        return conflicts.sortedByDescending { it.cardCount }
    }

    /**
     * Build (or rebuild) the filtered deck for [preset], using [query].
     * A single random search term is used so the whole round is one permutation.
     */
    fun buildDeck(
        col: Collection,
        preset: ShadowPreset,
        query: String,
    ): DeckId {
        val existingId =
            preset.deckId?.takeIf { col.decks.have(it) }
                ?: col.decks.byName(preset.deckName())?.id
                ?: 0L
        val update =
            filteredDeckForUpdate {
                id = existingId
                name = preset.deckName()
                allowEmpty = true
                config =
                    filtered {
                        reschedule = preset.reschedule
                        searchTerms.add(
                            searchTerm {
                                search = query
                                limit = CARD_LIMIT
                                order = Order.RANDOM
                            },
                        )
                    }
            }
        return col.sched.addOrUpdateFilteredDeck(update).id
    }

    /** Save the ids still in [deckId], then return its cards to their home decks. */
    fun snapshotAndEmpty(
        col: Collection,
        deckId: DeckId,
    ): List<Long> {
        val remaining = remainingCids(col, deckId)
        if (remaining.isNotEmpty()) {
            col.sched.emptyFilteredDeck(deckId)
        }
        return remaining
    }

    /** Clear a deck without saving its queue. */
    fun emptyDeck(
        col: Collection,
        deckId: DeckId,
    ) {
        if (col.decks.isFiltered(deckId)) {
            col.sched.emptyFilteredDeck(deckId)
        }
    }

    /** Delete a filtered deck only when it is empty, so no cards can be lost. */
    fun removeEmptyDeck(
        col: Collection,
        deckId: DeckId,
    ) {
        if (col.decks.have(deckId) && col.decks.cardCount(deckId) == 0) {
            col.decks.remove(listOf(deckId))
        }
    }
}
