package com.wisp.app.repo

import android.util.Log
import android.util.LruCache
import com.wisp.app.nostr.Nip09
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip22
import com.wisp.app.nostr.Nip30
import com.wisp.app.nostr.Bolt11
import com.wisp.app.nostr.Nip57
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.nostr.Nip69
import com.wisp.app.nostr.Nip88
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrEvent.Companion.fromJson
import com.wisp.app.nostr.ProfileData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.wisp.app.db.EventPersistence
import java.util.concurrent.ConcurrentHashMap

private const val ADDRESS_INDEX_CAPACITY = 512

data class ZapDetail(
    val pubkey: String,
    val sats: Long,
    val message: String,
    val isPrivate: Boolean = false,
    val receiptEventId: String? = null,
    val blockHeight: Long? = null
)

class EventRepository(val profileRepo: ProfileRepository? = null, val muteRepo: MuteRepository? = null, val relayHintStore: RelayHintStore? = null) {
    private val _notePublisher = MutableStateFlow<NotePublisher?>(null)
    val notePublisherState: StateFlow<NotePublisher?> = _notePublisher
    var notePublisher: NotePublisher?
        get() = _notePublisher.value
        set(value) { _notePublisher.value = value }

    var metadataFetcher: MetadataFetcher? = null
    var deletedEventsRepo: DeletedEventsRepository? = null
    var currentUserPubkey: String? = null
    var eventPersistence: EventPersistence? = null
    var contactRepo: ContactRepository? = null
    var safetyPrefs: SafetyPreferences? = null
    var extendedNetworkRepo: ExtendedNetworkRepository? = null
    var spamClassifier: com.wisp.app.ml.NSpamClassifier? = null
    var spamAuthorCache: SpamAuthorCache? = null
    @Volatile var relayFeedWotOnly: Boolean = false
    /** Late-bound for DIP-03 private zap decryption (recipient + self-attribution). */
    var keyRepo: KeyRepository? = null
    private val eventCache = ConcurrentHashMap<String, NostrEvent>()
    // Insertion-ordered (not access-ordered, so reads never mutate) and capped: live-stream/
    // emoji-pack spam (kinds 10k/30k) would otherwise grow this forever on long sessions.
    // Evicted addresses still resolve via the eventCache fallback in addressSnapshot().
    // addressIdIndex maps event id -> address for O(1) removal. Guarded by `addressIndexLock`,
    // NOT the repository monitor: snapshot callbacks run while holding observation locks, and
    // taking the repo monitor there deadlocks against ingest paths that hold it (R3-1 AB-BA).
    private val addressIndexLock = Any()
    private val addressIdIndex = HashMap<String, String>()
    private val addressIndex = object : LinkedHashMap<String, NostrEvent>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, NostrEvent>): Boolean {
            if (size <= ADDRESS_INDEX_CAPACITY) return false
            addressIdIndex.remove(eldest.value.id)
            return true
        }
    }
    private val pendingAvailabilityIds = mutableSetOf<String>()
    private val pendingAvailabilityAddresses = mutableSetOf<String>()
    private val eventObservations = KeyedObservation<String, NostrEvent?>(Any(), ::peekEvent)
    private val rawEventObservations = KeyedObservation<String, NostrEvent?>(Any(), ::peekRawEvent)
    private val addressObservations = KeyedObservation<String, NostrEvent?>(Any(), ::addressSnapshot)
    private val userStatusObservations = KeyedObservation<String, String?>(Any(), ::getUserStatus)
    private val pendingZapReceiptsByRecipient = ConcurrentHashMap<String, MutableList<NostrEvent>>()
    @Volatile var showRepliesInFeed: Boolean = false
    @Volatile private var closed = false
    private val seenEventIds = ConcurrentHashMap.newKeySet<String>()  // thread-safe dedup that doesn't evict

    // NIP-17 private events: event IDs (= rumor IDs) of any rumor we materialised from a gift wrap
    // (kind 1 private replies and kind 7 private reactions today). Screens read this to show a lock
    // indicator and to route follow-on actions (e.g. zaps) through the private pipeline.
    private val privateEventIds = ConcurrentHashMap.newKeySet<String>()
    private val forYouEventSources = ConcurrentHashMap<String, MutableSet<ForYouSource>>()
    private val spamSeenContentAuthors = ConcurrentHashMap<String, MutableSet<String>>()
    @Volatile var favoritesMemberProvider: (() -> Set<String>)? = null

    fun markPrivate(eventId: String) { privateEventIds.add(eventId) }
    fun isPrivate(eventId: String): Boolean = eventId in privateEventIds

    fun tagForYouSource(eventId: String, source: ForYouSource) {
        val set = forYouEventSources.getOrPut(eventId) {
            java.util.Collections.synchronizedSet(java.util.EnumSet.noneOf(ForYouSource::class.java))
        }
        set.add(source)
    }

    fun getForYouSources(eventId: String): Set<ForYouSource> {
        val set = forYouEventSources[eventId] ?: return emptySet()
        return synchronized(set) { set.toSet() }
    }

    fun filterForYouBySources(
        events: List<NostrEvent>,
        enabledSources: Set<ForYouSource>,
        userPubkey: String?
    ): List<NostrEvent> {
        if (enabledSources.size == ForYouSource.entries.size) return events
        val favoriteMembers = favoritesMemberProvider?.invoke().orEmpty()
        return events.filter { ev ->
            if (userPubkey != null && ev.pubkey == userPubkey) return@filter true
            if (ForYouSource.FAVORITES in enabledSources && ev.pubkey in favoriteMembers) {
                return@filter true
            }
            val tagged = getForYouSources(ev.id)
            if (tagged.isNotEmpty()) {
                tagged.any { it in enabledSources }
            } else {
                when {
                    contactRepo?.isFollowing(ev.pubkey) == true -> ForYouSource.FOLLOWS in enabledSources
                    getRepostCount(ev.id) > 0 -> ForYouSource.REPOSTS in enabledSources
                    else -> ForYouSource.HASHTAGS in enabledSources || ForYouSource.TRENDING in enabledSources
                }
            }
        }
    }

    /** Emits event IDs that were removed (e.g. via NIP-09 deletion). Screens like ThreadScreen
     *  observe this to prune their local state when a deletion arrives on any subscription. */
    private val _removedEvents = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val removedEvents: SharedFlow<String> = _removedEvents

    // NIP-38: user status cache (pubkey -> status content + timestamp for dedup)
    private val userStatusCache = ConcurrentHashMap<String, String>()
    private val userStatusTimestamps = ConcurrentHashMap<String, Long>()
    private val _statusVersion = MutableStateFlow(0)
    val statusVersion: StateFlow<Int> = _statusVersion

    fun getUserStatus(pubkey: String): String? = userStatusCache[pubkey]

    /** Optimistically update status in local cache before relay confirmation. */
    fun setUserStatus(pubkey: String, status: String?) {
        if (status.isNullOrBlank()) userStatusCache.remove(pubkey)
        else userStatusCache[pubkey] = status
        // Advance the timestamp so relay re-fetches of older events can't overwrite this
        userStatusTimestamps[pubkey] = System.currentTimeMillis() / 1000
        // Wake statusFlow collectors immediately for optimistic own-status edits (R3-8).
        userStatusObservations.publish(pubkey)
        _statusVersion.value++
    }

    /** NIP-38: process a kind 30315 user status event. Only caches "general" statuses. */
    private fun processUserStatus(event: NostrEvent) {
        val dTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)
        if (dTag != "general") return

        // Only update if this event is newer than what we have (addressable events replace by d-tag)
        val existingTimestamp = userStatusTimestamps[event.pubkey]
        if (existingTimestamp != null && event.created_at < existingTimestamp) return

        val expiration = event.tags.firstOrNull { it.size >= 2 && it[0] == "expiration" }?.get(1)?.toLongOrNull()
        val now = System.currentTimeMillis() / 1000
        if (expiration != null && expiration < now) {
            userStatusCache.remove(event.pubkey)
        } else if (event.content.isNotBlank()) {
            userStatusCache[event.pubkey] = event.content
        } else {
            userStatusCache.remove(event.pubkey)
        }
        userStatusTimestamps[event.pubkey] = event.created_at
        userStatusObservations.publish(event.pubkey)
        _statusVersion.value++
    }

    /** Per-pubkey NIP-38 user status stream (avoids global statusVersion recomposition storms). */
    fun statusFlow(pubkey: String): Flow<String?> = userStatusObservations.observe(pubkey)

    fun applyShowRepliesInFeed(enabled: Boolean) {
        if (showRepliesInFeed == enabled) return
        showRepliesInFeed = enabled
        resetFeedDisplay()
        rebuildFeedFromCache()
    }

    private val feedList = mutableListOf<NostrEvent>()
    private val feedIds = HashSet<String>()  // O(1) dedup that doesn't evict like LruCache

    // Filtered view of feedList with the active author/kind filter applied, maintained
    // incrementally so publishing the feed never re-filters the whole master list per insert.
    // Always guarded by the feedList monitor (synchronized(feedList)) — never observed out of sync.
    private val filteredFeed = mutableListOf<NostrEvent>()
    private val filteredFeedIds = HashSet<String>()

    // Post-EOSE incoming feed notes newer than newNotesCutoff are buffered here until the user
    // taps the "New notes" pill or refreshes, preventing mid-scroll list jumps and autoplay churn.
    private val pendingFeedList = mutableListOf<NostrEvent>()
    private val pendingFeedIds = HashSet<String>()

    // Bounded O(1) per-author recent note ring buffer (max 10 kind:1/1111 notes per author)
    // so spam feature extraction never scans eventCache.values on every incoming note.
    private val authorRecentNotes = ConcurrentHashMap<String, ArrayDeque<NostrEvent>>()

    private fun recordAuthorRecentNote(event: NostrEvent) {
        if (event.kind != 1 && event.kind != Nip22.KIND_COMMENT) return
        val deque = authorRecentNotes.getOrPut(event.pubkey) { ArrayDeque(12) }
        synchronized(deque) {
            if (deque.any { it.id == event.id }) return
            deque.addFirst(event)
            while (deque.size > 10) deque.removeLast()
        }
    }

    private fun getRecentAuthorNotesFast(pubkey: String): List<NostrEvent> {
        val deque = authorRecentNotes[pubkey] ?: return emptyList()
        return synchronized(deque) { deque.toList() }
    }

    private val _feed = MutableStateFlow<List<NostrEvent>>(emptyList())
    val feed: StateFlow<List<NostrEvent>> = _feed

    // Isolated relay feed state — completely separate from the main feed pipeline
    private val relayFeedList = mutableListOf<NostrEvent>()
    private val relayFeedIds = HashSet<String>()
    private val trendingAuthorCounts = HashMap<String, Int>()
    private val _relayFeed = MutableStateFlow<List<NostrEvent>>(emptyList())
    val relayFeed: StateFlow<List<NostrEvent>> = _relayFeed

    // Author filter: null = show all, non-null = only show events from these pubkeys
    private val _authorFilter = MutableStateFlow<Set<String>?>(null)

    private val _newNoteCount = MutableStateFlow(0)
    val newNoteCount: StateFlow<Int> = _newNoteCount
    var countNewNotes = false
    private var newNotesCutoff: Long = Long.MAX_VALUE

    private val _profileVersion = MutableStateFlow(0)
    val profileVersion: StateFlow<Int> = _profileVersion

    private val _quotedEventVersion = MutableStateFlow(0)
    val quotedEventVersion: StateFlow<Int> = _quotedEventVersion

    private val _eventCacheVersion = MutableStateFlow(0)
    val eventCacheVersion: StateFlow<Int> = _eventCacheVersion

    /** Bumped whenever mute/block/WoT/spam filter rules change so shielded cards re-evaluate. */
    private val _filterStateVersion = MutableStateFlow(0)
    val filterStateVersion: StateFlow<Int> = _filterStateVersion

    // Reply count tracking
    private val replyCounts = LruCache<String, Int>(15000)
    private val _replyCountVersion = MutableStateFlow(0)
    val replyCountVersion: StateFlow<Int> = _replyCountVersion

    // Zap tracking
    private val zapSats = LruCache<String, Long>(15000)
    private val _zapVersion = MutableStateFlow(0)
    val zapVersion: StateFlow<Int> = _zapVersion

    // Per-note Scruple eCash tip tracking (kind:9322)
    private val scrupleTipGrains = LruCache<String, Long>(15000)
    private val userScrupleTippedIds = ConcurrentHashMap.newKeySet<String>()
    private val countedScrupleTipIds = ConcurrentHashMap.newKeySet<String>()

    // Relay provenance tracking: eventId -> set of relay URLs
    private val eventRelays = LruCache<String, MutableSet<String>>(15000)
    private val _relaySourceVersion = MutableStateFlow(0)
    val relaySourceVersion: StateFlow<Int> = _relaySourceVersion

    // Repost tracking: distinct reposters for avatars, plus every repost event for
    // accurate counts and NIP-09 undo. Keys are the embedded/original event IDs.
    private val repostAuthors = LruCache<String, MutableSet<String>>(15000)
    private data class RepostRecord(val author: String, val createdAt: Long, val blockHeight: Long? = null)
    private val repostEvents = LruCache<String, ConcurrentHashMap<String, RepostRecord>>(15000)
    // Reverse index lets a kind-5 deletion remove the repost from its target's counters.
    private val repostTargetsByEventId = LruCache<String, String>(30000)
    // Feed sort time override: eventId -> effective sort timestamp (e.g. repost time)
    private val feedSortTime = LruCache<String, Long>(15000)
    // Track which events the current user has reposted: eventId -> true
    private val userReposts = LruCache<String, Boolean>(15000)
    private val _repostVersion = MutableStateFlow(0)
    val repostVersion: StateFlow<Int> = _repostVersion

    // Reaction tracking: eventId -> map of emoji -> count
    private val reactionCounts = LruCache<String, ConcurrentHashMap<String, Int>>(15000)
    // Track which events the current user has reacted to: "eventId:pubkey" -> (emoji -> reactionEventId)
    private val userReactions = LruCache<String, ConcurrentHashMap<String, String>>(15000)
    private val _reactionVersion = MutableStateFlow(0)
    val reactionVersion: StateFlow<Int> = _reactionVersion
    // Per-target-event dedup sets — evict with the same lifecycle as their count caches
    private val countedReactionIds = LruCache<String, MutableSet<String>>(15000)
    private val countedZapIds = LruCache<String, MutableSet<String>>(15000)
    // Reply dedup: parentEventId -> set of counted reply event IDs (LRU so it evicts with replyCounts)
    private val countedReplyIds = LruCache<String, MutableSet<String>>(15000)
    // Reply index: rootEventId -> set of reply event IDs (for thread cache seeding)
    private val rootReplyIds = ConcurrentHashMap<String, MutableSet<String>>()

    // Detailed reaction tracking: eventId -> (emoji -> list of reactor pubkeys)
    private val reactionDetails = LruCache<String, ConcurrentHashMap<String, MutableList<String>>>(15000)
    // Custom emoji URL tracking for reactions: target eventId -> (":shortcode:" -> url)
    private val reactionEmojiUrls = LruCache<String, ConcurrentHashMap<String, String>>(15000)

    // Detailed zap tracking: eventId -> synchronized list of ZapDetail
    private val zapDetails = LruCache<String, MutableList<ZapDetail>>(15000)
    // Track which events the current user has zapped: eventId -> true
    private val userZaps = LruCache<String, Boolean>(15000)
    // Events where we optimistically added the user's own zap (to avoid double-counting receipts)
    private val optimisticZaps = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    // Poll vote tracking: pollId -> (optionId -> count)
    private val pollVoteCounts = LruCache<String, ConcurrentHashMap<String, Int>>(15000)
    // pollId -> (voterPubkey -> (timestamp, optionIds)) for one-vote-per-pubkey enforcement
    private val pollVoters = LruCache<String, ConcurrentHashMap<String, Pair<Long, List<String>>>>(15000)
    // pollId -> selected option IDs for current user
    private val userPollVotes = LruCache<String, List<String>>(15000)
    private val _pollVoteVersion = MutableStateFlow(0)
    val pollVoteVersion: StateFlow<Int> = _pollVoteVersion

    // Zap poll vote tracking (kind 6969): tallied by sats, not vote count
    // pollId -> (optionIndex -> total sats)
    private val zapPollSatsCounts = LruCache<String, ConcurrentHashMap<Int, Long>>(5000)
    // pollId -> (voterPubkey -> (timestamp, optionIndex)) for one-vote-per-pubkey
    private val zapPollVoters = LruCache<String, ConcurrentHashMap<String, Pair<Long, Int>>>(5000)
    // pollId -> option index the current user voted for
    private val zapPollUserVotes = LruCache<String, Int>(5000)

    // Activity tracking: pubkey -> last seen timestamp (ms) — used for "online now" liveness
    private val recentlySeenPubkeys = ConcurrentHashMap<String, Long>()
    private val _onlinePubkeys = MutableStateFlow<List<String>>(emptyList())
    val onlinePubkeys: StateFlow<List<String>> = _onlinePubkeys

    // Fine-grained per-event engagement versions. Feed items collect their own event's
    // version so a reaction/zap/reply/repost on one post no longer recomposes every
    // visible card. Flushed in the same 50ms window as the global category counters —
    // only events actually touched by the window are bumped.
    @Volatile private var observationVersion = 1
    private val eventVersionFlows = KeyedObservation<String, Int>(Any()) { observationVersion }
    private val pendingEventVersionIds = ConcurrentHashMap.newKeySet<String>()
    private val profileVersionFlows = KeyedObservation<String, Int>(Any()) { observationVersion }
    private val pendingProfileVersionKeys = ConcurrentHashMap.newKeySet<String>()

    fun currentObservationVersion(): Int = observationVersion

    /** Collector-owned invalidation Flow; Compose: collectAsState(initial = currentObservationVersion()). Emits on registration. */
    fun engagementVersion(eventId: String): Flow<Int> = eventVersionFlows.observe(eventId)

    /** Collector-owned invalidation Flow; Compose: collectAsState(initial = 0). Emits on registration. */
    fun profileVersionFor(pubkey: String): Flow<Int> = profileVersionFlows.observe(pubkey)

    private fun addressKey(kind: Int, author: String, dTag: String) = "$kind:$author:$dTag"

    /** Address key for replaceable and parameterized-replaceable events, otherwise null. */
    private fun addressableKey(event: NostrEvent): String? {
        if (event.kind !in 10000..19999 && event.kind !in 30000..39999) return null
        val dTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: ""
        return addressKey(event.kind, event.pubkey, dTag)
    }

    /** Visibility filter shared by all observation snapshots (no disk I/O). */
    private fun isVisible(event: NostrEvent): Boolean {
        if (muteRepo?.isBlocked(event.pubkey) == true) return false
        if (deletedEventsRepo?.isDeleted(event.id) == true) return false
        return true
    }

    /** Memory-only lookup — safe to call from composition (never touches ObjectBox). */
    fun peekEvent(id: String): NostrEvent? = eventCache[id]?.takeIf(::isVisible)

    /** Raw memory lookup bypassing block/mute visibility so QuotedNote can render a reveal shield instead of spinning forever. */
    fun peekRawEvent(id: String): NostrEvent? =
        eventCache[id]?.takeIf { deletedEventsRepo?.isDeleted(it.id) != true }

    enum class FilteredContentReason { BLOCKED, MUTED, WOT, SPAM }

    /** True if [pubkey] is trusted enough to surface a reposted filtered note behind a tap-to-reveal shield. */
    fun isTrustedReposter(pubkey: String): Boolean {
        if (pubkey == currentUserPubkey) return true
        if (contactRepo?.isFollowing(pubkey) == true) return true
        val filter = _authorFilter.value
        if (filter != null) return pubkey in filter
        val netRepo = extendedNetworkRepo
        return netRepo != null && netRepo.hasCachedNetwork() && netRepo.isInQualifiedNetwork(pubkey)
    }

    /** True if any recorded reposter of [eventId] is a trusted reposter. */
    fun isTrustedReposterPresent(eventId: String): Boolean {
        val authors = repostAuthors.get(eventId) ?: return false
        return authors.any { isTrustedReposter(it) }
    }

    /**
     * Returns the moderation/filter reason for [event], or null if it should display normally.
     * Fast-path safe for UI composition: uses cached spam verdicts + deterministic rules
     * without running synchronous ML inference on the main thread.
     */
    fun getContentFilterReason(event: NostrEvent): FilteredContentReason? {
        if (event.pubkey == currentUserPubkey) return null
        if (muteRepo?.isBlocked(event.pubkey) == true) return FilteredContentReason.BLOCKED
        if (muteRepo?.isEventMuted(event) == true) return FilteredContentReason.MUTED
        if (isWotFiltered(event.pubkey, event.kind)) return FilteredContentReason.WOT
        if ((event.kind == 1 || event.kind == 20 || event.kind == 21 || event.kind == 22 ||
                event.kind == 30023 || event.kind == Nip88.KIND_POLL || event.kind == Nip69.KIND_ZAP_POLL) &&
            isFeedAuthorSpamFilteredFast(event)
        ) return FilteredContentReason.SPAM
        return null
    }

    /** Non-blocking spam check for UI composition (deterministic heuristics + cached ML score only). */
    private fun isFeedAuthorSpamFilteredFast(event: NostrEvent, threshold: Float = 0.7f): Boolean {
        if (safetyPrefs?.spamFilterEnabled?.value != true) return false
        if (event.pubkey == currentUserPubkey) return false
        if (contactRepo?.isFollowing(event.pubkey) == true) return false
        if (safetyPrefs?.isSpamSafelisted(event.pubkey) == true) return false
        val deterministic = com.wisp.app.ml.DeterministicSpamFilter.evaluate(
            event = event,
            myPubkey = currentUserPubkey,
            isFollowing = { contactRepo?.isFollowing(it) == true },
            seenContentAuthors = spamSeenContentAuthors
        )
        if (deterministic.isSpam) return true
        val cached = spamAuthorCache?.get(event.pubkey, 0) ?: return false
        return cached >= threshold
    }

    /**
     * Reactive event observation. Emits the current cached state immediately (null when
     * absent), then again whenever the event arrives or is removed. Callers pair this with
     * requestQuotedEvent()/requestOwnEvent() to fetch misses — arrival wakes the observers.
     */
    fun observeEvent(id: String): Flow<NostrEvent?> = eventObservations.observe(id)

    /** Reactive raw-event observation bypassing block/mute visibility (for QuotedNote shields). */
    fun observeRawEvent(id: String): Flow<NostrEvent?> = rawEventObservations.observe(id)

    /** Reactive addressable-event observation keyed by kind:author:d-tag. */
    fun observeAddressableEvent(kind: Int, author: String, dTag: String): Flow<NostrEvent?> =
        addressObservations.observe(addressKey(kind, author, dTag))

    /** Newest visible event for [key] from the capped O(1) index (never scans eventCache under lock). */
    private fun addressSnapshot(key: String): NostrEvent? {
        return synchronized(addressIndexLock) { addressIndex[key] }?.takeIf(::isVisible)
    }

    /** Index the newest event per address (capped) and wake collectors. */
    private fun trackIncoming(event: NostrEvent) {
        var dirty = false
        synchronized(this) {
            if (eventObservations.hasCollectors(event.id) || rawEventObservations.hasCollectors(event.id)) {
                pendingAvailabilityIds.add(event.id)
                dirty = true
            }
            val key = addressableKey(event)
            if (key != null) {
                var wakeAddress = false
                synchronized(addressIndexLock) {
                    val existing = addressIndex[key]
                    if (existing == null || existing.created_at <= event.created_at) {
                        if (existing != null && existing.id != event.id) addressIdIndex.remove(existing.id)
                        addressIndex[key] = event
                        addressIdIndex[event.id] = key
                        wakeAddress = existing?.id != event.id
                    }
                }
                // Observation-lock acquisition stays OUTSIDE addressIndexLock so the lock chain
                // stays strictly one-way: this → observation locks → addressIndexLock.
                if (wakeAddress && addressObservations.hasCollectors(key)) {
                    pendingAvailabilityAddresses.add(key)
                    dirty = true
                }
            }
        }
        if (dirty) versionDirty.trySend(Unit)
    }

    /** Publish pending event/address availability updates. Must be called under `this` lock. */
    private fun publishAvailability() {
        if (pendingAvailabilityIds.isNotEmpty()) {
            val drained = pendingAvailabilityIds.toSet()
            pendingAvailabilityIds.clear()
            for (id in drained) {
                eventObservations.publish(id)
                rawEventObservations.publish(id)
            }
        }
        if (pendingAvailabilityAddresses.isNotEmpty()) {
            val drained = pendingAvailabilityAddresses.toSet()
            pendingAvailabilityAddresses.clear()
            for (key in drained) addressObservations.publish(key)
        }
    }

    /** Publish current (post-change) snapshots to all availability observers. */
    private fun republishAvailability() = synchronized(this) {
        eventObservations.publishAll()
        rawEventObservations.publishAll()
        addressObservations.publishAll()
        userStatusObservations.publishAll()
    }

    /** Cancel internal emission jobs and complete all observation Flows. */
    fun shutdown() {
        if (closed) return
        closed = true
        scope.cancel()
        eventObservations.close()
        rawEventObservations.close()
        addressObservations.close()
        userStatusObservations.close()
        eventVersionFlows.close()
        profileVersionFlows.close()
    }

    private fun markEventVersionDirty(eventId: String) {
        pendingEventVersionIds.add(eventId)
        versionDirty.trySend(Unit)
    }

    private fun markProfileVersionDirty(pubkey: String) {
        pendingProfileVersionKeys.add(pubkey)
        versionDirty.trySend(Unit)
    }

    // Debouncing: coalesce rapid-fire feed list and version updates
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val feedDirty = Channel<Unit>(Channel.CONFLATED)
    private val feedInserted = Channel<Unit>(Channel.CONFLATED)
    private val relayFeedInserted = Channel<Unit>(Channel.CONFLATED)
    private val versionDirty = Channel<Unit>(Channel.CONFLATED)
    private val onlineDirty = Channel<Unit>(Channel.CONFLATED)

    init {
        // Emit feed updates when new events are inserted. Uses a conflated channel so
        // rapid-fire inserts from multiple relays coalesce into a single emission after
        // a brief 50ms settle window — 5x faster than the previous 250ms polling loop
        // while still batching concurrent inserts.
        scope.launch {
            for (signal in feedInserted) {
                delay(50)  // settle window: coalesce concurrent inserts
                publishFeed()
            }
        }
        // Relay feed emission — same 50ms settle pattern but for isolated relay feed
        scope.launch {
            for (signal in relayFeedInserted) {
                delay(50)
                synchronized(this@EventRepository) {
                    synchronized(relayFeedList) { _relayFeed.value = relayFeedList.toList() }
                }
            }
        }
        // Immediate emission channel — used for explicit flushes (purge, filter change, etc.)
        scope.launch {
            for (signal in feedDirty) {
                publishFeed()
            }
        }
        // Debounce version counter emissions — coalesce into one bump per 50ms window
        scope.launch {
            var pendingProfile = false
            var pendingReaction = false
            var pendingReplyCount = false
            var pendingZap = false
            var pendingRepost = false
            var pendingRelaySource = false
            var pendingPollVote = false
            for (signal in versionDirty) {
                // Drain all pending flags and wait for a quiet period
                delay(50)
                synchronized(this@EventRepository) {
                if (pendingProfile || profileDirty) { _profileVersion.value++; profileDirty = false }
                if (pendingReaction || reactionDirty) { _reactionVersion.value++; reactionDirty = false }
                if (pendingReplyCount || replyCountDirtyFlag) { _replyCountVersion.value++; replyCountDirtyFlag = false }
                if (pendingZap || zapDirty) { _zapVersion.value++; zapDirty = false }
                if (pendingRepost || repostDirty) { _repostVersion.value++; repostDirty = false }
                if (pendingRelaySource || relaySourceDirtyFlag) { _relaySourceVersion.value++; relaySourceDirtyFlag = false }
                if (pendingPollVote || pollVoteDirty) { _pollVoteVersion.value++; pollVoteDirty = false }
                pendingProfile = false
                pendingReaction = false
                pendingReplyCount = false
                pendingZap = false
                pendingRepost = false
                pendingRelaySource = false
                pendingPollVote = false
                // Per-event engagement versions — bump only the events touched in this window
                if (pendingEventVersionIds.isNotEmpty()) {
                    val drained = pendingEventVersionIds.toSet()
                    pendingEventVersionIds.removeAll(drained)
                    observationVersion++
                    for (id in drained) eventVersionFlows.publish(id)
                }
                if (pendingProfileVersionKeys.isNotEmpty()) {
                    val drained = pendingProfileVersionKeys.toSet()
                    pendingProfileVersionKeys.removeAll(drained)
                    observationVersion++
                    for (pk in drained) profileVersionFlows.publish(pk)
                }
                publishAvailability()
                }
            }
        }
        // Online users: debounce updates triggered by new events
        scope.launch {
            for (signal in onlineDirty) {
                delay(50)
                val cutoff = System.currentTimeMillis() - 10 * 60 * 1000L
                _onlinePubkeys.value = recentlySeenPubkeys
                    .filter { it.value >= cutoff }
                    .keys.toList()
            }
        }
        // Periodic tick: prune authors whose 10-min window has expired even if no new events arrive
        scope.launch {
            while (true) {
                delay(60_000)
                val cutoff = System.currentTimeMillis() - 10 * 60 * 1000L
                recentlySeenPubkeys.entries.removeIf { it.value < cutoff }
                _onlinePubkeys.value = recentlySeenPubkeys
                    .filter { it.value >= cutoff }
                    .keys.toList()
            }
        }
    }

    @Volatile private var profileDirty = false
    @Volatile private var reactionDirty = false
    @Volatile private var replyCountDirtyFlag = false
    @Volatile private var zapDirty = false
    @Volatile private var repostDirty = false
    @Volatile private var relaySourceDirtyFlag = false
    @Volatile private var pollVoteDirty = false

    private val WOT_EXEMPT_KINDS = intArrayOf(0, 3, 4, 10002, 10050, 1059, 13, 14)

    fun isWotFiltered(pubkey: String, kind: Int): Boolean =
        isWotFilteredWithFlag(safetyPrefs?.wotFilterEnabled?.value == true, pubkey, kind)

    fun isNotificationWotFiltered(pubkey: String, kind: Int): Boolean =
        isWotFilteredWithFlag(safetyPrefs?.wotFilterNotificationsEnabled?.value == true, pubkey, kind)

    private fun isWotFilteredWithFlag(enabled: Boolean, pubkey: String, kind: Int): Boolean {
        if (!enabled) return false
        val netRepo = extendedNetworkRepo ?: return false
        // Only a missing cache fails open; a stale cache still filters using its
        // qualified set as a best-effort approximation (isNetworkReady would
        // silently disable filtering for 24h+ old graphs and >10% follow drift).
        if (!netRepo.hasCachedNetwork()) return false
        if (kind in WOT_EXEMPT_KINDS) return false
        if (pubkey == currentUserPubkey) return false
        return !netRepo.isInQualifiedNetwork(pubkey)
    }

    fun addEvent(event: NostrEvent) {
        if (event.kind == Nip88.KIND_POLL_RESPONSE) {
            val isNew = event.id !in seenEventIds
            Log.d("POLL", "[EventRepo] addEvent kind=1018 id=${event.id.take(12)} isNew=$isNew pubkey=${event.pubkey.take(8)}")
        }
        if (event.kind in intArrayOf(20, 21, 22)) {
            Log.d("GALLERY", "[EventRepo] addEvent kind=${event.kind} id=${event.id.take(12)} pubkey=${event.pubkey.take(8)} alreadySeen=${event.id in seenEventIds}")
        }
        if (event.id in seenEventIds) {
            // A kind-6/16 repost may have entered seenEventIds through cacheEvent() or
            // another profile path before reaching this pipeline. Reconcile its
            // metadata even when the event itself is already deduplicated.
            if (event.kind == 6 || event.kind == 16) recordRepostIfEligible(event)
            return  // atomic dedup across all relay threads
        }
        if (event.created_at > System.currentTimeMillis() / 1000 + 30) return  // reject future-dated notes (30s grace for clock skew)
        if (muteRepo?.isBlocked(event.pubkey) == true) return
        if ((event.kind == 1 || event.kind == Nip22.KIND_COMMENT || event.kind == 30023 || event.kind == 20 || event.kind == 21 || event.kind == 22 || event.kind == Nip88.KIND_POLL || event.kind == Nip69.KIND_ZAP_POLL) && muteRepo?.isEventMuted(event) == true) return
        if (event.kind == 1 || event.kind == Nip22.KIND_COMMENT) {
            // NIP-22 replies-to-comments reference the thread root only via
            // uppercase E scope — prefer it over the lowercase-e parent.
            val threadRoot = Nip22.getRootScopeId(event) ?: Nip10.getRootId(event) ?: Nip10.getReplyTarget(event) ?: event.id
            if (muteRepo?.isThreadMuted(threadRoot) == true) return
        }
        if (deletedEventsRepo?.isDeleted(event.id) == true) return
        if (isWotFiltered(event.pubkey, event.kind)) return
        if ((event.kind == 1 || event.kind == 20 || event.kind == 21 || event.kind == 22 ||
            event.kind == 30023 || event.kind == Nip88.KIND_POLL || event.kind == Nip69.KIND_ZAP_POLL) &&
            isFeedAuthorSpamFiltered(event)
        ) return
        if (!seenEventIds.add(event.id)) {
            if (event.kind == 6 || event.kind == 16) recordRepostIfEligible(event)
            return
        }
        // Track liveness: only count followed authors with recent active-content kinds,
        // so historical fetches, profile metadata, and strangers don't inflate the online count.
        if (event.kind == 1 || event.kind == 6 || event.kind == 7 || event.kind == Nip22.KIND_COMMENT || event.kind == 30023 || event.kind == 20 || event.kind == 21 || event.kind == 22) {
            val eventTimeMs = event.created_at * 1000L
            val cutoff = System.currentTimeMillis() - 10 * 60 * 1000L
            if (eventTimeMs >= cutoff && (contactRepo?.isFollowing(event.pubkey) == true || event.pubkey == currentUserPubkey)) {
                recentlySeenPubkeys.merge(event.pubkey, eventTimeMs) { existing, new -> maxOf(existing, new) }
                onlineDirty.trySend(Unit)
            }
        }
        // Engagement events (reactions, reposts) are only needed for their
        // side effects (counts, details, etc.) — skip eventCache to avoid evicting the
        // kind 0/1 events that screens actually navigate to.
        // Zap receipts (9735) are cached for the zap inspector debug feature.
        if (event.kind != 7 && event.kind != 6 && event.kind != 16 && event.kind != Nip88.KIND_POLL_RESPONSE) {
            eventCache[event.id] = event
            trackIncoming(event)
            recordAuthorRecentNote(event)
        }
        eventPersistence?.persistEvent(event)
        relayHintStore?.extractHintsFromTags(event)

        when (event.kind) {
            0 -> {
                val updated = profileRepo?.updateFromEvent(event)
                if (updated != null) {
                    profileDirty = true
                    markProfileVersionDirty(event.pubkey)
                    updateAccountRegistryIfKnownAccount(event.pubkey, updated)
                    drainPendingZapReceiptsFor(event.pubkey)
                }
            }
            1 -> {
                // Respect user's Feed Replies setting (default off).
                val isReply = Nip10.isReply(event)
                if (!isReply || showRepliesInFeed) {
                    if (event.pubkey == currentUserPubkey || contactRepo?.isFollowing(event.pubkey) == true) {
                        tagForYouSource(event.id, ForYouSource.FOLLOWS)
                    }
                    binaryInsert(event, fromFeed = true)
                }
            }
            Nip22.KIND_COMMENT -> {
                // NIP-22 comments never appear in feeds — cached only, rendered in
                // thread/article views and counted as replies.
            }
            30023 -> {
                if (event.pubkey == currentUserPubkey || contactRepo?.isFollowing(event.pubkey) == true) {
                    tagForYouSource(event.id, ForYouSource.FOLLOWS)
                }
                binaryInsert(event, fromFeed = true)
            }
            20, 21, 22 -> {
                Log.d("GALLERY", "[EventRepo] routing kind ${event.kind} to binaryInsert id=${event.id.take(12)}")
                if (event.pubkey == currentUserPubkey || contactRepo?.isFollowing(event.pubkey) == true) {
                    tagForYouSource(event.id, ForYouSource.FOLLOWS)
                }
                binaryInsert(event, fromFeed = true)
            }
            6, 16 -> {
                // Repost (NIP-18 kind:6 / generic kind:16): reconcile metadata, then insert its embedded event into the feed.
                val inner = recordRepostIfEligible(event) ?: return
                if (event.content.isNotBlank()) {
                    try {
                        val isReply = Nip10.isReply(inner)
                        // Reposts from trusted authors (followed, own, active filter, or WoT)
                        // surface the embedded note in the feed — if the inner note is blocked,
                        // muted, out-of-WoT, or spam, PostCard renders a tap-to-reveal shield
                        // under the trusted reposter header rather than silently dropping it.
                        val filter = _authorFilter.value
                        val reposterIsTrusted = isTrustedReposter(event.pubkey)
                        val innerWasNew = seenEventIds.add(inner.id)
                        if (innerWasNew) {
                            eventCache[inner.id] = inner
                            trackIncoming(inner)
                        }
                        if (!isReply || showRepliesInFeed) {
                            val wasVisibleInFiltered = synchronized(feedList) { inner.id in filteredFeedIds }
                            val alreadyInFeed = synchronized(feedList) { inner.id in feedIds }
                            if (reposterIsTrusted) {
                                val previousSortTime = feedSortTime.get(inner.id) ?: inner.created_at
                                if (!alreadyInFeed || event.created_at > previousSortTime) {
                                    feedSortTime.put(inner.id, event.created_at)
                                    if (alreadyInFeed) {
                                        synchronized(feedList) {
                                            feedList.removeAll { it.id == inner.id }
                                            feedIds.remove(inner.id)
                                            if (filteredFeedIds.remove(inner.id)) {
                                                filteredFeed.removeAll { it.id == inner.id }
                                            }
                                            if (pendingFeedIds.remove(inner.id)) {
                                                pendingFeedList.removeAll { it.id == inner.id }
                                                _newNoteCount.value = pendingFeedList.size
                                            }
                                        }
                                    }
                                    eventCache[inner.id] = inner
                                    tagForYouSource(inner.id, ForYouSource.REPOSTS)
                                    // Keep already-visible notes in place instead of hiding behind the New Notes pill.
                                    binaryInsert(inner, sortTime = event.created_at, fromFeed = !wasVisibleInFiltered)
                                }
                            } else if (innerWasNew && filter != null && getContentFilterReason(inner) == null) {
                                binaryInsert(inner, sortTime = inner.created_at, fromFeed = true)
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
            5 -> {
                val deletedIds = Nip09.getDeletedEventIds(event)
                for (id in deletedIds) {
                    val target = eventCache[id] ?: notePublisher?.publications?.value?.get(id)?.event
                    val repostTarget = repostTargetsByEventId.get(id)
                    val repostRecord = repostTarget?.let { repostEvents.get(it)?.get(id) }
                    val authorMatches =
                        target?.pubkey == event.pubkey ||
                            repostRecord?.author == event.pubkey
                    if (authorMatches) {
                        deletedEventsRepo?.markDeleted(id)
                        if (repostRecord != null) removeRepostEvent(id, event.pubkey)
                        removeEvent(id)
                    }
                }
                // NIP-09 also allows deleting addressable events via "a" tags. Only honor
                // coords whose embedded pubkey matches the deletion event author.
                for (coord in Nip09.getDeletedAddresses(event)) {
                    val parts = coord.split(":", limit = 3)
                    if (parts.size == 3 && parts[1] == event.pubkey) {
                        deletedEventsRepo?.markDeletedAddress(coord)
                    }
                }
            }
            Nip88.KIND_POLL, Nip69.KIND_ZAP_POLL -> {
                // Polls are top-level feed events like kind 1
                if (event.pubkey == currentUserPubkey || contactRepo?.isFollowing(event.pubkey) == true) {
                    tagForYouSource(event.id, ForYouSource.FOLLOWS)
                }
                binaryInsert(event, fromFeed = true)
                _quotedEventVersion.value++
            }
            Nip88.KIND_POLL_RESPONSE -> addPollVote(event)
            7 -> addReaction(event)
            30315 -> processUserStatus(event)
            9735 -> {
                val cachedExpected = expectedZapAuthorCachedOrSchedule(event)
                if (cachedExpected != null) {
                    processVerifiedZapReceipt(event, cachedExpected)
                } else {
                    val recipient = event.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)
                    if (recipient != null && getProfileData(recipient) == null) {
                        queuePendingZapReceipt(recipient, event)
                    }
                }
            }
            com.wisp.app.nostr.NipScrupleTips.KIND_CONFIG -> {
                val updated = profileRepo?.updateScrupleConfigFromEvent(event)
                if (updated != null) {
                    profileDirty = true
                    markProfileVersionDirty(event.pubkey)
                }
            }
            com.wisp.app.nostr.NipScrupleTips.KIND -> {
                processScrupleTipEvent(event)
            }
        }
    }

    private fun processScrupleTipEvent(event: NostrEvent) {
        if (!event.verifySignature()) return
        if (!countedScrupleTipIds.add(event.id)) return
        val tip = com.wisp.app.nostr.NipScrupleTips.parse(event) ?: return
        val targetId = tip.targetEventId ?: return
        val targetEvent = eventCache[targetId]
        if (targetEvent != null && !tip.recipientPubkey.equals(targetEvent.pubkey, ignoreCase = true)) {
            return
        }
        val rawAmount = tip.amountGrains ?: return
        if (rawAmount <= 0L || rawAmount > 1_000_000_000_000_000L) return
        val current = scrupleTipGrains.get(targetId) ?: 0L
        val next = if (Long.MAX_VALUE - current < rawAmount) Long.MAX_VALUE else current + rawAmount
        scrupleTipGrains.put(targetId, next)
        if (currentUserPubkey != null && tip.senderPubkey.equals(currentUserPubkey, ignoreCase = true)) {
            userScrupleTippedIds.add(targetId)
        }
        zapDirty = true
        markEventVersionDirty(targetId)
    }

    private fun addReaction(event: NostrEvent) {
        if (isWotFiltered(event.pubkey, event.kind)) return
        val targetEventId = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
            ?: resolveAddressableTarget(event)
            ?: return
        // Per-target dedup — evicts alongside the count cache so re-fetched data can be re-counted
        val dedupSet = countedReactionIds.get(targetEventId)
            ?: mutableSetOf<String>().also { countedReactionIds.put(targetEventId, it) }
        synchronized(dedupSet) { if (!dedupSet.add(event.id)) return }
        val emoji = if (event.content.isBlank() || event.content == "+") "❤️" else event.content

        // Cache custom emoji URLs from reaction event tags
        val emojiTags = Nip30.parseEmojiTags(event)
        if (emojiTags.isNotEmpty()) {
            val urlMap = reactionEmojiUrls.get(targetEventId)
                ?: ConcurrentHashMap<String, String>().also { reactionEmojiUrls.put(targetEventId, it) }
            for ((shortcode, url) in emojiTags) {
                urlMap[":$shortcode:"] = url
            }
        }

        val counts = reactionCounts.get(targetEventId)
            ?: ConcurrentHashMap<String, Int>().also { reactionCounts.put(targetEventId, it) }
        counts[emoji] = (counts[emoji] ?: 0) + 1

        // Track reactor pubkeys per emoji
        val details = reactionDetails.get(targetEventId)
            ?: ConcurrentHashMap<String, MutableList<String>>().also { reactionDetails.put(targetEventId, it) }
        val pubkeys = details.getOrPut(emoji) { java.util.Collections.synchronizedList(mutableListOf()) }
        synchronized(pubkeys) { if (event.pubkey !in pubkeys) pubkeys.add(event.pubkey) }

        // Only track the current user's reactions — other users' reactions are in
        // reactionDetails already.  Storing every reactor would fill the 5000-entry LRU,
        // evicting the current user's entries and losing highlight state while counts
        // (keyed by eventId alone) remain correct.
        if (event.pubkey == currentUserPubkey) {
            val key = "${targetEventId}:${event.pubkey}"
            val emojiMap = userReactions.get(key)
                ?: ConcurrentHashMap<String, String>().also { userReactions.put(key, it) }
            emojiMap[emoji] = event.id
        }
        reactionDirty = true
        markEventVersionDirty(targetEventId)
    }

    private fun addPollVote(event: NostrEvent) {
        val pollId = Nip88.getPollEventId(event)
        if (pollId == null) {
            Log.d("POLL", "[addPollVote] SKIP: no poll ID in event ${event.id.take(12)}")
            return
        }
        val optionIds = Nip88.getResponseOptionIds(event)
        if (optionIds.isEmpty()) {
            Log.d("POLL", "[addPollVote] SKIP: no response tags in event ${event.id.take(12)}")
            return
        }

        // Compare the vote's created_at against endsAt (not wall-clock now) so valid
        // historical votes cast before the poll closed are never dropped after close.
        val pollEvent = eventCache[pollId]
        val endsAt = pollEvent?.let { Nip88.parseEndsAt(it) }
        if (endsAt != null && event.created_at > endsAt) {
            Log.d("POLL", "[addPollVote] SKIP: vote created_at=${event.created_at} > endsAt=$endsAt for ${pollId.take(12)}")
            return
        }

        // One-vote-per-pubkey enforcement (latest timestamp wins)
        val voters = pollVoters.get(pollId)
            ?: ConcurrentHashMap<String, Pair<Long, List<String>>>().also { pollVoters.put(pollId, it) }
        val prev = voters[event.pubkey]
        if (prev != null && event.created_at <= prev.first) {
            Log.d("POLL", "[addPollVote] SKIP: older vote from ${event.pubkey.take(8)} for poll ${pollId.take(12)}")
            return
        }

        val counts = pollVoteCounts.get(pollId)
            ?: ConcurrentHashMap<String, Int>().also { pollVoteCounts.put(pollId, it) }

        // Decrement old option counts when a pubkey re-votes
        if (prev != null) {
            for (oldOption in prev.second) {
                val c = counts[oldOption]
                if (c != null && c > 0) counts[oldOption] = c - 1
            }
        }

        voters[event.pubkey] = Pair(event.created_at, optionIds)
        for (optionId in optionIds) {
            counts[optionId] = (counts[optionId] ?: 0) + 1
        }

        val isOwnVote = event.pubkey == currentUserPubkey
        Log.d("POLL", "[addPollVote] OK: poll=${pollId.take(12)} pubkey=${event.pubkey.take(8)} options=$optionIds isOwn=$isOwnVote currentUser=${currentUserPubkey?.take(8)} totalVoters=${voters.size}")

        // Track current user's vote
        if (isOwnVote) {
            userPollVotes.put(pollId, optionIds)
            Log.d("POLL", "[addPollVote] STORED user vote for poll ${pollId.take(12)}: $optionIds")
        }

        pollVoteDirty = true
        markEventVersionDirty(pollId)
    }

    fun getPollVoteCounts(pollId: String): Map<String, Int> {
        return pollVoteCounts.get(pollId)?.toMap() ?: emptyMap()
    }

    fun getPollTotalVotes(pollId: String): Int {
        return pollVoters.get(pollId)?.size ?: 0
    }

    fun getUserPollVotes(pollId: String): List<String> {
        return userPollVotes.get(pollId) ?: emptyList()
    }

    /**
     * Per-choice voter lists for the details drawer, newest vote first so the
     * freshest voters surface at the top of each choice. Built from the
     * latest-wins voter state, so each voter appears under their current choice
     * only — a revote moves them rather than counting twice.
     */
    fun getPollVoters(pollId: String): Map<String, List<String>> {
        val voters = pollVoters.get(pollId) ?: return emptyMap()
        val out = mutableMapOf<String, MutableList<String>>()
        voters.entries
            .sortedByDescending { it.value.first }
            .forEach { entry ->
                for (optionId in entry.value.second) {
                    out.getOrPut(optionId) { mutableListOf() }.add(entry.key)
                }
            }
        return out
    }

    private fun addZapPollVote(zapReceipt: NostrEvent, pollId: String, sats: Long, zapperPubkey: String?) {
        val optionIndex = zapPollOption(zapReceipt) ?: return
        val pubkey = zapperPubkey ?: return

        // Compare receipt timestamp against closedAt so historical votes cast before close stay tallied.
        val pollEvent = eventCache[pollId]
        val closedAt = pollEvent?.let { Nip69.parseClosedAt(it) }
        if (closedAt != null && zapReceipt.created_at > closedAt) return

        // One-vote-per-pubkey enforcement (latest timestamp wins)
        val voters = zapPollVoters.get(pollId)
            ?: ConcurrentHashMap<String, Pair<Long, Int>>().also { zapPollVoters.put(pollId, it) }
        val prev = voters[pubkey]
        if (prev != null && zapReceipt.created_at <= prev.first) return

        val satsCounts = zapPollSatsCounts.get(pollId)
            ?: ConcurrentHashMap<Int, Long>().also { zapPollSatsCounts.put(pollId, it) }

        // Decrement old option sats when a pubkey re-votes
        if (prev != null) {
            val oldSats = satsCounts[prev.second]
            if (oldSats != null && oldSats > 0) satsCounts[prev.second] = oldSats - sats
        }

        voters[pubkey] = Pair(zapReceipt.created_at, optionIndex)
        satsCounts[optionIndex] = (satsCounts[optionIndex] ?: 0L) + sats

        // Track current user's vote
        if (pubkey == currentUserPubkey) {
            zapPollUserVotes.put(pollId, optionIndex)
        }

        pollVoteDirty = true
        markEventVersionDirty(pollId)
    }

    fun getZapPollSatsCounts(pollId: String): Map<Int, Long> {
        return zapPollSatsCounts.get(pollId)?.toMap() ?: emptyMap()
    }

    fun getZapPollTotalSats(pollId: String): Long {
        return zapPollSatsCounts.get(pollId)?.values?.sum() ?: 0L
    }

    fun getUserZapPollVote(pollId: String): Int? {
        return zapPollUserVotes.get(pollId)
    }

    /**
     * Resolve an engagement event's target when it only has an a-tag (addressable
     * coordinate like "30023:<pubkey>:<dtag>") and no e-tag. Looks up the cached
     * addressable event to return its event ID, so engagement counts are keyed correctly.
     */
    private fun resolveAddressableTarget(event: NostrEvent): String? {
        val aTag = event.tags.lastOrNull { it.size >= 2 && it[0] == "a" }?.get(1) ?: return null
        val parts = aTag.split(":", limit = 3)
        if (parts.size < 3) return null
        val kind = parts[0].toIntOrNull() ?: return null
        val author = parts[1]
        val dTag = parts[2]
        return findAddressableEvent(kind, author, dTag)?.id
    }

    private fun effectiveSortTime(event: NostrEvent): Long =
        feedSortTime.get(event.id) ?: event.created_at

    /** True if [event] belongs in the filtered feed under the current author filter. */
    private fun passesFilter(event: NostrEvent): Boolean {
        val authorFilter = _authorFilter.value
        return authorFilter == null || event.pubkey in authorFilter || isRepostedByAny(event.id, authorFilter)
    }

    /**
     * Binary-insert [event] into [filteredFeed] keeping the same sort order as feedList.
     * Caller must hold the feedList monitor. Returns true if the event was inserted.
     */
    private fun filteredInsert(event: NostrEvent, sortTime: Long): Boolean {
        if (!filteredFeedIds.add(event.id)) return false
        var low = 0
        var high = filteredFeed.size
        while (low < high) {
            val mid = (low + high) / 2
            if (effectiveSortTime(filteredFeed[mid]) > sortTime) low = mid + 1 else high = mid
        }
        filteredFeed.add(low, event)
        return true
    }

    /** Publish the current filtered feed snapshot to observers. */
    private fun publishFeed() {
        _feed.value = synchronized(feedList) { ArrayList(filteredFeed) }
    }

    private fun binaryInsert(event: NostrEvent, sortTime: Long = event.created_at, fromFeed: Boolean = false) {
        var filteredChanged = false
        var bufferedNewCount: Int? = null
        synchronized(feedList) {
            if (event.id in feedIds) {
                if (event.kind in intArrayOf(20, 21, 22)) {
                    Log.d("GALLERY", "[EventRepo] binaryInsert DEDUP kind=${event.kind} id=${event.id.take(12)} — already in feedIds")
                }
                return  // already in feed (O(1) dedup before author cap check)
            }
            // Cap unfollowed authors (including 2nd-degree WoT) to at most 2 notes
            // in the rolling feed so chatterboxes cannot flood Extended / For You feeds.
            // Self, direct follows, active NIP-51 list members, and trusted reposts remain uncapped.
            val isDirectFollowOrSelf = event.pubkey == currentUserPubkey ||
                contactRepo?.isFollowing(event.pubkey) == true
            val isActiveListMember = _authorFilter.value?.let { event.pubkey in it } == true
            if (fromFeed && contactRepo != null && !isDirectFollowOrSelf && !isActiveListMember &&
                !isTrustedReposterPresent(event.id)
            ) {
                if (feedList.count { it.pubkey == event.pubkey } >= MAX_UNFOLLOWED_NOTES_PER_FEED) {
                    return
                }
            }
            feedIds.add(event.id)
            var low = 0
            var high = feedList.size
            while (low < high) {
                val mid = (low + high) / 2
                if (effectiveSortTime(feedList[mid]) > sortTime) low = mid + 1 else high = mid
            }
            feedList.add(low, event)
            if (passesFilter(event)) {
                val shouldBuffer = fromFeed && countNewNotes && sortTime > newNotesCutoff && event.pubkey != currentUserPubkey
                if (shouldBuffer) {
                    if (pendingFeedIds.add(event.id)) {
                        var pLow = 0
                        var pHigh = pendingFeedList.size
                        while (pLow < pHigh) {
                            val mid = (pLow + pHigh) / 2
                            if (effectiveSortTime(pendingFeedList[mid]) > sortTime) pLow = mid + 1 else pHigh = mid
                        }
                        pendingFeedList.add(pLow, event)
                    }
                    bufferedNewCount = pendingFeedList.size
                } else {
                    filteredChanged = filteredInsert(event, sortTime)
                }
            }
            if (event.kind in intArrayOf(20, 21, 22)) {
                Log.d("GALLERY", "[EventRepo] binaryInsert SUCCESS kind=${event.kind} id=${event.id.take(12)} at pos=$low feedSize=${feedList.size}")
            }
        }
        if (filteredChanged) feedInserted.trySend(Unit)  // coalesced emission via 50ms settle window
        if (bufferedNewCount != null) {
            _newNoteCount.value = bufferedNewCount!!
        }
    }

    fun getRecentEventIdsByAuthor(pubkey: String, limit: Int = 50): List<String> {
        return eventCache.values
            .asSequence()
            .filter {
                (it.kind == 1 || it.kind == Nip22.KIND_COMMENT || it.kind == Nip88.KIND_POLL || it.kind == Nip69.KIND_ZAP_POLL) &&
                    it.pubkey == pubkey
            }
            .sortedByDescending { it.created_at }
            .take(limit)
            .map { it.id }
            .toList()
    }

    /**
     * Returns the user's own currently-active NIP-88 / NIP-69 polls sorted newest-first
     * for the Notifications pinned poll section (capped to 2 cards so notifications stay visible).
     * Timed polls stay pinned strictly while active (nowSec < endsAt); undated polls pin for at most 24h.
     */
    fun getOwnRecentPolls(
        pubkey: String,
        nowSec: Long = System.currentTimeMillis() / 1000L,
        undatedMaxAgeSec: Long = 24 * 3600L
    ): List<NostrEvent> {
        return eventCache.values
            .asSequence()
            .filter { ev ->
                if (!ev.pubkey.equals(pubkey, ignoreCase = true)) return@filter false
                if (deletedEventsRepo?.isDeleted(ev.id) == true) return@filter false
                when (ev.kind) {
                    Nip88.KIND_POLL -> {
                        val endsAt = Nip88.parseEndsAt(ev)
                        if (endsAt != null) nowSec < endsAt else ev.created_at >= nowSec - undatedMaxAgeSec
                    }
                    Nip69.KIND_ZAP_POLL -> {
                        val closedAt = Nip69.parseClosedAt(ev)
                        if (closedAt != null) nowSec < closedAt else ev.created_at >= nowSec - undatedMaxAgeSec
                    }
                    else -> false
                }
            }
            .sortedByDescending { it.created_at }
            .take(2)
            .toList()
    }

    fun getCachedEventsByAuthor(pubkey: String, kind: Int, limit: Int): List<NostrEvent> {
        return eventCache.values
            .asSequence()
            .filter { it.kind == kind && it.pubkey == pubkey }
            .sortedByDescending { it.created_at }
            .take(limit)
            .toList()
    }

    fun getLatestEventTimestamp(pubkey: String, kind: Int): Long? {
        return eventCache.values
            .asSequence()
            .filter { it.pubkey == pubkey && it.kind == kind }
            .maxOfOrNull { it.created_at }
    }

    fun getCachedProfileEvents(pubkey: String, kinds: Set<Int>, limit: Int = 100): List<NostrEvent> {
        return eventCache.values
            .asSequence()
            .filter { it.pubkey == pubkey && it.kind in kinds }
            .sortedByDescending { it.created_at }
            .take(limit)
            .toList()
    }

    fun cacheEvent(event: NostrEvent) {
        // Profile and cache-only fetches can see repost wrappers before addEvent().
        // Record their author/target relationship here as well; registration is
        // idempotent because repostEvents is keyed by the wrapper event ID.
        if (event.kind == 6 || event.kind == 16) recordRepostIfEligible(event)
        if (eventCache.containsKey(event.id)) return
        // Do NOT add to seenEventIds here — cacheEvent() is used by non-feed subs (profiles,
        // quotes, notifications, supplements). Marking seenEventIds would cause addEvent() to
        // silently drop the note when it arrives on the live feed subscription.
        eventCache[event.id] = event
        trackIncoming(event)
        recordAuthorRecentNote(event)
        // Don't persist future-dated notes — they would poison the ObjectBox cache and the
        // feed's since filter on next boot.
        if (event.created_at <= System.currentTimeMillis() / 1000 + 30) {
            eventPersistence?.persistEvent(event)
        }
        relayHintStore?.extractHintsFromTags(event)
        if (event.kind == 0) {
            val updated = profileRepo?.updateFromEvent(event)
            if (updated != null) {
                profileDirty = true
                markProfileVersionDirty(event.pubkey)
                updateAccountRegistryIfKnownAccount(event.pubkey, updated)
                drainPendingZapReceiptsFor(event.pubkey)
            }
        }
        // NIP-38: process user status in cacheEvent path too (addEvent dedup may skip it)
        if (event.kind == 30315) processUserStatus(event)
        if (event.kind == Nip88.KIND_POLL || event.kind == Nip69.KIND_ZAP_POLL) {
            _quotedEventVersion.value++
        }
    }

    private fun queuePendingZapReceipt(recipient: String, receipt: NostrEvent) {
        if (pendingZapReceiptsByRecipient.size >= 500 && !pendingZapReceiptsByRecipient.containsKey(recipient)) return
        val list = pendingZapReceiptsByRecipient.computeIfAbsent(recipient) {
            java.util.Collections.synchronizedList(mutableListOf())
        }
        synchronized(list) {
            if (list.size < 20 && list.none { it.id == receipt.id }) {
                list.add(receipt)
            }
        }
    }

    private fun drainPendingZapReceiptsFor(pubkey: String) {
        val queued = pendingZapReceiptsByRecipient.remove(pubkey) ?: return
        val snapshot = synchronized(queued) { queued.toList() }
        if (snapshot.isEmpty()) return
        for (receipt in snapshot) {
            val expected = expectedZapAuthorCachedOrSchedule(receipt)
            if (expected != null) processVerifiedZapReceipt(receipt, expected)
        }
    }

    fun removeEvent(eventId: String) {
        notePublisher?.forget(eventId)
        eventRelays.remove(eventId)
        val removed = eventCache.remove(eventId)
        synchronized(feedList) {
            if (feedIds.remove(eventId)) {
                feedList.removeAll { it.id == eventId }
            }
            if (filteredFeedIds.remove(eventId)) {
                filteredFeed.removeAll { it.id == eventId }
            }
            if (pendingFeedIds.remove(eventId)) {
                pendingFeedList.removeAll { it.id == eventId }
                _newNoteCount.value = pendingFeedList.size
            }
        }
        synchronized(relayFeedList) {
            if (relayFeedIds.remove(eventId)) {
                relayFeedList.removeAll { it.id == eventId }
                _relayFeed.value = relayFeedList.toList()
            }
        }
        feedDirty.trySend(Unit)
        _removedEvents.tryEmit(eventId)
        if (removed?.kind == Nip88.KIND_POLL || removed?.kind == Nip69.KIND_ZAP_POLL) {
            _quotedEventVersion.value++
        }
        var dirty = false
        synchronized(this) {
            if (eventObservations.hasCollectors(eventId) || rawEventObservations.hasCollectors(eventId)) {
                pendingAvailabilityIds.add(eventId)
                dirty = true
            }
            val removedKey = synchronized(addressIndexLock) {
                val k = addressIdIndex.remove(eventId)
                if (k != null && addressIndex[k]?.id == eventId) {
                    addressIndex.remove(k)
                    k
                } else null
            }
            if (removedKey != null) {
                if (addressObservations.hasCollectors(removedKey)) {
                    pendingAvailabilityAddresses.add(removedKey)
                    dirty = true
                }
            } else {
                val address = removed?.let(::addressableKey)
                val indexed = address?.let { addressIndex[it] }
                if (address != null && (indexed == null || !isVisible(indexed)) && addressObservations.hasCollectors(address)) {
                    pendingAvailabilityAddresses.add(address)
                    dirty = true
                }
            }
        }
        if (dirty) versionDirty.trySend(Unit)
    }

    fun requestQuotedEvent(eventId: String, relayHints: List<String> = emptyList()) {
        metadataFetcher?.requestQuotedEvent(eventId, relayHints)
    }

    /** Fetch an event expected to live on our own write/read relays (e.g. our own note). */
    fun requestOwnEvent(eventId: String) {
        metadataFetcher?.requestOwnEvent(eventId)
    }

    /** Fetch kind 1018 poll responses for a quoted poll so results render inline. */
    fun requestPollVotes(pollEventId: String) {
        metadataFetcher?.requestPollVotes(pollEventId)
    }

    /** Fetch kind 9735 zap receipts for a quoted zap poll so results render inline. */
    fun requestZapPollVotes(pollEventId: String) {
        metadataFetcher?.requestZapPollVotes(pollEventId)
    }

    fun requestAddressableEvent(kind: Int, author: String, dTag: String, relayHints: List<String> = emptyList()) {
        metadataFetcher?.requestAddressableEvent(kind, author, dTag, relayHints)
    }

    fun findAddressableEvent(kind: Int, author: String, dTag: String): NostrEvent? {
        if (muteRepo?.isBlocked(author) == true) return null
        val key = addressKey(kind, author, dTag)
        synchronized(addressIndexLock) { addressIndex[key] }?.let { return it }
        return eventCache.values.firstOrNull { event ->
            event.kind == kind && event.pubkey == author &&
                event.tags.any { it.size >= 2 && it[0] == "d" && it[1] == dTag }
        }
    }

    fun getEvent(id: String): NostrEvent? {
        // trackIncoming on disk hydration so observeEvent/rememberObservedEvent collectors
        // wake for ObjectBox-cached notes too — otherwise cold-boot notification previews
        // that key off observeEvent hang forever (senior-dev follow-up to R3-2).
        val event = eventCache[id] ?: eventPersistence?.getEvent(id)?.also {
            eventCache[id] = it
            trackIncoming(it)
        }
        if (event != null && muteRepo?.isBlocked(event.pubkey) == true) return null
        return event
    }

    /**
     * Resolve the real sender + message of a kind 9735 zap receipt:
     * 1. DIP-03 recipient path — decrypt the anon tag with our privkey.
     * 2. DIP-03 self-attribution — match the outer ephemeral against one
     *    derived from our privkey + the target note's (id, created_at).
     * 3. Public-zap fallback — read the embedded request's pubkey/content.
     *
     * Returns (senderPubkey, message). senderPubkey is null only if the
     * embedded request is missing/malformed.
     */
    var onVerifiedZapReceipt: ((event: NostrEvent, zapperPubkey: String?) -> Unit)? = null

    private fun resolveZapSenderWithExpected(receipt: NostrEvent, expected: String): Pair<String?, String> {
        val priv = keyRepo?.getKeypair()?.privkey
        if (priv != null) {
            Nip57.decryptPrivateZap(receipt, priv, expected, requireDescriptionHash = false)
                ?.let { return it.senderPubkey to it.message }
            val targetId = receipt.tags.firstOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
            val target = targetId?.let { getEvent(it) }
            if (target != null) {
                Nip57.decryptOwnOutgoingPrivateZap(receipt, priv, target, expected, requireDescriptionHash = false)
                    ?.let { return it.senderPubkey to it.message }
            }
        }
        return Nip57.getZapperPubkey(receipt, expected, requireDescriptionHash = false) to
            Nip57.getZapMessage(receipt, expected, requireDescriptionHash = false)
    }

    private fun processVerifiedZapReceipt(event: NostrEvent, expected: String) {
        if (closed) return
        val sats = Nip57.getZapAmountSats(event, expected, requireDescriptionHash = false)
        if (sats <= 0) return
        val (zapperPk, zapMessage) = resolveZapSenderWithExpected(event, expected)
        val targetId = Nip57.getZappedEventId(event) ?: resolveAddressableTarget(event)
        // Aggregate per-note zap counters when the zap targets an event and passes feed WoT.
        if (targetId != null && (zapperPk == null || !isWotFiltered(zapperPk, 9735))) {
            val dedupSet = synchronized(countedZapIds) {
                countedZapIds.get(targetId)
                    ?: mutableSetOf<String>().also { countedZapIds.put(targetId, it) }
            }
            if (synchronized(dedupSet) { dedupSet.add(event.id) }) {
                val isOwnOptimistic = zapperPk == currentUserPubkey && optimisticZaps.remove(targetId)
                if (!isOwnOptimistic) {
                    addZapSats(targetId, sats)
                    if (zapperPk != null) {
                        val isPrivateZap = Nip57.isPrivateZap(event, expected, requireDescriptionHash = false)
                        val zaps = zapDetails.get(targetId)
                            ?: java.util.Collections.synchronizedList(mutableListOf<ZapDetail>()).also {
                                zapDetails.put(targetId, it)
                            }
                        zaps.add(
                            ZapDetail(
                                pubkey = zapperPk,
                                sats = sats,
                                message = zapMessage,
                                isPrivate = isPrivateZap,
                                receiptEventId = event.id,
                                blockHeight = Nip57.getZapBlockHeight(event)
                            )
                        )
                    }
                }
                if (zapperPk == currentUserPubkey) {
                    userZaps.put(targetId, true)
                }
                val targetEvent = eventCache[targetId]
                if (targetEvent?.kind == Nip69.KIND_ZAP_POLL) {
                    addZapPollVote(event, targetId, sats, zapperPk)
                }
                if (zapperPk != null && (zapperPk == currentUserPubkey || contactRepo?.isFollowing(zapperPk) == true ||
                        extendedNetworkRepo?.let { it.hasCachedNetwork() && it.isInQualifiedNetwork(zapperPk) } == true)
                ) {
                    tagForYouSource(targetId, ForYouSource.WOT_ZAPPED)
                }
            }
        }
        // Always notify downstream callbacks (NotificationRepository applies its own WoT + dedup;
        // profile zaps have targetId == null and still need notification delivery).
        onVerifiedZapReceipt?.invoke(event, zapperPk)
    }

    fun resolveZapSender(receipt: NostrEvent): Pair<String?, String> {
        val expected = expectedZapAuthor(receipt) ?: return null to "" // fail closed
        return resolveZapSenderWithExpected(receipt, expected)
    }

    /** Non-blocking cached variant for event loops, locks, and UI threads. */
    fun resolveZapSenderCachedOrNull(receipt: NostrEvent): Pair<String?, String> {
        val expected = expectedZapAuthorCachedOrSchedule(receipt) ?: return null to ""
        return resolveZapSenderWithExpected(receipt, expected)
    }

    /** Non-blocking cached variant of [zapAmountSats]. */
    fun zapAmountSatsCachedOrZero(receipt: NostrEvent): Long {
        val expected = expectedZapAuthorCachedOrSchedule(receipt) ?: return 0L
        return Nip57.getZapAmountSats(receipt, expected, requireDescriptionHash = false)
    }

    /** Non-blocking cached variant of [zapIsPrivate]. */
    fun zapIsPrivateCachedOrFalse(receipt: NostrEvent): Boolean {
        val expected = expectedZapAuthorCachedOrSchedule(receipt) ?: return false
        return Nip57.isPrivateZap(receipt, expected, requireDescriptionHash = false)
    }

    /** Non-blocking cached variant of [zapPollOption]. */
    fun zapPollOptionCachedOrNull(receipt: NostrEvent): Int? {
        val expected = expectedZapAuthorCachedOrSchedule(receipt) ?: return null
        return Nip69.getZapPollOptionFromZapReceipt(receipt, expected)
    }

    // ─── NIP-57 receipt author binding ─────────────────────────────────────
    // A receipt is only trustworthy when signed by the zapped user's wallet
    // service key (the LNURL-pay nostrPubkey). Otherwise anyone can mint
    // receipts around their own request + invoice and inflate zap counts and
    // sats-weighted poll votes. Resolved from the recipient's profile lud16,
    // cached per recipient and per receipt; unresolvable receipts are dropped
    // (fail closed).

    private val zapOriginCache = ConcurrentHashMap<String, String>()
    /** Recipients whose LNURL document explicitly does not support Nostr zaps. */
    private val zapOriginNotSupported = ConcurrentHashMap.newKeySet<String>()
    /** In-flight LNURL resolutions: a burst of receipts for one note must produce one lookup. */
    private val zapOriginInFlight = ConcurrentHashMap<String, Deferred<String?>>()
    private val receiptExpectedAuthor = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
                size > 2048
        }
    )
    private val zapOriginScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    private val zapHttpClient get() = HttpClientFactory.getGeneralClient()

    private fun receiptRecipient(receipt: NostrEvent): String? =
        receipt.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)?.lowercase()

    /**
     * Composite cache key: the profile's CURRENT lightning address is part of
     * the key, so updating kind-0 metadata mid-session (adding or migrating a
     * lud16/lud06) automatically bypasses stale entries without an app
     * restart. A missing profile sorts under the empty-address key and is
     * retried on later receipts (never negatively cached).
     */
    private fun zapOriginCacheKey(recipient: String): String =
        "$recipient|${getProfileData(recipient)?.lud16 ?: ""}" 

    /**
     * LNURL nostrPubkey expected as the receipt author, or null (fail closed).
     * Caches are keyed by (recipient, current lightning address) so a
     * mid-session kind-0 profile update — adding or migrating a lightning
     * address — bypasses stale negative and positive entries automatically.
     */
    /**
     * Non-blocking cache lookup for zap-receipt author binding. If already resolved, returns the
     * expected LNURL `nostrPubkey` immediately; otherwise triggers an async IO lookup and re-processes
     * [receipt] off-main once verified (never blocking the ingestion/UI thread with runBlocking).
     */
    fun expectedZapAuthorCachedOrSchedule(receipt: NostrEvent): String? {
        val recipient = receiptRecipient(receipt) ?: return null
        synchronized(receiptExpectedAuthor) { receiptExpectedAuthor[receipt.id]?.let { return it } }
        val cacheKey = zapOriginCacheKey(recipient)
        zapOriginCache[cacheKey]?.let {
            synchronized(receiptExpectedAuthor) { receiptExpectedAuthor[receipt.id] = it }
            return it
        }
        if (cacheKey in zapOriginNotSupported) return null
        val deferred = zapOriginInFlight.computeIfAbsent(cacheKey) {
            zapOriginScope.async { expectedZapOrigin(recipient, cacheKey) }
        }
        deferred.invokeOnCompletion { zapOriginInFlight.remove(cacheKey, deferred) }
        zapOriginScope.launch(Dispatchers.Default) {
            val resolved = try {
                withTimeoutOrNull(5_000) { deferred.await() }
            } catch (_: Exception) {
                null
            }
            if (resolved != null) {
                synchronized(receiptExpectedAuthor) { receiptExpectedAuthor[receipt.id] = resolved }
                processVerifiedZapReceipt(receipt, resolved)
            }
        }
        return null
    }

    fun expectedZapAuthor(receipt: NostrEvent): String? {
        val recipient = receiptRecipient(receipt) ?: return null
        synchronized(receiptExpectedAuthor) { receiptExpectedAuthor[receipt.id]?.let { return it } }
        val cacheKey = zapOriginCacheKey(recipient)
        zapOriginCache[cacheKey]?.let {
            synchronized(receiptExpectedAuthor) { receiptExpectedAuthor[receipt.id] = it }
            return it
        }
        if (cacheKey in zapOriginNotSupported) return null
        // Coalesce in-flight resolutions so a burst of receipts for one note
        // produces a single LNURL lookup, then share the outcome.
        val deferred = zapOriginInFlight.computeIfAbsent(cacheKey) {
            zapOriginScope.async { expectedZapOrigin(recipient, cacheKey) }
        }
        deferred.invokeOnCompletion { zapOriginInFlight.remove(cacheKey, deferred) }
        // Bounded wait on the event thread (review: <=5s): the lookup itself
        // runs on the IO resolver scope, so a slow provider delays this
        // receipt's processing by at most the cap and the outcome is cached
        // (supported, or explicitly-unsupported on the composite key);
        // transient failures stay retried on the next receipt.
        return runBlocking {
            withTimeoutOrNull(5_000) {
                try {
                    deferred.await()
                } catch (_: Exception) {
                    null
                }
            } ?: null
        }
    }

    /**
     * Classification per LNURL document: explicit non-support is negatively
     * cached (receipts dropped for the session); transient network/HTTP
     * failures are not cached, so a later receipt retries the lookup.
     */
    private suspend fun expectedZapOrigin(recipient: String, cacheKey: String): String? {
        val profile = getProfileData(recipient)
        // Profile not loaded yet — retry on a later receipt rather than
        // permanently treating the recipient as unsupported.
        if (profile == null) return null
        val lud16 = profile.lud16
        if (lud16.isNullOrBlank()) {
            zapOriginNotSupported.add(cacheKey)
            return null
        }
        return when (val support = Nip57.resolveLnurlZapSupport(lud16, zapHttpClient)) {
            is Nip57.LnurlZapSupport.Supported -> {
                zapOriginCache[cacheKey] = support.nostrPubkey
                support.nostrPubkey
            }
            Nip57.LnurlZapSupport.NotSupported -> {
                zapOriginNotSupported.add(cacheKey)
                null
            }
            Nip57.LnurlZapSupport.TransientError -> null
        }
    }

    /**
     * Display-tier wrappers: every check binds except the BOLT-11 description
     * hash, which stays non-fatal for informational feeds (see the tiered
     * validation discussion on PR #678). Poll votes use the strict tier via
     * [zapPollOption].
     */
    fun zapAmountSats(receipt: NostrEvent): Long {
        val expected = expectedZapAuthor(receipt) ?: return 0 // fail closed
        return Nip57.getZapAmountSats(receipt, expected, requireDescriptionHash = false)
    }

    fun zapIsPrivate(receipt: NostrEvent): Boolean {
        val expected = expectedZapAuthor(receipt) ?: return false // fail closed
        return Nip57.isPrivateZap(receipt, expected, requireDescriptionHash = false)
    }

    /** Strict tier: sats-weighted poll votes require the description-hash commitment. */
    fun zapPollOption(receipt: NostrEvent): Int? {
        val expected = expectedZapAuthor(receipt) ?: return null // fail closed
        return Nip69.getZapPollOptionFromZapReceipt(receipt, expected)
    }

    /**
     * Bulk-load events from ObjectBox into eventCache and seenEventIds without running
     * the full addEvent pipeline (no engagement counts, no feed insertion). Profiles
     * (kind 0) are parsed so avatars/names are available immediately. Call rebuildFeedFromCache()
     * after this to populate feedList from the seeded eventCache.
     *
     * Only display kinds (profiles, notes, comments, gallery, polls, articles)
     * are added to seenEventIds. Engagement events (kind 6, 7, 9735)
     * are intentionally excluded so the engagement subscription can fetch them fresh from
     * relays without being deduped — their counts/caches are not populated here.
     */
    fun seedFromObjectBox(events: List<NostrEvent>) {
        for (event in events) {
            if (event.kind != 0 && event.kind != 1 && event.kind != Nip22.KIND_COMMENT && event.kind != 20 && event.kind != 21 && event.kind != 22 && event.kind != 1068 && event.kind != 6969 && event.kind != 30023) continue
            if (muteRepo?.isBlocked(event.pubkey) == true) continue
            if (event.kind != 0 && muteRepo?.isEventMuted(event) == true) continue
            if (!seenEventIds.add(event.id)) continue
            eventCache[event.id] = event
            trackIncoming(event)
            recordAuthorRecentNote(event)
            if (event.kind == 0) {
                val updated = profileRepo?.updateFromEvent(event)
                if (updated != null) updateAccountRegistryIfKnownAccount(event.pubkey, updated)
            }
        }
    }

    fun getCacheSize(): Int = eventCache.size

    fun bumpEventCacheVersion() { _eventCacheVersion.value++ }

    fun getProfileData(pubkey: String): ProfileData? = profileRepo?.get(pubkey)
    fun getScrupleTipConfig(pubkey: String): com.wisp.app.nostr.NipScrupleTips.ScrupleTipConfig? =
        profileRepo?.getScrupleTipConfig(pubkey)
    fun supportsScrupleTips(pubkey: String): Boolean =
        getScrupleTipConfig(pubkey) != null || getProfileData(pubkey)?.supportsScrupleTips == true
    fun updateScrupleConfigFromEvent(event: NostrEvent): com.wisp.app.nostr.NipScrupleTips.ScrupleTipConfig? {
        val updated = profileRepo?.updateScrupleConfigFromEvent(event)
        if (updated != null) {
            profileDirty = true
            markProfileVersionDirty(event.pubkey)
        }
        return updated
    }
    fun getScrupleTipGrains(eventId: String): Long = scrupleTipGrains.get(eventId) ?: 0L
    fun hasUserScrupleTipped(eventId: String): Boolean = eventId in userScrupleTippedIds

    /**
     * Keep the drawer's account switcher in sync with the newest kind 0 for
     * every signed-in account, not just the active one. Previously only a
     * one-shot check during startup wrote into the account registry, so a
     * newly imported key whose kind 0 hadn't arrived yet by that moment
     * would show a bare npub in the switcher forever — this fires whenever
     * a fresh kind 0 for ANY account in the registry lands, from any of the
     * three ingestion paths (live subscription, direct cache, ObjectBox seed).
     */
    private fun updateAccountRegistryIfKnownAccount(pubkey: String, profile: ProfileData) {
        val repo = keyRepo ?: return
        if (repo.getAccountList().none { it.pubkeyHex == pubkey }) return
        repo.updateAccountMetadata(pubkey, profile.displayString, profile.picture)
    }

    /**
     * Build maps of bolt11 payment hash → counterparty pubkey from persisted zap receipts (kind 9735).
     * Returns a pair: (senderMap for incoming zaps, recipientMap for outgoing zaps).
     * Queries ObjectBox for persistent data across app restarts.
     */
    // Cached zap receipt counterparty maps (payment hash → pubkey)
    private var cachedZapSenders: Map<String, String> = emptyMap()
    private var cachedZapRecipients: Map<String, String> = emptyMap()
    // Fuzzy lookup: "amountMsats:timestampBucket" → (sender, recipient)
    private var cachedZapByAmountTime: Map<String, Pair<String?, String?>> = emptyMap()
    private var cachedZapReceiptCount = 0

    data class ZapCounterpartyMaps(
        val senders: Map<String, String>,
        val recipients: Map<String, String>,
        val byAmountTime: Map<String, Pair<String?, String?>>
    )

    fun getZapReceiptCounterparties(): ZapCounterpartyMaps {
        val receipts = eventPersistence?.getZapReceipts(limit = 2000)
            ?: return ZapCounterpartyMaps(cachedZapSenders, cachedZapRecipients, cachedZapByAmountTime)
        // Only rebuild if new receipts arrived
        if (receipts.size == cachedZapReceiptCount)
            return ZapCounterpartyMaps(cachedZapSenders, cachedZapRecipients, cachedZapByAmountTime)

        val senders = mutableMapOf<String, String>()    // payment hash → sender pubkey
        val recipients = mutableMapOf<String, String>()  // payment hash → recipient pubkey
        val byAmountTime = mutableMapOf<String, Pair<String?, String?>>()
        for (event in receipts) {
            val bolt11 = event.tags.firstOrNull { it.size >= 2 && it[0] == "bolt11" }?.get(1) ?: continue
            val decoded = Bolt11.decode(bolt11)
            val hash = decoded?.paymentHash ?: continue
            // Sender from embedded kind 9734 zap request — for DIP-03 private
            // zaps, resolveZapSender decrypts so wallet history shows the real
            // counterparty rather than the ephemeral pubkey.
            val sender = resolveZapSender(event).first
            if (sender != null) senders[hash] = sender
            // Recipient from 'p' tag of the receipt
            val recipient = event.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)
            if (recipient != null) recipients[hash] = recipient

            // Build fuzzy index: amount in msats + timestamp bucketed to 60s windows
            // Only store one entry per exact bucket; collisions are resolved at lookup time
            val amountMsats = (decoded.amountSats ?: 0) * 1000
            if (amountMsats > 0) {
                val bucket = event.created_at / 60  // 1-minute buckets
                val key = "${amountMsats}:${bucket}"
                val existing = byAmountTime[key]
                if (existing == null) {
                    byAmountTime[key] = Pair(sender, recipient)
                } else if (existing.first != sender || existing.second != recipient) {
                    // Collision — mark ambiguous
                    byAmountTime[key] = Pair(null, null)
                }
            }
        }
        cachedZapSenders = senders
        cachedZapRecipients = recipients
        cachedZapByAmountTime = byAmountTime
        cachedZapReceiptCount = receipts.size
        return ZapCounterpartyMaps(senders, recipients, byAmountTime)
    }

    fun requestProfileIfMissing(pubkey: String, relayHints: List<String> = emptyList()) {
        metadataFetcher?.addToPendingProfiles(pubkey, relayHints)
    }

    fun getReactionCount(eventId: String): Int {
        return reactionCounts.get(eventId)?.values?.sum() ?: 0
    }

    fun hasUserReacted(eventId: String, userPubkey: String): Boolean {
        val map = userReactions.get("${eventId}:${userPubkey}") ?: return false
        return map.isNotEmpty()
    }

    fun getUserReactionEmoji(eventId: String, userPubkey: String): String? {
        return userReactions.get("${eventId}:${userPubkey}")?.keys?.firstOrNull()
    }

    fun getUserReactionEmojis(eventId: String, userPubkey: String): Set<String> {
        return userReactions.get("${eventId}:${userPubkey}")?.keys?.toSet() ?: emptySet()
    }

    fun getUserReactionEventId(eventId: String, userPubkey: String, emoji: String): String? {
        return userReactions.get("${eventId}:${userPubkey}")?.get(emoji)
    }

    fun removeReaction(eventId: String, userPubkey: String, emoji: String) {
        val key = "${eventId}:${userPubkey}"
        val emojiMap = userReactions.get(key) ?: return
        emojiMap.remove(emoji)

        // Decrement reaction count
        val counts = reactionCounts.get(eventId)
        if (counts != null) {
            val current = counts[emoji] ?: 0
            if (current > 1) counts[emoji] = current - 1 else counts.remove(emoji)
        }

        // Remove from reaction details
        val details = reactionDetails.get(eventId)
        if (details != null) {
            val pubkeys = details[emoji]
            if (pubkeys != null) {
                synchronized(pubkeys) { pubkeys.remove(userPubkey) }
                if (pubkeys.isEmpty()) details.remove(emoji)
            }
        }

        reactionDirty = true
        markEventVersionDirty(eventId)
    }

    fun addZapSats(eventId: String, sats: Long) {
        val current = zapSats.get(eventId) ?: 0L
        zapSats.put(eventId, current + sats)
        zapDirty = true
        markEventVersionDirty(eventId)
    }

    fun getZapSats(eventId: String): Long = zapSats.get(eventId) ?: 0L

    fun getReactionEmojiUrl(eventId: String, emojiKey: String): String? {
        return reactionEmojiUrls.get(eventId)?.get(emojiKey)
    }

    fun getReactionEmojiUrls(eventId: String): Map<String, String> {
        return reactionEmojiUrls.get(eventId)?.toMap() ?: emptyMap()
    }

    fun getReactionDetails(eventId: String): Map<String, List<String>> {
        val details = reactionDetails.get(eventId) ?: return emptyMap()
        return details.mapValues { (_, pubkeys) -> synchronized(pubkeys) { pubkeys.toList() } }
    }

    fun getZapDetails(eventId: String): List<ZapDetail> {
        val list = zapDetails.get(eventId) ?: return emptyList()
        return synchronized(list) { list.toList() }
    }

    fun addReplyCount(parentEventId: String, replyEventId: String): Boolean {
        val seen = countedReplyIds.get(parentEventId)
            ?: mutableSetOf<String>().also { countedReplyIds.put(parentEventId, it) }
        if (!seen.add(replyEventId)) return false
        rootReplyIds.getOrPut(parentEventId) { ConcurrentHashMap.newKeySet() }.add(replyEventId)
        val current = replyCounts.get(parentEventId) ?: 0
        replyCounts.put(parentEventId, current + 1)
        replyCountDirtyFlag = true
        markEventVersionDirty(parentEventId)
        return true
    }

    fun getReplyCount(eventId: String): Int = replyCounts.get(eventId) ?: 0

    /** Returns the current user's most recent reply to [eventId], if cached. */
    fun getMyReplyTo(eventId: String, myPubkey: String): NostrEvent? {
        val replyIds = rootReplyIds[eventId] ?: return null
        var best: NostrEvent? = null
        for (replyId in replyIds) {
            val event = eventCache[replyId] ?: continue
            if (event.pubkey == myPubkey && (best == null || event.created_at > best.created_at)) {
                best = event
            }
        }
        return best
    }

    fun getCachedThreadEvents(rootId: String): List<NostrEvent> {
        val result = mutableListOf<NostrEvent>()
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootId)
        visited.add(rootId)
        eventCache[rootId]?.let { if (deletedEventsRepo?.isDeleted(it.id) != true) result.add(it) }
        while (queue.isNotEmpty()) {
            val parentId = queue.removeFirst()
            val childIds = rootReplyIds[parentId] ?: continue
            for (id in childIds) {
                if (id in visited) continue
                visited.add(id)
                if (deletedEventsRepo?.isDeleted(id) == true) continue
                eventCache[id]?.let { result.add(it) }
                queue.add(id)
            }
        }
        return result
    }

    fun addEventRelay(eventId: String, relayUrl: String) {
        // Thread-safe set: relay IO threads mutate this via addEventRelay while UI coroutines
        // iterate the live set returned by getEventRelays. A plain LinkedHashSet (mutableSetOf)
        // throws ConcurrentModificationException here; newKeySet has a weakly-consistent iterator.
        val relays = eventRelays.get(eventId) ?: ConcurrentHashMap.newKeySet<String>().also {
            eventRelays.put(eventId, it)
        }
        if (relays.add(relayUrl)) {
            relaySourceDirtyFlag = true
            markEventVersionDirty(eventId)
        }
    }

    fun getEventRelays(eventId: String): Set<String> = eventRelays.get(eventId) ?: emptySet()

    fun getRelayHintsForEvents(eventIds: Set<String>): Map<String, String> {
        val result = mutableMapOf<String, String>()
        for (id in eventIds) {
            val relay = getEventRelays(id).firstOrNull()
            if (relay != null) {
                result[id] = relay
            } else {
                // Fall back to author's known relays from RelayHintStore
                val event = eventCache[id] ?: continue
                val authorHint = relayHintStore?.getHints(event.pubkey)?.firstOrNull()
                if (authorHint != null) result[id] = authorHint
            }
        }
        return result
    }

    /**
     * Parse and register a visible kind-6 repost independently from feed insertion.
     * This must also run for events already present in seenEventIds: cacheEvent() can
     * mark a wrapper as seen before its author/target relationship reaches addEvent().
     * Registration is idempotent, so repeated relay copies never inflate counts.
     */
    private fun recordRepostIfEligible(repostEvent: NostrEvent): NostrEvent? {
        if ((repostEvent.kind != 6 && repostEvent.kind != 16) || repostEvent.content.isBlank()) return null
        if (repostEvent.created_at > System.currentTimeMillis() / 1000 + 30) return null
        if (deletedEventsRepo?.isDeleted(repostEvent.id) == true) return null
        if (muteRepo?.isBlocked(repostEvent.pubkey) == true) return null

        return try {
            val inner = fromJson(repostEvent.content)
            val trustedReposter = isTrustedReposter(repostEvent.pubkey)
            if (!trustedReposter) {
                if (muteRepo?.isBlocked(inner.pubkey) == true) return null
                if (muteRepo?.isEventMuted(inner) == true) return null
                if (isWotFiltered(repostEvent.pubkey, repostEvent.kind) && isWotFiltered(inner.pubkey, inner.kind)) return null
            }
            recordRepost(repostEvent, inner)
            inner
        } catch (_: Exception) {
            null
        }
    }

    private fun recordRepost(repostEvent: NostrEvent, inner: NostrEvent) {
        val records = repostEvents.get(inner.id)
            ?: ConcurrentHashMap<String, RepostRecord>().also { repostEvents.put(inner.id, it) }
        records[repostEvent.id] = RepostRecord(
            author = repostEvent.pubkey,
            createdAt = repostEvent.created_at,
            blockHeight = repostEvent.blockHeight()
        )
        repostTargetsByEventId.put(repostEvent.id, inner.id)

        val authors = repostAuthors.get(inner.id)
            ?: ConcurrentHashMap.newKeySet<String>().also { repostAuthors.put(inner.id, it) }
        authors.add(repostEvent.pubkey)
        if (repostEvent.pubkey == currentUserPubkey) userReposts.put(inner.id, true)

        repostDirty = true
        markEventVersionDirty(inner.id)
    }

    private fun removeRepostEvent(repostEventId: String, deletingPubkey: String) {
        val targetId = repostTargetsByEventId.get(repostEventId) ?: return
        val records = repostEvents.get(targetId) ?: return
        val record = records[repostEventId] ?: return
        if (record.author != deletingPubkey) return

        repostTargetsByEventId.remove(repostEventId)
        records.remove(repostEventId)
        val stillByAuthor = records.values.any { it.author == record.author }
        if (!stillByAuthor) repostAuthors.get(targetId)?.remove(record.author)

        if (record.author == currentUserPubkey &&
            records.values.none { it.author == currentUserPubkey }) {
            userReposts.remove(targetId)
        }
        if (records.isEmpty()) {
            repostEvents.remove(targetId)
            repostAuthors.remove(targetId)
        }

        val authorFilter = _authorFilter.value
        val latestFollowedRepost = records.values
            .asSequence()
            .filter { authorFilter == null || it.author in authorFilter }
            .maxOfOrNull { it.createdAt }
        if (latestFollowedRepost == null) feedSortTime.remove(targetId)
        else feedSortTime.put(targetId, latestFollowedRepost)

        // Keep the master and filtered feed ordering in sync after undo/deletion.
        val target = eventCache[targetId] ?: synchronized(feedList) {
            feedList.firstOrNull { it.id == targetId }
        }
        val wasInFeed = synchronized(feedList) { targetId in feedIds }
        if (target != null && wasInFeed) {
            synchronized(feedList) {
                feedList.removeAll { it.id == targetId }
                feedIds.remove(targetId)
                if (filteredFeedIds.remove(targetId)) filteredFeed.removeAll { it.id == targetId }
                if (pendingFeedIds.remove(targetId)) {
                    pendingFeedList.removeAll { it.id == targetId }
                    _newNoteCount.value = pendingFeedList.size
                }
            }
            binaryInsert(
                target,
                sortTime = latestFollowedRepost ?: target.created_at,
                fromFeed = false
            )
        }

        repostDirty = true
        markEventVersionDirty(targetId)
    }

    /**
     * All repost events for this target that belong to the currently signed-in user.
     * Also consult the local event database so a repost from an earlier session is
     * recognised even when its kind-6 event is outside the current relay subscription.
     */
    fun getUserRepostEventIds(eventId: String): List<String> {
        val myPubkey = currentUserPubkey ?: return emptyList()
        val persisted = eventPersistence?.getEventsByAuthorAndKind(myPubkey, 6, 5000).orEmpty()
        persisted.forEach { repostEvent ->
            if (deletedEventsRepo?.isDeleted(repostEvent.id) == true) return@forEach
            val targetId = repostEvent.tags.firstOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
            if (targetId == eventId) {
                try {
                    recordRepost(repostEvent, fromJson(repostEvent.content))
                } catch (_: Exception) {
                }
            }
        }
        return repostEvents.get(eventId)?.entries
            ?.filter { it.value.author == myPubkey }
            ?.map { it.key }
            ?: emptyList()
    }

    /** Optimistically remove all known own repost events for [eventId] after publishing NIP-09. */
    fun removeUserRepost(eventId: String) {
        val myPubkey = currentUserPubkey
        if (myPubkey == null) {
            userReposts.remove(eventId)
            repostDirty = true
            markEventVersionDirty(eventId)
            return
        }
        getUserRepostEventIds(eventId).forEach { removeRepostEvent(it, myPubkey) }
        if (getUserRepostEventIds(eventId).isEmpty()) userReposts.remove(eventId)
        repostDirty = true
        markEventVersionDirty(eventId)
    }

    fun getRepostAuthor(eventId: String): String? = repostAuthors.get(eventId)?.firstOrNull()

    fun getReposterPubkeys(eventId: String): List<String> =
        repostAuthors.get(eventId)?.toList() ?: emptyList()

    /** Check if any of the reposters of [eventId] are in the given [pubkeys] set. */
    fun isRepostedByAny(eventId: String, pubkeys: Set<String>): Boolean {
        val authors = repostAuthors.get(eventId) ?: return false
        return authors.any { it in pubkeys }
    }

    /** Counts individual repost events; author lists remain deduplicated for avatars. */
    fun getRepostCount(eventId: String): Int =
        repostEvents.get(eventId)?.size ?: repostAuthors.get(eventId)?.size ?: 0

    fun getRepostTime(eventId: String): Long? = feedSortTime.get(eventId)

    fun getRepostBlockHeight(eventId: String): Long? =
        repostEvents.get(eventId)?.values?.maxByOrNull { it.createdAt }?.blockHeight

    fun markUserRepost(eventId: String) {
        userReposts.put(eventId, true)
        val authors = repostAuthors.get(eventId)
            ?: ConcurrentHashMap.newKeySet<String>().also { repostAuthors.put(eventId, it) }
        if (currentUserPubkey != null) authors.add(currentUserPubkey!!)
        repostDirty = true
        markEventVersionDirty(eventId)
    }

    fun hasUserReposted(eventId: String): Boolean = userReposts.get(eventId) == true

    /**
     * Optimistically record the current user's zap so the UI updates immediately
     * without waiting for the 9735 receipt from relays.
     */
    fun addOptimisticZap(eventId: String, zapperPubkey: String, sats: Long, message: String = "", isPrivate: Boolean = false) {
        // If the 9735 receipt already arrived and was counted, skip the optimistic add
        // to avoid double-counting (receipt can beat the NWC confirmation)
        if (userZaps.get(eventId) == true) return
        userZaps.put(eventId, true)
        optimisticZaps.add(eventId)
        addZapSats(eventId, sats)
        val zaps = zapDetails.get(eventId)
            ?: java.util.Collections.synchronizedList(mutableListOf<ZapDetail>()).also {
                zapDetails.put(eventId, it)
            }
        val optimisticBlockHeight = if (!isPrivate && BlockClockRepository.isEnabled()) {
            BlockClockRepository.getCachedBlockHeight()
        } else {
            null
        }
        zaps.add(ZapDetail(zapperPubkey, sats, message, isPrivate, blockHeight = optimisticBlockHeight))
    }

    fun hasUserZapped(eventId: String): Boolean = userZaps.get(eventId) == true

    fun setAuthorFilter(pubkeys: Set<String>?) {
        _authorFilter.value = pubkeys
        rebuildFilteredFeed()
    }

    /**
     * Full rebuild of the filtered feed from the master feedList. Used when the author
     * filter changes (rare, user-initiated) or after a bulk feedList repopulation. feedList is
     * already sorted, so the rebuilt filteredFeed is a correctly-ordered subsequence.
     */
    private fun rebuildFilteredFeed() {
        val (rebuilt, pendingCount) = synchronized(feedList) {
            // Prune buffered pending notes against the new filter instead of dumping them into the feed.
            if (pendingFeedList.isNotEmpty()) {
                val pIter = pendingFeedList.iterator()
                while (pIter.hasNext()) {
                    val ev = pIter.next()
                    if (!passesFilter(ev)) {
                        pendingFeedIds.remove(ev.id)
                        pIter.remove()
                    }
                }
            }
            filteredFeed.clear()
            filteredFeedIds.clear()
            for (event in feedList) {
                if (event.id !in pendingFeedIds && passesFilter(event)) {
                    filteredFeed.add(event)
                    filteredFeedIds.add(event.id)
                }
            }
            ArrayList(filteredFeed) to pendingFeedList.size
        }
        Log.d("GALLERY", "[EventRepo] rebuildFilteredFeed: filtered=${rebuilt.size} pending=$pendingCount authorFilter=${_authorFilter.value?.size}")
        _newNoteCount.value = pendingCount
        _feed.value = rebuilt
    }

    fun getNewestFeedEventTimestamp(): Long? {
        return synchronized(feedList) {
            feedList.maxOfOrNull { effectiveSortTime(it) }
        }
    }

    fun getOldestTimestamp(): Long? {
        // Return oldest from the filtered feed so loadMore pages correctly
        return synchronized(feedList) {
            filteredFeed.lastOrNull()?.let { effectiveSortTime(it) }
        }
    }

    fun flushPendingFeed(): Int {
        var flushed = 0
        synchronized(feedList) {
            if (pendingFeedList.isNotEmpty()) {
                for (ev in pendingFeedList) {
                    if (passesFilter(ev) && filteredInsert(ev, effectiveSortTime(ev))) {
                        flushed++
                    }
                }
                pendingFeedList.clear()
                pendingFeedIds.clear()
            }
            newNotesCutoff = filteredFeed.firstOrNull()?.let { effectiveSortTime(it) }
                ?: feedList.firstOrNull()?.let { effectiveSortTime(it) }
                ?: (System.currentTimeMillis() / 1000)
        }
        _newNoteCount.value = 0
        if (flushed > 0) publishFeed()
        return flushed
    }

    /** Synchronously drain the new-notes buffer and force a feed publish (deterministic hook for tests and pull-to-refresh). */
    fun flushFeedSync() {
        flushPendingFeed()
        publishFeed()
    }

    fun resetNewNoteCount() {
        flushPendingFeed()
    }

    fun enableNewNoteCounting() {
        newNotesCutoff = synchronized(feedList) {
            filteredFeed.firstOrNull()?.let { effectiveSortTime(it) }
                ?: feedList.firstOrNull()?.let { effectiveSortTime(it) }
                ?: (System.currentTimeMillis() / 1000)
        }
        countNewNotes = true
    }

    fun purgeUser(pubkey: String) {
        synchronized(feedList) {
            val removed = feedList.filter { it.pubkey == pubkey }
            feedList.removeAll { it.pubkey == pubkey }
            removed.forEach { feedIds.remove(it.id) }
            filteredFeed.removeAll { it.pubkey == pubkey }
            removed.forEach { filteredFeedIds.remove(it.id) }
            val removedPending = pendingFeedList.filter { it.pubkey == pubkey }
            if (removedPending.isNotEmpty()) {
                pendingFeedList.removeAll { it.pubkey == pubkey }
                removedPending.forEach { pendingFeedIds.remove(it.id) }
                _newNoteCount.value = pendingFeedList.size
            }
        }
        synchronized(relayFeedList) {
            val removed = relayFeedList.filter { it.pubkey == pubkey }
            relayFeedList.removeAll { it.pubkey == pubkey }
            removed.forEach { relayFeedIds.remove(it.id) }
            if (removed.isNotEmpty()) _relayFeed.value = relayFeedList.toList()
        }
        // Evict from eventCache so blocked content doesn't appear in threads/quotes
        val snapshot = eventCache
        for ((id, event) in snapshot) {
            if (event.pubkey == pubkey) {
                eventCache.remove(id)
                seenEventIds.remove(id)  // allow re-entry if later unblocked
            }
        }
        synchronized(addressIndexLock) {
            addressIndex.entries.removeIf { entry ->
                if (entry.value.pubkey != pubkey) return@removeIf false
                addressIdIndex.remove(entry.value.id)
                true
            }
        }
        republishAvailability()
        _filterStateVersion.value++
        feedDirty.trySend(Unit)
    }

    fun trimSeenEvents(maxSize: Int = 50_000) {
        if (seenEventIds.size > maxSize) {
            seenEventIds.clear()
            // Re-add current feed IDs so they stay deduped
            synchronized(feedList) { feedIds.forEach { seenEventIds.add(it) } }
        }
    }



    fun searchNotes(query: String, limit: Int = 50): List<NostrEvent> {
        if (query.isBlank()) return emptyList()
        // Search LRU cache first across standard notes, media posts, and long-form articles
        val searchableKinds = setOf(1, 20, 30023)
        val cacheResults = eventCache.values
            .asSequence()
            .filter { it.kind in searchableKinds && it.content.contains(query, ignoreCase = true) }
            .sortedByDescending { it.created_at }
            .take(limit)
            .toList()
        // Merge with ObjectBox results for cross-session search
        val dbResults = eventPersistence?.searchNotes(query, limit) ?: emptyList()
        val seenIds = cacheResults.mapTo(HashSet()) { it.id }
        val merged = cacheResults + dbResults.filter { it.id !in seenIds }
        return merged.sortedByDescending { it.created_at }.take(limit)
    }

    /** Recent cached feed/article/media notes for local operator/hashtag filtering without text terms. */
    fun getRecentCachedNotes(limit: Int = 150): List<NostrEvent> {
        val searchableKinds = setOf(1, 20, 21, 22, 1068, 6969, 30023)
        return eventCache.values
            .asSequence()
            .filter { it.kind in searchableKinds }
            .sortedByDescending { it.created_at }
            .take(limit)
            .toList()
    }

    /**
     * Clear only the display state (feedList, feedIds, feedSortTime) without touching
     * seenEventIds or eventCache. This preserves dedup state so in-flight events from
     * non-feed subscriptions are still rejected on feed switch.
     */
    fun resetFeedDisplay() {
        synchronized(feedList) {
            feedList.clear()
            feedIds.clear()
            filteredFeed.clear()
            filteredFeedIds.clear()
            pendingFeedList.clear()
            pendingFeedIds.clear()
        }
        feedSortTime.evictAll()
        _feed.value = emptyList()
        _newNoteCount.value = 0
        countNewNotes = false
        newNotesCutoff = Long.MAX_VALUE
    }

    /**
     * Rebuild the feed display from eventCache. Used when switching feed types
     * (e.g. LIST → FOLLOWS) where resetFeedDisplay() cleared feedList/feedIds
     * but seenEventIds still contains all previously seen events — causing
     * relay-resent events to be silently deduped by addEvent().
     *
     * Scans eventCache for kind 1 root notes, re-inserts them via binaryInsert,
     * then emits the filtered feed. The optional [sinceTimestamp] limits which
     * events are re-inserted (defaults to 24h).
     */
    fun rebuildFeedFromCache(sinceTimestamp: Long = System.currentTimeMillis() / 1000 - 60 * 60 * 24) {
        val snapshot = eventCache
        var inserted = 0
        for ((_, event) in snapshot) {
            if (event.kind != 1 && event.kind != 20 && event.kind != 21 && event.kind != 22 && event.kind != 1068 && event.kind != 6969 && event.kind != 30023) continue
            if (event.created_at < sinceTimestamp) continue
            if (event.created_at > System.currentTimeMillis() / 1000 + 30) continue  // skip future-dated notes
            if (deletedEventsRepo?.isDeleted(event.id) == true) continue
            val keepAsTrustedRepost = isTrustedReposterPresent(event.id)
            if (!keepAsTrustedRepost) {
                if (muteRepo?.isEventMuted(event) == true) continue
                if (muteRepo?.isBlocked(event.pubkey) == true) continue
                if (isWotFiltered(event.pubkey, event.kind)) continue
                if (isFeedAuthorSpamFiltered(event)) continue
            }
            val threadRoot = Nip10.getRootId(event) ?: Nip10.getReplyTarget(event) ?: event.id
            if (muteRepo?.isThreadMuted(threadRoot) == true) continue
            val isReply = Nip10.isReply(event)
            if (isReply && !showRepliesInFeed) continue
            val sortTime = feedSortTime.get(event.id) ?: event.created_at
            binaryInsert(event, sortTime = sortTime)
            inserted++
        }
        rebuildFilteredFeed()
        android.util.Log.d("RLC", "[EventRepo] rebuildFeedFromCache: $inserted events re-inserted from cache (since=$sinceTimestamp)")
    }

    /** Re-apply the active WoT toggle to already-displayed feed items (pruning non-WoT items when enabled, or restoring cached items when disabled). */
    fun refilterFeedForWot() {
        resetFeedDisplay()
        rebuildFeedFromCache()
    }

    fun purgeThread(rootEventId: String) {
        val removed = mutableListOf<String>()
        synchronized(feedList) {
            val iter = feedList.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                if (e.kind != 1) continue
                val root = Nip10.getRootId(e) ?: Nip10.getReplyTarget(e) ?: e.id
                if (root == rootEventId) {
                    removed.add(e.id)
                    iter.remove()
                }
            }
            if (removed.isNotEmpty()) {
                val removedSet = removed.toSet()
                feedIds.removeAll(removedSet)
                filteredFeedIds.removeAll(removedSet)
                filteredFeed.removeAll { it.id in removedSet }
                if (pendingFeedIds.removeAll(removedSet)) {
                    pendingFeedList.removeAll { it.id in removedSet }
                    _newNoteCount.value = pendingFeedList.size
                }
            }
        }
        if (removed.isNotEmpty()) feedInserted.trySend(Unit)
    }

    fun isFeedAuthorSpamFiltered(event: NostrEvent, threshold: Float = 0.7f): Boolean {
        if (safetyPrefs?.spamFilterEnabled?.value != true) return false
        if (event.pubkey == currentUserPubkey) return false
        if (contactRepo?.isFollowing(event.pubkey) == true) return false
        if (safetyPrefs?.isSpamSafelisted(event.pubkey) == true) return false
        // Option 3: Deterministic Nostr bot/spam heuristics run before ML scoring.
        val deterministic = com.wisp.app.ml.DeterministicSpamFilter.evaluate(
            event = event,
            myPubkey = currentUserPubkey,
            isFollowing = { contactRepo?.isFollowing(it) == true },
            seenContentAuthors = spamSeenContentAuthors
        )
        if (deterministic.isSpam) return true
        val classifier = spamClassifier ?: return false
        val notes = (getRecentAuthorNotesFast(event.pubkey) + event).distinctBy { it.id }.take(10)
        val cached = spamAuthorCache?.get(event.pubkey, notes.size)
        if (cached != null) return cached >= threshold
        val inputs = notes.map { e -> com.wisp.app.ml.NoteInput(e.content, e.tags, e.created_at) }
        val score = classifier.score(inputs) ?: return false
        spamAuthorCache?.put(event.pubkey, score, inputs.size)
        return score >= threshold
    }

    fun isStrangerHashtagSpam(event: NostrEvent): Boolean {
        if (event.pubkey == currentUserPubkey) return false
        if (contactRepo?.isFollowing(event.pubkey) == true) return false
        return event.tags.count { it.size >= 2 && it[0] == "t" } > 5
    }

    fun isSearchEventSpamFiltered(event: NostrEvent, explicitAuthorScope: Boolean = false): Boolean {
        if (explicitAuthorScope) return false
        if (event.pubkey == currentUserPubkey) return false
        if (contactRepo?.isFollowing(event.pubkey) == true) return false
        if (isStrangerHashtagSpam(event)) return true
        val outOfWot = extendedNetworkRepo?.let {
            it.hasCachedNetwork() && !it.isInQualifiedNetwork(event.pubkey)
        } == true
        return isFeedAuthorSpamFiltered(event, threshold = if (outOfWot) 0.5f else 0.7f)
    }

    fun isCachedSpamAuthor(pubkey: String): Boolean {
        if (safetyPrefs?.spamFilterEnabled?.value != true) return false
        if (pubkey == currentUserPubkey) return false
        if (contactRepo?.isFollowing(pubkey) == true) return false
        if (safetyPrefs?.isSpamSafelisted(pubkey) == true) return false
        val cached = spamAuthorCache?.get(pubkey, 0) ?: return false
        val outOfWot = extendedNetworkRepo?.let {
            it.hasCachedNetwork() && !it.isInQualifiedNetwork(pubkey)
        } == true
        val threshold = if (outOfWot) 0.5f else 0.7f
        return cached >= threshold
    }

    private fun isRelayEventSpamOrWotFiltered(event: NostrEvent): Boolean {
        val netRepo = extendedNetworkRepo
        if (relayFeedWotOnly && netRepo != null && netRepo.hasCachedNetwork()) {
            if (event.pubkey != currentUserPubkey && !netRepo.isInQualifiedNetwork(event.pubkey)) {
                return true
            }
        }
        if (isWotFiltered(event.pubkey, event.kind)) return true
        if (isStrangerHashtagSpam(event)) return true
        val outOfWot = netRepo?.let {
            it.hasCachedNetwork() && !it.isInQualifiedNetwork(event.pubkey)
        } == true
        return isFeedAuthorSpamFiltered(event, threshold = if (outOfWot) 0.5f else 0.7f)
    }

    fun refilterSafety() {
        val removed = mutableListOf<String>()
        synchronized(feedList) {
            val iter = feedList.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                if (isTrustedReposterPresent(e.id)) continue
                val drop = isWotFiltered(e.pubkey, e.kind) ||
                    ((e.kind == 1 || e.kind == 20 || e.kind == 21 || e.kind == 22 ||
                        e.kind == 30023 || e.kind == Nip88.KIND_POLL || e.kind == Nip69.KIND_ZAP_POLL) &&
                        isFeedAuthorSpamFiltered(e))
                if (drop) {
                    removed.add(e.id)
                    iter.remove()
                }
            }
            if (removed.isNotEmpty()) {
                val removedSet = removed.toSet()
                feedIds.removeAll(removedSet)
                filteredFeedIds.removeAll(removedSet)
                filteredFeed.removeAll { it.id in removedSet }
                if (pendingFeedIds.removeAll(removedSet)) {
                    pendingFeedList.removeAll { it.id in removedSet }
                    _newNoteCount.value = pendingFeedList.size
                }
            }
        }
        if (removed.isNotEmpty()) feedDirty.trySend(Unit)

        synchronized(relayFeedList) {
            val relayRemoved = relayFeedList.filter { isRelayEventSpamOrWotFiltered(it) }
            if (relayRemoved.isNotEmpty()) {
                val removedSet = relayRemoved.mapTo(HashSet()) { it.id }
                relayFeedList.removeAll { it.id in removedSet }
                relayFeedIds.removeAll(removedSet)
                _relayFeed.value = relayFeedList.toList()
            }
        }
        _filterStateVersion.value++
    }

    private fun isEventHiddenByMute(e: NostrEvent, repo: MuteRepository): Boolean {
        if (repo.isBlocked(e.pubkey)) return true
        if ((e.kind == 1 || e.kind == Nip22.KIND_COMMENT || e.kind == 30023 || e.kind == 20 ||
            e.kind == 21 || e.kind == 22 || e.kind == Nip88.KIND_POLL || e.kind == Nip69.KIND_ZAP_POLL) &&
            repo.isEventMuted(e)
        ) {
            return true
        }
        if (e.kind == 1 || e.kind == Nip22.KIND_COMMENT) {
            val root = Nip22.getRootScopeId(e) ?: Nip10.getRootId(e) ?: Nip10.getReplyTarget(e) ?: e.id
            if (repo.isThreadMuted(root)) return true
        }
        return false
    }

    /**
     * Drop events from active feeds and cache that match any active mute rule
     * (blocked pubkeys, muted words/hashtags, or muted threads).
     */
    fun purgeAllMuted() {
        val repo = muteRepo ?: return
        val removed = mutableListOf<String>()
        synchronized(feedList) {
            val iter = feedList.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                if (isTrustedReposterPresent(e.id)) continue
                if (isEventHiddenByMute(e, repo)) {
                    removed.add(e.id)
                    iter.remove()
                }
            }
            if (removed.isNotEmpty()) {
                val removedSet = removed.toSet()
                feedIds.removeAll(removedSet)
                filteredFeedIds.removeAll(removedSet)
                filteredFeed.removeAll { it.id in removedSet }
                if (pendingFeedIds.removeAll(removedSet)) {
                    pendingFeedList.removeAll { it.id in removedSet }
                    _newNoteCount.value = pendingFeedList.size
                }
            }
        }
        synchronized(relayFeedList) {
            val relayRemoved = relayFeedList.filter { isEventHiddenByMute(it, repo) }
            if (relayRemoved.isNotEmpty()) {
                relayFeedList.removeAll { isEventHiddenByMute(it, repo) }
                relayRemoved.forEach { relayFeedIds.remove(it.id) }
                _relayFeed.value = relayFeedList.toList()
            }
        }
        for ((id, ev) in eventCache) {
            if (isTrustedReposterPresent(id)) continue
            if (isEventHiddenByMute(ev, repo)) {
                eventCache.remove(id)
                seenEventIds.remove(id)
            }
        }
        if (removed.isNotEmpty()) feedDirty.trySend(Unit)
        _filterStateVersion.value++
    }

    /**
     * Drop events from the current feed that now match a muted word/hashtag —
     * e.g. after the user adds one in Safety settings.
     */
    fun purgeMutedWords() {
        purgeAllMuted()
    }

    // -- Isolated relay feed methods --

    fun addRelayFeedEvent(event: NostrEvent) {
        if (event.created_at > System.currentTimeMillis() / 1000 + 30) return
        if (muteRepo?.isBlocked(event.pubkey) == true) return
        if (deletedEventsRepo?.isDeleted(event.id) == true) return
        if (isWotFiltered(event.pubkey, event.kind)) return
        if (event.kind != 6 && event.kind != 16) {
            if (muteRepo?.isEventMuted(event) == true) return
            if (isRelayEventSpamOrWotFiltered(event)) return
        }

        when (event.kind) {
            1 -> {
                val threadRoot = Nip10.getRootId(event) ?: Nip10.getReplyTarget(event) ?: event.id
                if (muteRepo?.isThreadMuted(threadRoot) == true) return
                val isReply = Nip10.isReply(event)
                if (!isReply || showRepliesInFeed) {
                    eventCache[event.id] = event
                    relayHintStore?.extractHintsFromTags(event)
                    relayFeedBinaryInsert(event)
                }
            }
            Nip88.KIND_POLL, Nip69.KIND_ZAP_POLL -> {
                eventCache[event.id] = event
                relayHintStore?.extractHintsFromTags(event)
                relayFeedBinaryInsert(event)
            }
            30023 -> {
                eventCache[event.id] = event
                relayHintStore?.extractHintsFromTags(event)
                relayFeedBinaryInsert(event)
            }
            20, 21, 22 -> {
                eventCache[event.id] = event
                relayHintStore?.extractHintsFromTags(event)
                relayFeedBinaryInsert(event)
            }
            6, 16 -> {
                if (event.content.isNotBlank()) {
                    try {
                        val inner = NostrEvent.fromJson(event.content)
                        if (muteRepo?.isBlocked(inner.pubkey) == true) return
                        if (muteRepo?.isEventMuted(inner) == true) return
                        val innerRoot = Nip10.getRootId(inner) ?: Nip10.getReplyTarget(inner) ?: inner.id
                        if (muteRepo?.isThreadMuted(innerRoot) == true) return
                        if (isRelayEventSpamOrWotFiltered(inner)) return
                        // Track repost metadata for badges
                        recordRepost(event, inner)
                        val isReply = Nip10.isReply(inner)
                        if (!isReply || showRepliesInFeed) {
                            eventCache[inner.id] = inner
                            relayHintStore?.extractHintsFromTags(inner)
                            feedSortTime.put(inner.id, event.created_at)
                            relayFeedBinaryInsert(inner, sortTime = event.created_at)
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun addTrendingFeedEvent(event: NostrEvent) {
        if (event.created_at > System.currentTimeMillis() / 1000 + 30) return
        if (muteRepo?.isBlocked(event.pubkey) == true) return
        if (deletedEventsRepo?.isDeleted(event.id) == true) return
        if (isWotFiltered(event.pubkey, event.kind)) return
        if (event.kind != 6 && event.kind != 16) {
            if (muteRepo?.isEventMuted(event) == true) return
            if (event.tags.count { it.size >= 2 && it[0] == "t" } > 5) return
            val outOfWot = extendedNetworkRepo?.let {
                it.hasCachedNetwork() && !it.isInQualifiedNetwork(event.pubkey)
            } == true
            if (isFeedAuthorSpamFiltered(event, threshold = if (outOfWot) 0.5f else 0.7f)) return
        }

        when (event.kind) {
            1 -> {
                val threadRoot = Nip10.getRootId(event) ?: Nip10.getReplyTarget(event) ?: event.id
                if (muteRepo?.isThreadMuted(threadRoot) == true) return
                val isReply = Nip10.isReply(event)
                if (!isReply || showRepliesInFeed) {
                    eventCache[event.id] = event
                    relayHintStore?.extractHintsFromTags(event)
                    trendingFeedAppend(event)
                }
            }
            Nip88.KIND_POLL, Nip69.KIND_ZAP_POLL -> {
                eventCache[event.id] = event
                relayHintStore?.extractHintsFromTags(event)
                trendingFeedAppend(event)
            }
            30023 -> {
                eventCache[event.id] = event
                relayHintStore?.extractHintsFromTags(event)
                trendingFeedAppend(event)
            }
            20, 21, 22 -> {
                eventCache[event.id] = event
                relayHintStore?.extractHintsFromTags(event)
                trendingFeedAppend(event)
            }
            6, 16 -> {
                if (event.content.isNotBlank()) {
                    try {
                        val inner = NostrEvent.fromJson(event.content)
                        if (muteRepo?.isBlocked(inner.pubkey) == true) return
                        if (muteRepo?.isEventMuted(inner) == true) return
                        if (isWotFiltered(inner.pubkey, inner.kind)) return
                        if (inner.tags.count { it.size >= 2 && it[0] == "t" } > 5) return
                        val innerOutOfWot = extendedNetworkRepo?.let {
                            it.hasCachedNetwork() && !it.isInQualifiedNetwork(inner.pubkey)
                        } == true
                        if (isFeedAuthorSpamFiltered(inner, threshold = if (innerOutOfWot) 0.5f else 0.7f)) return
                        recordRepost(event, inner)
                        val isReply = Nip10.isReply(inner)
                        if (!isReply || showRepliesInFeed) {
                            eventCache[inner.id] = inner
                            relayHintStore?.extractHintsFromTags(inner)
                            feedSortTime.put(inner.id, event.created_at)
                            trendingFeedAppend(inner)
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private fun trendingFeedAppend(event: NostrEvent) {
        synchronized(relayFeedList) {
            val count = trendingAuthorCounts[event.pubkey] ?: 0
            if (count >= 2) return
            if (!relayFeedIds.add(event.id)) return
            trendingAuthorCounts[event.pubkey] = count + 1
            relayFeedList.add(event)  // append to end — preserves relay ordering
        }
        trackIncoming(event)
        relayFeedInserted.trySend(Unit)
    }

    fun rerankTrendingFeed(metric: com.wisp.app.viewmodel.TrendingMetric) {
        val snapshot = synchronized(relayFeedList) {
            if (relayFeedList.size <= 1) return
            fun scoreOf(e: NostrEvent): Long = when (metric) {
                com.wisp.app.viewmodel.TrendingMetric.REACTIONS -> getReactionCount(e.id).toLong()
                com.wisp.app.viewmodel.TrendingMetric.REPLIES -> getReplyCount(e.id).toLong()
                com.wisp.app.viewmodel.TrendingMetric.REPOSTS -> getRepostCount(e.id).toLong()
                com.wisp.app.viewmodel.TrendingMetric.ZAPS -> getZapSats(e.id)
            }
            fun wotBoost(pubkey: String): Int = when {
                contactRepo?.isFollowing(pubkey) == true -> 2
                extendedNetworkRepo?.let { it.hasCachedNetwork() && it.isInQualifiedNetwork(pubkey) } == true -> 1
                else -> 0
            }
            val anyPositive = relayFeedList.any { scoreOf(it) > 0L }
            if (!anyPositive) return
            relayFeedList.sortWith(
                compareByDescending<NostrEvent> { scoreOf(it) }
                    .thenByDescending { wotBoost(it.pubkey) }
                    .thenByDescending { it.created_at }
            )
            relayFeedList.toList()
        }
        _relayFeed.value = snapshot
    }

    private fun relayFeedBinaryInsert(event: NostrEvent, sortTime: Long = event.created_at) {
        synchronized(relayFeedList) {
            if (event.id in relayFeedIds) return
            // Option 1: Direct follows and self stay uncapped; unfollowed authors
            // (including 2nd-degree WoT) are capped at MAX_UNFOLLOWED_NOTES_PER_FEED.
            val isDirectFollowOrSelf = event.pubkey == currentUserPubkey ||
                contactRepo?.isFollowing(event.pubkey) == true
            if (!isDirectFollowOrSelf && relayFeedList.count { it.pubkey == event.pubkey } >= MAX_UNFOLLOWED_NOTES_PER_FEED) return
            relayFeedIds.add(event.id)
            var low = 0
            var high = relayFeedList.size
            while (low < high) {
                val mid = (low + high) / 2
                if (effectiveSortTime(relayFeedList[mid]) > sortTime) low = mid + 1 else high = mid
            }
            relayFeedList.add(low, event)
        }
        trackIncoming(event)
        relayFeedInserted.trySend(Unit)
    }

    internal fun relayFeedSnapshot(): List<NostrEvent> =
        synchronized(relayFeedList) { relayFeedList.toList() }

    fun clearRelayFeed() {
        synchronized(relayFeedList) {
            relayFeedList.clear()
            relayFeedIds.clear()
            trendingAuthorCounts.clear()
        }
        _relayFeed.value = emptyList()
    }

    fun getOldestRelayFeedTimestamp(): Long? {
        return synchronized(relayFeedList) {
            relayFeedList.lastOrNull()?.let { effectiveSortTime(it) }
        }
    }

    fun clearFeed() {
        resetFeedDisplay()
        eventCache.clear()
        authorRecentNotes.clear()
        seenEventIds.clear()
        privateEventIds.clear()
        forYouEventSources.clear()
        spamSeenContentAuthors.clear()
        synchronized(addressIndexLock) {
            addressIndex.clear()
            addressIdIndex.clear()
        }
        synchronized(this) {
            pendingAvailabilityIds.clear()
            pendingAvailabilityAddresses.clear()
        }
        republishAvailability()
    }

    fun clearAll() {
        _authorFilter.value = null
        clearFeed()
        clearRelayFeed()
        replyCounts.evictAll()
        zapSats.evictAll()
        scrupleTipGrains.evictAll()
        userScrupleTippedIds.clear()
        countedScrupleTipIds.clear()
        eventRelays.evictAll()
        repostAuthors.evictAll()
        repostEvents.evictAll()
        repostTargetsByEventId.evictAll()
        reactionCounts.evictAll()
        userReactions.evictAll()
        reactionDetails.evictAll()
        reactionEmojiUrls.evictAll()
        zapDetails.evictAll()
        userReposts.evictAll()
        userZaps.evictAll()
        countedReactionIds.evictAll()
        countedZapIds.evictAll()
        countedReplyIds.evictAll()
        rootReplyIds.clear()
        _profileVersion.value = 0
        _quotedEventVersion.value = 0
        _replyCountVersion.value = 0
        _zapVersion.value = 0
        _relaySourceVersion.value = 0
        _reactionVersion.value = 0
        // Complete-on-close would strand still-collecting screens; re-publish instead so
        // every keyed observer re-snapshots the cleared state.
        synchronized(this) { observationVersion++ }
        eventVersionFlows.publishAll()
        profileVersionFlows.publishAll()
        pendingEventVersionIds.clear()
        pendingProfileVersionKeys.clear()
    }

    companion object {
        internal const val MAX_UNFOLLOWED_NOTES_PER_FEED = 2
    }
}
