/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 *
 * Low-overhead sync diagnostics, kept independent from the sync implementation.
 */

package com.ichi2.anki

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import com.ichi2.anki.settings.Prefs
import com.ichi2.anki.sync.SyncAuth
import timber.log.Timber
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.URI
import java.time.Instant
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object SyncDiagnostics {
    private const val FILE_NAME = "anki-sync-log.txt"
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val MAX_QUEUE = 4096
    private const val FLUSH_MARKER = "\u0000flush"

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastNetworkFingerprint: String? = null

    private val queue = LinkedBlockingQueue<String>(MAX_QUEUE)
    private val writerStarted = AtomicBoolean(false)

    fun init(context: Context) {
        if (logFile != null) return
        appContext = context.applicationContext
        logFile = resolveLogFile(context)
        startWriter()
        write(
            "INIT",
            "processStart=${Instant.now()} package=${BuildConfig.APPLICATION_ID} " +
                "version=${BuildConfig.VERSION_NAME} code=${BuildConfig.VERSION_CODE} " +
                "sdk=${Build.VERSION.SDK_INT} android=${Build.VERSION.RELEASE} " +
                "device=${Build.MANUFACTURER} ${Build.MODEL} pid=${android.os.Process.myPid()} " +
                "logFile=${logFile?.absolutePath}",
        )
        logNetwork("startup")
        registerNetworkCallback(context)
        logDnsAsync("startup")
    }

    fun filePath(): String? = logFile?.absolutePath

    fun log(
        stage: String,
        message: String,
    ) {
        write(stage, message)
    }

    fun logThrowable(
        stage: String,
        throwable: Throwable,
    ) {
        write(
            "ERROR",
            "stage=$stage type=${throwable.javaClass.name} message=${throwable.message} " +
                "localized=${throwable.localizedMessage}",
        )
        var cause: Throwable? = throwable
        var depth = 0
        while (cause != null && depth < 8) {
            write("CAUSE[$depth]", "${cause.javaClass.name}: ${cause.message}")
            cause = cause.cause
            depth++
        }
        write("STACK", Log.getStackTraceString(throwable))
        flush()
    }

    fun flush() {
        if (logFile != null) {
            queue.offer(FLUSH_MARKER)
        }
    }

    fun logSyncConfig(stage: String) {
        write(
            "CONFIG",
            "stage=$stage currentUri=${redact(Prefs.currentSyncUri.orEmpty())} " +
                "customEnabled=${Prefs.isCustomSyncEnabled} " +
                "customUri=${redact(Prefs.customSyncUri.orEmpty())} " +
                "timeoutSecs=${Prefs.networkTimeoutSecs} " +
                "hkeyPresent=${!Prefs.hkey.isNullOrEmpty()} lastSyncTime=${Prefs.lastSyncTime}",
        )
    }

    fun logAuth(
        stage: String,
        auth: SyncAuth?,
    ) {
        write(
            "AUTH",
            "stage=$stage endpoint=${redact(auth?.endpoint ?: "<default>")} " +
                "hkeyPresent=${!auth?.hkey.isNullOrEmpty()}",
        )
    }

    fun logNetwork(stage: String) {
        val context = appContext ?: return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val active = cm.activeNetwork
        val activeText =
            if (active == null) {
                "active=null"
            } else {
                "active=$active ${describe(cm, active)}"
            }
        write(
            "NETWORK",
            "stage=$stage metered=${runCatching { cm.isActiveNetworkMetered }.getOrNull()} $activeText",
        )
    }

    fun logDnsAsync(stage: String) {
        val host = endpointHost() ?: return
        Thread(
            {
                val result =
                    runCatching {
                        InetAddress.getAllByName(host).joinToString(",") { it.hostAddress.orEmpty() }
                    }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
                write("DNS", "stage=$stage host=$host result=$result")
            },
            "sync-diagnostics-dns",
        ).apply { isDaemon = true }.start()
    }

    private fun describe(
        cm: ConnectivityManager,
        network: Network,
    ): String {
        val caps = cm.getNetworkCapabilities(network)
        val lp = cm.getLinkProperties(network)
        val transports =
            buildList {
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("vpn")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("wifi")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("cell")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ethernet")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) == true) add("bt")
            }.joinToString("+")
        return "iface=${lp?.interfaceName} transports=$transports " +
            "validated=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} " +
            "notRoaming=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                caps?.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING,
                )
            } else {
                null
            }} " +
            "proxy=${lp?.httpProxy} dns=${lp?.dnsServers?.joinToString(",")} " +
            "domains=${lp?.domains} " +
            "addresses=${lp?.linkAddresses?.joinToString(",")} " +
            "routes=${lp?.routes?.joinToString(",")}"
    }

    private fun registerNetworkCallback(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        logNetworkIfChanged("network-available")
                    }

                    override fun onLost(network: Network) {
                        write("NETWORK", "stage=network-lost network=$network")
                        lastNetworkFingerprint = null
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        logNetworkIfChanged("network-capabilities")
                    }

                    override fun onLinkPropertiesChanged(
                        network: Network,
                        linkProperties: LinkProperties,
                    ) {
                        logNetworkIfChanged("network-link-properties")
                    }
                },
            )
        }.onFailure { write("NETWORK", "stage=register-callback error=${it.javaClass.name}: ${it.message}") }
    }

    private fun logNetworkIfChanged(stage: String) {
        val context = appContext ?: return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val active = cm.activeNetwork
        val fingerprint =
            if (active == null) {
                "null"
            } else {
                val caps = cm.getNetworkCapabilities(active)
                val lp = cm.getLinkProperties(active)
                "${caps?.toString()}|${lp?.toString()}"
            }
        if (fingerprint == lastNetworkFingerprint) return
        lastNetworkFingerprint = fingerprint
        logNetwork(stage)
    }

    private fun endpointHost(): String? {
        val raw =
            Prefs.customSyncUri.takeIf { Prefs.isCustomSyncEnabled && !it.isNullOrBlank() }
                ?: Prefs.currentSyncUri
                ?: return "sync.ankiweb.net"
        return runCatching { URI(raw).host }.getOrNull() ?: "sync.ankiweb.net"
    }

    private fun redact(value: String): String =
        value.replace(Regex("(hkey|password|token)=[^&]+", RegexOption.IGNORE_CASE), "$1=<redacted>")

    @SuppressLint("ScopedStorage")
    private fun resolveLogFile(context: Context): File {
        val root = File(Environment.getExternalStorageDirectory(), FILE_NAME)
        if (canWrite(root)) return root
        val external = context.getExternalFilesDir(null)?.let { File(it, FILE_NAME) }
        if (external != null && canWrite(external)) return external
        return File(context.filesDir, FILE_NAME)
    }

    private fun canWrite(file: File): Boolean =
        runCatching {
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).use { it.write(ByteArray(0)) }
            true
        }.getOrDefault(false)

    private fun write(
        stage: String,
        message: String,
    ) {
        if (logFile == null) return
        val line = "[${Instant.now()}] [${SystemClock.elapsedRealtime()}ms] [$stage] $message"
        if (!queue.offer(line)) {
            queue.poll()
            queue.offer(line)
        }
    }

    private fun startWriter() {
        if (!writerStarted.compareAndSet(false, true)) return
        val initialFile = logFile ?: return
        Thread(
            {
                var output: BufferedWriter? = null

                fun openOutput() {
                    output?.close()
                    output = BufferedWriter(OutputStreamWriter(FileOutputStream(initialFile, true), Charsets.UTF_8))
                }
                try {
                    openOutput()
                    while (true) {
                        val first = queue.poll(1, TimeUnit.SECONDS) ?: continue
                        val batch = ArrayList<String>(128)
                        batch.add(first)
                        queue.drainTo(batch, 511)
                        for (line in batch) {
                            if (line != FLUSH_MARKER) {
                                output?.write(line)
                                output?.newLine()
                            }
                        }
                        output?.flush()
                        val file = logFile
                        if (file != null && file.length() > MAX_BYTES) {
                            output?.close()
                            val old = File(file.parentFile, "$FILE_NAME.old")
                            old.delete()
                            file.renameTo(old)
                            openOutput()
                        }
                    }
                } catch (e: Exception) {
                    Log.e("SyncDiagnostics", "writer stopped", e)
                }
            },
            "sync-diagnostics-writer",
        ).apply { isDaemon = true }.start()
    }

    class FileLogTree : Timber.Tree() {
        override fun log(
            priority: Int,
            tag: String?,
            message: String,
            t: Throwable?,
        ) {
            if (priority < Log.INFO) return
            val throwableText = t?.let { "\n${Log.getStackTraceString(it)}" }.orEmpty()
            write("TIMBER/${tag ?: "?"}", "$message$throwableText")
        }
    }
}
