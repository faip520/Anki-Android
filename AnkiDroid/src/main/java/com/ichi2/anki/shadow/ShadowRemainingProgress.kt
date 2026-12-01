/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

/** Pure live-pending-card rules used by the Shadow manager. */
data class ShadowRemainingProgress(
    val cids: Set<Long>,
) {
    fun mergedWith(actual: Collection<Long>): ShadowRemainingProgress = copy(cids = cids + actual)

    fun withoutAnswered(cardId: Long): ShadowRemainingProgress = copy(cids = cids - cardId)

    fun isComplete(): Boolean = cids.isEmpty()
}
