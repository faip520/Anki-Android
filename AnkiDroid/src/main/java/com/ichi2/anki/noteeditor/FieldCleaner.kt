/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.noteeditor

enum class CleanKind {
    HTML,
    SPACING,
    PUNCTUATION,
}

data class FieldCleanResult(
    val text: String,
    val changed: Boolean,
    val kind: CleanKind?,
)

/** Applies one cleanup item per tap, in a predictable order. */
object FieldCleaner {
    fun cleanOne(text: String): FieldCleanResult {
        val html = HtmlCleaner.cleanOne(text)
        if (html.changed) {
            return FieldCleanResult(html.text, true, CleanKind.HTML)
        }
        TextCleaner.spaceOne(text)?.let {
            return FieldCleanResult(it, true, CleanKind.SPACING)
        }
        TextCleaner.removeOneTrailingPunctuation(text)?.let {
            return FieldCleanResult(it, true, CleanKind.PUNCTUATION)
        }
        return FieldCleanResult(text, false, null)
    }
}
