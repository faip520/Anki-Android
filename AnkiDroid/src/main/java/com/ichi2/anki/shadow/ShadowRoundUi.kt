/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.libanki.DeckId
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** UI glue for the filtered-deck long-press Rebuild/Empty actions. */
object ShadowRoundUi {
    /**
     * Rebuilds [deckId], using its saved preset if there is one.
     *
     * If other filtered decks hold cards which this deck should include, the
     * user can save and empty those decks first.
     */
    suspend fun rebuild(
        activity: FragmentActivity,
        deckId: DeckId,
    ): Boolean {
        val manager = ShadowRoundManager(activity)
        val rebuilt = manager.rebuildForUi(deckId)
        val message = if (rebuilt) R.string.shadow_rebuilt else R.string.shadow_progress_preserved
        showThemedToast(activity, activity.getString(message), false)
        return true
    }

    /**
     * Before opening a regular deck, reclaim cards currently borrowed by filtered
     * decks. The dialog is informational and cannot be cancelled.
     */
    suspend fun prepareNormalDeckForReview(
        activity: FragmentActivity,
        deckId: DeckId,
    ) {
        val conflicts = withCol { ShadowRoundEngine.findNormalDeckConflicts(this, deckId) }
        ShadowLog.i(
            ShadowLog.TAG,
            "prepareNormal deck=$deckId conflicts=${conflicts.size} state=${activity.lifecycle.currentState} finishing=${activity.isFinishing}",
        )
        if (conflicts.isEmpty()) return

        val details = conflicts.joinToString("\n") { "• ${it.deckName}: ${it.cardCount}" }
        ShadowLog.i(ShadowLog.TAG, "prepareNormal deck=$deckId showing conflict dialog")
        suspendCancellableCoroutine { continuation ->
            AlertDialog
                .Builder(activity)
                .setTitle(R.string.shadow_normal_conflicts_title)
                .setMessage(activity.getString(R.string.shadow_normal_conflicts_message, details))
                .setPositiveButton(R.string.shadow_normal_conflicts_ack) { _, _ ->
                    if (continuation.isActive) continuation.resume(Unit)
                }.setCancelable(false)
                .show()
        }

        val manager = ShadowRoundManager(activity)
        conflicts.forEach { conflict -> manager.emptyAndSave(conflict.deckId) }
        showThemedToast(activity, activity.getString(R.string.shadow_normal_conflicts_cleared), false)
    }

    /**
     * Reclaim cards held by other filters before reviewing a filtered deck.
     * The dialog is informational and cannot be cancelled.
     */
    suspend fun prepareFilteredDeckForReview(
        activity: FragmentActivity,
        deckId: DeckId,
        forceFullRebuild: Boolean = false,
    ): Boolean {
        val manager = ShadowRoundManager(activity)
        val conflicts = manager.reviewConflicts(deckId)
        ShadowLog.i(ShadowLog.TAG, "prepareFiltered deck=$deckId conflicts=${conflicts.size}")
        val prompt =
            ShadowConflictPrompt { pending ->
                val details = pending.joinToString("\n") { "• ${it.deckName}: ${it.cardCount}" }
                suspendCancellableCoroutine { continuation ->
                    AlertDialog
                        .Builder(activity)
                        .setTitle(R.string.shadow_filtered_conflicts_title)
                        .setMessage(activity.getString(R.string.shadow_filtered_conflicts_message, details))
                        .setPositiveButton(R.string.shadow_normal_conflicts_ack) { _, _ ->
                            if (continuation.isActive) continuation.resume(Unit)
                        }.setCancelable(false)
                        .show()
                }
            }
        ShadowConflictConfirmation(prompt).confirm(conflicts)
        val ready = manager.prepareDeckForReview(deckId, forceFullRebuild = forceFullRebuild).ready
        ShadowLog.i(ShadowLog.TAG, "prepareFiltered deck=$deckId ready=$ready")
        if (conflicts.isNotEmpty()) {
            showThemedToast(activity, activity.getString(R.string.shadow_filtered_conflicts_cleared), false)
        }
        return ready
    }

    /** Saves the remaining cards of [deckId], then empties it. */
    suspend fun empty(
        activity: FragmentActivity,
        deckId: DeckId,
    ) {
        val manager = ShadowRoundManager(activity)
        val preset = manager.presetForDeck(deckId)
        val currentCards = withCol { ShadowRoundEngine.cardCount(this, deckId) }
        if (currentCards == 0 && preset?.remainingCids?.isNotEmpty() == true) {
            val confirmed =
                suspendCancellableCoroutine { continuation ->
                    AlertDialog
                        .Builder(activity)
                        .setTitle(R.string.shadow_clear_empty_progress_title)
                        .setMessage(
                            activity.getString(
                                R.string.shadow_clear_empty_progress_message,
                                preset.remainingCids.size,
                            ),
                        ).setPositiveButton(R.string.shadow_clear_progress_confirm) { _, _ ->
                            if (continuation.isActive) continuation.resume(true)
                        }.setNegativeButton(R.string.shadow_cancel) { _, _ ->
                            if (continuation.isActive) continuation.resume(false)
                        }.setOnCancelListener {
                            if (continuation.isActive) continuation.resume(false)
                        }.show()
                }
            if (!confirmed) return
        }

        val saved = manager.emptyAndSave(deckId)
        showThemedToast(
            activity,
            activity.getString(R.string.shadow_empty_saved, saved),
            false,
        )
    }
}
