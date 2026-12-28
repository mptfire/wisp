package com.wisp.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.Nip7dForum
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.RelayInfo
import com.wisp.app.repo.ForumRepository
import com.wisp.app.ui.component.NsecPasteGuard
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ForumsUiState(
    val forums: List<Nip7dForum.ForumRelayConfig> = Nip7dForum.DEFAULT_FORUMS,
    val activeRelayUrl: String = Nip7dForum.DEFAULT_FORUMS.first().url,
    val nip11: RelayInfo? = null,
    val admissionState: Nip7dForum.AdmissionState = Nip7dForum.AdmissionState.CHECKING,
    val restrictedMessage: String? = null,
    val loadingTopics: Boolean = false,
    val topics: List<Nip7dForum.ForumTopic> = emptyList(),
    val selectedBoard: String = "all",
    val selectedTopic: Nip7dForum.ForumTopic? = null,
    val loadingReplies: Boolean = false,
    val replies: List<NostrEvent> = emptyList(),
    val publishing: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val reactedEventIds: Set<String> = emptySet()
) {
    val activeForum: Nip7dForum.ForumRelayConfig?
        get() = forums.firstOrNull {
            it.url.trimEnd('/').equals(activeRelayUrl.trimEnd('/'), ignoreCase = true)
        }

    val boards: List<Pair<String, Int>>
        get() = topics
            .groupingBy { it.boardSlug }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }
}

class ForumsViewModel(application: Application) : AndroidViewModel(application) {
    val repo = ForumRepository(application)

    private val _uiState = MutableStateFlow(ForumsUiState(forums = repo.getForums()))
    val uiState: StateFlow<ForumsUiState> = _uiState.asStateFlow()

    private var loadTopicsJob: Job? = null
    private var loadRepliesJob: Job? = null
    private var loadedForKey: String? = null

    fun reloadForAccount(pubkeyHex: String?) {
        loadTopicsJob?.cancel()
        loadRepliesJob?.cancel()
        loadedForKey = null
        repo.reload(pubkeyHex)
        val forums = repo.getForums()
        _uiState.value = ForumsUiState(
            forums = forums,
            activeRelayUrl = forums.first().url
        )
    }

    fun ensureLoaded(
        signer: NostrSigner?,
        pubkeyHex: String?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit = {}
    ) {
        val currentUrl = _uiState.value.activeRelayUrl
        val key = "${pubkeyHex ?: "anon"}|$currentUrl"
        if (loadedForKey == key && (_uiState.value.loadingTopics || _uiState.value.topics.isNotEmpty() ||
                _uiState.value.admissionState != Nip7dForum.AdmissionState.CHECKING)
        ) {
            return
        }
        loadForum(currentUrl, signer, pubkeyHex, onAuthorPubkeysDiscovered)
    }

    fun selectForum(
        relayUrl: String,
        signer: NostrSigner?,
        pubkeyHex: String?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit = {}
    ) {
        val normalized = Nip7dForum.normalizeForumRelayUrl(relayUrl) ?: relayUrl
        loadForum(normalized, signer, pubkeyHex, onAuthorPubkeysDiscovered)
    }

    fun refresh(
        signer: NostrSigner?,
        pubkeyHex: String?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit = {}
    ) {
        val state = _uiState.value
        val selected = state.selectedTopic
        if (selected != null) {
            loadReplies(state.activeRelayUrl, selected, signer, onAuthorPubkeysDiscovered)
        } else {
            loadForum(state.activeRelayUrl, signer, pubkeyHex, onAuthorPubkeysDiscovered)
        }
    }

    fun addForum(
        rawUrl: String,
        label: String?,
        signer: NostrSigner?,
        pubkeyHex: String?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit = {}
    ): String? {
        val res = repo.addCustomForum(rawUrl, label)
        val added = res.getOrElse { return it.message ?: "Invalid forum relay URL" }
        val updatedForums = repo.getForums()
        _uiState.update { it.copy(forums = updatedForums, errorMessage = null) }
        loadForum(added.url, signer, pubkeyHex, onAuthorPubkeysDiscovered)
        return null
    }

    fun removeForum(
        relayUrl: String,
        signer: NostrSigner?,
        pubkeyHex: String?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit = {}
    ) {
        if (!repo.removeCustomForum(relayUrl)) return
        val updatedForums = repo.getForums()
        val active = _uiState.value.activeRelayUrl
        val nextUrl = if (active.trimEnd('/').equals(relayUrl.trimEnd('/'), ignoreCase = true)) {
            updatedForums.first().url
        } else {
            active
        }
        _uiState.update { it.copy(forums = updatedForums, activeRelayUrl = nextUrl) }
        if (nextUrl != active) {
            loadForum(nextUrl, signer, pubkeyHex, onAuthorPubkeysDiscovered)
        }
    }

    fun selectBoard(slug: String) {
        _uiState.update { it.copy(selectedBoard = slug) }
    }

    fun openTopic(
        topic: Nip7dForum.ForumTopic,
        signer: NostrSigner?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit = {}
    ) {
        _uiState.update {
            it.copy(
                selectedTopic = topic,
                replies = emptyList(),
                loadingReplies = true,
                errorMessage = null,
                statusMessage = null
            )
        }
        loadReplies(_uiState.value.activeRelayUrl, topic, signer, onAuthorPubkeysDiscovered)
    }

    fun closeTopic() {
        loadRepliesJob?.cancel()
        _uiState.update {
            it.copy(
                selectedTopic = null,
                replies = emptyList(),
                loadingReplies = false,
                errorMessage = null,
                statusMessage = null
            )
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun createTopic(
        title: String,
        boardSlug: String,
        body: String,
        signer: NostrSigner?,
        onSuccess: () -> Unit = {}
    ) {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanTitle.isEmpty() || cleanBody.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a topic title and message.") }
            return
        }
        if (NsecPasteGuard.containsNsec(cleanTitle) ||
            NsecPasteGuard.containsNsec(cleanBody) ||
            NsecPasteGuard.containsNsec(boardSlug)
        ) {
            _uiState.update { it.copy(errorMessage = "Blocked: never post an nsec private key.") }
            return
        }
        val activeSigner = signer ?: run {
            _uiState.update { it.copy(errorMessage = "Sign in with a signing account to post.") }
            return
        }
        val state = _uiState.value
        val relayUrl = state.activeRelayUrl
        val requireProtected = Nip7dForum.requiresProtectedTag(state.activeForum, state.nip11)

        viewModelScope.launch {
            _uiState.update { it.copy(publishing = true, errorMessage = null, statusMessage = null) }
            try {
                val tags = Nip7dForum.buildTopicTags(cleanTitle, boardSlug, requireProtected)
                val signed = activeSigner.signEvent(
                    kind = Nip7dForum.KIND_FORUM_TOPIC,
                    content = cleanBody,
                    tags = tags
                )
                val result = repo.publish(relayUrl, signed, activeSigner)
                if (!result.accepted) {
                    val msg = result.message.ifBlank { "Relay rejected topic" }
                    _uiState.update {
                        it.copy(
                            publishing = false,
                            errorMessage = msg,
                            admissionState = if (Nip7dForum.isRestrictedReason(msg)) {
                                Nip7dForum.AdmissionState.REQUIRED
                            } else it.admissionState,
                            restrictedMessage = if (Nip7dForum.isRestrictedReason(msg)) msg else it.restrictedMessage
                        )
                    }
                    return@launch
                }
                val parsed = Nip7dForum.parseTopic(signed)
                _uiState.update { cur ->
                    val nextTopics = if (parsed != null) {
                        (listOf(parsed) + cur.topics.filterNot { it.event.id == parsed.event.id })
                            .sortedByDescending { it.event.created_at }
                    } else cur.topics
                    cur.copy(
                        publishing = false,
                        topics = nextTopics,
                        statusMessage = "Topic posted",
                        errorMessage = null
                    )
                }
                onSuccess()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        publishing = false,
                        errorMessage = e.message ?: "Failed to publish topic"
                    )
                }
            }
        }
    }

    fun postReply(
        body: String,
        signer: NostrSigner?,
        onSuccess: () -> Unit = {}
    ) {
        val cleanBody = body.trim()
        if (cleanBody.isEmpty()) return
        if (NsecPasteGuard.containsNsec(cleanBody)) {
            _uiState.update { it.copy(errorMessage = "Blocked: never post an nsec private key.") }
            return
        }
        val activeSigner = signer ?: run {
            _uiState.update { it.copy(errorMessage = "Sign in with a signing account to reply.") }
            return
        }
        val state = _uiState.value
        val topic = state.selectedTopic ?: return
        val relayUrl = state.activeRelayUrl
        val requireProtected = Nip7dForum.requiresProtectedTag(state.activeForum, state.nip11)

        viewModelScope.launch {
            _uiState.update { it.copy(publishing = true, errorMessage = null, statusMessage = null) }
            try {
                val tags = Nip7dForum.buildReplyTags(topic.event, relayUrl, requireProtected)
                val signed = activeSigner.signEvent(
                    kind = Nip7dForum.KIND_FORUM_REPLY,
                    content = cleanBody,
                    tags = tags
                )
                val result = repo.publish(relayUrl, signed, activeSigner)
                if (!result.accepted) {
                    val msg = result.message.ifBlank { "Relay rejected reply" }
                    _uiState.update {
                        it.copy(
                            publishing = false,
                            errorMessage = msg,
                            admissionState = if (Nip7dForum.isRestrictedReason(msg)) {
                                Nip7dForum.AdmissionState.REQUIRED
                            } else it.admissionState,
                            restrictedMessage = if (Nip7dForum.isRestrictedReason(msg)) msg else it.restrictedMessage
                        )
                    }
                    return@launch
                }
                _uiState.update { cur ->
                    val nextReplies = (cur.replies.filterNot { it.id == signed.id } + signed)
                        .sortedBy { it.created_at }
                    cur.copy(
                        publishing = false,
                        replies = nextReplies,
                        statusMessage = "Reply posted",
                        errorMessage = null
                    )
                }
                onSuccess()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        publishing = false,
                        errorMessage = e.message ?: "Failed to post reply"
                    )
                }
            }
        }
    }

    fun reactToEvent(target: NostrEvent, emoji: String = "\uD83D\uDD25", signer: NostrSigner?) {
        val activeSigner = signer ?: return
        val state = _uiState.value
        val relayUrl = state.activeRelayUrl
        val requireProtected = Nip7dForum.requiresProtectedTag(state.activeForum, state.nip11)

        viewModelScope.launch {
            try {
                val tags = Nip7dForum.buildReactionTags(target, relayUrl, requireProtected)
                val signed = activeSigner.signEvent(
                    kind = Nip7dForum.KIND_REACTION,
                    content = emoji,
                    tags = tags
                )
                val result = repo.publish(relayUrl, signed, activeSigner)
                if (result.accepted) {
                    _uiState.update {
                        it.copy(
                            reactedEventIds = it.reactedEventIds + target.id,
                            statusMessage = "Reacted $emoji",
                            errorMessage = null
                        )
                    }
                } else if (result.message.isNotBlank()) {
                    _uiState.update { it.copy(errorMessage = result.message) }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Reaction failed") }
            }
        }
    }

    fun deleteOwnEvent(target: NostrEvent, signer: NostrSigner?) {
        val activeSigner = signer ?: return
        if (!target.pubkey.equals(activeSigner.pubkeyHex, ignoreCase = true)) return
        val state = _uiState.value
        val relayUrl = state.activeRelayUrl
        val requireProtected = Nip7dForum.requiresProtectedTag(state.activeForum, state.nip11)

        viewModelScope.launch {
            _uiState.update { it.copy(publishing = true, errorMessage = null, statusMessage = null) }
            try {
                val tags = Nip7dForum.buildDeleteTags(target.id, requireProtected)
                val signed = activeSigner.signEvent(
                    kind = Nip7dForum.KIND_DELETE,
                    content = "",
                    tags = tags
                )
                val result = repo.publish(relayUrl, signed, activeSigner)
                if (!result.accepted) {
                    _uiState.update {
                        it.copy(
                            publishing = false,
                            errorMessage = result.message.ifBlank { "Delete rejected by relay" }
                        )
                    }
                    return@launch
                }
                _uiState.update { cur ->
                    val deletingSelectedTopic = cur.selectedTopic?.event?.id == target.id
                    cur.copy(
                        publishing = false,
                        topics = cur.topics.filterNot { it.event.id == target.id },
                        replies = cur.replies.filterNot { it.id == target.id },
                        selectedTopic = if (deletingSelectedTopic) null else cur.selectedTopic,
                        statusMessage = "Deleted"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        publishing = false,
                        errorMessage = e.message ?: "Delete failed"
                    )
                }
            }
        }
    }

    fun disconnect() {
        loadTopicsJob?.cancel()
        loadRepliesJob?.cancel()
        repo.disconnect()
    }

    override fun onCleared() {
        super.onCleared()
        repo.disconnect()
    }

    private fun loadForum(
        relayUrl: String,
        signer: NostrSigner?,
        pubkeyHex: String?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit
    ) {
        loadTopicsJob?.cancel()
        loadRepliesJob?.cancel()
        loadedForKey = "${pubkeyHex ?: "anon"}|$relayUrl"

        _uiState.update {
            it.copy(
                activeRelayUrl = relayUrl,
                nip11 = null,
                admissionState = Nip7dForum.AdmissionState.CHECKING,
                restrictedMessage = null,
                loadingTopics = true,
                topics = emptyList(),
                selectedBoard = "all",
                selectedTopic = null,
                replies = emptyList(),
                loadingReplies = false,
                errorMessage = null,
                statusMessage = null
            )
        }

        loadTopicsJob = viewModelScope.launch {
            val nip11Deferred = async { repo.fetchNip11(relayUrl) }
            val apiStatusDeferred = async { repo.fetchApiWhitelistStatus(relayUrl, pubkeyHex) }
            val queryResult = repo.queryTopics(relayUrl, signer)
            val nip11 = nip11Deferred.await()
            val apiWhitelisted = apiStatusDeferred.await()

            val parsedTopics = queryResult.events
                .mapNotNull { Nip7dForum.parseTopic(it) }
                .distinctBy { it.event.id }
                .sortedByDescending { it.event.created_at }

            val admission = Nip7dForum.resolveAdmissionState(
                myPubkeyHex = pubkeyHex,
                nip11Pubkey = nip11?.pubkey,
                apiWhitelisted = apiWhitelisted,
                eoseReceived = queryResult.eoseReceived,
                closedReason = queryResult.closedReason,
                topicCount = parsedTopics.size
            )

            if (parsedTopics.isNotEmpty()) {
                onAuthorPubkeysDiscovered(parsedTopics.map { it.event.pubkey }.distinct())
            }

            _uiState.update { cur ->
                if (!cur.activeRelayUrl.equals(relayUrl, ignoreCase = true)) cur
                else cur.copy(
                    nip11 = nip11,
                    admissionState = admission,
                    restrictedMessage = queryResult.closedReason,
                    loadingTopics = false,
                    topics = parsedTopics
                )
            }
        }
    }

    private fun loadReplies(
        relayUrl: String,
        topic: Nip7dForum.ForumTopic,
        signer: NostrSigner?,
        onAuthorPubkeysDiscovered: (Collection<String>) -> Unit
    ) {
        loadRepliesJob?.cancel()
        _uiState.update { it.copy(loadingReplies = true, errorMessage = null) }
        loadRepliesJob = viewModelScope.launch {
            val res = repo.queryReplies(relayUrl, topic.event.id, signer)
            val topicIdLower = topic.event.id.lowercase()
            val sorted = res.events
                .filter { ev ->
                    ev.kind == Nip7dForum.KIND_FORUM_REPLY &&
                        ev.tags.any { t ->
                            t.size >= 2 && (t[0] == "E" || t[0] == "e") &&
                                t[1].equals(topicIdLower, ignoreCase = true)
                        }
                }
                .distinctBy { it.id }
                .sortedBy { it.created_at }

            if (sorted.isNotEmpty()) {
                onAuthorPubkeysDiscovered(sorted.map { it.pubkey }.distinct())
            }

            _uiState.update { cur ->
                if (cur.selectedTopic?.event?.id != topic.event.id) cur
                else cur.copy(
                    loadingReplies = false,
                    replies = sorted,
                    errorMessage = if (!res.eoseReceived && res.closedReason != null && sorted.isEmpty()) {
                        res.closedReason
                    } else cur.errorMessage
                )
            }
        }
    }
}
