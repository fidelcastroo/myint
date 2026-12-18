package com.myintplus.handler

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.myintplus.AngApplication
import com.myintplus.AppConfig

enum class MtuPreset(val key: String) {
    AUTO("auto"),
    COMPATIBLE("compatible"),
    STANDARD("standard"),
    HIGH("high"),
    CUSTOM("custom");

    companion object {
        fun fromKey(raw: String?): MtuPreset? =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) }
    }
}

object MtuResolver {

    fun getSelectedPreset(): MtuPreset {
        val storedKey = MmkvManager.decodeSettingsString(AppConfig.PREF_VPN_MTU_PRESET)
        val legacyValue = MmkvManager.decodeSettingsString(AppConfig.PREF_VPN_MTU)
        return resolvePreset(storedKey, legacyValue)
    }

    fun getCustomMtu(): Int {
        val customStored = MmkvManager.decodeSettingsString(AppConfig.PREF_VPN_MTU_CUSTOM)
            ?.trim()
            ?.toIntOrNull()
        if (customStored != null) {
            return clampCustomMtu(customStored)
        }
        val legacyStored = MmkvManager.decodeSettingsString(AppConfig.PREF_VPN_MTU)
            ?.trim()
            ?.toIntOrNull()
        return clampCustomMtu(legacyStored)
    }

    fun savePreset(preset: MtuPreset) {
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_MTU_PRESET, preset.key)
        val syncedNumeric = when (preset) {
            MtuPreset.AUTO -> resolveEffectiveMtu(preset = MtuPreset.AUTO)
            MtuPreset.COMPATIBLE -> AppConfig.VPN_MTU_COMPATIBLE
            MtuPreset.STANDARD -> AppConfig.VPN_MTU_STANDARD
            MtuPreset.HIGH -> AppConfig.VPN_MTU_HIGH
            MtuPreset.CUSTOM -> getCustomMtu()
        }
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_MTU, syncedNumeric.toString())
    }

    fun saveCustomMtu(mtu: Int): Int {
        val clamped = clampCustomMtu(mtu)
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_MTU_CUSTOM, clamped.toString())
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_MTU_PRESET, MtuPreset.CUSTOM.key)
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_MTU, clamped.toString())
        return clamped
    }

    fun resolveEffectiveMtu(
        context: Context? = null,
        preset: MtuPreset = getSelectedPreset(),
        customMtu: Int = getCustomMtu(),
    ): Int {
        return when (preset) {
            MtuPreset.AUTO -> resolveAutoMtu(context)
            MtuPreset.COMPATIBLE -> AppConfig.VPN_MTU_COMPATIBLE
            MtuPreset.STANDARD -> AppConfig.VPN_MTU_STANDARD
            MtuPreset.HIGH -> AppConfig.VPN_MTU_HIGH
            MtuPreset.CUSTOM -> clampCustomMtu(customMtu)
        }
    }

    fun migrateLegacyMtuIfNeeded() {
        val storedKey = MmkvManager.decodeSettingsString(AppConfig.PREF_VPN_MTU_PRESET)
        if (!storedKey.isNullOrBlank() && MtuPreset.fromKey(storedKey) != null) {
            if (MmkvManager.decodeSettingsString(AppConfig.PREF_VPN_MTU_CUSTOM).isNullOrBlank()) {
                MmkvManager.encodeSettings(
                    AppConfig.PREF_VPN_MTU_CUSTOM,
                    AppConfig.VPN_MTU_STANDARD.toString()
                )
            }
            return
        }
        val legacyValue = MmkvManager.decodeSettingsString(AppConfig.PREF_VPN_MTU)
        val migratedPreset = resolvePreset(null, legacyValue)
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_MTU_PRESET, migratedPreset.key)
        val customSeed = if (migratedPreset == MtuPreset.CUSTOM) {
            clampCustomMtu(legacyValue?.trim()?.toIntOrNull())
        } else {
            AppConfig.VPN_MTU_STANDARD
        }
        MmkvManager.encodeSettings(AppConfig.PREF_VPN_MTU_CUSTOM, customSeed.toString())
    }

    internal fun resolvePreset(presetKey: String?, legacyMtuString: String?): MtuPreset {
        MtuPreset.fromKey(presetKey)?.let { return it }
        return when (val legacy = legacyMtuString?.trim()?.toIntOrNull()) {
            AppConfig.VPN_MTU_COMPATIBLE -> MtuPreset.COMPATIBLE
            AppConfig.VPN_MTU_HIGH -> MtuPreset.HIGH
            null, AppConfig.VPN_MTU_STANDARD -> MtuPreset.STANDARD
            in AppConfig.VPN_MTU_MIN..AppConfig.VPN_MTU_MAX -> MtuPreset.CUSTOM
            else -> MtuPreset.STANDARD
        }
    }

    internal fun clampCustomMtu(value: Int?): Int {
        return (value ?: AppConfig.VPN_MTU_STANDARD)
            .coerceIn(AppConfig.VPN_MTU_MIN, AppConfig.VPN_MTU_MAX)
    }

    internal fun resolveAutoMtuForTransports(
        hasWifiOrEthernet: Boolean,
        hasCellular: Boolean,
    ): Int {
        return when {
            hasWifiOrEthernet -> AppConfig.VPN_MTU_AUTO_WIFI
            hasCellular -> AppConfig.VPN_MTU_AUTO_CELLULAR
            else -> AppConfig.VPN_MTU_STANDARD
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveAutoMtu(context: Context?): Int {
        val appContext = context?.applicationContext ?: runCatching { AngApplication.application }.getOrNull()
        val cm = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return AppConfig.VPN_MTU_STANDARD

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (activeCaps != null && !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                val hasWifiOrEth = activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val hasCellular = activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                if (hasWifiOrEth || hasCellular) {
                    return resolveAutoMtuForTransports(hasWifiOrEth, hasCellular)
                }
            }

            // When VPN is active, activeNetwork is the VPN network; inspect underlying physical networks.
            var anyWifiOrEth = false
            var anyCellular = false
            cm.allNetworks.forEach { network ->
                val caps = cm.getNetworkCapabilities(network) ?: return@forEach
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@forEach
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@forEach
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                ) {
                    anyWifiOrEth = true
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    anyCellular = true
                }
            }
            if (anyWifiOrEth || anyCellular) {
                return resolveAutoMtuForTransports(anyWifiOrEth, anyCellular)
            }

            if (activeCaps != null) {
                val hasWifiOrEth = activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val hasCellular = activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                return resolveAutoMtuForTransports(hasWifiOrEth, hasCellular)
            }
            return AppConfig.VPN_MTU_STANDARD
        }

        val info = cm.activeNetworkInfo ?: return AppConfig.VPN_MTU_STANDARD
        val isWifiOrEth = info.type == ConnectivityManager.TYPE_WIFI ||
            info.type == ConnectivityManager.TYPE_ETHERNET
        val isCellular = info.type == ConnectivityManager.TYPE_MOBILE
        return resolveAutoMtuForTransports(isWifiOrEth, isCellular)
    }
}
