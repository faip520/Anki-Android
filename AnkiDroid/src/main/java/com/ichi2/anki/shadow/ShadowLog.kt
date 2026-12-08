/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.shadow

import android.content.Context
import android.os.Environment
import com.ichi2.anki.common.time.TimeManager
import com.tencent.mars.xlog.Log
import com.tencent.mars.xlog.Xlog
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shadow-specific file logging.
 *
 * Log files live in the public sdcard/ShadowLogs directory when writable,
 * otherwise in the app-specific external directory. They rotate daily, keep
 * at most 7 days, and rotate at 2 MiB per file. Mars XLog writes through
 * mmap, so already-written pages survive a normal process crash.
 */
object ShadowLog {
    const val TAG = "Shadow"

    private const val LOG_DIR = "shadow-logs"
    private const val MAX_AGE_SECONDS = 7L * 24 * 60 * 60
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
            val cacheDir = File(context.filesDir, "xlog-cache").apply { mkdirs() }
            val nativeReady =
                runCatching {
                    System.loadLibrary("c++_shared")
                    System.loadLibrary("marsxlog")
                }.isSuccess
            if (!nativeReady) return
            val xlog = Xlog()
            Log.setLogImp(xlog)
            Log.setConsoleLogOpen(android.util.Log.isLoggable(TAG, android.util.Log.DEBUG))
            xlog.appenderOpen(
                Xlog.LEVEL_DEBUG,
                Xlog.AppednerModeAsync,
                cacheDir.absolutePath,
                dir.absolutePath,
                "shadow",
                0,
            )
            xlog.setMaxFileSize(0, MAX_FILE_SIZE)
            xlog.setMaxAliveTime(0, MAX_AGE_SECONDS)
            initialized = true
        }
    }

    fun d(
        tag: String,
        message: String,
    ) {
        if (initialized) Log.d(tag, message)
    }

    fun i(
        tag: String,
        message: String,
    ) {
        if (initialized) Log.i(tag, message)
    }

    fun w(
        tag: String,
        message: String,
    ) {
        if (initialized) Log.w(tag, message)
    }

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        if (!initialized) return
        if (throwable == null) {
            Log.e(tag, message)
        } else {
            Log.printErrStackTrace(tag, throwable, "%s", message)
        }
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
        if (initialized) Log.appenderFlushSync(true)
    }

    fun flush() {
        if (initialized) Log.appenderFlushSync(true)
    }

    /**
     * Best-effort synchronous crash log. This is installed before the existing
     * filter/ACRA chain so a JVM crash still writes a stack even if XLog's
     * asynchronous worker has no time to flush.
     */
    fun installCrashHandler(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val handler =
            Thread.UncaughtExceptionHandler { thread, throwable ->
                runCatching { writeCrashSync(appContext, thread, throwable) }
                previous?.uncaughtException(thread, throwable)
            }
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private fun writeCrashSync(
        context: Context,
        thread: Thread,
        throwable: Throwable,
    ) {
        val dir = logDir(context).apply { mkdirs() }
        val now = TimeManager.time.intTimeMS()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val file = File(dir, "crash-$stamp.log")
        val stack = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        FileOutputStream(file, true).use { output ->
            output.write(
                "time=${Date(now)}\nthread=${thread.name}\n$stack\n".toByteArray(Charsets.UTF_8),
            )
            output.fd.sync()
        }
    }
}
