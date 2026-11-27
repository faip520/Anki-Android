/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import android.content.Context
import androidx.core.content.edit
import com.ichi2.anki.feature.FeatureDataFile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local-only storage for random-round presets.
 *
 * Intentionally kept out of the Anki collection: the card ids are a UI-level
 * checkpoint, not collection data, and must not take part in AnkiWeb sync.
 */
class ShadowRoundStore(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        if (!restoreFromExternal()) {
            persistExternal()
        }
    }

    @Synchronized
    fun load(): List<ShadowPreset> {
        val raw = prefs.getString(PREF_PRESETS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    add(fromJson(array.getJSONObject(index)))
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun save(presets: List<ShadowPreset>) {
        val array = JSONArray()
        presets.forEach { array.put(it.toJson()) }
        prefs.edit { putString(PREF_PRESETS, array.toString()) }
        persistExternal()
    }

    @Synchronized
    fun find(id: Long): ShadowPreset? = load().firstOrNull { it.id == id }

    @Synchronized
    fun findByDeckId(deckId: Long): ShadowPreset? = load().firstOrNull { it.deckId == deckId }

    @Synchronized
    fun upsert(preset: ShadowPreset) {
        val current = load().toMutableList()
        val index = current.indexOfFirst { it.id == preset.id }
        if (index >= 0) {
            current[index] = preset
        } else {
            current.add(preset)
        }
        save(current)
    }

    @Synchronized
    fun delete(id: Long) {
        save(load().filterNot { it.id == id })
        if (activePresetId() == id) {
            setActive(null)
        }
    }

    @Synchronized
    fun deleteByDeckId(deckId: Long) {
        val removed = load().filter { it.deckId == deckId }
        if (removed.isEmpty()) return
        save(load().filterNot { it.deckId == deckId })
        if (activePresetId() in removed.map { it.id }) {
            setActive(null)
        }
    }

    fun activePresetId(): Long? = prefs.getLong(PREF_ACTIVE, 0L).takeIf { it != 0L }

    fun setActive(id: Long?) {
        prefs.edit { putLong(PREF_ACTIVE, id ?: 0L) }
        persistExternal()
    }

    private fun restoreFromExternal(): Boolean {
        val raw = FeatureDataFile.read(appContext, EXTERNAL_FILE) ?: return false
        return runCatching {
            val obj = JSONObject(raw)
            prefs
                .edit()
                .apply {
                    if (obj.has(PREF_PRESETS)) putString(PREF_PRESETS, obj.getJSONArray(PREF_PRESETS).toString())
                    if (obj.has(PREF_ACTIVE)) putLong(PREF_ACTIVE, obj.optLong(PREF_ACTIVE, 0L))
                }.commit()
        }.getOrDefault(false)
    }

    private fun persistExternal() {
        runCatching {
            val obj =
                JSONObject()
                    .put(PREF_PRESETS, JSONArray(prefs.getString(PREF_PRESETS, "[]")))
                    .put(PREF_ACTIVE, prefs.getLong(PREF_ACTIVE, 0L))
            FeatureDataFile.write(appContext, EXTERNAL_FILE, obj.toString())
        }
    }

    private fun ShadowPreset.toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("name", name)
            .put("search", search)
            .put("reschedule", reschedule)
            .put("deckId", deckId ?: 0L)
            .put("remaining", JSONArray(remainingCids.toList()))
            .put("customDeckName", customDeckName ?: "")

    private fun fromJson(json: JSONObject): ShadowPreset {
        val remaining =
            buildSet {
                val array = json.optJSONArray("remaining") ?: JSONArray()
                for (index in 0 until array.length()) {
                    add(array.getLong(index))
                }
            }
        return ShadowPreset(
            id = json.getLong("id"),
            name = json.getString("name"),
            search = json.getString("search"),
            reschedule = json.optBoolean("reschedule", false),
            deckId = json.optLong("deckId", 0L).takeIf { it != 0L },
            remainingCids = remaining,
            customDeckName = json.optString("customDeckName").takeIf { it.isNotBlank() },
        )
    }

    companion object {
        private const val PREFS_NAME = "shadow_rounds"
        private const val PREF_PRESETS = "presets"
        private const val PREF_ACTIVE = "active_preset"
        private const val EXTERNAL_FILE = "shadow_rounds.json"
    }
}
