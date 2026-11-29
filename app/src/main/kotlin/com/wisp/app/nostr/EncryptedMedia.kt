package com.wisp.app.nostr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM file encryption for NIP-17 Kind 15 encrypted file messages
 * and Kind 14 encrypted `imeta` payloads.
 */
object EncryptedMedia {
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val KEY_SIZE = 32       // 256-bit key
    private const val NONCE_SIZE = 12     // 96-bit nonce (standard GCM)
    private const val TAG_BITS = 128      // 128-bit auth tag
    const val ALGORITHM = "aes-gcm"

    private val random = SecureRandom()
    private val rumorJsonParser = Json { ignoreUnknownKeys = true }

    data class EncryptedFileResult(
        val encryptedBytes: ByteArray,
        val keyHex: String,
        val nonceHex: String,
        val originalSha256Hex: String,
        val encryptedSha256Hex: String
    )

    data class EncryptedFileMetadata(
        val fileUrl: String,
        val mimeType: String,
        val algorithm: String,
        val keyHex: String,
        val nonceHex: String,
        val encryptedHash: String,
        val originalHash: String,
        val size: Long?,
        val dimensions: String?,
        val thumbhash: String?,
        val blurhash: String?
    )

    fun encryptFile(plainBytes: ByteArray): EncryptedFileResult {
        val key = ByteArray(KEY_SIZE).also { random.nextBytes(it) }
        val nonce = ByteArray(NONCE_SIZE).also { random.nextBytes(it) }

        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val encryptedBytes = cipher.doFinal(plainBytes)

        val sha256 = MessageDigest.getInstance("SHA-256")
        val originalHash = sha256.digest(plainBytes).toHex()
        sha256.reset()
        val encryptedHash = sha256.digest(encryptedBytes).toHex()

        val result = EncryptedFileResult(
            encryptedBytes = encryptedBytes,
            keyHex = key.toHex(),
            nonceHex = nonce.toHex(),
            originalSha256Hex = originalHash,
            encryptedSha256Hex = encryptedHash
        )

        // Wipe the raw key from memory
        key.fill(0)

        return result
    }

    internal fun decodeKeyOrNonce(raw: String, allowedByteLengths: IntArray): ByteArray {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Invalid key/nonce encoding or length")
        }
        if (trimmed.length % 2 == 0 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            val bytes = trimmed.hexToByteArray()
            if (bytes.size in allowedByteLengths) return bytes
            bytes.fill(0)
        }
        val stdDecoded = runCatching { Base64.getDecoder().decode(trimmed) }.getOrNull()
        if (stdDecoded != null) {
            if (stdDecoded.size in allowedByteLengths) return stdDecoded
            stdDecoded.fill(0)
        }
        val urlDecoded = runCatching { Base64.getUrlDecoder().decode(trimmed) }.getOrNull()
        if (urlDecoded != null) {
            if (urlDecoded.size in allowedByteLengths) return urlDecoded
            urlDecoded.fill(0)
        }
        throw IllegalArgumentException("Invalid key/nonce encoding or length")
    }

    internal fun computeImageSampleSize(
        width: Int,
        height: Int,
        maxDim: Int = 16_384,
        maxPixels: Long = 16L * 1024 * 1024
    ): Int {
        if (width <= 0 || height <= 0 || width > maxDim || height > maxDim) return -1
        var sample = 1
        while ((width.toLong() / sample) * (height.toLong() / sample) > maxPixels) {
            sample *= 2
        }
        return sample
    }

    fun decryptFile(encryptedBytes: ByteArray, keyHex: String, nonceHex: String): ByteArray {
        val key = decodeKeyOrNonce(keyHex, intArrayOf(16, 24, 32))
        val nonce = decodeKeyOrNonce(nonceHex, intArrayOf(12, 16))

        try {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            return cipher.doFinal(encryptedBytes)
        } finally {
            key.fill(0)
            nonce.fill(0)
        }
    }

    fun buildKind15Tags(
        mimeType: String,
        keyHex: String,
        nonceHex: String,
        encryptedHash: String,
        originalHash: String,
        size: Long,
        dimensions: String? = null
    ): List<List<String>> {
        val tags = mutableListOf(
            listOf("file-type", mimeType),
            listOf("encryption-algorithm", ALGORITHM),
            listOf("decryption-key", keyHex),
            listOf("decryption-nonce", nonceHex),
            listOf("x", encryptedHash),
            listOf("ox", originalHash),
            listOf("size", size.toString())
        )
        if (dimensions != null) tags.add(listOf("dim", dimensions))
        return tags
    }

    fun parseKind15Tags(tags: List<List<String>>, fileUrl: String): EncryptedFileMetadata? {
        val trimmedUrl = fileUrl.trim()
        if (trimmedUrl.isEmpty()) return null

        val tagMap = mutableMapOf<String, String>()
        for (tag in tags) {
            if (tag.size >= 2) tagMap[tag[0].trim()] = tag[1].trim()
        }

        val mimeType = tagMap["file-type"]?.ifBlank { null }
            ?: tagMap["m"]?.ifBlank { null }
            ?: return null
        val algorithm = tagMap["encryption-algorithm"]?.ifBlank { null } ?: return null
        val keyHex = tagMap["decryption-key"]?.ifBlank { null } ?: return null
        val nonceHex = tagMap["decryption-nonce"]?.ifBlank { null } ?: return null

        return EncryptedFileMetadata(
            fileUrl = trimmedUrl,
            mimeType = mimeType,
            algorithm = algorithm,
            keyHex = keyHex,
            nonceHex = nonceHex,
            encryptedHash = tagMap["x"] ?: "",
            originalHash = tagMap["ox"] ?: "",
            size = tagMap["size"]?.toLongOrNull(),
            dimensions = tagMap["dim"],
            thumbhash = tagMap["thumbhash"],
            blurhash = tagMap["blurhash"]
        )
    }

    private fun inferMimeFromUrl(url: String): String? {
        val clean = url.substringBefore('?').substringBefore('#')
        val ext = clean.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic", "heif" -> "image/heic"
            "mp4" -> "video/mp4"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            else -> null
        }
    }

    fun parseEncryptedImetaTags(
        tags: List<List<String>>,
        fallbackUrl: String = ""
    ): EncryptedFileMetadata? {
        for (tag in tags) {
            if (tag.size < 2 || tag[0].trim() != "imeta") continue
            val fields = mutableMapOf<String, String>()
            for (entry in tag.drop(1)) {
                val idx = entry.indexOf(' ')
                if (idx > 0) {
                    fields[entry.substring(0, idx).trim()] = entry.substring(idx + 1).trim()
                }
            }
            val algorithm = fields["encryption-algorithm"]?.ifBlank { null } ?: continue
            val keyHex = fields["decryption-key"]?.ifBlank { null } ?: continue
            val nonceHex = fields["decryption-nonce"]?.ifBlank { null } ?: continue
            val fileUrl = fields["url"]?.ifBlank { null }
                ?: fallbackUrl.trim().ifBlank { null }
                ?: continue
            val mimeType = fields["m"]?.ifBlank { null }
                ?: fields["file-type"]?.ifBlank { null }
                ?: inferMimeFromUrl(fileUrl)
                ?: continue

            return EncryptedFileMetadata(
                fileUrl = fileUrl,
                mimeType = mimeType,
                algorithm = algorithm,
                keyHex = keyHex,
                nonceHex = nonceHex,
                encryptedHash = fields["x"] ?: "",
                originalHash = fields["ox"] ?: "",
                size = fields["size"]?.toLongOrNull(),
                dimensions = fields["dim"],
                thumbhash = fields["thumbhash"],
                blurhash = fields["blurhash"]
            )
        }
        return null
    }

    fun parseEncryptedMediaFromRumor(
        kind: Int,
        tags: List<List<String>>,
        content: String
    ): EncryptedFileMetadata? = if (kind == 15) {
        parseKind15Tags(tags, content) ?: parseEncryptedImetaTags(tags, content)
    } else {
        parseEncryptedImetaTags(tags, content)
    }

    fun parseEncryptedMediaFromRumorJson(rumorJson: String?): EncryptedFileMetadata? {
        if (rumorJson.isNullOrBlank()) return null
        return runCatching {
            val obj = rumorJsonParser.parseToJsonElement(rumorJson).jsonObject
            val kind = obj["kind"]?.jsonPrimitive?.intOrNull ?: return null
            val content = obj["content"]?.jsonPrimitive?.content ?: ""
            val tags = obj["tags"]?.jsonArray?.map { arr ->
                arr.jsonArray.map { it.jsonPrimitive.content }
            } ?: emptyList()
            parseEncryptedMediaFromRumor(kind, tags, content)
        }.getOrNull()
    }
}
