package com.myintplus.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ForcedUpdateAdminMessageTest {

    @Test
    fun hasAdminMessage_andNormalize_clampAt300Chars() {
        assertFalse(AppUpdateUtils.hasAdminMessage(null, null))
        assertFalse(AppUpdateUtils.hasAdminMessage("   ", "\n\t"))
        assertTrue(AppUpdateUtils.hasAdminMessage("Yeni sürüm", null))
        assertTrue(AppUpdateUtils.hasAdminMessage(null, "Güncelleyin"))

        assertNull(AppUpdateUtils.normalizeAdminMessage("   "))
        val over = "a".repeat(340)
        val normalized = AppUpdateUtils.normalizeAdminMessage(over)
        assertNotNull(normalized)
        assertEquals(300, normalized!!.length)
    }

    @Test
    fun parseForcedUpdateRulesArrayJson_andRuleToReleaseInfo_forwardAdminMessage() {
        val json = """
            [
              {
                "id": 42,
                "target_scope": "all",
                "target_email": null,
                "min_version_code": 253,
                "target_version_name": "v2.5.3",
                "apk_url": "https://github.com/fidelcastroo/myint/releases/download/v2.5.3/myint-v2.5.3-debug.apk",
                "apk_size_bytes": 95000000,
                "sha256_digest": null,
                "changelog": "Yeni ozellik",
                "exclude_admins": true,
                "is_active": true,
                "created_by": "admin@example.com",
                "updated_at": "2026-12-31T10:00:00Z",
                "admin_message_title": "Yeni sürüm hazır",
                "admin_message": "Daha hızlı ve kararlı bir deneyim için lütfen güncelleyin."
              },
              {
                "id": 43,
                "target_scope": "user",
                "target_email": "test.user@example.com",
                "min_version_code": 253,
                "target_version_name": "v2.5.3",
                "apk_url": "https://github.com/fidelcastroo/myint/releases/download/v2.5.3/myint-v2.5.3-debug.apk",
                "is_active": true
              }
            ]
        """.trimIndent()

        val rules = AppUpdateUtils.parseForcedUpdateRulesArrayJson(json)
        assertEquals(2, rules.size)

        val withMsg = rules[0]
        assertEquals("Yeni sürüm hazır", withMsg.adminMessageTitle)
        assertEquals("Daha hızlı ve kararlı bir deneyim için lütfen güncelleyin.", withMsg.adminMessage)

        val releaseWithMsg = AppUpdateUtils.ruleToReleaseInfo(withMsg)
        assertNotNull(releaseWithMsg)
        assertEquals("Yeni sürüm hazır", releaseWithMsg!!.adminMessageTitle)
        assertEquals("Daha hızlı ve kararlı bir deneyim için lütfen güncelleyin.", releaseWithMsg.adminMessage)

        val withoutMsg = rules[1]
        assertNull(withoutMsg.adminMessageTitle)
        assertNull(withoutMsg.adminMessage)
        val releaseWithoutMsg = AppUpdateUtils.ruleToReleaseInfo(withoutMsg)
        assertNotNull(releaseWithoutMsg)
        assertNull(releaseWithoutMsg!!.adminMessageTitle)
        assertNull(releaseWithoutMsg.adminMessage)
    }
}
