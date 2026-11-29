/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

/** Pure live-pending-card rules used by the Shadow manager. */
data class ShadowPendingProgress(
    val cids: Set<Long>,
) {
    fun mergedWith(actual: Collection<Long>): ShadowPendingProgress = copy(cids = cids + actual)

    fun withoutAnswered(cardId: Long): ShadowPendingProgress = copy(cids = cids - cardId)

    fun isComplete(): Boolean = cids.isEmpty()
}
