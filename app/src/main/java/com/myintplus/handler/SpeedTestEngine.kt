package com.myintplus.handler

import com.myintplus.AppConfig
import com.myintplus.util.LogUtil
import com.myintplus.util.NetworkClientProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

enum class SpeedTestPhase {
    IDLE,
    PING,
    DOWNLOAD,
    UPLOAD,
    COMPLETED,
    ERROR,
}

data class SpeedTestProgress(
    val phase: SpeedTestPhase = SpeedTestPhase.IDLE,
    val pingMs: Long? = null,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val errorMessage: String? = null,
) {
    val isRunning: Boolean
        get() = phase == SpeedTestPhase.PING ||
            phase == SpeedTestPhase.DOWNLOAD ||
            phase == SpeedTestPhase.UPLOAD
}

object SpeedTestEngine {
    const val TIMEOUT_ERROR_MESSAGE = "Bağlantı zaman aşımına uğradı veya internet erişimi yok"

    private const val PING_PRIMARY_URL = "https://www.gstatic.com/generate_204"
    private const val PING_FALLBACK_URL = "https://1.1.1.1/cdn-cgi/trace"
    private const val DOWNLOAD_PRIMARY_URL = "https://speed.cloudflare.com/__down?bytes=20000000"
    private const val DOWNLOAD_FALLBACK_URL = "https://proof.ovh.net/files/10Mb.dat"
    private const val UPLOAD_PRIMARY_URL = "https://speed.cloudflare.com/__up"
    private const val UPLOAD_FALLBACK_URL = "https://httpbin.org/post"

    private const val DNS_TIMEOUT_MS = 3_000L
    private const val PING_TOTAL_REQUESTS = 3
    private const val PING_STAGE_TIMEOUT_MS = 12_000L
    private const val DOWNLOAD_STREAM_DURATION_MS = 8_000L
    private const val DOWNLOAD_STAGE_TIMEOUT_MS = 12_000L
    private const val UPLOAD_STREAM_DURATION_MS = 6_000L
    private const val UPLOAD_STAGE_TIMEOUT_MS = 10_000L
    private const val TICK_INTERVAL_MS = 250L
    private const val UPLOAD_TOTAL_BYTES = 5 * 1024 * 1024
    private const val IO_BUFFER_SIZE = 16 * 1024

    private val TR_LOCALE = Locale.forLanguageTag("tr-TR")
    private val OCTET_STREAM = "application/octet-stream".toMediaType()
    private val ZERO_BUFFER = ByteArray(IO_BUFFER_SIZE)

    internal fun resolveHostWithTimeout(
        hostname: String,
        timeoutMs: Long = DNS_TIMEOUT_MS,
        lookup: (String) -> List<InetAddress> = { host -> Dns.SYSTEM.lookup(host) },
    ): List<InetAddress> = NetworkClientProvider.resolveHostResilient(
        hostname = hostname,
        timeoutMs = timeoutMs,
        systemLookup = lookup,
    )

    internal fun buildClientForCurrentNetwork(
        isVpnRunning: Boolean = runCatching { MmkvManager.isVpnCoreRunning() }.getOrDefault(false),
        useHttpProxyFallback: Boolean = false,
    ): OkHttpClient {
        val builder = NetworkClientProvider.newBuilder()
            .dns(NetworkClientProvider.resilientDns)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)

        if (isVpnRunning) {
            val proxy = if (useHttpProxyFallback) {
                Proxy(Proxy.Type.HTTP, InetSocketAddress(AppConfig.LOOPBACK, SettingsManager.getHttpPort()))
            } else {
                Proxy(Proxy.Type.SOCKS, InetSocketAddress(AppConfig.LOOPBACK, SettingsManager.getSocksPort()))
            }
            builder.proxy(proxy)
        } else {
            builder.proxy(Proxy.NO_PROXY)
        }
        return builder.build()
    }

    suspend fun runSpeedTest(onProgress: (SpeedTestProgress) -> Unit) = withContext(Dispatchers.IO) {
        val activeCalls = Collections.synchronizedSet(mutableSetOf<Call>())
        var pingResult: Long? = null
        var downloadResult: Double? = null
        var uploadResult: Double? = null

        fun emit(phase: SpeedTestPhase, errorMessage: String? = null) {
            onProgress(
                SpeedTestProgress(
                    phase = phase,
                    pingMs = pingResult,
                    downloadMbps = downloadResult,
                    uploadMbps = uploadResult,
                    errorMessage = errorMessage,
                )
            )
        }

        val vpnRunning = runCatching { MmkvManager.isVpnCoreRunning() }.getOrDefault(false)
        var activeClient = buildClientForCurrentNetwork(isVpnRunning = vpnRunning, useHttpProxyFallback = false)

        try {
            // Phase 1: Ping (automatically falls back to local HTTP proxy if SOCKS5 proxy handshake fails while VPN active)
            emit(SpeedTestPhase.PING)
            pingResult = withTimeoutOrNull(PING_STAGE_TIMEOUT_MS) {
                try {
                    val primaryPing = measurePingMedianMs(activeClient, activeCalls)
                    if (primaryPing != null || !vpnRunning) {
                        primaryPing
                    } else {
                        val httpFallbackClient = buildClientForCurrentNetwork(
                            isVpnRunning = true,
                            useHttpProxyFallback = true,
                        )
                        val fallbackPing = measurePingMedianMs(httpFallbackClient, activeCalls)
                        if (fallbackPing != null) {
                            activeClient = httpFallbackClient
                        }
                        fallbackPing
                    }
                } finally {
                    cancelAll(activeCalls)
                }
            }
            if (pingResult == null) {
                emit(SpeedTestPhase.ERROR, errorMessage = TIMEOUT_ERROR_MESSAGE)
                return@withContext
            }

            // Phase 2: Download (deterministic sequential stream, 8s bounded + 250ms ticks)
            emit(SpeedTestPhase.DOWNLOAD)
            downloadResult = withTimeoutOrNull(DOWNLOAD_STAGE_TIMEOUT_MS) {
                try {
                    measureDownloadMbps(activeClient, activeCalls) { liveMbps ->
                        downloadResult = liveMbps
                        emit(SpeedTestPhase.DOWNLOAD)
                    }
                } finally {
                    cancelAll(activeCalls)
                }
            }
            if (downloadResult == null) {
                emit(SpeedTestPhase.ERROR, errorMessage = TIMEOUT_ERROR_MESSAGE)
                return@withContext
            }

            // Phase 3: Upload (deterministic sequential stream, 6s bounded + 250ms ticks)
            emit(SpeedTestPhase.UPLOAD)
            uploadResult = withTimeoutOrNull(UPLOAD_STAGE_TIMEOUT_MS) {
                try {
                    measureUploadMbps(activeClient, activeCalls) { liveMbps ->
                        uploadResult = liveMbps
                        emit(SpeedTestPhase.UPLOAD)
                    }
                } finally {
                    cancelAll(activeCalls)
                }
            }
            if (uploadResult == null) {
                emit(SpeedTestPhase.ERROR, errorMessage = TIMEOUT_ERROR_MESSAGE)
                return@withContext
            }

            emit(SpeedTestPhase.COMPLETED)
        } catch (cancelled: CancellationException) {
            cancelAll(activeCalls)
            throw cancelled
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "SpeedTestEngine failed", e)
            cancelAll(activeCalls)
            emit(SpeedTestPhase.ERROR, errorMessage = TIMEOUT_ERROR_MESSAGE)
        } finally {
            cancelAll(activeCalls)
        }
    }

    private suspend fun measurePingMedianMs(
        client: OkHttpClient,
        activeCalls: MutableSet<Call>,
    ): Long? {
        val primarySamples = runPingSequence(client, PING_PRIMARY_URL, activeCalls)
        val samples = if (primarySamples.isNotEmpty()) {
            primarySamples
        } else {
            runPingSequence(client, PING_FALLBACK_URL, activeCalls)
        }
        return computeMedianLatencyMs(samples)
    }

    private suspend fun runPingSequence(
        client: OkHttpClient,
        url: String,
        activeCalls: MutableSet<Call>,
    ): List<Long> {
        val samples = mutableListOf<Long>()
        for (i in 0 until PING_TOTAL_REQUESTS) {
            if (!coroutineContext.isActive) break
            val request = Request.Builder()
                .url(url)
                .header("Cache-Control", "no-cache")
                .head()
                .build()
            val call = client.newCall(request)
            activeCalls.add(call)
            try {
                val startNs = System.nanoTime()
                call.execute().use { response ->
                    response.body?.close()
                    if (response.isSuccessful || response.code == 204) {
                        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                        samples.add(elapsedMs)
                    } else if (i == 0) {
                        return emptyList()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (i == 0 && samples.isEmpty()) return emptyList()
                LogUtil.d(AppConfig.TAG, "Ping attempt $i failed for $url: ${e.message}")
            } finally {
                activeCalls.remove(call)
            }
        }
        return samples
    }

    private suspend fun measureDownloadMbps(
        client: OkHttpClient,
        activeCalls: MutableSet<Call>,
        onLiveMbps: (Double) -> Unit,
    ): Double? = coroutineScope {
        val totalBytes = AtomicLong(0L)
        val stopSignal = AtomicBoolean(false)
        val startNs = System.nanoTime()

        val stopTimerJob: Job = launch(Dispatchers.IO) {
            delay(DOWNLOAD_STREAM_DURATION_MS)
            stopSignal.set(true)
            cancelAll(activeCalls)
        }
        val tickerJob: Job = launchTicker(startNs, totalBytes, stopSignal, onLiveMbps)

        try {
            val urls = listOf(DOWNLOAD_PRIMARY_URL, DOWNLOAD_FALLBACK_URL)
            val buffer = ByteArray(IO_BUFFER_SIZE)
            for (url in urls) {
                if (!isActive || stopSignal.get()) break
                var consecutiveFailures = 0
                while (isActive && !stopSignal.get() && consecutiveFailures < 2) {
                    val request = Request.Builder()
                        .url(url)
                        .header("Cache-Control", "no-cache")
                        .get()
                        .build()
                    val call = client.newCall(request)
                    activeCalls.add(call)
                    try {
                        call.execute().use { response ->
                            if (!response.isSuccessful) {
                                consecutiveFailures++
                                return@use
                            }
                            val stream = response.body?.byteStream() ?: run {
                                consecutiveFailures++
                                return@use
                            }
                            consecutiveFailures = 0
                            while (isActive && !stopSignal.get()) {
                                val read = stream.read(buffer)
                                if (read <= 0) break
                                totalBytes.addAndGet(read.toLong())
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: IOException) {
                        if (stopSignal.get() || !isActive) break
                        consecutiveFailures++
                        LogUtil.d(AppConfig.TAG, "Download stream error ($url): ${e.message}")
                        delay(80)
                    } finally {
                        activeCalls.remove(call)
                    }
                }
                if (totalBytes.get() > 0L) break
            }
        } finally {
            stopSignal.set(true)
            stopTimerJob.cancel()
            tickerJob.cancel()
            cancelAll(activeCalls)
        }

        val bytes = totalBytes.get()
        if (bytes <= 0L) return@coroutineScope null
        val finalMbps = computeMbps(bytes, System.nanoTime() - startNs)
        onLiveMbps(finalMbps)
        finalMbps
    }

    private suspend fun measureUploadMbps(
        client: OkHttpClient,
        activeCalls: MutableSet<Call>,
        onLiveMbps: (Double) -> Unit,
    ): Double? = coroutineScope {
        val primaryHealthy = probeUploadEndpoint(client, UPLOAD_PRIMARY_URL, activeCalls)
        val targetUrl = if (primaryHealthy) {
            UPLOAD_PRIMARY_URL
        } else {
            val fallbackHealthy = probeUploadEndpoint(client, UPLOAD_FALLBACK_URL, activeCalls)
            if (!fallbackHealthy) return@coroutineScope null
            UPLOAD_FALLBACK_URL
        }

        val totalBytes = AtomicLong(0L)
        val stopSignal = AtomicBoolean(false)
        val startNs = System.nanoTime()

        val stopTimerJob: Job = launch(Dispatchers.IO) {
            delay(UPLOAD_STREAM_DURATION_MS)
            stopSignal.set(true)
            cancelAll(activeCalls)
        }
        val tickerJob: Job = launchTicker(startNs, totalBytes, stopSignal, onLiveMbps)

        try {
            while (isActive && !stopSignal.get()) {
                val body = CountingUploadRequestBody(
                    totalSizeBytes = UPLOAD_TOTAL_BYTES,
                    stopSignal = stopSignal,
                    totalCounter = totalBytes,
                )
                val request = Request.Builder()
                    .url(targetUrl)
                    .header("Cache-Control", "no-cache")
                    .post(body)
                    .build()
                val call = client.newCall(request)
                activeCalls.add(call)
                try {
                    call.execute().use { response ->
                        response.body?.close()
                        if (!response.isSuccessful && totalBytes.get() <= 0L) {
                            return@coroutineScope null
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: IOException) {
                    if (stopSignal.get() || !isActive) break
                    LogUtil.d(AppConfig.TAG, "Upload stream error: ${e.message}")
                    if (totalBytes.get() <= 0L) {
                        return@coroutineScope null
                    }
                    break
                } finally {
                    activeCalls.remove(call)
                }
            }
        } finally {
            stopSignal.set(true)
            stopTimerJob.cancel()
            tickerJob.cancel()
            cancelAll(activeCalls)
        }

        val bytes = totalBytes.get()
        if (bytes <= 0L) return@coroutineScope null
        val finalMbps = computeMbps(bytes, System.nanoTime() - startNs)
        onLiveMbps(finalMbps)
        finalMbps
    }

    private suspend fun probeUploadEndpoint(
        client: OkHttpClient,
        url: String,
        activeCalls: MutableSet<Call>,
    ): Boolean {
        if (!coroutineContext.isActive) return false
        val body = object : RequestBody() {
            override fun contentType() = OCTET_STREAM
            override fun contentLength() = 1024L
            override fun writeTo(sink: BufferedSink) {
                sink.write(ZERO_BUFFER, 0, 1024)
            }
        }
        val request = Request.Builder().url(url).post(body).build()
        val call = client.newCall(request)
        activeCalls.add(call)
        return try {
            call.execute().use { it.isSuccessful }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            activeCalls.remove(call)
        }
    }

    private fun CoroutineScope.launchTicker(
        startNs: Long,
        totalBytes: AtomicLong,
        stopSignal: AtomicBoolean,
        onLiveMbps: (Double) -> Unit,
    ): Job = launch(Dispatchers.IO) {
        while (isActive && !stopSignal.get()) {
            delay(TICK_INTERVAL_MS)
            if (stopSignal.get() || !isActive) break
            val bytes = totalBytes.get()
            if (bytes > 0L) {
                onLiveMbps(computeMbps(bytes, System.nanoTime() - startNs))
            }
        }
    }

    private class CountingUploadRequestBody(
        private val totalSizeBytes: Int,
        private val stopSignal: AtomicBoolean,
        private val totalCounter: AtomicLong,
    ) : RequestBody() {
        override fun contentType() = OCTET_STREAM
        override fun contentLength(): Long = totalSizeBytes.toLong()

        override fun writeTo(sink: BufferedSink) {
            var remaining = totalSizeBytes
            while (remaining > 0 && !stopSignal.get()) {
                val toWrite = minOf(remaining, ZERO_BUFFER.size)
                sink.write(ZERO_BUFFER, 0, toWrite)
                totalCounter.addAndGet(toWrite.toLong())
                remaining -= toWrite
            }
            if (stopSignal.get()) {
                throw IOException("Speed test cancelled")
            }
        }
    }

    private fun cancelAll(calls: MutableSet<Call>) {
        val snapshot = synchronized(calls) { calls.toList() }
        snapshot.forEach { call ->
            runCatching { call.cancel() }
        }
    }

    internal fun computeMedianLatencyMs(samples: List<Long>): Long? {
        if (samples.isEmpty()) return null
        val effective = if (samples.size > 1) samples.drop(1) else samples
        val sorted = effective.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2L
        }
    }

    internal fun computeMbps(totalBytes: Long, elapsedNanos: Long): Double {
        if (totalBytes <= 0L || elapsedNanos <= 0L) return 0.0
        val elapsedSeconds = elapsedNanos / 1_000_000_000.0
        return (totalBytes * 8.0) / (elapsedSeconds * 1_000_000.0)
    }

    fun formatSpeedMbpsTr(mbps: Double?): String {
        if (mbps == null) return "—"
        return String.format(TR_LOCALE, "%.1f", mbps)
    }

    fun formatPingMsTr(pingMs: Long?): String {
        if (pingMs == null) return "—"
        return pingMs.toString()
    }
}
