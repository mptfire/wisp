package com.wisp.app.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlossomAuthTest {

    private val sha256 = "a".repeat(64)

    @Test
    fun mediaEndpointUsesMediaAuthorizationAction() {
        val tags = Blossom.authTags(sha256, Blossom.AuthAction.MEDIA)

        assertEquals(listOf("t", "media"), tags[0])
        assertEquals(listOf("x", sha256), tags[1])
        assertEquals("expiration", tags[2][0])
        assertTrue(tags[2][1].toLong() > System.currentTimeMillis() / 1000)
    }

    @Test
    fun uploadEndpointUsesUploadAuthorizationAction() {
        val tags = Blossom.authTags(sha256, Blossom.AuthAction.UPLOAD)

        assertEquals(listOf("t", "upload"), tags[0])
        assertEquals(listOf("x", sha256), tags[1])
        assertEquals("expiration", tags[2][0])
        assertTrue(tags[2][1].toLong() > System.currentTimeMillis() / 1000)
    }

    @Test
    fun serverTagIncludedWhenProvidedAndParseServerListDropsCleartextHttp() {
        val tags = Blossom.authTags(sha256, Blossom.AuthAction.UPLOAD, server = "https://Blossom.Example/upload")
        assertTrue(tags.any { it == listOf("server", "blossom.example") })

        // BUD-11: server tag must be lowercase domain name only (strip port, userinfo, trailing dot; fail closed on invalid/non-HTTP).
        val portTags = Blossom.authTags(sha256, Blossom.AuthAction.UPLOAD, server = "https://blossom.example:8443/upload")
        assertTrue(portTags.any { it == listOf("server", "blossom.example") })

        val userinfoTags = Blossom.authTags(sha256, Blossom.AuthAction.UPLOAD, server = "https://user:pass@Blossom.Example./upload")
        assertTrue(userinfoTags.any { it == listOf("server", "blossom.example") })

        val ftpTags = Blossom.authTags(sha256, Blossom.AuthAction.UPLOAD, server = "ftp://evil.example/upload")
        assertTrue(ftpTags.none { it[0] == "server" })

        val idnTags = Blossom.authTags(sha256, Blossom.AuthAction.UPLOAD, server = "https://münchen.example/upload")
        assertTrue(idnTags.any { it == listOf("server", "xn--mnchen-3ya.example") })

        val kp = Keys.generate()
        val ev = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = Blossom.KIND_SERVER_LIST,
            content = "",
            tags = listOf(
                listOf("server", "http://insecure.example"),
                listOf("server", "https://safe.example")
            )
        )
        assertEquals(listOf("https://safe.example/"), Blossom.parseServerList(ev))
    }
}
