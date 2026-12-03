package com.wisp.app.nostr

import com.wisp.app.repo.LiveStreamRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun normalizeATagAndPlayableUrlValidationWorkAsExpected() {
        assertEquals(
            "30311:${"a".repeat(64)}:Live-1",
            Nip53.normalizeATag("30311:${"A".repeat(64)}:Live-1")
        )
        assertNull(Nip53.normalizeATag("30311:short:Live-1"))
        assertNull(Nip53.normalizeATag("1:${"a".repeat(64)}:Live-1"))

        assertTrue(Nip53.isPlayableStreamUrl("https://cdn.zap.stream/stream/live.m3u8"))
        assertFalse(Nip53.isPlayableStreamUrl("http://cdn.zap.stream/live.m3u8"))
        assertFalse(Nip53.isPlayableStreamUrl("https://youtube.com/watch?v=123"))
        assertFalse(Nip53.isPlayableStreamUrl("https://twitch.tv/streamer"))
        assertFalse(Nip53.isPlayableStreamUrl("https://example.com/stream.html"))
    }

    @Test
    fun shouldAcceptActivityUpdateAndLiveStreamFreshnessHandleTombstones() {
        assertTrue(Nip53.shouldAcceptActivityUpdate(existingCreatedAt = 100L, existingStatus = "live", incomingCreatedAt = 100L, incomingStatus = "ended"))
        assertFalse(Nip53.shouldAcceptActivityUpdate(existingCreatedAt = 100L, existingStatus = "ended", incomingCreatedAt = 100L, incomingStatus = "live"))
        assertFalse(Nip53.shouldAcceptActivityUpdate(existingCreatedAt = 200L, existingStatus = "ended", incomingCreatedAt = 199L, incomingStatus = "live"))
        assertTrue(Nip53.shouldAcceptActivityUpdate(existingCreatedAt = 200L, existingStatus = "ended", incomingCreatedAt = 201L, incomingStatus = "live"))

        val now = 2_000_000_000L
        val freshActivity = Nip53.LiveActivity(
            dTag = "d1",
            hostPubkey = hostHex,
            streamerPubkey = null,
            title = "Live",
            summary = null,
            image = null,
            status = "live",
            streamingUrl = "https://cdn.example.com/live.m3u8",
            participants = emptyList(),
            relayHints = emptyList(),
            createdAt = now - 600L,
            starts = null,
            ends = null,
            eventId = "e".repeat(64)
        )
        assertTrue(Nip53.isLiveStreamFresh(freshActivity, lastChatAt = 0L, nowSec = now))

        // Heartbeat older than 2h without recent chat -> stale
        val staleHeartbeat = freshActivity.copy(createdAt = now - Nip53.LIVE_HEARTBEAT_MAX_AGE_SEC - 60L)
        assertFalse(Nip53.isLiveStreamFresh(staleHeartbeat, lastChatAt = 0L, nowSec = now))

        // Heartbeat under 3h grace WITH recent chat -> fresh
        assertTrue(Nip53.isLiveStreamFresh(staleHeartbeat, lastChatAt = now - 300L, nowSec = now))

        // Expired `ends` -> stale even with fresh heartbeat
        val endedByClock = freshActivity.copy(ends = now - 10L)
        assertFalse(Nip53.isLiveStreamFresh(endedByClock, lastChatAt = now, nowSec = now))
    }

    @Test
    fun liveStreamRepositoryRejectsStaleEventsAfterEndedTombstoneAndCapturesEventId() {
        val repo = LiveStreamRepository()
        val liveEvent = NostrEvent(
            id = "1".repeat(64),
            pubkey = hostHex,
            created_at = 1_750_000_100L,
            kind = Nip53.KIND_LIVE_ACTIVITY,
            tags = listOf(
                listOf("d", "show-1"),
                listOf("status", "live"),
                listOf("streaming", "https://cdn.example.com/show-1.m3u8")
            ),
            content = "",
            sig = "0".repeat(128)
        )
        repo.addActivity(liveEvent)
        val aTag = Nip53.aTagValue(hostHex, "show-1")
        assertEquals("1".repeat(64), repo.getActivity(aTag)?.eventId)

        val endedEvent = liveEvent.copy(
            id = "2".repeat(64),
            created_at = 1_750_000_200L,
            tags = listOf(
                listOf("d", "show-1"),
                listOf("status", "ended"),
                listOf("streaming", "https://cdn.example.com/show-1.m3u8")
            )
        )
        repo.addActivity(endedEvent)
        assertNull(repo.getActivity(aTag))

        // Older "live" event must not resurrect the ended stream
        val olderLive = liveEvent.copy(id = "3".repeat(64), created_at = 1_750_000_150L)
        repo.addActivity(olderLive)
        assertNull(repo.getActivity(aTag))
    }
}
