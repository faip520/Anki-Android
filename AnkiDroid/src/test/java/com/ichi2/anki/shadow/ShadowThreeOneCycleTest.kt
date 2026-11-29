/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import com.ichi2.anki.shadow.ShadowThreeOneCycle.Turn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadowThreeOneCycleTest {
    @Test
    fun `three child cards then one normal card repeats`() =
        runBlocking {
            val gateway = FakeShadowGateway()
            val cycle = ShadowThreeOneCycle(gateway)

            assertEquals(Turn.CHILD, cycle.startChildBatch())
            assertEquals(Turn.CHILD, cycle.afterChildAnswer())
            assertEquals(Turn.CHILD, cycle.afterChildAnswer())
            assertEquals(Turn.NORMAL, cycle.afterChildAnswer())
            assertEquals(Turn.CHILD, cycle.afterNormalAnswer())
            assertEquals(Turn.CHILD, cycle.afterChildAnswer())
        }

    @Test
    fun `empty child skips to normal and stays normal when normal has cards`() =
        runBlocking {
            val gateway = FakeShadowGateway(childReady = false)
            val cycle = ShadowThreeOneCycle(gateway)

            assertEquals(Turn.NORMAL, cycle.startChildBatch())
            assertEquals(Turn.NORMAL, cycle.afterNormalAnswer())
            assertTrue(gateway.normalPreparations >= 2)
        }

    @Test
    fun `child becoming empty after one card skips remaining batch`() =
        runBlocking {
            val gateway = FakeShadowGateway()
            val cycle = ShadowThreeOneCycle(gateway)

            assertEquals(Turn.CHILD, cycle.startChildBatch())
            gateway.childCards = false
            assertEquals(Turn.NORMAL, cycle.afterChildAnswer())
        }

    @Test
    fun `both sides empty ends the cycle`() =
        runBlocking {
            val gateway = FakeShadowGateway(childReady = false, normalReady = false)
            val cycle = ShadowThreeOneCycle(gateway)
            assertEquals(Turn.DONE, cycle.startChildBatch())
        }

    @Test
    fun `normal empty keeps the child batches running`() =
        runBlocking {
            val gateway = FakeShadowGateway(normalReady = false)
            val cycle = ShadowThreeOneCycle(gateway)

            assertEquals(Turn.CHILD, cycle.startChildBatch())
            assertEquals(Turn.CHILD, cycle.afterChildAnswer())
            assertEquals(Turn.CHILD, cycle.afterChildAnswer())
            assertEquals(Turn.CHILD, cycle.afterChildAnswer())
            assertTrue(gateway.childPreparations >= 2)
        }
}
