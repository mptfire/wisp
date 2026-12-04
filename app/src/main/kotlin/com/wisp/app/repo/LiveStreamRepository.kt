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
    val zapAmountSats: Long = 0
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
    private var currentStreamKey: String? = null

    private val _liveStreams = MutableStateFlow<Map<String, LiveStream>>(emptyMap())
    val liveStreams: StateFlow<Map<String, LiveStream>> = _liveStreams

    private val _currentChatMessages = MutableStateFlow<List<LiveChatMessage>>(emptyList())
    val currentChatMessages: StateFlow<List<LiveChatMessage>> = _currentChatMessages

    private val _streamZapTotal = MutableStateFlow(0L)
    val streamZapTotal: StateFlow<Long> = _streamZapTotal

    private val chatMessages = ConcurrentHashMap<String, MutableList<LiveChatMessage>>()
    private val pendingFollowChatters = ConcurrentHashMap<String, MutableSet<String>>()
    private val pendingFollowChatAt = ConcurrentHashMap<String, Long>()

    fun getCurrentStreamKey(): String? = currentStreamKey

    fun addActivity(event: NostrEvent) {
        val activity = Nip53.parseLiveActivity(event) ?: return
        val key = Nip53.aTagValue(activity.hostPubkey, activity.dTag)
        val prevSeen = latestActivitySeen[key]
        if (!Nip53.shouldAcceptActivityUpdate(prevSeen?.first, prevSeen?.second, activity.createdAt, activity.status)) {
            return
        }
        latestActivitySeen[key] = activity.createdAt to (activity.status ?: "")

        val existing = streams[key]
        val nowSec = System.currentTimeMillis() / 1000L
        val endsExpired = activity.ends != null && activity.ends > 0L && activity.ends <= nowSec
        // Only keep if status is "live", playable HTTPS URL, and not expired
        if (activity.status != "live" || !Nip53.isPlayableStreamUrl(activity.streamingUrl) || endsExpired) {
            if (existing != null) {
                streams.remove(key)
                emitStreams()
            }
            return
        }
        // Update or insert — keep follow chatter data from existing entry
        if (existing != null) {
            streams[key] = existing.copy(activity = activity)
        } else {
            // Apply any pending follow chatter data from messages that arrived before the activity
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

    /**
     * Discovery-only: track chatter counts for pill ranking without consuming events
     * from the RelayPool dedup set. Does NOT add messages to the chat list.
     */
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

    /**
     * Full chat processing: add message to the chat list for display.
     * Used by the dedicated per-stream subscription.
     */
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

        // Also update chatter counts
        val stream = streams[aTagValue]
        if (stream != null && event.pubkey !in stream.chatters) {
            streams[aTagValue] = stream.copy(
                chatters = stream.chatters + event.pubkey,
                lastChatAt = maxOf(stream.lastChatAt, event.created_at)
            )
            emitStreams()
        }

        // Add to chat messages for the stream
        val msgs = chatMessages.getOrPut(aTagValue) { mutableListOf() }
        synchronized(msgs) {
            msgs.add(msg)
            msgs.sortBy { it.createdAt }
        }

        // Update current view if this is the active stream
        if (aTagValue == currentStreamKey) {
            emitCurrentChat()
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

    /**
     * Handle a stream-level zap receipt (kind 9735 with a-tag).
     * Inserts a zap announcement message into the chat list.
     */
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
            _streamZapTotal.value += sats
            emitCurrentChat()
        }
    }

    fun setCurrentStream(aTagValue: String?) {
        val key = aTagValue?.let { Nip53.normalizeATag(it) ?: it }
        currentStreamKey = key
        if (key != null) {
            // Recalculate stream zap total from existing messages
            val msgs = chatMessages[key]
            _streamZapTotal.value = if (msgs != null) {
                synchronized(msgs) { msgs.filter { it.isZapAnnouncement }.sumOf { it.zapAmountSats } }
            } else 0L
            emitCurrentChat()
        } else {
            _streamZapTotal.value = 0L
            _currentChatMessages.value = emptyList()
        }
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
        pendingFollowChatters.clear()
        pendingFollowChatAt.clear()
        currentStreamKey = null
        _liveStreams.value = emptyMap()
        _currentChatMessages.value = emptyList()
        _streamZapTotal.value = 0L
    }
}
