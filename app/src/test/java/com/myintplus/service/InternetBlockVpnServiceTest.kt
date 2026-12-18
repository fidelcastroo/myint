package com.myintplus.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InternetBlockVpnServiceTest {

    @Test
    fun `sanitizeBlockedPackages excludes self package, blanks, and duplicates`() {
        val result = InternetBlockVpnService.sanitizeBlockedPackages(
            packages = listOf("com.myintplus", " com.whatsapp ", "", "org.telegram.messenger", "com.whatsapp"),
            selfPackage = "com.myintplus",
        )
        assertEquals(listOf("com.whatsapp", "org.telegram.messenger"), result)
    }

    @Test
    fun `shouldAllowBlockerStart returns false when empty or only self package`() {
        assertFalse(InternetBlockVpnService.shouldAllowBlockerStart(emptyList(), "com.myintplus"))
        assertFalse(InternetBlockVpnService.shouldAllowBlockerStart(listOf("", "com.myintplus"), "com.myintplus"))
        assertTrue(InternetBlockVpnService.shouldAllowBlockerStart(listOf("com.whatsapp"), "com.myintplus"))
    }
}
