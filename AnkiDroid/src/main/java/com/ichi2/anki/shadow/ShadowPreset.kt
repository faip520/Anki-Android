/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

/**
 * A saved query for a random filtered-deck round.
 *
 * A preset does not own cards by itself. When it is started it is materialized
 * as a normal filtered deck; when it is paused the remaining card ids are saved
 * here and the deck is emptied.
 */
data class ShadowPreset(
    val id: Long,
    val name: String,
    val search: String,
    /** Whether answers should update the normal schedule. */
    val reschedule: Boolean = false,
    /** The filtered deck used by this preset, if it has ever been started. */
    val deckId: Long? = null,
    /** Cards which were still in the filtered deck when the round was paused. */
    val remainingCids: Set<Long> = emptySet(),
    /** Preserve the original deck name when this preset was imported. */
    val customDeckName: String? = null,
) {
    fun deckName(): String = customDeckName ?: "Random round: $name"
}
