package com.wisp.app.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wisp.app.nostr.Nip02
import com.wisp.app.nostr.Nip05
import com.wisp.app.nostr.toNpub
import com.wisp.app.nostr.Nip69
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import com.wisp.app.R
import com.wisp.app.relay.RelayConfig
import com.wisp.app.relay.RelayPool
import com.wisp.app.repo.ContactRepository
import com.wisp.app.repo.EventRepository
import com.wisp.app.repo.MuteRepository
import com.wisp.app.repo.TranslationRepository
import com.wisp.app.repo.TranslationState
import com.wisp.app.ui.component.FollowButton
import com.wisp.app.ui.component.NoteActions
import com.wisp.app.ui.component.NsecPasteGuard
import com.wisp.app.ui.component.PostCard
import com.wisp.app.ui.component.ProfilePicture
import com.wisp.app.viewmodel.DirectMatch
import com.wisp.app.viewmodel.DirectTarget
import com.wisp.app.viewmodel.RelayOption
import com.wisp.app.viewmodel.SearchFilter
import com.wisp.app.viewmodel.SearchStatus
import com.wisp.app.viewmodel.SearchViewModel
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    relayPool: RelayPool,
    eventRepo: EventRepository,
    muteRepo: MuteRepository? = null,
    contactRepo: ContactRepository? = null,
    onProfileClick: (String) -> Unit,
    onNoteClick: (NostrEvent) -> Unit,
    onQuotedNoteClick: ((String) -> Unit)? = null,
    onReply: (NostrEvent) -> Unit = {},
    onReact: (NostrEvent, String) -> Unit = { _, _ -> },
    onRepost: (NostrEvent) -> Unit = {},
    onQuote: (NostrEvent) -> Unit = {},
    onZap: (NostrEvent) -> Unit = {},
    zapInProgress: Set<String> = emptySet(),
    zapAnimatingIds: Set<String> = emptySet(),
    onToggleFollow: (String) -> Unit = {},
    onHashtagClick: ((String) -> Unit)? = null,
    onBlockUser: (String) -> Unit = {},
    userPubkey: String? = null,
    listedIds: Set<String> = emptySet(),
    onAddToList: (String) -> Unit = {},
    onDeleteEvent: (String, Int) -> Unit = { _, _ -> },
    translationRepo: TranslationRepository? = null,
    autoTranslate: Boolean = false,
    onPollVote: (String, List<String>) -> Unit = { _, _ -> },
    onZapPollVote: (String, Int) -> Unit = { _, _ -> },
    onAddEmojiSet: ((String, String) -> Unit)? = null,
    onRemoveEmojiSet: ((String, String) -> Unit)? = null,
    isEmojiSetAdded: ((String, String) -> Boolean)? = null,
    nip05Repo: com.wisp.app.repo.Nip05Repository? = null,
    onOpenRoute: (String) -> Unit = {}
) {
    val query by viewModel.query.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val users by viewModel.users.collectAsState()
    val notes by viewModel.notes.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val searchStatus by viewModel.searchStatus.collectAsState()
    val widerSearch by viewModel.widerSearch.collectAsState()
    val useWotSearch by viewModel.useWotSearch.collectAsState()
    val cachedWot by remember(eventRepo.extendedNetworkRepo) {
        eventRepo.extendedNetworkRepo?.cachedNetwork ?: MutableStateFlow(null)
    }.collectAsState()
    val hasCachedWot = cachedWot != null
    val selectedRelayOption by viewModel.selectedRelayOption.collectAsState()
    val selectedRelayUrl by viewModel.selectedRelayUrl.collectAsState()
    val searchRelays by viewModel.searchRelays.collectAsState()
    val authorFilter by viewModel.authorFilter.collectAsState()
    val authorSearchResults by viewModel.authorSearchResults.collectAsState()
    val isAuthorSearching by viewModel.isAuthorSearching.collectAsState()
    val directMatch by viewModel.directMatch.collectAsState()
    val searchedQuery by viewModel.searchedQuery.collectAsState()
    val filtersActive = selectedRelayOption != RelayOption.DEFAULT || authorFilter != null || widerSearch

    val profileVersion by eventRepo.profileVersion.collectAsState()
    val reactionVersion by eventRepo.reactionVersion.collectAsState()
    val repostVersion by eventRepo.repostVersion.collectAsState()
    val zapVersion by eventRepo.zapVersion.collectAsState()
    val followList by remember(contactRepo) {
        contactRepo?.followList ?: MutableStateFlow<List<Nip02.FollowEntry>>(emptyList())
    }.collectAsState()

    val noteActions = remember(userPubkey, onHashtagClick) {
        NoteActions(
            onHashtagClick = onHashtagClick,
            onProfileClick = onProfileClick,
            onNoteClick = { eventId -> onQuotedNoteClick?.invoke(eventId) },
            userPubkey = userPubkey,
            onAddEmojiSet = onAddEmojiSet,
            onRemoveEmojiSet = onRemoveEmojiSet,
            isEmojiSetAdded = isEmojiSetAdded,
            onPollVote = onPollVote,
            nip05Repo = nip05Repo,
        )
    }

    var advancedExpanded by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        try { focusRequester.requestFocus() } catch (_: IllegalStateException) {}
        // Seed search refs so debounced auto-search works before first manual search
        viewModel.initSearchRefs(relayPool, eventRepo, muteRepo)
        if (authorFilter != null && notes.isEmpty() && !isSearching) {
            viewModel.search(query, relayPool, eventRepo, muteRepo)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Segmented tab: All | Profiles (N) | Notes (M)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                            .padding(4.dp)
                    ) {
                        val allLabel = stringResource(R.string.tab_all)
                        val peopleLabel = if (users.isNotEmpty()) {
                            "${stringResource(R.string.tab_people)} (${users.size})"
                        } else stringResource(R.string.tab_people)
                        val notesLabel = if (notes.isNotEmpty()) {
                            "${stringResource(R.string.tab_notes)} (${notes.size})"
                        } else stringResource(R.string.tab_notes)

                        SearchTab(
                            label = allLabel,
                            icon = Icons.Default.Search,
                            selected = filter == SearchFilter.ALL,
                            onClick = { viewModel.selectFilter(SearchFilter.ALL) },
                            modifier = Modifier.weight(1f)
                        )
                        SearchTab(
                            label = peopleLabel,
                            icon = Icons.Default.AccountCircle,
                            selected = filter == SearchFilter.PEOPLE,
                            onClick = { viewModel.selectFilter(SearchFilter.PEOPLE) },
                            modifier = Modifier.weight(1f)
                        )
                        SearchTab(
                            label = notesLabel,
                            icon = Icons.Default.Forum,
                            selected = filter == SearchFilter.NOTES,
                            onClick = { viewModel.selectFilter(SearchFilter.NOTES) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Search bar + filter toggle
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TextField(
                            value = query,
                            onValueChange = { new -> if (!NsecPasteGuard.blockIfNsec(query, new)) viewModel.updateQuery(new) },
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.title_search)) },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                            },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.clearQuery() }) {
                                        Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.btn_clear), modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            shape = RoundedCornerShape(50),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val match = directMatch
                                    val route = match?.route
                                    if (route != null && match.target !is DirectTarget.Hashtag) {
                                        onOpenRoute(route)
                                    } else {
                                        viewModel.search(query, relayPool, eventRepo, muteRepo)
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                        )
                        IconButton(onClick = { advancedExpanded = !advancedExpanded }) {
                            BadgedBox(badge = { if (filtersActive && !advancedExpanded) Badge() }) {
                                Icon(
                                    Icons.Default.Tune,
                                    contentDescription = stringResource(R.string.cd_search_filters),
                                    tint = if (advancedExpanded || filtersActive) MaterialTheme.colorScheme.primary
                                           else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Quick filter row: Wider search checkbox (when WoT cache active) + active Author chip
                    if (hasCachedWot || authorFilter != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (hasCachedWot) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clickable { viewModel.toggleWiderSearch() }
                                        .padding(end = 4.dp)
                                ) {
                                    Checkbox(
                                        checked = widerSearch,
                                        onCheckedChange = { viewModel.setWiderSearch(it) },
                                        modifier = Modifier.size(32.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.search_wider_checkbox),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                if (!widerSearch) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Shield,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Text(
                                                text = stringResource(R.string.search_status_wot_active),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                            authorFilter?.let { author ->
                                InputChip(
                                    selected = true,
                                    onClick = { viewModel.clearAuthorFilter() },
                                    label = {
                                        Text(
                                            author.displayString,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = stringResource(R.string.cd_clear_author),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            AnimatedVisibility(visible = advancedExpanded) {
                Column {
                    RelaySelector(
                        searchRelays = searchRelays,
                        selectedOption = selectedRelayOption,
                        selectedRelayUrl = selectedRelayUrl,
                        onSelectDefault = { viewModel.selectDefaultRelay() },
                        onSelectAllRelays = { viewModel.selectAllRelays() },
                        onSelectRelay = { viewModel.selectRelay(it) },
                        onAddRelay = { viewModel.addSearchRelay(it) },
                        onRemoveRelay = { viewModel.removeSearchRelay(it) }
                    )
                    if (userPubkey != null) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = useWotSearch,
                                onClick = { viewModel.toggleUseWotSearch() },
                                label = { Text(stringResource(R.string.search_wot_brainstorm)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Shield,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                    if (filter != SearchFilter.PEOPLE) {
                        Spacer(modifier = Modifier.height(6.dp))
                        AuthorFilter(
                            authorFilter = authorFilter,
                            authorSearchResults = authorSearchResults,
                            isAuthorSearching = isAuthorSearching,
                            onQueryAuthors = { viewModel.searchAuthorsDebounced(it, relayPool, eventRepo) },
                            onSearchAuthors = { viewModel.searchAuthors(it, relayPool, eventRepo) },
                            onSelectAuthor = { viewModel.setAuthorFilter(it) },
                            onClearAuthor = { viewModel.clearAuthorFilter() }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            // Status / Error banner when relays failed or local-only results shown
            when (val status = searchStatus) {
                is SearchStatus.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = status.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.retrySearch() }) {
                                Text(stringResource(R.string.search_retry))
                            }
                        }
                    }
                }
                is SearchStatus.Ready -> if (status.note != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = status.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.retrySearch() }) {
                                Text(stringResource(R.string.search_retry))
                            }
                        }
                    }
                }
                else -> {}
            }

            // Results
            val visibleUsers = if (filter == SearchFilter.NOTES) emptyList() else users
            val visibleNotes = if (filter == SearchFilter.PEOPLE) emptyList() else notes
            val hasResults = visibleUsers.isNotEmpty() || visibleNotes.isNotEmpty() || directMatch != null
            val hasSearchedCurrent = searchedQuery == query.trim() && (searchedQuery.isNotEmpty() || authorFilter != null)

            when {
                !hasResults && isSearching -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }

                !hasResults && hasSearchedCurrent && !isSearching -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            stringResource(R.string.error_no_results_found),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { viewModel.retrySearch() }) {
                            Text(stringResource(R.string.search_retry))
                        }
                    }
                }

                !hasResults -> {
                    val activeRelaysCount = searchRelays.ifEmpty { RelayConfig.DEFAULT_SEARCH_RELAYS }.size
                    val reachLabel = when (selectedRelayOption) {
                        RelayOption.DEFAULT -> stringResource(R.string.search_status_default_relays, activeRelaysCount)
                        RelayOption.ALL_RELAYS -> stringResource(R.string.search_status_all_relays)
                        RelayOption.INDIVIDUAL -> selectedRelayUrl?.removePrefix("wss://")
                            ?: stringResource(R.string.search_status_default_relays, activeRelaysCount)
                    }
                    val statusSummary = if (userPubkey != null && useWotSearch) {
                        "$reachLabel · ${stringResource(R.string.search_status_wot_active)}"
                    } else {
                        reachLabel
                    }

                    val quickTips = listOf(
                        Triple("#bitcoin", "#bitcoin ", stringResource(R.string.search_tip_hashtag)),
                        Triple("from:@", "from:@", stringResource(R.string.search_tip_from)),
                        Triple("\"phrase\"", "\"", stringResource(R.string.search_tip_phrase)),
                        Triple("-word", "-", stringResource(R.string.search_tip_exclude)),
                        Triple("kind:article", "kind:article ", stringResource(R.string.search_tip_kind)),
                        Triple("since:7d", "since:7d ", stringResource(R.string.search_tip_since))
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = statusSummary,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.search_status_filters_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.search_tips_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                quickTips.forEach { (pill, insertText, hint) ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                viewModel.updateQuery(insertText)
                                                try { focusRequester.requestFocus() } catch (_: IllegalStateException) {}
                                            }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = pill,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                        Text(
                                            text = hint,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.search_hint_direct),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                else -> {
                    val translationVersion by translationRepo?.version?.collectAsState()
                        ?: remember { androidx.compose.runtime.mutableIntStateOf(0) }
                    val pollVoteVersion by eventRepo.pollVoteVersion.collectAsState()
                    val sortedUsers = remember(visibleUsers, followList) {
                        visibleUsers.sortedByDescending { contactRepo?.isFollowing(it.pubkey) == true }
                    }
                    val noteResult: @Composable (NostrEvent) -> Unit = { event ->
                        val translationState = remember(translationVersion, event.id) {
                            translationRepo?.getState(event.id) ?: TranslationState()
                        }
                        val pollVoteCounts = remember(pollVoteVersion, event.id) {
                            if (event.kind == 1068) eventRepo.getPollVoteCounts(event.id) else emptyMap()
                        }
                        val pollTotalVotes = remember(pollVoteVersion, event.id) {
                            if (event.kind == 1068) eventRepo.getPollTotalVotes(event.id) else 0
                        }
                        val userPollVotes = remember(pollVoteVersion, event.id) {
                            if (event.kind == 1068) eventRepo.getUserPollVotes(event.id) else emptyList()
                        }
                        val zapPollSatsCounts = remember(pollVoteVersion, event.id) {
                            if (event.kind == 6969) eventRepo.getZapPollSatsCounts(event.id) else emptyMap()
                        }
                        val zapPollTotalSats = remember(pollVoteVersion, event.id) {
                            if (event.kind == 6969) eventRepo.getZapPollTotalSats(event.id) else 0L
                        }
                        val userZapPollVote = remember(pollVoteVersion, event.id) {
                            if (event.kind == 6969) eventRepo.getUserZapPollVote(event.id) else null
                        }
                        SearchNoteItem(
                            event = event,
                            eventRepo = eventRepo,
                            profileVersion = profileVersion,
                            reactionVersion = reactionVersion,
                            repostVersion = repostVersion,
                            zapVersion = zapVersion,
                            isZapAnimating = event.id in zapAnimatingIds,
                            isZapInProgress = event.id in zapInProgress,
                            followList = followList,
                            contactRepo = contactRepo,
                            userPubkey = userPubkey,
                            isOwnEvent = event.pubkey == userPubkey,
                            noteActions = noteActions,
                            onReply = { onReply(event) },
                            onProfileClick = { onProfileClick(event.pubkey) },
                            onNoteClick = { onNoteClick(event) },
                            onQuotedNoteClick = onQuotedNoteClick,
                            onReact = { emoji -> onReact(event, emoji) },
                            onRepost = { onRepost(event) },
                            onQuote = { onQuote(event) },
                            onZap = { onZap(event) },
                            onFollowAuthor = { onToggleFollow(event.pubkey) },
                            onBlockAuthor = { onBlockUser(event.pubkey) },
                            onAddToList = { onAddToList(event.id) },
                            isInList = event.id in listedIds,
                            onDelete = { onDeleteEvent(event.id, event.kind) },
                            translationState = translationState,
                            onTranslate = { translationRepo?.translate(event.id, event.content) },
                            autoTranslate = autoTranslate,
                            pollVoteCounts = pollVoteCounts,
                            pollTotalVotes = pollTotalVotes,
                            userPollVotes = userPollVotes,
                            onPollVote = { optionIds -> onPollVote(event.id, optionIds) },
                            zapPollSatsCounts = zapPollSatsCounts,
                            zapPollTotalSats = zapPollTotalSats,
                            userZapPollVote = userZapPollVote,
                            onZapPollVote = { idx -> onZapPollVote(event.id, idx) }
                        )
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (isSearching) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            directMatch?.let { match ->
                                item(key = "direct", contentType = "direct") {
                                    DirectMatchItem(
                                        match = match,
                                        isFollowing = match.pubkey != null &&
                                            followList.any { it.pubkey == match.pubkey },
                                        onOpenRoute = onOpenRoute,
                                        onToggleFollow = onToggleFollow,
                                        noteResult = noteResult
                                    )
                                    HorizontalDivider()
                                }
                            }
                            if (filter == SearchFilter.PEOPLE) {
                                items(sortedUsers, key = { it.pubkey }, contentType = { "user" }) { profile ->
                                    UserResultItem(
                                        profile = profile,
                                        isFollowing = followList.any { it.pubkey == profile.pubkey },
                                        onClick = { onProfileClick(profile.pubkey) },
                                        onToggleFollow = { onToggleFollow(profile.pubkey) }
                                    )
                                }
                            } else if (filter == SearchFilter.NOTES) {
                                items(visibleNotes, key = { it.id }, contentType = { "post" }) { event ->
                                    noteResult(event)
                                }
                            } else {
                                // SearchFilter.ALL: top Profiles preview + Notes below
                                if (sortedUsers.isNotEmpty()) {
                                    val previewUsers = sortedUsers.take(5)
                                    items(previewUsers, key = { "u-${it.pubkey}" }, contentType = { "user" }) { profile ->
                                        UserResultItem(
                                            profile = profile,
                                            isFollowing = followList.any { it.pubkey == profile.pubkey },
                                            onClick = { onProfileClick(profile.pubkey) },
                                            onToggleFollow = { onToggleFollow(profile.pubkey) }
                                        )
                                    }
                                    if (sortedUsers.size > previewUsers.size) {
                                        item(key = "more-users", contentType = "action") {
                                            TextButton(
                                                onClick = { viewModel.selectFilter(SearchFilter.PEOPLE) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp)
                                            ) {
                                                Text("${stringResource(R.string.tab_people)} (${sortedUsers.size})")
                                            }
                                        }
                                    }
                                    if (visibleNotes.isNotEmpty()) {
                                        item(key = "all-divider", contentType = "divider") {
                                            HorizontalDivider()
                                        }
                                    }
                                }
                                items(visibleNotes, key = { it.id }, contentType = { "post" }) { event ->
                                    noteResult(event)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Top result for a pasted identifier. Kind 1 notes render as a full card and
 * profiles as a user row; anything else (loading, not found, other kinds) gets
 * a compact row that opens [DirectMatch.route] when there is one.
 */
@Composable
private fun DirectMatchItem(
    match: DirectMatch,
    isFollowing: Boolean,
    onOpenRoute: (String) -> Unit,
    onToggleFollow: (String) -> Unit,
    noteResult: @Composable (NostrEvent) -> Unit
) {
    val event = match.event
    val pubkey = match.pubkey
    val route = match.route
    val isProfileRoute = route?.startsWith("profile/") == true
    when {
        match.target is DirectTarget.Hashtag && route != null -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenRoute(route) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Tag,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    stringResource(R.string.search_open_hashtag_feed, match.target.tag),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        event != null && event.kind == 1 -> noteResult(event)
        isProfileRoute && pubkey != null && match.profile != null -> UserResultItem(
            profile = match.profile,
            isFollowing = isFollowing,
            onClick = { onOpenRoute(route!!) },
            onToggleFollow = { onToggleFollow(pubkey) }
        )
        else -> {
            val npub = remember(pubkey) {
                pubkey?.let { runCatching { it.toNpub() }.getOrNull() }
            }
            val title = when {
                event != null -> event.tags.firstOrNull { it.size > 1 && it[0] == "title" }?.get(1)
                    ?: event.content.take(120).ifBlank { null }
                    ?: stringResource(R.string.search_direct_open_note)
                match.profile != null -> match.profile.displayString
                isProfileRoute -> npub?.let { it.take(16) + "…" + it.takeLast(6) }
                    ?: stringResource(R.string.search_direct_open_profile)
                match.target is DirectTarget.Nip05Address && !match.isLoading ->
                    stringResource(R.string.search_direct_nip05_not_found, match.target.identifier)
                else -> null
            }
            val subtitle = when {
                match.isLoading -> stringResource(R.string.search_direct_looking_up)
                route == null && (event != null || match.target is DirectTarget.Entity) ->
                    stringResource(R.string.search_direct_unsupported)
                isProfileRoute && match.profile == null -> stringResource(R.string.search_direct_profile_not_found)
                route != null && event == null -> stringResource(R.string.search_direct_note_not_found)
                else -> null
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (route != null) Modifier.clickable { onOpenRoute(route) } else Modifier)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (match.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        if (isProfileRoute) Icons.Default.AccountCircle else Icons.Default.Forum,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (title != null) {
                        Text(
                            title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (route != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(
                            if (isProfileRoute) R.string.search_direct_open_profile
                            else R.string.search_direct_open_note
                        ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchTab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                RoundedCornerShape(50)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.width(6.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}

@Composable
private fun SearchNoteItem(
    event: NostrEvent,
    eventRepo: EventRepository,
    profileVersion: Int,
    reactionVersion: Int,
    repostVersion: Int,
    zapVersion: Int,
    isZapAnimating: Boolean,
    isZapInProgress: Boolean,
    followList: List<Nip02.FollowEntry>,
    contactRepo: ContactRepository?,
    userPubkey: String?,
    isOwnEvent: Boolean,
    noteActions: NoteActions?,
    onReply: () -> Unit,
    onProfileClick: () -> Unit,
    onNoteClick: () -> Unit,
    onQuotedNoteClick: ((String) -> Unit)?,
    onReact: (String) -> Unit,
    onRepost: () -> Unit,
    onQuote: () -> Unit = {},
    onZap: () -> Unit,
    onFollowAuthor: () -> Unit,
    onBlockAuthor: () -> Unit,
    onAddToList: () -> Unit,
    isInList: Boolean,
    onDelete: () -> Unit,
    translationState: TranslationState,
    onTranslate: () -> Unit,
    autoTranslate: Boolean = false,
    pollVoteCounts: Map<String, Int>,
    pollTotalVotes: Int,
    userPollVotes: List<String>,
    onPollVote: (List<String>) -> Unit,
    zapPollSatsCounts: Map<Int, Long> = emptyMap(),
    zapPollTotalSats: Long = 0L,
    userZapPollVote: Int? = null,
    onZapPollVote: (Int) -> Unit = {},
) {
    val profile = remember(profileVersion, event.pubkey) { eventRepo.getProfileData(event.pubkey) }
    val likeCount = remember(reactionVersion, event.id) { eventRepo.getReactionCount(event.id) }
    val userEmojis = remember(reactionVersion, event.id, userPubkey) {
        userPubkey?.let { eventRepo.getUserReactionEmojis(event.id, it) } ?: emptySet()
    }
    val repostCount = remember(repostVersion, event.id) { eventRepo.getRepostCount(event.id) }
    val hasUserReposted = remember(repostVersion, event.id) { eventRepo.hasUserReposted(event.id) }
    val zapSats = remember(zapVersion, event.id) { eventRepo.getZapSats(event.id) }
    val hasUserZapped = remember(zapVersion, event.id) { eventRepo.hasUserZapped(event.id) }
    val isFollowingAuthor = remember(followList, event.pubkey) {
        contactRepo?.isFollowing(event.pubkey) == true
    }
    PostCard(
        event = event,
        profile = profile,
        likeCount = likeCount,
        userReactionEmojis = userEmojis,
        repostCount = repostCount,
        hasUserReposted = hasUserReposted,
        isFollowingAuthor = isFollowingAuthor,
        onReply = onReply,
        onProfileClick = onProfileClick,
        onNavigateToProfile = noteActions?.onProfileClick,
        onNoteClick = onNoteClick,
        onQuotedNoteClick = onQuotedNoteClick,
        onReact = onReact,
        onRepost = onRepost,
        onQuote = onQuote,
        onZap = onZap,
        hasUserZapped = hasUserZapped,
        zapSats = zapSats,
        isZapAnimating = isZapAnimating,
        isZapInProgress = isZapInProgress,
        eventRepo = eventRepo,
        isOwnEvent = isOwnEvent,
        onFollowAuthor = onFollowAuthor,
        onBlockAuthor = onBlockAuthor,
        onAddToList = onAddToList,
        isInList = isInList,
        onDelete = onDelete,
        translationState = translationState,
        onTranslate = onTranslate,
        autoTranslate = autoTranslate,
        pollVoteCounts = pollVoteCounts,
        pollTotalVotes = pollTotalVotes,
        userPollVotes = userPollVotes,
        onPollVote = onPollVote,
        zapPollSatsCounts = zapPollSatsCounts,
        zapPollTotalSats = zapPollTotalSats,
        userZapPollVote = userZapPollVote,
        onZapPollVote = onZapPollVote,
        noteActions = noteActions,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RelaySelector(
    searchRelays: List<String>,
    selectedOption: RelayOption,
    selectedRelayUrl: String?,
    onSelectDefault: () -> Unit,
    onSelectAllRelays: () -> Unit,
    onSelectRelay: (String) -> Unit,
    onAddRelay: (String) -> Boolean,
    onRemoveRelay: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }

    val defaultLabel = stringResource(R.string.search_default_relays_label)
    val displayText = when (selectedOption) {
        RelayOption.DEFAULT -> "$defaultLabel (${RelayConfig.DEFAULT_SEARCH_RELAYS.size})"
        RelayOption.ALL_RELAYS -> stringResource(R.string.tab_all_relays)
        RelayOption.INDIVIDUAL -> selectedRelayUrl?.removePrefix("wss://") ?: ""
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        OutlinedTextField(
            value = displayText,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.placeholder_search_relay)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )

        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            // Multi-relay defaults
            DropdownMenuItem(
                text = { Text("$defaultLabel (${RelayConfig.DEFAULT_SEARCH_RELAYS.size})") },
                onClick = {
                    onSelectDefault()
                    expanded = false
                }
            )

            if (searchRelays.isNotEmpty()) {
                HorizontalDivider()
            }

            // User's kind-10007 search relays
            searchRelays.distinct().forEach { url ->
                DropdownMenuItem(
                    text = {
                        Text(
                            url.removePrefix("wss://"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { onRemoveRelay(url) },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.cd_remove_relay),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    },
                    onClick = {
                        onSelectRelay(url)
                        expanded = false
                    }
                )
            }

            HorizontalDivider()

            // All relays option
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tab_all_relays)) },
                onClick = {
                    onSelectAllRelays()
                    expanded = false
                }
            )

            HorizontalDivider()

            // Add new relay
            DropdownMenuItem(
                text = { Text(stringResource(R.string.cd_add_new)) },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                onClick = {
                    expanded = false
                    showAddDialog = true
                }
            )
        }
    }

    if (showAddDialog) {
        AddRelayDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { url ->
                val ok = onAddRelay(url)
                if (ok) showAddDialog = false
                ok
            }
        )
    }
}

@Composable
private fun AddRelayDialog(
    onDismiss: () -> Unit,
    onAdd: (String) -> Boolean
) {
    var url by remember { mutableStateOf("wss://") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_add_search_relay)) },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { new ->
                        if (!NsecPasteGuard.blockIfNsec(url, new)) {
                            url = new
                            showError = false
                        }
                    },
                    placeholder = { Text(stringResource(R.string.placeholder_add_relay)) },
                    singleLine = true,
                    isError = showError,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        if (!onAdd(url)) showError = true
                    })
                )
                if (showError) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.search_invalid_relay_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!onAdd(url)) showError = true
            }) {
                Text(stringResource(R.string.btn_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@Composable
private fun AuthorFilter(
    authorFilter: ProfileData?,
    authorSearchResults: List<ProfileData>,
    isAuthorSearching: Boolean,
    onQueryAuthors: (String) -> Unit,
    onSearchAuthors: (String) -> Unit,
    onSelectAuthor: (ProfileData) -> Unit,
    onClearAuthor: () -> Unit
) {
    var authorQuery by remember { mutableStateOf("") }

    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            stringResource(R.string.search_author_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))

        if (authorFilter != null) {
            // Show selected author
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProfilePicture(url = authorFilter.picture, size = 32)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = authorFilter.displayString,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(
                    onClick = onClearAuthor,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.cd_clear_author),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        } else {
            // Author search input (debounced local-first + remote search)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = authorQuery,
                    onValueChange = { new ->
                        if (!NsecPasteGuard.blockIfNsec(authorQuery, new)) {
                            authorQuery = new
                            onQueryAuthors(new)
                        }
                    },
                    placeholder = { Text(stringResource(R.string.search_author_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = { onSearchAuthors(authorQuery) }
                    )
                )
                IconButton(onClick = { onSearchAuthors(authorQuery) }) {
                    Icon(Icons.Default.Search, contentDescription = stringResource(R.string.cd_search_authors))
                }
            }

            // Author search results
            if (isAuthorSearching) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (authorSearchResults.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    authorSearchResults.forEach { profile ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectAuthor(profile)
                                    authorQuery = ""
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ProfilePicture(url = profile.picture, size = 32)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.displayString,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!profile.nip05.isNullOrBlank()) {
                                    Text(
                                        text = Nip05.formatForDisplay(profile.nip05),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserResultItem(
    profile: ProfileData,
    isFollowing: Boolean = false,
    onClick: () -> Unit,
    onToggleFollow: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfilePicture(url = profile.picture, size = 48)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.displayString,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!profile.nip05.isNullOrBlank()) {
                Text(
                    text = Nip05.formatForDisplay(profile.nip05),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        FollowButton(
            isFollowing = isFollowing,
            onClick = onToggleFollow
        )
    }
}
