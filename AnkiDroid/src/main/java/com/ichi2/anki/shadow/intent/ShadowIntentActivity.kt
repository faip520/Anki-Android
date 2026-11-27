/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.Reviewer
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.launchCatchingTask
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.shadow.ShadowRoundEngine
import com.ichi2.anki.shadow.ShadowRoundManager
import com.ichi2.anki.shadow.ShadowRoundUi
import com.ichi2.anki.study.StudyAvailability
import com.ichi2.anki.study.currentDeckStudyState
import timber.log.Timber

/**
 * Small, exported entry point used by other apps to start one of the known
 * Shadow review sequences. It has no visible content of its own.
 */
class ShadowIntentActivity : AnkiActivity() {
    private lateinit var state: ShadowSequenceStateStore
    private lateinit var manager: ShadowRoundManager
    private var everyDeckId: DeckId? = null
    private var dailyDeckId: DeckId? = null
    private var phase = Phase.NONE
    private var activeDeckId: DeckId? = null
    private var cycleDeckIds: List<DeckId> = emptyList()
    private var cycleIndex = 0
    private var arriveHome = false
    private var bedtimeDeckId: DeckId? = null
    private var heartSutraDeckId: DeckId? = null

    private val reviewLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onReviewFinished(result.resultCode, result.data)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        synchronized(runningLock) {
            if (running) {
                finish()
                return
            }
            running = true
        }

        val intent = intent
        val requestedSequence = intent?.getStringExtra(EXTRA_SEQUENCE)
        if (intent?.action != ACTION_RUN_SEQUENCE ||
            (
                requestedSequence != SEQUENCE_LEAVE_EVERY_THEN_DAILY &&
                    requestedSequence != SEQUENCE_MIXED_DECKS_CYCLE &&
                    requestedSequence != SEQUENCE_ARRIVE_HOME &&
                    requestedSequence != SEQUENCE_BEDTIME &&
                    requestedSequence != SEQUENCE_BOARD_COMMON_SENSE &&
                    requestedSequence != SEQUENCE_ALIGHT_COMPOSITION &&
                    requestedSequence != SEQUENCE_LUNCH_MALIN &&
                    requestedSequence != SEQUENCE_DINNER_COMPUTER_COMMON &&
                    requestedSequence != SEQUENCE_MEDITATION
            )
        ) {
            fail(R.string.shadow_intent_unknown)
            return
        }

        arriveHome = requestedSequence == SEQUENCE_ARRIVE_HOME
        state = ShadowSequenceStateStore(this)
        manager = ShadowRoundManager(this)
        launchCatchingTask {
            try {
                when (requestedSequence) {
                    SEQUENCE_LEAVE_EVERY_THEN_DAILY,
                    SEQUENCE_ARRIVE_HOME,
                    -> runLeaveSequence()
                    SEQUENCE_MIXED_DECKS_CYCLE -> runMixedCycle()
                    SEQUENCE_BEDTIME -> runBedtime()
                    SEQUENCE_BOARD_COMMON_SENSE -> runBoardCommonSense()
                    SEQUENCE_ALIGHT_COMPOSITION -> runAlightComposition()
                    SEQUENCE_LUNCH_MALIN -> runNormalDeckSequence(MALIN_DECK_NAME, Phase.LUNCH)
                    SEQUENCE_DINNER_COMPUTER_COMMON ->
                        runNormalDeckSequence(COMPUTER_COMMON_DECK_NAME, Phase.DINNER)
                    SEQUENCE_MEDITATION -> runMeditation()
                }
            } catch (e: Exception) {
                Timber.e(e, "Shadow sequence failed")
                fail(R.string.shadow_intent_failed)
            }
        }
    }

    private suspend fun runLeaveSequence() {
        val every = resolveFilteredDeck(EVERY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        val daily = resolveFilteredDeck(DAILY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        everyDeckId = every
        dailyDeckId = daily

        val today = state.today()
        if (state.lastEntryDate() != today) {
            // On a new day both rounds are rebuilt from their canonical search,
            // regardless of any cards left over from yesterday.
            manager.rebuildForSequence(every, fresh = true)
            manager.rebuildForSequence(daily, fresh = true)
            state.setLastEntryDate(today)
            state.setDailyCompletedDate(null)
        }

        if (cardCount(every) == 0) {
            manager.rebuildForSequence(every, fresh = false)
        }
        if (cardCount(every) > 0) {
            startReview(Phase.EVERY, every)
        } else {
            startDaily(today)
        }
    }

    private suspend fun startDaily(today: String) {
        val daily = dailyDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (cardCount(daily) > 0) {
            startReview(Phase.DAILY, daily)
            return
        }
        if (state.dailyCompletedDate() == today) {
            afterDaily()
            return
        }

        manager.rebuildForSequence(daily, fresh = false)
        if (cardCount(daily) > 0) {
            startReview(Phase.DAILY, daily)
        } else {
            state.setDailyCompletedDate(today)
            afterDaily()
        }
    }

    private suspend fun afterDaily() {
        if (arriveHome) {
            startFamilyEveryday()
        } else {
            finish()
        }
    }

    private suspend fun startFamilyEveryday() {
        val deck = resolveFilteredDeck(FAMILY_EVERYDAY_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        if (cardCount(deck) == 0) {
            manager.autoRebuild(deck)
        }
        if (cardCount(deck) > 0) {
            startReview(Phase.FAMILY_EVERYDAY, deck)
        } else {
            startFamily()
        }
    }

    private suspend fun startFamily() {
        val deck = resolveDeck(FAMILY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        val available =
            withCol {
                decks.select(deck)
                currentDeckStudyState().availability == StudyAvailability.CardsAvailable
            }
        if (available) {
            startReview(Phase.FAMILY, deck)
        } else {
            finish()
        }
    }

    private suspend fun runBedtime() {
        bedtimeDeckId = resolveFilteredDeck(BEDTIME_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        heartSutraDeckId = resolveFilteredDeck(HEART_SUTRA_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        startBedtime()
    }

    private suspend fun startBedtime() {
        val deck = bedtimeDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        manager.autoRebuild(deck)
        if (cardCount(deck) > 0) {
            startReview(Phase.BEDTIME, deck)
        } else {
            startHeartSutra()
        }
    }

    private suspend fun startHeartSutra() {
        val deck = heartSutraDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        manager.autoRebuild(deck)
        if (cardCount(deck) > 0) {
            startReview(Phase.HEART_SUTRA, deck)
        } else {
            finish()
        }
    }

    private suspend fun runBoardCommonSense() {
        val deck = resolveDeck(COMMON_SENSE_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        ShadowRoundUi.prepareNormalDeckForReview(this, deck)
        val available =
            withCol {
                decks.select(deck)
                currentDeckStudyState().availability == StudyAvailability.CardsAvailable
            }
        if (available) {
            startReview(Phase.BOARD, deck)
        } else {
            finish()
        }
    }

    private suspend fun runNormalDeckSequence(
        deckName: String,
        reviewPhase: Phase,
    ) {
        val deck = resolveDeck(deckName) ?: return fail(R.string.shadow_intent_deck_missing)
        ShadowRoundUi.prepareNormalDeckForReview(this, deck)
        val available =
            withCol {
                decks.select(deck)
                currentDeckStudyState().availability == StudyAvailability.CardsAvailable
            }
        if (available) {
            startReview(reviewPhase, deck)
        } else {
            finish()
        }
    }

    private suspend fun runAlightComposition() {
        val deck = resolveFilteredDeck(COMPOSITION_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        manager.autoRebuild(deck)
        if (cardCount(deck) > 0) {
            startReview(Phase.ALIGHT, deck)
        } else {
            finish()
        }
    }

    private suspend fun runMeditation() {
        startMeditationCore()
    }

    private suspend fun startMeditationCore() {
        val deck = resolveFilteredDeck(MEDITATION_CORE_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        if (manager.prepareDeckForReview(deck).ready) {
            startReview(Phase.MEDITATION_CORE, deck)
        } else {
            startMeditationMain()
        }
    }

    private suspend fun startMeditationMain() {
        val deck = resolveFilteredDeck(MEDITATION_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        if (manager.prepareDeckForReview(deck).ready) {
            startReview(Phase.MEDITATION_MAIN, deck)
        } else {
            finish()
        }
    }

    private suspend fun runMixedCycle() {
        val decks =
            cycleDeckNames.map { name ->
                resolveDeck(name) ?: return fail(R.string.shadow_intent_deck_missing)
            }
        cycleDeckIds = decks
        cycleIndex = state.nextDeckIndex().coerceIn(decks.indices)
        startCycleAt(cycleIndex)
    }

    private suspend fun startCycleAt(startIndex: Int) {
        if (cycleDeckIds.isEmpty()) return fail(R.string.shadow_intent_deck_missing)
        var index = startIndex.mod(cycleDeckIds.size)

        repeat(cycleDeckIds.size) {
            val deckId = cycleDeckIds[index]
            val available =
                withCol {
                    val filtered = decks.isFiltered(deckId)
                    decks.select(deckId)
                    if (filtered) {
                        true
                    } else {
                        currentDeckStudyState().availability == StudyAvailability.CardsAvailable
                    }
                }
            val ready =
                when {
                    !available -> false
                    else -> {
                        val filtered = withCol { decks.isFiltered(deckId) }
                        if (filtered) {
                            // Always use the existing rebuild path before a filtered deck.
                            manager.autoRebuild(deckId)
                        } else {
                            true
                        }
                    }
                }
            if (ready && cardCount(deckId) > 0) {
                cycleIndex = index
                state.setNextDeckIndex(index)
                startReview(Phase.CYCLE, deckId, oneCard = true)
                return
            }

            index = (index + 1) % cycleDeckIds.size
            state.setNextDeckIndex(index)
        }
        // All decks were empty even after rebuilds.
        finish()
    }

    private suspend fun startReview(
        reviewPhase: Phase,
        deckId: DeckId,
        oneCard: Boolean = false,
    ) {
        phase = reviewPhase
        activeDeckId = deckId
        withCol { decks.select(deckId) }
        val intent =
            if (oneCard) {
                Intent(this, Reviewer::class.java).apply {
                    putExtra(Reviewer.EXTRA_FINISH_AFTER_ONE_CARD, true)
                }
            } else {
                Reviewer.getIntent(this)
            }
        reviewLauncher.launch(intent)
    }

    private fun onReviewFinished(
        resultCode: Int,
        data: Intent?,
    ) {
        if (phase == Phase.CYCLE) {
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode == RESULT_OK && answeredCardId != 0L) {
                val next = (cycleIndex + 1) % cycleDeckIds.size
                state.setNextDeckIndex(next)
                launchCatchingTask { startCycleAt(next) }
            } else {
                // Backing out without answering keeps the current deck for next time.
                finish()
            }
            return
        }

        if (phase == Phase.MEDITATION_CORE) {
            val deckId = activeDeckId ?: return finish()
            launchCatchingTask {
                if (manager.hasCards(deckId)) {
                    finish()
                } else {
                    startMeditationMain()
                }
            }
            return
        }
        if (phase == Phase.MEDITATION_MAIN) {
            finish()
            return
        }

        val deckId = activeDeckId ?: return finish()
        launchCatchingTask {
            if (phase == Phase.FAMILY || phase == Phase.BOARD || phase == Phase.ALIGHT ||
                phase == Phase.LUNCH || phase == Phase.DINNER
            ) {
                finish()
                return@launchCatchingTask
            }
            val remaining = withCol { ShadowRoundEngine.cardCount(this, deckId) }
            if (remaining > 0) {
                // The user left the reviewer before finishing; do not skip ahead.
                finish()
                return@launchCatchingTask
            }
            when (phase) {
                Phase.EVERY -> startDaily(state.today())
                Phase.DAILY -> {
                    state.setDailyCompletedDate(state.today())
                    afterDaily()
                }
                Phase.FAMILY_EVERYDAY -> startFamily()
                Phase.BEDTIME -> startHeartSutra()
                Phase.HEART_SUTRA -> finish()
                Phase.BOARD -> finish()
                Phase.ALIGHT -> finish()
                Phase.LUNCH -> finish()
                Phase.DINNER -> finish()
                Phase.MEDITATION_CORE -> finish()
                Phase.MEDITATION_MAIN -> finish()
                Phase.NONE -> finish()
                Phase.CYCLE -> finish()
                Phase.FAMILY -> finish()
            }
        }
    }

    private suspend fun resolveFilteredDeck(name: String): DeckId? =
        withCol {
            val deck = decks.byName(name) ?: return@withCol null
            if (!decks.isFiltered(deck.id)) null else deck.id
        }

    private suspend fun resolveDeck(name: String): DeckId? =
        withCol {
            decks.byName(name)?.id
                ?: decks
                    .allNamesAndIds(skipEmptyDefault = false, includeFiltered = true)
                    .firstOrNull { it.name.endsWith("::$name") }
                    ?.id
        }

    private suspend fun cardCount(deckId: DeckId): Int = withCol { ShadowRoundEngine.cardCount(this, deckId) }

    private fun fail(message: Int) {
        showThemedToast(this, getString(message), false)
        finish()
    }

    override fun onDestroy() {
        synchronized(runningLock) {
            running = false
        }
        super.onDestroy()
    }

    private enum class Phase {
        NONE,
        EVERY,
        DAILY,
        FAMILY_EVERYDAY,
        FAMILY,
        BEDTIME,
        HEART_SUTRA,
        BOARD,
        ALIGHT,
        LUNCH,
        DINNER,
        MEDITATION_CORE,
        MEDITATION_MAIN,
        CYCLE,
    }

    companion object {
        const val ACTION_RUN_SEQUENCE = "com.ichi2.anki.shadow.action.RUN_SEQUENCE"
        const val EXTRA_SEQUENCE = "sequence"
        const val SEQUENCE_LEAVE_EVERY_THEN_DAILY = "leave_every_then_daily"
        const val SEQUENCE_MIXED_DECKS_CYCLE = "mixed_decks_cycle"
        const val SEQUENCE_ARRIVE_HOME = "arrive_home"
        const val SEQUENCE_BEDTIME = "bedtime"
        const val SEQUENCE_BOARD_COMMON_SENSE = "board_common_sense"
        const val SEQUENCE_ALIGHT_COMPOSITION = "alight_composition"
        const val SEQUENCE_LUNCH_MALIN = "lunch_malin"
        const val SEQUENCE_DINNER_COMPUTER_COMMON = "dinner_computer_common"
        const val SEQUENCE_MEDITATION = "meditation"

        // Exact names, including the parent deck and emoji.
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
        const val MEDITATION_CORE_DECK_NAME = "💗佛法::入定核心"
        const val MEDITATION_DECK_NAME = "💗佛法::入定"

        val cycleDeckNames =
            listOf(
                "💗自我提升::1杂项(乱序)",
                "💗自我提升::2杂项(乱序)核心",
                "💗自我提升::3习惯",
                "💗自我提升::3习惯(核心)",
                "💗自我提升::忏悔",
                "AI::Agent开发",
                "Computer Common",
            )

        private val runningLock = Any()
        private var running = false
    }
}
