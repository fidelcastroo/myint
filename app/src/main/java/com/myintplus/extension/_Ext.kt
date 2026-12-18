package com.myintplus.extension

import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.myintplus.enums.EConfigType
import java.io.Serializable
import java.net.URI
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

const val THRESHOLD = 1000L
const val DIVISOR = 1024.0

/**
 * Converts a Long value to a speed string.
 *
 * @return The speed string.
 */
fun Long.toSpeedString(): String = this.toTrafficString() + "/s"

/**
 * Converts a Long value to a traffic string.
 *
 * @return The traffic string.
 */
fun Long.toTrafficString(): String {
    val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
    var size = this.toDouble()
    var unitIndex = 0
    while (size >= THRESHOLD && unitIndex < units.size - 1) {
        size /= DIVISOR
        unitIndex++
    }
    return String.format(Locale.getDefault(), "%.1f %s", size, units[unitIndex])
}

/**
 * Formats accumulated byte usage into a Turkish KB/MB/GB string for quota display.
 */
fun Long.toQuotaUsageString(): String {
    val bytes = this.coerceAtLeast(0L)
    if (bytes == 0L) return "0 KB"
    val trLocale = Locale.forLanguageTag("tr")
    return when {
        bytes < 1024L * 1024L -> {
            val kb = bytes / 1024.0
            String.format(trLocale, "%.0f KB", kb.coerceAtLeast(1.0))
        }

        bytes < 1024L * 1024L * 1024L -> {
            val mb = bytes / (1024.0 * 1024.0)
            String.format(trLocale, "%.1f MB", mb)
        }

        else -> {
            val gb = bytes / (1024.0 * 1024.0 * 1024.0)
            String.format(trLocale, "%.2f GB", gb)
        }
    }
}

/**
 * Formats quota or remaining byte amounts using compact Turkish decimal notation (e.g. 37,6 GB).
 */
fun Long.toQuotaCompactString(): String {
    val bytes = this.coerceAtLeast(0L)
    if (bytes == 0L) return "0 GB"
    val trLocale = Locale.forLanguageTag("tr")
    val gbThreshold = 1024L * 1024L * 1024L
    if (bytes >= gbThreshold) {
        val gb = bytes / gbThreshold.toDouble()
        return String.format(trLocale, "%.1f GB", gb)
    }
    return bytes.toQuotaUsageString()
}

/**
 * Formats an assigned quota byte total into a clean label like "50 GB" or "15,5 GB".
 */
fun Long.toQuotaPlanGbString(): String {
    val bytes = this.coerceAtLeast(0L)
    val gbDivisor = 1024.0 * 1024.0 * 1024.0
    val gb = bytes / gbDivisor
    val roundedInt = kotlin.math.round(gb)
    val trLocale = Locale.forLanguageTag("tr")
    return if (kotlin.math.abs(gb - roundedInt) < 0.05) {
        "${roundedInt.toLong()} GB"
    } else {
        String.format(trLocale, "%.1f GB", gb)
    }
}

val URI.idnHost: String
    get() = host?.replace("[", "")?.replace("]", "").orEmpty()

/**
 * Retrieves a serializable object from the Bundle.
 *
 * @param key The key of the serializable object.
 * @return The serializable object, or null if not found.
 */
inline fun <reified T : Serializable> Bundle.serializable(key: String): T? = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> getSerializable(key, T::class.java)
    else -> @Suppress("DEPRECATION") getSerializable(key) as? T
}

/**
 * Retrieves a serializable object from the Intent.
 *
 * @param key The key of the serializable object.
 * @return The serializable object, or null if not found.
 */
inline fun <reified T : Serializable> Intent.serializable(key: String): T? = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> getSerializableExtra(key, T::class.java)
    else -> @Suppress("DEPRECATION") getSerializableExtra(key) as? T
}

/**
 * Checks if the config type is a group type (PolicyGroup or ProxyChain).
 *
 * @return True if the config type is PolicyGroup or ProxyChain, false otherwise.
 */
fun EConfigType.isGroupType(): Boolean {
    return this == EConfigType.POLICYGROUP || this == EConfigType.PROXYCHAIN
}

/**
 * Checks if the config type is a complex type (Custom, PolicyGroup, or ProxyChain).
 *
 * @return True if the config type is Custom, CustomOutbound, PolicyGroup, or ProxyChain, false otherwise.
 */
fun EConfigType.isComplexType(): Boolean {
    return this == EConfigType.CUSTOM_OUTBOUND || this == EConfigType.CUSTOM || this == EConfigType.POLICYGROUP || this == EConfigType.PROXYCHAIN
}

/**
 * Shorthand for delay with Int milliseconds using Duration to avoid legacy Long overload warning.
 */
suspend fun delay(millis: Int) {
    kotlinx.coroutines.delay(millis.toLong().milliseconds)
}

/**
 * Shorthand for delay with Long milliseconds using Duration to avoid legacy Long overload warning.
 */
suspend fun delay(millis: Long) {
    kotlinx.coroutines.delay(millis.milliseconds)
}


