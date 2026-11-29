package com.wisp.app.viewmodel

import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.Nip88
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrUriData
import com.wisp.app.nostr.ProfileData
import java.time.LocalDate
import java.time.ZoneOffset

data class ParsedSearchQuery(
    val raw: String,
    val textTerms: List<String> = emptyList(),
    val quotedPhrases: List<String> = emptyList(),
    val excludedTerms: List<String> = emptyList(),
    val hashtags: List<String> = emptyList(),
    val fromAuthors: List<String> = emptyList(),
    val fromHandles: List<String> = emptyList(),
    val kinds: Set<Int> = emptySet(),
    val onlyReplies: Boolean = false,
    val onlyMedia: Boolean = false,
    val since: Long? = null,
    val until: Long? = null
)

/**
 * Amethyst-inspired search query parser, NIP-50 / brainstorm filter builder,
 * client-side post filter (`matches`), and relevance/WoT ranking helpers.
 */
object SearchOperatorParser {
    private val HEX_64 = Regex("^[0-9a-fA-F]{64}$")
    private val DATE_RE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
    private val RELATIVE_RE = Regex("^(\\d+)([hdwmy])$", RegexOption.IGNORE_CASE)
    private val MEDIA_URL_RE = Regex(
        "https?://\\S+\\.(?:jpg|jpeg|png|webp|gif|mp4|mov|webm)(?:\\?\\S*)?",
        RegexOption.IGNORE_CASE
    )
    private val TOKENIZER = Regex("-\"([^\"]+)\"|\"([^\"]+)\"|(\\S+)")

    fun parse(input: String, nowEpochSec: Long = System.currentTimeMillis() / 1000): ParsedSearchQuery {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ParsedSearchQuery(raw = input)

        val textTerms = mutableListOf<String>()
        val quotedPhrases = mutableListOf<String>()
        val excludedTerms = mutableListOf<String>()
        val hashtags = linkedSetOf<String>()
        val fromAuthors = linkedSetOf<String>()
        val fromHandles = linkedSetOf<String>()
        val kinds = linkedSetOf<Int>()
        var onlyReplies = false
        var onlyMedia = false
        var since: Long? = null
        var until: Long? = null

        for (match in TOKENIZER.findAll(trimmed)) {
            val negQuoted = match.groupValues[1]
            val quoted = match.groupValues[2]
            val token = match.groupValues[3]

            when {
                negQuoted.isNotEmpty() -> {
                    val v = negQuoted.trim()
                    if (v.isNotEmpty()) excludedTerms.add(v)
                }
                quoted.isNotEmpty() -> {
                    val v = quoted.trim()
                    if (v.isNotEmpty()) quotedPhrases.add(v)
                }
                token.isNotEmpty() -> {
                    when {
                        token.startsWith("-") && token.length > 1 && !token.contains(':') -> {
                            val v = token.substring(1).trim()
                            if (v.isNotEmpty()) excludedTerms.add(v)
                        }
                        token.startsWith("#") && token.length > 1 -> {
                            val tag = token.substring(1).trim().lowercase()
                            if (tag.isNotEmpty()) hashtags.add(tag)
                        }
                        token.contains(':') && !token.startsWith("http://", ignoreCase = true) &&
                            !token.startsWith("https://", ignoreCase = true) &&
                            !token.startsWith("nostr:", ignoreCase = true) -> {
                            val idx = token.indexOf(':')
                            val op = token.substring(0, idx).lowercase()
                            val value = token.substring(idx + 1).trim()
                            if (value.isEmpty()) {
                                textTerms.add(token)
                                continue
                            }
                            when (op) {
                                "from" -> parseFromOperator(value, fromAuthors, fromHandles)
                                "kind" -> {
                                    when (value.lowercase()) {
                                        "note", "notes", "text" -> kinds.add(1)
                                        "article", "articles", "long" -> kinds.add(30023)
                                        "media", "image", "images", "photo", "photos" -> {
                                            onlyMedia = true
                                            kinds.addAll(listOf(1, 20, 21, 22))
                                        }
                                        "video", "videos" -> kinds.addAll(listOf(21, 22))
                                        "poll", "polls" -> kinds.addAll(listOf(Nip88.KIND_POLL, 6969))
                                        "live", "stream" -> kinds.add(Nip53.KIND_LIVE_ACTIVITY)
                                        "reply", "replies" -> {
                                            onlyReplies = true
                                            kinds.add(1)
                                        }
                                        else -> {
                                            val numeric = value.toIntOrNull()
                                            if (numeric != null && numeric >= 0) {
                                                kinds.add(numeric)
                                            } else {
                                                textTerms.add(token)
                                            }
                                        }
                                    }
                                }
                                "since" -> {
                                    val ts = parseDateOrRelative(value, isEndOfDay = false, nowEpochSec = nowEpochSec)
                                    if (ts != null) since = maxOf(since ?: ts, ts)
                                    else textTerms.add(token)
                                }
                                "until" -> {
                                    val ts = parseDateOrRelative(value, isEndOfDay = true, nowEpochSec = nowEpochSec)
                                    if (ts != null) until = minOf(until ?: ts, ts)
                                    else textTerms.add(token)
                                }
                                else -> textTerms.add(token)
                            }
                        }
                        else -> textTerms.add(token)
                    }
                }
            }
        }

        return ParsedSearchQuery(
            raw = input,
            textTerms = textTerms,
            quotedPhrases = quotedPhrases,
            excludedTerms = excludedTerms,
            hashtags = hashtags.toList(),
            fromAuthors = fromAuthors.toList(),
            fromHandles = fromHandles.toList(),
            kinds = kinds,
            onlyReplies = onlyReplies,
            onlyMedia = onlyMedia,
            since = since,
            until = until
        )
    }

    private fun parseFromOperator(
        rawValue: String,
        fromAuthors: MutableSet<String>,
        fromHandles: MutableSet<String>
    ) {
        val bare = rawValue.removePrefix("nostr:").removePrefix("@").trim()
        if (bare.isEmpty()) return
        if (HEX_64.matches(bare)) {
            fromAuthors.add(bare.lowercase())
            return
        }
        val lower = bare.lowercase()
        if (lower.startsWith("npub1") || lower.startsWith("nprofile1")) {
            val decoded = Nip19.decodeNostrUri("nostr:$lower")
            if (decoded is NostrUriData.ProfileRef) {
                fromAuthors.add(decoded.pubkey.lowercase())
                return
            }
        }
        fromHandles.add(lower)
    }

    private fun parseDateOrRelative(value: String, isEndOfDay: Boolean, nowEpochSec: Long): Long? {
        DATE_RE.matchEntire(value)?.let { m ->
            return runCatching {
                val date = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                if (isEndOfDay) {
                    date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toEpochSecond() - 1L
                } else {
                    date.atStartOfDay(ZoneOffset.UTC).toEpochSecond()
                }
            }.getOrNull()
        }
        RELATIVE_RE.matchEntire(value)?.let { m ->
            val count = m.groupValues[1].toLongOrNull()?.coerceAtLeast(1L) ?: return null
            val unitSec = when (m.groupValues[2].lowercase()) {
                "h" -> 3600L
                "d" -> 86400L
                "w" -> 7 * 86400L
                "m" -> 30 * 86400L
                "y" -> 365 * 86400L
                else -> return null
            }
            return (nowEpochSec - count * unitSec).coerceAtLeast(0L)
        }
        return null
    }

    /** True when query has `#hashtag` (and optional filters like kind/since/until) with no NIP-50 text or `from:`. */
    fun isPureHashtagQuery(q: ParsedSearchQuery): Boolean =
        q.hashtags.isNotEmpty() &&
            q.textTerms.isEmpty() &&
            q.quotedPhrases.isEmpty() &&
            q.fromAuthors.isEmpty() &&
            q.fromHandles.isEmpty()

    /**
     * Build the NIP-50 `search` field for note queries. Returns null when there are no text/phrase terms
     * and it should use pure `#t` or `authors` filters instead.
     *
     * When [brainstormObserverPubkey] is non-null:
     * - non-blank 64-hex appends `observer:<pubkey>` (WoT-ranked read on search.brainstorm.world)
     * - empty string appends `include:spam` (unranked read when signed out or WoT disabled)
     */
    fun buildNip50SearchString(
        q: ParsedSearchQuery,
        brainstormObserverPubkey: String? = null
    ): String? {
        val parts = mutableListOf<String>()
        parts.addAll(q.textTerms)
        for (phrase in q.quotedPhrases) {
            parts.add("\"$phrase\"")
        }
        if (parts.isEmpty() && q.hashtags.isNotEmpty() && !isPureHashtagQuery(q)) {
            parts.addAll(q.hashtags.map { "#$it" })
        }
        if (parts.isEmpty()) return null
        if (brainstormObserverPubkey != null) {
            if (brainstormObserverPubkey.isNotBlank()) {
                parts.add("observer:${brainstormObserverPubkey.lowercase()}")
            } else {
                parts.add("include:spam")
            }
        }
        return parts.joinToString(" ")
    }

    /** Plain user-facing query text passed to kind-0 profile search & local cache lookups. */
    fun plainQueryText(q: ParsedSearchQuery): String {
        val parts = mutableListOf<String>()
        parts.addAll(q.textTerms)
        parts.addAll(q.quotedPhrases)
        if (parts.isEmpty() && q.fromHandles.isNotEmpty()) {
            parts.addAll(q.fromHandles)
        }
        return parts.joinToString(" ").trim()
    }

    fun buildNoteFilters(
        q: ParsedSearchQuery,
        resolvedAuthors: List<String>,
        defaultKinds: List<Int>,
        limit: Int,
        brainstormObserverPubkey: String? = null
    ): List<Filter> {
        val effectiveKinds = (q.kinds.takeIf { it.isNotEmpty() }?.toList() ?: defaultKinds)
        val authors = resolvedAuthors.distinct().takeIf { it.isNotEmpty() }
        val nip50 = buildNip50SearchString(q, brainstormObserverPubkey)

        if (nip50 == null) {
            // Pure hashtag / author / operator-only filter — no NIP-50 text needed.
            if (q.hashtags.isEmpty() && authors == null) return emptyList()
            return listOf(
                Filter(
                    kinds = effectiveKinds,
                    authors = authors,
                    tTags = q.hashtags.takeIf { it.isNotEmpty() },
                    since = q.since,
                    until = q.until,
                    limit = limit
                )
            )
        }

        return listOf(
            Filter(
                kinds = effectiveKinds,
                authors = authors,
                tTags = q.hashtags.takeIf { it.isNotEmpty() },
                since = q.since,
                until = q.until,
                limit = limit,
                search = nip50
            )
        )
    }

    /**
     * Client-side `keep()` gate (equivalent to Amethyst's `SearchPipeline.keep`):
     * enforces `-excludedTerms`, `"quoted phrases"`, `since`/`until`, `kind:`, `kind:reply`,
     * `kind:media`, `#hashtags`, and resolved `authors`.
     */
    fun matches(
        event: NostrEvent,
        q: ParsedSearchQuery,
        resolvedAuthors: Set<String> = emptySet(),
        requireTextMatchForLocal: Boolean = false
    ): Boolean {
        if (resolvedAuthors.isNotEmpty() && event.pubkey.lowercase() !in resolvedAuthors) return false
        if (q.kinds.isNotEmpty() && event.kind !in q.kinds) return false
        if (q.since != null && event.created_at < q.since) return false
        if (q.until != null && event.created_at > q.until) return false
        if (q.onlyReplies && event.tags.none { it.size >= 2 && it[0] == "e" }) return false
        if (q.onlyMedia) {
            val isMediaKind = event.kind == 20 || event.kind == 21 || event.kind == 22
            val hasMediaTag = event.tags.any { it.isNotEmpty() && it[0] == "imeta" }
            val hasMediaUrl = MEDIA_URL_RE.containsMatchIn(event.content)
            if (!isMediaKind && !hasMediaTag && !hasMediaUrl) return false
        }

        val lowerContent = event.content.lowercase()
        val tagStrings by lazy(LazyThreadSafetyMode.NONE) {
            event.tags.asSequence().flatMap { it.asSequence() }.joinToString(" ").lowercase()
        }

        for (excluded in q.excludedTerms) {
            val needle = excluded.lowercase()
            if (lowerContent.contains(needle) || tagStrings.contains(needle)) return false
        }

        for (phrase in q.quotedPhrases) {
            if (!lowerContent.contains(phrase.lowercase())) return false
        }

        if (q.hashtags.isNotEmpty()) {
            val eventTags = event.tags
                .asSequence()
                .filter { it.size >= 2 && it[0] == "t" }
                .map { it[1].lowercase() }
                .toSet()
            for (tag in q.hashtags) {
                if (tag !in eventTags && !lowerContent.contains("#$tag")) return false
            }
        }

        if (requireTextMatchForLocal && q.textTerms.isNotEmpty()) {
            for (term in q.textTerms) {
                val needle = term.lowercase()
                if (!lowerContent.contains(needle) && !tagStrings.contains(needle)) return false
            }
        }

        return true
    }

    fun scoreProfile(
        profile: ProfileData,
        queryLower: String,
        isFollowing: Boolean,
        isInWot: Boolean,
        wotVouches: Int = 0
    ): Int {
        var score = 0
        val name = profile.name?.lowercase().orEmpty()
        val display = profile.displayName?.lowercase().orEmpty()
        val nip05 = profile.nip05?.lowercase().orEmpty()
        val nip05Local = nip05.substringBefore('@')

        if (queryLower.isNotEmpty()) {
            when {
                name == queryLower || display == queryLower || nip05 == queryLower || nip05Local == queryLower ->
                    score += 300
                name.startsWith(queryLower) || display.startsWith(queryLower) || nip05Local.startsWith(queryLower) ->
                    score += 180
                name.contains(queryLower) || display.contains(queryLower) ->
                    score += 80
                nip05.contains(queryLower) ->
                    score += 50
            }
        }
        if (isFollowing) score += 400
        else if (isInWot) score += 200 + wotVouches.coerceAtMost(100)
        if (!profile.nip05.isNullOrBlank()) score += 20
        if (!profile.picture.isNullOrBlank()) score += 10
        return score
    }

    fun scoreNote(
        event: NostrEvent,
        q: ParsedSearchQuery,
        isFollowing: Boolean,
        isInWot: Boolean
    ): Double {
        var score = 0.0
        val lower = event.content.lowercase()
        for (term in q.textTerms) {
            if (lower.contains(term.lowercase())) score += 2.0
        }
        for (phrase in q.quotedPhrases) {
            if (lower.contains(phrase.lowercase())) score += 4.0
        }
        if (isFollowing) score += 5.0
        else if (isInWot) score += 2.5
        return score
    }
}
