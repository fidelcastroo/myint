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

    val directClient: OkHttpClient by lazy {
        sharedClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun buildTunnelClient(useHttpFallback: Boolean = false): OkHttpClient {
        val socksPort = SettingsManager.getSocksPort().takeIf { it in 1..65535 } ?: AppConfig.PORT_SOCKS.toInt()
        val httpPort = SettingsManager.getHttpPort().takeIf { it in 1..65535 } ?: (socksPort + 1)
        val proxy = if (useHttpFallback) {
            Proxy(Proxy.Type.HTTP, InetSocketAddress(AppConfig.LOOPBACK, httpPort))
        } else {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress(AppConfig.LOOPBACK, socksPort))
        }
        return sharedClient.newBuilder()
            .proxy(proxy)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * Executes a Supabase HTTP request cleanly whether VPN is connected or idle:
     * - When VPN core is running: tries local SOCKS5/HTTP tunnel (8s connect timeout) first,
     *   then automatically falls back to direct Proxy.NO_PROXY client.
     * - When VPN is disconnected: tries directly with 2 retries (1s / 2s backoff).
     * Evicts stale pooled sockets on every timeout/failure.
     */
    @Throws(IOException::class)
    fun executeSupabaseResilient(request: Request): Response {
        val vpnRunning = runCatching { MmkvManager.isVpnCoreRunning() }.getOrDefault(false)
        val clients: List<Pair<OkHttpClient, Long>> = if (vpnRunning) {
            listOf(
                buildTunnelClient(useHttpFallback = false) to 300L,
                buildTunnelClient(useHttpFallback = true) to 300L,
                directClient to 0L,
            )
        } else {
            listOf(
                directClient to 1_000L,
                directClient to 2_000L,
                directClient to 0L,
            )
        }

        var lastException: IOException? = null
        for ((index, pair) in clients.withIndex()) {
            val (client, retryDelayMs) = pair
            try {
                return client.newCall(request).execute()
            } catch (e: IOException) {
                lastException = e
                evictIdleConnections()
                if (index + 1 < clients.size && retryDelayMs > 0L) {
                    try {
                        Thread.sleep(retryDelayMs)
                    } catch (ie: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw e
                    }
                }
            }
        }
        throw lastException ?: IOException("Bağlantı zaman aşımına uğradı")
    }

    fun formatNetworkErrorTr(error: Throwable?): String {
        val msg = error?.message.orEmpty().lowercase()
        return when {
            error is java.net.SocketTimeoutException || msg.contains("etimedout") || msg.contains("timed out") || msg.contains("timeout") ->
                "Sunucu bağlantısı zaman aşımına uğradı. Lütfen tekrar deneyin."
            error is UnknownHostException || msg.contains("unable to resolve host") || msg.contains("eai_nodata") ->
                "Sunucu adresi çözümlenemedi. İnternet bağlantınızı kontrol edin."
            error is java.net.ConnectException || msg.contains("econnrefused") || msg.contains("failed to connect") ->
                "Sunucuya bağlanılamadı. İnternet bağlantınızı kontrol edin."
            msg.contains("enetunreach") || msg.contains("ehostunreach") || msg.contains("network is unreachable") ->
                "İnternet bağlantısı yok. Lütfen ağ ayarlarınızı kontrol edin."
            msg.contains("ssl") || msg.contains("certificate") ->
                "Güvenli bağlantı kurulamadı."
            error is IOException ->
                "Bağlantı hatası oluştu. Lütfen tekrar deneyin."
            else ->
                error?.message?.takeIf { it.isNotBlank() && it.length < 140 } ?: "Bağlantı hatası oluştu."
        }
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
