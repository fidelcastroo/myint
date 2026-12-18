package com.myintplus.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.Inet4Address
import java.net.InetAddress

class LocalNetworkIpResolverTest {

    @Test
    fun `selectPreferredLanIpv4 prioritizes SoftAP hotspot interfaces over wlan and eth`() {
        val selected = LocalNetworkIpResolver.selectPreferredLanIpv4(
            listOf(
                "eth0" to "10.0.0.5",
                "wlan0" to "192.168.1.42",
                "swlan0" to "192.168.43.1",
            )
        )
        assertEquals("192.168.43.1", selected)
    }

    @Test
    fun `selectPreferredLanIpv4 picks ap0 or wlan1 hotspot interface and skips cellular tun interfaces`() {
        val apSelected = LocalNetworkIpResolver.selectPreferredLanIpv4(
            listOf(
                "rmnet_data0" to "10.120.5.3",
                "tun0" to "172.16.0.1",
                "ap0" to "192.168.49.1",
            )
        )
        assertEquals("192.168.49.1", apSelected)

        val wlan1Selected = LocalNetworkIpResolver.selectPreferredLanIpv4(
            listOf(
                "wlan0" to "192.168.1.15",
                "wlan1" to "192.168.137.1",
            )
        )
        assertEquals("192.168.137.1", wlan1Selected)

        val excludedOnly = LocalNetworkIpResolver.selectPreferredLanIpv4(
            listOf("tun0" to "10.0.0.1", "rmnet0" to "10.1.2.3")
        )
        assertNull(excludedOnly)
    }

    @Test
    fun `isSiteLocalIpv4 accepts RFC1918 and rejects loopback or public addresses`() {
        assertTrue(LocalNetworkIpResolver.isSiteLocalIpv4(InetAddress.getByName("192.168.43.1") as Inet4Address))
        assertTrue(LocalNetworkIpResolver.isSiteLocalIpv4(InetAddress.getByName("172.20.10.1") as Inet4Address))
        assertTrue(LocalNetworkIpResolver.isSiteLocalIpv4(InetAddress.getByName("10.0.2.15") as Inet4Address))
        assertFalse(LocalNetworkIpResolver.isSiteLocalIpv4(InetAddress.getByName("127.0.0.1") as Inet4Address))
        assertFalse(LocalNetworkIpResolver.isSiteLocalIpv4(InetAddress.getByName("8.8.8.8") as Inet4Address))
        assertFalse(LocalNetworkIpResolver.isSiteLocalIpv4(InetAddress.getByName("169.254.1.1") as Inet4Address))
    }
}
