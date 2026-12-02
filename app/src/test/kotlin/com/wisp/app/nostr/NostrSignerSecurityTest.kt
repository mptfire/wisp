package com.wisp.app.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.SecureRandom

class NostrSignerSecurityTest {

    private fun testKeypair(): Pair<ByteArray, ByteArray> {
        val priv = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val pub = Keys.pubkeyFromPrivkey(priv)
        return priv to pub
    }

    @Test
    fun verifySignedResult_acceptsValidSignedEvent() {
        val (priv, pub) = testKeypair()
        val tags = listOf(listOf("client", "Fire Wisp"))
        val signed = NostrEvent.create(
            privkey = priv,
            pubkey = pub,
            kind = 1,
            content = "hello nostr",
            tags = tags
        )

        val verified = verifySignedResult(
            signed = signed,
            expectedPubkeyHex = pub.toHex(),
            expectedKind = 1,
            expectedContent = "hello nostr",
            expectedTags = tags
        )
        assertEquals(signed.id, verified.id)
    }

    @Test
    fun verifySignedResult_rejectsTamperedSignature() {
        val (priv, pub) = testKeypair()
        val signed = NostrEvent.create(priv, pub, kind = 1, content = "hello", tags = emptyList())
        val badSig = signed.sig.reversed()

        assertThrows(SignerRejectedException::class.java) {
            verifySignedResult(signed.copy(sig = badSig), pub.toHex(), 1, "hello", emptyList())
        }
    }

    @Test
    fun verifySignedResult_rejectsEmptySignature() {
        val (priv, pub) = testKeypair()
        val signed = NostrEvent.create(priv, pub, kind = 1, content = "hello", tags = emptyList())

        assertThrows(SignerRejectedException::class.java) {
            verifySignedResult(signed.copy(sig = ""), pub.toHex(), 1, "hello", emptyList())
        }
    }

    @Test
    fun verifySignedResult_rejectsMismatchedPubkey() {
        val (privA, pubA) = testKeypair()
        val (_, pubB) = testKeypair()
        val signedA = NostrEvent.create(privA, pubA, kind = 1, content = "hello", tags = emptyList())

        assertThrows(SignerRejectedException::class.java) {
            verifySignedResult(signedA, pubB.toHex(), 1, "hello", emptyList())
        }
    }

    @Test
    fun verifySignedResult_rejectsMismatchedKind() {
        val (priv, pub) = testKeypair()
        val signed = NostrEvent.create(priv, pub, kind = 7, content = "+", tags = emptyList())

        assertThrows(SignerRejectedException::class.java) {
            verifySignedResult(signed, pub.toHex(), 1, "+", emptyList())
        }
    }

    @Test
    fun verifySignedResult_rejectsTamperedContent() {
        val (priv, pub) = testKeypair()
        val signed = NostrEvent.create(priv, pub, kind = 1, content = "tampered", tags = emptyList())

        assertThrows(SignerRejectedException::class.java) {
            verifySignedResult(signed, pub.toHex(), 1, "original", emptyList())
        }
    }

    @Test
    fun verifySignedResult_rejectsTamperedTags() {
        val (priv, pub) = testKeypair()
        val signed = NostrEvent.create(priv, pub, kind = 1, content = "hi", tags = listOf(listOf("t", "evil")))

        assertThrows(SignerRejectedException::class.java) {
            verifySignedResult(signed, pub.toHex(), 1, "hi", listOf(listOf("t", "safe")))
        }
    }
}
