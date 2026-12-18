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
        val expectedDebugCert = "3c7a1b672675dfe56bfa671afe408efc2fb4e6ab1637c8dbfd57972fce40c1dc"
        val randomCert = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

        // Debug build with matching debug cert passes
        assertTrue(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(expectedDebugCert),
                expectedDebugCert = expectedDebugCert,
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = true,
            )
        )

        // Re-signed debug APK fails closed
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                expectedDebugCert = expectedDebugCert,
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = true,
            )
        )

        // Release build with FLAG_DEBUGGABLE or attached debugger fails closed
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                expectedDebugCert = expectedDebugCert,
                isDebuggableFlag = true,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )
        assertFalse(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                expectedDebugCert = expectedDebugCert,
                isDebuggableFlag = false,
                debuggerAttached = true,
                isDebugBuild = false,
            )
        )

        // Non-debuggable release build with valid SHA-256 cert passes
        assertTrue(
            SecurityVault.evaluateIntegrityInternal(
                certHashes = listOf(randomCert),
                expectedDebugCert = expectedDebugCert,
                isDebuggableFlag = false,
                debuggerAttached = false,
                isDebugBuild = false,
            )
        )
    }
}
