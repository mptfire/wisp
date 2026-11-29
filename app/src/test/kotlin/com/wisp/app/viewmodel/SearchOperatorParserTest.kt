package com.wisp.app.viewmodel

import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchOperatorParserTest {

    private val aliceHex = "a".repeat(64)
    private val bobHex = "b".repeat(64)
    private val nowSec = 1_750_000_000L

    private fun event(
        id: String = "e".repeat(64),
        pubkey: String = aliceHex,
        createdAt: Long = nowSec - 60,
        kind: Int = 1,
        tags: List<List<String>> = emptyList(),
        content: String = ""
    ) = NostrEvent(
        id = id,
        pubkey = pubkey,
        created_at = createdAt,
        kind = kind,
        tags = tags,
        content = content,
        sig = "0".repeat(128)
    )

    @Test
    fun parseOperatorsAndPhrases() {
        val npubAlice = Nip19.npubEncode(aliceHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val parsed = SearchOperatorParser.parse(
            "bitcoin \"lightning network\" -scam -\"free sats\" #Nostr from:$npubAlice from:@fiatjaf kind:article since:2026-01-01 until:2026-02-01",
            nowEpochSec = nowSec
        )

        assertEquals(listOf("bitcoin"), parsed.textTerms)
        assertEquals(listOf("lightning network"), parsed.quotedPhrases)
        assertEquals(listOf("scam", "free sats"), parsed.excludedTerms)
        assertEquals(listOf("nostr"), parsed.hashtags)
        assertEquals(listOf(aliceHex), parsed.fromAuthors)
        assertEquals(listOf("fiatjaf"), parsed.fromHandles)
        assertEquals(setOf(30023), parsed.kinds)
        assertTrue(parsed.since != null && parsed.until != null && parsed.since!! < parsed.until!!)
    }

    @Test
    fun parseRelativeSinceAndKindAliases() {
        val parsed = SearchOperatorParser.parse(
            "kind:reply kind:30311 since:7d until:24h gm",
            nowEpochSec = nowSec
        )
        assertTrue(parsed.onlyReplies)
        assertTrue(1 in parsed.kinds)
        assertTrue(Nip53.KIND_LIVE_ACTIVITY in parsed.kinds)
        assertEquals(nowSec - 7L * 86_400L, parsed.since)
        assertEquals(nowSec - 24L * 3600L, parsed.until)
        assertEquals(listOf("gm"), parsed.textTerms)
    }

    @Test
    fun buildNip50SearchStringRespectsBrainstormObserver() {
        val textQuery = SearchOperatorParser.parse("nostr \"zap stream\"")
        assertEquals("nostr \"zap stream\"", SearchOperatorParser.buildNip50SearchString(textQuery))
        assertEquals(
            "nostr \"zap stream\" observer:$aliceHex",
            SearchOperatorParser.buildNip50SearchString(textQuery, brainstormObserverPubkey = aliceHex.uppercase())
        )
        assertEquals(
            "nostr \"zap stream\" include:spam",
            SearchOperatorParser.buildNip50SearchString(textQuery, brainstormObserverPubkey = "")
        )

        val pureTag = SearchOperatorParser.parse("#bitcoin")
        assertTrue(SearchOperatorParser.isPureHashtagQuery(pureTag))
        assertNull(SearchOperatorParser.buildNip50SearchString(pureTag, brainstormObserverPubkey = aliceHex))
    }

    @Test
    fun buildNoteFiltersCoversPureHashtagAndAuthorAndNip50() {
        val pureTag = SearchOperatorParser.parse("#bitcoin")
        val tagFilters = SearchOperatorParser.buildNoteFilters(pureTag, emptyList(), listOf(1, 20, 30023), 50)
        assertEquals(1, tagFilters.size)
        assertEquals(listOf("bitcoin"), tagFilters[0].tTags)
        assertNull(tagFilters[0].search)

        val fromOnly = SearchOperatorParser.parse("from:$aliceHex")
        val authorFilters = SearchOperatorParser.buildNoteFilters(fromOnly, fromOnly.fromAuthors, listOf(1), 40)
        assertEquals(1, authorFilters.size)
        assertEquals(listOf(aliceHex), authorFilters[0].authors)
        assertNull(authorFilters[0].search)

        val text = SearchOperatorParser.parse("wisp kind:note")
        val nip50Filters = SearchOperatorParser.buildNoteFilters(
            text,
            emptyList(),
            listOf(1, 30023),
            30,
            brainstormObserverPubkey = aliceHex
        )
        assertEquals(1, nip50Filters.size)
        assertEquals(listOf(1), nip50Filters[0].kinds)
        assertEquals("wisp observer:$aliceHex", nip50Filters[0].search)
    }

    @Test
    fun matchesEnforcesAllClientSideOperators() {
        val q = SearchOperatorParser.parse(
            "nostr \"mobile search\" -spam kind:reply #android since:${nowSec - 500}"
        )
        // Parse with YYYY-MM-DD since instead of numeric epoch; use relative since:1h for deterministic timestamp
        val qTimed = SearchOperatorParser.parse(
            "nostr \"mobile search\" -spam kind:reply #android since:1h",
            nowEpochSec = nowSec
        )

        val matching = event(
            pubkey = aliceHex,
            createdAt = nowSec - 120,
            kind = 1,
            tags = listOf(listOf("e", "1".repeat(64)), listOf("t", "Android")),
            content = "Testing Nostr Mobile Search improvements today"
        )
        assertTrue(
            SearchOperatorParser.matches(
                matching,
                qTimed,
                resolvedAuthors = setOf(aliceHex),
                requireTextMatchForLocal = true
            )
        )

        val wrongAuthor = matching.copy(pubkey = bobHex)
        assertFalse(SearchOperatorParser.matches(wrongAuthor, qTimed, resolvedAuthors = setOf(aliceHex)))

        val containsExcluded = matching.copy(content = "Testing Nostr Mobile Search without spam")
        assertFalse(SearchOperatorParser.matches(containsExcluded, qTimed))

        val missingReplyTag = matching.copy(tags = listOf(listOf("t", "android")))
        assertFalse(SearchOperatorParser.matches(missingReplyTag, qTimed))

        val tooOld = matching.copy(created_at = nowSec - 7200)
        assertFalse(SearchOperatorParser.matches(tooOld, qTimed))

        val mediaQ = SearchOperatorParser.parse("kind:media", nowEpochSec = nowSec)
        val withImageUrl = event(content = "Check https://example.com/pic.jpg")
        val plainText = event(content = "Just words")
        assertTrue(SearchOperatorParser.matches(withImageUrl, mediaQ))
        assertFalse(SearchOperatorParser.matches(plainText, mediaQ))
    }

    @Test
    fun scoreProfilePrefersFollowingThenWotThenStranger() {
        fun prof(pk: String, name: String) = ProfileData(
            pubkey = pk,
            name = name,
            displayName = name,
            about = null,
            picture = "https://example.com/a.png",
            banner = null,
            nip05 = "$name@example.com",
            lud16 = null,
            updatedAt = 1L
        )
        val followedScore = SearchOperatorParser.scoreProfile(prof(aliceHex, "alice"), "alice", isFollowing = true, isInWot = true)
        val wotScore = SearchOperatorParser.scoreProfile(prof(bobHex, "alice"), "alice", isFollowing = false, isInWot = true, wotVouches = 15)
        val strangerScore = SearchOperatorParser.scoreProfile(prof("c".repeat(64), "alice"), "alice", isFollowing = false, isInWot = false)

        assertTrue(followedScore > wotScore)
        assertTrue(wotScore > strangerScore)
    }
}
