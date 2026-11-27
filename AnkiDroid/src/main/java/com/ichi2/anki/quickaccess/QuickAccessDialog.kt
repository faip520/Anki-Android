/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.quickaccess

import android.content.Context
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog

/** Small title prompt shared by the browser and the two card screens. */
object QuickAccessDialog {
    fun prompt(
        context: Context,
        @StringRes titleRes: Int,
        initialTitle: String,
        onConfirm: (String) -> Unit,
    ) {
        val density = context.resources.displayMetrics.density
        val padding = (20 * density).toInt()
        val input =
            EditText(context).apply {
                setText(initialTitle)
                setSelection(text.length)
                maxLines = 2
                hint = context.getString(com.ichi2.anki.R.string.quick_access_title_hint)
            }
        val container =
            FrameLayout(context).apply {
                setPadding(padding, 0, padding, 0)
                addView(
                    input,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
        AlertDialog
            .Builder(context)
            .setTitle(titleRes)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onConfirm(
                    input.text
                        .toString()
                        .trim()
                        .ifBlank { initialTitle },
                )
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
