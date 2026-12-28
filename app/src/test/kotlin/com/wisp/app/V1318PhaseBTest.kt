package com.wisp.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrUriData
import com.wisp.app.nostr.toHex
import com.wisp.app.repo.LiveStreamRepository
import com.wisp.app.repo.Nip85Assertion
import com.wisp.app.repo.Nip85Repository
import com.wisp.app.repo.SafetyPreferences
import com.wisp.app.ui.screen.FireWispNappletCatalog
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
class V1318PhaseBTest {

    // ── T50: NOSTRBLASTMAS multi-file NAPP catalog check ──

    @Test
    fun nostrblastmasIsPresentAndValidKind35130Napp() {
        assertEquals(15, FireWispNappletCatalog.games.size)
        val game = FireWispNappletCatalog.games.firstOrNull { it.id == "nostrblastmas" }
        assertNotNull("NOSTRBLASTMAS missing from Arcade catalog", game)
        val decoded = Nip19.decodeNostrUri("nostr:${game!!.naddr}") as? NostrUriData.AddressRef
        assertNotNull("NOSTRBLASTMAS naddr failed TLV decode", decoded)
        assertEquals(35130, decoded!!.kind)
        assertEquals("nostrblastmas-napp", decoded.dTag)
        assertEquals("1c950c9fae9240fbb3d8589296b279fd62c84468fa7bc47b89f5bec67dcd435d", decoded.author)
        assertTrue(game.iconUrl.startsWith("https://blossom.mypathtofire.de/"))

        val wormstr = FireWispNappletCatalog.games.firstOrNull { it.id == "wormstr" }
        assertNotNull("Wormstr missing from Arcade catalog", wormstr)
        val wormstrDecoded = Nip19.decodeNostrUri("nostr:${wormstr!!.naddr}") as? NostrUriData.AddressRef
        assertNotNull("Wormstr naddr failed TLV decode", wormstrDecoded)
        assertEquals(35130, wormstrDecoded!!.kind)
        assertEquals("firewisp-wormstr-napp", wormstrDecoded.dTag)
        assertEquals("c492d8e2ae7d9fe7c77729ed62af7e0fc5dde3ae87ce8a4c5c2911fac5f16e25", wormstrDecoded.author)
        assertTrue(wormstr.iconUrl.startsWith("https://blossom.firewisp.de/"))
        assertEquals("https://wormstr.vercel.app/", wormstr.externalUrl)
    }

    // ── T48: NIP-53 Raids (kind:1312) anti-hijack & lifecycle ──

    @Test
    fun spoofedOutgoingRaidIsRejectedFailClosed() {
        val hostKeys = Keys.generate()
        val streamerKeys = Keys.generate()
        val targetKeys = Keys.generate()
        val attackerKeys = Keys.generate()
        val now = 1_800_000_000L

        val streamEvent = NostrEvent.create(
            privkey = hostKeys.privkey,
            pubkey = hostKeys.pubkey,
            kind = Nip53.KIND_LIVE_ACTIVITY,
            content = "",
            tags = listOf(
                listOf("d", "live-1"),
                listOf("title", "Host Stream"),
                listOf("status", "live"),
                listOf("streaming", "https://stream.example.com/live/index.m3u8"),
                listOf("p", streamerKeys.pubkey.toHex(), "", "Host")
            ),
            createdAt = now
        )
        val repo = LiveStreamRepository()
        repo.addActivity(streamEvent)
        val fromATag = Nip53.aTagValue(hostKeys.pubkey.toHex(), "live-1")
        repo.setCurrentStream(fromATag)

        // Attacker tries to hijack viewers with a forged kind:1312 raid
        val spoofedRaid = NostrEvent.create(
            privkey = attackerKeys.privkey,
            pubkey = attackerKeys.pubkey,
            kind = Nip53.KIND_LIVE_RAID,
            content = "Fake raid!",
            tags = Nip53.buildRaidEventTags(
                fromHostPubkey = hostKeys.pubkey.toHex(),
                fromDTag = "live-1",
                fromRelayHint = "wss://relay.firewisp.de",
                toHostPubkey = targetKeys.pubkey.toHex(),
                toDTag = "evil-stream",
                toRelayHint = "wss://relay.firewisp.de"
            ),
            createdAt = now + 5
        )
        assertFalse(repo.addRaidEvent(spoofedRaid, nowSec = now + 10))
        assertNull(repo.activeOutgoingRaid.value)
        assertTrue(repo.currentChatMessages.value.isEmpty())

        // Authorized raid signed by the declared Host streamer succeeds & triggers countdown
        val legitRaid = NostrEvent.create(
            privkey = streamerKeys.privkey,
            pubkey = streamerKeys.pubkey,
            kind = Nip53.KIND_LIVE_RAID,
            content = "Heading over!",
            tags = Nip53.buildRaidEventTags(
                fromHostPubkey = hostKeys.pubkey.toHex(),
                fromDTag = "live-1",
                fromRelayHint = "wss://relay.firewisp.de",
                toHostPubkey = targetKeys.pubkey.toHex(),
                toDTag = "friend-stream",
                toRelayHint = "wss://relay.firewisp.de"
            ),
            createdAt = now + 12
        )
        assertTrue(repo.addRaidEvent(legitRaid, nowSec = now + 15))
        val active = repo.activeOutgoingRaid.value
        assertNotNull(active)
        assertEquals("friend-stream", active!!.toDTag)
        assertEquals(1, repo.currentChatMessages.value.size)
        assertTrue(repo.currentChatMessages.value.first().isRaidEvent)
        assertTrue(repo.currentChatMessages.value.first().isOutgoingRaid)

        // Dismiss prevents re-triggering
        repo.dismissActiveRaid(legitRaid.id)
        assertNull(repo.activeOutgoingRaid.value)
        assertFalse(repo.addRaidEvent(legitRaid, nowSec = now + 20))
        assertNull(repo.activeOutgoingRaid.value)
    }

    @Test
    fun staleRaidShowsInChatButDoesNotAutoRedirectAndSelfRaidRejected() {
        val hostKeys = Keys.generate()
        val targetKeys = Keys.generate()
        val now = 1_800_000_000L
        val repo = LiveStreamRepository()
        val fromATag = Nip53.aTagValue(hostKeys.pubkey.toHex(), "show-1")
        repo.setCurrentStream(fromATag)

        // Self-raid must return null
        val selfRaid = NostrEvent.create(
            privkey = hostKeys.privkey,
            pubkey = hostKeys.pubkey,
            kind = Nip53.KIND_LIVE_RAID,
            content = "loop",
            tags = Nip53.buildRaidEventTags(
                fromHostPubkey = hostKeys.pubkey.toHex(),
                fromDTag = "show-1",
                fromRelayHint = "",
                toHostPubkey = hostKeys.pubkey.toHex(),
                toDTag = "show-1",
                toRelayHint = ""
            ),
            createdAt = now
        )
        assertNull(Nip53.parseLiveRaid(selfRaid))

        // Historical raid (>60s old) adds chat bubble without triggering countdown banner
        val oldRaid = NostrEvent.create(
            privkey = hostKeys.privkey,
            pubkey = hostKeys.pubkey,
            kind = Nip53.KIND_LIVE_RAID,
            content = "Earlier raid",
            tags = Nip53.buildRaidEventTags(
                fromHostPubkey = hostKeys.pubkey.toHex(),
                fromDTag = "show-1",
                fromRelayHint = "",
                toHostPubkey = targetKeys.pubkey.toHex(),
                toDTag = "other-show",
                toRelayHint = ""
            ),
            createdAt = now - 300
        )
        assertTrue(repo.addRaidEvent(oldRaid, nowSec = now))
        assertNull(repo.activeOutgoingRaid.value)
        assertEquals(1, repo.currentChatMessages.value.size)
    }

    // ── T48: Audio Spaces (30312), Zap Goals (9041), VOD recording & viewers ──

    @Test
    fun parsesAudioSpaceZapGoalClipAndVodMetadata() {
        val keys = Keys.generate()
        val now = 1_800_000_000L

        val spaceEvent = NostrEvent.create(
            privkey = keys.privkey,
            pubkey = keys.pubkey,
            kind = Nip53.KIND_AUDIO_SPACE,
            content = "",
            tags = listOf(
                listOf("d", "morning-space"),
                listOf("room", "Bitcoin Dev Audio Space"),
                listOf("status", "open"),
                listOf("current_participants", "42"),
                listOf("t", "bitcoin")
            ),
            createdAt = now
        )
        val space = Nip53.parseLiveActivity(spaceEvent)
        assertNotNull(space)
        assertTrue(space!!.isAudioSpace)
        assertEquals("live", space.status)
        assertEquals("Bitcoin Dev Audio Space", space.title)
        assertEquals(42, space.currentParticipants)
        assertTrue(Nip53.isLiveStreamFresh(space, nowSec = now + 30))

        val vodEvent = NostrEvent.create(
            privkey = keys.privkey,
            pubkey = keys.pubkey,
            kind = Nip53.KIND_LIVE_ACTIVITY,
            content = "",
            tags = listOf(
                listOf("d", "past-show"),
                listOf("title", "Past Broadcast"),
                listOf("status", "ended"),
                listOf("recording", "https://cdn.example.com/vod/past-show.m3u8")
            ),
            createdAt = now - 7200
        )
        val vod = Nip53.parseLiveActivity(vodEvent)
        assertNotNull(vod)
        assertEquals("https://cdn.example.com/vod/past-show.m3u8", vod!!.recordingUrl)

        val goalEvent = NostrEvent.create(
            privkey = keys.privkey,
            pubkey = keys.pubkey,
            kind = Nip53.KIND_ZAP_GOAL,
            content = "New studio mic",
            tags = listOf(
                listOf("amount", "100000000"),
                listOf("a", Nip53.aTagValue(keys.pubkey.toHex(), "morning-space", Nip53.KIND_AUDIO_SPACE))
            ),
            createdAt = now
        )
        val goal = Nip53.parseZapGoal(goalEvent)
        assertNotNull(goal)
        assertEquals(100_000L, goal!!.targetSats)
        assertEquals("New studio mic", goal.summary)

        val clipEvent = NostrEvent.create(
            privkey = keys.privkey,
            pubkey = keys.pubkey,
            kind = Nip53.KIND_LIVE_CLIP,
            content = "",
            tags = listOf(
                listOf("title", "Best moment"),
                listOf("r", "https://cdn.example.com/clips/best.mp4")
            ),
            createdAt = now
        )
        val clip = Nip53.parseLiveClip(clipEvent)
        assertNotNull(clip)
        assertEquals("Best moment", clip!!.title)
    }

    // ── T47: Opt-in NIP-85 Trusted Assertions (10040 + 30382) ──

    @Test
    fun nip85VerifiesBip340SignatureAndRejectsForgedAssertions() {
        val provider = Keys.generate()
        val target = Keys.generate()
        val targetHex = target.pubkey.toHex()

        val valid = NostrEvent.create(
            privkey = provider.privkey,
            pubkey = provider.pubkey,
            kind = Nip85Repository.KIND_USER_ASSERTION,
            content = "",
            tags = listOf(
                listOf("d", targetHex),
                listOf("rank", "78"),
                listOf("followers", "1420"),
                listOf("muters", "1"),
                listOf("reporters", "0"),
                listOf("hops", "2")
            )
        )
        val parsed = Nip85Repository.parseAssertionEvent(valid, expectedTargetPubkey = targetHex, requireValidSignature = true)
        assertNotNull(parsed)
        assertEquals(78, parsed!!.rank)
        assertEquals(1420L, parsed.followers)
        assertEquals(2, parsed.hops)
        assertFalse(parsed.hasNetworkWarning)

        // Tampered signature must fail closed
        val forged = valid.copy(sig = "0".repeat(128))
        assertNull(Nip85Repository.parseAssertionEvent(forged, expectedTargetPubkey = targetHex, requireValidSignature = true))

        // Target mismatch must fail closed
        assertNull(Nip85Repository.parseAssertionEvent(valid, expectedTargetPubkey = provider.pubkey.toHex(), requireValidSignature = true))

        // High reports / mutes trigger caution pill
        val cautioned = Nip85Assertion(targetPubkey = targetHex, providerPubkey = provider.pubkey.toHex(), reporters = 3, muters = 2)
        assertTrue(cautioned.hasNetworkWarning)
    }

    @Test
    fun nip85PreferencesDefaultOffValidateRelayAndIsolateAccounts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = SafetyPreferences(app, "acct_nip85_a")
        assertFalse(prefs.nip85Enabled.value)
        assertEquals(SafetyPreferences.DEFAULT_NIP85_RELAY_URL, prefs.nip85RelayUrl.value)

        // Reject cleartext & userinfo relay URLs
        assertFalse(prefs.setNip85RelayUrl("ws://evil.example.com"))
        assertFalse(prefs.setNip85RelayUrl("wss://user:pass@nip85.brainstorm.world"))
        assertTrue(prefs.setNip85RelayUrl("wss://nip85.brainstorm.world"))

        prefs.setNip85Enabled(true)
        assertTrue(prefs.nip85Enabled.value)

        // Account switch isolates opt-in state
        prefs.reload("acct_nip85_b")
        assertFalse(prefs.nip85Enabled.value)

        // kind:10040 parser extracts 30382:rank provider + validated wss:// relay
        val user = Keys.generate()
        val provider = Keys.generate()
        val provEvent = NostrEvent.create(
            privkey = user.privkey,
            pubkey = user.pubkey,
            kind = Nip85Repository.KIND_PROVIDER_LIST,
            content = "",
            tags = listOf(
                listOf("30382:rank", provider.pubkey.toHex(), "wss://nip85.brainstorm.world")
            )
        )
        val provParsed = Nip85Repository.parseProviderListEvent(provEvent)
        assertNotNull(provParsed)
        assertEquals(provider.pubkey.toHex(), provParsed!!.first)
        assertEquals("wss://nip85.brainstorm.world", provParsed.second)
    }

    @Test
    fun deterministicSpamFilterCatchesWebPortedDrainerPhrasesAndEmojiRotatedDuplicateWaves() {
        val drainer1 = NostrEvent(
            id = "d1".repeat(32),
            pubkey = "a1".repeat(32),
            created_at = 1_798_450_000L,
            kind = 1,
            tags = emptyList(),
            content = "Win free ETH drop — claim up to 5 ETH now at https://promo.scam-example.invalid",
            sig = "00".repeat(64)
        )
        val drainer2 = NostrEvent(
            id = "d2".repeat(32),
            pubkey = "a2".repeat(32),
            created_at = 1_798_450_001L,
            kind = 1,
            tags = emptyList(),
            content = "Check your wallet eligibility for the BTC airdrop bonus right now",
            sig = "00".repeat(64)
        )
        assertTrue(com.wisp.app.ml.DeterministicSpamFilter.evaluate(drainer1).isSpam)
        assertTrue(com.wisp.app.ml.DeterministicSpamFilter.evaluate(drainer2).isSpam)

        // Emoji-rotated and domain-rotated cross-account copy-paste bot wave
        val seen = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
        val w1 = NostrEvent(
            id = "e1".repeat(32),
            pubkey = "b1".repeat(32),
            created_at = 1_798_450_010L,
            kind = 1,
            tags = emptyList(),
            content = "🎄✨ Check your eligibility for the seasonal bonus right now! https://rotated-one.invalid/?ref=aaa 💰",
            sig = "00".repeat(64)
        )
        val w2 = NostrEvent(
            id = "e2".repeat(32),
            pubkey = "b2".repeat(32),
            created_at = 1_798_450_011L,
            kind = 1,
            tags = emptyList(),
            content = "🎁❄️ Check your eligibility for the seasonal bonus right now! https://rotated-two.invalid/?ref=bbb 🚀",
            sig = "00".repeat(64)
        )
        val w3 = NostrEvent(
            id = "e3".repeat(32),
            pubkey = "b3".repeat(32),
            created_at = 1_798_450_012L,
            kind = 1,
            tags = emptyList(),
            content = "🔥🎉 Check your eligibility for the seasonal bonus right now! https://rotated-three.invalid/?ref=ccc 💎",
            sig = "00".repeat(64)
        )
        assertFalse(com.wisp.app.ml.DeterministicSpamFilter.evaluate(w1, seenContentAuthors = seen).isSpam)
        assertFalse(com.wisp.app.ml.DeterministicSpamFilter.evaluate(w2, seenContentAuthors = seen).isSpam)
        val res3 = com.wisp.app.ml.DeterministicSpamFilter.evaluate(w3, seenContentAuthors = seen)
        assertTrue(res3.isSpam)
        assertTrue(res3.reasons.contains("duplicate copy-paste flood"))
    }
}
