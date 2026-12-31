package com.myintplus

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import androidx.work.Configuration
import androidx.work.WorkManager
import coil3.SingletonImageLoader
import com.myintplus.AppConfig.ANG_PACKAGE
import com.myintplus.handler.AppLocaleManager
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsManager
import com.myintplus.security.SecurityVault
import com.myintplus.ui.mobile.compose.ThemeManager
import com.myintplus.util.AppIconFetcher

class AngApplication : Application() {
    companion object {
        lateinit var application: AngApplication
    }

    /**
     * Attaches the base context to the application.
     * @param base The base context.
     */
    override fun attachBaseContext(base: Context?) {
        // AppCompat reads the system locale from this context on Android 12 and earlier.
        super.attachBaseContext(base)
        application = this
    }

    private val workManagerConfiguration: Configuration = Configuration.Builder()
        .setDefaultProcessName("${ANG_PACKAGE}:bg")
        .build()

    /**
     * Initializes the application.
     */
    override fun onCreate() {
        super.onCreate()

        SecurityVault.init(this)

        MmkvManager.initialize(this)

        AppLocaleManager.initialize(this)

        // Initialize WorkManager with the custom configuration
        WorkManager.initialize(this, workManagerConfiguration)

        // Ensure critical preference defaults are present in MMKV early
        SettingsManager.initApp(this)

        // Initialize theme state from MMKV
        ThemeManager.refresh()
        com.myintplus.handler.MmkvManager.refreshFavoriteServerKeys()
        com.myintplus.handler.AutoReconnectController.register(this)
        com.myintplus.handler.SeasonalLauncherIconSync.scheduleNextBoundary(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            clearTransientCaches()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        clearTransientCaches()
    }

    private fun clearTransientCaches() {
        runCatching { AppIconFetcher.clearCache() }
        runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
    }
}
