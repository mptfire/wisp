package com.wisp.app.repo

import com.wisp.app.nostr.Nip05
import com.wisp.app.nostr.Nip05Result
import com.wisp.app.relay.HttpClientFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

enum class Nip05Status {
    UNKNOWN,
    VERIFYING,
    /** Pubkey matched — permanent, never rechecked. */
    VERIFIED,
    /** Server returned a different pubkey — impersonation. Permanent. */
    IMPERSONATOR,
    /** Server unreachable or parse error — temporary, can retry. */
    ERROR
}

class Nip05Repository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val statusCache = ConcurrentHashMap<String, Nip05Status>()
    private val identifierCache = ConcurrentHashMap<String, String>()
    private val clearnetSemaphore = Semaphore(8)
    private val torSemaphore = Semaphore(3)
    private val statusObservations = KeyedObservation<String, Nip05Status>(Any()) { pubkey ->
        statusCache[pubkey] ?: Nip05Status.UNKNOWN
    }

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    init {
        // Clear transient ERROR / stuck VERIFYING entries when Tor toggles so badges recover cleanly.
        scope.launch {
            HttpClientFactory.clientGeneration.drop(1).collect {
                val clearedKeys = mutableListOf<String>()
                statusCache.entries.removeIf { (pk, st) ->
                    val drop = st == Nip05Status.ERROR || st == Nip05Status.VERIFYING
                    if (drop) clearedKeys.add(pk)
                    drop
                }
                if (clearedKeys.isNotEmpty()) {
                    clearedKeys.forEach { statusObservations.publish(it) }
                    _version.value++
                }
            }
        }
    }

    private val httpClient
        get() = HttpClientFactory.getNip05Client()

    fun clear() {
        statusCache.clear()
        identifierCache.clear()
        statusObservations.publishAll()
        _version.value++
    }

    fun getStatus(pubkey: String): Nip05Status = statusCache[pubkey] ?: Nip05Status.UNKNOWN

    /** Per-pubkey status stream to avoid global recomposition storms across feed cards. */
    fun statusFlow(pubkey: String): Flow<Nip05Status> = statusObservations.observe(pubkey)

    /**
     * Called at render time. Returns cached result immediately or kicks off
     * a background fetch if this pubkey hasn't been checked yet.
     * VERIFIED and IMPERSONATOR are permanent. ERROR can be retried via [retry].
     */
    fun checkOrFetch(pubkey: String, nip05Identifier: String) {
        identifierCache[pubkey] = nip05Identifier
        val current = statusCache[pubkey]
        if (current != null) return

        launchVerification(pubkey, nip05Identifier)
    }

    /**
     * Retry verification for a pubkey currently in ERROR state.
     */
    fun retry(pubkey: String) {
        val current = statusCache[pubkey]
        if (current != Nip05Status.ERROR) return
        val identifier = identifierCache[pubkey] ?: return

        launchVerification(pubkey, identifier)
    }

    private fun launchVerification(pubkey: String, nip05Identifier: String) {
        if (statusCache.putIfAbsent(pubkey, Nip05Status.VERIFYING) == Nip05Status.VERIFYING) return
        statusCache[pubkey] = Nip05Status.VERIFYING
        statusObservations.publish(pubkey)

        scope.launch {
            val isTor = HttpClientFactory.isTorActive()
            val sem = if (isTor) torSemaphore else clearnetSemaphore
            val timeoutMs = if (isTor) 16_000L else 9_000L
            val result = sem.withPermit {
                withTimeoutOrNull(timeoutMs) {
                    Nip05.verify(nip05Identifier, pubkey, httpClient)
                } ?: Nip05Result.ERROR
            }
            statusCache[pubkey] = when (result) {
                Nip05Result.VERIFIED -> Nip05Status.VERIFIED
                Nip05Result.MISMATCH -> Nip05Status.IMPERSONATOR
                Nip05Result.ERROR -> Nip05Status.ERROR
            }
            statusObservations.publish(pubkey)
            _version.value++
        }
    }
}
