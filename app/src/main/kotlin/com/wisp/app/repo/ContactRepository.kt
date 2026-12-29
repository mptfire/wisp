package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.NostrEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

class ContactRepository(private val context: Context, pubkeyHex: String? = null) {
    private var prefs: SharedPreferences =
        context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _followList = MutableStateFlow<List<Nip02.FollowEntry>>(emptyList())
    @get:JvmName("getFollowListFlow")
    val followList: StateFlow<List<Nip02.FollowEntry>> = _followList

    private var followSet = HashSet<String>()
    private var lastUpdated: Long = 0
    private var lastContent: String = ""

    init {
        loadFromPrefs()
    }

    @Synchronized
    fun updateFromEvent(event: NostrEvent) {
        if (event.kind != 3) return
        val nowSec = System.currentTimeMillis() / 1000L
        if (event.created_at > nowSec + 300L) return
        val entries = Nip02.parseFollowList(event)
        if (event.created_at < lastUpdated) return
        if (event.created_at == lastUpdated && entries.size <= _followList.value.size) return
        _followList.value = entries
        followSet = HashSet(entries.map { it.pubkey.lowercase() })
        lastUpdated = event.created_at
        lastContent = event.content
        saveToPrefs(entries)
    }

    @Synchronized
    fun isFollowing(pubkey: String): Boolean = followSet.contains(pubkey.lowercase())

    fun getFollowList(): List<Nip02.FollowEntry> = _followList.value

    @Synchronized
    fun getLastUpdated(): Long = lastUpdated

    @Synchronized
    fun getLastContent(): String = lastContent

    @Synchronized
    fun clear(clearPersisted: Boolean = true) {
        _followList.value = emptyList()
        followSet = HashSet()
        lastUpdated = 0
        lastContent = ""
        if (clearPersisted) prefs.edit().clear().apply()
    }

    @Synchronized
    fun reload(pubkeyHex: String?) {
        clear(clearPersisted = false)
        prefs = context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)
        loadFromPrefs()
    }

    private fun saveToPrefs(entries: List<Nip02.FollowEntry>) {
        val serializable = entries.map { SerializableFollow(it.pubkey, it.relayHint, it.petname) }
        prefs.edit()
            .putString("follows", json.encodeToString(serializable))
            .putLong("follows_updated", lastUpdated)
            .putString("follows_content", lastContent)
            .apply()
    }

    private fun loadFromPrefs() {
        lastUpdated = prefs.getLong("follows_updated", 0)
        lastContent = prefs.getString("follows_content", "") ?: ""
        val str = prefs.getString("follows", null) ?: return
        try {
            val serializable = json.decodeFromString<List<SerializableFollow>>(str)
            val entries = serializable.map { Nip02.FollowEntry(it.pubkey, it.relayHint, it.petname) }
            _followList.value = entries
            followSet = HashSet(entries.map { it.pubkey.lowercase() })
        } catch (_: Exception) {}
    }

    @Serializable
    private data class SerializableFollow(
        val pubkey: String,
        val relayHint: String? = null,
        val petname: String? = null
    )

    companion object {
        private fun prefsName(pubkeyHex: String?): String =
            if (pubkeyHex != null) "wisp_contacts_$pubkeyHex" else "wisp_contacts"
    }
}

/**
 * Pure safety helpers for cross-client kind:3 (contact/follow list) mutations.
 * Prevents stale-relay overwrites, mass unfollow wipes, and timestamp ties.
 */
object FollowSyncGuard {
    const val SHRINK_MIN_BASELINE = 10
    const val SHRINK_MIN_DROP_COUNT = 5
    const val SHRINK_DROP_RATIO = 0.25

    /** Picks the newest valid kind:3 event for [expectedPubkey], tie-breaking by follow count. */
    fun pickNewestFollowEvent(events: Iterable<NostrEvent>, expectedPubkey: String): NostrEvent? {
        val clean = expectedPubkey.trim().lowercase()
        if (clean.isEmpty()) return null
        var best: NostrEvent? = null
        var bestCount = -1
        for (ev in events) {
            if (ev.kind != 3) continue
            if (!ev.pubkey.equals(clean, ignoreCase = true)) continue
            val count = Nip02.parseFollowList(ev).size
            val cur = best
            if (cur == null ||
                ev.created_at > cur.created_at ||
                (ev.created_at == cur.created_at && count > bestCount)
            ) {
                best = ev
                bestCount = count
            }
        }
        return best
    }

    /** True if replacing [baselineCount] follows with [nextCount] would drop a suspiciously large share. */
    fun isUnsafeShrink(baselineCount: Int, nextCount: Int): Boolean {
        if (baselineCount < SHRINK_MIN_BASELINE) return false
        val dropped = baselineCount - nextCount
        if (dropped < SHRINK_MIN_DROP_COUNT) return false
        return dropped.toDouble() / baselineCount.toDouble() >= SHRINK_DROP_RATIO
    }

    /** Guarantees strictly monotonic replaceable timestamps even across skewed clocks. */
    fun nextCreatedAt(baseCreatedAt: Long, nowSeconds: Long = System.currentTimeMillis() / 1000): Long =
        if (baseCreatedAt > 0L) maxOf(nowSeconds, baseCreatedAt + 1L) else nowSeconds
}
