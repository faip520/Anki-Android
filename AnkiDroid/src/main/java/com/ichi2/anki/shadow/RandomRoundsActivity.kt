/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ShareCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.Reviewer
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.launchCatchingTask
import com.ichi2.anki.shadow.intent.ShadowIntentCatalogActivity
import com.ichi2.anki.shadow.intent.ShadowIntentEditorActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Lists locally saved random-round presets and materializes at most one of
 * them as a filtered deck at a time.
 *
 * All collection mutation stays in [ShadowRoundEngine]; this class owns UI and
 * the small amount of lifecycle bookkeeping.
 */
class RandomRoundsActivity : AnkiActivity() {
    private lateinit var store: ShadowRoundStore
    private lateinit var listContainer: LinearLayout

    private companion object {
        const val SHORTCUT_ID = "shadow_add_card"
        const val SHORTCUT_DECK_NAME = "KnowledgeBase"
        const val ACTION_ADD_NOTE_SHORTCUT = "com.ichi2.anki.shadow.action.ADD_NOTE_SHORTCUT"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShadowLog.init(this)
        ShadowLog.i(ShadowLog.TAG, "RandomRoundsActivity.onCreate")
        store = ShadowRoundStore(this)
        setTitle(R.string.shadow_rounds_title)
        setContentView(createContentView())
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun createContentView(): View {
        val scroll = ScrollView(this)
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16.dp(), 16.dp(), 16.dp(), 32.dp())
            }
        val title =
            TextView(this).apply {
                text = getString(R.string.shadow_rounds_title)
                textSize = 24f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        val subtitle =
            TextView(this).apply {
                text = getString(R.string.shadow_rounds_subtitle)
                textSize = 14f
                setPadding(0, 8.dp(), 0, 16.dp())
            }
        val newButton =
            Button(this).apply {
                text = getString(R.string.shadow_new_round)
                setOnClickListener { editPreset(null) }
            }
        val importButton =
            Button(this).apply {
                text = getString(R.string.shadow_import_rounds)
                setOnClickListener { importExistingDecks() }
            }
        val intentButton =
            Button(this).apply {
                text = getString(R.string.shadow_intent_catalog_button)
                setOnClickListener {
                    startActivity(Intent(this@RandomRoundsActivity, ShadowIntentCatalogActivity::class.java))
                }
            }
        val logButton =
            Button(this).apply {
                text = getString(R.string.shadow_log_button)
                setOnClickListener { showShadowLog() }
            }
        val editorButton =
            Button(this).apply {
                text = getString(R.string.shadow_intent_editor_button)
                setOnClickListener {
                    startActivity(Intent(this@RandomRoundsActivity, ShadowIntentEditorActivity::class.java))
                }
            }
        listContainer =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 16.dp(), 0, 0)
            }
        val shortcutButton =
            Button(this).apply {
                text = getString(R.string.shadow_create_note_shortcut)
                contentDescription = getString(R.string.shadow_create_note_shortcut_description)
                setOnClickListener { createNoteShortcut() }
            }
        val titleRow =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(shortcutButton)
            }
        root.addView(titleRow)
        root.addView(subtitle)
        root.addView(newButton)
        root.addView(importButton)
        root.addView(intentButton)
        root.addView(editorButton)
        root.addView(logButton)
        root.addView(listContainer)
        scroll.addView(root)
        return scroll
    }

    private fun showShadowLog() {
        ShadowLog.writeMarker(this, "manual log view requested")
        val path = ShadowLog.logDir(this).absolutePath
        AlertDialog
            .Builder(this)
            .setTitle(R.string.shadow_log_title)
            .setMessage(ShadowLog.describe(this))
            .setPositiveButton(R.string.shadow_log_share) { _, _ -> shareLatestLog() }
            .setNeutralButton(R.string.shadow_log_copy) { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Shadow log path", path))
                showThemedToast(this, getString(R.string.shadow_log_copied), false)
            }.setNegativeButton(R.string.shadow_log_close, null)
            .show()
    }

    private fun shareLatestLog() {
        val file = ShadowLog.latestFile(this)
        if (file == null) {
            showThemedToast(this, getString(R.string.shadow_log_empty), false)
            return
        }
        val uri =
            FileProvider.getUriForFile(
                this,
                "$packageName.apkgfileprovider",
                file,
            )
        ShareCompat
            .IntentBuilder(this)
            .setType("text/plain")
            .setStream(uri)
            .setSubject(getString(R.string.shadow_log_share_subject, file.name))
            .startChooser()
    }

    private fun createNoteShortcut() {
        launchCatchingTask {
            val deckId = withCol { decks.byName(SHORTCUT_DECK_NAME)?.id }
            if (deckId == null) {
                showThemedToast(this@RandomRoundsActivity, getString(R.string.shadow_shortcut_deck_missing), false)
                return@launchCatchingTask
            }
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this@RandomRoundsActivity)) {
                showThemedToast(this@RandomRoundsActivity, getString(R.string.shadow_shortcut_unavailable), false)
                return@launchCatchingTask
            }
            val target =
                Intent(this@RandomRoundsActivity, ShadowAddNoteShortcutActivity::class.java).apply {
                    action = ACTION_ADD_NOTE_SHORTCUT
                }
            val shortcut =
                ShortcutInfoCompat
                    .Builder(this@RandomRoundsActivity, SHORTCUT_ID)
                    .setShortLabel(getString(R.string.shadow_shortcut_short_label))
                    .setLongLabel(getString(R.string.shadow_shortcut_long_label))
                    .setIcon(IconCompat.createWithResource(this@RandomRoundsActivity, R.mipmap.ic_launcher))
                    .setIntent(target)
                    .build()
            val requested = ShortcutManagerCompat.requestPinShortcut(this@RandomRoundsActivity, shortcut, null)
            val message = if (requested) R.string.shadow_shortcut_requested else R.string.shadow_shortcut_unavailable
            showThemedToast(this@RandomRoundsActivity, getString(message), false)
        }
    }

    private fun refresh() {
        val presets = store.load()
        render(presets, emptyMap())
        launchCatchingTask {
            val counts =
                withCol {
                    presets.associate { preset ->
                        preset.id to ShadowRoundEngine.cardCount(this, preset.deckId)
                    }
                }
            val activeId = store.activePresetId()
            if (activeId != null && counts[activeId] == 0) {
                store.find(activeId)?.let { active ->
                    store.upsert(active.copy(remainingCids = emptySet()))
                }
                store.setActive(null)
            }
            render(store.load(), counts)
        }
    }

    private fun render(
        presets: List<ShadowPreset>,
        counts: Map<Long, Int>,
    ) {
        listContainer.removeAllViews()
        if (presets.isEmpty()) {
            listContainer.addView(
                TextView(this).apply {
                    text = getString(R.string.shadow_not_started)
                    textSize = 14f
                    setPadding(0, 8.dp(), 0, 8.dp())
                },
            )
            return
        }
        val activeId = store.activePresetId()
        presets.forEach { preset ->
            val count = counts[preset.id] ?: 0
            listContainer.addView(createPresetRow(preset, count, activeId == preset.id))
        }
    }

    private fun createPresetRow(
        preset: ShadowPreset,
        deckCount: Int,
        isActive: Boolean,
    ): View {
        val row =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 12.dp(), 0, 16.dp())
            }
        val name =
            TextView(this).apply {
                text = preset.name
                textSize = 18f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        val search =
            TextView(this).apply {
                text = preset.search
                textSize = 12f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 4.dp(), 0, 4.dp())
            }
        val status =
            TextView(this).apply {
                text =
                    when {
                        isActive && deckCount > 0 -> "${getString(
                            R.string.shadow_active,
                        )} · ${getString(R.string.shadow_cards_in_deck, deckCount)}"
                        deckCount > 0 -> getString(R.string.shadow_cards_in_deck, deckCount)
                        preset.remainingCids.isNotEmpty() -> getString(R.string.shadow_saved_cards, preset.remainingCids.size)
                        else -> getString(R.string.shadow_not_started)
                    }
                textSize = 13f
                setPadding(0, 0, 0, 8.dp())
            }
        val buttons =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
        val start =
            Button(this).apply {
                text =
                    if (deckCount > 0 || preset.remainingCids.isNotEmpty()) {
                        getString(R.string.shadow_resume)
                    } else {
                        getString(R.string.shadow_start)
                    }
                setOnClickListener { startPreset(preset) }
            }
        val pause =
            Button(this).apply {
                text = getString(R.string.shadow_pause)
                isEnabled = deckCount > 0
                setOnClickListener { pausePreset(preset) }
            }
        val edit =
            Button(this).apply {
                text = getString(R.string.shadow_edit)
                setOnClickListener { editPreset(preset) }
            }
        val delete =
            Button(this).apply {
                text = getString(R.string.shadow_delete)
                setOnClickListener { deletePreset(preset) }
            }
        listOf(start, pause, edit, delete).forEach { button ->
            buttons.addView(
                button,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        row.addView(name)
        row.addView(search)
        row.addView(status)
        row.addView(buttons)
        row.addView(
            View(this).apply {
                setBackgroundColor(0x33888888)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1.dp()),
        )
        return row
    }

    private fun importExistingDecks() {
        launchCatchingTask {
            val existing = store.load()
            val managedDeckIds = existing.mapNotNull { it.deckId }.toSet()
            val candidates =
                withCol {
                    decks
                        .allNamesAndIds(skipEmptyDefault = false, includeFiltered = true)
                        .asSequence()
                        .mapNotNull { decks.getLegacy(it.id) }
                        .filter { it.isFiltered && it.id !in managedDeckIds }
                        .mapNotNull { deck ->
                            val update = sched.getOrCreateFilteredDeck(deck.id)
                            val terms =
                                (0 until update.config.searchTermsCount)
                                    .map {
                                        update.config
                                            .getSearchTerms(it)
                                            .search
                                            .trim()
                                    }.filter { it.isNotEmpty() }
                            if (terms.isEmpty()) {
                                null
                            } else {
                                ImportCandidate(
                                    deckId = deck.id,
                                    deckName = deck.name,
                                    search =
                                        if (terms.size == 1) {
                                            terms[0]
                                        } else {
                                            terms.joinToString(" or ") { "($it)" }
                                        },
                                    reschedule = update.config.reschedule,
                                )
                            }
                        }.toList()
                }
            if (candidates.isEmpty()) {
                toast(getString(R.string.shadow_import_none))
                return@launchCatchingTask
            }
            if (!confirmImport(candidates.size)) return@launchCatchingTask

            val all = store.load().toMutableList()
            for (candidate in candidates) {
                var name = candidate.deckName
                var suffix = 2
                while (all.any { it.name.equals(name, ignoreCase = true) }) {
                    name = "${candidate.deckName} ($suffix)"
                    suffix++
                }
                val nextId = maxOf(TimeManager.time.intTimeMS(), (all.maxOfOrNull { it.id } ?: 0L) + 1)
                all +=
                    ShadowPreset(
                        id = nextId,
                        name = name,
                        search = candidate.search,
                        reschedule = candidate.reschedule,
                        deckId = candidate.deckId,
                        customDeckName = candidate.deckName,
                    )
            }
            store.save(all)
            toast(getString(R.string.shadow_imported, candidates.size))
            refresh()
        }
    }

    private suspend fun confirmImport(count: Int): Boolean =
        suspendCancellableCoroutine { continuation ->
            AlertDialog
                .Builder(this)
                .setTitle(R.string.shadow_import_title)
                .setMessage(getString(R.string.shadow_import_message, count))
                .setPositiveButton(R.string.shadow_import_button) { _, _ ->
                    if (continuation.isActive) continuation.resume(true)
                }.setNegativeButton(R.string.shadow_cancel) { _, _ ->
                    if (continuation.isActive) continuation.resume(false)
                }.setOnCancelListener {
                    if (continuation.isActive) continuation.resume(false)
                }.show()
        }

    private fun startPreset(preset: ShadowPreset) {
        launchCatchingTask {
            val others =
                store
                    .load()
                    .filter { it.id != preset.id && it.deckId != null }
            val otherCounts =
                withCol {
                    others.associate { other ->
                        other.id to ShadowRoundEngine.cardCount(this, other.deckId)
                    }
                }
            val nonEmpty = others.filter { (otherCounts[it.id] ?: 0) > 0 }
            if (nonEmpty.isNotEmpty()) {
                if (!confirmPauseOthers(nonEmpty, otherCounts)) return@launchCatchingTask
                nonEmpty.forEach { pauseInternal(it) }
            }

            val deckId = preset.deckId
            val existingCount = withCol { ShadowRoundEngine.cardCount(this, deckId) }
            if (existingCount > 0) {
                store.setActive(preset.id)
                openReviewer()
                return@launchCatchingTask
            }

            val query =
                if (preset.remainingCids.isNotEmpty()) {
                    ShadowRoundEngine.cidSearch(preset.remainingCids)
                } else {
                    preset.search
                }
            val conflicts = withCol { ShadowRoundEngine.findConflicts(this, query, deckId) }
            var skippedCount = 0
            if (conflicts.isNotEmpty()) {
                when (askConflicts(conflicts)) {
                    ConflictAction.CANCEL -> return@launchCatchingTask
                    ConflictAction.CONTINUE -> skippedCount = conflicts.sumOf { it.cardCount }
                    ConflictAction.SAVE_CLEAR -> clearConflicts(conflicts)
                }
            }

            val newDeckId = withCol { ShadowRoundEngine.buildDeck(this, preset, query) }
            val builtCount = withCol { ShadowRoundEngine.cardCount(this, newDeckId) }
            store.upsert(preset.copy(deckId = newDeckId))
            if (builtCount == 0) {
                store.setActive(null)
                toast(getString(R.string.shadow_no_cards))
                refresh()
                return@launchCatchingTask
            }
            store.setActive(preset.id)
            if (skippedCount > 0) {
                toast(getString(R.string.shadow_conflicts_skipped, skippedCount))
            } else {
                toast(getString(R.string.shadow_built, builtCount))
            }
            openReviewer()
        }
    }

    private fun pausePreset(preset: ShadowPreset) {
        launchCatchingTask {
            val count = withCol { ShadowRoundEngine.cardCount(this, preset.deckId) }
            if (count == 0) {
                store.upsert(preset.copy(remainingCids = emptySet()))
                if (store.activePresetId() == preset.id) store.setActive(null)
                refresh()
                return@launchCatchingTask
            }
            if (!confirmPause(count)) return@launchCatchingTask
            pauseInternal(preset)
            refresh()
        }
    }

    private suspend fun pauseInternal(preset: ShadowPreset) {
        val deckId = preset.deckId ?: return
        val remaining = withCol { ShadowRoundEngine.snapshotAndEmpty(this, deckId) }
        store.upsert(preset.copy(remainingCids = remaining.toSet()))
        if (store.activePresetId() == preset.id) store.setActive(null)
    }

    private suspend fun clearConflicts(conflicts: List<ShadowConflict>) {
        var clearedUnmanaged = false
        for (conflict in conflicts) {
            val managed = store.findByDeckId(conflict.deckId)
            if (managed == null) {
                withCol { ShadowRoundEngine.emptyDeck(this, conflict.deckId) }
                clearedUnmanaged = true
            } else {
                val remaining = withCol { ShadowRoundEngine.snapshotAndEmpty(this, conflict.deckId) }
                store.upsert(managed.copy(remainingCids = remaining.toSet()))
                if (store.activePresetId() == managed.id) store.setActive(null)
            }
        }
        if (clearedUnmanaged) {
            toast(getString(R.string.shadow_unmanaged_cleared))
        }
    }

    private fun deletePreset(preset: ShadowPreset) {
        launchCatchingTask {
            if (!confirmDelete(preset)) return@launchCatchingTask
            val deckId = preset.deckId
            if (deckId != null) {
                withCol {
                    ShadowRoundEngine.snapshotAndEmpty(this, deckId)
                    ShadowRoundEngine.removeEmptyDeck(this, deckId)
                }
            }
            store.delete(preset.id)
            refresh()
        }
    }

    private fun editPreset(existing: ShadowPreset?) {
        if (existing == null) {
            showEditDialog(existing)
            return
        }
        launchCatchingTask {
            val count = withCol { ShadowRoundEngine.cardCount(this, existing.deckId) }
            if (count > 0) {
                toast(getString(R.string.shadow_edit_while_active))
                return@launchCatchingTask
            }
            showEditDialog(existing)
        }
    }

    private fun showEditDialog(existing: ShadowPreset?) {
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24.dp(), 8.dp(), 24.dp(), 8.dp())
            }
        val nameInput =
            EditText(this).apply {
                hint = getString(R.string.shadow_name_hint)
                setText(existing?.name ?: "")
                inputType = InputType.TYPE_CLASS_TEXT
                setSingleLine(true)
            }
        val searchInput =
            EditText(this).apply {
                hint = getString(R.string.shadow_search_hint)
                setText(existing?.search ?: "")
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 2
                maxLines = 4
            }
        val reschedule =
            CheckBox(this).apply {
                text = getString(R.string.shadow_reschedule)
                isChecked = existing?.reschedule ?: false
            }
        content.addView(nameInput)
        content.addView(searchInput)
        content.addView(reschedule)

        val dialog =
            AlertDialog
                .Builder(this)
                .setTitle(if (existing == null) R.string.shadow_new_round else R.string.shadow_edit_title)
                .setView(content)
                .setPositiveButton(R.string.shadow_save, null)
                .setNegativeButton(R.string.shadow_cancel, null)
                .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val search = searchInput.text.toString().trim()
                when {
                    name.isEmpty() -> {
                        toast(getString(R.string.shadow_name_required))
                        return@setOnClickListener
                    }
                    store.load().any { it.id != existing?.id && it.name.equals(name, ignoreCase = true) } -> {
                        toast(getString(R.string.shadow_name_duplicate))
                        return@setOnClickListener
                    }
                    search.isEmpty() -> {
                        toast(getString(R.string.shadow_search_required))
                        return@setOnClickListener
                    }
                }
                val searchChanged = existing != null && existing.search != search
                val updated =
                    if (existing == null) {
                        ShadowPreset(
                            id = TimeManager.time.intTimeMS(),
                            name = name,
                            search = search,
                            reschedule = reschedule.isChecked,
                        )
                    } else {
                        existing.copy(
                            name = name,
                            search = search,
                            reschedule = reschedule.isChecked,
                            remainingCids = if (searchChanged) emptySet() else existing.remainingCids,
                        )
                    }
                store.upsert(updated)
                if (searchChanged) {
                    toast(getString(R.string.shadow_search_changed_reset))
                }
                dialog.dismiss()
                refresh()
            }
        }
        dialog.show()
    }

    private suspend fun confirmPause(count: Int): Boolean =
        suspendCancellableCoroutine { continuation ->
            AlertDialog
                .Builder(this)
                .setTitle(R.string.shadow_pause_title)
                .setMessage(getString(R.string.shadow_pause_message, count))
                .setPositiveButton(R.string.shadow_pause) { _, _ ->
                    if (continuation.isActive) continuation.resume(true)
                }.setNegativeButton(R.string.shadow_cancel) { _, _ ->
                    if (continuation.isActive) continuation.resume(false)
                }.setOnCancelListener {
                    if (continuation.isActive) continuation.resume(false)
                }.show()
        }

    private suspend fun confirmPauseOthers(
        presets: List<ShadowPreset>,
        counts: Map<Long, Int>,
    ): Boolean =
        suspendCancellableCoroutine { continuation ->
            val details =
                presets.joinToString("\n") {
                    "• ${it.name}: ${counts[it.id] ?: 0}"
                }
            AlertDialog
                .Builder(this)
                .setTitle(R.string.shadow_switch_title)
                .setMessage(getString(R.string.shadow_switch_message, details))
                .setPositiveButton(R.string.shadow_pause) { _, _ ->
                    if (continuation.isActive) continuation.resume(true)
                }.setNegativeButton(R.string.shadow_cancel) { _, _ ->
                    if (continuation.isActive) continuation.resume(false)
                }.setOnCancelListener {
                    if (continuation.isActive) continuation.resume(false)
                }.show()
        }

    private suspend fun confirmDelete(preset: ShadowPreset): Boolean =
        suspendCancellableCoroutine { continuation ->
            AlertDialog
                .Builder(this)
                .setTitle(R.string.shadow_delete_title)
                .setMessage(getString(R.string.shadow_delete_message, preset.name))
                .setPositiveButton(R.string.shadow_delete) { _, _ ->
                    if (continuation.isActive) continuation.resume(true)
                }.setNegativeButton(R.string.shadow_cancel) { _, _ ->
                    if (continuation.isActive) continuation.resume(false)
                }.setOnCancelListener {
                    if (continuation.isActive) continuation.resume(false)
                }.show()
        }

    private suspend fun askConflicts(conflicts: List<ShadowConflict>): ConflictAction =
        suspendCancellableCoroutine { continuation ->
            val details = conflicts.joinToString("\n") { "• ${it.deckName}: ${it.cardCount}" }
            AlertDialog
                .Builder(this)
                .setTitle(R.string.shadow_conflict_title)
                .setMessage(getString(R.string.shadow_conflict_message, details))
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

    private fun openReviewer() {
        startActivity(Reviewer.getIntent(this))
    }

    private fun toast(text: String) {
        showThemedToast(this, text, false)
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    private enum class ConflictAction { SAVE_CLEAR, CONTINUE, CANCEL }

    private data class ImportCandidate(
        val deckId: Long,
        val deckName: String,
        val search: String,
        val reschedule: Boolean,
    )
}
