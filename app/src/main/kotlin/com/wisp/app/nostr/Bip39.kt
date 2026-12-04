package com.wisp.app.nostr

import java.security.MessageDigest
import java.util.Locale

/**
 * BIP-39 English wordlist normalization and fail-closed checksum validation.
 */
object Bip39 {
    private val BIP39_WORDS: List<String> by lazy {
        try {
            val stream = Bip39::class.java.getResourceAsStream("/bip39-english.txt")
            stream?.bufferedReader()?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private val BIP39_WORD_INDEX: Map<String, Int> by lazy {
        BIP39_WORDS.withIndex().associate { (i, w) -> w to i }
    }

    private val WHITESPACE_RUN_REGEX = Regex("\\s+")

    /**
     * Canonicalize a user-entered BIP-39 mnemonic: convert Unicode spaces
     * (NBSP U+00A0, figure U+2007, narrow NBSP U+202F) inserted by PDF/notes
     * apps to ASCII space, trim, collapse whitespace runs to single ASCII
     * spaces, and lowercase with [Locale.US] (immune to Turkish-locale 'I').
     */
    fun normalizeMnemonic(mnemonic: String): String =
        mnemonic
            .replace('\u00A0', ' ')
            .replace('\u2007', ' ')
            .replace('\u202F', ' ')
            .trim()
            .lowercase(Locale.US)
            .replace(WHITESPACE_RUN_REGEX, " ")

    /**
     * Validate a mnemonic: correct word count, all words in BIP-39 wordlist,
     * and valid SHA-256 checksum. Fails closed if the wordlist is missing.
     */
    fun validateMnemonic(mnemonic: String): String? =
        validateMnemonic(mnemonic, BIP39_WORD_INDEX)

    internal fun validateMnemonic(mnemonic: String, wordIndex: Map<String, Int>): String? {
        val normalized = normalizeMnemonic(mnemonic)
        if (normalized.isEmpty()) {
            return "Recovery phrase must be 12, 15, 18, 21, or 24 words"
        }
        val words = normalized.split(' ')
        if (words.size !in listOf(12, 15, 18, 21, 24)) {
            return "Recovery phrase must be 12, 15, 18, 21, or 24 words"
        }
        if (wordIndex.size < 2048) {
            return "Recovery phrase validation is unavailable (wordlist missing)"
        }
        val invalid = words.filter { it !in wordIndex }
        if (invalid.isNotEmpty()) {
            return "Invalid word${if (invalid.size > 1) "s" else ""}: ${invalid.take(3).joinToString(", ")}"
        }
        val indices = words.map { wordIndex.getValue(it) }
        val bits = StringBuilder(words.size * 11)
        for (idx in indices) {
            bits.append(idx.toString(2).padStart(11, '0'))
        }
        val totalBits = words.size * 11
        val checksumBits = totalBits / 33
        val entropyBits = totalBits - checksumBits
        val entropyBytes = ByteArray(entropyBits / 8)
        for (i in entropyBytes.indices) {
            entropyBytes[i] = Integer.parseInt(bits.substring(i * 8, i * 8 + 8), 2).toByte()
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(entropyBytes)
        val hashBits = (hash[0].toInt() and 0xFF).toString(2).padStart(8, '0')
        val expectedChecksum = hashBits.substring(0, checksumBits)
        val actualChecksum = bits.substring(entropyBits, entropyBits + checksumBits)
        if (expectedChecksum != actualChecksum) {
            return "Invalid recovery phrase (checksum mismatch)"
        }
        return null
    }
}
