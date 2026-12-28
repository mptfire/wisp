package com.wisp.app.repo

import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.Nip57
import com.wisp.app.nostr.NostrEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap

data class LiveChatMessage(
    val id: String,
    val senderPubkey: String,
    val content: String,
    val createdAt: Long,
    val blockHeight: Long? = null,
    val replyToId: String? = null,
    val reactions: Map<String, List<String>> = emptyMap(),
    val reactionEmojiTags: Map<String, String> = emptyMap(),
    val emojiTags: Map<String, String> = emptyMap(),
    val isZapAnnouncement: Boolean = false,
    val zapAmountSats: Long = 0,
    val isRaidEvent: Boolean = false,
    val isOutgoingRaid: Boolean = false,
    val raidTargetHost: String? = null,
    val raidTargetDTag: String? = null,
    val raidTargetRelay: String? = null
)

data class TopStreamZapper(
    val pubkey: String,
    val totalSats: Long,
    val count: Int
)

data class LiveStream(
    val activity: Nip53.LiveActivity,
    val aTagValue: String,
    val chatters: Set<String> = emptySet(),
    val lastChatAt: Long = 0L
)

class LiveStreamRepository(private val eventRepo: EventRepository? = null) {
    private val streams = ConcurrentHashMap<String, LiveStream>()
    private val latestActivitySeen = ConcurrentHashMap<String, Pair<Long, String>>()
    private val seenChatIds = ConcurrentHashMap.newKeySet<String>()
    private val handledRaidIds = ConcurrentHashMap.newKeySet<String>()
    private val streamGoals = ConcurrentHashMap<String, Nip53.ZapGoal>()
    private var currentStreamKey: String? = null

    private val _liveStreams = MutableStateFlow<Map<String, LiveStream>>(emptyMap())
    val liveStreams: StateFlow<Map<String, LiveStream>> = _liveStreams

    private val _currentChatMessages = MutableStateFlow<List<LiveChatMessage>>(emptyList())
    val currentChatMessages: StateFlow<List<LiveChatMessage>> = _currentChatMessages

    private val _streamZapTotal = MutableStateFlow(0L)
    val streamZapTotal: StateFlow<Long> = _streamZapTotal

    private val _topZappers = MutableStateFlow<List<TopStreamZapper>>(emptyList())
    val topZappers: StateFlow<List<TopStreamZapper>> = _topZappers

    private val _activeOutgoingRaid = MutableStateFlow<Nip53.LiveRaid?>(null)
    val activeOutgoingRaid: StateFlow<Nip53.LiveRaid?> = _activeOutgoingRaid

    private val _currentStreamGoal = MutableStateFlow<Nip53.ZapGoal?>(null)
    val currentStreamGoal: StateFlow<Nip53.ZapGoal?> = _currentStreamGoal

    private val chatMessages = ConcurrentHashMap<String, MutableList<LiveChatMessage>>()
    private val pendingFollowChatters = ConcurrentHashMap<String, MutableSet<String>>()
    private val pendingFollowChatAt = ConcurrentHashMap<String, Long>()

    fun getCurrentStreamKey(): String? = currentStreamKey

    fun addActivity(event: NostrEvent) {
        val activity = Nip53.parseLiveActivity(event) ?: return
        val key = Nip53.aTagValue(activity.hostPubkey, activity.dTag, activity.kind)
        val prevSeen = latestActivitySeen[key]
        if (!Nip53.shouldAcceptActivityUpdate(prevSeen?.first, prevSeen?.second, activity.createdAt, activity.status)) {
            return
        }
        latestActivitySeen[key] = activity.createdAt to (activity.status ?: "")

        val existing = streams[key]
        val nowSec = System.currentTimeMillis() / 1000L
        val endsExpired = activity.ends != null && activity.ends > 0L && activity.ends <= nowSec
        val playable = activity.isAudioSpace || Nip53.isPlayableStreamUrl(activity.streamingUrl)
        // Only keep if status is "live", playable (or Audio Space), and not expired
        if (activity.status != "live" || !playable || endsExpired) {
            if (existing != null) {
                streams.remove(key)
                emitStreams()
            }
            return
        }
        if (existing != null) {
            streams[key] = existing.copy(activity = activity)
        } else {
            val pending = pendingFollowChatters.remove(key) ?: emptySet()
            val pendingAt = pendingFollowChatAt.remove(key) ?: 0L
            streams[key] = LiveStream(
                activity = activity,
                aTagValue = key,
                chatters = pending.toSet(),
                lastChatAt = pendingAt
            )
        }
        emitStreams()
    }

    fun trackChatter(event: NostrEvent) {
        val aTagValue = Nip53.getChatActivityRef(event) ?: return
        val stream = streams[aTagValue]
        if (stream != null) {
            if (event.pubkey !in stream.chatters) {
                streams[aTagValue] = stream.copy(
                    chatters = stream.chatters + event.pubkey,
                    lastChatAt = maxOf(stream.lastChatAt, event.created_at)
                )
                emitStreams()
            }
        } else {
            pendingFollowChatters.getOrPut(aTagValue) { mutableSetOf() }.add(event.pubkey)
            pendingFollowChatAt[aTagValue] = maxOf(
                pendingFollowChatAt[aTagValue] ?: 0L, event.created_at
            )
        }
    }

    fun addChatMessage(event: NostrEvent) {
        if (!seenChatIds.add(event.id)) return
        val aTagValue = Nip53.getChatActivityRef(event)
        if (aTagValue == null) return
        val replyToId = event.tags.firstOrNull {
            it.size >= 2 && it[0] == "e" && (it.size < 4 || it[3] == "reply")
        }?.get(1)
        val emojiTags = com.wisp.app.nostr.Nip30.parseEmojiTags(event.tags)
        val msg = LiveChatMessage(
            id = event.id,
            senderPubkey = event.pubkey,
            content = event.content,
            createdAt = event.created_at,
            blockHeight = event.blockHeight(),
            replyToId = replyToId,
            emojiTags = emojiTags
        )

        val stream = streams[aTagValue]
        if (stream != null && event.pubkey !in stream.chatters) {
            streams[aTagValue] = stream.copy(
                chatters = stream.chatters + event.pubkey,
                lastChatAt = maxOf(stream.lastChatAt, event.created_at)
            )
            emitStreams()
        }

        val msgs = chatMessages.getOrPut(aTagValue) { mutableListOf() }
        synchronized(msgs) {
            msgs.add(msg)
            msgs.sortBy { it.createdAt }
        }

        if (aTagValue == currentStreamKey) {
            emitCurrentChat()
        }
    }

    /**
     * Handle a NIP-53 live-stream Raid event (`kind: 1312`).
     * Enforces strict anti-hijack sender verification (`sender == sourceHost || sourceStreamer`)
     * before accepting or triggering any outgoing raid redirect.
     */
    fun addRaidEvent(event: NostrEvent, nowSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        val raid = Nip53.parseLiveRaid(event) ?: return false
        val sourceActivity = streams[raid.fromATag]?.activity
        val authorized = Nip53.isAuthorizedOutgoingRaid(raid, sourceActivity, raid.fromHostPubkey)
        if (!authorized) return false

        var inserted = false
        // Outgoing raid card in source stream chat
        if (seenChatIds.add("raid-out-${raid.id}")) {
            val outMsg = LiveChatMessage(
                id = "raid-out-${raid.id}",
                senderPubkey = raid.senderPubkey,
                content = raid.content,
                createdAt = raid.createdAt,
                isRaidEvent = true,
                isOutgoingRaid = true,
                raidTargetHost = raid.toHostPubkey,
                raidTargetDTag = raid.toDTag,
                raidTargetRelay = raid.toRelayHint
            )
            val msgs = chatMessages.getOrPut(raid.fromATag) { mutableListOf() }
            synchronized(msgs) {
                msgs.add(outMsg)
                msgs.sortBy { it.createdAt }
            }
            inserted = true
        }

        // Incoming raid card in destination stream chat — require known source stream to stop dummy-source spam
        if (sourceActivity != null && seenChatIds.add("raid-in-${raid.id}")) {
            val inMsg = LiveChatMessage(
                id = "raid-in-${raid.id}",
                senderPubkey = raid.senderPubkey,
                content = raid.content,
                createdAt = raid.createdAt,
                isRaidEvent = true,
                isOutgoingRaid = false,
                raidTargetHost = raid.fromHostPubkey,
                raidTargetDTag = raid.fromDTag,
                raidTargetRelay = null
            )
            val msgs = chatMessages.getOrPut(raid.toATag) { mutableListOf() }
            synchronized(msgs) {
                msgs.add(inMsg)
                msgs.sortBy { it.createdAt }
            }
            inserted = true
        }

        val activeKey = currentStreamKey
        if (activeKey != null && (activeKey == raid.fromATag || activeKey == raid.toATag)) {
            emitCurrentChat()
            // Trigger cancellable countdown banner only on fresh (<60s) authorized outgoing raids
            if (
                activeKey == raid.fromATag &&
                kotlin.math.abs(nowSec - raid.createdAt) < 60L &&
                handledRaidIds.add(raid.id)
            ) {
                _activeOutgoingRaid.value = raid
            }
        }
        return inserted
    }

    fun dismissActiveRaid(raidId: String? = null) {
        if (raidId != null) handledRaidIds.add(raidId)
        _activeOutgoingRaid.value = null
    }

    fun addZapGoal(
        event: NostrEvent,
        fallbackATag: String? = null,
        nowSec: Long = System.currentTimeMillis() / 1000L
    ) {
        val goal = Nip53.parseZapGoal(event) ?: return
        if (goal.createdAt > nowSec + 300L) return
        if (goal.closedAt != null && goal.closedAt <= nowSec) return
        val key = goal.aTag ?: fallbackATag?.let { Nip53.normalizeATag(it) ?: it } ?: return
        val parts = Nip53.parseATagParts(key) ?: return
        val targetHost = parts.second
        val activity = streams[key]?.activity
        val authorizedAuthor = goal.authorPubkey.equals(targetHost, ignoreCase = true) ||
            (!activity?.streamerPubkey.isNullOrBlank() &&
                goal.authorPubkey.equals(activity?.streamerPubkey, ignoreCase = true))
        if (!authorizedAuthor) return
        val pinnedGoalId = activity?.goalId
        if (!pinnedGoalId.isNullOrBlank() && !goal.id.equals(pinnedGoalId, ignoreCase = true)) return
        val existing = streamGoals[key]
        if (existing == null || goal.createdAt >= existing.createdAt) {
            streamGoals[key] = goal
            if (key == currentStreamKey) {
                _currentStreamGoal.value = goal
            }
        }
    }

    fun removeChatMessage(aTagValue: String, messageId: String) {
        val key = Nip53.normalizeATag(aTagValue) ?: aTagValue
        seenChatIds.remove(messageId)
        val msgs = chatMessages[key] ?: return
        val removed = synchronized(msgs) { msgs.removeAll { it.id == messageId } }
        if (removed && key == currentStreamKey) {
            emitCurrentChat()
        }
    }

    fun addReaction(
        aTagValue: String,
        messageId: String,
        reactorPubkey: String,
        emoji: String,
        emojiUrl: String? = null
    ) {
        val key = Nip53.normalizeATag(aTagValue) ?: aTagValue
        val msgs = chatMessages[key] ?: return
        val safeUrl = emojiUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
        synchronized(msgs) {
            val idx = msgs.indexOfFirst { it.id == messageId }
            if (idx < 0) return
            val msg = msgs[idx]
            val current = msg.reactions[emoji] ?: emptyList()
            val updatedEmojiTags = if (safeUrl != null && emoji !in msg.reactionEmojiTags) {
                msg.reactionEmojiTags + (emoji to safeUrl)
            } else msg.reactionEmojiTags
            val alreadyReacted = reactorPubkey in current
            if (alreadyReacted && updatedEmojiTags === msg.reactionEmojiTags) return
            val nextReactions = if (alreadyReacted) {
                msg.reactions
            } else {
                msg.reactions + (emoji to (current + reactorPubkey))
            }
            msgs[idx] = msg.copy(
                reactions = nextReactions,
                reactionEmojiTags = updatedEmojiTags
            )
        }
        if (key == currentStreamKey) {
            emitCurrentChat()
        }
    }

    fun addStreamZap(event: NostrEvent, aTagValue: String) {
        val key = Nip53.normalizeATag(aTagValue) ?: aTagValue
        if (!seenChatIds.add("zap-${event.id}")) return
        val sats = eventRepo?.zapAmountSats(event) ?: 0
        if (sats <= 0) return
        val resolved = eventRepo?.resolveZapSender(event) ?: return
        val zapperPubkey = resolved.first ?: return
        val zapMessage = resolved.second

        val msg = LiveChatMessage(
            id = "zap-${event.id}",
            senderPubkey = zapperPubkey,
            content = zapMessage,
            createdAt = event.created_at,
            blockHeight = Nip57.getZapBlockHeight(event),
            isZapAnnouncement = true,
            zapAmountSats = sats
        )

        val msgs = chatMessages.getOrPut(key) { mutableListOf() }
        synchronized(msgs) {
            msgs.add(msg)
            msgs.sortBy { it.createdAt }
        }

        if (key == currentStreamKey) {
            recomputeCurrentZapStats(key)
            emitCurrentChat()
        }
    }

    fun setCurrentStream(aTagValue: String?) {
        val key = aTagValue?.let { Nip53.normalizeATag(it) ?: it }
        currentStreamKey = key
        _activeOutgoingRaid.value = null
        if (key != null) {
            recomputeCurrentZapStats(key)
            _currentStreamGoal.value = streamGoals[key]
            emitCurrentChat()
        } else {
            _streamZapTotal.value = 0L
            _topZappers.value = emptyList()
            _currentStreamGoal.value = null
            _currentChatMessages.value = emptyList()
        }
    }

    private fun recomputeCurrentZapStats(key: String) {
        val msgs = chatMessages[key]
        if (msgs == null) {
            _streamZapTotal.value = 0L
            _topZappers.value = emptyList()
            return
        }
        val zaps = synchronized(msgs) { msgs.filter { it.isZapAnnouncement } }
        _streamZapTotal.value = zaps.sumOf { it.zapAmountSats }
        val bySender = HashMap<String, Pair<Long, Int>>()
        for (z in zaps) {
            val prev = bySender[z.senderPubkey] ?: (0L to 0)
            bySender[z.senderPubkey] = (prev.first + z.zapAmountSats) to (prev.second + 1)
        }
        _topZappers.value = bySender.entries
            .map { (pk, pair) -> TopStreamZapper(pubkey = pk, totalSats = pair.first, count = pair.second) }
            .sortedByDescending { it.totalSats }
            .take(10)
    }

    fun getActivity(aTagValue: String): Nip53.LiveActivity? {
        val key = Nip53.normalizeATag(aTagValue) ?: aTagValue
        return streams[key]?.activity
    }

    fun getChatRelayHint(aTagValue: String): String? {
        val key = Nip53.normalizeATag(aTagValue) ?: aTagValue
        return streams[key]?.activity?.relayHints?.firstOrNull()
    }

    private fun emitStreams() {
        _liveStreams.value = streams.toMap()
    }

    private fun emitCurrentChat() {
        val key = currentStreamKey ?: return
        val msgs = chatMessages[key]
        _currentChatMessages.value = if (msgs != null) {
            synchronized(msgs) { msgs.toList() }
        } else emptyList()
    }

    fun clear() {
        streams.clear()
        latestActivitySeen.clear()
        chatMessages.clear()
        seenChatIds.clear()
        handledRaidIds.clear()
        streamGoals.clear()
        pendingFollowChatters.clear()
        pendingFollowChatAt.clear()
        currentStreamKey = null
        _liveStreams.value = emptyMap()
        _currentChatMessages.value = emptyList()
        _streamZapTotal.value = 0L
        _topZappers.value = emptyList()
        _activeOutgoingRaid.value = null
        _currentStreamGoal.value = null
    }
}
