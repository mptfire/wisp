package com.wisp.app.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.relay.RelayPool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * UI state for the onboarding topics step. Seeds curated popular Nostr topics
 * locally and tracks the user's selections. Publishing is delegated to the
 * existing FeedViewModel.followHashtag / createInterestSet APIs once the user
 * continues — this class only owns the pick-list UI state.
 */
class TopicOnboardingViewModel(app: Application) : AndroidViewModel(app) {

    private val _popularTopics = MutableStateFlow<List<String>>(emptyList())
    val popularTopics: StateFlow<List<String>> = _popularTopics

    private val _loadingPopular = MutableStateFlow(true)
    val loadingPopular: StateFlow<Boolean> = _loadingPopular

    private var allTopics: List<String> = emptyList()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _suggestions = MutableStateFlow<List<String>>(emptyList())
    val suggestions: StateFlow<List<String>> = _suggestions

    private val _selectedTopics = MutableStateFlow<Set<String>>(emptySet())
    val selectedTopics: StateFlow<Set<String>> = _selectedTopics

    private var loadJob: Job? = null

    fun load(relayPool: RelayPool) {
        if (loadJob != null) return
        loadJob = viewModelScope.launch {
            // Try loading NIP-51 curated interest sets from connected read relays,
            // with an immediate curated local fallback so onboarding never stalls.
            val relayTags = fetchRelayTopicSets(relayPool)
            val resolved = (relayTags + CURATED_TOPICS).distinct()
            _popularTopics.value = resolved.take(18)
            allTopics = resolved
            _loadingPopular.value = false
            filterSuggestions(_query.value)
        }
    }

    private suspend fun fetchRelayTopicSets(relayPool: RelayPool): List<String> {
        val urls = relayPool.getReadRelayUrls().take(3)
        if (urls.isEmpty()) return emptyList()
        val subId = "topics-onboarding-${System.currentTimeMillis()}"
        val filter = Filter(kinds = listOf(Nip51.KIND_INTEREST_SET), dTags = listOf("trending", "all"), limit = 6)
        val found = linkedSetOf<String>()
        return try {
            relayPool.queryRelays(
                urls = urls,
                subId = subId,
                filters = listOf(filter),
                timeoutMs = 2_500L
            ) { re ->
                if (re.event.kind == Nip51.KIND_INTEREST_SET) {
                    Nip51.parseInterestSet(re.event)?.hashtags?.let { found.addAll(it) }
                }
            }
            found.toList()
        } catch (e: Exception) {
            Log.d(TAG, "Relay topic fetch skipped: ${e.message}")
            emptyList()
        }
    }

    fun updateQuery(q: String) {
        _query.value = q
        filterSuggestions(q)
    }

    private fun filterSuggestions(q: String) {
        val trimmed = q.trim().lowercase().removePrefix("#")
        if (trimmed.isEmpty()) {
            _suggestions.value = emptyList()
            return
        }
        val selected = _selectedTopics.value
        _suggestions.value = allTopics.asSequence()
            .filter { it.contains(trimmed) && it !in selected }
            .sortedWith(compareBy({ !it.startsWith(trimmed) }, { it.length }, { it }))
            .take(20)
            .toList()
    }

    fun toggleTopic(topic: String) {
        val clean = topic.trim().lowercase().removePrefix("#")
        if (clean.isEmpty()) return
        val current = _selectedTopics.value
        _selectedTopics.value = if (clean in current) current - clean else current + clean
        filterSuggestions(_query.value)
    }

    fun addCustomTopic() {
        val clean = _query.value.trim().lowercase().removePrefix("#")
        if (clean.isEmpty()) return
        _selectedTopics.value = _selectedTopics.value + clean
        _query.value = ""
        _suggestions.value = emptyList()
    }

    fun reset() {
        loadJob?.cancel()
        loadJob = null
        _popularTopics.value = emptyList()
        _loadingPopular.value = true
        allTopics = emptyList()
        _query.value = ""
        _suggestions.value = emptyList()
        _selectedTopics.value = emptySet()
    }

    companion object {
        private const val TAG = "TopicOnboarding"
        private val CURATED_TOPICS = listOf(
            "nostr", "bitcoin", "lightning", "privacy", "photography",
            "music", "art", "tech", "freedom", "opensource",
            "linux", "security", "memes", "foodstr", "grownostr",
            "coffeechain", "plebchain", "design", "science", "books"
        )
    }
}
