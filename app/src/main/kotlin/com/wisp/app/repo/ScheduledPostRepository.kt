package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wisp.app.nostr.NostrEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class ScheduledPostStatus {
    SCHEDULED,
    MISSED_WINDOW,
    FAILED
}

enum class ScheduledPublishOutcome {
    SENT,
    RETRY_LATER,
    PERMANENT_FAIL
}

@Serializable
data class ScheduledPost(
    val id: String,
    val content: String,
    val signedEventJson: String,
    val scheduledAtSec: Long,
    val expiresAtSec: Long? = null,
    val status: ScheduledPostStatus = ScheduledPostStatus.SCHEDULED,
    val createdAtSec: Long = System.currentTimeMillis() / 1000L,
    val lastError: String? = null
)

/**
 * Per-account encrypted local repository for scheduled Nostr posts with optional expiry windows.
 *
 * Security & privacy invariants:
 * - Stored in [EncryptedSharedPreferences] keyed per account pubkey; wiped from disk on logout.
 * - Refuses to dispatch any event whose `pubkey` does not match [activePubkey].
 * - When a post is transiently offline (`RETRY_LATER`), it remains `SCHEDULED` without queuing
 *   into disconnected relay RAM buffers; once `nowSec > expiresAtSec`, it transitions to
 *   [ScheduledPostStatus.MISSED_WINDOW] and is NEVER broadcast stale.
 */
class ScheduledPostRepository(
    private val context: Context,
    pubkeyHex: String? = null,
    private val clockSec: () -> Long = { System.currentTimeMillis() / 1000L }
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    var activePubkey: String? = pubkeyHex?.lowercase()
        private set

    private var prefs: SharedPreferences = openEncryptedPrefs(context, activePubkey)

    private val _posts = MutableStateFlow(loadFromPrefs())
    val posts: StateFlow<List<ScheduledPost>> = _posts

    private val lock = Any()

    fun add(post: ScheduledPost) {
        synchronized(lock) {
            val updated = (_posts.value.filterNot { it.id == post.id } + post)
                .sortedBy { it.scheduledAtSec }
            saveAndEmit(updated)
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            val updated = _posts.value.filterNot { it.id == id }
            saveAndEmit(updated)
        }
    }

    fun markFailed(id: String, reason: String) {
        synchronized(lock) {
            val updated = _posts.value.map { post ->
                if (post.id == id) post.copy(status = ScheduledPostStatus.FAILED, lastError = reason)
                else post
            }
            saveAndEmit(updated)
        }
    }

    /**
     * Evaluates queued posts against [nowSec]:
     * - Any [ScheduledPostStatus.SCHEDULED] post past its `expiresAtSec` transitions to
     *   [ScheduledPostStatus.MISSED_WINDOW] and is NOT returned for dispatch.
     * - Returns all [ScheduledPostStatus.SCHEDULED] posts whose `scheduledAtSec <= nowSec`
     *   and which are still within their expiry window (if any).
     */
    fun sweepAndCollectDue(nowSec: Long = clockSec()): List<ScheduledPost> {
        synchronized(lock) {
            var changed = false
            val due = mutableListOf<ScheduledPost>()
            val updated = _posts.value.map { post ->
                if (post.status != ScheduledPostStatus.SCHEDULED) {
                    post
                } else if (post.expiresAtSec != null && nowSec > post.expiresAtSec) {
                    changed = true
                    post.copy(status = ScheduledPostStatus.MISSED_WINDOW)
                } else if (nowSec >= post.scheduledAtSec) {
                    due.add(post)
                    post
                } else {
                    post
                }
            }
            if (changed) saveAndEmit(updated)
            return due
        }
    }

    /**
     * Publishes all currently due posts via [publishEvent]:
     * - Enforces `event.pubkey == activePubkey` (refuses cross-account dispatch).
     * - `SENT` removes the post from the queue.
     * - `RETRY_LATER` keeps the post `SCHEDULED` so transient offline ticks retry until `expiresAtSec`.
     * - `PERMANENT_FAIL` marks the post `FAILED`.
     * - Expired posts are moved to [ScheduledPostStatus.MISSED_WINDOW] without invoking [publishEvent].
     */
    suspend fun processDuePosts(
        publishEvent: suspend (NostrEvent) -> ScheduledPublishOutcome,
        nowSec: Long = clockSec()
    ): Int {
        val owner = activePubkey ?: return 0
        val due = sweepAndCollectDue(nowSec)
        var publishedCount = 0
        for (post in due) {
            val event = runCatching { NostrEvent.fromJson(post.signedEventJson) }.getOrNull()
            if (event == null) {
                markFailed(post.id, "Malformed signed event")
                continue
            }
            if (!event.pubkey.equals(owner, ignoreCase = true)) {
                continue
            }
            val outcome = runCatching { publishEvent(event) }
                .getOrDefault(ScheduledPublishOutcome.RETRY_LATER)
            when (outcome) {
                ScheduledPublishOutcome.SENT -> {
                    remove(post.id)
                    publishedCount++
                }
                ScheduledPublishOutcome.RETRY_LATER -> {
                    // Leave SCHEDULED so subsequent ticks retry inside the window or expire cleanly.
                }
                ScheduledPublishOutcome.PERMANENT_FAIL -> {
                    markFailed(post.id, "Relay rejected scheduled post")
                }
            }
        }
        return publishedCount
    }

    fun clear(clearPersisted: Boolean = false) {
        synchronized(lock) {
            val outgoingPubkey = activePubkey
            _posts.value = emptyList()
            if (clearPersisted) {
                prefs.edit().clear().commit()
                runCatching { context.deleteSharedPreferences(prefsName(outgoingPubkey)) }
                activePubkey = null
                prefs = openEncryptedPrefs(context, null)
            }
        }
    }

    fun reload(pubkeyHex: String?) {
        synchronized(lock) {
            activePubkey = pubkeyHex?.lowercase()
            prefs = openEncryptedPrefs(context, activePubkey)
            _posts.value = loadFromPrefs()
        }
    }

    private fun saveAndEmit(list: List<ScheduledPost>) {
        prefs.edit().putString(KEY_POSTS, json.encodeToString(list)).apply()
        _posts.value = list
    }

    private fun loadFromPrefs(): List<ScheduledPost> {
        val raw = prefs.getString(KEY_POSTS, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<ScheduledPost>>(raw).sortedBy { it.scheduledAtSec }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY_POSTS = "scheduled_posts_v1"

        internal fun prefsName(pubkeyHex: String?): String =
            if (pubkeyHex != null) "wisp_scheduled_enc_${pubkeyHex.lowercase()}" else "wisp_scheduled_enc"

        private fun openEncryptedPrefs(context: Context, pubkeyHex: String?): SharedPreferences {
            val masterKey = MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context.applicationContext,
                prefsName(pubkeyHex),
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
    }
}
