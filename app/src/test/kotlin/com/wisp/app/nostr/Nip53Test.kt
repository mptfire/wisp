package com.wisp.app.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Nip53Test {

    private val hostHex = "a".repeat(64)
    private val streamerHex = "b".repeat(64)

    @Test
    fun parseLiveActivityNormalizesPluralAndSingularRelays() {
        val event = NostrEvent(
            id = "e".repeat(64),
            pubkey = hostHex,
            created_at = 1_750_000_000L,
            kind = Nip53.KIND_LIVE_ACTIVITY,
            tags = listOf(
                listOf("d", "My-Stream-ID"),
                listOf("title", "Building Wisp"),
                listOf("status", "live"),
                listOf("streaming", "https://stream.example.com/live.m3u8"),
                listOf("p", streamerHex, "", "Host"),
                listOf("relays", "wss://relay.zap.stream/", "wss://nos.lol/"),
                listOf("relay", "wss://relay.damus.io/")
            ),
            content = "",
            sig = "0".repeat(128)
        )

        val activity = Nip53.parseLiveActivity(event)
        assertNotNull(activity)
        activity!!
        assertEquals(Nip53.aTagValue(hostHex, "My-Stream-ID"), Nip53.aTagValue(activity.hostPubkey, activity.dTag))
        assertEquals("30311:$hostHex:My-Stream-ID", Nip53.aTagValue(hostHex, "My-Stream-ID"))
        assertTrue(activity.relayHints.contains("wss://relay.zap.stream"))
        assertTrue(activity.relayHints.contains("wss://nos.lol"))
        assertTrue(activity.relayHints.contains("wss://relay.damus.io"))
        assertEquals(streamerHex, activity.participants.firstOrNull()?.first)
    }

    @Test
    fun buildChatMessageIncludesRootMarkerOnATagAndOptionalReplyE() {
        val kp = Keys.generate()
        val replyTargetId = "c".repeat(64)

        val msg = Nip53.buildChatMessage(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            hostPubkey = hostHex.uppercase(),
            dTag = "stream-42",
            relayHint = "wss://relay.zap.stream/",
            content = "gm from android",
            replyToId = replyTargetId
        )

        assertEquals(Nip53.KIND_LIVE_CHAT_MESSAGE, msg.kind)
        assertEquals("gm from android", msg.content)

        val aTag = msg.tags.firstOrNull { it.firstOrNull() == "a" }
        assertNotNull(aTag)
        assertEquals(
            listOf("a", "30311:$hostHex:stream-42", "wss://relay.zap.stream/", "root"),
            aTag
        )
        assertEquals("30311:$hostHex:stream-42", Nip53.getChatActivityRef(msg))

        val eTag = msg.tags.firstOrNull { it.firstOrNull() == "e" }
        assertEquals(listOf("e", replyTargetId, "", "reply"), eTag)

        val noReply = Nip53.buildChatMessage(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            hostPubkey = hostHex,
            dTag = "stream-42",
            relayHint = "",
            content = "top level chat",
            replyToId = null
        )
        assertNull(noReply.tags.firstOrNull { it.firstOrNull() == "e" })
    }
}
