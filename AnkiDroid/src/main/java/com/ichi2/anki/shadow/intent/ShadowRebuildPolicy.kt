/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow.intent

import kotlinx.serialization.Serializable

@Serializable
enum class ShadowRebuildPolicy {
    NONE,
    EVERY_ENTRY,
    DAILY_FIRST,
}
