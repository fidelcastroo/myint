package com.myintplus.ui.mobile.compose

import android.app.Activity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myintplus.AppConfig
import com.myintplus.handler.AppNotificationManager
import com.myintplus.handler.MmkvManager
import com.myintplus.util.DevicePerformanceUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// iOS AMOLED & Semantic Palette Tokens
val IosBlue = Color(0xFF0A84FF)
val IosGreen = Color(0xFF30D158)
val IosRed = Color(0xFFFF453A)
val IosOrange = Color(0xFFFF9F0A)
val IosPurple = Color(0xFFBF5AF2)
val IosTeal = Color(0xFF64D2FF)
val IosYellow = Color(0xFFFFD60A)
val IosIndigo = Color(0xFF5E5CE6)
val IosGray = Color(0xFF8E8E93)
val IosCardDark = Color(0xFF141416)
val IosCardElevatedDark = Color(0xFF1E1E22)
val IosSeparatorDark = Color(0xFF222226)

private fun buildColorScheme(style: ThemeUiStyle) = darkColorScheme(
    primary = style.primary,
    onPrimary = style.onPrimary,
    primaryContainer = style.cardBackground,
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = style.secondary,
    onSecondary = style.onPrimary,
    secondaryContainer = style.secondary.copy(alpha = 0.16f),
    onSecondaryContainer = style.secondary,
    tertiary = style.tertiary,
    onTertiary = Color(0xFF000000),
    tertiaryContainer = style.tertiary.copy(alpha = 0.18f),
    onTertiaryContainer = Color(0xFFE0F2FE),
    error = IosRed,
    errorContainer = Color(0xFF4A1412),
    onError = Color(0xFFFFFFFF),
    onErrorContainer = Color(0xFFFFDAD6),
    background = style.background,
    onBackground = Color(0xFFFFFFFF),
    surface = style.background,
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = style.cardBackground,
    onSurfaceVariant = IosGray,
    outline = style.cardBorder,
    outlineVariant = style.cardBorder.copy(alpha = 0.72f),
    inverseSurface = Color(0xFFFFFFFF),
    inverseOnSurface = Color(0xFF000000),
    inversePrimary = style.primary,
    scrim = Color(0xFF000000),
    surfaceTint = style.primary,
    surfaceContainerLowest = style.background,
    surfaceContainerLow = style.cardBackground,
    surfaceContainer = style.cardBackground,
    surfaceContainerHigh = style.cardElevated,
    surfaceContainerHighest = Color(0xFF2C2C2E),
)

// Semantic Colors
val colorPing = IosGreen
val colorPingRed = IosRed
val colorConfigType = IosGray
val colorFabActive = IosBlue
val colorFabInactiveLight = Color(0xFF007AFF)
val colorFabInactiveDark = IosBlue
val dividerColorLight = Color(0xFFC6C6C8)
val dividerColorDark = IosSeparatorDark

object ThemeManager {
    private val _themeMode = MutableStateFlow("2")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _dynamicColorEnabled = MutableStateFlow(false)
    val dynamicColorEnabled: StateFlow<Boolean> = _dynamicColorEnabled.asStateFlow()

    fun setThemeMode(mode: String) {
        MmkvManager.encodeSettings(AppConfig.PREF_UI_MODE_NIGHT, "2")
        _themeMode.value = "2"
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        MmkvManager.encodeSettings(AppConfig.PREF_DYNAMIC_COLOR, false)
        _dynamicColorEnabled.value = false
    }

    fun refresh() {
        MmkvManager.encodeSettings(AppConfig.PREF_UI_MODE_NIGHT, "2")
        MmkvManager.encodeSettings(AppConfig.PREF_DYNAMIC_COLOR, false)
        _themeMode.value = "2"
        _dynamicColorEnabled.value = false
        ThemeEngine.syncFromCloud()
    }
}

@Composable
fun resolveDarkTheme(): Boolean = true

val LocalDarkTheme = compositionLocalOf { true }
val LocalLowRamDevice = compositionLocalOf { false }

@Composable
fun AppTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val selectedPreset by ThemeEngine.selectedTheme.collectAsStateWithLifecycle()
    val themeStyle = remember(selectedPreset) { ThemeEngine.styleFor(selectedPreset) }
    val colorScheme = remember(themeStyle) { buildColorScheme(themeStyle) }
    val context = LocalContext.current
    val isLowRam = remember(context) { DevicePerformanceUtil.isLowRamDevice(context) }
    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(view) {
            val activity = view.context as? Activity ?: return@LaunchedEffect
            if (activity.isFinishing || activity.isDestroyed || !view.isAttachedToWindow) {
                return@LaunchedEffect
            }
            val window = activity.window ?: return@LaunchedEffect
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    CompositionLocalProvider(
        LocalDarkTheme provides true,
        LocalLowRamDevice provides isLowRam,
        LocalMyintThemeStyle provides themeStyle,
        LocalAppNotification provides AppNotificationManager
    ) {
        MaterialTheme(
            colorScheme = colorScheme
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                AppNotificationBridge()
                content()
            }
        }
    }
}
