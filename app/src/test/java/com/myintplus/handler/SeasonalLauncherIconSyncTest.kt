package com.myintplus.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.TimeZone

class SeasonalLauncherIconSyncTest {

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
    fun allTenIcons_resolveSantaAliasDuringSeasonAndNormalAfter() {
        val tz = TimeZone.getTimeZone("Europe/Istanbul")
        val dec31 = millis(2026, Calendar.DECEMBER, 31, 10, 0, 0, 0, tz)
        val jan1Late = millis(2027, Calendar.JANUARY, 1, 23, 59, 59, 0, tz)
        val jan2Start = millis(2027, Calendar.JANUARY, 2, 0, 0, 0, 0, tz)

        assertTrue(SeasonalHolidayHelper.isNewYearSeasonActive(dec31, tz))
        assertTrue(SeasonalHolidayHelper.isNewYearSeasonActive(jan1Late, tz))
        assertFalse(SeasonalHolidayHelper.isNewYearSeasonActive(jan2Start, tz))

        assertEquals(10, LauncherIconPreset.entries.size)
        for (preset in LauncherIconPreset.entries) {
            assertEquals(
                preset.santaAliasClassName,
                SeasonalLauncherIconSync.targetAlias(
                    preset.id,
                    SeasonalHolidayHelper.isNewYearSeasonActive(dec31, tz),
                ),
                "Dec 31 mismatch for ${preset.id}",
            )
            assertEquals(
                preset.santaAliasClassName,
                SeasonalLauncherIconSync.targetAlias(
                    preset.id,
                    SeasonalHolidayHelper.isNewYearSeasonActive(jan1Late, tz),
                ),
                "Jan 1 23:59 mismatch for ${preset.id}",
            )
            assertEquals(
                preset.aliasClassName,
                SeasonalLauncherIconSync.targetAlias(
                    preset.id,
                    SeasonalHolidayHelper.isNewYearSeasonActive(jan2Start, tz),
                ),
                "Jan 2 00:00 mismatch for ${preset.id}",
            )
            // Normalization always strips accidental _santa suffix
            assertEquals(
                preset.id,
                SeasonalLauncherIconSync.normalizeBaseKey("${preset.id}_santa"),
            )
            assertEquals(
                preset.aliasClassName,
                SeasonalLauncherIconSync.targetAlias("${preset.id}_santa", isSeasonActive = false),
            )
        }
    }

    @Test
    fun allAliasClassNames_containsTwentyUniqueAliases() {
        val all = LauncherIconPreset.allAliasClassNames()
        assertEquals(20, all.size)
        assertEquals(20, all.toSet().size)
    }

    @Test
    fun millisUntilNextBoundary_targetsCorrectSeasonStartAndEndWith5sBuffer() {
        val tz = TimeZone.getTimeZone("Europe/Istanbul")

        // Dec 31 2026 12:00:00 -> Jan 2 2027 00:00:05 = 36h 0m 5s
        val dec31Noon = millis(2026, Calendar.DECEMBER, 31, 12, 0, 0, 0, tz)
        val expectedFromDec31 = (36L * 3600L + 5L) * 1000L
        assertEquals(
            expectedFromDec31,
            SeasonalLauncherIconSync.millisUntilNextBoundary(dec31Noon, tz),
        )

        // Jan 1 2027 23:59:00 -> Jan 2 2027 00:00:05 = 65s
        val jan1Late = millis(2027, Calendar.JANUARY, 1, 23, 59, 0, 0, tz)
        assertEquals(
            65_000L,
            SeasonalLauncherIconSync.millisUntilNextBoundary(jan1Late, tz),
        )

        // Jan 2 2027 00:00:00 -> Dec 31 2027 00:00:05 (363 days + 5s)
        val jan2Start = millis(2027, Calendar.JANUARY, 2, 0, 0, 0, 0, tz)
        val dec31Next = millis(2027, Calendar.DECEMBER, 31, 0, 0, 5, 0, tz)
        assertEquals(
            dec31Next - jan2Start,
            SeasonalLauncherIconSync.millisUntilNextBoundary(jan2Start, tz),
        )

        // Dec 30 2026 23:59:00 -> Dec 31 2026 00:00:05 = 65s
        val dec30Late = millis(2026, Calendar.DECEMBER, 30, 23, 59, 0, 0, tz)
        assertEquals(
            65_000L,
            SeasonalLauncherIconSync.millisUntilNextBoundary(dec30Late, tz),
        )
    }
}
