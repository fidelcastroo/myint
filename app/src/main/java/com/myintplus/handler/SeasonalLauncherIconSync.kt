package com.myintplus.handler

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.multiprocess.RemoteWorkManager
import com.myintplus.AppConfig
import com.myintplus.util.LogUtil
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Coordinates automatic, silent switching between the 10 standard launcher icon aliases
 * and their 10 seasonal Santa-hat aliases during Dec 31 00:00:00 - Jan 1 23:59:59 (local time).
 *
 * Always stores and resolves against the raw base icon key (never a _santa suffix).
 * Safe switch order:
 *  1) Skip completely if target alias is already the sole active alias (avoids launcher flicker).
 *  2) Enable target alias FIRST with DONT_KILL_APP.
 *  3) Disable all other aliases with DONT_KILL_APP.
 */
object SeasonalLauncherIconSync {

    const val UNIQUE_WORK_NAME = "myint_seasonal_launcher_icon_boundary"
    private const val BOUNDARY_BUFFER_SECONDS = 5
    private const val DEFAULT_BASE_KEY = "classic_blue"

    /**
     * Pure key normalization stripping any accidental seasonal suffix so persisted prefs
     * and Settings checkmarks always track the base icon key.
     */
    fun normalizeBaseKey(rawKey: String?): String {
        val clean = rawKey?.trim().orEmpty().lowercase()
        if (clean.isEmpty()) return DEFAULT_BASE_KEY
        return clean.removeSuffix("_santa").ifBlank { DEFAULT_BASE_KEY }
    }

    /**
     * Pure resolver mapping a base icon key + seasonal flag to the exact Manifest alias class name.
     */
    fun targetAlias(baseKey: String, isSeasonActive: Boolean): String {
        val normalized = normalizeBaseKey(baseKey)
        val preset = LauncherIconPreset.entries.firstOrNull { it.id == normalized }
            ?: LauncherIconPreset.CLASSIC_BLUE
        return if (isSeasonActive) preset.santaAliasClassName else preset.aliasClassName
    }

    /**
     * Computes milliseconds until the next seasonal boundary (+5s safety buffer) in local time:
     * - Before Dec 31 00:00:00 -> Dec 31 00:00:05 of the current year
     * - During Dec 31 00:00:00 .. Jan 1 23:59:59 -> Jan 2 00:00:05
     * - On or after Jan 2 00:00:00 -> Dec 31 00:00:05 of the current year
     */
    fun millisUntilNextBoundary(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val nowCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
        }
        val year = nowCal.get(Calendar.YEAR)
        val month = nowCal.get(Calendar.MONTH)
        val day = nowCal.get(Calendar.DAY_OF_MONTH)

        val targetCal = Calendar.getInstance(timeZone).apply {
            clear()
            set(Calendar.MILLISECOND, 0)
            set(Calendar.SECOND, BOUNDARY_BUFFER_SECONDS)
            set(Calendar.MINUTE, 0)
            set(Calendar.HOUR_OF_DAY, 0)
            when {
                month == Calendar.DECEMBER && day == 31 -> {
                    set(Calendar.YEAR, year + 1)
                    set(Calendar.MONTH, Calendar.JANUARY)
                    set(Calendar.DAY_OF_MONTH, 2)
                }
                month == Calendar.JANUARY && day == 1 -> {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, Calendar.JANUARY)
                    set(Calendar.DAY_OF_MONTH, 2)
                }
                else -> {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, Calendar.DECEMBER)
                    set(Calendar.DAY_OF_MONTH, 31)
                }
            }
        }
        return (targetCal.timeInMillis - nowMillis).coerceAtLeast(1_000L)
    }

    /**
     * Silently reconciles the currently active Manifest launcher alias with the persisted
     * base icon key and current seasonal state. Never shows a toast, dialog, or notification.
     */
    fun syncNow(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        return try {
            val appContext = context.applicationContext
            val rawKey = runCatching {
                MmkvManager.decodeSettingsString(
                    AppConfig.PREF_SELECTED_LAUNCHER_ICON,
                    DEFAULT_BASE_KEY,
                )
            }.getOrNull()
            val baseKey = normalizeBaseKey(rawKey)
            val isActive = SeasonalHolidayHelper.isNewYearSeasonActive(nowMillis)
            applyForBaseKey(appContext, baseKey, isActive)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "SeasonalLauncherIconSync.syncNow skipped", e)
            false
        }
    }

    internal fun applyForBaseKey(
        context: Context,
        baseKey: String,
        isSeasonActive: Boolean,
    ): Boolean {
        return try {
            val pm = context.packageManager
            val pkgName = context.packageName
            val desiredAlias = targetAlias(baseKey, isSeasonActive)
            val allAliases = LauncherIconPreset.allAliasClassNames()

            // Step 1: Check whether the desired alias is ALREADY the sole enabled alias.
            if (isSoleActiveAlias(pm, pkgName, desiredAlias, allAliases)) {
                return true
            }

            // Step 2: Enable target alias FIRST so the launcher never sees zero active aliases.
            val targetComponent = ComponentName(pkgName, desiredAlias)
            val enabledOk = runCatching {
                pm.setComponentEnabledSetting(
                    targetComponent,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }.onFailure {
                LogUtil.w(AppConfig.TAG, "Failed enabling launcher alias: $desiredAlias", it)
            }.isSuccess

            if (!enabledOk) {
                return false
            }

            // Step 3: Disable all other 19 aliases cleanly without killing the process.
            var allSucceeded = true
            for (alias in allAliases) {
                if (alias == desiredAlias) continue
                runCatching {
                    val component = ComponentName(pkgName, alias)
                    val currentState = pm.getComponentEnabledSetting(component)
                    if (currentState != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                        pm.setComponentEnabledSetting(
                            component,
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP,
                        )
                    }
                }.onFailure {
                    allSucceeded = false
                    LogUtil.w(AppConfig.TAG, "Failed disabling launcher alias: $alias", it)
                }
            }
            allSucceeded
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "SeasonalLauncherIconSync.applyForBaseKey error", e)
            false
        }
    }

    private fun isSoleActiveAlias(
        pm: PackageManager,
        pkgName: String,
        desiredAlias: String,
        allAliases: List<String>,
    ): Boolean {
        val defaultAlias = LauncherIconPreset.CLASSIC_BLUE.aliasClassName
        for (alias in allAliases) {
            val state = runCatching {
                pm.getComponentEnabledSetting(ComponentName(pkgName, alias))
            }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            val effectivelyEnabled = when (state) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
                else -> alias == defaultAlias
            }
            if (alias == desiredAlias && !effectivelyEnabled) return false
            if (alias != desiredAlias && effectivelyEnabled) return false
        }
        return true
    }

    /**
     * Schedules a single permission-free WorkManager job at the next seasonal boundary
     * (e.g. Jan 2 00:00:05 local time) so the Santa hat is removed even if the app isn't opened.
     */
    fun scheduleNextBoundary(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        try {
            val delayMs = millisUntilNextBoundary(nowMillis)
            val request = OneTimeWorkRequestBuilder<SeasonalLauncherIconWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .addTag(UNIQUE_WORK_NAME)
                .build()
            RemoteWorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "SeasonalLauncherIconSync.scheduleNextBoundary failed", e)
        }
    }
}

class SeasonalLauncherIconWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            SeasonalLauncherIconSync.syncNow(applicationContext)
            SeasonalLauncherIconSync.scheduleNextBoundary(applicationContext)
            Result.success()
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "SeasonalLauncherIconWorker failed", e)
            Result.success()
        }
    }
}
