package com.wisp.app.ui.component

import android.net.Uri

// Extracted from RichContent.kt (T12) to keep URL matching, Blossom path detection,
// and share/analytics tracking-param stripping modular and easy to audit.

internal val blossomPathRegex = Regex("""^/(?:media/)?[0-9a-f]{64}$""", RegexOption.IGNORE_CASE)

internal fun isBlossomUrl(url: String): Boolean {
    return try {
        val uri = Uri.parse(url)
        val path = uri.path ?: return false
        blossomPathRegex.matches(path)
    } catch (_: Exception) {
        false
    }
}

internal val combinedRegex = Regex(
    """nostr:(note1|nevent1|npub1|nprofile1|naddr1)[a-z0-9]+|(?<!\w)(npub1[a-z0-9]{58})(?!\w|\.[a-zA-Z])|(?:https?|wss?)://\S+|blossom:\S+|(?<![\p{L}\p{M}\p{Nd}_@.])((?:[\p{L}\p{M}0-9](?:[\p{L}\p{M}0-9-]*[\p{L}\p{M}0-9])?\.)+(?:${IANA_TLD_ALTERNATION})(?:/\S*)?)(?![\p{L}\p{M}\p{Nd}_])|(?<!\w)#([\p{L}0-9_][\p{L}\p{M}0-9_-]*)|(?<!\w)((?:note1|nevent1|nprofile1|naddr1)[a-z0-9]{10,})(?!\w)""",
    RegexOption.IGNORE_CASE
)

internal val emojiShortcodeRegex = Regex(""":([a-zA-Z0-9_-]+):""")

internal fun isStandaloneUrl(content: String, matchRange: IntRange): Boolean {
    val before = content.substring(0, matchRange.first)
    val lineStart = before.lastIndexOf('\n') + 1
    val prefix = before.substring(lineStart)
    if (prefix.isNotBlank()) return false

    val after = content.substring(matchRange.last + 1)
    val lineEnd = after.indexOf('\n')
    val suffix = if (lineEnd == -1) after else after.substring(0, lineEnd)
    if (suffix.isNotBlank()) return false

    return true
}

// Strip share/analytics tracking params that sites append when links are copied,
// while preserving meaningful query params. `utm_*` plus the well-known click-ids below
// are stripped on every host; the YouTube-specific share params (si/feature/pp) only on
// YouTube hosts, since `si` is meaningful elsewhere (e.g. Spotify).
private val youtubeHostRegex = Regex(
    """^(?:https?://)?(?:[\w-]+\.)*(?:youtube\.com|youtu\.be|youtube-nocookie\.com)(?:[/?#]|$)""",
    RegexOption.IGNORE_CASE
)
private val youtubeTrackingParams = setOf("si", "feature", "pp")
private val globalTrackingParams = setOf(
    "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", // Google / Facebook ads
    "msclkid", "yclid", "twclid", "ttclid", "igshid", "igsh", // Bing / Yandex / X / TikTok / Instagram
    "mc_cid", "mc_eid", "_hsenc", "_hsmi", "mkt_tok", "vero_id", "oly_enc_id", "oly_anon_id", // email marketing
    "spm", "scm" // Alibaba/AliExpress
)

private fun isTrackingParam(key: String, isYoutube: Boolean): Boolean {
    val k = key.lowercase()
    return k.startsWith("utm_") ||
        k in globalTrackingParams ||
        (isYoutube && k in youtubeTrackingParams)
}

internal fun stripTrackingParams(url: String): String {
    val queryStart = url.indexOf('?')
    if (queryStart < 0) return url
    val isYoutube = youtubeHostRegex.containsMatchIn(url)
    val fragmentStart = url.indexOf('#', queryStart)
    val base = url.substring(0, queryStart)
    val queryEnd = if (fragmentStart >= 0) fragmentStart else url.length
    val fragment = if (fragmentStart >= 0) url.substring(fragmentStart) else ""
    val params = url.substring(queryStart + 1, queryEnd).split('&')
    val kept = params.filter { it.isNotEmpty() && !isTrackingParam(it.substringBefore('='), isYoutube) }
    if (kept.size == params.size) return url
    return if (kept.isEmpty()) base + fragment else "$base?${kept.joinToString("&")}$fragment"
}
