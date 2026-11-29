package com.wisp.app.nostr

import com.wisp.app.relay.RelayConfig

object Nip53 {
    const val KIND_LIVE_ACTIVITY = 30311
    const val KIND_LIVE_CHAT_MESSAGE = 1311

    val LIVE_DISCOVERY_RELAYS = listOf(
        "wss://relay.snort.social",
        "wss://relay.primal.net",
        "wss://relay.damus.io",
        "wss://nos.lol"
    )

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
        val createdAt: Long
    )

    fun parseLiveActivity(event: NostrEvent): LiveActivity? {
        if (event.kind != KIND_LIVE_ACTIVITY) return null
        val dTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: return null
        val title = event.tags.firstOrNull { it.size >= 2 && it[0] == "title" }?.get(1)
        val summary = event.tags.firstOrNull { it.size >= 2 && it[0] == "summary" }?.get(1)
        val image = event.tags.firstOrNull { it.size >= 2 && it[0] == "image" }?.get(1)
        val status = event.tags.firstOrNull { it.size >= 2 && it[0] == "status" }?.get(1)
        val streamingUrl = event.tags.firstOrNull { it.size >= 2 && it[0] == "streaming" }?.get(1)
        val participants = event.tags
            .filter { it.size >= 2 && it[0] == "p" }
            .map { it[1] to it.getOrNull(3) }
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
        return LiveActivity(
            dTag = dTag,
            hostPubkey = event.pubkey,
            streamerPubkey = streamHost,
            title = title,
            summary = summary,
            image = image,
            status = status,
            streamingUrl = streamingUrl,
            participants = participants,
            relayHints = relayHints,
            createdAt = event.created_at
        )
    }

    fun aTagValue(hostPubkey: String, dTag: String): String =
        "$KIND_LIVE_ACTIVITY:${hostPubkey.lowercase()}:$dTag"

    fun getChatActivityRef(event: NostrEvent): String? {
        if (event.kind != KIND_LIVE_CHAT_MESSAGE) return null
        return event.tags.firstOrNull { it.size >= 2 && it[0] == "a" }?.get(1)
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
