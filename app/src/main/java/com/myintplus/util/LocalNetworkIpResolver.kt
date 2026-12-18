package com.myintplus.util

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

/**
 * Resolves the active local Wi-Fi, Hotspot (SoftAP), or Ethernet IPv4 address
 * so LAN/Hotspot clients know which proxy IP to connect to.
 */
object LocalNetworkIpResolver {

    private val EXCLUDED_PREFIXES = listOf("tun", "ppp", "rmnet", "v4-rmnet", "ccmni", "dummy", "lo")
    private val HOTSPOT_PREFIXES = listOf("swlan", "ap", "softap")
    private val WIFI_PREFIXES = listOf("wlan")
    private val WIRED_PREFIXES = listOf("eth", "rndis", "usb")

    /**
     * Scans active network interfaces for the best site-local IPv4 address.
     * Prioritizes SoftAP/Hotspot (`swlan*`, `ap*`), then Wi-Fi (`wlan*`), then Ethernet/USB (`eth*`, `rndis*`).
     */
    fun resolveLocalIpv4Address(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            val candidates = mutableListOf<Pair<String, String>>()
            for (iface in Collections.list(interfaces)) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.orEmpty().lowercase()
                if (EXCLUDED_PREFIXES.any { name.startsWith(it) }) continue

                for (addr in Collections.list(iface.inetAddresses)) {
                    if (addr is Inet4Address && isSiteLocalIpv4(addr)) {
                        val host = addr.hostAddress?.takeIf { it.isNotBlank() } ?: continue
                        candidates.add(name to host)
                    }
                }
            }
            selectPreferredLanIpv4(candidates)
        } catch (_: Exception) {
            null
        }
    }

    internal fun isSiteLocalIpv4(address: Inet4Address): Boolean {
        if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isMulticastAddress) {
            return false
        }
        val bytes = address.address
        if (bytes.size != 4) return false
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return first == 10 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168)
    }

    internal fun selectPreferredLanIpv4(candidates: List<Pair<String, String>>): String? {
        if (candidates.isEmpty()) return null
        return candidates
            .filter { (name, ip) ->
                val lower = name.lowercase()
                !EXCLUDED_PREFIXES.any { lower.startsWith(it) } && ip.isNotBlank()
            }
            .minByOrNull { (name, _) -> interfacePriority(name) }
            ?.second
    }

    private fun interfacePriority(ifaceName: String): Int {
        val lower = ifaceName.lowercase()
        return when {
            HOTSPOT_PREFIXES.any { lower.startsWith(it) } -> 0
            lower == "wlan1" || lower == "wlan2" -> 1
            WIFI_PREFIXES.any { lower.startsWith(it) } -> 2
            WIRED_PREFIXES.any { lower.startsWith(it) } -> 3
            else -> 4
        }
    }
}
