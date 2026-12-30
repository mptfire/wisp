package com.wisp.app.relay

import android.content.SharedPreferences
import android.util.Log
import android.util.LruCache
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip11
import com.wisp.app.repo.DiagnosticLogger
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.RelayMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArrayList

data class RelayEvent(val event: NostrEvent, val relayUrl: String, val subscriptionId: String)
data class BroadcastState(val accepted: Int, val sent: Int, val finished: Boolean, val rejected: Int)
data class QueryRelaysResult(
    val queriedCount: Int,
    val eoseCount: Int,
    val closedCount: Int,
    val failedCount: Int,
    val timedOutCount: Int
)

class RelayPool(
    private var prefs: SharedPreferences? = null,
    private val isPaywalledRelay: suspend (url: String, isGroupTarget: Boolean) -> Boolean = { url, isGroupTarget ->
        val info = Nip11.fetchRelayInfoCached(url)
        if (info == null) !isGroupTarget else (info.paymentRequired || info.restrictedWrites)
    }
) {
    /** Point AUTH storage at another account, clearing the old signer/trust first.
     * Configure pinned/DM/group AUTH targets and the new signer AFTER this call. */
    fun rekeyAuthPrefs(newPrefs: SharedPreferences?) {
        synchronized(authLock) {
            clearAccountAuthState()
            prefs = newPrefs
            newPrefs?.getStringSet(PREF_APPROVED_AUTH_RELAYS, emptySet())?.forEach {
                userApprovedAuthRelays.add(authKey(it))
            }
            newPrefs?.getStringSet(PREF_DENIED_AUTH_RELAYS, emptySet())?.forEach {
                userDeniedAuthRelays.add(authKey(it))
            }
        }
    }

    /** Incremented on every reconnectAll()/forceReconnectAll(). Allows SubscriptionManager
     *  to detect stale EOSE signals from pre-reconnect subscriptions. */
    @Volatile var reconnectGeneration: Long = 0
        private set
    private val _reconnectGenFlow = MutableStateFlow(0L)
    val reconnectGenFlow: StateFlow<Long> = _reconnectGenFlow

    /** Resolved by each Relay on every (re)connect, so a Tor toggle's rebuilt
     *  client is picked up without recreating Relay instances. */
    private val clientProvider: () -> OkHttpClient = { HttpClientFactory.getRelayClient() }
    private val localClientProvider: () -> OkHttpClient = { HttpClientFactory.getLocalRelayClient() }
    private fun clientProviderFor(url: String): () -> OkHttpClient =
        if (RelayConfig.isLocalRelayUrl(url)) localClientProvider else clientProvider
    private val relays = CopyOnWriteArrayList<Relay>()
    private val dmRelays = CopyOnWriteArrayList<Relay>()
    /** Persistent connections for NIP-29 group chat relays — auto-reconnect enabled. */
    private val groupRelays = java.util.concurrent.ConcurrentHashMap<String, Relay>()
    private val ephemeralRelays = java.util.concurrent.ConcurrentHashMap<String, Relay>()
    private val ephemeralLastUsed = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val relayCooldowns = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var pinnedRelayUrls = emptySet<String>()
    private var blockedUrls = emptySet<String>()
    fun getBlockedUrls(): Set<String> = blockedUrls

    // --- Local relay (Citrine / LAN) ---
    private val localRelayLock = Any()
    @Volatile private var localRelay: Relay? = null
    @Volatile private var localRelayConfig: LocalRelayConfig? = null
    @Volatile var localRelayUserPubkey: String? = null
    private val _localRelayStatus = MutableStateFlow<LocalRelayStatus>(LocalRelayStatus.Disabled)
    val localRelayStatus: StateFlow<LocalRelayStatus> = _localRelayStatus

    /** URLs tagged as recipient DM delivery relays (tier 2 for AUTH). */
    private val dmDeliveryTargets: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Mark a relay URL as a DM delivery target (tier 2 AUTH). */
    fun markDmDeliveryTarget(url: String) { dmDeliveryTargets.add(authKey(url)) }

    /** URLs of NIP-29 chat relays the user has intentionally joined (tier 2 for AUTH).
     *  Populated by [ensureGroupRelay] — AUTH challenges from these relays trigger a
     *  one-time user approval prompt and are persisted via [userApprovedAuthRelays]. */
    private val groupRelayAuthTargets: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Relay URLs the user has approved for AUTH — persisted across sessions. */
    private val userApprovedAuthRelays: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().also { set ->
        prefs?.getStringSet(PREF_APPROVED_AUTH_RELAYS, emptySet())?.forEach { set.add(authKey(it)) }
    }

    /** Relay URLs the user has denied for AUTH — persisted across sessions. */
    private val userDeniedAuthRelays: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().also { set ->
        prefs?.getStringSet(PREF_DENIED_AUTH_RELAYS, emptySet())?.forEach { set.add(authKey(it)) }
    }

    /** Session-scoped set of untrusted relays that returned paywall/restricted-write auth rejections. */
    private val restrictedAuthRelays: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    data class PendingAuthRequest(val relayUrl: String, val challenge: String)

    private val _pendingAuthRequest = MutableStateFlow<PendingAuthRequest?>(null)
    /** Emitted when a tier-2 relay (DM delivery or joined chat relay) needs user approval to authenticate. */
    val pendingAuthRequest: StateFlow<PendingAuthRequest?> = _pendingAuthRequest

    /** Approve a pending AUTH request — signs and sends AUTH, persists approval. */
    fun approveAuth(request: PendingAuthRequest) {
        synchronized(authLock) {
            if (_pendingAuthRequest.value !== request || authSessions[request.relayUrl] !== request) return
            val key = authKey(request.relayUrl)
            userApprovedAuthRelays.add(key)
            userDeniedAuthRelays.remove(key)
            prefs?.edit()
                ?.putStringSet(PREF_APPROVED_AUTH_RELAYS, userApprovedAuthRelays.toSet())
                ?.putStringSet(PREF_DENIED_AUTH_RELAYS, userDeniedAuthRelays.toSet())
                ?.apply()
            _pendingAuthRequest.value = null
        }
        scope.launch { sendAuth(request) }
    }

    internal fun setPendingAuthForTest(request: PendingAuthRequest) {
        synchronized(authLock) {
            authSessions[request.relayUrl] = request
            _pendingAuthRequest.value = request
        }
    }

    internal fun isAuthDeniedForTest(url: String): Boolean = authKey(url) in userDeniedAuthRelays

    /** Deny a pending AUTH request — persists denial so the user is not re-prompted. */
    fun denyAuth(request: PendingAuthRequest) {
        synchronized(authLock) {
            if (_pendingAuthRequest.value !== request) return
            val key = authKey(request.relayUrl)
            userDeniedAuthRelays.add(key)
            userApprovedAuthRelays.remove(key)
            prefs?.edit()
                ?.putStringSet(PREF_DENIED_AUTH_RELAYS, userDeniedAuthRelays.toSet())
                ?.putStringSet(PREF_APPROVED_AUTH_RELAYS, userApprovedAuthRelays.toSet())
                ?.apply()
            _pendingAuthRequest.value = null
            authSessions.remove(request.relayUrl)
        }
        Log.d("RelayPool", "AUTH denied for ${request.relayUrl}")
    }

    fun isAuthenticated(url: String): Boolean = url in authenticatedRelays

    @Volatile var appIsActive = false
        set(value) {
            field = value
            // Suppress/enable auto-reconnect on all relays based on app state.
            // When backgrounded, relays that drop shouldn't waste resources retrying —
            // onAppResume handles reconnection.
            setReconnectEnabled(value)
        }
    /** True while reconnectAll/forceReconnectAll is in progress — guards health tracker
     *  from recording disconnect churn as real failures. */
    @Volatile var isReconnecting = false
    var healthTracker: RelayHealthTracker? = null

    companion object {
        const val MAX_PERSISTENT = 18
        const val MAX_DM_RELAYS = 10
        const val MAX_EPHEMERAL = 18
        const val MAX_PERSISTENT_TOR = 10
        const val MAX_EPHEMERAL_TOR = 8
        const val COOLDOWN_DOWN_MS = 10 * 60 * 1000L    // 10 min — 5xx, connection failures (ephemeral only)
        const val COOLDOWN_REJECTED_MS = 1 * 60 * 1000L // 1 min — 4xx like 401/403/429
        const val COOLDOWN_NETWORK_MS = 5_000L           // 5s — DNS/network failures on persistent relays
        private const val UNSUPPORTED_THRESHOLD = 3      // Disconnect after N "unsupported" notices
        const val PREF_APPROVED_AUTH_RELAYS = "approved_auth_relays"
        const val PREF_DENIED_AUTH_RELAYS = "denied_auth_relays"

        private val PAYWALL_AUTH_KEYWORDS = listOf(
            "payment", "paywall", "paid", "restricted:", "whitelist",
            "membership", "not allowed", "not authorized", "subscription", "admission"
        )

        internal fun authKey(url: String): String = url.trim().trimEnd('/').lowercase()

        internal fun isPaywallOrRestrictedAuthMessage(message: String): Boolean {
            val lower = message.lowercase()
            return PAYWALL_AUTH_KEYWORDS.any { it in lower }
        }
    }

    /** Tracks consecutive "unsupported message" NOTICEs per relay URL. */
    private val unsupportedCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // NostrEvent equality includes the complete payload and signature, not just the supplied ID.
    private val signatureVerifier = BoundedVerification<NostrEvent>(scope, verify = NostrEvent::verifySignature)
    val subscriptionTracker = SubscriptionTracker()
    private val seenEvents = LruCache<String, Boolean>(10000)
    private val seenLock = Any()
    @Volatile private var feedEventCounter = 0
    @Volatile private var feedEventDedupCounter = 0
    private val subEventCounts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val subStartTimes  = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Relay URL → Relay index for O(1) lookup across all pools. */
    private val relayIndex = java.util.concurrent.ConcurrentHashMap<String, Relay>()

    /** Relay URL → parent Job for all collector coroutines on that relay. */
    private val relayJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** Last REQ message per subscription ID per relay URL, for re-sync on reconnect. */
    private val activeSubscriptions = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, String>>()

    /** Subscription IDs closed server-side per relay URL (cleared when re-sent or locally closed). */
    private val serverClosedSubscriptions = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()

    /** Subscription prefixes that bypass event deduplication. */
    private val dedupBypassPrefixes = java.util.concurrent.CopyOnWriteArrayList(
        listOf("thread-", "user", "quote-", "editprofile", "notif", "dms", "search-", "hashtag-", "mention-", "live-", "sync-fl-", "sync-pfl-", "scruple-backup-")
    )

    private val authLock = Any()
    /** Signing lambda for NIP-42 AUTH, guarded by [authLock]. */
    private var authSigner: (suspend (relayUrl: String, challenge: String) -> NostrEvent)? = null
    private val authSessions = mutableMapOf<String, PendingAuthRequest>()
    private val authenticatedRelays = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pendingAuthEventIds = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val dmTemplateSubs = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** General-pool URLs the user marked read-only. A shared DM relay instance carries
     *  write=true in its own config, so getWriteRelayUrls() must exclude these (R3-6). */
    private val generalReadOnlyUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun effectiveMaxPersistent(): Int =
        if (HttpClientFactory.isTorActive()) MAX_PERSISTENT_TOR else MAX_PERSISTENT

    private fun effectiveMaxEphemeral(): Int =
        if (HttpClientFactory.isTorActive()) MAX_EPHEMERAL_TOR else MAX_EPHEMERAL

    /**
     * Register a signer for NIP-42 AUTH challenges.
     * The lambda receives the relay URL and challenge string and must return a signed kind-22242 event.
     * Null disables signing and invalidates in-flight challenges, but keeps account approvals.
     */
    fun setAuthSigner(signer: (suspend (relayUrl: String, challenge: String) -> NostrEvent)?) {
        synchronized(authLock) {
            clearAuthSessions()
            authSigner = signer
        }
    }

    /** Call BEFORE changing accounts or logging out. Disables the old signer and clears
     * account-specific trust/session state in memory, without deleting persisted approvals.
     * Then disconnect old sockets, rekeyAuthPrefs, configure targets, and install the new signer. */
    fun clearAccountAuthState() {
        synchronized(authLock) {
            authSigner = null
            clearAuthSessions()
            dmDeliveryTargets.clear()
            groupRelayAuthTargets.clear()
            userApprovedAuthRelays.clear()
            userDeniedAuthRelays.clear()
            restrictedAuthRelays.clear()
            pinnedRelayUrls = emptySet()
        }
    }

    private fun clearAuthSessions() {
        synchronized(authLock) {
            authSessions.clear()
            authenticatedRelays.clear()
            pendingAuthEventIds.clear()
            _pendingAuthRequest.value = null
        }
    }

    private fun clearRelayAuthSession(url: String) {
        synchronized(authLock) {
            authSessions.remove(url)
            authenticatedRelays.remove(url)
            pendingAuthEventIds.entries.removeIf { it.value == url }
            if (_pendingAuthRequest.value?.relayUrl == url) _pendingAuthRequest.value = null
        }
    }

    private suspend fun sendAuth(request: PendingAuthRequest) {
        val (signer, relay) = synchronized(authLock) {
            if (authSessions[request.relayUrl] !== request) return
            (authSigner ?: return) to (relayIndex[request.relayUrl] ?: return)
        }
        try {
            val event = signer(request.relayUrl, request.challenge)
            val stillValid = synchronized(authLock) {
                authSigner === signer && authSessions[request.relayUrl] === request &&
                    relayIndex[request.relayUrl] === relay && relay.isConnected
            }
            if (!stillValid) return
            pendingAuthEventIds[event.id] = request.relayUrl
            val sent = relay.send(ClientMessage.auth(event))
            if (!sent) {
                pendingAuthEventIds.remove(event.id)
                return
            }
            // Wait for relay OK before firing _authCompleted, with a 1500ms fallback for relays that omit OK on AUTH.
            scope.launch {
                kotlinx.coroutines.delay(1_500L)
                val matchedUrl = pendingAuthEventIds.remove(event.id) ?: return@launch
                val emitNow = synchronized(authLock) {
                    if (authSigner === signer && authSessions[matchedUrl] === request &&
                        relayIndex[matchedUrl] === relay && relay.isConnected
                    ) {
                        authenticatedRelays.add(matchedUrl)
                        true
                    } else false
                }
                if (emitNow) _authCompleted.tryEmit(matchedUrl)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("RelayPool", "AUTH failed for ${request.relayUrl}: ${e.message}")
        }
    }

    fun registerDedupBypass(prefix: String) {
        if (prefix !in dedupBypassPrefixes) dedupBypassPrefixes.add(prefix)
    }

    private val _events = MutableSharedFlow<NostrEvent>(extraBufferCapacity = 4096)
    val events: SharedFlow<NostrEvent> = _events

    private val _relayEvents = MutableSharedFlow<RelayEvent>(extraBufferCapacity = 4096)
    val relayEvents: SharedFlow<RelayEvent> = _relayEvents

    private val _eoseSignals = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val eoseSignals: SharedFlow<String> = _eoseSignals

    private val _eoseByRelay = MutableSharedFlow<Pair<String, String>>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    /** Emits (relayUrl, subscriptionId) on every EOSE frame. */
    val eoseByRelay: SharedFlow<Pair<String, String>> = _eoseByRelay

    private val _subscriptionClosed = MutableSharedFlow<Triple<String, String, String>>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    /** Emits (relayUrl, subscriptionId, reason) on every CLOSED frame. */
    val subscriptionClosed: SharedFlow<Triple<String, String, String>> = _subscriptionClosed

    private val _relayDisconnected = MutableSharedFlow<String>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    /** Emits relayUrl when a relay fails or disconnects. */
    val relayDisconnected: SharedFlow<String> = _relayDisconnected

    /** Retraction stream for already-delivered invalid events. Verification now precedes delivery,
     * so rejected network payloads MUST NOT emit here: a forged ID could retract a valid event. */
    private val _invalidEvents = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val invalidEvents: SharedFlow<String> = _invalidEvents

    /** Emitted when a relay sends CLOSED for a group subscription (subId starts with "grp-"). */
    val groupRelayErrors = MutableSharedFlow<Triple<String, String, String>>(
        extraBufferCapacity = 16,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )

    private val _connectedCount = MutableStateFlow(0)
    val connectedCount: StateFlow<Int> = _connectedCount

    private val _authCompleted = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Emits the relay URL after successful NIP-42 AUTH. */
    val authCompleted: SharedFlow<String> = _authCompleted

    private val _publishResults = MutableSharedFlow<PublishResult>(extraBufferCapacity = 64)
    val publishResults: SharedFlow<PublishResult> = _publishResults

    private val _broadcastState = MutableStateFlow<BroadcastState?>(null)
    val broadcastState: StateFlow<BroadcastState?> = _broadcastState

    private val _consoleLog = MutableStateFlow<List<ConsoleLogEntry>>(emptyList())
    val consoleLog: StateFlow<List<ConsoleLogEntry>> = _consoleLog

    fun clearConsoleLog() {
        _consoleLog.value = emptyList()
    }

    private fun addConsoleEntry(entry: ConsoleLogEntry) {
        _consoleLog.update { entries ->
            (entries + entry).let { if (it.size > 200) it.drop(it.size - 200) else it }
        }
    }

    fun updateBlockedUrls(urls: List<String>) {
        blockedUrls = urls.toSet()
        // Disconnect any currently-connected relays that are now blocked
        relays.filter { it.config.url in blockedUrls }.forEach {
            it.disconnect(); relays.remove(it); relayIndex.remove(it.config.url)
            subscriptionTracker.untrackRelay(it.config.url); cancelRelayJobs(it.config.url)
        }
        dmRelays.filter { it.config.url in blockedUrls }.forEach {
            it.disconnect(); dmRelays.remove(it); relayIndex.remove(it.config.url)
            subscriptionTracker.untrackRelay(it.config.url); cancelRelayJobs(it.config.url)
        }
        ephemeralRelays.keys.filter { it in blockedUrls }.forEach { url ->
            ephemeralRelays.remove(url)?.disconnect()
            ephemeralLastUsed.remove(url)
            relayIndex.remove(url)
            subscriptionTracker.untrackRelay(url)
            cancelRelayJobs(url)
        }
    }

    fun updateRelays(configs: List<RelayConfig>) {
        val badRelays = healthTracker?.getBadRelays() ?: emptySet()
        val filtered = configs.filter {
            it.url !in blockedUrls && it.url !in badRelays && RelayConfig.isValidUrl(it.url)
        }.take(effectiveMaxPersistent())

        // Disconnect removed relays unless still needed as an active DM relay
        val currentUrls = filtered.map { it.url }.toSet()
        val toRemove = relays.filter { it.config.url !in currentUrls }
        toRemove.forEach {
            relays.remove(it)
            val stillInDm = dmRelays.any { dm -> dm.config.url == it.config.url }
            if (!stillInDm) {
                it.disconnect()
                relayIndex.remove(it.config.url)
                generalReadOnlyUrls.remove(it.config.url)
                subscriptionTracker.untrackRelay(it.config.url)
                cancelRelayJobs(it.config.url)
            }
        }

        // Add new relays, reusing an existing DM relay instance if the URL overlaps
        val existingUrls = relays.map { it.config.url }.toSet()
        for (config in filtered) {
            if (config.url !in existingUrls) {
                val sharedDm = dmRelays.firstOrNull { it.config.url == config.url }
                if (sharedDm != null) {
                    relays.add(sharedDm)
                    relayIndex[config.url] = sharedDm
                    // The shared instance carries the DM config's write=true; track the
                    // general pool's own read-only intent so writes stay honest (R3-6).
                    if (config.write) generalReadOnlyUrls.remove(config.url) else generalReadOnlyUrls.add(config.url)
                } else {
                    generalReadOnlyUrls.remove(config.url)
                    val relay = Relay(config, clientProvider, scope)
                    wireByteTracking(relay)
                    relays.add(relay)
                    relayIndex[config.url] = relay
                    collectMessages(relay)
                    relay.connect()
                }
            }
        }
    }

    fun updateDmRelays(urls: List<String>) {
        val filtered = urls.filter { it !in blockedUrls && RelayConfig.isValidUrl(it) }.take(MAX_DM_RELAYS)
        val currentUrls = filtered.toSet()
        // Snapshot DM template subs before removing old DM relays so new kind:10050 relays
        // always receive the active "dms" subscription immediately upon connect.
        // DM-only relays must never inherit feed/notif subscriptions: copying the first DM
        // relay's full activeSubscriptions leaked feed REQs onto dedicated DM relays when that
        // relay was shared with the general pool (R3-3). dmTemplateSubs carries the intended
        // kind:10050 "dms" template only.
        val templateSubs = buildMap { putAll(dmTemplateSubs) }
        dmRelays.filter { it.config.url !in currentUrls }.forEach {
            dmRelays.remove(it)
            val stillInGeneral = relays.any { r -> r.config.url == it.config.url }
            if (!stillInGeneral) {
                it.disconnect()
                relayIndex.remove(it.config.url)
                subscriptionTracker.untrackRelay(it.config.url)
                cancelRelayJobs(it.config.url)
            }
        }

        val existingUrls = dmRelays.map { it.config.url }.toSet()
        for (url in filtered) {
            if (url !in existingUrls) {
                if (templateSubs.isNotEmpty()) {
                    activeSubscriptions.getOrPut(url) { java.util.concurrent.ConcurrentHashMap() }
                        .putAll(templateSubs)
                }
                val sharedGeneral = relays.firstOrNull { it.config.url == url }
                if (sharedGeneral != null) {
                    dmRelays.add(sharedGeneral)
                    relayIndex[url] = sharedGeneral
                    if (templateSubs.isNotEmpty()) {
                        for ((subId, msg) in templateSubs) {
                            serverClosedSubscriptions[url]?.remove(subId)
                            sharedGeneral.send(msg)
                        }
                    }
                } else {
                    val relay = Relay(RelayConfig(url, read = true, write = true), clientProvider, scope)
                    wireByteTracking(relay)
                    dmRelays.add(relay)
                    relayIndex[url] = relay
                    collectMessages(relay)
                    relay.connect()
                }
            }
        }
    }

    /**
     * Ensure a persistent (auto-reconnect) connection to a group chat relay exists.
     * Must be called before sending subscriptions so the relay survives disconnection.
     */
    fun ensureGroupRelay(url: String) {
        if (url in blockedUrls || !RelayConfig.isValidUrl(url)) return
        // Chat relay AUTH challenges route through the tier-2 prompt flow so the user
        // can decide to reveal their pubkey for private/hidden group access.
        groupRelayAuthTargets.add(authKey(url))
        if (groupRelays.containsKey(url)) return
        // Remove any stale ephemeral relay for this URL — otherwise sendToRelayOrEphemeral
        // will skip the group relay fast-path and send REQs on the disconnected ephemeral.
        ephemeralRelays.remove(url)?.disconnect()
        ephemeralLastUsed.remove(url)
        val relay = Relay(RelayConfig(url, read = true, write = true), clientProvider, scope)
        // autoReconnect defaults to true — subscriptions will be re-sent on reconnect
        wireByteTracking(relay)
        groupRelays[url] = relay
        relayIndex[url] = relay
        collectMessages(relay)
        relay.connect()
        updateConnectedCount()
    }

    fun removeGroupRelay(url: String) {
        groupRelays.remove(url)?.disconnect()
        relayIndex.remove(url)
        cancelRelayJobs(url)
        activeSubscriptions.remove(url)
        subscriptionTracker.untrackRelay(url)
        updateConnectedCount()
    }

    fun sendToDmRelays(message: String) {
        val subId = extractSubId(message)
        if (subId != null) {
            dmTemplateSubs[subId] = message
        }
        for (relay in dmRelays) {
            if (subId != null) trackSubscription(relay.config.url, subId, message)
            relay.send(message)
        }
    }

    fun hasDmRelays(): Boolean = dmRelays.isNotEmpty()

    private fun wireByteTracking(relay: Relay) {
        relay.onBytesReceived = { url, size ->
            if (appIsActive) healthTracker?.onBytesReceived(url, size)
        }
        relay.onBytesSent = { url, size ->
            if (appIsActive) healthTracker?.onBytesSent(url, size)
        }
    }

    private fun setReconnectEnabled(enabled: Boolean) {
        for (relay in relays) relay.reconnectEnabled = enabled
        for (relay in dmRelays) relay.reconnectEnabled = enabled
        for (relay in groupRelays.values) relay.reconnectEnabled = enabled
        for (relay in ephemeralRelays.values.toList()) relay.reconnectEnabled = enabled
        if (!enabled) Log.d("RLC", "[Pool] auto-reconnect suppressed (app backgrounded)")
    }

    private fun cancelRelayJobs(url: String) {
        clearRelayAuthSession(url)
        relayJobs.remove(url)?.cancel()
    }

    private fun collectMessages(relay: Relay) {
        clearRelayAuthSession(relay.config.url)
        val parentJob = SupervisorJob()
        relayJobs[relay.config.url]?.cancel()
        relayJobs[relay.config.url] = parentJob

        scope.launch(parentJob) {
            relay.messages.collect { msg ->
                when (msg) {
                    is RelayMessage.EventMsg -> {
                        // Some subscriptions bypass dedup since events may already
                        // have been seen during feed loading
                        val bypassDedup = dedupBypassPrefixes.any {
                            if (it.endsWith("-")) msg.subscriptionId.startsWith(it)
                            else msg.subscriptionId == it || msg.subscriptionId.startsWith(it)
                        }
                        // Fast-path dedup before Schnorr signature verification for already-verified
                        // non-bypass events so 15+ relays delivering duplicates don't saturate verifier workers.
                        // Never write to seenEvents before signatureVerifier.verify() succeeds.
                        if (!bypassDedup && synchronized(seenLock) { seenEvents.get(msg.event.id) != null }) {
                            if (msg.subscriptionId.startsWith("feed")) {
                                val count = ++feedEventDedupCounter
                                if (count == 1 || count % 50 == 0) {
                                    Log.d("RLC", "[Pool] feed event DEDUPED #$count: kind=${msg.event.kind} from=${msg.event.pubkey.take(8)}")
                                }
                            }
                            if (appIsActive) healthTracker?.onEventReceived(relay.config.url, 0)
                            unsupportedCounts.remove(relay.config.url)
                            return@collect
                        }
                        // Validate independently of delivery dedup, including bypass subscriptions.
                        // Awaiting admission/results also preserves EVENT-before-EOSE ordering.
                        if (!signatureVerifier.verify(msg.event)) {
                            Log.w("RelayPool", "Invalid signature: id=${msg.event.id.take(12)} kind=${msg.event.kind} relay=${relay.config.url}")
                            return@collect
                        }
                        val shouldEmit = if (bypassDedup) {
                            true
                        } else {
                            // Atomic check-then-put to prevent duplicate events from concurrent relays
                            synchronized(seenLock) {
                                if (seenEvents.get(msg.event.id) == null) {
                                    seenEvents.put(msg.event.id, true)
                                    true
                                } else {
                                    false
                                }
                            }
                        }
                        if (shouldEmit) {
                            if (msg.event.kind == 1018) {
                                Log.d("POLL", "[Pool] emit kind 1018 id=${msg.event.id.take(12)} sub=${msg.subscriptionId} relay=${relay.config.url}")
                            }
                            _events.emit(msg.event)
                            _relayEvents.emit(RelayEvent(msg.event, relay.config.url, msg.subscriptionId))
                            // Forward matching events to local relay (fire-and-forget)
                            val lr = localRelay
                            if (lr != null && relay !== lr && shouldForwardToLocalRelay(msg.event)) {
                                lr.send(ClientMessage.event(msg.event))
                            }
                            subEventCounts.getOrPut(msg.subscriptionId) { java.util.concurrent.atomic.AtomicInteger(0) }.incrementAndGet()
                            if (msg.subscriptionId.startsWith("feed")) {
                                val count = ++feedEventCounter
                                if (count == 1 || count % 50 == 0) {
                                    Log.d("RLC", "[Pool] feed event #$count: kind=${msg.event.kind} from=${msg.event.pubkey.take(8)} relay=${relay.config.url}")
                                }
                            }
                        } else if (msg.subscriptionId.startsWith("feed")) {
                            val count = ++feedEventDedupCounter
                            if (count == 1 || count % 50 == 0) {
                                Log.d("RLC", "[Pool] feed event DEDUPED #$count: kind=${msg.event.kind} from=${msg.event.pubkey.take(8)}")
                            }
                        }
                        if (appIsActive) healthTracker?.onEventReceived(relay.config.url, 0)
                        unsupportedCounts.remove(relay.config.url) // Relay works, clear counter
                    }
                    is RelayMessage.Eose -> {
                        val count   = subEventCounts[msg.subscriptionId]?.get() ?: 0
                        val elapsed = subStartTimes[msg.subscriptionId]?.let { System.currentTimeMillis() - it } ?: -1L
                        Log.d("SUBLOG", "EOSE sub=${msg.subscriptionId} relay=${relay.config.url}: $count events in ${elapsed}ms")
                        _eoseSignals.tryEmit(msg.subscriptionId)
                        _eoseByRelay.tryEmit(relay.config.url to msg.subscriptionId)
                        unsupportedCounts.remove(relay.config.url) // Relay works, clear counter
                    }
                    is RelayMessage.Ok -> {
                        val pendingAuthUrl = pendingAuthEventIds.remove(msg.eventId)
                        if (pendingAuthUrl == relay.config.url) {
                            if (msg.accepted) {
                                synchronized(authLock) { authenticatedRelays.add(relay.config.url) }
                                _authCompleted.tryEmit(relay.config.url)
                            }
                        }
                        _publishResults.tryEmit(PublishResult(
                            relayUrl = relay.config.url,
                            eventId = msg.eventId,
                            accepted = msg.accepted,
                            message = msg.message
                        ))
                        if (!msg.accepted) {
                            addConsoleEntry(ConsoleLogEntry(
                                relayUrl = relay.config.url,
                                type = ConsoleLogType.OK_REJECTED,
                                message = msg.message
                            ))
                            if (isPaywallOrRestrictedAuthMessage(msg.message)) {
                                markRestrictedAuthRelayIfUntrusted(relay.config.url)
                            }
                        }
                    }
                    is RelayMessage.Notice -> {
                        addConsoleEntry(ConsoleLogEntry(
                            relayUrl = relay.config.url,
                            type = ConsoleLogType.NOTICE,
                            message = msg.message
                        ))
                        if (appIsActive && isRateLimitMessage(msg.message)) {
                            healthTracker?.onRateLimitHit(relay.config.url)
                        }
                        // Detect relays that don't support standard Nostr protocol
                        // (e.g., push notification relays like notify.damus.io)
                        if (isUnsupportedMessage(msg.message)) {
                            val count = unsupportedCounts.merge(relay.config.url, 1) { a, b -> a + b } ?: 1
                            if (count >= UNSUPPORTED_THRESHOLD) {
                                Log.w("RelayPool", "Relay ${relay.config.url} doesn't support standard protocol ($count unsupported notices), disconnecting")
                                addConsoleEntry(ConsoleLogEntry(
                                    relayUrl = relay.config.url,
                                    type = ConsoleLogType.NOTICE,
                                    message = "Disconnected: relay does not support standard Nostr protocol"
                                ))
                                disconnectRelay(relay.config.url)
                                blockedUrls = blockedUrls + relay.config.url
                            }
                        }
                    }
                    is RelayMessage.Closed -> {
                        addConsoleEntry(ConsoleLogEntry(
                            relayUrl = relay.config.url,
                            type = ConsoleLogType.NOTICE,
                            message = "CLOSED [${msg.subscriptionId}]: ${msg.message}"
                        ))
                        if (DiagnosticLogger.isEnabled &&
                            (msg.subscriptionId.startsWith("notif") || msg.subscriptionId == "dms")) {
                            DiagnosticLogger.log("CLOSED", "sub=${msg.subscriptionId} relay=${relay.config.url} " +
                                "msg=${msg.message}")
                        }
                        if (isPaywallOrRestrictedAuthMessage(msg.message)) {
                            markRestrictedAuthRelayIfUntrusted(relay.config.url)
                        }
                        if (appIsActive && isRateLimitMessage(msg.message)) {
                            healthTracker?.onRateLimitHit(relay.config.url)
                        }
                        serverClosedSubscriptions.getOrPut(relay.config.url) {
                            java.util.concurrent.ConcurrentHashMap.newKeySet()
                        }.add(msg.subscriptionId)
                        _subscriptionClosed.tryEmit(Triple(relay.config.url, msg.subscriptionId, msg.message))
                        if (msg.subscriptionId.startsWith("grp-")) {
                            scope.launch {
                                groupRelayErrors.emit(Triple(relay.config.url, msg.subscriptionId, msg.message))
                            }
                        }
                    }
                    else -> {}
                }
            }
        }
        scope.launch(parentJob) {
            relay.connectionErrors.collect { if (appIsActive) addConsoleEntry(it) }
        }
        scope.launch(parentJob) {
            relay.connectionState.collect { connected ->
                val isLocal = localRelay === relay
                if (relayIndex[relay.config.url] !== relay && !isLocal) return@collect
                Log.d("RLC", "[Pool] connectionState=$connected for ${relay.config.url} | relay.isConnected=${relay.isConnected} appIsActive=$appIsActive isReconnecting=$isReconnecting isLocal=$isLocal")
                updateConnectedCount()
                if (connected) {
                    // Always resync regardless of appIsActive — relays that connect
                    // during the awaitAnyConnected window (before appIsActive=true)
                    // would otherwise miss their subscriptions entirely.
                    resyncSubscriptions(relay)
                    if (!isLocal && appIsActive && !isReconnecting) healthTracker?.onRelayConnected(relay.config.url)
                } else {
                    if (!isLocal && appIsActive && !isReconnecting) healthTracker?.closeSession(relay.config.url)
                    clearRelayAuthSession(relay.config.url)
                    subscriptionTracker.untrackRelay(relay.config.url)
                    _relayDisconnected.tryEmit(relay.config.url)
                }
            }
        }
        collectRelayFailures(relay, parentJob)
        collectAuthChallenges(relay, parentJob)
    }

    private fun markRestrictedAuthRelayIfUntrusted(url: String) {
        val key = authKey(url)
        val trusted = pinnedRelayUrls.any { authKey(it) == key } || dmRelays.any { authKey(it.config.url) == key }
        if (!trusted) {
            synchronized(authLock) {
                restrictedAuthRelays.add(key)
                if (_pendingAuthRequest.value?.relayUrl?.let(::authKey) == key) {
                    _pendingAuthRequest.value = null
                }
            }
        }
    }

    private fun collectAuthChallenges(relay: Relay, parentJob: Job) {
        scope.launch(parentJob) {
            relay.authChallenges.collect { challenge ->
                val url = relay.config.url
                val key = authKey(url)
                val (checkPaywall, isGroupTarget, alreadyRestricted) = synchronized(authLock) {
                    if (authSigner == null || relayIndex[url] !== relay || !relay.isConnected) return@collect
                    val trusted = pinnedRelayUrls.any { authKey(it) == key } || dmRelays.any { authKey(it.config.url) == key }
                    val inGroup = key in groupRelayAuthTargets
                    // NIP-17 DM delivery relays (dmDeliveryTargets) must NEVER prompt for NIP-42 AUTH:
                    // gift wraps are signed with random ephemeral keys to hide sender identity, and
                    // authenticating to a recipient's relay leaks the sender pubkey unnecessarily.
                    // Own DM inbox relays (dmRelays) are already trusted and auto-authenticate silently.
                    val needsApproval = inGroup
                    val userApproved = key in userApprovedAuthRelays
                    val userDenied = key in userDeniedAuthRelays
                    val restricted = key in restrictedAuthRelays
                    Triple(!trusted && needsApproval && !userApproved && !userDenied && !restricted, inGroup, restricted)
                }
                val paymentRequired = when {
                    alreadyRestricted -> true
                    checkPaywall -> try {
                        isPaywalledRelay(url, isGroupTarget)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        !isGroupTarget
                    }
                    else -> false
                }
                val request = synchronized(authLock) {
                    if (authSigner == null || relayIndex[url] !== relay || !relay.isConnected) return@collect
                    clearRelayAuthSession(url)
                    val trusted = pinnedRelayUrls.any { authKey(it) == key } || dmRelays.any { authKey(it.config.url) == key }
                    val inGroup = key in groupRelayAuthTargets
                    val needsApproval = inGroup
                    val userApproved = key in userApprovedAuthRelays
                    val userDenied = key in userDeniedAuthRelays
                    when (RelayAuthPolicy.decideAuthChallengeAction(
                        trusted = trusted,
                        relayAuthConfigured = relay.config.auth,
                        userApproved = userApproved,
                        needsApproval = needsApproval,
                        paymentRequired = paymentRequired || key in restrictedAuthRelays,
                        userDenied = userDenied
                    )) {
                        AuthChallengeDecision.IGNORE -> return@collect
                        AuthChallengeDecision.SUPPRESS_PAYWALL -> {
                            Log.d("RelayPool", "Suppressed NIP-42 AUTH prompt for paywalled/restricted relay $url")
                            return@collect
                        }
                        AuthChallengeDecision.PROMPT -> {
                            val req = PendingAuthRequest(url, challenge)
                            authSessions[url] = req
                            val current = _pendingAuthRequest.value
                            if (current == null || authKey(current.relayUrl) == key) {
                                _pendingAuthRequest.value = req
                            }
                            return@collect
                        }
                        AuthChallengeDecision.AUTO_AUTH -> {
                            val req = PendingAuthRequest(url, challenge)
                            authSessions[url] = req
                            req
                        }
                    }
                }
                sendAuth(request)
            }
        }
    }

    private fun updateConnectedCount() {
        val permanent = relays.count { it.isConnected }
        // Shared relay instances live in both lists — count them once (R3-3).
        val dm = dmRelays.count { it.isConnected && !relays.contains(it) }
        val group = groupRelays.values.count { it.isConnected }
        val ephemeral = ephemeralRelays.values.count { it.isConnected }
        val total = permanent + dm + group + ephemeral
        val prev = _connectedCount.value
        _connectedCount.value = total
        if (total != prev) {
            Log.d("RLC", "[Pool] connectedCount $prev → $total (persistent=$permanent/${relays.size} dm=$dm/${dmRelays.size} group=$group/${groupRelays.size} ephemeral=$ephemeral/${ephemeralRelays.size}) appIsActive=$appIsActive")
        }
    }

    fun getAllConnectedUrls(): List<String> {
        val urls = mutableListOf<String>()
        for (relay in relays) {
            if (relay.isConnected) urls.add(relay.config.url)
        }
        for ((url, relay) in ephemeralRelays) {
            if (relay.isConnected) urls.add(url)
        }
        return urls
    }

    fun sendToWriteRelays(message: String, queueIfDisconnected: Boolean = true): Int {
        val isEvent = message.startsWith("[\"EVENT\"")
        var sentCount = 0
        for (relay in relays) {
            if (relay.config.write && relay.config.url !in generalReadOnlyUrls) {
                if (relay.send(message, queueIfDisconnected = queueIfDisconnected)) sentCount++
                if (isEvent && appIsActive) healthTracker?.onEventSent(relay.config.url, message.length)
            }
        }
        // Also forward own published events to the local relay when enabled
        if (isEvent && localRelayConfig?.enabled == true) {
            localRelay?.send(message, queueIfDisconnected = queueIfDisconnected)
        }
        return sentCount
    }

    /** Send an EVENT message to all relays (read + write) so every relay gets it. */
    fun sendToAllRelays(message: String): Int {
        var sentCount = 0
        for (relay in relays) {
            if (relay.send(message)) sentCount++
        }
        return sentCount
    }

    /**
     * Triggers connect() on any disconnected write relays and waits briefly
     * for at least one to become connected. Returns the number of connected
     * write relays after the wait.
     */
    suspend fun ensureWriteRelaysConnected(timeoutMs: Long = 5000): Int {
        val writeRelays = relays.filter { it.config.write && it.config.url !in generalReadOnlyUrls }
        val alreadyConnected = writeRelays.count { it.isConnected }
        if (alreadyConnected > 0) return alreadyConnected

        Log.d("RLC", "[Pool] ensureWriteRelaysConnected — 0/${writeRelays.size} connected, triggering reconnect")
        for (relay in writeRelays) {
            if (!relay.isConnected) {
                relay.resetBackoff()
                relay.connect()
            }
        }

        // Poll briefly for a write relay to connect
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val connected = writeRelays.count { it.isConnected }
            if (connected > 0) {
                Log.d("RLC", "[Pool] ensureWriteRelaysConnected — $connected write relay(s) now connected")
                return connected
            }
            delay(200)
        }
        val final = writeRelays.count { it.isConnected }
        Log.d("RLC", "[Pool] ensureWriteRelaysConnected — timed out, $final write relay(s) connected")
        return final
    }

    /** Ensure all persistent relays are connected, reconnecting any that are down. */
    suspend fun ensureAllRelaysConnected(timeoutMs: Long = 5000): Int {
        val disconnected = relays.filter { !it.isConnected }
        if (disconnected.isEmpty()) return relays.size

        Log.d("RLC", "[Pool] ensureAllRelaysConnected — ${relays.size - disconnected.size}/${relays.size} connected, reconnecting ${disconnected.size}")
        for (relay in disconnected) {
            relay.resetBackoff()
            relay.connect()
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val connected = relays.count { it.isConnected }
            if (connected >= relays.size) {
                Log.d("RLC", "[Pool] ensureAllRelaysConnected — all $connected relay(s) connected")
                return connected
            }
            delay(200)
        }
        val final = relays.count { it.isConnected }
        Log.d("RLC", "[Pool] ensureAllRelaysConnected — timed out, $final/${relays.size} connected")
        return final
    }

    /** UI summary only. Per-event delivery state lives in NotePublisher. */
    fun setBroadcastState(state: BroadcastState?) {
        _broadcastState.value = state
    }

    fun sendToReadRelays(message: String) {
        val subId = extractSubId(message)
        var sentCount = 0
        for (relay in relays) {
            if (relay.config.read) {
                if (subId != null) {
                    if (!subscriptionTracker.hasCapacity(relay.config.url, subId)) continue
                    subscriptionTracker.track(relay.config.url, subId)
                    trackSubscription(relay.config.url, subId, message)
                }
                relay.send(message, queueIfDisconnected = (subId == null))
                sentCount++
            }
        }
        if (subId != null) {
            logSubStart(subId, message)
            Log.d("RLC", "[Pool] sendToReadRelays sub=$subId → $sentCount relays")
        }
    }

    fun sendToAll(message: String) {
        val subId = extractSubId(message)
        var sentCount = 0
        for (relay in relays) {
            if (subId != null) {
                if (!subscriptionTracker.hasCapacity(relay.config.url, subId)) continue
                subscriptionTracker.track(relay.config.url, subId)
                trackSubscription(relay.config.url, subId, message)
            }
            relay.send(message, queueIfDisconnected = (subId == null))
            sentCount++
        }
        if (subId != null) {
            logSubStart(subId, message)
            Log.d("RLC", "[Pool] sendToAll sub=$subId → $sentCount relays")
        }
    }

    /** Mark which relay URLs are the user's own pinned relays (from NIP-65). */
    fun setPinnedRelays(urls: Set<String>) {
        pinnedRelayUrls = urls
    }

    fun getPinnedRelayUrls(): Set<String> = pinnedRelayUrls

    /**
     * Send to only the first [maxRelays] connected relays (prioritizing pinned relays).
     * Used for metadata fetches where full broadcast is wasteful.
     */
    fun sendToTopRelays(message: String, maxRelays: Int = 10): Int {
        val subId = extractSubId(message)
        var sentCount = 0
        // Send to pinned relays first
        for (relay in relays) {
            if (sentCount >= maxRelays) break
            if (relay.config.url in pinnedRelayUrls && relay.isConnected) {
                if (subId != null) {
                    if (!subscriptionTracker.hasCapacity(relay.config.url, subId)) continue
                    subscriptionTracker.track(relay.config.url, subId)
                    trackSubscription(relay.config.url, subId, message)
                }
                relay.send(message)
                sentCount++
            }
        }
        // Fill remaining slots with other connected relays
        for (relay in relays) {
            if (sentCount >= maxRelays) break
            if (relay.config.url !in pinnedRelayUrls && relay.isConnected) {
                if (subId != null) {
                    if (!subscriptionTracker.hasCapacity(relay.config.url, subId)) continue
                    subscriptionTracker.track(relay.config.url, subId)
                    trackSubscription(relay.config.url, subId, message)
                }
                relay.send(message)
                sentCount++
            }
        }
        if (subId != null) {
            logSubStart(subId, message)
            Log.d("RLC", "[Pool] sendToTopRelays sub=$subId → $sentCount/$maxRelays relays")
        }
        return sentCount
    }

    fun sendToRelay(url: String, message: String): Boolean {
        val relay = relayIndex[url]
        if (relay == null) {
            Log.d("RLC", "[Pool] sendToRelay($url) SKIPPED — not in relayIndex")
            return false
        }
        val subId = extractSubId(message)
        if (subId != null) {
            if (!subscriptionTracker.hasCapacity(url, subId)) {
                Log.d("RLC", "[Pool] sendToRelay($url) SKIPPED sub=$subId — no capacity")
                return false
            }
            subscriptionTracker.track(url, subId)
            trackSubscription(url, subId, message)
        }
        val sent = relay.send(message, queueIfDisconnected = (subId == null))
        if (subId != null) {
            logSubStart(subId, message)
            Log.d("RLC", "[Pool] sendToRelay($url) sub=$subId sent=$sent connected=${relay.isConnected}")
        }
        return true
    }

    /** Extracts subscription ID from a REQ message: ["REQ","subId",...] */
    private fun extractSubId(message: String): String? {
        if (!message.startsWith("[\"REQ\",\"")) return null
        val start = 8 // after ["REQ","
        val end = message.indexOf('"', start)
        return if (end > start) message.substring(start, end) else null
    }

    private fun logSubStart(subId: String, message: String) {
        if (subStartTimes.putIfAbsent(subId, System.currentTimeMillis()) != null) return // already logged
        // message format: ["REQ","subId",{filter...}]
        val filterStart = 8 + subId.length + 2  // skip past ["REQ","<subId>",
        val filterSummary = if (filterStart < message.length) message.substring(filterStart).take(300) else "(none)"
        Log.d("SUBLOG", "NEW sub=$subId | $filterSummary")
    }

    /** Track a REQ message for a relay so it can be re-sent on reconnect. */
    private fun trackSubscription(relayUrl: String, subId: String, message: String) {
        serverClosedSubscriptions[relayUrl]?.remove(subId)
        activeSubscriptions.getOrPut(relayUrl) {
            java.util.concurrent.ConcurrentHashMap()
        }[subId] = message
    }

    /** Remove a tracked subscription for a relay. */
    private fun untrackSubscription(relayUrl: String, subId: String) {
        serverClosedSubscriptions[relayUrl]?.remove(subId)
        activeSubscriptions[relayUrl]?.remove(subId)
    }

    /**
     * Open a connection to a relay without sending any messages — useful to trigger the AUTH
     * handshake before sending an event that requires authentication.
     */
    fun connectEphemeralRelay(url: String) {
        if (url in blockedUrls) return
        if (!RelayConfig.isValidUrl(url) && !RelayConfig.isLocalRelayUrl(url)) return
        if (ephemeralRelays.containsKey(url) || relayIndex.containsKey(url)) return
        if (ephemeralRelays.size >= effectiveMaxEphemeral()) return
        ephemeralRelays.computeIfAbsent(url) {
            val relay = Relay(RelayConfig(url, read = true, write = false), clientProviderFor(url), scope)
            relay.autoReconnect = false
            wireByteTracking(relay)
            relayIndex[url] = relay
            collectMessages(relay)
            relay.connect()
            relay
        }
        ephemeralLastUsed[url] = System.currentTimeMillis()
    }

    /** Explicit publication attempt, without leaving an EVENT in the reconnect queue. */
    suspend fun sendPublicationToRelay(
        url: String,
        event: NostrEvent,
        bypassCooldown: Boolean = false
    ): Boolean {
        val target = RelayConfig.publicationUrl(url) ?: return false
        if (!RelayConfig.isValidUrl(target) || blockedUrls.any { RelayConfig.publicationUrl(it) == target }) return false
        if (bypassCooldown) relayCooldowns.remove(target)
        fun existing() = relayIndex[target] ?: relayIndex.values.firstOrNull {
            RelayConfig.publicationUrl(it.config.url) == target
        }
        if (existing() == null) {
            if (!bypassCooldown && healthTracker?.isBad(target) == true) return false
            if (!bypassCooldown && System.currentTimeMillis() < (relayCooldowns[target] ?: 0L)) return false
            connectEphemeralRelay(target)
        }
        val relay = existing() ?: return false
        relay.resetBackoff()
        relay.connect()
        val connectTimeout = if (HttpClientFactory.isTorActive()) 10_000L else 5_000L
        if (!relay.awaitConnected(connectTimeout)) return false
        if (ephemeralRelays.containsKey(relay.config.url)) ephemeralLastUsed[relay.config.url] = System.currentTimeMillis()
        return relay.send(ClientMessage.event(event), queueIfDisconnected = false)
    }

    fun sendToRelayOrEphemeral(
        url: String,
        message: String,
        skipBadCheck: Boolean = false,
        write: Boolean = false,
        autoReconnect: Boolean = false,
        bypassCooldown: Boolean = false
    ): Boolean {
        if (url in blockedUrls) return false
        if (!skipBadCheck && healthTracker?.isBad(url) == true) return false
        if (!RelayConfig.isValidUrl(url) && !RelayConfig.isLocalRelayUrl(url)) return false

        // Check cooldown for failed relays
        if (!bypassCooldown) {
            val cooldownUntil = relayCooldowns[url]
            if (cooldownUntil != null && System.currentTimeMillis() < cooldownUntil) return false
        }

        // O(1) lookup in persistent/DM relay index
        relayIndex[url]?.let { existing ->
            // Don't use this path for ephemeral relays (they're in relayIndex too)
            if (!ephemeralRelays.containsKey(url)) {
                val subId = extractSubId(message)
                if (subId != null) {
                    if (!subscriptionTracker.hasCapacity(url, subId)) {
                        Log.d("RLC", "[Pool] sendToRelayOrEphemeral($url) SKIPPED sub=$subId — no capacity")
                        return false
                    }
                    subscriptionTracker.track(url, subId)
                    trackSubscription(url, subId, message)
                }
                existing.send(message, queueIfDisconnected = (subId == null))
                return true
            }
        }

        // Cap ephemeral relays to prevent connection explosion.
        // Evict the least-recently-used non-autoReconnect ephemeral relay to make room.
        val epCap = effectiveMaxEphemeral()
        if (!ephemeralRelays.containsKey(url) && ephemeralRelays.size >= epCap) {
            val lruEntry = ephemeralLastUsed
                .filter { (candidateUrl, _) -> ephemeralRelays[candidateUrl]?.autoReconnect != true }
                .minByOrNull { it.value }
            if (lruEntry != null) {
                val evictUrl = lruEntry.key
                Log.d("RLC", "[Pool] ephemeral cap reached — evicting LRU ephemeral $evictUrl")
                ephemeralRelays.remove(evictUrl)?.disconnect()
                ephemeralLastUsed.remove(evictUrl)
                relayIndex.remove(evictUrl)
                cancelRelayJobs(evictUrl)
                activeSubscriptions.remove(evictUrl)
                subscriptionTracker.untrackRelay(evictUrl)
                updateConnectedCount()
            } else {
                Log.d("RLC", "[Pool] sendToRelayOrEphemeral($url) SKIPPED — ephemeral cap ($MAX_EPHEMERAL) reached")
                return false
            }
        }

        // Create ephemeral relay if needed — computeIfAbsent is atomic on ConcurrentHashMap
        var isNew = false
        val ephemeral = ephemeralRelays.computeIfAbsent(url) {
            isNew = true
            val relay = Relay(RelayConfig(url, read = true, write = write), clientProviderFor(url), scope)
            relay.autoReconnect = autoReconnect
            wireByteTracking(relay)
            relayIndex[url] = relay
            collectMessages(relay)
            relay.connect()
            relay
        }
        // Upgrade existing ephemeral to writable/reconnectable if requested
        if (!isNew && autoReconnect && !ephemeral.autoReconnect) {
            ephemeral.autoReconnect = true
        }
        // Re-open if a server clean-close (code 1000) left an existing ephemeral disconnected
        if (!isNew && !ephemeral.isConnected) {
            ephemeral.reconnectEnabled = true
            ephemeral.resetBackoff()
            ephemeral.connect()
        }
        val subId = extractSubId(message)
        if (subId != null) {
            if (!subscriptionTracker.hasCapacity(url, subId)) return false
            subscriptionTracker.track(url, subId)
            trackSubscription(url, subId, message)
            logSubStart(subId, message)
        }
        ephemeralLastUsed[url] = System.currentTimeMillis()
        // When subId != null, trackSubscription() already holds the REQ for resyncSubscriptions()
        // on onOpen — don't also queue it in pendingMessages, which caused duplicate REQs on connect.
        val queueIfDisconnected = (subId == null)
        val sent = ephemeral.send(message, queueIfDisconnected = queueIfDisconnected)
        return sent || isNew || !ephemeral.isConnected
    }

    private fun cooldownForFailure(httpCode: Int?): Long {
        return if (httpCode != null && httpCode in 400..499) COOLDOWN_REJECTED_MS else COOLDOWN_DOWN_MS
    }

    private fun collectRelayFailures(relay: Relay, parentJob: Job) {
        scope.launch(parentJob) {
            relay.failures.collect { failure ->
                if (relay === localRelay) {
                    // Local relay failures are handled synchronously by bindLocalRelayCallbacks()
                    // and must never enter ephemeral cooldown or persistent healthTracker bad-relay lists.
                    Log.d("RelayPool", "Failure on local relay ${relay.config.url} (${failure.message}), reconnect scheduled with backoff")
                    return@collect
                }
                val isEphemeral = ephemeralRelays.containsKey(relay.config.url)
                // Never mark ephemeral relays bad in the health tracker — they're user-initiated
                // (search, outbox routing) and already have an in-memory cooldown. Persisting them
                // as bad would silently block search and outbox queries across sessions.
                if (appIsActive && !isEphemeral) {
                    when {
                        failure.httpCode == 429 -> healthTracker?.onRateLimitHit(relay.config.url)
                        failure.httpCode != null && (
                            failure.httpCode in 500..599 ||
                                ((failure.httpCode == 200 || failure.httpCode == 404 || failure.httpCode == 410) &&
                                    relay.config.url !in pinnedRelayUrls)
                            ) ->
                            healthTracker?.onServerError(relay.config.url, failure.httpCode)
                        failure.httpCode == null &&
                            !isReconnecting &&
                            connectedCount.value > 0 &&
                            Relay.isNetworkAvailable &&
                            relay in relays &&
                            relay.config.url !in pinnedRelayUrls ->
                            healthTracker?.onConnectionFailure(relay.config.url, failure.message)
                    }
                }
                // Only apply cooldowns to non-autoReconnect ephemeral relays.
                // Persistent/DM/pinned-live relays use Relay.reconnect() without removal.
                if (isEphemeral && !relay.autoReconnect) {
                    val cooldownMs = cooldownForFailure(failure.httpCode)
                    val until = System.currentTimeMillis() + cooldownMs
                    relay.cooldownUntil = until
                    relayCooldowns[relay.config.url] = until
                    ephemeralRelays.remove(relay.config.url)
                    ephemeralLastUsed.remove(relay.config.url)
                    relayIndex.remove(relay.config.url)
                    clearRelayAuthSession(relay.config.url)
                    Log.d("RelayPool", "Cooldown ${cooldownMs / 1000}s for ephemeral ${relay.config.url} (http=${failure.httpCode})")
                } else {
                    Log.d("RelayPool", "Failure on relay ${relay.config.url} (http=${failure.httpCode}), reconnect scheduled with backoff")
                }
            }
        }
    }

    /**
     * Re-send all tracked subscriptions for a relay after it reconnects.
     * This ensures data flows immediately instead of the relay sitting idle.
     */
    private fun resyncSubscriptions(relay: Relay) {
        val subs = activeSubscriptions[relay.config.url] ?: run {
            Log.d("RLC", "[Pool] resync ${relay.config.url}: no tracked subscriptions")
            return
        }
        // Snapshot to avoid ConcurrentModificationException — reconnectAll can clear
        // activeSubscriptions on a different thread while we iterate here.
        val snapshot = try { subs.entries.toList() } catch (e: Exception) {
            Log.w("RLC", "[Pool] resync ${relay.config.url}: snapshot failed (concurrent modification)")
            return
        }
        if (snapshot.isEmpty()) {
            Log.d("RLC", "[Pool] resync ${relay.config.url}: 0 subscriptions (empty map)")
            return
        }
        Log.d("RLC", "[Pool] resync ${relay.config.url}: sending ${snapshot.size} subs: ${snapshot.map { it.key }}")
        if (DiagnosticLogger.isEnabled) {
            DiagnosticLogger.log("RESYNC", "relay=${relay.config.url} subs=${snapshot.map { it.key }}")
        }
        serverClosedSubscriptions.remove(relay.config.url)
        for ((_, message) in snapshot) {
            relay.send(message)
        }
    }

    /**
     * Re-send tracked subscriptions matching [predicate] on a single connected relay
     * (e.g., immediately after NIP-42 AUTH completes or a server-side CLOSED frame).
     */
    fun resyncSubscriptionsMatching(relayUrl: String, predicate: (String) -> Boolean): Int {
        val relay = relayIndex[relayUrl] ?: return 0
        if (!relay.isConnected) return 0
        val subs = activeSubscriptions[relayUrl] ?: return 0
        val snapshot = try { subs.entries.toList() } catch (_: Exception) { return 0 }
        var sent = 0
        for ((subId, message) in snapshot) {
            if (predicate(subId) && relay.send(message, queueIfDisconnected = false)) {
                serverClosedSubscriptions[relayUrl]?.remove(subId)
                sent++
            }
        }
        return sent
    }

    /** Returns true if [subId] is currently tracked and not server-closed on at least one connected relay. */
    fun hasConnectedSubscription(subId: String): Boolean {
        for ((url, subs) in activeSubscriptions) {
            if (subs.containsKey(subId) &&
                serverClosedSubscriptions[url]?.contains(subId) != true &&
                relayIndex[url]?.isConnected == true
            ) return true
        }
        return false
    }

    private fun isRateLimitMessage(message: String): Boolean {
        return message.contains("rate", ignoreCase = true) ||
            message.contains("throttle", ignoreCase = true) ||
            message.contains("slow down", ignoreCase = true) ||
            message.contains("too many", ignoreCase = true)
    }

    private fun isUnsupportedMessage(message: String): Boolean {
        return message.contains("unsupported", ignoreCase = true) ||
            message.contains("not supported", ignoreCase = true) ||
            message.contains("unknown message", ignoreCase = true)
    }

    /** True while a Tor toggle is replacing the relay client — blocks reconnect
     *  storms against a SOCKS port that isn't up yet (which would trip the
     *  per-relay 5-minute connection-attempt cooldown). */
    @Volatile var torSwitchInProgress = false
        private set

    /** Immediately tears down every WebSocket and suppresses all reconnect paths.
     *  Call before starting/stopping the Tor daemon. */
    fun suspendForTorSwitch() {
        torSwitchInProgress = true
        val all = (relays + dmRelays + groupRelays.values + ephemeralRelays.values).distinctBy { it.config.url }
        for (relay in all) {
            relay.reconnectEnabled = false
            relay.forceDisconnect()
        }
        updateConnectedCount()
        Log.d("RLC", "[Pool] suspendForTorSwitch — dropped ${all.size} relay sockets")
    }

    /** Re-enables connections after a Tor switch; relays resolve the new client
     *  through their provider on connect. */
    fun resumeAfterTorSwitch() {
        torSwitchInProgress = false
        reconnectAll()
        Log.d("RLC", "[Pool] resumeAfterTorSwitch — reconnect issued")
    }

    fun reconnectAll(): Int {
        if (torSwitchInProgress) {
            Log.d("RLC", "[Pool] reconnectAll() skipped — Tor switch in progress")
            return 0
        }
        clearAuthSessions()
        Log.d("RLC", "[Pool] reconnectAll() START — persistent=${relays.size} dm=${dmRelays.size} ephemeral=${ephemeralRelays.size} activeSubs=${activeSubscriptions.size}")
        reconnectGeneration++
        isReconnecting = true
        // Clear all cooldowns — background failures shouldn't block reconnection
        relayCooldowns.clear()
        // Only keep long-lived subscriptions that won't be re-established by onReconnected.
        // Feed, engagement, loadmore, etc. are transient and will be resent fresh.
        val keepPrefixes = listOf("dms", "notif", "grp-", "live-chat-", "live-react-", "live-zap-")
        for (relayMap in activeSubscriptions.values) {
            relayMap.keys.retainAll { subId -> keepPrefixes.any { subId.startsWith(it) } }
        }
        // Always tear down and reconnect — we cannot trust isConnected after
        // an OS sleep; the socket may be dead even though the flag says true.
        for (relay in relays) {
            relay.resetBackoff()
            relay.disconnect()
            subscriptionTracker.untrackRelay(relay.config.url)
            relay.connect()
            relay.reconnectEnabled = true
        }
        for (relay in dmRelays) {
            if (relays.contains(relay)) continue  // shared instance already reconnected above (R3-3)
            relay.resetBackoff()
            relay.disconnect()
            subscriptionTracker.untrackRelay(relay.config.url)
            relay.connect()
            relay.reconnectEnabled = true
        }
        for (relay in groupRelays.values) {
            relay.resetBackoff()
            relay.disconnect()
            subscriptionTracker.untrackRelay(relay.config.url)
            relay.connect()
            relay.reconnectEnabled = true
        }
        // Evict one-shot ephemeral relays, but keep autoReconnect=true ephemerals (active live streams)
        val toEvict = mutableListOf<String>()
        for ((url, relay) in ephemeralRelays) {
            if (relay.autoReconnect) {
                relay.resetBackoff()
                relay.disconnect()
                subscriptionTracker.untrackRelay(url)
                relay.connect()
                relay.reconnectEnabled = true
            } else {
                toEvict.add(url)
            }
        }
        for (url in toEvict) {
            val relay = ephemeralRelays.remove(url) ?: continue
            relay.reconnectEnabled = false  // Suppress onFailure errors from disconnect()
            relay.disconnect()
            ephemeralLastUsed.remove(url)
            if (localRelay?.config?.url != url) {
                relayIndex.remove(url)
                cancelRelayJobs(url)
                activeSubscriptions.remove(url)
                subscriptionTracker.untrackRelay(url)
                authenticatedRelays.remove(url)
            }
        }
        if (localRelayConfig?.enabled == true && localRelay?.isConnected != true) {
            resumeLocalRelay()
        }
        isReconnecting = false
        val total = relays.size + dmRelays.size
        Log.d("RLC", "[Pool] reconnectAll() END — reconnected $total relays, activeSubs remaining=${activeSubscriptions.size}")
        if (DiagnosticLogger.isEnabled) {
            val retainedSubs = activeSubscriptions.values.flatMap { it.keys }.distinct()
            DiagnosticLogger.log("RECONNECT", "reconnectAll completed — $total relays, retainedSubs=$retainedSubs")
        }
        updateConnectedCount()
        return total
    }

    /**
     * Force-reconnects ALL relays by tearing down every WebSocket (even "connected" ones)
     * and rebuilding from scratch. Use this after a long background pause where server-side
     * subscriptions have been silently dropped.
     */
    fun forceReconnectAll() {
        if (torSwitchInProgress) {
            Log.d("RLC", "[Pool] forceReconnectAll() skipped — Tor switch in progress")
            return
        }
        clearAuthSessions()
        Log.d("RLC", "[Pool] forceReconnectAll() START — persistent=${relays.size} dm=${dmRelays.size} ephemeral=${ephemeralRelays.size}")
        reconnectGeneration++
        _reconnectGenFlow.value = reconnectGeneration
        isReconnecting = true
        // Server-side subscriptions are dead — clear tracker so fresh REQs are sent
        subscriptionTracker.clear()
        activeSubscriptions.clear()
        // Clear all cooldowns — background failures shouldn't block reconnection
        relayCooldowns.clear()
        // Tear down and reconnect persistent relays
        for (relay in relays) {
            relay.resetBackoff()
            relay.reconnectEnabled = false  // Suppress onFailure errors from disconnect()
            relay.disconnect()
            relay.connect()
            relay.reconnectEnabled = true
        }
        // Tear down and reconnect DM relays
        for (relay in dmRelays) {
            if (relays.contains(relay)) continue  // shared instance already reconnected above (R3-3)
            relay.resetBackoff()
            relay.reconnectEnabled = false  // Suppress onFailure errors from disconnect()
            relay.disconnect()
            relay.connect()
            relay.reconnectEnabled = true
        }
        // Tear down and reconnect group chat relays
        for (relay in groupRelays.values) {
            relay.resetBackoff()
            relay.reconnectEnabled = false  // Suppress onFailure errors from disconnect()
            relay.disconnect()
            relay.connect()
            relay.reconnectEnabled = true
        }
        // Evict all ephemeral relays — they'll be recreated on demand
        for ((url, relay) in ephemeralRelays) {
            relay.reconnectEnabled = false  // Suppress onFailure errors from disconnect()
            relay.disconnect()
            if (localRelay?.config?.url != url) {
                relayIndex.remove(url)
                cancelRelayJobs(url)
                authenticatedRelays.remove(url)
            }
        }
        ephemeralRelays.clear()
        ephemeralLastUsed.clear()
        if (localRelayConfig?.enabled == true && localRelay?.isConnected != true) {
            resumeLocalRelay()
        }
        isReconnecting = false
        Log.d("RLC", "[Pool] forceReconnectAll() END — all subs/trackers cleared")
        if (DiagnosticLogger.isEnabled) {
            DiagnosticLogger.log("RECONNECT", "forceReconnectAll completed — all subs cleared")
        }
        updateConnectedCount()
    }

    /**
     * Suspends until at least [minCount] relays are connected, or [timeoutMs] elapses.
     * Returns the connected count at the time of resolution.
     */
    suspend fun awaitAnyConnected(minCount: Int = 1, timeoutMs: Long = 10_000): Int {
        val current = _connectedCount.value
        if (current >= minCount) {
            Log.d("RLC", "[Pool] awaitAnyConnected($minCount) — already at $current, returning immediately")
            return current
        }
        Log.d("RLC", "[Pool] awaitAnyConnected($minCount) — currently $current, waiting up to ${timeoutMs}ms...")
        withTimeoutOrNull(timeoutMs) {
            _connectedCount.first { it >= minCount }
        }
        val result = _connectedCount.value
        Log.d("RLC", "[Pool] awaitAnyConnected($minCount) — resolved with $result")
        return result
    }

    fun closeOnAllRelays(subscriptionId: String) {
        Log.d("RLC", "[Pool] closeOnAllRelays($subscriptionId)")
        if (subscriptionId.startsWith("feed")) {
            Log.d("RLC", "[Pool] closing feed sub — total events=$feedEventCounter deduped=$feedEventDedupCounter")
            feedEventCounter = 0
            feedEventDedupCounter = 0
        }
        subscriptionTracker.untrackAll(subscriptionId)
        dmTemplateSubs.remove(subscriptionId)
        subEventCounts.remove(subscriptionId)
        subStartTimes.remove(subscriptionId)
        for (relayMap in activeSubscriptions.values) {
            relayMap.remove(subscriptionId)
        }
        val msg = ClientMessage.close(subscriptionId)
        for (relay in relays) relay.send(msg)
        for (relay in dmRelays) if (!relays.contains(relay)) relay.send(msg)
        for (relay in groupRelays.values) relay.send(msg)
        for (relay in ephemeralRelays.values) relay.send(msg)
    }

    fun cleanupEphemeralRelays() {
        val now = System.currentTimeMillis()
        val stale = ephemeralLastUsed.filter { (url, ts) ->
            now - ts > 5 * 60 * 1000 && ephemeralRelays[url]?.autoReconnect != true
        }.keys
        for (url in stale) {
            ephemeralRelays.remove(url)?.disconnect()
            ephemeralLastUsed.remove(url)
            relayIndex.remove(url)
            cancelRelayJobs(url)
            activeSubscriptions.remove(url)
            subscriptionTracker.untrackRelay(url)
            authenticatedRelays.remove(url)
        }
        // Clear expired cooldowns
        val expiredCooldowns = relayCooldowns.filter { now >= it.value }.keys
        for (url in expiredCooldowns) {
            relayCooldowns.remove(url)
        }
    }

    /** Close [subscriptionId] only on specific [urls] (used by bounded one-shot queries). */
    fun closeOnRelays(urls: Collection<String>, subscriptionId: String) {
        subscriptionTracker.untrackAll(subscriptionId)
        dmTemplateSubs.remove(subscriptionId)
        subEventCounts.remove(subscriptionId)
        subStartTimes.remove(subscriptionId)
        val msg = ClientMessage.close(subscriptionId)
        for (url in urls) {
            activeSubscriptions[url]?.remove(subscriptionId)
            relayIndex[url]?.send(msg, queueIfDisconnected = false)
        }
    }

    /**
     * Bounded one-shot query across [urls]:
     * - Attaches event/EOSE/CLOSED/disconnect collectors with UNDISPATCHED before sending
     * - Awaits WebSocket connection per relay concurrently before sending REQ (no duplicate REQs)
     * - Completes each relay cleanly on EOSE, CLOSED, disconnect, or connect timeout
     * - Always sends CLOSE on queried relays in finally
     */
    suspend fun queryRelays(
        urls: List<String>,
        subId: String,
        filters: List<Filter>,
        timeoutMs: Long,
        bypassCooldown: Boolean = true,
        onEvent: suspend (RelayEvent) -> Unit
    ): QueryRelaysResult {
        if (filters.isEmpty()) return QueryRelaysResult(0, 0, 0, 0, 0)
        val targets = urls.asSequence()
            .mapNotNull { raw ->
                val trimmed = raw.trim()
                when {
                    RelayConfig.isValidUrl(trimmed) -> RelayConfig.publicationUrl(trimmed) ?: trimmed
                    RelayConfig.isLocalRelayUrl(trimmed) -> trimmed
                    else -> null
                }
            }
            .filter { it !in blockedUrls }
            .distinct()
            .toList()
        if (targets.isEmpty()) return QueryRelaysResult(0, 0, 0, 0, 0)

        val targetSet = targets.toSet()
        val reqMsg = ClientMessage.req(subId, filters)
        val sentRelays = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val eoseRelays = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val closedRelays = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val failedRelays = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val doneRelays = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val allDone = CompletableDeferred<Unit>()

        fun markDone(url: String, bucket: MutableSet<String>) {
            if (url !in targetSet) return
            if (doneRelays.add(url)) {
                bucket.add(url)
                if (doneRelays.size >= targets.size) {
                    allDone.complete(Unit)
                }
            }
        }

        val eventJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            relayEvents.collect { re ->
                if (re.subscriptionId == subId && re.relayUrl in targetSet) {
                    onEvent(re)
                }
            }
        }
        val eoseJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            eoseByRelay.collect { (url, sid) ->
                if (sid == subId && url in targetSet) {
                    markDone(url, eoseRelays)
                }
            }
        }
        val closedJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            subscriptionClosed.collect { (url, sid, _) ->
                if (sid == subId && url in targetSet) {
                    markDone(url, closedRelays)
                }
            }
        }
        val discJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            relayDisconnected.collect { url ->
                if (url in targetSet && url in sentRelays) {
                    markDone(url, failedRelays)
                }
            }
        }

        val connectTimeout = minOf(timeoutMs, if (HttpClientFactory.isTorActive()) 10_000L else 4_500L)
        try {
            val sendJobs = targets.map { url ->
                scope.async {
                    if (bypassCooldown) relayCooldowns.remove(url)
                    val relay = ensureQueryableRelay(url)
                    if (relay == null) {
                        markDone(url, failedRelays)
                        return@async
                    }
                    relay.resetBackoff()
                    if (!relay.isConnected) {
                        relay.connect()
                        if (!relay.awaitConnected(connectTimeout)) {
                            markDone(url, failedRelays)
                            return@async
                        }
                    }
                    if (!subscriptionTracker.hasCapacity(url, subId)) {
                        markDone(url, failedRelays)
                        return@async
                    }
                    subscriptionTracker.track(url, subId)
                    if (ephemeralRelays.containsKey(url)) {
                        ephemeralLastUsed[url] = System.currentTimeMillis()
                    }
                    sentRelays.add(url)
                    subStartTimes.putIfAbsent(subId, System.currentTimeMillis())
                    if (!relay.send(reqMsg, queueIfDisconnected = false)) {
                        markDone(url, failedRelays)
                    }
                }
            }
            withTimeoutOrNull(timeoutMs) {
                sendJobs.awaitAll()
                allDone.await()
            }
        } finally {
            eventJob.cancel()
            eoseJob.cancel()
            closedJob.cancel()
            discJob.cancel()
            closeOnRelays(targets, subId)
        }

        val timedOut = (targets.size - doneRelays.size).coerceAtLeast(0)
        return QueryRelaysResult(
            queriedCount = targets.size,
            eoseCount = eoseRelays.size,
            closedCount = closedRelays.size,
            failedCount = failedRelays.size,
            timedOutCount = timedOut
        )
    }

    private fun ensureQueryableRelay(url: String): Relay? {
        relayIndex[url]?.let { return it }
        if (url in blockedUrls) return null
        if (!RelayConfig.isValidUrl(url) && !RelayConfig.isLocalRelayUrl(url)) return null
        if (ephemeralRelays.size >= effectiveMaxEphemeral()) {
            val lruEntry = ephemeralLastUsed
                .filter { (candidateUrl, _) -> ephemeralRelays[candidateUrl]?.autoReconnect != true }
                .minByOrNull { it.value }
            if (lruEntry != null) {
                val evictUrl = lruEntry.key
                ephemeralRelays.remove(evictUrl)?.disconnect()
                ephemeralLastUsed.remove(evictUrl)
                relayIndex.remove(evictUrl)
                cancelRelayJobs(evictUrl)
                activeSubscriptions.remove(evictUrl)
                subscriptionTracker.untrackRelay(evictUrl)
                updateConnectedCount()
            } else {
                return null
            }
        }
        val relay = ephemeralRelays.computeIfAbsent(url) {
            val created = Relay(RelayConfig(url, read = true, write = false), clientProviderFor(url), scope)
            created.autoReconnect = false
            wireByteTracking(created)
            relayIndex[url] = created
            collectMessages(created)
            created
        }
        ephemeralLastUsed[url] = System.currentTimeMillis()
        return relay
    }

    /**
     * Pre-connect an ephemeral relay without sending a message. Use this to start
     * the WebSocket connection early so it's ready when the first REQ arrives.
     */
    fun preConnectEphemeral(url: String) {
        if (url in blockedUrls) return
        if (!RelayConfig.isValidUrl(url) && !RelayConfig.isLocalRelayUrl(url)) return
        if (ephemeralRelays.containsKey(url) || relayIndex.containsKey(url)) return
        if (ephemeralRelays.size >= effectiveMaxEphemeral()) return
        val relay = Relay(RelayConfig(url, read = true, write = false), clientProviderFor(url), scope)
        relay.autoReconnect = false
        wireByteTracking(relay)
        relayIndex[url] = relay
        collectMessages(relay)
        ephemeralRelays[url] = relay
        ephemeralLastUsed[url] = System.currentTimeMillis()
        relay.connect()
        Log.d("RLC", "[Pool] preConnectEphemeral($url)")
    }

    fun disconnectRelay(url: String) {
        relayIndex.remove(url)?.disconnect()
        relays.removeAll { it.config.url == url }
        dmRelays.removeAll { it.config.url == url }
        ephemeralRelays.remove(url)
        ephemeralLastUsed.remove(url)
        authenticatedRelays.remove(url)
        subscriptionTracker.untrackRelay(url)
        cancelRelayJobs(url)
        updateConnectedCount()
    }

    fun getRelayUrls(): List<String> = relays.map { it.config.url }

    fun getDmRelayUrls(): List<String> = dmRelays.map { it.config.url }

    fun getReadRelayUrls(): List<String> = relays.filter { it.config.read }.map { it.config.url }

    fun getWriteRelayUrls(): List<String> =
        relays.filter { it.config.write && it.config.url !in generalReadOnlyUrls }.map { it.config.url }

    /** Test hooks (R3-3 regression coverage) — mirror setPendingAuthForTest pattern. */
    internal fun registerSubForTest(url: String, subId: String, messageJson: String) {
        activeSubscriptions.getOrPut(url) { java.util.concurrent.ConcurrentHashMap() }[subId] = messageJson
    }

    internal fun activeSubsForTest(url: String): Map<String, String>? = activeSubscriptions[url]?.toMap()

    fun getEphemeralCount(): Int = ephemeralRelays.size

    fun getEphemeralRelayUrls(): List<String> = ephemeralRelays.keys.toList()

    fun getAllRelayUrls(): List<String> {
        val urls = mutableListOf<String>()
        urls.addAll(relays.map { it.config.url })
        urls.addAll(dmRelays.map { it.config.url })
        urls.addAll(ephemeralRelays.keys)
        return urls
    }

    fun isRelayConnected(url: String): Boolean =
        (localRelay?.takeIf { it.config.url == url } ?: relayIndex[url])?.isConnected == true

    /** Clear cooldown for a specific relay so it can be retried immediately. */
    fun clearCooldown(url: String) {
        relayCooldowns.remove(url)
    }

    /** Returns remaining cooldown in seconds, or 0 if not on cooldown. */
    fun getRelayCooldownRemaining(url: String): Int {
        val until = relayCooldowns[url] ?: return 0
        val remaining = until - System.currentTimeMillis()
        return if (remaining > 0) (remaining / 1000).toInt() + 1 else 0
    }

    /** Disable auto-reconnect on ephemeral relays so they can be evicted naturally. */
    fun releaseEphemeralRelays(urls: List<String>) {
        for (url in urls) {
            ephemeralRelays[url]?.autoReconnect = false
        }
    }

    fun clearSeenEvents() {
        synchronized(seenLock) {
            seenEvents.evictAll()
        }
    }

    // --- Local relay management (Citrine / LAN) ---

    private fun bindLocalRelayCallbacks(relay: Relay) {
        relay.reconnectOnNormalClose = true
        relay.onConnectionStateChanged = { connected ->
            if (localRelay === relay) {
                if (connected) {
                    _localRelayStatus.value = LocalRelayStatus.Connected
                } else if (localRelayConfig?.enabled != true) {
                    _localRelayStatus.value = LocalRelayStatus.Disabled
                }
            }
        }
        relay.onFailureEvent = { failure ->
            if (localRelay === relay && localRelayConfig?.enabled == true) {
                val friendly = if (failure.message.contains("timeout", ignoreCase = true)) {
                    "relay accepted the connection but isn't answering — stop and start the relay in its app (e.g. Citrine)"
                } else failure.message
                _localRelayStatus.value = LocalRelayStatus.Error(friendly)
                addConsoleEntry(ConsoleLogEntry(
                    relayUrl = relay.config.url,
                    type = ConsoleLogType.CONN_FAILURE,
                    message = failure.message
                ))
            }
        }
        relay.onClosedEvent = { code, reason ->
            if (localRelay === relay && localRelayConfig?.enabled == true) {
                val detail = if (reason.isNotBlank()) "Closed ($code: $reason)" else "Disconnected (code $code)"
                _localRelayStatus.value = LocalRelayStatus.Error(detail)
                addConsoleEntry(ConsoleLogEntry(
                    relayUrl = relay.config.url,
                    type = ConsoleLogType.CONN_CLOSED,
                    message = detail
                ))
            }
        }
    }

    fun updateLocalRelay(config: LocalRelayConfig?, userPubkey: String?) {
        synchronized(localRelayLock) {
            localRelayUserPubkey = userPubkey
            val oldRelay = localRelay
            val oldUrl = oldRelay?.config?.url

            if (config == null || !config.enabled || !RelayConfig.isLocalRelayUrl(config.url)) {
                if (oldRelay != null) {
                    oldRelay.reconnectEnabled = false
                    oldRelay.forceDisconnect()
                    cancelRelayJobs(oldRelay.config.url)
                    if (relayIndex[oldRelay.config.url] === oldRelay) {
                        relayIndex.remove(oldRelay.config.url)
                    }
                    localRelay = null
                    localRelayConfig = config
                    Log.d("RLC", "[Pool] local relay disconnected: $oldUrl")
                } else {
                    localRelayConfig = config
                }
                _localRelayStatus.value = LocalRelayStatus.Disabled
                return
            }

            // Evict any prior ephemeral socket or cooldown on this local URL so it
            // cannot collide with localRelay or wipe relayIndex during reconnectAll().
            ephemeralRelays.remove(config.url)?.let { eph ->
                if (eph !== oldRelay) {
                    eph.reconnectEnabled = false
                    eph.forceDisconnect()
                }
            }
            ephemeralLastUsed.remove(config.url)
            relayCooldowns.remove(config.url)
            healthTracker?.clearBadRelay(config.url)

            localRelayConfig = config

            if (oldRelay != null && oldUrl == config.url) {
                bindLocalRelayCallbacks(oldRelay)
                relayIndex[config.url] = oldRelay
                oldRelay.reconnectEnabled = true
                if (oldRelay.isConnected) {
                    _localRelayStatus.value = LocalRelayStatus.Connected
                } else {
                    oldRelay.resetBackoff()
                    if (_localRelayStatus.value is LocalRelayStatus.Disabled) {
                        _localRelayStatus.value = LocalRelayStatus.Connecting
                    }
                    oldRelay.connect()
                }
                return
            }

            if (oldRelay != null) {
                oldRelay.reconnectEnabled = false
                oldRelay.forceDisconnect()
                cancelRelayJobs(oldRelay.config.url)
                if (relayIndex[oldRelay.config.url] === oldRelay) {
                    relayIndex.remove(oldRelay.config.url)
                }
            }

            _localRelayStatus.value = LocalRelayStatus.Connecting
            val relayConfig = RelayConfig(config.url, read = true, write = true)
            val relay = Relay(relayConfig, localClientProvider, scope)
            localRelay = relay
            relayIndex[config.url] = relay
            bindLocalRelayCallbacks(relay)
            collectMessages(relay)
            relay.connect()
            Log.d("RLC", "[Pool] local relay connecting: ${config.url}")
        }
    }

    /** Force an immediate fresh local relay connection, replacing any stuck socket or backoff. */
    fun reconnectLocalRelay(configOverride: LocalRelayConfig? = null, userPubkey: String? = null) {
        synchronized(localRelayLock) {
            if (userPubkey != null) localRelayUserPubkey = userPubkey
            val cfg = configOverride ?: localRelayConfig ?: return
            if (!cfg.enabled || !RelayConfig.isLocalRelayUrl(cfg.url)) return
            localRelayConfig = cfg

            ephemeralRelays.remove(cfg.url)?.let { eph ->
                eph.reconnectEnabled = false
                eph.forceDisconnect()
            }
            ephemeralLastUsed.remove(cfg.url)
            relayCooldowns.remove(cfg.url)
            healthTracker?.clearBadRelay(cfg.url)

            localRelay?.let { old ->
                old.reconnectEnabled = false
                old.forceDisconnect()
                cancelRelayJobs(old.config.url)
                if (relayIndex[old.config.url] === old) {
                    relayIndex.remove(old.config.url)
                }
            }

            _localRelayStatus.value = LocalRelayStatus.Connecting
            val relay = Relay(RelayConfig(cfg.url, read = true, write = true), localClientProvider, scope)
            localRelay = relay
            relayIndex[cfg.url] = relay
            bindLocalRelayCallbacks(relay)
            collectMessages(relay)
            relay.connect()
            Log.d("RLC", "[Pool] local relay force-reconnect: ${cfg.url}")
        }
    }

    /** Disconnect local relay socket but preserve references for cheap resume. */
    fun pauseLocalRelay() {
        synchronized(localRelayLock) {
            val relay = localRelay ?: return
            relay.reconnectEnabled = false
            relay.disconnect()
            if (localRelayConfig?.enabled == true) {
                _localRelayStatus.value = LocalRelayStatus.Connecting
            }
            Log.d("RLC", "[Pool] local relay paused: ${relay.config.url}")
        }
    }

    /** Reconnect local relay if still configured and enabled. */
    fun resumeLocalRelay() {
        synchronized(localRelayLock) {
            val cfg = localRelayConfig ?: return
            if (!cfg.enabled) return
            val relay = localRelay
            if (relay == null) {
                updateLocalRelay(cfg, localRelayUserPubkey)
                return
            }
            bindLocalRelayCallbacks(relay)
            relay.reconnectEnabled = true
            relay.resetBackoff()
            relayIndex[cfg.url] = relay
            if (relay.isConnected) {
                _localRelayStatus.value = LocalRelayStatus.Connected
            } else {
                relay.forceDisconnect()
                _localRelayStatus.value = LocalRelayStatus.Connecting
                relay.connect()
            }
            Log.d("RLC", "[Pool] local relay resumed: ${relay.config.url}")
        }
    }

    fun getLocalRelayUrl(): String? = localRelayConfig?.takeIf { it.enabled }?.url

    /** Send a message to the local relay if configured and connected. Fire-and-forget. */
    fun sendToLocalRelay(message: String): Boolean {
        val relay = localRelay ?: return false
        if (localRelayConfig?.enabled != true) return false
        return relay.send(message)
    }

    private fun shouldForwardToLocalRelay(event: NostrEvent): Boolean {
        val config = localRelayConfig ?: return false
        if (!config.enabled) return false
        if (localRelay == null) return false
        if (event.kind !in config.kinds) return false
        return when (config.writePolicy) {
            LocalRelayWritePolicy.OWN_NOTES -> event.pubkey == localRelayUserPubkey
            LocalRelayWritePolicy.TAGGED -> {
                event.pubkey == localRelayUserPubkey ||
                    event.tags.any { it.size >= 2 && it[0] == "p" && it[1] == localRelayUserPubkey }
            }
            LocalRelayWritePolicy.ALL_NOTES -> true
        }
    }

    fun disconnectAll() {
        clearAuthSessions()
        relays.forEach { it.forceDisconnect() }
        relays.clear()
        dmRelays.forEach { it.forceDisconnect() }
        dmRelays.clear()
        groupRelays.values.forEach { it.forceDisconnect() }
        groupRelays.clear()
        ephemeralRelays.values.forEach { it.forceDisconnect() }
        ephemeralRelays.clear()
        ephemeralLastUsed.clear()
        relayCooldowns.clear()
        synchronized(localRelayLock) {
            localRelay?.forceDisconnect()
            localRelay = null
            localRelayConfig = null
            _localRelayStatus.value = LocalRelayStatus.Disabled
        }
        relayIndex.clear()
        relayJobs.values.forEach { it.cancel() }
        relayJobs.clear()
        subscriptionTracker.clear()
        activeSubscriptions.clear()
        serverClosedSubscriptions.clear()
        unsupportedCounts.clear()
        _connectedCount.value = 0
    }
}
