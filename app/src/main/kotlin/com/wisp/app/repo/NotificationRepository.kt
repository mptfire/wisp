package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import android.util.LruCache
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip22
import com.wisp.app.nostr.Nip30
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.Nip57
import com.wisp.app.nostr.Nip69
import com.wisp.app.nostr.Nip88
import com.wisp.app.nostr.NipScrupleTips
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrUriData
import com.wisp.app.nostr.FlatNotificationItem
import com.wisp.app.nostr.NotificationGroup
import com.wisp.app.nostr.NotificationSummary
import com.wisp.app.nostr.NotificationType
import com.wisp.app.nostr.ZapEntry
import money.scruple.ecash.ScrupleToken
import money.scruple.ecash.TokenInfo
import money.scruple.ecash.TokenLockInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class NotificationRepository(
    private val context: Context,
    pubkeyHex: String?,
    private val muteRepo: MuteRepository? = null,
    private val eventRepo: EventRepository? = null
) {
    var spamClassifier: com.wisp.app.ml.NSpamClassifier? = null
    var spamAuthorCache: SpamAuthorCache? = null
    var safetyPrefs: SafetyPreferences? = null
    var contactRepo: ContactRepository? = null
    var extendedNetworkRepo: com.wisp.app.repo.ExtendedNetworkRepository? = null

    @Volatile private var currentPubkeyHex: String? = pubkeyHex

    private var prefs: SharedPreferences =
        context.getSharedPreferences("wisp_notif_${pubkeyHex ?: "anon"}", Context.MODE_PRIVATE)

    private val seenEvents = LruCache<String, Boolean>(2000)

    /**
     * IDs of the user's own recent events, mirrored from EventRouter.myOwnEventIds.
     * Used as a fallback ownership check when the referenced event has been evicted
     * from the LRU cache (so eventRepo.getEvent() returns null).
     */
    @Volatile var myOwnEventIds: Set<String> = emptySet()

    private val lock = Any()
    private val groupMap = mutableMapOf<String, NotificationGroup>()
    private val zapEventIdsByGroup = mutableMapOf<String, MutableSet<String>>()
    private val rebuildScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val rebuildSignals = Channel<Unit>(Channel.CONFLATED)

    private val _notifications = MutableStateFlow<List<NotificationGroup>>(emptyList())
    val notifications: StateFlow<List<NotificationGroup>> = _notifications

    private val flatItems = mutableListOf<FlatNotificationItem>()
    private val flatItemIds = mutableSetOf<String>()
    private val countedScrupleNoteKeys = mutableSetOf<String>()

    /** Offline decoder for `kind:9322` `scashA...` tokens; injectable for JVM unit tests. */
    internal var scrupleTokenInspector: (String) -> TokenInfo? = { token ->
        try {
            ScrupleToken.inspectOrNull(token)
        } catch (_: Throwable) {
            null
        }
    }

    /** Offline verifier for `kind:9322` `salt` attribution; injectable for JVM unit tests. */
    internal var scrupleContextVerifier: (String, String, String) -> Boolean = { token, ctxHash, salt ->
        try {
            ScrupleToken.verifyContext(token, ctxHash, salt)
        } catch (_: Throwable) {
            false
        }
    }

    internal var scrupleBlake3: (ByteArray) -> String = { data ->
        ScrupleToken.blake3Hex(data)
    }
    private val _flatNotifications = MutableStateFlow<List<FlatNotificationItem>>(emptyList())
    val flatNotifications: StateFlow<List<FlatNotificationItem>> = _flatNotifications

    private val _summary24h = MutableStateFlow(NotificationSummary())
    val summary24h: StateFlow<NotificationSummary> = _summary24h

    private val _hasUnread = MutableStateFlow(false)
    val hasUnread: StateFlow<Boolean> = _hasUnread

    private val _zapReceived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val zapReceived: SharedFlow<Unit> = _zapReceived

    @Volatile var appIsActive: Boolean = true

    /** Only play sounds for events created after this timestamp (app start time). */
    @Volatile var soundEligibleAfter: Long = System.currentTimeMillis() / 1000

    @Volatile var isViewing: Boolean = false

    @Volatile private var lastReadTimestamp: Long = prefs.getLong(KEY_LAST_READ, 0L)
    @Volatile private var latestNotifTs: Long = prefs.getLong(KEY_LATEST_NOTIF_TS, 0L)

    private val _replyReceived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val replyReceived: SharedFlow<Unit> = _replyReceived

    private val _notifReceived = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val notifReceived: SharedFlow<Int> = _notifReceived

    init {
        rebuildScope.launch {
            for (signal in rebuildSignals) {
                // One frame is enough to coalesce bursts from a single relay
                // batch without making single-arrival updates feel sluggish.
                delay(16)
                while (rebuildSignals.tryReceive().isSuccess) Unit
                synchronized(lock) {
                    rebuildSortedList()
                }
            }
        }
    }

    fun shutdown() {
        rebuildScope.cancel()
    }

    fun getLatestNotifTimestamp(): Long? = if (latestNotifTs > 0) latestNotifTs else null

    /**
     * Add a group chat reply (kind 9) as a reply notification.
     * Called from GroupListViewModel when a kind 9 message with a q-tag reply targets one of our messages.
     */
    fun addGroupChatReply(event: NostrEvent, myPubkey: String, replyToId: String, groupId: String) {
        if (event.pubkey == myPubkey) return
        if (muteRepo?.isBlocked(event.pubkey) == true) return
        if (muteRepo?.isEventMuted(event) == true) return
        if (isWotFiltered(event)) return
        synchronized(lock) {
            if (seenEvents.get(event.id) != null) return
            seenEvents.put(event.id, true)
            if (event.created_at > latestNotifTs) {
                latestNotifTs = event.created_at
                prefs.edit().putLong(KEY_LATEST_NOTIF_TS, event.created_at).apply()
            }

            val key = "reply:${event.id}"
            groupMap[key] = NotificationGroup.ReplyNotification(
                groupId = key,
                senderPubkey = event.pubkey,
                replyEventId = event.id,
                referencedEventId = replyToId,
                referencedEventHints = emptyList(),
                latestTimestamp = event.created_at
            )

            val flatReplyId = "reply:${event.id}"
            if (flatItemIds.add(flatReplyId)) {
                flatItems.add(FlatNotificationItem(
                    id = flatReplyId,
                    type = NotificationType.REPLY,
                    actorPubkey = event.pubkey,
                    referencedEventId = replyToId,
                    timestamp = event.created_at,
                    replyEventId = event.id,
                    groupChatId = groupId,
                    blockHeight = event.blockHeight()
                ))
            }

            if (event.created_at > lastReadTimestamp) {
                if (isViewing) {
                    lastReadTimestamp = event.created_at
                    prefs.edit().putLong(KEY_LAST_READ, event.created_at).apply()
                } else {
                    _hasUnread.value = true
                }
                if (event.created_at >= soundEligibleAfter && appIsActive) {
                    _replyReceived.tryEmit(Unit)
                }
            }
            scheduleRebuildSortedList()
        }
    }

    /**
     * Web of trust gate shared by all notification entry points. Fails open only
     * when no network cache exists at all — a stale cache still filters, using
     * its qualified set as a best-effort approximation.
     */
    private fun isWotFiltered(event: NostrEvent): Boolean {
        if (safetyPrefs?.wotFilterNotificationsEnabled?.value != true) return false
        val netRepo = extendedNetworkRepo ?: return false
        if (!netRepo.hasCachedNetwork()) return false
        val pubkeyToCheck = if (event.kind == 9735) {
            eventRepo?.resolveZapSenderCachedOrNull(event)?.first ?: event.pubkey
        } else event.pubkey
        return !netRepo.isInQualifiedNetwork(pubkeyToCheck)
    }

    /**
     * Re-apply the web of trust filter to notifications already accepted while the
     * graph was missing or the filter was off. Called when the filter toggles on or
     * a network cache arrives. Rows removed here are not resurrected when the filter
     * is toggled back off — the list repopulates from persistence on next launch.
     */
    fun refilterWot() {
        if (safetyPrefs?.wotFilterNotificationsEnabled?.value != true) return
        val netRepo = extendedNetworkRepo ?: return
        if (!netRepo.hasCachedNetwork()) return
        fun allowed(pubkey: String) = netRepo.isInQualifiedNetwork(pubkey)
        synchronized(lock) {
            val toRemove = mutableListOf<String>()
            val toUpdate = mutableListOf<NotificationGroup>()
            for ((key, group) in groupMap) {
                when (group) {
                    is NotificationGroup.ReplyNotification ->
                        if (!allowed(group.senderPubkey)) toRemove.add(key)
                    is NotificationGroup.QuoteNotification ->
                        if (!allowed(group.senderPubkey)) toRemove.add(key)
                    is NotificationGroup.MentionNotification ->
                        if (!allowed(group.senderPubkey)) toRemove.add(key)
                    is NotificationGroup.ReactionGroup -> {
                        val reactions = group.reactions
                            .mapValues { (_, pks) -> pks.filter { allowed(it) } }
                            .filterValues { it.isNotEmpty() }
                        val zaps = group.zapEntries.filter { allowed(it.pubkey) }
                        if (reactions.isEmpty() && zaps.isEmpty()) {
                            toRemove.add(key)
                        } else if (reactions != group.reactions || zaps.size != group.zapEntries.size) {
                            toUpdate.add(group.copy(
                                reactions = reactions,
                                reactionTimestamps = group.reactionTimestamps.filterKeys { allowed(it) },
                                zapEntries = zaps
                            ))
                        }
                    }
                }
            }
            val removedFlatIds = flatItems.filter { !allowed(it.actorPubkey) }.map { it.id }
            if (toRemove.isEmpty() && toUpdate.isEmpty() && removedFlatIds.isEmpty()) return
            toRemove.forEach { groupMap.remove(it) }
            toUpdate.forEach { groupMap[it.groupId] = it }
            zapEventIdsByGroup.keys.retainAll(groupMap.keys)
            if (removedFlatIds.isNotEmpty()) {
                val removedSet = removedFlatIds.toSet()
                flatItems.removeAll { it.id in removedSet }
                removedFlatIds.forEach { flatItemIds.remove(it) }
            }
            _hasUnread.value = groupMap.values.any { it.latestTimestamp > lastReadTimestamp }
            scheduleRebuildSortedList()
        }
    }

    fun addEvent(event: NostrEvent, myPubkey: String, replyToMyEvent: Boolean = false, source: String = "") {
        // Reject events whose target pubkey does not match the active account.
        // Catches stale in-flight coroutines (e.g. ObjectBox seeding) that captured
        // a pubkey from a previous account and are still running after a switch.
        val currentOwner = currentPubkeyHex
        if (currentOwner != null && myPubkey != currentOwner) {
            if (DiagnosticLogger.isEnabled) {
                DiagnosticLogger.log("NOTIF", "REJECTED:stale_pubkey id=${event.id.take(12)} " +
                    "kind=${event.kind} myPubkey=${myPubkey.take(8)} currentOwner=${currentOwner.take(8)} source=$source")
            }
            return
        }
        if (event.pubkey == myPubkey) return
        // Defense-in-depth: reject events from blocked users or muted words/hashtags.
        // For zap receipts, event.pubkey is the lightning service — check the actual zapper too.
        if (muteRepo?.isBlocked(event.pubkey) == true) return
        if (event.kind in intArrayOf(1, Nip22.KIND_COMMENT, Nip53.KIND_LIVE_CHAT_MESSAGE, 30023, 20, 21, 22, Nip88.KIND_POLL, Nip69.KIND_ZAP_POLL) &&
            muteRepo?.isEventMuted(event) == true
        ) return
        if (event.kind == 9735) {
            // Non-blocking lookup: if the LNURL origin isn't cached yet, schedule async resolution
            // and bail before seenEvents marks this receipt so onVerifiedZapReceipt delivers it.
            val expected = eventRepo?.expectedZapAuthorCachedOrSchedule(event) ?: return
            val zapperPubkey = eventRepo?.resolveZapSenderCachedOrNull(event)?.first
            if (zapperPubkey != null && muteRepo?.isBlocked(zapperPubkey) == true) return
            if (expected.isEmpty()) return
        }
        if (isWotFiltered(event)) return
        val hasPTag = event.tags.any { it.size >= 2 && it[0] == "p" && it[1] == myPubkey }
        // Kind 6 / 16 reposts may omit the p-tag; callers must pre-filter repost ownership.
        // replyToMyEvent bypasses p-tag check for kind 1 / 1111 replies found via e-tag subscription.
        if (!hasPTag && event.kind != 6 && event.kind != 16 && event.kind != Nip88.KIND_POLL_RESPONSE &&
            !(replyToMyEvent && (event.kind == 1 || event.kind == Nip22.KIND_COMMENT))) {
            if (DiagnosticLogger.isEnabled) {
                DiagnosticLogger.log("NOTIF", "REJECTED:no_ptag id=${event.id.take(12)} kind=${event.kind} " +
                    "pubkey=${event.pubkey.take(8)} myPubkey=${myPubkey.take(8)} source=$source " +
                    "hasPTag=false replyToMyEvent=$replyToMyEvent")
            }
            return
        }
        // Kind 1311 (NIP-53 live chat): every chat message in a stream carries a `p` tag for the
        // host. Only notify on live chat messages that actually reply (carry an `e` tag), mention
        // our pubkey in content, or tag us in someone else's stream.
        if (event.kind == Nip53.KIND_LIVE_CHAT_MESSAGE) {
            val aTagRef = Nip53.getChatActivityRef(event)
            val streamHost = aTagRef?.split(":")?.getOrNull(1)?.lowercase()
            val isMyOwnStream = streamHost != null && streamHost.equals(myPubkey, ignoreCase = true)
            val hasReplyETag = event.tags.any { it.size >= 2 && it[0] == "e" }
            val mentionsMeInText = event.content.contains("nostr:") &&
                Regex("""nostr:(npub1[0-9a-z]+|nprofile1[0-9a-z]+)""", RegexOption.IGNORE_CASE)
                    .findAll(event.content)
                    .any { m ->
                        when (val d = Nip19.decodeNostrUri(m.value)) {
                            is NostrUriData.ProfileRef -> d.pubkey.equals(myPubkey, ignoreCase = true)
                            else -> false
                        }
                    }
            if (isMyOwnStream && !hasReplyETag && !mentionsMeInText) {
                return
            }
        }
        // Kind 1018 poll votes: notify if the poll is cached as ours OR tracked in myOwnEventIds
        if (event.kind == Nip88.KIND_POLL_RESPONSE) {
            val pollId = Nip88.getPollEventId(event)
            val pollEvent = pollId?.let { eventRepo?.getEvent(it) }
            val isOwnPoll = when {
                pollEvent != null -> pollEvent.pubkey == myPubkey
                pollId != null -> pollId in myOwnEventIds
                else -> false
            }
            if (!isOwnPoll) return
        }
        // Reactions, reposts, and zaps: only notify if the referenced event is ours.
        // A p-tag on these events can come from thread inheritance (the original note
        // being reacted to was in a thread the user participated in), so a p-tag match
        // alone is not sufficient.
        // If the referenced event is cached we can check authorship directly. If it has
        // been evicted from the LRU cache, we fall back to myOwnEventIds (the set of IDs
        // used to build the notif-replies-etag subscription) — if the ID is not there
        // either, we reject rather than risk a false positive.
        if (event.kind == 6 || event.kind == 16 || event.kind == 7 || event.kind == 9735) {
            val referencedId = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
            val referencedEvent = referencedId?.let { eventRepo?.getEvent(it) }
            val isOwnEvent = when {
                referencedEvent != null -> referencedEvent.pubkey == myPubkey
                referencedId != null -> referencedId in myOwnEventIds
                // No e-tag: profile/DM zap addressed directly to us via p-tag.
                // The relay subscription already filtered by p-tag = myPubkey so this is safe.
                else -> event.kind == 9735 && event.tags.any { it.size >= 2 && it[0] == "p" && it[1] == myPubkey }
            }
            if (!isOwnEvent) {
                if (DiagnosticLogger.isEnabled) {
                    val refOwner = referencedEvent?.pubkey?.take(8) ?: if (referencedId != null) "not_cached" else "no_ref"
                    DiagnosticLogger.log("NOTIF", "REJECTED:not_our_event id=${event.id.take(12)} kind=${event.kind} " +
                        "refId=${referencedId?.take(12)} refOwner=$refOwner source=$source")
                }
                return
            }
        }

        // Score reply authors for spam *before* taking the lock. Feature
        // extraction runs several regex passes over up to ten notes per
        // author; doing it under the lock stalls every caller — including
        // the main thread — long enough to trip the input-dispatch ANR.
        if (event.kind == 1 || event.kind == Nip22.KIND_COMMENT) warmSpamScore(event)

        // Cryptographically decode & verify kind:9322 Scruple Tip tokens off-lock so native
        // FFI never stalls main-thread lock holders and spoofed tags cannot fake notifications.
        val prevalidatedScrupleTip = if (event.kind == NipScrupleTips.KIND) {
            prevalidateScrupleTipEvent(
                event = event,
                myPubkey = myPubkey,
                tokenInspector = scrupleTokenInspector,
                contextVerifier = scrupleContextVerifier,
                blake3Fn = scrupleBlake3
            ) ?: return
        } else null

        synchronized(lock) {
            // Atomic check-then-put inside lock to prevent race when the same
            // event arrives from multiple relays concurrently (e.g. user-engage
            // subscriptions bypass RelayPool dedup).
            if (seenEvents.get(event.id) != null) return
            seenEvents.put(event.id, true)
            if (event.created_at > latestNotifTs) {
                latestNotifTs = event.created_at
                prefs.edit().putLong(KEY_LATEST_NOTIF_TS, event.created_at).apply()
            }

            val threadRoot = resolveThreadRoot(event)
            if (threadRoot != null && muteRepo?.isThreadMuted(threadRoot) == true) return

            val merged = when (event.kind) {
                6, 16 -> mergeRepost(event)
                7 -> mergeReaction(event)
                1, Nip22.KIND_COMMENT, Nip53.KIND_LIVE_CHAT_MESSAGE -> mergeKind1(event)
                9735 -> mergeZap(event)
                NipScrupleTips.KIND -> mergeScrupleTip(event, myPubkey, prevalidatedScrupleTip!!)
                Nip88.KIND_POLL_RESPONSE -> mergeVote(event)
                else -> false
            }
            if (!merged) return

            if (DiagnosticLogger.isEnabled) {
                val ownershipStatus = if (event.kind in intArrayOf(6, 16, 7, 9735)) {
                    val refId = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
                    val refEvent = refId?.let { eventRepo?.getEvent(it) }
                    when {
                        refEvent?.pubkey == myPubkey -> "cached_ours"
                        refEvent != null -> "cached_others"
                        refId != null && refId in myOwnEventIds -> "fallback_ours"
                        else -> "not_cached"
                    }
                } else "n/a"
                val logMsg = "ACCEPTED id=${event.id.take(12)} kind=${event.kind} " +
                    "pubkey=${event.pubkey.take(8)} source=$source " +
                    "hasPTag=$hasPTag ownership=$ownershipStatus"
                DiagnosticLogger.log("NOTIF", logMsg)
                if (!hasPTag) {
                    DiagnosticLogger.log("CANARY", "accepted_without_ptag id=${event.id.take(12)} " +
                        "kind=${event.kind} source=$source replyToMyEvent=$replyToMyEvent")
                }
            }

            if (event.created_at > lastReadTimestamp) {
                if (isViewing) {
                    lastReadTimestamp = event.created_at
                    prefs.edit().putLong(KEY_LAST_READ, event.created_at).apply()
                } else {
                    _hasUnread.value = true
                }
                if (event.created_at >= soundEligibleAfter && appIsActive) {
                    when (event.kind) {
                        9735, NipScrupleTips.KIND -> _zapReceived.tryEmit(Unit)
                        1, Nip22.KIND_COMMENT -> {
                            // Replies get the ICQ flower effect; quotes/mentions get generic blip
                            val isQuote = event.tags.any { it.size >= 2 && it[0] == "q" }
                            val isReply = !isQuote && Nip10.getReplyTarget(event) != null
                            if (isReply) _replyReceived.tryEmit(Unit)
                            else _notifReceived.tryEmit(event.kind)
                        }
                        else -> _notifReceived.tryEmit(event.kind)
                    }
                }
            }
            scheduleRebuildSortedList()
        }
    }

    fun markRead() {
        _hasUnread.value = false
        val latestTimestamp = _notifications.value.firstOrNull()?.latestTimestamp ?: return
        if (latestTimestamp > lastReadTimestamp) {
            lastReadTimestamp = latestTimestamp
            prefs.edit().putLong(KEY_LAST_READ, latestTimestamp).apply()
        }
    }

    fun clear(clearPersisted: Boolean = false) {
        synchronized(lock) {
            seenEvents.evictAll()
            groupMap.clear()
            zapEventIdsByGroup.clear()
            flatItems.clear()
            flatItemIds.clear()
            countedScrupleNoteKeys.clear()
            _notifications.value = emptyList()
            _flatNotifications.value = emptyList()
            _summary24h.value = NotificationSummary()
            _hasUnread.value = false
            soundEligibleAfter = System.currentTimeMillis() / 1000
            myOwnEventIds = emptySet()
            if (clearPersisted) {
                prefs.edit().clear().apply()
                lastReadTimestamp = 0L
                latestNotifTs = 0L
            }
        }
        // DO NOT reset latestNotifTs or wipe prefs here — `prefs` may still
        // point to the outgoing account during switch. `reload()` re-points
        // prefs and re-reads these timestamps from the correct file.
    }

    /** Re-keys the repository to a new account: wipes in-memory state and
     *  re-points `prefs` to the new account's file. */
    fun reload(newPubkeyHex: String?) {
        clear()
        synchronized(lock) {
            currentPubkeyHex = newPubkeyHex
            prefs = context.getSharedPreferences("wisp_notif_${newPubkeyHex ?: "anon"}", Context.MODE_PRIVATE)
            @Suppress("ktlint:standard:property-naming")
            lastReadTimestamp = prefs.getLong("last_read_timestamp", 0L)
            @Suppress("ktlint:standard:property-naming")
            latestNotifTs = prefs.getLong("latest_notif_ts", 0L)
        }
    }

    fun purgeUser(pubkey: String) = synchronized(lock) {
        val toRemove = mutableListOf<String>()
        val toUpdate = mutableMapOf<String, NotificationGroup>()

        for ((key, group) in groupMap) {
            when (group) {
                is NotificationGroup.ReactionGroup -> {
                    val filtered = group.reactions.mapValues { (_, pks) -> pks.filter { it != pubkey } }
                        .filter { it.value.isNotEmpty() }
                    val filteredZaps = group.zapEntries.filter { it.pubkey != pubkey }
                    if (filtered.isEmpty() && filteredZaps.isEmpty()) toRemove.add(key)
                    else toUpdate[key] = group.copy(
                        reactions = filtered,
                        reactionTimestamps = group.reactionTimestamps - pubkey,
                        zapEntries = filteredZaps
                    )
                }
                is NotificationGroup.ReplyNotification -> {
                    if (group.senderPubkey == pubkey) toRemove.add(key)
                }
                is NotificationGroup.QuoteNotification -> {
                    if (group.senderPubkey == pubkey) toRemove.add(key)
                }
                is NotificationGroup.MentionNotification -> {
                    if (group.senderPubkey == pubkey) toRemove.add(key)
                }
            }
        }

        toRemove.forEach { groupMap.remove(it) }
        toUpdate.forEach { (k, v) -> groupMap[k] = v }
        flatItems.removeAll { item ->
            if (item.actorPubkey == pubkey) { flatItemIds.remove(item.id); true } else false
        }
        if (toRemove.isNotEmpty() || toUpdate.isNotEmpty()) {
            scheduleRebuildSortedList()
        }
    }

    fun purgeMuted() = synchronized(lock) {
        val mRepo = muteRepo ?: return@synchronized
        fun eventIsMuted(eventId: String?): Boolean {
            if (eventId == null) return false
            val ev = eventRepo?.getEvent(eventId) ?: return false
            return mRepo.isBlocked(ev.pubkey) || mRepo.isEventMuted(ev)
        }
        val toRemove = mutableListOf<String>()
        val toUpdate = mutableMapOf<String, NotificationGroup>()

        for ((key, group) in groupMap) {
            when (group) {
                is NotificationGroup.ReactionGroup -> {
                    val refRoot = eventRepo?.getEvent(group.referencedEventId)?.let { Nip10.getRootId(it) ?: it.id }
                        ?: group.referencedEventId
                    if (mRepo.isThreadMuted(refRoot) || eventIsMuted(group.referencedEventId)) {
                        toRemove.add(key)
                        continue
                    }
                    val filtered = group.reactions
                        .mapValues { (_, pks) -> pks.filter { !mRepo.isBlocked(it) } }
                        .filterValues { it.isNotEmpty() }
                    val filteredZaps = group.zapEntries.filter { !mRepo.isBlocked(it.pubkey) }
                    if (filtered.isEmpty() && filteredZaps.isEmpty()) {
                        toRemove.add(key)
                    } else if (filtered != group.reactions || filteredZaps.size != group.zapEntries.size) {
                        toUpdate[key] = group.copy(
                            reactions = filtered,
                            reactionTimestamps = group.reactionTimestamps.filterKeys { !mRepo.isBlocked(it) },
                            zapEntries = filteredZaps
                        )
                    }
                }
                is NotificationGroup.ReplyNotification -> {
                    val replyEv = eventRepo?.getEvent(group.replyEventId)
                    val root = replyEv?.let { Nip10.getRootId(it) ?: Nip10.getReplyTarget(it) ?: it.id }
                        ?: group.referencedEventId ?: group.replyEventId
                    if (mRepo.isBlocked(group.senderPubkey) || mRepo.isThreadMuted(root) || (replyEv != null && mRepo.isEventMuted(replyEv))) {
                        toRemove.add(key)
                    }
                }
                is NotificationGroup.QuoteNotification -> {
                    val quoteEv = eventRepo?.getEvent(group.quoteEventId)
                    val root = quoteEv?.let { Nip10.getRootId(it) ?: it.id }
                    if (mRepo.isBlocked(group.senderPubkey) || (root != null && mRepo.isThreadMuted(root)) || (quoteEv != null && mRepo.isEventMuted(quoteEv))) {
                        toRemove.add(key)
                    }
                }
                is NotificationGroup.MentionNotification -> {
                    val mentionEv = eventRepo?.getEvent(group.eventId)
                    val root = mentionEv?.let { Nip10.getRootId(it) ?: it.id }
                    if (mRepo.isBlocked(group.senderPubkey) || (root != null && mRepo.isThreadMuted(root)) || (mentionEv != null && mRepo.isEventMuted(mentionEv))) {
                        toRemove.add(key)
                    }
                }
            }
        }

        val removedFlatIds = flatItems.filter { item ->
            if (mRepo.isBlocked(item.actorPubkey)) return@filter true
            val evId = item.replyEventId ?: item.quoteEventId
            if (evId != null && eventIsMuted(evId)) return@filter true
            val refRoot = eventRepo?.getEvent(item.referencedEventId)?.let { Nip10.getRootId(it) ?: it.id }
                ?: item.referencedEventId
            mRepo.isThreadMuted(refRoot)
        }.map { it.id }

        if (toRemove.isEmpty() && toUpdate.isEmpty() && removedFlatIds.isEmpty()) return@synchronized
        toRemove.forEach { groupMap.remove(it) }
        toUpdate.forEach { (k, v) -> groupMap[k] = v }
        zapEventIdsByGroup.keys.retainAll(groupMap.keys)
        if (removedFlatIds.isNotEmpty()) {
            val removedSet = removedFlatIds.toSet()
            flatItems.removeAll { it.id in removedSet }
            removedFlatIds.forEach { flatItemIds.remove(it) }
        }
        _hasUnread.value = groupMap.values.any { it.latestTimestamp > lastReadTimestamp }
        scheduleRebuildSortedList()
    }

    fun refreshSplits() = synchronized(lock) {
        rebuildSortedList()
    }

    private fun scheduleRebuildSortedList() {
        rebuildSignals.trySend(Unit)
    }

    private fun rebuildSortedList() {
        val now = System.currentTimeMillis() / 1000
        val recentCutoff = now - RECENT_WINDOW_SECONDS

        val result = mutableListOf<NotificationGroup>()

        for (group in groupMap.values) {
            when (group) {
                is NotificationGroup.ReactionGroup -> {
                    val recentReactions = mutableMapOf<String, MutableList<String>>()
                    val olderReactions = mutableMapOf<String, MutableList<String>>()
                    val recentTimestamps = mutableMapOf<String, Long>()
                    val olderTimestamps = mutableMapOf<String, Long>()

                    for ((emoji, pubkeys) in group.reactions) {
                        for (pk in pubkeys) {
                            if (muteRepo?.isBlocked(pk) == true) continue
                            val ts = group.reactionTimestamps[pk] ?: 0L
                            if (ts >= recentCutoff) {
                                recentReactions.getOrPut(emoji) { mutableListOf() }.add(pk)
                                recentTimestamps[pk] = ts
                            } else {
                                olderReactions.getOrPut(emoji) { mutableListOf() }.add(pk)
                                olderTimestamps[pk] = ts
                            }
                        }
                    }

                    val recentZaps = group.zapEntries.filter { it.createdAt >= recentCutoff && muteRepo?.isBlocked(it.pubkey) != true }
                    val olderZaps = group.zapEntries.filter { it.createdAt < recentCutoff && muteRepo?.isBlocked(it.pubkey) != true }

                    if (recentReactions.isNotEmpty() || recentZaps.isNotEmpty()) {
                        val ts = maxOf(
                            recentTimestamps.values.maxOrNull() ?: 0L,
                            recentZaps.maxOfOrNull { it.createdAt } ?: 0L
                        )
                        result.add(group.copy(
                            groupId = "${group.groupId}:recent",
                            reactions = recentReactions,
                            reactionTimestamps = recentTimestamps,
                            zapEntries = recentZaps,
                            latestTimestamp = ts
                        ))
                    }
                    if (olderReactions.isNotEmpty() || olderZaps.isNotEmpty()) {
                        val ts = maxOf(
                            olderTimestamps.values.maxOrNull() ?: 0L,
                            olderZaps.maxOfOrNull { it.createdAt } ?: 0L
                        )
                        result.add(group.copy(
                            reactions = olderReactions,
                            reactionTimestamps = olderTimestamps,
                            zapEntries = olderZaps,
                            latestTimestamp = ts
                        ))
                    }
                }
                is NotificationGroup.ReplyNotification -> {
                    if (muteRepo?.isBlocked(group.senderPubkey) != true) result.add(group)
                }
                is NotificationGroup.QuoteNotification -> {
                    if (muteRepo?.isBlocked(group.senderPubkey) != true) result.add(group)
                }
                is NotificationGroup.MentionNotification -> {
                    if (muteRepo?.isBlocked(group.senderPubkey) != true) result.add(group)
                }
            }
        }

        val sorted = result.sortedByDescending { it.latestTimestamp }
        _notifications.value = if (sorted.size > 200) sorted.take(200) else sorted

        val sortedFlat = flatItems.filter { muteRepo?.isBlocked(it.actorPubkey) != true }
            .sortedByDescending { it.timestamp }
        _flatNotifications.value = if (sortedFlat.size > 500) sortedFlat.take(500) else sortedFlat

        // Compute 24h summary from raw groupMap (not the split result)
        val summaryCutoff = now - SUMMARY_WINDOW_SECONDS
        var replyCount = 0
        var reactionCount = 0
        var zapCount = 0
        var zapSats = 0L
        var repostCount = 0
        var mentionCount = 0
        var quoteCount = 0

        for (group in groupMap.values) {
            when (group) {
                is NotificationGroup.ReactionGroup -> {
                    for ((emoji, pubkeys) in group.reactions) {
                        for (pk in pubkeys) {
                            if (muteRepo?.isBlocked(pk) == true) continue
                            val ts = group.reactionTimestamps[pk] ?: 0L
                            if (ts >= summaryCutoff) {
                                when (emoji) {
                                    NotificationGroup.REPOST_EMOJI -> repostCount++
                                    NotificationGroup.ZAP_EMOJI -> {} // counted via zapEntries below
                                    else -> reactionCount++
                                }
                            }
                        }
                    }
                    for (zap in group.zapEntries) {
                        if (muteRepo?.isBlocked(zap.pubkey) == true) continue
                        if (zap.createdAt >= summaryCutoff) {
                            zapCount++
                            zapSats += zap.sats
                        }
                    }
                }
                is NotificationGroup.ReplyNotification -> {
                    if (muteRepo?.isBlocked(group.senderPubkey) != true && group.latestTimestamp >= summaryCutoff) replyCount++
                }
                is NotificationGroup.QuoteNotification -> {
                    if (muteRepo?.isBlocked(group.senderPubkey) != true && group.latestTimestamp >= summaryCutoff) quoteCount++
                }
                is NotificationGroup.MentionNotification -> {
                    if (muteRepo?.isBlocked(group.senderPubkey) != true && group.latestTimestamp >= summaryCutoff) mentionCount++
                }
            }
        }

        _summary24h.value = NotificationSummary(
            replyCount = replyCount,
            reactionCount = reactionCount,
            zapCount = zapCount,
            zapSats = zapSats,
            repostCount = repostCount,
            mentionCount = mentionCount,
            quoteCount = quoteCount
        )
    }

    private fun mergeReaction(event: NostrEvent): Boolean {
        val emoji = event.content.ifBlank { "❤️" }
        val eTag = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" } ?: return false
        val referencedId = eTag[1]
        val eTagHint = eTag.getOrNull(2)?.takeIf { it.startsWith("wss://") || it.startsWith("ws://") }
        val key = "reactions:$referencedId"
        val existing = groupMap[key] as? NotificationGroup.ReactionGroup

        // Extract custom emoji URLs from event tags
        val eventEmojiUrls = Nip30.parseEmojiTags(event)

        if (existing != null) {
            val currentPubkeys = existing.reactions[emoji] ?: emptyList()
            if (event.pubkey in currentPubkeys) return false
            val updatedReactions = existing.reactions.toMutableMap()
            updatedReactions[emoji] = currentPubkeys + event.pubkey
            val updatedTimestamps = existing.reactionTimestamps.toMutableMap()
            updatedTimestamps[event.pubkey] = event.created_at
            val updatedEmojiUrls = if (eventEmojiUrls.isNotEmpty()) {
                existing.emojiUrls + eventEmojiUrls.map { (k, v) -> ":$k:" to v }
            } else existing.emojiUrls
            groupMap[key] = existing.copy(
                reactions = updatedReactions,
                reactionTimestamps = updatedTimestamps,
                emojiUrls = updatedEmojiUrls,
                latestTimestamp = maxOf(existing.latestTimestamp, event.created_at)
            )
        } else {
            val emojiUrls = eventEmojiUrls.map { (k, v) -> ":$k:" to v }.toMap()
            groupMap[key] = NotificationGroup.ReactionGroup(
                groupId = key,
                referencedEventId = referencedId,
                reactions = mapOf(emoji to listOf(event.pubkey)),
                reactionTimestamps = mapOf(event.pubkey to event.created_at),
                emojiUrls = emojiUrls,
                relayHints = listOfNotNull(eTagHint),
                latestTimestamp = event.created_at
            )
        }

        val shortcode = Nip30.shortcodeRegex.matchEntire(emoji)?.groupValues?.get(1)
        val flatEmojiUrl = eventEmojiUrls[shortcode ?: ""]
        val groupChatId = event.tags.firstOrNull { it.size >= 2 && it[0] == "h" }?.get(1)
        val flatId = "reaction:${referencedId}:${event.pubkey}:${emoji.hashCode()}"
        if (flatItemIds.add(flatId)) {
            flatItems.add(FlatNotificationItem(
                id = flatId,
                type = NotificationType.REACTION,
                actorPubkey = event.pubkey,
                referencedEventId = referencedId,
                timestamp = event.created_at,
                emoji = emoji,
                emojiUrl = flatEmojiUrl,
                isPrivateReaction = eventRepo?.isPrivate(event.id) == true,
                groupChatId = groupChatId,
                blockHeight = event.blockHeight()
            ))
        }

        return true
    }

    private fun mergeZap(event: NostrEvent): Boolean {
        val amount = eventRepo?.zapAmountSatsCachedOrZero(event) ?: 0
        if (amount <= 0) return false
        val (zapperPubkey, message) = eventRepo?.resolveZapSenderCachedOrNull(event) ?: (null to "")
        if (zapperPubkey == null) return false
        val zapETag = event.tags.firstOrNull { it.size >= 2 && it[0] == "e" }
            ?: return mergeProfileZap(event, zapperPubkey, amount)
        val referencedId = zapETag[1]
        val zapHint = zapETag.getOrNull(2)?.takeIf { it.startsWith("wss://") || it.startsWith("ws://") }
        val key = "reactions:$referencedId"
        // Secondary dedup: guard against LRU eviction in seenEvents allowing
        // the same 9735 event to be re-processed on periodic refresh cycles.
        val zapEventIds = zapEventIdsByGroup.getOrPut(key) { mutableSetOf() }
        if (!zapEventIds.add(event.id)) return false
        val isPrivate = eventRepo?.zapIsPrivateCachedOrFalse(event) ?: false
        val entry = ZapEntry(pubkey = zapperPubkey, sats = amount, message = message, createdAt = event.created_at, receiptEventId = event.id, isPrivate = isPrivate)
        val emoji = NotificationGroup.ZAP_EMOJI
        val existing = groupMap[key] as? NotificationGroup.ReactionGroup

        if (existing != null) {
            val currentPubkeys = existing.reactions[emoji] ?: emptyList()
            val updatedReactions = existing.reactions.toMutableMap()
            if (zapperPubkey !in currentPubkeys) {
                updatedReactions[emoji] = currentPubkeys + zapperPubkey
            }
            val updatedTimestamps = existing.reactionTimestamps.toMutableMap()
            updatedTimestamps[zapperPubkey] = event.created_at
            groupMap[key] = existing.copy(
                reactions = updatedReactions,
                reactionTimestamps = updatedTimestamps,
                zapEntries = existing.zapEntries + entry,
                latestTimestamp = maxOf(existing.latestTimestamp, event.created_at)
            )
        } else {
            groupMap[key] = NotificationGroup.ReactionGroup(
                groupId = key,
                referencedEventId = referencedId,
                reactions = mapOf(emoji to listOf(zapperPubkey)),
                reactionTimestamps = mapOf(zapperPubkey to event.created_at),
                zapEntries = listOf(entry),
                relayHints = listOfNotNull(zapHint),
                latestTimestamp = event.created_at
            )
        }

        val groupChatId = event.tags.firstOrNull { it.size >= 2 && it[0] == "h" }?.get(1)
        // Check if this zap is a vote on a kind 6969 zap poll
        val referencedEvent = eventRepo?.getEvent(referencedId)
        val zapPollOptionIndex = if (referencedEvent?.kind == Nip69.KIND_ZAP_POLL) {
            eventRepo?.zapPollOptionCachedOrNull(event)
        } else null
        val flatZapId = "zap:${event.id}"
        if (flatItemIds.add(flatZapId)) {
            flatItems.add(FlatNotificationItem(
                id = flatZapId,
                type = NotificationType.ZAP,
                actorPubkey = zapperPubkey,
                referencedEventId = referencedId,
                timestamp = event.created_at,
                zapSats = amount,
                zapMessage = message,
                isPrivateZap = isPrivate,
                groupChatId = groupChatId,
                zapPollOptionIndex = zapPollOptionIndex,
                blockHeight = Nip57.getZapBlockHeight(event)
            ))
        }

        return true
    }

    private fun mergeProfileZap(event: NostrEvent, zapperPubkey: String, amount: Long): Boolean {
        val message = eventRepo?.resolveZapSenderCachedOrNull(event)?.second ?: ""
        val recipientPubkey = event.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1) ?: return false
        val flatZapId = "profilezap:${event.id}"
        if (flatItemIds.add(flatZapId)) {
            flatItems.add(FlatNotificationItem(
                id = flatZapId,
                type = NotificationType.PROFILE_ZAP,
                actorPubkey = zapperPubkey,
                referencedEventId = recipientPubkey,
                timestamp = event.created_at,
                zapSats = amount,
                zapMessage = message,
                blockHeight = Nip57.getZapBlockHeight(event)
            ))
        }
        return true
    }

    private fun mergeScrupleTip(
        event: NostrEvent,
        myPubkey: String,
        prevalidated: Pair<NipScrupleTips.ScrupleTip, TokenInfo>
    ): Boolean {
        val (tip, info) = prevalidated
        if (tip.senderPubkey.equals(myPubkey, ignoreCase = true)) return false

        // When the user's own kind:10022 (or legacy kind:0) config is cached, verify the token's
        // P2PK receiver pubkey belongs to their advertised Scruple keys so mismatched tips cannot spoof.
        val recipientConfig = eventRepo?.getScrupleTipConfig(myPubkey)
        val recipientProfile = eventRepo?.getProfileData(myPubkey)
        val expectedPks = buildSet {
            recipientConfig?.allPubkeys?.let(::addAll)
            recipientProfile?.allScruplePks?.let(::addAll)
        }
        if (expectedPks.isNotEmpty()) {
            val allMatch = info.notes.all { note ->
                val lock = note.lock as? TokenLockInfo.P2pk ?: return@all false
                lock.receiverPubkeyHex.lowercase() in expectedPks
            }
            if (!allMatch) return false
        }

        // Ignore untrusted `amount` tags and exclude refundable `locktime > 0` notes.
        val claimable = NipScrupleTips.claimableGrains(info)
        if (claimable <= 0L) return false

        // Deduplicate by note commitment/leaf key so replaying the same scashA token across
        // multiple kind:9322 events cannot spam duplicate tip notifications.
        val noteKeys = info.notes.map { NipScrupleTips.noteKey(tip.fedId, it) }
        if (noteKeys.isNotEmpty() && noteKeys.all { it in countedScrupleNoteKeys }) return false

        val flatTipId = "scruple:${event.id}"
        if (!flatItemIds.add(flatTipId)) return false
        countedScrupleNoteKeys.addAll(noteKeys)
        flatItems.add(
            FlatNotificationItem(
                id = flatTipId,
                type = NotificationType.SCRUPLE_TIP,
                actorPubkey = tip.senderPubkey,
                referencedEventId = tip.targetEventId ?: "",
                timestamp = event.created_at,
                scrupleGrains = claimable,
                scrupleTipEventId = event.id,
                scrupleToken = tip.token,
                scrupleFedId = tip.fedId,
                scrupleFedUrl = tip.fedUrl,
                scrupleSalt = tip.salt,
                zapMessage = tip.message
            )
        )
        return true
    }

    private fun mergeKind1(event: NostrEvent): Boolean {
        val quotedId = event.tags.firstOrNull { it.size >= 2 && it[0] == "q" }?.get(1)
        if (quotedId != null) return mergeQuote(event, quotedId)

        val replyResult = Nip10.getReplyTargetWithHint(event)
        if (replyResult != null) return mergeReply(event, replyResult.first, replyResult.second)

        return mergeMention(event)
    }

    private fun authorNotesForSpam(pubkey: String, currentEvent: NostrEvent? = null): List<NostrEvent> {
        val repo = eventRepo ?: return listOfNotNull(currentEvent)
        val combined = (repo.getCachedEventsByAuthor(pubkey, 1, 10) +
            repo.getCachedEventsByAuthor(pubkey, Nip22.KIND_COMMENT, 10))
            .distinctBy { it.id }
            .toMutableList()
        if (currentEvent != null && combined.none { it.id == currentEvent.id }) {
            combined.add(currentEvent)
        }
        return combined.sortedByDescending { it.created_at }.take(10)
    }

    private fun isAuthorSpamFiltered(pubkey: String): Boolean {
        if (safetyPrefs?.spamFilterEnabled?.value != true) return false
        if (contactRepo?.isFollowing(pubkey) == true) return false
        if (safetyPrefs?.isSpamSafelisted(pubkey) == true) return false
        if (extendedNetworkRepo?.hasCachedNetwork() == true &&
            extendedNetworkRepo?.isInQualifiedNetwork(pubkey) == true) return false
        val noteCount = authorNotesForSpam(pubkey).size
        val cached = spamAuthorCache?.get(pubkey, noteCount)
        return cached != null && cached >= 0.7f
    }

    /**
     * Run the spam classifier for a reply/quote/mention author and cache the score.
     * Called from addEvent before synchronized(lock) — classifier feature
     * extraction is regex-heavy and must never run while holding the lock,
     * or main-thread callers (markRead, getAllPostCardEventIds) block past
     * the 5s input-dispatch deadline. SpamAuthorCache wraps LruCache, which
     * is thread-safe; a concurrent duplicate scoring is harmless.
     */
    private fun warmSpamScore(event: NostrEvent) {
        if (safetyPrefs?.spamFilterEnabled?.value != true) return
        if (contactRepo?.isFollowing(event.pubkey) == true) return
        if (safetyPrefs?.isSpamSafelisted(event.pubkey) == true) return
        if (extendedNetworkRepo?.hasCachedNetwork() == true &&
            extendedNetworkRepo?.isInQualifiedNetwork(event.pubkey) == true) return
        val classifier = spamClassifier ?: return
        val cache = spamAuthorCache ?: return
        val notes = authorNotesForSpam(event.pubkey, event)
        if (notes.isEmpty()) return
        if (cache.get(event.pubkey, notes.size) != null) return
        val inputs = notes.map { e ->
            com.wisp.app.ml.NoteInput(e.content, e.tags, e.created_at)
        }
        val score = classifier.score(inputs)
        if (score != null) cache.put(event.pubkey, score, inputs.size)
    }

    private fun mergeReply(event: NostrEvent, replyTarget: String, replyTargetHint: String?): Boolean {
        if (isAuthorSpamFiltered(event.pubkey)) return false
        val key = "reply:${event.id}"
        val hints = listOfNotNull(replyTargetHint)
        groupMap[key] = NotificationGroup.ReplyNotification(
            groupId = key,
            senderPubkey = event.pubkey,
            replyEventId = event.id,
            referencedEventId = replyTarget,
            referencedEventHints = hints,
            latestTimestamp = event.created_at
        )

        val groupChatId = event.tags.firstOrNull { it.size >= 2 && it[0] == "h" }?.get(1)
        val flatReplyId = "reply:${event.id}"
        if (flatItemIds.add(flatReplyId)) {
            flatItems.add(FlatNotificationItem(
                id = flatReplyId,
                type = NotificationType.REPLY,
                actorPubkey = event.pubkey,
                referencedEventId = replyTarget,
                timestamp = event.created_at,
                replyEventId = event.id,
                isPrivateReply = eventRepo?.isPrivate(event.id) == true,
                groupChatId = groupChatId,
                blockHeight = event.blockHeight()
            ))
        }

        return true
    }

    private fun mergeQuote(event: NostrEvent, quotedEventId: String): Boolean {
        if (isAuthorSpamFiltered(event.pubkey)) return false
        val key = "quote:${event.id}"
        val qTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "q" && it[1] == quotedEventId }
        val hint = qTag?.getOrNull(2)?.takeIf { it.startsWith("wss://") || it.startsWith("ws://") }
        groupMap[key] = NotificationGroup.QuoteNotification(
            groupId = key,
            senderPubkey = event.pubkey,
            quoteEventId = event.id,
            relayHints = listOfNotNull(hint),
            latestTimestamp = event.created_at
        )

        val flatQuoteId = "quote:${event.id}"
        if (flatItemIds.add(flatQuoteId)) {
            flatItems.add(FlatNotificationItem(
                id = flatQuoteId,
                type = NotificationType.QUOTE,
                actorPubkey = event.pubkey,
                referencedEventId = quotedEventId,
                timestamp = event.created_at,
                quoteEventId = event.id,
                blockHeight = event.blockHeight()
            ))
        }

        return true
    }

    private fun mergeMention(event: NostrEvent): Boolean {
        if (isAuthorSpamFiltered(event.pubkey)) return false
        val key = "mention:${event.id}"
        groupMap[key] = NotificationGroup.MentionNotification(
            groupId = key,
            senderPubkey = event.pubkey,
            eventId = event.id,
            latestTimestamp = event.created_at
        )

        val flatMentionId = "mention:${event.id}"
        if (flatItemIds.add(flatMentionId)) {
            flatItems.add(FlatNotificationItem(
                id = flatMentionId,
                type = NotificationType.MENTION,
                actorPubkey = event.pubkey,
                referencedEventId = event.id,
                timestamp = event.created_at,
                blockHeight = event.blockHeight()
            ))
        }

        return true
    }

    private fun mergeRepost(event: NostrEvent): Boolean {
        val eTag = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" } ?: return false
        val repostedId = eTag[1]
        val eTagHint = eTag.getOrNull(2)?.takeIf { it.startsWith("wss://") || it.startsWith("ws://") }
        val key = "reactions:$repostedId"
        val emoji = NotificationGroup.REPOST_EMOJI
        val existing = groupMap[key] as? NotificationGroup.ReactionGroup

        if (existing != null) {
            val currentPubkeys = existing.reactions[emoji] ?: emptyList()
            if (event.pubkey in currentPubkeys) return false
            val updatedReactions = existing.reactions.toMutableMap()
            updatedReactions[emoji] = currentPubkeys + event.pubkey
            val updatedTimestamps = existing.reactionTimestamps.toMutableMap()
            updatedTimestamps[event.pubkey] = event.created_at
            groupMap[key] = existing.copy(
                reactions = updatedReactions,
                reactionTimestamps = updatedTimestamps,
                latestTimestamp = maxOf(existing.latestTimestamp, event.created_at)
            )
        } else {
            groupMap[key] = NotificationGroup.ReactionGroup(
                groupId = key,
                referencedEventId = repostedId,
                reactions = mapOf(emoji to listOf(event.pubkey)),
                reactionTimestamps = mapOf(event.pubkey to event.created_at),
                relayHints = listOfNotNull(eTagHint),
                latestTimestamp = event.created_at
            )
        }

        val flatRepostId = "repost:${repostedId}:${event.pubkey}"
        if (flatItemIds.add(flatRepostId)) {
            flatItems.add(FlatNotificationItem(
                id = flatRepostId,
                type = NotificationType.REPOST,
                actorPubkey = event.pubkey,
                referencedEventId = repostedId,
                timestamp = event.created_at,
                blockHeight = event.blockHeight()
            ))
        }

        return true
    }

    private fun mergeVote(event: NostrEvent): Boolean {
        val pollEventId = Nip88.getPollEventId(event) ?: return false
        val optionIds = Nip88.getResponseOptionIds(event)
        if (optionIds.isEmpty()) return false

        val flatVoteId = "vote:${event.id}"
        if (flatItemIds.add(flatVoteId)) {
            flatItems.add(FlatNotificationItem(
                id = flatVoteId,
                type = NotificationType.VOTE,
                actorPubkey = event.pubkey,
                referencedEventId = pollEventId,
                timestamp = event.created_at,
                voteOptionIds = optionIds,
                blockHeight = event.blockHeight()
            ))
        }

        return true
    }

    /** Returns all event IDs that are rendered as PostCards in the notifications UI. */
    fun getAllPostCardEventIds(): List<String> = synchronized(lock) {
        groupMap.values.map { group ->
            when (group) {
                is NotificationGroup.ReactionGroup -> group.referencedEventId
                is NotificationGroup.ReplyNotification -> group.replyEventId
                is NotificationGroup.QuoteNotification -> group.quoteEventId
                is NotificationGroup.MentionNotification -> group.eventId
            }
        }.distinct()
    }

    fun purgeThread(rootEventId: String) = synchronized(lock) {
        val toRemove = mutableListOf<String>()
        for ((key, group) in groupMap) {
            val root = when (group) {
                is NotificationGroup.ReactionGroup -> {
                    val referenced = eventRepo?.getEvent(group.referencedEventId)
                    if (referenced != null) Nip10.getRootId(referenced) ?: referenced.id
                    else group.referencedEventId
                }
                is NotificationGroup.ReplyNotification -> {
                    val replyEvent = eventRepo?.getEvent(group.replyEventId)
                    if (replyEvent != null) Nip10.getRootId(replyEvent) ?: Nip10.getReplyTarget(replyEvent) ?: replyEvent.id
                    else group.referencedEventId ?: group.replyEventId
                }
                is NotificationGroup.QuoteNotification -> {
                    val quoteEvent = eventRepo?.getEvent(group.quoteEventId)
                    if (quoteEvent != null) Nip10.getRootId(quoteEvent) ?: quoteEvent.id else null
                }
                is NotificationGroup.MentionNotification -> {
                    val mentionEvent = eventRepo?.getEvent(group.eventId)
                    if (mentionEvent != null) Nip10.getRootId(mentionEvent) ?: mentionEvent.id else null
                }
            }
            if (root == rootEventId) toRemove.add(key)
        }
        if (toRemove.isNotEmpty()) {
            toRemove.forEach { groupMap.remove(it) }
            flatItems.removeAll { item ->
                val ref = eventRepo?.getEvent(item.referencedEventId)
                val itemRoot = if (ref != null) Nip10.getRootId(ref) ?: ref.id else item.referencedEventId
                if (itemRoot == rootEventId) { flatItemIds.remove(item.id); true } else false
            }
            scheduleRebuildSortedList()
        }
    }

    private fun resolveThreadRoot(event: NostrEvent): String? {
        return when (event.kind) {
            1 -> Nip10.getRootId(event) ?: Nip10.getReplyTarget(event)
            // NIP-22 replies-to-comments reference the thread root only via
            // uppercase E scope (lowercase e names the parent comment).
            Nip22.KIND_COMMENT -> Nip22.getRootScopeId(event)
                ?: Nip10.getRootId(event) ?: Nip10.getReplyTarget(event)
            7 -> {
                val refId = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
                    ?: return null
                val refEvent = eventRepo?.getEvent(refId)
                if (refEvent != null) Nip10.getRootId(refEvent) ?: refId else refId
            }
            6, 16 -> {
                val refId = event.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
                    ?: return null
                val refEvent = eventRepo?.getEvent(refId)
                if (refEvent != null) Nip10.getRootId(refEvent) ?: refId else refId
            }
            9735 -> {
                val refId = Nip57.getZappedEventId(event) ?: return null
                val refEvent = eventRepo?.getEvent(refId)
                if (refEvent != null) Nip10.getRootId(refEvent) ?: refId else refId
            }
            else -> null
        }
    }

    fun getSeenEventsSize(): Int = seenEvents.size()

    companion object {
        private const val KEY_LAST_READ = "last_read_timestamp"
        private const val KEY_LATEST_NOTIF_TS = "latest_notif_ts"
        private const val RECENT_WINDOW_SECONDS = 600L // 10 minutes
        private const val SUMMARY_WINDOW_SECONDS = 86400L // 24 hours
    }
}

/**
 * Pure, off-lock pre-validation for an incoming `kind:9322` Scruple Tip notification:
 * strictly decodes `scashA...` offline, verifies federation match, non-refundable P2PK locks,
 * and verifies `salt` attribution when present.
 */
internal fun prevalidateScrupleTipEvent(
    event: NostrEvent,
    myPubkey: String,
    tokenInspector: (String) -> TokenInfo?,
    contextVerifier: (String, String, String) -> Boolean,
    blake3Fn: (ByteArray) -> String = ScrupleToken::blake3Hex
): Pair<NipScrupleTips.ScrupleTip, TokenInfo>? {
    val tip = NipScrupleTips.parse(event) ?: return null
    if (!tip.recipientPubkey.equals(myPubkey, ignoreCase = true)) return null
    val info = tokenInspector(tip.token) ?: return null
    if (!info.federationId.equals(tip.fedId, ignoreCase = true) || info.notes.isEmpty()) return null
    if (info.notes.any { it.lock !is TokenLockInfo.P2pk }) return null
    if (NipScrupleTips.claimableGrains(info) <= 0L) return null
    if (tip.salt != null && !NipScrupleTips.verifyTipAttribution(tip, contextVerifier, blake3Fn)) {
        return null
    }
    return tip to info
}
