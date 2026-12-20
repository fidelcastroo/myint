package com.myintplus.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdminPrivacyDisplayNameTest {

    @Test
    fun artificialEmailPrefix_isRejected() {
        assertTrue(AdminPrivacy.isArtificialEmailPrefix("test.user", "test.user@example.com"))
        assertTrue(AdminPrivacy.isArtificialEmailPrefix("demo.account1", "demo.account1@example.com"))
        assertEquals("", AdminPrivacy.resolveRealDisplayName("test.user", "test.user@example.com"))
        assertEquals("", AdminPrivacy.resolveRealDisplayName("demo.account1@example.com", "demo.account1@example.com"))
    }

    @Test
    fun realDisplayName_isPreserved() {
        assertFalse(AdminPrivacy.isArtificialEmailPrefix("Örnek Kullanıcı", "test.user@example.com"))
        assertEquals("Örnek Kullanıcı", AdminPrivacy.resolveRealDisplayName("Örnek Kullanıcı", "test.user@example.com"))
    }
}
