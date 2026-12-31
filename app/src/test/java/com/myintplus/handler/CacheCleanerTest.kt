package com.myintplus.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class CacheCleanerTest {

    @Test
    fun formatCacheSizeTr_usesTurkishDecimalComma() {
        assertEquals("0 KB", CacheCleaner.formatCacheSizeTr(0L))
        assertEquals("1 KB", CacheCleaner.formatCacheSizeTr(200L))
        assertEquals("512 KB", CacheCleaner.formatCacheSizeTr(512L * 1024L))
        val mb246 = (24.6 * 1024.0 * 1024.0).toLong()
        assertEquals("24,6 MB", CacheCleaner.formatCacheSizeTr(mb246))
        val gb12 = (1.2 * 1024.0 * 1024.0 * 1024.0).toLong()
        assertEquals("1,2 GB", CacheCleaner.formatCacheSizeTr(gb12))
    }

    @Test
    fun deleteDirectoriesContentsSafely_clearsOnlyCacheDirsAndPreservesSiblingData() {
        val sandbox = Files.createTempDirectory("myint_cache_test_").toFile()
        try {
            val cacheDir = File(sandbox, "cache").apply { mkdirs() }
            val nestedCacheDir = File(cacheDir, "images").apply { mkdirs() }
            val filesDir = File(sandbox, "files").apply { mkdirs() }
            val prefsDir = File(sandbox, "shared_prefs").apply { mkdirs() }

            val cacheFile1 = File(cacheDir, "tmp1.bin").apply { writeBytes(ByteArray(2048)) }
            val cacheFile2 = File(nestedCacheDir, "thumb.png").apply { writeBytes(ByteArray(4096)) }
            val userConfig = File(filesDir, "servers.json").apply { writeText("keep-me") }
            val userPrefs = File(prefsDir, "auth.xml").apply { writeText("keep-prefs") }

            val sizeBefore = CacheCleaner.calculateDirectoriesSize(listOf(cacheDir))
            assertEquals(6144L, sizeBefore)

            val reclaimed = CacheCleaner.deleteDirectoriesContentsSafely(listOf(cacheDir))
            assertEquals(6144L, reclaimed)
            assertEquals(0L, CacheCleaner.calculateDirectoriesSize(listOf(cacheDir)))
            assertTrue(cacheDir.exists())
            assertFalse(cacheFile1.exists())
            assertFalse(cacheFile2.exists())

            assertTrue(userConfig.exists())
            assertEquals("keep-me", userConfig.readText())
            assertTrue(userPrefs.exists())
            assertEquals("keep-prefs", userPrefs.readText())
        } finally {
            sandbox.deleteRecursively()
        }
    }
}
