/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import com.ichi2.anki.shadow.intent.ShadowSequenceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Product contract for Shadow sequences and the rebuild boundary. */
class ShadowContractTest {
    @Test
    fun `known sequences are stable`() {
        assertEquals(
            setOf(
                "leave_every_then_daily",
                "mixed_decks_cycle",
                "arrive_home",
                "bedtime",
                "board_common_sense",
                "alight_composition",
                "lunch_malin",
                "dinner_computer_common",
                "meditation",
                "morning",
            ),
            ShadowSequenceCatalog.KNOWN_SEQUENCES,
        )
    }

    @Test
    fun `leave uses three every-time cards and one daily card`() {
        assertEquals(3, ShadowSequenceCatalog.LEAVE_EVERY_BATCH)
        assertEquals(1, ShadowSequenceCatalog.LEAVE_DAILY_BATCH)
        assertEquals(
            listOf("🎉生活相关::离开每次", "🎉生活相关::离开每日"),
            listOf(ShadowSequenceCatalog.EVERY_DECK_NAME, ShadowSequenceCatalog.DAILY_DECK_NAME),
        )
    }

    @Test
    fun `arrive only contains the two family decks`() {
        assertEquals(
            listOf("🎉生活相关::家人everyday", "🎉生活相关::家人"),
            ShadowSequenceCatalog.ARRIVE_DECKS,
        )
    }

    @Test
    fun `dinner uses the real Hot100 deck name`() {
        assertEquals(
            listOf("Computer Common", "算法Hot100"),
            ShadowSequenceCatalog.DINNER_DECKS,
        )
    }

    @Test
    fun `morning order and limits are stable`() {
        assertEquals(
            listOf(
                "❤️Everyday::Everyday",
                "❤️Everyday::everyday（乱序）",
                "❤️Everyday::佛法everyday",
                "❤️Everyday::生死",
                "🎉生活相关::早起routine",
            ),
            ShadowSequenceCatalog.MORNING_DECKS,
        )
        assertEquals(listOf(2, 2, 1, 2, 0), ShadowSequenceCatalog.MORNING_CARD_LIMITS)
    }

    @Test
    fun `intent layer does not access rebuild internals or card counts`() {
        val intent = source("shadow/intent/ShadowIntentActivity.kt")
        listOf(
            "ShadowRoundEngine",
            "cardCount(",
            "prepareRebuild(",
            "executeRebuild(",
        ).forEach { forbidden ->
            assertFalse("intent must not contain $forbidden", intent.contains(forbidden))
        }
        assertTrue(intent.contains("sequenceUi.prepare"))
        assertTrue(intent.contains("sequenceUi.hasCards"))
    }

    @Test
    fun `configured intents are loaded from the spec store`() {
        val intent = source("shadow/intent/ShadowIntentActivity.kt")
        assertTrue(intent.contains("ShadowIntentStore(this)"))
        assertTrue(intent.contains("ShadowIntentMaterializer.materialize"))
        assertTrue(intent.contains("startConfiguredSequence(spec)"))
        assertTrue(intent.contains("Phase.CUSTOM"))
    }

    @Test
    fun `leave handles no-more-cards instead of treating it as exit`() {
        val intent = source("shadow/intent/ShadowIntentActivity.kt")
        assertTrue(intent.contains("RESULT_NO_MORE_CARDS"))
        assertTrue(intent.contains("leave:everyNoMore -> daily"))
        assertTrue(intent.contains("leave:dailyNoMore"))
    }

    @Test
    fun `all one-card phases route no-more-cards to a transition`() {
        val intent = source("shadow/intent/ShadowIntentActivity.kt")
        listOf(
            "board:childNoMore",
            "board:normalNoMore",
            "lunch:childNoMore",
            "lunch:normalNoMore",
            "dinner:noMore",
            "morning:noMore",
            "cycle:noMore",
            "meditation:coreNoMore",
            "leave:everyNoMore",
            "leave:dailyNoMore",
        ).forEach { marker ->
            assertTrue("missing no-more transition: $marker", intent.contains(marker))
        }
    }

    @Test
    fun `intent only uses the shadow facade`() {
        val intent = source("shadow/intent/ShadowIntentActivity.kt")
        listOf("withCol", "ShadowRoundUi", "StudyAvailability", "currentDeckStudyState").forEach { forbidden ->
            assertFalse("intent must not contain $forbidden", intent.contains(forbidden))
        }
        assertTrue(intent.contains("sequenceUi.prepare"))
        assertTrue(intent.contains("sequenceUi.isUsable"))
    }

    @Test
    fun `restarts a new intent when the old activity is finishing`() {
        val intent = source("shadow/intent/ShadowIntentActivity.kt")
        assertTrue(intent.contains("restartAfterDestroy"))
        assertTrue(intent.contains("ShadowIntentActivity restarting after destroy"))
    }

    @Test
    fun `stale pending cards fall back to the original search`() {
        val manager = source("shadow/ShadowRoundManager.kt")
        assertTrue(manager.contains("stale toBuild -> search fallback"))
        assertTrue(manager.contains("RebuildSource.Search(preset.search)"))
    }

    @Test
    fun `manual rebuild uses the original search`() {
        val manager = source("shadow/ShadowRoundManager.kt")
        assertTrue(manager.contains("rebuildForUi deck="))
        assertTrue(manager.contains("prepareDeckForReview(deckId, forceFullRebuild = true)"))
    }

    @Test
    fun `manager exposes preparation instead of public rebuild internals`() {
        val manager = source("shadow/ShadowRoundManager.kt")
        assertTrue(manager.contains("private suspend fun prepareRebuild"))
        assertTrue(manager.contains("private suspend fun executeRebuild"))
        assertTrue(manager.contains("suspend fun prepareDeckForReview"))
    }

    private fun source(relative: String): String {
        val candidates =
            listOf(
                File("src/main/java/com/ichi2/anki/$relative"),
                File("AnkiDroid/src/main/java/com/ichi2/anki/$relative"),
                File("../AnkiDroid/src/main/java/com/ichi2/anki/$relative"),
                File("../src/main/java/com/ichi2/anki/$relative"),
            )
        val file = candidates.firstOrNull { it.isFile } ?: error("Source not found: $relative")
        return file.readText()
    }
}
