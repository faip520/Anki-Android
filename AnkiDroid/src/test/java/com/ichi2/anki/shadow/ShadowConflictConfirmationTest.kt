/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadowConflictConfirmationTest {
    @Test
    fun `empty conflicts do not prompt`() =
        runBlocking {
            var calls = 0
            val confirmation = ShadowConflictConfirmation { calls++ }
            assertFalse(confirmation.confirm(emptyList()))
            assertEquals(0, calls)
        }

    @Test
    fun `one acknowledgment receives the full conflict list`() =
        runBlocking {
            val conflicts =
                listOf(
                    ShadowConflict(1L, "A", 2),
                    ShadowConflict(2L, "B", 3),
                )
            var received: List<ShadowConflict>? = null
            val confirmation = ShadowConflictConfirmation { received = it }

            assertTrue(confirmation.confirm(conflicts))
            assertEquals(conflicts, received)
        }
}
