package com.myintplus.handler

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.myintplus.AppConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LauncherIconPreset(
    val id: String,
    val title: String,
    val aliasClassName: String,
    val santaAliasClassName: String,
    val bgColors: List<Color>,
    val fgColor: Color = Color.White,
    val dotColor: Color = Color(0xFF22D3EE),
    val accentBorder: Color? = null,
    val accentBorderEnd: Color? = null,
    val isCircular: Boolean = false,
    val hasBottomNeonGlow: Boolean = false,
    val hasCrystalGloss: Boolean = false,
    val hasWaves: Boolean = false,
    val hasCarbonFacets: Boolean = false,
) {
    CLASSIC_BLUE(
        id = "classic_blue",
        title = "Klasik Mavi",
        aliasClassName = "com.myintplus.LauncherClassicBlue",
        santaAliasClassName = "com.myintplus.LauncherClassicBlueSanta",
        bgColors = listOf(Color(0xFF3898FF), Color(0xFF2563EB), Color(0xFF1D4ED8)),
    ),
    NEON_EDGE(
        id = "neon_edge",
        title = "Neon Kenar",
        aliasClassName = "com.myintplus.LauncherNeonEdge",
        santaAliasClassName = "com.myintplus.LauncherNeonEdgeSanta",
        bgColors = listOf(Color(0xFF02040A), Color(0xFF040A18), Color(0xFF081A3D)),
        accentBorder = Color(0xFF1D4ED8),
        accentBorderEnd = Color(0xFF38BDF8),
        hasBottomNeonGlow = true,
    ),
    BLUE_ORB(
        id = "blue_orb",
        title = "Mavi Küre",
        aliasClassName = "com.myintplus.LauncherBlueOrb",
        santaAliasClassName = "com.myintplus.LauncherBlueOrbSanta",
        bgColors = listOf(Color(0xFF3B82F6), Color(0xFF2563EB), Color(0xFF6D28D9)),
        isCircular = true,
    ),
    LIGHT_WHITE(
        id = "light_white",
        title = "Aydınlık Beyaz",
        aliasClassName = "com.myintplus.LauncherLightWhite",
        santaAliasClassName = "com.myintplus.LauncherLightWhiteSanta",
        bgColors = listOf(Color(0xFFFFFFFF), Color(0xFFF1F5FB), Color(0xFFE5ECF8)),
        fgColor = Color(0xFF1D4ED8),
        dotColor = Color(0xFF06B6D4),
    ),
    CYBER_RING(
        id = "cyber_ring",
        title = "Siber Halka",
        aliasClassName = "com.myintplus.LauncherCyberRing",
        santaAliasClassName = "com.myintplus.LauncherCyberRingSanta",
        bgColors = listOf(Color(0xFF02040B), Color(0xFF071124)),
        accentBorder = Color(0xFF38BDF8),
        accentBorderEnd = Color(0xFFA855F7),
        isCircular = true,
    ),
    CARBON(
        id = "carbon",
        title = "Karbon",
        aliasClassName = "com.myintplus.LauncherCarbon",
        santaAliasClassName = "com.myintplus.LauncherCarbonSanta",
        bgColors = listOf(Color(0xFF242A35), Color(0xFF141820), Color(0xFF0B0D13)),
        hasCarbonFacets = true,
    ),
    GALAXY(
        id = "galaxy",
        title = "Galaksi",
        aliasClassName = "com.myintplus.LauncherGalaxy",
        santaAliasClassName = "com.myintplus.LauncherGalaxySanta",
        bgColors = listOf(
            Color(0xFFE879F9),
            Color(0xFF7C3AED),
            Color(0xFF2563EB),
            Color(0xFF06B6D4),
        ),
    ),
    CRYSTAL_BUBBLE(
        id = "crystal_bubble",
        title = "Kristal Balon",
        aliasClassName = "com.myintplus.LauncherCrystalBubble",
        santaAliasClassName = "com.myintplus.LauncherCrystalBubbleSanta",
        bgColors = listOf(Color(0xFF0EA5E9), Color(0xFF1D4ED8), Color(0xFF0B1433)),
        accentBorder = Color(0xCCBAE6FD),
        accentBorderEnd = Color(0xCC818CF8),
        isCircular = true,
        hasCrystalGloss = true,
    ),
    OLED_FRAME(
        id = "oled_frame",
        title = "OLED Çerçeve",
        aliasClassName = "com.myintplus.LauncherOledFrame",
        santaAliasClassName = "com.myintplus.LauncherOledFrameSanta",
        bgColors = listOf(Color(0xFF000000), Color(0xFF000000)),
        accentBorder = Color(0xFF0EA5E9),
        accentBorderEnd = Color(0xFF2563EB),
    ),
    OCEAN_WAVE(
        id = "ocean_wave",
        title = "Okyanus Dalga",
        aliasClassName = "com.myintplus.LauncherOceanWave",
        santaAliasClassName = "com.myintplus.LauncherOceanWaveSanta",
        bgColors = listOf(Color(0xFF38BDF8), Color(0xFF2563EB), Color(0xFF1D4ED8)),
        hasWaves = true,
    );

    companion object {
        fun fromId(id: String?): LauncherIconPreset {
            val clean = SeasonalLauncherIconSync.normalizeBaseKey(id)
            return entries.firstOrNull { it.id == clean } ?: CLASSIC_BLUE
        }

        fun allAliasClassNames(): List<String> =
            entries.flatMap { listOf(it.aliasClassName, it.santaAliasClassName) }
    }
}

object AppIconManager {

    private val _selectedIcon = MutableStateFlow(loadPersistedIcon())
    val selectedIcon: StateFlow<LauncherIconPreset> = _selectedIcon.asStateFlow()

    private fun loadPersistedIcon(): LauncherIconPreset {
        val rawId = runCatching {
            MmkvManager.decodeSettingsString(
                AppConfig.PREF_SELECTED_LAUNCHER_ICON,
                LauncherIconPreset.CLASSIC_BLUE.id,
            )
        }.getOrNull()
        return LauncherIconPreset.fromId(rawId)
    }

    fun getSelectedPreset(): LauncherIconPreset {
        val resolved = loadPersistedIcon()
        if (_selectedIcon.value != resolved) {
            _selectedIcon.value = resolved
        }
        return resolved
    }

    /**
     * Always persists ONLY the base icon key (never a _santa suffix) and activates
     * the seasonal Santa alias automatically when Dec 31 00:00 - Jan 1 23:59:59 is active.
     */
    fun selectIcon(context: Context, preset: LauncherIconPreset, persist: Boolean = true): Boolean {
        val baseKey = SeasonalLauncherIconSync.normalizeBaseKey(preset.id)
        if (persist) {
            MmkvManager.encodeSettings(AppConfig.PREF_SELECTED_LAUNCHER_ICON, baseKey)
            CloudSyncManager.scheduleAutoBackup()
        }
        _selectedIcon.value = preset
        val appContext = context.applicationContext
        val ok = SeasonalLauncherIconSync.applyForBaseKey(
            context = appContext,
            baseKey = baseKey,
            isSeasonActive = SeasonalHolidayHelper.isNewYearSeasonActive(),
        )
        SeasonalLauncherIconSync.scheduleNextBoundary(appContext)
        return ok
    }

    fun syncFromCloud(context: Context) {
        val preset = loadPersistedIcon()
        _selectedIcon.value = preset
        val appContext = context.applicationContext
        SeasonalLauncherIconSync.applyForBaseKey(
            context = appContext,
            baseKey = preset.id,
            isSeasonActive = SeasonalHolidayHelper.isNewYearSeasonActive(),
        )
        SeasonalLauncherIconSync.scheduleNextBoundary(appContext)
    }
}
