package com.wisp.app.relay

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Bounded on-disk LRU cache (180 MB) for Media3 VOD video playback so looping clips
 * and feed re-scrolls do not re-download bytes over the network.
 */
@OptIn(UnstableApi::class)
object VideoCache {
    private const val TAG = "VideoCache"
    private const val MAX_CACHE_BYTES = 180L * 1024L * 1024L

    @Volatile private var cacheInstance: SimpleCache? = null
    @Volatile private var initFailed = false

    private fun getOrCreate(context: Context): SimpleCache? {
        cacheInstance?.let { return it }
        if (initFailed) return null
        return synchronized(this) {
            cacheInstance?.let { return@synchronized it }
            if (initFailed) return@synchronized null
            try {
                val appContext = context.applicationContext
                val dir = File(appContext.cacheDir, "video_cache")
                val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
                val dbProvider = StandaloneDatabaseProvider(appContext)
                SimpleCache(dir, evictor, dbProvider).also { cacheInstance = it }
            } catch (t: Throwable) {
                initFailed = true
                try {
                    Log.w(TAG, "Video disk cache unavailable; falling back to uncached stream: ${t.message}")
                } catch (_: RuntimeException) {
                    // Ignore in pure-JVM tests without mocked android.util.Log
                }
                null
            }
        }
    }

    fun buildDataSourceFactory(context: Context, upstream: DataSource.Factory): DataSource.Factory {
        val cache = getOrCreate(context) ?: return upstream
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }
}
