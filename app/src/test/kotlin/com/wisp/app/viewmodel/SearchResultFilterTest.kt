package com.wisp.app.viewmodel

import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import com.wisp.app.repo.LiveStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultFilterTest {

    private fun event(
        id: String = "e1",
        kind: Int = 1,
        content: String = "hello nostr",
        tags: List<List<String>> = emptyList(),
        createdAt: Long = 1_000L
    ) = NostrEvent(
        id = id,
        pubkey = "a".repeat(64),
        created_at = createdAt,
        kind = kind,
        tags = tags,
        content = content,
        sig = "b".repeat(128)
    )

    @Test
    fun `isReplyNoteEvent distinguishes roots, replies, mentions, quotes, and comments`() {
        assertFalse(isReplyNoteEvent(event(id = "root")))
        assertFalse(isReplyNoteEvent(event(id = "q", tags = listOf(listOf("e", "x", "", "quote")))))
        assertFalse(isReplyNoteEvent(event(id = "m", tags = listOf(listOf("e", "x", "", "mention")))))
        assertFalse(isReplyNoteEvent(event(id = "rep", kind = 6, tags = listOf(listOf("e", "x")))))
        assertTrue(isReplyNoteEvent(event(id = "r1", tags = listOf(listOf("e", "x", "", "reply")))))
        assertTrue(isReplyNoteEvent(event(id = "r2", kind = 1111, tags = emptyList())))
    }

    @Test
    fun `matchesMediaFilter detects image and video urls and imeta tags`() {
        val textOnly = event(content = "just text")
        val imageNote = event(content = "pic https://cdn.example.com/a.webp")
        val videoNote = event(content = "watch https://youtu.be/dQw4w9WgXcQ")
        val imetaVid = event(content = "blob", tags = listOf(listOf("imeta", "m video/mp4", "url https://b.host/x")))

        assertTrue(matchesMediaFilter(textOnly, SearchMediaFilter.ALL))
        assertFalse(matchesMediaFilter(textOnly, SearchMediaFilter.MEDIA))
        assertTrue(matchesMediaFilter(imageNote, SearchMediaFilter.IMAGES))
        assertFalse(matchesMediaFilter(imageNote, SearchMediaFilter.VIDEOS))
        assertTrue(matchesMediaFilter(videoNote, SearchMediaFilter.VIDEOS))
        assertTrue(matchesMediaFilter(imetaVid, SearchMediaFilter.VIDEOS))
        assertTrue(matchesMediaFilter(imetaVid, SearchMediaFilter.MEDIA))
    }

    @Test
    fun `filterAndSortSearchNotes applies date, reply filters, and popular sort`() {
        val now = 2_000_000_000L
        val oldRoot = event(id = "old", createdAt = now - 10 * 86_400L)
        val freshReply = event(id = "rep", createdAt = now - 100L, tags = listOf(listOf("e", "root", "", "reply")))
        val freshRootLow = event(id = "low", createdAt = now - 50L)
        val freshRootHigh = event(id = "high", createdAt = now - 500L)
        val scores = mapOf("high" to 120L, "low" to 5L)

        val notesOnlyRecent = filterAndSortSearchNotes(
            events = listOf(oldRoot, freshReply, freshRootLow, freshRootHigh),
            dateRange = SearchDateRange.DAYS_7,
            replyFilter = SearchReplyFilter.NOTES_ONLY,
            sortMode = SearchSortMode.RECENT,
            nowSec = now,
            scoreProvider = { scores[it] ?: 0L }
        )
        assertEquals(listOf("low", "high"), notesOnlyRecent.map { it.id })

        val popular = filterAndSortSearchNotes(
            events = listOf(oldRoot, freshReply, freshRootLow, freshRootHigh),
            dateRange = SearchDateRange.DAYS_7,
            replyFilter = SearchReplyFilter.NOTES_ONLY,
            sortMode = SearchSortMode.POPULAR,
            nowSec = now,
            scoreProvider = { scores[it] ?: 0L }
        )
        assertEquals(listOf("high", "low"), popular.map { it.id })
    }

    @Test
    fun `extractMatchingHashtags ranks exact then prefix then frequency`() {
        val events = listOf(
            event(id = "1", content = "Loving #bitcoiner life", tags = listOf(listOf("t", "bitcoiner"))),
            event(id = "2", content = "#bitcoiner meetup", tags = listOf(listOf("t", "bitcoiner"))),
            event(id = "3", content = "Use #bitcoin", tags = listOf(listOf("t", "bitcoin"))),
            event(id = "4", content = "What is #nostrbitcoin")
        )
        val hits = extractMatchingHashtags("bitcoin", events)
        assertEquals(listOf("bitcoin", "bitcoiner", "nostrbitcoin"), hits.map { it.tag })
    }

    @Test
    fun `searchLiveStreams matches title and host and ranks live before ended`() {
        val hostPk = "c".repeat(64)
        val ended = LiveStream(
            activity = Nip53.LiveActivity("d1", hostPk, null, "Bitcoin Pod", null, null, "ended", "https://a/1.m3u8", emptyList(), emptyList(), 100L),
            aTagValue = "30311:$hostPk:d1",
            chatters = setOf("x", "y")
        )
        val live = LiveStream(
            activity = Nip53.LiveActivity("d2", hostPk, null, "Live Bitcoin Show", null, null, "live", "https://a/2.m3u8", emptyList(), emptyList(), 90L),
            aTagValue = "30311:$hostPk:d2",
            chatters = emptySet()
        )
        val res = searchLiveStreams("bitcoin", listOf(ended, live)) { pk ->
            ProfileData(pk, "alice", "Alice", null, null, null, null, null, 0L)
        }
        assertEquals(listOf("d2", "d1"), res.map { it.activity.dTag })
    }

    @Test
    fun `SearchHistoryHelper dedupes promotes ignores single char and caps at 12`() {
        var list = emptyList<String>()
        list = SearchHistoryHelper.add(list, "a")
        assertTrue(list.isEmpty())

        for (i in 1..14) {
            list = SearchHistoryHelper.add(list, "topic$i")
        }
        assertEquals(12, list.size)
        assertEquals("topic14", list.first())

        list = SearchHistoryHelper.add(list, "TOPIC5")
        assertEquals(12, list.size)
        assertEquals("TOPIC5", list.first())

        list = SearchHistoryHelper.remove(list, "topic5")
        assertEquals(11, list.size)
        assertFalse(list.any { it.equals("topic5", ignoreCase = true) })
    }
}
