package com.myintplus.util

import android.app.ActivityManager
import android.content.Context

/**
 * Detects memory-constrained devices so UI effects can gracefully degrade without
 * altering theme colors, layout clarity, or VPN stability.
 */
object DevicePerformanceUtil {

    private const val LOW_RAM_THRESHOLD_BYTES = 3L * 1024L * 1024L * 1024L // 3 GB

    @Volatile
    private var cachedLowRam: Boolean? = null

    fun isLowRamDevice(context: Context): Boolean {
        cachedLowRam?.let { return it }
        val result = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching false
            if (am.isLowRamDevice) return@runCatching true
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.totalMem in 1L..LOW_RAM_THRESHOLD_BYTES
        }.getOrDefault(false)
        cachedLowRam = result
        return result
    }
}
