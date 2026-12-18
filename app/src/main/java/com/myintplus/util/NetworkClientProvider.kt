package com.myintplus.util

import com.google.gson.JsonParser
import com.myintplus.AppConfig
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsManager
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Shared OkHttp client, connection pool, Cloudflare DoH DNS fallback,
 * and resilient tunnel/direct execution helper.
 * @author Rıdvan Bişi
 */
object NetworkClientProvider {

    private const val DNS_TIMEOUT_MS = 3_000L
    private const val DOH_CACHE_TTL_MS = 120_000L

    private data class CachedDnsEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    private val dohCache = ConcurrentHashMap<String, CachedDnsEntry>()

    private val dnsExecutor: ExecutorService by lazy {
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "myint-dns").apply { isDaemon = true }
        }
    }

    private val sharedConnectionPool = ConnectionPool(
        maxIdleConnections = 12,
        keepAliveDuration = 5,
        timeUnit = TimeUnit.MINUTES,
    )

    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 12
    }

    /**
     * Bootstraps Cloudflare DoH endpoints directly via static IP literals so DoH itself
     * never depends on ISP/system DNS.
     */
    private val dohBootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return when (hostname.lowercase()) {
                AppConfig.DNS_CLOUDFLARE_DNS_DOMAIN,
                AppConfig.DNS_CLOUDFLARE_ONEDOT_DNS_DOMAIN,
                AppConfig.DNS_CLOUDFLARE_ONE_DOMAIN -> listOf(
                    InetAddress.getByName("1.1.1.1"),
                    InetAddress.getByName("1.0.0.1"),
                    InetAddress.getByName("104.16.248.249"),
                    InetAddress.getByName("104.16.249.249"),
                )
                else -> resolveSystemWithTimeout(hostname, DNS_TIMEOUT_MS)
            }
        }
    }

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .dns(dohBootstrapDns)
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .callTimeout(3500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    val resilientDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            resolveHostResilient(hostname, DNS_TIMEOUT_MS)
    }

    val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .dns(resilientDns)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun newBuilder(): OkHttpClient.Builder = sharedClient.newBuilder()

    fun evictIdleConnections() {
        runCatching { sharedConnectionPool.evictAll() }
    }

    fun buildTunnelClient(useHttpFallback: Boolean = false): OkHttpClient {
        val proxy = if (useHttpFallback) {
            Proxy(Proxy.Type.HTTP, InetSocketAddress(AppConfig.LOOPBACK, SettingsManager.getHttpPort()))
        } else {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress(AppConfig.LOOPBACK, SettingsManager.getSocksPort()))
        }
        return sharedClient.newBuilder()
            .proxy(proxy)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * Executes an HTTP request cleanly whether VPN is connected or idle:
     * - When VPN core is running: tries local SOCKS5/HTTP tunnel first, falls back to direct client on IOException.
     * - Retries up to 2 times on transient socket errors and evicts stale pooled sockets between attempts.
     */
    @Throws(IOException::class)
    fun executeSupabaseResilient(request: Request): Response {
        val vpnRunning = runCatching { MmkvManager.isVpnCoreRunning() }.getOrDefault(false)
        val clients = if (vpnRunning) {
            listOf(
                buildTunnelClient(useHttpFallback = false),
                buildTunnelClient(useHttpFallback = true),
                sharedClient,
            )
        } else {
            listOf(sharedClient, sharedClient)
        }

        var lastException: IOException? = null
        val maxAttempts = clients.size.coerceAtLeast(2)
        for (attempt in 0 until maxAttempts) {
            val client = clients[attempt.coerceAtMost(clients.lastIndex)]
            try {
                return client.newCall(request).execute()
            } catch (e: IOException) {
                lastException = e
                evictIdleConnections()
                if (attempt + 1 < maxAttempts) {
                    try {
                        Thread.sleep(200L * (attempt + 1))
                    } catch (ie: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw e
                    }
                }
            }
        }
        throw lastException ?: IOException("Request failed")
    }

    internal fun resolveHostResilient(
        hostname: String,
        timeoutMs: Long = DNS_TIMEOUT_MS,
        systemLookup: (String) -> List<InetAddress> = { host -> Dns.SYSTEM.lookup(host) },
        dohLookup: (String) -> List<InetAddress> = { host -> queryCloudflareDoh(host) },
    ): List<InetAddress> {
        val trimmed = hostname.trim()
        if (trimmed.isEmpty()) {
            throw UnknownHostException("Empty hostname")
        }
        if (Utils.isPureIpAddress(trimmed)) {
            return listOf(InetAddress.getByName(trimmed))
        }

        return try {
            resolveWithExecutor(trimmed, timeoutMs, systemLookup)
        } catch (systemError: UnknownHostException) {
            val now = System.currentTimeMillis()
            val cached = dohCache[trimmed.lowercase()]
            if (cached != null && cached.expiresAtMs > now && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }
            val dohAddresses = runCatching { dohLookup(trimmed) }.getOrNull().orEmpty()
            if (dohAddresses.isNotEmpty()) {
                dohCache[trimmed.lowercase()] = CachedDnsEntry(
                    addresses = dohAddresses,
                    expiresAtMs = now + DOH_CACHE_TTL_MS,
                )
                return dohAddresses
            }
            throw systemError
        }
    }

    private fun resolveSystemWithTimeout(hostname: String, timeoutMs: Long): List<InetAddress> =
        resolveWithExecutor(hostname, timeoutMs) { host -> Dns.SYSTEM.lookup(host) }

    private fun resolveWithExecutor(
        hostname: String,
        timeoutMs: Long,
        lookup: (String) -> List<InetAddress>,
    ): List<InetAddress> {
        val future = dnsExecutor.submit(Callable { lookup(hostname) })
        return try {
            val resolved = future.get(timeoutMs, TimeUnit.MILLISECONDS)
            if (resolved.isEmpty()) {
                throw UnknownHostException("Empty DNS response for $hostname")
            }
            resolved
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw UnknownHostException("DNS lookup timed out after ${timeoutMs}ms for $hostname").apply {
                initCause(e)
            }
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is UnknownHostException) throw cause
            throw UnknownHostException("DNS lookup failed for $hostname: ${cause?.message ?: e.message}").apply {
                if (cause != null) initCause(cause)
            }
        } catch (e: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw UnknownHostException("DNS lookup interrupted for $hostname").apply {
                initCause(e)
            }
        }
    }

    private fun queryCloudflareDoh(hostname: String): List<InetAddress> {
        val request = Request.Builder()
            .url("https://cloudflare-dns.com/dns-query?name=$hostname&type=A")
            .header("Accept", "application/dns-json")
            .get()
            .build()
        dohClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return emptyList()
            val json = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return emptyList()
            val answers = json.getAsJsonArray("Answer") ?: return emptyList()
            val result = mutableListOf<InetAddress>()
            answers.forEach { el ->
                val obj = runCatching { el.asJsonObject }.getOrNull() ?: return@forEach
                val type = runCatching { obj.get("type")?.asInt }.getOrNull() ?: 0
                val data = runCatching { obj.get("data")?.asString?.trim() }.getOrNull().orEmpty()
                if ((type == 1 || type == 28) && Utils.isPureIpAddress(data)) {
                    runCatching { InetAddress.getByName(data) }.getOrNull()?.let { result.add(it) }
                }
            }
            return result
        }
    }
}
