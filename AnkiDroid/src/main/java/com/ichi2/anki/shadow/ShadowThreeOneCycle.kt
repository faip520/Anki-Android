/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

/** Gateway used by the 3+1 cycle, so the ordering can be tested without Android. */
interface ShadowThreeOneGateway {
    suspend fun prepareChild(): Boolean

    suspend fun prepareNormal(): Boolean

    suspend fun childHasCards(): Boolean
}

/**
 * Pure 3 child cards + 1 normal card cycle.
 *
 * The host prepares/reviews for each returned [Turn]. Empty child/normal
 * handling is part of the contract and is covered by tests.
 */
class ShadowThreeOneCycle(
    private val gateway: ShadowThreeOneGateway,
    private val childBatchSize: Int = 3,
) {
    enum class Turn { CHILD, NORMAL, DONE }

    private var childRemaining = 0
    private var childEmpty = false

    suspend fun startChildBatch(): Turn {
        childRemaining = childBatchSize
        childEmpty = false
        return prepareChildTurn()
    }

    suspend fun afterChildAnswer(): Turn {
        if (childRemaining > 0) childRemaining--
        if (childRemaining > 0) {
            if (!gateway.childHasCards()) {
                childEmpty = true
                return prepareNormalTurn()
            }
            return Turn.CHILD
        }
        return prepareNormalTurn()
    }

    suspend fun afterNormalAnswer(): Turn = startChildBatch()

    private suspend fun prepareChildTurn(): Turn {
        if (!gateway.prepareChild()) {
            childEmpty = true
            return prepareNormalTurn()
        }
        return Turn.CHILD
    }

    private suspend fun prepareNormalTurn(): Turn {
        if (gateway.prepareNormal()) return Turn.NORMAL
        if (childEmpty) return Turn.DONE
        return startChildBatch()
    }
}
