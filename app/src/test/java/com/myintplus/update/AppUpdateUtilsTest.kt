package com.myintplus.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppUpdateUtilsTest {

    @Test
    fun semanticVersionComparesWithoutTenFoldCollision() {
        val v2410 = AppUpdateUtils.parseSemanticVersion("v2.4.10")!!
        val v250 = AppUpdateUtils.parseSemanticVersion("v2.5.0")!!
        val v250Beta = AppUpdateUtils.parseSemanticVersion("v2.5.0-beta.1")!!

        assertTrue(v250 > v2410)
        assertTrue(v250 > v250Beta)
        assertTrue(v250Beta > v2410)
    }

    @Test
    fun parseVersionCodeHandlesMarkdownBoldAndPicksLastLine() {
        val body = """
            ## Değişiklikler
            - Daha hızlı bağlantı
            **versionCode:** 248
            Eski not sonrası güncelleme:
            versionCode: 249
        """.trimIndent()
        assertEquals(249, AppUpdateUtils.parseVersionCodeFromBody(body))
        assertNull(AppUpdateUtils.parseVersionCodeFromBody("Bu sürümde sadece hız iyileştirmesi var."))
    }

    @Test
    fun parseChangelogBulletsSkipsVersionCodeAndLimitsToThree() {
        val body = """
            ### Yenilikler
            - **Daha hızlı** bağlantı
            * Yenilenen [hız testi](https://example.com)
            versionCode: 250
            • Gelişmiş güvenlik
            - Dördüncü madde gösterilmemeli
        """.trimIndent()
        assertEquals(
            listOf("Daha hızlı bağlantı", "Yenilenen hız testi", "Gelişmiş güvenlik"),
            AppUpdateUtils.parseChangelogBullets(body, maxItems = 3),
        )
    }

    @Test
    fun digestParsingValidatesSha256AndRejectsUnknownAlgorithms() {
        val validHex = "A".repeat(64)
        assertEquals(DigestParseResult.None, AppUpdateUtils.parseDigestSha256(null))
        assertEquals(DigestParseResult.None, AppUpdateUtils.parseDigestSha256(""))
        assertEquals(
            DigestParseResult.ValidSha256("a".repeat(64)),
            AppUpdateUtils.parseDigestSha256("SHA256:$validHex"),
        )
        assertTrue(AppUpdateUtils.parseDigestSha256("md5:deadbeef") is DigestParseResult.Invalid)
        assertTrue(AppUpdateUtils.parseDigestSha256("sha256:short") is DigestParseResult.Invalid)
    }

    @Test
    fun selectBestApkFiltersInvalidAndPrefersTagThenAbi() {
        val assets = listOf(
            ReleaseAsset("app-androidTest.apk", "https://github.com/fidelcastroo/myint/releases/download/v2.5.0/app-androidTest.apk", 10L, null),
            ReleaseAsset("app-unsigned.apk", "https://github.com/fidelcastroo/myint/releases/download/v2.5.0/app-unsigned.apk", 10L, null),
            ReleaseAsset("myint-armeabi-v7a.apk", "https://github.com/fidelcastroo/myint/releases/download/v2.5.0/myint-armeabi-v7a.apk", 10L, null),
            ReleaseAsset("myint-arm64-v8a.apk", "https://github.com/fidelcastroo/myint/releases/download/v2.5.0/myint-arm64-v8a.apk", 10L, null),
            ReleaseAsset("myint-v2.5.0-debug.apk", "https://github.com/fidelcastroo/myint/releases/download/v2.5.0/myint-v2.5.0-debug.apk", 10L, null),
        )
        assertEquals(
            "myint-v2.5.0-debug.apk",
            AppUpdateUtils.selectBestApkAsset(assets, "v2.5.0", listOf("arm64-v8a", "armeabi-v7a"))?.name,
        )
        val abiOnly = assets.filterNot { it.name == "myint-v2.5.0-debug.apk" }
        assertEquals(
            "myint-arm64-v8a.apk",
            AppUpdateUtils.selectBestApkAsset(abiOnly, "v2.5.0", listOf("arm64-v8a", "armeabi-v7a"))?.name,
        )
        val httpOnly = listOf(
            ReleaseAsset("myint-v2.5.0-debug.apk", "http://github.com/fidelcastroo/myint/releases/download/v2.5.0/myint-v2.5.0-debug.apk", 10L, null),
        )
        assertNull(AppUpdateUtils.selectBestApkAsset(httpOnly, "v2.5.0", listOf("arm64-v8a")))
    }

    @Test
    fun redirectUrlValidationAllowsHttpsGitHubAndBlocksUnsafeHosts() {
        assertTrue(AppUpdateUtils.isAllowedGitHubHttpsUrl("https://objects.githubusercontent.com/some/path.apk"))
        assertFalse(AppUpdateUtils.isAllowedGitHubHttpsUrl("http://github.com/fidelcastroo/myint"))
        assertFalse(AppUpdateUtils.isAllowedGitHubHttpsUrl("https://evil.example.com/app.apk"))
        assertFalse(AppUpdateUtils.isAllowedGitHubHttpsUrl("https://user:pass@github.com/file.apk"))

        assertEquals(
            "https://github.com/fidelcastroo/myint/releases/download/v2.5.0/app.apk",
            AppUpdateUtils.resolveRedirectUrl(
                "https://github.com/fidelcastroo/myint/releases/latest",
                "/fidelcastroo/myint/releases/download/v2.5.0/app.apk",
            ),
        )
        assertNull(
            AppUpdateUtils.resolveRedirectUrl(
                "https://github.com/fidelcastroo/myint/releases/latest",
                "https://attacker.invalid/app.apk",
            ),
        )
    }

    @Test
    fun isUpdateRequiredPrefersExplicitVersionCodeOverTag() {
        assertFalse(
            AppUpdateUtils.isUpdateRequired(
                requiredVersionCode = 247,
                latestTagName = "v2.5.0",
                currentVersionCode = 247,
                currentVersionName = "2.4.7",
            ),
        )
        assertTrue(
            AppUpdateUtils.isUpdateRequired(
                requiredVersionCode = 248,
                latestTagName = "v2.4.7",
                currentVersionCode = 247,
                currentVersionName = "2.4.7",
            ),
        )
        assertTrue(
            AppUpdateUtils.isUpdateRequired(
                requiredVersionCode = null,
                latestTagName = "v2.5.0",
                currentVersionCode = 247,
                currentVersionName = "2.4.10",
            ),
        )
    }

    @Test
    fun parseAndValidateEmailListNormalizesDeduplicatesAndFlagsInvalid() {
        val parsed = AppUpdateUtils.parseAndValidateEmailList(
            "  Ali@Gmail.COM, veli@test.org\nbozuk-mail;  ali@gmail.com   @x.com "
        )
        assertEquals(listOf("ali@gmail.com", "veli@test.org"), parsed.validEmails)
        assertEquals(listOf("bozuk-mail", "@x.com"), parsed.invalidTokens)
        assertTrue(AppUpdateUtils.isValidEmailAddress("  USER@Example.com "))
        assertFalse(AppUpdateUtils.isValidEmailAddress("invalid"))
        assertFalse(AppUpdateUtils.isValidEmailAddress(""))
    }

    @Test
    fun shouldClearLockOnSignOutAlwaysClearsForLoginAndAdminRecovery() {
        assertTrue(AppUpdateUtils.shouldClearLockOnSignOut("user"))
        assertTrue(AppUpdateUtils.shouldClearLockOnSignOut("USER"))
        assertTrue(AppUpdateUtils.shouldClearLockOnSignOut("all"))
        assertTrue(AppUpdateUtils.shouldClearLockOnSignOut(""))
        assertTrue(AppUpdateUtils.shouldClearLockOnSignOut(null))
    }

    @Test
    fun parseForcedUpdateRulesArrayJsonAndRuleToReleaseInfo() {
        val sha = "b".repeat(64)
        val json = """
            [
              {
                "id": 12,
                "target_scope": "user",
                "target_email": "  Test@Example.COM ",
                "min_version_code": 249,
                "target_version_name": "v2.4.9",
                "apk_url": "https://github.com/fidelcastroo/myint/releases/download/v2.4.9/myint-v2.4.9-debug.apk",
                "apk_size_bytes": 95000000,
                "sha256_digest": "sha256:$sha",
                "changelog": "- Hizli baglanti\n- Guvenlik duzeltmesi",
                "exclude_admins": false,
                "is_active": true,
                "created_by": "admin@example.com",
                "updated_at": "2026-12-20T12:00:00Z"
              },
              {
                "id": -1,
                "target_scope": "invalid"
              }
            ]
        """.trimIndent()

        val rules = AppUpdateUtils.parseForcedUpdateRulesArrayJson(json)
        assertEquals(1, rules.size)
        val rule = rules.first()
        assertEquals("user", rule.targetScope)
        assertEquals("test@example.com", rule.targetEmail)
        assertEquals(249, rule.minVersionCode)

        val info = AppUpdateUtils.ruleToReleaseInfo(rule)!!
        assertEquals("v2.4.9", info.tagName)
        assertEquals("2.4.9", info.displayVersion)
        assertEquals(sha, info.expectedSha256Hex)
        assertEquals(listOf("Hizli baglanti", "Guvenlik duzeltmesi"), info.changelogBullets)
        assertEquals("user", info.targetScope)
        assertEquals("test@example.com", info.targetEmail)
        assertEquals(12L, info.ruleId)

        // Unsafe URL should be rejected
        assertNull(AppUpdateUtils.ruleToReleaseInfo(rule.copy(apkUrl = "http://evil.example/app.apk")))
        // Inactive rule should be rejected
        assertNull(AppUpdateUtils.ruleToReleaseInfo(rule.copy(isActive = false)))
    }

    @Test
    fun parseAdminGitHubReleaseDraftBlocksDraftPrereleaseAndMissingApk() {
        val draftJson = """
            {
              "tag_name": "v2.5.0",
              "draft": true,
              "prerelease": false,
              "body": "versionCode: 250\n- Yenilik 1",
              "assets": [
                {
                  "name": "myint-v2.5.0-debug.apk",
                  "browser_download_url": "https://github.com/fidelcastroo/myint/releases/download/v2.5.0/myint-v2.5.0-debug.apk",
                  "size": 12345,
                  "digest": null
                }
              ]
            }
        """.trimIndent()
        val draft = AppUpdateUtils.parseAdminGitHubReleaseDraft(draftJson, listOf("arm64-v8a"))
        assertFalse(draft.canSend)
        assertTrue(draft.warningMessage?.contains("taslak") == true)

        val preJson = draftJson.replace("\"draft\": true", "\"draft\": false")
            .replace("\"prerelease\": false", "\"prerelease\": true")
        val pre = AppUpdateUtils.parseAdminGitHubReleaseDraft(preJson, listOf("arm64-v8a"))
        assertFalse(pre.canSend)
        assertTrue(pre.warningMessage?.contains("ön-sürüm") == true)

        val noApkJson = """
            {
              "tag_name": "v2.5.0",
              "draft": false,
              "prerelease": false,
              "body": "versionCode: 250",
              "assets": []
            }
        """.trimIndent()
        val noApk = AppUpdateUtils.parseAdminGitHubReleaseDraft(noApkJson, listOf("arm64-v8a"))
        assertFalse(noApk.canSend)

        val validJson = draftJson.replace("\"draft\": true", "\"draft\": false")
        val valid = AppUpdateUtils.parseAdminGitHubReleaseDraft(validJson, listOf("arm64-v8a"))
        assertTrue(valid.canSend)
        assertEquals(250, valid.versionCode)
        assertEquals("v2.5.0", valid.tagName)
        // Admin draft must never auto-fill feature boxes from GitHub release notes.
        assertEquals(emptyList<String>(), valid.changelogBullets)
    }

    @Test
    fun parseChangelogHandlesEmptyAndUnlimitedCountsWithoutTruncation() {
        assertEquals(emptyList<String>(), AppUpdateUtils.parseChangelog(null))
        assertEquals(emptyList<String>(), AppUpdateUtils.parseChangelog(""))
        assertEquals(emptyList<String>(), AppUpdateUtils.parseChangelog("   \n\t  \n "))

        assertEquals(listOf("Tek özellik"), AppUpdateUtils.parseChangelog("  - Tek özellik  "))
        assertEquals(listOf("Bir", "İki"), AppUpdateUtils.parseChangelog("Bir\n* İki"))

        val fiveItems = "Madde 1\n- Madde 2\n* Madde 3\n• Madde 4\nMadde 5"
        assertEquals(
            listOf("Madde 1", "Madde 2", "Madde 3", "Madde 4", "Madde 5"),
            AppUpdateUtils.parseChangelog(fiveItems),
        )
    }

    @Test
    fun joinChangelogBoxesFiltersBlanksAndReturnsNullWhenAllEmpty() {
        assertNull(AppUpdateUtils.joinChangelogBoxes(emptyList()))
        assertNull(AppUpdateUtils.joinChangelogBoxes(listOf("", "   ", "\t")))
        assertEquals(
            "Birinci\nÜçüncü",
            AppUpdateUtils.joinChangelogBoxes(listOf("  Birinci ", "   ", "Üçüncü")),
        )
    }

    @Test
    fun partitionAdminAndTargetEmailsExcludesAdminAndNormalizes() {
        val adminSet = setOf("admin@example.com")
        val (allowed, skipped) = AppUpdateUtils.partitionAdminAndTargetEmails(
            emails = listOf("  ADMIN@example.com ", "User1@Test.COM", "user2@test.com", "user1@test.com"),
            isAdminEmail = { it in adminSet },
        )
        assertEquals(listOf("user1@test.com", "user2@test.com"), allowed)
        assertEquals(listOf("admin@example.com"), skipped)
    }

    @Test
    fun parseExemptionsAndEvaluateScopeCoverage() {
        val json = """
            [
              {
                "id": 3,
                "target_email": "  VIP@Example.COM ",
                "exempt_up_to_version_code": null,
                "is_active": true,
                "created_by": "admin@example.com",
                "updated_at": "2026-12-20T14:00:00Z"
              },
              {
                "id": 4,
                "target_email": "temp@example.com",
                "exempt_up_to_version_code": 248,
                "is_active": true,
                "created_by": "admin@example.com",
                "updated_at": "2026-12-20T14:05:00Z"
              }
            ]
        """.trimIndent()
        val exemptions = AppUpdateUtils.parseForcedUpdateExemptionsArrayJson(json)
        assertEquals(2, exemptions.size)

        val permanent = exemptions[0]
        assertEquals("vip@example.com", permanent.targetEmail)
        assertNull(permanent.exemptUpToVersionCode)
        assertTrue(AppUpdateUtils.isRuleCoveredByExemption(248, permanent))
        assertTrue(AppUpdateUtils.isRuleCoveredByExemption(999, permanent))

        val temporary = exemptions[1]
        assertEquals("temp@example.com", temporary.targetEmail)
        assertEquals(248, temporary.exemptUpToVersionCode)
        assertTrue(AppUpdateUtils.isRuleCoveredByExemption(247, temporary))
        assertTrue(AppUpdateUtils.isRuleCoveredByExemption(248, temporary))
        assertFalse(AppUpdateUtils.isRuleCoveredByExemption(249, temporary))
        assertFalse(AppUpdateUtils.isRuleCoveredByExemption(248, temporary.copy(isActive = false)))
        assertFalse(AppUpdateUtils.isRuleCoveredByExemption(248, null))
    }

    @Test
    fun signedOutEmptyOrNullEmailClearsLockEvenWhenAllScopeRuleExists() {
        assertEquals(UpdateCheckDecision.CLEAR_SIGNED_OUT, AppUpdateUtils.decideUpdateCheck(null, isVerifiedAdmin = false))
        assertEquals(UpdateCheckDecision.CLEAR_SIGNED_OUT, AppUpdateUtils.decideUpdateCheck("", isVerifiedAdmin = false))
        assertEquals(UpdateCheckDecision.CLEAR_SIGNED_OUT, AppUpdateUtils.decideUpdateCheck("   ", isVerifiedAdmin = false))
        assertFalse(
            AppUpdateUtils.shouldKeepLockOnAppReopen(
                userEmail = null,
                isVerifiedAdmin = false,
                lockedVersionCode = 999,
                currentVersionCode = 247,
            )
        )
        assertFalse(
            AppUpdateUtils.shouldKeepLockOnAppReopen(
                userEmail = "   ",
                isVerifiedAdmin = false,
                lockedVersionCode = 999,
                currentVersionCode = 247,
            )
        )
    }

    @Test
    fun normalUserLockPersistsAcrossAppReopenUntilUpdated() {
        assertEquals(
            UpdateCheckDecision.CHECK_REMOTE,
            AppUpdateUtils.decideUpdateCheck("user@example.com", isVerifiedAdmin = false),
        )
        assertTrue(
            AppUpdateUtils.shouldKeepLockOnAppReopen(
                userEmail = "user@example.com",
                isVerifiedAdmin = false,
                lockedVersionCode = 248,
                currentVersionCode = 247,
            )
        )
        assertFalse(
            AppUpdateUtils.shouldKeepLockOnAppReopen(
                userEmail = "user@example.com",
                isVerifiedAdmin = false,
                lockedVersionCode = 248,
                currentVersionCode = 248,
            )
        )
    }

    @Test
    fun verifiedAdminAlwaysClearsLock() {
        assertEquals(
            UpdateCheckDecision.CLEAR_ADMIN,
            AppUpdateUtils.decideUpdateCheck("admin@example.com", isVerifiedAdmin = true),
        )
        assertFalse(
            AppUpdateUtils.shouldKeepLockOnAppReopen(
                userEmail = "admin@example.com",
                isVerifiedAdmin = true,
                lockedVersionCode = 999,
                currentVersionCode = 247,
            )
        )
    }

    @Test
    fun forceTrueAlwaysBypassesCooldown() {
        val now = 100_000L
        val justChecked = 99_500L
        assertTrue(AppUpdateUtils.shouldSkipCheckForCooldown(force = false, lastCheckAtMs = justChecked, nowMs = now, cooldownMs = 10_000L))
        assertFalse(AppUpdateUtils.shouldSkipCheckForCooldown(force = false, lastCheckAtMs = 89_000L, nowMs = now, cooldownMs = 10_000L))
        assertFalse(AppUpdateUtils.shouldSkipCheckForCooldown(force = true, lastCheckAtMs = justChecked, nowMs = now, cooldownMs = 10_000L))
    }

    @Test
    fun versionCardShowsCodesOnlyWhenVersionNamesMatchAndAdminWarningsDetectMismatches() {
        assertTrue(AppUpdateUtils.shouldShowVersionCodesInCard("2.4.8", "v2.4.8"))
        assertFalse(AppUpdateUtils.shouldShowVersionCodesInCard("2.4.7", "v2.4.8"))
        assertEquals("2.4.8 (247)", AppUpdateUtils.formatVersionWithCode("2.4.8", 247))
        assertEquals("2.4.8 (248)", AppUpdateUtils.formatVersionWithCode("v2.4.8", 248))

        val warnings = AppUpdateUtils.evaluateAdminVersionWarnings(
            installedVersionName = "2.4.8",
            installedVersionCode = 248,
            enteredTagName = "v2.4.8",
            enteredMinVersionCode = 248,
            githubDraftVersionCode = 249,
        )
        assertTrue(warnings.sameTagAsInstalled)
        assertTrue(warnings.codeNotNewerThanInstalled)
        assertTrue(warnings.codeMismatchWithGitHub)

        val clean = AppUpdateUtils.evaluateAdminVersionWarnings(
            installedVersionName = "2.4.7",
            installedVersionCode = 247,
            enteredTagName = "v2.4.8",
            enteredMinVersionCode = 248,
            githubDraftVersionCode = 248,
        )
        assertFalse(clean.sameTagAsInstalled)
        assertFalse(clean.codeNotNewerThanInstalled)
        assertFalse(clean.codeMismatchWithGitHub)
    }
}
