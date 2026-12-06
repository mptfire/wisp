package com.wisp.app.viewmodel

import android.content.SharedPreferences
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip22
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import com.wisp.app.repo.LiveStream
import org.json.JSONArray

enum class SearchDateRange(val label: String, val windowSeconds: Long?) {
    ANY("Any time", null),
    HOURS_24("24h", 86_400L),
    DAYS_7("7d", 7 * 86_400L),
    DAYS_30("30d", 30 * 86_400L)
}

enum class SearchMediaFilter(val label: String) {
    ALL("All"),
    MEDIA("Media"),
    IMAGES("Images"),
    VIDEOS("Videos")
}

enum class SearchReplyFilter(val label: String) {
    ALL("All"),
    NOTES_ONLY("Notes only"),
    REPLIES_ONLY("Replies only")
}

enum class SearchSortMode(val label: String) {
    RECENT("Recent"),
    POPULAR("Popular")
}

data class SearchHashtagHit(
    val tag: String,
    val count: Int
)

private val IMAGE_URL_REGEX = Regex(
    """https?://[^\s<>"']+\.(?:jpg|jpeg|png|gif|webp|avif)(?:\?[^\s<>"']*)?""",
    RegexOption.IGNORE_CASE
)
private val VIDEO_URL_REGEX = Regex(
    """https?://(?:[^\s<>"']+\.(?:mp4|webm|mov|m3u8)(?:\?[^\s<>"']*)?|(?:www\.|m\.)?youtube\.com/watch\?[^\s<>"']+|youtu\.be/[^\s<>"']+)""",
    RegexOption.IGNORE_CASE
)
private val INLINE_HASHTAG_REGEX = Regex("""(?:^|\s)#([a-zA-Z0-9_][a-zA-Z0-9_-]{0,48})""")

fun isReplyNoteEvent(event: NostrEvent): Boolean {
    if (event.kind == Nip22.KIND_COMMENT) return true
    if (event.kind == 6 || event.kind == 16) return false
    return event.tags.any {
        it.size >= 2 && it[0] == "e" && it[1].isNotBlank() &&
            it.getOrNull(3) != "mention" && it.getOrNull(3) != "quote"
    }
}

fun matchesMediaFilter(event: NostrEvent, filter: SearchMediaFilter): Boolean {
    if (filter == SearchMediaFilter.ALL) return true
    var hasImage = IMAGE_URL_REGEX.containsMatchIn(event.content)
    var hasVideo = VIDEO_URL_REGEX.containsMatchIn(event.content)
    for (tag in event.tags) {
        if (tag.isNotEmpty() && tag[0] == "imeta") {
            val mime = tag.drop(1).firstOrNull { it.startsWith("m ", ignoreCase = true) }
                ?.substringAfter(' ')?.trim()?.lowercase()
            if (mime != null) {
                if (mime.startsWith("image/")) hasImage = true
                if (mime.startsWith("video/")) hasVideo = true
            }
            val urlField = tag.drop(1).firstOrNull { it.startsWith("url ", ignoreCase = true) }
                ?.substringAfter(' ')?.trim()
            if (urlField != null) {
                if (IMAGE_URL_REGEX.containsMatchIn(urlField)) hasImage = true
                if (VIDEO_URL_REGEX.containsMatchIn(urlField)) hasVideo = true
            }
        }
    }
    return when (filter) {
        SearchMediaFilter.ALL -> true
        SearchMediaFilter.MEDIA -> hasImage || hasVideo
        SearchMediaFilter.IMAGES -> hasImage
        SearchMediaFilter.VIDEOS -> hasVideo
    }
}

fun filterAndSortSearchNotes(
    events: List<NostrEvent>,
    dateRange: SearchDateRange = SearchDateRange.ANY,
    mediaFilter: SearchMediaFilter = SearchMediaFilter.ALL,
    replyFilter: SearchReplyFilter = SearchReplyFilter.ALL,
    sortMode: SearchSortMode = SearchSortMode.RECENT,
    nowSec: Long = System.currentTimeMillis() / 1000L,
    scoreProvider: (String) -> Long = { 0L }
): List<NostrEvent> {
    val minCreatedAt = dateRange.windowSeconds?.let { nowSec - it }
    val filtered = events.filter { ev ->
        if (minCreatedAt != null && ev.created_at < minCreatedAt) return@filter false
        if (!matchesMediaFilter(ev, mediaFilter)) return@filter false
        when (replyFilter) {
            SearchReplyFilter.ALL -> true
            SearchReplyFilter.NOTES_ONLY -> !isReplyNoteEvent(ev)
            SearchReplyFilter.REPLIES_ONLY -> isReplyNoteEvent(ev)
        }
    }
    return if (sortMode == SearchSortMode.POPULAR) {
        filtered.sortedWith(
            compareByDescending<NostrEvent> { scoreProvider(it.id) }
                .thenByDescending { it.created_at }
        )
    } else {
        filtered.sortedByDescending { it.created_at }
    }
}

fun extractMatchingHashtags(
    rawQuery: String,
    events: List<NostrEvent>,
    limit: Int = 12
): List<SearchHashtagHit> {
    val q = rawQuery.trim().lowercase().removePrefix("#")
    val counts = LinkedHashMap<String, Int>()
    for (ev in events) {
        val perEvent = LinkedHashSet<String>()
        for (tag in ev.tags) {
            if (tag.size >= 2 && tag[0] == "t") {
                val cleaned = tag[1].trim().lowercase().removePrefix("#")
                if (cleaned.isNotEmpty()) perEvent.add(cleaned)
            }
        }
        INLINE_HASHTAG_REGEX.findAll(ev.content).forEach { match ->
            val cleaned = match.groupValues[1].lowercase()
            if (cleaned.isNotEmpty()) perEvent.add(cleaned)
        }
        for (tag in perEvent) {
            counts[tag] = (counts[tag] ?: 0) + 1
        }
    }
    return counts.entries
        .asSequence()
        .filter { q.isEmpty() || it.key.contains(q) }
        .map { SearchHashtagHit(tag = it.key, count = it.value) }
        .sortedWith(
            compareByDescending<SearchHashtagHit> { q.isNotEmpty() && it.tag == q }
                .thenByDescending { q.isNotEmpty() && it.tag.startsWith(q) }
                .thenByDescending { it.count }
                .thenBy { it.tag }
        )
        .take(limit)
        .toList()
}

fun searchLiveStreams(
    rawQuery: String,
    streams: List<LiveStream>,
    profileLookup: (String) -> ProfileData?
): List<LiveStream> {
    val q = rawQuery.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    val qNoHash = q.removePrefix("#")
    return streams
        .filter { stream ->
            val hostPk = stream.activity.streamerPubkey ?: stream.activity.hostPubkey
            val profile = profileLookup(hostPk) ?: profileLookup(stream.activity.hostPubkey)
            val haystack = listOfNotNull(
                stream.activity.title,
                stream.activity.summary,
                stream.activity.dTag,
                profile?.displayName,
                profile?.name,
                profile?.nip05
            ).joinToString(" ").lowercase()
            haystack.contains(q) || (qNoHash.isNotEmpty() && haystack.contains(qNoHash))
        }
        .sortedWith(
            compareByDescending<LiveStream> { it.activity.status == "live" }
                .thenByDescending { it.chatters.size }
                .thenByDescending { it.activity.createdAt }
        )
}

object SearchHistoryHelper {
    const val MAX_HISTORY = 12
    private const val PREF_KEY = "search_history_v1"

    fun add(current: List<String>, query: String): List<String> {
        val clean = query.trim()
        if (clean.length < 2 && !clean.startsWith("#")) return current
        val lower = clean.lowercase()
        return (listOf(clean) + current.filter { it.lowercase() != lower }).take(MAX_HISTORY)
    }

    fun remove(current: List<String>, query: String): List<String> {
        val lower = query.trim().lowercase()
        return current.filter { it.lowercase() != lower }
    }

    fun load(prefs: SharedPreferences): List<String> {
        val raw = prefs.getString(PREF_KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }.take(MAX_HISTORY)
        }.getOrDefault(emptyList())
    }

    fun save(prefs: SharedPreferences, items: List<String>) {
        val clean = items.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_HISTORY)
        if (clean.isEmpty()) {
            prefs.edit().remove(PREF_KEY).apply()
        } else {
            val arr = JSONArray()
            clean.forEach { arr.put(it) }
            prefs.edit().putString(PREF_KEY, arr.toString()).apply()
        }
    }
}
