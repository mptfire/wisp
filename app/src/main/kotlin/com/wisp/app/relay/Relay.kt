package com.wisp.app.relay

import android.util.Log
import com.wisp.app.nostr.RelayMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class RelayFailure(val relayUrl: String, val httpCode: Int?, val message: String)

class Relay(
    val config: RelayConfig,
    /** Resolved on every (re)connect so a Tor toggle's new client is picked up
     *  without recreating the Relay. */
    private val clientProvider: () -> OkHttpClient,
    private val scope: CoroutineScope? = null
) {
    constructor(
        config: RelayConfig,
        client: OkHttpClient,
        scope: CoroutineScope? = null
    ) : this(config, { client }, scope)
    @Volatile private var webSocket: WebSocket? = null
    private val connectLock = Any()
    @Volatile var isConnected = false
        private set
    var autoReconnect = true
    /** When true, also schedule reconnect if the server sends a normal close (1000) — e.g. local Citrine restarts. */
    @Volatile var reconnectOnNormalClose = false
    /** Set to false when app is backgrounded to suppress reconnect attempts. */
    @Volatile var reconnectEnabled = true
    @Volatile var cooldownUntil: Long = 0L

    // Connection attempt tracking for automatic backoff
    private val connectAttempts = mutableListOf<Long>()
    private val attemptLock = Any()

    companion object {
        private const val ATTEMPT_WINDOW_MS = 60_000L       // Track attempts in the last 60s
        private const val MAX_ATTEMPTS_IN_WINDOW = 20        // Threshold before backing off
        private const val BACKOFF_COOLDOWN_MS = 5 * 60_000L  // 5 min cooldown when threshold hit
        internal const val STABLE_CONNECTION_MS = 30_000L
        internal const val PERMANENT_HTTP_COOLDOWN_MS = 15 * 60_000L
        internal const val RATE_LIMIT_COOLDOWN_MS = 60_000L
        internal const val DNS_FAILURE_COOLDOWN_MS = 5 * 60_000L
        internal const val DNS_FAILURE_THRESHOLD = 3

        /** Updated by RelayLifecycleManager from ConnectivityFlow; pauses remote reconnect churn offline. */
        @Volatile var isNetworkAvailable: Boolean = true

        /**
         * Only reset reconnect backoff after a session actually stayed open long enough
         * to be considered healthy — prevents rapid open→kick loops from hammering relays
         * every 3 seconds indefinitely.
         */
        internal fun shouldResetBackoffAfterSession(
            connectedAtMs: Long,
            endedAtMs: Long
        ): Boolean = connectedAtMs > 0L && (endedAtMs - connectedAtMs) >= STABLE_CONNECTION_MS

        /**
         * Extra failure-specific cooldown applied on top of exponential backoff for
         * non-WebSocket / gone endpoints, explicit rate limiting, and repeated DNS failures.
         */
        internal fun failureCooldownMs(
            httpCode: Int?,
            isDnsFailure: Boolean,
            consecutiveDnsFailures: Int
        ): Long = when {
            httpCode == 200 || httpCode == 404 || httpCode == 410 -> PERMANENT_HTTP_COOLDOWN_MS
            httpCode == 429 -> RATE_LIMIT_COOLDOWN_MS
            isDnsFailure && consecutiveDnsFailures >= DNS_FAILURE_THRESHOLD -> DNS_FAILURE_COOLDOWN_MS
            else -> 0L
        }

        /**
         * Exponential backoff (3s → 60s) with ±15% jitter, floored by any active storm-breaker cooldown.
         */
        internal fun calculateReconnectDelayMs(
            attempt: Int,
            cooldownRemainingMs: Long = 0L,
            jitterRandom: Double = kotlin.random.Random.nextDouble()
        ): Long {
            val cappedAttempt = attempt.coerceIn(0, 5)
            val base = minOf(3_000L shl cappedAttempt, 60_000L)
            val jitter = ((jitterRandom * 2.0 - 1.0) * 0.15 * base).toLong()
            return maxOf(1_000L, base + jitter, cooldownRemainingMs)
        }

        /** Shared scheduler for non-blocking reconnect delays (avoids blocking OkHttp dispatcher threads). */
        private val reconnectScheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "relay-reconnect").apply { isDaemon = true }
        }

        /** OkHttpClient.newWebSocket() can block on the shared TaskRunner lock for several
         *  seconds under contention — running it on the main thread causes ANRs. Dispatch
         *  connect() through this pool so callers (UI handlers, RelayPool.sendToRelayOrEphemeral)
         *  never wait on it. Sized to allow a few parallel connects without unbounded thread growth. */
        private val connectExecutor = Executors.newFixedThreadPool(4) { r ->
            Thread(r, "relay-connect").apply { isDaemon = true }
        }

        /** Dedicated executor for local loopback/LAN relays so internet relay churn never starves Citrine. */
        private val localConnectExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "local-relay-connect").apply { isDaemon = true }
        }

        fun createClient(): OkHttpClient = HttpClientFactory.createRelayClient()
    }

    private val sendLock = Any()
    private val pendingMessages = ConcurrentLinkedQueue<String>()
    private val maxPendingMessages = 50

    private val _messages = MutableSharedFlow<RelayMessage>(extraBufferCapacity = 512)
    val messages: SharedFlow<RelayMessage> = _messages

    private val _connectionState = MutableSharedFlow<Boolean>(replay = 1, extraBufferCapacity = 4)
    val connectionState: SharedFlow<Boolean> = _connectionState

    private val _connectionErrors = MutableSharedFlow<ConsoleLogEntry>(extraBufferCapacity = 16)
    val connectionErrors: SharedFlow<ConsoleLogEntry> = _connectionErrors

    private val _failures = MutableSharedFlow<RelayFailure>(extraBufferCapacity = 16)
    val failures: SharedFlow<RelayFailure> = _failures

    private val _authChallenges = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val authChallenges: SharedFlow<String> = _authChallenges
    @Volatile var lastChallenge: String? = null
        private set

    /** Optional hooks for byte-level tracking (set by RelayPool). */
    var onBytesReceived: ((url: String, size: Int) -> Unit)? = null
    var onBytesSent: ((url: String, size: Int) -> Unit)? = null

    /** Optional direct synchronous lifecycle callbacks (avoids SharedFlow scheduling races on fast loopback connections). */
    var onConnectionStateChanged: ((connected: Boolean) -> Unit)? = null
    var onFailureEvent: ((RelayFailure) -> Unit)? = null
    var onClosedEvent: ((code: Int, reason: String) -> Unit)? = null

    fun connect() {
        val executor = if (RelayConfig.isLocalRelayUrl(config.url)) localConnectExecutor else connectExecutor
        executor.execute { connectBlocking() }
    }

    private fun connectBlocking() {
        synchronized(connectLock) {
            if (isConnected || webSocket != null) return
            if (!isNetworkAvailable && !RelayConfig.isLocalRelayUrl(config.url)) return

            // Check if we're in a cooldown period
            val now = System.currentTimeMillis()
            if (now < cooldownUntil) {
                Log.d("Relay", "Skipping connect to ${config.url} — cooled down for ${(cooldownUntil - now) / 1000}s more")
                return
            }

            // Track this attempt and check for excessive reconnections
            synchronized(attemptLock) {
                connectAttempts.add(now)
                // Prune old attempts outside the window
                connectAttempts.removeAll { now - it > ATTEMPT_WINDOW_MS }
                if (connectAttempts.size >= MAX_ATTEMPTS_IN_WINDOW) {
                    cooldownUntil = now + BACKOFF_COOLDOWN_MS
                    connectAttempts.clear()
                    Log.w("Relay", "Too many connection attempts to ${config.url} " +
                        "(${MAX_ATTEMPTS_IN_WINDOW} in ${ATTEMPT_WINDOW_MS / 1000}s), " +
                        "backing off for ${BACKOFF_COOLDOWN_MS / 1000 / 60} min")
                    val backoffMsg = "Too many reconnect attempts — cooling off for ${BACKOFF_COOLDOWN_MS / 1000 / 60} min"
                    _connectionErrors.tryEmit(ConsoleLogEntry(
                        relayUrl = config.url,
                        type = ConsoleLogType.CONN_FAILURE,
                        message = backoffMsg
                    ))
                    val failure = RelayFailure(config.url, null, backoffMsg)
                    _failures.tryEmit(failure)
                    onFailureEvent?.invoke(failure)
                    reconnect()
                    return
                }
            }

            val request = try {
                Request.Builder()
                    .url(config.url)
                    .header("User-Agent", "FireWisp/1.3 (Android; Nostr)")
                    .build()
            } catch (e: IllegalArgumentException) {
                Log.w("Relay", "Invalid relay URL: ${config.url}")
                val failure = RelayFailure(config.url, null, e.message ?: "Invalid relay URL")
                _failures.tryEmit(failure)
                onFailureEvent?.invoke(failure)
                return
            }
            val socketId = System.nanoTime()
            Log.d("RLC", "[Relay] connect() creating ws#$socketId for ${config.url}")
            try {
                webSocket = clientProvider().newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val isCurrent = synchronized(connectLock) { this@Relay.webSocket === webSocket }
                        if (!isCurrent) {
                            Log.d("RLC", "[Relay] ws#$socketId stale onOpen ${config.url} — closing")
                            webSocket.cancel()
                            return
                        }
                        Log.d("RLC", "[Relay] ws#$socketId onOpen ${config.url} | isConnected was=$isConnected")
                        isConnected = true
                        connectedAtMs = System.currentTimeMillis()
                        consecutiveDnsFailures.set(0)
                        lastChallenge = null
                        onConnectionStateChanged?.invoke(true)
                        _connectionState.tryEmit(true)
                        drainPendingMessages(webSocket)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        onBytesReceived?.invoke(config.url, text.length)
                        val msg = RelayMessage.parse(text) ?: return
                        if (msg is RelayMessage.Auth) {
                            if (lastChallenge != msg.challenge) {
                                lastChallenge = msg.challenge
                                _authChallenges.tryEmit(msg.challenge)
                            }
                        } else {
                            _messages.tryEmit(msg)
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val isCurrent = synchronized(connectLock) { this@Relay.webSocket === webSocket }
                        Log.e("RLC", "[Relay] ws#$socketId onFailure ${config.url}: ${t.javaClass.simpleName}: ${t.message} | httpCode=${response?.code} | isCurrent=$isCurrent isConnected=$isConnected")
                        synchronized(connectLock) {
                            if (this@Relay.webSocket === webSocket) {
                                isConnected = false
                                this@Relay.webSocket = null
                            }
                        }
                        // Only emit state/errors and reconnect for the current WebSocket.
                        // Stale callbacks from a replaced socket must not wipe the new socket's state.
                        if (isCurrent) {
                            val rawMsg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                            val msg = if (response != null) "HTTP ${response.code}: $rawMsg" else rawMsg
                            // Suppress error emissions during force reconnect — disconnect()
                            // triggers onFailure for the torn-down socket, flooding the console.
                            if (reconnectEnabled) {
                                val failure = RelayFailure(config.url, response?.code, msg)
                                _connectionErrors.tryEmit(ConsoleLogEntry(
                                    relayUrl = config.url,
                                    type = ConsoleLogType.CONN_FAILURE,
                                    message = msg
                                ))
                                _failures.tryEmit(failure)
                                onFailureEvent?.invoke(failure)
                            }
                            onConnectionStateChanged?.invoke(false)
                            _connectionState.tryEmit(false)
                            recordDisconnect(httpCode = response?.code, throwable = t)
                            reconnect()
                        }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        Log.d("RLC", "[Relay] ws#$socketId onClosing ${config.url} code=$code reason=$reason")
                        webSocket.close(code, reason)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        val isCurrent = synchronized(connectLock) { this@Relay.webSocket === webSocket }
                        Log.d("RLC", "[Relay] ws#$socketId onClosed ${config.url} code=$code reason=$reason | isCurrent=$isCurrent isConnected=$isConnected")
                        synchronized(connectLock) {
                            if (this@Relay.webSocket === webSocket) {
                                isConnected = false
                                this@Relay.webSocket = null
                            }
                        }
                        if (isCurrent) {
                            if (reconnectEnabled) {
                                onClosedEvent?.invoke(code, reason)
                            }
                            onConnectionStateChanged?.invoke(false)
                            _connectionState.tryEmit(false)
                            if (code != 1000 || reconnectOnNormalClose) {
                                if (reconnectEnabled) {
                                    _connectionErrors.tryEmit(ConsoleLogEntry(
                                        relayUrl = config.url,
                                        type = ConsoleLogType.CONN_CLOSED,
                                        message = if (reason.isNotBlank()) "Code $code: $reason" else "Code $code"
                                    ))
                                }
                                recordDisconnect()
                                reconnect()
                            } else {
                                recordDisconnect()
                            }
                        }
                    }
                })
            } catch (t: Throwable) {
                val msg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                Log.e("RLC", "[Relay] ws#$socketId connect() threw for ${config.url}: $msg", t)
                isConnected = false
                webSocket = null
                onConnectionStateChanged?.invoke(false)
                _connectionState.tryEmit(false)
                if (reconnectEnabled) {
                    val failure = RelayFailure(config.url, null, msg)
                    _connectionErrors.tryEmit(ConsoleLogEntry(
                        relayUrl = config.url,
                        type = ConsoleLogType.CONN_FAILURE,
                        message = msg
                    ))
                    _failures.tryEmit(failure)
                    onFailureEvent?.invoke(failure)
                }
                recordDisconnect(throwable = t)
                reconnect()
            }
        }
    }

    fun send(message: String, queueIfDisconnected: Boolean = true): Boolean {
        val ws = webSocket
        if (ws != null && isConnected) {
            onBytesSent?.invoke(config.url, message.length)
            // Serialize all writes — OkHttp's WebSocket writer is not thread-safe.
            // Also prevents cancel() (which acquires sendLock) from racing with send().
            synchronized(sendLock) {
                return ws.send(message)
            }
        }
        // Queue message for delivery when connected
        if (queueIfDisconnected && pendingMessages.size < maxPendingMessages) {
            pendingMessages.add(message)
        }
        return false
    }

    fun clearPendingMessages() {
        pendingMessages.clear()
    }

    suspend fun awaitConnected(timeoutMs: Long = 10_000): Boolean {
        if (isConnected) return true
        return withTimeoutOrNull(timeoutMs) {
            connectionState.first { it && isConnected }
            true
        } ?: false
    }

    private fun drainPendingMessages(ws: WebSocket) {
        synchronized(sendLock) {
            var count = 0
            var msg = pendingMessages.poll()
            while (msg != null) {
                ws.send(msg)
                count++
                msg = pendingMessages.poll()
            }
            if (count > 0) {
                Log.d("RLC", "[Relay] drainPendingMessages(${config.url}): $count msgs drained")
            }
        }
    }

    fun disconnect() {
        synchronized(connectLock) {
            val ws = webSocket
            val wasConnected = isConnected
            Log.d("RLC", "[Relay] disconnect() ${config.url} | wasConnected=$wasConnected hasSocket=${ws != null}")
            isConnected = false
            webSocket = null
            lastChallenge = null
            pendingReconnect?.cancel(false)
            pendingReconnect = null
            pendingReconnectJob?.cancel()
            pendingReconnectJob = null
            // Acquire sendLock before cancel() to ensure no in-flight send() or
            // drainPendingMessages() is using the WebSocket when we tear it down.
            // Without this, cancel() can null OkHttp's internal writer mid-send → NPE.
            if (ws != null) {
                synchronized(sendLock) { ws.cancel() }
            }
        }
    }

    /** Immediate TCP teardown — no graceful close handshake. Use when replacing the
     *  OkHttpClient (e.g. Tor switch) to avoid duplicate connections from the server's
     *  perspective while the graceful close waits for server ACK. */
    fun forceDisconnect() {
        synchronized(connectLock) {
            val ws = webSocket
            isConnected = false
            webSocket = null
            lastChallenge = null
            pendingReconnect?.cancel(false)
            pendingReconnect = null
            pendingReconnectJob?.cancel()
            pendingReconnectJob = null
            if (ws != null) {
                synchronized(sendLock) { ws.cancel() }
            }
        }
    }

    /** Reset backoff state — call when user explicitly reconnects */
    fun resetBackoff() {
        cooldownUntil = 0L
        connectedAtMs = 0L
        consecutiveFailures.set(0)
        consecutiveDnsFailures.set(0)
        synchronized(attemptLock) { connectAttempts.clear() }
    }

    @Volatile private var pendingReconnect: ScheduledFuture<*>? = null
    @Volatile private var pendingReconnectJob: Job? = null
    @Volatile private var connectedAtMs: Long = 0L

    private val consecutiveFailures = java.util.concurrent.atomic.AtomicInteger(0)
    private val consecutiveDnsFailures = java.util.concurrent.atomic.AtomicInteger(0)

    private fun recordDisconnect(httpCode: Int? = null, throwable: Throwable? = null) {
        val started = connectedAtMs
        connectedAtMs = 0L
        val now = System.currentTimeMillis()
        if (shouldResetBackoffAfterSession(started, now)) {
            consecutiveFailures.set(0)
            synchronized(attemptLock) { connectAttempts.clear() }
        }
        val isDns = throwable is java.net.UnknownHostException
        val dnsCount = if (isDns) {
            consecutiveDnsFailures.incrementAndGet()
        } else {
            consecutiveDnsFailures.set(0)
            0
        }
        val extraCooldown = failureCooldownMs(httpCode, isDns, dnsCount)
        if (extraCooldown > 0L) {
            cooldownUntil = maxOf(cooldownUntil, now + extraCooldown)
        }
    }

    /** Exponential backoff (3s → 60s + ±15% jitter) for all relays to prevent reconnect storms. */
    private fun reconnectDelayMs(): Long {
        val now = System.currentTimeMillis()
        val attempt = consecutiveFailures.getAndIncrement().coerceAtMost(5)
        return calculateReconnectDelayMs(attempt, cooldownRemainingMs = cooldownUntil - now)
    }

    private fun reconnect() {
        if (!autoReconnect || !reconnectEnabled) return
        if (!isNetworkAvailable && !RelayConfig.isLocalRelayUrl(config.url)) return
        val delayMs = reconnectDelayMs()
        Log.d("RLC", "[Relay] scheduling reconnect for ${config.url} in ${delayMs}ms (attempt=${consecutiveFailures.get()})")
        if (scope != null) {
            pendingReconnectJob?.cancel()
            pendingReconnectJob = scope.launch {
                delay(delayMs)
                if (!isConnected) connect()
            }
        } else {
            // Fallback for relays created without a scope — use scheduler instead of
            // blocking a thread from the shared OkHttp dispatcher pool
            pendingReconnect = reconnectScheduler.schedule({
                if (!isConnected) connect()
            }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

}
