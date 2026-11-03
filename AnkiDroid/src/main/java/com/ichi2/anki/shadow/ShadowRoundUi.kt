/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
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
        val plan = manager.prepareRebuild(deckId) ?: return false
        var clearConflicts = false
        if (plan.conflicts.isNotEmpty()) {
            when (askConflicts(activity, plan.conflicts)) {
                ConflictAction.CANCEL -> return false
                ConflictAction.CONTINUE -> Unit
                ConflictAction.SAVE_CLEAR -> clearConflicts = true
            }
        }
        manager.executeRebuild(plan, clearConflicts)
        showThemedToast(activity, activity.getString(R.string.shadow_rebuilt), false)
        return true
    }

    /** Saves the remaining cards of [deckId], then empties it. */
    suspend fun empty(
        activity: FragmentActivity,
        deckId: DeckId,
    ) {
        val saved = ShadowRoundManager(activity).emptyAndSave(deckId)
        showThemedToast(
            activity,
            activity.getString(R.string.shadow_empty_saved, saved),
            false,
        )
    }

    private suspend fun askConflicts(
        activity: FragmentActivity,
        conflicts: List<ShadowConflict>,
    ): ConflictAction =
        suspendCancellableCoroutine { continuation ->
            val details = conflicts.joinToString("\n") { "• ${it.deckName}: ${it.cardCount}" }
            AlertDialog
                .Builder(activity)
                .setTitle(R.string.shadow_conflict_title)
                .setMessage(activity.getString(R.string.shadow_conflict_message, details))
                .setPositiveButton(R.string.shadow_clear_and_start) { _, _ ->
                    if (continuation.isActive) continuation.resume(ConflictAction.SAVE_CLEAR)
                }.setNeutralButton(R.string.shadow_continue_anyway) { _, _ ->
                    if (continuation.isActive) continuation.resume(ConflictAction.CONTINUE)
                }.setNegativeButton(R.string.shadow_cancel) { _, _ ->
                    if (continuation.isActive) continuation.resume(ConflictAction.CANCEL)
                }.setOnCancelListener {
                    if (continuation.isActive) continuation.resume(ConflictAction.CANCEL)
                }.show()
        }

    private enum class ConflictAction { SAVE_CLEAR, CONTINUE, CANCEL }
}
