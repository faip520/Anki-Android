/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import android.graphics.Typeface
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R

/** Read-only documentation for the external intent API. */
class ShadowIntentCatalogActivity : AnkiActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.shadow_intent_catalog_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16.dp(), 16.dp(), 16.dp(), 32.dp())
            }

        addHeading(root, getString(R.string.shadow_intent_catalog_intro))
        addSection(root, getString(R.string.shadow_intent_catalog_component), component())
        addSection(root, getString(R.string.shadow_intent_catalog_action), ShadowIntentActivity.ACTION_RUN_SEQUENCE)
        addSection(
            root,
            getString(R.string.shadow_intent_catalog_extra),
            "${ShadowIntentActivity.EXTRA_SEQUENCE} = ${ShadowIntentActivity.SEQUENCE_LEAVE_EVERY_THEN_DAILY}",
        )
        addSection(
            root,
            getString(R.string.shadow_intent_leave_title),
            getString(R.string.shadow_intent_leave_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_cycle_title),
            getString(R.string.shadow_intent_cycle_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_arrive_home_title),
            getString(R.string.shadow_intent_arrive_home_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_bedtime_title),
            getString(R.string.shadow_intent_bedtime_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_board_title),
            getString(R.string.shadow_intent_board_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_alight_title),
            getString(R.string.shadow_intent_alight_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_lunch_title),
            getString(R.string.shadow_intent_lunch_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_dinner_title),
            getString(R.string.shadow_intent_dinner_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_meditation_title),
            getString(R.string.shadow_intent_meditation_body),
        )
        addSection(
            root,
            getString(R.string.shadow_intent_morning_title),
            getString(R.string.shadow_intent_morning_body),
        )
        addSection(root, getString(R.string.shadow_intent_catalog_behavior), getString(R.string.shadow_intent_catalog_behavior_body))
        addSection(root, getString(R.string.shadow_intent_catalog_decks), getString(R.string.shadow_intent_catalog_decks_body))
        addSection(root, getString(R.string.shadow_intent_catalog_example), example())
        addSection(root, getString(R.string.shadow_intent_catalog_note), getString(R.string.shadow_intent_catalog_note_body))

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun addHeading(
        root: LinearLayout,
        text: String,
    ) {
        root.addView(
            TextView(this).apply {
                this.text = text
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, 12.dp())
            },
        )
    }

    private fun addSection(
        root: LinearLayout,
        title: String,
        body: String,
    ) {
        root.addView(
            TextView(this).apply {
                text = title
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 12.dp(), 0, 4.dp())
            },
        )
        root.addView(
            TextView(this).apply {
                text = body
                textSize = 13f
                setTextIsSelectable(true)
                setPadding(0, 0, 0, 4.dp())
            },
        )
    }

    private fun component(): String = "$packageName/com.ichi2.anki.shadow.intent.ShadowIntentActivity"

    private fun example(): String =
        """
        Intent().apply {
            component = ComponentName(
                "$packageName",
                "com.ichi2.anki.shadow.intent.ShadowIntentActivity"
            )
            action = "${ShadowIntentActivity.ACTION_RUN_SEQUENCE}"
            putExtra("${ShadowIntentActivity.EXTRA_SEQUENCE}", "${ShadowIntentActivity.SEQUENCE_LEAVE_EVERY_THEN_DAILY}")
        }.also { startActivity(it) }
        """.trimIndent()

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()
}
