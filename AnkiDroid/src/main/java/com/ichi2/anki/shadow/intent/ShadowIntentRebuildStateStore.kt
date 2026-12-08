/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

/** Stores the last successful daily-first rebuild date per intent/deck key. */
class ShadowIntentRebuildStateStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val key = PREF_STATE

    fun today(): String = LocalDate.now().toString()

    fun lastSuccessfulDate(stateKey: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        val values = runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
        return values[stateKey]
    }

    fun markSuccessful(
        stateKey: String,
        date: String = today(),
    ) {
        val values = readAll().toMutableMap()
        values[stateKey] = date
        prefs.edit().putString(key, json.encodeToString(values)).apply()
    }

    fun clear() {
        prefs.edit().remove(key).apply()
    }

    private fun readAll(): Map<String, String> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    companion object {
        private const val PREF_NAME = "shadow_intent_rebuild_state"
        private const val PREF_STATE = "daily_success_v1"
    }
}
