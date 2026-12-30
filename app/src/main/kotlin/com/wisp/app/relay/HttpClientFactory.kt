package com.wisp.app.relay

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.wisp.app.nostr.SafeHttp
import okhttp3.ConnectionSpec
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object HttpClientFactory {

    /**
     * Tor proxy state for every client built here. Fail-closed: [Pending] routes
     * to a loopback port that always refuses connections (unprivileged processes
     * can't bind ports < 1024 on Android), so nothing reaches clearnet between
     * "user enabled Tor" and "Tor finished bootstrapping".
     */
    sealed interface TorSocks {
        data object Off : TorSocks
        data object Pending : TorSocks
        data class Ready(val port: Int) : TorSocks
    }

    @Volatile private var torSocks: TorSocks = TorSocks.Off

    /**
     * Increments whenever HTTP clients rotate into a usable state (Tor Ready or Tor Off)
     * so UI image loaders that failed while Tor was Pending/switching can auto-retry.
     */
    private val _clientGeneration = MutableStateFlow(0)
    val clientGeneration: StateFlow<Int> = _clientGeneration.asStateFlow()

    private val _isTorActiveFlow = MutableStateFlow(false)
    val isTorActiveFlow: StateFlow<Boolean> = _isTorActiveFlow.asStateFlow()

    fun isTorActive(): Boolean = torSocks != TorSocks.Off

    /**
     * If clients are already configured for [TorSocks.Ready] and the Tor daemon's
     * SOCKS listener rotated to a different port, update to the new port and evict
     * stale clients. Does NOT alter [TorSocks.Off] or [TorSocks.Pending].
     */
    fun syncTorSocksPortIfReady(newPort: Int) {
        val current = torSocks
        if (current is TorSocks.Ready && current.port != newPort) {
            setTorSocks(TorSocks.Ready(newPort))
        }
    }

    @Volatile private var imageClient: OkHttpClient? = null
    @Volatile private var generalClient: OkHttpClient? = null
    @Volatile private var shortTimeoutClient: OkHttpClient? = null
    @Volatile private var mediaClient: OkHttpClient? = null
    @Volatile private var nip05Client: OkHttpClient? = null
    @Volatile private var downloadClient: OkHttpClient? = null
    @Volatile private var dmMediaClient: OkHttpClient? = null
    @Volatile private var relayClient: OkHttpClient? = null
    @Volatile private var localRelayClient: OkHttpClient? = null

    /**
     * Every client built since the last [setTorSocks], including per-call ones
     * (Blossom uploads, relay probes), so a toggle can cancel their in-flight
     * requests and evict their keep-alive pools. Weak keys: abandoned clients
     * just fall out.
     */
    private val liveClients: MutableSet<OkHttpClient> =
        Collections.newSetFromMap(WeakHashMap())

    private val torFailClosedDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            throw UnknownHostException("Clearnet DNS blocked while Tor is active: $hostname")
        }
    }

    private fun OkHttpClient.Builder.applyProxy(): OkHttpClient.Builder = apply {
        when (val t = torSocks) {
            TorSocks.Off -> {}
            TorSocks.Pending -> {
                proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", 9)))
                dns(torFailClosedDns)
            }
            is TorSocks.Ready -> {
                proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", t.port)))
                dns(torFailClosedDns)
            }
        }
    }

    private fun track(client: OkHttpClient): OkHttpClient {
        synchronized(liveClients) { liveClients.add(client) }
        return client
    }

    /**
     * Applies the new proxy state to all future clients and kills every existing
     * one — cancels in-flight requests and evicts pooled keep-alive connections,
     * so no pre-toggle socket survives the switch.
     */
    fun setTorSocks(mode: TorSocks) {
        val old: List<OkHttpClient>
        synchronized(this) {
            if (torSocks == mode) return
            torSocks = mode
            old = synchronized(liveClients) {
                val snapshot = liveClients.toList()
                liveClients.clear()
                snapshot
            }
            imageClient = null
            generalClient = null
            shortTimeoutClient = null
            mediaClient = null
            nip05Client = null
            downloadClient = null
            dmMediaClient = null
            relayClient = null
        }
        com.wisp.app.nostr.Nip11.clearCache()
        // F-140: when Tor switches ON (Pending/Ready), immediately tear down any active
        // ExoPlayer holding a pre-Tor clearnet OkHttpClient on the Android Main looper.
        if (mode != TorSocks.Off) {
            runCatching {
                val mainLooper = android.os.Looper.getMainLooper()
                if (mainLooper != null) {
                    android.os.Handler(mainLooper).post {
                        runCatching { com.wisp.app.ui.component.PipController.exitPip() }
                        runCatching { com.wisp.app.ui.component.AudioPlayerController.close() }
                    }
                }
            }
        }
        thread(name = "tor-client-shutdown", isDaemon = true) {
            old.forEach { runCatching { safeShutdownClient(it) } }
        }
        _isTorActiveFlow.value = (mode != TorSocks.Off)
        if (mode is TorSocks.Ready || mode == TorSocks.Off) {
            _clientGeneration.update { it + 1 }
        }
    }

    private fun relayClientBuilder(): OkHttpClient.Builder {
        // OkHttp's default Dispatcher.maxRequests is 64, which caps concurrent
        // WebSocket upgrade requests. With outbox routing creating 50+ ephemeral
        // connections, new user-initiated connections get queued and time out.
        val dispatcher = Dispatcher().apply {
            maxRequests = 256
            maxRequestsPerHost = 10
        }

        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectTimeout(10, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            // Strip permessage-deflate from the REQUEST so the server never negotiates
            // compression. The previous approach (network interceptor stripping the
            // response header) left the request header intact — servers that support
            // deflate would negotiate it, then send compressed frames to a client with
            // no inflater, causing ProtocolException and a reconnect loop.
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .removeHeader("Sec-WebSocket-Extensions")
                    .build()
                chain.proceed(request)
            }
    }

    fun createRelayClient(): OkHttpClient = track(relayClientBuilder().applyProxy().build())

    /** Shared relay WebSocket client; relays resolve it through their client provider on every (re)connect. */
    fun getRelayClient(): OkHttpClient {
        relayClient?.let { return it }
        return synchronized(this) {
            relayClient ?: createRelayClient().also { relayClient = it }
        }
    }

    /**
     * Direct (no-Tor) WebSocket client strictly restricted to loopback (127.0.0.1, localhost, ::1)
     * and RFC 1918 / *.local LAN relay hosts. Tor exits cannot route back to on-device Citrine
     * or LAN home relays; the host-guard interceptor guarantees this client can never reach clearnet.
     */
    fun getLocalRelayClient(): OkHttpClient {
        localRelayClient?.let { return it }
        return synchronized(this) {
            localRelayClient ?: run {
                val dispatcher = Dispatcher().apply {
                    maxRequests = 16
                    maxRequestsPerHost = 8
                }
                OkHttpClient.Builder()
                    .dispatcher(dispatcher)
                    .proxy(Proxy.NO_PROXY)
                    .connectionSpecs(listOf(ConnectionSpec.CLEARTEXT, ConnectionSpec.MODERN_TLS))
                    .dns(object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> =
                            if (hostname.equals("localhost", ignoreCase = true)) {
                                listOf(InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1)))
                            } else {
                                Dns.SYSTEM.lookup(hostname)
                            }
                    })
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .writeTimeout(5, TimeUnit.SECONDS)
                    .pingInterval(15, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .addInterceptor { chain ->
                        val request = chain.request().newBuilder()
                            .removeHeader("Sec-WebSocket-Extensions")
                            .build()
                        val host = request.url.host
                        if (!RelayConfig.isLocalRelayHost(host)) {
                            throw IOException("Local relay client refused non-local host: $host")
                        }
                        chain.proceed(request)
                    }
                    .build()
                    .also { localRelayClient = it }
            }
        }
    }

    fun getImageClient(): OkHttpClient {
        imageClient?.let { return it }
        return synchronized(this) {
            imageClient ?: createHttpClient(
                connectTimeoutSeconds = 10,
                readTimeoutSeconds = 30
            ).also { imageClient = it }
        }
    }

    fun getGeneralClient(): OkHttpClient {
        generalClient?.let { return it }
        return synchronized(this) {
            generalClient ?: createHttpClient(
                connectTimeoutSeconds = 10,
                readTimeoutSeconds = 15
            ).also { generalClient = it }
        }
    }

    fun getShortTimeoutClient(): OkHttpClient {
        shortTimeoutClient?.let { return it }
        return synchronized(this) {
            val tor = isTorActive()
            shortTimeoutClient ?: createHttpClient(
                connectTimeoutSeconds = if (tor) 12 else 5,
                readTimeoutSeconds = if (tor) 12 else 5,
                callTimeoutSeconds = if (tor) 16 else 8
            ).also { shortTimeoutClient = it }
        }
    }

    // NIP-05 verification fans out to many distinct hosts; failing fast on
    // unreachable .well-known/nostr.json endpoints keeps the badge responsive,
    // while Tor circuits get enough headroom for onion/exit latency.
    fun getNip05Client(): OkHttpClient {
        nip05Client?.let { return it }
        return synchronized(this) {
            val tor = isTorActive()
            nip05Client ?: createHttpClient(
                connectTimeoutSeconds = if (tor) 12 else 5,
                readTimeoutSeconds = if (tor) 15 else 8,
                callTimeoutSeconds = if (tor) 16 else 9
            ).also { nip05Client = it }
        }
    }

    fun getMediaClient(): OkHttpClient {
        mediaClient?.let { return it }
        return synchronized(this) {
            mediaClient ?: run {
                val base = createHttpClient(
                    connectTimeoutSeconds = 10,
                    readTimeoutSeconds = 30,
                    followRedirects = false
                )
                track(SafeHttp.createGuardedMediaClient(base, isTorActive())).also { mediaClient = it }
            }
        }
    }

    // Full-file downloads need longer read timeouts than streaming —
    // a stalled chunk on a flaky connection shouldn't kill the download.
    fun getDownloadClient(): OkHttpClient {
        downloadClient?.let { return it }
        return synchronized(this) {
            downloadClient ?: createHttpClient(
                connectTimeoutSeconds = 30,
                readTimeoutSeconds = 60
            ).also { downloadClient = it }
        }
    }

    // Encrypted DM media: small files but slow hosts; generous read timeout.
    fun getDmMediaClient(): OkHttpClient {
        dmMediaClient?.let { return it }
        return synchronized(this) {
            dmMediaClient ?: createHttpClient(
                connectTimeoutSeconds = 15,
                readTimeoutSeconds = 60,
                writeTimeoutSeconds = 15
            ).also { dmMediaClient = it }
        }
    }

    internal fun exoBufferDurationsMs(torEnabled: Boolean = isTorActive()): IntArray =
        if (torEnabled) {
            intArrayOf(20_000, 50_000, 2_500, 5_000)
        } else {
            intArrayOf(15_000, 35_000, 1_000, 2_000)
        }

    fun mediaAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    internal fun buildVideoMediaItem(
        url: String,
        mime: String? = null,
        isLiveStream: Boolean = false
    ): MediaItem {
        val builder = MediaItem.Builder().setUri(Uri.parse(url))
        when {
            isLiveStream || VideoCache.isHlsMedia(url, mime) ->
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            !mime.isNullOrBlank() ->
                builder.setMimeType(mime.trim())
        }
        return builder.build()
    }

    @OptIn(UnstableApi::class)
    fun createExoPlayer(
        context: Context,
        isLiveStream: Boolean = false,
        dataSaver: Boolean = false,
        allowDiskCache: Boolean = true,
        url: String? = null,
        mime: String? = null,
        initialMuted: Boolean = true
    ): ExoPlayer {
        val client = getMediaClient()
        val upstream = OkHttpDataSource.Factory(client)
        val useCache = !isLiveStream &&
            allowDiskCache &&
            (url == null || VideoCache.isCacheEligible(url, mime, isLiveStream, allowDiskCache))
        val dataSourceFactory = if (useCache) {
            VideoCache.buildDataSourceFactory(context, upstream)
        } else {
            upstream
        }
        val trackSelector = DefaultTrackSelector(context).apply {
            if (dataSaver) {
                parameters = buildUponParameters()
                    .setMaxVideoSize(854, 480)
                    .setMaxVideoBitrate(1_500_000)
                    .build()
            }
        }
        val b = exoBufferDurationsMs()
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(b[0], b[1], b[2], b[3])
            .build()
        return ExoPlayer.Builder(context)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(mediaAudioAttributes(), !initialMuted)
            .build()
    }

    fun safeShutdownClient(client: OkHttpClient) {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
        try {
            if (!client.dispatcher.executorService.awaitTermination(2, TimeUnit.SECONDS)) {
                client.dispatcher.executorService.shutdownNow()
            }
        } catch (_: InterruptedException) {
            client.dispatcher.executorService.shutdownNow()
        }
    }

    fun createHttpClient(
        connectTimeoutSeconds: Long = 10,
        readTimeoutSeconds: Long = 10,
        writeTimeoutSeconds: Long = 0,
        callTimeoutSeconds: Long = 0,
        followRedirects: Boolean = true
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .applyProxy()

        if (writeTimeoutSeconds > 0) {
            builder.writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
        }
        if (callTimeoutSeconds > 0) {
            builder.callTimeout(callTimeoutSeconds, TimeUnit.SECONDS)
        }

        return track(builder.build())
    }
}
