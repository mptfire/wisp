package com.wisp.app.viewmodel

import android.content.SharedPreferences
import android.util.Log
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip22
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import com.wisp.app.relay.ConsoleLogType
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayHealthTracker
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.ExtendedNetworkRepository
import com.wisp.app.repo.ForYouSource
import com.wisp.app.repo.InterestRepository
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.ListRepository
import com.wisp.app.repo.MetadataFetcher
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.nostr.Nip57
import com.wisp.app.nostr.Nip69
import com.wisp.app.nostr.Nip88
import com.wisp.app.nostr.RelaySet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Manages feed subscription lifecycle, feed type switching, engagement subscriptions,
 * relay feed status monitoring, and load-more pagination.
 * Extracted from FeedViewModel to reduce its size.
 */
class FeedSubscriptionManager(
    private val relayPool: RelayPool,
    private val outboxRouter: OutboxRouter,
    private val subManager: SubscriptionManager,
    private val eventRepo: EventRepository,
    private val contactRepo: ContactRepository,
    private val listRepo: ListRepository,
    private val notifRepo: NotificationRepository,
    private val extendedNetworkRepo: ExtendedNetworkRepository,
    private val interestRepo: InterestRepository,
    private val keyRepo: KeyRepository,
    private val healthTracker: RelayHealthTracker,
    private val relayScoreBoard: RelayScoreBoard,
    private val profileRepo: ProfileRepository,
    private val metadataFetcher: MetadataFetcher,
    private val scope: CoroutineScope,
    private val processingContext: CoroutineContext,
    initialPubkeyHex: String?,
    private val prefs: SharedPreferences
) {
    companion object {
        val FEED_KINDS = listOf(1, 6, 16, 1068, 6969, 30023, 20, 21, 22)
        private const val KEY_LAST_FEED_TYPE = "last_feed_type"
        private const val KEY_LAST_RELAY_URL = "last_relay_url"
        private const val KEY_LAST_RELAY_SET_NAME = "last_relay_set_name"
        private const val KEY_LAST_RELAY_SET_RELAYS = "last_relay_set_relays"
        private const val KEY_LAST_LIST_PUBKEY = "last_list_pubkey"
        private const val KEY_LAST_LIST_DTAG = "last_list_dtag"
        private const val HASHTAG_BATCH_SIZE = 10
        internal const val FOR_YOU_SUPPLEMENT_COOLDOWN_MS = 5 * 60 * 1000L

        internal fun shouldAcceptForYouSupplement(
            ev: NostrEvent,
            isOwnOrFollow: Boolean,
            hasWotCache: Boolean,
            inQualifiedWot: Boolean,
            isBlockedOrMuted: Boolean,
            isWotFiltered: Boolean,
            isSpamFiltered: (Float) -> Boolean,
            incrementNonFollowAuthorCount: () -> Int,
            maxTagsWithoutWot: Int = 3
        ): Boolean {
            if (Nip10.isReply(ev)) return false
            if (isBlockedOrMuted) return false
            if (isWotFiltered) return false

            val inWot = isOwnOrFollow || (hasWotCache && inQualifiedWot)
            if (hasWotCache && !inWot) return false

            val tTagCount = ev.tags.count { it.size >= 2 && it[0] == "t" }
            if (!hasWotCache && !isOwnOrFollow) {
                if (tTagCount > maxTagsWithoutWot) return false
                if (isSpamFiltered(0.45f)) return false
            } else if (!isOwnOrFollow) {
                if (tTagCount > 5) return false
                if (isSpamFiltered(0.65f)) return false
            }

            if (!isOwnOrFollow && incrementNonFollowAuthorCount() > 2) return false
            return true
        }
    }

    /** Active account pubkey. Re-keyed on account switch (see [rekeyPubkey]) so
     *  feed/engagement subscriptions use the new account, not the one captured at startup. */
    private var pubkeyHex: String? = initialPubkeyHex

    /** Call after [reset] and before starting subscriptions for the new account. */
    fun rekeyPubkey(newPubkey: String?) { pubkeyHex = newPubkey }

    private var feedClosedRecoveryJob: Job? = null
    private var feedLivenessJob: Job? = null
    private val feedClosedRetryTimes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    init {
        // Relay feed subs bypass RelayPool's seen-event dedup so events already
        // received by the main feed subscription can still appear in relay feeds.
        relayPool.registerDedupBypass("relay-feed-")
        relayPool.registerDedupBypass("relay-loadmore")
        relayPool.registerDedupBypass("trending-feed-")
        relayPool.registerDedupBypass("trending-users-")
    }

    private val _relayFeedWotOnly = MutableStateFlow(true)
    val relayFeedWotOnly: StateFlow<Boolean> = _relayFeedWotOnly

    private fun effectiveRelayWotOnly(): Boolean {
        val isLocalSingleRelay = _selectedRelaySet.value == null &&
            _selectedRelay.value?.let { RelayConfig.isLocalRelayUrl(it) } == true
        return if (isLocalSingleRelay) false else _relayFeedWotOnly.value
    }

    private fun syncRelayWotFlag() {
        eventRepo.relayFeedWotOnly = effectiveRelayWotOnly()
    }

    fun setRelayFeedWotOnly(enabled: Boolean) {
        _relayFeedWotOnly.value = enabled
        syncRelayWotFlag()
        if (_feedType.value == FeedType.RELAY) {
            if (enabled) {
                eventRepo.refilterSafety()
                if (eventRepo.relayFeed.value.size < 20) {
                    eventRepo.clearRelayFeed()
                    subscribeRelayFeed()
                }
            } else {
                eventRepo.clearRelayFeed()
                subscribeRelayFeed()
            }
        }
    }

    private val _feedType = MutableStateFlow(FeedType.FOR_YOU)
    val feedType: StateFlow<FeedType> = _feedType

    private val _selectedRelay = MutableStateFlow<String?>(null)
    val selectedRelay: StateFlow<String?> = _selectedRelay

    private val _selectedRelaySet = MutableStateFlow<RelaySet?>(null)
    val selectedRelaySet: StateFlow<RelaySet?> = _selectedRelaySet

    init {
        syncRelayWotFlag()
        // Recover silently if a relay drops our active feed subscription with a non-paywall CLOSED frame.
        feedClosedRecoveryJob = scope.launch {
            relayPool.subscriptionClosed.collect { (relayUrl, subId, reason) ->
                if (subId != feedSubId) return@collect
                if (RelayPool.isPaywallOrRestrictedAuthMessage(reason)) return@collect
                if (reason.contains("auth-required", ignoreCase = true)) return@collect
                val now = System.currentTimeMillis()
                val last = feedClosedRetryTimes[relayUrl] ?: 0L
                if (now - last < 30_000L) return@collect
                feedClosedRetryTimes[relayUrl] = now
                delay(1_500L)
                if (subId == feedSubId && relayPool.isRelayConnected(relayUrl)) {
                    relayPool.resyncSubscriptionsMatching(relayUrl) { it == subId }
                }
            }
        }
        // Foreground feed liveness check: if all relays dropped our active feed subscription while
        // the app is active and connected, re-subscribe without resetting scroll or cached notes.
        feedLivenessJob = scope.launch {
            while (true) {
                delay(90_000L)
                if (!relayPool.appIsActive) continue
                val type = _feedType.value
                if (type !in setOf(FeedType.FOR_YOU, FeedType.FOLLOWS, FeedType.EXTENDED_FOLLOWS)) continue
                if (relayPool.connectedCount.value <= 0) continue
                if (!relayPool.hasConnectedSubscription(feedSubId) && _initialLoadDone.value) {
                    Log.w("RLC", "[FeedSub] liveness check: $feedSubId missing on all connected relays — re-subscribing")
                    resubscribeFeed(runSupplementaryFetches = false)
                }
            }
        }
    }

    private val _trendingMetric = MutableStateFlow(TrendingMetric.REACTIONS)
    val trendingMetric: StateFlow<TrendingMetric> = _trendingMetric

    private val _trendingTimeframe = MutableStateFlow(TrendingTimeframe.TODAY)
    val trendingTimeframe: StateFlow<TrendingTimeframe> = _trendingTimeframe

    private val _trendingMode = MutableStateFlow(TrendingMode.NOTES)
    val trendingMode: StateFlow<TrendingMode> = _trendingMode

    private val _trendingUsers = MutableStateFlow<List<ProfileData>>(emptyList())
    val trendingUsers: StateFlow<List<ProfileData>> = _trendingUsers

    private val _trendingUsersLoading = MutableStateFlow(false)
    val trendingUsersLoading: StateFlow<Boolean> = _trendingUsersLoading

    private val _relayFeedStatus = MutableStateFlow<RelayFeedStatus>(RelayFeedStatus.Idle)
    val relayFeedStatus: StateFlow<RelayFeedStatus> = _relayFeedStatus

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    val _initialLoadDone = MutableStateFlow(false)
    val initialLoadDone: StateFlow<Boolean> = _initialLoadDone

    // Mutable for StartupCoordinator to write loading progress
    val _initLoadingState = MutableStateFlow<InitLoadingState>(InitLoadingState.SearchingProfile)
    val initLoadingState: StateFlow<InitLoadingState> = _initLoadingState

    private val _loadingScreenComplete = MutableStateFlow(false)
    val loadingScreenComplete: StateFlow<Boolean> = _loadingScreenComplete

    private var feedGeneration = 0
    var feedSubId = "feed"
        private set
    private var relayFeedGeneration = 0
    var relayFeedSubId = "relay-feed"
        private set
    val activeEngagementSubIds = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var pollVoteCollectorJob: Job? = null
    private var feedEoseJob: Job? = null
    private var relayFeedEoseJob: Job? = null
    private var relayStatusMonitorJob: Job? = null
    private var isLoadingMore = false

    // Batched engagement state (Steps 2-4)
    private var engagementGeneration = 0
    private val engagementState = FeedEngagementState()
    private val engagementEoseJobs = mutableMapOf<String, Job>()
    private var globalEngagementSubscribed = false
    private var viewportGeneration = 0L
    private var visibleEventIds = emptySet<String>()
    private var viewportEngagementJob: Job? = null
    private var loadMoreJob: Job? = null
    private var refreshJob: Job? = null
    private var hasRestoredFeedType = false

    // For You supplementary fetches (trending + hashtags)
    private var forYouSupplementaryJob: Job? = null
    private var forYouGeneration = 0L
    @Volatile private var lastForYouSupplementaryAtMs = 0L
    private val forYouSupplementPerAuthor =
        java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    fun markLoadingComplete() { _loadingScreenComplete.value = true }

    /**
     * Resolve general read safety-net relays for 1st-degree follow feeds:
     * prioritizes user's own read relays (kind 10002) + general public indexers,
     * excluding metadata-only relays (purplepag.es, indexer.coracle.social) that
     * never serve kind:1 notes.
     */
    private fun getFollowSafetyNetRelays(excludedUrls: Set<String>): List<String> =
        selectFollowSafetyNetRelays(
            userReadRelays = relayPool.getReadRelayUrls(),
            userSearchRelays = keyRepo.getSearchRelays(),
            defaultIndexers = RelayConfig.DEFAULT_INDEXER_RELAYS,
            excludedUrls = excludedUrls
        )

    /** Blocked + bad relay URLs combined for outbox routing exclusion. */
    private fun getExcludedRelayUrls(): Set<String> =
        relayPool.getBlockedUrls() + healthTracker.getBadRelays()

    fun applyAuthorFilterForFeedType(type: FeedType) {
        val myPubkey = pubkeyHex
        eventRepo.setAuthorFilter(when (type) {
            FeedType.FOLLOWS -> {
                val follows = contactRepo.getFollowList().map { it.pubkey }.toSet()
                if (myPubkey != null) follows + myPubkey else follows
            }
            FeedType.EXTENDED_FOLLOWS -> {
                val follows = contactRepo.getFollowList().map { it.pubkey }.toSet()
                val qualified = extendedNetworkRepo.cachedNetwork.value?.qualifiedPubkeys ?: emptySet()
                val combined = follows + qualified
                if (myPubkey != null) combined + myPubkey else combined
            }
            FeedType.LIST -> listRepo.selectedList.value?.members
            else -> null  // RELAY and TRENDING show everything
        })
    }

    fun setFeedType(type: FeedType) {
        val prev = _feedType.value
        Log.d("RLC", "[FeedSub] setFeedType $prev → $type feedSize=${eventRepo.feed.value.size}")
        _feedType.value = type
        persistFeedSelection(type)
        invalidateDisplayedFeed()
        if (type != FeedType.FOR_YOU) {
            forYouGeneration++
            forYouSupplementaryJob?.cancel()
        }
        applyAuthorFilterForFeedType(type)

        // Tear down relay/trending feed when leaving those modes
        if (prev == FeedType.RELAY && type != FeedType.RELAY) {
            unsubscribeRelayFeed()
        }
        if (prev == FeedType.TRENDING && type != FeedType.TRENDING) {
            unsubscribeRelayFeed()
        }

        when (type) {
            FeedType.FOR_YOU, FeedType.FOLLOWS, FeedType.EXTENDED_FOLLOWS -> {
                if (prev == FeedType.LIST) {
                    Log.d("RLC", "[FeedSub] switching from $prev to $type — rebuilding feed from cache and resubscribing")
                    eventRepo.resetFeedDisplay()
                    eventRepo.rebuildFeedFromCache()
                    resubscribeFeed()
                } else if (type == FeedType.EXTENDED_FOLLOWS && prev != FeedType.EXTENDED_FOLLOWS) {
                    Log.d("RLC", "[FeedSub] switching from $prev to EXTENDED_FOLLOWS — resubscribing with extended authors")
                    resubscribeFeed()
                } else {
                    // Switching from RELAY or between FOLLOWS/FOR_YOU — 1st-degree feed still running
                    Log.d("RLC", "[FeedSub] setFeedType $prev → $type — filter-only switch, no resubscribe needed, feedSize=${eventRepo.feed.value.size}")
                }
                if (type == FeedType.FOR_YOU && prev != FeedType.FOR_YOU) {
                    startForYouSupplementaryFetches()
                }
            }
            FeedType.RELAY -> {
                syncRelayWotFlag()
                // Skip if already in RELAY mode — setSelectedRelay() already triggered
                // subscribeRelayFeed(). Double-subscribing causes a race where the second
                // call finds the ephemeral relay still connecting and fails.
                if (prev == FeedType.RELAY) {
                    Log.d("RLC", "[FeedSub] setFeedType RELAY → RELAY — skipping, already subscribed")
                    return
                }
                eventRepo.clearRelayFeed()
                subscribeRelayFeed()
            }
            FeedType.LIST -> {
                eventRepo.resetFeedDisplay()
                // Lists use a 7-day window, so rebuild cache with matching range
                val listSince = System.currentTimeMillis() / 1000 - 60 * 60 * 24 * 7
                eventRepo.rebuildFeedFromCache(sinceTimestamp = listSince)
                resubscribeFeed()
            }
            FeedType.TRENDING -> {
                eventRepo.clearRelayFeed()
                if (_trendingMode.value == TrendingMode.USERS) {
                    subscribeTrendingUsers()
                } else {
                    subscribeTrendingFeed()
                }
            }
        }
    }

    fun setSelectedRelay(url: String) {
        _selectedRelaySet.value = null
        _selectedRelay.value = url
        syncRelayWotFlag()
        if (_feedType.value == FeedType.RELAY) {
            prefs.edit()
                .putString(KEY_LAST_RELAY_URL, url)
                .remove(KEY_LAST_RELAY_SET_NAME).remove(KEY_LAST_RELAY_SET_RELAYS)
                .apply()
            eventRepo.clearRelayFeed()
            subscribeRelayFeed()
        }
    }

    fun setSelectedRelaySet(relaySet: RelaySet) {
        _selectedRelaySet.value = relaySet
        _selectedRelay.value = null
        syncRelayWotFlag()
        if (_feedType.value == FeedType.RELAY) {
            prefs.edit()
                .putString(KEY_LAST_RELAY_SET_NAME, relaySet.name)
                .putString(KEY_LAST_RELAY_SET_RELAYS, relaySet.relays.joinToString(","))
                .remove(KEY_LAST_RELAY_URL)
                .apply()
            eventRepo.clearRelayFeed()
            subscribeRelayFeed()
        }
    }

    fun retryRelayFeed() {
        val url = _selectedRelay.value ?: return
        healthTracker.clearBadRelay(url)
        relayPool.clearCooldown(url)
        eventRepo.clearRelayFeed()
        _relayFeedStatus.value = RelayFeedStatus.Connecting
        subscribeRelayFeed()
    }

    /**
     * Subscribe the current feed. With [refresh] false (a reconnect after a short trip
     * away, or a relay-settings change) whatever is on screen stays put: the relay and
     * trending snapshots aren't cleared and refetched, and For You's one-shot extras
     * don't re-run. Live follow subscriptions are still re-opened so new notes keep
     * arriving behind the "new notes" pill.
     */
    fun subscribeFeed(refresh: Boolean = true) {
        val isSnapshotFeed = _feedType.value == FeedType.RELAY || _feedType.value == FeedType.TRENDING
        if (!refresh && isSnapshotFeed && eventRepo.relayFeed.value.isNotEmpty()) {
            Log.d("RLC", "[FeedSub] subscribeFeed(refresh=false) keeping ${_feedType.value} feed as is")
            return
        }
        if (_feedType.value == FeedType.RELAY) {
            syncRelayWotFlag()
            eventRepo.clearRelayFeed()
            subscribeRelayFeed()
        } else if (_feedType.value == FeedType.TRENDING) {
            eventRepo.clearRelayFeed()
            if (_trendingMode.value == TrendingMode.USERS) {
                subscribeTrendingUsers()
            } else {
                subscribeTrendingFeed()
            }
        } else {
            resubscribeFeed(runSupplementaryFetches = refresh)
        }
    }

    /** Explicit refresh (pull-to-refresh, or tapping Home while already at the top). */
    fun refreshFeed() {
        _isRefreshing.value = true
        eventRepo.flushPendingFeed()
        val isFollowFeed = _feedType.value in setOf(FeedType.FOR_YOU, FeedType.FOLLOWS, FeedType.EXTENDED_FOLLOWS)
        if (isFollowFeed) {
            resubscribeFeed(runSupplementaryFetches = true, forceFullCatchup = true)
        } else {
            subscribeFeed(refresh = true)
        }
        val activeSubId = if (isFollowFeed || _feedType.value == FeedType.LIST) feedSubId else relayFeedSubId
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val startedAt = System.currentTimeMillis()
            val targetEose = if (isFollowFeed || _feedType.value == FeedType.LIST) {
                maxOf(1, (relayPool.connectedCount.value * 0.25).toInt())
            } else {
                1
            }
            subManager.awaitEoseCount(activeSubId, targetEose, timeoutMs = 4_000L)
            val elapsed = System.currentTimeMillis() - startedAt
            if (elapsed < 300L) delay(300L - elapsed)
            _isRefreshing.value = false
        }
    }

    fun resubscribeFeed(runSupplementaryFetches: Boolean = true, forceFullCatchup: Boolean = false) {
        Log.d("RLC", "[FeedSub] resubscribeFeed() feedType=${_feedType.value} connectedCount=${relayPool.connectedCount.value}")
        val oldSubId = feedSubId
        feedGeneration++
        feedSubId = "feed-$feedGeneration"
        Log.d("RLC", "[FeedSub] feed generation $feedGeneration: $oldSubId → $feedSubId")
        relayPool.closeOnAllRelays(oldSubId)
        invalidateDisplayedFeed()
        eventRepo.countNewNotes = false
        feedEoseJob?.cancel()

        // For FOLLOWS/EXTENDED feeds, use the persisted latest-event timestamp from the previous
        // session as `since`, capped at 24h ago. This avoids re-downloading thousands of events
        // on every startup — only new posts since the last load are fetched. The 5-minute buffer
        // covers relay clock skew. Relying on the *current* session's newest event would cause a
        // race condition (premature resubscribeFeed() calls from followWatcherJob/connectivity
        // changes get partial events first), so we only write the timestamp after EOSE.
        // All other feed types (RELAY, LIST, TRENDING) ignore this and use their own windows.
        // Scale the default since-window by follow count: sparse feeds need a wider window to
        // surface enough content, while dense feeds should stay narrow to avoid fetching too much.
        val followCount = contactRepo.getFollowList().size
        val defaultWindowSeconds = when {
            followCount <= 10  -> 7 * 24 * 3600L
            followCount <= 30  -> 5 * 24 * 3600L
            followCount <= 75  -> 3 * 24 * 3600L
            followCount <= 150 -> 2 * 24 * 3600L
            followCount <= 300 -> 36 * 3600L
            else               -> 24 * 3600L
        }
        val nowSeconds = System.currentTimeMillis() / 1000
        val defaultSince = nowSeconds - defaultWindowSeconds
        val timestampKey = pubkeyHex?.let { "latest_follows_feed_ts_$it" }
        val catchupFeed = _feedType.value in setOf(FeedType.FOR_YOU, FeedType.FOLLOWS, FeedType.EXTENDED_FOLLOWS)
        val savedFeedTs = if (catchupFeed && timestampKey != null) {
            prefs.getLong(timestampKey, 0L).coerceIn(0L, nowSeconds)
        } else 0L
        val hasCachedEvents = eventRepo.getNewestFeedEventTimestamp() != null
        val catchupOverlapSeconds = if (forceFullCatchup) 24 * 3600L else 12 * 3600L
        val sinceTimestamp = computeFeedSinceTimestamp(
            nowSeconds = nowSeconds,
            defaultWindowSeconds = defaultWindowSeconds,
            savedFeedTs = savedFeedTs,
            hasCachedEvents = hasCachedEvents,
            overlapSeconds = catchupOverlapSeconds
        )
        Log.d("RLC", "[FeedSub] resubscribeFeed: since=$sinceTimestamp (savedFeedTs=$savedFeedTs, overlap=${catchupOverlapSeconds}s, followCount=$followCount)")
        val excludedUrls = getExcludedRelayUrls()
        val safetyNetRelays = getFollowSafetyNetRelays(excludedUrls)
        val targetedRelays: Set<String> = when (_feedType.value) {
            FeedType.FOR_YOU, FeedType.FOLLOWS, FeedType.EXTENDED_FOLLOWS -> {
                val cache = extendedNetworkRepo.cachedNetwork.value
                val firstDegree = contactRepo.getFollowList().map { it.pubkey }
                val authorsToQuery = selectFeedSubscriptionAuthors(
                    feedType = _feedType.value,
                    myPubkey = pubkeyHex,
                    firstDegree = firstDegree,
                    extendedQualified = cache?.qualifiedPubkeys ?: emptySet()
                )
                if (authorsToQuery.isEmpty()) {
                    Log.d("RLC", "[FeedSub] resubscribeFeed: no authors, returning")
                    return
                }
                Log.d("RLC", "[FeedSub] resubscribeFeed: ${authorsToQuery.size} authors (${firstDegree.size} follows), ${safetyNetRelays.size} safetyNetRelays, ${excludedUrls.size} excluded")
                val notesFilter = Filter(kinds = FEED_KINDS, since = sinceTimestamp)
                outboxRouter.subscribeByAuthors(
                    feedSubId, authorsToQuery, notesFilter,
                    indexerRelays = safetyNetRelays, blockedUrls = excludedUrls
                )
            }
            FeedType.RELAY, FeedType.TRENDING -> {
                // RELAY/TRENDING feeds use their own subscribe methods — should not reach here
                Log.w("RLC", "[FeedSub] resubscribeFeed() called for ${_feedType.value} type, skipping")
                return
            }
            FeedType.LIST -> {
                relayStatusMonitorJob?.cancel()
                _relayFeedStatus.value = RelayFeedStatus.Idle
                val list = listRepo.selectedList.value ?: return
                val authors = list.members.toList()
                if (authors.isEmpty()) return

                // Lists are small (5-50 authors) so use a 7-day window instead of 24h.
                // Infrequent posters in curated lists would otherwise produce a nearly empty feed.
                val listSince = System.currentTimeMillis() / 1000 - 60 * 60 * 24 * 7

                // Pre-fetch relay lists + profiles for list members before subscribing.
                // Without this, authors not in the follow list have no cached kind 10002,
                // so subscribeByAuthors routes them to fallback (pinned relays only).
                val prefetchSubId = outboxRouter.requestRelayListsAndProfiles(authors, profileRepo, subId = "list-prefetch")
                if (prefetchSubId != null) {
                    // Track in feedEoseJob so repeated resubscribeFeed() calls cancel this.
                    feedEoseJob = scope.launch {
                        // Wait for multiple EOSEs — a single EOSE from a fast empty relay
                        // would make us proceed before relays with actual data respond.
                        val connected = relayPool.connectedCount.value
                        val prefetchTarget = maxOf(2, (connected * 0.2).toInt())
                        Log.d("RLC", "[FeedSub] list prefetch: awaiting $prefetchTarget EOSEs (connected=$connected)")
                        subManager.awaitEoseCount(prefetchSubId, prefetchTarget, timeoutMs = 5000)
                        subManager.closeSubscription(prefetchSubId)
                        Log.d("RLC", "[FeedSub] list relay-list prefetch done, now subscribing feed")
                        val notesFilter = Filter(kinds = FEED_KINDS, since = listSince)
                        val targeted = outboxRouter.subscribeByAuthors(
                            feedSubId, authors, notesFilter,
                            indexerRelays = safetyNetRelays, blockedUrls = excludedUrls
                        )
                        val feedEoseTarget = maxOf(3, (connected * 0.3).toInt()).coerceIn(1, targeted.size.coerceAtLeast(1))
                        Log.d("RLC", "[FeedSub] LIST awaiting $feedEoseTarget/$connected EOSEs")
                        subManager.awaitEoseCount(feedSubId, feedEoseTarget)
                        Log.d("RLC", "[FeedSub] LIST EOSE received, feed loaded")
                        _initialLoadDone.value = true
                        _initLoadingState.value = InitLoadingState.Done
                        eventRepo.enableNewNoteCounting()
                        subscribeEngagementForFeed()
                        subscribeNotifEngagement()
                        withContext(processingContext) {
                            metadataFetcher.sweepMissingProfiles()
                        }
                    }
                    return
                }

                val notesFilter = Filter(kinds = FEED_KINDS, since = listSince)
                outboxRouter.subscribeByAuthors(
                    feedSubId, authors, notesFilter,
                    indexerRelays = safetyNetRelays, blockedUrls = excludedUrls
                )
            }
        }

        // Use connected relay count (not total targeted) for the EOSE threshold.
        // Many pool relays are dead (DNS failures, SSL errors, etc.) and will never
        // send EOSE. Basing the threshold on total targeted relays (e.g. 38/59) makes
        // it unreachable, causing the 15s timeout to fire every time with a sparse feed.
        // Wait for 3 EOSEs or 30% of connected relays, whichever is higher — this is
        // achievable when a few major public relays are connected.
        val connected = relayPool.connectedCount.value
        Log.d("RLC", "[FeedSub] resubscribeFeed() sent to ${targetedRelays.size} relays (connected=$connected), awaiting EOSE...")
        feedEoseJob = scope.launch {
            val eoseTarget = maxOf(3, (connected * 0.3).toInt()).coerceIn(1, targetedRelays.size.coerceAtLeast(1))
            Log.d("RLC", "[FeedSub] awaiting $eoseTarget/$connected EOSEs for feedSubId=$feedSubId")
            subManager.awaitEoseCount(feedSubId, eoseTarget)
            Log.d("RLC", "[FeedSub] EOSE received, feed loaded")
            if (catchupFeed && timestampKey != null) eventRepo.getNewestFeedEventTimestamp()?.let { ts ->
                val now = System.currentTimeMillis() / 1000
                val safeTsVal = minOf(ts, now)
                prefs.edit().putLong(timestampKey, safeTsVal).apply()
                Log.d("RLC", "[FeedSub] saved latest_follows_feed_ts=$safeTsVal (raw=$ts, now=$now)")
            }
            _initialLoadDone.value = true
            _initLoadingState.value = InitLoadingState.Done
            onRelayFeedEose()

            // Give slower relays a brief 5s backfill grace window so their initial catch-up notes
            // merge cleanly into the timeline instead of getting trapped behind "New notes".
            val currentSubId = feedSubId
            scope.launch {
                delay(5_000L)
                if (feedSubId == currentSubId) {
                    eventRepo.enableNewNoteCounting()
                }
            }
            subscribeEngagementForFeed()
            subscribeNotifEngagement()

            withContext(processingContext) {
                metadataFetcher.sweepMissingProfiles()
            }

            restoreSavedFeedType()

            if (runSupplementaryFetches && _feedType.value == FeedType.FOR_YOU) {
                startForYouSupplementaryFetches()
            }
        }
    }

    fun loadMore() {
        if (isLoadingMore) return
        if (_feedType.value == FeedType.TRENDING) return  // trending relay sends full ranked set
        isLoadingMore = true

        val excludedUrls = getExcludedRelayUrls()
        val safetyNetRelays = getFollowSafetyNetRelays(excludedUrls)
        when (_feedType.value) {
            FeedType.FOR_YOU, FeedType.FOLLOWS, FeedType.EXTENDED_FOLLOWS -> {
                val oldest = eventRepo.getOldestTimestamp() ?: run { isLoadingMore = false; return }
                val cache = extendedNetworkRepo.cachedNetwork.value
                val firstDegree = contactRepo.getFollowList().map { it.pubkey }
                val authorsToQuery = selectFeedSubscriptionAuthors(
                    feedType = _feedType.value,
                    myPubkey = pubkeyHex,
                    firstDegree = firstDegree,
                    extendedQualified = cache?.qualifiedPubkeys ?: emptySet()
                )
                if (authorsToQuery.isEmpty()) { isLoadingMore = false; return }
                val templateFilter = Filter(kinds = FEED_KINDS, until = oldest - 1, limit = 50)
                outboxRouter.subscribeByAuthors(
                    "loadmore", authorsToQuery, templateFilter,
                    indexerRelays = safetyNetRelays, blockedUrls = excludedUrls
                )
            }
            FeedType.RELAY -> {
                val oldest = eventRepo.getOldestRelayFeedTimestamp() ?: run { isLoadingMore = false; return }
                val wotActive = (eventRepo.relayFeedWotOnly || eventRepo.safetyPrefs?.wotFilterEnabled?.value == true) &&
                    extendedNetworkRepo.hasCachedNetwork()
                val loadLimit = if (wotActive) 100 else 50
                val relaySet = _selectedRelaySet.value
                if (relaySet != null) {
                    val filter = Filter(kinds = FEED_KINDS, until = oldest - 1, limit = loadLimit)
                    val msg = ClientMessage.req("relay-loadmore", filter)
                    for (setUrl in relaySet.relays) {
                        relayPool.sendToRelayOrEphemeral(setUrl, msg, skipBadCheck = true)
                    }
                } else {
                    val url = _selectedRelay.value
                    if (url != null) {
                        val filter = Filter(kinds = FEED_KINDS, until = oldest - 1, limit = loadLimit)
                        relayPool.sendToRelayOrEphemeral(url, ClientMessage.req("relay-loadmore", filter), skipBadCheck = true)
                    } else { isLoadingMore = false; return }
                }
            }
            FeedType.LIST -> {
                val oldest = eventRepo.getOldestTimestamp() ?: run { isLoadingMore = false; return }
                val list = listRepo.selectedList.value ?: run { isLoadingMore = false; return }
                val authors = list.members.toList()
                if (authors.isEmpty()) { isLoadingMore = false; return }

                // Ensure relay lists are cached before load-more routing
                val prefetchSubId = outboxRouter.requestMissingRelayLists(authors, subId = "list-prefetch-more")
                if (prefetchSubId != null) {
                    loadMoreJob = scope.launch {
                        val connected = relayPool.connectedCount.value
                        val prefetchTarget = maxOf(2, (connected * 0.2).toInt())
                        subManager.awaitEoseCount(prefetchSubId, prefetchTarget, timeoutMs = 5000)
                        subManager.closeSubscription(prefetchSubId)
                        val templateFilter = Filter(kinds = FEED_KINDS, until = oldest - 1)
                        outboxRouter.subscribeByAuthors(
                            "loadmore", authors, templateFilter,
                            indexerRelays = safetyNetRelays, blockedUrls = excludedUrls
                        )
                        val feedBefore = eventRepo.feed.value.toList()
                        subManager.awaitEoseWithTimeout("loadmore")
                        subManager.closeSubscription("loadmore")
                        if (eventRepo.feed.value.size > feedBefore.size) {
                            val existingIds = feedBefore.map { it.id }.toSet()
                            val newEvents = eventRepo.feed.value.filter { it.id !in existingIds }
                            if (newEvents.isNotEmpty()) {
                                subscribeEngagementForEvents(newEvents)
                            }
                        }
                        isLoadingMore = false
                    }
                    return
                }

                val templateFilter = Filter(kinds = FEED_KINDS, until = oldest - 1)
                outboxRouter.subscribeByAuthors(
                    "loadmore", authors, templateFilter,
                    indexerRelays = safetyNetRelays, blockedUrls = excludedUrls
                )
            }
            FeedType.TRENDING -> return  // guarded above, but required for exhaustiveness
        }

        val loadMoreSubId = if (_feedType.value == FeedType.RELAY) "relay-loadmore" else "loadmore"
        loadMoreJob = scope.launch {
            val feedBefore = if (_feedType.value == FeedType.RELAY) {
                eventRepo.relayFeed.value.toList()
            } else {
                eventRepo.feed.value.toList()
            }
            val sizeBefore = feedBefore.size
            subManager.awaitEoseWithTimeout(loadMoreSubId)
            subManager.closeSubscription(loadMoreSubId)

            val feedAfter = if (_feedType.value == FeedType.RELAY) {
                eventRepo.relayFeed.value
            } else {
                eventRepo.feed.value
            }
            if (feedAfter.size > sizeBefore) {
                // Only engage the new events — don't reset existing engagement
                val existingIds = feedBefore.map { it.id }.toSet()
                val newEvents = feedAfter.filter { it.id !in existingIds }
                if (newEvents.isNotEmpty()) {
                    subscribeEngagementForEvents(newEvents)
                }
            }

            isLoadingMore = false
        }
    }

    fun pauseEngagement() {
        for (subId in activeEngagementSubIds) relayPool.closeOnAllRelays(subId)
        activeEngagementSubIds.clear()
        engagementState.clear()
        engagementEoseJobs.values.forEach { it.cancel() }
        engagementEoseJobs.clear()
        globalEngagementSubscribed = false
        pollVoteCollectorJob?.cancel()
        pollVoteCollectorJob = null
        viewportEngagementJob?.cancel()
    }

    fun resumeEngagement() {
        if (activeEngagementSubIds.isEmpty()) {
            // After reconnect, re-engage only the initial viewport — the viewport
            // tracker will handle the rest as the user scrolls.
            subscribeEngagementForFeed()
        }
    }

    // -- Trending feed --

    fun setTrendingMetric(metric: TrendingMetric) {
        if (_trendingMode.value == TrendingMode.USERS) {
            _trendingMode.value = TrendingMode.NOTES
        }
        _trendingMetric.value = metric
        if (_feedType.value == FeedType.TRENDING) {
            eventRepo.clearRelayFeed()
            subscribeTrendingFeed()
        }
    }

    fun setTrendingTimeframe(timeframe: TrendingTimeframe) {
        _trendingTimeframe.value = timeframe
        if (_feedType.value == FeedType.TRENDING && _trendingMode.value == TrendingMode.NOTES) {
            eventRepo.clearRelayFeed()
            subscribeTrendingFeed()
        }
    }

    fun setTrendingMode(mode: TrendingMode) {
        if (_trendingMode.value == mode) return
        _trendingMode.value = mode
        if (_feedType.value == FeedType.TRENDING) {
            if (mode == TrendingMode.USERS) {
                unsubscribeRelayFeed()
                subscribeTrendingUsers()
            } else {
                _trendingUsers.value = emptyList()
                _trendingUsersLoading.value = false
                eventRepo.clearRelayFeed()
                subscribeTrendingFeed()
            }
        }
    }

    private fun subscribeTrendingFeed() {
        invalidateDisplayedFeed()
        val oldSubId = relayFeedSubId
        relayFeedGeneration++
        relayFeedSubId = "trending-feed-$relayFeedGeneration"
        relayPool.closeOnAllRelays(oldSubId)
        relayFeedEoseJob?.cancel()
        relayStatusMonitorJob?.cancel()

        val metric = _trendingMetric.value
        val now = System.currentTimeMillis() / 1000
        val since = when (_trendingTimeframe.value) {
            TrendingTimeframe.TODAY -> now - 86_400L
            TrendingTimeframe.WEEK -> now - 7L * 86_400L
            TrendingTimeframe.MONTH -> now - 30L * 86_400L
            TrendingTimeframe.YEAR -> now - 365L * 86_400L
            TrendingTimeframe.ALL -> null
        }
        val url = buildTrendingRelayUrl(metric, _trendingTimeframe.value)
        _relayFeedStatus.value = RelayFeedStatus.Connecting

        val filter = Filter(kinds = FEED_KINDS, since = since, limit = 100)
        val currentGen = relayFeedGeneration
        val subId = relayFeedSubId

        relayFeedEoseJob = scope.launch {
            // The relay may already be pre-connecting (via onPreReconnect) or may
            // need to be created fresh. sendToRelayOrEphemeral handles both cases
            // and queues the REQ as a pending message if the WebSocket isn't open yet.
            // If the relay fails to connect (stale DNS after sleep, etc.), retry with
            // a fresh ephemeral connection.
            var connected = false
            for (attempt in 0..2) {
                if (relayFeedGeneration != currentGen) return@launch
                if (attempt > 0) {
                    relayPool.disconnectRelay(url)
                    delay(1500L)
                }
                val msg = ClientMessage.req(subId, filter)
                relayPool.sendToRelayOrEphemeral(url, msg, skipBadCheck = true)

                // Wait for relay to connect — pending messages drain on WebSocket open
                val deadline = System.currentTimeMillis() + 5_000
                while (System.currentTimeMillis() < deadline) {
                    if (relayFeedGeneration != currentGen) return@launch
                    if (relayPool.isRelayConnected(url)) {
                        connected = true
                        break
                    }
                    delay(200)
                }
                if (connected) break
            }
            if (!connected) {
                _relayFeedStatus.value = RelayFeedStatus.ConnectionFailed("Failed to connect to trending relay")
                return@launch
            }

            subManager.awaitEoseCount(subId, 1)
            onRelayFeedEose()
            subscribeEngagementForFeed()
            delay(1_200L)
            if (relayFeedGeneration == currentGen) {
                eventRepo.rerankTrendingFeed(metric)
            }
            withContext(processingContext) {
                metadataFetcher.sweepMissingProfiles()
            }
        }
    }

    private fun subscribeTrendingUsers() {
        invalidateDisplayedFeed()
        val oldSubId = relayFeedSubId
        relayFeedGeneration++
        relayFeedSubId = "trending-users-$relayFeedGeneration"
        relayPool.closeOnAllRelays(oldSubId)
        relayFeedEoseJob?.cancel()
        relayStatusMonitorJob?.cancel()

        val url = TRENDING_USERS_RELAY_URL
        _trendingUsersLoading.value = true
        _trendingUsers.value = emptyList()
        _relayFeedStatus.value = RelayFeedStatus.Connecting

        val now = System.currentTimeMillis() / 1000
        val noteFilter = Filter(kinds = listOf(1, 30023, 20, 21, 22), since = now - 7L * 86_400L, limit = 120)
        val currentGen = relayFeedGeneration
        val subId = relayFeedSubId

        relayFeedEoseJob = scope.launch {
            _relayFeedStatus.value = RelayFeedStatus.Subscribing
            val noteCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
            val seenNoteIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            val noteTimeout = if (HttpClientFactory.isTorActive()) 10_000L else 5_000L

            val res = relayPool.queryRelays(
                urls = listOf(url),
                subId = subId,
                filters = listOf(noteFilter),
                timeoutMs = noteTimeout
            ) { re ->
                if (relayFeedGeneration != currentGen) return@queryRelays
                val ev = re.event
                if (!seenNoteIds.add(ev.id)) return@queryRelays
                if (Nip10.isReply(ev)) return@queryRelays
                if (pubkeyHex != null && ev.pubkey == pubkeyHex) return@queryRelays
                if (eventRepo.muteRepo?.isBlocked(ev.pubkey) == true) return@queryRelays
                if (eventRepo.muteRepo?.isEventMuted(ev) == true) return@queryRelays
                if (eventRepo.isWotFiltered(ev.pubkey, ev.kind)) return@queryRelays
                if (ev.tags.count { it.size >= 2 && it[0] == "t" } > 5) return@queryRelays
                val outOfWot = extendedNetworkRepo.hasCachedNetwork() &&
                    !contactRepo.isFollowing(ev.pubkey) &&
                    !extendedNetworkRepo.isInQualifiedNetwork(ev.pubkey)
                if (eventRepo.isFeedAuthorSpamFiltered(ev, threshold = if (outOfWot) 0.5f else 0.7f)) {
                    return@queryRelays
                }
                noteCounts.merge(ev.pubkey, 1, Int::plus)
            }

            if (relayFeedGeneration != currentGen) return@launch
            if (noteCounts.isEmpty()) {
                _relayFeedStatus.value = if (res.failedCount > 0 && res.eoseCount == 0) {
                    RelayFeedStatus.ConnectionFailed("Failed to connect to trending relay")
                } else {
                    RelayFeedStatus.NoEvents
                }
                _trendingUsersLoading.value = false
                return@launch
            }

            val topPubkeys = noteCounts.entries
                .sortedByDescending { (pk, count) ->
                    val wotBoost = when {
                        contactRepo.isFollowing(pk) -> 20
                        extendedNetworkRepo.hasCachedNetwork() && extendedNetworkRepo.isInQualifiedNetwork(pk) ->
                            10 + extendedNetworkRepo.getFollowedBy(pk).size.coerceAtMost(20)
                        else -> 0
                    }
                    count * 10 + wotBoost
                }
                .take(40)
                .map { it.key }

            val seeded = topPubkeys.mapNotNull { pk -> profileRepo.get(pk) }
            if (seeded.isNotEmpty()) {
                _trendingUsers.value = seeded
                _relayFeedStatus.value = RelayFeedStatus.Streaming
            }

            val missing = topPubkeys.filter { profileRepo.get(it) == null }
            if (missing.isNotEmpty()) {
                val profUrls = (relayPool.getReadRelayUrls().take(3) + RelayConfig.DEFAULT_INDEXER_RELAYS.take(3)).distinct()
                val profTimeout = if (HttpClientFactory.isTorActive()) 8_000L else 4_000L
                relayPool.queryRelays(
                    urls = profUrls,
                    subId = "$subId-prof",
                    filters = listOf(Filter(kinds = listOf(0), authors = missing, limit = missing.size)),
                    timeoutMs = profTimeout
                ) { re ->
                    if (relayFeedGeneration != currentGen) return@queryRelays
                    if (re.event.kind == 0) profileRepo.updateFromEvent(re.event)
                }
            }

            if (relayFeedGeneration != currentGen) return@launch
            val resolved = topPubkeys.mapNotNull { pk -> profileRepo.get(pk) }
            _trendingUsers.value = resolved
            _relayFeedStatus.value = if (resolved.isEmpty()) RelayFeedStatus.NoEvents else RelayFeedStatus.Streaming
            _trendingUsersLoading.value = false
        }
    }

    // -- Isolated relay feed subscription --

    private fun subscribeRelayFeed() {
        invalidateDisplayedFeed()
        val oldSubId = relayFeedSubId
        relayFeedGeneration++
        relayFeedSubId = "relay-feed-$relayFeedGeneration"
        relayPool.closeOnAllRelays(oldSubId)
        relayFeedEoseJob?.cancel()

        // Always request the latest batch per relay — no since timestamp.
        // Using a since timestamp caused empty feeds on switch because RelayPool's
        // seen-event dedup interacts with the shared timestamp state.
        val wotActive = (eventRepo.relayFeedWotOnly || eventRepo.safetyPrefs?.wotFilterEnabled?.value == true) &&
            extendedNetworkRepo.hasCachedNetwork()
        val fetchLimit = if (wotActive) 250 else 100
        val relaySet = _selectedRelaySet.value
        if (relaySet != null) {
            relayStatusMonitorJob?.cancel()
            _relayFeedStatus.value = RelayFeedStatus.Subscribing
            val filter = Filter(kinds = FEED_KINDS, limit = fetchLimit)
            val msg = ClientMessage.req(relayFeedSubId, filter)
            val sentUrls = mutableSetOf<String>()
            for (setUrl in relaySet.relays) {
                val sent = relayPool.sendToRelayOrEphemeral(setUrl, msg, skipBadCheck = true)
                if (sent) sentUrls.add(setUrl)
            }
            if (sentUrls.isEmpty()) {
                _relayFeedStatus.value = RelayFeedStatus.ConnectionFailed("Failed to connect to any relay in set")
                return
            }
            relayFeedEoseJob = scope.launch {
                val eoseTarget = maxOf(1, (sentUrls.size * 0.3).toInt()).coerceIn(1, sentUrls.size)
                subManager.awaitEoseCount(relayFeedSubId, eoseTarget)
                onRelayFeedEose()
                subscribeEngagementForFeed()
                withContext(processingContext) {
                    metadataFetcher.sweepMissingProfiles()
                }
            }
        } else {
            val url = _selectedRelay.value ?: return
            startRelayStatusMonitor(url)
            val status = _relayFeedStatus.value
            if (status is RelayFeedStatus.Cooldown || status is RelayFeedStatus.BadRelay) {
                return
            }
            val filter = Filter(kinds = FEED_KINDS, limit = fetchLimit)
            val msg = ClientMessage.req(relayFeedSubId, filter)
            val sent = relayPool.sendToRelayOrEphemeral(url, msg, skipBadCheck = true)
            if (!sent) {
                _relayFeedStatus.value = RelayFeedStatus.ConnectionFailed("Failed to connect to relay")
                return
            }
            relayFeedEoseJob = scope.launch {
                subManager.awaitEoseCount(relayFeedSubId, 1)
                onRelayFeedEose()
                subscribeEngagementForFeed()
                withContext(processingContext) {
                    metadataFetcher.sweepMissingProfiles()
                }
            }
        }
    }

    private fun unsubscribeRelayFeed() {
        invalidateDisplayedFeed()
        relayFeedEoseJob?.cancel()
        relayStatusMonitorJob?.cancel()
        relayPool.closeOnAllRelays(relayFeedSubId)
        eventRepo.clearRelayFeed()
        _relayFeedStatus.value = RelayFeedStatus.Idle
    }

    // -- Relay status monitoring --

    private fun startRelayStatusMonitor(url: String) {
        relayStatusMonitorJob?.cancel()

        val cooldownRemaining = relayPool.getRelayCooldownRemaining(url)
        if (cooldownRemaining > 0) {
            _relayFeedStatus.value = RelayFeedStatus.Cooldown(cooldownRemaining)
            relayStatusMonitorJob = scope.launch {
                var remaining = cooldownRemaining
                while (remaining > 0) {
                    _relayFeedStatus.value = RelayFeedStatus.Cooldown(remaining)
                    delay(1000)
                    remaining = relayPool.getRelayCooldownRemaining(url)
                }
                _relayFeedStatus.value = RelayFeedStatus.Idle
                eventRepo.clearRelayFeed()
                subscribeRelayFeed()
            }
            return
        }

        if (healthTracker.isBad(url)) {
            _relayFeedStatus.value = RelayFeedStatus.BadRelay("Marked unreliable by health tracker")
            return
        }

        _relayFeedStatus.value = if (relayPool.isRelayConnected(url)) {
            RelayFeedStatus.Subscribing
        } else {
            RelayFeedStatus.Connecting
        }

        relayStatusMonitorJob = scope.launch {
            launch {
                // Track the current console log size so we only react to NEW entries,
                // not stale CONN_FAILURE entries from previous connection attempts.
                var baselineSize = relayPool.consoleLog.value.size
                relayPool.consoleLog.collectLatest { entries ->
                    if (entries.size <= baselineSize) {
                        baselineSize = entries.size
                        return@collectLatest
                    }
                    // Only check entries added since the monitor started
                    val newEntries = entries.subList(baselineSize, entries.size)
                    val latest = newEntries.lastOrNull { it.relayUrl == url } ?: return@collectLatest
                    val currentStatus = _relayFeedStatus.value
                    if (currentStatus is RelayFeedStatus.Connecting ||
                        currentStatus is RelayFeedStatus.Subscribing) {
                        when (latest.type) {
                            ConsoleLogType.CONN_FAILURE -> {
                                _relayFeedStatus.value = RelayFeedStatus.ConnectionFailed(
                                    latest.message ?: "Connection failed"
                                )
                            }
                            ConsoleLogType.NOTICE -> {
                                val msg = latest.message?.lowercase() ?: ""
                                if ("rate" in msg || "throttle" in msg || "slow down" in msg || "too many" in msg) {
                                    _relayFeedStatus.value = RelayFeedStatus.RateLimited
                                }
                            }
                            else -> {}
                        }
                    }
                }
            }

            launch {
                relayPool.connectedCount.collectLatest {
                    val connected = relayPool.isRelayConnected(url)
                    val currentStatus = _relayFeedStatus.value
                    if (connected && currentStatus is RelayFeedStatus.Connecting) {
                        _relayFeedStatus.value = RelayFeedStatus.Subscribing
                    } else if (!connected && (currentStatus is RelayFeedStatus.Streaming ||
                                currentStatus is RelayFeedStatus.Subscribing)) {
                        _relayFeedStatus.value = RelayFeedStatus.Disconnected
                    }
                }
            }

            // Two-phase timeout: connection (10s) then data (15s)
            launch {
                // Phase 1 — Connection timeout
                delay(10_000)
                if (_relayFeedStatus.value is RelayFeedStatus.Connecting) {
                    val isPersistent = relayPool.getRelayUrls().contains(url)
                    Log.d("RLC", "[FeedSub] relay feed CONNECTION TIMEOUT for $url (persistent=$isPersistent) — closing sub")
                    _relayFeedStatus.value = RelayFeedStatus.ConnectionFailed("Connection timed out")
                    relayPool.closeOnAllRelays(relayFeedSubId)
                    if (!isPersistent) relayPool.disconnectRelay(url)
                    return@launch
                }
                // Phase 2 — Data timeout (15s after connection phase)
                delay(15_000)
                if (_relayFeedStatus.value is RelayFeedStatus.Subscribing) {
                    val isPersistent = relayPool.getRelayUrls().contains(url)
                    Log.d("RLC", "[FeedSub] relay feed DATA TIMEOUT for $url (persistent=$isPersistent) — closing sub")
                    _relayFeedStatus.value = RelayFeedStatus.TimedOut
                    relayPool.closeOnAllRelays(relayFeedSubId)
                    if (!isPersistent) relayPool.disconnectRelay(url)
                }
            }
        }
    }

    private fun onRelayFeedEose() {
        if (_feedType.value != FeedType.RELAY && _feedType.value != FeedType.TRENDING) return
        val status = _relayFeedStatus.value
        if (status is RelayFeedStatus.Connecting || status is RelayFeedStatus.Subscribing) {
            _relayFeedStatus.value = if (eventRepo.relayFeed.value.isEmpty()) {
                RelayFeedStatus.NoEvents
            } else {
                RelayFeedStatus.Streaming
            }
        }
    }

    /** Mark status as Streaming when events start arriving. Called by EventRouter. */
    fun onRelayFeedEventReceived() {
        if (_feedType.value != FeedType.RELAY && _feedType.value != FeedType.TRENDING) return
        val status = _relayFeedStatus.value
        if (status is RelayFeedStatus.Subscribing || status is RelayFeedStatus.Connecting) {
            _relayFeedStatus.value = RelayFeedStatus.Streaming
        }
    }

    // -- Engagement subscriptions --

    fun subscribeEngagementForFeed() {
        pauseEngagement()

        val feedEvents = if (_feedType.value == FeedType.RELAY || _feedType.value == FeedType.TRENDING) eventRepo.relayFeed.value else eventRepo.feed.value
        if (feedEvents.isEmpty()) return

        // Subscribe global subs (poll votes, DM zaps) for all feed events
        subscribeGlobalEngagement(feedEvents)

        // Resume at the known viewport; use a small initial batch before layout reports keys.
        val range = viewportRange(feedEvents.map { it.id }, visibleEventIds, 5, 10)
        val initialBatch = if (range != null) feedEvents.slice(range) else feedEvents.take(15)
        subscribeEngagementForEvents(initialBatch)
    }

    /**
     * Subscribe engagement for events without a current subscription, even if fetched before.
     * Each batch gets a unique sub ID to avoid cancelling in-progress fetches.
     */
    private fun subscribeEngagementForEvents(events: List<NostrEvent>) {
        val newEvents = events.distinctBy { it.id }.filterNot { engagementState.isSubscribed(it.id) }
        if (newEvents.isEmpty()) return

        engagementGeneration++
        val batchSubId = "engage-${engagementGeneration}"
        Log.d("RLC", "[FeedSub] subscribeEngagementForEvents batch=$batchSubId count=${newEvents.size}")

        val eventsByAuthor = mutableMapOf<String, MutableList<String>>()
        for (event in newEvents) {
            eventsByAuthor.getOrPut(event.pubkey) { mutableListOf() }.add(event.id)
        }
        val safetyNet = relayScoreBoard.getScoredRelays().take(5).map { it.url }
        val relayCount = outboxRouter.subscribeEngagementByAuthors(batchSubId, eventsByAuthor, activeEngagementSubIds, safetyNet)
        engagementState.register(batchSubId, newEvents.map { it.id }.toSet())

        if (relayCount > 0) {
            engagementEoseJobs[batchSubId] = scope.launch {
                val eoseTarget = maxOf(3, (relayCount * 0.3).toInt()).coerceIn(1, relayCount)
                Log.d("RLC", "[FeedSub] awaiting $eoseTarget/$relayCount EOSEs for $batchSubId")
                subManager.awaitEoseCount(batchSubId, eoseTarget, timeoutMs = 8_000)
                engagementEoseJobs.remove(batchSubId)
                Log.d("RLC", "[FeedSub] engagement EOSE received for $batchSubId")
            }
        }
    }

    /**
     * Subscribe global engagement subs that need broad relay coverage:
     * private zap receipts on DM relays and poll vote responses.
     */
    private fun subscribeGlobalEngagement(feedEvents: List<NostrEvent>) {
        globalEngagementSubscribed = true
        // Subscribe for private zap receipts on DM relays
        if (relayPool.hasDmRelays() && pubkeyHex != null) {
            val myEventIds = feedEvents.filter { it.pubkey == pubkeyHex }.map { it.id }
            if (myEventIds.isNotEmpty()) {
                val dmSubId = "engage-zap-dm"
                activeEngagementSubIds.add(dmSubId)
                val zapFilter = Filter(kinds = listOf(9735), eTags = myEventIds)
                relayPool.sendToDmRelays(ClientMessage.req(dmSubId, zapFilter))
            }
        }

        // Subscribe for poll vote responses: cast a wide net since voters
        // publish to their own write relays which could be anywhere.
        val nip88Polls = feedEvents.filter { it.kind == Nip88.KIND_POLL }
        val zapPolls = feedEvents.filter { it.kind == Nip69.KIND_ZAP_POLL }
        val pollEvents = nip88Polls + zapPolls
        Log.d("POLL", "[FeedSub] subscribeEngagement: ${feedEvents.size} feed events, ${nip88Polls.size} NIP-88 polls, ${zapPolls.size} zap polls")
        pollVoteCollectorJob?.cancel()
        if (pollEvents.isNotEmpty()) {
            val safetyNet = relayScoreBoard.getScoredRelays().take(5).map { it.url }
            val sentUrls = relayPool.getReadRelayUrls().toSet() + relayPool.getWriteRelayUrls().toSet()

            // NIP-88 polls: subscribe for kind 1018 responses
            if (nip88Polls.isNotEmpty()) {
                val pollEventIds = nip88Polls.map { it.id }
                Log.d("POLL", "[FeedSub] subscribing poll votes for ${pollEventIds.map { it.take(12) }}")
                val pollSubId = "engage-poll-votes"
                activeEngagementSubIds.add(pollSubId)
                val pollFilters = pollEventIds.chunked(OutboxRouter.MAX_ETAGS_PER_FILTER).map { chunk ->
                    Filter(kinds = listOf(Nip88.KIND_POLL_RESPONSE), eTags = chunk)
                }
                val msg = if (pollFilters.size == 1) ClientMessage.req(pollSubId, pollFilters[0])
                else ClientMessage.req(pollSubId, pollFilters)
                val sentAll = relayPool.sendToAllRelays(msg)
                Log.d("POLL", "[FeedSub] sent poll vote REQ to $sentAll persistent relays")
                for (poll in nip88Polls) {
                    for (url in Nip88.cappedPollRelays(poll)) {
                        if (url !in sentUrls) relayPool.sendToRelayOrEphemeral(url, msg)
                    }
                }
                for (url in safetyNet) {
                    if (url !in sentUrls) relayPool.sendToRelayOrEphemeral(url, msg)
                }
            }

            // Zap polls (kind 6969): subscribe for kind 9735 zap receipts
            if (zapPolls.isNotEmpty()) {
                val zapPollIds = zapPolls.map { it.id }
                Log.d("POLL", "[FeedSub] subscribing zap poll receipts for ${zapPollIds.map { it.take(12) }}")
                val zapPollSubId = "engage-zappoll-rcpts"
                activeEngagementSubIds.add(zapPollSubId)
                val zapPollFilters = zapPollIds.chunked(OutboxRouter.MAX_ETAGS_PER_FILTER).map { chunk ->
                    Filter(kinds = listOf(9735), eTags = chunk)
                }
                val zapPollMsg = if (zapPollFilters.size == 1) ClientMessage.req(zapPollSubId, zapPollFilters[0])
                else ClientMessage.req(zapPollSubId, zapPollFilters)
                relayPool.sendToAllRelays(zapPollMsg)
                for (poll in zapPolls) {
                    for (url in Nip69.cappedZapPollRelays(poll)) {
                        if (url !in sentUrls) relayPool.sendToRelayOrEphemeral(url, zapPollMsg)
                    }
                }
            }

            // Dedicated fast collector for poll votes — the main EventRouter
            // SharedFlow can drop events during startup burst due to buffer pressure.
            // This collector does minimal work (just addEvent) so it keeps up.
            pollVoteCollectorJob = scope.launch(Dispatchers.Default) {
                relayPool.relayEvents.collect { (event, _, subscriptionId) ->
                    if (!subscriptionId.startsWith("engage")) return@collect
                    // NIP-88 poll responses or zap poll receipts
                    if (event.kind == Nip88.KIND_POLL_RESPONSE || event.kind == 9735) {
                        eventRepo.addEvent(event)
                    }
                }
            }
        }
    }

    /** Transitional adapter for the existing FeedViewModel caller. Screen owners should pass
     * rendered event IDs instead: lazy-list positions include headers and filtered-out rows. */
    @Deprecated("Pass visible event IDs from rendered row keys instead of lazy-list positions")
    fun onViewportChanged(firstVisible: Int, lastVisible: Int) {
        val feed = currentFeedEvents()
        if (feed.isEmpty() || firstVisible > lastVisible || lastVisible < 0 || firstVisible >= feed.size) {
            onViewportChanged(emptyList())
            return
        }
        onViewportChanged(feed.subList(firstVisible.coerceAtLeast(0), lastVisible.coerceAtMost(feed.lastIndex) + 1).map { it.id })
    }

    /** FeedScreen -> FeedViewModel must forward visible event IDs (not header keys/indices).
     * Re-emit after displayed-feed/filter changes even when the lazy-list positions are unchanged. */
    fun onViewportChanged(visibleEventIds: List<String>) {
        this.visibleEventIds = visibleEventIds.toSet()
        viewportEngagementJob?.cancel()
        val generation = viewportGeneration
        val keys = this.visibleEventIds
        viewportEngagementJob = scope.launch {
            delay(300)
            if (generation != viewportGeneration) return@launch
            val feedEvents = currentFeedEvents()
            val feedIds = feedEvents.map { it.id }
            val range = viewportRange(feedIds, keys, 5, 10)
            val retainedRange = viewportRange(feedIds, keys, 50, 50)
            val nearbyIds = retainedRange?.let { feedIds.slice(it).toSet() }.orEmpty()
            cleanupDistantEngagementSubs(nearbyIds)
            if (range != null) {
                if (!globalEngagementSubscribed) {
                    subscribeGlobalEngagement(feedEvents)
                    subscribeNotifEngagement()
                }
                subscribeEngagementForEvents(feedEvents.slice(range))
            }
        }
    }

    private fun currentFeedEvents(): List<NostrEvent> =
        if (_feedType.value == FeedType.RELAY || _feedType.value == FeedType.TRENDING) {
            eventRepo.relayFeed.value
        } else eventRepo.feed.value

    /** Global poll/DM/notification subscriptions are intentionally not viewport-owned. */
    private fun cleanupDistantEngagementSubs(nearbyIds: Set<String>) {
        for (subId in engagementState.distantSubscriptions(nearbyIds)) {
            relayPool.closeOnAllRelays(subId)
            activeEngagementSubIds.remove(subId)
            engagementEoseJobs.remove(subId)?.cancel()
            engagementState.remove(subId)
        }
    }

    private fun invalidateDisplayedFeed() {
        viewportGeneration++
        visibleEventIds = emptySet()
        pauseEngagement()
        loadMoreJob?.cancel()
        loadMoreJob = null
        isLoadingMore = false
        for (subId in listOf("loadmore", "relay-loadmore", "list-prefetch-more")) {
            subManager.closeSubscription(subId)
        }
    }

    fun subscribeNotifEngagement() {
        val eventIds = notifRepo.getAllPostCardEventIds()
        if (eventIds.isEmpty()) return

        // Own events are already cached from the self-notes subscription in
        // subscribeDmsAndNotifications(), so go straight to engagement.
        subscribeNotifEngagementInner(eventIds)
    }

    private fun subscribeNotifEngagementInner(eventIds: List<String>) {
        // Engagement on our own posts comes from OUR inbox relays only — no
        // per-author routing fallback, no scored-relay safety net.
        val myPubkey = pubkeyHex ?: eventRepo.currentUserPubkey ?: return
        val since = notifRepo.getLatestNotifTimestamp()?.let { it - 5 * 60 }

        activeEngagementSubIds.add("engage-notif")
        val engagementFilters = eventIds.distinct().chunked(OutboxRouter.MAX_ETAGS_PER_FILTER).map { chunk ->
            Filter(kinds = listOf(1, Nip22.KIND_COMMENT, 5, 6, 7, 1018, 9735), eTags = chunk, limit = 500, since = since)
        }
        outboxRouter.subscribeToUserInboxStrict("engage-notif", myPubkey, engagementFilters)

        // Also fetch private zap receipts from DM relays (public kind-9735 zaps are
        // already covered by "engage-notif" above, avoiding a duplicate inbox sub).
        if (relayPool.hasDmRelays()) {
            val dmZapSubId = "engage-notif-zap-dm"
            activeEngagementSubIds.add(dmZapSubId)
            val zapFilters = eventIds.distinct().chunked(OutboxRouter.MAX_ETAGS_PER_FILTER).map { chunk ->
                Filter(kinds = listOf(9735), eTags = chunk, since = since)
            }
            val dmZapMsg = if (zapFilters.size == 1) ClientMessage.req(dmZapSubId, zapFilters[0])
            else ClientMessage.req(dmZapSubId, zapFilters)
            relayPool.sendToDmRelays(dmZapMsg)
        }
    }

    /** Reset state for account switch. */
    fun reset() {
        feedEoseJob?.cancel()
        feedEoseJob = null
        refreshJob?.cancel()
        refreshJob = null
        forYouGeneration++
        forYouSupplementaryJob?.cancel()
        forYouSupplementaryJob = null
        lastForYouSupplementaryAtMs = 0L
        forYouSupplementPerAuthor.clear()
        feedGeneration++
        relayFeedGeneration++
        unsubscribeRelayFeed()
        relayFeedEoseJob = null
        relayStatusMonitorJob = null
        viewportEngagementJob?.cancel()
        viewportEngagementJob = null
        viewportGeneration++
        pauseEngagement()
        relayPool.closeOnAllRelays(feedSubId)
        subManager.closeSubscription("list-prefetch")
        engagementState.clear()
        _feedType.value = FeedType.FOR_YOU
        eventRepo.setAuthorFilter(null)
        eventRepo.countNewNotes = false
        listRepo.selectList(null)
        _isRefreshing.value = false
        _loadingScreenComplete.value = false
        _initialLoadDone.value = false
        _initLoadingState.value = InitLoadingState.SearchingProfile
        _selectedRelay.value = null
        _selectedRelaySet.value = null
        _relayFeedWotOnly.value = true
        syncRelayWotFlag()
        _trendingMetric.value = TrendingMetric.REACTIONS
        _trendingTimeframe.value = TrendingTimeframe.TODAY
        _trendingMode.value = TrendingMode.NOTES
        _trendingUsers.value = emptyList()
        _trendingUsersLoading.value = false
        isLoadingMore = false
        hasRestoredFeedType = false
        val editor = prefs.edit()
            .remove(KEY_LAST_FEED_TYPE).remove(KEY_LAST_RELAY_URL)
            .remove(KEY_LAST_RELAY_SET_NAME).remove(KEY_LAST_RELAY_SET_RELAYS)
            .remove(KEY_LAST_LIST_PUBKEY).remove(KEY_LAST_LIST_DTAG)
        pubkeyHex?.let { editor.remove("latest_follows_feed_ts_$it") }
        editor.apply()
    }

    private fun persistFeedSelection(type: FeedType) {
        val editor = prefs.edit().putString(KEY_LAST_FEED_TYPE, type.name)
        when (type) {
            FeedType.RELAY -> {
                val set = _selectedRelaySet.value
                if (set != null) {
                    editor.putString(KEY_LAST_RELAY_SET_NAME, set.name)
                    editor.putString(KEY_LAST_RELAY_SET_RELAYS, set.relays.joinToString(","))
                    editor.remove(KEY_LAST_RELAY_URL)
                } else {
                    val url = _selectedRelay.value
                    if (url != null) editor.putString(KEY_LAST_RELAY_URL, url)
                    editor.remove(KEY_LAST_RELAY_SET_NAME).remove(KEY_LAST_RELAY_SET_RELAYS)
                }
            }
            FeedType.LIST -> {
                val list = listRepo.selectedList.value
                if (list != null) {
                    editor.putString(KEY_LAST_LIST_PUBKEY, list.pubkey)
                    editor.putString(KEY_LAST_LIST_DTAG, list.dTag)
                }
            }
            else -> {}
        }
        editor.apply()
    }

    private fun restoreSavedFeedType() {
        if (hasRestoredFeedType) return
        hasRestoredFeedType = true

        val savedName = prefs.getString(KEY_LAST_FEED_TYPE, null) ?: return
        val savedType = try { FeedType.valueOf(savedName) } catch (_: Exception) { return }
        if (savedType == _feedType.value) return

        Log.d("RLC", "[FeedSub] restoring saved feed type: $savedType")
        when (savedType) {
            FeedType.FOLLOWS, FeedType.TRENDING, FeedType.EXTENDED_FOLLOWS -> setFeedType(savedType)
            FeedType.RELAY -> {
                val relaySetName = prefs.getString(KEY_LAST_RELAY_SET_NAME, null)
                val relaySetRelays = prefs.getString(KEY_LAST_RELAY_SET_RELAYS, null)
                if (relaySetName != null && relaySetRelays != null) {
                    val urls = relaySetRelays.split(",").filter { it.isNotBlank() }.toSet()
                    if (urls.isNotEmpty()) {
                        val set = RelaySet(pubkeyHex ?: "", dTag = "", name = relaySetName, relays = urls, createdAt = 0)
                        _selectedRelaySet.value = set
                        setFeedType(FeedType.RELAY)
                        return
                    }
                }
                val url = prefs.getString(KEY_LAST_RELAY_URL, null)
                if (url != null) {
                    _selectedRelay.value = url
                    setFeedType(FeedType.RELAY)
                }
            }
            FeedType.LIST -> {
                val pubkey = prefs.getString(KEY_LAST_LIST_PUBKEY, null) ?: return
                val dTag = prefs.getString(KEY_LAST_LIST_DTAG, null) ?: return
                val list = listRepo.getList(pubkey, dTag)
                if (list != null) {
                    listRepo.selectList(list)
                    setFeedType(FeedType.LIST)
                }
            }
            else -> {}
        }
    }

    internal fun shouldAcceptForYouSupplement(
        ev: NostrEvent,
        maxTagsWithoutWot: Int = 3
    ): Boolean {
        val mute = eventRepo.muteRepo
        val root = Nip10.getRootId(ev) ?: Nip10.getReplyTarget(ev) ?: ev.id
        val isBlockedOrMuted = mute?.isBlocked(ev.pubkey) == true ||
            mute?.isEventMuted(ev) == true ||
            mute?.isThreadMuted(root) == true
        val isOwnOrFollow = ev.pubkey == pubkeyHex || contactRepo.isFollowing(ev.pubkey)
        val hasWot = extendedNetworkRepo.hasCachedNetwork()
        val inQualified = hasWot && extendedNetworkRepo.isInQualifiedNetwork(ev.pubkey)

        return shouldAcceptForYouSupplement(
            ev = ev,
            isOwnOrFollow = isOwnOrFollow,
            hasWotCache = hasWot,
            inQualifiedWot = inQualified,
            isBlockedOrMuted = isBlockedOrMuted,
            isWotFiltered = eventRepo.isWotFiltered(ev.pubkey, ev.kind),
            isSpamFiltered = { threshold -> eventRepo.isFeedAuthorSpamFiltered(ev, threshold = threshold) },
            incrementNonFollowAuthorCount = {
                forYouSupplementPerAuthor
                    .computeIfAbsent(ev.pubkey) { java.util.concurrent.atomic.AtomicInteger(0) }
                    .incrementAndGet()
            },
            maxTagsWithoutWot = maxTagsWithoutWot
        )
    }

    /**
     * Fires the two supplementary event sources that make FOR_YOU feel more diverse than the
     * plain follow/extended feed: (1) top-reactions and top-replies trending notes (fast), and
     * (2) notes for all followed hashtags via the search relay (slow, batched). All events
     * funnel through eventRepo.addEvent() so dedup + binary insert by created_at are free.
     */
    private fun startForYouSupplementaryFetches() {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastForYouSupplementaryAtMs < FOR_YOU_SUPPLEMENT_COOLDOWN_MS) {
            Log.d("RLC", "[FeedSub] FOR_YOU supplementary: within cooldown, skipping")
            return
        }
        lastForYouSupplementaryAtMs = nowMs

        val enabledSources = eventRepo.safetyPrefs?.forYouSources?.value ?: ForYouSource.entries.toSet()
        forYouSupplementaryJob?.cancel()
        val gen = ++forYouGeneration
        forYouSupplementaryJob = scope.launch {
            if (ForYouSource.TRENDING in enabledSources) {
                launch { fetchTrendingForForYou(TrendingMetric.REACTIONS, gen) }
                if (buildTrendingRelayUrl(TrendingMetric.REPLIES, TrendingTimeframe.TODAY) !=
                    buildTrendingRelayUrl(TrendingMetric.REACTIONS, TrendingTimeframe.TODAY)
                ) {
                    launch { fetchTrendingForForYou(TrendingMetric.REPLIES, gen) }
                }
            }

            if (ForYouSource.WOT_ZAPPED in enabledSources) {
                launch { fetchWotZappedForForYou(gen) }
            }

            if (ForYouSource.HASHTAGS in enabledSources) {
                val hashtags = interestRepo.getAllHashtags().toList()
                if (hashtags.isEmpty()) {
                    Log.d("RLC", "[FeedSub] FOR_YOU supplementary: no followed hashtags, skipping hashtag fetch")
                } else {
                    val since = System.currentTimeMillis() / 1000 - 24 * 3600
                    val sharedHashtagAccepted = java.util.concurrent.atomic.AtomicInteger(0)
                    Log.d("RLC", "[FeedSub] FOR_YOU hashtag fetch: ${hashtags.size} tags in ${(hashtags.size + HASHTAG_BATCH_SIZE - 1) / HASHTAG_BATCH_SIZE} batches")
                    hashtags.chunked(HASHTAG_BATCH_SIZE).forEachIndexed { idx, chunk ->
                        launch {
                            fetchHashtagChunkForForYou(
                                chunk = chunk,
                                since = since,
                                gen = gen,
                                idx = idx,
                                sharedAccepted = sharedHashtagAccepted
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun fetchTrendingForForYou(metric: TrendingMetric, gen: Long) {
        val url = buildTrendingRelayUrl(metric, TrendingTimeframe.TODAY)
        val subId = "foryou-trending-${metric.slug}-$gen"
        val filter = Filter(kinds = FEED_KINDS, limit = 35)
        val acceptedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val collector = scope.launch {
            relayPool.relayEvents.collect { re ->
                if (re.subscriptionId != subId || gen != forYouGeneration) return@collect
                if (acceptedCount.get() >= 15) return@collect
                val ev = re.event
                if (!shouldAcceptForYouSupplement(ev)) return@collect
                if (acceptedCount.incrementAndGet() > 15) return@collect
                eventRepo.tagForYouSource(ev.id, ForYouSource.TRENDING)
                eventRepo.addEvent(ev)
                eventRepo.requestProfileIfMissing(ev.pubkey)
            }
        }
        try {
            relayPool.sendToRelayOrEphemeral(url, ClientMessage.req(subId, filter), skipBadCheck = true)
            subManager.awaitEoseWithTimeout(subId, timeoutMs = 10_000)
            delay(1_500)
        } finally {
            collector.cancel()
            subManager.closeSubscription(subId)
        }
    }

    private suspend fun fetchWotZappedForForYou(gen: Long) {
        val readRelays = relayPool.getReadRelayUrls().take(4)
        if (readRelays.isEmpty()) return
        val follows = contactRepo.getFollowList().mapTo(HashSet()) { it.pubkey }
        val wotQualified = extendedNetworkRepo.cachedNetwork.value?.qualifiedPubkeys.orEmpty()
        if (follows.isEmpty() && wotQualified.isEmpty()) return

        val since = System.currentTimeMillis() / 1000 - 24 * 3600
        val zapReceipts = mutableListOf<NostrEvent>()
        relayPool.queryRelays(
            urls = readRelays,
            subId = "foryou-zaps-$gen",
            filters = listOf(Filter(kinds = listOf(9735), since = since, limit = 60)),
            timeoutMs = 3_000L
        ) { re ->
            val ev = re.event
            if (ev.kind == 9735 && gen == forYouGeneration) {
                zapReceipts.add(ev)
            }
        }

        val targetIds = linkedSetOf<String>()
        for (receipt in zapReceipts) {
            if (targetIds.size >= 15) break
            val targetId = Nip57.getZappedEventId(receipt) ?: continue
            val desc = receipt.tags.firstOrNull { it.size >= 2 && it[0] == "description" }?.get(1)
            val zapperPk = desc?.let { raw ->
                try { NostrEvent.fromJson(raw).pubkey } catch (_: Exception) { null }
            }
            val trustedZapper = zapperPk != null && (zapperPk in follows || zapperPk in wotQualified)
            if (!trustedZapper) continue
            val existing = eventRepo.getEvent(targetId)
            if (existing != null) {
                if (existing.kind in FEED_KINDS && shouldAcceptForYouSupplement(existing)) {
                    eventRepo.tagForYouSource(existing.id, ForYouSource.WOT_ZAPPED)
                    eventRepo.addEvent(existing)
                }
            } else {
                targetIds.add(targetId)
            }
        }
        if (targetIds.isEmpty() || gen != forYouGeneration) return

        val accepted = java.util.concurrent.atomic.AtomicInteger(0)
        relayPool.queryRelays(
            urls = readRelays,
            subId = "foryou-zapped-notes-$gen",
            filters = listOf(Filter(kinds = FEED_KINDS, ids = targetIds.toList(), limit = 15)),
            timeoutMs = 4_500L
        ) { re ->
            if (gen != forYouGeneration || accepted.get() >= 15) return@queryRelays
            val ev = re.event
            if (!shouldAcceptForYouSupplement(ev)) return@queryRelays
            if (accepted.incrementAndGet() > 15) return@queryRelays
            eventRepo.tagForYouSource(ev.id, ForYouSource.WOT_ZAPPED)
            eventRepo.addEvent(ev)
            eventRepo.requestProfileIfMissing(ev.pubkey)
        }
    }

    private suspend fun fetchHashtagChunkForForYou(
        chunk: List<String>,
        since: Long,
        gen: Long,
        idx: Int,
        sharedAccepted: java.util.concurrent.atomic.AtomicInteger
    ) {
        val subId = "foryou-hashtags-$gen-$idx"
        val filter = Filter(kinds = listOf(1), tTags = chunk, since = since, limit = 20)
        val collector = scope.launch {
            relayPool.relayEvents.collect { re ->
                if (re.subscriptionId != subId || gen != forYouGeneration || re.event.kind != 1) return@collect
                if (sharedAccepted.get() >= 15) return@collect
                val ev = re.event
                if (!shouldAcceptForYouSupplement(ev)) return@collect
                if (sharedAccepted.incrementAndGet() > 15) return@collect
                eventRepo.tagForYouSource(ev.id, ForYouSource.HASHTAGS)
                eventRepo.addEvent(ev)
                eventRepo.requestProfileIfMissing(ev.pubkey)
            }
        }
        val targetRelays = (
            relayPool.getReadRelayUrls().take(4) +
                listOf(RelayConfig.CANONICAL_FIREWISP_RELAY) +
                RelayConfig.DEFAULT_SEARCH_RELAYS.take(2)
            ).distinct()
        try {
            val reqMsg = ClientMessage.req(subId, filter)
            for (url in targetRelays) {
                relayPool.sendToRelayOrEphemeral(url, reqMsg)
            }
            subManager.awaitEoseWithTimeout(subId, timeoutMs = 15_000)
            delay(2_000)
        } finally {
            collector.cancel()
            subManager.closeSubscription(subId)
        }
    }
}

internal fun computeFeedSinceTimestamp(
    nowSeconds: Long,
    defaultWindowSeconds: Long,
    savedFeedTs: Long,
    hasCachedEvents: Boolean,
    overlapSeconds: Long = 300L
): Long {
    val defaultSince = nowSeconds - defaultWindowSeconds
    if (!hasCachedEvents || savedFeedTs <= 0L) return defaultSince
    return maxOf(savedFeedTs - overlapSeconds.coerceAtLeast(0L), defaultSince)
}

internal const val MAX_EXTENDED_FEED_AUTHORS = 1_000

/**
 * Selects the exact author set to subscribe for a feed mode.
 * Keeps 1st-degree follows (FOLLOWS / FOR_YOU) free of thousands of 2nd-degree WoT
 * pubkeys so relay filter limits never truncate or drop followed authors' notes.
 */
internal fun selectFeedSubscriptionAuthors(
    feedType: FeedType,
    myPubkey: String?,
    firstDegree: List<String>,
    extendedQualified: Set<String>
): List<String> {
    val primary = (listOfNotNull(myPubkey) + firstDegree).distinct()
    return when (feedType) {
        FeedType.EXTENDED_FOLLOWS -> {
            val primarySet = primary.toHashSet()
            val extra = extendedQualified.asSequence()
                .filter { it !in primarySet }
                .take(MAX_EXTENDED_FEED_AUTHORS)
                .toList()
            primary + extra
        }
        else -> primary
    }
}

private val METADATA_ONLY_RELAY_HOSTS = setOf(
    "purplepag.es",
    "indexer.coracle.social"
)

/**
 * Builds the general-purpose read safety-net relay list for follow feeds:
 * prioritizes user's own read relays (kind 10002), then fallback indexers/search relays,
 * stripping metadata-only relays (which do not serve kind:1 notes) and blocked/bad URLs.
 */
internal fun selectFollowSafetyNetRelays(
    userReadRelays: List<String>,
    userSearchRelays: List<String>,
    defaultIndexers: List<String>,
    excludedUrls: Set<String>,
    maxRelays: Int = 6
): List<String> {
    fun isMetadataOnly(url: String): Boolean {
        val host = url.substringAfter("://").substringBefore("/").substringBefore(":").lowercase()
        return host in METADATA_ONLY_RELAY_HOSTS
    }
    return (userReadRelays + defaultIndexers + userSearchRelays)
        .asSequence()
        .map { it.trim().trimEnd('/') }
        .filter { it.isNotEmpty() && it !in excludedUrls && !isMetadataOnly(it) }
        .distinct()
        .take(maxRelays)
        .toList()
}
