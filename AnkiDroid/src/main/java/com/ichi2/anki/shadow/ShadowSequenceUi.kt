/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import androidx.fragment.app.FragmentActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.shadow.intent.ShadowIntentDefaults
import com.ichi2.anki.shadow.intent.ShadowIntentRebuildStateStore
import com.ichi2.anki.shadow.intent.ShadowRebuildPolicy
import com.ichi2.anki.shadow.intent.resolveStepDeck
import com.ichi2.anki.study.StudyAvailability
import com.ichi2.anki.study.currentDeckStudyState
import java.text.Normalizer
import java.util.Locale

data class ShadowDeckChoice(
    val ref: String,
    val parentName: String?,
    val filteredOnly: Boolean,
    val resolvedName: String?,
    val deckId: Long = 0L,
    val parentDeckId: Long = 0L,
    val dynamicKind: String = "",
)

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
    private val rebuildState = ShadowIntentRebuildStateStore(activity)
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

    /** First direct child of [parentName], optionally restricted to filtered decks. */
    suspend fun resolveFirstChild(
        parentName: String,
        filteredOnly: Boolean,
    ): DeckId? {
        val parentId = withCol { decks.byName(parentName)?.id } ?: return null
        return resolveFirstChildById(parentId, filteredOnly)
    }

    suspend fun resolveFirstChildById(
        parentDeckId: DeckId,
        filteredOnly: Boolean,
    ): DeckId? =
        withCol {
            val parent = decks.getLegacy(parentDeckId) ?: return@withCol null
            val prefix = "${parent.name}::"
            decks
                .deckAndChildNameIds(parent.id)
                .firstOrNull { (name, id) ->
                    id != parent.id &&
                        name.startsWith(prefix) &&
                        !name.removePrefix(prefix).contains("::") &&
                        (!filteredOnly || decks.isFiltered(id))
                }?.second
        }

    suspend fun resolveFirstFilteredChild(parentName: String): DeckId? = resolveFirstChild(parentName, filteredOnly = true)

    suspend fun resolveStepDeckName(deckRef: String): String? {
        val id = resolveStepDeck(deckRef) ?: return null
        return deckName(id)
    }

    suspend fun deckName(deckId: Long): String? = withCol { decks.get(deckId)?.name }

    suspend fun allDeckNames(): Map<Long, String> =
        withCol {
            decks
                .allNamesAndIds(skipEmptyDefault = false, includeFiltered = true)
                .associate { it.id to it.name }
        }

    /**
     * Deck picker entries: every actual deck plus dynamic first-child references.
     * Dynamic entries include the deck currently matched, for display in the editor.
     */
    suspend fun deckChoices(): List<ShadowDeckChoice> =
        withCol {
            val entries =
                decks
                    .allNamesAndIds(skipEmptyDefault = false, includeFiltered = true)
                    .map { entry -> Triple(entry.name, entry.id, decks.isFiltered(entry.id)) }
            val choices = mutableListOf<ShadowDeckChoice>()
            entries.forEach { (name, id, _) ->
                choices += ShadowDeckChoice(name, null, false, name, deckId = id)
            }
            entries.forEach { (parentName, parentId, _) ->
                val prefix = "$parentName::"
                val children =
                    decks
                        .deckAndChildNameIds(parentId)
                        .filter { (name, id) ->
                            id != parentId &&
                                name.startsWith(prefix) &&
                                !name.removePrefix(prefix).contains("::")
                        }
                children.firstOrNull()?.let { (name, _) ->
                    choices +=
                        ShadowDeckChoice(
                            ref = "${ShadowIntentDefaults.FIRST_CHILD_PREFIX}$parentName",
                            parentName = parentName,
                            filteredOnly = false,
                            resolvedName = name,
                            parentDeckId = parentId,
                            dynamicKind = ShadowIntentDefaults.DYNAMIC_FIRST_CHILD,
                        )
                }
                children.firstOrNull { (_, id) -> decks.isFiltered(id) }?.let { (name, _) ->
                    choices +=
                        ShadowDeckChoice(
                            ref = "${ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX}$parentName",
                            parentName = parentName,
                            filteredOnly = true,
                            resolvedName = name,
                            parentDeckId = parentId,
                            dynamicKind = ShadowIntentDefaults.DYNAMIC_FIRST_FILTERED_CHILD,
                        )
                }
            }
            choices
        }

    /** Prepare a deck once for this intent run, including conflict reclamation. */
    suspend fun prepare(
        deckId: DeckId,
        rebuildPolicy: ShadowRebuildPolicy = ShadowRebuildPolicy.NONE,
        stateKey: String = "",
    ): Boolean {
        if (deckId in unavailable) return false
        if (deckId in prepared) return true
        prepared += deckId
        val filtered = withCol { decks.isFiltered(deckId) }
        val force =
            filtered &&
                when (rebuildPolicy) {
                    ShadowRebuildPolicy.NONE -> false
                    ShadowRebuildPolicy.EVERY_ENTRY -> true
                    ShadowRebuildPolicy.DAILY_FIRST ->
                        rebuildState.lastSuccessfulDate(stateKey) != rebuildState.today()
                }
        val ready =
            if (filtered) {
                ShadowRoundUi.prepareFilteredDeckForReview(
                    activity,
                    deckId,
                    forceFullRebuild = force,
                )
            } else {
                ShadowRoundUi.prepareNormalDeckForReview(activity, deckId)
                normalDeckAvailable(deckId)
            }
        if (force && ready) {
            rebuildState.markSuccessful(stateKey)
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

    suspend fun isUsable(
        deckId: DeckId,
        rebuildPolicy: ShadowRebuildPolicy = ShadowRebuildPolicy.NONE,
        stateKey: String = "",
    ): Boolean = prepare(deckId, rebuildPolicy, stateKey) && hasCards(deckId)

    fun clearDailyRebuildState() {
        rebuildState.clear()
    }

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
