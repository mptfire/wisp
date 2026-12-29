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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

/**
 * Bounded on-disk LRU cache (180 MB) for public, immutable VOD video playback.
 * Live streams, HLS manifests/keys, signed/query-parameterized URLs, and
 * private-context media (DMs/groups) explicitly bypass disk caching.
 */
@OptIn(UnstableApi::class)
object VideoCache {
    private const val TAG = "VideoCache"
    private const val MAX_CACHE_BYTES = 180L * 1024L * 1024L

    @Volatile private var cacheInstance: SimpleCache? = null
    @Volatile private var initFailed = false

    fun isHlsMedia(url: String, mime: String? = null): Boolean {
        val m = mime?.trim()?.lowercase()
        if (m != null && (m.contains("mpegurl") || m.contains("vnd.apple.mpegurl"))) {
            return true
        }
        val path = url.trim().toHttpUrlOrNull()?.encodedPath?.lowercase()
            ?: url.trim().substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".m3u")
    }

    /**
     * Allow on-disk caching only for clean, non-live, non-HLS public HTTP(S) URLs
     * without query tokens/signatures or embedded credentials, and only when the
     * caller surface permits disk caching (e.g. false in DMs and private groups).
     */
    fun isCacheEligible(
        url: String,
        mime: String? = null,
        isLiveStream: Boolean = false,
        allowDiskCache: Boolean = true
    ): Boolean {
        if (!allowDiskCache || isLiveStream || isHlsMedia(url, mime)) return false
        val parsed = url.trim().toHttpUrlOrNull() ?: return false
        val scheme = parsed.scheme.lowercase()
        if (scheme != "http" && scheme != "https") return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        if (parsed.encodedQuery != null) return false
        return true
    }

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

    /** Pre-initialize the SimpleCache SQLite index on a background IO thread at app startup. */
    fun prewarm(context: Context) {
        getOrCreate(context)
    }

    fun buildDataSourceFactory(context: Context, upstream: DataSource.Factory): DataSource.Factory {
        val cache = getOrCreate(context) ?: return upstream
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * Releases the active cache instance and schedules deletion of cached media bytes
     * and Media3's SQLite cache index from disk (used on logout and account switch).
     * Atomically renames the cache directory before deleting on a daemon IO thread so
     * callers are never blocked on deleting up to 180 MB of cached segments.
     */
    fun clear(context: Context) {
        val appContext = context.applicationContext
        val dirToDelete: File?
        synchronized(this) {
            val active = cacheInstance
            cacheInstance = null
            initFailed = false
            runCatching { active?.release() }

            val dir = File(appContext.cacheDir, "video_cache")
            val trashDir = File(appContext.cacheDir, "video_cache_deleting_${System.nanoTime()}")
            dirToDelete = if (dir.exists() && dir.renameTo(trashDir)) {
                trashDir
            } else {
                if (dir.exists()) {
                    runCatching {
                        val dbProvider = StandaloneDatabaseProvider(appContext)
                        try {
                            SimpleCache.delete(dir, dbProvider)
                        } finally {
                            dbProvider.close()
                        }
                    }
                    runCatching { dir.deleteRecursively() }
                }
                null
            }
            runCatching {
                appContext.databaseList()
                    ?.filter { it.startsWith("exoplayer_internal") }
                    ?.forEach { dbName -> appContext.deleteDatabase(dbName) }
            }
        }

        val staleTrash = appContext.cacheDir.listFiles { f ->
            f.isDirectory && f.name.startsWith("video_cache_deleting_")
        }?.toList().orEmpty()
        val targets = (listOfNotNull(dirToDelete) + staleTrash).distinct()
        if (targets.isNotEmpty()) {
            Thread({
                targets.forEach { target -> runCatching { target.deleteRecursively() } }
            }, "video-cache-wipe").apply {
                isDaemon = true
                start()
            }
        }
    }
}
