package com.wisp.app.viewmodel

import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.CustomEmoji
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.Nip13
import com.wisp.app.nostr.Nip25
import com.wisp.app.nostr.Nip30
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.Nip18
import com.wisp.app.nostr.Nip09
import com.wisp.app.nostr.Nip57
import com.wisp.app.nostr.Nip88
import com.wisp.app.relay.OutboxRouter
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.FollowSyncGuard
import com.wisp.app.repo.DmRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.MuteRepository
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.PrivateReactionPublisher
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.repo.WalletProvider
import com.wisp.app.repo.PinRepository
import com.wisp.app.repo.CustomEmojiRepository
import com.wisp.app.repo.DeletedEventsRepository
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.PowPreferences
import com.wisp.app.repo.ZapSender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

data class PendingBlockTarget(
    val pubkey: String,
    val onConfirmed: (() -> Unit)? = null
)

/**
 * Handles user-initiated social actions: follow/block, reactions, reposts, zaps, pins, mutes.
 * Extracted from FeedViewModel to reduce its size.
 */
class SocialActionManager(
    private val relayPool: RelayPool,
    private val outboxRouter: OutboxRouter,
    private val eventRepo: EventRepository,
    private val contactRepo: ContactRepository,
    private val muteRepo: MuteRepository,
    private val notifRepo: NotificationRepository,
    private val dmRepo: DmRepository,
    private val pinRepo: PinRepository,
    private val deletedEventsRepo: DeletedEventsRepository,
    private val getWalletProvider: () -> WalletProvider,
    private val customEmojiRepo: CustomEmojiRepository,
    private val zapSender: ZapSender,
    private val powPrefs: PowPreferences,
    private val interfacePrefs: InterfacePreferences,
    private val relayListRepo: RelayListRepository,
    private val scope: CoroutineScope,
    private val getSigner: () -> NostrSigner?,
    private val getUserPubkey: () -> String?,
    private val onError: (String) -> Unit = {}
) {
    private val _zapInProgress = MutableStateFlow<Set<String>>(emptySet())
    val zapInProgress: StateFlow<Set<String>> = _zapInProgress

    private val _zapSuccess = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val zapSuccess: SharedFlow<String> = _zapSuccess

    private val _zapError = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val zapError: SharedFlow<String> = _zapError

    private val _actionError = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val actionError: SharedFlow<String> = _actionError

    private fun emitActionError(action: String, error: Throwable) {
        val msg = com.wisp.app.nostr.formatSigningError(action, error)
        _actionError.tryEmit(msg)
        onError(msg)
    }

    // Prevent rapid repeated taps from publishing multiple kind-6 events for one note.
    private val repostActionsInProgress = ConcurrentHashMap.newKeySet<String>()

    private val _reactionSent = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val reactionSent: SharedFlow<Unit> = _reactionSent

    // Non-null while the first-follow confirmation dialog is visible (holds the target pubkey).
    private val _pendingFirstFollow = MutableStateFlow<String?>(null)
    val pendingFirstFollow: StateFlow<String?> = _pendingFirstFollow

    // Non-null while the block confirmation dialog is visible.
    private val _pendingBlockTarget = MutableStateFlow<PendingBlockTarget?>(null)
    val pendingBlockTarget: StateFlow<PendingBlockTarget?> = _pendingBlockTarget

    // False while we are still checking relays; true once the check confirms no existing list.
    private val _firstFollowCheckDone = MutableStateFlow(false)
    val firstFollowCheckDone: StateFlow<Boolean> = _firstFollowCheckDone

    private var followCheckJob: Job? = null
    private val followMutationMutex = Mutex()

    private data class FollowSyncResult(
        val event: NostrEvent?,
        val eoseCount: Int,
        val queried: Boolean
    )

    private fun publishFollowEvent(event: NostrEvent) {
        val msg = ClientMessage.event(event)
        relayPool.sendToWriteRelays(msg)
        // Fan out kind:3 to default indexers only when write relays are configured (sync ran).
        if (relayPool.getWriteRelayUrls().isNotEmpty()) {
            for (url in com.wisp.app.relay.RelayConfig.DEFAULT_INDEXER_RELAYS) {
                relayPool.sendToRelayOrEphemeral(url, msg, write = true)
            }
        }
    }

    fun toggleFollow(pubkey: String) {
        val s = getSigner() ?: return
        val targetPk = pubkey.trim().lowercase()
        val wasFollowingAtTap = contactRepo.isFollowing(targetPk)
        val localListAtTap = contactRepo.getFollowList()

        if (!wasFollowingAtTap && localListAtTap.isEmpty()) {
            // Show the dialog immediately so the follow is blocked, then check relays in background.
            _pendingFirstFollow.value = targetPk
            _firstFollowCheckDone.value = false

            followCheckJob?.cancel()
            followCheckJob = scope.launch {
                followMutationMutex.withLock {
                    try {
                        val sync = fetchLatestFollowEventFromRelays(timeoutMs = 5_000L)
                        if (_pendingFirstFollow.value == null) return@withLock // user already dismissed
                        val baseList = contactRepo.getFollowList()
                        if (baseList.isNotEmpty()) {
                            // Relays returned an existing follow list — add and publish safely.
                            _pendingFirstFollow.value = null
                            _firstFollowCheckDone.value = false
                            if (!contactRepo.isFollowing(targetPk)) {
                                val newList = Nip02.addFollow(baseList, targetPk)
                                val tags = Nip02.buildFollowTags(newList)
                                val event = s.signEvent(
                                    kind = 3,
                                    content = sync.event?.content ?: contactRepo.getLastContent(),
                                    tags = tags,
                                    createdAt = FollowSyncGuard.nextCreatedAt(contactRepo.getLastUpdated())
                                )
                                publishFollowEvent(event)
                                contactRepo.updateFromEvent(event)
                            }
                        } else if (sync.eoseCount > 0) {
                            // At least one relay completed EOSE with no existing list — let user decide.
                            _firstFollowCheckDone.value = true
                        } else {
                            // Fail-closed: zero relays completed EOSE (offline/timeout). Never invite
                            // the user to overwrite an unreachable follow list with a 1-entry list.
                            _pendingFirstFollow.value = null
                            _firstFollowCheckDone.value = false
                            emitActionError(
                                "Follow sync",
                                IllegalStateException("Could not reach relays to check your follow list. Try again when connected.")
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _pendingFirstFollow.value = null
                        _firstFollowCheckDone.value = false
                        emitActionError("Follow", e)
                    }
                }
            }
            return
        }

        val wantFollow = !wasFollowingAtTap
        scope.launch {
            followMutationMutex.withLock {
                try {
                    val baselineBefore = contactRepo.getFollowList().size
                    // Always sync the newest kind:3 across read+write+indexer relays before mutating
                    // so cross-client follows made on web/other devices are never overwritten.
                    val sync = fetchLatestFollowEventFromRelays(timeoutMs = 2_500L)
                    if (sync.queried && sync.eoseCount == 0 && sync.event == null) {
                        emitActionError(
                            "Follow update",
                            IllegalStateException("Relays did not respond in time to verify your follow list. Please retry.")
                        )
                        return@withLock
                    }
                    val latestList = contactRepo.getFollowList()
                    val currentlyFollowing = contactRepo.isFollowing(targetPk)
                    if (currentlyFollowing == wantFollow) {
                        // Remote state already reflects the requested follow/unfollow.
                        return@withLock
                    }
                    val newList = if (wantFollow) {
                        Nip02.addFollow(latestList, targetPk)
                    } else {
                        Nip02.removeFollow(latestList, targetPk)
                    }
                    val baseline = maxOf(baselineBefore, latestList.size)
                    if (FollowSyncGuard.isUnsafeShrink(baseline, newList.size)) {
                        emitActionError(
                            "Follow update",
                            IllegalStateException("Blocked unsafe follow-list shrink ($baseline -> ${newList.size}). Refresh and retry.")
                        )
                        return@withLock
                    }
                    val tags = Nip02.buildFollowTags(newList)
                    val event = s.signEvent(
                        kind = 3,
                        content = contactRepo.getLastContent(),
                        tags = tags,
                        createdAt = FollowSyncGuard.nextCreatedAt(contactRepo.getLastUpdated())
                    )
                    publishFollowEvent(event)
                    contactRepo.updateFromEvent(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emitActionError("Follow update", e)
                }
            }
        }
    }

    fun confirmFirstFollow() {
        val pubkey = _pendingFirstFollow.value ?: return
        _pendingFirstFollow.value = null
        _firstFollowCheckDone.value = false
        followCheckJob?.cancel()
        followCheckJob = null
        val s = getSigner() ?: return
        scope.launch {
            followMutationMutex.withLock {
                try {
                    val currentList = contactRepo.getFollowList()
                    val newList = Nip02.addFollow(currentList, pubkey)
                    val tags = Nip02.buildFollowTags(newList)
                    val event = s.signEvent(
                        kind = 3,
                        content = contactRepo.getLastContent(),
                        tags = tags,
                        createdAt = FollowSyncGuard.nextCreatedAt(contactRepo.getLastUpdated())
                    )
                    publishFollowEvent(event)
                    contactRepo.updateFromEvent(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emitActionError("Follow", e)
                }
            }
        }
    }

    fun dismissFirstFollow() {
        _pendingFirstFollow.value = null
        _firstFollowCheckDone.value = false
        followCheckJob?.cancel()
        followCheckJob = null
    }

    /**
     * Queries read, write, and default indexer relays for the user's latest kind:3 event,
     * waits for multi-relay EOSE (or timeout), picks the highest created_at verified event
     * (never first-responder), and updates [contactRepo] if newer.
     */
    private suspend fun fetchLatestFollowEventFromRelays(timeoutMs: Long = 2_500L): FollowSyncResult {
        val myPubkey = getUserPubkey() ?: return FollowSyncResult(null, 0, queried = false)
        val configured = (relayPool.getReadRelayUrls() + relayPool.getWriteRelayUrls()).distinct()
        if (configured.isEmpty()) return FollowSyncResult(null, 0, queried = false)
        val urls = (configured + com.wisp.app.relay.RelayConfig.DEFAULT_INDEXER_RELAYS)
            .distinct()
            .take(12)
        val collected = java.util.Collections.synchronizedList(mutableListOf<NostrEvent>())
        val subId = "sync-fl-${myPubkey.take(8)}"
        val nowSec = System.currentTimeMillis() / 1000L
        val queryResult = try {
            relayPool.queryRelays(
                urls = urls,
                subId = subId,
                filters = listOf(Filter(kinds = listOf(3), authors = listOf(myPubkey), limit = 3)),
                timeoutMs = timeoutMs
            ) { re ->
                val ev = re.event
                if (ev.kind == 3 &&
                    ev.pubkey.equals(myPubkey, ignoreCase = true) &&
                    ev.created_at <= nowSec + 300L &&
                    ev.verifySignature()
                ) {
                    collected.add(ev)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return FollowSyncResult(null, 0, queried = true)
        }
        val best = synchronized(collected) {
            FollowSyncGuard.pickNewestFollowEvent(collected, myPubkey)
        }
        if (best != null) {
            contactRepo.updateFromEvent(best)
        }
        return FollowSyncResult(best, queryResult?.eoseCount ?: 0, queried = true)
    }

    fun followAll(pubkeys: Set<String>) {
        val s = getSigner() ?: return
        if (pubkeys.isEmpty()) return
        scope.launch {
            followMutationMutex.withLock {
                try {
                    val baselineBefore = contactRepo.getFollowList().size
                    val sync = fetchLatestFollowEventFromRelays(timeoutMs = 2_500L)
                    if (sync.queried && sync.eoseCount == 0 && sync.event == null) {
                        emitActionError(
                            "Follow all",
                            IllegalStateException("Relays did not respond in time to verify your follow list. Please retry.")
                        )
                        return@withLock
                    }
                    var currentList = contactRepo.getFollowList()
                    var changed = false
                    for (pk in pubkeys) {
                        val clean = pk.trim().lowercase()
                        if (clean.isNotEmpty() && !contactRepo.isFollowing(clean)) {
                            currentList = Nip02.addFollow(currentList, clean)
                            changed = true
                        }
                    }
                    if (!changed) return@withLock
                    val baseline = maxOf(baselineBefore, contactRepo.getFollowList().size)
                    if (FollowSyncGuard.isUnsafeShrink(baseline, currentList.size)) {
                        emitActionError(
                            "Follow all",
                            IllegalStateException("Blocked unsafe follow-list shrink ($baseline -> ${currentList.size}).")
                        )
                        return@withLock
                    }
                    val tags = Nip02.buildFollowTags(currentList)
                    val event = s.signEvent(
                        kind = 3,
                        content = contactRepo.getLastContent(),
                        tags = tags,
                        createdAt = FollowSyncGuard.nextCreatedAt(contactRepo.getLastUpdated())
                    )
                    publishFollowEvent(event)
                    contactRepo.updateFromEvent(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emitActionError("Follow all", e)
                }
            }
        }
    }

    fun requestBlockUser(pubkey: String, onConfirmed: (() -> Unit)? = null) {
        _pendingBlockTarget.value = PendingBlockTarget(pubkey, onConfirmed)
    }

    fun confirmBlockUser() {
        val target = _pendingBlockTarget.value ?: return
        _pendingBlockTarget.value = null
        blockUser(target.pubkey)
        target.onConfirmed?.invoke()
    }

    fun dismissBlockUser() {
        _pendingBlockTarget.value = null
    }

    fun blockUser(pubkey: String) {
        muteRepo.blockUser(pubkey)
        eventRepo.purgeUser(pubkey)
        notifRepo.purgeUser(pubkey)
        dmRepo.purgeUser(pubkey)
        publishMuteList()
    }

    fun unblockUser(pubkey: String) {
        muteRepo.unblockUser(pubkey)
        publishMuteList()
    }

    fun muteThread(rootEventId: String) {
        muteRepo.muteThread(rootEventId)
        notifRepo.purgeThread(rootEventId)
        eventRepo.purgeThread(rootEventId)
    }

    fun updateMutedWords() {
        eventRepo.purgeAllMuted()
        notifRepo.purgeMuted()
        publishMuteList()
    }

    private fun publishMuteList() {
        val s = getSigner() ?: return
        if (muteRepo.decryptFailed) {
            android.util.Log.w("SocialActionManager", "Refusing to publish kind 10000: remote mute list failed decryption")
            return
        }
        scope.launch {
            try {
                val privateJson = Nip51.buildMuteListContent(
                    blockedPubkeys = muteRepo.getBlockedPubkeys(),
                    mutedWords = muteRepo.getMutedWords(),
                    mutedThreads = muteRepo.getMutedThreads(),
                    extraTags = muteRepo.getPreservedPrivateOtherTags()
                )
                val encrypted = s.nip44Encrypt(privateJson, s.pubkeyHex)
                val event = s.signEvent(
                    kind = Nip51.KIND_MUTE_LIST,
                    content = encrypted,
                    tags = muteRepo.getPreservedPublicTags()
                )
                relayPool.sendToWriteRelays(ClientMessage.event(event))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitActionError("Mute list update", e)
            }
        }
    }

    /**
     * Toggle a public repost. The same action becomes "Undo repost" when the user
     * has already reposted the note: publish one NIP-09 deletion covering all of
     * the user's known kind-6 repost events for this target.
     */
    fun sendRepost(event: NostrEvent) {
        val s = getSigner() ?: return
        if (!repostActionsInProgress.add(event.id)) return
        scope.launch {
            try {
                val wasAlreadyMarked = eventRepo.hasUserReposted(event.id)
                val knownRepostIds = eventRepo.getUserRepostEventIds(event.id)
                if (wasAlreadyMarked) {
                    if (knownRepostIds.isEmpty()) return@launch

                    val deletionTags = knownRepostIds.map { listOf("e", it) }.toMutableList()
                    deletionTags.add(listOf("k", "6"))
                    val deletionEvent = s.signEvent(kind = 5, content = "", tags = deletionTags)
                    relayPool.sendToWriteRelays(ClientMessage.event(deletionEvent))

                    knownRepostIds.forEach { deletedEventsRepo.markDeleted(it) }
                    eventRepo.removeUserRepost(event.id)
                } else if (knownRepostIds.isNotEmpty()) {
                    return@launch
                } else {
                    val hint = outboxRouter.getRelayHint(event.pubkey)
                    val baseTags = Nip18.buildRepostTags(event, hint).toMutableList()
                    if (interfacePrefs.isClientTagEnabled()) {
                        baseTags.add(listOf("client", "Fire Wisp"))
                    }
                    val tags = com.wisp.app.repo.BlockClockRepository.appendBlockHeightTagIfEnabled(
                        baseTags,
                        enabled = interfacePrefs.isBlockHeightTagEnabled()
                    )
                    val repostEvent = s.signEvent(kind = 6, content = event.toJson(), tags = tags)
                    val msg = ClientMessage.event(repostEvent)
                    outboxRouter.publishToInbox(msg, event.pubkey)
                    eventRepo.addEvent(repostEvent)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitActionError("Repost", e)
            } finally {
                repostActionsInProgress.remove(event.id)
            }
        }
    }

    fun sendReaction(event: NostrEvent, content: String = "+") {
        toggleReaction(event, content)
    }

    fun toggleReaction(event: NostrEvent, emoji: String) {
        val s = getSigner() ?: return
        val myPubkey = s.pubkeyHex

        // NIP-17 private replies are reacted to with a gift-wrapped kind-7 rumor so
        // the target rumor id never lands on a public relay. v1 is add-only: if the
        // user has already reacted with this emoji we no-op rather than publishing a
        // gift-wrapped NIP-09 deletion (gift-wrapped deletion is a future enhancement).
        if (eventRepo.isPrivate(event.id)) {
            val existingEmoji = eventRepo.getUserReactionEmoji(event.id, myPubkey)
            if (existingEmoji != null) return
            val shortcodeMatch = Nip30.shortcodeRegex.matchEntire(emoji)
            val emojiUrl = if (shortcodeMatch != null) {
                val shortcode = shortcodeMatch.groupValues[1]
                customEmojiRepo.resolvedEmojis.value[shortcode]
            } else null
            scope.launch {
                try {
                    PrivateReactionPublisher.send(
                        signer = s,
                        relayPool = relayPool,
                        dmRepo = dmRepo,
                        relayListRepo = relayListRepo,
                        eventRepo = eventRepo,
                        targetEvent = event,
                        emoji = emoji,
                        emojiUrl = emojiUrl
                    )
                    _reactionSent.tryEmit(Unit)
                    customEmojiRepo.recordEmojiUsage(emoji)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emitActionError("Private reaction", e)
                }
            }
            return
        }

        val existingEventId = eventRepo.getUserReactionEventId(event.id, myPubkey, emoji)

        scope.launch {
            try {
                if (existingEventId != null) {
                    val tags = Nip09.buildDeletionTags(existingEventId, 7)
                    val deletionEvent = s.signEvent(kind = 5, content = "", tags = tags)
                    relayPool.sendToWriteRelays(ClientMessage.event(deletionEvent))
                    eventRepo.removeReaction(event.id, myPubkey, emoji)
                } else {
                    val shortcodeMatch = Nip30.shortcodeRegex.matchEntire(emoji)
                    var tags: List<List<String>> = if (shortcodeMatch != null) {
                        val shortcode = shortcodeMatch.groupValues[1]
                        val url = customEmojiRepo.resolvedEmojis.value[shortcode]
                        if (url != null) {
                            Nip25.buildReactionTagsWithEmoji(
                                event, CustomEmoji(shortcode, url)
                            )
                        } else {
                            Nip25.buildReactionTags(event)
                        }
                    } else {
                        Nip25.buildReactionTags(event)
                    }

                    if (interfacePrefs.isClientTagEnabled()) {
                        tags = tags + listOf(listOf("client", "Fire Wisp"))
                    }
                    tags = com.wisp.app.repo.BlockClockRepository.appendBlockHeightTagIfEnabled(
                        tags,
                        enabled = interfacePrefs.isBlockHeightTagEnabled()
                    )

                    val createdAt: Long
                    if (powPrefs.isReactionPowEnabled()) {
                        val pinned = System.currentTimeMillis() / 1000
                        val result = withContext(Dispatchers.Default) {
                            Nip13.mine(
                                pubkeyHex = myPubkey,
                                kind = 7,
                                content = emoji,
                                tags = tags,
                                targetDifficulty = powPrefs.getReactionDifficulty(),
                                createdAt = pinned
                            )
                        }
                        tags = result.tags
                        createdAt = result.createdAt
                    } else {
                        createdAt = System.currentTimeMillis() / 1000
                    }

                    val reactionEvent = s.signEvent(kind = 7, content = emoji, tags = tags, createdAt = createdAt)
                    val msg = ClientMessage.event(reactionEvent)
                    outboxRouter.publishToInbox(msg, event.pubkey)
                    eventRepo.addEvent(reactionEvent)
                    _reactionSent.tryEmit(Unit)
                    customEmojiRepo.recordEmojiUsage(emoji)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitActionError("Reaction", e)
            }
        }
    }

    fun togglePin(eventId: String) {
        if (pinRepo.isPinned(eventId)) {
            pinRepo.unpinEvent(eventId)
        } else {
            pinRepo.pinEvent(eventId)
        }
        publishPinList()
    }

    private fun publishPinList() {
        val s = getSigner() ?: return
        val ids = pinRepo.getPinnedIds()
        val hints = eventRepo.getRelayHintsForEvents(ids)
        val tags = Nip51.buildPinListTags(ids, relayHints = hints)
        scope.launch {
            try {
                val event = s.signEvent(kind = Nip51.KIND_PIN_LIST, content = "", tags = tags)
                relayPool.sendToWriteRelays(ClientMessage.event(event))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitActionError("Pin list update", e)
            }
        }
    }

    fun deleteEvent(eventId: String, kind: Int) {
        val s = getSigner() ?: return
        scope.launch {
            try {
                val tags = Nip09.buildDeletionTags(eventId, kind)
                val deletionEvent = s.signEvent(kind = 5, content = "", tags = tags)
                relayPool.sendToWriteRelays(ClientMessage.event(deletionEvent))
                deletedEventsRepo.markDeleted(eventId)
                eventRepo.removeEvent(eventId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitActionError("Delete note", e)
            }
        }
    }

    /**
     * Opens a subscription for zap receipts (kind 9735) targeting [eventId].
     * Kept open for 30s to catch the receipt whenever the LNURL provider publishes it.
     * Returns the subscription ID so the caller can close it early on failure.
     */
    fun subscribeZapReceipt(eventId: String): String {
        val subId = "zap-rcpt-${eventId.take(12)}"
        val filter = Filter(kinds = listOf(9735), eTags = listOf(eventId))
        relayPool.sendToReadRelays(ClientMessage.req(subId, filter))
        scope.launch {
            kotlinx.coroutines.delay(30_000)
            relayPool.closeOnAllRelays(subId)
        }
        return subId
    }

    /**
     * @param eventATag For parameterized replaceable events (e.g. kind 30311 live activities),
     *   pass the "a" tag value ("30311:pubkey:dTag"). Per NIP-57 the zap request must use an
     *   "a" tag instead of "e" so the receipt is associated with the addressable event.
     */
    fun sendZap(event: NostrEvent, amountMsats: Long, message: String = "", isAnonymous: Boolean = false, isPrivate: Boolean = false, extraRelayHints: List<String> = emptyList(), recipientOverride: String? = null, eventATag: String? = null) {
        // NIP-17 private reply targets must use DIP-03. The synthetic event's id is the
        // rumor id and its created_at is the rumor timestamp — both feed the existing
        // ephemeral derivation cleanly. Force the flag even if the caller forgot it so a
        // public-zap fallback can never leak the rumor id on public relays.
        @Suppress("NAME_SHADOWING")
        val isPrivate = isPrivate || eventRepo.isPrivate(event.id)
        val recipientPubkey = recipientOverride ?: event.pubkey
        val profileData = eventRepo.getProfileData(recipientPubkey)
        val lud16 = profileData?.lud16
        if (lud16.isNullOrBlank()) {
            _zapError.tryEmit("This user has no lightning address")
            return
        }
        // Reconnect wallet if credentials exist but not connected
        val wallet = getWalletProvider()
        if (wallet.hasConnection() && !wallet.isConnected.value) {
            wallet.connect()
        }
        scope.launch {
            _zapInProgress.value = _zapInProgress.value + event.id
            // Open receipt subscription BEFORE paying so we catch the 9735
            // even if the LNURL provider publishes it before NWC confirms
            val receiptSubId = if (eventATag != null) {
                // Addressable event — receipt will have an "a" tag, not "e"
                val subId = "zap-rcpt-${event.id.take(12)}"
                val filter = Filter(kinds = listOf(9735), aTags = listOf(eventATag))
                relayPool.sendToReadRelays(ClientMessage.req(subId, filter))
                scope.launch {
                    kotlinx.coroutines.delay(30_000)
                    relayPool.closeOnAllRelays(subId)
                }
                subId
            } else {
                subscribeZapReceipt(event.id)
            }
            // For private zaps, also subscribe on our DM relays — that's where
            // the LNURL will publish the receipt (per ZapSender's `relays` tag).
            // Subscriptions over DM relays go through NIP-42 AUTH automatically
            // via the relay's existing auth handshake.
            if (isPrivate && relayPool.hasDmRelays()) {
                val dmFilter = if (eventATag != null) {
                    Filter(kinds = listOf(9735), aTags = listOf(eventATag))
                } else {
                    Filter(kinds = listOf(9735), eTags = listOf(event.id))
                }
                relayPool.sendToDmRelays(ClientMessage.req("zap-rcpt-dm-${event.id.take(12)}", dmFilter))
            }
            // Also subscribe for receipt on extra relay hints (e.g. live stream chat relays)
            if (extraRelayHints.isNotEmpty()) {
                val hintFilter = if (eventATag != null) {
                    Filter(kinds = listOf(9735), aTags = listOf(eventATag))
                } else {
                    Filter(kinds = listOf(9735), eTags = listOf(event.id))
                }
                val hintSubId = "zap-rcpt-hint-${event.id.take(12)}"
                for (url in extraRelayHints) {
                    relayPool.sendToRelayOrEphemeral(url, ClientMessage.req(hintSubId, hintFilter))
                }
                scope.launch {
                    kotlinx.coroutines.delay(30_000)
                    relayPool.closeOnAllRelays(hintSubId)
                }
            }
            // For addressable events (e.g. live streams), use "a" tag instead of "e" tag
            // per NIP-57 so the receipt is properly associated with the event.
            val zapExtraTags = if (eventATag != null) listOf(listOf("a", eventATag)) else emptyList()
            val result = zapSender.sendZap(
                recipientLud16 = lud16,
                recipientPubkey = recipientPubkey,
                eventId = if (eventATag != null) null else event.id,
                amountMsats = amountMsats,
                message = message,
                isAnonymous = isAnonymous,
                isPrivate = isPrivate,
                extraTags = zapExtraTags,
                extraRelayHints = extraRelayHints,
                eventCreatedAt = event.created_at
            )
            _zapInProgress.value = _zapInProgress.value - event.id
            result.fold(
                onSuccess = {
                    val myPubkey = if (isAnonymous) "" else (getUserPubkey() ?: "")
                    eventRepo.addOptimisticZap(event.id, myPubkey, amountMsats / 1000, message, isPrivate)
                    _zapSuccess.tryEmit(event.id)
                },
                onFailure = { e ->
                    if (isPaymentInFlight(e)) {
                        // Payment was sent but we lost the connection before confirmation.
                        // Treat as success to avoid prompting the user to pay again.
                        val myPubkey = if (isAnonymous) "" else (getUserPubkey() ?: "")
                        eventRepo.addOptimisticZap(event.id, myPubkey, amountMsats / 1000, message, isPrivate)
                        _zapSuccess.tryEmit(event.id)
                    } else {
                        _zapError.tryEmit(e.message ?: "Zap failed")
                        // Close receipt subscription on failure
                        relayPool.closeOnAllRelays(receiptSubId)
                        if (isPrivate) relayPool.closeOnAllRelays("zap-rcpt-dm-${event.id.take(12)}")
                    }
                }
            )
        }
    }

    fun sendZapToPubkey(
        pubkey: String,
        amountMsats: Long,
        message: String = "",
        isAnonymous: Boolean = false,
        rumorId: String? = null
    ) {
        val lud16 = eventRepo.getProfileData(pubkey)?.lud16
        if (lud16.isNullOrBlank()) {
            _zapError.tryEmit("This user has no lightning address")
            return
        }
        val wallet = getWalletProvider()
        if (wallet.hasConnection() && !wallet.isConnected.value) wallet.connect()
        scope.launch {
            _zapInProgress.value = _zapInProgress.value + pubkey
            val result = zapSender.sendZap(
                recipientLud16 = lud16,
                recipientPubkey = pubkey,
                eventId = rumorId,
                amountMsats = amountMsats,
                message = message,
                isAnonymous = isAnonymous,
                isPrivate = false
            )
            _zapInProgress.value = _zapInProgress.value - pubkey
            result.fold(
                onSuccess = { _zapSuccess.tryEmit(pubkey) },
                onFailure = { e ->
                    if (isPaymentInFlight(e)) {
                        _zapSuccess.tryEmit(pubkey)
                    } else {
                        _zapError.tryEmit(e.message ?: "Zap failed")
                    }
                }
            )
        }
    }

    /**
     * Returns true if the exception indicates the payment request was sent
     * but we lost the wallet response (e.g. connection drop, cancellation).
     * In this case the payment is likely in-flight and we should NOT show
     * an error to avoid prompting the user to pay again.
     */
    private fun isPaymentInFlight(e: Throwable): Boolean {
        // CancellationException means the coroutine/connection was cancelled
        // after the pay request was already dispatched to the wallet.
        if (e is kotlinx.coroutines.CancellationException) return true
        // Wallet-returned errors (INSUFFICIENT_BALANCE, etc.) are plain Exceptions
        // with the error code in the message — those are real failures.
        return false
    }

    fun publishPollVote(pollEventId: String, optionIds: List<String>) {
        val s = getSigner() ?: return
        scope.launch {
            try {
                val tags = Nip88.buildResponseTags(pollEventId, optionIds).toMutableList()
                if (interfacePrefs.isClientTagEnabled()) {
                    tags.add(listOf("client", "Fire Wisp"))
                }
                val event = s.signEvent(kind = Nip88.KIND_POLL_RESPONSE, content = "", tags = tags)
                val msg = ClientMessage.event(event)
                // Send to our write relays
                relayPool.sendToWriteRelays(msg)
                // Also send to the poll's specified relays per NIP-88
                val pollEvent = eventRepo.getEvent(pollEventId)
                if (pollEvent != null) {
                    for (url in Nip88.cappedPollRelays(pollEvent)) {
                        relayPool.sendToRelayOrEphemeral(url, msg)
                    }
                }
                // Optimistically add to eventRepo so UI updates immediately
                eventRepo.addEvent(event)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitActionError("Poll vote", e)
            }
        }
    }

    fun sendZapPollVote(
        pollEvent: NostrEvent,
        optionIndex: Int,
        amountMsats: Long,
        message: String = "",
        isAnonymous: Boolean = false
    ) {
        val profileData = eventRepo.getProfileData(pollEvent.pubkey)
        val lud16 = profileData?.lud16
        if (lud16.isNullOrBlank()) {
            _zapError.tryEmit("This user has no lightning address")
            return
        }
        val wallet = getWalletProvider()
        if (wallet.hasConnection() && !wallet.isConnected.value) {
            wallet.connect()
        }
        scope.launch {
            _zapInProgress.value = _zapInProgress.value + pollEvent.id
            val receiptSubId = subscribeZapReceipt(pollEvent.id)
            val pollOptionTag = listOf("poll_option", optionIndex.toString())
            val result = zapSender.sendZap(
                recipientLud16 = lud16,
                recipientPubkey = pollEvent.pubkey,
                eventId = pollEvent.id,
                amountMsats = amountMsats,
                message = message,
                isAnonymous = isAnonymous,
                extraTags = listOf(pollOptionTag)
            )
            _zapInProgress.value = _zapInProgress.value - pollEvent.id
            result.fold(
                onSuccess = {
                    _zapSuccess.tryEmit(pollEvent.id)
                },
                onFailure = { e ->
                    if (isPaymentInFlight(e)) {
                        _zapSuccess.tryEmit(pollEvent.id)
                    } else {
                        _zapError.tryEmit(e.message ?: "Zap poll vote failed")
                        relayPool.closeOnAllRelays(receiptSubId)
                    }
                }
            )
        }
    }
}
