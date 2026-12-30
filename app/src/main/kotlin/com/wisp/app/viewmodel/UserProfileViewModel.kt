package com.wisp.app.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.Nip09
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip22
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.Nip65
import com.wisp.app.nostr.SimpleGroupEntry
import com.wisp.app.nostr.LocalSigner
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.ProfileData
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.DiscoveryState
import com.wisp.app.repo.ExtendedNetworkRepository
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.RelayHintStore
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.relay.SubscriptionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class ProfileSortMode(val labelResId: Int) {
    RECENCY(com.wisp.app.R.string.profile_sort_recent),
    LIKES(com.wisp.app.R.string.profile_sort_likes),
    REPOSTS(com.wisp.app.R.string.profile_sort_reposts),
    ZAPS(com.wisp.app.R.string.profile_sort_zaps),
    REPLIES(com.wisp.app.R.string.profile_sort_replies)
}

private fun ProfileSortMode.relaySlug() = when (this) {
    ProfileSortMode.LIKES -> "likes"
    ProfileSortMode.REPOSTS -> "reposts"
    ProfileSortMode.ZAPS -> "zaps"
    ProfileSortMode.REPLIES -> "replies"
    ProfileSortMode.RECENCY -> error("No relay URL for recency")
}

sealed class ProfileFeedEntry {
    abstract val key: String
    abstract val sortTime: Long

    data class Post(
        val event: NostrEvent,
        val repostedBy: String? = null,
        override val sortTime: Long = event.created_at
    ) : ProfileFeedEntry() {
        override val key: String = if (repostedBy != null) "repost-${event.id}" else "post-${event.id}"
    }

    data class Reaction(
        val reactionEvent: NostrEvent,
        val targetEventId: String,
        val targetEvent: NostrEvent?,
        val emoji: String,
        val emojiUrl: String?,
        override val sortTime: Long = reactionEvent.created_at
    ) : ProfileFeedEntry() {
        override val key: String = "react-${reactionEvent.id}"
    }
}

class UserProfileViewModel(app: Application) : AndroidViewModel(app) {
    private val keyRepo = KeyRepository(app)

    private val _profile = MutableStateFlow<ProfileData?>(null)
    val profile: StateFlow<ProfileData?> = _profile

    private val _isFollowing = MutableStateFlow(false)
    val isFollowing: StateFlow<Boolean> = _isFollowing

    private val _rootNotes = MutableStateFlow<List<NostrEvent>>(emptyList())
    val rootNotes: StateFlow<List<NostrEvent>> = _rootNotes

    private val _replies = MutableStateFlow<List<NostrEvent>>(emptyList())
    val replies: StateFlow<List<NostrEvent>> = _replies

    private val _feedEntries = MutableStateFlow<List<ProfileFeedEntry>>(emptyList())
    val feedEntries: StateFlow<List<ProfileFeedEntry>> = _feedEntries

    private val _notesEntries = MutableStateFlow<List<ProfileFeedEntry.Post>>(emptyList())
    val notesEntries: StateFlow<List<ProfileFeedEntry.Post>> = _notesEntries

    private val _reactionsLoading = MutableStateFlow(false)
    val reactionsLoading: StateFlow<Boolean> = _reactionsLoading

    // Repost tracking separated from _rootNotes so Notes tab shows only authored notes
    private val repostedEventsByInnerId = linkedMapOf<String, NostrEvent>()
    private val reactionEventsById = linkedMapOf<String, NostrEvent>()
    private var reactionsRequestedForPubkey: String? = null
    private var reactionsFetchJob: Job? = null

    // Track which reposts belong to which inner event / wrapper timestamps for Feed & NIP-09
    private val _repostAuthors = mutableMapOf<String, String>()
    val repostAuthors: Map<String, String> get() = _repostAuthors

    // Track each profile repost event so NIP-09 can remove the correct embedded note.
    private val _repostSortTime = mutableMapOf<String, Long>()
    private val _repostEventIdsByTarget = mutableMapOf<String, MutableSet<String>>()
    private val _repostEventTargets = mutableMapOf<String, String>()
    private val _repostEventTimes = mutableMapOf<String, MutableMap<String, Long>>()
    private val _deletedRepostEventIds = mutableSetOf<String>()

    private val _followList = MutableStateFlow<List<Nip02.FollowEntry>>(emptyList())
    val followList: StateFlow<List<Nip02.FollowEntry>> = _followList

    private val _relayList = MutableStateFlow<List<RelayConfig>>(emptyList())
    val relayList: StateFlow<List<RelayConfig>> = _relayList

    private val _pinnedNoteIds = MutableStateFlow<Set<String>>(emptySet())
    val pinnedNoteIds: StateFlow<Set<String>> = _pinnedNoteIds

    private val _relayHints = MutableStateFlow<Set<String>>(emptySet())
    val relayHints: StateFlow<Set<String>> = _relayHints

    private val _followedBy = MutableStateFlow<List<String>>(emptyList())
    val followedBy: StateFlow<List<String>> = _followedBy

    private val _hasWotGraph = MutableStateFlow(false)
    val hasWotGraph: StateFlow<Boolean> = _hasWotGraph

    private val _isInNetwork = MutableStateFlow(false)
    val isInNetwork: StateFlow<Boolean> = _isInNetwork

    private val _wotVouchCount = MutableStateFlow(0)
    val wotVouchCount: StateFlow<Int> = _wotVouchCount

    private var wotObserverJob: Job? = null

    private val _followProfileVersion = MutableStateFlow(0)
    val followProfileVersion: StateFlow<Int> = _followProfileVersion

    private val _actionError = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val actionError: SharedFlow<String> = _actionError

    private val _notesSortMode = MutableStateFlow(ProfileSortMode.RECENCY)
    val notesSortMode: StateFlow<ProfileSortMode> = _notesSortMode

    private val _repliesSortMode = MutableStateFlow(ProfileSortMode.RECENCY)
    val repliesSortMode: StateFlow<ProfileSortMode> = _repliesSortMode

    private val _sortedNotes = MutableStateFlow<List<NostrEvent>>(emptyList())
    val sortedNotes: StateFlow<List<NostrEvent>> = _sortedNotes

    private val _sortedNotesLoading = MutableStateFlow(false)
    val sortedNotesLoading: StateFlow<Boolean> = _sortedNotesLoading

    private val _sortedReplies = MutableStateFlow<List<NostrEvent>>(emptyList())
    val sortedReplies: StateFlow<List<NostrEvent>> = _sortedReplies

    private val _sortedRepliesLoading = MutableStateFlow(false)
    val sortedRepliesLoading: StateFlow<Boolean> = _sortedRepliesLoading

    private val _followers = MutableStateFlow<List<ProfileData>>(emptyList())
    val followers: StateFlow<List<ProfileData>> = _followers

    private val _followersLoading = MutableStateFlow(false)
    val followersLoading: StateFlow<Boolean> = _followersLoading

    private val _galleryPosts = MutableStateFlow<List<NostrEvent>>(emptyList())
    val galleryPosts: StateFlow<List<NostrEvent>> = _galleryPosts

    private val _groups = MutableStateFlow<List<SimpleGroupEntry>>(emptyList())
    val groups: StateFlow<List<SimpleGroupEntry>> = _groups

    private val _groupsLoading = MutableStateFlow(false)
    val groupsLoading: StateFlow<Boolean> = _groupsLoading

    private val streamsByKey = linkedMapOf<String, Nip53.LiveActivity>()
    private val _streams = MutableStateFlow<List<Nip53.LiveActivity>>(emptyList())
    val streams: StateFlow<List<Nip53.LiveActivity>> = _streams

    private var targetPubkey: String = ""
    private var eventRepoRef: EventRepository? = null
    private var contactRepoRef: ContactRepository? = null
    private var relayListRepoRef: RelayListRepository? = null
    private var localPublicationJob: Job? = null
    private var relayEventsJob: Job? = null
    private var feedRebuildJob: Job? = null
    private var discoveryObserverJob: Job? = null
    private var userPostsEoseJob: Job? = null
    private var userGroupsEoseJob: Job? = null
    private var refreshJob: Job? = null
    private val followMutationMutex = kotlinx.coroutines.sync.Mutex()
    private val followSyncNonce = java.util.concurrent.atomic.AtomicLong(0L)
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing
    private var relayPoolRef: RelayPool? = null
    private var outboxRouterRef: OutboxRouter? = null
    private var subManagerRef: SubscriptionManager? = null
    private var relayHintStoreRef: RelayHintStore? = null
    private val activeEngagementSubIds = mutableListOf<String>()
    private val activeFollowProfileSubIds = mutableListOf<String>()
    private var topRelayUrls: List<String> = emptyList()

    private var extendedNetworkRepoRef: ExtendedNetworkRepository? = null
    private var isLoadingMoreNotes = false
    private var isLoadingMoreReplies = false
    private var profileFeedNotesGen = 0
    private var profileFeedRepliesGen = 0
    private var profileFollowersGen = 0
    private var profileFeedNotesJob: Job? = null
    private var profileFeedRepliesJob: Job? = null
    private var profileFollowersJob: Job? = null
    // Track oldest event timestamps from the target user (kind 1/6) for pagination.
    // rootNotes contains repost inner events with different authors/timestamps,
    // so we track the user's own event timestamps separately.
    private var oldestNoteTimestamp: Long = Long.MAX_VALUE
    private var oldestReplyTimestamp: Long = Long.MAX_VALUE
    private var latestProfileTimestamp: Long = 0
    private var latestFollowListTimestamp: Long = 0
    private var latestRelayListTimestamp: Long = 0

    companion object {
        private val PUBLIC_POST_KINDS = setOf(1, Nip22.KIND_COMMENT, 20, 21, 22, 1068, 6969)
        private val SUB_IDS = setOf(
            "userprofile",
            "userposts",
            "usergallery",
            "userfollows",
            "userrelays",
            "userpins",
            "usergroups",
            "userstreams",
            "followprofiles",
            "userreactions",
            "userreaction-targets",
            "userreaction-profiles"
        )
    }

    fun loadProfile(
        pubkey: String,
        eventRepo: EventRepository,
        contactRepo: ContactRepository,
        relayPool: RelayPool,
        outboxRouter: OutboxRouter? = null,
        relayListRepo: RelayListRepository? = null,
        subManager: SubscriptionManager? = null,
        topRelayUrls: List<String> = emptyList(),
        relayHintStore: RelayHintStore? = null,
        extendedNetworkRepo: ExtendedNetworkRepository? = null
    ) {
        targetPubkey = pubkey
        _repostAuthors.clear()
        _repostSortTime.clear()
        _repostEventIdsByTarget.clear()
        _repostEventTargets.clear()
        _repostEventTimes.clear()
        _deletedRepostEventIds.clear()
        repostedEventsByInnerId.clear()
        reactionEventsById.clear()
        reactionsRequestedForPubkey = null
        reactionsFetchJob?.cancel()
        reactionsFetchJob = null
        _reactionsLoading.value = false
        _feedEntries.value = emptyList()
        _notesEntries.value = emptyList()
        eventRepoRef = eventRepo
        contactRepoRef = contactRepo
        relayListRepoRef = relayListRepo
        relayPoolRef = relayPool
        outboxRouterRef = outboxRouter
        subManagerRef = subManager
        relayHintStoreRef = relayHintStore
        this.topRelayUrls = topRelayUrls
        oldestNoteTimestamp = Long.MAX_VALUE
        oldestReplyTimestamp = Long.MAX_VALUE
        latestProfileTimestamp = 0
        latestFollowListTimestamp = 0
        latestRelayListTimestamp = 0
        _notesSortMode.value = ProfileSortMode.RECENCY
        _repliesSortMode.value = ProfileSortMode.RECENCY
        _sortedNotes.value = emptyList()
        _sortedNotesLoading.value = false
        _sortedReplies.value = emptyList()
        _sortedRepliesLoading.value = false
        _followers.value = emptyList()
        _followersLoading.value = false
        _galleryPosts.value = emptyList()
        _groups.value = emptyList()
        _groupsLoading.value = false
        streamsByKey.clear()
        _streams.value = emptyList()
        _profile.value = eventRepo.getProfileData(pubkey)
        _relayHints.value = relayHintStore?.getHints(pubkey) ?: emptySet()
        _isFollowing.value = contactRepo.isFollowing(pubkey)

        // Seed cached posts immediately from EventRepository so Notes/Feed/Replies/Gallery
        // tabs render instantly instead of waiting on empty relay round-trips.
        val cachedEvents = eventRepo.getCachedProfileEvents(
            pubkey = pubkey,
            kinds = setOf(1, Nip22.KIND_COMMENT, 20, 21, 22, 1068, 6969, 30023),
            limit = 100
        ).filter { eventRepo.deletedEventsRepo?.isEventDeleted(it) != true }
        val seededRoots = mutableListOf<NostrEvent>()
        val seededReplies = mutableListOf<NostrEvent>()
        val seededGallery = mutableListOf<NostrEvent>()
        for (ev in cachedEvents) {
            when (ev.kind) {
                1, Nip22.KIND_COMMENT -> {
                    if (Nip10.getReplyTarget(ev) == null) {
                        seededRoots.add(ev)
                        if (ev.created_at < oldestNoteTimestamp) oldestNoteTimestamp = ev.created_at
                    } else {
                        seededReplies.add(ev)
                        if (ev.created_at < oldestReplyTimestamp) oldestReplyTimestamp = ev.created_at
                    }
                }
                20, 21, 22 -> {
                    seededGallery.add(ev)
                    seededRoots.add(ev)
                    if (ev.created_at < oldestNoteTimestamp) oldestNoteTimestamp = ev.created_at
                }
                else -> {
                    seededRoots.add(ev)
                    if (ev.created_at < oldestNoteTimestamp) oldestNoteTimestamp = ev.created_at
                }
            }
        }
        _rootNotes.value = seededRoots.distinctBy { it.id }.sortedByDescending { it.created_at }
        _replies.value = seededReplies.distinctBy { it.id }.sortedByDescending { it.created_at }
        _galleryPosts.value = seededGallery.distinctBy { it.id }.sortedByDescending { it.created_at }
        rebuildFeedEntries()
        localPublicationJob?.cancel()
        localPublicationJob = viewModelScope.launch {
            var localIds = emptySet<String>()
            eventRepo.notePublisherState.collectLatest { publisher ->
                _rootNotes.value = _rootNotes.value.filter { it.id !in localIds }
                _replies.value = _replies.value.filter { it.id !in localIds }
                _galleryPosts.value = _galleryPosts.value.filter { it.id !in localIds }
                localIds = emptySet()
                if (publisher == null) return@collectLatest
                publisher.publications.map { publications ->
                    publications.values.filter { it.acceptedCount == 0 }.map { it.event }.filter {
                        it.pubkey == pubkey && eventRepo.deletedEventsRepo?.isEventDeleted(it) != true
                    }
                }.distinctUntilChanged().collect { local ->
                    localIds = local.map { it.id }.toSet()
                    // Recover posts that no relay can return, including after an app restart.
                    val (replies, roots) = local.partition {
                        it.kind == Nip22.KIND_COMMENT || (it.kind == 1 && Nip10.getReplyTarget(it) != null)
                    }
                    _rootNotes.value = (_rootNotes.value + roots).distinctBy { it.id }
                        .sortedByDescending { it.created_at }
                    _replies.value = (_replies.value + replies).distinctBy { it.id }.sortedByDescending { it.created_at }
                    _galleryPosts.value = (_galleryPosts.value + local.filter { it.kind in setOf(20, 21, 22) })
                        .distinctBy { it.id }.sortedByDescending { it.created_at }
                    rebuildFeedEntries()
                }
            }
        }
        extendedNetworkRepoRef = extendedNetworkRepo
        val initialFollowedBy = extendedNetworkRepo?.getFollowedBy(pubkey)?.toList() ?: emptyList()
        _followedBy.value = initialFollowedBy
        refreshWotMetrics(pubkey, initialFollowedBy.size)
        Log.d("UserProfileVM", "loadProfile: followedBy=${_followedBy.value.size} for $pubkey, discoveryState=${extendedNetworkRepo?.discoveryState?.value}")

        wotObserverJob?.cancel()
        wotObserverJob = if (extendedNetworkRepo != null) {
            viewModelScope.launch {
                extendedNetworkRepo.cachedNetwork.collect {
                    val fb = _followedBy.value
                    refreshWotMetrics(pubkey, fb.size)
                }
            }
        } else null

        // Close any prior subs (e.g. re-subscribe after relay list discovery)
        closeAllSubs(relayPool)

        // If social graph is still being computed, re-query when discovery completes
        if (_followedBy.value.isEmpty() && extendedNetworkRepo != null) {
            discoveryObserverJob = viewModelScope.launch {
                extendedNetworkRepo.discoveryState.first { it is DiscoveryState.Complete || it is DiscoveryState.Failed }
                val result = extendedNetworkRepo.getFollowedBy(pubkey).toList()
                Log.d("UserProfileVM", "Discovery finished, followedBy=${result.size} for $pubkey")
                _followedBy.value = result
                refreshWotMetrics(pubkey, result.size)
            }
        }

        // Request relay list for this user
        outboxRouter?.requestMissingRelayLists(listOf(pubkey))

        // Request fresh profile and kind:10022 Scruple Tip config as separate filters so multiple
        // kind:0 revisions can never crowd out kind:10022 under a shared limit.
        val profileFilters = listOf(
            Filter(kinds = listOf(0), authors = listOf(pubkey), limit = 1),
            Filter(kinds = listOf(com.wisp.app.nostr.NipScrupleTips.KIND_CONFIG), authors = listOf(pubkey), limit = 1)
        )
        val profileReqMsg = ClientMessage.req("userprofile", profileFilters)
        val postsFilter = Filter(kinds = listOf(1, Nip22.KIND_COMMENT, 5, 6, 16, 1068, 6969, 30023, 20, 21, 22), authors = listOf(pubkey), limit = 50)
        // Gallery posts can be old and curated — fetch separately with no since filter, higher limit
        val galleryFilter = Filter(kinds = listOf(20, 21, 22), authors = listOf(pubkey), limit = 100)
        val followFilter = Filter(kinds = listOf(3), authors = listOf(pubkey), limit = 1)
        val relayFilter = Filter(kinds = listOf(10002), authors = listOf(pubkey), limit = 1)
        val pinFilter = Filter(kinds = listOf(10001), authors = listOf(pubkey), limit = 1)
        val groupsFilter = Filter(kinds = listOf(Nip51.KIND_SIMPLE_GROUPS), authors = listOf(pubkey), limit = 1)
        val streamKinds = listOf(Nip53.KIND_LIVE_ACTIVITY, Nip53.KIND_AUDIO_SPACE)
        val streamAuthorsFilter = Filter(kinds = streamKinds, authors = listOf(pubkey), limit = 30)
        val streamTaggedFilter = Filter(kinds = streamKinds, pTags = listOf(pubkey), limit = 30)
        val streamMsg = ClientMessage.req("userstreams", listOf(streamAuthorsFilter, streamTaggedFilter))

        if (outboxRouter != null) {
            outboxRouter.subscribeToUserWriteRelays("userprofile", pubkey, profileFilters)
            outboxRouter.subscribeToUserWriteRelays("userposts", pubkey, postsFilter)
            outboxRouter.subscribeToUserWriteRelays("usergallery", pubkey, galleryFilter)
            outboxRouter.subscribeToUserWriteRelays("userfollows", pubkey, followFilter)
            outboxRouter.subscribeToUserWriteRelays("userrelays", pubkey, relayFilter)
            outboxRouter.subscribeToUserWriteRelays("userpins", pubkey, pinFilter)
            outboxRouter.subscribeToUserWriteRelays("usergroups", pubkey, groupsFilter)
            outboxRouter.subscribeToUserWriteRelays("userstreams", pubkey, listOf(streamAuthorsFilter, streamTaggedFilter))
        } else {
            relayPool.sendToAll(profileReqMsg)
            relayPool.sendToAll(ClientMessage.req("userposts", postsFilter))
            relayPool.sendToAll(ClientMessage.req("usergallery", galleryFilter))
            relayPool.sendToAll(ClientMessage.req("userfollows", followFilter))
            relayPool.sendToAll(ClientMessage.req("userrelays", relayFilter))
            relayPool.sendToAll(ClientMessage.req("userpins", pinFilter))
            relayPool.sendToAll(ClientMessage.req("usergroups", groupsFilter))
            relayPool.sendToAll(streamMsg)
        }
        // Also query live discovery relays + canonical Fire Wisp relay so streamer/co-host streams resolve cleanly
        for (url in (Nip53.LIVE_DISCOVERY_RELAYS + listOf(RelayConfig.CANONICAL_FIREWISP_RELAY)).distinct()) {
            relayPool.sendToRelayOrEphemeral(url, streamMsg)
        }
        // Also query top scored relays + known author relay hints as safety net
        val fallbackProfileRelays = (topRelayUrls + (relayHintStore?.getHints(pubkey).orEmpty())).distinct().take(8)
        for (url in fallbackProfileRelays) {
            relayPool.sendToRelayOrEphemeral(url, ClientMessage.req("userposts", postsFilter))
            relayPool.sendToRelayOrEphemeral(url, ClientMessage.req("usergallery", galleryFilter))
            relayPool.sendToRelayOrEphemeral(url, profileReqMsg)
            relayPool.sendToRelayOrEphemeral(url, ClientMessage.req("userfollows", followFilter))
        }
        // Query indexer + Scruple discovery relays for groups list (kind 10009) and profile/kind:10022 metadata
        _groupsLoading.value = true
        for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
            relayPool.sendToRelayOrEphemeral(url, ClientMessage.req("usergroups", groupsFilter))
        }
        for (url in (RelayConfig.SCRUPLE_CONFIG_DISCOVERY_RELAYS + RelayConfig.DEFAULT_INDEXER_RELAYS).distinct()) {
            relayPool.sendToRelayOrEphemeral(url, profileReqMsg)
        }

        // After posts EOSE, subscribe for engagement data
        if (subManager != null) {
            userPostsEoseJob = viewModelScope.launch {
                withTimeoutOrNull(15_000) {
                    relayPool.eoseSignals.first { it == "userposts" }
                }
                subscribeEngagementForProfile(relayPool)
            }
        }

        // Stop groups loading after EOSE or timeout
        userGroupsEoseJob = viewModelScope.launch {
            withTimeoutOrNull(8_000) {
                relayPool.eoseSignals.first { it == "usergroups" }
            }
            _groupsLoading.value = false
        }

        relayEventsJob?.cancel()
        relayEventsJob = viewModelScope.launch {
            relayPool.relayEvents.collect { (event, relayUrl, subscriptionId) ->
                // Track relay hints for all events we see
                relayHintStore?.addAuthorRelay(event.pubkey, relayUrl)
                relayHintStore?.extractHintsFromTags(event)
                // Refresh hints for the profile being viewed
                if (event.pubkey == pubkey) {
                    _relayHints.value = relayHintStore?.getHints(pubkey) ?: emptySet()
                }
                // Only process events from our own subscriptions
                if (subscriptionId !in SUB_IDS && !subscriptionId.startsWith("followprofiles") && !subscriptionId.startsWith("user-engage") && subscriptionId != "userposts-more" && subscriptionId != "userreplies-more") return@collect
                if (event.id in _deletedRepostEventIds) return@collect

                // Route engagement events — reactions, zaps, Scruple tips, reply counts
                if (subscriptionId.startsWith("user-engage")) {
                    when (event.kind) {
                        7 -> eventRepo.addEvent(event)
                        9735 -> eventRepo.addEvent(event)
                        com.wisp.app.nostr.NipScrupleTips.KIND -> eventRepo.addEvent(event)
                        1, Nip22.KIND_COMMENT -> {
                            val parentId = Nip10.getReplyTarget(event)
                            if (parentId != null) eventRepo.addReplyCount(parentId, event.id)
                        }
                    }
                    return@collect
                }

                if (event.kind == Nip53.KIND_LIVE_ACTIVITY || event.kind == Nip53.KIND_AUDIO_SPACE) {
                    val activity = Nip53.parseLiveActivity(event)
                    if (activity != null && (
                        activity.hostPubkey.equals(pubkey, ignoreCase = true) ||
                        activity.streamerPubkey.equals(pubkey, ignoreCase = true)
                    )) {
                        eventRepo.cacheEvent(event)
                        val key = Nip53.aTagValue(activity.hostPubkey, activity.dTag)
                        val existing = streamsByKey[key]
                        if (existing == null || activity.createdAt >= existing.createdAt) {
                            streamsByKey[key] = activity
                            _streams.value = streamsByKey.values.sortedWith(
                                compareByDescending<Nip53.LiveActivity> { it.status == "live" }
                                    .thenByDescending { it.starts ?: it.createdAt }
                            )
                        }
                    }
                    return@collect
                }
                if (event.kind == 10002 && event.pubkey == pubkey) {
                    relayListRepo?.updateFromEvent(event)
                }
                if (event.pubkey == pubkey) {
                    if (event.kind in PUBLIC_POST_KINDS) {
                        eventRepo.addEventRelay(event.id, relayUrl)
                    }
                    when (event.kind) {
                        0 -> {
                            if (event.created_at > latestProfileTimestamp) {
                                latestProfileTimestamp = event.created_at
                                eventRepo.cacheEvent(event)
                                _profile.value = eventRepo.getProfileData(pubkey)
                            }
                        }
                        com.wisp.app.nostr.NipScrupleTips.KIND_CONFIG -> {
                            eventRepo.updateScrupleConfigFromEvent(event)
                        }
                        1, Nip22.KIND_COMMENT -> {
                            eventRepo.cacheEvent(event)
                            if (Nip10.getReplyTarget(event) == null) {
                                if (event.created_at < oldestNoteTimestamp) oldestNoteTimestamp = event.created_at
                                val current = _rootNotes.value.toMutableList()
                                if (current.none { it.id == event.id }) {
                                    current.add(event)
                                    current.sortByDescending { it.created_at }
                                    _rootNotes.value = current
                                    scheduleRebuildFeedEntries()
                                }
                            } else {
                                if (event.created_at < oldestReplyTimestamp) oldestReplyTimestamp = event.created_at
                                val current = _replies.value.toMutableList()
                                if (current.none { it.id == event.id }) {
                                    current.add(event)
                                    current.sortByDescending { it.created_at }
                                    _replies.value = current
                                    scheduleRebuildFeedEntries()
                                }
                            }
                        }
                        30023, 1068, 6969 -> {
                            eventRepo.cacheEvent(event)
                            if (event.created_at < oldestNoteTimestamp) oldestNoteTimestamp = event.created_at
                            val current = _rootNotes.value.toMutableList()
                            if (current.none { it.id == event.id }) {
                                current.add(event)
                                current.sortByDescending { it.created_at }
                                _rootNotes.value = current
                                scheduleRebuildFeedEntries()
                            }
                        }
                        20, 21, 22 -> {
                            eventRepo.cacheEvent(event)
                            // Add to gallery posts (fed by both the notes stream and the
                            // dedicated, unbounded usergallery sub)
                            val gallery = _galleryPosts.value.toMutableList()
                            if (gallery.none { it.id == event.id }) {
                                gallery.add(event)
                                gallery.sortByDescending { it.created_at }
                                _galleryPosts.value = gallery
                            }
                            if (subscriptionId == "userposts" || subscriptionId == "userposts-more") {
                                if (event.created_at < oldestNoteTimestamp) oldestNoteTimestamp = event.created_at
                                val current = _rootNotes.value.toMutableList()
                                if (current.none { it.id == event.id }) {
                                    current.add(event)
                                    current.sortByDescending { it.created_at }
                                    _rootNotes.value = current
                                    scheduleRebuildFeedEntries()
                                }
                            }
                        }
                        7 -> {
                            if (subscriptionId == "userreactions") {
                                reactionEventsById[event.id] = event
                                scheduleRebuildFeedEntries()
                            }
                        }
                        5 -> {
                            eventRepo.addEvent(event)
                            val currentRoots = _rootNotes.value.toMutableList()
                            val currentReplies = _replies.value.toMutableList()
                            var rootsChanged = false
                            var repliesChanged = false
                            var feedChanged = false

                            for (deletedId in Nip09.getDeletedEventIds(event)) {
                                _deletedRepostEventIds.add(deletedId)
                                if (reactionEventsById.remove(deletedId) != null) feedChanged = true
                                val targetId = _repostEventTargets.remove(deletedId)
                                if (targetId != null) {
                                    val repostIds = _repostEventIdsByTarget[targetId]
                                    repostIds?.remove(deletedId)
                                    _repostEventTimes[targetId]?.remove(deletedId)
                                    if (repostIds.isNullOrEmpty()) {
                                        _repostEventIdsByTarget.remove(targetId)
                                        _repostEventTimes.remove(targetId)
                                        _repostAuthors.remove(targetId)
                                        _repostSortTime.remove(targetId)
                                        repostedEventsByInnerId.remove(targetId)
                                    } else {
                                        _repostSortTime[targetId] =
                                            _repostEventTimes[targetId]?.values?.maxOrNull() ?: 0L
                                    }
                                    feedChanged = true
                                } else {
                                    if (currentRoots.removeAll { it.id == deletedId }) rootsChanged = true
                                    if (currentReplies.removeAll { it.id == deletedId }) repliesChanged = true
                                }
                            }

                            if (rootsChanged) {
                                currentRoots.sortByDescending { it.created_at }
                                _rootNotes.value = currentRoots
                            }
                            if (repliesChanged) _replies.value = currentReplies
                            if (rootsChanged || repliesChanged || feedChanged) {
                                rebuildFeedEntries()
                            }
                        }
                        6, 16 -> {
                            if (event.id in _deletedRepostEventIds) return@collect
                            eventRepo.addEvent(event)
                            if (event.created_at < oldestNoteTimestamp) oldestNoteTimestamp = event.created_at
                            // Track reposted event separately for Feed tab and retain wrapper IDs/timestamps for NIP-09.
                            if (event.content.isNotBlank()) {
                                try {
                                    val inner = NostrEvent.fromJson(event.content)
                                    eventRepo.cacheEvent(inner)
                                    _repostEventTargets[event.id] = inner.id
                                    _repostEventIdsByTarget.getOrPut(inner.id) { mutableSetOf() }.add(event.id)
                                    val times = _repostEventTimes.getOrPut(inner.id) { mutableMapOf() }
                                    times[event.id] = event.created_at
                                    _repostAuthors[inner.id] = event.pubkey
                                    _repostSortTime[inner.id] = times.values.maxOrNull() ?: event.created_at
                                    repostedEventsByInnerId[inner.id] = inner
                                    scheduleRebuildFeedEntries()
                                } catch (_: Exception) {}
                            }
                        }
                        3 -> {
                            if (event.created_at <= latestFollowListTimestamp) return@collect
                            latestFollowListTimestamp = event.created_at
                            val follows = Nip02.parseFollowList(event)
                            _followList.value = follows
                            // Request profiles for followed users we haven't cached
                            val uncached = follows
                                .map { it.pubkey }
                                .filter { eventRepo.getProfileData(it) == null }
                            if (uncached.isNotEmpty()) {
                                // Close any prior follow profile subs
                                for (subId in activeFollowProfileSubIds) relayPool.closeOnAllRelays(subId)
                                activeFollowProfileSubIds.clear()
                                // Chunk into batches to stay within relay filter limits
                                val batches = uncached.chunked(50)
                                batches.forEachIndexed { index, batch ->
                                    val subId = if (index == 0) "followprofiles" else "followprofiles-$index"
                                    activeFollowProfileSubIds.add(subId)
                                    val profileReq = Filter(
                                        kinds = listOf(0),
                                        authors = batch,
                                        limit = batch.size
                                    )
                                    relayPool.sendToAll(
                                        ClientMessage.req(subId, profileReq)
                                    )
                                }
                                // Close all followprofiles subs after EOSE or timeout
                                viewModelScope.launch {
                                    withTimeoutOrNull(15_000) {
                                        relayPool.eoseSignals.first { it == "followprofiles" }
                                    }
                                    for (subId in activeFollowProfileSubIds) {
                                        relayPool.closeOnAllRelays(subId)
                                    }
                                    activeFollowProfileSubIds.clear()
                                }
                            }
                        }
                        10001 -> {
                            _pinnedNoteIds.value = Nip51.parsePinList(event)
                        }
                        10002 -> {
                            if (event.created_at <= latestRelayListTimestamp) return@collect
                            latestRelayListTimestamp = event.created_at
                            _relayList.value = Nip65.parseRelayList(event)
                            // Re-subscribe now that we know the user's write relays while
                            // preserving fallback queries on topRelayUrls + relay hints.
                            outboxRouterRef?.let { router ->
                                relayPool.closeOnAllRelays("userposts")
                                relayPool.closeOnAllRelays("userprofile")
                                relayPool.closeOnAllRelays("userfollows")
                                router.subscribeToUserWriteRelays("userposts", pubkey, postsFilter)
                                router.subscribeToUserWriteRelays("userprofile", pubkey, profileFilters)
                                router.subscribeToUserWriteRelays("userfollows", pubkey, followFilter)
                                val safetyRelays = (topRelayUrls + (relayHintStore?.getHints(pubkey).orEmpty())).distinct().take(6)
                                for (url in safetyRelays) {
                                    relayPool.sendToRelayOrEphemeral(url, ClientMessage.req("userposts", postsFilter))
                                    relayPool.sendToRelayOrEphemeral(url, profileReqMsg)
                                }
                            }
                        }
                        Nip51.KIND_SIMPLE_GROUPS -> {
                            val parsed = Nip51.parseSimpleGroups(event)
                            if (parsed.isNotEmpty()) {
                                _groups.value = parsed
                            }
                            _groupsLoading.value = false
                        }
                    }
                } else if (subscriptionId == "userreaction-targets") {
                    eventRepo.cacheEvent(event)
                    scheduleRebuildFeedEntries()
                } else if (event.kind == 0) {
                    // Profile for a followed user or reaction target author
                    eventRepo.cacheEvent(event)
                    _followProfileVersion.value++
                }
            }
        }
    }

    private fun subscribeEngagementForProfile(relayPool: RelayPool) {
        for (subId in activeEngagementSubIds) relayPool.closeOnAllRelays(subId)
        activeEngagementSubIds.clear()

        val eventIds = (_rootNotes.value.map { it.id } +
            _replies.value.map { it.id } +
            repostedEventsByInnerId.keys +
            _sortedNotes.value.map { it.id } +
            _sortedReplies.value.map { it.id }).distinct()
        if (eventIds.isEmpty()) return

        // All events belong to targetPubkey — route to their inbox relays
        val router = outboxRouterRef
        if (router != null) {
            val eventsByAuthor = mapOf(targetPubkey to eventIds)
            router.subscribeEngagementByAuthors("user-engage", eventsByAuthor, activeEngagementSubIds)
        } else {
            // Fallback: no router available, use read relays
            eventIds.chunked(50).forEachIndexed { index, batch ->
                val subId = if (index == 0) "user-engage" else "user-engage-$index"
                activeEngagementSubIds.add(subId)
                val filters = listOf(
                    Filter(kinds = listOf(7), eTags = batch),
                    Filter(kinds = listOf(6), eTags = batch),
                    Filter(kinds = listOf(9735, com.wisp.app.nostr.NipScrupleTips.KIND), eTags = batch),
                    Filter(kinds = listOf(1, Nip22.KIND_COMMENT), eTags = batch)
                )
                relayPool.sendToReadRelays(ClientMessage.req(subId, filters))
            }
        }
        // Also query top scored relays for engagement
        eventIds.chunked(50).forEachIndexed { index, batch ->
            val subId = "user-engage-top-$index"
            activeEngagementSubIds.add(subId)
            val filters = listOf(
                Filter(kinds = listOf(7), eTags = batch),
                Filter(kinds = listOf(6), eTags = batch),
                Filter(kinds = listOf(9735), eTags = batch),
                Filter(kinds = listOf(1, Nip22.KIND_COMMENT), eTags = batch)
            )
            for (url in topRelayUrls) {
                relayPool.sendToRelayOrEphemeral(url, ClientMessage.req(subId, filters))
            }
        }
    }

    private fun closeAllSubs(relayPool: RelayPool) {
        for (subId in SUB_IDS) {
            relayPool.closeOnAllRelays(subId)
        }
        relayPool.closeOnAllRelays("userposts-more")
        relayPool.closeOnAllRelays("userreplies-more")
        for (subId in activeFollowProfileSubIds) {
            relayPool.closeOnAllRelays(subId)
        }
        activeFollowProfileSubIds.clear()
        for (subId in activeEngagementSubIds) {
            relayPool.closeOnAllRelays(subId)
        }
        activeEngagementSubIds.clear()
        profileFeedNotesJob?.cancel()
        profileFeedNotesJob = null
        profileFeedRepliesJob?.cancel()
        profileFeedRepliesJob = null
        profileFollowersJob?.cancel()
        profileFollowersJob = null
        reactionsFetchJob?.cancel()
        reactionsFetchJob = null
        relayEventsJob?.cancel()
        relayEventsJob = null
        feedRebuildJob?.cancel()
        feedRebuildJob = null
        discoveryObserverJob?.cancel()
        discoveryObserverJob = null
        userPostsEoseJob?.cancel()
        userPostsEoseJob = null
        userGroupsEoseJob?.cancel()
        userGroupsEoseJob = null
    }

    /** Rebuild profile feed entries on tracked collector without leaking duplicate jobs. */
    private fun scheduleRebuildFeedEntries() {
        rebuildFeedEntries()
    }

    /** Pull-to-refresh for the currently viewed profile. */
    fun refresh() {
        val pk = targetPubkey.ifBlank { return }
        val eventRepo = eventRepoRef ?: return
        val contactRepo = contactRepoRef ?: return
        val relayPool = relayPoolRef ?: return
        val shouldReloadReactions = reactionsRequestedForPubkey == pk
        _isRefreshing.value = true
        loadProfile(
            pubkey = pk,
            eventRepo = eventRepo,
            contactRepo = contactRepo,
            relayPool = relayPool,
            outboxRouter = outboxRouterRef,
            relayListRepo = relayListRepoRef,
            subManager = subManagerRef,
            topRelayUrls = topRelayUrls,
            relayHintStore = relayHintStoreRef,
            extendedNetworkRepo = extendedNetworkRepoRef
        )
        if (shouldReloadReactions) loadFeedReactions()
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val started = System.currentTimeMillis()
            withTimeoutOrNull(3_500L) {
                relayPool.eoseSignals.first { it == "userposts" }
            }
            val elapsed = System.currentTimeMillis() - started
            if (elapsed < 300L) delay(300L - elapsed)
            _isRefreshing.value = false
        }
    }

    private fun rebuildFeedEntries() {
        val repo = eventRepoRef
        val postsById = linkedMapOf<String, ProfileFeedEntry.Post>()
        val notesAndRepostsById = linkedMapOf<String, ProfileFeedEntry.Post>()
        for (ev in _rootNotes.value) {
            val entry = ProfileFeedEntry.Post(event = ev, repostedBy = null, sortTime = ev.created_at)
            postsById[ev.id] = entry
            notesAndRepostsById[ev.id] = entry
        }
        for (ev in _replies.value) {
            postsById.putIfAbsent(ev.id, ProfileFeedEntry.Post(event = ev, repostedBy = null, sortTime = ev.created_at))
        }
        for ((innerId, inner) in repostedEventsByInnerId) {
            val repostTime = _repostSortTime[innerId] ?: inner.created_at
            val reposter = _repostAuthors[innerId] ?: targetPubkey
            val repostEntry = ProfileFeedEntry.Post(
                event = inner,
                repostedBy = reposter,
                sortTime = repostTime
            )
            postsById[innerId] = repostEntry
            notesAndRepostsById[innerId] = repostEntry
        }
        _notesEntries.value = notesAndRepostsById.values.sortedByDescending { it.sortTime }
        val reactions = reactionEventsById.values.mapNotNull { ev ->
            val targetId = ev.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1) ?: return@mapNotNull null
            val rawEmoji = ev.content.ifBlank { "+" }
            val shortcode = rawEmoji.removeSurrounding(":")
            val emojiUrl = if (rawEmoji.startsWith(":") && rawEmoji.endsWith(":") && shortcode.isNotEmpty()) {
                ev.tags.firstOrNull { it.size >= 3 && it[0] == "emoji" && it[1] == shortcode }?.get(2)
                    ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            } else null
            ProfileFeedEntry.Reaction(
                reactionEvent = ev,
                targetEventId = targetId,
                targetEvent = repo?.getEvent(targetId),
                emoji = rawEmoji,
                emojiUrl = emojiUrl,
                sortTime = ev.created_at
            )
        }
        _feedEntries.value = (postsById.values + reactions).sortedByDescending { it.sortTime }
    }

    fun loadFeedReactions() {
        val pubkey = targetPubkey.ifBlank { return }
        if (reactionsRequestedForPubkey == pubkey) return
        val pool = relayPoolRef ?: return
        val repo = eventRepoRef
        reactionsRequestedForPubkey = pubkey
        reactionsFetchJob?.cancel()
        reactionsFetchJob = viewModelScope.launch {
            _reactionsLoading.value = true
            try {
                val filter = Filter(kinds = listOf(7), authors = listOf(pubkey), limit = 50)
                val router = outboxRouterRef
                if (router != null) {
                    router.subscribeToUserWriteRelays("userreactions", pubkey, filter)
                } else {
                    pool.sendToReadRelays(ClientMessage.req("userreactions", filter))
                }
                for (url in topRelayUrls) {
                    pool.sendToRelayOrEphemeral(url, ClientMessage.req("userreactions", filter))
                }
                withTimeoutOrNull(4_000) {
                    pool.eoseSignals.first { it == "userreactions" }
                }
                pool.closeOnAllRelays("userreactions")
                _reactionsLoading.value = false

                val missingTargetIds = reactionEventsById.values
                    .mapNotNull { ev -> ev.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1) }
                    .distinct()
                    .filter { repo?.getEvent(it) == null }
                    .take(50)
                if (missingTargetIds.isNotEmpty()) {
                    val targetFilter = Filter(ids = missingTargetIds, limit = missingTargetIds.size)
                    pool.sendToReadRelays(ClientMessage.req("userreaction-targets", targetFilter))
                    for (url in topRelayUrls) {
                        pool.sendToRelayOrEphemeral(url, ClientMessage.req("userreaction-targets", targetFilter))
                    }
                    withTimeoutOrNull(4_000) {
                        pool.eoseSignals.first { it == "userreaction-targets" }
                    }
                    pool.closeOnAllRelays("userreaction-targets")
                    rebuildFeedEntries()
                }

                val missingAuthors = reactionEventsById.values
                    .mapNotNull { ev -> ev.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1) }
                    .mapNotNull { repo?.getEvent(it)?.pubkey }
                    .distinct()
                    .filter { repo?.getProfileData(it) == null }
                    .take(50)
                if (missingAuthors.isNotEmpty()) {
                    val profFilter = Filter(kinds = listOf(0), authors = missingAuthors, limit = missingAuthors.size)
                    pool.sendToReadRelays(ClientMessage.req("userreaction-profiles", profFilter))
                    for (url in topRelayUrls) {
                        pool.sendToRelayOrEphemeral(url, ClientMessage.req("userreaction-profiles", profFilter))
                    }
                    withTimeoutOrNull(4_000) {
                        pool.eoseSignals.first { it == "userreaction-profiles" }
                    }
                    pool.closeOnAllRelays("userreaction-profiles")
                    rebuildFeedEntries()
                }
            } finally {
                _reactionsLoading.value = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        relayPoolRef?.let { closeAllSubs(it) }
    }

    fun loadMoreNotes() {
        if (isLoadingMoreNotes) return
        isLoadingMoreNotes = true
        if (oldestNoteTimestamp == Long.MAX_VALUE) { isLoadingMoreNotes = false; return }

        val pool = relayPoolRef ?: run { isLoadingMoreNotes = false; return }
        val filter = Filter(kinds = listOf(1, Nip22.KIND_COMMENT, 5, 6, 1068, 6969, 30023, 20, 21, 22), authors = listOf(targetPubkey), until = oldestNoteTimestamp - 1, limit = 50)

        val router = outboxRouterRef
        if (router != null) {
            router.subscribeToUserWriteRelays("userposts-more", targetPubkey, filter)
        } else {
            pool.sendToAll(ClientMessage.req("userposts-more", filter))
        }
        for (url in topRelayUrls) {
            pool.sendToRelayOrEphemeral(url, ClientMessage.req("userposts-more", filter))
        }

        viewModelScope.launch {
            withTimeoutOrNull(10_000) {
                pool.eoseSignals.first { it == "userposts-more" }
            }
            delay(2_000)
            pool.closeOnAllRelays("userposts-more")
            isLoadingMoreNotes = false
        }
    }

    fun loadMoreReplies() {
        if (isLoadingMoreReplies) return
        isLoadingMoreReplies = true
        if (oldestReplyTimestamp == Long.MAX_VALUE) { isLoadingMoreReplies = false; return }

        val pool = relayPoolRef ?: run { isLoadingMoreReplies = false; return }
        val filter = Filter(kinds = listOf(1, Nip22.KIND_COMMENT), authors = listOf(targetPubkey), until = oldestReplyTimestamp - 1, limit = 50)

        val router = outboxRouterRef
        if (router != null) {
            router.subscribeToUserWriteRelays("userreplies-more", targetPubkey, filter)
        } else {
            pool.sendToAll(ClientMessage.req("userreplies-more", filter))
        }
        for (url in topRelayUrls) {
            pool.sendToRelayOrEphemeral(url, ClientMessage.req("userreplies-more", filter))
        }

        viewModelScope.launch {
            withTimeoutOrNull(10_000) {
                pool.eoseSignals.first { it == "userreplies-more" }
            }
            delay(2_000)
            pool.closeOnAllRelays("userreplies-more")
            isLoadingMoreReplies = false
        }
    }

    fun setNotesSortMode(mode: ProfileSortMode) {
        _notesSortMode.value = mode
        if (mode == ProfileSortMode.RECENCY) {
            profileFeedNotesJob?.cancel()
            profileFeedNotesJob = null
            _sortedNotes.value = emptyList()
            _sortedNotesLoading.value = false
        } else {
            val repo = eventRepoRef
            _sortedNotes.value = sortLocalNotesByMetric(_rootNotes.value, mode, repo)
            _sortedNotesLoading.value = false
        }
    }

    fun setRepliesSortMode(mode: ProfileSortMode) {
        _repliesSortMode.value = mode
        if (mode == ProfileSortMode.RECENCY) {
            profileFeedRepliesJob?.cancel()
            profileFeedRepliesJob = null
            _sortedReplies.value = emptyList()
            _sortedRepliesLoading.value = false
        } else {
            val repo = eventRepoRef
            _sortedReplies.value = sortLocalNotesByMetric(_replies.value, mode, repo)
            _sortedRepliesLoading.value = false
        }
    }

    private fun sortLocalNotesByMetric(
        items: List<NostrEvent>,
        mode: ProfileSortMode,
        repo: EventRepository?
    ): List<NostrEvent> {
        if (repo == null) return items
        return items.sortedByDescending { ev ->
            when (mode) {
                ProfileSortMode.ZAPS -> repo.getZapSats(ev.id)
                ProfileSortMode.LIKES -> repo.getReactionCount(ev.id).toLong()
                ProfileSortMode.REPOSTS -> repo.getRepostCount(ev.id).toLong()
                ProfileSortMode.REPLIES -> repo.getReplyCount(ev.id).toLong()
                ProfileSortMode.RECENCY -> ev.created_at
            }
        }
    }

    fun loadFollowers() {
        val pubkey = targetPubkey
        if (pubkey.isBlank()) {
            _followersLoading.value = false
            return
        }
        val pool = relayPoolRef ?: run {
            _followersLoading.value = false
            return
        }
        val repo = eventRepoRef
        profileFollowersJob?.cancel()
        profileFollowersJob = viewModelScope.launch {
            _followersLoading.value = true
            val seenPubkeys = LinkedHashSet<String>()
            // Seed immediately from already-known network followers so the tab is instant.
            seenPubkeys.addAll(_followedBy.value)
            fun emitFollowers() {
                val list = seenPubkeys.map { pk ->
                    repo?.getProfileData(pk) ?: ProfileData(
                        pubkey = pk,
                        name = null,
                        displayName = null,
                        about = null,
                        picture = null,
                        banner = null,
                        nip05 = null,
                        lud16 = null,
                        updatedAt = 0L
                    )
                }
                _followers.value = list
            }
            if (seenPubkeys.isNotEmpty()) emitFollowers()

            try {
                val queryRelays = (
                    pool.getRelayUrls().take(6) +
                        RelayConfig.DEFAULT_INDEXER_RELAYS +
                        listOf(RelayConfig.CANONICAL_FIREWISP_RELAY)
                    ).distinct().take(10)
                pool.queryRelays(
                    urls = queryRelays,
                    subId = "userfollowers-${pubkey.take(8)}",
                    filters = listOf(Filter(kinds = listOf(3), pTags = listOf(pubkey), limit = 300)),
                    timeoutMs = 5_000L
                ) { relayEv ->
                    val ev = relayEv.event
                    if (ev.kind == 3 && !ev.pubkey.equals(pubkey, ignoreCase = true) &&
                        ev.tags.any { it.size >= 2 && it[0] == "p" && it[1].equals(pubkey, ignoreCase = true) }
                    ) {
                        seenPubkeys.add(ev.pubkey)
                    }
                }
                emitFollowers()
                val missing = seenPubkeys.filter { repo?.getProfileData(it) == null }.take(80)
                if (missing.isNotEmpty()) {
                    val profileReq = ClientMessage.req(
                        "followprofiles-followers",
                        Filter(kinds = listOf(0), authors = missing, limit = missing.size)
                    )
                    // Track + bound the subscription so it closes on screen exit (via
                    // activeFollowProfileSubIds) and after a timeout — it previously leaked
                    // forever and closeAllSubs() never removed it (R3-5).
                    activeFollowProfileSubIds.add("followprofiles-followers")
                    pool.sendToAll(profileReq)
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(15_000L)
                        pool.closeOnAllRelays("followprofiles-followers")
                        activeFollowProfileSubIds.remove("followprofiles-followers")
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep whatever local followers we already surfaced
            } finally {
                _followersLoading.value = false
            }
        }
    }

    private fun subscribeProfileRelayFeed(url: String, isReplies: Boolean) {
        val pool = relayPoolRef ?: return
        if (isReplies) {
            profileFeedRepliesGen++
            val gen = profileFeedRepliesGen
            val subId = "profile-feed-replies-$gen"
            profileFeedRepliesJob?.cancel()
            _sortedReplies.value = emptyList()
            _sortedRepliesLoading.value = true
            profileFeedRepliesJob = viewModelScope.launch { runProfileFeedSub(pool, url, subId, gen, isReplies = true) }
        } else {
            profileFeedNotesGen++
            val gen = profileFeedNotesGen
            val subId = "profile-feed-notes-$gen"
            profileFeedNotesJob?.cancel()
            _sortedNotes.value = emptyList()
            _sortedNotesLoading.value = true
            profileFeedNotesJob = viewModelScope.launch { runProfileFeedSub(pool, url, subId, gen, isReplies = false) }
        }
    }

    private suspend fun runProfileFeedSub(pool: RelayPool, url: String, subId: String, gen: Int, isReplies: Boolean) {
        val genCheck = { if (isReplies) profileFeedRepliesGen == gen else profileFeedNotesGen == gen }
        val setLoading = { v: Boolean -> if (isReplies) _sortedRepliesLoading.value = v else _sortedNotesLoading.value = v }
        val pubkey = targetPubkey
        val filter = if (isReplies) Filter(kinds = listOf(1, Nip22.KIND_COMMENT), authors = listOf(pubkey), limit = 100)
        else Filter(kinds = listOf(1), authors = listOf(pubkey), limit = 100)

        var connected = false
        for (attempt in 0..2) {
            if (!genCheck()) { setLoading(false); return }
            if (attempt > 0) { pool.disconnectRelay(url); delay(1500L) }
            pool.sendToRelayOrEphemeral(url, ClientMessage.req(subId, filter), skipBadCheck = true)
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                if (!genCheck()) { setLoading(false); return }
                if (pool.isRelayConnected(url)) { connected = true; break }
                delay(200)
            }
            if (connected) break
        }
        if (!connected) { setLoading(false); return }

        val seenIds = mutableSetOf<String>()
        val collectJob = viewModelScope.launch {
            pool.relayEvents.collect { (event, _, subscriptionId) ->
                if (subscriptionId != subId) return@collect
                if (!genCheck()) return@collect
                if ((event.kind == 1 || (isReplies && event.kind == Nip22.KIND_COMMENT)) && seenIds.add(event.id)) {
                    eventRepoRef?.cacheEvent(event)
                    if (isReplies) {
                        val current = _sortedReplies.value.toMutableList()
                        current.add(event)
                        _sortedReplies.value = current
                    } else {
                        val current = _sortedNotes.value.toMutableList()
                        current.add(event)
                        _sortedNotes.value = current
                    }
                }
            }
        }

        // After 5 seconds with no events, stop showing the spinner so the empty message appears
        val timeoutJob = viewModelScope.launch {
            delay(5_000)
            if (genCheck()) setLoading(false)
        }

        val sm = subManagerRef
        if (sm != null) sm.awaitEoseCount(subId, 1)
        else withTimeoutOrNull(15_000) { pool.eoseSignals.first { it == subId } }
        collectJob.cancel()
        timeoutJob.cancel()
        setLoading(false)
        pool.closeOnAllRelays(subId)
        subscribeEngagementForProfile(pool)
    }

    private fun refreshWotMetrics(pubkey: String, followedByCount: Int) {
        val extRepo = extendedNetworkRepoRef
        val hasGraph = extRepo?.hasCachedNetwork() == true
        _hasWotGraph.value = hasGraph
        _isInNetwork.value = _isFollowing.value || (extRepo?.isInQualifiedNetwork(pubkey) == true)
        val vouches = extRepo?.getVouchCount(pubkey) ?: 0
        _wotVouchCount.value = maxOf(vouches, followedByCount)
    }

    fun toggleFollow(
        contactRepo: ContactRepository,
        relayPool: RelayPool,
        signer: NostrSigner? = null
    ) {
        val s = signer ?: keyRepo.getKeypair()?.let { LocalSigner(it.privkey, it.pubkey) } ?: return
        val targetPk = targetPubkey.trim().lowercase()
        val wantFollow = !contactRepo.isFollowing(targetPk)
        val baselineBefore = contactRepo.getFollowList().size

        viewModelScope.launch {
            followMutationMutex.withLock {
            try {
                val myPubkey = s.pubkeyHex
                val configured = (relayPool.getReadRelayUrls() + relayPool.getWriteRelayUrls()).distinct()
                val urls = if (configured.isNotEmpty()) {
                    (configured + RelayConfig.DEFAULT_INDEXER_RELAYS).distinct().take(12)
                } else {
                    emptyList()
                }
                var eoseCount = 0
                var bestRemote: NostrEvent? = null
                if (urls.isNotEmpty()) {
                    val collected = java.util.Collections.synchronizedList(mutableListOf<NostrEvent>())
                    val nowSec = System.currentTimeMillis() / 1000L
                    try {
                        val queryResult = relayPool.queryRelays(
                            urls = urls,
                            subId = "sync-pfl-${myPubkey.take(8)}-${followSyncNonce.incrementAndGet()}",
                            filters = listOf(Filter(kinds = listOf(3), authors = listOf(myPubkey), limit = 3)),
                            timeoutMs = 2_500L
                        ) { re ->
                            val ev = re.event
                            if (ev.kind == 3 &&
                                ev.pubkey.equals(myPubkey, ignoreCase = true) &&
                                ev.created_at <= nowSec + 300L &&
                                ev.verifySignature()
                            ) {
                                collected.add(ev)
                            }
                        }
                        eoseCount = queryResult?.eoseCount ?: 0
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {}
                    bestRemote = synchronized(collected) {
                        com.wisp.app.repo.FollowSyncGuard.pickNewestFollowEvent(collected, myPubkey)
                    }
                    if (bestRemote != null) contactRepo.updateFromEvent(bestRemote)
                }
                if (urls.isNotEmpty() && eoseCount == 0 && bestRemote == null) {
                    _actionError.tryEmit("Relays did not respond in time to verify your follow list. Please retry.")
                    return@withLock
                }

                val currentList = contactRepo.getFollowList()
                if (contactRepo.isFollowing(targetPk) == wantFollow) {
                    _isFollowing.value = contactRepo.isFollowing(targetPk)
                    return@withLock
                }
                val newList = if (wantFollow) {
                    Nip02.addFollow(currentList, targetPk)
                } else {
                    Nip02.removeFollow(currentList, targetPk)
                }
                val baseline = maxOf(baselineBefore, currentList.size)
                if (com.wisp.app.repo.FollowSyncGuard.isUnsafeShrink(baseline, newList.size)) {
                    _actionError.tryEmit("Blocked unsafe follow-list shrink ($baseline -> ${newList.size}). Refresh and retry.")
                    return@withLock
                }

                val tags = Nip02.buildFollowTags(newList)
                val event = s.signEvent(
                    kind = 3,
                    content = contactRepo.getLastContent(),
                    tags = tags,
                    createdAt = com.wisp.app.repo.FollowSyncGuard.nextCreatedAt(contactRepo.getLastUpdated())
                )
                val msg = ClientMessage.event(event)
                relayPool.sendToWriteRelays(msg)
                if (configured.isNotEmpty()) {
                    for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
                        relayPool.sendToRelayOrEphemeral(url, msg, write = true)
                    }
                }
                contactRepo.updateFromEvent(event)
                _isFollowing.value = contactRepo.isFollowing(targetPk)
                refreshWotMetrics(targetPubkey, _followedBy.value.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _actionError.tryEmit(com.wisp.app.nostr.formatSigningError("Follow update", e))
            }
            }
        }
    }
}
