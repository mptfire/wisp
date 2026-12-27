package com.wisp.app.nostr

import com.wisp.app.relay.RelayConfig
import java.net.URI

object Nip53 {
    const val KIND_LIVE_ACTIVITY = 30311
    const val KIND_LIVE_CHAT_MESSAGE = 1311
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
        val isNsfw: Boolean = false
    )

    fun parseLiveActivity(event: NostrEvent): LiveActivity? {
        if (event.kind != KIND_LIVE_ACTIVITY) return null
        val dTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val title = event.tags.firstOrNull { it.size >= 2 && it[0] == "title" }?.get(1)
        val summary = event.tags.firstOrNull { it.size >= 2 && it[0] == "summary" }?.get(1)
        val image = event.tags.firstOrNull { it.size >= 2 && it[0] == "image" }?.get(1)
        val status = event.tags.firstOrNull { it.size >= 2 && it[0] == "status" }?.get(1)
            ?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val streamingCandidates = event.tags
            .filter { it.size >= 2 && it[0] == "streaming" }
            .map { it[1].trim() }
            .filter { it.startsWith("https://", ignoreCase = true) }
        val streamingUrl = streamingCandidates.firstOrNull { isPlayableStreamUrl(it) }
            ?: streamingCandidates.firstOrNull()
        val starts = event.tags.firstOrNull { it.size >= 2 && it[0] == "starts" }?.get(1)
            ?.trim()?.toLongOrNull()?.takeIf { it > 0L }
        val ends = event.tags.firstOrNull { it.size >= 2 && it[0] == "ends" }?.get(1)
            ?.trim()?.toLongOrNull()?.takeIf { it > 0L }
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
        val hasContentWarning = event.tags.any { it.isNotEmpty() && it[0].equals("content-warning", ignoreCase = true) }
        val hasNsfwHashtag = event.tags.any { tag ->
            tag.size >= 2 && tag[0].equals("t", ignoreCase = true) && tag[1].trim().lowercase() in NSFW_HASHTAGS
        }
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
            isNsfw = isNsfw
        )
    }

    fun aTagValue(hostPubkey: String, dTag: String): String =
        "$KIND_LIVE_ACTIVITY:${hostPubkey.lowercase()}:$dTag"

    fun normalizeATag(raw: String?): String? {
        val clean = raw?.trim() ?: return null
        val prefix = "$KIND_LIVE_ACTIVITY:"
        if (!clean.startsWith(prefix)) return null
        val secondSep = clean.indexOf(':', prefix.length)
        if (secondSep <= prefix.length) return null
        val pubkey = clean.substring(prefix.length, secondSep)
        val dTag = clean.substring(secondSep + 1)
        if (!HEX_64_REGEX.matches(pubkey) || dTag.isEmpty()) return null
        return "$prefix${pubkey.lowercase()}:$dTag"
    }

    fun isPlayableStreamUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim() ?: return false
        if (!url.startsWith("https://", ignoreCase = true)) return false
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
        if (!isPlayableStreamUrl(activity.streamingUrl)) return false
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
