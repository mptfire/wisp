package com.wisp.app.repo

import com.wisp.app.db.EventPersistence
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.ProfileData
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class MentionCandidate(
    val profile: ProfileData,
    val isContact: Boolean
)

class MentionSearchRepository(
    private val profileRepo: ProfileRepository,
    private val contactRepo: ContactRepository,
    private val relayPool: RelayPool,
    private val keyRepo: KeyRepository
) {
    private val _candidates = MutableStateFlow<List<MentionCandidate>>(emptyList())
    val candidates: StateFlow<List<MentionCandidate>> = _candidates

    var eventPersistence: EventPersistence? = null

    private var relaySearchJob: Job? = null

    private fun matchesQuery(profile: ProfileData, lowerQuery: String): Boolean {
        return profile.name?.lowercase()?.contains(lowerQuery) == true ||
            profile.displayName?.lowercase()?.contains(lowerQuery) == true ||
            profile.nip05?.lowercase()?.contains(lowerQuery) == true
    }

    fun search(query: String, scope: CoroutineScope, priorityPubkeys: List<String> = emptyList()) {
        relaySearchJob?.cancel()
        relaySearchJob = null

        val followPubkeys = contactRepo.getFollowList().map { it.pubkey }.toSet()

        if (query.isBlank()) {
            val seen = mutableSetOf<String>()
            val limit = if (priorityPubkeys.isEmpty()) 5 else 8
            val priorityResults = priorityPubkeys.asSequence()
                .distinct()
                .filter { seen.add(it) }
                .mapNotNull { pk ->
                    profileRepo.get(pk)?.let { MentionCandidate(it, isContact = pk in followPubkeys) }
                }
            val contactResults = contactRepo.getFollowList().asSequence()
                .map { it.pubkey }
                .filter { seen.add(it) }
                .mapNotNull { pk ->
                    profileRepo.get(pk)?.let { MentionCandidate(it, isContact = true) }
                }
            _candidates.value = (priorityResults + contactResults).take(limit).toList()
            return
        }

        val lowerQuery = query.lowercase()
        val seenPubkeys = mutableSetOf<String>()
        val rankedLocal = mutableListOf<MentionCandidate>()

        for (pk in priorityPubkeys) {
            if (rankedLocal.size >= 8) break
            val profile = profileRepo.get(pk) ?: continue
            if (!matchesQuery(profile, lowerQuery)) continue
            if (seenPubkeys.add(profile.pubkey)) {
                rankedLocal.add(MentionCandidate(profile, isContact = pk in followPubkeys))
            }
        }

        for (pk in followPubkeys) {
            if (rankedLocal.size >= 8) break
            val profile = profileRepo.get(pk) ?: continue
            if (!matchesQuery(profile, lowerQuery)) continue
            if (seenPubkeys.add(profile.pubkey)) {
                rankedLocal.add(MentionCandidate(profile, isContact = true))
            }
        }

        if (rankedLocal.size < 8) {
            for (profile in profileRepo.search(query, limit = 20)) {
                if (rankedLocal.size >= 8) break
                if (seenPubkeys.add(profile.pubkey)) {
                    rankedLocal.add(MentionCandidate(profile, isContact = profile.pubkey in followPubkeys))
                }
            }
        }

        var localResults: List<MentionCandidate> = rankedLocal
        val persistence = eventPersistence
        if (localResults.size < 5 && persistence != null) {
            val remaining = 5 - localResults.size
            val events = persistence.searchProfiles(query, limit = 500)
            val dbResults = events.mapNotNull { event ->
                if (!seenPubkeys.add(event.pubkey)) return@mapNotNull null
                val profile = ProfileData.fromEvent(event) ?: return@mapNotNull null
                if (!matchesQuery(profile, lowerQuery)) return@mapNotNull null
                MentionCandidate(profile, isContact = event.pubkey in followPubkeys)
            }.take(remaining)
            if (dbResults.isNotEmpty()) {
                localResults = localResults + dbResults
            }
        }

        _candidates.value = localResults
        if (localResults.size >= 5) return

        val capturedLocal = localResults
        relaySearchJob = scope.launch(Dispatchers.IO) {
            delay(200)
            val subId = "mention-${System.nanoTime()}"
            val filter = Filter(kinds = listOf(0), search = query, limit = 10)
            val targets = (keyRepo.getSearchRelays() + RelayConfig.DEFAULT_SEARCH_RELAYS).distinct()
            val relayResults = mutableListOf<MentionCandidate>()
            val timeout = if (HttpClientFactory.isTorActive()) 8_000L else 3_500L
            relayPool.queryRelays(
                urls = targets,
                subId = subId,
                filters = listOf(filter),
                timeoutMs = timeout
            ) { ev ->
                profileRepo.updateFromEvent(ev.event)
                val profile = ProfileData.fromEvent(ev.event) ?: return@queryRelays
                if (seenPubkeys.add(profile.pubkey)) {
                    synchronized(relayResults) {
                        relayResults += MentionCandidate(profile, isContact = profile.pubkey in followPubkeys)
                        _candidates.value = capturedLocal + relayResults.toList()
                    }
                }
            }
        }
    }

    fun clear() {
        relaySearchJob?.cancel()
        relaySearchJob = null
        _candidates.value = emptyList()
    }
}
