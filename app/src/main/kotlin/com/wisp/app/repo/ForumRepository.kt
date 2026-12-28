package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip11
import com.wisp.app.nostr.Nip7dForum
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.RelayInfo
import com.wisp.app.nostr.RelayMessage
import com.wisp.app.nostr.SafeHttp
import com.wisp.app.relay.HttpClientFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dedicated on-demand repository for NIP-7D / NIP-22 / NIP-42 relay-hosted Forums.
 *
 * Uses an isolated, Tor-aware WebSocket session via [HttpClientFactory.getRelayClient] so
 * forum relays are never mixed into the general feed/DM RelayPool and are never suppressed
 * by general paywall auth filters. The socket stays open only while the Forums screen is active.
 */
class ForumRepository(
    private val context: Context,
    pubkeyHex: String? = null
) {
    data class QueryResult(
        val events: List<NostrEvent>,
        val eoseReceived: Boolean,
        val closedReason: String?
    )

    data class PublishResult(
        val accepted: Boolean,
        val message: String
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionLock = Mutex()
    @Volatile
    private var activeSession: ForumRelaySession? = null
    private val disconnectGen = AtomicInteger(0)

    @Volatile
    private var currentPubkey: String? = pubkeyHex

    @Volatile
    private var prefs: SharedPreferences = openPrefs(pubkeyHex)

    private fun openPrefs(pubkeyHex: String?): SharedPreferences {
        val suffix = pubkeyHex?.takeIf { it.isNotBlank() } ?: "anon"
        return context.getSharedPreferences("wisp_forums_$suffix", Context.MODE_PRIVATE)
    }

    fun reload(pubkeyHex: String?) {
        disconnect()
        currentPubkey = pubkeyHex
        prefs = openPrefs(pubkeyHex)
    }

    fun clear() {
        disconnect()
    }

    fun getForums(): List<Nip7dForum.ForumRelayConfig> {
        val custom = loadCustomForums()
        val seen = HashSet<String>()
        val result = mutableListOf<Nip7dForum.ForumRelayConfig>()
        for (f in Nip7dForum.DEFAULT_FORUMS) {
            seen.add(f.url.trimEnd('/').lowercase())
            result.add(f)
        }
        for (f in custom) {
            val key = f.url.trimEnd('/').lowercase()
            if (seen.add(key)) {
                result.add(f)
            }
        }
        return result
    }

    fun addCustomForum(rawUrl: String, label: String? = null): Result<Nip7dForum.ForumRelayConfig> {
        val normalized = Nip7dForum.normalizeForumRelayUrl(rawUrl)
            ?: return Result.failure(IllegalArgumentException("Enter a valid wss:// forum relay URL"))
        val existing = getForums().firstOrNull {
            it.url.trimEnd('/').equals(normalized.trimEnd('/'), ignoreCase = true)
        }
        if (existing != null) return Result.success(existing)

        val host = Nip7dForum.displayHostForRelay(normalized)
        val webUrl = Nip7dForum.httpBaseUrlForRelay(normalized)
        val entry = Nip7dForum.ForumRelayConfig(
            url = normalized,
            name = label?.trim()?.takeIf { it.isNotEmpty() } ?: host,
            webUrl = webUrl,
            paymentsUrl = null,
            protectedOnly = false
        )
        val updated = loadCustomForums().toMutableList().apply { add(entry) }
        saveCustomForums(updated)
        return Result.success(entry)
    }

    fun removeCustomForum(relayUrl: String): Boolean {
        if (Nip7dForum.isDefaultForum(relayUrl)) return false
        val target = relayUrl.trimEnd('/').lowercase()
        val updated = loadCustomForums().filterNot { it.url.trimEnd('/').lowercase() == target }
        saveCustomForums(updated)
        return true
    }

    private fun loadCustomForums(): List<Nip7dForum.ForumRelayConfig> {
        val raw = prefs.getString(KEY_CUSTOM_FORUMS, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<Nip7dForum.ForumRelayConfig>>(raw)
                .mapNotNull { entry ->
                    val normalized = Nip7dForum.normalizeForumRelayUrl(entry.url) ?: return@mapNotNull null
                    val safeWeb = entry.webUrl?.let { SafeHttp.validateHttpsUrl(it) }
                    val safePay = entry.paymentsUrl?.let { SafeHttp.validateHttpsUrl(it) }
                    entry.copy(
                        url = normalized,
                        name = entry.name.trim().ifEmpty { Nip7dForum.displayHostForRelay(normalized) },
                        webUrl = safeWeb,
                        paymentsUrl = safePay
                    )
                }
        }.getOrDefault(emptyList())
    }

    private fun saveCustomForums(list: List<Nip7dForum.ForumRelayConfig>) {
        prefs.edit().putString(KEY_CUSTOM_FORUMS, json.encodeToString(list)).apply()
    }

    suspend fun fetchNip11(relayUrl: String): RelayInfo? {
        return Nip11.fetchRelayInfo(relayUrl)
    }

    /**
     * Best-effort check against `https://<host>/api/status/<pubkey>` used by Fire Wisp Talk
     * and Scruple Talk to report whitelist state cleanly even on empty forums.
     * Routed through Tor-aware [HttpClientFactory.getGeneralClient] with [SafeHttp] guards.
     */
    suspend fun fetchApiWhitelistStatus(
        relayUrl: String,
        pubkeyHex: String?,
        httpClient: OkHttpClient? = null
    ): Boolean? = withContext(Dispatchers.IO) {
        if (!Nip7dForum.isDefaultForum(relayUrl)) return@withContext null
        val pk = pubkeyHex?.trim()?.lowercase()?.takeIf { HEX_64.matches(it) } ?: return@withContext null
        val base = Nip7dForum.httpBaseUrlForRelay(relayUrl) ?: return@withContext null
        val statusUrl = SafeHttp.validateHttpsUrl("$base/api/status/$pk") ?: return@withContext null
        val client = httpClient ?: HttpClientFactory.getGeneralClient()
        try {
            val response = SafeHttp.executeGuardedGet(
                baseClient = client,
                rawUrl = statusUrl,
                headers = mapOf("Accept" to "application/json")
            ) ?: return@withContext null
            response.use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = SafeHttp.readUtf8Capped(resp.body, 32_768) ?: return@withContext null
                val obj = json.parseToJsonElement(body).jsonObject
                obj["whitelisted"]?.jsonPrimitive?.booleanOrNull
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun queryTopics(
        relayUrl: String,
        signer: NostrSigner?,
        limit: Int = 80
    ): QueryResult {
        val filter = Filter(
            kinds = listOf(Nip7dForum.KIND_FORUM_TOPIC),
            limit = limit
        )
        return query(relayUrl, listOf(filter), signer)
    }

    suspend fun queryReplies(
        relayUrl: String,
        topicId: String,
        signer: NostrSigner?,
        limit: Int = 150
    ): QueryResult {
        val filters = listOf(
            Filter(
                kinds = listOf(Nip7dForum.KIND_FORUM_REPLY),
                bigETags = listOf(topicId),
                limit = limit
            ),
            Filter(
                kinds = listOf(Nip7dForum.KIND_FORUM_REPLY),
                eTags = listOf(topicId),
                limit = limit
            )
        )
        return query(relayUrl, filters, signer)
    }

    suspend fun query(
        relayUrl: String,
        filters: List<Filter>,
        signer: NostrSigner?
    ): QueryResult = withContext(Dispatchers.IO) {
        val normalized = Nip7dForum.normalizeForumRelayUrl(relayUrl)
            ?: return@withContext QueryResult(emptyList(), eoseReceived = false, closedReason = "Invalid relay URL")
        val session = getOrOpenSession(normalized, signer)
            ?: return@withContext QueryResult(emptyList(), eoseReceived = false, closedReason = "Unable to connect to relay")
        session.query(filters, signer)
    }

    suspend fun publish(
        relayUrl: String,
        event: NostrEvent,
        signer: NostrSigner?
    ): PublishResult = withContext(Dispatchers.IO) {
        val normalized = Nip7dForum.normalizeForumRelayUrl(relayUrl)
            ?: return@withContext PublishResult(false, "Invalid relay URL")
        val session = getOrOpenSession(normalized, signer)
            ?: return@withContext PublishResult(false, "Unable to connect to relay")
        session.publish(event, signer)
    }

    fun disconnect() {
        disconnectGen.incrementAndGet()
        val prev = activeSession
        activeSession = null
        prev?.close()
    }

    private suspend fun getOrOpenSession(
        relayUrl: String,
        signer: NostrSigner?
    ): ForumRelaySession? = sessionLock.withLock {
        val genBefore = disconnectGen.get()
        val existing = activeSession
        val signerPk = signer?.pubkeyHex
        if (existing != null &&
            existing.relayUrl.equals(relayUrl, ignoreCase = true) &&
            existing.signerPubkey == signerPk &&
            existing.isOpen()
        ) {
            existing.updateSigner(signer)
            return@withLock existing
        }
        existing?.close()
        activeSession = null

        val session = ForumRelaySession(
            relayUrl = relayUrl,
            signerPubkey = signerPk,
            initialSigner = signer,
            scope = scope,
            clientProvider = { HttpClientFactory.getRelayClient() }
        )
        val opened = session.connect(timeoutMs = 8_000L)
        if (!opened || disconnectGen.get() != genBefore) {
            session.close()
            return@withLock null
        }
        activeSession = session
        session
    }

    /**
     * Single managed WebSocket connection to one forum relay with first-class NIP-42 AUTH
     * handling for both `REQ` subscriptions and `EVENT` publishes.
     */
    private class ForumRelaySession(
        val relayUrl: String,
        val signerPubkey: String?,
        initialSigner: NostrSigner?,
        private val scope: CoroutineScope,
        private val clientProvider: () -> OkHttpClient
    ) {
        private class PendingSub(
            val events: ConcurrentHashMap<String, NostrEvent> = ConcurrentHashMap(),
            val done: CompletableDeferred<QueryResult> = CompletableDeferred()
        )

        @Volatile
        private var signer: NostrSigner? = initialSigner

        @Volatile
        private var webSocket: WebSocket? = null

        @Volatile
        private var open = false

        @Volatile
        private var closed = false

        @Volatile
        private var latestChallenge: String? = null

        @Volatile
        private var authenticatedChallenge: String? = null

        @Volatile
        private var pendingAuthDone: CompletableDeferred<Boolean>? = null

        private val openDeferred = CompletableDeferred<Boolean>()
        private val authMutex = Mutex()
        private val subCounter = AtomicInteger(0)
        private val pendingSubs = ConcurrentHashMap<String, PendingSub>()
        private val pendingOks = ConcurrentHashMap<String, CompletableDeferred<PublishResult>>()

        fun updateSigner(newSigner: NostrSigner?) {
            signer = newSigner
        }

        fun isOpen(): Boolean = open && !closed && webSocket != null

        suspend fun connect(timeoutMs: Long): Boolean {
            val request = Request.Builder().url(relayUrl).build()
            val ws = clientProvider().newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    open = true
                    openDeferred.complete(true)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    when (val msg = RelayMessage.parse(text)) {
                        is RelayMessage.Auth -> {
                            val ch = msg.challenge.trim()
                            if (ch.isNotEmpty() && ch.length <= 256) {
                                latestChallenge = ch
                                if (authenticatedChallenge != ch) {
                                    triggerAuth(ch)
                                }
                            }
                        }
                        is RelayMessage.EventMsg -> {
                            val sub = pendingSubs[msg.subscriptionId] ?: return
                            if (sub.events.size < 500 && msg.event.verifySignature()) {
                                sub.events[msg.event.id] = msg.event
                            }
                        }
                        is RelayMessage.Eose -> {
                            val sub = pendingSubs.remove(msg.subscriptionId) ?: return
                            sub.done.complete(
                                QueryResult(
                                    events = sub.events.values.toList(),
                                    eoseReceived = true,
                                    closedReason = null
                                )
                            )
                        }
                        is RelayMessage.Closed -> {
                            val sub = pendingSubs.remove(msg.subscriptionId) ?: return
                            sub.done.complete(
                                QueryResult(
                                    events = sub.events.values.toList(),
                                    eoseReceived = false,
                                    closedReason = msg.message.ifBlank { "closed" }
                                )
                            )
                        }
                        is RelayMessage.Ok -> {
                            pendingOks.remove(msg.eventId)?.complete(
                                PublishResult(msg.accepted, msg.message)
                            )
                        }
                        else -> {}
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    open = false
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    open = false
                    closed = true
                    failAllPending("Relay connection closed")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    open = false
                    closed = true
                    openDeferred.complete(false)
                    failAllPending(t.message ?: "Relay connection failed")
                }
            })
            webSocket = ws
            val connected = withTimeoutOrNull(timeoutMs) { openDeferred.await() } == true
            if (connected && signer != null) {
                // Brief grace window so relays that push AUTH immediately on connect
                // complete NIP-42 before our very first REQ/EVENT goes out.
                withTimeoutOrNull(450L) {
                    while (latestChallenge == null && !closed) {
                        kotlinx.coroutines.delay(50L)
                    }
                }
                awaitAuthIfPending(timeoutMs = 5_000L)
            }
            return connected
        }

        private val authAttempts = AtomicInteger(0)

        private fun triggerAuth(challenge: String) {
            val activeSigner = signer ?: return
            if (authAttempts.get() >= 3) return
            val deferred = CompletableDeferred<Boolean>()
            pendingAuthDone = deferred
            scope.launch {
                val ok = performAuth(challenge, activeSigner)
                deferred.complete(ok)
            }
        }

        private suspend fun performAuth(challenge: String, activeSigner: NostrSigner): Boolean {
            return authMutex.withLock {
                if (closed) return@withLock false
                if (authenticatedChallenge == challenge) return@withLock true
                if (challenge.isBlank() || challenge.length > 256) return@withLock false
                if (authAttempts.incrementAndGet() > 3) return@withLock false
                val ws = webSocket ?: return@withLock false
                val signed = try {
                    activeSigner.signEvent(
                        kind = Nip7dForum.KIND_AUTH,
                        content = "",
                        tags = Nip7dForum.buildAuthTags(relayUrl, challenge)
                    )
                } catch (_: Exception) {
                    return@withLock false
                }
                if (closed || webSocket !== ws || signer !== activeSigner) return@withLock false
                val okDeferred = CompletableDeferred<PublishResult>()
                pendingOks[signed.id] = okDeferred
                val sent = ws.send(ClientMessage.auth(signed))
                if (!sent) {
                    pendingOks.remove(signed.id)
                    return@withLock false
                }
                val res = withTimeoutOrNull(6_000L) { okDeferred.await() }
                pendingOks.remove(signed.id)
                if (res?.accepted == true) {
                    authenticatedChallenge = challenge
                    true
                } else {
                    false
                }
            }
        }

        private suspend fun awaitAuthIfPending(timeoutMs: Long) {
            val pending = pendingAuthDone
            if (pending != null && !pending.isCompleted) {
                withTimeoutOrNull(timeoutMs) { pending.await() }
                return
            }
            val ch = latestChallenge
            val s = signer
            if (ch != null && s != null && authenticatedChallenge != ch) {
                withTimeoutOrNull(timeoutMs) { performAuth(ch, s) }
            }
        }

        suspend fun query(filters: List<Filter>, activeSigner: NostrSigner?): QueryResult {
            if (activeSigner != null) signer = activeSigner
            awaitAuthIfPending(timeoutMs = 5_000L)

            val first = executeQueryOnce(filters)
            if (!first.eoseReceived &&
                first.closedReason != null &&
                first.closedReason.contains("auth-required", ignoreCase = true) &&
                signer != null
            ) {
                // Relay challenged AUTH lazily on REQ — wait briefly for challenge, auth, retry once.
                withTimeoutOrNull(1_500L) {
                    while (latestChallenge == null && !closed) {
                        kotlinx.coroutines.delay(50L)
                    }
                }
                awaitAuthIfPending(timeoutMs = 6_000L)
                if (authenticatedChallenge != null) {
                    return executeQueryOnce(filters)
                }
            }
            return first
        }

        private suspend fun executeQueryOnce(filters: List<Filter>): QueryResult {
            val ws = webSocket ?: return QueryResult(emptyList(), false, "Relay disconnected")
            val subId = "forum_${subCounter.incrementAndGet()}_${UUID.randomUUID().toString().take(6)}"
            val pending = PendingSub()
            pendingSubs[subId] = pending
            val sent = ws.send(ClientMessage.req(subId, filters))
            if (!sent) {
                pendingSubs.remove(subId)
                return QueryResult(emptyList(), false, "Failed to send query to relay")
            }
            val result = withTimeoutOrNull(8_000L) { pending.done.await() }
                ?: QueryResult(
                    events = pending.events.values.toList(),
                    eoseReceived = false,
                    closedReason = null
                )
            pendingSubs.remove(subId)
            runCatching { ws.send(ClientMessage.close(subId)) }
            return result
        }

        suspend fun publish(event: NostrEvent, activeSigner: NostrSigner?): PublishResult {
            if (activeSigner != null) signer = activeSigner
            awaitAuthIfPending(timeoutMs = 5_000L)

            val first = executePublishOnce(event)
            if (!first.accepted &&
                first.message.contains("auth-required", ignoreCase = true) &&
                signer != null
            ) {
                withTimeoutOrNull(1_500L) {
                    while (latestChallenge == null && !closed) {
                        kotlinx.coroutines.delay(50L)
                    }
                }
                awaitAuthIfPending(timeoutMs = 6_000L)
                if (authenticatedChallenge != null) {
                    return executePublishOnce(event)
                }
            }
            return first
        }

        private suspend fun executePublishOnce(event: NostrEvent): PublishResult {
            val ws = webSocket ?: return PublishResult(false, "Relay disconnected")
            val okDeferred = CompletableDeferred<PublishResult>()
            pendingOks[event.id] = okDeferred
            val sent = ws.send(ClientMessage.event(event))
            if (!sent) {
                pendingOks.remove(event.id)
                return PublishResult(false, "Failed to send event to relay")
            }
            val result = withTimeoutOrNull(10_000L) { okDeferred.await() }
                ?: PublishResult(false, "Relay timed out waiting for OK confirmation")
            pendingOks.remove(event.id)
            return result
        }

        fun close() {
            closed = true
            open = false
            failAllPending("Session closed")
            runCatching { webSocket?.close(1000, "Leaving forums") }
            webSocket = null
        }

        private fun failAllPending(reason: String) {
            pendingSubs.forEach { (id, sub) ->
                if (pendingSubs.remove(id, sub)) {
                    sub.done.complete(
                        QueryResult(
                            events = sub.events.values.toList(),
                            eoseReceived = false,
                            closedReason = reason
                        )
                    )
                }
            }
            pendingOks.forEach { (id, deferred) ->
                if (pendingOks.remove(id, deferred)) {
                    deferred.complete(PublishResult(false, reason))
                }
            }
            pendingAuthDone?.complete(false)
        }
    }

    companion object {
        private const val KEY_CUSTOM_FORUMS = "custom_forums_v1"
        private val HEX_64 = Regex("^[0-9a-f]{64}$")
    }
}
