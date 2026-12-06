package com.ledger.app.service

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File

/**
 * Isolated Coil cache for public Service Marketplace thumbnails.
 * It does not change the app-wide Coil cache used by property and other images.
 */
object ServiceMarketplaceImageLoader {
    private const val DISK_CACHE_MAX_BYTES = 100L * 1024L * 1024L
    private const val MEMORY_CACHE_MAX_PERCENT = 0.10

    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: Context): ImageLoader {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }
    }

    private fun create(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder(context)
                    .maxSizePercent(MEMORY_CACHE_MAX_PERCENT)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(context.cacheDir, "service_marketplace_images"))
                    .maxSizeBytes(DISK_CACHE_MAX_BYTES)
                    .build()
            }
            .build()
}
