/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import android.content.Context
import com.ichi2.anki.common.time.TimeManager
import java.text.SimpleDateFormat
import java.util.Locale

/** Small local state for the external review sequence. */
class ShadowSequenceStateStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun lastEntryDate(): String? = prefs.getString(PREF_LAST_ENTRY, null)

    fun dailyCompletedDate(): String? = prefs.getString(PREF_DAILY_COMPLETED, null)

    fun setLastEntryDate(date: String) {
        prefs.edit().putString(PREF_LAST_ENTRY, date).apply()
    }

    fun setDailyCompletedDate(date: String?) {
        prefs.edit().putString(PREF_DAILY_COMPLETED, date).apply()
    }

    fun nextDeckIndex(): Int = prefs.getInt(PREF_NEXT_DECK_INDEX, 0)

    fun setNextDeckIndex(index: Int) {
        prefs.edit().putInt(PREF_NEXT_DECK_INDEX, index).apply()
    }

    fun today(): String = SimpleDateFormat(DATE_FORMAT, Locale.US).format(TimeManager.time.intTimeMS())

    companion object {
        private const val PREFS_NAME = "shadow_sequence"
        private const val PREF_LAST_ENTRY = "last_entry"
        private const val PREF_DAILY_COMPLETED = "daily_completed"
        private const val PREF_NEXT_DECK_INDEX = "next_deck_index"
        private const val DATE_FORMAT = "yyyy-MM-dd"
    }
}
