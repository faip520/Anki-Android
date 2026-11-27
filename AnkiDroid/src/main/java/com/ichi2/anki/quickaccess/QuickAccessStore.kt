/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.quickaccess

import android.content.Context
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.feature.FeatureDataFile
import org.json.JSONArray
import org.json.JSONObject

data class QuickSearch(
    val id: Long,
    val title: String,
    val query: String,
)

data class QuickCard(
    val id: Long,
    val cardId: Long,
    val label: String,
)

data class QuickDeck(
    val id: Long,
    val deckId: Long,
    val label: String,
)

/** Small local list of user-pinned searches and cards. Not synced to AnkiWeb. */
class QuickAccessStore(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        if (!restoreFromExternal()) {
            persistExternal()
        }
    }

    fun searches(): List<QuickSearch> =
        read(PREF_SEARCHES) { obj ->
            val query = obj.getString("query")
            QuickSearch(obj.getLong("id"), obj.optString("title").ifBlank { query }, query)
        }

    fun cards(): List<QuickCard> =
        read(PREF_CARDS) { obj ->
            QuickCard(obj.getLong("id"), obj.getLong("cardId"), obj.optString("label").ifBlank { "Card" })
        }

    fun decks(): List<QuickDeck> =
        read(PREF_DECKS) { obj ->
            QuickDeck(obj.getLong("id"), obj.getLong("deckId"), obj.optString("label").ifBlank { "Deck" })
        }

    fun addSearch(
        title: String,
        query: String,
    ) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        val current = searches().filterNot { it.query == normalized }
        val entry =
            QuickSearch(
                nextId(current.map { it.id }),
                title.trim().ifBlank { normalized },
                normalized,
            )
        write(PREF_SEARCHES, listOf(entry) + current, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("title", it.title).put("query", it.query)
        }
    }

    fun addCard(
        title: String,
        cardId: Long,
    ) {
        val current = cards().filterNot { it.cardId == cardId }
        val entry =
            QuickCard(
                nextId(current.map { it.id }),
                cardId,
                title.trim().ifBlank { "Card $cardId" },
            )
        write(PREF_CARDS, listOf(entry) + current, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("cardId", it.cardId).put("label", it.label)
        }
    }

    fun renameSearch(
        id: Long,
        title: String,
    ) {
        val entries = searches().map { if (it.id == id) it.copy(title = title.trim().ifBlank { it.title }) else it }
        write(PREF_SEARCHES, entries, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("title", it.title).put("query", it.query)
        }
    }

    fun deleteSearch(id: Long) {
        write(PREF_SEARCHES, searches().filterNot { it.id == id }, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("title", it.title).put("query", it.query)
        }
    }

    fun moveSearch(
        id: Long,
        offset: Int,
    ) {
        val entries = searches().toMutableList()
        val from = entries.indexOfFirst { it.id == id }
        val to = (from + offset).coerceIn(0, entries.lastIndex)
        if (from < 0 || from == to) return
        entries.add(to, entries.removeAt(from))
        write(PREF_SEARCHES, entries, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("title", it.title).put("query", it.query)
        }
    }

    fun renameCard(
        id: Long,
        title: String,
    ) {
        val entries = cards().map { if (it.id == id) it.copy(label = title.trim().ifBlank { it.label }) else it }
        write(PREF_CARDS, entries, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("cardId", it.cardId).put("label", it.label)
        }
    }

    fun deleteCard(id: Long) {
        write(PREF_CARDS, cards().filterNot { it.id == id }, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("cardId", it.cardId).put("label", it.label)
        }
    }

    fun moveCard(
        id: Long,
        offset: Int,
    ) {
        val entries = cards().toMutableList()
        val from = entries.indexOfFirst { it.id == id }
        val to = (from + offset).coerceIn(0, entries.lastIndex)
        if (from < 0 || from == to) return
        entries.add(to, entries.removeAt(from))
        write(PREF_CARDS, entries, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("cardId", it.cardId).put("label", it.label)
        }
    }

    fun reorderSearches(ids: List<Long>) {
        val byId = searches().associateBy { it.id }
        val ordered = ids.mapNotNull(byId::get)
        write(PREF_SEARCHES, ordered + searches().filterNot { it.id in ids }, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("title", it.title).put("query", it.query)
        }
    }

    fun reorderCards(ids: List<Long>) {
        val byId = cards().associateBy { it.id }
        val ordered = ids.mapNotNull(byId::get)
        write(PREF_CARDS, ordered + cards().filterNot { it.id in ids }, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("cardId", it.cardId).put("label", it.label)
        }
    }

    fun addDeck(
        title: String,
        deckId: Long,
    ) {
        val current = decks().filterNot { it.deckId == deckId }
        val entry = QuickDeck(nextId(current.map { it.id }), deckId, title.trim().ifBlank { "Deck $deckId" })
        write(PREF_DECKS, listOf(entry) + current, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("deckId", it.deckId).put("label", it.label)
        }
    }

    fun renameDeck(
        id: Long,
        title: String,
    ) {
        val entries = decks().map { if (it.id == id) it.copy(label = title.trim().ifBlank { it.label }) else it }
        write(PREF_DECKS, entries, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("deckId", it.deckId).put("label", it.label)
        }
    }

    fun deleteDeck(id: Long) {
        write(PREF_DECKS, decks().filterNot { it.id == id }, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("deckId", it.deckId).put("label", it.label)
        }
    }

    fun reorderDecks(ids: List<Long>) {
        val byId = decks().associateBy { it.id }
        val ordered = ids.mapNotNull(byId::get)
        write(PREF_DECKS, ordered + decks().filterNot { it.id in ids }, MAX_ENTRIES) { it ->
            JSONObject().put("id", it.id).put("deckId", it.deckId).put("label", it.label)
        }
    }

    private fun nextId(existing: Collection<Long>): Long = maxOf(TimeManager.time.intTimeMS(), (existing.maxOrNull() ?: 0L) + 1)

    private fun <T> read(
        key: String,
        transform: (JSONObject) -> T,
    ): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    runCatching { transform(array.getJSONObject(i)) }.getOrNull()?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun <T> write(
        key: String,
        entries: List<T>,
        limit: Int,
        transform: (T) -> JSONObject,
    ) {
        val array = JSONArray()
        entries.take(limit).forEach { array.put(transform(it)) }
        prefs.edit().putString(key, array.toString()).apply()
        persistExternal()
    }

    private fun restoreFromExternal(): Boolean {
        val raw = FeatureDataFile.read(appContext, EXTERNAL_FILE) ?: return false
        return runCatching {
            val obj = JSONObject(raw)
            prefs
                .edit()
                .apply {
                    if (obj.has(PREF_SEARCHES)) putString(PREF_SEARCHES, obj.getJSONArray(PREF_SEARCHES).toString())
                    if (obj.has(PREF_CARDS)) putString(PREF_CARDS, obj.getJSONArray(PREF_CARDS).toString())
                    if (obj.has(PREF_DECKS)) putString(PREF_DECKS, obj.getJSONArray(PREF_DECKS).toString())
                }.commit()
        }.getOrDefault(false)
    }

    private fun persistExternal() {
        runCatching {
            val obj =
                JSONObject()
                    .put(PREF_SEARCHES, JSONArray(prefs.getString(PREF_SEARCHES, "[]")))
                    .put(PREF_CARDS, JSONArray(prefs.getString(PREF_CARDS, "[]")))
                    .put(PREF_DECKS, JSONArray(prefs.getString(PREF_DECKS, "[]")))
            FeatureDataFile.write(appContext, EXTERNAL_FILE, obj.toString())
        }
    }

    companion object {
        private const val PREFS_NAME = "quick_access"
        private const val PREF_SEARCHES = "searches"
        private const val PREF_CARDS = "cards"
        private const val PREF_DECKS = "decks"
        private const val MAX_ENTRIES = 30
        private const val EXTERNAL_FILE = "quick_access.json"
    }
}
