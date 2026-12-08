/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import android.content.Context
import com.ichi2.anki.shadow.ShadowSequenceUi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ShadowIntentStep(
    /** Legacy name/dynamic reference used while migrating old configs. */
    val deckRef: String = "",
    /** Persisted stable deck id; preferred whenever non-zero. */
    val deckId: Long = 0L,
    /** Persisted parent deck id for a dynamic first-child selector. */
    val parentDeckId: Long = 0L,
    /** Empty for a fixed deck; otherwise FIRST_CHILD or FIRST_FILTERED_CHILD. */
    val dynamicKind: String = "",
    /** Number of cards per round; 0 means the whole deck once. */
    val count: Int = 1,
    /** Legacy boolean migrated to [rebuildPolicy]. */
    val forceFullRebuild: Boolean = false,
    val rebuildPolicy: ShadowRebuildPolicy = ShadowRebuildPolicy.NONE,
)

@Serializable
data class ShadowIntentSpec(
    val sequence: String,
    val title: String,
    val repeat: Boolean,
    val steps: List<ShadowIntentStep>,
)

object ShadowIntentDefaults {
    const val FIRST_CHILD_PREFIX = "@first_child:"
    const val FIRST_FILTERED_CHILD_PREFIX = "@first_filtered_child:"
    const val DYNAMIC_FIRST_CHILD = "first_child"
    const val DYNAMIC_FIRST_FILTERED_CHILD = "first_filtered_child"

    fun specs(): List<ShadowIntentSpec> =
        listOf(
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.LEAVE_EVERY_THEN_DAILY,
                title = "离开 3+1",
                repeat = true,
                steps =
                    listOf(
                        ShadowIntentStep(deckRef = ShadowSequenceCatalog.EVERY_DECK_NAME, count = ShadowSequenceCatalog.LEAVE_EVERY_BATCH),
                        ShadowIntentStep(deckRef = ShadowSequenceCatalog.DAILY_DECK_NAME, count = ShadowSequenceCatalog.LEAVE_DAILY_BATCH),
                    ),
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.MIXED_DECKS_CYCLE,
                title = "混合卡组循环",
                repeat = true,
                steps = ShadowSequenceCatalog.MIXED_DECKS.map { ShadowIntentStep(deckRef = it, count = 1) },
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.ARRIVE_HOME,
                title = "到家 3+1",
                repeat = true,
                steps =
                    listOf(
                        ShadowIntentStep(
                            deckRef = ShadowSequenceCatalog.FAMILY_EVERYDAY_NAME,
                            count = ShadowSequenceCatalog.ARRIVE_EVERY_BATCH,
                        ),
                        ShadowIntentStep(
                            deckRef = ShadowSequenceCatalog.FAMILY_DECK_NAME,
                            count = ShadowSequenceCatalog.ARRIVE_FAMILY_BATCH,
                        ),
                    ),
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.BEDTIME,
                title = "睡前",
                repeat = false,
                steps = ShadowSequenceCatalog.BEDTIME_DECKS.map { ShadowIntentStep(deckRef = it, count = 0) },
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.BOARD_COMMON_SENSE,
                title = "白板 3+1",
                repeat = true,
                steps =
                    listOf(
                        ShadowIntentStep(
                            deckRef = "${FIRST_FILTERED_CHILD_PREFIX}${ShadowSequenceCatalog.COMMON_SENSE_DECK_NAME}",
                            count = 3,
                        ),
                        ShadowIntentStep(deckRef = ShadowSequenceCatalog.COMMON_SENSE_DECK_NAME, count = 1),
                    ),
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.ALIGHT_COMPOSITION,
                title = "下车构图",
                repeat = false,
                steps = listOf(ShadowIntentStep(deckRef = ShadowSequenceCatalog.COMPOSITION_DECK_NAME, count = 0)),
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.LUNCH_MALIN,
                title = "午饭 3+1",
                repeat = true,
                steps =
                    listOf(
                        ShadowIntentStep(
                            deckRef = "${FIRST_FILTERED_CHILD_PREFIX}${ShadowSequenceCatalog.LUNCH_PARENT_DECK_NAME}",
                            count = 3,
                        ),
                        ShadowIntentStep(deckRef = ShadowSequenceCatalog.MALIN_DECK_NAME, count = 1),
                    ),
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.DINNER_COMPUTER_COMMON,
                title = "晚饭交替",
                repeat = true,
                steps = ShadowSequenceCatalog.DINNER_DECKS.map { ShadowIntentStep(deckRef = it, count = 1) },
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.MEDITATION,
                title = "冥想 3+1",
                repeat = true,
                steps =
                    listOf(
                        ShadowIntentStep(
                            deckRef = ShadowSequenceCatalog.MEDITATION_CORE_DECK_NAME,
                            count = ShadowSequenceCatalog.MEDITATION_CORE_BATCH,
                        ),
                        ShadowIntentStep(
                            deckRef = ShadowSequenceCatalog.MEDITATION_DECK_NAME,
                            count = ShadowSequenceCatalog.MEDITATION_MAIN_BATCH,
                        ),
                    ),
            ),
            ShadowIntentSpec(
                sequence = ShadowSequenceCatalog.MORNING,
                title = "早起",
                repeat = false,
                steps =
                    ShadowSequenceCatalog.MORNING_DECKS
                        .zip(ShadowSequenceCatalog.MORNING_CARD_LIMITS)
                        .map { (deck, count) -> ShadowIntentStep(deckRef = deck, count = count) },
            ),
        )
}

class ShadowIntentStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    fun load(): List<ShadowIntentSpec> {
        if (!prefs.contains(PREF_SPECS)) return ShadowIntentDefaults.specs()
        val raw = prefs.getString(PREF_SPECS, null) ?: return ShadowIntentDefaults.specs()
        return runCatching { json.decodeFromString<List<ShadowIntentSpec>>(raw) }
            .getOrElse { ShadowIntentDefaults.specs() }
    }

    fun find(sequence: String): ShadowIntentSpec? = load().firstOrNull { it.sequence == sequence }

    fun save(specs: List<ShadowIntentSpec>) {
        prefs.edit().putString(PREF_SPECS, json.encodeToString(specs)).apply()
    }

    fun upsert(
        spec: ShadowIntentSpec,
        originalSequence: String? = null,
    ) {
        val current = load().toMutableList()
        val index = current.indexOfFirst { it.sequence == (originalSequence ?: spec.sequence) }
        if (index >= 0) current[index] = spec else current += spec
        save(current)
    }

    fun delete(sequence: String) {
        save(load().filterNot { it.sequence == sequence })
    }

    fun resetDefaults() {
        prefs.edit().remove(PREF_SPECS).apply()
    }

    companion object {
        private const val PREFS = "shadow_intent_specs"
        private const val PREF_SPECS = "specs_v1"
    }
}

suspend fun ShadowSequenceUi.resolveStepDeck(deckRef: String): Long? =
    when {
        deckRef.startsWith(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX) ->
            resolveFirstFilteredChild(deckRef.removePrefix(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX))
        deckRef.startsWith(ShadowIntentDefaults.FIRST_CHILD_PREFIX) ->
            resolveFirstChild(deckRef.removePrefix(ShadowIntentDefaults.FIRST_CHILD_PREFIX), filteredOnly = false)
        else -> resolveDeck(deckRef)
    }

/** Resolve legacy name-based steps to stable deck ids once, then persist the result. */
object ShadowIntentMaterializer {
    suspend fun materialize(
        spec: ShadowIntentSpec,
        sequenceUi: ShadowSequenceUi,
    ): ShadowIntentSpec =
        spec.copy(
            steps =
                spec.steps.map { step ->
                    val migrated =
                        if (step.forceFullRebuild && step.rebuildPolicy == ShadowRebuildPolicy.NONE) {
                            step.copy(forceFullRebuild = false, rebuildPolicy = ShadowRebuildPolicy.EVERY_ENTRY)
                        } else {
                            step
                        }
                    when {
                        migrated.deckId != 0L || migrated.parentDeckId != 0L -> migrated
                        migrated.deckRef.startsWith(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX) -> {
                            val parent = migrated.deckRef.removePrefix(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX)
                            sequenceUi.resolveDeck(parent)?.let { id ->
                                migrated.copy(
                                    deckRef = "",
                                    parentDeckId = id,
                                    dynamicKind = ShadowIntentDefaults.DYNAMIC_FIRST_FILTERED_CHILD,
                                )
                            } ?: migrated
                        }
                        migrated.deckRef.startsWith(ShadowIntentDefaults.FIRST_CHILD_PREFIX) -> {
                            val parent = migrated.deckRef.removePrefix(ShadowIntentDefaults.FIRST_CHILD_PREFIX)
                            sequenceUi.resolveDeck(parent)?.let { id ->
                                migrated.copy(deckRef = "", parentDeckId = id, dynamicKind = ShadowIntentDefaults.DYNAMIC_FIRST_CHILD)
                            } ?: migrated
                        }
                        else -> sequenceUi.resolveDeck(migrated.deckRef)?.let { id -> migrated.copy(deckRef = "", deckId = id) } ?: migrated
                    }
                },
        )
}

suspend fun ShadowSequenceUi.resolveStepDeck(step: ShadowIntentStep): Long? =
    when {
        step.deckId != 0L -> step.deckId
        step.parentDeckId != 0L ->
            resolveFirstChildById(
                step.parentDeckId,
                filteredOnly = step.dynamicKind == ShadowIntentDefaults.DYNAMIC_FIRST_FILTERED_CHILD,
            )
        else -> resolveStepDeck(step.deckRef)
    }
