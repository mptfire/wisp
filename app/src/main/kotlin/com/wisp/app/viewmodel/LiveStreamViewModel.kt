package com.wisp.app.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.Nip53
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.NostrUriData
import com.wisp.app.relay.HttpClientFactory
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.relay.SubscriptionManager
import com.wisp.app.db.EventPersistence
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.HlsLivenessProbe
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.LiveChatMessage
import com.wisp.app.repo.LiveProbeResult
import com.wisp.app.repo.LiveStreamRepository
import com.wisp.app.repo.MentionCandidate
import com.wisp.app.repo.MentionSearchRepository
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.repo.RelayListRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class LiveStreamViewModel(app: Application) : AndroidViewModel(app) {

    private var liveStreamRepo: LiveStreamRepository? = null
    private var relayPool: RelayPool? = null
    private var contactRepo: ContactRepository? = null
    var hostPubkey: String = ""
        private set
    var dTag: String = ""
        private set
    private var aTagValue: String = ""
    private var initialNaddrHints: List<String> = emptyList()
    var chatRelays: List<String> = emptyList()
        private set
    @Volatile private var subscribedZapEventId: String? = null
    private var reconnectJob: Job? = null

    private val _activity = MutableStateFlow<Nip53.LiveActivity?>(null)
    val activity: StateFlow<Nip53.LiveActivity?> = _activity

    private val _messages = MutableStateFlow<List<LiveChatMessage>>(emptyList())
    val messages: StateFlow<List<LiveChatMessage>> = _messages

    private val _streamZapTotal = MutableStateFlow(0L)
    val streamZapTotal: StateFlow<Long> = _streamZapTotal

    private val _topZappers = MutableStateFlow<List<com.wisp.app.repo.TopStreamZapper>>(emptyList())
    val topZappers: StateFlow<List<com.wisp.app.repo.TopStreamZapper>> = _topZappers

    private val _activeOutgoingRaid = MutableStateFlow<Nip53.LiveRaid?>(null)
    val activeOutgoingRaid: StateFlow<Nip53.LiveRaid?> = _activeOutgoingRaid

    private val _streamGoal = MutableStateFlow<Nip53.ZapGoal?>(null)
    val streamGoal: StateFlow<Nip53.ZapGoal?> = _streamGoal

    fun dismissActiveRaid(raidId: String? = null) {
        liveStreamRepo?.dismissActiveRaid(raidId)
        _activeOutgoingRaid.value = null
    }

    private val _messageText = MutableStateFlow("")
    val messageText: StateFlow<String> = _messageText

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending

    private val _sendError = MutableStateFlow<String?>(null)
    val sendError: StateFlow<String?> = _sendError

    private val _replyTarget = MutableStateFlow<LiveChatMessage?>(null)
    val replyTarget: StateFlow<LiveChatMessage?> = _replyTarget

    private val hlsProbe = HlsLivenessProbe()
    private val _verifying = MutableStateFlow(false)
    val verifying: StateFlow<Boolean> = _verifying
    private val _probeResult = MutableStateFlow<LiveProbeResult?>(null)
    val probeResult: StateFlow<LiveProbeResult?> = _probeResult

    fun refreshAndVerifyStream(headOnly: Boolean = false) {
        val pool = relayPool ?: return
        val repo = liveStreamRepo ?: return
        if (!_verifying.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val metaRelays = (
                    initialNaddrHints +
                        (_activity.value?.relayHints ?: emptyList()) +
                        Nip53.LIVE_DISCOVERY_RELAYS +
                        pool.getReadRelayUrls().take(4)
                    ).distinct()
                var newestActivity = 0L
                val actFilter = Filter(
                    kinds = listOf(Nip53.KIND_LIVE_ACTIVITY),
                    authors = listOf(hostPubkey),
                    dTags = listOf(dTag),
                    limit = 1
                )
                pool.queryRelays(
                    urls = metaRelays,
                    subId = "live-refresh-${hostPubkey.take(8)}",
                    filters = listOf(actFilter),
                    timeoutMs = if (HttpClientFactory.isTorActive()) 6_000L else 2_500L
                ) { re ->
                    if (re.event.kind == Nip53.KIND_LIVE_ACTIVITY && re.event.created_at > newestActivity) {
                        newestActivity = re.event.created_at
                        repo.addActivity(re.event)
                        Nip53.parseLiveActivity(re.event)?.let { _activity.value = it }
                    }
                }
                if (chatRelays.isNotEmpty()) {
                    sendStreamSubscriptions(pool, chatRelays, _activity.value?.eventId)
                }
                val streamUrl = _activity.value?.streamingUrl
                if (!streamUrl.isNullOrBlank()) {
                    hlsProbe.clearCache()
                    _probeResult.value = hlsProbe.probe(streamUrl, headOnly = headOnly)
                }
            } finally {
                _verifying.value = false
            }
        }
    }

    private var mentionSearchRepo: MentionSearchRepository? = null
    private val _mentionCandidates = MutableStateFlow<List<MentionCandidate>>(emptyList())
    val mentionCandidates: StateFlow<List<MentionCandidate>> = _mentionCandidates

    fun searchMention(query: String) {
        val streamerPk = _activity.value?.streamerPubkey?.lowercase()?.takeIf { it.isNotBlank() }
        val recentChatters = _messages.value
            .asReversed()
            .asSequence()
            .map { it.senderPubkey }
            .distinct()
            .take(20)
            .toList()
        val priorityPubkeys = (listOfNotNull(streamerPk, hostPubkey.takeIf { it.isNotBlank() }) + recentChatters)
            .distinct()
        mentionSearchRepo?.search(query, viewModelScope, priorityPubkeys)
    }

    fun clearMentionState() {
        _mentionCandidates.value = emptyList()
        mentionSearchRepo?.clear()
    }

    fun clearSendError() { _sendError.value = null }

    fun init(
        hostPubkey: String,
        dTag: String,
        liveStreamRepo: LiveStreamRepository,
        relayPool: RelayPool,
        relayListRepo: RelayListRepository,
        outboxRouter: OutboxRouter,
        subManager: SubscriptionManager,
        contactRepo: ContactRepository,
        profileRepo: ProfileRepository,
        naddrRelayHints: List<String> = emptyList(),
        keyRepo: KeyRepository? = null,
        eventPersistence: EventPersistence? = null
    ) {
        val canonicalHost = hostPubkey.lowercase()
        if (this.hostPubkey == canonicalHost && this.dTag == dTag) return
        this.hostPubkey = canonicalHost
        this.dTag = dTag
        this.liveStreamRepo = liveStreamRepo
        this.relayPool = relayPool
        this.contactRepo = contactRepo
        this.initialNaddrHints = naddrRelayHints.mapNotNull { RelayConfig.publicationUrl(it.trim()) }
        this.subscribedZapEventId = null
        if (mentionSearchRepo == null) {
            mentionSearchRepo = MentionSearchRepository(
                profileRepo,
                contactRepo,
                relayPool,
                keyRepo ?: KeyRepository(getApplication())
            ).also { repo ->
                repo.eventPersistence = eventPersistence
                viewModelScope.launch { repo.candidates.collect { _mentionCandidates.value = it } }
            }
        }
        this.aTagValue = Nip53.aTagValue(canonicalHost, dTag)

        liveStreamRepo.setCurrentStream(aTagValue)
        _activity.value = liveStreamRepo.getActivity(aTagValue)

        viewModelScope.launch {
            liveStreamRepo.currentChatMessages.collect { msgs ->
                _messages.value = msgs
            }
        }
        viewModelScope.launch {
            liveStreamRepo.streamZapTotal.collect { total ->
                _streamZapTotal.value = total
            }
        }
        viewModelScope.launch {
            liveStreamRepo.topZappers.collect { top ->
                _topZappers.value = top
            }
        }
        viewModelScope.launch {
            liveStreamRepo.activeOutgoingRaid.collect { raid ->
                _activeOutgoingRaid.value = raid
            }
        }
        viewModelScope.launch {
            liveStreamRepo.currentStreamGoal.collect { goal ->
                _streamGoal.value = goal
            }
        }
        viewModelScope.launch {
            liveStreamRepo.liveStreams.collect { streams ->
                val stream = streams[aTagValue]
                if (stream != null) {
                    _activity.value = stream.activity
                    val newEventId = stream.activity.eventId
                    if (newEventId != null && newEventId != subscribedZapEventId && chatRelays.isNotEmpty()) {
                        subscribeEventIdZaps(relayPool, chatRelays, newEventId)
                    }
                }
            }
        }
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            relayPool.reconnectGenFlow.drop(1).collect {
                val relays = chatRelays
                if (relays.isNotEmpty()) {
                    sendStreamSubscriptions(relayPool, relays, subscribedZapEventId ?: _activity.value?.eventId)
                }
            }
        }

        viewModelScope.launch(Dispatchers.Default) {
            // 1. If we don't have the kind 30311 activity yet (e.g. opened from a feed note card),
            // fetch it first so we get its plural `"relays"` hints and `streamerPubkey`.
            if (_activity.value == null) {
                val metaRelays = (
                    initialNaddrHints +
                        Nip53.LIVE_DISCOVERY_RELAYS +
                        relayPool.getReadRelayUrls().take(4)
                    ).distinct()
                var newestActivity = 0L
                val actFilter = Filter(kinds = listOf(Nip53.KIND_LIVE_ACTIVITY), authors = listOf(canonicalHost), dTags = listOf(dTag), limit = 1)
                relayPool.queryRelays(
                    urls = metaRelays,
                    subId = "live-meta-${canonicalHost.take(8)}",
                    filters = listOf(actFilter),
                    timeoutMs = if (HttpClientFactory.isTorActive()) 6_000L else 2_500L
                ) { re ->
                    if (re.event.kind == Nip53.KIND_LIVE_ACTIVITY && re.event.created_at > newestActivity) {
                        newestActivity = re.event.created_at
                        liveStreamRepo.addActivity(re.event)
                        Nip53.parseLiveActivity(re.event)?.let { _activity.value = it }
                    }
                }
            }

            // 2. Fetch NIP-65 kind 10002 relay lists for hostPubkey AND streamerPubkey (when distinct).
            val streamerPk = _activity.value?.streamerPubkey?.lowercase()?.takeIf { it.isNotBlank() && it != canonicalHost }
            val missingRelayOwners = listOfNotNull(canonicalHost, streamerPk)
                .filter { !relayListRepo.hasRelayList(it) }
            if (missingRelayOwners.isNotEmpty()) {
                val rlRelays = (
                    initialNaddrHints +
                        (_activity.value?.relayHints ?: emptyList()) +
                        RelayConfig.DEFAULT_INDEXER_RELAYS +
                        relayPool.getReadRelayUrls().take(4)
                    ).distinct()
                val rlFilter = Filter(kinds = listOf(10002), authors = missingRelayOwners, limit = missingRelayOwners.size * 2)
                relayPool.queryRelays(
                    urls = rlRelays,
                    subId = "live-rl-${canonicalHost.take(8)}",
                    filters = listOf(rlFilter),
                    timeoutMs = if (HttpClientFactory.isTorActive()) 6_000L else 2_500L
                ) { re ->
                    if (re.event.kind == 10002) {
                        relayListRepo.updateFromEvent(re.event)
                    }
                }
            }

            // 3. Build chatRelays combining stream hints, capped host/streamer NIP-65 relays,
            //    discovery relays, and user read/write relays.
            val activityHints = _activity.value?.relayHints ?: emptyList()
            val hostRelays = (
                (relayListRepo.getReadRelays(canonicalHost) ?: emptyList()) +
                    (relayListRepo.getWriteRelays(canonicalHost) ?: emptyList())
                )
                .mapNotNull { RelayConfig.publicationUrl(it.trim()) }
                .distinct()
                .take(4)
            val streamerRelays = streamerPk?.let { pk ->
                (
                    (relayListRepo.getReadRelays(pk) ?: emptyList()) +
                        (relayListRepo.getWriteRelays(pk) ?: emptyList())
                    )
                    .mapNotNull { RelayConfig.publicationUrl(it.trim()) }
                    .distinct()
                    .take(4)
            } ?: emptyList()

            chatRelays = (
                listOf("wss://relay.firewisp.de") +
                    initialNaddrHints +
                    activityHints +
                    streamerRelays +
                    hostRelays +
                    Nip53.LIVE_DISCOVERY_RELAYS +
                    relayPool.getReadRelayUrls().take(2) +
                    relayPool.getWriteRelayUrls().take(2)
                )
                .mapNotNull { RelayConfig.publicationUrl(it.trim()) }
                .distinct()
                .take(14)

            sendStreamSubscriptions(relayPool, chatRelays, _activity.value?.eventId)
        }
    }

    private fun subscribeEventIdZaps(relayPool: RelayPool, relays: List<String>, eventId: String) {
        if (eventId.isBlank()) return
        subscribedZapEventId = eventId
        val zapEventSubId = "live-zap-e-$dTag"
        val zapEventFilter = Filter(kinds = listOf(9735), eTags = listOf(eventId), limit = 100)
        for (url in relays) {
            relayPool.sendToRelayOrEphemeral(
                url,
                ClientMessage.req(zapEventSubId, zapEventFilter),
                skipBadCheck = true,
                write = true,
                autoReconnect = true,
                bypassCooldown = true
            )
        }
    }

    private fun sendStreamSubscriptions(relayPool: RelayPool, relays: List<String>, eventId: String?) {
        val chatATag = listOf(aTagValue)
        val chatFilter = Filter(
            kinds = listOf(Nip53.KIND_LIVE_CHAT_MESSAGE, Nip53.KIND_LIVE_RAID),
            aTags = chatATag,
            limit = 200
        )
        val reactFilter = Filter(kinds = listOf(7), aTags = chatATag, limit = 500)
        val zapFilter = Filter(kinds = listOf(9735), aTags = chatATag, limit = 200)
        val goalAuthors = listOfNotNull(
            hostPubkey.takeIf { it.isNotBlank() },
            _activity.value?.streamerPubkey?.lowercase()?.takeIf { it.isNotBlank() }
        ).distinct()
        val pinnedGoalId = _activity.value?.goalId
        val goalFilters = buildList {
            if (!pinnedGoalId.isNullOrBlank()) {
                add(Filter(ids = listOf(pinnedGoalId), kinds = listOf(Nip53.KIND_ZAP_GOAL), limit = 1))
            }
            if (goalAuthors.isNotEmpty()) {
                add(Filter(kinds = listOf(Nip53.KIND_ZAP_GOAL), authors = goalAuthors, aTags = chatATag, limit = 5))
                add(Filter(kinds = listOf(Nip53.KIND_ZAP_GOAL), authors = goalAuthors, limit = 3))
            }
        }

        val chatSubId = "live-chat-$dTag"
        val reactSubId = "live-react-$dTag"
        val zapSubId = "live-zap-$dTag"
        val goalSubId = "live-goal-$dTag"

        for (url in relays) {
            relayPool.sendToRelayOrEphemeral(
                url,
                ClientMessage.req(chatSubId, chatFilter),
                skipBadCheck = true,
                write = true,
                autoReconnect = true,
                bypassCooldown = true
            )
            relayPool.sendToRelayOrEphemeral(
                url,
                ClientMessage.req(reactSubId, reactFilter),
                skipBadCheck = true,
                write = true,
                autoReconnect = true,
                bypassCooldown = true
            )
            relayPool.sendToRelayOrEphemeral(
                url,
                ClientMessage.req(zapSubId, zapFilter),
                skipBadCheck = true,
                write = true,
                autoReconnect = true,
                bypassCooldown = true
            )
            relayPool.sendToRelayOrEphemeral(
                url,
                ClientMessage.req(goalSubId, goalFilters),
                skipBadCheck = true,
                write = false,
                autoReconnect = true,
                bypassCooldown = true
            )
        }
        if (!eventId.isNullOrBlank()) {
            subscribeEventIdZaps(relayPool, relays, eventId)
        }
    }

    fun sendRaid(
        targetHostPubkey: String,
        targetDTag: String,
        targetRelayHint: String?,
        message: String,
        signer: NostrSigner?
    ) {
        signer ?: return
        val pool = relayPool ?: return
        val signerPk = signer.pubkeyHex.lowercase()
        val allowedHost = signerPk == hostPubkey.lowercase() ||
            signerPk == _activity.value?.streamerPubkey?.lowercase()
        if (!allowedHost) {
            _sendError.value = "Only the stream host can start a raid."
            return
        }
        val cleanMessage = message.trim()
        if (com.wisp.app.ui.component.NsecPasteGuard.containsNsec(cleanMessage)) {
            _sendError.value = "Blocked: never post an nsec private key."
            return
        }
        val fromRelay = chatRelays.firstOrNull() ?: ""
        val toRelay = targetRelayHint ?: ""
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val tags = Nip53.buildRaidEventTags(
                    fromHostPubkey = hostPubkey,
                    fromDTag = dTag,
                    fromRelayHint = fromRelay,
                    toHostPubkey = targetHostPubkey,
                    toDTag = targetDTag,
                    toRelayHint = toRelay
                )
                val event = signer.signEvent(
                    kind = Nip53.KIND_LIVE_RAID,
                    content = cleanMessage,
                    tags = tags
                )
                liveStreamRepo?.addRaidEvent(event)
                val targets = (chatRelays + listOfNotNull(targetRelayHint) + Nip53.LIVE_DISCOVERY_RELAYS).distinct()
                for (url in targets) {
                    runCatching { pool.sendPublicationToRelay(url, event, bypassCooldown = true) }
                }
            } catch (e: Exception) {
                _sendError.value = e.message?.takeIf { it.isNotBlank() } ?: "Failed to start raid"
            }
        }
    }

    fun updateText(text: String) {
        _messageText.value = text
        if (_sendError.value != null) _sendError.value = null
    }

    fun appendToText(snippet: String) {
        val clean = snippet.trim()
        if (clean.isEmpty()) return
        val cur = _messageText.value
        val sep = if (cur.isEmpty() || cur.last().isWhitespace()) "" else " "
        updateText("$cur$sep$clean ")
    }

    fun setReplyTarget(message: LiveChatMessage) { _replyTarget.value = message }
    fun clearReplyTarget() { _replyTarget.value = null }

    fun sendMessage(signer: NostrSigner?, resolvedEmojis: Map<String, String> = emptyMap()) {
        val text = messageText.value.trim()
        if (text.isEmpty() || signer == null || sending.value) return
        val pool = relayPool ?: return
        val replyId = _replyTarget.value?.id

        val readOnlyRelays = pool.getReadRelayUrls().toSet() - pool.getWriteRelayUrls().toSet()
        val candidateRelays = (
            chatRelays.ifEmpty {
                (initialNaddrHints + (_activity.value?.relayHints ?: emptyList()) + Nip53.LIVE_DISCOVERY_RELAYS + pool.getWriteRelayUrls())
                    .mapNotNull { RelayConfig.publicationUrl(it.trim()) }
                    .distinct()
            }
            )
        val writeTargets = candidateRelays.filter { url ->
            url !in READ_ONLY_INDEXERS && url !in readOnlyRelays
        }.ifEmpty { Nip53.LIVE_DISCOVERY_RELAYS }

        val relayHint = writeTargets.firstOrNull() ?: ""

        viewModelScope.launch(Dispatchers.Default) {
            _sending.value = true
            _sendError.value = null
            var eventId: String? = null
            try {
                val tags = mutableListOf(
                    listOf("a", aTagValue, relayHint, "root"),
                    listOf("p", hostPubkey)
                )
                _activity.value?.streamerPubkey?.lowercase()?.let { streamer ->
                    if (streamer.isNotBlank() && streamer != hostPubkey) {
                        tags.add(listOf("p", streamer))
                    }
                }
                if (replyId != null) {
                    tags.add(listOf("e", replyId, "", "reply"))
                }
                val mentionRegex = Regex("nostr:(npub1[a-z0-9]+|nprofile1[a-z0-9]+)")
                mentionRegex.findAll(text).forEach { match ->
                    val data = Nip19.decodeNostrUri(match.value)
                    val pubkey = when (data) {
                        is NostrUriData.ProfileRef -> data.pubkey
                        else -> null
                    }
                    if (pubkey != null && tags.none { it.size >= 2 && it[0] == "p" && it[1] == pubkey }) {
                        tags.add(listOf("p", pubkey))
                    }
                }
                tags.addAll(buildEmojiTags(text, resolvedEmojis))
                val stampedTags = com.wisp.app.repo.BlockClockRepository.appendBlockHeightTagIfEnabled(tags)
                val event = signer.signEvent(
                    kind = Nip53.KIND_LIVE_CHAT_MESSAGE,
                    content = text,
                    tags = stampedTags
                )
                eventId = event.id

                // Optimistically show message right away, then verify OK from at least one relay
                liveStreamRepo?.addChatMessage(event)

                val accepted = CompletableDeferred<Boolean>()
                val targetSet = writeTargets.toSet()
                val okRelays = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                val failedOrRejected = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

                val resultJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    pool.publishResults.collect { res ->
                        if (res.eventId == event.id) {
                            if (res.accepted) {
                                okRelays.add(res.relayUrl)
                                accepted.complete(true)
                            } else {
                                Log.w("LiveStreamVM", "Relay ${res.relayUrl} rejected kind 1311: ${res.message}")
                                failedOrRejected.add(res.relayUrl)
                                if (okRelays.isEmpty() && failedOrRejected.size >= targetSet.size) {
                                    accepted.complete(false)
                                }
                            }
                        }
                    }
                }

                // T11: Fan out to all target relays concurrently WITHOUT blocking behind awaitAll(),
                // so the spinner clears the instant the first live relay returns OK true (~80-150ms)
                // instead of stalling on the slowest/deadest relay in the 14-relay list.
                writeTargets.forEach { url ->
                    viewModelScope.launch(Dispatchers.IO) {
                        val sent = runCatching {
                            pool.sendPublicationToRelay(url, event, bypassCooldown = true)
                        }.getOrDefault(false)
                        if (!sent) {
                            failedOrRejected.add(url)
                            if (okRelays.isEmpty() && failedOrRejected.size >= targetSet.size) {
                                accepted.complete(false)
                            }
                        }
                    }
                }
                val timeout = if (HttpClientFactory.isTorActive()) 12_000L else 6_000L
                val delivered = withTimeoutOrNull(timeout) { accepted.await() } ?: (okRelays.isNotEmpty())
                resultJob.cancel()

                if (delivered) {
                    _messageText.value = ""
                    _replyTarget.value = null
                } else {
                    liveStreamRepo?.removeChatMessage(aTagValue, event.id)
                    _sendError.value = "Failed to send chat comment — no stream relay accepted it"
                }
            } catch (e: Exception) {
                eventId?.let { liveStreamRepo?.removeChatMessage(aTagValue, it) }
                _sendError.value = e.message?.takeIf { it.isNotBlank() } ?: "Signing or relay error"
            } finally {
                _sending.value = false
            }
        }
    }

    fun sendReaction(
        messageId: String,
        targetPubkey: String,
        emoji: String,
        signer: NostrSigner?,
        resolvedEmojis: Map<String, String> = emptyMap()
    ) {
        signer ?: return
        val repo = liveStreamRepo ?: return
        val emojiUrl = if (emoji.startsWith(":") && emoji.endsWith(":")) {
            resolvedEmojis[emoji.removeSurrounding(":")]?.takeIf { it.startsWith("https://", ignoreCase = true) }
        } else null
        repo.addReaction(aTagValue, messageId, signer.pubkeyHex, emoji, emojiUrl)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val tags = mutableListOf(
                    listOf("e", messageId),
                    listOf("p", targetPubkey),
                    listOf("a", aTagValue),
                    listOf("k", Nip53.KIND_LIVE_CHAT_MESSAGE.toString())
                )
                if (emojiUrl != null) {
                    tags.add(listOf("emoji", emoji.removeSurrounding(":"), emojiUrl))
                }
                val stampedTags = com.wisp.app.repo.BlockClockRepository.appendBlockHeightTagIfEnabled(tags)
                val event = signer.signEvent(kind = 7, content = emoji, tags = stampedTags)
                for (url in chatRelays) {
                    relayPool?.sendToRelayOrEphemeral(url, ClientMessage.event(event))
                }
            } catch (_: Exception) { }
        }
    }

    fun cleanup(relayPool: RelayPool) {
        reconnectJob?.cancel()
        reconnectJob = null
        liveStreamRepo?.setCurrentStream(null)
        val chatSubId = "live-chat-$dTag"
        val reactSubId = "live-react-$dTag"
        val zapSubId = "live-zap-$dTag"
        val zapEventSubId = "live-zap-e-$dTag"
        val goalSubId = "live-goal-$dTag"
        for (url in chatRelays) {
            relayPool.sendToRelay(url, ClientMessage.close(chatSubId))
            relayPool.sendToRelay(url, ClientMessage.close(reactSubId))
            relayPool.sendToRelay(url, ClientMessage.close(zapSubId))
            relayPool.sendToRelay(url, ClientMessage.close(zapEventSubId))
            relayPool.sendToRelay(url, ClientMessage.close(goalSubId))
        }
        relayPool.releaseEphemeralRelays(chatRelays)
    }

    companion object {
        internal fun buildEmojiTags(
            content: String,
            resolvedEmojis: Map<String, String>
        ): List<List<String>> {
            if (resolvedEmojis.isEmpty()) return emptyList()
            val seen = mutableSetOf<String>()
            val tags = mutableListOf<List<String>>()
            for (match in com.wisp.app.nostr.Nip30.shortcodeRegex.findAll(content)) {
                val shortcode = match.groupValues[1]
                val url = resolvedEmojis[shortcode] ?: continue
                if (seen.add(shortcode)) {
                    tags.add(listOf("emoji", shortcode, url))
                }
            }
            return tags
        }

        private val READ_ONLY_INDEXERS = setOf(
            "wss://indexer.coracle.social",
            "wss://relay.nos.social",
            "wss://purplepag.es"
        )
    }
}
