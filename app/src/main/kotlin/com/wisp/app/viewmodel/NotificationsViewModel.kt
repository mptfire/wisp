package com.wisp.app.viewmodel

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wisp.app.nostr.ClientMessage
import com.wisp.app.nostr.DmMessage
import com.wisp.app.nostr.Filter
import com.wisp.app.nostr.FlatNotificationItem
import com.wisp.app.nostr.FollowSet
import com.wisp.app.nostr.Nip17
import com.wisp.app.nostr.Nip51
import com.wisp.app.nostr.NostrSigner
import com.wisp.app.nostr.NotificationGroup
import com.wisp.app.nostr.NotificationSummary
import com.wisp.app.nostr.NotificationType
import com.wisp.app.nostr.ProfileData
import com.wisp.app.nostr.SignerCancelledException
import com.wisp.app.nostr.hexToByteArray
import com.wisp.app.nostr.toHex
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.DmRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.ExtendedNetworkRepository
import com.wisp.app.repo.InterfacePreferences
import com.wisp.app.repo.KeyRepository
import com.wisp.app.repo.ListRepository
import com.wisp.app.repo.MentionCandidate
import com.wisp.app.repo.MentionSearchRepository
import com.wisp.app.repo.NotificationRepository
import com.wisp.app.repo.PowPreferences
import com.wisp.app.repo.ProfileRepository
import com.wisp.app.repo.RelayListRepository
import com.wisp.app.R
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.wisp.app.nostr.Nip19
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class NotificationFilter(val labelResId: Int) {
    REPLIES(R.string.filter_replies),
    REACTIONS(R.string.filter_reactions),
    ZAPS(R.string.filter_zaps),
    REPOSTS(R.string.filter_reposts),
    MENTIONS(R.string.filter_mentions),
    VOTES(R.string.filter_votes),
    DMS(R.string.filter_dms)
}

enum class NotificationTimeframe(val label: String, val durationSeconds: Long?) {
    H24("24h", 86_400L),
    D7("7d", 7L * 86_400L),
    D30("30d", 30L * 86_400L),
    ALL("All", null)
}

enum class NotificationAudienceFilter(val labelResId: Int) {
    HOME(R.string.notif_audience_your_feed),
    FOLLOWS(R.string.tab_follows),
    EXTENDED(R.string.tab_extended),
    LIST(R.string.tab_list)
}

data class NotificationChartPoint(
    val label: String,
    val value: Long
)

sealed interface NotificationDisplayRow {
    val key: String
    val latestTimestamp: Long

    data class Single(val item: FlatNotificationItem) : NotificationDisplayRow {
        override val key: String get() = item.id
        override val latestTimestamp: Long get() = item.timestamp
    }

    data class GroupedNoteActivity(
        val referencedEventId: String,
        val zaps: List<FlatNotificationItem>,
        val reposts: List<FlatNotificationItem>,
        val reactions: List<FlatNotificationItem>,
        val votes: List<FlatNotificationItem> = emptyList(),
        override val latestTimestamp: Long
    ) : NotificationDisplayRow {
        override val key: String get() = "group:$referencedEventId"
        val totalZapSats: Long get() = zaps.sumOf { it.totalZapSats }
        val totalInteractions: Int get() = zaps.size + reposts.size + reactions.size + votes.size
    }
}

class NotificationsViewModel(app: Application) : AndroidViewModel(app) {

    private val settingsPrefs = app.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE)

    companion object {
        private const val PREF_NOTIFICATION_FILTER = "notification_filter"
        private const val PREF_ENABLED_NOTIF_TYPES = "enabled_notif_types"
        private const val PREF_CHAT_ROOMS_NOTIF_ENABLED = "chat_rooms_notif_enabled"

        /**
         * Remove legacy per-type notification filter keys written by older builds so
         * stale filter selections can never silently hide notifications, while leaving
         * the active `notif_sound_enabled` preference untouched.
         */
        internal fun clearLegacyNotificationFilterPrefs(prefs: SharedPreferences) {
            if (prefs.contains(PREF_ENABLED_NOTIF_TYPES) || prefs.contains(PREF_NOTIFICATION_FILTER)) {
                prefs.edit()
                    .remove(PREF_ENABLED_NOTIF_TYPES)
                    .remove(PREF_NOTIFICATION_FILTER)
                    .apply()
            }
        }

        internal fun filterFlatNotifications(
            scoped: List<FlatNotificationItem>,
            chatEnabled: Boolean,
            summarySelected: Set<NotificationFilter>
        ): List<FlatNotificationItem> = scoped
            .filter { item ->
                if (item.groupChatId != null && !chatEnabled) return@filter false
                if (summarySelected.isEmpty()) true
                else filterForType(item.type) in summarySelected
            }
            .sortedByDescending { it.timestamp }

        fun groupNotificationsByNote(items: List<FlatNotificationItem>): List<NotificationDisplayRow> {
            val groupedBuckets = LinkedHashMap<String, MutableList<FlatNotificationItem>>()
            val singles = mutableListOf<NotificationDisplayRow.Single>()

            for (item in items) {
                val canGroup = (item.type == NotificationType.ZAP ||
                    item.type == NotificationType.REPOST ||
                    item.type == NotificationType.REACTION ||
                    item.type == NotificationType.VOTE) &&
                    item.referencedEventId.isNotBlank() &&
                    item.groupChatId == null &&
                    item.zapPollOptionIndex == null
                if (canGroup) {
                    groupedBuckets.getOrPut(item.referencedEventId) { mutableListOf() }.add(item)
                } else {
                    singles.add(NotificationDisplayRow.Single(item))
                }
            }

            val rows = ArrayList<NotificationDisplayRow>(singles.size + groupedBuckets.size)
            rows.addAll(singles)
            for ((eventId, bucket) in groupedBuckets) {
                if (bucket.size == 1) {
                    rows.add(NotificationDisplayRow.Single(bucket[0]))
                } else {
                    val zaps = bucket
                        .filter { it.type == NotificationType.ZAP }
                        .sortedWith(compareByDescending<FlatNotificationItem> { it.totalZapSats }.thenByDescending { it.timestamp })
                    val reposts = bucket
                        .filter { it.type == NotificationType.REPOST }
                        .sortedByDescending { it.timestamp }
                    val reactions = bucket
                        .filter { it.type == NotificationType.REACTION }
                        .sortedByDescending { it.timestamp }
                    val votes = bucket
                        .filter { it.type == NotificationType.VOTE }
                        .sortedByDescending { it.timestamp }
                    val latestTs = bucket.maxOf { it.timestamp }
                    rows.add(
                        NotificationDisplayRow.GroupedNoteActivity(
                            referencedEventId = eventId,
                            zaps = zaps,
                            reposts = reposts,
                            reactions = reactions,
                            votes = votes,
                            latestTimestamp = latestTs
                        )
                    )
                }
            }
            rows.sortByDescending { it.latestTimestamp }
            return rows
        }

        fun filterForType(type: NotificationType): NotificationFilter = when (type) {
            NotificationType.REPLY -> NotificationFilter.REPLIES
            NotificationType.REACTION, NotificationType.DM_REACTION -> NotificationFilter.REACTIONS
            NotificationType.ZAP, NotificationType.SCRUPLE_TIP, NotificationType.DM_ZAP, NotificationType.PROFILE_ZAP -> NotificationFilter.ZAPS
            NotificationType.REPOST -> NotificationFilter.REPOSTS
            NotificationType.MENTION, NotificationType.QUOTE -> NotificationFilter.MENTIONS
            NotificationType.VOTE -> NotificationFilter.VOTES
            NotificationType.DM -> NotificationFilter.DMS
        }

        fun filterByAudience(
            items: List<FlatNotificationItem>,
            audience: NotificationAudienceFilter,
            isFollowing: (String) -> Boolean,
            isInExtended: (String) -> Boolean,
            listMembers: Set<String> = emptySet(),
            selfPubkey: String? = null
        ): List<FlatNotificationItem> = when (audience) {
            NotificationAudienceFilter.HOME -> items
            NotificationAudienceFilter.FOLLOWS -> items.filter {
                (selfPubkey != null && it.actorPubkey == selfPubkey) || isFollowing(it.actorPubkey)
            }
            NotificationAudienceFilter.EXTENDED -> items.filter {
                (selfPubkey != null && it.actorPubkey == selfPubkey) ||
                    isFollowing(it.actorPubkey) ||
                    isInExtended(it.actorPubkey)
            }
            NotificationAudienceFilter.LIST -> if (listMembers.isEmpty()) {
                emptyList()
            } else {
                items.filter { it.actorPubkey in listMembers }
            }
        }

        fun computeSummaryForItems(
            items: List<FlatNotificationItem>,
            timeframe: NotificationTimeframe,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): NotificationSummary {
            val cutoff = timeframe.durationSeconds?.let { nowSec - it } ?: Long.MIN_VALUE
            var replyCount = 0
            var reactionCount = 0
            var zapCount = 0
            var zapSats = 0L
            var repostCount = 0
            var mentionCount = 0
            var quoteCount = 0
            var dmCount = 0
            for (item in items) {
                if (item.timestamp < cutoff) continue
                when (item.type) {
                    NotificationType.REPLY -> replyCount++
                    NotificationType.REACTION, NotificationType.DM_REACTION -> reactionCount++
                    NotificationType.ZAP, NotificationType.DM_ZAP, NotificationType.PROFILE_ZAP -> {
                        zapCount++
                        zapSats += item.zapSats
                    }
                    NotificationType.SCRUPLE_TIP -> zapCount++
                    NotificationType.REPOST -> repostCount++
                    NotificationType.MENTION -> mentionCount++
                    NotificationType.QUOTE -> quoteCount++
                    NotificationType.DM -> dmCount++
                    NotificationType.VOTE -> Unit
                }
            }
            return NotificationSummary(
                replyCount = replyCount,
                reactionCount = reactionCount,
                zapCount = zapCount,
                zapSats = zapSats,
                repostCount = repostCount,
                mentionCount = mentionCount,
                quoteCount = quoteCount,
                dmCount = dmCount
            )
        }

        fun computeChartBuckets(
            items: List<FlatNotificationItem>,
            filter: NotificationFilter,
            timeframe: NotificationTimeframe,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): List<NotificationChartPoint> {
            val matching = items.filter { filterForType(it.type) == filter }
            val startSec = when (val dur = timeframe.durationSeconds) {
                null -> {
                    val oldest = matching.minOfOrNull { it.timestamp } ?: (nowSec - 7L * 86_400L)
                    minOf(oldest, nowSec - 86_400L)
                }
                else -> nowSec - dur
            }
            val spanSec = (nowSec - startSec).coerceAtLeast(1L)
            val bucketCount = when (timeframe) {
                NotificationTimeframe.H24 -> 12
                NotificationTimeframe.D7 -> 7
                NotificationTimeframe.D30 -> 15
                NotificationTimeframe.ALL -> 12
            }
            val totals = LongArray(bucketCount)
            for (item in matching) {
                if (item.timestamp < startSec || item.timestamp > nowSec) continue
                val rel = (item.timestamp - startSec).toDouble() / spanSec.toDouble()
                val idx = (rel * bucketCount).toInt().coerceIn(0, bucketCount - 1)
                totals[idx] += if (filter == NotificationFilter.ZAPS) item.zapSats.coerceAtLeast(0L) else 1L
            }
            return List(bucketCount) { i ->
                val label = when {
                    i == bucketCount - 1 -> "now"
                    timeframe == NotificationTimeframe.H24 && i % 3 == 0 -> "-${24 - i * 2}h"
                    timeframe == NotificationTimeframe.D7 && i % 2 == 0 -> "-${7 - i}d"
                    timeframe == NotificationTimeframe.D30 && i % 5 == 0 -> "-${30 - i * 2}d"
                    timeframe == NotificationTimeframe.ALL && i == 0 -> {
                        val days = (spanSec / 86_400L).coerceAtLeast(1L)
                        "-${days}d"
                    }
                    else -> ""
                }
                NotificationChartPoint(label = label, value = totals[i])
            }
        }
    }

    private val emptyNotificationsFlow = MutableStateFlow<List<NotificationGroup>>(emptyList())
    private val emptyUnreadFlow = MutableStateFlow(false)
    private val emptyFlatFlow = MutableStateFlow<List<FlatNotificationItem>>(emptyList())
    private val emptyListsFlow = MutableStateFlow<List<FollowSet>>(emptyList())
    private val emptyFollowListFlow = MutableStateFlow<List<com.wisp.app.nostr.Nip02.FollowEntry>>(emptyList())
    private val emptyExtendedNetworkFlow = MutableStateFlow<com.wisp.app.repo.ExtendedNetworkCache?>(null)
    private val emptyUnitSharedFlow = MutableSharedFlow<Unit>()
    private val emptyIntSharedFlow = MutableSharedFlow<Int>()

    val notifications: StateFlow<List<NotificationGroup>>
        get() = notifRepo?.notifications ?: emptyNotificationsFlow

    val hasUnread: StateFlow<Boolean>
        get() = notifRepo?.hasUnread ?: emptyUnreadFlow

    val zapReceived: SharedFlow<Unit>
        get() = notifRepo?.zapReceived ?: emptyUnitSharedFlow

    val replyReceived: SharedFlow<Unit>
        get() = notifRepo?.replyReceived ?: emptyUnitSharedFlow

    val notifReceived: SharedFlow<Int>
        get() = notifRepo?.notifReceived ?: emptyIntSharedFlow

    val dmReceived: SharedFlow<Unit>
        get() = dmRepo?.dmReceived ?: emptyUnitSharedFlow

    val flatNotifications: StateFlow<List<FlatNotificationItem>>
        get() = notifRepo?.flatNotifications ?: emptyFlatFlow

    val eventRepository: EventRepository?
        get() = eventRepo

    val contactRepository: ContactRepository?
        get() = contactRepo

    private val _timeframe = MutableStateFlow(NotificationTimeframe.H24)
    val timeframe: StateFlow<NotificationTimeframe> = _timeframe

    private val _audienceFilter = MutableStateFlow(NotificationAudienceFilter.HOME)
    val audienceFilter: StateFlow<NotificationAudienceFilter> = _audienceFilter

    private val _selectedList = MutableStateFlow<FollowSet?>(null)
    val selectedList: StateFlow<FollowSet?> = _selectedList

    val ownLists: StateFlow<List<FollowSet>>
        get() = listRepo?.ownLists ?: emptyListsFlow

    private val _scopedFlatNotifications = MutableStateFlow<List<FlatNotificationItem>>(emptyList())
    val scopedFlatNotifications: StateFlow<List<FlatNotificationItem>> = _scopedFlatNotifications

    private val _combinedSummary = MutableStateFlow(NotificationSummary())
    val summary: StateFlow<NotificationSummary> = _combinedSummary
    val summary24h: StateFlow<NotificationSummary> = _combinedSummary

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    /** In-memory summary-bar toggle selection (never mutates persisted Settings prefs). */
    private val _selectedSummaryFilters = MutableStateFlow<Set<NotificationFilter>>(emptySet())
    val selectedSummaryFilters: StateFlow<Set<NotificationFilter>> = _selectedSummaryFilters

    private val _chatRoomsEnabled = MutableStateFlow(settingsPrefs.getBoolean(PREF_CHAT_ROOMS_NOTIF_ENABLED, true))
    val chatRoomsEnabled: StateFlow<Boolean> = _chatRoomsEnabled

    private val _filteredFlatNotifications = MutableStateFlow<List<FlatNotificationItem>>(emptyList())
    val filteredFlatNotifications: StateFlow<List<FlatNotificationItem>> = _filteredFlatNotifications

    private val _displayRows = MutableStateFlow<List<NotificationDisplayRow>>(emptyList())
    val displayRows: StateFlow<List<NotificationDisplayRow>> = _displayRows

    private val _dismissedPinnedPollIds = MutableStateFlow<Set<String>>(emptySet())
    val dismissedPinnedPollIds: StateFlow<Set<String>> = _dismissedPinnedPollIds

    fun dismissPinnedPoll(pollId: String) {
        _dismissedPinnedPollIds.value = _dismissedPinnedPollIds.value + pollId
    }

    private var notifRepo: NotificationRepository? = null
    private var eventRepo: EventRepository? = null
    private var contactRepo: ContactRepository? = null
    private var dmRepo: DmRepository? = null
    private var relayPool: RelayPool? = null
    private var relayListRepo: RelayListRepository? = null
    private var powPrefs: PowPreferences? = null
    private var extendedNetworkRepo: ExtendedNetworkRepository? = null
    private var listRepo: ListRepository? = null
    private val keyRepo = KeyRepository(getApplication())

    // ── Mention search ──────────────────────────────────────────────────
    private var mentionSearchRepo: MentionSearchRepository? = null
    private var mentionStartIndex: Int = -1

    private val _mentionQuery = MutableStateFlow<String?>(null)
    val mentionQuery: StateFlow<String?> = _mentionQuery

    private val _mentionCandidates = MutableStateFlow<List<MentionCandidate>>(emptyList())
    val mentionCandidates: StateFlow<List<MentionCandidate>> = _mentionCandidates

    // ── Row expansion / feed style ──────────────────────────────────────

    private val interfacePrefs = InterfacePreferences(app)

    private val _feedStyle = MutableStateFlow(interfacePrefs.getNotificationFeedStyle())
    val feedStyle: StateFlow<InterfacePreferences.NotificationFeedStyle> = _feedStyle

    private val _groupedByNote = MutableStateFlow(interfacePrefs.isNotificationsGrouped())
    val groupedByNote: StateFlow<Boolean> = _groupedByNote

    /**
     * Rows the user manually folded shut while the feed is
     * [InterfacePreferences.NotificationFeedStyle.EXPANDED] — the inverse of
     * [expandedItemId], and without the accordion constraint, so collapsing one
     * row leaves the rest open. Session-only: what persists is the style
     * itself, not per-row state.
     */
    private val _collapsedItemIds = MutableStateFlow<Set<String>>(emptySet())
    val collapsedItemIds: StateFlow<Set<String>> = _collapsedItemIds

    /**
     * Id of the single open row while the feed is
     * [InterfacePreferences.NotificationFeedStyle.COMPACT] (or of the open DM
     * row in either style), or null when none is open — opening one closes any
     * other.
     */
    private val _expandedItemId = MutableStateFlow<String?>(null)
    val expandedItemId: StateFlow<String?> = _expandedItemId

    /**
     * Interface settings writes the style straight to prefs, so mirror it back
     * into [feedStyle] rather than leaving this view model — which outlives the
     * notifications screen — holding the value from when it was created.
     */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            InterfacePreferences.KEY_NOTIFICATION_FEED_STYLE -> {
                val style = interfacePrefs.getNotificationFeedStyle()
                if (style != _feedStyle.value) applyFeedStyle(style)
            }
            InterfacePreferences.KEY_NOTIFICATIONS_GROUPED -> {
                val grouped = interfacePrefs.isNotificationsGrouped()
                if (grouped != _groupedByNote.value) {
                    _groupedByNote.value = grouped
                    _collapsedItemIds.value = emptySet()
                    _expandedItemId.value = null
                }
            }
        }
    }

    init {
        clearLegacyNotificationFilterPrefs(settingsPrefs)
        settingsPrefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onCleared() {
        settingsPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onCleared()
    }

    fun isRowKeyExpanded(
        rowKey: String,
        autoExpand: Boolean,
        style: InterfacePreferences.NotificationFeedStyle,
        collapsedIds: Set<String>,
        expandedId: String?
    ): Boolean =
        if (style == InterfacePreferences.NotificationFeedStyle.EXPANDED && autoExpand) {
            rowKey !in collapsedIds
        } else {
            expandedId == rowKey
        }

    fun toggleRowKeyExpansion(rowKey: String, autoExpand: Boolean) {
        if (_feedStyle.value == InterfacePreferences.NotificationFeedStyle.EXPANDED && autoExpand) {
            val collapsed = _collapsedItemIds.value
            _collapsedItemIds.value =
                if (rowKey in collapsed) collapsed - rowKey else collapsed + rowKey
        } else {
            _expandedItemId.value = if (_expandedItemId.value == rowKey) null else rowKey
        }
    }

    /**
     * Whether [item]'s detail should render. Resolved against state the caller
     * has already collected ([feedStyle], [collapsedItemIds], [expandedItemId])
     * so rows recompose when any of it changes.
     *
     * In EXPANDED every row is open unless the user folded it shut; in COMPACT
     * only the accordion's single open row is.
     */
    fun isRowExpanded(
        item: FlatNotificationItem,
        style: InterfacePreferences.NotificationFeedStyle,
        collapsedIds: Set<String>,
        expandedId: String?
    ): Boolean = isRowKeyExpanded(item.id, autoExpands(item), style, collapsedIds, expandedId)

    /** Flip [item]'s open/closed state within the current style. */
    fun toggleRowExpansion(item: FlatNotificationItem) =
        toggleRowKeyExpansion(item.id, autoExpands(item))

    fun toggleGroupedByNote() = setGroupedByNote(!_groupedByNote.value)

    fun setGroupedByNote(grouped: Boolean) {
        if (grouped == _groupedByNote.value) return
        _groupedByNote.value = grouped
        _collapsedItemIds.value = emptySet()
        _expandedItemId.value = null
        interfacePrefs.setNotificationsGrouped(grouped)
    }

    fun toggleFeedStyle() {
        val next = if (_feedStyle.value == InterfacePreferences.NotificationFeedStyle.COMPACT) {
            InterfacePreferences.NotificationFeedStyle.EXPANDED
        } else {
            InterfacePreferences.NotificationFeedStyle.COMPACT
        }
        setFeedStyle(next)
    }

    /**
     * Switch list density and persist it. Per-row overrides accumulated under
     * the previous style are dropped so the new style starts from its own
     * baseline (everything open / everything closed).
     */
    fun setFeedStyle(style: InterfacePreferences.NotificationFeedStyle) {
        if (style == _feedStyle.value) return
        applyFeedStyle(style)
        interfacePrefs.setNotificationFeedStyle(style)
    }

    private fun applyFeedStyle(style: InterfacePreferences.NotificationFeedStyle) {
        _feedStyle.value = style
        _collapsedItemIds.value = emptySet()
        _expandedItemId.value = null
    }

    /**
     * DM rows stay shut until tapped even in the expanded feed: their expansion
     * is a live conversation with its own composer, so opening every one at
     * once would stack the screen with message threads and text fields.
     */
    private fun autoExpands(item: FlatNotificationItem): Boolean =
        item.type != NotificationType.DM

    /**
     * Resets account-scoped UI filter state when switching or logging out of accounts
     * so private NIP-51 lists and row expansion state never leak across accounts.
     */
    fun resetForAccountSwitch() {
        _selectedList.value = null
        _audienceFilter.value = NotificationAudienceFilter.HOME
        _timeframe.value = NotificationTimeframe.H24
        _selectedSummaryFilters.value = emptySet()
        _collapsedItemIds.value = emptySet()
        _expandedItemId.value = null
        _scopedFlatNotifications.value = emptyList()
    }

    private var combinesStarted = false

    fun init(
        notificationRepository: NotificationRepository,
        eventRepository: EventRepository,
        contactRepository: ContactRepository,
        dmRepository: DmRepository? = null,
        relayPool: RelayPool? = null,
        relayListRepository: RelayListRepository? = null,
        powPreferences: PowPreferences? = null,
        profileRepository: ProfileRepository? = null,
        eventPersistence: com.wisp.app.db.EventPersistence? = null,
        extendedNetworkRepository: ExtendedNetworkRepository? = null,
        listRepository: ListRepository? = null
    ) {
        notifRepo = notificationRepository
        eventRepo = eventRepository
        contactRepo = contactRepository
        dmRepo = dmRepository
        this.relayPool = relayPool
        relayListRepo = relayListRepository
        powPrefs = powPreferences
        extendedNetworkRepo = extendedNetworkRepository
        listRepo = listRepository
        if (profileRepository != null && relayPool != null) {
            mentionSearchRepo = MentionSearchRepository(profileRepository, contactRepository, relayPool, keyRepo).also {
                it.eventPersistence = eventPersistence
            }
            viewModelScope.launch {
                mentionSearchRepo!!.candidates.collect { _mentionCandidates.value = it }
            }
        }
        if (!combinesStarted) {
            combinesStarted = true
            startPeriodicRefresh()
            startFilterCombine()
            startSummaryCombine()
        }
    }

    private fun startPeriodicRefresh() {
        viewModelScope.launch {
            while (true) {
                delay(60_000L)
                notifRepo?.refreshSplits()
            }
        }
    }

    private val dmNotifications: StateFlow<List<FlatNotificationItem>>
        get() = dmRepo?.dmNotifications ?: emptyFlatFlow

    private data class AudienceCriteria(
        val audience: NotificationAudienceFilter,
        val selectedList: FollowSet?,
        val followPubkeys: Set<String>,
        val extendedPubkeys: Set<String>?
    )

    private fun startFilterCombine() {
        val followListFlow = contactRepo?.followList ?: emptyFollowListFlow
        val extendedCacheFlow = extendedNetworkRepo?.cachedNetwork ?: emptyExtendedNetworkFlow
        val audienceCriteriaFlow = combine(
            _audienceFilter,
            _selectedList,
            followListFlow,
            extendedCacheFlow
        ) { audience, list, follows, extCache ->
            AudienceCriteria(
                audience = audience,
                selectedList = list,
                followPubkeys = follows.mapTo(HashSet(follows.size)) { it.pubkey },
                extendedPubkeys = extCache?.qualifiedPubkeys
            )
        }
        viewModelScope.launch {
            combine(
                flatNotifications,
                dmNotifications,
                audienceCriteriaFlow
            ) { items, dmItems, criteria ->
                filterByAudience(
                    items = items + dmItems,
                    audience = criteria.audience,
                    isFollowing = { pk -> pk in criteria.followPubkeys || isFollowing(pk) },
                    isInExtended = { pk ->
                        val cached = criteria.extendedPubkeys
                        if (cached != null) pk in cached
                        else extendedNetworkRepo?.isInQualifiedNetwork(pk) == true
                    },
                    listMembers = criteria.selectedList?.members ?: emptySet(),
                    selfPubkey = keyRepo.getPubkeyHex()
                )
            }.collect { scoped -> _scopedFlatNotifications.value = scoped }
        }
        viewModelScope.launch {
            combine(
                _scopedFlatNotifications,
                _chatRoomsEnabled,
                _selectedSummaryFilters
            ) { scoped, chatEnabled, summarySelected ->
                collapseSameActorZapSpam(
                    filterFlatNotifications(scoped, chatEnabled, summarySelected)
                )
            }.collect { filtered -> _filteredFlatNotifications.value = filtered }
        }
        viewModelScope.launch {
            combine(
                _filteredFlatNotifications,
                _groupedByNote
            ) { flat, grouped ->
                if (grouped) groupNotificationsByNote(flat)
                else flat.map { NotificationDisplayRow.Single(it) }
            }.collect { rows -> _displayRows.value = rows }
        }
    }

    /**
     * Folds consecutive zaps from the same actor against the same note into
     * one row so a sender spamming 1-sat zaps can't drown out everything else.
     * Walks `items` in the order given (newest-first by the caller), so the
     * most-recent zap becomes the primary and older duplicates ride along in
     * `mergedZaps`. Only `NotificationType.ZAP` with a non-empty
     * `referencedEventId` participates — DM_ZAP / PROFILE_ZAP have nothing
     * to dedupe against.
     *
     * Mirrors the iOS `NotificationsViewModel.filteredItems` collapse logic
     * in PR barrydeen/wisp-ios#161; see the iOS file for the design notes.
     */
    private fun collapseSameActorZapSpam(items: List<FlatNotificationItem>): List<FlatNotificationItem> {
        val result = mutableListOf<FlatNotificationItem>()
        val zapIndexByKey = mutableMapOf<String, Int>()
        for (item in items) {
            if (item.type == NotificationType.ZAP && item.referencedEventId.isNotEmpty()) {
                val key = "${item.actorPubkey}|${item.referencedEventId}"
                val idx = zapIndexByKey[key]
                if (idx != null) {
                    val primary = result[idx]
                    result[idx] = primary.copy(mergedZaps = primary.mergedZaps + item)
                } else {
                    zapIndexByKey[key] = result.size
                    result.add(item)
                }
            } else {
                result.add(item)
            }
        }
        return result
    }

    private fun startSummaryCombine() {
        viewModelScope.launch {
            combine(_scopedFlatNotifications, _timeframe) { scoped, tf ->
                computeSummaryForItems(scoped, tf)
            }.collect { _combinedSummary.value = it }
        }
    }

    fun setAudienceFilter(filter: NotificationAudienceFilter) {
        _audienceFilter.value = filter
        if (filter != NotificationAudienceFilter.LIST) {
            _selectedList.value = null
        }
    }

    fun setSelectedList(followSet: FollowSet) {
        _selectedList.value = followSet
        _audienceFilter.value = NotificationAudienceFilter.LIST
    }

    fun setTimeframe(tf: NotificationTimeframe) {
        _timeframe.value = tf
    }

    fun computeChartData(
        filter: NotificationFilter,
        tf: NotificationTimeframe = _timeframe.value
    ): List<NotificationChartPoint> =
        computeChartBuckets(_scopedFlatNotifications.value, filter, tf)

    /** Independent 1-tap toggle for the 6 Notifications summary icons (in-memory only; never mutates Settings). */
    fun toggleSummaryFilter(filter: NotificationFilter) {
        val current = _selectedSummaryFilters.value
        _selectedSummaryFilters.value = if (filter in current) current - filter else current + filter
    }

    fun toggleChatRooms() {
        val newValue = !_chatRoomsEnabled.value
        _chatRoomsEnabled.value = newValue
        settingsPrefs.edit().putBoolean(PREF_CHAT_ROOMS_NOTIF_ENABLED, newValue).apply()
    }

    fun isFollowing(pubkey: String): Boolean {
        return contactRepo?.isFollowing(pubkey) ?: false
    }

    fun refresh(onRefresh: () -> Unit) {
        _isRefreshing.value = true
        onRefresh()
        viewModelScope.launch {
            delay(3000)
            _isRefreshing.value = false
        }
    }

    fun markRead() {
        notifRepo?.markRead()
    }

    fun getProfileData(pubkey: String): ProfileData? {
        return eventRepo?.getProfileData(pubkey)
    }

    // ── Mention autocomplete ──────────────────────────────────────────────

    fun detectMentionQuery(value: TextFieldValue) {
        val text = value.text
        val cursor = value.selection.start

        if (cursor == 0 || text.isEmpty()) {
            clearMentionState()
            return
        }

        var atIndex = -1
        for (i in (cursor - 1) downTo 0) {
            val c = text[i]
            if (c == '@') {
                if (i == 0 || text[i - 1].isWhitespace()) {
                    atIndex = i
                }
                break
            }
            if (c.isWhitespace()) break
        }

        if (atIndex == -1) {
            clearMentionState()
            return
        }

        mentionStartIndex = atIndex
        val query = text.substring(atIndex + 1, cursor)
        _mentionQuery.value = query
        mentionSearchRepo?.search(query, viewModelScope)
    }

    fun selectMention(candidate: MentionCandidate, currentText: String, cursorPos: Int): TextFieldValue {
        if (mentionStartIndex < 0 || mentionStartIndex > currentText.length) {
            clearMentionState()
            return TextFieldValue(currentText, TextRange(cursorPos))
        }

        val nprofile = "nostr:" + Nip19.nprofileEncode(candidate.profile.pubkey)
        val before = currentText.substring(0, mentionStartIndex)
        val after = if (cursorPos < currentText.length) currentText.substring(cursorPos) else ""
        val newText = before + nprofile + " " + after
        val newCursor = before.length + nprofile.length + 1

        clearMentionState()
        return TextFieldValue(newText, TextRange(newCursor))
    }

    fun clearMentionState() {
        _mentionQuery.value = null
        mentionStartIndex = -1
        mentionSearchRepo?.clear()
    }

    // ── Inline DM Send ──────────────────────────────────────────────────

    private val _dmSending = MutableStateFlow(false)
    val dmSending: StateFlow<Boolean> = _dmSending

    fun sendDmReaction(peerPubkey: String, rumorId: String, senderPubkey: String, emoji: String, signer: NostrSigner? = null) {
        if (rumorId.isBlank()) return
        val pool = relayPool ?: return
        val repo = dmRepo ?: return

        viewModelScope.launch(Dispatchers.Default) {
            try {
                val recipientDmRelays = fetchRecipientDmRelays(peerPubkey, pool, repo)
                val deliveryRelays = resolveDeliveryRelays(peerPubkey, recipientDmRelays, pool)

                if (signer != null) {
                    val wrap = Nip17.createDmReactionRemote(signer, peerPubkey, rumorId, senderPubkey, emoji)
                    sendToDeliveryRelays(pool, deliveryRelays, ClientMessage.event(wrap))
                    val selfWrap = Nip17.createDmReactionRemote(signer, signer.pubkeyHex, rumorId, senderPubkey, emoji)
                    if (pool.hasDmRelays()) pool.sendToDmRelays(ClientMessage.event(selfWrap))
                    else pool.sendToWriteRelays(ClientMessage.event(selfWrap))
                } else {
                    val keypair = keyRepo.getKeypair() ?: return@launch
                    val wrap = Nip17.createDmReaction(keypair.privkey, keypair.pubkey, peerPubkey.hexToByteArray(), rumorId, senderPubkey, emoji)
                    sendToDeliveryRelays(pool, deliveryRelays, ClientMessage.event(wrap))
                    val selfWrap = Nip17.createDmReaction(keypair.privkey, keypair.pubkey, keypair.pubkey, rumorId, senderPubkey, emoji)
                    if (pool.hasDmRelays()) pool.sendToDmRelays(ClientMessage.event(selfWrap))
                    else pool.sendToWriteRelays(ClientMessage.event(selfWrap))
                }
            } catch (e: SignerCancelledException) {
                Log.w("NotifVM", "DM reaction signing cancelled", e)
            } catch (e: Exception) {
                Log.w("NotifVM", "DM reaction failed", e)
            }
        }
    }

    fun sendDm(peerPubkey: String, content: String, signer: NostrSigner? = null) {
        val text = content.trim()
        if (text.isBlank() || _dmSending.value) return
        val pool = relayPool ?: return
        val repo = dmRepo ?: return

        _dmSending.value = true

        viewModelScope.launch(Dispatchers.Default) {
            try {
                val recipientDmRelays = fetchRecipientDmRelays(peerPubkey, pool, repo)
                val deliveryRelays = resolveDeliveryRelays(peerPubkey, recipientDmRelays, pool)

                val dmPowEnabled = powPrefs?.isDmPowEnabled() == true
                val dmDifficulty = if (dmPowEnabled) powPrefs?.getDmDifficulty() ?: 0 else 0

                if (signer != null) {
                    // Remote signer mode
                    val recipientWrap = Nip17.createGiftWrapRemote(
                        signer = signer,
                        recipientPubkeyHex = peerPubkey,
                        message = text,
                        targetDifficulty = dmDifficulty
                    )
                    val recipientMsg = ClientMessage.event(recipientWrap)
                    val sentRelayUrls = sendToDeliveryRelays(pool, deliveryRelays, recipientMsg)

                    val selfWrap = Nip17.createGiftWrapRemote(
                        signer = signer,
                        recipientPubkeyHex = signer.pubkeyHex,
                        message = text,
                        rumorPTag = peerPubkey,
                        targetDifficulty = dmDifficulty
                    )
                    val selfMsg = ClientMessage.event(selfWrap)
                    if (pool.hasDmRelays()) pool.sendToDmRelays(selfMsg)
                    else pool.sendToWriteRelays(selfMsg)

                    val convKey = DmRepository.conversationKey(listOf(peerPubkey, signer.pubkeyHex))
                    val dmMsg = DmMessage(
                        id = "${recipientWrap.id}:${System.currentTimeMillis() / 1000}",
                        senderPubkey = signer.pubkeyHex,
                        content = text,
                        createdAt = System.currentTimeMillis() / 1000,
                        giftWrapId = recipientWrap.id,
                        relayUrls = sentRelayUrls,
                        participants = listOf(peerPubkey)
                    )
                    repo.addMessage(dmMsg, convKey)
                    repo.markGiftWrapSeen(selfWrap.id, dmMsg.id)
                } else {
                    // Local signer mode
                    val keypair = keyRepo.getKeypair() ?: return@launch
                    val senderPubkeyHex = keypair.pubkey.toHex()

                    val recipientWrap = Nip17.createGiftWrap(
                        senderPrivkey = keypair.privkey,
                        senderPubkey = keypair.pubkey,
                        recipientPubkey = peerPubkey.hexToByteArray(),
                        message = text,
                        targetDifficulty = dmDifficulty
                    )
                    val recipientMsg = ClientMessage.event(recipientWrap)
                    val sentRelayUrls = sendToDeliveryRelays(pool, deliveryRelays, recipientMsg)

                    val selfWrap = Nip17.createGiftWrap(
                        senderPrivkey = keypair.privkey,
                        senderPubkey = keypair.pubkey,
                        recipientPubkey = keypair.pubkey,
                        message = text,
                        rumorPTag = peerPubkey,
                        targetDifficulty = dmDifficulty
                    )
                    val selfMsg = ClientMessage.event(selfWrap)
                    if (pool.hasDmRelays()) pool.sendToDmRelays(selfMsg)
                    else pool.sendToWriteRelays(selfMsg)

                    val convKey = DmRepository.conversationKey(listOf(peerPubkey, senderPubkeyHex))
                    val dmMsg = DmMessage(
                        id = "${recipientWrap.id}:${System.currentTimeMillis() / 1000}",
                        senderPubkey = senderPubkeyHex,
                        content = text,
                        createdAt = System.currentTimeMillis() / 1000,
                        giftWrapId = recipientWrap.id,
                        relayUrls = sentRelayUrls,
                        participants = listOf(peerPubkey)
                    )
                    repo.addMessage(dmMsg, convKey)
                    repo.markGiftWrapSeen(selfWrap.id, dmMsg.id)
                }
            } catch (e: SignerCancelledException) {
                Log.w("NotifVM", "DM signing cancelled", e)
            } catch (e: Exception) {
                Log.w("NotifVM", "DM send failed", e)
            } finally {
                _dmSending.value = false
            }
        }
    }

    private suspend fun fetchRecipientDmRelays(
        peerPubkey: String,
        pool: RelayPool,
        repo: DmRepository
    ): List<String> {
        repo.getCachedDmRelays(peerPubkey)?.let { return it }

        val subId = "dm_relay_${peerPubkey.take(8)}"
        val filter = Filter(
            kinds = listOf(Nip51.KIND_DM_RELAYS),
            authors = listOf(peerPubkey),
            limit = 1
        )
        val reqMsg = ClientMessage.req(subId, filter)
        for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
            pool.sendToRelayOrEphemeral(url, reqMsg, skipBadCheck = true)
        }
        pool.sendToAll(reqMsg)

        val result = withTimeoutOrNull(4000L) {
            pool.relayEvents.first { it.subscriptionId == subId }
        }

        val closeMsg = ClientMessage.close(subId)
        for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
            pool.sendToRelay(url, closeMsg)
        }
        pool.sendToAll(closeMsg)

        if (result != null) {
            val urls = Nip51.parseRelaySet(result.event)
            if (urls.isNotEmpty()) {
                repo.cacheDmRelays(peerPubkey, urls)
                return urls
            }
        }
        return emptyList()
    }

    private suspend fun resolveDeliveryRelays(
        peerPubkey: String,
        recipientDmRelays: List<String>,
        pool: RelayPool
    ): List<String> {
        if (recipientDmRelays.isNotEmpty()) return recipientDmRelays

        if (relayListRepo?.hasRelayList(peerPubkey) != true) {
            fetchPeerRelayList(peerPubkey, pool)
        }
        relayListRepo?.getReadRelays(peerPubkey)?.takeIf { it.isNotEmpty() }?.let { return it }
        relayListRepo?.getWriteRelays(peerPubkey)?.takeIf { it.isNotEmpty() }?.let { return it }
        return pool.getWriteRelayUrls()
    }

    private suspend fun fetchPeerRelayList(peerPubkey: String, pool: RelayPool) {
        val repo = relayListRepo ?: return
        val subId = "rl_${peerPubkey.take(8)}"
        val filter = Filter(kinds = listOf(10002), authors = listOf(peerPubkey), limit = 1)
        val reqMsg = ClientMessage.req(subId, filter)
        for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
            pool.sendToRelayOrEphemeral(url, reqMsg, skipBadCheck = true)
        }
        pool.sendToAll(reqMsg)

        val result = withTimeoutOrNull(4000L) {
            pool.relayEvents.first { it.subscriptionId == subId }
        }

        val closeMsg = ClientMessage.close(subId)
        for (url in RelayConfig.DEFAULT_INDEXER_RELAYS) {
            pool.sendToRelay(url, closeMsg)
        }
        pool.sendToAll(closeMsg)

        if (result != null) repo.updateFromEvent(result.event)
    }

    private suspend fun sendToDeliveryRelays(
        pool: RelayPool,
        deliveryRelays: List<String>,
        message: String
    ): Set<String> {
        for (url in deliveryRelays) pool.markDmDeliveryTarget(url)
        val sent = mutableSetOf<String>()
        for (url in deliveryRelays) {
            try {
                if (pool.sendToRelayOrEphemeral(url, message, skipBadCheck = true)) {
                    sent.add(url)
                }
            } catch (e: Exception) {
                Log.w("NotifVM", "Failed to send DM to $url", e)
            }
        }
        return sent
    }
}
