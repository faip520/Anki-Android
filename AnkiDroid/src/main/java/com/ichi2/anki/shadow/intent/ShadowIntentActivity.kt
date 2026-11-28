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
import com.ichi2.anki.shadow.ShadowRoundManager
import com.ichi2.anki.shadow.ShadowRoundUi
import com.ichi2.anki.study.StudyAvailability
import com.ichi2.anki.study.currentDeckStudyState
import kotlinx.coroutines.Job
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
    private var lunchChildDeckId: DeckId? = null
    private var lunchNormalDeckId: DeckId? = null
    private var lunchChildRemaining = 0
    private var lunchChildEmpty = false
    private var dinnerDeckIds: List<DeckId> = emptyList()
    private var dinnerIndex = 0
    private var sequenceJob: Job? = null
    private var ownsRunning = false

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
            ownsRunning = true
        }
        handleSequence(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sequenceJob?.cancel()
        sequenceJob = null
        resetSequenceState()
        handleSequence(intent)
    }

    private fun handleSequence(intent: Intent?) {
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
        sequenceJob =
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
                        SEQUENCE_LUNCH_MALIN -> runLunchCycle()
                        SEQUENCE_DINNER_COMPUTER_COMMON -> runDinnerCycle()
                        SEQUENCE_MEDITATION -> runMeditation()
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Shadow sequence failed")
                    fail(R.string.shadow_intent_failed)
                }
            }
    }

    private fun resetSequenceState() {
        phase = Phase.NONE
        activeDeckId = null
        everyDeckId = null
        dailyDeckId = null
        bedtimeDeckId = null
        heartSutraDeckId = null
        lunchChildDeckId = null
        lunchNormalDeckId = null
        lunchChildRemaining = 0
        lunchChildEmpty = false
        dinnerDeckIds = emptyList()
        dinnerIndex = 0
        cycleDeckIds = emptyList()
        cycleIndex = 0
        arriveHome = false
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
            ShadowRoundUi.prepareFilteredDeckForReview(this, every, forceFullRebuild = true)
            ShadowRoundUi.prepareFilteredDeckForReview(this, daily, forceFullRebuild = true)
            state.setLastEntryDate(today)
            state.setDailyCompletedDate(null)
        }

        if (ShadowRoundUi.prepareFilteredDeckForReview(this, every)) {
            startReview(Phase.EVERY, every)
        } else {
            startDaily(today)
        }
    }

    private suspend fun startDaily(today: String) {
        val daily = dailyDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (manager.hasCards(daily)) {
            if (ShadowRoundUi.prepareFilteredDeckForReview(this, daily)) {
                startReview(Phase.DAILY, daily)
            } else {
                afterDaily()
            }
            return
        }
        if (state.dailyCompletedDate() == today) {
            afterDaily()
            return
        }

        if (ShadowRoundUi.prepareFilteredDeckForReview(this, daily)) {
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
        if (ShadowRoundUi.prepareFilteredDeckForReview(this, deck)) {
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
        if (ShadowRoundUi.prepareFilteredDeckForReview(this, deck)) {
            startReview(Phase.BEDTIME, deck)
        } else {
            startHeartSutra()
        }
    }

    private suspend fun startHeartSutra() {
        val deck = heartSutraDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (ShadowRoundUi.prepareFilteredDeckForReview(this, deck)) {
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

    private suspend fun runLunchCycle() {
        val child = resolveFirstFilteredChild(LUNCH_PARENT_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        val normal = resolveDeck(MALIN_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        lunchChildDeckId = child
        lunchNormalDeckId = normal
        ShadowRoundUi.prepareNormalDeckForReview(this, normal)
        startLunchChildBatch()
    }

    private suspend fun startLunchChildBatch() {
        lunchChildRemaining = 3
        lunchChildEmpty = false
        startNextLunchChild()
    }

    private suspend fun startNextLunchChild() {
        if (lunchChildRemaining <= 0) {
            startLunchNormal()
            return
        }
        val child = lunchChildDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (!ShadowRoundUi.prepareFilteredDeckForReview(this, child)) {
            lunchChildEmpty = true
            startLunchNormal()
            return
        }
        lunchChildRemaining--
        startReview(Phase.LUNCH_CHILD, child, oneCard = true)
    }

    private suspend fun startLunchNormal() {
        val normal = lunchNormalDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        val available =
            withCol {
                decks.select(normal)
                currentDeckStudyState().availability == StudyAvailability.CardsAvailable
            }
        if (available) {
            startReview(Phase.LUNCH_NORMAL, normal, oneCard = true)
        } else if (lunchChildEmpty) {
            finish()
        } else {
            startLunchChildBatch()
        }
    }

    private suspend fun runDinnerCycle() {
        val decks =
            listOf(
                COMPUTER_COMMON_DECK_NAME,
                HOT100_DECK_NAME,
            ).map { name -> resolveDeck(name) ?: return fail(R.string.shadow_intent_deck_missing) }
        dinnerDeckIds = decks
        startDinnerTurn(0)
    }

    private suspend fun startDinnerTurn(startIndex: Int) {
        if (dinnerDeckIds.isEmpty()) return finish()
        repeat(dinnerDeckIds.size) { offset ->
            val index = (startIndex + offset) % dinnerDeckIds.size
            val deckId = dinnerDeckIds[index]
            val filtered = withCol { decks.isFiltered(deckId) }
            val ready =
                if (filtered) {
                    ShadowRoundUi.prepareFilteredDeckForReview(this, deckId)
                } else {
                    ShadowRoundUi.prepareNormalDeckForReview(this, deckId)
                    withCol {
                        decks.select(deckId)
                        currentDeckStudyState().availability == StudyAvailability.CardsAvailable
                    }
                }
            if (ready) {
                dinnerIndex = index
                startReview(Phase.DINNER, deckId, oneCard = true)
                return
            }
        }
        finish()
    }

    private suspend fun runAlightComposition() {
        val deck = resolveFilteredDeck(COMPOSITION_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        if (ShadowRoundUi.prepareFilteredDeckForReview(this, deck)) {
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
        if (ShadowRoundUi.prepareFilteredDeckForReview(this, deck)) {
            startReview(Phase.MEDITATION_CORE, deck)
        } else {
            startMeditationMain()
        }
    }

    private suspend fun startMeditationMain() {
        val deck = resolveFilteredDeck(MEDITATION_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        if (ShadowRoundUi.prepareFilteredDeckForReview(this, deck)) {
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
            val filtered = withCol { decks.isFiltered(deckId) }
            val ready =
                if (filtered) {
                    ShadowRoundUi.prepareFilteredDeckForReview(this, deckId)
                } else {
                    withCol {
                        decks.select(deckId)
                        currentDeckStudyState().availability == StudyAvailability.CardsAvailable
                    }
                }
            if (ready) {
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
        if (phase == Phase.NONE) return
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

        if (phase == Phase.LUNCH_CHILD) {
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask {
                if (lunchChildRemaining > 0) {
                    startNextLunchChild()
                } else {
                    startLunchNormal()
                }
            }
            return
        }
        if (phase == Phase.LUNCH_NORMAL) {
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask { startLunchChildBatch() }
            return
        }

        if (phase == Phase.DINNER) {
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            val next = (dinnerIndex + 1) % dinnerDeckIds.size
            launchCatchingTask { startDinnerTurn(next) }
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
                phase == Phase.DINNER
            ) {
                finish()
                return@launchCatchingTask
            }
            if (manager.hasCards(deckId)) {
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
                Phase.LUNCH_CHILD -> finish()
                Phase.LUNCH_NORMAL -> finish()
                Phase.DINNER -> finish()
                Phase.MEDITATION_CORE -> finish()
                Phase.MEDITATION_MAIN -> finish()
                Phase.NONE -> finish()
                Phase.CYCLE -> finish()
                Phase.FAMILY -> finish()
            }
        }
    }

    /**
     * First filtered direct child of [parentName] in the same backend-sorted
     * order used by the deck list. The child is intentionally not hard-coded.
     */
    private suspend fun resolveFirstFilteredChild(parentName: String): DeckId? =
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

    private fun fail(message: Int) {
        showThemedToast(this, getString(message), false)
        finish()
    }

    override fun onDestroy() {
        if (ownsRunning) {
            synchronized(runningLock) {
                running = false
            }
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
        LUNCH_CHILD,
        LUNCH_NORMAL,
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
        const val HOT100_DECK_NAME = "算法::算法Hot100"
        const val MEDITATION_CORE_DECK_NAME = "💗佛法::入定核心"
        const val MEDITATION_DECK_NAME = "💗佛法::入定"
        const val LUNCH_PARENT_DECK_NAME = "💗佛法"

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
