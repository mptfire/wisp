package com.wisp.app.viewmodel

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wisp.app.nostr.FlatNotificationItem
import com.wisp.app.nostr.Nip46
import com.wisp.app.nostr.Nip46Signer
import com.wisp.app.nostr.NotificationType
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.LocaleRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class V1314UiAndSettingsTest {

    @Test
    fun notificationFeedStyleDefaultsToCompact() {
        assertEquals(
            InterfacePreferences.NotificationFeedStyle.COMPACT,
            InterfacePreferences.NotificationFeedStyle.fromKey(null)
        )
        assertEquals(
            InterfacePreferences.NotificationFeedStyle.EXPANDED,
            InterfacePreferences.NotificationFeedStyle.fromKey("expanded")
        )
    }

    @Test
    fun computeSummaryForItemsFiltersByTimeframeAndIncludesDmsAndZaps() {
        val now = 2_000_000_000L
        val items = listOf(
            FlatNotificationItem(
                id = "n1",
                type = NotificationType.ZAP,
                actorPubkey = "a1",
                referencedEventId = "e1",
                timestamp = now - 3_600L, // within 24h
                zapSats = 210L
            ),
            FlatNotificationItem(
                id = "n2",
                type = NotificationType.DM,
                actorPubkey = "a2",
                referencedEventId = "e2",
                timestamp = now - 7_200L // within 24h
            ),
            FlatNotificationItem(
                id = "n3",
                type = NotificationType.REPLY,
                actorPubkey = "a3",
                referencedEventId = "e3",
                timestamp = now - 3L * 86_400L // within 7d, outside 24h
            ),
            FlatNotificationItem(
                id = "n4",
                type = NotificationType.REACTION,
                actorPubkey = "a4",
                referencedEventId = "e4",
                timestamp = now - 20L * 86_400L // within 30d, outside 7d
            ),
            FlatNotificationItem(
                id = "n5",
                type = NotificationType.MENTION,
                actorPubkey = "a5",
                referencedEventId = "e5",
                timestamp = now - 45L * 86_400L // only in ALL
            )
        )

        val h24 = NotificationsViewModel.computeSummaryForItems(items, NotificationTimeframe.H24, now)
        assertEquals(1, h24.zapCount)
        assertEquals(210L, h24.zapSats)
        assertEquals(1, h24.dmCount)
        assertEquals(0, h24.replyCount)

        val d7 = NotificationsViewModel.computeSummaryForItems(items, NotificationTimeframe.D7, now)
        assertEquals(1, d7.zapCount)
        assertEquals(1, d7.dmCount)
        assertEquals(1, d7.replyCount)
        assertEquals(0, d7.reactionCount)

        val d30 = NotificationsViewModel.computeSummaryForItems(items, NotificationTimeframe.D30, now)
        assertEquals(1, d30.reactionCount)
        assertEquals(0, d30.mentionCount)

        val all = NotificationsViewModel.computeSummaryForItems(items, NotificationTimeframe.ALL, now)
        assertEquals(1, all.zapCount)
        assertEquals(210L, all.zapSats)
        assertEquals(1, all.dmCount)
        assertEquals(1, all.replyCount)
        assertEquals(1, all.reactionCount)
        assertEquals(1, all.mentionCount)
    }

    @Test
    fun computeChartBucketsProducesExpectedBinsForH24AndD7() {
        val now = 2_000_000_000L
        val items = listOf(
            FlatNotificationItem(
                id = "z1",
                type = NotificationType.ZAP,
                actorPubkey = "a1",
                referencedEventId = "e1",
                timestamp = now - 1_000L,
                zapSats = 100L
            ),
            FlatNotificationItem(
                id = "z2",
                type = NotificationType.PROFILE_ZAP,
                actorPubkey = "a2",
                referencedEventId = "e2",
                timestamp = now - 300L,
                zapSats = 50L
            ),
            FlatNotificationItem(
                id = "r1",
                type = NotificationType.REPLY,
                actorPubkey = "a3",
                referencedEventId = "e3",
                timestamp = now - 2L * 86_400L
            )
        )

        val zapBuckets = NotificationsViewModel.computeChartBuckets(
            items = items,
            filter = NotificationFilter.ZAPS,
            timeframe = NotificationTimeframe.H24,
            nowSec = now
        )
        assertEquals(12, zapBuckets.size)
        assertEquals(150L, zapBuckets.sumOf { it.value })

        val replyBuckets = NotificationsViewModel.computeChartBuckets(
            items = items,
            filter = NotificationFilter.REPLIES,
            timeframe = NotificationTimeframe.D7,
            nowSec = now
        )
        assertEquals(7, replyBuckets.size)
        assertEquals(1L, replyBuckets.sumOf { it.value })
    }

    @Test
    fun localeRepositorySupportsRomanianWithoutMutatingBaseConfiguration() {
        assertTrue(LocaleRepository.supportedLanguages.any { it.code == "ro" && it.displayName == "Română" })
        assertEquals("Română", LocaleRepository.getLanguageDisplayName("ro"))

        val baseContext: Context = ApplicationProvider.getApplicationContext()
        val beforeLocales = baseContext.resources.configuration.locales.toLanguageTags()
        val wrapped = LocaleRepository.wrapContext(baseContext, "ro")
        val wrappedTags = wrapped.resources.configuration.locales.toLanguageTags()
        val afterLocales = baseContext.resources.configuration.locales.toLanguageTags()

        assertTrue(wrappedTags.startsWith("ro"))
        assertEquals(beforeLocales, afterLocales)
        assertNotEquals(beforeLocales, wrappedTags)
    }

    @Test
    fun nip46SignerStatusFlowReportsInitialRelayCounts() {
        val relays = listOf("wss://relay.example.com", "wss://bunker.example.com")
        val session = Nip46.BunkerSession(
            userPubkeyHex = "0".repeat(64),
            remoteSignerPubkeyHex = "1".repeat(64),
            clientPrivkeyHex = "2".repeat(64),
            relays = relays,
            useNip04 = false
        )
        val signer = Nip46Signer(session)
        try {
            val status = signer.statusFlow.value
            assertEquals(0, status.connectedRelays)
            assertEquals(2, status.totalRelays)
            assertEquals(relays, status.relayUrls)
            assertNull(status.lastPingOk)
        } finally {
            signer.disconnect()
        }
    }

    @Test
    fun filterByAudienceScopesNotificationsAcrossHomeFollowsExtendedAndList() {
        val selfPk = "self"
        val items = listOf(
            FlatNotificationItem("n1", NotificationType.REPLY, "follow_1", "e1", 100L),
            FlatNotificationItem("n2", NotificationType.ZAP, "ext_1", "e2", 101L, zapSats = 50L),
            FlatNotificationItem("n3", NotificationType.REACTION, "stranger_1", "e3", 102L),
            FlatNotificationItem("n4", NotificationType.DM, selfPk, "e4", 103L)
        )
        val isFollowing: (String) -> Boolean = { it == "follow_1" }
        val isInExtended: (String) -> Boolean = { it == "ext_1" }

        assertEquals(
            listOf("n1", "n2", "n3", "n4"),
            NotificationsViewModel.filterByAudience(
                items, NotificationAudienceFilter.HOME, isFollowing, isInExtended, emptySet(), selfPk
            ).map { it.id }
        )
        assertEquals(
            listOf("n1", "n4"),
            NotificationsViewModel.filterByAudience(
                items, NotificationAudienceFilter.FOLLOWS, isFollowing, isInExtended, emptySet(), selfPk
            ).map { it.id }
        )
        assertEquals(
            listOf("n1", "n2", "n4"),
            NotificationsViewModel.filterByAudience(
                items, NotificationAudienceFilter.EXTENDED, isFollowing, isInExtended, emptySet(), selfPk
            ).map { it.id }
        )
        assertEquals(
            listOf("n2", "n3"),
            NotificationsViewModel.filterByAudience(
                items, NotificationAudienceFilter.LIST, isFollowing, isInExtended, setOf("ext_1", "stranger_1"), selfPk
            ).map { it.id }
        )
        assertEquals(
            emptyList<String>(),
            NotificationsViewModel.filterByAudience(
                items, NotificationAudienceFilter.LIST, isFollowing, isInExtended, emptySet(), selfPk
            ).map { it.id }
        )
    }
}
