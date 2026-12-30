package com.wisp.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wisp.app.ml.DeterministicSpamFilter
import com.wisp.app.nostr.FlatNotificationItem
import com.wisp.app.nostr.FollowSet
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.Nip46Signer
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.NotificationType
import com.wisp.app.nostr.toHex
import com.wisp.app.repo.BlossomRepository
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.CustomEmojiRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.ForYouSource
import com.wisp.app.repo.HlsLivenessProbe
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.LiveProbeResult
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.SafetyPreferences
import com.wisp.app.repo.ScheduledPost
import com.wisp.app.repo.ScheduledPostRepository
import com.wisp.app.repo.ScheduledPostStatus
import com.wisp.app.repo.ScheduledPublishOutcome
import com.wisp.app.ui.component.ContentSegment
import com.wisp.app.ui.component.parseContent
import com.wisp.app.ui.screen.FireWispNappletCatalog
import com.wisp.app.viewmodel.NotificationAudienceFilter
import com.wisp.app.viewmodel.NotificationFilter
import com.wisp.app.viewmodel.NotificationTimeframe
import com.wisp.app.viewmodel.NotificationsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1315ReleaseHardeningTest {

    private val app: Application
        get() = RuntimeEnvironment.getApplication()

    private fun withMockedEncryptedPrefs(block: () -> Unit) {
        Mockito.mockConstruction(MasterKey.Builder::class.java) { builder, _ ->
            Mockito.`when`(builder.setKeyScheme(Mockito.any())).thenReturn(builder)
            Mockito.`when`(builder.build()).thenReturn(Mockito.mock(MasterKey::class.java))
        }.use {
            Mockito.mockStatic(EncryptedSharedPreferences::class.java).use { enc ->
                enc.`when`<SharedPreferences> {
                    EncryptedSharedPreferences.create(
                        Mockito.any<Context>(),
                        Mockito.anyString(),
                        Mockito.any<MasterKey>(),
                        Mockito.any<EncryptedSharedPreferences.PrefKeyEncryptionScheme>(),
                        Mockito.any<EncryptedSharedPreferences.PrefValueEncryptionScheme>()
                    )
                }.thenAnswer { inv ->
                    app.getSharedPreferences("stub_enc_v1315_${inv.getArgument<String>(1)}", Context.MODE_PRIVATE)
                }
                block()
            }
        }
    }

    private class CountingLocalSigner(private val kp: Keys.Keypair) : NostrSigner {
        override val pubkeyHex: String = kp.pubkey.toHex()
        val signCalls = AtomicInteger(0)

        override suspend fun signEvent(
            kind: Int,
            content: String,
            tags: List<List<String>>,
            createdAt: Long
        ): NostrEvent {
            signCalls.incrementAndGet()
            return NostrEvent.create(kp.privkey, kp.pubkey, kind, content, tags, createdAt)
        }

        override suspend fun nip04Decrypt(ciphertext: String, peerPubkeyHex: String): String = ""
        override suspend fun nip44Encrypt(plaintext: String, peerPubkeyHex: String): String = ""
        override suspend fun nip44Decrypt(ciphertext: String, peerPubkeyHex: String): String = ""
    }

    private fun fakeJsonResponse(req: okhttp3.Request, code: Int, body: String): Response =
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "ERR")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    // ── Audit A1: Blossom media-unsupported cache is per-account / instance ──

    @Test
    fun a1_blossomMediaUnsupportedCacheIsIsolatedPerAccountInstance() = withMockedEncryptedPrefs { runBlocking {
        val kpA = Keys.generate()
        val kpB = Keys.generate()
        val signerA = CountingLocalSigner(kpA)
        val signerB = CountingLocalSigner(kpB)
        val mediaHits = AtomicInteger(0)

        val payload = "hello-blossom-a1".toByteArray()
        val sha = com.wisp.app.nostr.Blossom.sha256Hex(payload)
        val server = "https://blossom.example"

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path == "/media") {
                    mediaHits.incrementAndGet()
                    fakeJsonResponse(req, 401, """{"message":"auth required for /media"}""")
                } else {
                    fakeJsonResponse(req, 200, """{"url":"$server/$sha.jpg","sha256":"$sha"}""")
                }
            }
            .build()

        val repoA = BlossomRepository(app, kpA.pubkey.toHex()) { client }
        repoA.saveBlossomServers(listOf(server))
        val repoB = BlossomRepository(app, kpB.pubkey.toHex()) { client }
        repoB.saveBlossomServers(listOf(server))

        repoA.uploadMedia(payload, "image/jpeg", "jpg", signerA)
        assertEquals(1, mediaHits.get())
        assertEquals(2, signerA.signCalls.get())

        // Account B must still attempt /media on the same server (no cross-account cache bleed).
        repoB.uploadMedia(payload, "image/jpeg", "jpg", signerB)
        assertEquals(2, mediaHits.get())
        assertEquals(2, signerB.signCalls.get())

        // Reloading repoA clears its instance cache.
        repoA.reload(kpA.pubkey.toHex())
        repoA.saveBlossomServers(listOf(server))
        repoA.uploadMedia(payload, "image/jpeg", "jpg", signerA)
        assertEquals(3, mediaHits.get())
    } }

    // ── Audit A2: 404/405/501 cached immediately; 400/401 deferred until /upload succeeds ──

    @Test
    fun a2_blossom404CachedImmediatelyEvenIfUploadFails500() = withMockedEncryptedPrefs { runBlocking {
        val kp = Keys.generate()
        val signer = CountingLocalSigner(kp)
        val mediaHits = AtomicInteger(0)
        val uploadHits = AtomicInteger(0)
        val payload = "hello-blossom-a2".toByteArray()
        val sha = com.wisp.app.nostr.Blossom.sha256Hex(payload)
        val server = "https://blossom404.example"

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/media" -> {
                        mediaHits.incrementAndGet()
                        fakeJsonResponse(req, 404, """{"message":"not found"}""")
                    }
                    else -> {
                        val hit = uploadHits.incrementAndGet()
                        if (hit == 1) fakeJsonResponse(req, 500, """{"message":"server error"}""")
                        else fakeJsonResponse(req, 200, """{"url":"$server/$sha.jpg","sha256":"$sha"}""")
                    }
                }
            }
            .build()

        val repo = BlossomRepository(app, kp.pubkey.toHex()) { client }
        repo.saveBlossomServers(listOf(server))

        val firstFailed = runCatching { repo.uploadMedia(payload, "image/jpeg", "jpg", signer) }.isFailure
        assertTrue(firstFailed)
        assertEquals(1, mediaHits.get())
        assertEquals(1, uploadHits.get())
        assertEquals(2, signer.signCalls.get())

        // Second attempt must skip /media (only 1 sign call, hits /upload directly).
        val url = repo.uploadMedia(payload, "image/jpeg", "jpg", signer)
        assertEquals("$server/$sha.jpg", url)
        assertEquals(1, mediaHits.get())
        assertEquals(2, uploadHits.get())
        assertEquals(3, signer.signCalls.get())
    } }

    // ── Audit A3 + A5 + A14: Notifications reset, followList re-filtering, cached flows ──

    @Test
    fun a3_a5_a14_notificationsResetAndReactiveFollowFilter() = withMockedEncryptedPrefs { runBlocking {
        val vm = NotificationsViewModel(app)
        // A14: repeated accesses return the same cached empty flow before init.
        assertSame(vm.ownLists, vm.ownLists)

        val kpMe = Keys.generate()
        val kpActor = Keys.generate()
        val meHex = kpMe.pubkey.toHex()
        val actorHex = kpActor.pubkey.toHex()

        val contactRepo = ContactRepository(app, meHex).apply { clear(true) }
        val eventRepo = EventRepository().apply {
            currentUserPubkey = meHex
            this.contactRepo = contactRepo
        }
        val notifRepo = NotificationRepository(app, meHex, eventRepo = eventRepo)
        vm.init(notifRepo, eventRepo, contactRepo)

        fun flushMain() {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }

        // Create our note and an incoming reply from kpActor.
        val myNote = NostrEvent.create(kpMe.privkey, kpMe.pubkey, 1, "hello", emptyList(), 1_700_000_000L)
        eventRepo.cacheEvent(myNote)
        val reply = NostrEvent.create(
            kpActor.privkey,
            kpActor.pubkey,
            1,
            "nice post",
            listOf(listOf("e", myNote.id, "", "root"), listOf("p", meHex)),
            1_700_000_100L
        )
        notifRepo.addEvent(reply, meHex, replyToMyEvent = true)
        delay(80)
        flushMain()

        // Switch audience to FOLLOWS — actor isn't followed yet, so filtered list should exclude it.
        vm.setAudienceFilter(NotificationAudienceFilter.FOLLOWS)
        delay(80)
        flushMain()
        assertTrue(vm.filteredFlatNotifications.value.none { it.actorPubkey == actorHex })

        // Now follow actor via kind 3 — A5 requires filteredFlatNotifications to re-emit automatically.
        val contactEvent = NostrEvent.create(
            kpMe.privkey,
            kpMe.pubkey,
            3,
            "",
            listOf(listOf("p", actorHex)),
            1_700_000_200L
        )
        contactRepo.updateFromEvent(contactEvent)
        delay(80)
        flushMain()
        delay(40)
        flushMain()
        assertTrue(vm.filteredFlatNotifications.value.any { it.actorPubkey == actorHex })

        // A3: resetForAccountSwitch clears selectedList and resets audienceFilter to HOME.
        vm.setSelectedList(FollowSet(meHex, "private-vip", "VIPs", setOf(actorHex), 1_700_000_200L))
        assertEquals(NotificationAudienceFilter.LIST, vm.audienceFilter.value)
        vm.resetForAccountSwitch()
        assertNull(vm.selectedList.value)
        assertEquals(NotificationAudienceFilter.HOME, vm.audienceFilter.value)
        notifRepo.shutdown()
    } }

    // ── Audit A6: HlsLivenessProbe byte cap + HEAD-only Data Saver mode ──

    @Test
    fun a6_hlsProbeCapsOversizedResponseAndSupportsHeadOnly() = runBlocking {
        var sawHead = false
        var bytesRead = 0L
        val bigPayload = "#EXTM3U\n" + "A".repeat(256 * 1024)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.method == "HEAD") {
                    sawHead = true
                    return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("".toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
                        .build()
                }
                val rawBuffer = Buffer().writeUtf8(bigPayload)
                val countingSource = object : ForwardingSource(rawBuffer) {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        val n = super.read(sink, byteCount)
                        if (n > 0) bytesRead += n
                        return n
                    }
                }
                val body = object : okhttp3.ResponseBody() {
                    override fun contentType() = "application/vnd.apple.mpegurl".toMediaType()
                    override fun contentLength() = -1L
                    override fun source(): BufferedSource = countingSource.buffer()
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()

        val resp = HlsLivenessProbe.fetchWithClient(
            client,
            "https://stream.example/live.m3u8",
            headOnly = false,
            skipDnsGuardForTest = true
        )
        assertEquals(200, resp?.code)
        assertTrue("Expected read bytes <= 72 KiB, got $bytesRead", bytesRead <= 72 * 1024L)

        val headResp = HlsLivenessProbe.fetchWithClient(
            client,
            "https://stream.example/live.m3u8",
            headOnly = true,
            skipDnsGuardForTest = true
        )
        assertTrue(sawHead)
        assertEquals(LiveProbeResult.LIVE, HlsLivenessProbe.classifyResponse(headResp))

        // AUD-01 negative control: HTTPS -> cleartext/loopback 302 redirect must be blocked fail-closed.
        var internalTargetHit = false
        val redirectClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url.host == "127.0.0.1") {
                    internalTargetHit = true
                    fakeJsonResponse(req, 200, "#EXTM3U\n")
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", "http://127.0.0.1:8080/secret")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()
        val blocked = HlsLivenessProbe.fetchWithClient(
            redirectClient,
            "https://attacker.example/live.m3u8",
            skipDnsGuardForTest = true
        )
        assertNull(blocked)
        assertFalse(internalTargetHit)
    }

    // ── Audit A9 + A13: Host-only bunker display + cached StateFlow wrapper ──

    @Test
    fun a9_a13_bunkerRelayHostStripsCredentialsAndPrefsFlowIsCached() {
        assertEquals("relay.bunker.example", Nip46Signer.displayRelayHost("wss://user:secret@relay.bunker.example:443/path?tok=1"))
        assertSame(
            InterfacePreferences.mobileDataSavingFlow(app),
            InterfacePreferences.mobileDataSavingFlow(app)
        )
        assertSame(
            InterfacePreferences.walletInBottomBarFlow(app),
            InterfacePreferences.walletInBottomBarFlow(app)
        )
    }

    // ── Audit A20: Chart bucket placement & ALL timeframe ──

    @Test
    fun a20_notificationChartBucketsPlaceItemsAccuratelyAcrossTimeframes() {
        val now = 1_700_100_000L
        val items = listOf(
            FlatNotificationItem("r1", NotificationType.ZAP, "pk1", "ev1", now - 300L, zapSats = 500L),
            FlatNotificationItem("r2", NotificationType.ZAP, "pk2", "ev1", now - 80_000L, zapSats = 1000L),
            FlatNotificationItem("r3", NotificationType.REPLY, "pk3", "ev1", now - 200L)
        )
        val buckets24h = NotificationsViewModel.computeChartBuckets(items, NotificationFilter.ZAPS, NotificationTimeframe.H24, now)
        assertEquals(12, buckets24h.size)
        assertEquals("now", buckets24h.last().label)
        assertEquals(500L, buckets24h.last().value)
        assertEquals(1500L, buckets24h.sumOf { it.value })

        val bucketsAll = NotificationsViewModel.computeChartBuckets(items, NotificationFilter.ZAPS, NotificationTimeframe.ALL, now)
        assertEquals(12, bucketsAll.size)
        assertEquals(1500L, bucketsAll.sumOf { it.value })
        assertTrue(bucketsAll.first().label.startsWith("-"))
    }

    // ── Option 1 + Option 3: Burst Cap & Deterministic Spam Filter ──

    @Test
    fun option3_deterministicSpamFilterCatchesBotsAndNeverFlagsFollows() {
        val kpBot = Keys.generate()
        val botHex = kpBot.pubkey.toHex()
        val seen = ConcurrentHashMap<String, MutableSet<String>>()

        // Homoglyph obfuscation ("givᎬaway")
        val homoglyph = NostrEvent.create(kpBot.privkey, kpBot.pubkey, 1, "Claim your giv\u13ACaway now!", emptyList(), 1_700_000_000L)
        assertTrue(DeterministicSpamFilter.evaluate(homoglyph).isSpam)

        // Clock divider bot
        val clockBot = NostrEvent.create(kpBot.privkey, kpBot.pubkey, 1, "--------20:30--------", emptyList(), 1_700_000_001L)
        assertTrue(DeterministicSpamFilter.evaluate(clockBot).isSpam)

        // Raw JSON telemetry payload
        val jsonBot = NostrEvent.create(kpBot.privkey, kpBot.pubkey, 1, """{"node":"x","status":"ok"}""", emptyList(), 1_700_000_002L)
        assertTrue(DeterministicSpamFilter.evaluate(jsonBot).isSpam)

        // 10+ stranger hashtags (aligned with Web threshold: 6-9 = +35, 10+ = +70)
        val tagTags = (1..10).map { listOf("t", "tag$it") }
        val hashtagFlood = NostrEvent.create(kpBot.privkey, kpBot.pubkey, 1, "Check this out", tagTags, 1_700_000_003L)
        assertTrue(DeterministicSpamFilter.evaluate(hashtagFlood).isSpam)

        // Cross-account copy-paste flood (3 distinct unfollowed authors posting same >= 40-char message)
        val kpBot2 = Keys.generate()
        val kpBot3 = Keys.generate()
        val floodText = "Join our exclusive signal group today for instant daily profits and alerts!"
        val copy1 = NostrEvent.create(kpBot.privkey, kpBot.pubkey, 1, floodText, emptyList(), 1_700_000_004L)
        val copy2 = NostrEvent.create(kpBot2.privkey, kpBot2.pubkey, 1, floodText, emptyList(), 1_700_000_005L)
        val copy3 = NostrEvent.create(kpBot3.privkey, kpBot3.pubkey, 1, floodText, emptyList(), 1_700_000_006L)
        DeterministicSpamFilter.evaluate(copy1, seenContentAuthors = seen)
        DeterministicSpamFilter.evaluate(copy2, seenContentAuthors = seen)
        assertTrue(DeterministicSpamFilter.evaluate(copy3, seenContentAuthors = seen).isSpam)

        // AUD-09 negative control: copy-paste author set is capped at 3 even under massive Sybil rotation
        val sybilSeen = ConcurrentHashMap<String, MutableSet<String>>()
        for (i in 1..20) {
            val k = Keys.generate()
            val ev = NostrEvent.create(k.privkey, k.pubkey, 1, floodText, emptyList(), 1_700_000_010L + i)
            DeterministicSpamFilter.evaluate(ev, seenContentAuthors = sybilSeen)
        }
        assertEquals(3, sybilSeen.values.single().size)

        // Direct follows are NEVER flagged
        assertFalse(
            DeterministicSpamFilter.evaluate(
                event = homoglyph,
                isFollowing = { it == botHex }
            ).isSpam
        )
    }

    @Test
    fun option1_unfollowedAuthorCappedAt2WhileFollowsStayUncapped() {
        val kpMe = Keys.generate()
        val kpFollow = Keys.generate()
        val kpStranger = Keys.generate()
        val meHex = kpMe.pubkey.toHex()
        val followHex = kpFollow.pubkey.toHex()

        val contactRepo = ContactRepository(app, meHex).apply { clear(true) }
        val followListEvent = NostrEvent.create(
            kpMe.privkey,
            kpMe.pubkey,
            3,
            "",
            listOf(listOf("p", followHex)),
            1_700_000_000L
        )
        contactRepo.updateFromEvent(followListEvent)

        val eventRepo = EventRepository().apply {
            currentUserPubkey = meHex
            this.contactRepo = contactRepo
            this.safetyPrefs = SafetyPreferences(app, meHex)
        }

        // Stranger posts 4 notes -> capped to 2 in relay feed AND main feed.
        for (i in 1..4) {
            val ev = NostrEvent.create(kpStranger.privkey, kpStranger.pubkey, 1, "Note $i", emptyList(), 1_700_000_000L + i)
            eventRepo.addRelayFeedEvent(ev)
        }
        assertEquals(2, eventRepo.relayFeedSnapshot().count { it.pubkey == kpStranger.pubkey.toHex() })

        // Followed author posts 4 notes -> all 4 allowed.
        for (i in 1..4) {
            val ev = NostrEvent.create(kpFollow.privkey, kpFollow.pubkey, 1, "Follow note $i", emptyList(), 1_700_000_100L + i)
            eventRepo.addRelayFeedEvent(ev)
        }
        assertEquals(4, eventRepo.relayFeedSnapshot().count { it.pubkey == followHex })
    }

    // ── Scheduled Posts + "Missed its window" expiry (AUD-02, AUD-03, AUD-06) ──

    @Test
    fun scheduledPostPastExpiryMovesToMissedWindowAndNeverPublishes() = withMockedEncryptedPrefs { runBlocking {
        val kp = Keys.generate()
        val kpOther = Keys.generate()
        val meHex = kp.pubkey.toHex()
        var nowSec = 1_700_000_000L
        val repo = ScheduledPostRepository(app, meHex, clockSec = { nowSec })
        repo.clear(clearPersisted = true)
        repo.reload(meHex)

        val scheduledAt = nowSec + 300L
        val expiresAt = nowSec + 600L
        val signed = NostrEvent.create(kp.privkey, kp.pubkey, 1, "Going live in 5", emptyList(), scheduledAt)

        repo.add(
            ScheduledPost(
                id = signed.id,
                content = "Going live in 5",
                signedEventJson = signed.toJson(),
                scheduledAtSec = scheduledAt,
                expiresAtSec = expiresAt
            )
        )

        // AUD-02: transiently offline inside window keeps post SCHEDULED (RETRY_LATER), never deletes it.
        nowSec = scheduledAt + 10L
        val offlineCount = repo.processDuePosts(publishEvent = { ScheduledPublishOutcome.RETRY_LATER })
        assertEquals(0, offlineCount)
        assertEquals(ScheduledPostStatus.SCHEDULED, repo.posts.value.single().status)

        // Phone comes back online at 12:20 (past expiresAt) -> must NOT publish; mark MISSED_WINDOW.
        nowSec = expiresAt + 900L
        var publishedCalls = 0
        val count = repo.processDuePosts(publishEvent = { publishedCalls++; ScheduledPublishOutcome.SENT })
        assertEquals(0, count)
        assertEquals(0, publishedCalls)
        assertEquals(ScheduledPostStatus.MISSED_WINDOW, repo.posts.value.single().status)

        // AUD-03: an event signed by another account is never dispatched for activePubkey.
        val foreignEvent = NostrEvent.create(kpOther.privkey, kpOther.pubkey, 1, "Foreign account note", emptyList(), nowSec - 5L)
        repo.add(
            ScheduledPost(
                id = foreignEvent.id,
                content = "Foreign account note",
                signedEventJson = foreignEvent.toJson(),
                scheduledAtSec = nowSec - 5L,
                expiresAtSec = nowSec + 300L
            )
        )
        val foreignSent = repo.processDuePosts(publishEvent = { publishedCalls++; ScheduledPublishOutcome.SENT })
        assertEquals(0, foreignSent)
        assertEquals(0, publishedCalls)

        // A post still inside its window signed by activePubkey DOES publish and gets removed.
        val signed2 = NostrEvent.create(kp.privkey, kp.pubkey, 1, "On time", emptyList(), nowSec - 10L)
        repo.add(
            ScheduledPost(
                id = signed2.id,
                content = "On time",
                signedEventJson = signed2.toJson(),
                scheduledAtSec = nowSec - 10L,
                expiresAtSec = nowSec + 300L
            )
        )
        val published2 = repo.processDuePosts(publishEvent = { publishedCalls++; ScheduledPublishOutcome.SENT })
        assertEquals(1, published2)
        assertEquals(1, publishedCalls)
        assertTrue(repo.posts.value.none { it.id == signed2.id })

        // AUD-06: clear(clearPersisted = true) wipes persisted storage across repository recreation.
        repo.clear(clearPersisted = true)
        val freshRepo = ScheduledPostRepository(app, meHex, clockSec = { nowSec })
        assertTrue(freshRepo.posts.value.isEmpty())
    } }

    @Test
    fun aud07_blossomRejectsEmbeddedUserinfoInServerListAndListBlobs() = withMockedEncryptedPrefs { runBlocking {
        val kp = Keys.generate()
        val ev = NostrEvent.create(
            kp.privkey,
            kp.pubkey,
            com.wisp.app.nostr.Blossom.KIND_SERVER_LIST,
            "",
            listOf(
                listOf("server", "https://user:pass@blossom.example"),
                listOf("server", "https://clean.example")
            )
        )
        assertEquals(listOf("https://clean.example/"), com.wisp.app.nostr.Blossom.parseServerList(ev))

        val repo = BlossomRepository(app, kp.pubkey.toHex())
        val threw = runCatching {
            repo.listBlobs("https://user:pass@blossom.example", kp.pubkey.toHex())
        }.isFailure
        assertTrue(threw)
    } }

    // ── Chat Blossom URI parsing, Animated Pepe Emotes, Napplets, Favorites ──

    @Test
    fun blossomUriWithoutExtensionRendersAsMediaAndPepeEmotesAndArcadeExist() {
        val hash = "a".repeat(64)
        val segments = parseContent("Look at this blossom:$hash?xs=blossom.primal.net")
        assertTrue(segments.any { it is ContentSegment.ImageSegment })

        val emojiRepo = CustomEmojiRepository(app, "test_pepe_pk")
        emojiRepo.resolveEmojis()
        assertEquals(7, CustomEmojiRepository.BUILTIN_ANIMATED_PEPE_EMOTES.size)
        assertEquals("https://firewisp.de/emotes/standard/PepeLaugh.webp", emojiRepo.resolvedEmojis.value["pepelaugh"])
        assertEquals("https://firewisp.de/emotes/webp/maxi.webp", emojiRepo.resolvedEmojis.value["fw_maxi"])

        assertEquals(16, FireWispNappletCatalog.games.size)
        assertTrue(FireWispNappletCatalog.games.all { it.naddr.startsWith("naddr1") && it.playerUrl.startsWith("https://") })
        assertTrue(
            FireWispNappletCatalog.games
                .filter { it.badgeLabel == "NAPPLET" }
                .all { it.playerUrl.startsWith("https://napplets.firewisp.de/play/?naddr=naddr1") }
        )

        assertTrue(ForYouSource.FAVORITES in ForYouSource.entries)
    }
}
