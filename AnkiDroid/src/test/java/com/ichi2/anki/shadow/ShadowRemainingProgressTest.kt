/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadowRemainingProgressTest {
    @Test
    fun `answering removes only the answered card`() {
        val pending = ShadowRemainingProgress(setOf(1L, 2L, 3L))
        assertEquals(setOf(2L, 3L), pending.withoutAnswered(1L).cids)
    }

    @Test
    fun `entry merges saved progress with actual deck cards`() {
        val pending = ShadowRemainingProgress(setOf(1L, 2L))
        assertEquals(setOf(1L, 2L, 3L), pending.mergedWith(listOf(3L)).cids)
    }

    @Test
    fun `last answer completes the round`() {
        val pending = ShadowRemainingProgress(setOf(9L))
        assertTrue(pending.withoutAnswered(9L).isComplete())
    }

    @Test
    fun `missing pending cards are not dropped by merge`() {
        val pending = ShadowRemainingProgress(setOf(1L, 2L, 3L))
        assertFalse(pending.mergedWith(listOf(1L)).isComplete())
        assertEquals(setOf(1L, 2L, 3L), pending.mergedWith(listOf(1L)).cids)
    }
}
