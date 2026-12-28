package com.wisp.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.Nip46
import com.wisp.app.nostr.Nip7dForum
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.RelayInfo
import com.wisp.app.nostr.RemoteSignerBridge
import com.wisp.app.repo.ForumRepository
import com.wisp.app.ui.component.NsecPasteGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1318ForumsTest {

    @Test
    fun defaultForumsIncludeFireWispAndScrupleAsProtectedHttps() {
        assertEquals(2, Nip7dForum.DEFAULT_FORUMS.size)
        val urls = Nip7dForum.DEFAULT_FORUMS.map { it.url }
        assertTrue(urls.contains("wss://talk.firewisp.de"))
        assertTrue(urls.contains("wss://talk.scruple.money"))
        Nip7dForum.DEFAULT_FORUMS.forEach { forum ->
            assertTrue("${forum.url} must require NIP-70 protected tag", forum.protectedOnly)
            assertTrue(forum.webUrl?.startsWith("https://") == true)
            assertTrue(forum.paymentsUrl?.startsWith("https://") == true)
        }
    }

    @Test
    fun normalizeForumRelayUrlEnforcesStrictPublicWss() {
        assertEquals("wss://talk.firewisp.de", Nip7dForum.normalizeForumRelayUrl("wss://talk.firewisp.de/"))
        assertEquals("wss://talk.example.org", Nip7dForum.normalizeForumRelayUrl("talk.example.org"))
        assertNull(Nip7dForum.normalizeForumRelayUrl("ws://talk.example.org"))
        assertNull(Nip7dForum.normalizeForumRelayUrl("https://talk.example.org"))
        assertNull(Nip7dForum.normalizeForumRelayUrl("wss://user:pass@talk.example.org"))
        assertNull(Nip7dForum.normalizeForumRelayUrl("wss://talk.example.org:8080"))
        assertNull(Nip7dForum.normalizeForumRelayUrl("wss://localhost"))
        assertNull(Nip7dForum.normalizeForumRelayUrl("wss://192.168.1.5"))
        assertNull(Nip7dForum.normalizeForumRelayUrl("wss://talk.example.org bad"))
    }

    @Test
    fun topicAndReplyTagsFollowNip7dNip22AndNip70() {
        val protectedTopicTags = Nip7dForum.buildTopicTags(
            title = "  Hello Forum  ",
            boardSlug = "#Release Notes!",
            requireProtectedTag = true
        )
        assertEquals(listOf("-"), protectedTopicTags[0])
        assertEquals(listOf("title", "Hello Forum"), protectedTopicTags[1])
        assertEquals(listOf("t", "release-notes"), protectedTopicTags[2])

        val openTopicTags = Nip7dForum.buildTopicTags("Open", "", requireProtectedTag = false)
        assertFalse(openTopicTags.any { it == listOf("-") })
        assertEquals(listOf("t", Nip7dForum.DEFAULT_BOARD_SLUG), openTopicTags.last())

        val topicEvent = NostrEvent(
            id = "a".repeat(64),
            pubkey = "b".repeat(64),
            created_at = 1_700_000_000L,
            kind = Nip7dForum.KIND_FORUM_TOPIC,
            tags = protectedTopicTags,
            content = "Topic body",
            sig = "c".repeat(128)
        )
        val parsed = Nip7dForum.parseTopic(topicEvent)
        assertNotNull(parsed)
        assertEquals("Hello Forum", parsed!!.title)
        assertEquals("release-notes", parsed.boardSlug)

        val replyTags = Nip7dForum.buildReplyTags(
            topic = topicEvent,
            relayUrl = "wss://talk.firewisp.de",
            requireProtectedTag = true
        )
        assertEquals(listOf("-"), replyTags[0])
        assertEquals(listOf("E", topicEvent.id, "wss://talk.firewisp.de", topicEvent.pubkey), replyTags[1])
        assertEquals(listOf("K", "11"), replyTags[2])
        assertEquals(listOf("P", topicEvent.pubkey), replyTags[3])
        assertEquals(listOf("e", topicEvent.id, "wss://talk.firewisp.de", topicEvent.pubkey), replyTags[4])
        assertEquals(listOf("k", "11"), replyTags[5])
        assertEquals(listOf("p", topicEvent.pubkey), replyTags[6])
        assertEquals(listOf("t", "release-notes"), replyTags[7])

        val reactTags = Nip7dForum.buildReactionTags(topicEvent, "wss://talk.firewisp.de", true)
        assertEquals(listOf("-"), reactTags[0])
        assertEquals(listOf("e", topicEvent.id, "wss://talk.firewisp.de"), reactTags[1])
        assertEquals(listOf("p", topicEvent.pubkey), reactTags[2])

        val deleteTags = Nip7dForum.buildDeleteTags(topicEvent.id, true)
        assertEquals(listOf(listOf("-"), listOf("e", topicEvent.id)), deleteTags)

        val authTags = Nip7dForum.buildAuthTags("wss://talk.firewisp.de", "chal-123")
        assertEquals(listOf(listOf("relay", "wss://talk.firewisp.de"), listOf("challenge", "chal-123")), authTags)
    }

    @Test
    fun admissionStateResolutionCoversAllFourSignalsWithoutFalsePositives() {
        val myPk = "1".repeat(64)
        val otherPk = "2".repeat(64)

        assertEquals(
            Nip7dForum.AdmissionState.ADMIN,
            Nip7dForum.resolveAdmissionState(myPk, myPk, null, eoseReceived = false, closedReason = null, topicCount = 0)
        )
        assertEquals(
            Nip7dForum.AdmissionState.WHITELISTED,
            Nip7dForum.resolveAdmissionState(myPk, otherPk, apiWhitelisted = true, eoseReceived = false, closedReason = null, topicCount = 0)
        )
        // Brand-new empty forum reaching EOSE cleanly must be VERIFIED, NOT REQUIRED.
        assertEquals(
            Nip7dForum.AdmissionState.VERIFIED,
            Nip7dForum.resolveAdmissionState(myPk, otherPk, apiWhitelisted = null, eoseReceived = true, closedReason = null, topicCount = 0)
        )
        // Explicit restricted CLOSED reason triggers REQUIRED.
        assertEquals(
            Nip7dForum.AdmissionState.REQUIRED,
            Nip7dForum.resolveAdmissionState(myPk, otherPk, apiWhitelisted = null, eoseReceived = false, closedReason = "auth-required: whitelist needed", topicCount = 0)
        )
        // Explicit /api/status whitelisted=false triggers REQUIRED when EOSE didn't open.
        assertEquals(
            Nip7dForum.AdmissionState.REQUIRED,
            Nip7dForum.resolveAdmissionState(myPk, otherPk, apiWhitelisted = false, eoseReceived = false, closedReason = null, topicCount = 0)
        )
    }

    @Test
    fun requiresProtectedTagChecksConfigAndNip11Flags() {
        val openForum = Nip7dForum.ForumRelayConfig("wss://open.example.org", "Open", protectedOnly = false)
        assertFalse(Nip7dForum.requiresProtectedTag(openForum, null))
        assertTrue(Nip7dForum.requiresProtectedTag(openForum, RelayInfo(null, null, null, authRequired = true)))
        assertTrue(Nip7dForum.requiresProtectedTag(openForum, RelayInfo(null, null, null, restrictedWrites = true)))
        assertTrue(Nip7dForum.requiresProtectedTag(openForum, RelayInfo(null, null, null, paymentRequired = true)))
    }

    @Test
    fun forumBookmarksAreIsolatedPerAccountAndDefaultsProtected() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val pkA = "a".repeat(64)
        val pkB = "b".repeat(64)
        val repo = ForumRepository(ctx, pkA)

        val addRes = repo.addCustomForum("wss://forum-a.example.org", "Forum A")
        assertTrue(addRes.isSuccess)
        assertTrue(repo.getForums().any { it.url == "wss://forum-a.example.org" })

        // Cannot remove built-in default forum relays
        assertFalse(repo.removeCustomForum("wss://talk.firewisp.de"))
        assertTrue(repo.getForums().any { it.url == "wss://talk.firewisp.de" })

        // Switching to Account B must NOT see Account A's custom forum bookmark
        repo.reload(pkB)
        assertFalse(repo.getForums().any { it.url == "wss://forum-a.example.org" })

        // Switching back to Account A restores it and allows removing it cleanly
        repo.reload(pkA)
        assertTrue(repo.getForums().any { it.url == "wss://forum-a.example.org" })
        assertTrue(repo.removeCustomForum("wss://forum-a.example.org"))
        assertFalse(repo.getForums().any { it.url == "wss://forum-a.example.org" })
    }

    @Test
    fun externalSignersRequestKind11AndNsecGuardDetectsLeaks() {
        assertTrue(Nip46.DEFAULT_PERMISSIONS.contains("sign_event:11,"))
        assertTrue(Nip46.DEFAULT_PERMISSIONS.contains("sign_event:1312,"))
        assertTrue(Nip46.DEFAULT_PERMISSIONS.contains("sign_event:10040,"))
        assertTrue(RemoteSignerBridge.DEFAULT_PERMISSIONS.contains("\"kind\":11"))
        assertTrue(RemoteSignerBridge.DEFAULT_PERMISSIONS.contains("\"kind\":1312"))
        assertTrue(RemoteSignerBridge.DEFAULT_PERMISSIONS.contains("\"kind\":10040"))

        val fakeNsec = "nsec1" + "q".repeat(58)
        assertTrue(NsecPasteGuard.containsNsec("don't leak $fakeNsec in forum"))
    }
}
