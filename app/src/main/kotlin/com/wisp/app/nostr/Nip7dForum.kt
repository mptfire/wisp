package com.wisp.app.nostr

import com.wisp.app.relay.RelayConfig
import kotlinx.serialization.Serializable

/**
 * NIP-7D (kind:11 topics) + NIP-22 (kind:1111 replies) + NIP-42 AUTH + NIP-70 protected
 * relay-hosted forum helpers.
 */
object Nip7dForum {
    const val KIND_FORUM_TOPIC = 11
    const val KIND_FORUM_REPLY = 1111
    const val KIND_REACTION = 7
    const val KIND_DELETE = 5
    const val KIND_AUTH = 22242
    const val DEFAULT_BOARD_SLUG = "general-discussion"
    const val MAX_TITLE_LENGTH = 200
    const val MAX_BOARD_LENGTH = 64

    @Serializable
    data class ForumRelayConfig(
        val url: String,
        val name: String,
        val webUrl: String? = null,
        val paymentsUrl: String? = null,
        val protectedOnly: Boolean = false
    )

    enum class AdmissionState {
        CHECKING,
        ADMIN,
        WHITELISTED,
        VERIFIED,
        REQUIRED
    }

    data class ForumTopic(
        val event: NostrEvent,
        val title: String,
        val boardSlug: String
    )

    val DEFAULT_FORUMS: List<ForumRelayConfig> = listOf(
        ForumRelayConfig(
            url = "wss://talk.firewisp.de",
            name = "Fire Wisp Talk",
            webUrl = "https://talk.firewisp.de",
            paymentsUrl = "https://talk.firewisp.de/#pay",
            protectedOnly = true
        ),
        ForumRelayConfig(
            url = "wss://talk.scruple.money",
            name = "Scruple Talk",
            webUrl = "https://talk.scruple.money",
            paymentsUrl = "https://talk.scruple.money/#pay",
            protectedOnly = true
        )
    )

    private val RESTRICTED_REASON_REGEX =
        Regex("restricted|auth-required|payment|whitelist|admission", RegexOption.IGNORE_CASE)

    private val BOARD_SAFE_REGEX = Regex("[^a-z0-9_-]")

    fun isDefaultForum(url: String): Boolean {
        val norm = url.trim().trimEnd('/').lowercase()
        return DEFAULT_FORUMS.any { it.url.trimEnd('/').lowercase() == norm }
    }

    /**
     * Normalizes and validates a user-entered forum relay URL.
     * Accepts `wss://host.tld` or bare `host.tld` (prefixed with `wss://`),
     * rejects cleartext `ws://`, userinfo, ports, loopback/LAN/IPs, and whitespace.
     */
    fun normalizeForumRelayUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val lowered = trimmed.lowercase()
        val withScheme = when {
            lowered.startsWith("wss://") -> "wss://" + trimmed.substring(6)
            lowered.startsWith("ws://") || lowered.startsWith("http://") || lowered.startsWith("https://") -> return null
            "://" in trimmed -> return null
            else -> "wss://$trimmed"
        }.trimEnd('/')
        if (!RelayConfig.isValidUrl(withScheme)) return null
        return RelayConfig.publicationUrl(withScheme) ?: withScheme.lowercase()
    }

    fun httpBaseUrlForRelay(wssUrl: String): String? {
        val normalized = normalizeForumRelayUrl(wssUrl) ?: return null
        val httpsUrl = "https://" + normalized.removePrefix("wss://")
        return SafeHttp.validateHttpsUrl(httpsUrl)?.trimEnd('/')
    }

    fun displayHostForRelay(wssUrl: String): String {
        return wssUrl.removePrefix("wss://").removePrefix("ws://").substringBefore('/').trim()
    }

    fun sanitizeBoardSlug(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("#")
            .lowercase()
            .replace(Regex("\\s+"), "-")
            .replace(BOARD_SAFE_REGEX, "")
            .take(MAX_BOARD_LENGTH)
            .trim('-', '_')
        return cleaned.ifEmpty { DEFAULT_BOARD_SLUG }
    }

    fun requiresProtectedTag(forum: ForumRelayConfig?, nip11: RelayInfo?): Boolean {
        return forum?.protectedOnly == true ||
            nip11?.authRequired == true ||
            nip11?.restrictedWrites == true ||
            nip11?.paymentRequired == true
    }

    fun buildTopicTags(
        title: String,
        boardSlug: String,
        requireProtectedTag: Boolean
    ): List<List<String>> {
        val tags = mutableListOf<List<String>>()
        if (requireProtectedTag) tags.add(listOf("-"))
        tags.add(listOf("title", title.trim().take(MAX_TITLE_LENGTH)))
        tags.add(listOf("t", sanitizeBoardSlug(boardSlug)))
        return tags
    }

    fun buildReplyTags(
        topic: NostrEvent,
        relayUrl: String,
        requireProtectedTag: Boolean
    ): List<List<String>> {
        val board = topic.tags.firstOrNull { it.size >= 2 && it[0] == "t" }?.get(1)
            ?.let { sanitizeBoardSlug(it) } ?: DEFAULT_BOARD_SLUG
        val tags = mutableListOf<List<String>>()
        if (requireProtectedTag) tags.add(listOf("-"))
        tags.add(listOf("E", topic.id, relayUrl, topic.pubkey))
        tags.add(listOf("K", KIND_FORUM_TOPIC.toString()))
        tags.add(listOf("P", topic.pubkey))
        tags.add(listOf("e", topic.id, relayUrl, topic.pubkey))
        tags.add(listOf("k", KIND_FORUM_TOPIC.toString()))
        tags.add(listOf("p", topic.pubkey))
        tags.add(listOf("t", board))
        return tags
    }

    fun buildReactionTags(
        target: NostrEvent,
        relayUrl: String,
        requireProtectedTag: Boolean
    ): List<List<String>> {
        val tags = mutableListOf<List<String>>()
        if (requireProtectedTag) tags.add(listOf("-"))
        tags.add(listOf("e", target.id, relayUrl))
        tags.add(listOf("p", target.pubkey))
        return tags
    }

    fun buildDeleteTags(
        targetId: String,
        requireProtectedTag: Boolean
    ): List<List<String>> {
        val tags = mutableListOf<List<String>>()
        if (requireProtectedTag) tags.add(listOf("-"))
        tags.add(listOf("e", targetId))
        return tags
    }

    fun buildAuthTags(relayUrl: String, challenge: String): List<List<String>> = listOf(
        listOf("relay", relayUrl),
        listOf("challenge", challenge)
    )

    fun parseTopic(event: NostrEvent): ForumTopic? {
        if (event.kind != KIND_FORUM_TOPIC) return null
        val title = event.tags.firstOrNull { it.size >= 2 && it[0] == "title" }
            ?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: "Untitled Topic"
        val board = event.tags.firstOrNull { it.size >= 2 && it[0] == "t" }
            ?.get(1)?.let { sanitizeBoardSlug(it) } ?: DEFAULT_BOARD_SLUG
        return ForumTopic(event = event, title = title, boardSlug = board)
    }

    fun isRestrictedReason(reason: String?): Boolean {
        val trimmed = reason?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        return RESTRICTED_REASON_REGEX.containsMatchIn(trimmed)
    }

    /**
     * Multi-signal admission resolution matching the web client:
     * 1. Relay NIP-11 pubkey match -> ADMIN
     * 2. Optional `/api/status/<pubkey>` whitelisted=true -> WHITELISTED
     * 3. Subscription reached EOSE without restriction CLOSED reason -> VERIFIED
     * 4. Explicit whitelisted=false or restriction CLOSED reason -> REQUIRED
     * 5. Topics received -> VERIFIED
     * 6. Otherwise -> REQUIRED if closedReason present else CHECKING
     */
    fun resolveAdmissionState(
        myPubkeyHex: String?,
        nip11Pubkey: String?,
        apiWhitelisted: Boolean?,
        eoseReceived: Boolean,
        closedReason: String?,
        topicCount: Int
    ): AdmissionState {
        val myPk = myPubkeyHex?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val adminPk = nip11Pubkey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (myPk != null && adminPk != null && myPk == adminPk) {
            return AdmissionState.ADMIN
        }
        if (apiWhitelisted == true) {
            return AdmissionState.WHITELISTED
        }
        val restricted = isRestrictedReason(closedReason)
        if (eoseReceived && !restricted) {
            return AdmissionState.VERIFIED
        }
        if (apiWhitelisted == false || restricted) {
            return AdmissionState.REQUIRED
        }
        if (topicCount > 0) {
            return AdmissionState.VERIFIED
        }
        return if (closedReason != null) AdmissionState.REQUIRED else AdmissionState.CHECKING
    }
}
