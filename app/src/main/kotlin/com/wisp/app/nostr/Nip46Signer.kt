package com.wisp.app.nostr

import android.util.Log
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.Relay
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.TorManager
import com.wisp.app.repo.TorPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "Nip46Signer"

/**
 * Sliding-window budget for outbound NIP-46 request events. Public bunker relays commonly
 * cap publishes per IP (observed: 120 events / 60 s); once exceeded they reject requests,
 * which surfaces as sign_event timeouts and failed NIP-42 AUTH on content relays.
 */
internal class Nip46RpcBudget(private val windowMs: Long = 60_000L) {
    private val sentAtMs = java.util.ArrayDeque<Long>()

    /** Returns 0 and reserves a slot when under [limit]; otherwise the ms to wait before retrying. */
    @Synchronized
    fun reserveOrWaitMs(limit: Int, nowMs: Long): Long {
        while (sentAtMs.isNotEmpty() && nowMs - sentAtMs.peekFirst() >= windowMs) sentAtMs.pollFirst()
        if (sentAtMs.size < limit) {
            sentAtMs.addLast(nowMs)
            return 0L
        }
        return (windowMs - (nowMs - sentAtMs.peekFirst())).coerceAtLeast(50L)
    }

    companion object {
        /** Decrypt / encrypt traffic leaves headroom so AUTH and signing never starve. */
        const val LOW_PRIORITY_LIMIT = 70
        /** Signing / handshake traffic may use the full budget, still under the 120/60s relay cap. */
        const val HIGH_PRIORITY_LIMIT = 100

        fun limitFor(method: String): Int = when (method) {
            "nip44_decrypt", "nip04_decrypt", "nip44_encrypt", "nip04_encrypt" -> LOW_PRIORITY_LIMIT
            else -> HIGH_PRIORITY_LIMIT
        }
    }
}

/**
 * Bridges NIP-46 `auth_url` approval challenges from the domain layer to Compose UI
 * (AuthScreen during login, Navigation during normal signing).
 */
object Nip46AuthBridge {
    private val _pendingAuthUrl = MutableStateFlow<String?>(null)
    val pendingAuthUrl: StateFlow<String?> = _pendingAuthUrl

    fun requestAuthUrl(url: String) {
        _pendingAuthUrl.value = url
    }

    fun dismissAuthUrl() {
        _pendingAuthUrl.value = null
    }
}

class BunkerSignerException(message: String) : Exception(message)

/**
 * [NostrSigner] backed by a NIP-46 remote bunker (nsec.app, nsecBunker, nak bunker,
 * Amber NIP-46, etc.) over kind-24133 encrypted JSON-RPC.
 *
 * Uses [HttpClientFactory.getRelayClient] for public `wss://` relays (preserving Tor
 * fail-closed routing) and [HttpClientFactory.getLocalRelayClient] for local relays.
 */
class Nip46Signer(
    val session: Nip46.BunkerSession
) : NostrSigner {

    data class BunkerStatus(
        val connectedRelays: Int = 0,
        val totalRelays: Int = 0,
        val relayUrls: List<String> = emptyList(),
        val lastPingOk: Boolean? = null,
        val lastPingLatencyMs: Long? = null,
        val lastCheckedAtMs: Long? = null
    )

    override val pubkeyHex: String = session.userPubkeyHex.lowercase()

    private val clientPrivkey: ByteArray = session.clientPrivkeyBytes()
    private val clientPubkeyHex: String by lazy { session.clientPubkeyHex() }
    @Volatile private var useNip04: Boolean = session.useNip04

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val relays = java.util.concurrent.CopyOnWriteArrayList<Relay>()
    private val _statusFlow = MutableStateFlow(
        BunkerStatus(
            connectedRelays = 0,
            totalRelays = session.relays.size,
            relayUrls = session.relays.toList()
        )
    )
    val statusFlow: StateFlow<BunkerStatus> = _statusFlow.asStateFlow()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Nip46.RpcResponse>>()
    private val inFlightPayloads = ConcurrentHashMap<String, String>()
    private val authTriggeredIds = ConcurrentHashMap.newKeySet<String>()
    private val lastResubscribeAtMs = ConcurrentHashMap<String, Long>()
    /** Bounds concurrent NIP-46 decrypt RPCs so initial DM sync does not burst bunker relay rate limits. */
    private val decryptSemaphore = Semaphore(4)
    private val rpcBudget = Nip46RpcBudget()
    private val subId: String by lazy { "nip46-${clientPubkeyHex.take(8)}" }

    @Volatile private var started = false
    @Volatile private var disposed = false

    private fun clientProviderFor(url: String): () -> OkHttpClient =
        if (RelayConfig.isLocalRelayUrl(url)) {
            { HttpClientFactory.getLocalRelayClient() }
        } else {
            { HttpClientFactory.getRelayClient() }
        }

    @Synchronized
    fun ensureConnected() {
        if (disposed || started) return
        started = true
        for (url in session.relays) {
            val relay = Relay(RelayConfig(url, read = true, write = true), clientProviderFor(url), scope)
            relay.autoReconnect = true
            relay.reconnectOnNormalClose = true
            relays.add(relay)
            attachRelay(relay)
            relay.connect()
        }
        refreshConnectionStatus()
    }

    private fun refreshConnectionStatus() {
        val snapshot = synchronized(this) { relays.toList() }
        val connected = snapshot.count { it.isConnected }
        val total = if (snapshot.isNotEmpty()) snapshot.size else session.relays.size
        _statusFlow.update { current ->
            current.copy(
                connectedRelays = connected,
                totalRelays = total,
                relayUrls = session.relays.toList()
            )
        }
    }

    private fun safeLogD(msg: String) {
        try { Log.d(TAG, msg) } catch (_: RuntimeException) {}
    }

    private fun safeLogW(msg: String) {
        try { Log.w(TAG, msg) } catch (_: RuntimeException) {}
    }

    /** Refreshes bunker sockets after foreground resume (e.g., returning from Android Photo Picker). */
    fun onAppResume(pausedMs: Long = 0L) {
        if (disposed || !started) return
        val snapshot = synchronized(this) { relays.toList() }
        if (snapshot.isEmpty()) return
        scope.launch {
            for (relay in snapshot) {
                if (!relay.isConnected || pausedMs >= 3_000L) {
                    safeLogD("Refreshing bunker relay on resume: ${relay.config.url} connected=${relay.isConnected} pausedMs=$pausedMs")
                    relay.resetBackoff()
                    relay.disconnect()
                    relay.connect()
                }
            }
        }
    }

    internal fun allRelaysReconnectOnNormalCloseForTest(): Boolean =
        synchronized(this) { relays.isNotEmpty() && relays.all { it.reconnectOnNormalClose } }

    private fun attachRelay(relay: Relay) {
        relay.onConnectionStateChanged = { connected ->
            if (connected && !disposed) {
                relay.clearPendingMessages()
                subscribeOnRelay(relay)
                resendInFlightOnRelay(relay)
            } else {
                relay.clearPendingMessages()
            }
            // Dispatch asynchronously to avoid lock-order inversion between Relay.connectLock and this.
            scope.launch { refreshConnectionStatus() }
        }
        scope.launch {
            relay.authChallenges.collect {
                Log.w(TAG, "Bunker relay ${relay.config.url} requested NIP-42 AUTH")
            }
        }
        scope.launch {
            relay.messages.collect { msg ->
                when (msg) {
                    is RelayMessage.EventMsg -> {
                        if (msg.event.kind == Nip46.KIND_NOSTR_CONNECT) {
                            val parsed = Nip46.parseResponseEvent(
                                event = msg.event,
                                clientPrivkey = clientPrivkey,
                                expectedSignerPubkeyHex = session.remoteSignerPubkeyHex,
                                allowNip04 = session.useNip04
                            )
                            if (parsed == null) {
                                Log.w(
                                    TAG,
                                    "Dropped kind-24133 from ${msg.event.pubkey.take(8)} on ${relay.config.url} " +
                                        "(expected=${session.remoteSignerPubkeyHex.take(8)})"
                                )
                                return@collect
                            }
                            val (resp, respondedNip04) = parsed
                            if (session.useNip04 && respondedNip04) useNip04 = true

                            val authUrl = Nip46.extractSafeAuthUrl(resp)
                            if (authUrl != null) {
                                authTriggeredIds.add(resp.id)
                                inFlightPayloads.remove(resp.id)
                                Nip46AuthBridge.requestAuthUrl(authUrl)
                                return@collect
                            }

                            val target = pending.remove(resp.id)
                            if (target == null) {
                                Log.d(TAG, "Ignored late/unknown NIP-46 response req=${resp.id.take(8)} from ${relay.config.url}")
                            } else {
                                target.complete(resp)
                            }
                        }
                    }
                    is RelayMessage.Ok -> {
                        if (!msg.accepted) {
                            Log.w(TAG, "Bunker relay ${relay.config.url} rejected event=${msg.eventId.take(8)}: ${msg.message}")
                        }
                    }
                    is RelayMessage.Closed -> {
                        safeLogW("Bunker relay ${relay.config.url} closed sub=${msg.subscriptionId}: ${msg.message}")
                        if (msg.subscriptionId == subId && !disposed) {
                            val now = System.currentTimeMillis()
                            val prev = lastResubscribeAtMs[relay.config.url] ?: 0L
                            if (now - prev >= 2_000L) {
                                lastResubscribeAtMs[relay.config.url] = now
                                scope.launch {
                                    delay(1_000L)
                                    if (!disposed && relay.isConnected) {
                                        subscribeOnRelay(relay)
                                        resendInFlightOnRelay(relay)
                                    }
                                }
                            }
                        }
                    }
                    is RelayMessage.Notice -> {
                        Log.w(TAG, "Bunker relay ${relay.config.url} notice: ${msg.message}")
                    }
                    else -> {}
                }
            }
        }
    }

    private fun resendInFlightOnRelay(relay: Relay) {
        for ((reqId, msg) in inFlightPayloads.entries) {
            if (pending.containsKey(reqId) && !authTriggeredIds.contains(reqId)) {
                val sent = relay.send(msg, queueIfDisconnected = false)
                Log.d(TAG, "Re-sent in-flight NIP-46 req=${reqId.take(8)} after reconnect to ${relay.config.url} sent=$sent")
            }
        }
    }

    private fun subscribeOnRelay(relay: Relay) {
        val since = (System.currentTimeMillis() / 1000) - 10
        val filter = Filter(
            kinds = listOf(Nip46.KIND_NOSTR_CONNECT),
            pTags = listOf(clientPubkeyHex),
            since = since
        )
        relay.send(ClientMessage.req(subId, filter), queueIfDisconnected = false)
        Log.d(TAG, "Subscribed $subId on ${relay.config.url} since=$since")
    }

    private suspend fun awaitAnyConnected(timeoutMs: Long = 15_000L): Boolean {
        if (session.relays.none { RelayConfig.isLocalRelayUrl(it) } && TorPreferences.isEnabled()) {
            TorManager.awaitOnIfEnabled()
        }
        val effectiveTimeout = if (TorPreferences.isEnabled()) maxOf(timeoutMs, 25_000L) else timeoutMs
        ensureConnected()
        if (relays.any { it.isConnected }) return true
        val snapshot = synchronized(this) { relays.toList() }
        for (relay in snapshot) {
            if (!relay.isConnected) {
                relay.resetBackoff()
                relay.connect()
            }
        }
        val connected = CompletableDeferred<Boolean>()
        val jobs = snapshot.map { relay ->
            scope.launch {
                if (relay.awaitConnected(effectiveTimeout)) {
                    connected.complete(true)
                }
            }
        }
        val ok = withTimeoutOrNull(effectiveTimeout) { connected.await() } == true
        jobs.forEach { it.cancel() }
        return ok
    }

    companion object {
        internal fun defaultRpcTimeoutMs(torEnabled: Boolean = TorPreferences.isEnabled()): Long =
            if (torEnabled) 90_000L else 45_000L

        /** Renders bunker relay host only (strips credentials, path, and query params). */
        fun displayRelayHost(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            val normalized = when {
                trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
                trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
                else -> trimmed
            }
            return runCatching { java.net.URI(normalized).host?.lowercase()?.takeIf { it.isNotBlank() } }
                .getOrNull()
                ?: trimmed.substringAfter("://").substringAfter('@').substringBefore('/').substringBefore('?')
        }
    }

    internal fun pendingCountForTest(): Int = pending.size

    internal fun inFlightCountForTest(): Int = inFlightPayloads.size

    internal fun setRelayCooldownForTest(cooldownUntilMs: Long) {
        synchronized(this) { relays.forEach { it.cooldownUntil = cooldownUntilMs } }
    }

    internal fun relayCooldownsForTest(): List<Long> =
        synchronized(this) { relays.map { it.cooldownUntil } }

    private suspend fun sendRpc(
        method: String,
        params: List<String>,
        timeoutMs: Long = defaultRpcTimeoutMs()
    ): String {
        if (disposed) throw BunkerSignerException("Bunker signer has been disconnected")
        val budgetLimit = Nip46RpcBudget.limitFor(method)
        while (true) {
            val waitMs = rpcBudget.reserveOrWaitMs(budgetLimit, System.currentTimeMillis())
            if (waitMs == 0L) break
            delay(waitMs)
            if (disposed) throw BunkerSignerException("Bunker signer has been disconnected")
        }
        if (!awaitAnyConnected()) {
            throw BunkerSignerException("Could not reach bunker relays")
        }

        val reqId = Nip46.generateRequestId()
        val deferred = CompletableDeferred<Nip46.RpcResponse>()
        pending[reqId] = deferred
        var watchdogJob: Job? = null

        try {
            val event = withContext(Dispatchers.Default) {
                Nip46.buildRequestEvent(
                    clientPrivkey = clientPrivkey,
                    remoteSignerPubkeyHex = session.remoteSignerPubkeyHex,
                    request = Nip46.RpcRequest(id = reqId, method = method, params = params),
                    useNip04 = useNip04
                )
            }
            val msg = ClientMessage.event(event)
            inFlightPayloads[reqId] = msg
            var sentCount = relays.count { it.send(msg, queueIfDisconnected = false) }
            if (sentCount == 0 && awaitAnyConnected(timeoutMs = 5_000L)) {
                sentCount = relays.count { it.send(msg, queueIfDisconnected = false) }
            }
            if (sentCount == 0) {
                throw BunkerSignerException("Failed to send NIP-46 request to bunker relays")
            }
            Log.d(
                TAG,
                "Sending NIP-46 method=$method req=${reqId.take(8)} relays=$sentCount/${relays.size} " +
                    "nip04=$useNip04 timeoutMs=$timeoutMs"
            )

            val recoveryDelayMs = if (TorPreferences.isEnabled()) 25_000L else 15_000L
            if (recoveryDelayMs < timeoutMs) {
                watchdogJob = scope.launch {
                    delay(recoveryDelayMs)
                    if (!deferred.isCompleted && !disposed && !authTriggeredIds.contains(reqId)) {
                        safeLogW(
                            "NIP-46 req=${reqId.take(8)} still pending after ${recoveryDelayMs}ms; " +
                                "forcing bunker relay reconnect and resend"
                        )
                        val snapshot = synchronized(this@Nip46Signer) { relays.toList() }
                        for (relay in snapshot) {
                            relay.resetBackoff()
                            relay.disconnect()
                            relay.connect()
                        }
                    }
                }
            }

            val response = try {
                withTimeout(timeoutMs) { deferred.await() }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                // If an interactive auth_url popup was opened, grant an extra 60s window.
                if (authTriggeredIds.contains(reqId)) {
                    withTimeout(60_000L) { deferred.await() }
                } else {
                    Log.w(
                        TAG,
                        "Timed out waiting for NIP-46 method=$method req=${reqId.take(8)} " +
                            "connected=${relays.count { it.isConnected }}/${relays.size}"
                    )
                    throw BunkerSignerException("Bunker timed out waiting for $method")
                }
            }
            val err = response.error
            if (!err.isNullOrBlank()) {
                throw BunkerSignerException("Bunker rejected $method: $err")
            }
            return response.result
                ?: throw BunkerSignerException("Bunker returned empty result for $method")
        } finally {
            watchdogJob?.cancel()
            pending.remove(reqId)
            inFlightPayloads.remove(reqId)
            authTriggeredIds.remove(reqId)
        }
    }

    override suspend fun signEvent(
        kind: Int,
        content: String,
        tags: List<List<String>>,
        createdAt: Long
    ): NostrEvent {
        val unsignedJson = withContext(Dispatchers.Default) {
            Nip46.buildUnsignedEventJson(kind, content, tags, createdAt)
        }
        val signedJson = try {
            sendRpc("sign_event", listOf(unsignedJson))
        } catch (e: BunkerSignerException) {
            val msg = e.message.orEmpty()
            if (kind == 3 && ("Payload too large" in msg || "65535" in msg)) {
                val followCount = tags.count { it.firstOrNull() == "p" }
                throw BunkerSignerException(
                    "Follow list ($followCount follows) exceeds NIP-44's 65 KB limit for NIP-46 bunker signing. Use a local Android NIP-55 signer to edit large follow lists."
                )
            }
            throw e
        }
        val signed = withContext(Dispatchers.Default) {
            NostrEvent.fromJson(signedJson)
        }
        if (!signed.pubkey.equals(pubkeyHex, ignoreCase = true)) {
            throw BunkerSignerException("Bunker signed event with unexpected pubkey")
        }
        if (signed.kind != kind) {
            throw BunkerSignerException("Bunker signed event with unexpected kind ${signed.kind}")
        }
        if (signed.content != content || signed.tags != tags) {
            throw BunkerSignerException("Bunker modified event payload during signing")
        }
        if (!signed.verifySignature()) {
            throw BunkerSignerException("Bunker returned invalid event signature")
        }
        return signed
    }

    override suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String): String {
        return sendRpc("nip44_encrypt", listOf(peerPubkeyHex.lowercase(), plaintext))
    }

    override suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String): String =
        decryptSemaphore.withPermit {
            sendRpc("nip44_decrypt", listOf(peerPubkeyHex.lowercase(), ciphertext))
        }

    override suspend fun nip04Decrypt(ciphertext: String, peerPubkeyHex: String): String? {
        return try {
            decryptSemaphore.withPermit {
                sendRpc("nip04_decrypt", listOf(peerPubkeyHex.lowercase(), ciphertext))
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun ping(timeoutMs: Long = 10_000L): Boolean {
        return try {
            val res = sendRpc("ping", emptyList(), timeoutMs = timeoutMs)
            res.equals("pong", ignoreCase = true) || res.isNotBlank()
        } catch (e: Exception) {
            safeLogW("Bunker ping failed: ${e.message}")
            false
        }
    }

    /**
     * Reconnects any disconnected bunker relay, probes RPC liveness with `ping`,
     * and publishes the updated latency and connection state onto [statusFlow].
     */
    suspend fun pingAndReconnect(timeoutMs: Long = 10_000L): Pair<Boolean, Long> {
        ensureConnected()
        val snapshot = synchronized(this) { relays.toList() }
        for (relay in snapshot) {
            if (!relay.isConnected) {
                relay.resetBackoff()
                relay.disconnect()
                relay.connect()
            }
        }
        refreshConnectionStatus()
        val startMs = System.currentTimeMillis()
        val ok = ping(timeoutMs = timeoutMs)
        val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val connected = synchronized(this) { relays.count { it.isConnected } }
        val total = synchronized(this) { if (relays.isNotEmpty()) relays.size else session.relays.size }
        _statusFlow.update { current ->
            current.copy(
                connectedRelays = connected,
                totalRelays = total,
                lastPingOk = ok,
                lastPingLatencyMs = elapsedMs,
                lastCheckedAtMs = System.currentTimeMillis()
            )
        }
        return ok to elapsedMs
    }

    fun isConnected(): Boolean = relays.any { it.isConnected }

    @Synchronized
    fun disconnect() {
        if (disposed) return
        disposed = true
        pending.values.forEach { it.cancel() }
        pending.clear()
        inFlightPayloads.clear()
        authTriggeredIds.clear()
        relays.forEach {
            it.onConnectionStateChanged = null
            it.forceDisconnect()
        }
        relays.clear()
        _statusFlow.update { it.copy(connectedRelays = 0) }
        Nip46AuthBridge.dismissAuthUrl()
        clientPrivkey.fill(0)
        scope.cancel()
    }
}

/**
 * One-shot pairing flows for initial NIP-46 login:
 * 1. `connectWithBunkerUri` — signer-initiated (`bunker://...`)
 * 2. `awaitNostrConnect` — client-initiated (`nostrconnect://...`)
 */
object Nip46Connector {

    private fun clientProviderFor(url: String): () -> OkHttpClient =
        if (RelayConfig.isLocalRelayUrl(url)) {
            { HttpClientFactory.getLocalRelayClient() }
        } else {
            { HttpClientFactory.getRelayClient() }
        }

    suspend fun connectWithBunkerUri(
        rawUri: String,
        onStatus: (String) -> Unit = {}
    ): Nip46.BunkerSession {
        val parsed = Nip46.parseBunkerUri(rawUri)
            ?: throw BunkerSignerException("Invalid bunker:// URI — check pubkey and relay URL")

        val clientKeypair = Keys.generate()
        val clientPriv = clientKeypair.privkey.copyOf()
        val clientPubHex = clientKeypair.pubkey.toHex()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relays = mutableListOf<Relay>()
        val pending = ConcurrentHashMap<String, CompletableDeferred<Pair<Nip46.RpcResponse, Boolean>>>()
        val authTriggeredIds = ConcurrentHashMap.newKeySet<String>()
        val subId = "nip46-init-${clientPubHex.take(8)}"

        try {
            if (parsed.relays.none { RelayConfig.isLocalRelayUrl(it) } && TorPreferences.isEnabled()) {
                onStatus("Waiting for Tor to connect…")
                if (!TorManager.awaitOnIfEnabled()) {
                    throw BunkerSignerException("Tor failed to bootstrap — disable Tor or retry")
                }
            }
            val connectTimeoutMs = if (TorPreferences.isEnabled()) 30_000L else 15_000L
            onStatus("Connecting to bunker relay…")
            val connectedDeferred = CompletableDeferred<Boolean>()
            for (url in parsed.relays) {
                val relay = Relay(RelayConfig(url, read = true, write = true), clientProviderFor(url), scope)
                relay.autoReconnect = true
                relays.add(relay)
                scope.launch {
                    relay.messages.collect { msg ->
                        if (msg is RelayMessage.EventMsg && msg.event.kind == Nip46.KIND_NOSTR_CONNECT) {
                            val respPair = Nip46.parseResponseEvent(
                                event = msg.event,
                                clientPrivkey = clientPriv,
                                expectedSignerPubkeyHex = parsed.remoteSignerPubkey
                            ) ?: return@collect
                            val authUrl = Nip46.extractSafeAuthUrl(respPair.first)
                            if (authUrl != null) {
                                authTriggeredIds.add(respPair.first.id)
                                onStatus("Approve connection in signer…")
                                Nip46AuthBridge.requestAuthUrl(authUrl)
                                return@collect
                            }
                            pending.remove(respPair.first.id)?.complete(respPair)
                        }
                    }
                }
                scope.launch {
                    if (relay.awaitConnected(connectTimeoutMs)) {
                        val filter = Filter(
                            kinds = listOf(Nip46.KIND_NOSTR_CONNECT),
                            pTags = listOf(clientPubHex),
                            since = (System.currentTimeMillis() / 1000) - 10
                        )
                        relay.send(ClientMessage.req(subId, filter))
                        connectedDeferred.complete(true)
                    }
                }
                relay.connect()
            }

            if (withTimeoutOrNull(connectTimeoutMs) { connectedDeferred.await() } != true) {
                throw BunkerSignerException("Could not connect to bunker relay(s)")
            }

            // Brief pause so the subscription registers on the relay before sending connect
            kotlinx.coroutines.delay(300)

            var useNip04 = false
            suspend fun call(method: String, params: List<String>, timeoutMs: Long): Nip46.RpcResponse {
                val id = Nip46.generateRequestId()
                val deferred = CompletableDeferred<Pair<Nip46.RpcResponse, Boolean>>()
                pending[id] = deferred
                try {
                    val event = withContext(Dispatchers.Default) {
                        Nip46.buildRequestEvent(
                            clientPrivkey = clientPriv,
                            remoteSignerPubkeyHex = parsed.remoteSignerPubkey,
                            request = Nip46.RpcRequest(id = id, method = method, params = params),
                            useNip04 = useNip04
                        )
                    }
                    val msg = ClientMessage.event(event)
                    relays.forEach { it.send(msg, queueIfDisconnected = false) }
                    val (resp, respondedNip04) = try {
                        withTimeout(timeoutMs) { deferred.await() }
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        if (authTriggeredIds.contains(id)) {
                            withTimeout(90_000L) { deferred.await() }
                        } else {
                            throw BunkerSignerException("Bunker timed out on $method")
                        }
                    }
                    if (respondedNip04) useNip04 = true
                    if (!resp.error.isNullOrBlank()) {
                        throw BunkerSignerException(resp.error)
                    }
                    return resp
                } finally {
                    pending.remove(id)
                    authTriggeredIds.remove(id)
                }
            }

            onStatus("Authorizing with remote bunker…")
            val connectParams = listOf(
                parsed.remoteSignerPubkey,
                parsed.secret ?: "",
                Nip46.DEFAULT_PERMISSIONS
            )
            val connectRpcTimeoutMs = Nip46Signer.defaultRpcTimeoutMs()
            val pkRpcTimeoutMs = if (TorPreferences.isEnabled()) 45_000L else 20_000L
            val connectResp = call("connect", connectParams, timeoutMs = connectRpcTimeoutMs)
            val connectResult = connectResp.result.orEmpty()
            if (connectResult != "ack" && (parsed.secret == null || connectResult != parsed.secret)) {
                throw BunkerSignerException("Unexpected bunker connect response: $connectResult")
            }

            onStatus("Fetching account public key…")
            val pkResp = call("get_public_key", emptyList(), timeoutMs = pkRpcTimeoutMs)
            val userPubkeyHex = pkResp.result?.trim()?.lowercase()
                ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
                ?: throw BunkerSignerException("Bunker returned invalid public key")

            return Nip46.BunkerSession(
                userPubkeyHex = userPubkeyHex,
                remoteSignerPubkeyHex = parsed.remoteSignerPubkey,
                clientPrivkeyHex = clientPriv.toHex(),
                relays = parsed.relays,
                useNip04 = useNip04
            )
        } finally {
            Nip46AuthBridge.dismissAuthUrl()
            relays.forEach { it.forceDisconnect() }
            clientPriv.fill(0)
            clientKeypair.wipe()
            scope.cancel()
        }
    }

    /**
     * Waits for a remote signer to accept a client-initiated `nostrconnect://` URI.
     * Validates that the incoming `result` strictly matches [secret] (per NIP-46 spec),
     * captures the remote signer's pubkey, and calls `get_public_key`.
     */
    suspend fun awaitNostrConnect(
        clientKeypair: Keys.Keypair,
        relaysList: List<String>,
        secret: String,
        timeoutMs: Long = 180_000L,
        onRelaysReady: () -> Unit = {},
        onStatus: (String) -> Unit = {}
    ): Nip46.BunkerSession {
        val clientPriv = clientKeypair.privkey.copyOf()
        val clientPubHex = clientKeypair.pubkey.toHex()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val relays = mutableListOf<Relay>()
        val handshakeDeferred = CompletableDeferred<Nip46.NostrConnectHandshake>()
        val pairedRemotePubkey = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val pending = ConcurrentHashMap<String, CompletableDeferred<Pair<Nip46.RpcResponse, Boolean>>>()
        val subId = "nip46-nc-${clientPubHex.take(8)}"
        // Fixed lookback anchor so foreground-resume reconnects after app-switching
        // to an external NIP-46 signer still catch the signer's published response event.
        val sessionStartSec = (System.currentTimeMillis() / 1000) - 15

        try {
            if (relaysList.none { RelayConfig.isLocalRelayUrl(it) } && TorPreferences.isEnabled()) {
                onStatus("Waiting for Tor to connect…")
                if (!TorManager.awaitOnIfEnabled()) {
                    throw BunkerSignerException("Tor failed to bootstrap — disable Tor or retry")
                }
            }
            val connectTimeoutMs = if (TorPreferences.isEnabled()) 30_000L else 15_000L
            onStatus("Connecting to Nostr Connect relays…")
            val anyConnected = CompletableDeferred<Boolean>()
            for (url in relaysList) {
                val relay = Relay(RelayConfig(url, read = true, write = true), clientProviderFor(url), scope)
                relay.autoReconnect = true
                relays.add(relay)
                scope.launch {
                    relay.messages.collect { msg ->
                        if (msg is RelayMessage.EventMsg && msg.event.kind == Nip46.KIND_NOSTR_CONNECT) {
                            val remotePk = pairedRemotePubkey.get()
                            if (remotePk == null) {
                                val hs = Nip46.parseNostrConnectHandshake(
                                    event = msg.event,
                                    clientPrivkey = clientPriv,
                                    expectedSecret = secret
                                ) ?: return@collect
                                if (pairedRemotePubkey.compareAndSet(null, hs.remoteSignerPubkeyHex)) {
                                    handshakeDeferred.complete(hs)
                                }
                                return@collect
                            } else if (msg.event.pubkey.equals(remotePk, ignoreCase = true)) {
                                val respPair = Nip46.parseResponseEvent(
                                    event = msg.event,
                                    clientPrivkey = clientPriv,
                                    expectedSignerPubkeyHex = remotePk
                                ) ?: return@collect
                                pending.remove(respPair.first.id)?.complete(respPair)
                            }
                        }
                    }
                }
                scope.launch {
                    relay.connectionState.collect { connected ->
                        if (connected) {
                            val filter = Filter(
                                kinds = listOf(Nip46.KIND_NOSTR_CONNECT),
                                pTags = listOf(clientPubHex),
                                since = sessionStartSec
                            )
                            relay.send(ClientMessage.req(subId, filter))
                            anyConnected.complete(true)
                        }
                    }
                }
                relay.connect()
            }

            if (withTimeoutOrNull(connectTimeoutMs) { anyConnected.await() } != true) {
                throw BunkerSignerException("Could not connect to Nostr Connect relay(s)")
            }

            // Brief settle so additional relays finish subscribing before launching the signer app
            kotlinx.coroutines.delay(500)
            onRelaysReady()
            onStatus("Waiting for signer approval…")
            val handshake = withTimeoutOrNull(timeoutMs) {
                handshakeDeferred.await()
            } ?: throw BunkerSignerException("Timed out waiting for remote signer")

            val remoteSignerPubkey = handshake.remoteSignerPubkeyHex
            val usedNip04 = handshake.usedNip04

            // If a legacy signer initiated with a `connect` request, reply with `ack`
            handshake.requestIdToAck?.let { reqId ->
                val ackEvent = Nip46.buildAckResponseEvent(
                    clientPrivkey = clientPriv,
                    remoteSignerPubkeyHex = remoteSignerPubkey,
                    requestId = reqId,
                    useNip04 = usedNip04
                )
                val ackMsg = ClientMessage.event(ackEvent)
                relays.forEach { it.send(ackMsg) }
            }

            onStatus("Fetching account public key…")
            val pkReqId = Nip46.generateRequestId()
            val pkDeferred = CompletableDeferred<Pair<Nip46.RpcResponse, Boolean>>()
            pending[pkReqId] = pkDeferred
            val (pkResp, finalNip04) = try {
                val pkEvent = withContext(Dispatchers.Default) {
                    Nip46.buildRequestEvent(
                        clientPrivkey = clientPriv,
                        remoteSignerPubkeyHex = remoteSignerPubkey,
                        request = Nip46.RpcRequest(id = pkReqId, method = "get_public_key", params = emptyList()),
                        useNip04 = usedNip04
                    )
                }
                val pkMsg = ClientMessage.event(pkEvent)
                relays.forEach { relay ->
                    if (!relay.isConnected) relay.connect()
                    relay.send(pkMsg, queueIfDisconnected = false)
                }

                (withTimeoutOrNull(8_000L) { pkDeferred.await() }
                    ?: run {
                        // Retry once in case sockets reconnected after returning from the signer app
                        relays.forEach { relay ->
                            if (!relay.isConnected) relay.connect()
                            relay.send(pkMsg, queueIfDisconnected = false)
                        }
                        withTimeoutOrNull(20_000L) { pkDeferred.await() }
                    })
                    ?: throw BunkerSignerException("Timed out fetching public key from signer")
            } finally {
                pending.remove(pkReqId)
            }
            if (!pkResp.error.isNullOrBlank()) {
                throw BunkerSignerException(pkResp.error)
            }
            val userPubkeyHex = pkResp.result?.trim()?.lowercase()
                ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
                ?: throw BunkerSignerException("Remote signer returned invalid public key")

            return Nip46.BunkerSession(
                userPubkeyHex = userPubkeyHex,
                remoteSignerPubkeyHex = remoteSignerPubkey,
                clientPrivkeyHex = clientPriv.toHex(),
                relays = relaysList,
                useNip04 = usedNip04 || finalNip04
            )
        } finally {
            relays.forEach { it.forceDisconnect() }
            clientPriv.fill(0)
            scope.cancel()
        }
    }
}
