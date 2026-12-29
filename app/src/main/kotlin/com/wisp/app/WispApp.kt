package com.wisp.app

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ImageResult
import coil3.video.VideoFrameDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.wisp.app.db.WispObjectBox
import com.wisp.app.nostr.BlossomUri
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.TorManager
import com.wisp.app.repo.BlockClockRepository
import com.wisp.app.repo.BlossomRepository
import com.wisp.app.repo.BlossomUriResolver
import com.wisp.app.repo.DiagnosticLogger
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.TorPreferences
import com.wisp.app.repo.ZapSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.util.concurrent.TimeUnit

class WispApp : Application(), SingletonImageLoader.Factory {

    @Volatile private var cachedBlossomBaseClient: OkHttpClient? = null
    @Volatile private var cachedBlossomResolverClient: OkHttpClient? = null
    @Volatile private var blossomResolver: BlossomUriResolver? = null

    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
        DiagnosticLogger.init(this)
        TorPreferences.init(this)
        if (TorPreferences.isEnabled()) {
            TorManager.init()
            // Fail-closed BEFORE any repo init can touch the network: every client
            // built from here on routes to a dead SOCKS port until Tor bootstraps.
            HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Pending)
            MainScope().launch {
                TorManager.start()?.let {
                    HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Ready(it))
                }
            }
        }
        WispObjectBox.init(this)
        MainScope().launch(Dispatchers.IO) {
            ZapSender.init(applicationContext)
            com.wisp.app.relay.VideoCache.prewarm(applicationContext)
        }
        BlockClockRepository.init(applicationContext)
        BlockClockRepository.prewarmDeferred(MainScope())
        com.wisp.app.ui.component.PipController.initMuteFromPrefs(applicationContext)
    }

    override fun newImageLoader(context: android.content.Context): ImageLoader {
        // Resolves BUD-10 `blossom:` URIs before the network fetcher sees the
        // request. One KeyRepository, read per resolution, so the account
        // switcher is picked up without rebuilding the loader.
        val keyRepo = KeyRepository(context)
        val resolver = BlossomUriResolver(
            // Hoist the timeout-configured client and rebuild only when HttpClientFactory rotates (e.g. Tor toggle).
            httpClient = {
                val base = HttpClientFactory.getImageClient()
                val cached = cachedBlossomResolverClient
                if (cached != null && base === cachedBlossomBaseClient) {
                    cached
                } else {
                    synchronized(this) {
                        val currentBase = HttpClientFactory.getImageClient()
                        val existing = cachedBlossomResolverClient
                        if (existing != null && currentBase === cachedBlossomBaseClient) {
                            existing
                        } else {
                            currentBase.newBuilder()
                                .connectTimeout(6, TimeUnit.SECONDS)
                                .callTimeout(20, TimeUnit.SECONDS)
                                .build()
                                .also {
                                    cachedBlossomBaseClient = currentBase
                                    cachedBlossomResolverClient = it
                                }
                        }
                    }
                }
            },
            accountServers = {
                BlossomRepository.readServersFromPrefs(context, keyRepo.getPubkeyHex())
            },
            cacheDir = context.cacheDir.resolve("blossom_verified"),
        ).also { blossomResolver = it }
        return ImageLoader.Builder(context)
            .components {
                add(AnimatedImageDecoder.Factory())
                add(VideoFrameDecoder.Factory())
                // Coil3's NetworkFetcher.Factory caches callFactory via kotlin.Lazy once per
                // process. Wrap in a delegating okhttp3.Call.Factory so every image request
                // resolves the live HttpClientFactory.getImageClient() across Tor toggles
                // instead of hitting a shut-down pre-toggle OkHttpClient.
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = {
                            okhttp3.Call.Factory { request ->
                                HttpClientFactory.getImageClient().newCall(request)
                            }
                        }
                    )
                )
                add(BlossomUriInterceptor(resolver))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, percent = 0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(180L * 1024L * 1024L)
                    .build()
            }
            .build()
    }

    companion object {
        fun clearImageAndMediaCaches(context: android.content.Context) {
            runCatching {
                val loader = SingletonImageLoader.get(context)
                loader.memoryCache?.clear()
                loader.diskCache?.clear()
            }
            (context.applicationContext as? WispApp)?.blossomResolver?.clearCache()
            runCatching {
                context.cacheDir.resolve("blossom_verified").deleteRecursively()
            }
        }
    }

    /** Rewrites `blossom:` model strings to their locally verified cached File; every other request passes through. */
    private class BlossomUriInterceptor(private val resolver: BlossomUriResolver) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val data = chain.request.data as? String
            if (data == null || !data.startsWith(BlossomUri.SCHEME, ignoreCase = true)) {
                return chain.proceed()
            }
            val verifiedFile = resolver.resolve(data)
                // No server answered — proceed and let the fetch fail as a normal image error.
                ?: return chain.proceed()
            return chain.withRequest(chain.request.newBuilder().data(verifiedFile).build()).proceed()
        }
    }
}
