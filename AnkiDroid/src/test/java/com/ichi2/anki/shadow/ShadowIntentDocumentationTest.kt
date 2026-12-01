/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import com.ichi2.anki.shadow.intent.ShadowSequenceCatalog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Keeps the in-app intent documentation aligned with the catalog. */
class ShadowIntentDocumentationTest {
    private val english = readResource("values/strings_shadow.xml")
    private val chinese = readResource("values-zh-rCN/strings_shadow.xml")

    private val bodyResources =
        mapOf(
            ShadowSequenceCatalog.LEAVE_EVERY_THEN_DAILY to "shadow_intent_leave_body",
            ShadowSequenceCatalog.MIXED_DECKS_CYCLE to "shadow_intent_cycle_body",
            ShadowSequenceCatalog.ARRIVE_HOME to "shadow_intent_arrive_home_body",
            ShadowSequenceCatalog.BEDTIME to "shadow_intent_bedtime_body",
            ShadowSequenceCatalog.BOARD_COMMON_SENSE to "shadow_intent_board_body",
            ShadowSequenceCatalog.ALIGHT_COMPOSITION to "shadow_intent_alight_body",
            ShadowSequenceCatalog.LUNCH_MALIN to "shadow_intent_lunch_body",
            ShadowSequenceCatalog.DINNER_COMPUTER_COMMON to "shadow_intent_dinner_body",
            ShadowSequenceCatalog.MEDITATION to "shadow_intent_meditation_body",
            ShadowSequenceCatalog.MORNING to "shadow_intent_morning_body",
        )

    @Test
    fun `every known sequence has a title and body in both languages`() {
        ShadowSequenceCatalog.KNOWN_SEQUENCES.forEach { id ->
            assertTrue("missing English title for $id", english.contains(">$id<"))
            assertTrue("missing Chinese title for $id", chinese.contains(">$id<"))
            val resource = requireNotNull(bodyResources[id])
            assertTrue("empty English body for $id", value(english, resource).isNotBlank())
            assertTrue("empty Chinese body for $id", value(chinese, resource).isNotBlank())
        }
    }

    @Test
    fun `documented deck lists match the catalog`() {
        assertDeckNames("shadow_intent_leave_body", listOf(ShadowSequenceCatalog.EVERY_DECK_NAME, ShadowSequenceCatalog.DAILY_DECK_NAME))
        assertDeckNames("shadow_intent_cycle_body", ShadowSequenceCatalog.MIXED_DECKS)
        assertDeckNames("shadow_intent_arrive_home_body", ShadowSequenceCatalog.ARRIVE_DECKS)
        assertDeckNames("shadow_intent_bedtime_body", ShadowSequenceCatalog.BEDTIME_DECKS)
        assertDeckNames("shadow_intent_meditation_body", ShadowSequenceCatalog.MEDITATION_DECKS)
        assertDeckNames("shadow_intent_dinner_body", ShadowSequenceCatalog.DINNER_DECKS)
        assertDeckNames("shadow_intent_morning_body", ShadowSequenceCatalog.MORNING_DECKS)

        listOf(english, chinese).forEach { xml ->
            assertTrue(value(xml, "shadow_intent_board_body").contains("3"))
            assertTrue(value(xml, "shadow_intent_board_body").contains("1"))
            assertTrue(value(xml, "shadow_intent_lunch_body").contains("3"))
            assertTrue(value(xml, "shadow_intent_lunch_body").contains("1"))
            assertTrue(value(xml, "shadow_intent_arrive_home_body").contains("3"))
            assertTrue(value(xml, "shadow_intent_arrive_home_body").contains("1"))
            assertTrue(value(xml, "shadow_intent_meditation_body").contains("3"))
            assertTrue(value(xml, "shadow_intent_meditation_body").contains("1"))
        }
    }

    @Test
    fun `leave documentation has no daily reset claim`() {
        assertFalse("English leave docs still mention next day", value(english, "shadow_intent_leave_body").contains("next day"))
        assertFalse("Chinese leave docs still mention next day", value(chinese, "shadow_intent_leave_body").contains("第二天"))
        assertTrue(value(english, "shadow_intent_leave_body").contains(ShadowSequenceCatalog.LEAVE_EVERY_BATCH.toString()))
        assertTrue(value(english, "shadow_intent_leave_body").contains(ShadowSequenceCatalog.LEAVE_DAILY_BATCH.toString()))
    }

    private fun assertDeckNames(
        resource: String,
        decks: List<String>,
    ) {
        listOf(english, chinese).forEach { xml ->
            val body = value(xml, resource)
            decks.forEach { deck ->
                assertTrue("$resource is missing $deck", body.contains(deck))
            }
        }
    }

    private fun value(
        xml: String,
        name: String,
    ): String {
        val match =
            Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
                .find(xml)
                ?: error("Missing string resource: $name")
        return match.groupValues[1]
    }

    private fun readResource(path: String): String {
        val candidates =
            listOf(
                File("src/main/res/$path"),
                File("AnkiDroid/src/main/res/$path"),
                File("../AnkiDroid/src/main/res/$path"),
            )
        return candidates
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("Resource not found: $path")
    }
}
