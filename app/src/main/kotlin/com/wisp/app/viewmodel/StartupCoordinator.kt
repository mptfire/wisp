package com.wisp.app.viewmodel

import android.util.Log
import com.wisp.app.nostr.Blossom
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip22
import com.wisp.app.nostr.Nip30
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.Nip53
import com.wisp.app.db.EventPersistence
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayHealthTracker
import com.wisp.app.relay.RelayLifecycleManager
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.RelayScoreBoard
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.relay.TorManager
import com.wisp.app.repo.TorPreferences
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.wisp.app.repo.BlossomRepository
import com.wisp.app.repo.BookmarkRepository
import com.wisp.app.repo.BookmarkSetRepository
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.CustomEmojiRepository
import com.wisp.app.repo.DeletedEventsRepository
import com.wisp.app.repo.DiscoveryState
import com.wisp.app.repo.DmRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.ExtendedNetworkRepository
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.ListRepository
import com.wisp.app.repo.MetadataFetcher
import com.wisp.app.repo.MuteRepository
import com.wisp.app.repo.Nip05Repository
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.NwcRepository
import com.wisp.app.repo.WalletModeRepository
import com.wisp.app.repo.PinRepository
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.repo.DiagnosticLogger
import com.wisp.app.repo.RelayHintStore
import com.wisp.app.repo.RelayInfoRepository
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.repo.InterestRepository
import com.wisp.app.repo.LiveStreamRepository
import com.wisp.app.repo.RelaySetRepository
import com.wisp.app.repo.ZapPreferences
import com.wisp.app.nostr.NostrSigner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.CoroutineContext

/**
 * Orchestrates startup sequencing (cold/warm paths), self-data fetching,
 * relay pool building, account switching, app lifecycle, and feed caching.
 * Extracted from FeedViewModel to reduce its size.
 */
class StartupCoordinator(
    private val relayPool: RelayPool,
    private val outboxRouter: OutboxRouter,
    private val subManager: SubscriptionManager,
    private val eventRepo: EventRepository,
    private val eventPersistence: EventPersistence?,
    private val contactRepo: ContactRepository,
    private val muteRepo: MuteRepository,
    private val notifRepo: NotificationRepository,
    private val listRepo: ListRepository,
    private val bookmarkRepo: BookmarkRepository,
    private val bookmarkSetRepo: BookmarkSetRepository,
    private val relaySetRepo: RelaySetRepository,
    private val pinRepo: PinRepository,
    private val blossomRepo: BlossomRepository,
    private val deletedEventsRepo: DeletedEventsRepository,
    private val interestRepo: InterestRepository,
    private val customEmojiRepo: CustomEmojiRepository,
    private val relayListRepo: RelayListRepository,
    private val relayScoreBoard: RelayScoreBoard,
    private val relayHintStore: RelayHintStore,
    private val healthTracker: RelayHealthTracker,
    private val keyRepo: KeyRepository,
    private val extendedNetworkRepo: ExtendedNetworkRepository,
    private val metadataFetcher: MetadataFetcher,
    private val profileRepo: ProfileRepository,
    private val relayInfoRepo: RelayInfoRepository,
    private val nip05Repo: Nip05Repository,
    private val nwcRepo: NwcRepository,
    private val walletModeRepo: WalletModeRepository,
    private val dmRepo: DmRepository,
    private val liveStreamRepo: LiveStreamRepository?,
    private val zapPrefs: ZapPreferences,
    private val lifecycleManager: RelayLifecycleManager,
    private val eventRouter: EventRouter,
    private val feedSub: FeedSubscriptionManager,
    private val scope: CoroutineScope,
    private val processingContext: CoroutineContext,
    private val getUserPubkey: () -> String?,
    private val registerAuthSigner: () -> Unit,
    private val fetchEmojiSets: () -> Unit,
    private val getSigner: () -> NostrSigner?,
    private val awaitPreload: suspend () -> Unit = {}
) {
    private var initJob: Job? = null
    private var eventProcessingJob: Job? = null
    private var metadataSweepJob: Job? = null
    private var ephemeralCleanupJob: Job? = null
    private var relayListRefreshJob: Job? = null
    private var followWatcherJob: Job? = null
    private var authCompletedJob: Job? = null
    private var dmClosedRecoveryJob: Job? = null
    private var notifRefreshJob: Job? = null
    private var startupJob: Job? = null
    private var healthSnapshotJob: Job? = null
    private var notifSeedJob: Job? = null
    private var feedSeedStage2Job: Job? = null
    private var localRelayJob: Job? = null

    var relaysInitialized = false
        private set

    fun resetForAccountSwitch(clearPersisted: Boolean = false) {
        // Cancel all background jobs
        initJob?.cancel()
        eventProcessingJob?.cancel()
        metadataSweepJob?.cancel()
        ephemeralCleanupJob?.cancel()
        relayListRefreshJob?.cancel()
        followWatcherJob?.cancel()
        authCompletedJob?.cancel()
        dmClosedRecoveryJob?.cancel()
        notifRefreshJob?.cancel()
        startupJob?.cancel()
        healthSnapshotJob?.cancel()
        notifSeedJob?.cancel()
        feedSeedStage2Job?.cancel()
        localRelayJob?.cancel()
        feedSub.reset()

        // Stop lifecycle manager and disconnect relays
        lifecycleManager.stop()
        relayPool.disconnectAll()
        nwcRepo.disconnect()

        // Clear all repos
        metadataFetcher.clear()
        eventRepo.clearAll()
        customEmojiRepo.clear()
        dmRepo.clear(clearPersisted)
        notifRepo.clear(clearPersisted)
        contactRepo.clear(clearPersisted)
        muteRepo.clear(clearPersisted)
        bookmarkRepo.clear()
        bookmarkSetRepo.clear()
        relaySetRepo.clear()
        pinRepo.clear()
        listRepo.clear()
        blossomRepo.clear()
        interestRepo.clear()
        extendedNetworkRepo.clear()
        relayScoreBoard.clear(clearPersisted)
        relayHintStore.flush()
        healthTracker.onBadRelaysChanged = null
        healthTracker.clear(clearPersisted)
        nip05Repo.clear()
        relayPool.clearSeenEvents()
        eventRouter.clearSelfDataTimestamps()

        // Reset state
        relaysInitialized = false
    }

    fun reloadForNewAccount() {
        val newPubkey = getUserPubkey()
        feedSub.rekeyPubkey(newPubkey)

        // Clear stale data from previous account and re-key to new pubkey
        notifRepo.reload(newPubkey)
        if (newPubkey != null) dmRepo.reload(newPubkey) else dmRepo.clear(clearPersisted = false)

        // Reload per-account prefs for new pubkey
        eventRepo.currentUserPubkey = newPubkey
        eventPersistence?.currentUserPubkey = newPubkey
        keyRepo.reloadPrefs(newPubkey)
        contactRepo.reload(newPubkey)
        muteRepo.reload(newPubkey)
        bookmarkRepo.reload(newPubkey)
        bookmarkSetRepo.reload(newPubkey)
        relaySetRepo.reload(newPubkey)
        pinRepo.reload(newPubkey)
        listRepo.reload(newPubkey)
        blossomRepo.reload(newPubkey)
        deletedEventsRepo.reload(newPubkey)
        interestRepo.reload(newPubkey)
        nwcRepo.reload(newPubkey)
        walletModeRepo.reload(newPubkey)
        relayScoreBoard.reload(newPubkey)
        healthTracker.reload(newPubkey)
        extendedNetworkRepo.reload(newPubkey)
        customEmojiRepo.reload(newPubkey)
        zapPrefs.reload(newPubkey)
    }

    private val torSwitchMutex = Mutex()

    fun initRelays() {
        Log.d("StartupCoord", "initRelays() called, relaysInitialized=$relaysInitialized")
        if (relaysInitialized) { Log.d("StartupCoord", "initRelays: already initialized, returning"); return }
        relaysInitialized = true

        initJob?.cancel()
        initJob = scope.launch {
            awaitPreload()
            // Paint cached ObjectBox feed immediately before awaiting Tor bootstrap so warm starts
            // render notes in <100ms instead of blocking behind Tor circuit creation.
            val cachedFollowPubkeys = contactRepo.getFollowList().map { it.pubkey }
            if (cachedFollowPubkeys.isNotEmpty() && eventRepo.feed.value.isEmpty()) {
                seedFeedFromObjectBox(cachedFollowPubkeys)
            }
            if (TorPreferences.isEnabled()) {
                // Process restarted with Tor on: relays must not attempt connections until
                // the daemon is bootstrapped — the fail-closed proxy would refuse every
                // attempt and burn through the per-relay backoff budget.
                TorManager.awaitOnIfEnabled()
            }
            if (!relaysInitialized) return@launch
            initRelaysInternal()
        }
    }

    /**
     * Toggles Tor and re-routes every connection, both directions, serialized so
     * rapid toggling can't interleave. Safe pre-login: the pool is empty, so the
     * suspend/resume steps are no-ops and only the proxy state + daemon change.
     */
    fun setTorEnabled(enabled: Boolean) {
        // Persist disable intent immediately and cancel any in-flight network recovery
        // so turning Tor off never stalls behind a slow guard reconnect.
        if (!enabled) TorPreferences.setEnabled(false)
        TorManager.cancelRecovery()
        scope.launch {
            torSwitchMutex.withLock {
                val reconnectNwc = nwcRepo.hasConnection()
                if (enabled) {
                    TorPreferences.setEnabled(true)
                    // Fail-closed from this instant: future clients hit a dead SOCKS
                    // port until bootstrap completes; existing clients are cancelled
                    // and their keep-alive pools evicted.
                    HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Pending)
                    if (reconnectNwc) nwcRepo.disconnect()
                    relayPool.suspendForTorSwitch()
                    val port = TorManager.start()
                    if (port != null) {
                        HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Ready(port))
                        relayPool.resumeAfterTorSwitch()
                        if (reconnectNwc) nwcRepo.connect()
                    }
                    // port == null -> stay fail-closed; TorManager.state shows Error
                    // and the user can retry or toggle off.
                } else {
                    TorPreferences.setEnabled(false)
                    HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Off)
                    if (reconnectNwc) nwcRepo.disconnect()
                    relayPool.suspendForTorSwitch()
                    relayPool.resumeAfterTorSwitch()
                    if (reconnectNwc) nwcRepo.connect()
                    TorManager.stop()
                }
            }
        }
    }

    /**
     * Rebuilds Tor circuits and rotates all proxied HTTP/WebSocket clients on an
     * underlying Android network transition (Wi-Fi <-> 5G or offline -> online).
     * Stays strictly fail-closed throughout; returns true when relays may reconnect.
     */
    suspend fun recoverTorForNetworkChange(): Boolean {
        if (!TorPreferences.isEnabled()) return true
        return torSwitchMutex.withLock {
            if (!TorPreferences.isEnabled()) return@withLock false
            val reconnectNwc = nwcRepo.hasConnection()
            // Fail-closed immediately: cancel hung clearnet/SOCKS calls and evict pooled
            // keep-alive sockets bound to dead circuits.
            HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Pending)
            if (reconnectNwc) nwcRepo.disconnect()
            relayPool.suspendForTorSwitch()
            val port = TorManager.recoverNetwork()
            if (!TorPreferences.isEnabled()) return@withLock false
            if (port != null) {
                HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Ready(port))
                relayPool.resumeAfterTorSwitch()
                if (reconnectNwc) nwcRepo.connect()
                true
            } else {
                // Stay fail-closed; TorManager.state shows Error so the user can retry or turn off.
                false
            }
        }
    }

    private suspend fun seedFeedFromObjectBox(follows: List<String>) {
        feedSub.applyAuthorFilterForFeedType(feedSub.feedType.value)
        val persistence = eventPersistence ?: return
        val expectedPubkey = getUserPubkey()
        val seedAuthors = (follows.toSet() + listOfNotNull(expectedPubkey))
            .ifEmpty { null }
        val stage1 = withContext(processingContext) {
            persistence.seedCacheStage1(limit = 100, authors = seedAuthors, selfPubkey = expectedPubkey)
        }
        if (getUserPubkey() != expectedPubkey) return
        if (stage1.events.isNotEmpty()) {
            withContext(processingContext) {
                if (getUserPubkey() != expectedPubkey) return@withContext
                eventRepo.seedFromObjectBox(stage1.events)
                eventRepo.rebuildFeedFromCache()
            }
            Log.d("StartupCoord", "Stage 1 seeded ${stage1.events.size} events from ObjectBox")
        }
        val cursor = stage1.oldestCreatedAt ?: return
        feedSeedStage2Job?.cancel()
        feedSeedStage2Job = scope.launch(processingContext) {
            val stage2 = persistence.seedCacheStage2(
                maxCreatedAt = cursor,
                excludeIds = stage1.displayEventIds,
                limit = 1900,
                authors = seedAuthors
            )
            ensureActive()
            if (getUserPubkey() != expectedPubkey || stage2.isEmpty()) return@launch
            eventRepo.seedFromObjectBox(stage2)
            eventRepo.rebuildFeedFromCache()
            Log.d("StartupCoord", "Stage 2 seeded ${stage2.size} additional events from ObjectBox")
        }
    }

    private fun initRelaysInternal() {
        // Prune old events from ObjectBox in background after startup settles
        eventPersistence?.let { persistence ->
            scope.launch(processingContext) {
                delay(20_000L)
                persistence.prune()
            }
        }

        relayPool.healthTracker = healthTracker
        relayPool.appIsActive = true
        healthTracker.onBadRelaysChanged = { recomputeAndMergeRelays() }
        relayPool.updateBlockedUrls(keyRepo.getBlockedRelays())
        val pinnedRelays = keyRepo.getRelays()
        // Merge pinned relays with cached scored relays immediately so the pool
        // starts with the full relay set instead of just pinned (5-10).
        // RelayScoreBoard rebuilds from persisted RelayListRepository data on init.
        val pinnedUrls = pinnedRelays.map { it.url }.toSet()
        relayPool.setPinnedRelays(pinnedUrls)
        val cachedScored = relayScoreBoard.getScoredRelayConfigs()
            .filter { it.url !in pinnedUrls }
        val initialRelays = pinnedRelays + cachedScored
        relayPool.updateRelays(initialRelays)
        val dmRelays = keyRepo.getDmRelays()
        relayPool.updateDmRelays(dmRelays)

        // Connect local relay (Citrine / LAN) if configured and observe changes
        relayPool.updateLocalRelay(keyRepo.getLocalRelay(), getUserPubkey())
        localRelayJob?.cancel()
        localRelayJob = scope.launch {
            keyRepo.localRelayFlow.drop(1).collectLatest { config ->
                relayPool.updateLocalRelay(config, getUserPubkey())
            }
        }

        scope.launch {
            delay(15_000L)
            if (!com.wisp.app.repo.InterfacePreferences.isMobileDataSavingCached()) {
                relayInfoRepo.prefetchAll(initialRelays.map { it.url })
            }
        }

        // Main event processing loop — runs on Default dispatcher to keep UI thread free
        eventProcessingJob = scope.launch(processingContext) {
            relayPool.relayEvents.collect { (event, relayUrl, subscriptionId) ->
                try {
                    eventRouter.processRelayEvent(event, relayUrl, subscriptionId)
                } catch (e: Exception) {
                    Log.e("StartupCoord", "processRelayEvent crashed", e)
                    if (DiagnosticLogger.isEnabled) {
                        DiagnosticLogger.log("CRASH", "processRelayEvent exception: ${e.message}\n" +
                            "  event: id=${event.id.take(12)} kind=${event.kind} sub=$subscriptionId relay=$relayUrl\n" +
                            "  stacktrace: ${e.stackTraceToString().take(500)}")
                    }
                }
            }
        }

        // Remove events that fail async signature verification
        scope.launch(processingContext) {
            relayPool.invalidEvents.collect { eventId ->
                eventRepo.removeEvent(eventId)
            }
        }

        // Profile sweep — eager burst at startup for fast profile coverage,
        // then relaxed periodic sweep as a safety net.
        metadataSweepJob = scope.launch(processingContext) {
            // Eager: sweep at 3s, 8s, 15s after startup
            delay(3_000)
            metadataFetcher.sweepMissingProfiles()
            delay(5_000)  // t=8s
            metadataFetcher.sweepMissingProfiles()
            delay(7_000)  // t=15s
            metadataFetcher.sweepMissingProfiles()
            // Relax — by now profiles should be loaded
            while (true) {
                delay(120_000)
                metadataFetcher.sweepMissingProfiles()
            }
        }

        // Periodic ephemeral relay cleanup + seen event trimming
        ephemeralCleanupJob = scope.launch {
            while (true) {
                delay(60_000)
                relayPool.cleanupEphemeralRelays()
                eventRepo.trimSeenEvents()
                relayHintStore.flush()
            }
        }

        // Periodic health snapshot (every 60s when diagnostics enabled)
        healthSnapshotJob = scope.launch(processingContext) {
            while (true) {
                delay(60_000)
                if (!DiagnosticLogger.isEnabled) continue
                val pk = getUserPubkey()
                DiagnosticLogger.log("HEALTH", "pubkey=${pk?.take(8)} " +
                    "eventProcessingJob.active=${eventProcessingJob?.isActive} " +
                    "connectedRelays=${relayPool.connectedCount.value} " +
                    "notifSeenSize=${notifRepo.getSeenEventsSize()} " +
                    "eventCacheSize=${eventRepo.getCacheSize()}")
            }
        }

        // Periodic DM + notification subscription refresh (every 3 minutes)
        // Relays can silently drop subscriptions server-side while the WebSocket stays alive.
        notifRefreshJob = scope.launch {
            while (true) {
                delay(3 * 60 * 1000L)
                val pk = getUserPubkey() ?: continue
                subscribeDmsAndNotifications(pk)
            }
        }

        // Periodic relay list refresh: check every 30 min, but only do a full network fetch
        // when the cache has gone stale (> FRESHNESS_MS). New follows are fetched immediately
        // via the followWatcher below, so the background loop is purely for staleness.
        relayListRefreshJob = scope.launch {
            while (true) {
                delay(30 * 60 * 1000L)
                val authors = contactRepo.getFollowList().map { it.pubkey }
                if (authors.isNotEmpty() && !relayListRepo.isSyncFresh()) {
                    outboxRouter.requestAllRelayLists(authors)
                    delay(15_000)
                    subManager.closeSubscription("relay-lists")
                    recomputeAndMergeRelays()
                    relayListRepo.markSyncComplete()
                }
            }
        }

        // Incrementally update scoreboard when follow list changes, debounced so rapid
        // multi-relay kind:3 updates during startup don't churn the relay pool or feed.
        followWatcherJob = scope.launch {
            var previousFollows = contactRepo.getFollowList().map { it.pubkey }.toSet()
            contactRepo.followList.drop(1).collectLatest { entries ->
                delay(1_500L)
                val currentFollows = entries.map { it.pubkey }.toSet()
                val added = currentFollows - previousFollows
                val removed = previousFollows - currentFollows
                if (added.isEmpty() && removed.isEmpty()) return@collectLatest
                previousFollows = currentFollows

                for (pubkey in removed) relayScoreBoard.removeAuthor(pubkey)
                if (added.isNotEmpty()) {
                    outboxRouter.requestMissingRelayLists(added.toList())
                    delay(500L)
                    val excluded = getExcludedRelayUrls()
                    for (pubkey in added) {
                        relayScoreBoard.addAuthor(pubkey, excludeRelays = excluded)
                    }
                }

                val isFollowFeed = feedSub.feedType.value == FeedType.FOR_YOU ||
                    feedSub.feedType.value == FeedType.FOLLOWS ||
                    feedSub.feedType.value == FeedType.EXTENDED_FOLLOWS
                if (isFollowFeed) {
                    feedSub.applyAuthorFilterForFeedType(feedSub.feedType.value)
                    // Only rebuild the pool & reopen feed subs when new authors were added
                    // or a bulk unfollow occurred; a single unfollow is already hidden locally.
                    if (added.isNotEmpty() || removed.size >= 5) {
                        rebuildRelayPool()
                        feedSub.resubscribeFeed()
                    }
                }
            }
        }

        // NIP-42 AUTH: sign challenges via signer (local or remote)
        registerAuthSigner()

        // Wire async LNURL-verified zap receipt callback so zaps verified off-loop still
        // populate notifications, DM zap badges, and zapper profiles without ever blocking.
        eventRepo.onVerifiedZapReceipt = { receipt, zapperPubkey ->
            if (zapperPubkey != null && eventRepo.getProfileData(zapperPubkey) == null) {
                metadataFetcher.addToPendingProfiles(zapperPubkey)
            }
            val myPubkey = getUserPubkey()
            if (myPubkey != null) {
                notifRepo.addEvent(receipt, myPubkey, source = "zap-verified")
            }
            val eTagId = receipt.tags.firstOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
            if (eTagId != null) {
                val found = dmRepo.findByRumorId(eTagId)
                if (found != null) {
                    val sats = eventRepo.zapAmountSatsCachedOrZero(receipt)
                    if (sats > 0) {
                        dmRepo.addZap(
                            found.first,
                            found.second,
                            com.wisp.app.nostr.DmZap(
                                zapperPubkey = zapperPubkey ?: receipt.pubkey,
                                sats = sats,
                                timestamp = receipt.created_at,
                                blockHeight = com.wisp.app.nostr.Nip57.getZapBlockHeight(receipt)
                            )
                        )
                    }
                }
            }
        }

        // Re-send DM, notification, and active feed subscriptions to relays after AUTH completes
        authCompletedJob = scope.launch {
            relayPool.authCompleted.collect { relayUrl ->
                val myPubkey = getUserPubkey() ?: return@collect
                val dmRelayUrls = relayPool.getDmRelayUrls()
                if (relayUrl in dmRelayUrls || relayUrl in relayPool.getRelayUrls()) {
                    val dmFilter = Filter(kinds = listOf(1059), pTags = listOf(myPubkey))
                    relayPool.sendToRelay(relayUrl, ClientMessage.req("dms", dmFilter))
                }
                val activeFeedSub = feedSub.feedSubId
                relayPool.resyncSubscriptionsMatching(relayUrl) { subId ->
                    subId == "notif" ||
                        subId == "notif-replies-etag" ||
                        subId == "notif-quotes-qtag" ||
                        subId == activeFeedSub
                }
            }
        }

        // Recover "dms" when a relay responds CLOSED with auth-required before AUTH OK settled.
        dmClosedRecoveryJob = scope.launch {
            relayPool.subscriptionClosed.collect { (relayUrl, subId, reason) ->
                if (subId != "dms") return@collect
                if (!reason.contains("auth-required", ignoreCase = true)) return@collect
                val myPubkey = getUserPubkey() ?: return@collect
                if (relayPool.isAuthenticated(relayUrl)) {
                    delay(300L)
                    val dmFilter = Filter(kinds = listOf(1059), pTags = listOf(myPubkey))
                    relayPool.sendToRelay(relayUrl, ClientMessage.req("dms", dmFilter))
                }
            }
        }

        // Start network-aware lifecycle manager — handles connectivity changes
        // and works regardless of which screen is active.
        lifecycleManager.start()

        getUserPubkey()?.let {
            listRepo.setOwner(it)
            bookmarkSetRepo.setOwner(it)
            relaySetRepo.setOwner(it)
        }

        // Unified startup: cold start shows profile discovery UI, warm start skips to feed.
        // Cold start = first login or cache invalidated; warm start = returning with valid cache.
        startupJob = scope.launch {
            val cachedFollows = contactRepo.getFollowList()
            val isColdStart = cachedFollows.isEmpty() || relayScoreBoard.needsRecompute()
            val relayCount = relayPool.getRelayUrls().size

            val follows: List<String>

            if (isColdStart) {
                Log.d("StartupCoord", "init: cold start (${cachedFollows.size} cached follows, needsRecompute=${relayScoreBoard.needsRecompute()})")

                // Show cached profile immediately if available (e.g. re-login same account)
                val myPubkey = getUserPubkey()
                val cachedProfile = myPubkey?.let { profileRepo.get(it) }
                if (cachedProfile != null) {
                    feedSub._initLoadingState.value = InitLoadingState.FoundProfile(cachedProfile.displayString, cachedProfile.picture)
                } else {
                    feedSub._initLoadingState.value = InitLoadingState.SearchingProfile
                }

                // Phase 1a: Connect + fetch self-data (profile, follow list, relay lists)
                // Stream as soon as the first relay connects rather than blocking for 3 relays.
                relayPool.awaitAnyConnected(minCount = minOf(1, relayCount), timeoutMs = 2_000)
                subscribeSelfData()
                awaitEmojiListThenFetchSets()

                // Show profile if we didn't have it cached but now have it from self-data
                if (cachedProfile == null) {
                    val profile = myPubkey?.let { profileRepo.get(it) }
                    if (profile != null) {
                        feedSub._initLoadingState.value = InitLoadingState.FoundProfile(profile.displayString, profile.picture)
                        delay(400)
                    }
                }

                // Phase 1b: Relay list fetch + compute routing
                follows = contactRepo.getFollowList().map { it.pubkey }

                if (relayScoreBoard.needsRecompute() && follows.isNotEmpty()) {
                    feedSub._initLoadingState.value = InitLoadingState.FindingFriends(0, follows.size)

                    val subscriptionSent = fetchRelayListsForFollows(includeProfiles = true)
                    if (subscriptionSent) {
                        val target = (follows.size * 0.8).toInt()
                        val deadline = System.currentTimeMillis() + 7_000
                        while (System.currentTimeMillis() < deadline) {
                            val covered = follows.size - relayListRepo.getMissingPubkeys(follows).size
                            feedSub._initLoadingState.value = InitLoadingState.FindingFriends(covered, follows.size)
                            if (covered >= target) break
                            delay(200)
                        }
                        subManager.closeSubscription("relay-lists")
                        relayListRepo.markSyncComplete()
                    }

                    recomputeAndMergeRelays()
                    val newRelayCount = relayPool.getRelayUrls().size
                    relayPool.awaitAnyConnected(minCount = minOf(1, newRelayCount), timeoutMs = 2_000)
                } else {
                    val scored = relayScoreBoard.getScoredRelays()
                    Log.d("StartupCoord", "init: scoreboard cache valid (${scored.size} relays, ${follows.size} follows), skipping recompute")
                }

                Log.d("StartupCoord", "Subscribing feed, feedType=${feedSub.feedType.value}")
                seedFeedFromObjectBox(follows)
            } else {
                // Warm start: seed cached ObjectBox notes immediately BEFORE awaiting relay connections.
                Log.d("StartupCoord", "init: warm start (${cachedFollows.size} cached follows, scoreboard valid)")
                feedSub._initLoadingState.value = InitLoadingState.WarmLoading

                follows = cachedFollows.map { it.pubkey }
                Log.d("StartupCoord", "Subscribing feed (warm cache seed first), feedType=${feedSub.feedType.value}")
                seedFeedFromObjectBox(follows)

                relayPool.awaitAnyConnected(minCount = minOf(1, relayCount), timeoutMs = 2_000)
                // Fire-and-forget self-data refresh — catch exceptions so a self-data failure
                // does not prevent DM and notification subscriptions from being set up.
                launch {
                    try {
                        subscribeSelfData()
                    } catch (e: Exception) {
                        Log.e("StartupCoord", "subscribeSelfData failed on warm start, ensuring DMs/notifs are subscribed", e)
                        val pk = getUserPubkey()
                        if (pk != null) subscribeDmsAndNotifications(pk)
                    }
                    awaitEmojiListThenFetchSets()
                }
            }

            feedSub._initLoadingState.value = InitLoadingState.Subscribing
            feedSub.subscribeFeed()
            Log.d("StartupCoord", "subscribeFeed called")

            // Safety retry: if the follow list arrived late (after the initial subscribeFeed
            // call which early-returns on empty authors), wait and retry once.
            if (follows.isEmpty()) {
                launch {
                    val arrived = withTimeoutOrNull(8_000) {
                        contactRepo.followList.first { it.isNotEmpty() }
                    }
                    if (arrived != null) {
                        Log.d("StartupCoord", "Follow list arrived late (${arrived.size} follows), resubscribing feed")
                        feedSub.applyAuthorFilterForFeedType(feedSub.feedType.value)
                        feedSub.resubscribeFeed()
                    }
                }
            } else {
                // Safety retry for fresh signup / incomplete routing: when the initial
                // subscribe fires, author kind 10002 relay lists may not have fully
                // propagated, so outbox routing falls back to pinned relays that
                // may not carry the followed authors' posts. If the feed is still
                // empty after a short wait, resubscribe once — by then relay-list
                // data has typically arrived and routing targets the correct relays.
                launch {
                    delay(5_000)
                    if (eventRepo.getNewestFeedEventTimestamp() == null) {
                        Log.d("StartupCoord", "Feed empty after 5s with ${follows.size} follows, resubscribing with updated routing")
                        feedSub.applyAuthorFilterForFeedType(feedSub.feedType.value)
                        feedSub.resubscribeFeed()
                    }
                }
            }

            // Background: fetch relay lists for any new follows (non-blocking)
            if (!relayScoreBoard.needsRecompute()) {
                fetchRelayListsForFollows()
            }
        }
    }

    /**
     * Fetches self-data (follow list, relay lists, mutes, etc.) and **awaits** EOSE
     * so the caller has fresh data before proceeding to build the feed.
     * DM and notification subscriptions are fire-and-forget (not feed-blocking).
     */
    /**
     * Wait for the emoji list (kind 10030) to arrive from EventRouter before
     * fetching referenced emoji sets. EOSE signals the relay finished sending but
     * events may still be buffered in the SharedFlow waiting for processing.
     */
    private suspend fun awaitEmojiListThenFetchSets() {
        if (customEmojiRepo.userEmojiList.value != null) {
            fetchEmojiSets()
            return
        }
        // Wait for EventRouter to process the kind 10030 event after EOSE
        withTimeoutOrNull(3_000) {
            customEmojiRepo.userEmojiList.first { it != null }
        }
        fetchEmojiSets()
    }

    /**
     * Fetches self-data (follow list, relay lists, mutes, etc.).
     * Instead of waiting for full EOSE (up to 15s), we proceed as soon as the
     * follow list (kind 3) arrives since that's the gate for the next phase.
     * Remaining self-data continues streaming in the background.
     */
    private suspend fun subscribeSelfData() {
        val myPubkey = getUserPubkey() ?: return

        // Consolidate into 2 filters to stay within relay filter-count limits.
        // Replaceable events (one per kind per author):
        val replaceableKinds = listOf(
            0, 3, 10002, 10050, 10007, 10006,
            com.wisp.app.nostr.NipScrupleTips.KIND_CONFIG,
            Nip51.KIND_FAVORITE_RELAYS, Nip51.KIND_MUTE_LIST, Nip51.KIND_PIN_LIST,
            Nip51.KIND_BOOKMARK_LIST, Blossom.KIND_SERVER_LIST,
            Nip51.KIND_SIMPLE_GROUPS, Nip51.KIND_INTERESTS, Nip30.KIND_USER_EMOJI_LIST
        )
        // Parameterized replaceable events (many per kind per author):
        val addressableKinds = listOf(
            Nip51.KIND_FOLLOW_SET, Nip51.KIND_BOOKMARK_SET, Nip51.KIND_RELAY_SET,
            Nip51.KIND_INTEREST_SET, Nip30.KIND_EMOJI_SET,
            30315 // NIP-38: user status
        )
        val selfDataFilters = listOf(
            Filter(kinds = replaceableKinds, authors = listOf(myPubkey), limit = 50),
            Filter(kinds = addressableKinds, authors = listOf(myPubkey), limit = 250),
            // NIP-09 deletion events the user has published. Pulled so that deletions
            // survive across devices and fresh installs even when relays keep re-serving
            // the deleted replaceable/addressable events.
            Filter(kinds = listOf(5), authors = listOf(myPubkey), limit = 500)
        )
        // Send to indexer relays (ephemeral if not already connected) AND the user's own
        // write relays — write relays are the authoritative source since the user published
        // directly there. Indexers may lag or be unreachable for some users.
        val indexerRelays = RelayConfig.DEFAULT_INDEXER_RELAYS
        val writeRelayUrls = relayPool.getWriteRelayUrls()
        val selfDataRelays = (indexerRelays + writeRelayUrls).distinct()
        val reqMsg = ClientMessage.req("self-data", selfDataFilters)
        for (url in selfDataRelays) {
            relayPool.sendToRelayOrEphemeral(url, reqMsg)
        }

        // Wait for relays to EOSE so we get the newest kind 3 (follow list).
        // contactRepo.updateFromEvent already keeps the newest by created_at, so collecting
        // from several relays ensures we don't proceed with a stale follow list from
        // a single fast relay.
        val eoseCount = subManager.awaitEoseCount("self-data", expectedCount = selfDataRelays.size, timeoutMs = 4_000)

        // EOSE and events travel on separate SharedFlows, so the kind 3 event may still
        // be buffered in relayEvents waiting for the processing loop on Dispatchers.Default.
        // Wait reactively for the follow list to arrive rather than polling — this handles
        // both slow event processing and cases where EOSE times out but events still arrive.
        if (contactRepo.getFollowList().isEmpty()) {
            withTimeoutOrNull(5_000) {
                contactRepo.followList.first { it.isNotEmpty() }
            }
        }

        val gotFollowList = contactRepo.getFollowList().isNotEmpty()
        Log.d("StartupCoord", "subscribeSelfData: eoseCount=$eoseCount")
        Log.d("StartupCoord", "subscribeSelfData: gotFollowList=$gotFollowList, follows=${contactRepo.getFollowList().size}")

        // Close subscription in background after a short grace period for remaining data
        scope.launch {
            delay(3_000)
            subManager.closeSubscription("self-data")
        }

        // Update account registry with display info for the drawer account picker
        val profile = profileRepo.get(myPubkey)
        if (profile != null) {
            keyRepo.updateAccountMetadata(myPubkey, profile.displayString, profile.picture)
        }

        // Cache the user's avatar locally for instant loading screen display.
        if (profile?.picture != null) {
            val localFile = profileRepo.getLocalAvatar(myPubkey)
            val urlFile = File(profileRepo.avatarDir, "${myPubkey}.url")
            val cachedUrl = if (urlFile.exists()) urlFile.readText() else null
            if (localFile == null || cachedUrl != profile.picture) {
                scope.launch {
                    profileRepo.cacheAvatar(myPubkey, profile.picture)
                    urlFile.writeText(profile.picture)
                }
            }
        }

        // Apply default DM relays if the user has none set (e.g. new account or never configured).
        // This must be a suspend call — kind 10050 events from the self-data subscription may
        // still be buffered in EventRouter's processing loop even after EOSE, so we wait
        // reactively for them to arrive before concluding the user has no DM relays.
        applyDefaultDmRelaysIfEmpty(myPubkey)

        // Seed NotificationRepository from ObjectBox before subscribing to relays —
        // kinds 1, 6, 7, 9735 are already persisted, so cached notifications appear
        // immediately without waiting for relay responses. addEvent handles all
        // p-tag / ownership filtering, so we can pass events through unfiltered.
        eventPersistence?.let { persistence ->
            notifSeedJob?.cancel()
            notifSeedJob = scope.launch(processingContext) {
                val cached = persistence.getRecentNotificationEvents(limit = 500)
                    .filter { event ->
                        // Only seed events that reference the current user via p-tag.
                        // Without this, kind 6 reposts of OTHER people's notes (stored in
                        // ObjectBox from the feed) would leak into notifications via the
                        // kind 6 p-tag bypass in addEvent.
                        event.tags.any { it.size >= 2 && it[0] == "p" && it[1] == myPubkey }
                    }
                for (event in cached) {
                    if (getUserPubkey() != myPubkey) {
                        Log.d("StartupCoord", "Notif seeding aborted: pubkey changed mid-seed")
                        return@launch
                    }
                    notifRepo.addEvent(event, myPubkey)
                }
                Log.d("StartupCoord", "Seeded notifRepo with ${cached.size} cached events")
            }
        }

        // DMs and notifications are not feed-blocking — fire and forget
        subscribeDmsAndNotifications(myPubkey)
    }

    /**
     * If the user has no DM relays after fetching self-data, apply defaults and broadcast.
     *
     * The self-data subscription already requests kind 10050 from indexer relays, but events
     * are processed asynchronously by EventRouter. We must wait for that processing to
     * complete before concluding the user has no DM relays. Additionally, we query the
     * user's write relays (outbox) as a second source in case indexers don't have it.
     */
    private suspend fun applyDefaultDmRelaysIfEmpty(myPubkey: String) {
        // Fast path: already have DM relays from local storage (previous session) or
        // from EventRouter processing the self-data response.
        if (keyRepo.getDmRelays().isNotEmpty()) {
            Log.d("StartupCoord", "DM relays already set: ${keyRepo.getDmRelays()}")
            return
        }

        // The kind 10050 event may still be buffered in EventRouter's processing loop
        // even though EOSE arrived. Also query the user's write relays as a fallback
        // source — indexer relays may not have the latest kind 10050.
        val writeRelayUrls = relayPool.getWriteRelayUrls()
        if (writeRelayUrls.isNotEmpty()) {
            val dmRelayFilter = Filter(kinds = listOf(Nip51.KIND_DM_RELAYS), authors = listOf(myPubkey), limit = 1)
            val reqMsg = ClientMessage.req("dm-relay-check", listOf(dmRelayFilter))
            for (url in writeRelayUrls) {
                relayPool.sendToRelayOrEphemeral(url, reqMsg)
            }
        }

        // Wait reactively for DM relays to arrive from either source.
        val arrived = withTimeoutOrNull(8_000) {
            keyRepo.dmRelaysFlow.first { it.isNotEmpty() }
        }

        // Clean up the fallback subscription
        subManager.closeSubscription("dm-relay-check")

        if (arrived != null) {
            Log.d("StartupCoord", "DM relays arrived during wait: $arrived")
            return
        }

        // After thorough checking, user genuinely has no DM relays — apply defaults.
        // Double-check one more time in case of a late arrival.
        if (keyRepo.getDmRelays().isNotEmpty()) {
            Log.d("StartupCoord", "DM relays arrived just before default application: ${keyRepo.getDmRelays()}")
            return
        }

        val defaults = RelayConfig.DEFAULT_DM_RELAYS
        keyRepo.saveDmRelays(defaults)
        relayPool.updateDmRelays(defaults)
        Log.d("StartupCoord", "Applied default DM relays: $defaults")

        // Publish kind 10050 so other clients and relays know our DM relays
        val s = getSigner() ?: return
        scope.launch {
            try {
                val tags = Nip51.buildRelaySetTags(defaults)
                val event = s.signEvent(kind = Nip51.KIND_DM_RELAYS, content = "", tags = tags)
                val msg = ClientMessage.event(event)
                relayPool.sendToWriteRelays(msg)
                relayPool.sendToDmRelays(msg)
                for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
                    relayPool.sendToRelayOrEphemeral(url, msg)
                }
                Log.d("StartupCoord", "Published default DM relay list (kind ${Nip51.KIND_DM_RELAYS})")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("StartupCoord", "Skipped publishing default DM relay list (kind ${Nip51.KIND_DM_RELAYS}): ${e.message}")
            }
        }
    }

    /**
     * Subscribe to DMs and notifications. Extracted so it can be re-called on force reconnect
     * when all relay subscriptions have been torn down.
     */
    fun subscribeDmsAndNotifications(myPubkey: String) {
        notifRepo.soundEligibleAfter = System.currentTimeMillis() / 1000
        dmRepo.soundEligibleAfter = System.currentTimeMillis() / 1000
        // NIP-17 gift wraps use randomized timestamps (up to 2 days in the past), making
        // a `since` filter unreliable — it would silently drop DMs from older conversations
        // and suppress the unread badge. DMs are low-volume; fetch without restriction.
        val dmReqMsg = ClientMessage.req("dms", Filter(kinds = listOf(1059), pTags = listOf(myPubkey)))
        relayPool.sendToAll(dmReqMsg)
        relayPool.sendToDmRelays(dmReqMsg)
        scope.launch {
            subManager.awaitEoseWithTimeout("dms")
            Log.d("StartupCoord", "DM subscription (re)established")
        }

        // Split into 2 filters inside the single "notif" REQ so high-volume kind-7 reaction
        // floods cannot crowd out replies, comments, live-chat mentions, and zaps under a shared limit.
        val notifFilters = listOf(
            Filter(
                kinds = listOf(
                    1,
                    Nip22.KIND_COMMENT,
                    Nip53.KIND_LIVE_CHAT_MESSAGE,
                    9735,
                    com.wisp.app.nostr.NipScrupleTips.KIND
                ),
                pTags = listOf(myPubkey),
                limit = 200
            ),
            Filter(
                kinds = listOf(6, 16, 7),
                pTags = listOf(myPubkey),
                limit = 200
            )
        )
        // Notifications come from OUR inbox relays only — no pool-wide read
        // broadcast, no scored-relay safety net.
        outboxRouter.subscribeToUserInboxStrict("notif", myPubkey, notifFilters)

        // Dedicated Scruple Tips (kind:9322) subscription on relays advertised in our kind:10022
        // config (falling back to read relays) so tips sent to non-NIP-65 tip relays still arrive.
        val tipConfigRelays = eventRepo.getScrupleTipConfig(myPubkey)?.relays.orEmpty()
        if (tipConfigRelays.isNotEmpty()) {
            val tipsReqMsg = ClientMessage.req(
                "tips",
                Filter(
                    kinds = listOf(com.wisp.app.nostr.NipScrupleTips.KIND),
                    pTags = listOf(myPubkey),
                    limit = 100
                )
            )
            for (url in tipConfigRelays) {
                relayPool.sendToRelayOrEphemeral(url, tipsReqMsg)
            }
        }

        // Fetch private zap receipts from DM relays
        if (relayPool.hasDmRelays()) {
            val dmZapFilter = Filter(
                kinds = listOf(9735),
                pTags = listOf(myPubkey),
                limit = 100
            )
            relayPool.sendToDmRelays(ClientMessage.req("notif", dmZapFilter))
        }

        // Fetch the user's own recent notes & polls upfront so notification referenced events
        // (reactions, zaps, reposts, poll votes) are in cache before engagement starts.
        val selfNotesSince = eventRepo.getLatestEventTimestamp(myPubkey, 1)
        val selfKinds = listOf(1, Nip22.KIND_COMMENT, com.wisp.app.nostr.Nip88.KIND_POLL, com.wisp.app.nostr.Nip69.KIND_ZAP_POLL)
        val selfNotesFilters = buildList {
            if (selfNotesSince != null) {
                add(Filter(kinds = listOf(1, Nip22.KIND_COMMENT), authors = listOf(myPubkey), since = selfNotesSince))
                add(Filter(kinds = listOf(com.wisp.app.nostr.Nip88.KIND_POLL, com.wisp.app.nostr.Nip69.KIND_ZAP_POLL), authors = listOf(myPubkey), limit = 20))
            } else {
                add(Filter(kinds = selfKinds, authors = listOf(myPubkey), limit = 200))
            }
        }
        val selfNotesMsg = ClientMessage.req("self-notes", selfNotesFilters)
        relayPool.sendToWriteRelays(selfNotesMsg)
        relayPool.sendToReadRelays(selfNotesMsg)

        scope.launch {
            subManager.awaitEoseWithTimeout("notif")
            // Wait for self-notes to arrive before engagement so referenced events are cached
            subManager.awaitEoseWithTimeout("self-notes", timeoutMs = 5_000)
            subManager.closeSubscription("self-notes")

            refreshNotifRepliesEtag(myPubkey)

            feedSub.subscribeNotifEngagement()
        }
    }

    /**
     * Subscribe for replies via e-tags on our own posts.
     * Catches replies where the replier's client omits the p-tag.
     * Extracted so it can be re-called after publishing a note without
     * re-running the full DM/notification setup.
     */
    fun refreshNotifRepliesEtag(myPubkey: String? = null) {
        val pk = myPubkey ?: getUserPubkey() ?: return
        val myEventIds = eventRepo.getRecentEventIdsByAuthor(pk, limit = 100)
        if (myEventIds.isEmpty()) return
        // Publish the set so EventRouter and NotificationRepository can verify direct
        // reply targets and ownership of reactions/reposts whose referenced event has
        // been evicted from the LRU cache.
        val myEventIdSet = myEventIds.toSet()
        eventRouter.myOwnEventIds = myEventIdSet
        notifRepo.myOwnEventIds = myEventIdSet

        val since = notifRepo.getLatestNotifTimestamp()?.let { it - 2 * 3600 }
        val filters = myEventIds.chunked(OutboxRouter.MAX_ETAGS_PER_FILTER).map { chunk ->
            Filter(kinds = listOf(1, Nip22.KIND_COMMENT), eTags = chunk, limit = 200, since = since)
        }
        // Subscribe on our inbox relays ONLY — replies land where our notes' readers publish.
        outboxRouter.subscribeToUserInboxStrict("notif-replies-etag", pk, filters)

        // Also subscribe for quotes of our posts via #q tags
        val quoteFilters = myEventIds.chunked(OutboxRouter.MAX_ETAGS_PER_FILTER).map { chunk ->
            Filter(kinds = listOf(1), qTags = chunk, limit = 200, since = since)
        }
        outboxRouter.subscribeToUserInboxStrict("notif-quotes-qtag", pk, quoteFilters)

        // Subscribe for NIP-88 (kind:1018) & NIP-69 (kind:9735) votes on our own recent polls
        val ownPolls = eventRepo.getOwnRecentPolls(pk)
        if (ownPolls.isNotEmpty()) {
            val nip88Ids = ownPolls.filter { it.kind == com.wisp.app.nostr.Nip88.KIND_POLL }.map { it.id }
            val zapPollIds = ownPolls.filter { it.kind == com.wisp.app.nostr.Nip69.KIND_ZAP_POLL }.map { it.id }
            val pollVoteFilters = buildList {
                if (nip88Ids.isNotEmpty()) {
                    add(Filter(kinds = listOf(com.wisp.app.nostr.Nip88.KIND_POLL_RESPONSE), eTags = nip88Ids, limit = 500))
                }
                if (zapPollIds.isNotEmpty()) {
                    add(Filter(kinds = listOf(9735), eTags = zapPollIds, limit = 500))
                }
            }
            if (pollVoteFilters.isNotEmpty()) {
                outboxRouter.subscribeToUserInboxStrict("notif-poll-votes", pk, pollVoteFilters)
                val pollVoteMsg = ClientMessage.req("notif-poll-votes", pollVoteFilters)
                val pollRelayHints = ownPolls.flatMap { poll ->
                    if (poll.kind == com.wisp.app.nostr.Nip88.KIND_POLL) com.wisp.app.nostr.Nip88.cappedPollRelays(poll)
                    else com.wisp.app.nostr.Nip69.cappedZapPollRelays(poll)
                }.distinct().take(6)
                for (url in pollRelayHints) {
                    relayPool.sendToRelayOrEphemeral(url, pollVoteMsg)
                }
            }
        }

        scope.launch {
            subManager.awaitEoseWithTimeout("notif-replies-etag", timeoutMs = 5_000)
            subManager.awaitEoseWithTimeout("notif-quotes-qtag", timeoutMs = 5_000)
        }
    }

    /**
     * Bootstrap follow data: fetch relay lists (kind 10002) AND profiles (kind 0)
     * for all follows in a single REQ.
     */
    fun fetchRelayListsForFollows(
        includeProfiles: Boolean = false,
        autoClose: Boolean = !includeProfiles
    ): Boolean {
        val authors = contactRepo.getFollowList().map { it.pubkey }
        if (authors.isEmpty()) {
            Log.d("StartupCoord", "fetchRelayListsForFollows: follow list empty")
            return false
        }
        val sent = if (includeProfiles) {
            outboxRouter.requestRelayListsAndProfiles(authors, profileRepo) != null
        } else {
            outboxRouter.requestMissingRelayLists(authors) != null
        }
        if (sent && autoClose) {
            scope.launch {
                subManager.awaitEoseWithTimeout("relay-lists", timeoutMs = 10_000)
                subManager.closeSubscription("relay-lists")
            }
        }
        Log.d("StartupCoord", "fetchRelayListsForFollows: ${authors.size} follows, includeProfiles=$includeProfiles, subscription sent=$sent")
        return sent
    }

    /** Blocked + bad relay URLs combined for outbox routing exclusion. */
    private fun getExcludedRelayUrls(): Set<String> =
        relayPool.getBlockedUrls() + healthTracker.getBadRelays()

    fun recomputeAndMergeRelays() {
        relayScoreBoard.recompute(excludeRelays = getExcludedRelayUrls())
        if (!relayScoreBoard.hasScoredRelays()) return
        rebuildRelayPool()
    }

    /**
     * Rebuild the persistent relay pool from pinned + scored + extended network relays.
     * Extended relays are always included so feed type switching is a cheap local filter.
     */
    fun rebuildRelayPool() {
        val pinnedRelays = keyRepo.getRelays()
        val pinnedUrls = pinnedRelays.map { it.url }.toSet()
        relayPool.setPinnedRelays(pinnedUrls)
        val scoredConfigs = relayScoreBoard.getScoredRelayConfigs()
            .filter { it.url !in pinnedUrls }
        val baseUrls = pinnedUrls + scoredConfigs.map { it.url }.toSet()
        val extendedConfigs = extendedNetworkRepo.getRelayConfigs()
            .filter { it.url !in baseUrls }

        relayPool.updateRelays(pinnedRelays + scoredConfigs + extendedConfigs)
    }

    /**
     * Integrate an already-computed extended network into the relay pool and feed.
     * Called after background or manual WoT discovery completes.
     */
    fun integrateExtendedNetwork() {
        scope.launch {
            val extConfigs = extendedNetworkRepo.getRelayConfigs()
            if (extConfigs.isNotEmpty()) {
                rebuildRelayPool()
                val poolSize = relayPool.getRelayUrls().size
                relayPool.awaitAnyConnected(minCount = poolSize * 3 / 10, timeoutMs = 3_000)
                feedSub.applyAuthorFilterForFeedType(feedSub.feedType.value)
                feedSub.resubscribeFeed()
            }
        }
    }

    /** Called by Activity lifecycle — delegates to RelayLifecycleManager. */
    fun onAppPause() {
        Log.d("RLC", "[Startup] onAppPause — feedType=${feedSub.feedType.value} connectedCount=${relayPool.connectedCount.value}")
        notifRepo.appIsActive = false
        dmRepo.appIsActive = false
        lifecycleManager.onAppPause()
    }

    /** Called by Activity lifecycle — delegates to RelayLifecycleManager. */
    fun onAppResume(pausedMs: Long) {
        Log.d("RLC", "[Startup] onAppResume — paused ${pausedMs/1000}s, feedType=${feedSub.feedType.value} connectedCount=${relayPool.connectedCount.value}")
        notifRepo.appIsActive = true
        dmRepo.appIsActive = true
        lifecycleManager.onAppResume(pausedMs)
        (getSigner() as? com.wisp.app.nostr.Nip46Signer)?.onAppResume(pausedMs)
    }

    fun refreshDmsAndNotifications() {
        val pk = getUserPubkey() ?: return
        subscribeDmsAndNotifications(pk)
    }

    /**
     * Re-fetch self-data (NIP-51 lists, follow list, relay lists, etc.) in the background.
     * Called after a long pause (force reconnect) to ensure lists like bookmarks, hashtag
     * sets, and media servers are refreshed — they are not re-fetched by subscribeDmsAndNotifications.
     */
    fun refreshSelfData() {
        scope.launch {
            try {
                subscribeSelfData()
            } catch (e: Exception) {
                Log.e("StartupCoord", "refreshSelfData failed", e)
            }
        }
    }

    fun refreshRelays() {
        relayPool.updateBlockedUrls(keyRepo.getBlockedRelays())
        val relays = keyRepo.getRelays()
        relayPool.setPinnedRelays(relays.map { it.url }.toSet())
        relayPool.updateRelays(relays)
        val dmRelays = keyRepo.getDmRelays()
        relayPool.updateDmRelays(dmRelays)
        relayPool.updateLocalRelay(keyRepo.getLocalRelay(), getUserPubkey())
        // Relay settings changed: re-open subs on the new relays without wiping the feed.
        feedSub.subscribeFeed(refresh = false)
    }
}
