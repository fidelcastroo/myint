package com.myintplus.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SecurityVaultTest {

    @Test
    fun xorSecretsDecodeCleanlyInJvmEnvironment() {
        val url = SecurityVault.getSupabaseUrl()
        val anonKey = SecurityVault.getSupabaseAnonKey()
        val adminEmail = SecurityVault.getAdminEmail()
        val adminLocal = SecurityVault.getAdminLocalPart()

        assertTrue(url.startsWith("https://"))
        assertTrue(url.endsWith(".supabase.co"))
        assertTrue(anonKey.startsWith("eyJ"))
        assertTrue(adminEmail.contains("@"))
        assertEquals(adminEmail.substringBefore("@"), adminLocal)
    }

    @Test
    fun evaluateIntegrityInternalEnforcesSigningAndAntiDebugRules() {
        val legacyDebugCert = "3c7a1b672675dfe56bfa671afe408efc2fb4e6ab1637c8dbfd57972fce40c1dc"
        val activeDebugCert = "62ac7dcff97ef9dc94ace3dd5c004185c75015d3a78c907db261ad9bd4d78958"
        val randomCert = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

        // Debug build with either known debug cert passes
        assertTrue(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(legacyDebugCert),
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = true,
            )
        )
        assertTrue(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(activeDebugCert),
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = true,
            )
        )

        // Re-signed debug APK fails closed
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = true,
            )
        )

        // Release build rejects debug certs even without FLAG_DEBUGGABLE
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(legacyDebugCert),
                isDebuggableFlag = false,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(activeDebugCert),
                isDebuggableFlag = false,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )

        // Release build with FLAG_DEBUGGABLE or attached debugger fails closed
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                isDebuggableFlag = false,
                debuggerAttached = true,
                isDebugBuild = false,
            )
        )

        // Non-debuggable release build with valid SHA-256 release cert passes
        assertTrue(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                isDebuggableFlag = false,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )
    }

    @Test
    fun pinnedSigningCertSlotWorksWithoutBreakingExistingChecks() {
        val pinnedCert = "1111111111111111111111111111111111111111111111111111111111111111"
        val otherCert = "2222222222222222222222222222222222222222222222222222222222222222"

        assertTrue(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(pinnedCert),
                pinnedSigningCertSha256 = "11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11",
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = true,
            )
        )
        assertTrue(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(pinnedCert),
                pinnedSigningCertSha256 = pinnedCert,
                isDebuggableFlag = false,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(otherCert),
                pinnedSigningCertSha256 = pinnedCert,
                isDebuggableFlag = false,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )
    }
}
