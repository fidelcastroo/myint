package com.myintplus.ui.mobile.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.AppConfig
import com.myintplus.handler.CloudSyncManager
import com.myintplus.handler.MmkvManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.sin

enum class GoButtonShape {
    CIRCLE,
    ROUNDED_SQUARE,
}

enum class SpeedTestLayout {
    STANDARD,
    CENTERED_FOCUS,
    CENTERED_VALLEY,
}

enum class AppThemePreset(
    val id: String,
    val title: String,
    val isDefaultBlack: Boolean = false,
) {
    AMOLED_DEFAULT("amoled_default", "Klasik Siyah", isDefaultBlack = true),
    DARK_BLUE_WAVE("dark_blue_wave", "Koyu Mavi Dalga"),
    PURPLE_NEBULA("purple_nebula", "Mor Nebula"),
    EMERALD_HORIZON("emerald_horizon", "Zümrüt Ufuk"),
    NIGHT_MOUNTAINS("night_mountains", "Gece Dağları"),
    CYBER_PURPLE("cyber_purple", "Siber Mor"),
    BLUE_STREAK("blue_streak", "Mavi Çizgi"),
    FOCUS_RING("focus_ring", "Odak Halkası"),
    PURPLE_VALLEY("purple_valley", "Mor Vadi"),
    TEAL_CIRCUIT("teal_circuit", "Turkuaz Devre"),
    GOLD_WAVE("gold_wave", "Altın Dalga");

    companion object {
        val visualThemes: List<AppThemePreset> = entries.filter { !it.isDefaultBlack }

        fun fromId(id: String?): AppThemePreset {
            val clean = id?.trim().orEmpty()
            if (clean == "default_black" || clean == "amoled_default") return AMOLED_DEFAULT
            return entries.firstOrNull { it.id == clean } ?: AMOLED_DEFAULT
        }
    }
}

data class ThemeUiStyle(
    val preset: AppThemePreset,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val tertiary: Color,
    val background: Color,
    val cardBackground: Color,
    val cardElevated: Color,
    val cardBorder: Color,
    val cardCornerRadiusDp: Int = 16,
    val metricBoxBackground: Color,
    val metricBoxBorder: Color,
    val tabBarBackground: Color,
    val tabBarBorder: Color,
    val activeTabFill: Color,
    val activeTabText: Color,
    val activeTabBadgeBg: Color,
    val activeTabBadgeText: Color,
    val goRingBg: Color,
    val goRingBorder: Color,
    val goInnerBg: Color,
    val goAccent: Color,
    val goGlowColor: Color,
    val goShape: GoButtonShape = GoButtonShape.CIRCLE,
    val speedTestLayout: SpeedTestLayout = SpeedTestLayout.STANDARD,
    val fabColor: Color,
    val fabIconTint: Color = Color.White,
    val bottomBarBg: Color,
    val bottomBarBorder: Color,
    val switchCheckedTrack: Color,
    val isHudCornerFramed: Boolean = false,
    val isFrostedGlass: Boolean = false,
    val highlightMenuButtonBorder: Boolean = false,
) {
    val isThemed: Boolean get() = preset != AppThemePreset.AMOLED_DEFAULT
}

val LocalMyintThemeStyle = compositionLocalOf { ThemeEngine.styleFor(AppThemePreset.AMOLED_DEFAULT) }

object ThemeEngine {

    private val _selectedTheme = MutableStateFlow(loadPersistedTheme())
    val selectedTheme: StateFlow<AppThemePreset> = _selectedTheme.asStateFlow()

    private fun loadPersistedTheme(): AppThemePreset {
        val raw = runCatching {
            MmkvManager.decodeSettingsString(
                AppConfig.PREF_SELECTED_UI_THEME,
                AppThemePreset.AMOLED_DEFAULT.id,
            )
        }.getOrNull()
        return AppThemePreset.fromId(raw)
    }

    fun getSelectedPreset(): AppThemePreset {
        val resolved = loadPersistedTheme()
        if (_selectedTheme.value != resolved) {
            _selectedTheme.value = resolved
        }
        return resolved
    }

    fun selectTheme(preset: AppThemePreset, persist: Boolean = true) {
        if (persist) {
            MmkvManager.encodeSettings(AppConfig.PREF_SELECTED_UI_THEME, preset.id)
            CloudSyncManager.scheduleAutoBackup()
        }
        _selectedTheme.value = preset
    }

    fun syncFromCloud() {
        _selectedTheme.value = loadPersistedTheme()
    }

    fun styleFor(preset: AppThemePreset): ThemeUiStyle = when (preset) {
        AppThemePreset.AMOLED_DEFAULT -> ThemeUiStyle(
            preset = preset,
            primary = IosBlue,
            onPrimary = Color.White,
            secondary = IosGreen,
            tertiary = Color(0xFF38BDF8),
            background = Color(0xFF000000),
            cardBackground = IosCardDark,
            cardElevated = IosCardElevatedDark,
            cardBorder = IosSeparatorDark,
            metricBoxBackground = Color(0xFF1E1E22),
            metricBoxBorder = Color.Transparent,
            tabBarBackground = IosCardDark,
            tabBarBorder = IosSeparatorDark.copy(alpha = 0.6f),
            activeTabFill = IosBlue.copy(alpha = 0.12f),
            activeTabText = IosBlue,
            activeTabBadgeBg = IosBlue,
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF0D0D0F),
            goRingBorder = Color(0xFF232328),
            goInnerBg = Color(0xFF161619),
            goAccent = Color(0xFF3B82F6),
            goGlowColor = Color(0xFF3B82F6),
            fabColor = IosBlue,
            bottomBarBg = IosCardDark,
            bottomBarBorder = IosSeparatorDark.copy(alpha = 0.5f),
            switchCheckedTrack = IosGreen,
        )

        AppThemePreset.DARK_BLUE_WAVE -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF0A84FF),
            onPrimary = Color.White,
            secondary = Color(0xFF38BDF8),
            tertiary = Color(0xFF60A5FA),
            background = Color(0xFF020612),
            cardBackground = Color(0xFF0A1633).copy(alpha = 0.74f),
            cardElevated = Color(0xFF10224D),
            cardBorder = Color(0xFF1F54AD).copy(alpha = 0.72f),
            metricBoxBackground = Color(0xFF0D1E46).copy(alpha = 0.76f),
            metricBoxBorder = Color(0xFF2563EB).copy(alpha = 0.35f),
            tabBarBackground = Color(0xFF09142E).copy(alpha = 0.80f),
            tabBarBorder = Color(0xFF1D4ED8).copy(alpha = 0.65f),
            activeTabFill = Color(0xFF0A84FF),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.22f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF050E24),
            goRingBorder = Color(0xFF38BDF8),
            goInnerBg = Color(0xFF091A3E),
            goAccent = Color(0xFFFFFFFF),
            goGlowColor = Color(0xFF0A84FF),
            fabColor = Color(0xFF0A84FF),
            bottomBarBg = Color(0xFF08142E).copy(alpha = 0.88f),
            bottomBarBorder = Color(0xFF1E50A2).copy(alpha = 0.70f),
            switchCheckedTrack = Color(0xFF0A84FF),
        )

        AppThemePreset.PURPLE_NEBULA -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF8B5CF6),
            onPrimary = Color.White,
            secondary = Color(0xFFA855F7),
            tertiary = Color(0xFFC084FC),
            background = Color(0xFF050311),
            cardBackground = Color(0xFF140C30).copy(alpha = 0.74f),
            cardElevated = Color(0xFF1F1347),
            cardBorder = Color(0xFF6D28D9).copy(alpha = 0.72f),
            metricBoxBackground = Color(0xFF1A103E).copy(alpha = 0.78f),
            metricBoxBorder = Color(0xFF8B5CF6).copy(alpha = 0.34f),
            tabBarBackground = Color(0xFF110A29).copy(alpha = 0.82f),
            tabBarBorder = Color(0xFF6D28D9).copy(alpha = 0.65f),
            activeTabFill = Color(0xFF7C3AED),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.22f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF0B061D),
            goRingBorder = Color(0xFFA855F7),
            goInnerBg = Color(0xFF180E3D),
            goAccent = Color.White,
            goGlowColor = Color(0xFF7C3AED),
            fabColor = Color(0xFF7C3AED),
            bottomBarBg = Color(0xFF100926).copy(alpha = 0.88f),
            bottomBarBorder = Color(0xFF6D28D9).copy(alpha = 0.72f),
            switchCheckedTrack = Color(0xFF8B5CF6),
        )

        AppThemePreset.EMERALD_HORIZON -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF22C55E),
            onPrimary = Color(0xFF041409),
            secondary = Color(0xFF4ADE80),
            tertiary = Color(0xFF86EFAC),
            background = Color(0xFF010502),
            cardBackground = Color(0xFF07160B).copy(alpha = 0.78f),
            cardElevated = Color(0xFF0E2916),
            cardBorder = Color(0xFF22C55E).copy(alpha = 0.62f),
            metricBoxBackground = Color(0xFF0B2112).copy(alpha = 0.82f),
            metricBoxBorder = Color(0xFF22C55E).copy(alpha = 0.30f),
            tabBarBackground = Color(0xFF07150B).copy(alpha = 0.86f),
            tabBarBorder = Color(0xFF22C55E).copy(alpha = 0.55f),
            activeTabFill = Color(0xFF4ADE80),
            activeTabText = Color(0xFF041409),
            activeTabBadgeBg = Color(0xFF041409),
            activeTabBadgeText = Color(0xFF4ADE80),
            goRingBg = Color(0xFF040D06),
            goRingBorder = Color(0xFF4ADE80),
            goInnerBg = Color(0xFF091D0F),
            goAccent = Color.White,
            goGlowColor = Color(0xFF22C55E),
            fabColor = Color(0xFF4ADE80),
            fabIconTint = Color(0xFF041409),
            bottomBarBg = Color(0xFF07150B).copy(alpha = 0.90f),
            bottomBarBorder = Color(0xFF22C55E).copy(alpha = 0.65f),
            switchCheckedTrack = Color(0xFF22C55E),
            highlightMenuButtonBorder = true,
        )

        AppThemePreset.NIGHT_MOUNTAINS -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFFA1A1AA),
            onPrimary = Color(0xFF090B0E),
            secondary = Color(0xFFE4E4E7),
            tertiary = Color(0xFF71717A),
            background = Color(0xFF090B0E),
            cardBackground = Color(0xFF15181D).copy(alpha = 0.84f),
            cardElevated = Color(0xFF1F242C),
            cardBorder = Color(0xFF4B525E).copy(alpha = 0.72f),
            metricBoxBackground = Color(0xFF1C2027).copy(alpha = 0.86f),
            metricBoxBorder = Color(0xFF52525B).copy(alpha = 0.35f),
            tabBarBackground = Color(0xFF14171C).copy(alpha = 0.88f),
            tabBarBorder = Color(0xFF3F3F46),
            activeTabFill = Color(0xFF323741),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.18f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF0D0F13),
            goRingBorder = Color(0xFF9CA3AF),
            goInnerBg = Color(0xFF191C22),
            goAccent = Color.White,
            goGlowColor = Color(0xFF71717A),
            fabColor = Color(0xFF71717A),
            fabIconTint = Color.White,
            bottomBarBg = Color(0xFF13161B).copy(alpha = 0.90f),
            bottomBarBorder = Color(0xFF4B525E).copy(alpha = 0.72f),
            switchCheckedTrack = Color(0xFFA1A1AA),
        )

        AppThemePreset.CYBER_PURPLE -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF9333EA),
            onPrimary = Color.White,
            secondary = Color(0xFFC084FC),
            tertiary = Color(0xFFE879F9),
            background = Color(0xFF090216),
            cardBackground = Color(0xFF190835).copy(alpha = 0.74f),
            cardElevated = Color(0xFF250D4F),
            cardBorder = Color(0xFF9333EA).copy(alpha = 0.70f),
            metricBoxBackground = Color(0xFF220C47).copy(alpha = 0.78f),
            metricBoxBorder = Color(0xFFA855F7).copy(alpha = 0.35f),
            tabBarBackground = Color(0xFF160730).copy(alpha = 0.84f),
            tabBarBorder = Color(0xFF7E22CE).copy(alpha = 0.65f),
            activeTabFill = Color(0xFF6D28D9),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.22f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF0E0420),
            goRingBorder = Color(0xFFC084FC),
            goInnerBg = Color(0xFF1C0A3E),
            goAccent = Color.White,
            goGlowColor = Color(0xFF9333EA),
            fabColor = Color(0xFF7C3AED),
            bottomBarBg = Color(0xFF160730).copy(alpha = 0.88f),
            bottomBarBorder = Color(0xFF9333EA).copy(alpha = 0.70f),
            switchCheckedTrack = Color(0xFF9333EA),
        )

        AppThemePreset.BLUE_STREAK -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF0EA5E9),
            onPrimary = Color.White,
            secondary = Color(0xFF38BDF8),
            tertiary = Color(0xFF0A84FF),
            background = Color(0xFF020718),
            cardBackground = Color(0xFF0B224C).copy(alpha = 0.66f),
            cardElevated = Color(0xFF11316B),
            cardBorder = Color(0xFF2589FF).copy(alpha = 0.82f),
            metricBoxBackground = Color(0xFF0F2D63).copy(alpha = 0.72f),
            metricBoxBorder = Color(0xFF38BDF8).copy(alpha = 0.38f),
            tabBarBackground = Color(0xFF081A3D).copy(alpha = 0.82f),
            tabBarBorder = Color(0xFF1D6FE8).copy(alpha = 0.75f),
            activeTabFill = Color(0xFF0A84FF),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.22f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF092554),
            goRingBorder = Color(0xFF38BDF8),
            goInnerBg = Color(0xFF0E3373),
            goAccent = Color.White,
            goGlowColor = Color(0xFF0EA5E9),
            goShape = GoButtonShape.ROUNDED_SQUARE,
            fabColor = Color(0xFF0A84FF),
            bottomBarBg = Color(0xFF071A3C).copy(alpha = 0.88f),
            bottomBarBorder = Color(0xFF2589FF).copy(alpha = 0.78f),
            switchCheckedTrack = Color(0xFF0EA5E9),
        )

        AppThemePreset.FOCUS_RING -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF0A84FF),
            onPrimary = Color.White,
            secondary = Color(0xFF22C55E),
            tertiary = Color(0xFF94A3B8),
            background = Color(0xFF06070A),
            cardBackground = Color(0xFF111318).copy(alpha = 0.88f),
            cardElevated = Color(0xFF1A1D24),
            cardBorder = Color(0xFF2A2E38),
            metricBoxBackground = Color(0xFF171A21).copy(alpha = 0.85f),
            metricBoxBorder = Color(0xFF2D313B),
            tabBarBackground = Color(0xFF111318).copy(alpha = 0.90f),
            tabBarBorder = Color(0xFF2C303A),
            activeTabFill = Color(0xFF2563EB),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.22f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF12151C),
            goRingBorder = Color(0xFF475569),
            goInnerBg = Color(0xFF0E1015),
            goAccent = Color.White,
            goGlowColor = Color(0xFF94A3B8),
            speedTestLayout = SpeedTestLayout.CENTERED_FOCUS,
            fabColor = Color(0xFF0A84FF),
            bottomBarBg = Color(0xFF111318).copy(alpha = 0.92f),
            bottomBarBorder = Color(0xFF2C303A),
            switchCheckedTrack = Color(0xFF0A84FF),
        )

        AppThemePreset.PURPLE_VALLEY -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF8B5CF6),
            onPrimary = Color.White,
            secondary = Color(0xFFC4B5FD),
            tertiary = Color(0xFF6366F1),
            background = Color(0xFF120D29),
            cardBackground = Color(0xFF34296A).copy(alpha = 0.54f),
            cardElevated = Color(0xFF44368A),
            cardBorder = Color(0xFF8E7DF0).copy(alpha = 0.52f),
            cardCornerRadiusDp = 20,
            metricBoxBackground = Color(0xFF3D317A).copy(alpha = 0.42f),
            metricBoxBorder = Color(0xFFA78BFA).copy(alpha = 0.28f),
            tabBarBackground = Color(0xFF2A2056).copy(alpha = 0.65f),
            tabBarBorder = Color(0xFF8E7DF0).copy(alpha = 0.45f),
            activeTabFill = Color(0xFF7B6EF6).copy(alpha = 0.72f),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.25f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF6366F1).copy(alpha = 0.34f),
            goRingBorder = Color(0xFFA78BFA).copy(alpha = 0.78f),
            goInnerBg = Color(0xFF6366F1).copy(alpha = 0.80f),
            goAccent = Color.White,
            goGlowColor = Color(0xFF8B5CF6),
            speedTestLayout = SpeedTestLayout.CENTERED_VALLEY,
            fabColor = Color(0xFF7C3AED),
            bottomBarBg = Color(0xFF281F52).copy(alpha = 0.78f),
            bottomBarBorder = Color(0xFF8E7DF0).copy(alpha = 0.50f),
            switchCheckedTrack = Color(0xFF8B5CF6),
            isFrostedGlass = true,
        )

        AppThemePreset.TEAL_CIRCUIT -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFF06B6D4),
            onPrimary = Color(0xFF021417),
            secondary = Color(0xFF22D3EE),
            tertiary = Color(0xFF67E8F9),
            background = Color(0xFF020A0D),
            cardBackground = Color(0xFF04191F).copy(alpha = 0.82f),
            cardElevated = Color(0xFF082933),
            cardBorder = Color(0xFF06B6D4).copy(alpha = 0.78f),
            cardCornerRadiusDp = 14,
            metricBoxBackground = Color(0xFF072229).copy(alpha = 0.86f),
            metricBoxBorder = Color(0xFF22D3EE).copy(alpha = 0.40f),
            tabBarBackground = Color(0xFF04161C).copy(alpha = 0.86f),
            tabBarBorder = Color(0xFF06B6D4).copy(alpha = 0.70f),
            activeTabFill = Color(0xFF0891B2),
            activeTabText = Color.White,
            activeTabBadgeBg = Color.White.copy(alpha = 0.22f),
            activeTabBadgeText = Color.White,
            goRingBg = Color(0xFF031419),
            goRingBorder = Color(0xFF22D3EE),
            goInnerBg = Color(0xFF06232B),
            goAccent = Color.White,
            goGlowColor = Color(0xFF06B6D4),
            fabColor = Color(0xFF22D3EE),
            fabIconTint = Color(0xFF021417),
            bottomBarBg = Color(0xFF04171D).copy(alpha = 0.90f),
            bottomBarBorder = Color(0xFF06B6D4).copy(alpha = 0.75f),
            switchCheckedTrack = Color(0xFF06B6D4),
            isHudCornerFramed = true,
            highlightMenuButtonBorder = true,
        )

        AppThemePreset.GOLD_WAVE -> ThemeUiStyle(
            preset = preset,
            primary = Color(0xFFD4AF37),
            onPrimary = Color(0xFF1A1202),
            secondary = Color(0xFFF59E0B),
            tertiary = Color(0xFFFDE68A),
            background = Color(0xFF030200),
            cardBackground = Color(0xFF151005).copy(alpha = 0.80f),
            cardElevated = Color(0xFF241B08),
            cardBorder = Color(0xFFD4AF37).copy(alpha = 0.72f),
            metricBoxBackground = Color(0xFF1E1707).copy(alpha = 0.84f),
            metricBoxBorder = Color(0xFFD4AF37).copy(alpha = 0.36f),
            tabBarBackground = Color(0xFF140F04).copy(alpha = 0.88f),
            tabBarBorder = Color(0xFFD4AF37).copy(alpha = 0.65f),
            activeTabFill = Color(0xFFD4AF37),
            activeTabText = Color(0xFF1A1202),
            activeTabBadgeBg = Color(0xFF1A1202),
            activeTabBadgeText = Color(0xFFFDE68A),
            goRingBg = Color(0xFF120D03),
            goRingBorder = Color(0xFFF59E0B),
            goInnerBg = Color(0xFF1E1706),
            goAccent = Color.White,
            goGlowColor = Color(0xFFD4AF37),
            fabColor = Color(0xFFD4AF37),
            fabIconTint = Color(0xFF1A1202),
            bottomBarBg = Color(0xFF140F04).copy(alpha = 0.90f),
            bottomBarBorder = Color(0xFFD4AF37).copy(alpha = 0.70f),
            switchCheckedTrack = Color(0xFFD4AF37),
            highlightMenuButtonBorder = true,
        )
    }
}

@Composable
fun ThemeCanvasBackdrop(
    preset: AppThemePreset,
    modifier: Modifier = Modifier,
) {
    if (preset == AppThemePreset.AMOLED_DEFAULT) return
    val isLowRam = LocalLowRamDevice.current

    key(preset, isLowRam) {
        Spacer(
            modifier = modifier.drawWithCache {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) {
                    return@drawWithCache onDrawBehind {}
                }
                val renderer = buildThemeBackdropRenderer(preset, w, h, isLowRam)
                onDrawBehind { renderer() }
            }
        )
    }
}

private fun buildThemeBackdropRenderer(
    preset: AppThemePreset,
    w: Float,
    h: Float,
    lowRam: Boolean,
): DrawScope.() -> Unit = when (preset) {
    AppThemePreset.AMOLED_DEFAULT -> ({})
    AppThemePreset.DARK_BLUE_WAVE -> buildDarkBlueWave(w, h, lowRam)
    AppThemePreset.PURPLE_NEBULA -> buildPurpleNebula(w, h, lowRam)
    AppThemePreset.EMERALD_HORIZON -> buildEmeraldHorizon(w, h, lowRam)
    AppThemePreset.NIGHT_MOUNTAINS -> buildNightMountains(w, h)
    AppThemePreset.CYBER_PURPLE -> buildCyberPurple(w, h, lowRam)
    AppThemePreset.BLUE_STREAK -> buildBlueStreak(w, h, lowRam)
    AppThemePreset.FOCUS_RING -> buildFocusRingBackdrop(w, h, lowRam)
    AppThemePreset.PURPLE_VALLEY -> buildPurpleValley(w, h, lowRam)
    AppThemePreset.TEAL_CIRCUIT -> buildTealCircuit(w, h, lowRam)
    AppThemePreset.GOLD_WAVE -> buildGoldWave(w, h, lowRam)
}

private fun buildDarkBlueWave(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF040D22), Color(0xFF020612), Color(0xFF041230)),
    )
    val c1 = Offset(w * 0.2f, h * 0.14f)
    val r1 = w * 0.8f
    val glow1 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x550A84FF), Color(0x181D4ED8), Color.Transparent),
        center = c1,
        radius = r1,
    )
    val c2 = Offset(w * 0.78f, h * 0.78f)
    val r2 = w * 0.9f
    val glow2 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x552563EB), Color(0x150EA5E9), Color.Transparent),
        center = c2,
        radius = r2,
    )
    val wave1 = Path().apply {
        moveTo(-w * 0.1f, h * 0.22f)
        cubicTo(w * 0.25f, h * 0.10f, w * 0.72f, h * 0.30f, w * 1.1f, h * 0.18f)
    }
    val wave2 = Path().apply {
        moveTo(-w * 0.1f, h * 0.82f)
        cubicTo(w * 0.28f, h * 0.68f, w * 0.68f, h * 0.88f, w * 1.1f, h * 0.72f)
    }
    val halo1 = if (lowRam) null else Stroke(width = w * 0.045f, cap = StrokeCap.Round)
    val line1 = Stroke(width = w * 0.008f, cap = StrokeCap.Round)
    val halo2 = if (lowRam) null else Stroke(width = w * 0.08f, cap = StrokeCap.Round)
    val line2 = Stroke(width = w * 0.008f, cap = StrokeCap.Round)
    return {
        drawRect(brush = bgBrush)
        if (glow1 != null) drawCircle(brush = glow1, radius = r1, center = c1)
        if (glow2 != null) drawCircle(brush = glow2, radius = r2, center = c2)
        if (halo1 != null) drawPath(wave1, color = Color(0x3338BDF8), style = halo1)
        drawPath(wave1, color = Color(0xAA0A84FF), style = line1)
        if (halo2 != null) drawPath(wave2, color = Color(0x402563EB), style = halo2)
        drawPath(wave2, color = Color(0x9938BDF8), style = line2)
    }
}

private fun buildPurpleNebula(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF0A051D), Color(0xFF050311), Color(0xFF0E0626)),
    )
    val c1 = Offset(w * 0.8f, h * 0.16f)
    val r1 = w * 0.85f
    val glow1 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x557C3AED), Color(0x1E6D28D9), Color.Transparent),
        center = c1,
        radius = r1,
    )
    val c2 = Offset(w * 0.2f, h * 0.78f)
    val r2 = w * 0.85f
    val glow2 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x558B5CF6), Color(0x1A4C1D95), Color.Transparent),
        center = c2,
        radius = r2,
    )
    val arc1 = Path().apply {
        moveTo(-w * 0.1f, h * 0.30f)
        cubicTo(w * 0.32f, h * 0.20f, w * 0.72f, h * 0.36f, w * 1.15f, h * 0.16f)
    }
    val arc2 = Path().apply {
        moveTo(-w * 0.1f, h * 0.74f)
        cubicTo(w * 0.35f, h * 0.62f, w * 0.70f, h * 0.85f, w * 1.15f, h * 0.70f)
    }
    val halo1 = if (lowRam) null else Stroke(width = w * 0.06f, cap = StrokeCap.Round)
    val line1 = Stroke(width = w * 0.007f, cap = StrokeCap.Round)
    val halo2 = if (lowRam) null else Stroke(width = w * 0.08f, cap = StrokeCap.Round)
    val line2 = Stroke(width = w * 0.007f, cap = StrokeCap.Round)
    return {
        drawRect(brush = bgBrush)
        if (glow1 != null) drawCircle(brush = glow1, radius = r1, center = c1)
        if (glow2 != null) drawCircle(brush = glow2, radius = r2, center = c2)
        if (halo1 != null) drawPath(arc1, color = Color(0x388B5CF6), style = halo1)
        drawPath(arc1, color = Color(0x99C084FC), style = line1)
        if (halo2 != null) drawPath(arc2, color = Color(0x337C3AED), style = halo2)
        drawPath(arc2, color = Color(0x88A855F7), style = line2)
    }
}

private fun buildEmeraldHorizon(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val horizonCenter = Offset(w * 0.5f, h * 1.18f)
    val horizonRadius = w * 0.92f
    val c1 = Offset(w * 0.5f, h * 0.80f)
    val r1 = w * 0.85f
    val glow1 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x6622C55E), Color(0x2816A34A), Color.Transparent),
        center = c1,
        radius = r1,
    )
    val c2 = Offset(w * 0.5f, h * 0.06f)
    val r2 = w * 0.65f
    val glow2 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x334ADE80), Color.Transparent),
        center = c2,
        radius = r2,
    )
    val haloStroke = if (lowRam) null else Stroke(width = w * 0.045f)
    val lineStroke = Stroke(width = w * 0.008f)
    return {
        drawRect(color = Color(0xFF010402))
        if (glow1 != null) drawCircle(brush = glow1, radius = r1, center = c1)
        drawCircle(color = Color(0xFF041409), radius = horizonRadius, center = horizonCenter)
        if (haloStroke != null) {
            drawCircle(color = Color(0x454ADE80), radius = horizonRadius, center = horizonCenter, style = haloStroke)
        }
        drawCircle(color = Color(0xFF4ADE80), radius = horizonRadius, center = horizonCenter, style = lineStroke)
        if (glow2 != null) drawCircle(brush = glow2, radius = r2, center = c2)
    }
}

private fun buildNightMountains(w: Float, h: Float): DrawScope.() -> Unit {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF080A0D), Color(0xFF0E1116), Color(0xFF060709)),
    )
    val contourStroke = Stroke(width = (w * 0.003f).coerceAtLeast(1f))
    val contours = (0..5).map { i ->
        val baseY = h * (0.12f + i * 0.11f)
        Path().apply {
            moveTo(0f, baseY)
            cubicTo(w * 0.30f, baseY - h * 0.04f, w * 0.68f, baseY + h * 0.05f, w, baseY - h * 0.02f)
        }
    }
    val farMountain = Path().apply {
        moveTo(0f, h * 0.78f)
        lineTo(w * 0.18f, h * 0.70f)
        lineTo(w * 0.36f, h * 0.75f)
        lineTo(w * 0.56f, h * 0.64f)
        lineTo(w * 0.78f, h * 0.73f)
        lineTo(w, h * 0.67f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val midMountain = Path().apply {
        moveTo(0f, h * 0.83f)
        lineTo(w * 0.24f, h * 0.75f)
        lineTo(w * 0.45f, h * 0.80f)
        lineTo(w * 0.68f, h * 0.69f)
        lineTo(w * 0.86f, h * 0.77f)
        lineTo(w, h * 0.73f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val snowHighlight = Path().apply {
        moveTo(w * 0.45f, h * 0.80f)
        lineTo(w * 0.68f, h * 0.69f)
        lineTo(w * 0.86f, h * 0.77f)
    }
    val snowStroke = Stroke(width = (w * 0.005f).coerceAtLeast(1.5f))
    return {
        drawRect(brush = bgBrush)
        contours.forEach { drawPath(it, color = Color(0x0EFFFFFF), style = contourStroke) }
        drawPath(farMountain, color = Color(0xFF181C22))
        drawPath(midMountain, color = Color(0xFF0F1216))
        drawPath(snowHighlight, color = Color(0x55E4E4E7), style = snowStroke)
    }
}

private fun buildCyberPurple(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF0B021A), Color(0xFF090216), Color(0xFF14042E)),
    )
    val c = Offset(w * 0.86f, h * 0.62f)
    val r = w * 0.8f
    val glow = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x55C026D3), Color(0x1E7E22CE), Color.Transparent),
        center = c,
        radius = r,
    )
    val ribbon = Path().apply {
        moveTo(-w * 0.1f, h * 0.66f)
        cubicTo(w * 0.30f, h * 0.46f, w * 0.68f, h * 0.70f, w * 1.1f, h * 0.44f)
    }
    val halo = if (lowRam) null else Stroke(width = w * 0.16f, cap = StrokeCap.Round)
    val line = Stroke(width = w * 0.01f, cap = StrokeCap.Round)
    return {
        drawRect(brush = bgBrush)
        if (glow != null) drawCircle(brush = glow, radius = r, center = c)
        if (halo != null) drawPath(ribbon, color = Color(0x459333EA), style = halo)
        drawPath(ribbon, color = Color(0x70E879F9), style = line)
    }
}

private fun buildBlueStreak(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF030B24), Color(0xFF020718), Color(0xFF031030)),
    )
    val strokeW = (w * 0.012f).coerceAtLeast(2f)
    val beams = listOf(0.08f, 0.24f, 0.76f, 0.92f).mapIndexed { idx, xFrac ->
        val x = w * xFrac
        val topAlpha = if (idx == 0 || idx == 3) 0.55f else 0.28f
        val brush = Brush.verticalGradient(
            colors = listOf(
                Color(0xFF38BDF8).copy(alpha = topAlpha),
                Color(0xFF0A84FF).copy(alpha = topAlpha * 0.4f),
                Color.Transparent,
            )
        )
        Triple(Offset(x, 0f), Offset(x, h * 0.58f), brush)
    }
    val c = Offset(w * 0.5f, h * 0.92f)
    val r = w * 0.85f
    val glow = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x550EA5E9), Color(0x1E2563EB), Color.Transparent),
        center = c,
        radius = r,
    )
    return {
        drawRect(brush = bgBrush)
        beams.forEach { (start, end, brush) ->
            drawLine(brush = brush, start = start, end = end, strokeWidth = strokeW, cap = StrokeCap.Round)
        }
        if (glow != null) drawCircle(brush = glow, radius = r, center = c)
    }
}

private fun buildFocusRingBackdrop(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val c = Offset(w * 0.5f, h * 0.56f)
    val r = w * 0.72f
    val glow = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x2864748B), Color(0x0D334155), Color.Transparent),
        center = c,
        radius = r,
    )
    return {
        drawRect(color = Color(0xFF06070A))
        if (glow != null) drawCircle(brush = glow, radius = r, center = c)
    }
}

private fun buildPurpleValley(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF231850), Color(0xFF17103A), Color(0xFF0C0822)),
    )
    val c = Offset(w * 0.5f, h * 0.44f)
    val r = w * 0.75f
    val glow = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x558B5CF6), Color(0x206366F1), Color.Transparent),
        center = c,
        radius = r,
    )
    val valley1 = Path().apply {
        moveTo(0f, h * 0.62f)
        lineTo(w * 0.25f, h * 0.55f)
        lineTo(w * 0.52f, h * 0.61f)
        lineTo(w * 0.80f, h * 0.52f)
        lineTo(w, h * 0.58f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val valley2 = Path().apply {
        moveTo(0f, h * 0.74f)
        lineTo(w * 0.30f, h * 0.66f)
        lineTo(w * 0.58f, h * 0.73f)
        lineTo(w * 0.84f, h * 0.65f)
        lineTo(w, h * 0.72f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val valley3 = Path().apply {
        moveTo(0f, h * 0.84f)
        lineTo(w * 0.38f, h * 0.78f)
        lineTo(w * 0.72f, h * 0.84f)
        lineTo(w, h * 0.79f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    return {
        drawRect(brush = bgBrush)
        if (glow != null) drawCircle(brush = glow, radius = r, center = c)
        drawPath(valley1, color = Color(0xFF312466))
        drawPath(valley2, color = Color(0xFF22174B))
        drawPath(valley3, color = Color(0xFF140D32))
    }
}

private fun buildTealCircuit(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF020B0E), Color(0xFF01080B), Color(0xFF03141A)),
    )
    val c = Offset(w * 0.82f, h * 0.14f)
    val r = w * 0.65f
    val glow = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x3806B6D4), Color.Transparent),
        center = c,
        radius = r,
    )
    val traceStroke = Stroke(width = (w * 0.004f).coerceAtLeast(1.5f), cap = StrokeCap.Round)
    val traceColor = Color(0x3A22D3EE)
    val nodeColor = Color(0x8822D3EE)
    val nodeCenter = Offset(w * 0.88f, h * 0.14f)
    val nodeRadius = (w * 0.009f).coerceAtLeast(2.5f)
    val p1 = Path().apply {
        moveTo(w * 0.45f, 0f)
        lineTo(w * 0.45f, h * 0.09f)
        lineTo(w * 0.58f, h * 0.14f)
        lineTo(w * 0.88f, h * 0.14f)
    }
    val p2 = Path().apply {
        moveTo(w * 0.72f, 0f)
        lineTo(w * 0.72f, h * 0.06f)
        lineTo(w * 0.85f, h * 0.09f)
        lineTo(w, h * 0.09f)
    }
    val waves = (0..3).map { i ->
        val yBase = h * (0.76f + i * 0.055f)
        Path().apply {
            moveTo(0f, yBase)
            cubicTo(w * 0.25f, yBase - h * 0.03f, w * 0.65f, yBase + h * 0.03f, w, yBase - h * 0.02f)
        }
    }
    return {
        drawRect(brush = bgBrush)
        if (glow != null) drawCircle(brush = glow, radius = r, center = c)
        drawPath(p1, color = traceColor, style = traceStroke)
        drawCircle(nodeColor, radius = nodeRadius, center = nodeCenter)
        drawPath(p2, color = traceColor, style = traceStroke)
        waves.forEach { drawPath(it, color = Color(0x2406B6D4), style = traceStroke) }
    }
}

private fun buildGoldWave(w: Float, h: Float, lowRam: Boolean): DrawScope.() -> Unit {
    val c1 = Offset(w * 0.78f, h * 0.16f)
    val r1 = w * 0.80f
    val glow1 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x45D4AF37), Color(0x16B45309), Color.Transparent),
        center = c1,
        radius = r1,
    )
    val c2 = Offset(w * 0.22f, h * 0.86f)
    val r2 = w * 0.82f
    val glow2 = if (lowRam) null else Brush.radialGradient(
        colors = listOf(Color(0x40F59E0B), Color.Transparent),
        center = c2,
        radius = r2,
    )
    val silk1 = Path().apply {
        moveTo(-w * 0.1f, h * 0.28f)
        cubicTo(w * 0.30f, h * 0.12f, w * 0.72f, h * 0.32f, w * 1.12f, h * 0.10f)
    }
    val silk2 = Path().apply {
        moveTo(-w * 0.1f, h * 0.82f)
        cubicTo(w * 0.32f, h * 0.94f, w * 0.70f, h * 0.72f, w * 1.12f, h * 0.88f)
    }
    val halo1 = if (lowRam) null else Stroke(width = w * 0.06f, cap = StrokeCap.Round)
    val line1 = Stroke(width = w * 0.007f, cap = StrokeCap.Round)
    val halo2 = if (lowRam) null else Stroke(width = w * 0.08f, cap = StrokeCap.Round)
    val line2 = Stroke(width = w * 0.008f, cap = StrokeCap.Round)
    return {
        drawRect(color = Color(0xFF030200))
        if (glow1 != null) drawCircle(brush = glow1, radius = r1, center = c1)
        if (glow2 != null) drawCircle(brush = glow2, radius = r2, center = c2)
        if (halo1 != null) drawPath(silk1, color = Color(0x28D4AF37), style = halo1)
        drawPath(silk1, color = Color(0xAAFDE68A), style = line1)
        if (halo2 != null) drawPath(silk2, color = Color(0x30F59E0B), style = halo2)
        drawPath(silk2, color = Color(0x99D4AF37), style = line2)
    }
}

/**
 * Crisp miniature Compose preview card rendered in Settings theme gallery.
 */
@Composable
fun ThemeMiniPreview(
    preset: AppThemePreset,
    modifier: Modifier = Modifier,
) {
    val style = remember(preset) { ThemeEngine.styleFor(preset) }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(style.background)
            .border(1.dp, style.cardBorder.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
    ) {
        ThemeCanvasBackdrop(
            preset = preset,
            modifier = Modifier.fillMaxSize(),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar icons + Yapılandırma title
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(style.cardBackground)
                            .border(0.6.dp, style.cardBorder, CircleShape)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(3) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(style.cardBackground)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = "Yapılandırma",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                )
            }

            // Mini status card + group tabs
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(style.cardBackground)
                        .border(0.7.dp, style.cardBorder, RoundedCornerShape(7.dp))
                        .padding(horizontal = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(style.primary)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.72f))
                    )
                }

                // Mini Tab Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(CircleShape)
                        .background(style.tabBarBackground)
                        .border(0.6.dp, style.tabBarBorder, CircleShape)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(style.activeTabFill)
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                    )
                }

                // Mini Speed Test Card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(style.cardBackground)
                        .border(0.8.dp, style.cardBorder, RoundedCornerShape(8.dp))
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (style.speedTestLayout) {
                        SpeedTestLayout.CENTERED_FOCUS, SpeedTestLayout.CENTERED_VALLEY -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(style.goInnerBg)
                                        .border(1.3.dp, style.goRingBorder, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "GO",
                                        fontSize = 6.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    repeat(3) {
                                        Box(
                                            modifier = Modifier
                                                .width(18.dp)
                                                .height(4.dp)
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = 0.35f))
                                        )
                                    }
                                }
                            }
                        }

                        SpeedTestLayout.STANDARD -> {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val goShape = if (style.goShape == GoButtonShape.ROUNDED_SQUARE) {
                                    RoundedCornerShape(6.dp)
                                } else {
                                    CircleShape
                                }
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(goShape)
                                        .background(style.goInnerBg)
                                        .border(1.4.dp, style.goRingBorder, goShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "GO",
                                        fontSize = 6.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    repeat(3) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(22.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(style.metricBoxBackground)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Mini bottom bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
                    .clip(CircleShape)
                    .background(style.bottomBarBg)
                    .border(0.7.dp, style.bottomBarBorder, CircleShape)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.45f))
                )
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(style.fabColor)
                )
            }
        }
    }
}
