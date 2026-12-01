/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import com.ichi2.anki.AbstractFlashcardViewer
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.Reviewer
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.launchCatchingTask
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.shadow.ShadowLog
import com.ichi2.anki.shadow.ShadowRoundManager
import com.ichi2.anki.shadow.ShadowRoundUi
import com.ichi2.anki.study.StudyAvailability
import com.ichi2.anki.study.currentDeckStudyState
import kotlinx.coroutines.Job
import timber.log.Timber
import java.text.Normalizer
import java.util.Locale

/**
 * Small, exported entry point used by other apps to start one of the known
 * Shadow review sequences. It has no visible content of its own.
 */
class ShadowIntentActivity : AnkiActivity() {
    private lateinit var state: ShadowSequenceStateStore
    private lateinit var manager: ShadowRoundManager
    private var everyDeckId: DeckId? = null
    private var dailyDeckId: DeckId? = null
    private var leaveEveryRemaining = 0
    private var leaveEveryEmpty = false
    private var phase = Phase.NONE
    private var activeDeckId: DeckId? = null
    private var cycleDeckIds: List<DeckId> = emptyList()
    private var cycleIndex = 0
    private val cycleUnavailable = mutableSetOf<DeckId>()
    private var bedtimeDeckId: DeckId? = null
    private var heartSutraDeckId: DeckId? = null
    private var boardChildDeckId: DeckId? = null
    private var boardNormalDeckId: DeckId? = null
    private var boardChildRemaining = 0
    private var boardChildEmpty = false
    private var lunchChildDeckId: DeckId? = null
    private var lunchNormalDeckId: DeckId? = null
    private var lunchChildRemaining = 0
    private var lunchChildEmpty = false
    private var dinnerDeckIds: List<DeckId> = emptyList()
    private var dinnerIndex = 0
    private val dinnerUnavailable = mutableSetOf<DeckId>()
    private var morningDeckIds: List<DeckId> = emptyList()
    private var morningLimits: List<Int> = emptyList()
    private var morningIndex = 0
    private var morningCardsLeft = 0
    private var sequenceJob: Job? = null
    private var ownsRunning = false
    private var pendingSequenceIntent: Intent? = null

    private val reviewLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onReviewFinished(result.resultCode, result.data)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShadowLog.i(ShadowLog.TAG, "ShadowIntentActivity.onCreate")
        if (savedInstanceState != null) return
        synchronized(runningLock) {
            if (running) {
                finish()
                return
            }
            running = true
            ownsRunning = true
        }
        pendingSequenceIntent = intent
    }

    override fun onStart() {
        super.onStart()
        ShadowLog.i(ShadowLog.TAG, "ShadowIntentActivity.onStart")
    }

    override fun onResume() {
        super.onResume()
        ShadowLog.i(ShadowLog.TAG, "ShadowIntentActivity.onResume phase=$phase")
        val pending = pendingSequenceIntent
        if (pending != null) {
            pendingSequenceIntent = null
            ShadowLog.i(ShadowLog.TAG, "ShadowIntentActivity.starting pending sequence")
            handleSequence(pending)
        }
    }

    override fun onStop() {
        ShadowLog.i(ShadowLog.TAG, "ShadowIntentActivity.onStop phase=$phase")
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ShadowLog.i(ShadowLog.TAG, "ShadowIntentActivity.onNewIntent")
        setIntent(intent)
        sequenceJob?.cancel()
        sequenceJob = null
        resetSequenceState()
        ShadowLog.i(
            ShadowLog.TAG,
            "ShadowIntentActivity.onNewIntent finishing=$isFinishing state=${lifecycle.currentState}",
        )
        pendingSequenceIntent = intent
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            pendingSequenceIntent = null
            handleSequence(intent)
        }
    }

    private fun handleSequence(intent: Intent?) {
        val requestedSequence = intent?.getStringExtra(EXTRA_SEQUENCE)
        ShadowLog.i(ShadowLog.TAG, "handleSequence action=${intent?.action} sequence=$requestedSequence")
        if (intent?.action != ACTION_RUN_SEQUENCE ||
            requestedSequence !in ShadowSequenceCatalog.KNOWN_SEQUENCES
        ) {
            ShadowLog.w(ShadowLog.TAG, "Unknown sequence=$requestedSequence")
            fail(R.string.shadow_intent_unknown)
            return
        }

        state = ShadowSequenceStateStore(this)
        manager = ShadowRoundManager(this)
        sequenceJob =
            launchCatchingTask {
                try {
                    when (requestedSequence) {
                        SEQUENCE_LEAVE_EVERY_THEN_DAILY -> runLeaveSequence()
                        SEQUENCE_ARRIVE_HOME -> runArriveHome()
                        SEQUENCE_MIXED_DECKS_CYCLE -> runMixedCycle()
                        SEQUENCE_BEDTIME -> runBedtime()
                        SEQUENCE_BOARD_COMMON_SENSE -> runBoardCommonSense()
                        SEQUENCE_ALIGHT_COMPOSITION -> runAlightComposition()
                        SEQUENCE_LUNCH_MALIN -> runLunchCycle()
                        SEQUENCE_DINNER_COMPUTER_COMMON -> runDinnerCycle()
                        SEQUENCE_MEDITATION -> runMeditation()
                        SEQUENCE_MORNING -> runMorningCycle()
                        else -> {
                            ShadowLog.w(ShadowLog.TAG, "No handler for sequence=$requestedSequence")
                            fail(R.string.shadow_intent_unknown)
                        }
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Shadow sequence failed")
                    ShadowLog.e(ShadowLog.TAG, "sequence failed: ${e.javaClass.name}: ${e.message}", e)
                    fail(R.string.shadow_intent_failed)
                }
            }
    }

    private fun resetSequenceState() {
        phase = Phase.NONE
        activeDeckId = null
        everyDeckId = null
        dailyDeckId = null
        leaveEveryRemaining = 0
        leaveEveryEmpty = false
        bedtimeDeckId = null
        heartSutraDeckId = null
        boardChildDeckId = null
        boardNormalDeckId = null
        boardChildRemaining = 0
        boardChildEmpty = false
        lunchChildDeckId = null
        lunchNormalDeckId = null
        lunchChildRemaining = 0
        lunchChildEmpty = false
        dinnerDeckIds = emptyList()
        dinnerIndex = 0
        dinnerUnavailable.clear()
        morningDeckIds = emptyList()
        morningLimits = emptyList()
        morningIndex = 0
        morningCardsLeft = 0
        cycleDeckIds = emptyList()
        cycleIndex = 0
        cycleUnavailable.clear()
    }

    private suspend fun runLeaveSequence() {
        everyDeckId = resolveFilteredDeck(EVERY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        dailyDeckId = resolveFilteredDeck(DAILY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        startLeaveEveryBatch()
    }

    private suspend fun startLeaveEveryBatch() {
        val every = everyDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        leaveEveryRemaining = ShadowSequenceCatalog.LEAVE_EVERY_BATCH
        leaveEveryEmpty = false
        if (!ShadowRoundUi.prepareFilteredDeckForReview(this, every)) {
            leaveEveryEmpty = true
            startLeaveDaily()
            return
        }
        startNextLeaveEvery()
    }

    private suspend fun startNextLeaveEvery() {
        if (leaveEveryRemaining <= 0) {
            startLeaveDaily()
            return
        }
        val every = everyDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (!manager.hasCards(every)) {
            leaveEveryEmpty = true
            startLeaveDaily()
            return
        }
        leaveEveryRemaining--
        startReview(Phase.EVERY, every, oneCard = true)
    }

    private suspend fun startLeaveDaily() {
        val daily = dailyDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (!ShadowRoundUi.prepareFilteredDeckForReview(this, daily)) {
            if (leaveEveryEmpty) {
                finish()
            } else {
                startLeaveEveryBatch()
            }
            return
        }
        startReview(Phase.DAILY, daily, oneCard = true)
    }

    private suspend fun runArriveHome() {
        startFamilyEveryday()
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
        ShadowRoundUi.prepareNormalDeckForReview(this, deck)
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
        val child = resolveFirstFilteredChild(COMMON_SENSE_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        val normal = resolveDeck(COMMON_SENSE_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        boardChildDeckId = child
        boardNormalDeckId = normal
        startBoardChildBatch()
    }

    private suspend fun startBoardChildBatch() {
        boardChildRemaining = 3
        boardChildEmpty = false
        startNextBoardChild()
    }

    private suspend fun startNextBoardChild() {
        if (boardChildRemaining <= 0) {
            startBoardNormal()
            return
        }
        val child = boardChildDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (!ShadowRoundUi.prepareFilteredDeckForReview(this, child)) {
            boardChildEmpty = true
            startBoardNormal()
            return
        }
        boardChildRemaining--
        startReview(Phase.BOARD_CHILD, child, oneCard = true)
    }

    private suspend fun startBoardNormal() {
        val normal = boardNormalDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        ShadowRoundUi.prepareNormalDeckForReview(this, normal)
        val available =
            withCol {
                decks.select(normal)
                currentDeckStudyState().availability == StudyAvailability.CardsAvailable
            }
        if (available) {
            startReview(Phase.BOARD_NORMAL, normal, oneCard = true)
        } else if (boardChildEmpty) {
            finish()
        } else {
            startBoardChildBatch()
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
            ShadowSequenceCatalog.DINNER_DECKS.map { name -> resolveDeck(name) ?: return failNamed(name) }
        dinnerDeckIds = decks
        dinnerUnavailable.clear()
        startDinnerTurn(0)
    }

    private suspend fun startDinnerTurn(startIndex: Int) {
        if (dinnerDeckIds.isEmpty()) return finish()
        repeat(dinnerDeckIds.size) { offset ->
            val index = (startIndex + offset) % dinnerDeckIds.size
            val deckId = dinnerDeckIds[index]
            if (deckId in dinnerUnavailable) return@repeat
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

    private suspend fun runMorningCycle() {
        ShadowLog.i(ShadowLog.TAG, "morning:start")
        val deckIds =
            MORNING_DECK_NAMES.map { name ->
                resolveDeck(name) ?: return fail(R.string.shadow_intent_deck_missing)
            }
        morningDeckIds = deckIds
        morningLimits = MORNING_CARD_LIMITS
        ShadowLog.i(ShadowLog.TAG, "morning:decks=${deckIds.size} limits=$morningLimits")
        startMorningStage(0)
    }

    private suspend fun startMorningStage(startIndex: Int) {
        if (startIndex >= morningDeckIds.size) {
            finish()
            return
        }
        val deckId = morningDeckIds[startIndex]
        val filtered = withCol { decks.isFiltered(deckId) }
        ShadowLog.i(
            ShadowLog.TAG,
            "morning:stage index=$startIndex deck=$deckId filtered=$filtered limit=${morningLimits[startIndex]}",
        )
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
        ShadowLog.i(ShadowLog.TAG, "morning:stageReady index=$startIndex ready=$ready")
        if (!ready) {
            startMorningStage(startIndex + 1)
            return
        }
        morningIndex = startIndex
        val limit = morningLimits[startIndex]
        if (limit == 0) {
            startReview(Phase.MORNING, deckId)
        } else {
            morningCardsLeft = limit
            startMorningCard(deckId)
        }
    }

    private suspend fun startMorningCard(deckId: DeckId) {
        ShadowLog.i(ShadowLog.TAG, "morning:nextCard deck=$deckId left=$morningCardsLeft")
        if (morningCardsLeft <= 0) {
            startMorningStage(morningIndex + 1)
            return
        }
        val filtered = withCol { decks.isFiltered(deckId) }
        val ready =
            if (filtered) {
                manager.hasCards(deckId)
            } else {
                withCol {
                    decks.select(deckId)
                    currentDeckStudyState().availability == StudyAvailability.CardsAvailable
                }
            }
        if (!ready) {
            startMorningStage(morningIndex + 1)
        } else {
            startReview(Phase.MORNING, deckId, oneCard = true)
        }
    }

    private suspend fun runMixedCycle() {
        val decks =
            cycleDeckNames.map { name ->
                resolveDeck(name) ?: return fail(R.string.shadow_intent_deck_missing)
            }
        cycleDeckIds = decks
        cycleUnavailable.clear()
        cycleIndex = state.nextDeckIndex().coerceIn(decks.indices)
        startCycleAt(cycleIndex)
    }

    private suspend fun startCycleAt(startIndex: Int) {
        if (cycleDeckIds.isEmpty()) return fail(R.string.shadow_intent_deck_missing)
        var index = startIndex.mod(cycleDeckIds.size)

        repeat(cycleDeckIds.size) {
            val deckId = cycleDeckIds[index]
            if (deckId in cycleUnavailable) {
                index = (index + 1) % cycleDeckIds.size
                state.setNextDeckIndex(index)
                return@repeat
            }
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
        ShadowLog.i(
            ShadowLog.TAG,
            "startReview phase=$reviewPhase deck=$deckId oneCard=$oneCard intent=${intent.component}",
        )
        reviewLauncher.launch(intent)
    }

    private fun onReviewFinished(
        resultCode: Int,
        data: Intent?,
    ) {
        ShadowLog.i(ShadowLog.TAG, "onReviewFinished phase=$phase result=$resultCode")
        if (phase == Phase.NONE) return
        if (phase == Phase.EVERY) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "leave:everyNoMore -> daily")
                leaveEveryEmpty = true
                launchCatchingTask { startLeaveDaily() }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask {
                if (leaveEveryRemaining > 0) {
                    startNextLeaveEvery()
                } else {
                    startLeaveDaily()
                }
            }
            return
        }
        if (phase == Phase.DAILY) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "leave:dailyNoMore everyEmpty=$leaveEveryEmpty")
                launchCatchingTask {
                    if (leaveEveryEmpty) {
                        finish()
                    } else {
                        startLeaveEveryBatch()
                    }
                }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask { startLeaveEveryBatch() }
            return
        }

        if (phase == Phase.BOARD_CHILD) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "board:childNoMore -> normal")
                boardChildEmpty = true
                launchCatchingTask { startBoardNormal() }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask {
                if (boardChildRemaining > 0) {
                    startNextBoardChild()
                } else {
                    startBoardNormal()
                }
            }
            return
        }
        if (phase == Phase.BOARD_NORMAL) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "board:normalNoMore childEmpty=$boardChildEmpty")
                launchCatchingTask {
                    if (boardChildEmpty) finish() else startBoardChildBatch()
                }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask { startBoardChildBatch() }
            return
        }

        if (phase == Phase.CYCLE) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "cycle:noMore -> next")
                activeDeckId?.let { cycleUnavailable.add(it) }
                if (cycleDeckIds.isEmpty()) {
                    finish()
                } else {
                    val next = (cycleIndex + 1) % cycleDeckIds.size
                    state.setNextDeckIndex(next)
                    launchCatchingTask { startCycleAt(next) }
                }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode == RESULT_OK && answeredCardId != 0L) {
                cycleUnavailable.clear()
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
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "lunch:childNoMore -> normal")
                lunchChildEmpty = true
                launchCatchingTask { startLunchNormal() }
                return
            }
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
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "lunch:normalNoMore childEmpty=$lunchChildEmpty")
                launchCatchingTask {
                    if (lunchChildEmpty) finish() else startLunchChildBatch()
                }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask { startLunchChildBatch() }
            return
        }

        if (phase == Phase.DINNER) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "dinner:noMore -> next")
                activeDeckId?.let { dinnerUnavailable.add(it) }
                if (dinnerDeckIds.isEmpty()) {
                    finish()
                } else {
                    val next = (dinnerIndex + 1) % dinnerDeckIds.size
                    launchCatchingTask { startDinnerTurn(next) }
                }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            val next = (dinnerIndex + 1) % dinnerDeckIds.size
            dinnerUnavailable.clear()
            launchCatchingTask { startDinnerTurn(next) }
            return
        }

        if (phase == Phase.MORNING) {
            val limit = morningLimits.getOrNull(morningIndex) ?: 0
            if (limit == 0) {
                finish()
                return
            }
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "morning:noMore -> next stage index=$morningIndex")
                launchCatchingTask { startMorningStage(morningIndex + 1) }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            morningCardsLeft--
            launchCatchingTask {
                if (morningCardsLeft > 0) {
                    startMorningCard(morningDeckIds[morningIndex])
                } else {
                    startMorningStage(morningIndex + 1)
                }
            }
            return
        }

        if (phase == Phase.MEDITATION_CORE) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "meditation:coreNoMore -> main")
                launchCatchingTask { startMeditationMain() }
                return
            }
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

        if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
            ShadowLog.i(ShadowLog.TAG, "fullReview:noMore phase=$phase")
            when (phase) {
                Phase.FAMILY_EVERYDAY -> launchCatchingTask { startFamily() }
                Phase.BEDTIME -> launchCatchingTask { startHeartSutra() }
                else -> finish()
            }
            return
        }
        val deckId = activeDeckId ?: return finish()
        launchCatchingTask {
            if (phase == Phase.FAMILY || phase == Phase.ALIGHT || phase == Phase.DINNER) {
                finish()
                return@launchCatchingTask
            }
            if (manager.hasCards(deckId)) {
                // The user left the reviewer before finishing; do not skip ahead.
                finish()
                return@launchCatchingTask
            }
            when (phase) {
                Phase.EVERY -> finish()
                Phase.DAILY -> finish()
                Phase.FAMILY_EVERYDAY -> startFamily()
                Phase.BEDTIME -> startHeartSutra()
                Phase.HEART_SUTRA -> finish()
                Phase.BOARD_CHILD -> finish()
                Phase.BOARD_NORMAL -> finish()
                Phase.ALIGHT -> finish()
                Phase.LUNCH_CHILD -> finish()
                Phase.LUNCH_NORMAL -> finish()
                Phase.DINNER -> finish()
                Phase.MEDITATION_CORE -> finish()
                Phase.MEDITATION_MAIN -> finish()
                Phase.MORNING -> finish()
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

    private fun normalizeDeckName(name: String): String =
        Normalizer
            .normalize(name, Normalizer.Form.NFKC)
            .replace(Regex("\\s+"), "")
            .lowercase(Locale.ROOT)

    private fun fail(message: Int) {
        ShadowLog.e(ShadowLog.TAG, "fail message=$message")
        showThemedToast(this, getString(message), false)
        finish()
    }

    private fun failNamed(name: String) {
        showThemedToast(this, getString(R.string.shadow_intent_deck_missing_named, name), false)
        finish()
    }

    override fun onDestroy() {
        ShadowLog.i(ShadowLog.TAG, "ShadowIntentActivity.onDestroy phase=$phase")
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
        BOARD_CHILD,
        BOARD_NORMAL,
        ALIGHT,
        LUNCH_CHILD,
        LUNCH_NORMAL,
        DINNER,
        MEDITATION_CORE,
        MEDITATION_MAIN,
        MORNING,
        CYCLE,
    }

    companion object {
        const val ACTION_RUN_SEQUENCE = "com.ichi2.anki.shadow.action.RUN_SEQUENCE"
        const val EXTRA_SEQUENCE = "sequence"
        const val SEQUENCE_LEAVE_EVERY_THEN_DAILY = ShadowSequenceCatalog.LEAVE_EVERY_THEN_DAILY
        const val SEQUENCE_MIXED_DECKS_CYCLE = ShadowSequenceCatalog.MIXED_DECKS_CYCLE
        const val SEQUENCE_ARRIVE_HOME = ShadowSequenceCatalog.ARRIVE_HOME
        const val SEQUENCE_BEDTIME = ShadowSequenceCatalog.BEDTIME
        const val SEQUENCE_BOARD_COMMON_SENSE = ShadowSequenceCatalog.BOARD_COMMON_SENSE
        const val SEQUENCE_ALIGHT_COMPOSITION = ShadowSequenceCatalog.ALIGHT_COMPOSITION
        const val SEQUENCE_LUNCH_MALIN = ShadowSequenceCatalog.LUNCH_MALIN
        const val SEQUENCE_DINNER_COMPUTER_COMMON = ShadowSequenceCatalog.DINNER_COMPUTER_COMMON
        const val SEQUENCE_MEDITATION = ShadowSequenceCatalog.MEDITATION
        const val SEQUENCE_MORNING = ShadowSequenceCatalog.MORNING

        // Exact names, including the parent deck and emoji.
        const val EVERY_DECK_NAME = ShadowSequenceCatalog.EVERY_DECK_NAME
        const val DAILY_DECK_NAME = ShadowSequenceCatalog.DAILY_DECK_NAME
        const val FAMILY_EVERYDAY_NAME = ShadowSequenceCatalog.FAMILY_EVERYDAY_NAME
        const val FAMILY_DECK_NAME = ShadowSequenceCatalog.FAMILY_DECK_NAME
        const val BEDTIME_DECK_NAME = ShadowSequenceCatalog.BEDTIME_DECK_NAME
        const val HEART_SUTRA_DECK_NAME = ShadowSequenceCatalog.HEART_SUTRA_DECK_NAME
        const val COMMON_SENSE_DECK_NAME = ShadowSequenceCatalog.COMMON_SENSE_DECK_NAME
        const val COMPOSITION_DECK_NAME = ShadowSequenceCatalog.COMPOSITION_DECK_NAME
        const val MALIN_DECK_NAME = ShadowSequenceCatalog.MALIN_DECK_NAME
        const val COMPUTER_COMMON_DECK_NAME = ShadowSequenceCatalog.COMPUTER_COMMON_DECK_NAME
        const val HOT100_DECK_NAME = ShadowSequenceCatalog.HOT100_DECK_NAME
        const val MEDITATION_CORE_DECK_NAME = ShadowSequenceCatalog.MEDITATION_CORE_DECK_NAME
        const val MEDITATION_DECK_NAME = ShadowSequenceCatalog.MEDITATION_DECK_NAME
        const val LUNCH_PARENT_DECK_NAME = ShadowSequenceCatalog.LUNCH_PARENT_DECK_NAME
        const val MORNING_ROUTINE_DECK_NAME = ShadowSequenceCatalog.MORNING_ROUTINE_DECK_NAME

        val MORNING_DECK_NAMES = ShadowSequenceCatalog.MORNING_DECKS
        val MORNING_CARD_LIMITS = ShadowSequenceCatalog.MORNING_CARD_LIMITS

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
