package com.myintplus.handler

import com.myintplus.AppConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MtuResolverTest {

    @Test
    fun `resolvePreset maps explicit preset keys and legacy numeric MTU values`() {
        assertEquals(MtuPreset.AUTO, MtuResolver.resolvePreset("auto", "1500"))
        assertEquals(MtuPreset.COMPATIBLE, MtuResolver.resolvePreset(null, "1280"))
        assertEquals(MtuPreset.STANDARD, MtuResolver.resolvePreset(null, "1500"))
        assertEquals(MtuPreset.HIGH, MtuResolver.resolvePreset(null, "9000"))
        assertEquals(MtuPreset.CUSTOM, MtuResolver.resolvePreset(null, "1420"))
        assertEquals(MtuPreset.STANDARD, MtuResolver.resolvePreset(null, null))
    }

    @Test
    fun `clampCustomMtu enforces 576 to 9000 bounds`() {
        assertEquals(AppConfig.VPN_MTU_MIN, MtuResolver.clampCustomMtu(100))
        assertEquals(AppConfig.VPN_MTU_MAX, MtuResolver.clampCustomMtu(12000))
        assertEquals(1400, MtuResolver.clampCustomMtu(1400))
        assertEquals(AppConfig.VPN_MTU_STANDARD, MtuResolver.clampCustomMtu(null))
    }

    @Test
    fun `resolveAutoMtuForTransports prioritizes Wi-Fi Ethernet over Cellular`() {
        assertEquals(1500, MtuResolver.resolveAutoMtuForTransports(hasWifiOrEthernet = true, hasCellular = false))
        assertEquals(1500, MtuResolver.resolveAutoMtuForTransports(hasWifiOrEthernet = true, hasCellular = true))
        assertEquals(1380, MtuResolver.resolveAutoMtuForTransports(hasWifiOrEthernet = false, hasCellular = true))
        assertEquals(1500, MtuResolver.resolveAutoMtuForTransports(hasWifiOrEthernet = false, hasCellular = false))
    }
}
