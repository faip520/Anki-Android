/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import android.content.Intent
import android.os.Bundle
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.NoteEditorActivity
import com.ichi2.anki.NoteEditorFragment
import com.ichi2.anki.NoteEditorFragment.Companion.NoteEditorCaller
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.launchCatchingTask

/** Exported trampoline for the pinned "new card" shortcut. */
class ShadowAddNoteShortcutActivity : AnkiActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        launchCatchingTask {
            val deckId = withCol { decks.byName(DECK_NAME)?.id }
            if (deckId == null) {
                showThemedToast(this@ShadowAddNoteShortcutActivity, getString(R.string.shadow_shortcut_deck_missing), false)
                finish()
                return@launchCatchingTask
            }
            val noteTypeId = withCol { notetypes.byName(NOTE_TYPE_NAME)?.id }
            val target =
                Intent(this@ShadowAddNoteShortcutActivity, NoteEditorActivity::class.java).apply {
                    putExtra(NoteEditorFragment.EXTRA_CALLER, NoteEditorCaller.DECKPICKER.value)
                    putExtra(NoteEditorFragment.EXTRA_DID, deckId)
                    putExtra(NoteEditorFragment.EXTRA_TAGS, arrayOf(TAG))
                    noteTypeId?.let { putExtra(NoteEditorFragment.EXTRA_NOTE_TYPE_ID, it) }
                }
            startActivity(target)
            finish()
        }
    }

    private companion object {
        const val DECK_NAME = "KnowledgeBase"
        const val NOTE_TYPE_NAME = "Basic"
        const val TAG = "离开每次"
    }
}
