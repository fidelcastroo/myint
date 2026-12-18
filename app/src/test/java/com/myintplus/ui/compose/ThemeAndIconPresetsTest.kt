package com.myintplus.ui.compose

import com.myintplus.handler.LauncherIconPreset
import com.myintplus.ui.mobile.compose.AppThemePreset
import com.myintplus.ui.mobile.compose.SpeedTestLayout
import com.myintplus.ui.mobile.compose.ThemeEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ThemeAndIconPresetsTest {

    @Test
    fun `launcher icon presets contain 10 unique presets with Klasik Mavi default`() {
        val entries = LauncherIconPreset.entries
        assertEquals(10, entries.size)
        assertEquals(10, entries.map { it.id }.toSet().size)
        assertEquals(10, entries.map { it.aliasClassName }.toSet().size)
        assertEquals(LauncherIconPreset.CLASSIC_BLUE, LauncherIconPreset.fromId(null))
        assertEquals(LauncherIconPreset.CLASSIC_BLUE, LauncherIconPreset.fromId(""))
        assertEquals(LauncherIconPreset.CLASSIC_BLUE, LauncherIconPreset.fromId("unknown_id"))
        assertEquals(LauncherIconPreset.CLASSIC_BLUE, LauncherIconPreset.fromId("classic_blue"))
        assertEquals(LauncherIconPreset.OCEAN_WAVE, LauncherIconPreset.fromId("ocean_wave"))
    }

    @Test
    fun `ui theme presets contain 10 visual themes plus Klasik Siyah default`() {
        val visualThemes = AppThemePreset.visualThemes
        assertEquals(10, visualThemes.size)
        assertEquals(11, AppThemePreset.entries.size)
        assertTrue(AppThemePreset.AMOLED_DEFAULT.isDefaultBlack)
        assertTrue(visualThemes.none { it.isDefaultBlack })

        assertEquals(AppThemePreset.AMOLED_DEFAULT, AppThemePreset.fromId(null))
        assertEquals(AppThemePreset.AMOLED_DEFAULT, AppThemePreset.fromId("default_black"))
        assertEquals(AppThemePreset.AMOLED_DEFAULT, AppThemePreset.fromId("amoled_default"))
        assertEquals(AppThemePreset.AMOLED_DEFAULT, AppThemePreset.fromId("nonexistent"))
        assertEquals(AppThemePreset.GOLD_WAVE, AppThemePreset.fromId("gold_wave"))
    }

    @Test
    fun `every theme preset resolves valid style without breaking speed test layout`() {
        AppThemePreset.entries.forEach { preset ->
            val style = ThemeEngine.styleFor(preset)
            assertEquals(preset, style.preset)
            if (preset == AppThemePreset.AMOLED_DEFAULT) {
                assertFalse(style.isThemed)
            } else {
                assertTrue(style.isThemed)
            }
        }
        assertEquals(SpeedTestLayout.CENTERED_FOCUS, ThemeEngine.styleFor(AppThemePreset.FOCUS_RING).speedTestLayout)
        assertEquals(SpeedTestLayout.CENTERED_VALLEY, ThemeEngine.styleFor(AppThemePreset.PURPLE_VALLEY).speedTestLayout)
        assertTrue(ThemeEngine.styleFor(AppThemePreset.TEAL_CIRCUIT).isHudCornerFramed)
    }
}
