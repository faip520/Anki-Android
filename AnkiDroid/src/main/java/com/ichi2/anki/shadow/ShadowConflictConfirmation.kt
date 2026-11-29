/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

/** UI prompt for the one-action conflict acknowledgment. */
fun interface ShadowConflictPrompt {
    suspend fun acknowledge(conflicts: List<ShadowConflict>)
}

/** Contract: conflicts are shown and acknowledged; there is no cancel branch. */
class ShadowConflictConfirmation(
    private val prompt: ShadowConflictPrompt,
) {
    suspend fun confirm(conflicts: List<ShadowConflict>): Boolean {
        if (conflicts.isEmpty()) return false
        prompt.acknowledge(conflicts)
        return true
    }
}
