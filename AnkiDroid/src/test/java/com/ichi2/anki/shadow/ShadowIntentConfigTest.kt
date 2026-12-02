/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import com.ichi2.anki.shadow.intent.ShadowIntentDefaults
import com.ichi2.anki.shadow.intent.ShadowIntentMode
import com.ichi2.anki.shadow.intent.ShadowSequenceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadowIntentConfigTest {
    private val specs = ShadowIntentDefaults.specs()

    @Test
    fun `defaults cover every built-in sequence exactly once`() {
        assertEquals(ShadowSequenceCatalog.KNOWN_SEQUENCES, specs.map { it.sequence }.toSet())
        assertEquals(specs.size, specs.map { it.sequence }.toSet().size)
        specs.forEach { spec ->
            assertTrue(spec.sequence.matches(Regex("[a-z][a-z0-9_]*")))
            assertTrue(spec.title.isNotBlank())
            assertTrue(spec.steps.isNotEmpty())
            spec.steps.forEach {
                assertTrue(it.count >= 0)
                assertEquals(false, it.forceFullRebuild)
            }
            if (spec.mode == ShadowIntentMode.INTERLEAVED) {
                assertTrue(spec.steps.none { it.count == 0 })
            }
        }
    }

    @Test
    fun `arrive and meditation keep their three plus one shape`() {
        listOf(
            ShadowSequenceCatalog.ARRIVE_HOME to ShadowSequenceCatalog.ARRIVE_DECKS,
            ShadowSequenceCatalog.MEDITATION to ShadowSequenceCatalog.MEDITATION_DECKS,
        ).forEach { (sequence, decks) ->
            val spec = specs.first { it.sequence == sequence }
            assertEquals(decks, spec.steps.map { it.deckRef })
            assertEquals(listOf(3, 1), spec.steps.map { it.count })
            assertTrue(spec.repeat)
            assertEquals(ShadowIntentMode.SEQUENTIAL, spec.mode)
        }
    }

    @Test
    fun `morning is one sequential pass with its original limits`() {
        val spec = specs.first { it.sequence == ShadowSequenceCatalog.MORNING }
        assertEquals(ShadowSequenceCatalog.MORNING_DECKS, spec.steps.map { it.deckRef })
        assertEquals(ShadowSequenceCatalog.MORNING_CARD_LIMITS, spec.steps.map { it.count })
        assertEquals(false, spec.repeat)
        assertEquals(ShadowIntentMode.SEQUENTIAL, spec.mode)
    }

    @Test
    fun `dynamic deck references are preserved`() {
        val board = specs.first { it.sequence == ShadowSequenceCatalog.BOARD_COMMON_SENSE }
        val lunch = specs.first { it.sequence == ShadowSequenceCatalog.LUNCH_MALIN }
        assertEquals(
            ShadowSequenceCatalog.COMMON_SENSE_DECK_NAME,
            board.steps
                .first()
                .deckRef
                .removePrefix(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX),
        )
        assertEquals(
            ShadowSequenceCatalog.LUNCH_PARENT_DECK_NAME,
            lunch.steps
                .first()
                .deckRef
                .removePrefix(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX),
        )
        assertTrue(
            board.steps
                .first()
                .deckRef
                .startsWith(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX),
        )
        assertTrue(
            lunch.steps
                .first()
                .deckRef
                .startsWith(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX),
        )
        assertTrue(ShadowIntentDefaults.FIRST_CHILD_PREFIX.isNotBlank())
    }

    @Test
    fun `uneven interleaving is representable`() {
        val spec = specs.first { it.sequence == ShadowSequenceCatalog.MIXED_DECKS_CYCLE }
        assertEquals(ShadowSequenceCatalog.MIXED_DECKS, spec.steps.map { it.deckRef })
        assertTrue(spec.steps.all { it.count == 1 })
        assertEquals(ShadowIntentMode.INTERLEAVED, spec.mode)
        assertTrue(spec.repeat)
    }
}
