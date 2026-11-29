package com.wisp.app.nostr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class EncryptedMediaTest {

    @Test
    fun `encryptFile and decryptFile round-trip verifies sha256 hashes`() {
        val plaintext = "Hello NIP-17 encrypted image bytes".encodeToByteArray()
        val result = EncryptedMedia.encryptFile(plaintext)

        val sha = MessageDigest.getInstance("SHA-256")
        assertEquals(sha.digest(plaintext).toHex(), result.originalSha256Hex)
        sha.reset()
        assertEquals(sha.digest(result.encryptedBytes).toHex(), result.encryptedSha256Hex)

        val decrypted = EncryptedMedia.decryptFile(result.encryptedBytes, result.keyHex, result.nonceHex)
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun `decryptFile supports uppercase and whitespace-padded hex keys and nonces`() {
        val plaintext = ByteArray(128) { it.toByte() }
        val result = EncryptedMedia.encryptFile(plaintext)

        val decrypted = EncryptedMedia.decryptFile(
            result.encryptedBytes,
            "  ${result.keyHex.uppercase()} \n",
            " ${result.nonceHex.uppercase()}  "
        )
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun `decryptFile supports standard and url-safe base64 keys with 12-byte and 16-byte nonces`() {
        val keyBytes = ByteArray(32) { (it + 1).toByte() }
        val plaintext = "Base64 interop payload".encodeToByteArray()

        for (nonceLen in intArrayOf(12, 16)) {
            val nonceBytes = ByteArray(nonceLen) { (0xA0 + it).toByte() }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonceBytes))
            val encrypted = cipher.doFinal(plaintext)

            val stdKey = Base64.getEncoder().encodeToString(keyBytes)
            val stdNonce = Base64.getEncoder().encodeToString(nonceBytes)
            assertArrayEquals(plaintext, EncryptedMedia.decryptFile(encrypted, stdKey, stdNonce))

            val urlKey = Base64.getUrlEncoder().withoutPadding().encodeToString(keyBytes)
            val urlNonce = Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes)
            assertArrayEquals(plaintext, EncryptedMedia.decryptFile(encrypted, urlKey, urlNonce))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `decryptFile rejects invalid key length`() {
        val shortKeyHex = ByteArray(10).toHex()
        val nonceHex = ByteArray(12).toHex()
        EncryptedMedia.decryptFile(ByteArray(32), shortKeyHex, nonceHex)
    }

    @Test
    fun `parseKind15Tags trims fields, falls back to m tag, and rejects missing required tags`() {
        val tags = listOf(
            listOf(" file-type ", " image/png "),
            listOf("encryption-algorithm", " aes-gcm "),
            listOf("decryption-key", " ${"aa".repeat(32)} "),
            listOf("decryption-nonce", " ${"bb".repeat(12)} "),
            listOf("x", " ${"cc".repeat(32)} "),
            listOf("ox", " ${"dd".repeat(32)} "),
            listOf("size", " 1024 "),
            listOf("dim", " 800x600 ")
        )
        val parsed = EncryptedMedia.parseKind15Tags(tags, "  https://blossom.example/blob  ")
        assertNotNull(parsed)
        assertEquals("https://blossom.example/blob", parsed!!.fileUrl)
        assertEquals("image/png", parsed.mimeType)
        assertEquals("aes-gcm", parsed.algorithm)
        assertEquals("aa".repeat(32), parsed.keyHex)
        assertEquals("bb".repeat(12), parsed.nonceHex)
        assertEquals("cc".repeat(32), parsed.encryptedHash)
        assertEquals("dd".repeat(32), parsed.originalHash)
        assertEquals(1024L, parsed.size)
        assertEquals("800x600", parsed.dimensions)

        val mTagFallback = listOf(
            listOf("m", "image/jpeg"),
            listOf("encryption-algorithm", "aes-gcm"),
            listOf("decryption-key", "aa".repeat(32)),
            listOf("decryption-nonce", "bb".repeat(12))
        )
        val parsedFallback = EncryptedMedia.parseKind15Tags(mTagFallback, "https://blossom.example/m")
        assertNotNull(parsedFallback)
        assertEquals("image/jpeg", parsedFallback!!.mimeType)

        assertNull(EncryptedMedia.parseKind15Tags(tags, "   "))
        assertNull(EncryptedMedia.parseKind15Tags(tags.drop(1), "https://blossom.example/blob"))
        assertNull(EncryptedMedia.parseKind15Tags(listOf(listOf("file-type", "image/png")), "https://blossom.example/blob"))
    }

    @Test
    fun `computeImageSampleSize handles normal, high-res camera, and invalid dimensions`() {
        assertEquals(1, EncryptedMedia.computeImageSampleSize(4000, 3000)) // 12 MP <= 16 MP

        val sample20Mp = EncryptedMedia.computeImageSampleSize(5472, 3648) // ~20 MP
        assertTrue(sample20Mp >= 2 && (sample20Mp and (sample20Mp - 1)) == 0)
        assertTrue((5472L / sample20Mp) * (3648L / sample20Mp) <= 16L * 1024 * 1024)

        val sample50Mp = EncryptedMedia.computeImageSampleSize(8192, 6144) // 50 MP
        assertTrue(sample50Mp >= 2 && (sample50Mp and (sample50Mp - 1)) == 0)
        assertTrue((8192L / sample50Mp) * (6144L / sample50Mp) <= 16L * 1024 * 1024)

        assertEquals(-1, EncryptedMedia.computeImageSampleSize(0, 1000))
        assertEquals(-1, EncryptedMedia.computeImageSampleSize(1000, -1))
        assertEquals(-1, EncryptedMedia.computeImageSampleSize(16_385, 1000))
        assertEquals(-1, EncryptedMedia.computeImageSampleSize(1000, 16_385))
    }

    @Test
    fun `parseEncryptedMediaFromRumor supports kind 14 imeta encryption tags and ignores unencrypted imeta`() {
        val url = "https://piblossom.example//0fded9f41e566dc3622a1fb1527763794729a0b8ee65277b4740991b5d3d6791.jpg"
        val keyHex = "11".repeat(32)
        val nonceHex16 = "22".repeat(16)
        val encHash = "33".repeat(32)
        val origHash = "44".repeat(32)

        val armadaTags = listOf(
            listOf("p", "55".repeat(32)),
            listOf(
                "imeta",
                "url $url",
                "x $encHash",
                "m image/jpeg",
                "size 105508",
                "thumb https://piblossom.example//thumb/0fded9f4.webp",
                "dim 1021x645",
                "blurhash L155Rm_4D%%ND%xu%Mt7%2j?t8og",
                "encryption-algorithm aes-gcm",
                "decryption-key $keyHex",
                "decryption-nonce $nonceHex16",
                "ox $origHash"
            ),
            listOf("client", "Armada")
        )

        val parsed = EncryptedMedia.parseEncryptedMediaFromRumor(14, armadaTags, url)
        assertNotNull(parsed)
        assertEquals(url, parsed!!.fileUrl)
        assertEquals("image/jpeg", parsed.mimeType)
        assertEquals("aes-gcm", parsed.algorithm)
        assertEquals(keyHex, parsed.keyHex)
        assertEquals(nonceHex16, parsed.nonceHex)
        assertEquals(encHash, parsed.encryptedHash)
        assertEquals(origHash, parsed.originalHash)
        assertEquals(105508L, parsed.size)
        assertEquals("1021x645", parsed.dimensions)
        assertEquals("L155Rm_4D%%ND%xu%Mt7%2j?t8og", parsed.blurhash)

        // Plain non-encrypted imeta must return null
        val plainTags = listOf(
            listOf("imeta", "url https://blossom.example/pic.jpg", "m image/jpeg", "dim 100x100")
        )
        assertNull(EncryptedMedia.parseEncryptedMediaFromRumor(14, plainTags, "https://blossom.example/pic.jpg"))
    }

    @Test
    fun `parseEncryptedMediaFromRumorJson recovers kind 14 imeta and decrypts 16-byte nonce ciphertext`() {
        val plaintext = "Armada-compatible 16-byte nonce payload".encodeToByteArray()
        val keyBytes = ByteArray(32) { (0x10 + it).toByte() }
        val nonceBytes = ByteArray(16) { (0x40 + it).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonceBytes))
        val encryptedBytes = cipher.doFinal(plaintext)

        val sha = MessageDigest.getInstance("SHA-256")
        val origHash = sha.digest(plaintext).toHex()
        sha.reset()
        val encHash = sha.digest(encryptedBytes).toHex()

        val keyHex = keyBytes.toHex()
        val nonceHex = nonceBytes.toHex()
        val url = "https://piblossom.example//blob.jpg"
        val rumorJson = """
            {
              "id": "${"aa".repeat(32)}",
              "pubkey": "${"bb".repeat(32)}",
              "created_at": 1795966752,
              "kind": 14,
              "content": "$url",
              "tags": [
                ["p", "${"cc".repeat(32)}"],
                [
                  "imeta",
                  "url $url",
                  "x $encHash",
                  "m image/jpeg",
                  "size ${plaintext.size}",
                  "dim 1021x645",
                  "blurhash L155Rm_4D%%ND%xu%Mt7%2j?t8og",
                  "encryption-algorithm aes-gcm",
                  "decryption-key $keyHex",
                  "decryption-nonce $nonceHex",
                  "ox $origHash"
                ],
                ["client", "Armada"]
              ]
            }
        """.trimIndent()

        val recovered = EncryptedMedia.parseEncryptedMediaFromRumorJson(rumorJson)
        assertNotNull(recovered)
        assertEquals(url, recovered!!.fileUrl)
        assertEquals(keyHex, recovered.keyHex)
        assertEquals(nonceHex, recovered.nonceHex)

        val decrypted = EncryptedMedia.decryptFile(encryptedBytes, recovered.keyHex, recovered.nonceHex)
        assertArrayEquals(plaintext, decrypted)
    }
}
