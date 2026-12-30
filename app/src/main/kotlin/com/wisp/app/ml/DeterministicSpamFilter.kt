package com.wisp.app.ml

import com.wisp.app.nostr.NostrEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Deterministic Nostr bot/spam heuristics ported from firewisp-web `spamFilter.ts`.
 * Runs alongside [NSpamClassifier] to catch deterministic bot patterns (mixed-script
 * homoglyphs, invisible-char obfuscation, clock-divider bots, raw JSON/hex/base64
 * telemetry payloads, scam phrases/hashtags, excessive mentions/hashtags, and
 * cross-account copy-paste floods) with zero false positives on self or direct follows.
 */
object DeterministicSpamFilter {

    data class Result(
        val isSpam: Boolean,
        val score: Int,
        val reasons: List<String>
    )

    private val invisibleCharRegex = Regex(
        "[\u00AD\u034F\u061C\u115F\u1160\u17B4\u17B5\u180E\u200B-\u200F\u202A-\u202E\u2060-\u206F\u3164\uFEFF\uFFA0]"
    )

    private val urlRegex = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val nostrUriRegex = Regex("""nostr:[0-9a-z]+""", RegexOption.IGNORE_CASE)

    private val spamPhraseRegex = Regex(
        """(?:\b(?:airdrop|giveaway|claim\s+your\s+(?:free|reward|tokens?|btc|eth|sats)|claim\s+(?:up\s+to\s+)?\d+(?:\.\d+)?\s*(?:eth|btc|usdt|sol)|free\s+(?:btc|eth|bitcoin|usdt|crypto|money)|win\s+free\s+(?:eth|btc|crypto)|(?:eth|btc|crypto)\s+(?:airdrop|giveaway|drop|claim)|eligible\s+for\s+(?:the\s+)?(?:eth|btc|airdrop|drop|reward)|wallet\s+(?:snapshot|eligibility|claim)|guaranteed\s+(?:profit|returns?)|100x\s+gem|pump\s+signal|dm\s+(?:me\s+)?for\s+promo|whatsapp\s*\+?\d|casino\s+bonus|slot\s+gacor|judi\s+online|togel|betting\s+tips|double\s+your\s+(?:btc|eth|bitcoin|sats)|send\s+\d+\s*(?:btc|eth|sats)\s+get|wallet\s+audit|ai\s+audit)\b|https?://(?:t\.me|wa\.me|tinyurl\.com|bit\.ly)/)""",
        RegexOption.IGNORE_CASE
    )

    private val machineTagRegex = Regex(
        """^(?:relay-selftest|xvd-stat|zambo-receipt|sp_[0-9a-f]{6,}|heartbeat|nostr-test|bot-ping)$""",
        RegexOption.IGNORE_CASE
    )

    private val scamTagRegex = Regex(
        """^(?:airdrop|airdrops|giveaway|giveaways|freecrypto|freebtc|freeeth|cryptogiveaway|ethgiveaway|btcgiveaway)$""",
        RegexOption.IGNORE_CASE
    )

    // Clock / ASCII divider bots (e.g. "--------20:30--------", "✄--- 20:30 ---✄")
    private val clockDividerRegex = Regex(
        """^[\s\-_=~*✄✂─═•·:|—–]+\d{1,2}:\d{2}(?::\d{2})?[\s\-_=~*✄✂─═•·:|—–]*$"""
    )

    private val pureHexRegex = Regex("""^[0-9a-f]{32,}$""", RegexOption.IGNORE_CASE)
    private val base64BlobRegex = Regex("""^[A-Za-z0-9+/=_-]{60,}$""")
    private val longEncodedTokenRegex = Regex("""[A-Za-z0-9+/=._-]{48,}""")
    private val tokenSplitRegex = Regex("""[\s.,!?:;()\[\]{}"'<>|\\/@#]+""")
    private val whitespaceRegex = Regex("""\s+""")
    private const val MAX_EVAL_CONTENT_CHARS = 16_384
    private const val MAX_DUPLICATE_AUTHORS_TRACKED = 3

    private val confusableMap: Map<Char, Char> = mapOf(
        // Cherokee
        'Ꭺ' to 'a', 'Ᏼ' to 'b', 'Ꮯ' to 'c', 'Ꭰ' to 'd', 'Ꭼ' to 'e', 'Ꮐ' to 'g', 'Ꮋ' to 'h', 'Ꭵ' to 'i',
        'Ꮷ' to 'j', 'Ꮶ' to 'k', 'Ꮮ' to 'l', 'Ꮇ' to 'm', 'Ꮎ' to 'o', 'Ꮲ' to 'p', 'Ꭱ' to 'r', 'Ꮪ' to 's',
        'Ꭲ' to 't', 'Ꮩ' to 'v', 'Ꮃ' to 'w', 'Ꮍ' to 'y', 'Ꮓ' to 'z',
        // Greek
        'Α' to 'a', 'α' to 'a', 'Β' to 'b', 'Ε' to 'e', 'Ζ' to 'z', 'Η' to 'h', 'Ι' to 'i', 'Κ' to 'k',
        'Μ' to 'm', 'Ν' to 'n', 'Ο' to 'o', 'ο' to 'o', 'Ρ' to 'p', 'Τ' to 't', 'Υ' to 'y', 'Χ' to 'x',
        // Cyrillic
        'А' to 'a', 'а' to 'a', 'В' to 'b', 'Е' to 'e', 'е' to 'e', 'К' to 'k', 'к' to 'k', 'М' to 'm',
        'Н' to 'h', 'О' to 'o', 'о' to 'o', 'Р' to 'p', 'р' to 'p', 'С' to 'c', 'с' to 'c', 'Т' to 't',
        'У' to 'y', 'у' to 'y', 'Х' to 'x', 'х' to 'x', 'І' to 'i', 'і' to 'i', 'Ј' to 'j', 'ј' to 'j',
        'Ѕ' to 's', 'ѕ' to 's',
        // Armenian
        'Օ' to 'o', 'օ' to 'o'
    )

    private val jsonParser = Json { ignoreUnknownKeys = true }

    fun foldConfusables(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(confusableMap[ch] ?: ch)
        }
        return sb.toString()
    }

    fun hasMixedScriptHomoglyph(text: String): Boolean {
        val cleaned = urlRegex.replace(text, " ")
        for (tok in tokenSplitRegex.split(cleaned)) {
            if (tok.length < 2) continue
            var hasLatin = false
            var hasConfusable = false
            var i = 0
            while (i < tok.length) {
                val cp = tok.codePointAt(i)
                i += Character.charCount(cp)
                if ((cp in 'A'.code..'Z'.code) || (cp in 'a'.code..'z'.code)) {
                    hasLatin = true
                } else if (
                    cp in 0x0370..0x03FF || // Greek
                    cp in 0x0400..0x04FF || // Cyrillic
                    cp in 0x0530..0x058F || // Armenian
                    cp in 0x13A0..0x13FF || // Cherokee
                    cp in 0x1D400..0x1D7FF  // Mathematical Alphanumeric Symbols
                ) {
                    hasConfusable = true
                }
                if (hasLatin && hasConfusable) return true
            }
        }
        return false
    }

    private fun countFancyUnicode(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in 0x1D400..0x1D7FF) count++
        }
        return count
    }

    private fun isEmojiOrPictograph(cp: Int): Boolean =
        cp == 0x200D || // ZWJ
            cp == 0x20E3 || // Combining enclosing keycap
            cp == 0xFE0E || cp == 0xFE0F || // Text/emoji variation selectors
            cp in 0x2300..0x23FF || // Misc Technical (watch, hourglass, etc.)
            cp in 0x2600..0x27BF || // Misc Symbols & Dingbats (sparkles, snowflake, etc.)
            cp in 0x1F000..0x1FAFF // Mahjong, emoticons, pictographs, supplemental symbols

    private fun stripEmojis(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (isEmojiOrPictograph(cp)) {
                sb.append(' ')
            } else {
                sb.appendCodePoint(cp)
            }
        }
        return sb.toString()
    }

    fun normalizeForDuplicateCheck(content: String): String {
        val withoutUrls = urlRegex.replace(invisibleCharRegex.replace(content, ""), " ")
        return stripEmojis(withoutUrls)
            .replace(whitespaceRegex, " ")
            .trim()
            .lowercase()
    }

    fun evaluate(
        event: NostrEvent,
        myPubkey: String? = null,
        isFollowing: (String) -> Boolean = { false },
        seenContentAuthors: ConcurrentHashMap<String, MutableSet<String>>? = null
    ): Result {
        val pk = event.pubkey.lowercase()
        if (myPubkey != null && pk == myPubkey.lowercase()) {
            return Result(isSpam = false, score = 0, reasons = emptyList())
        }
        if (isFollowing(event.pubkey) || isFollowing(pk)) {
            return Result(isSpam = false, score = 0, reasons = emptyList())
        }

        var score = 0
        val reasons = mutableListOf<String>()
        val rawContent = event.content
        val content = if (rawContent.length > MAX_EVAL_CONTENT_CHARS) {
            rawContent.substring(0, MAX_EVAL_CONTENT_CHARS)
        } else {
            rawContent
        }

        // 1. Invisible / zero-width obfuscation
        val invisibleCount = invisibleCharRegex.findAll(content).count()
        if (invisibleCount >= 4) {
            score += 65
            reasons.add("invisible-char obfuscation")
        }

        // 2. Mention-tag flooding
        val pTagCount = event.tags.count { it.size >= 2 && it[0] == "p" && it[1].isNotBlank() }
        if (pTagCount >= 12) {
            score += 75
            reasons.add("excessive mentions")
        } else if (pTagCount >= 7) {
            score += 35
            reasons.add("many mentions")
        }

        // 3. Hashtag stuffing (aligned with Web: 6-9 hashtags = +35, 10+ = +70)
        val hashtags = event.tags.mapNotNull { tag ->
            if (tag.size >= 2 && tag[0] == "t" && tag[1].isNotBlank()) tag[1].trim() else null
        }
        if (hashtags.size >= 10) {
            score += 70
            reasons.add("hashtag stuffing")
        } else if (hashtags.size > 5) {
            score += 35
            reasons.add("many hashtags")
        }

        // 4. Mixed-script homoglyphs + scam phrases/hashtags
        if (hasMixedScriptHomoglyph(content)) {
            score += 80
            reasons.add("mixed-script homoglyph obfuscation")
        }
        val folded = foldConfusables(content)
        if (spamPhraseRegex.containsMatchIn(content) || spamPhraseRegex.containsMatchIn(folded)) {
            score += 75
            reasons.add("spam phrase/link")
        }
        if (hashtags.any { scamTagRegex.matches(it) }) {
            score += 70
            reasons.add("scam/giveaway hashtag")
        }

        // 5. Link flooding
        val urlCount = urlRegex.findAll(content).count()
        if (urlCount >= 5) {
            score += 45
            reasons.add("link flood")
        }

        // 6. Fancy Unicode spam fonts
        if (countFancyUnicode(content) >= 12) {
            score += 45
            reasons.add("obfuscated unicode font")
        }

        // 7. Empty kind-1 notes without imeta
        val stripped = invisibleCharRegex.replace(content, "").trim()
        if (event.kind == 1 && stripped.isEmpty() && event.tags.none { it.isNotEmpty() && it[0] == "imeta" }) {
            score += 65
            reasons.add("empty note")
        }

        // 8. Machine telemetry / protocol junk
        if (hashtags.any { machineTagRegex.matches(it) }) {
            score += 90
            reasons.add("machine/telemetry tag")
        }
        if (clockDividerRegex.matches(stripped)) {
            score += 80
            reasons.add("clock divider bot")
        }
        if (rawContent.length <= MAX_EVAL_CONTENT_CHARS &&
            ((stripped.startsWith("{") && stripped.endsWith("}")) ||
                (stripped.startsWith("[") && stripped.endsWith("]")))
        ) {
            val parsed = runCatching { jsonParser.parseToJsonElement(stripped) }.getOrNull()
            if (parsed is JsonObject || parsed is JsonArray) {
                score += 85
                reasons.add("raw JSON machine payload")
            }
        }

        val textWithoutUrls = nostrUriRegex.replace(urlRegex.replace(stripped, " "), " ").trim()
        if (textWithoutUrls.isNotEmpty()) {
            if (pureHexRegex.matches(textWithoutUrls) || base64BlobRegex.matches(textWithoutUrls)) {
                score += 90
                reasons.add("encoded machine blob")
            } else if (!textWithoutUrls.contains(' ') && longEncodedTokenRegex.containsMatchIn(textWithoutUrls)) {
                score += 80
                reasons.add("encoded machine token")
            }
        }

        // 9. Cross-account copy-paste flood (requires >= 40 chars and >= 3 distinct unfollowed authors
        // so two humans sharing a short common greeting or search phrase are never false-flagged).
        if (seenContentAuthors != null && stripped.length >= 40) {
            val key = normalizeForDuplicateCheck(stripped).take(160)
            if (key.length >= 32) {
                if (seenContentAuthors.size > 1500) {
                    seenContentAuthors.clear()
                }
                val authors = seenContentAuthors.computeIfAbsent(key) {
                    ConcurrentHashMap.newKeySet()
                }
                if (authors.size < MAX_DUPLICATE_AUTHORS_TRACKED) {
                    authors.add(pk)
                }
                if (authors.size >= MAX_DUPLICATE_AUTHORS_TRACKED) {
                    score += 75
                    reasons.add("duplicate copy-paste flood")
                }
            }
        }

        // 10. NIP-13 Proof-of-Work credit (aligned with Web: -25 at 12+ bits, -45 at 16+ bits)
        val powBits = com.wisp.app.nostr.Nip13.verifyDifficulty(event)
        if (powBits >= 16) {
            score = (score - 45).coerceAtLeast(0)
        } else if (powBits >= 12) {
            score = (score - 25).coerceAtLeast(0)
        }

        return Result(isSpam = score >= 60, score = score, reasons = reasons)
    }
}
