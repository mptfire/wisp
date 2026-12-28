package com.wisp.app.nostr

import com.wisp.app.relay.RelayConfig
import java.net.URI

object Nip53 {
    const val KIND_LIVE_ACTIVITY = 30311
    const val KIND_AUDIO_SPACE = 30312
    const val KIND_LIVE_CHAT_MESSAGE = 1311
    const val KIND_LIVE_RAID = 1312
    const val KIND_LIVE_CLIP = 1313
    const val KIND_ZAP_GOAL = 9041
    const val LIVE_HEARTBEAT_MAX_AGE_SEC = 2 * 3600L
    const val LIVE_CHAT_GRACE_MAX_AGE_SEC = 3 * 3600L
    const val LIVE_RECENT_CHAT_WINDOW_SEC = 30 * 60L

    private val HEX_64_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val WEBPAGE_EXT_REGEX = Regex("\\.(html?|php|asp|aspx)$", RegexOption.IGNORE_CASE)
    private val NON_STREAM_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "youtu.be",
        "twitch.tv",
        "www.twitch.tv",
        "x.com",
        "twitter.com",
        "kick.com",
        "www.kick.com",
        "rumble.com",
        "njump.me",
        "nostr.com"
    )

    val LIVE_DISCOVERY_RELAYS = listOf(
        "wss://relay.snort.social",
        "wss://relay.primal.net",
        "wss://relay.damus.io",
        "wss://relay.ditto.pub"
    )

    private val NSFW_HASHTAGS = setOf("nsfw", "18+", "adult", "explicit", "porn", "xxx", "erotica", "lewd")
    private val NSFW_TEXT_REGEX = Regex("""(?:\bnsfw\b|\b18\+\b|🔞)""", RegexOption.IGNORE_CASE)

    data class LiveActivity(
        val dTag: String,
        val hostPubkey: String,
        val streamerPubkey: String?,
        val title: String?,
        val summary: String?,
        val image: String?,
        val status: String?,
        val streamingUrl: String?,
        val participants: List<Pair<String, String?>>,
        val relayHints: List<String>,
        val createdAt: Long,
        val starts: Long? = null,
        val ends: Long? = null,
        val eventId: String? = null,
        val isNsfw: Boolean = false,
        val recordingUrl: String? = null,
        val currentParticipants: Int? = null,
        val totalParticipants: Int? = null,
        val hashtags: List<String> = emptyList(),
        val isAudioSpace: Boolean = false,
        val kind: Int = KIND_LIVE_ACTIVITY,
        val goalId: String? = null
    )

    data class LiveRaid(
        val id: String,
        val senderPubkey: String,
        val fromATag: String,
        val toATag: String,
        val fromHostPubkey: String,
        val fromDTag: String,
        val toHostPubkey: String,
        val toDTag: String,
        val toRelayHint: String?,
        val content: String,
        val createdAt: Long
    )

    data class ZapGoal(
        val id: String,
        val authorPubkey: String,
        val targetMsats: Long,
        val summary: String,
        val closedAt: Long?,
        val relays: List<String>,
        val aTag: String?,
        val createdAt: Long
    ) {
        val targetSats: Long get() = targetMsats / 1000L
    }

    data class LiveClip(
        val id: String,
        val authorPubkey: String,
        val title: String?,
        val videoUrl: String,
        val aTag: String?,
        val createdAt: Long
    )

    fun parseLiveActivity(event: NostrEvent): LiveActivity? {
        if (event.kind != KIND_LIVE_ACTIVITY && event.kind != KIND_AUDIO_SPACE) return null
        val isSpace = event.kind == KIND_AUDIO_SPACE
        val dTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val title = event.tags.firstOrNull { it.size >= 2 && (it[0] == "title" || (isSpace && it[0] == "room")) }?.get(1)
        val summary = event.tags.firstOrNull { it.size >= 2 && it[0] == "summary" }?.get(1)
        val image = event.tags.firstOrNull { it.size >= 2 && it[0] == "image" }?.get(1)
            ?.trim()?.takeIf { NipScrupleTips.isValidPublicMintUrl(it) }
        val rawStatus = event.tags.firstOrNull { it.size >= 2 && it[0] == "status" }?.get(1)
            ?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val status = when {
            isSpace && rawStatus == "open" -> "live"
            isSpace && rawStatus == "closed" -> "ended"
            else -> rawStatus
        }
        val streamingCandidates = event.tags
            .filter { it.size >= 2 && (it[0] == "streaming" || (isSpace && it[0] == "service")) }
            .map { it[1].trim() }
            .filter { it.startsWith("https://", ignoreCase = true) }
        val streamingUrl = streamingCandidates.firstOrNull { isPlayableStreamUrl(it) }
            ?: if (isSpace) streamingCandidates.firstOrNull { NipScrupleTips.isValidPublicMintUrl(it) } else null
        val recordingUrl = event.tags
            .firstOrNull { it.size >= 2 && it[0] == "recording" }
            ?.get(1)?.trim()
            ?.takeIf { isPlayableStreamUrl(it) }
        val starts = event.tags.firstOrNull { it.size >= 2 && it[0] == "starts" }?.get(1)
            ?.trim()?.toLongOrNull()?.takeIf { it > 0L }
        val ends = event.tags.firstOrNull { it.size >= 2 && it[0] == "ends" }?.get(1)
            ?.trim()?.toLongOrNull()?.takeIf { it > 0L }
        val currentParticipants = event.tags.firstOrNull { it.size >= 2 && it[0] == "current_participants" }?.get(1)
            ?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        val totalParticipants = event.tags.firstOrNull { it.size >= 2 && it[0] == "total_participants" }?.get(1)
            ?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        val goalId = event.tags.firstOrNull { it.size >= 2 && it[0] == "goal" }?.get(1)
            ?.trim()?.lowercase()?.takeIf { HEX_64_REGEX.matches(it) }
        val participants = event.tags
            .filter { it.size >= 2 && it[0] == "p" }
            .map { it[1].lowercase() to it.getOrNull(3) }
        val streamHost = participants.firstOrNull {
            it.second.equals("Host", ignoreCase = true)
        }?.first
        val relayHints = event.tags
            .asSequence()
            .filter { it.size >= 2 && (it[0] == "relays" || it[0] == "relay" || it[0] == "r") }
            .flatMap { tag ->
                if (tag[0] == "relays") tag.drop(1).asSequence()
                else sequenceOf(tag[1])
            }
            .mapNotNull { raw ->
                val canonical = RelayConfig.publicationUrl(raw.trim()) ?: return@mapNotNull null
                if (RelayConfig.isValidUrl(canonical)) canonical else null
            }
            .distinct()
            .toList()
        val hashtags = event.tags
            .asSequence()
            .filter { it.size >= 2 && it[0].equals("t", ignoreCase = true) }
            .map { it[1].trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(8)
            .toList()
        val hasContentWarning = event.tags.any { it.isNotEmpty() && it[0].equals("content-warning", ignoreCase = true) }
        val hasNsfwHashtag = hashtags.any { it in NSFW_HASHTAGS }
        val hasNsfwText = (title != null && NSFW_TEXT_REGEX.containsMatchIn(title)) ||
            (summary != null && NSFW_TEXT_REGEX.containsMatchIn(summary))
        val isNsfw = hasContentWarning || hasNsfwHashtag || hasNsfwText

        return LiveActivity(
            dTag = dTag,
            hostPubkey = event.pubkey.lowercase(),
            streamerPubkey = streamHost,
            title = title,
            summary = summary,
            image = image,
            status = status,
            streamingUrl = streamingUrl,
            participants = participants,
            relayHints = relayHints,
            createdAt = event.created_at,
            starts = starts,
            ends = ends,
            eventId = event.id.takeIf { it.isNotBlank() },
            isNsfw = isNsfw,
            recordingUrl = recordingUrl,
            currentParticipants = currentParticipants,
            totalParticipants = totalParticipants,
            hashtags = hashtags,
            isAudioSpace = isSpace,
            kind = event.kind,
            goalId = goalId
        )
    }

    fun aTagValue(hostPubkey: String, dTag: String, kind: Int = KIND_LIVE_ACTIVITY): String =
        "$kind:${hostPubkey.lowercase()}:$dTag"

    fun normalizeATag(raw: String?): String? {
        val clean = raw?.trim() ?: return null
        val kindPrefix = when {
            clean.startsWith("$KIND_LIVE_ACTIVITY:") -> "$KIND_LIVE_ACTIVITY:"
            clean.startsWith("$KIND_AUDIO_SPACE:") -> "$KIND_AUDIO_SPACE:"
            else -> return null
        }
        val secondSep = clean.indexOf(':', kindPrefix.length)
        if (secondSep <= kindPrefix.length) return null
        val pubkey = clean.substring(kindPrefix.length, secondSep)
        val dTag = clean.substring(secondSep + 1)
        if (!HEX_64_REGEX.matches(pubkey) || dTag.isEmpty()) return null
        return "$kindPrefix${pubkey.lowercase()}:$dTag"
    }

    /** Split a normalized `30311:<pubkey>:<dTag>` or `30312:<pubkey>:<dTag>` into (kind, pubkey, dTag). */
    fun parseATagParts(raw: String?): Triple<Int, String, String>? {
        val normalized = normalizeATag(raw) ?: return null
        val firstSep = normalized.indexOf(':')
        val secondSep = normalized.indexOf(':', firstSep + 1)
        val kind = normalized.substring(0, firstSep).toIntOrNull() ?: return null
        val pubkey = normalized.substring(firstSep + 1, secondSep)
        val dTag = normalized.substring(secondSep + 1)
        return Triple(kind, pubkey, dTag)
    }

    /**
     * Parses a NIP-53 live-stream raid event (`kind: 1312`).
     * Convention: `"a"` tag with marker `"root"` = source stream being raided from;
     * `"a"` tag with marker `"mention"` = destination stream being raided to.
     */
    fun parseLiveRaid(event: NostrEvent): LiveRaid? {
        if (event.kind != KIND_LIVE_RAID) return null
        val rootTag = event.tags.firstOrNull { it.size >= 4 && it[0] == "a" && it[3].equals("root", ignoreCase = true) }
            ?: return null
        val mentionTag = event.tags.firstOrNull { it.size >= 4 && it[0] == "a" && it[3].equals("mention", ignoreCase = true) }
            ?: return null
        val fromATag = normalizeATag(rootTag[1]) ?: return null
        val toATag = normalizeATag(mentionTag[1]) ?: return null
        if (fromATag == toATag) return null
        val (_, fromHost, fromDTag) = parseATagParts(fromATag) ?: return null
        val (_, toHost, toDTag) = parseATagParts(toATag) ?: return null
        val toRelayHint = mentionTag.getOrNull(2)?.trim()?.let { raw ->
            RelayConfig.publicationUrl(raw)?.takeIf { RelayConfig.isValidUrl(it) }
        }
        return LiveRaid(
            id = event.id,
            senderPubkey = event.pubkey.lowercase(),
            fromATag = fromATag,
            toATag = toATag,
            fromHostPubkey = fromHost,
            fromDTag = fromDTag,
            toHostPubkey = toHost,
            toDTag = toDTag,
            toRelayHint = toRelayHint,
            content = event.content.trim(),
            createdAt = event.created_at
        )
    }

    /**
     * Fail-closed anti-hijack check: an outgoing raid from a stream MUST be signed by either the
     * stream's hosting pubkey or its declared `"Host"` streamer pubkey. Rejects spoofed kind:1312
     * events from arbitrary chat viewers.
     */
    fun isAuthorizedOutgoingRaid(
        raid: LiveRaid,
        sourceActivity: LiveActivity?,
        sourceHostPubkey: String = raid.fromHostPubkey
    ): Boolean {
        val sender = raid.senderPubkey.lowercase()
        if (sender == sourceHostPubkey.lowercase()) return true
        val streamer = sourceActivity?.streamerPubkey?.lowercase()
        if (!streamer.isNullOrBlank() && sender == streamer) return true
        return false
    }

    fun buildRaidEventTags(
        fromHostPubkey: String,
        fromDTag: String,
        fromRelayHint: String,
        toHostPubkey: String,
        toDTag: String,
        toRelayHint: String
    ): List<List<String>> = listOf(
        listOf("a", aTagValue(fromHostPubkey, fromDTag), fromRelayHint, "root"),
        listOf("a", aTagValue(toHostPubkey, toDTag), toRelayHint, "mention"),
        listOf("p", toHostPubkey.lowercase())
    )

    /** Parses a NIP-75 Zap Goal (`kind: 9041`). */
    fun parseZapGoal(event: NostrEvent): ZapGoal? {
        if (event.kind != KIND_ZAP_GOAL) return null
        val targetMsats = event.tags.firstOrNull { it.size >= 2 && it[0] == "amount" }?.get(1)
            ?.trim()?.toLongOrNull()?.takeIf { it in 1_000L..2_100_000_000_000_000_000L } ?: return null
        val closedAt = event.tags.firstOrNull { it.size >= 2 && it[0] == "closed_at" }?.get(1)
            ?.trim()?.toLongOrNull()?.takeIf { it > 0L }
        val relays = event.tags
            .asSequence()
            .filter { it.size >= 2 && it[0] == "relays" }
            .flatMap { it.drop(1).asSequence() }
            .mapNotNull { RelayConfig.publicationUrl(it.trim())?.takeIf { u -> RelayConfig.isValidUrl(u) } }
            .distinct()
            .toList()
        val aTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "a" }?.get(1)
            ?.let { normalizeATag(it) }
        val summary = event.content.trim().ifEmpty {
            event.tags.firstOrNull { it.size >= 2 && it[0] == "summary" }?.get(1)?.trim().orEmpty()
        }
        return ZapGoal(
            id = event.id,
            authorPubkey = event.pubkey.lowercase(),
            targetMsats = targetMsats,
            summary = summary,
            closedAt = closedAt,
            relays = relays,
            aTag = aTag,
            createdAt = event.created_at
        )
    }

    /** Parses a NIP-53 Live Stream Clip (`kind: 1313`). */
    fun parseLiveClip(event: NostrEvent): LiveClip? {
        if (event.kind != KIND_LIVE_CLIP) return null
        val videoUrl = event.tags.firstOrNull { it.size >= 2 && it[0] == "r" }?.get(1)?.trim()
            ?.takeIf { isPlayableStreamUrl(it) } ?: return null
        val title = event.tags.firstOrNull { it.size >= 2 && it[0] == "title" }?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: event.content.trim().takeIf { it.isNotEmpty() }
        val aTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "a" }?.get(1)
            ?.let { normalizeATag(it) }
        return LiveClip(
            id = event.id,
            authorPubkey = event.pubkey.lowercase(),
            title = title,
            videoUrl = videoUrl,
            aTag = aTag,
            createdAt = event.created_at
        )
    }

    fun isPlayableStreamUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim() ?: return false
        if (!NipScrupleTips.isValidPublicMintUrl(url)) return false
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
            if (host in NON_STREAM_HOSTS) return false
            val path = uri.path ?: ""
            if (WEBPAGE_EXT_REGEX.containsMatchIn(path)) return false
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Tombstone-aware comparison so an older `live` event from a lagging relay can never resurrect
     * a stream after a newer (or same-second) `ended` / `planned` event has already been observed.
     */
    fun shouldAcceptActivityUpdate(
        existingCreatedAt: Long?,
        existingStatus: String?,
        incomingCreatedAt: Long,
        incomingStatus: String?
    ): Boolean {
        if (existingCreatedAt == null) return true
        if (incomingCreatedAt > existingCreatedAt) return true
        if (incomingCreatedAt < existingCreatedAt) return false
        return existingStatus == "live" && incomingStatus != "live"
    }

    fun isLiveStreamFresh(
        activity: LiveActivity,
        lastChatAt: Long = 0L,
        nowSec: Long = System.currentTimeMillis() / 1000L
    ): Boolean {
        if (activity.status != "live") return false
        if (!activity.isAudioSpace && !isPlayableStreamUrl(activity.streamingUrl)) return false
        val ends = activity.ends
        if (ends != null && ends > 0L && ends <= nowSec) return false
        if (activity.createdAt > nowSec + 300L) return false

        val ageSec = nowSec - activity.createdAt
        if (ageSec <= LIVE_HEARTBEAT_MAX_AGE_SEC) return true
        if (
            ageSec <= LIVE_CHAT_GRACE_MAX_AGE_SEC &&
            lastChatAt > 0L &&
            nowSec - lastChatAt <= LIVE_RECENT_CHAT_WINDOW_SEC
        ) {
            return true
        }
        return false
    }

    fun getChatActivityRef(event: NostrEvent): String? {
        if (event.kind != KIND_LIVE_CHAT_MESSAGE) return null
        val raw = event.tags.firstOrNull { it.size >= 2 && it[0] == "a" }?.get(1)
        return normalizeATag(raw)
    }

    fun buildChatMessage(
        privkey: ByteArray,
        pubkey: ByteArray,
        hostPubkey: String,
        dTag: String,
        relayHint: String,
        content: String,
        replyToId: String? = null
    ): NostrEvent {
        val tags = mutableListOf(
            listOf("a", aTagValue(hostPubkey, dTag), relayHint, "root"),
            listOf("p", hostPubkey.lowercase())
        )
        if (replyToId != null) {
            tags.add(listOf("e", replyToId, "", "reply"))
        }
        return NostrEvent.create(
            privkey = privkey,
            pubkey = pubkey,
            kind = KIND_LIVE_CHAT_MESSAGE,
            content = content,
            tags = tags
        )
    }
}
