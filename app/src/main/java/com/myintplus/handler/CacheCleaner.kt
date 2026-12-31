package com.myintplus.handler

import android.content.Context
import android.os.Build
import java.io.File
import java.util.Locale

data class CacheCleanResult(
    val clearedBytes: Long,
    val remainingBytes: Long,
)

/**
 * Safely computes and clears ONLY temporary cache directories.
 * Never touches filesDir, databases, shared_prefs, mmkv, auth tokens, servers,
 * favorites, theme/icon preferences, or active VPN configs/sockets.
 */
object CacheCleaner {

    fun collectSafeCacheDirs(context: Context): List<File> {
        val dirs = LinkedHashSet<File>()
        runCatching { context.cacheDir?.let(dirs::add) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            runCatching { context.codeCacheDir?.let(dirs::add) }
        }
        runCatching { context.externalCacheDir?.let(dirs::add) }
        runCatching {
            context.externalCacheDirs?.forEach { ext ->
                if (ext != null) dirs.add(ext)
            }
        }
        return dirs.filter { it.exists() }
    }

    fun calculateCacheSizeBytes(context: Context): Long =
        calculateDirectoriesSize(collectSafeCacheDirs(context))

    fun clearAppCache(context: Context): CacheCleanResult {
        val dirs = collectSafeCacheDirs(context)
        val before = calculateDirectoriesSize(dirs)
        val deleted = deleteDirectoriesContentsSafely(dirs)
        val remaining = calculateDirectoriesSize(dirs)
        return CacheCleanResult(
            clearedBytes = maxOf(deleted, (before - remaining).coerceAtLeast(0L)),
            remainingBytes = remaining,
        )
    }

    fun calculateDirectoriesSize(dirs: Iterable<File>): Long {
        var total = 0L
        val visited = HashSet<String>()
        for (dir in dirs) {
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visited.add(canonical)) continue
            total += calculateFileOrDirSize(dir)
        }
        return total.coerceAtLeast(0L)
    }

    private fun calculateFileOrDirSize(target: File): Long {
        if (!target.exists()) return 0L
        return try {
            if (target.isFile) {
                target.length().coerceAtLeast(0L)
            } else {
                var sum = 0L
                val children = target.listFiles() ?: return 0L
                for (child in children) {
                    sum += calculateFileOrDirSize(child)
                }
                sum
            }
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Deletes all children inside each cache directory while keeping the directory itself.
     * Any locked/active file (e.g. active tunnel/socket/mmap temp file) is silently skipped.
     */
    fun deleteDirectoriesContentsSafely(dirs: Iterable<File>): Long {
        var deletedBytes = 0L
        val visited = HashSet<String>()
        for (dir in dirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            val canonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!visited.add(canonical)) continue
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                deletedBytes += deleteRecursivelySafely(child)
            }
        }
        return deletedBytes.coerceAtLeast(0L)
    }

    private fun deleteRecursivelySafely(target: File): Long {
        var reclaimed = 0L
        return try {
            if (target.isDirectory) {
                val children = target.listFiles().orEmpty()
                for (child in children) {
                    reclaimed += deleteRecursivelySafely(child)
                }
                runCatching { target.delete() }
                reclaimed
            } else {
                val size = target.length().coerceAtLeast(0L)
                if (runCatching { target.delete() }.getOrDefault(false)) size else 0L
            }
        } catch (_: Exception) {
            reclaimed
        }
    }

    /**
     * Formats byte counts using Turkish decimal comma notation matching the Settings card:
     * 0 -> "0 KB", < 1 MB -> "512 KB", < 1 GB -> "24,6 MB", >= 1 GB -> "1,2 GB".
     */
    fun formatCacheSizeTr(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe == 0L) return "0 KB"
        val tr = Locale.forLanguageTag("tr-TR")
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            safe < mb.toLong() -> {
                val value = (safe / kb).coerceAtLeast(1.0)
                String.format(tr, "%.0f KB", value)
            }
            safe < gb.toLong() -> {
                val value = safe / mb
                String.format(tr, "%.1f MB", value)
            }
            else -> {
                val value = safe / gb
                String.format(tr, "%.1f GB", value)
            }
        }
    }
}
