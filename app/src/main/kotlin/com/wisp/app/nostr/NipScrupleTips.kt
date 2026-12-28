package com.wisp.app.nostr

import kotlinx.serialization.Serializable
import money.scruple.ecash.ScrupleToken
import money.scruple.ecash.TokenInfo
import money.scruple.ecash.TokenLockInfo
import money.scruple.ecash.TokenNoteInfo
import java.io.ByteArrayOutputStream

/**
 * SIP-0002 Scruple Tips (`kind:10022` configuration + `kind:9322` tip events) — server-less,
 * asynchronous eCash tips embedding a P2PK-locked `scashA...` token in a Nostr event.
 */
object NipScrupleTips {
    const val KIND_CONFIG = 10022
    const val KIND = 9322
    const val BACKUP_D_TAG = "scruple-ecash-backup"

    private val CONTEXT_DOMAIN = "scruple-nostr-tip-v1".toByteArray(Charsets.UTF_8)

    @Serializable
    data class ScrupleTipConfig(
        val pubkey: String,
        val prevPubkeys: List<String> = emptyList(),
        val mints: List<ScrupleMintEntry> = emptyList(),
        val relays: List<String> = emptyList(),
        val updatedAt: Long = 0L
    ) {
        val allPubkeys: Set<String>
            get() = buildSet {
                add(pubkey.lowercase())
                prevPubkeys.forEach { add(it.lowercase()) }
            }

        val isValid: Boolean
            get() = pubkey.length == 166 && mints.isNotEmpty()
    }

    data class ScrupleTip(
        val eventId: String,
        val senderPubkey: String,
        val createdAt: Long,
        val token: String,
        val recipientPubkey: String,
        val fedId: String,
        val fedUrl: String?,
        val amountGrains: Long?,
        val targetEventId: String?,
        val targetATag: String?,
        val targetKind: Int?,
        val message: String,
        val salt: String? = null
    )

    fun parseConfig(event: NostrEvent): ScrupleTipConfig? {
        if (event.kind != KIND_CONFIG) return null
        val activePk = event.tags
            .firstOrNull { it.size >= 2 && it[0] == "pubkey" }
            ?.get(1)?.trim()?.lowercase()
            ?.let(::parseScruplePk)
            ?: return null

        val prevPks = event.tags
            .filter { it.size >= 2 && it[0] == "pubkey_prev" }
            .mapNotNull { parseScruplePk(it[1].trim().lowercase()) }
            .filter { it != activePk }
            .distinct()

        val mints = event.tags
            .filter { it.size >= 3 && it[0] == "mint" }
            .mapNotNull { tag ->
                val fedId = tag[1].trim().lowercase()
                if (fedId.length != 64 || !fedId.isHex()) return@mapNotNull null
                val url = tag[2].trim().trimEnd('/')
                if (!isValidMintUrl(url)) return@mapNotNull null
                ScrupleMintEntry(fedId, url)
            }
            .distinctBy { it.fedId }
            .take(10)

        if (mints.isEmpty()) return null

        val relays = event.tags
            .filter { it.size >= 2 && it[0] == "relay" }
            .mapNotNull { tag ->
                val url = tag[1].trim().trimEnd('/')
                if (com.wisp.app.relay.RelayConfig.isValidUrl(url)) {
                    com.wisp.app.relay.RelayConfig.publicationUrl(url) ?: url
                } else null
            }
            .distinct()
            .take(6)

        return ScrupleTipConfig(
            pubkey = activePk,
            prevPubkeys = prevPks,
            mints = mints,
            relays = relays,
            updatedAt = event.created_at
        )
    }

    fun buildConfigTags(
        pubkey: String,
        mints: List<ScrupleMintEntry>,
        prevPubkeys: List<String> = emptyList(),
        relays: List<String> = emptyList()
    ): List<List<String>> {
        val active = pubkey.trim().lowercase()
        val tags = mutableListOf<List<String>>()
        tags.add(listOf("pubkey", active))
        prevPubkeys
            .map { it.trim().lowercase() }
            .filter { it.length == 166 && it.isHex() && it != active }
            .distinct()
            .forEach { tags.add(listOf("pubkey_prev", it)) }
        mints
            .map { ScrupleMintEntry(it.fedId.trim().lowercase(), it.url.trim().trimEnd('/')) }
            .filter { it.fedId.length == 64 && it.fedId.isHex() && isValidMintUrl(it.url) }
            .distinctBy { it.fedId }
            .forEach { tags.add(listOf("mint", it.fedId, it.url)) }
        relays
            .map { it.trim().trimEnd('/') }
            .filter { com.wisp.app.relay.RelayConfig.isValidUrl(it) }
            .distinct()
            .take(6)
            .forEach { tags.add(listOf("relay", it)) }
        return tags
    }

    fun configSignature(
        pubkey: String,
        mints: List<ScrupleMintEntry>,
        prevPubkeys: List<String> = emptyList(),
        relays: List<String> = emptyList()
    ): String {
        val active = pubkey.trim().lowercase()
        val normPrev = prevPubkeys
            .map { it.trim().lowercase() }
            .filter { it.length == 166 && it.isHex() && it != active }
            .distinct()
            .sorted()
            .joinToString(",")
        val normMints = mints
            .map { "${it.fedId.trim().lowercase()}=${it.url.trim().trimEnd('/')}" }
            .distinct()
            .sorted()
            .joinToString(",")
        val normRelays = relays
            .map { it.trim().trimEnd('/') }
            .filter { it.startsWith("wss://") }
            .distinct()
            .sorted()
            .joinToString(",")
        return "v2|$active|$normPrev|$normMints|$normRelays"
    }

    fun buildTags(
        token: String,
        recipientPubkey: String,
        fedId: String,
        fedUrl: String?,
        amountGrains: Long,
        targetEventId: String? = null,
        targetRelayHint: String? = null,
        targetATag: String? = null,
        targetKind: Int? = null,
        salt: String? = null
    ): List<List<String>> {
        val tags = mutableListOf<List<String>>()
        tags.add(listOf("scash", token.trim()))
        if (!salt.isNullOrBlank()) {
            val normalizedSalt = salt.trim().lowercase()
            if (normalizedSalt.length == 64 && normalizedSalt.isHex()) {
                tags.add(listOf("salt", normalizedSalt))
            }
        }
        tags.add(listOf("p", recipientPubkey.lowercase()))
        tags.add(
            if (!fedUrl.isNullOrBlank()) listOf("u", fedId.lowercase(), fedUrl.trim().trimEnd('/'))
            else listOf("u", fedId.lowercase())
        )
        tags.add(listOf("amount", amountGrains.toString()))
        if (!targetEventId.isNullOrBlank()) {
            tags.add(
                if (!targetRelayHint.isNullOrBlank()) listOf("e", targetEventId.lowercase(), targetRelayHint)
                else listOf("e", targetEventId.lowercase())
            )
        }
        if (!targetATag.isNullOrBlank()) tags.add(listOf("a", targetATag))
        if (targetKind != null) tags.add(listOf("k", targetKind.toString()))
        return tags
    }

    fun parse(event: NostrEvent): ScrupleTip? {
        if (event.kind != KIND) return null
        val scash = event.tags.firstOrNull { it.size >= 2 && it[0] == "scash" && it[1].startsWith("scashA") }
            ?.get(1) ?: return null
        val recipient = event.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)?.lowercase()
            ?.takeIf { it.length == 64 && it.isHex() } ?: return null
        val uTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "u" }
        val fedId = uTag?.get(1)?.lowercase()?.takeIf { it.length == 64 && it.isHex() } ?: return null
        val fedUrl = uTag.getOrNull(2)?.trim()?.trimEnd('/')?.takeIf { isValidPublicMintUrl(it) }
        val amount = event.tags.firstOrNull { it.size >= 2 && it[0] == "amount" }
            ?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
        val eTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "e" }
        val aTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "a" }?.get(1)
        val kTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "k" }?.get(1)?.toIntOrNull()
        val saltTag = event.tags.firstOrNull { it.size >= 2 && it[0] == "salt" }
        val salt = saltTag?.get(1)?.trim()?.lowercase()
        if (saltTag != null && (salt == null || salt.length != 64 || !salt.isHex())) return null
        return ScrupleTip(
            eventId = event.id,
            senderPubkey = event.pubkey.lowercase(),
            createdAt = event.created_at,
            token = scash,
            recipientPubkey = recipient,
            fedId = fedId,
            fedUrl = fedUrl,
            amountGrains = amount,
            targetEventId = eTag?.get(1)?.lowercase()?.takeIf { it.length == 64 && it.isHex() },
            targetATag = aTag,
            targetKind = kTag,
            message = event.content,
            salt = salt
        )
    }

    fun buildContextHashPayload(
        senderPubkey: String,
        recipientPubkey: String,
        targetEventId: String? = null,
        targetATag: String? = null
    ): ByteArray {
        val senderBytes = hexToBytes32(senderPubkey)
        val recipientBytes = hexToBytes32(recipientPubkey)
        val eBytes = (targetEventId?.trim()?.lowercase() ?: "").toByteArray(Charsets.UTF_8)
        val aBytes = (targetATag ?: "").toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(
            CONTEXT_DOMAIN.size + 32 + 32 + 4 + eBytes.size + 4 + aBytes.size
        )
        out.write(CONTEXT_DOMAIN)
        out.write(senderBytes)
        out.write(recipientBytes)
        writeU32Le(out, eBytes.size)
        out.write(eBytes)
        writeU32Le(out, aBytes.size)
        out.write(aBytes)
        return out.toByteArray()
    }

    fun computeContextHash(
        senderPubkey: String,
        recipientPubkey: String,
        targetEventId: String? = null,
        targetATag: String? = null,
        blake3Fn: (ByteArray) -> String = ScrupleToken::blake3Hex
    ): String {
        val payload = buildContextHashPayload(senderPubkey, recipientPubkey, targetEventId, targetATag)
        return blake3Fn(payload).lowercase()
    }

    fun verifyTipAttribution(
        tip: ScrupleTip,
        contextVerifier: ((token: String, contextHashHex: String, saltHex: String) -> Boolean)? = ScrupleToken::verifyContext,
        blake3Fn: (ByteArray) -> String = ScrupleToken::blake3Hex
    ): Boolean {
        val salt = tip.salt ?: return true
        val verifier = contextVerifier ?: return false
        return try {
            val ctxHash = computeContextHash(
                senderPubkey = tip.senderPubkey,
                recipientPubkey = tip.recipientPubkey,
                targetEventId = tip.targetEventId,
                targetATag = tip.targetATag,
                blake3Fn = blake3Fn
            )
            verifier(tip.token, ctxHash, salt)
        } catch (_: Exception) {
            false
        }
    }

    fun validateForRecipient(
        tip: ScrupleTip,
        info: TokenInfo,
        recipientScruplePk: String,
        acceptedFedIds: Set<String>,
        contextVerifier: ((token: String, contextHashHex: String, saltHex: String) -> Boolean) = ScrupleToken::verifyContext,
        blake3Fn: (ByteArray) -> String = ScrupleToken::blake3Hex
    ): TokenInfo? = validateForRecipient(
        tip = tip,
        info = info,
        recipientValidPks = setOf(recipientScruplePk),
        acceptedFedIds = acceptedFedIds,
        contextVerifier = contextVerifier,
        blake3Fn = blake3Fn
    )

    fun validateForRecipient(
        tip: ScrupleTip,
        info: TokenInfo,
        recipientValidPks: Set<String>,
        acceptedFedIds: Set<String>,
        contextVerifier: ((token: String, contextHashHex: String, saltHex: String) -> Boolean) = ScrupleToken::verifyContext,
        blake3Fn: (ByteArray) -> String = ScrupleToken::blake3Hex
    ): TokenInfo? {
        val fedId = tip.fedId
        if (fedId.length != 64 || !fedId.isHex()) return null
        if (info.federationId.lowercase() != fedId) return null
        if (fedId !in acceptedFedIds) return null
        if (info.notes.isEmpty()) return null
        val validPks = recipientValidPks.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (validPks.isEmpty()) return null
        for (note in info.notes) {
            val lock = note.lock as? TokenLockInfo.P2pk ?: return null
            if (lock.receiverPubkeyHex.lowercase() !in validPks) return null
        }
        if (tip.salt != null && !verifyTipAttribution(tip, contextVerifier, blake3Fn)) {
            return null
        }
        return info
    }

    fun claimableGrains(info: TokenInfo): Long =
        info.notes
            .filter { (it.lock as? TokenLockInfo.P2pk)?.locktime == 0L }
            .sumOf { it.amount.value }

    fun noteKey(fedId: String, note: TokenNoteInfo): String {
        val cm = note.commitmentHex.trim().lowercase()
        if (cm.length == 64 && cm.isHex()) return "cm:$cm"
        return "$fedId:${note.treeId}:${note.leafIndex}"
    }

    fun claimKey(fedId: String, note: TokenNoteInfo): String {
        val nf = note.nullifierHex.trim().lowercase()
        if (nf.length == 64 && nf.isHex()) return "nf:$nf"
        return noteKey(fedId, note)
    }

    fun claimKeys(fedId: String, info: TokenInfo): List<String> =
        info.notes.map { claimKey(fedId, it) }

    private fun hexToBytes32(hex: String): ByteArray {
        val clean = hex.trim().lowercase()
        require(clean.length == 64 && clean.isHex()) { "Expected 64-char hex pubkey" }
        val out = ByteArray(32)
        for (i in 0 until 32) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun writeU32Le(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    /**
     * DNS-free structural public-HTTPS check for untrusted Nostr metadata (`kind:10022`/`kind:0`/`kind:9322`).
     * Avoids passive DNS tracking or ingestion stalls while rejecting cleartext HTTP, userinfo,
     * raw IPs, loopback, and local/internal suffixes. Full DNS SSRF validation runs when the user
     * explicitly joins a federation via `normalizeFederationUrl`.
     */
    fun isValidPublicMintUrl(url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        val host = uri.host?.trim()?.lowercase()?.trimEnd('.') ?: return false
        if (host.isEmpty() || '.' !in host) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
            host.endsWith(".internal") || host.endsWith(".arpa")
        ) return false
        if (host.startsWith("[") || host.contains(':')) return false
        val labels = host.split('.')
        if (labels.any { it.isEmpty() }) return false
        val tld = labels.last()
        if (tld.all { it.isDigit() } || tld.startsWith("0x")) return false
        return true
    }

    internal fun isValidMintUrl(url: String): Boolean = isValidPublicMintUrl(url)

    private fun String.isHex(): Boolean = all { it in '0'..'9' || it in 'a'..'f' }
}
