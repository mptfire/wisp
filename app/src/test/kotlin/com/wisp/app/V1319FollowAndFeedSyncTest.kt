package com.wisp.app

import android.app.Application
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.Keys
import com.wisp.app.nostr.LocalSigner
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.QueryRelaysResult
import com.wisp.app.relay.RelayEvent
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.WalletProvider
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.CustomEmojiRepository
import com.wisp.app.repo.DeletedEventsRepository
import com.wisp.app.repo.DmRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.FollowSyncGuard
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.MuteRepository
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.PinRepository
import com.wisp.app.repo.PowPreferences
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.repo.ZapSender
import com.wisp.app.viewmodel.FeedType
import com.wisp.app.viewmodel.MAX_EXTENDED_FEED_AUTHORS
import com.wisp.app.viewmodel.SocialActionManager
import com.wisp.app.viewmodel.computeFeedSinceTimestamp
import com.wisp.app.viewmodel.selectFeedSubscriptionAuthors
import com.wisp.app.viewmodel.selectFollowSafetyNetRelays
import com.wisp.app.relay.OutboxRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1319FollowAndFeedSyncTest {

    private fun hexPk(seed: Int): String = seed.toString(16).padStart(64, '0')

    @Test
    fun followSyncGuardPicksNewestVerifiedEventNotStaleFirstResponder() {
        val kp = Keys.generate()
        val pkHex = kp.pubkey.toHex()

        val stale = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 3,
            content = "",
            tags = (1..20).map { listOf("p", hexPk(it)) },
            createdAt = 1_795_000_000L
        )
        val newest = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 3,
            content = "{\"wss://relay.example.invalid\":{\"read\":true}}",
            tags = (1..40).map { listOf("p", hexPk(it)) },
            createdAt = 1_798_466_074L
        )
        val sameTsLarger = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 3,
            content = "",
            tags = (1..41).map { listOf("p", hexPk(it)) },
            createdAt = 1_798_466_074L
        )

        // Stale arrives first, newest second -> must pick newest
        val picked = FollowSyncGuard.pickNewestFollowEvent(listOf(stale, newest), pkHex)
        assertNotNull(picked)
        assertEquals(newest.id, picked!!.id)

        // Equal created_at tie-breaks toward larger follow list
        val tiePicked = FollowSyncGuard.pickNewestFollowEvent(listOf(newest, sameTsLarger), pkHex)
        assertEquals(sameTsLarger.id, tiePicked!!.id)

        // Shrink guard blocks sudden >=25% and >=5 drop, allows normal single unfollow
        assertFalse(FollowSyncGuard.isUnsafeShrink(baselineCount = 970, nextCount = 969))
        assertTrue(FollowSyncGuard.isUnsafeShrink(baselineCount = 970, nextCount = 700))
        assertFalse(FollowSyncGuard.isUnsafeShrink(baselineCount = 8, nextCount = 1))

        // Monotonic created_at advances past future-skewed base timestamps
        assertEquals(1_800_000_001L, FollowSyncGuard.nextCreatedAt(1_800_000_000L, nowSeconds = 1_799_000_000L))
    }

    @Test
    fun toggleFollowSyncsRemoteNewestKind3BeforePublishingAndNeverClobbersWebFollows() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val kp = Keys.generate()
        val myPubkey = kp.pubkey.toHex()
        val signer = LocalSigner(kp.privkey, kp.pubkey)

        val contactRepo = ContactRepository(app, myPubkey)
        contactRepo.clear(clearPersisted = true)

        // Local cache is stale (2 follows, ts=1000)
        val staleLocal = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 3,
            content = "",
            tags = listOf(listOf("p", hexPk(1)), listOf("p", hexPk(2))),
            createdAt = 1_798_400_000L
        )
        contactRepo.updateFromEvent(staleLocal)

        // Remote relays hold: stale relay (ts=1000, 2 follows) AND newer web follow (ts=2000, 3 follows + preserved content)
        val webAddedPk = hexPk(3)
        val remoteNewer = NostrEvent.create(
            privkey = kp.privkey,
            pubkey = kp.pubkey,
            kind = 3,
            content = "{\"wss://relay.example.invalid\":{\"read\":true}}",
            tags = listOf(listOf("p", hexPk(1)), listOf("p", hexPk(2)), listOf("p", webAddedPk)),
            createdAt = 1_798_466_074L
        )

        val relayPool = Mockito.mock(RelayPool::class.java)
        Mockito.`when`(relayPool.getReadRelayUrls()).thenReturn(listOf("wss://stale.invalid", "wss://fresh.invalid"))
        Mockito.`when`(relayPool.getWriteRelayUrls()).thenReturn(listOf("wss://fresh.invalid"))

        val publishedFrames = mutableListOf<String>()
        Mockito.`when`(relayPool.sendToWriteRelays(Mockito.anyString(), Mockito.anyBoolean())).thenAnswer { inv ->
            publishedFrames.add(inv.getArgument(0))
            1
        }
        Mockito.doAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            val cb = inv.arguments[5] as (suspend (RelayEvent) -> Unit)
            runBlocking {
                // Deliberately deliver stale relay first, newer relay second
                cb(RelayEvent(staleLocal, "wss://stale.invalid", "sync"))
                cb(RelayEvent(remoteNewer, "wss://fresh.invalid", "sync"))
            }
            QueryRelaysResult(2, 2, 2, 2, 0)
        }.`when`(relayPool).queryRelays(
            Mockito.anyList(),
            Mockito.anyString(),
            Mockito.anyList(),
            Mockito.anyLong(),
            Mockito.anyBoolean(),
            anyRelayCallback()
        )

        val errors = mutableListOf<String>()
        val manager = SocialActionManager(
            relayPool = relayPool,
            eventRepo = Mockito.mock(EventRepository::class.java),
            contactRepo = contactRepo,
            muteRepo = Mockito.mock(MuteRepository::class.java),
            notifRepo = Mockito.mock(NotificationRepository::class.java),
            dmRepo = Mockito.mock(DmRepository::class.java),
            pinRepo = Mockito.mock(PinRepository::class.java),
            deletedEventsRepo = Mockito.mock(DeletedEventsRepository::class.java),
            getWalletProvider = { Mockito.mock(WalletProvider::class.java) },
            relayListRepo = Mockito.mock(RelayListRepository::class.java),
            customEmojiRepo = Mockito.mock(CustomEmojiRepository::class.java),
            outboxRouter = Mockito.mock(OutboxRouter::class.java),
            zapSender = Mockito.mock(ZapSender::class.java),
            interfacePrefs = Mockito.mock(InterfacePreferences::class.java),
            powPrefs = Mockito.mock(PowPreferences::class.java),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            getSigner = { signer },
            getUserPubkey = { myPubkey },
            onError = { errors.add(it) }
        )

        val mobileNewPk = hexPk(4)
        manager.toggleFollow(mobileNewPk)

        assertTrue("Unexpected errors: $errors", errors.isEmpty())
        assertEquals("Expected exactly 1 published kind:3 frame", 1, publishedFrames.size)

        val eventObj = Json.parseToJsonElement(publishedFrames.single()).jsonArray[1].jsonObject
        val publishedPs = eventObj["tags"]!!.jsonArray
            .filter { it.jsonArray[0].jsonPrimitive.content == "p" }
            .map { it.jsonArray[1].jsonPrimitive.content }
            .toSet()

        assertEquals(setOf(hexPk(1), hexPk(2), webAddedPk, mobileNewPk), publishedPs)
        assertEquals(remoteNewer.content, eventObj["content"]!!.jsonPrimitive.content)
        assertTrue(eventObj["created_at"]!!.jsonPrimitive.content.toLong() > remoteNewer.created_at)
        assertTrue(contactRepo.isFollowing(webAddedPk))
        assertTrue(contactRepo.isFollowing(mobileNewPk))
    }

    @Test
    fun feedCompletenessHelpersSeparateFirstDegreeFollowsWidenOverlapAndDropMetadataOnlyRelays() {
        val myPk = hexPk(999)
        val firstDegree = (1..970).map { hexPk(it) }
        val extended = (1000..4500).map { hexPk(it) }.toSet()

        // FOLLOWS and FOR_YOU must only query self + 1st-degree follows (never bloat with 3500 2nd-degree pubkeys)
        val followsAuthors = selectFeedSubscriptionAuthors(FeedType.FOLLOWS, myPk, firstDegree, extended)
        val forYouAuthors = selectFeedSubscriptionAuthors(FeedType.FOR_YOU, myPk, firstDegree, extended)
        assertEquals(971, followsAuthors.size)
        assertEquals(971, forYouAuthors.size)
        assertFalse(followsAuthors.contains(hexPk(2000)))

        // EXTENDED_FOLLOWS includes all 1st-degree follows plus capped 2nd-degree pubkeys
        val extAuthors = selectFeedSubscriptionAuthors(FeedType.EXTENDED_FOLLOWS, myPk, firstDegree, extended)
        assertEquals(971 + MAX_EXTENDED_FEED_AUTHORS, extAuthors.size)
        assertTrue(extAuthors.containsAll(firstDegree))

        // Catch-up overlap of 2h prevents premature partial-EOSE holes (e.g. 8-minute older note from slower relay)
        val now = 1_798_470_000L
        val savedFeedTs = now - 60L // fast relay delivered a newer note 1 min ago
        val slowerRelayNoteTs = savedFeedTs - 8 * 60L // slower relay note from 8 min earlier
        val sinceWith2hOverlap = computeFeedSinceTimestamp(
            nowSeconds = now,
            defaultWindowSeconds = 86_400L,
            savedFeedTs = savedFeedTs,
            hasCachedEvents = true,
            overlapSeconds = 2 * 3600L
        )
        assertTrue("2h catch-up overlap must include note 8m older than savedFeedTs", sinceWith2hOverlap <= slowerRelayNoteTs)

        // Safety-net relays prioritize user's own general read relays and strip metadata-only relays
        val safetyNet = selectFollowSafetyNetRelays(
            userReadRelays = listOf("wss://relay.firewisp.de/", "wss://purplepag.es", "wss://relay.primal.net", "wss://relay.ditto.pub"),
            userSearchRelays = listOf("wss://search.brainstorm.world"),
            defaultIndexers = listOf("wss://indexer.coracle.social", "wss://relay.snort.social", "wss://relay.damus.io"),
            excludedUrls = setOf("wss://relay.damus.io")
        )
        assertFalse("purplepag.es must not be used for kind:1 safety net", safetyNet.contains("wss://purplepag.es"))
        assertFalse("indexer.coracle.social must not be used for kind:1 safety net", safetyNet.contains("wss://indexer.coracle.social"))
        assertFalse("blocked/bad relay must be excluded", safetyNet.contains("wss://relay.damus.io"))
        assertEquals("wss://relay.firewisp.de", safetyNet[0])
        assertTrue(safetyNet.contains("wss://relay.primal.net"))
        assertTrue(safetyNet.contains("wss://relay.ditto.pub"))
    }

    @Test
    fun recipientDmDeliveryRelayNeverPromptsForNip42Auth() {
        // Untrusted recipient DM delivery relay (not in groupRelayAuthTargets) -> needsApproval=false -> IGNORE
        assertEquals(
            com.wisp.app.relay.AuthChallengeDecision.IGNORE,
            com.wisp.app.relay.RelayAuthPolicy.decideAuthChallengeAction(
                trusted = false,
                relayAuthConfigured = true,
                userApproved = false,
                needsApproval = false,
                paymentRequired = false
            )
        )
        // Own DM inbox relay (trusted=true) still auto-authenticates silently without prompting
        assertEquals(
            com.wisp.app.relay.AuthChallengeDecision.AUTO_AUTH,
            com.wisp.app.relay.RelayAuthPolicy.decideAuthChallengeAction(
                trusted = true,
                relayAuthConfigured = true,
                userApproved = false,
                needsApproval = false,
                paymentRequired = false
            )
        )
    }

    @Test
    fun mediaSettingsAutoLoadsVideosMutedByDefaultAndDisablesUnderDataSaverOrPip() {
        val base = com.wisp.app.ui.component.MediaSettings(
            autoLoadMedia = true,
            videoAutoPlay = true,
            linkPreviewsEnabled = true
        )
        val normal = base.effectiveFor(mobileDataSaving = false, pipActive = false)
        assertTrue(normal.autoLoadMedia)
        assertTrue(normal.videoAutoPlay)
        assertTrue(normal.linkPreviewsEnabled)
        assertFalse(normal.mobileDataSaving)

        val metered = base.effectiveFor(mobileDataSaving = true, pipActive = false)
        assertFalse(metered.autoLoadMedia)
        assertFalse(metered.videoAutoPlay)
        assertFalse(metered.linkPreviewsEnabled)
        assertTrue(metered.mobileDataSaving)

        val pip = base.effectiveFor(mobileDataSaving = false, pipActive = true)
        assertTrue(pip.autoLoadMedia)
        assertFalse(pip.videoAutoPlay)
    }

    @Test
    fun navigationRoutesHandleSlashesEmptyAndSpecialCharsInDTags() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val navController = NavHostController(app).apply {
            navigatorProvider.addNavigator(ComposeNavigator())
            graph = createGraph(startDestination = Routes.FEED) {
                composable(Routes.FEED) {}
                composable(
                    Routes.LIST_DETAIL,
                    arguments = listOf(
                        navArgument("pubkey") { type = NavType.StringType },
                        navArgument("dTag") { type = NavType.StringType; defaultValue = "" }
                    )
                ) {}
                composable(
                    Routes.BOOKMARK_SET_DETAIL,
                    arguments = listOf(
                        navArgument("pubkey") { type = NavType.StringType },
                        navArgument("dTag") { type = NavType.StringType; defaultValue = "" }
                    )
                ) {}
                composable(
                    Routes.ARTICLE,
                    arguments = listOf(
                        navArgument("kind") { type = NavType.IntType },
                        navArgument("author") { type = NavType.StringType },
                        navArgument("dTag") { type = NavType.StringType; defaultValue = "" }
                    )
                ) {}
                composable(
                    Routes.LIVE_STREAM,
                    arguments = listOf(
                        navArgument("hostPubkey") { type = NavType.StringType },
                        navArgument("dTag") { type = NavType.StringType; defaultValue = "" },
                        navArgument("relayHint") { type = NavType.StringType; nullable = true; defaultValue = null }
                    )
                ) {}
            }
        }

        val owner = hexPk(101)
        val peer = hexPk(202)
        val hostileDTags = listOf(
            "chats/$peer/lastOpened",
            "",
            "2026/12/article?foo=1&bar=2#frag%25+plus space",
            "🔥 Favorites & Friends"
        )

        for (dTag in hostileDTags) {
            navController.navigate(Routes.listDetail(owner, dTag))
            assertEquals(owner, navController.currentBackStackEntry?.arguments?.getString("pubkey"))
            assertEquals(dTag, navController.currentBackStackEntry?.arguments?.getString("dTag"))

            navController.navigate(Routes.bookmarkSetDetail(owner, dTag))
            assertEquals(owner, navController.currentBackStackEntry?.arguments?.getString("pubkey"))
            assertEquals(dTag, navController.currentBackStackEntry?.arguments?.getString("dTag"))

            navController.navigate(Routes.article(30023, owner, dTag))
            assertEquals(30023, navController.currentBackStackEntry?.arguments?.getInt("kind"))
            assertEquals(owner, navController.currentBackStackEntry?.arguments?.getString("author"))
            assertEquals(dTag, navController.currentBackStackEntry?.arguments?.getString("dTag"))

            val hint = "wss://relay.example.invalid/live"
            navController.navigate(Routes.liveStream(owner, dTag, hint))
            assertEquals(owner, navController.currentBackStackEntry?.arguments?.getString("hostPubkey"))
            assertEquals(dTag, navController.currentBackStackEntry?.arguments?.getString("dTag"))
            assertEquals(hint, navController.currentBackStackEntry?.arguments?.getString("relayHint"))

            navController.navigate(Routes.liveStream(owner, dTag, null))
            assertEquals(dTag, navController.currentBackStackEntry?.arguments?.getString("dTag"))
            assertEquals(null, navController.currentBackStackEntry?.arguments?.getString("relayHint"))
        }
    }

    private fun anyRelayCallback(): suspend (RelayEvent) -> Unit {
        Mockito.any<suspend (RelayEvent) -> Unit>()
        return {}
    }
}
