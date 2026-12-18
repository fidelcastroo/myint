package com.myintplus.handler

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.LocaleManagerCompat
import androidx.core.os.ConfigurationCompat
import com.myintplus.AppConfig
import com.myintplus.enums.Language
import java.util.Locale

/**
 * Forces the application locale to Turkish ("tr") regardless of device system language.
 */
object AppLocaleManager {

    private val FIXED_LANGUAGE = Language.TURKISH
    private val FIXED_LOCALE: Locale = requireNotNull(FIXED_LANGUAGE.locale)
    private val FIXED_LOCALE_LIST = FIXED_LANGUAGE.toLocaleList()

    fun initialize(context: Context) {
        Locale.setDefault(FIXED_LOCALE)
        persistFixedLanguage()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Api33.enforceTurkish(context)
        } else {
            val currentLocales = LocaleManagerCompat.getApplicationLocales(context)
            if (currentLocales.get(0)?.language != FIXED_LOCALE.language) {
                AppCompatDelegate.setApplicationLocales(FIXED_LOCALE_LIST)
            }
        }
    }

    fun onActivityCreated(context: Context) {
        Locale.setDefault(FIXED_LOCALE)
        persistFixedLanguage()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Api33.enforceTurkish(context)
        }
        val currentLocales = AppCompatDelegate.getApplicationLocales()
        if (currentLocales.get(0)?.language != FIXED_LOCALE.language) {
            AppCompatDelegate.setApplicationLocales(FIXED_LOCALE_LIST)
        }
    }

    fun localizedContext(context: Context): Context {
        val currentLocale = ConfigurationCompat.getLocales(context.resources.configuration).get(0)
        if (currentLocale?.language == FIXED_LOCALE.language) {
            return context
        }
        val configuration = Configuration(context.resources.configuration)
        ConfigurationCompat.setLocales(configuration, FIXED_LOCALE_LIST)
        return context.createConfigurationContext(configuration)
    }

    private fun persistFixedLanguage() {
        val current = MmkvManager.decodeSettingsString(AppConfig.PREF_LANGUAGE)
        if (current != FIXED_LANGUAGE.code) {
            MmkvManager.encodeSettings(AppConfig.PREF_LANGUAGE, FIXED_LANGUAGE.code)
        }
        if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_APP_LOCALE_MIGRATED, false)) {
            MmkvManager.encodeSettings(AppConfig.PREF_APP_LOCALE_MIGRATED, true)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33 {
        fun enforceTurkish(context: Context) {
            val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
            if (localeManager.applicationLocales.get(0)?.language != FIXED_LOCALE.language) {
                localeManager.applicationLocales = LocaleList(FIXED_LOCALE)
            }
        }
    }
}
