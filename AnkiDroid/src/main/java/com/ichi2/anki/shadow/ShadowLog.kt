/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import android.content.Context
import android.os.Environment
import com.elvishew.xlog.LogConfiguration
import com.elvishew.xlog.LogLevel
import com.elvishew.xlog.XLog
import com.elvishew.xlog.flattener.ClassicFlattener
import com.elvishew.xlog.printer.AndroidPrinter
import com.elvishew.xlog.printer.file.FilePrinter
import com.elvishew.xlog.printer.file.backup.FileSizeBackupStrategy2
import com.elvishew.xlog.printer.file.clean.FileLastModifiedCleanStrategy
import com.elvishew.xlog.printer.file.naming.DateFileNameGenerator
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shadow-specific file logging.
 *
 * Log files live in the public sdcard/ShadowLogs directory when writable,
 * otherwise in the app-specific external directory. They rotate daily, keep
 * at most 7 days, and rotate at 2 MiB per file.
 */
object ShadowLog {
    const val TAG = "Shadow"

    private const val LOG_DIR = "shadow-logs"
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_FILE_SIZE = 2L * 1024 * 1024

    @Volatile
    private var initialized = false

    @Volatile
    private var resolvedDir: File? = null

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val dir = logDir(context).apply { mkdirs() }
            val config =
                LogConfiguration
                    .Builder()
                    .logLevel(LogLevel.ALL)
                    .tag(TAG)
                    .build()
            val filePrinter =
                FilePrinter
                    .Builder(dir.absolutePath)
                    .fileNameGenerator(DateFileNameGenerator())
                    .backupStrategy(FileSizeBackupStrategy2(MAX_FILE_SIZE, 2))
                    .cleanStrategy(FileLastModifiedCleanStrategy(MAX_AGE_MS))
                    .flattener(ClassicFlattener())
                    .build()
            XLog.init(config, AndroidPrinter(true), filePrinter)
            initialized = true
        }
    }

    fun d(
        tag: String,
        message: String,
    ) {
        if (initialized) XLog.tag(tag).d(message)
    }

    fun i(
        tag: String,
        message: String,
    ) {
        if (initialized) XLog.tag(tag).i(message)
    }

    fun w(
        tag: String,
        message: String,
    ) {
        if (initialized) XLog.tag(tag).w(message)
    }

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        if (!initialized) return
        if (throwable == null) XLog.tag(tag).e(message) else XLog.tag(tag).e(message, throwable)
    }

    @Suppress("DEPRECATION")
    fun logDir(context: Context): File {
        resolvedDir?.let { return it }
        val public = File(Environment.getExternalStorageDirectory(), "ShadowLogs")
        val external = context.getExternalFilesDir(null)?.let { File(it, "ShadowLogs") }
        val dir =
            when {
                canWrite(public) -> public
                external != null && canWrite(external) -> external
                else -> File(context.filesDir, LOG_DIR).apply { mkdirs() }
            }
        resolvedDir = dir
        return dir
    }

    private fun canWrite(dir: File): Boolean {
        if (!dir.exists() && !dir.mkdirs()) return false
        return dir.isDirectory && dir.canWrite()
    }

    fun latestFile(context: Context): File? =
        logDir(context)
            .walkTopDown()
            .filter { it.isFile }
            .maxByOrNull { it.lastModified() }

    fun describe(context: Context): String {
        val dir = logDir(context)
        val files =
            dir
                .walkTopDown()
                .filter { it.isFile }
                .sortedByDescending { it.lastModified() }
                .take(6)
                .toList()
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return buildString {
            append("目录：").append(dir.absolutePath)
            if (files.isEmpty()) {
                append("\n\n还没有日志文件。")
            } else {
                append("\n\n最近文件：")
                files.forEach { file ->
                    append("\n").append(file.name)
                    append("  ").append(formatter.format(Date(file.lastModified())))
                    append("  ").append(file.length()).append(" B")
                }
            }
        }
    }

    fun writeMarker(
        context: Context,
        message: String,
    ) {
        init(context)
        i("Manual", message)
    }
}
