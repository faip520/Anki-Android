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
import com.ichi2.anki.R
import com.ichi2.anki.Reviewer
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.launchCatchingTask
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.shadow.ShadowLog
import com.ichi2.anki.shadow.ShadowSequenceUi
import com.ichi2.anki.shadow.intent.ShadowIntentMaterializer
import com.ichi2.anki.shadow.intent.ShadowIntentSpec
import com.ichi2.anki.shadow.intent.ShadowIntentStore
import com.ichi2.anki.shadow.intent.ShadowRebuildPolicy
import com.ichi2.anki.shadow.intent.resolveStepDeck
import kotlinx.coroutines.Job
import timber.log.Timber

/**
 * Small, exported entry point used by other apps to start one of the known
 * Shadow review sequences. It has no visible content of its own.
 */
class ShadowIntentActivity : AnkiActivity() {
    private lateinit var state: ShadowSequenceStateStore
    private lateinit var sequenceUi: ShadowSequenceUi
    private var everyDeckId: DeckId? = null
    private var dailyDeckId: DeckId? = null
    private var leaveEveryRemaining = 0
    private var leaveEveryEmpty = false
    private var phase = Phase.NONE
    private var activeDeckId: DeckId? = null
    private var cycleDeckIds: List<DeckId> = emptyList()
    private var cycleIndex = 0
    private val cycleUnavailable = mutableSetOf<DeckId>()
    private var arriveEverydayId: DeckId? = null
    private var arriveFamilyId: DeckId? = null
    private var arriveEveryRemaining = 0
    private var arriveEveryEmpty = false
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
    private var meditationCoreId: DeckId? = null
    private var meditationMainId: DeckId? = null
    private var meditationCoreRemaining = 0
    private var meditationCoreEmpty = false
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
    private var restartAfterDestroy: Intent? = null
    private var customSpec: ShadowIntentSpec? = null
    private var customDecks: List<DeckId?> = emptyList()
    private var customPlan: List<Int> = emptyList()
    private var customRebuildPolicies: List<ShadowRebuildPolicy> = emptyList()
    private var customRebuildKeys: List<String> = emptyList()
    private var customRemaining: MutableList<Int> = mutableListOf()
    private var customStepIndex = 0
    private var customFullStep = false
    private var customRoundHadProgress = false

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
        if (isFinishing || isDestroyed) {
            // A finishing instance can never resume. Re-deliver the intent to a
            // fresh instance after this one has released the running guard.
            ShadowLog.w(ShadowLog.TAG, "ShadowIntentActivity restarting after destroy")
            restartAfterDestroy =
                Intent(intent).setClass(this, ShadowIntentActivity::class.java)
            return
        }
        pendingSequenceIntent = intent
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            pendingSequenceIntent = null
            handleSequence(intent)
        }
    }

    private fun handleSequence(intent: Intent?) {
        val requestedSequence = intent?.getStringExtra(EXTRA_SEQUENCE)
        ShadowLog.i(ShadowLog.TAG, "handleSequence action=${intent?.action} sequence=$requestedSequence")
        val store = ShadowIntentStore(this)
        val rawSpec =
            if (intent?.action == ACTION_RUN_SEQUENCE && requestedSequence != null) {
                store.find(requestedSequence)
            } else {
                null
            }
        if (rawSpec == null) {
            ShadowLog.w(ShadowLog.TAG, "Unknown sequence=$requestedSequence")
            fail(R.string.shadow_intent_unknown)
            return
        }

        state = ShadowSequenceStateStore(this)
        sequenceUi = ShadowSequenceUi(this)
        sequenceJob =
            launchCatchingTask {
                try {
                    val spec = ShadowIntentMaterializer.materialize(rawSpec, sequenceUi)
                    if (spec != rawSpec) {
                        store.upsert(spec, rawSpec.sequence)
                    }
                    startConfiguredSequence(spec)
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
        arriveEverydayId = null
        arriveFamilyId = null
        arriveEveryRemaining = 0
        arriveEveryEmpty = false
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
        meditationCoreId = null
        meditationMainId = null
        meditationCoreRemaining = 0
        meditationCoreEmpty = false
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
        customSpec = null
        customDecks = emptyList()
        customPlan = emptyList()
        customRebuildPolicies = emptyList()
        customRebuildKeys = emptyList()
        customRemaining = mutableListOf()
        customStepIndex = 0
        customFullStep = false
        customRoundHadProgress = false
    }

    private suspend fun runLeaveSequence() {
        everyDeckId = sequenceUi.resolveFilteredDeck(EVERY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        dailyDeckId = sequenceUi.resolveFilteredDeck(DAILY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        startLeaveEveryBatch()
    }

    private suspend fun startLeaveEveryBatch() {
        val every = everyDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        leaveEveryRemaining = ShadowSequenceCatalog.LEAVE_EVERY_BATCH
        leaveEveryEmpty = false
        if (!sequenceUi.prepare(every)) {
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
        if (!sequenceUi.hasCards(every)) {
            leaveEveryEmpty = true
            startLeaveDaily()
            return
        }
        leaveEveryRemaining--
        startReview(Phase.EVERY, every, oneCard = true)
    }

    private suspend fun startLeaveDaily() {
        val daily = dailyDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (!sequenceUi.prepare(daily)) {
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
        arriveEverydayId = sequenceUi.resolveFilteredDeck(FAMILY_EVERYDAY_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        arriveFamilyId = sequenceUi.resolveDeck(FAMILY_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        startArriveEveryBatch()
    }

    private suspend fun startArriveEveryBatch() {
        arriveEveryRemaining = ShadowSequenceCatalog.ARRIVE_EVERY_BATCH
        arriveEveryEmpty = false
        startNextArriveEvery()
    }

    private suspend fun startNextArriveEvery() {
        if (arriveEveryRemaining <= 0) {
            startArriveFamily()
            return
        }
        val deck = arriveEverydayId ?: return fail(R.string.shadow_intent_deck_missing)
        if (!sequenceUi.isUsable(deck)) {
            arriveEveryEmpty = true
            startArriveFamily()
            return
        }
        arriveEveryRemaining--
        startReview(Phase.FAMILY_EVERYDAY, deck, oneCard = true)
    }

    private suspend fun startArriveFamily() {
        val deck = arriveFamilyId ?: return fail(R.string.shadow_intent_deck_missing)
        if (sequenceUi.isUsable(deck)) {
            startReview(Phase.FAMILY, deck, oneCard = true)
        } else if (arriveEveryEmpty) {
            finish()
        } else {
            startArriveEveryBatch()
        }
    }

    private suspend fun runBedtime() {
        bedtimeDeckId = sequenceUi.resolveFilteredDeck(BEDTIME_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        heartSutraDeckId = sequenceUi.resolveFilteredDeck(HEART_SUTRA_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        startBedtime()
    }

    private suspend fun startBedtime() {
        val deck = bedtimeDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (sequenceUi.prepare(deck)) {
            startReview(Phase.BEDTIME, deck)
        } else {
            startHeartSutra()
        }
    }

    private suspend fun startHeartSutra() {
        val deck = heartSutraDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (sequenceUi.prepare(deck)) {
            startReview(Phase.HEART_SUTRA, deck)
        } else {
            finish()
        }
    }

    private suspend fun runBoardCommonSense() {
        val child = sequenceUi.resolveFirstFilteredChild(COMMON_SENSE_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        val normal = sequenceUi.resolveDeck(COMMON_SENSE_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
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
        if (!sequenceUi.isUsable(child)) {
            boardChildEmpty = true
            startBoardNormal()
            return
        }
        boardChildRemaining--
        startReview(Phase.BOARD_CHILD, child, oneCard = true)
    }

    private suspend fun startBoardNormal() {
        val normal = boardNormalDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (sequenceUi.isUsable(normal)) {
            startReview(Phase.BOARD_NORMAL, normal, oneCard = true)
        } else if (boardChildEmpty) {
            finish()
        } else {
            startBoardChildBatch()
        }
    }

    private suspend fun runLunchCycle() {
        val child = sequenceUi.resolveFirstFilteredChild(LUNCH_PARENT_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        val normal = sequenceUi.resolveDeck(MALIN_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        lunchChildDeckId = child
        lunchNormalDeckId = normal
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
        if (!sequenceUi.isUsable(child)) {
            lunchChildEmpty = true
            startLunchNormal()
            return
        }
        lunchChildRemaining--
        startReview(Phase.LUNCH_CHILD, child, oneCard = true)
    }

    private suspend fun startLunchNormal() {
        val normal = lunchNormalDeckId ?: return fail(R.string.shadow_intent_deck_missing)
        if (sequenceUi.isUsable(normal)) {
            startReview(Phase.LUNCH_NORMAL, normal, oneCard = true)
        } else if (lunchChildEmpty) {
            finish()
        } else {
            startLunchChildBatch()
        }
    }

    private suspend fun runDinnerCycle() {
        val decks =
            ShadowSequenceCatalog.DINNER_DECKS.map { name -> sequenceUi.resolveDeck(name) ?: return failNamed(name) }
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
            if (sequenceUi.isUsable(deckId)) {
                dinnerIndex = index
                startReview(Phase.DINNER, deckId, oneCard = true)
                return
            }
        }
        finish()
    }

    private suspend fun runAlightComposition() {
        val deck = sequenceUi.resolveFilteredDeck(COMPOSITION_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        if (sequenceUi.prepare(deck)) {
            startReview(Phase.ALIGHT, deck)
        } else {
            finish()
        }
    }

    private suspend fun runMeditation() {
        meditationCoreId = sequenceUi.resolveFilteredDeck(MEDITATION_CORE_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        meditationMainId = sequenceUi.resolveDeck(MEDITATION_DECK_NAME) ?: return fail(R.string.shadow_intent_deck_missing)
        startMeditationCoreBatch()
    }

    private suspend fun startMeditationCoreBatch() {
        meditationCoreRemaining = ShadowSequenceCatalog.MEDITATION_CORE_BATCH
        meditationCoreEmpty = false
        startNextMeditationCore()
    }

    private suspend fun startNextMeditationCore() {
        if (meditationCoreRemaining <= 0) {
            startMeditationMain()
            return
        }
        val deck = meditationCoreId ?: return fail(R.string.shadow_intent_deck_missing)
        if (!sequenceUi.isUsable(deck)) {
            meditationCoreEmpty = true
            startMeditationMain()
            return
        }
        meditationCoreRemaining--
        startReview(Phase.MEDITATION_CORE, deck, oneCard = true)
    }

    private suspend fun startMeditationMain() {
        val deck = meditationMainId ?: return fail(R.string.shadow_intent_deck_missing)
        if (sequenceUi.isUsable(deck)) {
            startReview(Phase.MEDITATION_MAIN, deck, oneCard = true)
        } else if (meditationCoreEmpty) {
            finish()
        } else {
            startMeditationCoreBatch()
        }
    }

    private suspend fun runMorningCycle() {
        ShadowLog.i(ShadowLog.TAG, "morning:start")
        val deckIds =
            MORNING_DECK_NAMES.map { name ->
                sequenceUi.resolveDeck(name) ?: return fail(R.string.shadow_intent_deck_missing)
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
        val ready = sequenceUi.isUsable(deckId)
        ShadowLog.i(
            ShadowLog.TAG,
            "morning:stage index=$startIndex deck=$deckId ready=$ready limit=${morningLimits[startIndex]}",
        )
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
        val ready = sequenceUi.hasCards(deckId)
        if (!ready) {
            startMorningStage(morningIndex + 1)
        } else {
            startReview(Phase.MORNING, deckId, oneCard = true)
        }
    }

    private suspend fun runMixedCycle() {
        val decks =
            ShadowSequenceCatalog.MIXED_DECKS.map { name ->
                sequenceUi.resolveDeck(name) ?: return fail(R.string.shadow_intent_deck_missing)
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
            if (sequenceUi.isUsable(deckId)) {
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

    private suspend fun startConfiguredSequence(spec: ShadowIntentSpec) {
        if (spec.steps.isEmpty()) {
            ShadowLog.w(ShadowLog.TAG, "configured intent has no steps sequence=${spec.sequence}")
            finish()
            return
        }
        customSpec = spec
        customDecks = spec.steps.map { sequenceUi.resolveStepDeck(it) }
        customPlan = spec.steps.map { it.count.coerceAtLeast(0) }
        val resolvedDecks = customDecks.filterNotNull()
        if (resolvedDecks.size != resolvedDecks.toSet().size) {
            ShadowLog.w(ShadowLog.TAG, "configured intent resolves duplicate decks sequence=${spec.sequence}")
            fail(R.string.shadow_intent_duplicate_deck)
            return
        }
        customRebuildPolicies = spec.steps.map { it.rebuildPolicy }
        customRebuildKeys =
            spec.steps.map { step ->
                val deckKey =
                    when {
                        step.deckId != 0L -> "deck:${step.deckId}"
                        step.parentDeckId != 0L -> "parent:${step.parentDeckId}:${step.dynamicKind}"
                        else -> "ref:${step.deckRef}"
                    }
                "${spec.sequence}|$deckKey"
            }
        if (customRebuildKeys.size != customRebuildKeys.toSet().size) {
            ShadowLog.w(ShadowLog.TAG, "configured intent has duplicate decks sequence=${spec.sequence}")
            fail(R.string.shadow_intent_duplicate_deck)
            return
        }
        ShadowLog.i(
            ShadowLog.TAG,
            "custom:start sequence=${spec.sequence} repeat=${spec.repeat} steps=${spec.steps.size}",
        )
        startCustomRound()
    }

    private suspend fun startCustomRound() {
        val spec = customSpec ?: return finish()
        customRemaining = customPlan.map { if (it == 0) -1 else it }.toMutableList()
        customStepIndex = 0
        customRoundHadProgress = false
        ShadowLog.i(
            ShadowLog.TAG,
            "custom:round sequence=${spec.sequence} plan=$customPlan",
        )
        startNextCustomReview()
    }

    private suspend fun startNextCustomReview() {
        val spec = customSpec ?: return finish()
        if (customDecks.isEmpty() || customPlan.isEmpty()) return finish()

        while (customStepIndex < customDecks.size) {
            val index = customStepIndex
            val count = customPlan[index]
            if (count == 0 && customRemaining[index] == 0) {
                customStepIndex++
                continue
            }
            val deckId = customDecks[index]
            if (deckId == null ||
                !sequenceUi.isUsable(
                    deckId,
                    customRebuildPolicies.getOrElse(index) { ShadowRebuildPolicy.NONE },
                    customRebuildKeys.getOrElse(index) { "" },
                )
            ) {
                customRemaining[index] = 0
                customStepIndex++
                continue
            }
            customFullStep = count == 0
            customRoundHadProgress = true
            startReview(Phase.CUSTOM, deckId, oneCard = count > 0)
            return
        }
        finishCustomRound()
    }

    private fun finishCustomRound() {
        val spec = customSpec ?: return finish()
        ShadowLog.i(
            ShadowLog.TAG,
            "custom:roundDone sequence=${spec.sequence} progress=$customRoundHadProgress",
        )
        if (!spec.repeat || !customRoundHadProgress) {
            finish()
        } else {
            launchCatchingTask { startCustomRound() }
        }
    }

    private fun onCustomReviewFinished(
        resultCode: Int,
        data: Intent?,
    ) {
        if (customSpec == null || customStepIndex !in customRemaining.indices) return finish()
        if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
            ShadowLog.i(ShadowLog.TAG, "custom:noMore step=$customStepIndex deck=$activeDeckId")
            markActiveUnavailable()
            customRemaining[customStepIndex] = 0
            advanceCustomStep()
            return
        }
        val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
        if (resultCode != RESULT_OK || (!customFullStep && answeredCardId == 0L)) {
            finish()
            return
        }
        if (customFullStep) {
            customRemaining[customStepIndex] = 0
        } else {
            customRemaining[customStepIndex] = (customRemaining[customStepIndex] - 1).coerceAtLeast(0)
        }
        advanceCustomStep()
    }

    private fun advanceCustomStep() {
        if (customRemaining[customStepIndex] <= 0) {
            customStepIndex++
        }
        launchCatchingTask { startNextCustomReview() }
    }

    private fun markActiveUnavailable() {
        activeDeckId?.let(sequenceUi::markUnavailable)
    }

    private suspend fun startReview(
        reviewPhase: Phase,
        deckId: DeckId,
        oneCard: Boolean = false,
    ) {
        phase = reviewPhase
        activeDeckId = deckId
        sequenceUi.selectDeck(deckId)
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
        if (phase == Phase.CUSTOM) {
            onCustomReviewFinished(resultCode, data)
            return
        }
        if (phase == Phase.EVERY) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "leave:everyNoMore -> daily")
                markActiveUnavailable()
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
                markActiveUnavailable()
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

        if (phase == Phase.FAMILY_EVERYDAY) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "arrive:everyNoMore -> family")
                sequenceUi.markUnavailable(activeDeckId ?: 0L)
                arriveEveryEmpty = true
                launchCatchingTask { startArriveFamily() }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask {
                if (arriveEveryRemaining > 0) {
                    startNextArriveEvery()
                } else {
                    startArriveFamily()
                }
            }
            return
        }
        if (phase == Phase.FAMILY) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "arrive:familyNoMore everyEmpty=$arriveEveryEmpty")
                sequenceUi.markUnavailable(activeDeckId ?: 0L)
                launchCatchingTask {
                    if (arriveEveryEmpty) finish() else startArriveEveryBatch()
                }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask { startArriveEveryBatch() }
            return
        }

        if (phase == Phase.BOARD_CHILD) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "board:childNoMore -> normal")
                markActiveUnavailable()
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
                markActiveUnavailable()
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
                markActiveUnavailable()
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
                markActiveUnavailable()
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
                markActiveUnavailable()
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
                markActiveUnavailable()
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
                markActiveUnavailable()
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
                markActiveUnavailable()
                meditationCoreEmpty = true
                launchCatchingTask { startMeditationMain() }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask {
                if (meditationCoreRemaining > 0) {
                    startNextMeditationCore()
                } else {
                    startMeditationMain()
                }
            }
            return
        }
        if (phase == Phase.MEDITATION_MAIN) {
            if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
                ShadowLog.i(ShadowLog.TAG, "meditation:mainNoMore coreEmpty=$meditationCoreEmpty")
                markActiveUnavailable()
                launchCatchingTask {
                    if (meditationCoreEmpty) finish() else startMeditationCoreBatch()
                }
                return
            }
            val answeredCardId = data?.getLongExtra(Reviewer.EXTRA_ANSWERED_CARD_ID, 0L) ?: 0L
            if (resultCode != RESULT_OK || answeredCardId == 0L) {
                finish()
                return
            }
            launchCatchingTask { startMeditationCoreBatch() }
            return
        }

        if (resultCode == AbstractFlashcardViewer.RESULT_NO_MORE_CARDS) {
            ShadowLog.i(ShadowLog.TAG, "fullReview:noMore phase=$phase")
            markActiveUnavailable()
            when (phase) {
                Phase.FAMILY_EVERYDAY -> finish()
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
            if (sequenceUi.hasCards(deckId)) {
                // The user left the reviewer before finishing; do not skip ahead.
                finish()
                return@launchCatchingTask
            }
            when (phase) {
                Phase.EVERY -> finish()
                Phase.DAILY -> finish()
                Phase.FAMILY_EVERYDAY -> finish()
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
                Phase.CUSTOM -> finish()
                Phase.CYCLE -> finish()
                Phase.FAMILY -> finish()
            }
        }
    }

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
        val restart = restartAfterDestroy
        restartAfterDestroy = null
        super.onDestroy()
        if (restart != null) {
            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            runCatching {
                applicationContext.startActivity(restart)
            }.onFailure { ShadowLog.e(ShadowLog.TAG, "failed to restart intent", it) }
        }
    }

    private enum class Phase {
        NONE,
        CUSTOM,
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

        private val runningLock = Any()
        private var running = false
    }
}
