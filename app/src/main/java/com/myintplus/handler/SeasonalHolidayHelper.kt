package com.myintplus.handler

import java.util.Calendar
import java.util.TimeZone

/**
 * Single source of truth for the New Year seasonal window:
 * December 31 00:00:00.000 through January 1 23:59:59.999 (inclusive) in device local timezone.
 * Silently activates and silently disables with no toast, popup, or notification.
 */
object SeasonalHolidayHelper {

    fun isNewYearSeasonActive(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Boolean {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
        }
        val month = cal.get(Calendar.MONTH)
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return (month == Calendar.DECEMBER && day == 31) ||
            (month == Calendar.JANUARY && day == 1)
    }

    /**
     * Returns milliseconds until the next local midnight (useful to silently toggle off
     * when an already-open app crosses Jan 2 00:00:00).
     */
    fun millisUntilNextMidnight(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return (cal.timeInMillis - nowMillis).coerceAtLeast(1_000L)
    }
}
