/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

/**
 * Stable product contract for Shadow's external sequences.
 *
 * This object intentionally contains only plain data so it can be unit-tested
 * without Android or a Collection. Keep sequence order, card limits and deck
 * names here when changing an intent.
 */
object ShadowSequenceCatalog {
    const val LEAVE_EVERY_THEN_DAILY = "leave_every_then_daily"
    const val MIXED_DECKS_CYCLE = "mixed_decks_cycle"
    const val ARRIVE_HOME = "arrive_home"
    const val BEDTIME = "bedtime"
    const val BOARD_COMMON_SENSE = "board_common_sense"
    const val ALIGHT_COMPOSITION = "alight_composition"
    const val LUNCH_MALIN = "lunch_malin"
    const val DINNER_COMPUTER_COMMON = "dinner_computer_common"
    const val MEDITATION = "meditation"
    const val MORNING = "morning"

    val KNOWN_SEQUENCES =
        setOf(
            LEAVE_EVERY_THEN_DAILY,
            MIXED_DECKS_CYCLE,
            ARRIVE_HOME,
            BEDTIME,
            BOARD_COMMON_SENSE,
            ALIGHT_COMPOSITION,
            LUNCH_MALIN,
            DINNER_COMPUTER_COMMON,
            MEDITATION,
            MORNING,
        )

    const val EVERY_DECK_NAME = "🎉生活相关::离开每次"
    const val DAILY_DECK_NAME = "🎉生活相关::离开每日"
    const val FAMILY_EVERYDAY_NAME = "🎉生活相关::家人everyday"
    const val FAMILY_DECK_NAME = "🎉生活相关::家人"
    const val BEDTIME_DECK_NAME = "🎉生活相关::睡前"
    const val HEART_SUTRA_DECK_NAME = "💗佛法::心经"
    const val COMMON_SENSE_DECK_NAME = "Common Sense"
    const val COMPOSITION_DECK_NAME = "💗摄影::构图"
    const val MALIN_DECK_NAME = "💗佛法::马林思维"
    const val COMPUTER_COMMON_DECK_NAME = "Computer Common"
    const val HOT100_DECK_NAME = "算法Hot100"
    const val MEDITATION_CORE_DECK_NAME = "💗佛法::入定核心"
    const val MEDITATION_DECK_NAME = "💗佛法::入定"
    const val LUNCH_PARENT_DECK_NAME = "💗佛法"
    const val MORNING_ROUTINE_DECK_NAME = "🎉生活相关::早起routine"

    const val LEAVE_EVERY_BATCH = 3
    const val LEAVE_DAILY_BATCH = 1
    const val ARRIVE_EVERY_BATCH = 3
    const val ARRIVE_FAMILY_BATCH = 1
    const val MEDITATION_CORE_BATCH = 3
    const val MEDITATION_MAIN_BATCH = 1

    val ARRIVE_DECKS = listOf(FAMILY_EVERYDAY_NAME, FAMILY_DECK_NAME)
    val BEDTIME_DECKS = listOf(BEDTIME_DECK_NAME, HEART_SUTRA_DECK_NAME)
    val MEDITATION_DECKS = listOf(MEDITATION_CORE_DECK_NAME, MEDITATION_DECK_NAME)
    val DINNER_DECKS = listOf(COMPUTER_COMMON_DECK_NAME, HOT100_DECK_NAME)

    val MORNING_DECKS =
        listOf(
            "❤️Everyday::Everyday",
            "❤️Everyday::everyday（乱序）",
            "❤️Everyday::佛法everyday",
            "❤️Everyday::生死",
            MORNING_ROUTINE_DECK_NAME,
        )

    /** 0 means review the whole deck. */
    val MORNING_CARD_LIMITS = listOf(2, 2, 1, 2, 0)

    val MIXED_DECKS =
        listOf(
            "💗自我提升::1杂项(乱序)",
            "💗自我提升::2杂项(乱序)核心",
            "💗自我提升::3习惯",
            "💗自我提升::3习惯(核心)",
            "💗自我提升::忏悔",
            "AI::Agent开发",
            "Computer Common",
        )
}
