package com.wisp.app.viewmodel

import com.wisp.app.nostr.NostrEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ForYouSupplementFilterTest {

    private fun note(
        id: String = "a".repeat(64),
        pubkey: String = "b".repeat(64),
        tags: List<List<String>> = emptyList(),
        content: String = "hello world"
    ) = NostrEvent(
        id = id,
        pubkey = pubkey,
        created_at = 1_700_000_000L,
        kind = 1,
        tags = tags,
        content = content,
        sig = "00".repeat(64)
    )

    @Test
    fun `rejects out-of-WoT stranger when cached network exists even if wotFilterEnabled is false`() {
        val count = AtomicInteger(0)
        val accepted = FeedSubscriptionManager.shouldAcceptForYouSupplement(
            ev = note(),
            isOwnOrFollow = false,
            hasWotCache = true,
            inQualifiedWot = false,
            isBlockedOrMuted = false,
            isWotFiltered = false,
            isSpamFiltered = { false },
            incrementNonFollowAuthorCount = { count.incrementAndGet() }
        )
        assertFalse(accepted)
    }

    @Test
    fun `accepts qualified WoT note up to two per author then drops third`() {
        val count = AtomicInteger(0)
        fun eval(): Boolean = FeedSubscriptionManager.shouldAcceptForYouSupplement(
            ev = note(),
            isOwnOrFollow = false,
            hasWotCache = true,
            inQualifiedWot = true,
            isBlockedOrMuted = false,
            isWotFiltered = false,
            isSpamFiltered = { false },
            incrementNonFollowAuthorCount = { count.incrementAndGet() }
        )
        assertTrue(eval())
        assertTrue(eval())
        assertFalse(eval())
    }

    @Test
    fun `rejects replies, muted or blocked events, and high-tag bots even in WoT`() {
        val reply = note(tags = listOf(listOf("e", "1".repeat(64), "", "root")))
        assertFalse(
            FeedSubscriptionManager.shouldAcceptForYouSupplement(
                ev = reply,
                isOwnOrFollow = true,
                hasWotCache = true,
                inQualifiedWot = true,
                isBlockedOrMuted = false,
                isWotFiltered = false,
                isSpamFiltered = { false },
                incrementNonFollowAuthorCount = { 1 }
            )
        )

        assertFalse(
            FeedSubscriptionManager.shouldAcceptForYouSupplement(
                ev = note(),
                isOwnOrFollow = false,
                hasWotCache = true,
                inQualifiedWot = true,
                isBlockedOrMuted = true,
                isWotFiltered = false,
                isSpamFiltered = { false },
                incrementNonFollowAuthorCount = { 1 }
            )
        )

        val sixTags = (1..6).map { listOf("t", "tag$it") }
        assertFalse(
            FeedSubscriptionManager.shouldAcceptForYouSupplement(
                ev = note(tags = sixTags),
                isOwnOrFollow = false,
                hasWotCache = true,
                inQualifiedWot = true,
                isBlockedOrMuted = false,
                isWotFiltered = false,
                isSpamFiltered = { false },
                incrementNonFollowAuthorCount = { 1 }
            )
        )
    }

    @Test
    fun `without WoT cache, rejects notes with more than three tags or NSpam score at 0_45f`() {
        val fourTags = (1..4).map { listOf("t", "tag$it") }
        assertFalse(
            FeedSubscriptionManager.shouldAcceptForYouSupplement(
                ev = note(tags = fourTags),
                isOwnOrFollow = false,
                hasWotCache = false,
                inQualifiedWot = false,
                isBlockedOrMuted = false,
                isWotFiltered = false,
                isSpamFiltered = { false },
                incrementNonFollowAuthorCount = { 1 }
            )
        )

        var seenThreshold = -1f
        assertFalse(
            FeedSubscriptionManager.shouldAcceptForYouSupplement(
                ev = note(),
                isOwnOrFollow = false,
                hasWotCache = false,
                inQualifiedWot = false,
                isBlockedOrMuted = false,
                isWotFiltered = false,
                isSpamFiltered = { threshold -> seenThreshold = threshold; true },
                incrementNonFollowAuthorCount = { 1 }
            )
        )
        assertTrue(seenThreshold == 0.45f)
    }
}
