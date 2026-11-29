/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

/** Controllable gateway for the 3+1 contract tests. */
class FakeShadowGateway(
    var childReady: Boolean = true,
    var normalReady: Boolean = true,
    var childCards: Boolean = true,
) : ShadowThreeOneGateway {
    var childPreparations = 0
    var normalPreparations = 0
    var childCardChecks = 0

    override suspend fun prepareChild(): Boolean {
        childPreparations++
        return childReady
    }

    override suspend fun prepareNormal(): Boolean {
        normalPreparations++
        return normalReady
    }

    override suspend fun childHasCards(): Boolean {
        childCardChecks++
        return childCards
    }
}
