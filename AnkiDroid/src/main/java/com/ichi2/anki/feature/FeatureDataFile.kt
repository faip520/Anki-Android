/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.feature

import android.content.Context
import com.ichi2.anki.common.storage.CollectionHelper
import java.io.File

/** JSON files kept inside the user's AnkiDroid directory, so they survive uninstall. */
object FeatureDataFile {
    fun read(
        context: Context,
        name: String,
    ): String? =
        runCatching {
            val file = file(context, name)
            if (file.isFile) file.readText(Charsets.UTF_8) else null
        }.getOrNull()

    fun write(
        context: Context,
        name: String,
        content: String,
    ) {
        runCatching {
            val file = file(context, name)
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, "$name.tmp")
            temporary.writeText(content, Charsets.UTF_8)
            if (!temporary.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
                temporary.delete()
            }
        }
    }

    private fun file(
        context: Context,
        name: String,
    ): File = File(CollectionHelper.getCurrentAnkiDroidDirectory(context), name)
}
