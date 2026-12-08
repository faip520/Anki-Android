/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.launchCatchingTask
import com.ichi2.anki.shadow.ShadowDeckChoice
import com.ichi2.anki.shadow.ShadowSequenceUi

/** Local editor for dynamic Shadow intent specifications. */
class ShadowIntentEditorActivity : AnkiActivity() {
    private lateinit var store: ShadowIntentStore
    private lateinit var sequenceUi: ShadowSequenceUi
    private lateinit var listContainer: LinearLayout
    private val deckNames = mutableMapOf<Long, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ShadowIntentStore(this)
        sequenceUi = ShadowSequenceUi(this)
        setTitle(R.string.shadow_intent_editor_button)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setContentView(createContentView())
    }

    override fun onResume() {
        super.onResume()
        loadAndRender()
    }

    private fun loadAndRender() {
        launchCatchingTask {
            val materialized =
                store.load().map { spec ->
                    ShadowIntentMaterializer.materialize(spec, sequenceUi)
                }
            if (materialized != store.load()) store.save(materialized)
            deckNames.clear()
            deckNames.putAll(sequenceUi.allDeckNames())
            render(materialized)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun createContentView(): View {
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16.dp(), 16.dp(), 16.dp(), 32.dp())
            }
        val intro =
            TextView(this).apply {
                text = getString(R.string.shadow_intent_editor_intro)
                textSize = 14f
                setPadding(0, 0, 0, 12.dp())
            }
        val addButton =
            Button(this).apply {
                text = getString(R.string.shadow_intent_editor_add)
                setOnClickListener { editSpec(null) }
            }
        val resetButton =
            Button(this).apply {
                text = getString(R.string.shadow_intent_editor_reset)
                setOnClickListener { confirmReset() }
            }
        val resetDailyButton =
            Button(this).apply {
                text = getString(R.string.shadow_intent_editor_reset_daily)
                setOnClickListener { confirmResetDaily() }
            }
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(intro)
        root.addView(addButton)
        root.addView(resetButton)
        root.addView(resetDailyButton)
        root.addView(listContainer)
        return ScrollView(this).apply { addView(root) }
    }

    private fun render(specs: List<ShadowIntentSpec>) {
        listContainer.removeAllViews()
        if (specs.isEmpty()) {
            listContainer.addView(TextView(this).apply { text = getString(R.string.shadow_intent_editor_empty) })
            return
        }
        specs.forEach { spec ->
            val card =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 12.dp(), 0, 12.dp())
                }
            card.addView(
                TextView(this).apply {
                    text = spec.title.ifBlank { spec.sequence }
                    textSize = 17f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                },
            )
            card.addView(
                TextView(this).apply {
                    text =
                        "${spec.sequence} · ${if (spec.repeat) {
                            getString(R.string.shadow_intent_editor_repeat)
                        } else {
                            getString(R.string.shadow_intent_editor_once)
                        }}"
                    textSize = 13f
                },
            )
            card.addView(
                TextView(this).apply {
                    text = stepsSummary(spec.steps)
                    textSize = 13f
                    setPadding(0, 4.dp(), 0, 4.dp())
                },
            )
            val buttons =
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }
            buttons.addView(
                Button(this).apply {
                    text = getString(R.string.shadow_intent_editor_test)
                    setOnClickListener { testIntent(spec) }
                },
            )
            buttons.addView(
                Button(this).apply {
                    text = getString(R.string.shadow_edit)
                    setOnClickListener { editSpec(spec) }
                },
            )
            buttons.addView(
                Button(this).apply {
                    text = getString(R.string.shadow_delete)
                    setOnClickListener { confirmDelete(spec) }
                },
            )
            card.addView(buttons)
            listContainer.addView(card)
        }
    }

    private fun testIntent(spec: ShadowIntentSpec) {
        val intent =
            Intent(this, ShadowIntentActivity::class.java).apply {
                action = ShadowIntentActivity.ACTION_RUN_SEQUENCE
                putExtra(ShadowIntentActivity.EXTRA_SEQUENCE, spec.sequence)
            }
        startActivity(intent)
    }

    private fun editSpec(existing: ShadowIntentSpec?) {
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp())
            }
        val sequence =
            EditText(this).apply {
                hint = getString(R.string.shadow_intent_editor_sequence)
                setText(existing?.sequence ?: "custom_${TimeManager.time.intTimeMS()}")
                inputType = InputType.TYPE_CLASS_TEXT
            }
        val title =
            EditText(this).apply {
                hint = getString(R.string.shadow_intent_editor_name)
                setText(existing?.title ?: getString(R.string.shadow_intent_editor_new_name))
            }
        val repeat =
            CheckBox(this).apply {
                text = getString(R.string.shadow_intent_editor_repeat)
                isChecked = existing?.repeat ?: true
            }
        val stepsContainer =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 8.dp(), 0, 8.dp())
            }
        val rows = mutableListOf<StepRow>()

        fun moveRow(
            row: StepRow,
            delta: Int,
        ) {
            val from = rows.indexOf(row)
            val to = from + delta
            if (from < 0 || to !in rows.indices) return
            rows.removeAt(from)
            rows.add(to, row)
            stepsContainer.removeView(row.view)
            stepsContainer.addView(row.view, to)
        }

        fun addRow(
            step: ShadowIntentStep?,
            at: Int = rows.size,
        ): StepRow {
            val row = StepRow(this, step)
            row.onInsertBefore = { addRow(null, rows.indexOf(row)) }
            row.onMoveUp = { moveRow(row, -1) }
            row.onMoveDown = { moveRow(row, 1) }
            rows.add(at.coerceIn(0, rows.size), row)
            stepsContainer.addView(row.view, at.coerceIn(0, stepsContainer.childCount))
            return row
        }

        root.addView(label(getString(R.string.shadow_intent_editor_sequence)))
        root.addView(sequence)
        root.addView(label(getString(R.string.shadow_intent_editor_name)))
        root.addView(title)
        root.addView(repeat)
        root.addView(label(getString(R.string.shadow_intent_editor_steps)))
        root.addView(stepsContainer)
        root.addView(
            Button(this).apply {
                text = getString(R.string.shadow_intent_editor_add_step)
                setOnClickListener { addRow(null) }
            },
        )
        if (existing == null || existing.steps.isEmpty()) addRow(null) else existing.steps.forEach { addRow(it) }

        AlertDialog
            .Builder(this)
            .setTitle(if (existing == null) getString(R.string.shadow_intent_editor_add) else getString(R.string.shadow_edit))
            .setView(ScrollView(this).apply { addView(root) })
            .setPositiveButton(R.string.shadow_save) { _, _ ->
                val newSteps =
                    rows.mapNotNull { row ->
                        if (row.deckRef.isBlank() && row.deckId == 0L) {
                            null
                        } else {
                            ShadowIntentStep(
                                deckRef = if (row.deckId == 0L && row.parentDeckId == 0L) row.deckRef else "",
                                deckId = row.deckId,
                                parentDeckId = row.parentDeckId,
                                dynamicKind = row.dynamicKind,
                                count = row.count(),
                                rebuildPolicy = row.rebuildPolicy(),
                            )
                        }
                    }
                val newSpec =
                    ShadowIntentSpec(
                        sequence = sequence.text.toString().trim(),
                        title = title.text.toString().trim(),
                        repeat = repeat.isChecked,
                        steps = newSteps,
                    )
                saveSpec(existing, newSpec)
            }.setNegativeButton(R.string.shadow_cancel, null)
            .show()
    }

    private fun saveSpec(
        existing: ShadowIntentSpec?,
        spec: ShadowIntentSpec,
    ) {
        if (!spec.sequence.matches(Regex("[a-z][a-z0-9_]*"))) {
            toast(R.string.shadow_intent_editor_invalid_sequence)
            return
        }
        if (store.load().any { it.sequence == spec.sequence && it.sequence != existing?.sequence }) {
            toast(R.string.shadow_intent_editor_duplicate_sequence)
            return
        }
        if (spec.title.isBlank() || spec.steps.isEmpty()) {
            toast(R.string.shadow_intent_editor_invalid_steps)
            return
        }
        if (spec.steps.any { it.count < 0 }) {
            toast(R.string.shadow_intent_editor_invalid_steps)
            return
        }
        if (spec.steps.map(::stepIdentity).size !=
            spec.steps
                .map(::stepIdentity)
                .toSet()
                .size
        ) {
            toast(R.string.shadow_intent_duplicate_deck)
            return
        }
        store.upsert(spec, existing?.sequence)
        loadAndRender()
    }

    private fun confirmDelete(spec: ShadowIntentSpec) {
        AlertDialog
            .Builder(this)
            .setMessage(getString(R.string.shadow_intent_editor_confirm_delete, spec.sequence))
            .setPositiveButton(R.string.shadow_delete) { _, _ ->
                store.delete(spec.sequence)
                loadAndRender()
            }.setNegativeButton(R.string.shadow_cancel, null)
            .show()
    }

    private fun confirmReset() {
        AlertDialog
            .Builder(this)
            .setMessage(R.string.shadow_intent_editor_confirm_reset)
            .setPositiveButton(R.string.shadow_intent_editor_reset) { _, _ ->
                store.resetDefaults()
                loadAndRender()
            }.setNegativeButton(R.string.shadow_cancel, null)
            .show()
    }

    private fun confirmResetDaily() {
        AlertDialog
            .Builder(this)
            .setMessage(R.string.shadow_intent_editor_confirm_reset_daily)
            .setPositiveButton(R.string.shadow_intent_editor_reset_daily) { _, _ ->
                sequenceUi.clearDailyRebuildState()
                toast(R.string.shadow_intent_editor_daily_reset)
            }.setNegativeButton(R.string.shadow_cancel, null)
            .show()
    }

    private fun label(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 13f
            setPadding(0, 8.dp(), 0, 2.dp())
        }

    private fun deckLabel(ref: String): String =
        when {
            ref.startsWith(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX) ->
                getString(
                    R.string.shadow_intent_editor_auto_child,
                    ref.removePrefix(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX),
                )
            ref.startsWith(ShadowIntentDefaults.FIRST_CHILD_PREFIX) ->
                getString(
                    R.string.shadow_intent_editor_auto_child,
                    ref.removePrefix(ShadowIntentDefaults.FIRST_CHILD_PREFIX),
                )
            else -> ref
        }

    private fun stepsSummary(steps: List<ShadowIntentStep>): String =
        steps.joinToString("  →  ") { step ->
            val name =
                when {
                    step.deckId != 0L -> deckNames[step.deckId] ?: "Deck ${step.deckId}"
                    step.parentDeckId != 0L ->
                        getString(
                            if (step.dynamicKind == ShadowIntentDefaults.DYNAMIC_FIRST_FILTERED_CHILD) {
                                R.string.shadow_intent_editor_auto_filtered_resolved
                            } else {
                                R.string.shadow_intent_editor_auto_child_resolved
                            },
                            deckNames[step.parentDeckId] ?: "Deck ${step.parentDeckId}",
                            "…",
                        )
                    else -> deckLabel(step.deckRef)
                }
            "$name × ${if (step.count == 0) {
                getString(
                    R.string.shadow_intent_editor_all,
                )
            } else {
                step.count
            }}${
                if (step.rebuildPolicy == ShadowRebuildPolicy.NONE) {
                    ""
                } else {
                    " · ${policyLabel(step.rebuildPolicy)}"
                }
            }"
        }

    private fun policyLabel(policy: ShadowRebuildPolicy): String =
        when (policy) {
            ShadowRebuildPolicy.NONE -> getString(R.string.shadow_intent_editor_rebuild_none)
            ShadowRebuildPolicy.EVERY_ENTRY -> getString(R.string.shadow_intent_editor_rebuild_every_entry)
            ShadowRebuildPolicy.DAILY_FIRST -> getString(R.string.shadow_intent_editor_rebuild_daily)
        }

    private fun stepIdentity(step: ShadowIntentStep): String =
        when {
            step.deckId != 0L -> "deck:${step.deckId}"
            step.parentDeckId != 0L -> "parent:${step.parentDeckId}:${step.dynamicKind}"
            else -> "ref:${step.deckRef}"
        }

    private fun toast(message: Int) {
        showThemedToast(this, getString(message), false)
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    private inner class StepRow(
        private val context: android.content.Context,
        step: ShadowIntentStep?,
    ) {
        var deckRef: String = step?.deckRef ?: ""
        var deckId: Long = step?.deckId ?: 0L
        var parentDeckId: Long = step?.parentDeckId ?: 0L
        var dynamicKind: String = step?.dynamicKind ?: ""
        private val initialCount = step?.count ?: 1
        private val initialRebuildPolicy = step?.rebuildPolicy ?: ShadowRebuildPolicy.NONE
        var onInsertBefore: (() -> Unit)? = null
        var onMoveUp: (() -> Unit)? = null
        var onMoveDown: (() -> Unit)? = null

        val view =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 6.dp(), 0, 6.dp())
            }
        private val deckButton =
            Button(context).apply {
                isAllCaps = false
                text =
                    if (deckId !=
                        0L
                    ) {
                        deckNames[deckId] ?: "Deck $deckId"
                    } else if (deckRef.isBlank()) {
                        getString(R.string.shadow_intent_editor_pick_deck)
                    } else {
                        deckLabel(deckRef)
                    }
                setOnClickListener {
                    pickDeck { choice ->
                        deckId = choice.deckId
                        parentDeckId = choice.parentDeckId
                        dynamicKind = choice.dynamicKind
                        deckRef = if (choice.deckId == 0L && choice.parentDeckId == 0L) choice.ref else ""
                        text = choice.resolvedName ?: choice.ref
                        refreshName()
                    }
                }
            }
        private val count =
            EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = getString(R.string.shadow_intent_editor_count)
                setText(initialCount.toString())
                if (initialCount == 0) hint = getString(R.string.shadow_intent_editor_all)
            }
        private val rebuildPolicy =
            Spinner(context).apply {
                adapter =
                    ArrayAdapter(
                        context,
                        android.R.layout.simple_spinner_dropdown_item,
                        listOf(
                            getString(R.string.shadow_intent_editor_rebuild_none),
                            getString(R.string.shadow_intent_editor_rebuild_every_entry),
                            getString(R.string.shadow_intent_editor_rebuild_daily),
                        ),
                    )
                setSelection(initialRebuildPolicy.ordinal)
            }

        init {
            refreshName()
            view.addView(
                Button(context).apply {
                    text = getString(R.string.shadow_intent_editor_insert_before)
                    isAllCaps = false
                    setOnClickListener { onInsertBefore?.invoke() }
                },
            )
            view.addView(
                deckButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
            )
            val countRow =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
            countRow.addView(count, LinearLayout.LayoutParams(72.dp(), LinearLayout.LayoutParams.WRAP_CONTENT))
            view.addView(countRow)
            view.addView(
                rebuildPolicy,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
            )
            val actions =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
            actions.addView(
                Button(context).apply {
                    text = "↑"
                    isAllCaps = false
                    setOnClickListener { onMoveUp?.invoke() }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            actions.addView(
                Button(context).apply {
                    text = "↓"
                    isAllCaps = false
                    setOnClickListener { onMoveDown?.invoke() }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            actions.addView(
                Button(context).apply {
                    text = "−"
                    isAllCaps = false
                    setOnClickListener {
                        view.visibility = View.GONE
                        deckRef = ""
                        deckId = 0L
                        parentDeckId = 0L
                        dynamicKind = ""
                    }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            view.addView(actions)
        }

        private fun refreshName() {
            if (deckId != 0L) {
                deckNames[deckId]?.let {
                    deckButton.text = it
                    return
                }
                launchCatchingTask {
                    sequenceUi.deckName(deckId)?.let {
                        deckNames[deckId] = it
                        deckButton.text = it
                    }
                }
                return
            }
            if (parentDeckId != 0L) {
                launchCatchingTask {
                    val parentName = sequenceUi.deckName(parentDeckId) ?: "Deck $parentDeckId"
                    val resolved =
                        sequenceUi
                            .resolveFirstChildById(
                                parentDeckId,
                                filteredOnly = dynamicKind == ShadowIntentDefaults.DYNAMIC_FIRST_FILTERED_CHILD,
                            )?.let { sequenceUi.deckName(it) } ?: return@launchCatchingTask
                    deckButton.text =
                        getString(
                            if (dynamicKind == ShadowIntentDefaults.DYNAMIC_FIRST_FILTERED_CHILD) {
                                R.string.shadow_intent_editor_auto_filtered_resolved
                            } else {
                                R.string.shadow_intent_editor_auto_child_resolved
                            },
                            parentName,
                            resolved,
                        )
                }
                return
            }
            if (!deckRef.startsWith(ShadowIntentDefaults.FIRST_CHILD_PREFIX) &&
                !deckRef.startsWith(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX)
            ) {
                return
            }
            launchCatchingTask {
                val resolved = sequenceUi.resolveStepDeckName(deckRef) ?: return@launchCatchingTask
                val parent = deckRef.substringAfter(':')
                val filtered = deckRef.startsWith(ShadowIntentDefaults.FIRST_FILTERED_CHILD_PREFIX)
                deckButton.text =
                    getString(
                        if (filtered) {
                            R.string.shadow_intent_editor_auto_filtered_resolved
                        } else {
                            R.string.shadow_intent_editor_auto_child_resolved
                        },
                        parent,
                        resolved,
                    )
            }
        }

        fun count(): Int = count.text.toString().toIntOrNull() ?: 1

        fun rebuildPolicy(): ShadowRebuildPolicy =
            when (rebuildPolicy.selectedItemPosition) {
                1 -> ShadowRebuildPolicy.EVERY_ENTRY
                2 -> ShadowRebuildPolicy.DAILY_FIRST
                else -> ShadowRebuildPolicy.NONE
            }
    }

    private fun pickDeck(onPick: (ShadowDeckChoice) -> Unit) {
        launchCatchingTask {
            val choices = sequenceUi.deckChoices()
            if (choices.isEmpty()) {
                toast(R.string.shadow_intent_editor_no_decks)
                return@launchCatchingTask
            }
            val labels =
                choices.map { choice ->
                    if (choice.parentName == null) {
                        choice.resolvedName ?: choice.ref
                    } else {
                        getString(
                            if (choice.filteredOnly) {
                                R.string.shadow_intent_editor_auto_filtered_resolved
                            } else {
                                R.string.shadow_intent_editor_auto_child_resolved
                            },
                            choice.parentName,
                            choice.resolvedName ?: "-",
                        )
                    }
                }
            AlertDialog
                .Builder(this@ShadowIntentEditorActivity)
                .setTitle(R.string.shadow_intent_editor_pick_deck)
                .setItems(labels.toTypedArray()) { _, which -> onPick(choices[which]) }
                .setNegativeButton(R.string.shadow_cancel, null)
                .show()
        }
    }
}
