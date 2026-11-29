package com.wisp.app.repo

import android.content.Context
import android.content.SharedPreferences
import com.wisp.app.nostr.MuteList
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class MuteRepository(private val context: Context, pubkeyHex: String? = null) {
    private var prefs: SharedPreferences =
        context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)

    private val _blockedPubkeys = MutableStateFlow<Set<String>>(emptySet())
    val blockedPubkeys: StateFlow<Set<String>> = _blockedPubkeys

    private val _mutedWords = MutableStateFlow<Set<String>>(emptySet())
    val mutedWords: StateFlow<Set<String>> = _mutedWords

    private val _mutedThreads = MutableStateFlow<Set<String>>(emptySet())
    val mutedThreads: StateFlow<Set<String>> = _mutedThreads

    private var blockedSet = HashSet<String>()
    private var wordSet = HashSet<String>()
    private var threadSet = HashSet<String>()
    private var lastUpdated: Long = 0
    @Volatile var decryptFailed: Boolean = false
        private set
    @Volatile private var pendingEncryptedEvent: NostrEvent? = null
    private var preservedPublicTags: List<List<String>> = emptyList()
    private var preservedPrivateOtherTags: List<List<String>> = emptyList()

    init {
        loadFromPrefs()
    }

    fun hasLoadedRemote(): Boolean = lastUpdated > 0L

    fun loadFromEvent(event: NostrEvent) {
        if (event.kind != Nip51.KIND_MUTE_LIST) return
        if (event.created_at <= lastUpdated) return
        val publicMutes = Nip51.parseMuteList(event)
        if (event.content.isNotBlank()) {
            // Cannot decrypt private mutes without a signer: fail-closed so a subsequent
            // publish cannot overwrite private mutes, while still honoring public mutes.
            if (pendingEncryptedEvent == null || event.created_at >= pendingEncryptedEvent!!.created_at) {
                pendingEncryptedEvent = event
            }
            decryptFailed = true
            mergePublicMutes(publicMutes)
            android.util.Log.d(
                "MuteRepo",
                "kind 10000 decrypt pending/failed: publicBlocked=${blockedSet.size} words=${wordSet.size} threads=${threadSet.size}"
            )
            return
        }
        decryptFailed = false
        applyLoadedMuteList(event, publicMutes, null)
    }

    suspend fun loadFromEvent(event: NostrEvent, signer: NostrSigner) {
        if (event.kind != Nip51.KIND_MUTE_LIST) return
        if (event.created_at <= lastUpdated) return
        val publicMutes = Nip51.parseMuteList(event)
        val privateMutes: MuteList? = if (event.content.isNotBlank()) {
            decryptPrivateMuteList(event.content, signer)
        } else {
            MuteList()
        }
        if (privateMutes == null) {
            // Fail-closed: preserve existing mutes, merge public tags, and block destructive republish
            if (pendingEncryptedEvent == null || event.created_at >= pendingEncryptedEvent!!.created_at) {
                pendingEncryptedEvent = event
            }
            decryptFailed = true
            mergePublicMutes(publicMutes)
            android.util.Log.d(
                "MuteRepo",
                "kind 10000 decrypt pending/failed: publicBlocked=${blockedSet.size} words=${wordSet.size} threads=${threadSet.size}"
            )
            return
        }
        decryptFailed = false
        applyLoadedMuteList(event, publicMutes, privateMutes)
    }

    suspend fun retryPendingDecrypt(signer: NostrSigner): Boolean {
        val pending = pendingEncryptedEvent ?: return false
        loadFromEvent(pending, signer)
        return !decryptFailed
    }

    private suspend fun decryptPrivateMuteList(content: String, signer: NostrSigner): MuteList? {
        val tryNip04First = content.contains("?iv=")
        if (tryNip04First) {
            val dec04 = try { signer.nip04Decrypt(content, signer.pubkeyHex) } catch (_: Exception) { null }
            if (!dec04.isNullOrBlank()) Nip51.parsePrivateTags(dec04)?.let { return it }
            val dec44 = try { signer.nip44Decrypt(content, signer.pubkeyHex) } catch (_: Exception) { null }
            if (!dec44.isNullOrBlank()) Nip51.parsePrivateTags(dec44)?.let { return it }
        } else {
            val dec44 = try { signer.nip44Decrypt(content, signer.pubkeyHex) } catch (_: Exception) { null }
            if (!dec44.isNullOrBlank()) Nip51.parsePrivateTags(dec44)?.let { return it }
            val dec04 = try { signer.nip04Decrypt(content, signer.pubkeyHex) } catch (_: Exception) { null }
            if (!dec04.isNullOrBlank()) Nip51.parsePrivateTags(dec04)?.let { return it }
        }
        return null
    }

    private fun mergePublicMutes(publicMutes: MuteList) {
        val nextBlocked = HashSet(blockedSet)
        publicMutes.pubkeys.mapTo(nextBlocked) { it.lowercase() }
        val nextWords = HashSet(wordSet)
        for (w in publicMutes.words) {
            val clean = w.trim().lowercase()
            if (clean.isNotEmpty()) nextWords.add(clean)
        }
        for (tag in publicMutes.hashtags) {
            val clean = tag.trim().removePrefix("#").lowercase()
            if (clean.isNotEmpty()) nextWords.add("#$clean")
        }
        val nextThreads = HashSet(threadSet)
        nextThreads.addAll(publicMutes.threads)
        blockedSet = nextBlocked
        wordSet = nextWords
        threadSet = nextThreads
        _blockedPubkeys.value = blockedSet.toSet()
        _mutedWords.value = wordSet.toSet()
        _mutedThreads.value = threadSet.toSet()
        saveToPrefs()
    }

    private fun applyLoadedMuteList(event: NostrEvent, publicMutes: MuteList, privateMutes: MuteList?) {
        val priv = privateMutes ?: MuteList()
        blockedSet = (publicMutes.pubkeys + priv.pubkeys).mapTo(HashSet()) { it.lowercase() }
        val normalizedWords = HashSet<String>()
        for (w in publicMutes.words + priv.words) {
            val clean = w.trim().lowercase()
            if (clean.isNotEmpty()) normalizedWords.add(clean)
        }
        for (tag in publicMutes.hashtags + priv.hashtags) {
            val clean = tag.trim().removePrefix("#").lowercase()
            if (clean.isNotEmpty()) normalizedWords.add("#$clean")
        }
        wordSet = normalizedWords
        threadSet = HashSet(threadSet + publicMutes.threads + priv.threads)
        preservedPublicTags = publicMutes.otherTags + event.tags.filter { t ->
            t.size >= 2 && (t[0] == "p" || t[0] == "word" || t[0] == "t" || t[0] == "e")
        }
        preservedPrivateOtherTags = priv.otherTags
        _blockedPubkeys.value = blockedSet.toSet()
        _mutedWords.value = wordSet.toSet()
        _mutedThreads.value = threadSet.toSet()
        pendingEncryptedEvent = null
        lastUpdated = event.created_at
        saveToPrefs()
        android.util.Log.d(
            "MuteRepo",
            "Loaded kind 10000: blocked=${blockedSet.size} words=${wordSet.size} threads=${threadSet.size}"
        )
    }

    fun blockUser(pubkey: String) {
        blockedSet.add(pubkey.lowercase())
        _blockedPubkeys.value = blockedSet.toSet()
        saveToPrefs()
    }

    fun unblockUser(pubkey: String) {
        blockedSet.remove(pubkey.lowercase())
        _blockedPubkeys.value = blockedSet.toSet()
        saveToPrefs()
    }

    fun isBlocked(pubkey: String): Boolean = blockedSet.contains(pubkey.lowercase())

    fun addMutedWord(word: String) {
        val clean = word.trim().lowercase()
        if (clean.isEmpty()) return
        wordSet.add(clean)
        _mutedWords.value = wordSet.toSet()
        saveToPrefs()
    }

    fun removeMutedWord(word: String) {
        val clean = word.trim().lowercase()
        if (clean.isEmpty()) return
        wordSet.remove(clean)
        _mutedWords.value = wordSet.toSet()
        saveToPrefs()
    }

    /**
     * True if [event] matches any muted word or hashtag rule (stripping invisible/zero-width chars):
     *  - a muted word entered with a leading "#" matches the event's lowercase
     *    `t` tag values (the "#" stripped), or appears literally in the content/title/summary;
     *  - any other muted word is matched as a case-insensitive substring of the
     *    content, `t` tags, or article `title`/`summary` tags.
     */
    fun isEventMuted(event: NostrEvent): Boolean {
        if (wordSet.isEmpty()) return false
        val cleanContent = INVISIBLE_CHARS_RE.replace(event.content, "").lowercase()
        val tTags: List<String> by lazy(LazyThreadSafetyMode.NONE) {
            event.tags.asSequence()
                .filter { it.size >= 2 && it[0] == "t" }
                .map { INVISIBLE_CHARS_RE.replace(it[1], "").trim().lowercase() }
                .toList()
        }
        val metaText: List<String> by lazy(LazyThreadSafetyMode.NONE) {
            event.tags.asSequence()
                .filter { it.size >= 2 && (it[0] == "title" || it[0] == "summary") }
                .map { INVISIBLE_CHARS_RE.replace(it[1], "").lowercase() }
                .toList()
        }
        for (word in wordSet) {
            if (word.startsWith("#")) {
                val tag = word.substring(1)
                if (tag.isNotEmpty() && tTags.any { it == tag }) return true
                if (cleanContent.contains(word)) return true
                if (metaText.any { it.contains(word) }) return true
            } else {
                if (cleanContent.contains(word)) return true
                if (tTags.any { it.contains(word) }) return true
                if (metaText.any { it.contains(word) }) return true
            }
        }
        return false
    }

    fun muteThread(rootEventId: String) {
        threadSet.add(rootEventId)
        _mutedThreads.value = threadSet.toSet()
        saveToPrefs()
    }

    fun unmuteThread(rootEventId: String) {
        threadSet.remove(rootEventId)
        _mutedThreads.value = threadSet.toSet()
        saveToPrefs()
    }

    fun isThreadMuted(rootEventId: String): Boolean = threadSet.contains(rootEventId)

    fun getBlockedPubkeys(): Set<String> = blockedSet.toSet()

    fun getMutedWords(): Set<String> = wordSet.toSet()

    fun getMutedThreads(): Set<String> = threadSet.toSet()

    /** Preserve unknown public tags and any active public p/word/t/e tags when publishing kind 10000. */
    fun getPreservedPublicTags(): List<List<String>> = preservedPublicTags.filter { tag ->
        when {
            tag.size >= 2 && tag[0] == "p" -> tag[1].lowercase() in blockedSet
            tag.size >= 2 && tag[0] == "word" -> tag[1].lowercase() in wordSet
            tag.size >= 2 && tag[0] == "t" -> "#${tag[1].trim().removePrefix("#").lowercase()}" in wordSet
            tag.size >= 2 && tag[0] == "e" -> tag[1].lowercase() in threadSet
            else -> true
        }
    }

    fun getPreservedPrivateOtherTags(): List<List<String>> = preservedPrivateOtherTags

    fun clear(clearPersisted: Boolean = true) {
        _blockedPubkeys.value = emptySet()
        _mutedWords.value = emptySet()
        _mutedThreads.value = emptySet()
        blockedSet = HashSet()
        wordSet = HashSet()
        threadSet = HashSet()
        preservedPublicTags = emptyList()
        preservedPrivateOtherTags = emptyList()
        decryptFailed = false
        pendingEncryptedEvent = null
        lastUpdated = 0
        if (clearPersisted) prefs.edit().clear().apply()
    }

    fun reload(pubkeyHex: String?) {
        clear(clearPersisted = false)
        prefs = context.getSharedPreferences(prefsName(pubkeyHex), Context.MODE_PRIVATE)
        loadFromPrefs()
    }

    private fun saveToPrefs() {
        prefs.edit()
            .putStringSet("blocked_pubkeys", blockedSet.toSet())
            .putStringSet("muted_words", wordSet.toSet())
            .putStringSet("muted_threads", threadSet.toSet())
            .putLong("mute_updated", lastUpdated)
            .apply()
    }

    private fun loadFromPrefs() {
        lastUpdated = prefs.getLong("mute_updated", 0)
        val pubkeys = prefs.getStringSet("blocked_pubkeys", null)
        if (pubkeys != null) {
            blockedSet = pubkeys.mapTo(HashSet()) { it.lowercase() }
            _blockedPubkeys.value = blockedSet.toSet()
        }
        val words = prefs.getStringSet("muted_words", null)
        if (words != null) {
            wordSet = words.mapNotNullTo(HashSet()) { it.trim().lowercase().takeIf { c -> c.isNotEmpty() } }
            _mutedWords.value = wordSet.toSet()
        }
        val threads = prefs.getStringSet("muted_threads", null)
        if (threads != null) {
            threadSet = HashSet(threads)
            _mutedThreads.value = threadSet.toSet()
        }
    }

    companion object {
        private val INVISIBLE_CHARS_RE = Regex("[\u00AD\u034F\u061C\u180E\u200B-\u200F\u202A-\u202E\u2060-\u206F\uFEFF]")
        private fun prefsName(pubkeyHex: String?): String =
            if (pubkeyHex != null) "wisp_mutes_$pubkeyHex" else "wisp_mutes"
    }
}
