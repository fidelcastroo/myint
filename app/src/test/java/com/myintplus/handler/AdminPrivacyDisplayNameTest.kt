package com.myintplus.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdminPrivacyDisplayNameTest {

    @Test
    fun artificialEmailPrefix_isRejected() {
        assertTrue(AdminPrivacy.isArtificialEmailPrefix("anonimacconntx", "anonimacconntx@gmail.com"))
        assertTrue(AdminPrivacy.isArtificialEmailPrefix("dilanpilatin5", "dilanpilatin5@gmail.com"))
        assertEquals("", AdminPrivacy.resolveRealDisplayName("anonimacconntx", "anonimacconntx@gmail.com"))
        assertEquals("", AdminPrivacy.resolveRealDisplayName("dilanpilatin5@gmail.com", "dilanpilatin5@gmail.com"))
    }

    @Test
    fun realDisplayName_isPreserved() {
        assertFalse(AdminPrivacy.isArtificialEmailPrefix("Dilan Pilatin", "dilanpilatin5@gmail.com"))
        assertEquals("Dilan Pilatin", AdminPrivacy.resolveRealDisplayName("Dilan Pilatin", "dilanpilatin5@gmail.com"))
    }
}
