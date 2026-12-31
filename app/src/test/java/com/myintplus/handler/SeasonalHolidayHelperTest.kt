package com.myintplus.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.TimeZone

class SeasonalHolidayHelperTest {

    private fun millis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        ms: Int = 0,
        tz: TimeZone,
    ): Long = Calendar.getInstance(tz).apply {
        set(year, month, day, hour, minute, second)
        set(Calendar.MILLISECOND, ms)
    }.timeInMillis

    @Test
    fun newYearSeasonWindow_matchesDec31ToJan1Inclusive() {
        val tz = TimeZone.getTimeZone("Europe/Istanbul")

        assertFalse(
            SeasonalHolidayHelper.isNewYearSeasonActive(
                millis(2026, Calendar.DECEMBER, 30, 23, 59, 59, 999, tz),
                tz,
            )
        )
        assertTrue(
            SeasonalHolidayHelper.isNewYearSeasonActive(
                millis(2026, Calendar.DECEMBER, 31, 0, 0, 0, 0, tz),
                tz,
            )
        )
        assertTrue(
            SeasonalHolidayHelper.isNewYearSeasonActive(
                millis(2026, Calendar.DECEMBER, 31, 17, 30, 0, 0, tz),
                tz,
            )
        )
        assertTrue(
            SeasonalHolidayHelper.isNewYearSeasonActive(
                millis(2027, Calendar.JANUARY, 1, 0, 0, 0, 0, tz),
                tz,
            )
        )
        assertTrue(
            SeasonalHolidayHelper.isNewYearSeasonActive(
                millis(2027, Calendar.JANUARY, 1, 23, 59, 59, 999, tz),
                tz,
            )
        )
        assertFalse(
            SeasonalHolidayHelper.isNewYearSeasonActive(
                millis(2027, Calendar.JANUARY, 2, 0, 0, 0, 0, tz),
                tz,
            )
        )
    }

    @Test
    fun millisUntilNextMidnight_computesPositiveDelay() {
        val tz = TimeZone.getTimeZone("UTC")
        val now = millis(2027, Calendar.JANUARY, 1, 23, 59, 0, 0, tz)
        assertEquals(60_000L, SeasonalHolidayHelper.millisUntilNextMidnight(now, tz))
    }
}
