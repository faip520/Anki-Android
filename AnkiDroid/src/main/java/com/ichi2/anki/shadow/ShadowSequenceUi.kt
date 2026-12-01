/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import androidx.fragment.app.FragmentActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.study.StudyAvailability
import com.ichi2.anki.study.currentDeckStudyState
import java.text.Normalizer
import java.util.Locale

/**
 * Shadow-only facade used by external intent sequences.
 *
 * Preparation and reclaiming happen at most once per deck for one intent run.
 * A deck which has no cards is marked unavailable for this run and is not
 * rebuilt again until the next intent entry creates a new facade.
 */
class ShadowSequenceUi(
    private val activity: FragmentActivity,
) {
    private val manager = ShadowRoundManager(activity)
    private val prepared = mutableSetOf<DeckId>()
    private val unavailable = mutableSetOf<DeckId>()

    suspend fun resolveDeck(name: String): DeckId? =
        withCol {
            decks.byName(name)?.id
                ?: run {
                    val all = decks.allNamesAndIds(skipEmptyDefault = false, includeFiltered = true)
                    val normalized = normalizeDeckName(name)
                    val basename = normalizeDeckName(name.substringAfterLast("::"))
                    all
                        .firstOrNull { entry ->
                            val actual = normalizeDeckName(entry.name)
                            actual == normalized ||
                                actual.endsWith("::$normalized") ||
                                actual == basename ||
                                actual.endsWith("::$basename")
                        }?.id
                }
        }

    suspend fun resolveFilteredDeck(name: String): DeckId? =
        withCol {
            val deck = decks.byName(name) ?: return@withCol null
            if (!decks.isFiltered(deck.id)) null else deck.id
        }

    /** First filtered direct child of [parentName]. */
    suspend fun resolveFirstFilteredChild(parentName: String): DeckId? =
        withCol {
            val parent = decks.byName(parentName) ?: return@withCol null
            val prefix = "$parentName::"
            decks
                .deckAndChildNameIds(parent.id)
                .firstOrNull { (name, id) ->
                    id != parent.id &&
                        name.startsWith(prefix) &&
                        !name.removePrefix(prefix).contains("::") &&
                        decks.isFiltered(id)
                }?.second
        }

    /** Prepare a deck once for this intent run, including conflict reclamation. */
    suspend fun prepare(deckId: DeckId): Boolean {
        if (deckId in unavailable) return false
        if (deckId in prepared) return true
        prepared += deckId
        val ready =
            if (withCol { decks.isFiltered(deckId) }) {
                ShadowRoundUi.prepareFilteredDeckForReview(activity, deckId)
            } else {
                ShadowRoundUi.prepareNormalDeckForReview(activity, deckId)
                normalDeckAvailable(deckId)
            }
        if (!ready) unavailable += deckId
        return ready
    }

    /** Check current availability without rebuilding or reclaiming. */
    suspend fun hasCards(deckId: DeckId): Boolean {
        if (deckId in unavailable) return false
        val available =
            if (withCol { decks.isFiltered(deckId) }) {
                manager.hasCards(deckId)
            } else {
                normalDeckAvailable(deckId)
            }
        if (!available) unavailable += deckId
        return available
    }

    suspend fun isUsable(deckId: DeckId): Boolean = prepare(deckId) && hasCards(deckId)

    fun markUnavailable(deckId: DeckId) {
        unavailable += deckId
    }

    suspend fun selectDeck(deckId: DeckId) {
        withCol { decks.select(deckId) }
    }

    private suspend fun normalDeckAvailable(deckId: DeckId): Boolean =
        withCol {
            decks.select(deckId)
            currentDeckStudyState().availability == StudyAvailability.CardsAvailable
        }

    private fun normalizeDeckName(name: String): String =
        Normalizer
            .normalize(name, Normalizer.Form.NFKC)
            .replace(Regex("\\s+"), "")
            .lowercase(Locale.ROOT)
}
