package com.myintplus.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import com.myintplus.AppConfig

class AppIconFetcher(
    private val packageName: String,
    private val context: Context
) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        iconCache.get(packageName)?.takeIf { !it.isRecycled }?.let { cached ->
            return ImageFetchResult(
                image = cached.asImage(),
                isSampled = true,
                dataSource = DataSource.MEMORY_CACHE
            )
        }

        val drawable = try {
            if (packageName == AppConfig.UNIDENTIFIED_PACKAGE) {
                context.getDrawable(android.R.drawable.ic_menu_help)
                    ?: context.getDrawable(android.R.drawable.sym_def_app_icon)
            } else {
                context.packageManager.getApplicationIcon(packageName)
            }
        } catch (_: Exception) {
            null
        } ?: return null

        val bitmap = Bitmap.createBitmap(THUMBNAIL_PX, THUMBNAIL_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, THUMBNAIL_PX, THUMBNAIL_PX)
        drawable.draw(canvas)
        iconCache.put(packageName, bitmap)

        return ImageFetchResult(
            image = bitmap.asImage(),
            isSampled = true,
            dataSource = DataSource.DISK
        )
    }

    class Factory(private val context: Context) : Fetcher.Factory<Any> {
        override fun create(data: Any, options: Options, imageLoader: ImageLoader): Fetcher? {
            val dataString = data.toString()

            if (dataString.startsWith("appicon:")) {
                val pkg = dataString.substringAfter("appicon:")
                return AppIconFetcher(pkg, context.applicationContext)
            }
            return null
        }
    }

    companion object {
        const val THUMBNAIL_PX = 96
        private const val MAX_CACHE_KB = 4 * 1024

        private val iconCache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.byteCount / 1024).coerceAtLeast(1)
        }

        fun clearCache() {
            iconCache.evictAll()
        }
    }
}
