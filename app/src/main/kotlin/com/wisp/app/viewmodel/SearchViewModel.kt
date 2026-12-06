package com.wisp.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip05
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrUriData
import com.wisp.app.nostr.ProfileData
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.QueryRelaysResult
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.MuteRepository
import com.wisp.app.toRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder

enum class SearchFilter { ALL, PEOPLE, NOTES }

sealed interface SearchStatus {
    data object Idle : SearchStatus
    data object Searching : SearchStatus
    data class Ready(val localOnly: Boolean = false, val note: String? = null) : SearchStatus
    data class Error(val message: String) : SearchStatus
}

/**
 * Result of looking up a [DirectTarget] (pasted npub/nevent/naddr/hex/NIP-05/hashtag).
 * [route] is where opening the match navigates; it can be known before the
 * event itself arrives (e.g. a nevent's id), or stay null if unresolved.
 */
data class DirectMatch(
    val target: DirectTarget,
    val isLoading: Boolean = true,
    val pubkey: String? = null,
    val profile: ProfileData? = null,
    val event: NostrEvent? = null,
    val route: String? = null
)

enum class RelayOption {
    DEFAULT,
    ALL_RELAYS,
    INDIVIDUAL
}

class SearchViewModel(app: Application) : AndroidViewModel(app) {
    private val keyRepo = KeyRepository(app)
    private val settingsPrefs = app.getSharedPreferences("wisp_settings", android.content.Context.MODE_PRIVATE)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    private val _filter = MutableStateFlow(SearchFilter.ALL)
    val filter: StateFlow<SearchFilter> = _filter

    // Relay selection
    private val _selectedRelayOption = MutableStateFlow(RelayOption.DEFAULT)
    val selectedRelayOption: StateFlow<RelayOption> = _selectedRelayOption

    private val _selectedRelayUrl = MutableStateFlow<String?>(null)
    val selectedRelayUrl: StateFlow<String?> = _selectedRelayUrl

    // User's kind-10007 search relays (live flow synced via SharedPreferences listener)
    val searchRelays: StateFlow<List<String>> = keyRepo.searchRelaysFlow

    private val _widerSearch = MutableStateFlow(false)
    val widerSearch: StateFlow<Boolean> = _widerSearch

    private val _useWotSearch = MutableStateFlow(true)
    val useWotSearch: StateFlow<Boolean> = _useWotSearch

    private val _searchStatus = MutableStateFlow<SearchStatus>(SearchStatus.Idle)
    val searchStatus: StateFlow<SearchStatus> = _searchStatus

    // Enhanced search filters & history
    private val _dateRange = MutableStateFlow(SearchDateRange.ANY)
    val dateRange: StateFlow<SearchDateRange> = _dateRange

    private val _mediaFilter = MutableStateFlow(SearchMediaFilter.ALL)
    val mediaFilter: StateFlow<SearchMediaFilter> = _mediaFilter

    private val _replyFilter = MutableStateFlow(SearchReplyFilter.ALL)
    val replyFilter: StateFlow<SearchReplyFilter> = _replyFilter

    private val _sortMode = MutableStateFlow(SearchSortMode.RECENT)
    val sortMode: StateFlow<SearchSortMode> = _sortMode

    private val _searchHistory = MutableStateFlow(SearchHistoryHelper.load(settingsPrefs))
    val searchHistory: StateFlow<List<String>> = _searchHistory

    // Author filter (for note search)
    private val _authorFilter = MutableStateFlow<ProfileData?>(null)
    val authorFilter: StateFlow<ProfileData?> = _authorFilter

    private val _authorSearchResults = MutableStateFlow<List<ProfileData>>(emptyList())
    val authorSearchResults: StateFlow<List<ProfileData>> = _authorSearchResults

    private val _isAuthorSearching = MutableStateFlow(false)
    val isAuthorSearching: StateFlow<Boolean> = _isAuthorSearching

    // Results
    private val _users = MutableStateFlow<List<ProfileData>>(emptyList())
    val users: StateFlow<List<ProfileData>> = _users

    private val _notes = MutableStateFlow<List<NostrEvent>>(emptyList())
    val notes: StateFlow<List<NostrEvent>> = _notes

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching

    /** The query the current results belong to; lets the UI tell "no results" from "not searched yet". */
    private val _searchedQuery = MutableStateFlow("")
    val searchedQuery: StateFlow<String> = _searchedQuery

    private val _directMatch = MutableStateFlow<DirectMatch?>(null)
    val directMatch: StateFlow<DirectMatch?> = _directMatch

    private var searchJob: Job? = null
    private var directJob: Job? = null
    private var authorSearchJob: Job? = null
    private var authorDebounceJob: Job? = null
    private var relayPool: RelayPool? = null
    private var eventRepoRef: EventRepository? = null
    private var muteRepoRef: MuteRepository? = null
    private var autoSearchJob: Job? = null
    private var searchCounter = 0

    private var userSubId = "search-users-0"
    private var brainstormUserSubId = "search-bs-users-0"
    private var noteSubId = "search-notes-0"
    private var brainstormNoteSubId = "search-bs-notes-0"
    private var authorFallbackSubId = "search-afallback-0"
    private var authorSubId = "search-author-0"
    private var metricsSubId = "engage-search-0"
    private var directSubId = "search-direct-0"

    fun reload() {
        keyRepo.reloadPrefs(keyRepo.getPubkeyHex())
        clear()
    }

    /** Instant tab switch — both users and notes are fetched in parallel, so no wipe or re-query is needed. */
    fun selectFilter(filter: SearchFilter) {
        if (_filter.value == filter) return
        _filter.value = filter
    }

    fun toggleWiderSearch() {
        _widerSearch.value = !_widerSearch.value
        rerunIfActive()
    }

    fun setWiderSearch(enabled: Boolean) {
        if (_widerSearch.value == enabled) return
        _widerSearch.value = enabled
        rerunIfActive()
    }

    fun toggleUseWotSearch() {
        _useWotSearch.value = !_useWotSearch.value
        rerunIfActive()
    }

    fun setDateRange(range: SearchDateRange) {
        _dateRange.value = range
    }

    fun setMediaFilter(media: SearchMediaFilter) {
        _mediaFilter.value = media
    }

    fun setReplyFilter(reply: SearchReplyFilter) {
        _replyFilter.value = reply
    }

    fun setSortMode(mode: SearchSortMode) {
        _sortMode.value = mode
    }

    fun resetNoteFilters() {
        _dateRange.value = SearchDateRange.ANY
        _mediaFilter.value = SearchMediaFilter.ALL
        _replyFilter.value = SearchReplyFilter.ALL
        _sortMode.value = SearchSortMode.RECENT
    }

    fun recordSearchHistory(query: String) {
        val next = SearchHistoryHelper.add(_searchHistory.value, query)
        if (next != _searchHistory.value) {
            _searchHistory.value = next
            SearchHistoryHelper.save(settingsPrefs, next)
        }
    }

    fun removeSearchHistoryItem(query: String) {
        val next = SearchHistoryHelper.remove(_searchHistory.value, query)
        _searchHistory.value = next
        SearchHistoryHelper.save(settingsPrefs, next)
    }

    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        SearchHistoryHelper.save(settingsPrefs, emptyList())
    }

    fun retrySearch() {
        val pool = relayPool ?: return
        val repo = eventRepoRef ?: return
        if (_query.value.isNotBlank() || _authorFilter.value != null) {
            search(_query.value, pool, repo, muteRepoRef)
        }
    }

    /** Re-run the current query after a relay/filter change so results match what's shown. */
    private fun rerunIfActive() {
        val pool = relayPool ?: return
        val repo = eventRepoRef ?: return
        if (_query.value.isBlank() && _authorFilter.value == null) return
        search(_query.value, pool, repo, muteRepoRef)
    }

    fun selectDefaultRelay() {
        _selectedRelayOption.value = RelayOption.DEFAULT
        _selectedRelayUrl.value = null
        rerunIfActive()
    }

    fun selectAllRelays() {
        _selectedRelayOption.value = RelayOption.ALL_RELAYS
        _selectedRelayUrl.value = null
        rerunIfActive()
    }

    fun selectRelay(url: String) {
        _selectedRelayOption.value = RelayOption.INDIVIDUAL
        _selectedRelayUrl.value = url
        rerunIfActive()
    }

    fun addSearchRelay(url: String): Boolean {
        val normalized = RelayConfig.publicationUrl(url.trim()) ?: url.trim().trimEnd('/')
        if (!RelayConfig.isValidUrl(normalized)) return false
        if (normalized in searchRelays.value) return false
        val updated = searchRelays.value + normalized
        keyRepo.saveSearchRelays(updated)
        return true
    }

    fun removeSearchRelay(url: String) {
        val updated = searchRelays.value - url
        keyRepo.saveSearchRelays(updated)
        if (_selectedRelayOption.value == RelayOption.INDIVIDUAL && _selectedRelayUrl.value == url) {
            selectDefaultRelay()
        }
    }

    fun initSearchRefs(relayPool: RelayPool, eventRepo: EventRepository, muteRepo: MuteRepository?) {
        this.relayPool = relayPool
        this.eventRepoRef = eventRepo
        this.muteRepoRef = muteRepo
    }

    fun updateQuery(newQuery: String) {
        _query.value = newQuery
        autoSearchJob?.cancel()
        val pool = relayPool ?: return
        val repo = eventRepoRef ?: return
        val trimmed = newQuery.trim().removePrefix("nostr:")
        if (trimmed.isEmpty()) {
            if (_authorFilter.value == null) {
                resetResults()
            } else {
                search("", pool, repo, muteRepoRef)
            }
            return
        }
        val direct = SearchQueryParser.parse(newQuery)
        if (direct != _directMatch.value?.target) _directMatch.value = null

        val parsed = SearchOperatorParser.parse(newQuery)
        val hasStructuredFilter = parsed.hashtags.isNotEmpty() || parsed.fromAuthors.isNotEmpty() ||
            parsed.fromHandles.isNotEmpty() || parsed.kinds.isNotEmpty() ||
            parsed.since != null || parsed.until != null
        if (direct == null && !hasStructuredFilter && trimmed.length < 2) {
            // Backspacing down to 1 char cancels active searches and clears stale results cleanly.
            searchJob?.cancel()
            directJob?.cancel()
            closeSubscriptions(pool)
            _searchedQuery.value = ""
            _users.value = emptyList()
            _notes.value = emptyList()
            _isSearching.value = false
            _searchStatus.value = SearchStatus.Idle
            return
        }

        val immediate = direct is DirectTarget.Entity || direct is DirectTarget.Hex || direct is DirectTarget.Hashtag
        autoSearchJob = viewModelScope.launch {
            if (!immediate) delay(350)
            search(newQuery, pool, repo, muteRepoRef)
        }
    }

    fun setAuthorFilter(profile: ProfileData) {
        _authorFilter.value = profile
        _authorSearchResults.value = emptyList()
        if (_filter.value == SearchFilter.PEOPLE) _filter.value = SearchFilter.NOTES
        rerunIfActive()
    }

    fun clearAuthorFilter() {
        _authorFilter.value = null
        rerunIfActive()
    }

    fun prepareAuthorSearch(profile: ProfileData) {
        searchJob?.cancel()
        autoSearchJob?.cancel()
        directJob?.cancel()
        _query.value = ""
        _searchedQuery.value = ""
        _users.value = emptyList()
        _notes.value = emptyList()
        _directMatch.value = null
        _searchStatus.value = SearchStatus.Idle
        _filter.value = SearchFilter.NOTES
        _authorFilter.value = profile
        _authorSearchResults.value = emptyList()
        val pool = relayPool
        val repo = eventRepoRef
        if (pool != null && repo != null) {
            search("", pool, repo, muteRepoRef)
        }
    }

    fun searchAuthorsDebounced(query: String, relayPool: RelayPool, eventRepo: EventRepository) {
        authorDebounceJob?.cancel()
        if (query.trim().removePrefix("nostr:").isEmpty()) {
            _authorSearchResults.value = emptyList()
            _isAuthorSearching.value = false
            return
        }
        authorDebounceJob = viewModelScope.launch {
            delay(250)
            searchAuthors(query, relayPool, eventRepo)
        }
    }

    fun searchAuthors(query: String, relayPool: RelayPool, eventRepo: EventRepository) {
        val trimmed = query.trim().removePrefix("nostr:")
        if (trimmed.isEmpty()) {
            _authorSearchResults.value = emptyList()
            _isAuthorSearching.value = false
            return
        }

        authorSearchJob?.cancel()
        searchCounter++
        authorSubId = "search-author-$searchCounter"
        val activeSubId = authorSubId

        authorSearchJob = viewModelScope.launch {
            _isAuthorSearching.value = true
            val profileMap = java.util.concurrent.ConcurrentHashMap<String, ProfileData>()

            // Instant local match (follows -> ProfileRepo -> ObjectBox)
            withContext(Dispatchers.IO) {
                val localHits = findLocalProfiles(trimmed, eventRepo, muteRepoRef, limit = 15)
                for (p in localHits) profileMap[p.pubkey] = p
                _authorSearchResults.value = sortProfiles(profileMap.values.toList(), trimmed.lowercase(), eventRepo)
            }

            val targetRelays = resolveStandardRelays(includeBrainstormFallback = false)
            if (targetRelays.isEmpty()) {
                _isAuthorSearching.value = false
                return@launch
            }

            val filter = Filter(kinds = listOf(0), search = trimmed, limit = 15)
            val timeout = if (HttpClientFactory.isTorActive()) 10_000L else 4_500L
            relayPool.queryRelays(
                urls = targetRelays,
                subId = activeSubId,
                filters = listOf(filter),
                timeoutMs = timeout
            ) { relayEvent ->
                val ev = relayEvent.event
                if (ev.kind != 0) return@queryRelays
                if (muteRepoRef?.isBlocked(ev.pubkey) == true) return@queryRelays
                if (eventRepo.isCachedSpamAuthor(ev.pubkey)) return@queryRelays
                eventRepo.cacheEvent(ev)
                val profile = ProfileData.fromEvent(ev) ?: return@queryRelays
                val prev = profileMap[profile.pubkey]
                if (prev == null || profile.updatedAt >= prev.updatedAt) {
                    profileMap[profile.pubkey] = profile
                    _authorSearchResults.value = sortProfiles(profileMap.values.toList(), trimmed.lowercase(), eventRepo).take(15)
                }
            }
            _isAuthorSearching.value = false
        }
    }

    fun search(query: String, relayPool: RelayPool, eventRepo: EventRepository, muteRepo: MuteRepository? = null) {
        val rawTrimmed = query.trim()
        val trimmed = rawTrimmed.removePrefix("nostr:")
        val hasAuthorFilter = _authorFilter.value != null
        if (trimmed.isEmpty() && !hasAuthorFilter) {
            resetResults()
            return
        }

        searchJob?.cancel()
        autoSearchJob?.cancel()
        directJob?.cancel()
        this.relayPool = relayPool
        this.eventRepoRef = eventRepo
        this.muteRepoRef = muteRepo

        closeSubscriptions(relayPool)

        searchCounter++
        userSubId = "search-users-$searchCounter"
        brainstormUserSubId = "search-bs-users-$searchCounter"
        noteSubId = "search-notes-$searchCounter"
        brainstormNoteSubId = "search-bs-notes-$searchCounter"
        authorFallbackSubId = "search-afallback-$searchCounter"
        metricsSubId = "engage-search-$searchCounter"

        _searchedQuery.value = rawTrimmed
        val direct = SearchQueryParser.parse(query)
        when (direct) {
            is DirectTarget.Entity, is DirectTarget.Hex, is DirectTarget.Nip05Address -> {
                _isSearching.value = false
                _searchStatus.value = SearchStatus.Idle
                lookupDirect(direct, relayPool, eventRepo)
                return
            }
            is DirectTarget.Hashtag -> {
                val encodedTag = URLEncoder.encode(direct.tag, "UTF-8")
                _directMatch.value = DirectMatch(
                    target = direct,
                    isLoading = false,
                    route = "hashtag/$encodedTag"
                )
            }
            null -> _directMatch.value = null
        }

        val parsed = SearchOperatorParser.parse(query)
        val plainText = SearchOperatorParser.plainQueryText(parsed)
        val explicitAuthorScope = hasAuthorFilter || parsed.fromAuthors.isNotEmpty() || parsed.fromHandles.isNotEmpty()
        val wotOnlyActive = !_widerSearch.value &&
            eventRepo.extendedNetworkRepo?.hasCachedNetwork() == true &&
            !explicitAuthorScope

        searchJob = viewModelScope.launch {
            _isSearching.value = true
            _searchStatus.value = SearchStatus.Searching

            val ownPubkey = keyRepo.getPubkeyHex()
            val resolvedAuthors = withContext(Dispatchers.IO) {
                resolveAuthorPubkeys(parsed, _authorFilter.value, eventRepo)
            }
            val resolvedAuthorSet = resolvedAuthors.map { it.lowercase() }.toSet()

            val shouldSearchPeople = !hasAuthorFilter &&
                parsed.hashtags.isEmpty() &&
                parsed.kinds.isEmpty() &&
                !SearchOperatorParser.isPureHashtagQuery(parsed) &&
                (plainText.length >= 2 || parsed.fromHandles.isNotEmpty())
            val shouldSearchNotes = hasAuthorFilter ||
                parsed.hashtags.isNotEmpty() ||
                parsed.fromAuthors.isNotEmpty() ||
                parsed.fromHandles.isNotEmpty() ||
                parsed.kinds.isNotEmpty() ||
                parsed.since != null ||
                parsed.until != null ||
                plainText.length >= 2

            val userMap = java.util.concurrent.ConcurrentHashMap<String, ProfileData>()
            val noteMap = java.util.concurrent.ConcurrentHashMap<String, NostrEvent>()
            val seenNoteIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            val strangerNoteCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

            // 1. Instant local-first pass (0ms, works offline and over Tor)
            withContext(Dispatchers.IO) {
                if (shouldSearchPeople) {
                    val q = plainText.ifBlank { parsed.fromHandles.firstOrNull().orEmpty() }
                    for (p in findLocalProfiles(q, eventRepo, muteRepo, limit = 60)) {
                        if (acceptsPerson(p.pubkey, eventRepo, muteRepo, wotOnlyActive, ownPubkey)) {
                            userMap[p.pubkey] = p
                        }
                    }
                    _users.value = sortProfiles(userMap.values.toList(), q.lowercase(), eventRepo)
                } else {
                    _users.value = emptyList()
                }

                if (shouldSearchNotes) {
                    val localCandidates = if (plainText.isNotEmpty()) {
                        eventRepo.searchNotes(plainText, limit = 100)
                    } else {
                        eventRepo.getRecentCachedNotes(limit = 200)
                    }
                    for (ev in localCandidates) {
                        if (tryAcceptNote(ev, parsed, resolvedAuthorSet, eventRepo, muteRepo, wotOnlyActive, explicitAuthorScope, ownPubkey, seenNoteIds, strangerNoteCounts, requireTextMatchForLocal = true)) {
                            noteMap[ev.id] = ev
                        }
                    }
                    _notes.value = noteMap.values.sortedByDescending { it.created_at }
                } else {
                    _notes.value = emptyList()
                }
            }

            // 2. Remote streaming queries in parallel
            val targetRelays = resolveStandardRelays(includeBrainstormFallback = true)
            val standardRelays = targetRelays.filterNot { RelayConfig.isBrainstormRelay(it) }
            val brainstormRelays = if (_selectedRelayOption.value == RelayOption.INDIVIDUAL) {
                targetRelays.filter { RelayConfig.isBrainstormRelay(it) }
            } else if (_useWotSearch.value) {
                targetRelays.filter { RelayConfig.isBrainstormRelay(it) }
            } else {
                emptyList()
            }

            val remoteTimeout = if (HttpClientFactory.isTorActive()) 15_000L else 6_500L
            val results = mutableListOf<QueryRelaysResult>()

            coroutineScope {
                val jobs = mutableListOf<kotlinx.coroutines.Deferred<QueryRelaysResult?>>()

                if (shouldSearchPeople) {
                    val peopleQuery = plainText.ifBlank { parsed.fromHandles.firstOrNull().orEmpty() }
                    if (standardRelays.isNotEmpty()) {
                        jobs += async {
                            relayPool.queryRelays(
                                urls = standardRelays,
                                subId = userSubId,
                                filters = listOf(Filter(kinds = listOf(0), search = peopleQuery, limit = 25)),
                                timeoutMs = remoteTimeout
                            ) { re ->
                                val ev = re.event
                                if (ev.kind != 0) return@queryRelays
                                if (!acceptsPerson(ev.pubkey, eventRepo, muteRepo, wotOnlyActive, ownPubkey)) return@queryRelays
                                eventRepo.cacheEvent(ev)
                                val profile = ProfileData.fromEvent(ev) ?: return@queryRelays
                                val prev = userMap[profile.pubkey]
                                if (prev == null || profile.updatedAt >= prev.updatedAt) {
                                    userMap[profile.pubkey] = profile
                                    _users.value = sortProfiles(userMap.values.toList(), peopleQuery.lowercase(), eventRepo)
                                }
                            }
                        }
                    }
                    if (brainstormRelays.isNotEmpty()) {
                        val observerToken = if (!ownPubkey.isNullOrBlank()) "observer:${ownPubkey.lowercase()}" else "include:spam"
                        jobs += async {
                            relayPool.queryRelays(
                                urls = brainstormRelays,
                                subId = brainstormUserSubId,
                                filters = listOf(Filter(kinds = listOf(0), search = "$peopleQuery $observerToken", limit = 25)),
                                timeoutMs = remoteTimeout
                            ) { re ->
                                val ev = re.event
                                if (ev.kind != 0) return@queryRelays
                                if (!acceptsPerson(ev.pubkey, eventRepo, muteRepo, wotOnlyActive, ownPubkey)) return@queryRelays
                                eventRepo.cacheEvent(ev)
                                val profile = ProfileData.fromEvent(ev) ?: return@queryRelays
                                val prev = userMap[profile.pubkey]
                                if (prev == null || profile.updatedAt >= prev.updatedAt) {
                                    userMap[profile.pubkey] = profile
                                    _users.value = sortProfiles(userMap.values.toList(), peopleQuery.lowercase(), eventRepo)
                                }
                            }
                        }
                    }
                }

                if (shouldSearchNotes) {
                    val defaultKinds = listOf(1, 20, 30023)
                    val isPureHashtag = SearchOperatorParser.isPureHashtagQuery(parsed)
                    val queryLimit = if (wotOnlyActive) 100 else 50

                    if (isPureHashtag) {
                        val hashtagTargets = (relayPool.getReadRelayUrls() + standardRelays).distinct().take(8)
                        val filters = SearchOperatorParser.buildNoteFilters(parsed, resolvedAuthors, defaultKinds, limit = queryLimit)
                        if (hashtagTargets.isNotEmpty() && filters.isNotEmpty()) {
                            jobs += async {
                                relayPool.queryRelays(
                                    urls = hashtagTargets,
                                    subId = noteSubId,
                                    filters = filters,
                                    timeoutMs = remoteTimeout
                                ) { re ->
                                    handleIncomingNote(re.event, parsed, resolvedAuthorSet, eventRepo, muteRepo, wotOnlyActive, explicitAuthorScope, ownPubkey, seenNoteIds, strangerNoteCounts, noteMap)
                                }
                            }
                        }
                    } else {
                        val stdFilters = SearchOperatorParser.buildNoteFilters(parsed, resolvedAuthors, defaultKinds, limit = queryLimit)
                        val noteRelays = if (stdFilters.any { it.search == null } && standardRelays.isEmpty()) {
                            relayPool.getReadRelayUrls().take(6)
                        } else if (stdFilters.any { it.search == null }) {
                            (relayPool.getReadRelayUrls().take(4) + standardRelays).distinct()
                        } else {
                            standardRelays
                        }

                        if (noteRelays.isNotEmpty() && stdFilters.isNotEmpty()) {
                            jobs += async {
                                relayPool.queryRelays(
                                    urls = noteRelays,
                                    subId = noteSubId,
                                    filters = stdFilters,
                                    timeoutMs = remoteTimeout
                                ) { re ->
                                    handleIncomingNote(re.event, parsed, resolvedAuthorSet, eventRepo, muteRepo, wotOnlyActive, explicitAuthorScope, ownPubkey, seenNoteIds, strangerNoteCounts, noteMap)
                                }
                            }
                        }

                        if (brainstormRelays.isNotEmpty()) {
                            val bsObserver = if (!wotOnlyActive && ownPubkey.isNullOrBlank()) "" else ownPubkey.orEmpty()
                            val bsFilters = SearchOperatorParser.buildNoteFilters(
                                parsed,
                                resolvedAuthors,
                                defaultKinds,
                                limit = queryLimit,
                                brainstormObserverPubkey = bsObserver
                            )
                            if (bsFilters.isNotEmpty()) {
                                jobs += async {
                                    relayPool.queryRelays(
                                        urls = brainstormRelays,
                                        subId = brainstormNoteSubId,
                                        filters = bsFilters,
                                        timeoutMs = remoteTimeout
                                    ) { re ->
                                        handleIncomingNote(re.event, parsed, resolvedAuthorSet, eventRepo, muteRepo, wotOnlyActive, explicitAuthorScope, ownPubkey, seenNoteIds, strangerNoteCounts, noteMap)
                                    }
                                }
                            }
                        }

                        // Author-scoped fallback: query read relays without NIP-50 and filter client-side
                        if (resolvedAuthors.isNotEmpty() && parsed.textTerms.isNotEmpty()) {
                            val readUrls = relayPool.getReadRelayUrls().take(4)
                            if (readUrls.isNotEmpty()) {
                                val fallbackFilter = Filter(
                                    kinds = parsed.kinds.takeIf { it.isNotEmpty() }?.toList() ?: defaultKinds,
                                    authors = resolvedAuthors.take(20),
                                    since = parsed.since,
                                    until = parsed.until,
                                    limit = 80
                                )
                                jobs += async {
                                    relayPool.queryRelays(
                                        urls = readUrls,
                                        subId = authorFallbackSubId,
                                        filters = listOf(fallbackFilter),
                                        timeoutMs = minOf(remoteTimeout, 5_000L)
                                    ) { re ->
                                        handleIncomingNote(
                                            re.event, parsed, resolvedAuthorSet, eventRepo, muteRepo,
                                            wotOnlyActive, explicitAuthorScope, ownPubkey, seenNoteIds, strangerNoteCounts, noteMap,
                                            requireTextMatchForLocal = true
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                results.addAll(jobs.awaitAll().filterNotNull())
            }

            _isSearching.value = false
            if (trimmed.length >= 2 || trimmed.startsWith("#")) {
                recordSearchHistory(rawTrimmed)
            }

            val queried = results.sumOf { it.queriedCount }
            val completed = results.sumOf { it.eoseCount }
            val anyResults = userMap.isNotEmpty() || noteMap.isNotEmpty()
            _searchStatus.value = when {
                queried == 0 -> SearchStatus.Ready(localOnly = true)
                completed == 0 && !anyResults -> SearchStatus.Error("Search relays timed out or unreachable")
                completed == 0 && anyResults -> SearchStatus.Ready(localOnly = true, note = "Relays didn't respond — showing local results")
                else -> SearchStatus.Ready(localOnly = false)
            }

            // Fetch engagement (reactions, reposts, zaps) for found notes
            val noteIds = noteMap.keys.take(100)
            val readUrls = relayPool.getReadRelayUrls().take(6)
            if (noteIds.isNotEmpty() && readUrls.isNotEmpty()) {
                val engageFilter = Filter(
                    kinds = listOf(7, 6, 9735),
                    eTags = noteIds,
                    limit = 500
                )
                relayPool.queryRelays(
                    urls = readUrls,
                    subId = metricsSubId,
                    filters = listOf(engageFilter),
                    timeoutMs = METRICS_TIMEOUT_MS,
                    bypassCooldown = false
                ) { /* EventRouter ingests engagement into EventRepository automatically */ }
            }
        }
    }

    private fun handleIncomingNote(
        event: NostrEvent,
        parsed: ParsedSearchQuery,
        resolvedAuthorSet: Set<String>,
        eventRepo: EventRepository,
        muteRepo: MuteRepository?,
        wotOnly: Boolean,
        explicitAuthorScope: Boolean,
        ownPubkey: String?,
        seenNoteIds: MutableSet<String>,
        strangerNoteCounts: MutableMap<String, Int>,
        noteMap: MutableMap<String, NostrEvent>,
        requireTextMatchForLocal: Boolean = false
    ) {
        if (!tryAcceptNote(event, parsed, resolvedAuthorSet, eventRepo, muteRepo, wotOnly, explicitAuthorScope, ownPubkey, seenNoteIds, strangerNoteCounts, requireTextMatchForLocal)) return
        eventRepo.cacheEvent(event)
        eventRepo.requestProfileIfMissing(event.pubkey)
        noteMap[event.id] = event
        _notes.value = noteMap.values.sortedByDescending { it.created_at }
    }

    private fun resolveAuthorPubkeys(
        parsed: ParsedSearchQuery,
        authorFilter: ProfileData?,
        eventRepo: EventRepository
    ): List<String> {
        val authors = linkedSetOf<String>()
        authorFilter?.pubkey?.let { authors.add(it.lowercase()) }
        authors.addAll(parsed.fromAuthors.map { it.lowercase() })
        for (handle in parsed.fromHandles) {
            val matches = findLocalProfiles(handle, eventRepo, muteRepo = null, limit = 10)
            val exact = matches.filter {
                it.name.equals(handle, ignoreCase = true) ||
                    it.displayName.equals(handle, ignoreCase = true) ||
                    it.nip05.equals(handle, ignoreCase = true) ||
                    it.nip05?.substringBefore('@').equals(handle, ignoreCase = true)
            }
            val chosen = exact.ifEmpty { matches.take(3) }
            chosen.forEach { authors.add(it.pubkey.lowercase()) }
        }
        return authors.toList()
    }

    private fun findLocalProfiles(
        query: String,
        eventRepo: EventRepository,
        muteRepo: MuteRepository?,
        limit: Int
    ): List<ProfileData> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val lower = trimmed.lowercase()
        val byPubkey = LinkedHashMap<String, ProfileData>()

        // 1. Direct follows (name / displayName / nip05 / contact petname)
        eventRepo.contactRepo?.getFollowList()?.forEach { follow ->
            if (muteRepo?.isBlocked(follow.pubkey) == true) return@forEach
            val profile = eventRepo.getProfileData(follow.pubkey)
            val petMatch = follow.petname?.lowercase()?.contains(lower) == true
            val profMatch = profile != null && (
                profile.name?.lowercase()?.contains(lower) == true ||
                    profile.displayName?.lowercase()?.contains(lower) == true ||
                    profile.nip05?.lowercase()?.contains(lower) == true
                )
            if ((petMatch || profMatch) && profile != null) {
                byPubkey[follow.pubkey] = profile
            }
        }

        // 2. ProfileRepository cache
        eventRepo.profileRepo?.search(trimmed, limit)?.forEach { p ->
            if (muteRepo?.isBlocked(p.pubkey) == true) return@forEach
            if (eventRepo.isCachedSpamAuthor(p.pubkey)) return@forEach
            val prev = byPubkey[p.pubkey]
            if (prev == null || p.updatedAt >= prev.updatedAt) {
                byPubkey[p.pubkey] = p
            }
        }

        // 3. ObjectBox persisted kind-0 events
        if (byPubkey.size < limit) {
            eventRepo.eventPersistence?.searchProfiles(trimmed, limit * 2)?.forEach { ev ->
                if (muteRepo?.isBlocked(ev.pubkey) == true) return@forEach
                if (eventRepo.isCachedSpamAuthor(ev.pubkey)) return@forEach
                val p = ProfileData.fromEvent(ev) ?: return@forEach
                val matchesField = p.name?.lowercase()?.contains(lower) == true ||
                    p.displayName?.lowercase()?.contains(lower) == true ||
                    p.nip05?.lowercase()?.contains(lower) == true
                if (!matchesField) return@forEach
                val prev = byPubkey[p.pubkey]
                if (prev == null || p.updatedAt >= prev.updatedAt) {
                    byPubkey[p.pubkey] = p
                }
            }
        }

        return sortProfiles(byPubkey.values.toList(), lower, eventRepo).take(limit)
    }

    private fun sortProfiles(
        profiles: List<ProfileData>,
        queryLower: String,
        eventRepo: EventRepository
    ): List<ProfileData> {
        val contactRepo = eventRepo.contactRepo
        val wotRepo = eventRepo.extendedNetworkRepo
        return profiles.sortedByDescending { p ->
            val following = contactRepo?.isFollowing(p.pubkey) == true
            val inWot = wotRepo?.isInQualifiedNetwork(p.pubkey) == true
            SearchOperatorParser.scoreProfile(p, queryLower, following, inWot, 0)
        }
    }

    private fun resolveStandardRelays(includeBrainstormFallback: Boolean): List<String> {
        val userRelays = searchRelays.value
        val ownPk = keyRepo.getPubkeyHex()
        val brainstorm = if (includeBrainstormFallback && _useWotSearch.value && ownPk != null) {
            listOf(RelayConfig.WOT_SEARCH_RELAY)
        } else {
            emptyList()
        }
        return when (_selectedRelayOption.value) {
            RelayOption.DEFAULT -> (userRelays.ifEmpty { RelayConfig.DEFAULT_SEARCH_RELAYS } + brainstorm).distinct()
            RelayOption.ALL_RELAYS -> (userRelays + RelayConfig.DEFAULT_SEARCH_RELAYS + brainstorm).distinct()
            RelayOption.INDIVIDUAL -> listOfNotNull(_selectedRelayUrl.value)
        }
    }

    /** Clear the query and its results, keeping the relay and author filters. */
    fun clearQuery() {
        _query.value = ""
        if (_authorFilter.value != null) {
            val pool = relayPool
            val repo = eventRepoRef
            if (pool != null && repo != null) {
                search("", pool, repo, muteRepoRef)
                return
            }
        }
        resetResults()
    }

    private fun resetResults() {
        searchJob?.cancel()
        autoSearchJob?.cancel()
        directJob?.cancel()
        relayPool?.let { closeSubscriptions(it) }
        _searchedQuery.value = ""
        _users.value = emptyList()
        _notes.value = emptyList()
        _directMatch.value = null
        _isSearching.value = false
        _searchStatus.value = SearchStatus.Idle
    }

    fun clear() {
        clearQuery()
        authorSearchJob?.cancel()
        authorDebounceJob?.cancel()
        _authorFilter.value = null
        _authorSearchResults.value = emptyList()
        _isAuthorSearching.value = false
    }

    private fun lookupDirect(target: DirectTarget, relayPool: RelayPool, eventRepo: EventRepository) {
        directJob?.cancel()
        _users.value = emptyList()
        _notes.value = emptyList()
        searchCounter++
        directSubId = "search-direct-$searchCounter"
        val subId = directSubId

        directJob = viewModelScope.launch {
            when (target) {
                is DirectTarget.Entity -> when (val data = target.data) {
                    is NostrUriData.ProfileRef ->
                        lookupProfile(target, data.pubkey, data.relays, subId, relayPool, eventRepo)
                    is NostrUriData.NoteRef ->
                        lookupNote(target, data, subId, relayPool, eventRepo)
                    is NostrUriData.AddressRef ->
                        lookupAddress(target, data, subId, relayPool, eventRepo)
                }
                is DirectTarget.Hex -> lookupHex(target, subId, relayPool, eventRepo)
                is DirectTarget.Nip05Address -> {
                    _directMatch.value = DirectMatch(target)
                    val resolved = Nip05.resolve(target.identifier, HttpClientFactory.getNip05Client())
                    if (resolved != null) {
                        lookupProfile(target, resolved.pubkey, resolved.relays, subId, relayPool, eventRepo)
                    } else {
                        val localMatch = withContext(Dispatchers.IO) {
                            eventRepo.profileRepo?.search(target.identifier, 10)
                                ?.firstOrNull { it.nip05.equals(target.identifier, ignoreCase = true) }
                        }
                        if (localMatch != null) {
                            lookupProfile(target, localMatch.pubkey, emptyList(), subId, relayPool, eventRepo)
                        } else {
                            _directMatch.value = DirectMatch(target, isLoading = false)
                        }
                    }
                }
                is DirectTarget.Hashtag -> Unit
            }
        }
    }

    private suspend fun lookupProfile(
        target: DirectTarget,
        pubkey: String,
        hints: List<String>,
        subId: String,
        relayPool: RelayPool,
        eventRepo: EventRepository
    ) {
        _directMatch.value = DirectMatch(
            target,
            isLoading = true,
            pubkey = pubkey,
            profile = eventRepo.getProfileData(pubkey),
            route = "profile/$pubkey"
        )
        var newest = 0L
        fetchDirect(subId, listOf(Filter(kinds = listOf(0), authors = listOf(pubkey), limit = 1)), hints, relayPool) { event ->
            if (event.kind == 0 && event.pubkey == pubkey && event.created_at > newest) {
                newest = event.created_at
                eventRepo.cacheEvent(event)
                ProfileData.fromEvent(event)?.let { profile ->
                    _directMatch.value = _directMatch.value?.copy(profile = profile)
                }
            }
        }
        _directMatch.value = _directMatch.value?.copy(isLoading = false)
    }

    private suspend fun lookupNote(
        target: DirectTarget,
        ref: NostrUriData.NoteRef,
        subId: String,
        relayPool: RelayPool,
        eventRepo: EventRepository
    ) {
        val cached = eventRepo.getEvent(ref.eventId)
        _directMatch.value = DirectMatch(
            target,
            isLoading = cached == null,
            event = cached,
            pubkey = cached?.pubkey ?: ref.author,
            route = "thread/${ref.eventId}"
        )
        val event = cached ?: run {
            var found: NostrEvent? = null
            fetchDirect(subId, listOf(Filter(ids = listOf(ref.eventId))), ref.relays, relayPool) { ev ->
                if (ev.id == ref.eventId) found = ev
            }
            found
        }
        if (event != null) {
            eventRepo.cacheEvent(event)
            _directMatch.value = _directMatch.value?.copy(event = event, pubkey = event.pubkey, isLoading = false)
            fetchAuthorProfile(event.pubkey, ref.relays, "$subId-p", relayPool, eventRepo)
        } else {
            _directMatch.value = _directMatch.value?.copy(isLoading = false)
        }
    }

    private suspend fun lookupAddress(
        target: DirectTarget,
        ref: NostrUriData.AddressRef,
        subId: String,
        relayPool: RelayPool,
        eventRepo: EventRepository
    ) {
        val kind = ref.kind
        val author = ref.author
        val cached = if (kind != null && author != null) eventRepo.findAddressableEvent(kind, author, ref.dTag) else null
        _directMatch.value = DirectMatch(
            target,
            isLoading = cached == null && kind != null,
            event = cached,
            pubkey = author,
            route = ref.toRoute()
        )
        if (cached != null || kind == null) return
        var found: NostrEvent? = null
        val filter = Filter(kinds = listOf(kind), authors = author?.let { listOf(it) }, dTags = listOf(ref.dTag), limit = 1)
        fetchDirect(subId, listOf(filter), ref.relays, relayPool) { event ->
            if (event.kind != kind) return@fetchDirect
            if (author != null && event.pubkey != author) return@fetchDirect
            if (event.tags.none { it.size >= 2 && it[0] == "d" && it[1] == ref.dTag }) return@fetchDirect
            if (found == null || event.created_at > found!!.created_at) found = event
        }
        found?.let { eventRepo.cacheEvent(it) }
        _directMatch.value = _directMatch.value?.copy(event = found, isLoading = false)
        found?.let { fetchAuthorProfile(it.pubkey, ref.relays, "$subId-p", relayPool, eventRepo) }
    }

    private suspend fun lookupHex(
        target: DirectTarget.Hex,
        subId: String,
        relayPool: RelayPool,
        eventRepo: EventRepository
    ) {
        eventRepo.getEvent(target.hex)?.let { cached ->
            _directMatch.value = DirectMatch(
                target,
                isLoading = false,
                event = cached,
                pubkey = cached.pubkey,
                route = "thread/${cached.id}"
            )
            return
        }
        eventRepo.getProfileData(target.hex)?.let { cachedProfile ->
            _directMatch.value = DirectMatch(
                target,
                isLoading = false,
                pubkey = target.hex,
                profile = cachedProfile,
                route = "profile/${target.hex}"
            )
            return
        }
        _directMatch.value = DirectMatch(target, isLoading = true, pubkey = target.hex, route = "profile/${target.hex}")
        val filters = listOf(
            Filter(ids = listOf(target.hex)),
            Filter(kinds = listOf(0), authors = listOf(target.hex), limit = 1)
        )
        var resolvedEvent: NostrEvent? = null
        var newestProfile: NostrEvent? = null
        fetchDirect(subId, filters, emptyList(), relayPool) { event ->
            when {
                event.id == target.hex -> resolvedEvent = event
                event.kind == 0 && event.pubkey == target.hex -> {
                    if (newestProfile == null || event.created_at > newestProfile!!.created_at) {
                        newestProfile = event
                    }
                }
            }
        }
        when {
            resolvedEvent != null -> {
                val ev = resolvedEvent!!
                eventRepo.cacheEvent(ev)
                _directMatch.value = DirectMatch(
                    target,
                    isLoading = false,
                    event = ev,
                    pubkey = ev.pubkey,
                    route = "thread/${ev.id}"
                )
                fetchAuthorProfile(ev.pubkey, emptyList(), "$subId-p", relayPool, eventRepo)
            }
            newestProfile != null -> {
                val pEv = newestProfile!!
                eventRepo.cacheEvent(pEv)
                _directMatch.value = DirectMatch(
                    target,
                    isLoading = false,
                    pubkey = pEv.pubkey,
                    profile = ProfileData.fromEvent(pEv),
                    route = "profile/${pEv.pubkey}"
                )
            }
            else -> {
                _directMatch.value = DirectMatch(
                    target,
                    isLoading = false,
                    pubkey = target.hex,
                    route = "profile/${target.hex}"
                )
            }
        }
    }

    private suspend fun fetchAuthorProfile(
        pubkey: String,
        hints: List<String>,
        subId: String,
        relayPool: RelayPool,
        eventRepo: EventRepository
    ) {
        eventRepo.getProfileData(pubkey)?.let { cached ->
            _directMatch.value = _directMatch.value?.copy(profile = cached)
            return
        }
        fetchDirect(subId, listOf(Filter(kinds = listOf(0), authors = listOf(pubkey), limit = 1)), hints, relayPool) { event ->
            if (event.kind != 0 || event.pubkey != pubkey) return@fetchDirect
            eventRepo.cacheEvent(event)
            _directMatch.value = _directMatch.value?.copy(profile = ProfileData.fromEvent(event))
        }
    }

    /**
     * Send [filters] to relay hints, the user's read relays, and indexer/search relays via [RelayPool.queryRelays].
     */
    private suspend fun fetchDirect(
        subId: String,
        filters: List<Filter>,
        hints: List<String>,
        relayPool: RelayPool,
        onEvent: (NostrEvent) -> Unit
    ) {
        val relays = resolveStandardRelays(includeBrainstormFallback = false)
        val targets = (hints.take(MAX_HINT_RELAYS) + relayPool.getReadRelayUrls() + relays + RelayConfig.DEFAULT_INDEXER_RELAYS.take(3))
            .map { it.trim().trimEnd('/') }
            .distinct()
        val timeout = if (HttpClientFactory.isTorActive()) 12_000L else DIRECT_TIMEOUT_MS
        relayPool.queryRelays(
            urls = targets,
            subId = subId,
            filters = filters,
            timeoutMs = timeout
        ) { relayEvent ->
            onEvent(relayEvent.event)
        }
    }

    companion object {
        private const val METRICS_TIMEOUT_MS = 4500L
        private const val DIRECT_TIMEOUT_MS = 6500L
        private const val MAX_HINT_RELAYS = 4
        internal const val MAX_SEARCH_NOTES_PER_STRANGER = 2

        internal fun acceptsPerson(
            pubkey: String,
            eventRepo: EventRepository,
            muteRepo: MuteRepository?,
            wotOnly: Boolean,
            ownPubkey: String?
        ): Boolean {
            if (muteRepo?.isBlocked(pubkey) == true) return false
            if (eventRepo.isCachedSpamAuthor(pubkey)) return false
            if (wotOnly && !isWotAllowed(pubkey, eventRepo, ownPubkey)) return false
            return true
        }

        internal fun tryAcceptNote(
            event: NostrEvent,
            parsed: ParsedSearchQuery,
            resolvedAuthorSet: Set<String>,
            eventRepo: EventRepository,
            muteRepo: MuteRepository?,
            wotOnly: Boolean,
            explicitAuthorScope: Boolean,
            ownPubkey: String?,
            seenNoteIds: MutableSet<String>,
            strangerNoteCounts: MutableMap<String, Int>,
            requireTextMatchForLocal: Boolean = false
        ): Boolean {
            if (eventRepo.deletedEventsRepo?.isDeleted(event.id) == true) return false
            if (muteRepo?.isBlocked(event.pubkey) == true) return false
            if (muteRepo?.isEventMuted(event) == true) return false
            if (wotOnly && !isWotAllowed(event.pubkey, eventRepo, ownPubkey)) return false
            if (eventRepo.isSearchEventSpamFiltered(event, explicitAuthorScope = explicitAuthorScope)) return false
            if (!SearchOperatorParser.matches(
                    event = event,
                    q = parsed,
                    resolvedAuthors = resolvedAuthorSet,
                    requireTextMatchForLocal = requireTextMatchForLocal
                )
            ) {
                return false
            }
            if (!seenNoteIds.add(event.id)) return false
            val isUnvettedStranger = !explicitAuthorScope &&
                !isWotAllowed(event.pubkey, eventRepo, ownPubkey) &&
                eventRepo.safetyPrefs?.isSpamSafelisted(event.pubkey) != true
            if (isUnvettedStranger) {
                val count = (strangerNoteCounts[event.pubkey] ?: 0) + 1
                if (count > MAX_SEARCH_NOTES_PER_STRANGER) {
                    return false
                }
                strangerNoteCounts[event.pubkey] = count
            }
            return true
        }

        internal fun isWotAllowed(pubkey: String, eventRepo: EventRepository, ownPubkey: String?): Boolean {
            if (ownPubkey != null && pubkey.equals(ownPubkey, ignoreCase = true)) return true
            if (eventRepo.contactRepo?.isFollowing(pubkey) == true) return true
            return eventRepo.extendedNetworkRepo?.isInQualifiedNetwork(pubkey) == true
        }
    }

    private fun closeSubscriptions(relayPool: RelayPool) {
        relayPool.closeOnAllRelays(userSubId)
        relayPool.closeOnAllRelays(brainstormUserSubId)
        relayPool.closeOnAllRelays(noteSubId)
        relayPool.closeOnAllRelays(brainstormNoteSubId)
        relayPool.closeOnAllRelays(authorFallbackSubId)
        relayPool.closeOnAllRelays(authorSubId)
        relayPool.closeOnAllRelays(metricsSubId)
        relayPool.closeOnAllRelays(directSubId)
    }

    override fun onCleared() {
        super.onCleared()
        searchJob?.cancel()
        autoSearchJob?.cancel()
        directJob?.cancel()
        authorSearchJob?.cancel()
        authorDebounceJob?.cancel()
        relayPool?.let { closeSubscriptions(it) }
    }
}
