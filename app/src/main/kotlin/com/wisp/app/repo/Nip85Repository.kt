package com.wisp.app.repo

import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class Nip85Assertion(
    val targetPubkey: String,
    val providerPubkey: String,
    val rank: Int? = null,
    val followers: Long? = null,
    val muters: Int? = null,
    val reporters: Int? = null,
    val hops: Int? = null,
    val createdAt: Long = 0L,
    val fetchedAtMs: Long = System.currentTimeMillis()
) {
    /** Surfaces a clear caution pill when the network broadly flags an account as spam/impersonator. */
    val hasNetworkWarning: Boolean
        get() = (reporters ?: 0) >= REPORT_WARNING_THRESHOLD || (muters ?: 0) >= MUTE_WARNING_THRESHOLD

    companion object {
        const val REPORT_WARNING_THRESHOLD = 3
        const val MUTE_WARNING_THRESHOLD = 10
    }
}

/**
 * Opt-in NIP-85 Trusted Assertions (`kind: 10040` provider list + `kind: 30382` user assertions).
 *
 * Security & privacy invariants:
 * - Strictly opt-in (`SafetyPreferences.nip85Enabled` defaults to `false`). When off, makes ZERO
 *   network requests.
 * - Routes all queries through `RelayPool.queryRelays` (honouring Tor SOCKS5 + fail-closed DNS).
 * - Verifies BIP-340 Schnorr signatures (`event.verifySignature()`) fail-closed before accepting
 *   or caching any `kind: 30382` assertion.
 * - Validates relay URLs via `RelayConfig.isValidUrl` (rejects cleartext non-loopback & userinfo).
 * - Cleared on logout and account switch.
 */
class Nip85Repository {
    private val cache = ConcurrentHashMap<String, Nip85Assertion>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    private val _assertions = MutableStateFlow<Map<String, Nip85Assertion>>(emptyMap())
    val assertions: StateFlow<Map<String, Nip85Assertion>> = _assertions

    fun getCached(pubkeyHex: String, nowMs: Long = System.currentTimeMillis()): Nip85Assertion? {
        val key = pubkeyHex.lowercase()
        val entry = cache[key] ?: return null
        if (nowMs - entry.fetchedAtMs > CACHE_TTL_MS) {
            cache.remove(key)
            return null
        }
        return entry
    }

    suspend fun fetchAssertion(
        targetPubkey: String,
        relayPool: RelayPool,
        safetyPrefs: SafetyPreferences
    ): Nip85Assertion? {
        if (!safetyPrefs.nip85Enabled.value) return null
        val normalizedTarget = targetPubkey.trim().lowercase()
        if (!HEX_64_REGEX.matches(normalizedTarget)) return null

        getCached(normalizedTarget)?.let { return it }

        val relayUrl = RelayConfig.publicationUrl(safetyPrefs.nip85RelayUrl.value.trim())
            ?.takeIf { RelayConfig.isValidUrl(it) }
            ?: return null
        if (!inFlight.add(normalizedTarget)) return getCached(normalizedTarget)

        return try {
            withContext(Dispatchers.IO) {
                val pinnedProvider = safetyPrefs.nip85ProviderPubkey.value
                    ?.trim()?.lowercase()?.takeIf { HEX_64_REGEX.matches(it) }
                val filter = Filter(
                    kinds = listOf(KIND_USER_ASSERTION),
                    authors = pinnedProvider?.let { listOf(it) },
                    dTags = listOf(normalizedTarget),
                    limit = 3
                )
                var best: Nip85Assertion? = null
                relayPool.queryRelays(
                    urls = listOf(relayUrl),
                    subId = "nip85-${normalizedTarget.take(8)}",
                    filters = listOf(filter),
                    timeoutMs = if (HttpClientFactory.isTorActive()) 8_000L else 3_500L
                ) { re ->
                    val parsed = parseAssertionEvent(
                        event = re.event,
                        expectedTargetPubkey = normalizedTarget,
                        requireValidSignature = true
                    ) ?: return@queryRelays
                    if (pinnedProvider != null && parsed.providerPubkey != pinnedProvider) return@queryRelays
                    val cur = best
                    if (cur == null || parsed.createdAt > cur.createdAt) {
                        best = parsed
                    }
                }
                if (best != null) {
                    cache[normalizedTarget] = best!!
                    _assertions.value = cache.toMap()
                }
                best
            }
        } finally {
            inFlight.remove(normalizedTarget)
        }
    }

    /**
     * Fetches the signed-in user's own `kind: 10040` Trusted Assertion provider list and,
     * if a valid `30382:rank` or `30382:followers` entry is found, persists it in `SafetyPreferences`.
     */
    suspend fun syncUserProviders(
        myPubkeyHex: String,
        relayPool: RelayPool,
        safetyPrefs: SafetyPreferences
    ): Pair<String, String?>? {
        if (!safetyPrefs.nip85Enabled.value) return null
        val normalizedMe = myPubkeyHex.trim().lowercase()
        if (!HEX_64_REGEX.matches(normalizedMe)) return null
        return withContext(Dispatchers.IO) {
            val urls = (relayPool.getReadRelayUrls().take(4) + RelayConfig.DEFAULT_INDEXER_RELAYS).distinct()
            val filter = Filter(kinds = listOf(KIND_PROVIDER_LIST), authors = listOf(normalizedMe), limit = 1)
            var newestEvent: NostrEvent? = null
            relayPool.queryRelays(
                urls = urls,
                subId = "nip85-10040-${normalizedMe.take(8)}",
                filters = listOf(filter),
                timeoutMs = if (HttpClientFactory.isTorActive()) 8_000L else 3_500L
            ) { re ->
                if (re.event.kind == KIND_PROVIDER_LIST &&
                    re.event.pubkey.equals(normalizedMe, ignoreCase = true) &&
                    re.event.verifySignature()
                ) {
                    if (newestEvent == null || re.event.created_at > newestEvent!!.created_at) {
                        newestEvent = re.event
                    }
                }
            }
            val parsed = newestEvent?.let { parseProviderListEvent(it) }
            if (parsed != null) {
                safetyPrefs.setNip85ProviderPubkey(parsed.first)
                if (parsed.second != null) {
                    safetyPrefs.setNip85RelayUrl(parsed.second!!)
                }
                clear()
            }
            parsed
        }
    }

    fun clear() {
        cache.clear()
        inFlight.clear()
        _assertions.value = emptyMap()
    }

    companion object {
        const val KIND_PROVIDER_LIST = 10040
        const val KIND_USER_ASSERTION = 30382
        const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L
        const val BRAINSTORM_RELAY_URL = "wss://nip85.brainstorm.world"

        private val HEX_64_REGEX = Regex("^[0-9a-fA-F]{64}$")

        fun parseAssertionEvent(
            event: NostrEvent,
            expectedTargetPubkey: String? = null,
            requireValidSignature: Boolean = true,
            nowMs: Long = System.currentTimeMillis()
        ): Nip85Assertion? {
            if (event.kind != KIND_USER_ASSERTION) return null
            if (event.created_at > (nowMs / 1000L) + 300L) return null
            if (requireValidSignature && !event.verifySignature()) return null
            val target = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)
                ?.trim()?.lowercase()?.takeIf { HEX_64_REGEX.matches(it) }
                ?: return null
            if (expectedTargetPubkey != null && !target.equals(expectedTargetPubkey, ignoreCase = true)) {
                return null
            }
            val rank = event.tags.firstOrNull { it.size >= 2 && it[0] == "rank" }?.get(1)
                ?.trim()?.toIntOrNull()?.takeIf { it in 0..100 }
            val followers = event.tags.firstOrNull { it.size >= 2 && it[0] == "followers" }?.get(1)
                ?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
            val muters = event.tags.firstOrNull { it.size >= 2 && it[0] == "muters" }?.get(1)
                ?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
            val reporters = event.tags.firstOrNull { it.size >= 2 && it[0] == "reporters" }?.get(1)
                ?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
            val hops = event.tags.firstOrNull { it.size >= 2 && it[0] == "hops" }?.get(1)
                ?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
            if (rank == null && followers == null && muters == null && reporters == null && hops == null) {
                return null
            }
            return Nip85Assertion(
                targetPubkey = target,
                providerPubkey = event.pubkey.lowercase(),
                rank = rank,
                followers = followers,
                muters = muters,
                reporters = reporters,
                hops = hops,
                createdAt = event.created_at,
                fetchedAtMs = nowMs
            )
        }

        /**
         * Extracts `(providerPubkey, optionalValidatedRelayUrl)` from a NIP-85 `kind: 10040` event.
         * Prefers `"30382:rank"` over `"30382:followers"` over `"30382:muters"`.
         */
        fun parseProviderListEvent(event: NostrEvent): Pair<String, String?>? {
            if (event.kind != KIND_PROVIDER_LIST) return null
            val preferredTags = listOf("30382:rank", "30382:followers", "30382:muters", "30382:reporters")
            for (tagName in preferredTags) {
                val tag = event.tags.firstOrNull { it.size >= 2 && it[0] == tagName } ?: continue
                val pubkey = tag[1].trim().lowercase()
                if (!HEX_64_REGEX.matches(pubkey)) continue
                val relay = tag.getOrNull(2)?.trim()?.let { raw ->
                    RelayConfig.publicationUrl(raw)?.takeIf { RelayConfig.isValidUrl(it) }
                }
                return pubkey to relay
            }
            return null
        }
    }
}
