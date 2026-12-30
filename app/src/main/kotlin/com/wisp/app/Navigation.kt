package com.wisp.app

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wisp.app.ui.screen.BroadcastStatusBar
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import com.wisp.app.nostr.Nip10
import com.wisp.app.nostr.Nip19
import com.wisp.app.nostr.NostrUriData
import com.wisp.app.nostr.NostrEvent
import com.wisp.app.nostr.ProfileData
import com.wisp.app.nostr.LocalSigner
import com.wisp.app.nostr.RemoteSigner
import com.wisp.app.nostr.SignerIntentBridge
import com.wisp.app.nostr.SignResult
import com.wisp.app.repo.SigningMode
import android.content.Context
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.wisp.app.ui.component.HapticHelper
import com.wisp.app.ui.component.NotifBlipSound
import com.wisp.app.ui.component.BottomTab
import com.wisp.app.ui.component.UnifiedFeedChoice
import com.wisp.app.ui.component.WispBottomBar
import com.wisp.app.ui.component.WispDrawerContent
import com.wisp.app.ui.component.ZapDialog
import com.wisp.app.ui.component.pendingEmojiReactCallback
import com.wisp.app.ui.component.AuthApprovalDialog
import com.wisp.app.ui.screen.BlossomServersScreen
import com.wisp.app.ui.screen.OnboardingBackupKeyScreen
import com.wisp.app.ui.screen.SplashScreen
import com.wisp.app.ui.screen.ComposeScreen
import com.wisp.app.ui.screen.ContactPickerScreen
import com.wisp.app.ui.screen.DmConversationScreen
import com.wisp.app.ui.screen.DmListScreen
import com.wisp.app.ui.screen.FeedScreen
import com.wisp.app.ui.screen.ProfileEditScreen
import com.wisp.app.ui.screen.RelayScreen
import com.wisp.app.ui.screen.ThreadScreen
import com.wisp.app.ui.screen.NotificationsScreen
import com.wisp.app.ui.screen.SafetyScreen
import com.wisp.app.ui.screen.UserProfileScreen
import com.wisp.app.ui.screen.CustomEmojiScreen
import com.wisp.app.ui.screen.SearchScreen
import com.wisp.app.ui.screen.BookmarkSetScreen
import com.wisp.app.ui.screen.ArticleScreen
import com.wisp.app.ui.screen.BookmarksScreen
import com.wisp.app.ui.screen.HashtagFeedScreen
import com.wisp.app.ui.screen.KeysScreen
import com.wisp.app.ui.screen.ListScreen
import com.wisp.app.ui.screen.LiveStreamScreen
import com.wisp.app.ui.screen.LoadingScreen
import com.wisp.app.ui.screen.ListsHubScreen
import com.wisp.app.ui.screen.InterfaceScreen
import com.wisp.app.ui.screen.PowSettingsScreen
import com.wisp.app.ui.screen.OnboardingScreen
import com.wisp.app.ui.component.AddNoteToListDialog
import com.wisp.app.ui.component.CrashReportDialog
import androidx.media3.exoplayer.ExoPlayer
import com.wisp.app.ui.component.FloatingAudioPlayer
import com.wisp.app.ui.component.FloatingVideoPlayer
import com.wisp.app.ui.component.PipController
import com.wisp.app.ui.component.PipState
import com.wisp.app.ui.component.FullScreenVideoPlayer
import com.wisp.app.ui.component.FullScreenVideoState
import com.wisp.app.ui.component.NsecPasteWarningOverlay
import com.wisp.app.ui.screen.OnboardingSuggestionsScreen
import com.wisp.app.ui.screen.OnboardingTopicsScreen
import com.wisp.app.ui.screen.OnboardingFirstPostScreen
import com.wisp.app.ui.screen.RelayDetailScreen
import com.wisp.app.ui.screen.WalletScreen
import com.wisp.app.viewmodel.BlossomServersViewModel
import com.wisp.app.viewmodel.ArticleViewModel
import com.wisp.app.viewmodel.AuthViewModel
import com.wisp.app.viewmodel.ComposeViewModel
import com.wisp.app.viewmodel.DmConversationViewModel
import com.wisp.app.viewmodel.DmListViewModel
import com.wisp.app.viewmodel.FeedType
import com.wisp.app.viewmodel.FeedViewModel
import com.wisp.app.viewmodel.ProfileViewModel
import com.wisp.app.viewmodel.RelayViewModel
import com.wisp.app.viewmodel.ThreadViewModel
import com.wisp.app.viewmodel.UserProfileViewModel
import com.wisp.app.nostr.Nip88
import com.wisp.app.viewmodel.NotificationFilter
import com.wisp.app.viewmodel.NotificationsViewModel
import com.wisp.app.viewmodel.SearchViewModel
import com.wisp.app.viewmodel.HashtagFeedViewModel
import com.wisp.app.viewmodel.OnboardingViewModel
import com.wisp.app.viewmodel.PowStatus
import com.wisp.app.viewmodel.LiveStreamViewModel
import com.wisp.app.viewmodel.WalletViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.CompositionLocalProvider
import com.wisp.app.ui.util.LocalCanSign

object Routes {
    const val SPLASH = "splash"
    const val FEED = "feed"
    const val COMPOSE = "compose"
    const val RELAYS = "relays"
    const val PROFILE_EDIT = "profile/edit"
    const val USER_PROFILE = "profile/{pubkey}"
    const val THREAD = "thread/{eventId}"
    const val DM_LIST = "dms"
    const val DM_CONVERSATION = "dm/{pubkey}"
    const val DM_CONVERSATION_GROUP = "dm/group/{conversationKey}"
    const val CONTACT_PICKER = "contact_picker"
    const val GROUP_ROOM = "group_room/{encodedRelay}/{groupId}?scrollTo={scrollTo}"
    const val GROUP_DETAIL = "group_detail/{encodedRelay}/{groupId}"
    const val NOTIFICATIONS = "notifications"
    const val BLOSSOM_SERVERS = "blossom_servers"
    const val WALLET = "wallet"
    const val SAFETY = "safety"
    const val SEARCH = "search"
    const val KEYS = "keys"
    const val LIST_DETAIL = "list/{pubkey}?dTag={dTag}"
    const val LISTS_HUB = "lists"
    const val BOOKMARKS = "bookmarks"
    const val BOOKMARK_SET_DETAIL = "bookmark_set/{pubkey}?dTag={dTag}"
    const val LOADING = "loading"
    const val ONBOARDING_GRAPH = "onboarding"
    const val ONBOARDING_BACKUP_KEY = "onboarding/backup-key"
    const val ONBOARDING_PROFILE = "onboarding/profile"
    const val ONBOARDING_SUGGESTIONS = "onboarding/suggestions"
    const val ONBOARDING_TOPICS = "onboarding/topics"
    const val ONBOARDING_FIRST_POST = "onboarding/first-post"
    const val RELAY_DETAIL = "relay_detail/{relayUrl}"
    const val CUSTOM_EMOJIS = "custom_emojis"
    const val HASHTAG_FEED = "hashtag/{tag}"
    const val HASHTAG_SET_FEED = "hashtag_set/{name}/{tags}"
    const val POW_SETTINGS = "pow_settings"
    const val INTERFACE_SETTINGS = "interface_settings"
    const val ARTICLE = "article/{kind}/{author}?dTag={dTag}"
    const val LIVE_STREAMS = "live_streams"
    const val LIVE_STREAM = "live_stream/{hostPubkey}?dTag={dTag}&relayHint={relayHint}"
    const val ARCADE = "arcade"

    fun listDetail(pubkey: String, dTag: String): String =
        "list/${android.net.Uri.encode(pubkey)}?dTag=${android.net.Uri.encode(dTag)}"

    fun bookmarkSetDetail(pubkey: String, dTag: String): String =
        "bookmark_set/${android.net.Uri.encode(pubkey)}?dTag=${android.net.Uri.encode(dTag)}"

    fun article(kind: Int, author: String, dTag: String): String =
        "article/$kind/${android.net.Uri.encode(author)}?dTag=${android.net.Uri.encode(dTag)}"

    fun liveStream(hostPubkey: String, dTag: String, relayHint: String? = null): String = buildString {
        append("live_stream/${android.net.Uri.encode(hostPubkey)}?dTag=${android.net.Uri.encode(dTag)}")
        if (relayHint != null) append("&relayHint=${android.net.Uri.encode(relayHint)}")
    }
}

/**
 * Map a decoded NIP-19 entity to a navigation route, or null if there is no
 * route for it (e.g. an addressable event whose kind we don't render).
 */
fun NostrUriData.toRoute(): String? = when (this) {
    is NostrUriData.ProfileRef -> "profile/$pubkey"
    is NostrUriData.NoteRef -> "thread/$eventId"
    is NostrUriData.AddressRef -> when {
        kind == 30023 && author != null -> Routes.article(kind, author, dTag)
        kind == com.wisp.app.nostr.Nip53.KIND_LIVE_ACTIVITY && author != null ->
            Routes.liveStream(author, dTag, relays.firstOrNull())
        else -> null
    }
}

@Composable
fun WispNavHost(
    deepLinkUri: String? = null,
    onDeepLinkConsumed: () -> Unit = {},
    pendingShare: PendingShare? = null,
    onPendingShareConsumed: () -> Unit = {},
    isDarkTheme: Boolean = true,
    onToggleTheme: () -> Unit = {},
    isLargeText: Boolean = false,
    onInterfaceChanged: () -> Unit = {}
) {
    val navController = rememberNavController()
    val authViewModel: AuthViewModel = viewModel()
    val feedViewModel: FeedViewModel = viewModel()
    val composeViewModel: ComposeViewModel = viewModel()
    val dmListViewModel: DmListViewModel = viewModel()
    val groupListViewModel: com.wisp.app.viewmodel.GroupListViewModel = viewModel()
    val forumsViewModel: com.wisp.app.viewmodel.ForumsViewModel = viewModel()
    val appContext = LocalContext.current.applicationContext
    val walletViewModel: WalletViewModel = viewModel(
        factory = object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                return WalletViewModel(
                    feedViewModel.nwcRepo,
                    feedViewModel.walletModeRepo,
                    feedViewModel.eventRepo,
                    feedViewModel.relayPool,
                    feedViewModel.keyRepo,
                    appContext.contentResolver,
                    appContext.packageManager
                ) as T
            }
        }
    )
    val notificationsViewModel: NotificationsViewModel = viewModel()
    val searchViewModel: SearchViewModel = viewModel()

    // Unified signer — handles both LOCAL (nsec) and REMOTE (NIP-55 Amber) modes.
    // Reactive: recomposes on login, logout, and account switch.
    val context = LocalContext.current
    val signingMode by authViewModel.signingModeFlow.collectAsState()
    val npub by authViewModel.npub.collectAsState()
    val accountSwitching by feedViewModel.accountSwitching.collectAsState()
    var logoutInProgress by remember { mutableStateOf(false) }
    var pendingPostLoginReload by remember { mutableStateOf(false) }
    val activeSigner = remember(signingMode, npub) {
        when (signingMode) {
            SigningMode.REMOTE -> {
                val pubkey = authViewModel.keyRepo.getPubkeyHex() ?: ""
                val pkg = authViewModel.keyRepo.getSignerPackage() ?: ""
                RemoteSigner(pubkey, context.contentResolver, pkg, context.packageManager)
            }
            SigningMode.BUNKER -> {
                authViewModel.keyRepo.getBunkerSession()?.let { session ->
                    com.wisp.app.nostr.Nip46Signer(session).also { it.ensureConnected() }
                }
            }
            SigningMode.LOCAL -> {
                authViewModel.keyRepo.getKeypair()?.let { LocalSigner(it.privkey, it.pubkey) }
            }
            SigningMode.READ_ONLY -> null
            null -> null
        }
    }

    DisposableEffect(activeSigner) {
        onDispose {
            (activeSigner as? com.wisp.app.nostr.Nip46Signer)?.disconnect()
        }
    }

    // Push signer into FeedViewModel and WalletViewModel when it becomes available
    LaunchedEffect(activeSigner, accountSwitching) {
        if (!accountSwitching) {
            walletViewModel.externalSigner = activeSigner
            if (activeSigner != null) feedViewModel.setSigner(activeSigner)
            else feedViewModel.clearSigner()
        }
    }

    // NIP-55 intent-based signing fallback — launches signer UI when ContentResolver fails
    val signerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        if (activityResult.resultCode == Activity.RESULT_OK) {
            val data = activityResult.data
            val signature = data?.getStringExtra("signature") ?: data?.getStringExtra("result") ?: ""
            val event = data?.getStringExtra("event")
            SignerIntentBridge.deliverResult(SignResult.Success(signature, event))
        } else {
            SignerIntentBridge.deliverResult(SignResult.Cancelled)
        }
    }

    val pendingSignRequest by SignerIntentBridge.pendingRequest.collectAsState()
    LaunchedEffect(pendingSignRequest) {
        pendingSignRequest?.let { request ->
            signerLauncher.launch(request.intent)
        }
    }

    var replyTarget by remember { mutableStateOf<NostrEvent?>(null) }
    var quoteTarget by remember { mutableStateOf<NostrEvent?>(null) }
    // One-shot pending scroll-to-top flags consumed by the screen upon becoming active.
    var pendingFeedScrollToTop by remember { mutableStateOf(false) }
    var pendingNotifScrollToTop by remember { mutableStateOf(false) }
    var pendingLiveScrollToTop by remember { mutableStateOf(false) }
    var pendingChatScrollToTop by remember { mutableStateOf(false) }
    var closeDrawerNonce by remember { mutableStateOf(0) }
    var activeTab by rememberSaveable { mutableStateOf(BottomTab.HOME) }
    var savedHomeThreadRoute by rememberSaveable { mutableStateOf<String?>(null) }
    var addToListEventId by remember { mutableStateOf<String?>(null) }

    // Multi-account state
    val accounts by authViewModel.accountsFlow.collectAsState()
    var groupListInitKey by rememberSaveable { mutableStateOf(0) }

    // Scheduled posts repository (per-account, EncryptedSharedPreferences) declared before
    // account-switch handlers so beforeKeySwap clears state deterministically (AUD-03/06).
    val scheduledPostRepo = remember {
        com.wisp.app.repo.ScheduledPostRepository(appContext, feedViewModel.getUserPubkey())
    }
    val scheduledPosts by scheduledPostRepo.posts.collectAsState()
    var showScheduledPostsSheet by remember { mutableStateOf(false) }

    val onSwitchAccount: (String) -> Unit = { pubkeyHex ->
        authViewModel.isAddingAccount = false
        showScheduledPostsSheet = false
        val started = feedViewModel.beginAccountSwitch(
            beforeKeySwap = {
                PipController.exitPip()
                com.wisp.app.ui.component.clearDecryptedDmBitmapCache()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.wisp.app.relay.VideoCache.clear(context)
                    com.wisp.app.WispApp.clearImageAndMediaCaches(context)
                }
                groupListViewModel.reset()
                notificationsViewModel.resetForAccountSwitch()
                forumsViewModel.reloadForAccount(pubkeyHex)
                scheduledPostRepo.clear(clearPersisted = false)
                walletViewModel.suspendForAccountSwitch()
            },
            swapKey = { authViewModel.switchAccount(pubkeyHex) }
        ) {
            searchViewModel.reload()
            composeViewModel.reloadBlossomRepo()
            walletViewModel.refreshState()
        }
        if (started) {
            groupListInitKey++
            activeTab = BottomTab.HOME
            savedHomeThreadRoute = null
            // initRelays() is called by the LOADING composable's LaunchedEffect
            navController.navigate(Routes.LOADING) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    val onAddAccount: () -> Unit = {
        authViewModel.previousAccountPubkey = authViewModel.keyRepo.getPubkeyHex()
        authViewModel.isAddingAccount = true
        showScheduledPostsSheet = false
        feedViewModel.beginAccountSwitch(
            beforeKeySwap = {
                PipController.exitPip()
                com.wisp.app.ui.component.clearDecryptedDmBitmapCache()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.wisp.app.relay.VideoCache.clear(context)
                    com.wisp.app.WispApp.clearImageAndMediaCaches(context)
                }
                groupListViewModel.reset()
                notificationsViewModel.resetForAccountSwitch()
                forumsViewModel.reloadForAccount(null)
                scheduledPostRepo.clear(clearPersisted = false)
                walletViewModel.suspendForAccountSwitch()
            },
            swapKey = {},
            // Authentication chooses the new key later; do not restore the previous account now.
            resumePublications = false
        ) {
            activeTab = BottomTab.HOME
            savedHomeThreadRoute = null
            navController.navigate(Routes.SPLASH) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    val onCancelOnboarding: () -> Unit = {
        val restored = authViewModel.cancelPendingOnboarding()
        if (restored != null) {
            onSwitchAccount(restored)
        } else {
            feedViewModel.clearSigner()
            navController.navigate(Routes.SPLASH) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    val startDestination = remember {
        when {
            !authViewModel.isLoggedIn -> Routes.SPLASH
            // Process death during the mandatory backup step must not skip it:
            // only mid-onboarding sessions with an unconfirmed backup resume
            // there; fully onboarded users (flag predates this feature) go on.
            !authViewModel.keyRepo.isOnboardingComplete() && !authViewModel.keyRepo.isKeyBackupConfirmed() ->
                Routes.ONBOARDING_BACKUP_KEY
            !authViewModel.keyRepo.isOnboardingComplete() -> Routes.ONBOARDING_GRAPH
            else -> Routes.FEED
        }
    }

    // Warm start (Option B): jump straight to FEED from cached persistence while
    // relays connect and refresh in the background without blocking on LOADING.
    if (authViewModel.isLoggedIn && startDestination == Routes.FEED) {
        remember { feedViewModel.markLoadingComplete() }
        LaunchedEffect(Unit) {
            feedViewModel.initRelays()
        }
    }

    // App lifecycle observer — handles relay pause/resume regardless of which screen is active.
    // Previously lived in FeedScreen's DisposableEffect, which meant pauses/resumes on
    // Notifications, DMs, or any other screen were silently ignored.
    val activity = LocalContext.current as ComponentActivity
    DisposableEffect(activity) {
        var pausedAt = 0L
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    pausedAt = System.currentTimeMillis()
                    feedViewModel.onAppPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (pausedAt > 0L) {
                        val pausedMs = System.currentTimeMillis() - pausedAt
                        pausedAt = 0L
                        feedViewModel.onAppResume(pausedMs)
                    }
                }
                else -> {}
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    // Initialize compose viewmodel with shared repos
    LaunchedEffect(Unit) {
        composeViewModel.init(
            feedViewModel.profileRepo,
            feedViewModel.contactRepo,
            feedViewModel.relayPool,
            feedViewModel.eventRepo,
            feedViewModel.eventPersistence,
            feedViewModel.dmRepo,
            feedViewModel.relayListRepo
        )
    }

    LaunchedEffect(feedViewModel) {
        feedViewModel.actionError.collect { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(composeViewModel) {
        composeViewModel.actionError.collect { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    // Initialize DM list viewmodel with shared repo
    LaunchedEffect(Unit) {
        dmListViewModel.init(feedViewModel.dmRepo, feedViewModel.muteRepo)
    }

    // Wire NIP-51 firewisp-favorites membership into EventRepository for For You Favorites filter
    LaunchedEffect(feedViewModel) {
        feedViewModel.eventRepo.favoritesMemberProvider = {
            feedViewModel.listRepo.ownLists.value
                .firstOrNull { it.dTag.equals("firewisp-favorites", ignoreCase = true) }
                ?.members
                .orEmpty()
        }
    }

    // Dispatch due scheduled posts while app is alive; offline posts never queue in disconnected
    // relay buffers (queueIfDisconnected = false) so expired posts always move to MISSED_WINDOW.
    LaunchedEffect(scheduledPostRepo, npub) {
        while (true) {
            feedViewModel.awaitAccountSwitch()
            val activePk = feedViewModel.getUserPubkey()
            if (npub != null && !feedViewModel.accountSwitching.value &&
                activePk != null &&
                scheduledPostRepo.activePubkey.equals(activePk, ignoreCase = true)
            ) {
                scheduledPostRepo.processDuePosts(
                    publishEvent = { event ->
                        val sentCount = feedViewModel.relayPool.sendToWriteRelays(
                            com.wisp.app.nostr.ClientMessage.event(event),
                            queueIfDisconnected = false
                        )
                        if (sentCount > 0) {
                            feedViewModel.eventRepo.addEvent(event)
                            com.wisp.app.repo.ScheduledPublishOutcome.SENT
                        } else {
                            com.wisp.app.repo.ScheduledPublishOutcome.RETRY_LATER
                        }
                    }
                )
            }
            delay(15_000L)
        }
    }

    // Initialize group list viewmodel with shared repo; key changes on account switch to re-init
    LaunchedEffect(groupListInitKey, npub) {
        feedViewModel.awaitAccountSwitch()
        if (feedViewModel.accountSwitching.value || npub == null || authViewModel.isAddingAccount) return@LaunchedEffect
        groupListViewModel.reset()
        notificationsViewModel.resetForAccountSwitch()
        forumsViewModel.reloadForAccount(feedViewModel.getUserPubkey())
        scheduledPostRepo.reload(feedViewModel.getUserPubkey())
        feedViewModel.onGroupReconnect = { groupListViewModel.resubscribeNotifiedGroups() }
        groupListViewModel.init(feedViewModel.groupRepo, feedViewModel.relayPool, feedViewModel.eventRepo,
            feedViewModel.notifRepo, feedViewModel.getUserPubkey())
    }

    // Initialize notifications viewmodel with shared repos
    LaunchedEffect(Unit) {
        notificationsViewModel.init(
            feedViewModel.notifRepo, feedViewModel.eventRepo, feedViewModel.contactRepo,
            feedViewModel.dmRepo, feedViewModel.relayPool, feedViewModel.relayListRepo,
            feedViewModel.powPrefs, feedViewModel.profileRepo, feedViewModel.eventPersistence,
            feedViewModel.extendedNetworkRepo, feedViewModel.listRepo
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val nonAppRoutes = setOf(Routes.SPLASH, Routes.LOADING, Routes.ONBOARDING_GRAPH, Routes.ONBOARDING_PROFILE, Routes.ONBOARDING_SUGGESTIONS, Routes.ONBOARDING_TOPICS, Routes.ONBOARDING_FIRST_POST, Routes.ONBOARDING_BACKUP_KEY)

    // Resolve deep link URI to a navigation route
    val deepLinkRoute = remember(deepLinkUri) {
        val uri = deepLinkUri ?: return@remember null
        Nip19.decodeNostrUri(uri)?.toRoute()
    }

    // Handle deep links when app is already past loading/onboarding
    LaunchedEffect(deepLinkUri, currentRoute) {
        val route = deepLinkRoute ?: return@LaunchedEffect
        if (!authViewModel.isLoggedIn) return@LaunchedEffect
        val currentDest = currentRoute
        if (currentDest != null && currentDest !in nonAppRoutes) {
            onDeepLinkConsumed()
            navController.navigate(route)
        }
    }

    val consumePendingShare: (PendingShare) -> Unit = { share ->
        onPendingShareConsumed()
        if (signingMode != SigningMode.READ_ONLY) {
            replyTarget = null
            quoteTarget = null
            composeViewModel.applySharedContent(
                text = share.text,
                mediaUris = share.mediaUris,
                contentResolver = appContext.contentResolver,
                signer = activeSigner
            )
            if (navController.currentDestination?.route != Routes.COMPOSE) {
                navController.navigate(Routes.COMPOSE) {
                    launchSingleTop = true
                }
            }
        }
    }

    // Handle Android Share sheet intents when app is already past loading/onboarding
    LaunchedEffect(pendingShare, currentRoute) {
        val share = pendingShare ?: return@LaunchedEffect
        if (!authViewModel.isLoggedIn) return@LaunchedEffect
        val currentDest = currentRoute
        if (currentDest != null && currentDest !in nonAppRoutes) {
            consumePendingShare(share)
        }
    }

    LaunchedEffect(navBackStackEntry) {
        val matchedTab = HomeTabNavigation.tabForRoute(currentRoute)
        if (matchedTab != null) {
            activeTab = matchedTab
            if (matchedTab == BottomTab.HOME) {
                savedHomeThreadRoute = null
            }
        } else if (currentRoute == Routes.USER_PROFILE &&
            navBackStackEntry?.arguments?.getString("pubkey") == feedViewModel.getUserPubkey()
        ) {
            activeTab = BottomTab.PROFILE
        } else if (currentRoute == Routes.THREAD && activeTab == BottomTab.HOME) {
            val eventId = navBackStackEntry?.arguments?.getString("eventId")
            if (!eventId.isNullOrBlank()) {
                savedHomeThreadRoute = "thread/$eventId"
            }
        }
    }

    val hideBottomBarRoutes = nonAppRoutes + Routes.DM_CONVERSATION + Routes.DM_CONVERSATION_GROUP + Routes.CONTACT_PICKER + Routes.GROUP_ROOM + Routes.GROUP_DETAIL + Routes.LIVE_STREAM + Routes.ARCADE
    val showBottomBar by remember(currentRoute) {
        derivedStateOf { currentRoute != null && currentRoute !in hideBottomBarRoutes }
    }

    // After process death, Navigation restores the last screen while the ViewModel
    // is fresh. For logged-in onboarded users, mark loading complete and connect
    // relays in the background instead of flashing LOADING on warm restore.
    val loadingComplete by feedViewModel.loadingScreenComplete.collectAsState()
    if (currentRoute != null && currentRoute !in nonAppRoutes && !loadingComplete) {
        LaunchedEffect(Unit) {
            if (authViewModel.isLoggedIn && authViewModel.keyRepo.isOnboardingComplete()) {
                feedViewModel.markLoadingComplete()
                feedViewModel.initRelays()
            } else {
                feedViewModel.initRelays()
                navController.navigate(Routes.LOADING) {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
    }

    val newNoteCount by feedViewModel.newNoteCount.collectAsState()
    val hasUnreadDms by dmListViewModel.hasUnreadDms.collectAsState()
    val hasUnreadNotifications by notificationsViewModel.hasUnread.collectAsState()

    var isZapAnimating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        notificationsViewModel.zapReceived.collect {
            isZapAnimating = true
            kotlinx.coroutines.delay(900)
            isZapAnimating = false
        }
    }

    var isReplyAnimating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        notificationsViewModel.replyReceived.collect {
            isReplyAnimating = true
            kotlinx.coroutines.delay(1000)
            isReplyAnimating = false
        }
    }

    val notifPrefs = remember { context.getSharedPreferences("wisp_settings", Context.MODE_PRIVATE) }
    var notifSoundEnabled by rememberSaveable { mutableStateOf(notifPrefs.getBoolean("notif_sound_enabled", true)) }
    val notifBlipSound = remember { NotifBlipSound(context) }
    DisposableEffect(Unit) {
        onDispose { notifBlipSound.release() }
    }
    LaunchedEffect(Unit) { HapticHelper.init(context) }
    val currentNotifSoundEnabled by rememberUpdatedState(notifSoundEnabled)
    LaunchedEffect(Unit) {
        notificationsViewModel.notifReceived.collect {
            if (!currentNotifSoundEnabled) return@collect
            notifBlipSound.play()
            HapticHelper.blip()
        }
    }
    LaunchedEffect(Unit) {
        notificationsViewModel.zapReceived.collect {
            if (currentNotifSoundEnabled) {
                HapticHelper.zapBuzz()
            }
        }
    }
    LaunchedEffect(Unit) {
        notificationsViewModel.replyReceived.collect {
            if (currentNotifSoundEnabled) {
                HapticHelper.pulse()
            }
        }
    }
    LaunchedEffect(Unit) {
        notificationsViewModel.dmReceived.collect {
            isReplyAnimating = true
            kotlinx.coroutines.delay(1000)
            isReplyAnimating = false
            if (currentNotifSoundEnabled) {
                HapticHelper.pulse()
            }
        }
    }
    // Background decryption of pending DM gift wraps (remote signer mode)
    val pendingDmCount by dmListViewModel.pendingDecryptCount.collectAsState()
    LaunchedEffect(pendingDmCount, activeSigner) {
        if (pendingDmCount > 0) {
            activeSigner?.let { dmListViewModel.decryptPending(it) }
        }
    }
    LaunchedEffect(Unit) {
        feedViewModel.reactionSent.collect { HapticHelper.blip() }
    }
    LaunchedEffect(Unit) {
        feedViewModel.zapSuccess.collect { HapticHelper.zapBuzz() }
    }
    LaunchedEffect(Unit) {
        var fired = false
        feedViewModel.relayPool.broadcastState.collect { state ->
            if (state != null && state.accepted > 0 && !fired) {
                fired = true
                HapticHelper.pulse()
            } else if (state == null) {
                fired = false
            }
        }
    }

    var lastInboxRefreshElapsedMs by rememberSaveable { mutableLongStateOf(0L) }
    fun refreshInboxSubscriptionsIfStale() {
        val now = SystemClock.elapsedRealtime()
        // Inbox subscriptions already stay live in the background; avoid re-sending the
        // same REQs every time the user bounces between top-level tabs.
        if (now - lastInboxRefreshElapsedMs < 30_000L) return
        lastInboxRefreshElapsedMs = now
        feedViewModel.refreshDmsAndNotifications()
    }

    // Crash report dialog — check asynchronously on launch if a crash log exists
    var pendingCrashLog by remember { mutableStateOf<String?>(null) }
    val crashScope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (CrashHandler.hasCrashLog(context)) {
                runCatching { CrashHandler.getCrashLog(context) }.getOrNull()
            } else {
                null
            }
        }
        pendingCrashLog = loaded
    }
    pendingCrashLog?.let { crashLog ->
        CrashReportDialog(
            crashLog = crashLog,
            onSend = {
                pendingCrashLog = null
                crashScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val sent = CrashHandler.sendCrashDm(
                        authViewModel.keyRepo,
                        feedViewModel.relayPool,
                        crashLog,
                        feedViewModel.relayListRepo
                    )
                    if (sent) {
                        CrashHandler.clearCrashLog(context)
                    }
                }
            },
            onDismiss = {
                pendingCrashLog = null
                crashScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    CrashHandler.clearCrashLog(context)
                }
            }
        )
    }

    // Add Note to List dialog — shared across all screens
    if (addToListEventId != null) {
        val ownSets by feedViewModel.bookmarkSetRepo.ownSets.collectAsState()
        val bookmarkedIds by feedViewModel.bookmarkRepo.bookmarkedIds.collectAsState()
        AddNoteToListDialog(
            eventId = addToListEventId!!,
            bookmarkSets = ownSets,
            isBookmarked = addToListEventId!! in bookmarkedIds,
            onToggleBookmark = { eventId -> feedViewModel.toggleBookmark(eventId) },
            onAddToSet = { dTag, eventId -> feedViewModel.addNoteToBookmarkSet(dTag, eventId) },
            onRemoveFromSet = { dTag, eventId -> feedViewModel.removeNoteFromBookmarkSet(dTag, eventId) },
            onCreateSet = { name -> feedViewModel.createBookmarkSet(name) },
            onDismiss = { addToListEventId = null }
        )
    }

    // NIP-42 AUTH approval dialog — shown when a tier-2 relay (DM delivery or joined chat relay)
    // requests authentication so the user can decide whether to reveal their pubkey.
    val pendingAuth by feedViewModel.relayPool.pendingAuthRequest.collectAsState()
    pendingAuth?.let { request ->
        AuthApprovalDialog(
            relayUrl = request.relayUrl,
            onAllow = { feedViewModel.relayPool.approveAuth(request) },
            onDeny = { feedViewModel.relayPool.denyAuth(request) }
        )
    }

    // On non-FEED app screens: pop the back stack, falling back to FEED if empty.
    // On FEED: move task to back instead of finishing MainActivity so warm re-entry is instant.
    val isAppRoute = currentRoute != null && currentRoute !in nonAppRoutes
    val inSystemPip by PipController.isInSystemPip.collectAsState()
    // Mathematical invariant (T1): drawer can ONLY open when explicitly requested via openDrawer()
    // on an active app route outside System PiP. Prevents Material 3 0px/PiP resize anchor snaps.
    var drawerOpenRequested by remember { mutableStateOf(false) }
    val rootDrawerState = remember {
        androidx.compose.material3.DrawerState(
            initialValue = DrawerValue.Closed,
            confirmStateChange = { target ->
                if (target == DrawerValue.Open) {
                    val allowed = drawerOpenRequested
                    drawerOpenRequested = false
                    allowed
                } else {
                    true
                }
            }
        )
    }
    val rootScope = rememberCoroutineScope()
    val openDrawer: () -> Unit = {
        if (isAppRoute && !inSystemPip) {
            drawerOpenRequested = true
            rootScope.launch { rootDrawerState.open() }
        }
    }
    var pendingFeedPicker by remember { mutableStateOf<UnifiedFeedChoice?>(null) }
    var liveProbeResults by remember { mutableStateOf<Map<String, com.wisp.app.repo.LiveProbeResult>>(emptyMap()) }

    if (showScheduledPostsSheet) {
        com.wisp.app.ui.component.ScheduledPostsManagerSheet(
            posts = scheduledPosts,
            onDismiss = { showScheduledPostsSheet = false },
            onPostNow = { post ->
                rootScope.launch {
                    val signer = activeSigner
                    val parsedOriginal = runCatching { NostrEvent.fromJson(post.signedEventJson) }.getOrNull()
                    // Always re-sign with current timestamp when a signer is available so future-dated
                    // SCHEDULED posts are not rejected by relays for future created_at (AUD-02).
                    val eventToPublish = if (signer != null) {
                        runCatching {
                            val preservedTags = parsedOriginal?.tags ?: (
                                com.wisp.app.nostr.Nip30.buildEmojiTagsForContent(
                                    post.content,
                                    feedViewModel.customEmojiRepo.resolvedEmojis.value
                                ) + if (feedViewModel.interfacePrefs.isClientTagEnabled()) listOf(listOf("client", "Fire Wisp")) else emptyList()
                            )
                            signer.signEvent(kind = 1, content = post.content, tags = preservedTags)
                        }.getOrNull()
                    } else {
                        parsedOriginal
                    }
                    if (eventToPublish != null) {
                        val sentCount = feedViewModel.relayPool.sendToWriteRelays(
                            com.wisp.app.nostr.ClientMessage.event(eventToPublish),
                            queueIfDisconnected = false
                        )
                        if (sentCount > 0) {
                            feedViewModel.eventRepo.addEvent(eventToPublish)
                            scheduledPostRepo.remove(post.id)
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "No write relay connected — kept in Scheduled Posts",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            onEdit = { post ->
                showScheduledPostsSheet = false
                scheduledPostRepo.remove(post.id)
                replyTarget = null
                quoteTarget = null
                composeViewModel.clear()
                composeViewModel.updateContent(
                    androidx.compose.ui.text.input.TextFieldValue(
                        text = post.content,
                        selection = androidx.compose.ui.text.TextRange(post.content.length)
                    )
                )
                if (navController.currentDestination?.route != Routes.COMPOSE) {
                    navController.navigate(Routes.COMPOSE) { launchSingleTop = true }
                }
            },
            onDelete = { post ->
                scheduledPostRepo.remove(post.id)
            }
        )
    }

    val navigateToSearchQuery: (String) -> Unit = { query ->
        searchViewModel.search(
            query = query,
            relayPool = feedViewModel.relayPool,
            eventRepo = feedViewModel.eventRepo,
            muteRepo = feedViewModel.muteRepo
        )
        navController.navigate(Routes.SEARCH) {
            popUpTo(Routes.FEED) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(isAppRoute, inSystemPip) {
        drawerOpenRequested = false
        rootDrawerState.snapTo(DrawerValue.Closed)
    }
    LaunchedEffect(closeDrawerNonce) {
        if (closeDrawerNonce > 0 && rootDrawerState.isOpen) {
            drawerOpenRequested = false
            rootDrawerState.snapTo(DrawerValue.Closed)
        }
    }

    BackHandler(enabled = isAppRoute && currentRoute != Routes.FEED) {
        val popped = navController.popBackStack()
        if (!popped) {
            navController.navigate(Routes.FEED) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
    BackHandler(enabled = currentRoute == Routes.FEED) {
        activity.moveTaskToBack(true)
    }

    val onLogoutAction: () -> Unit = {
        if (!feedViewModel.accountSwitching.value) {
            val loggedOutPubkey = authViewModel.keyRepo.getPubkeyHex()
            val hasRemaining = authViewModel.logOut()
            groupListInitKey++
            activeTab = BottomTab.HOME
            savedHomeThreadRoute = null
            logoutInProgress = false
            feedViewModel.beginInstantLogout(
                loggedOutPubkey = loggedOutPubkey,
                clearConnectionAndCaches = {
                    PipController.exitPip()
                    showScheduledPostsSheet = false
                    com.wisp.app.ui.component.clearDecryptedDmBitmapCache()
                    groupListViewModel.reset()
                    notificationsViewModel.resetForAccountSwitch()
                    forumsViewModel.reloadForAccount(if (hasRemaining) authViewModel.keyRepo.getPubkeyHex() else null)
                    scheduledPostRepo.clear(clearPersisted = true)
                    com.wisp.app.repo.NappletStorageStore.clearForAccount(appContext, loggedOutPubkey)
                    walletViewModel.suspendForAccountSwitch()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.wisp.app.relay.VideoCache.clear(context)
                        com.wisp.app.WispApp.clearImageAndMediaCaches(context)
                        walletViewModel.nwcRepo.clearConnection()
                        walletViewModel.walletModeRepo.setMode(com.wisp.app.repo.WalletMode.NONE)
                    }
                },
                hasRemaining = hasRemaining
            ) {
                if (hasRemaining) {
                    searchViewModel.reload()
                    composeViewModel.reloadBlossomRepo()
                    walletViewModel.refreshState()
                }
            }
            if (hasRemaining) {
                navController.navigate(Routes.LOADING) {
                    popUpTo(0) { inclusive = true }
                }
            } else {
                com.wisp.app.repo.InterfacePreferences(context).reset()
                onInterfaceChanged()
                navController.navigate(Routes.SPLASH) {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = rootDrawerState,
        gesturesEnabled = isAppRoute && !inSystemPip && rootDrawerState.isOpen,
        drawerContent = {
            androidx.compose.material3.ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                windowInsets = WindowInsets(0, 0, 0, 0),
                modifier = Modifier.width(304.dp)
            ) {
            if (isAppRoute) {
                val drawerPubkey = feedViewModel.getUserPubkey()
                val drawerProfileVersion by remember(drawerPubkey) {
                    drawerPubkey?.let { feedViewModel.eventRepo.profileVersionFor(it) }
                        ?: kotlinx.coroutines.flow.MutableStateFlow(0)
                }.collectAsState(initial = 0)
                val drawerProfile = remember(drawerPubkey, drawerProfileVersion) {
                    drawerPubkey?.let { feedViewModel.eventRepo.getProfileData(it) }
                }
                val drawerStatusVersion by feedViewModel.eventRepo.statusVersion.collectAsState()
                val drawerUserStatus = remember(drawerStatusVersion, drawerPubkey) {
                    drawerPubkey?.let { feedViewModel.eventRepo.getUserStatus(it) }
                }
                val drawerLiveStreams by feedViewModel.allLiveStreams.collectAsState()
                val torState by com.wisp.app.relay.TorManager.state.collectAsState()
                val isWatchOnly = remember(drawerPubkey) { feedViewModel.keyRepo.isReadOnly() }
                val drawerOpening by remember {
                    derivedStateOf { rootDrawerState.targetValue == DrawerValue.Open }
                }
                LaunchedEffect(drawerOpening) {
                    if (drawerOpening && !isWatchOnly) walletViewModel.refreshState()
                }
                val notifPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) {}
                val walletModeState by walletViewModel.walletMode.collectAsState()
                val walletState by walletViewModel.walletState.collectAsState()
                val showWalletInBar by com.wisp.app.repo.InterfacePreferences.walletInBottomBarFlow(appContext).collectAsState()

                val drawerFollows by feedViewModel.contactRepo.followList.collectAsState()
                WispDrawerContent(
                    profile = drawerProfile,
                    pubkey = drawerPubkey,
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = onToggleTheme,
                    accounts = accounts,
                    followingCount = drawerFollows.size,
                    onSwitchAccount = { pubkeyHex ->
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        onSwitchAccount(pubkeyHex)
                    },
                    onAddAccount = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        onAddAccount()
                    },
                    onMoveAccount = { pubkeyHex, offset -> authViewModel.moveAccount(pubkeyHex, offset) },
                    onProfile = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        drawerPubkey?.let { navController.navigate("profile/$it") }
                    },
                    onHome = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        feedViewModel.setFeedType(FeedType.FOR_YOU)
                        if (currentRoute != Routes.FEED) {
                            navController.navigate(Routes.FEED) {
                                popUpTo(Routes.FEED) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    },
                    onLiveStreams = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        navController.navigate(Routes.LIVE_STREAMS)
                    },
                    liveStreamCount = drawerLiveStreams.size,
                    onMessages = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        navController.navigate(Routes.DM_LIST)
                    },
                    onWallet = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        navController.navigate(Routes.WALLET)
                    },
                    onLists = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        navController.navigate(Routes.LISTS_HUB)
                    },
                    onArcade = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        navController.navigate(Routes.ARCADE)
                    },
                    onInterfaceSettings = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        navController.navigate(Routes.INTERFACE_SETTINGS)
                    },
                    onLogout = {
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        onLogoutAction()
                    },
                    torState = torState,
                    onToggleTor = {
                        val enable = torState is com.wisp.app.relay.TorManager.State.Off ||
                            torState is com.wisp.app.relay.TorManager.State.Error
                        if (enable && android.os.Build.VERSION.SDK_INT >= 33 &&
                            androidx.core.content.ContextCompat.checkSelfPermission(
                                context, android.Manifest.permission.POST_NOTIFICATIONS
                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                        feedViewModel.setTorEnabled(enable)
                    },
                    walletConfigured = walletModeState != com.wisp.app.repo.WalletMode.NONE,
                    walletBalanceMsats = (walletState as? com.wisp.app.viewmodel.WalletState.Connected)?.balanceMsats,
                    isWatchOnly = isWatchOnly,
                    showWalletInBottomBar = showWalletInBar,
                    onToggleWalletInBottomBar = { feedViewModel.interfacePrefs.setWalletInBottomBar(it) },
                    userStatus = drawerUserStatus,
                    onUpdateStatus = { status -> feedViewModel.publishUserStatus(status) },
                    onScanResult = { route ->
                        rootScope.launch { rootDrawerState.snapTo(DrawerValue.Closed) }
                        navController.navigate(route)
                    }
                )
            }
            }
        }
    ) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            Column {
                FloatingAudioPlayer()
                if (showBottomBar) {
                    val myNavPubkey = feedViewModel.getUserPubkey()
                    val myNavProfileVersion by remember(myNavPubkey) {
                        myNavPubkey?.let { feedViewModel.eventRepo.profileVersionFor(it) }
                            ?: kotlinx.coroutines.flow.MutableStateFlow(0)
                    }.collectAsState(initial = 0)
                    val myNavAvatarUrl = remember(myNavPubkey, myNavProfileVersion) {
                        myNavPubkey?.let { feedViewModel.eventRepo.getProfileData(it)?.picture }
                    }
                    val bottomLiveStreams by feedViewModel.allLiveStreams.collectAsState()
                    WispBottomBar(
                        currentRoute = currentRoute,
                        hasUnreadHome = newNoteCount > 0,
                        hasUnreadMessages = hasUnreadDms,
                        hasUnreadNotifications = hasUnreadNotifications,
                        hasLiveStreams = bottomLiveStreams.isNotEmpty(),
                        showWalletTab = true,
                        userAvatarUrl = myNavAvatarUrl,
                        isZapAnimating = isZapAnimating,
                        isReplyAnimating = isReplyAnimating,
                        notifSoundEnabled = notifSoundEnabled,
                        isReadOnly = signingMode == SigningMode.READ_ONLY,
                        selectedTab = activeTab,
                        onTabSelected = { tab ->
                            closeDrawerNonce++
                            if (tab == BottomTab.HOME) {
                                when (HomeTabNavigation.resolveHomePress(
                                    currentRoute = currentRoute,
                                    activeTab = activeTab,
                                    savedHomeThreadRoute = savedHomeThreadRoute
                                )) {
                                    HomeTabAction.ScrollFeedToTop -> {
                                        pendingFeedScrollToTop = true
                                    }
                                    HomeTabAction.PopToFeedAndScrollToTop,
                                    is HomeTabAction.RestoreHomeThread,
                                    HomeTabAction.ReturnToFeed -> {
                                        activeTab = BottomTab.HOME
                                        savedHomeThreadRoute = null
                                        feedViewModel.setFeedType(com.wisp.app.viewmodel.FeedType.FOR_YOU)
                                        val popped = navController.popBackStack(Routes.FEED, inclusive = false)
                                        if (!popped) {
                                            navController.navigate(Routes.FEED) {
                                                popUpTo(Routes.FEED) { inclusive = false }
                                                launchSingleTop = true
                                            }
                                        }
                                        pendingFeedScrollToTop = true
                                    }
                                }
                            } else if (tab == BottomTab.PROFILE) {
                                val myPk = feedViewModel.getUserPubkey()
                                if (myPk != null) {
                                    activeTab = BottomTab.PROFILE
                                    savedHomeThreadRoute = null
                                    navController.navigate("profile/$myPk") {
                                        popUpTo(Routes.FEED) {
                                            inclusive = false
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                    }
                                }
                            } else if (currentRoute == tab.route) {
                                when (tab.route) {
                                    Routes.NOTIFICATIONS -> pendingNotifScrollToTop = true
                                    Routes.LIVE_STREAMS -> pendingLiveScrollToTop = true
                                    Routes.DM_LIST -> pendingChatScrollToTop = true
                                }
                            } else if (
                                (tab == BottomTab.NOTIFICATIONS || tab == BottomTab.LIVE_STREAMS || tab == BottomTab.MESSAGES) &&
                                HomeTabNavigation.tabForRoute(currentRoute) == null
                            ) {
                                // Pressing Notifications, Live Streams, or Messages while inside a nested screen
                                // returns directly to that tab's root and scrolls to top.
                                activeTab = tab
                                savedHomeThreadRoute = null
                                val popped = navController.popBackStack(tab.route, inclusive = false)
                                if (!popped) {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.FEED) {
                                            inclusive = false
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = false
                                    }
                                }
                                when (tab) {
                                    BottomTab.NOTIFICATIONS -> pendingNotifScrollToTop = true
                                    BottomTab.LIVE_STREAMS -> pendingLiveScrollToTop = true
                                    BottomTab.MESSAGES -> pendingChatScrollToTop = true
                                    else -> Unit
                                }
                            } else {
                                activeTab = tab
                                if (tab == BottomTab.WALLET) walletViewModel.navigateHome()
                                navController.navigate(tab.route) {
                                    popUpTo(Routes.FEED) {
                                        inclusive = false
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }
                    )
                }
            }
        }
    ) { innerPadding ->

    val broadcastState by feedViewModel.relayPool.broadcastState.collectAsState()
    val powStatus by feedViewModel.powManager.status.collectAsState()
    var pipFullScreenState by remember { mutableStateOf<PipState?>(null) }
    var pipFullScreenStartPosition by remember { mutableLongStateOf(0L) }

    val ownListsForFavorites by feedViewModel.listRepo.ownLists.collectAsState()
    val favoritePubkeys = remember(ownListsForFavorites) {
        ownListsForFavorites
            .firstOrNull { it.dTag.equals(com.wisp.app.viewmodel.ListCrudManager.FIREWISP_FAVORITES_DTAG, ignoreCase = true) }
            ?.members
            .orEmpty()
    }
    val favoriteAuthorActions = remember(favoritePubkeys, signingMode) {
        com.wisp.app.ui.util.FavoriteAuthorActions(
            favoritePubkeys = favoritePubkeys,
            onToggleFavorite = if (signingMode != SigningMode.READ_ONLY) {
                { pk -> feedViewModel.toggleFavoriteAuthor(pk) }
            } else null
        )
    }

    val topBarPubkey = remember(npub) { feedViewModel.getUserPubkey() }
    val topBarProfileVersion by remember(topBarPubkey) {
        topBarPubkey?.let { feedViewModel.eventRepo.profileVersionFor(it) }
            ?: kotlinx.coroutines.flow.MutableStateFlow(0)
    }.collectAsState(initial = 0)
    val topBarAvatarUrl = remember(topBarPubkey, topBarProfileVersion) {
        topBarPubkey?.let { feedViewModel.eventRepo.getProfileData(it)?.picture }
    }

    var pendingScrupleTip by remember { mutableStateOf<com.wisp.app.ui.component.ScrupleTipRequest?>(null) }
    LaunchedEffect(feedViewModel.scrupleTipManager) {
        feedViewModel.scrupleTipManager.tipSent.collect { sent ->
            android.widget.Toast.makeText(
                context,
                "Sent ${com.wisp.app.repo.scruple.formatGrains(sent.amountGrains)} Scruple tip",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }
    LaunchedEffect(feedViewModel.scrupleTipManager) {
        feedViewModel.scrupleTipManager.tipError.collect { err ->
            android.widget.Toast.makeText(context, err, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(feedViewModel.scrupleTipReceiver) {
        feedViewModel.scrupleTipReceiver.claimed.collect { claimed ->
            android.widget.Toast.makeText(
                context,
                "Received a ${com.wisp.app.repo.scruple.formatGrains(claimed.amountGrains)} Scruple tip",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }
    val scrupleTipUi = remember(feedViewModel.scrupleTipManager, feedViewModel.scrupleRepo) {
        com.wisp.app.ui.component.ScrupleTipUi(
            manager = feedViewModel.scrupleTipManager,
            isWalletConnected = { feedViewModel.scrupleRepo.isConnected.value },
            hasWallet = { feedViewModel.scrupleRepo.hasWallet() },
            onRequestTip = { req -> pendingScrupleTip = req },
            onOpenScrupleWallet = {
                navController.navigate(Routes.WALLET) {
                    launchSingleTop = true
                }
            }
        )
    }

    pendingScrupleTip?.let { req ->
        com.wisp.app.ui.component.ScrupleTipSheet(
            recipientLabel = req.recipientLabel,
            isWalletConnected = feedViewModel.scrupleRepo.isConnected.value,
            onDismiss = { pendingScrupleTip = null },
            onGoToWallet = {
                pendingScrupleTip = null
                navController.navigate(Routes.WALLET) {
                    launchSingleTop = true
                }
            },
            onSend = { amountGrains, msg, isAnon ->
                feedViewModel.scrupleTipManager.sendTip(
                    recipientPubkey = req.recipientPubkey,
                    amountGrains = amountGrains,
                    message = msg,
                    isAnonymous = isAnon,
                    eventId = req.eventId,
                    aTag = req.aTag,
                    eventKind = req.eventKind
                )
            }
        )
    }

    Box(modifier = Modifier.padding(innerPadding)) {
    CompositionLocalProvider(
        LocalCanSign provides (signingMode != SigningMode.READ_ONLY),
        com.wisp.app.ui.component.LocalCurrentUserAvatarUrl provides topBarAvatarUrl,
        com.wisp.app.ui.util.LocalFavoriteAuthorActions provides favoriteAuthorActions,
        com.wisp.app.ui.component.LocalScrupleTipUi provides scrupleTipUi,
        com.wisp.app.translate.LocalTranslationRepository provides feedViewModel.translationRepo
    ) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = { fadeIn(tween(120)) },
        exitTransition = { fadeOut(tween(100)) },
        popEnterTransition = { fadeIn(tween(120)) },
        popExitTransition = { fadeOut(tween(100)) }
    ) {
        composable(Routes.SPLASH) {
            SplashScreen(
                authViewModel = authViewModel,
                onAccountCreated = {
                    authViewModel.isAddingAccount = false
                    navController.navigate(Routes.ONBOARDING_BACKUP_KEY) {
                        popUpTo(Routes.SPLASH) { inclusive = true }
                    }
                },
                onLoggedIn = {
                    activeTab = BottomTab.HOME
                    savedHomeThreadRoute = null
                    authViewModel.isAddingAccount = false
                    authViewModel.keyRepo.markOnboardingComplete()
                    pendingPostLoginReload = true
                    navController.navigate(Routes.LOADING) {
                        popUpTo(Routes.SPLASH) { inclusive = true }
                    }
                },
                startOnSignIn = authViewModel.isAddingAccount,
                onCancel = if (authViewModel.isAddingAccount) {
                    {
                        val prev = authViewModel.previousAccountPubkey
                        authViewModel.isAddingAccount = false
                        authViewModel.previousAccountPubkey = null
                        if (prev != null) onSwitchAccount(prev)
                    }
                } else null,
                onToggleTor = { feedViewModel.setTorEnabled(it) }
            )
        }

        composable(Routes.LOADING) {
            // Ensure relays are initialized whenever the loading screen is shown —
            // covers both initial cold start and account switches (where initRelays()
            // is not called eagerly so old relay connections fully close first).
            // On account switch this awaits the off-main repo re-key started by
            // onSwitchAccount, so startup runs against the new account's state.
            LaunchedEffect(Unit) {
                feedViewModel.awaitAccountSwitch()
                if (pendingPostLoginReload) {
                    pendingPostLoginReload = false
                    feedViewModel.reloadForNewAccount()
                    notificationsViewModel.resetForAccountSwitch()
                    forumsViewModel.reloadForAccount(feedViewModel.getUserPubkey())
                    scheduledPostRepo.reload(feedViewModel.getUserPubkey())
                    searchViewModel.reload()
                    composeViewModel.reloadBlossomRepo()
                    walletViewModel.refreshState()
                }
                feedViewModel.initRelays()
            }
            LoadingScreen(
                viewModel = feedViewModel,
                onReady = {
                    val share = pendingShare
                    val target = deepLinkRoute
                    if (share != null) {
                        navController.navigate(Routes.FEED) {
                            popUpTo(Routes.LOADING) { inclusive = true }
                        }
                        consumePendingShare(share)
                    } else if (target != null) {
                        onDeepLinkConsumed()
                        // Navigate to Feed first (as backstack root), then to the deep link target
                        navController.navigate(Routes.FEED) {
                            popUpTo(Routes.LOADING) { inclusive = true }
                        }
                        navController.navigate(target)
                    } else {
                        navController.navigate(Routes.FEED) {
                            popUpTo(Routes.LOADING) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(Routes.ONBOARDING_BACKUP_KEY) {
            BackHandler(onBack = onCancelOnboarding)
            OnboardingBackupKeyScreen(
                authViewModel = authViewModel,
                onContinue = {
                    navController.navigate(Routes.ONBOARDING_GRAPH) {
                        popUpTo(Routes.ONBOARDING_BACKUP_KEY) { inclusive = true }
                    }
                },
                onCancel = onCancelOnboarding
            )
        }

        composable(Routes.FEED) {
            FeedScreen(
                viewModel = feedViewModel,
                onOpenDrawer = openDrawer,
                pendingScrollToTop = pendingFeedScrollToTop,
                onScrollToTopConsumed = { pendingFeedScrollToTop = false },
                pendingFeedPicker = pendingFeedPicker,
                onPendingFeedPickerConsumed = { pendingFeedPicker = null },
                onManageEmojiPacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                onCompose = if (signingMode == SigningMode.READ_ONLY) null else {
                    {
                        replyTarget = null
                        quoteTarget = null
                        composeViewModel.clear()
                        navController.navigate(Routes.COMPOSE)
                    }
                },
                onReply = if (signingMode == SigningMode.READ_ONLY) { _ -> } else { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onRepost = { event ->
                    feedViewModel.sendRepost(event)
                },
                onQuote = { event ->
                    quoteTarget = event
                    replyTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onProfileClick = { pubkey ->
                    navController.navigate("profile/$pubkey")
                },
                onReact = { event, emoji ->
                    feedViewModel.toggleReaction(event, emoji)
                },
                onNoteClick = { event ->
                    navController.navigate("thread/${event.id}")
                },
                onQuotedNoteClick = { eventId ->
                    navController.navigate("thread/$eventId")
                },
                onWallet = {
                    navController.navigate(Routes.WALLET)
                },
                onSearch = {
                    navController.navigate(Routes.SEARCH) {
                        popUpTo(Routes.FEED) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onSearchQuery = navigateToSearchQuery,
                scheduledPostsCount = scheduledPosts.size,
                onOpenScheduledPosts = if (signingMode == SigningMode.READ_ONLY) null else {
                    { showScheduledPostsSheet = true }
                },
                onAddToList = { eventId -> addToListEventId = eventId },
                onRelayDetail = { url ->
                    navController.navigate("relay_detail/${java.net.URLEncoder.encode(url, "UTF-8")}")
                },
                onHashtagClick = { tag ->
                    navController.navigate("hashtag/${java.net.URLEncoder.encode(tag, "UTF-8")}")
                },
                onViewSetFeed = { set ->
                    val encodedName = java.net.URLEncoder.encode(set.name, "UTF-8")
                    val encodedTags = java.net.URLEncoder.encode(set.hashtags.joinToString(","), "UTF-8")
                    navController.navigate("hashtag_set/$encodedName/$encodedTags")
                },
                onArticleClick = { kind, author, dTag ->
                    navController.navigate(Routes.article(kind, author, dTag))
                },
                onGroupRoom = { relayUrl, groupId ->
                    val encoded = android.util.Base64.encodeToString(
                        relayUrl.toByteArray(Charsets.UTF_8),
                        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                    )
                    navController.navigate("group_room/$encoded/${android.net.Uri.encode(groupId)}")
                },
                onLiveStreamClick = { hostPubkey, dTag, relayHint ->
                    navController.navigate(Routes.liveStream(hostPubkey, dTag, relayHint))
                },
                fetchGroupPreview = { relayUrl, groupId ->
                    groupListViewModel.fetchGroupPreview(relayUrl, groupId)
                }
            )
        }

        composable(Routes.COMPOSE) { composeEntry ->
            // Initialize PoW toggle from persisted preferences
            LaunchedEffect(Unit) {
                composeViewModel.initPowState(feedViewModel.powPrefs.isNotePowEnabled())
            }
            val composeResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            ComposeScreen(
                viewModel = composeViewModel,
                relayPool = feedViewModel.relayPool,
                replyTo = replyTarget,
                quoteTo = quoteTarget,
                onBack = {
                    if (navController.currentBackStackEntry == composeEntry) navController.popBackStack()
                },
                outboxRouter = feedViewModel.outboxRouter,
                eventRepo = feedViewModel.eventRepo,
                profileRepo = feedViewModel.profileRepo,
                userPubkey = feedViewModel.getUserPubkey(),
                signer = activeSigner,
                onNotePublished = { feedViewModel.refreshNotifRepliesEtag() },
                powManager = feedViewModel.powManager,
                powPrefs = feedViewModel.powPrefs,
                resolvedEmojis = composeResolvedEmojis,
                scheduledPostsCount = scheduledPosts.size,
                onOpenScheduledPosts = { showScheduledPostsSheet = true },
                onSchedulePost = if (activeSigner != null) { text, tags, scheduledAtSec, expiresAtSec, onDone ->
                    rootScope.launch {
                        try {
                            val stampedTags = com.wisp.app.repo.BlockClockRepository.appendBlockHeightTagIfEnabled(
                                tags,
                                enabled = feedViewModel.interfacePrefs.isBlockHeightTagEnabled()
                            )
                            val signed = activeSigner.signEvent(
                                kind = 1,
                                content = text,
                                tags = stampedTags,
                                createdAt = scheduledAtSec
                            )
                            scheduledPostRepo.add(
                                com.wisp.app.repo.ScheduledPost(
                                    id = signed.id,
                                    content = text,
                                    signedEventJson = signed.toJson(),
                                    scheduledAtSec = scheduledAtSec,
                                    expiresAtSec = expiresAtSec
                                )
                            )
                            android.widget.Toast.makeText(
                                context,
                                context.getString(R.string.scheduled_status_queued),
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            onDone()
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(
                                context,
                                e.message ?: "Failed to schedule post",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } else null
            )
        }

        composable(Routes.RELAYS) {
            val relayViewModel: RelayViewModel = viewModel()
            LaunchedEffect(npub) {
                relayViewModel.relayPool = feedViewModel.relayPool
                relayViewModel.reload()
            }
            RelayScreen(
                viewModel = relayViewModel,
                relayPool = feedViewModel.relayPool,
                onBack = {
                    feedViewModel.refreshRelays()
                    navController.popBackStack()
                },
                signer = activeSigner
            )
        }

        composable(Routes.BLOSSOM_SERVERS) {
            val blossomServersViewModel: BlossomServersViewModel = viewModel()
            LaunchedEffect(npub) {
                blossomServersViewModel.reload()
                blossomServersViewModel.refreshServers()
            }
            BlossomServersScreen(
                viewModel = blossomServersViewModel,
                relayPool = feedViewModel.relayPool,
                onBack = { navController.popBackStack() },
                signer = activeSigner,
                pubkeyHex = feedViewModel.getUserPubkey()
            )
        }

        composable(Routes.WALLET) {
            WalletScreen(
                viewModel = walletViewModel,
                onBack = { navController.popBackStack() },
                scrupleRepo = feedViewModel.scrupleRepo,
                scrupleTipManager = feedViewModel.scrupleTipManager,
                scrupleTipReceiver = feedViewModel.scrupleTipReceiver,
                userPubkey = feedViewModel.getUserPubkey(),
                signer = activeSigner
            )
        }

        composable(Routes.PROFILE_EDIT) {
            val profileViewModel: ProfileViewModel = viewModel()
            LaunchedEffect(npub) {
                profileViewModel.loadCurrentProfile(feedViewModel.eventRepo, feedViewModel.relayPool)
            }
            ProfileEditScreen(
                viewModel = profileViewModel,
                relayPool = feedViewModel.relayPool,
                onBack = { navController.popBackStack() },
                signer = activeSigner
            )
        }

        composable(
            Routes.USER_PROFILE,
            arguments = listOf(navArgument("pubkey") { type = NavType.StringType })
        ) { backStackEntry ->
            val pubkey = backStackEntry.arguments?.getString("pubkey") ?: return@composable
            val isOwnProfile = pubkey == feedViewModel.getUserPubkey()
            val userProfileViewModel: UserProfileViewModel = viewModel()
            LaunchedEffect(userProfileViewModel) {
                userProfileViewModel.actionError.collect { msg ->
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            LaunchedEffect(pubkey) {
                userProfileViewModel.loadProfile(
                    pubkey = pubkey,
                    eventRepo = feedViewModel.eventRepo,
                    contactRepo = feedViewModel.contactRepo,
                    relayPool = feedViewModel.relayPool,
                    outboxRouter = feedViewModel.outboxRouter,
                    relayListRepo = feedViewModel.relayListRepo,
                    subManager = feedViewModel.subManager,
                    topRelayUrls = feedViewModel.getScoredRelays().take(5).map { it.url },
                    relayHintStore = feedViewModel.relayHintStore,
                    extendedNetworkRepo = feedViewModel.extendedNetworkRepo
                )
            }
            val isBlockedState by feedViewModel.muteRepo.blockedPubkeys.collectAsState()
            val profileSetListedIds by feedViewModel.bookmarkSetRepo.allListedEventIds.collectAsState()
            val profileBookmarkedIds by feedViewModel.bookmarkRepo.bookmarkedIds.collectAsState()
            val profileListedIds = remember(profileSetListedIds, profileBookmarkedIds) { profileSetListedIds + profileBookmarkedIds }
            val profilePinnedIds by if (isOwnProfile) feedViewModel.pinRepo.pinnedIds.collectAsState() else userProfileViewModel.pinnedNoteIds.collectAsState()
            val profileZapInProgress by feedViewModel.zapInProgress.collectAsState()
            val profileResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val profileUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            var showProfileEmojiLibrary by remember { mutableStateOf(false) }
            val profileNip85Enabled by feedViewModel.safetyPrefs.nip85Enabled.collectAsState()
            val profileNip85Map by feedViewModel.nip85Repo.assertions.collectAsState()
            val profileNip85Assertion = if (profileNip85Enabled) profileNip85Map[pubkey.lowercase()] else null
            LaunchedEffect(pubkey, profileNip85Enabled) {
                if (profileNip85Enabled) {
                    feedViewModel.fetchNip85Assertion(pubkey)
                }
            }
            UserProfileScreen(
                viewModel = userProfileViewModel,
                contactRepo = feedViewModel.contactRepo,
                relayPool = feedViewModel.relayPool,
                onBack = { navController.popBackStack() },
                onReply = { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onRepost = { event ->
                    feedViewModel.sendRepost(event)
                },
                onQuote = { event ->
                    quoteTarget = event
                    replyTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                eventRepo = feedViewModel.eventRepo,
                onNavigateToProfile = { pubkey -> navController.navigate("profile/$pubkey") },
                onToggleFollow = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                isOwnProfile = isOwnProfile,
                onEditProfile = {
                    navController.navigate(Routes.PROFILE_EDIT)
                },
                isBlocked = pubkey in isBlockedState,
                onBlockUser = {
                    feedViewModel.requestBlockUser(pubkey) {
                        navController.popBackStack()
                    }
                },
                onUnblockUser = { feedViewModel.unblockUser(pubkey) },
                onNoteClick = { event -> navController.navigate("thread/${event.id}") },
                onQuotedNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                onReact = { event, emoji -> feedViewModel.toggleReaction(event, emoji) },
                onZap = { event, amountMsats, message, isAnonymous, isPrivate -> feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate) },
                userPubkey = feedViewModel.getUserPubkey(),
                isWalletConnected = feedViewModel.activeWalletProvider.hasConnection(),
                onWallet = { navController.navigate(Routes.WALLET) },
                zapSuccess = feedViewModel.zapSuccess,
                zapError = feedViewModel.zapError,
                zapInProgressIds = profileZapInProgress,
                canPrivateZap = feedViewModel.hasLocalKeypair && feedViewModel.relayPool.hasDmRelays() && feedViewModel.relayListRepo.hasDmRelays(pubkey),
                fetchDmRelays = { pk -> feedViewModel.fetchDmRelaysIfMissing(pk) && feedViewModel.relayPool.hasDmRelays() },
                ownLists = feedViewModel.listRepo.ownLists.collectAsState().value,
                onAddToList = { dTag, pk -> feedViewModel.addToList(dTag, pk) },
                onRemoveFromList = { dTag, pk -> feedViewModel.removeFromList(dTag, pk) },
                onCreateList = { name, isPrivate -> feedViewModel.createList(name, isPrivate) },
                profilePubkey = pubkey,
                relayInfoRepo = feedViewModel.relayInfoRepo,
                nip05Repo = feedViewModel.nip05Repo,
                listedIds = profileListedIds,
                pinnedIds = profilePinnedIds,
                onTogglePin = { eventId -> feedViewModel.togglePin(eventId) },
                onDeleteEvent = { eventId, kind -> feedViewModel.deleteEvent(eventId, kind) },
                onAddNoteToList = { eventId -> addToListEventId = eventId },
                onSendDm = if (!isOwnProfile) {{ navController.navigate("dm/$pubkey") }} else null,
                onZapProfile = if (!isOwnProfile) { { amountMsats, message, isAnonymous ->
                    feedViewModel.socialActions.sendZapToPubkey(pubkey, amountMsats, message, isAnonymous)
                } } else null,
                signer = activeSigner,
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate(),
                onArticleClick = { kind, articleAuthor, articleDTag ->
                    navController.navigate(Routes.article(kind, articleAuthor, articleDTag))
                },
                onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                resolvedEmojis = profileResolvedEmojis,
                unicodeEmojis = profileUnicodeEmojis,
                onOpenEmojiLibrary = { showProfileEmojiLibrary = true },
                onSearch = {
                    navController.navigate(Routes.SEARCH) {
                        popUpTo(Routes.FEED) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onSearchQuery = navigateToSearchQuery,
                onSearchAuthor = {
                    val authorProfile = userProfileViewModel.profile.value
                        ?: ProfileData(pubkey = pubkey, name = null, displayName = null, about = null, picture = null, nip05 = null, banner = null, lud16 = null, updatedAt = 0)
                    searchViewModel.prepareAuthorSearch(authorProfile)
                    navController.navigate(Routes.SEARCH) {
                        popUpTo(Routes.FEED) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onPayInvoice = { bolt11 -> feedViewModel.payInvoice(bolt11) },
                onGroupRoom = { relayUrl, groupId ->
                    val encodedRelay = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(relayUrl.toByteArray())
                    navController.navigate("group_room/$encodedRelay/${android.net.Uri.encode(groupId)}")
                },
                onLiveStreamClick = { hostPubkey, dTag, relayHint ->
                    navController.navigate(Routes.liveStream(hostPubkey, dTag, relayHint))
                },
                fetchGroupPreview = { relayUrl, groupId -> groupListViewModel.fetchGroupPreview(relayUrl, groupId) },
                onAddEmojiSet = { pk, dTag -> feedViewModel.addSetToEmojiList(pk, dTag) },
                onRemoveEmojiSet = { pk, dTag -> feedViewModel.removeSetFromEmojiList(pk, dTag) },
                isEmojiSetAdded = { pk, dTag ->
                    val ref = com.wisp.app.nostr.Nip30.buildSetReference(pk, dTag)
                    feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                },
                onMuteUser = if (!isOwnProfile) { { feedViewModel.requestBlockUser(pubkey) } } else null,
                liveNowStreams = feedViewModel.liveNowStreams.collectAsState().value,
                nip85Assertion = profileNip85Assertion
            )
            if (showProfileEmojiLibrary) {
                com.wisp.app.ui.component.WispEmojiPickerSheet(
                    customEmojiRepo = feedViewModel.customEmojiRepo,
                    onOpenManagePacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                    onDismiss = { showProfileEmojiLibrary = false }
                )
            }
        }

        composable(Routes.SEARCH) {
            val searchSetListedIds by feedViewModel.bookmarkSetRepo.allListedEventIds.collectAsState()
            val searchBookmarkedIds by feedViewModel.bookmarkRepo.bookmarkedIds.collectAsState()
            val searchListedIds = remember(searchSetListedIds, searchBookmarkedIds) { searchSetListedIds + searchBookmarkedIds }
            var searchZapTarget by remember { mutableStateOf<NostrEvent?>(null) }
            val searchZapInProgress by feedViewModel.zapInProgress.collectAsState()
            var searchZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    searchZapAnimatingIds = searchZapAnimatingIds + eventId
                    delay(1500)
                    searchZapAnimatingIds = searchZapAnimatingIds - eventId
                }
            }
            if (searchZapTarget != null) {
                val zapRecipient = searchZapTarget!!.pubkey
                val userHasDmRelays = feedViewModel.relayPool.hasDmRelays()
                var recipientHasDmRelays by remember(zapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(zapRecipient))
                }
                if (userHasDmRelays && !recipientHasDmRelays) {
                    LaunchedEffect(zapRecipient) {
                        recipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(zapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = feedViewModel.activeWalletProvider.hasConnection(),
                    onDismiss = { searchZapTarget = null },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = searchZapTarget ?: return@ZapDialog
                        searchZapTarget = null
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    canPrivateZap = feedViewModel.hasLocalKeypair && userHasDmRelays && recipientHasDmRelays,
                    recipientPubkey = searchZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }
            SearchScreen(
                viewModel = searchViewModel,
                relayPool = feedViewModel.relayPool,
                eventRepo = feedViewModel.eventRepo,
                muteRepo = feedViewModel.muteRepo,
                contactRepo = feedViewModel.contactRepo,
                onProfileClick = { pubkey ->
                    navController.navigate("profile/$pubkey")
                },
                onNoteClick = { event ->
                    navController.navigate("thread/${event.id}")
                },
                onQuotedNoteClick = { eventId ->
                    navController.navigate("thread/$eventId")
                },
                onReply = { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onReact = { event, emoji ->
                    feedViewModel.toggleReaction(event, emoji)
                },
                onRepost = { event ->
                    feedViewModel.sendRepost(event)
                },
                onQuote = { event ->
                    quoteTarget = event
                    replyTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onZap = { event ->
                    searchZapTarget = event
                },
                zapInProgress = searchZapInProgress,
                zapAnimatingIds = searchZapAnimatingIds,
                onToggleFollow = { pubkey ->
                    feedViewModel.toggleFollow(pubkey)
                },
                onHashtagClick = { tag ->
                    navController.navigate("hashtag/${java.net.URLEncoder.encode(tag, "UTF-8")}")
                },
                onBlockUser = { pubkey ->
                    feedViewModel.requestBlockUser(pubkey)
                },
                userPubkey = feedViewModel.getUserPubkey(),
                listedIds = searchListedIds,
                onAddToList = { eventId -> addToListEventId = eventId },
                onDeleteEvent = { eventId, kind -> feedViewModel.deleteEvent(eventId, kind) },
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate(),
                onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                onAddEmojiSet = { pubkey, dTag -> feedViewModel.addSetToEmojiList(pubkey, dTag) },
                onRemoveEmojiSet = { pubkey, dTag -> feedViewModel.removeSetFromEmojiList(pubkey, dTag) },
                isEmojiSetAdded = { pubkey, dTag ->
                    val ref = com.wisp.app.nostr.Nip30.buildSetReference(pubkey, dTag)
                    feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                },
                nip05Repo = feedViewModel.nip05Repo,
                onOpenRoute = { route -> navController.navigate(route) },
                liveStreams = feedViewModel.allLiveStreams.collectAsState().value,
                onLiveStreamClick = { hostPubkey, dTag, relayHint ->
                    navController.navigate(Routes.liveStream(hostPubkey, dTag, relayHint))
                }
            )
        }

        composable(Routes.DM_LIST) {
            LaunchedEffect(Unit) {
                refreshInboxSubscriptionsIfStale()
                // Decrypt pending gift wraps when signer is available
                activeSigner?.let { dmListViewModel.decryptPending(it) }
                // Do not call markDmsRead() on list open — keep per-conversation unread highlights
                // active until the user opens an individual conversation.
                val allParticipants = dmListViewModel.conversationList.value.flatMap { it.participants }
                for (pubkey in allParticipants) {
                    feedViewModel.metadataFetcher.queueProfileFetch(pubkey)
                }
            }
            DmListScreen(
                viewModel = dmListViewModel,
                groupListViewModel = groupListViewModel,
                forumsViewModel = forumsViewModel,
                eventRepo = feedViewModel.eventRepo,
                pendingScrollToTop = pendingChatScrollToTop,
                onScrollToTopConsumed = { pendingChatScrollToTop = false },
                userPubkey = feedViewModel.getUserPubkey(),
                signer = activeSigner,
                onOpenDrawer = openDrawer,
                onSearch = {
                    navController.navigate(Routes.SEARCH) {
                        popUpTo(Routes.FEED) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onSearchQuery = navigateToSearchQuery,
                onConversation = { convo ->
                    dmListViewModel.markConversationRead(convo.conversationKey)
                    if (convo.isGroup) {
                        navController.navigate("dm/group/${convo.conversationKey.replace(",", "~")}")
                    } else {
                        navController.navigate("dm/${convo.peerPubkey}")
                    }
                },
                onNewGroupDm = {
                    navController.navigate(Routes.CONTACT_PICKER)
                },
                onGroupRoom = { relayUrl, groupId ->
                    val encoded = android.util.Base64.encodeToString(
                        relayUrl.toByteArray(Charsets.UTF_8),
                        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                    )
                    navController.navigate("group_room/$encoded/${android.net.Uri.encode(groupId)}")
                },
                onQueueProfileFetches = { pubkeys ->
                    pubkeys.forEach { pk -> feedViewModel.metadataFetcher.queueProfileFetch(pk) }
                }
            )
        }

        composable(Routes.CONTACT_PICKER) {
            val userPubkey = feedViewModel.getUserPubkey() ?: return@composable
            ContactPickerScreen(
                viewModel = dmListViewModel,
                eventRepo = feedViewModel.eventRepo,
                contactRepo = feedViewModel.contactRepo,
                onBack = { navController.popBackStack() },
                onConfirm = { conversationKey ->
                    navController.popBackStack()
                    navController.navigate("dm/group/${conversationKey.replace(",", "~")}")
                },
                myPubkey = userPubkey
            )
        }

        composable(
            Routes.DM_CONVERSATION,
            arguments = listOf(navArgument("pubkey") { type = NavType.StringType })
        ) { backStackEntry ->
            val pubkey = backStackEntry.arguments?.getString("pubkey") ?: return@composable
            val dmConvoViewModel: DmConversationViewModel = viewModel()
            val userPubkey = feedViewModel.getUserPubkey()
            LaunchedEffect(pubkey) {
                refreshInboxSubscriptionsIfStale()
                dmConvoViewModel.init(
                    peerPubkeyHex = pubkey,
                    dmRepository = feedViewModel.dmRepo,
                    relayListRepository = feedViewModel.relayListRepo,
                    relayPool = feedViewModel.relayPool,
                    powPreferences = feedViewModel.powPrefs,
                    myPubkeyHex = userPubkey
                )
                activeSigner?.let { dmConvoViewModel.decryptPending(it, feedViewModel.muteRepo) }
            }
            val peerProfile = feedViewModel.eventRepo.getProfileData(pubkey)
            val userProfile = userPubkey?.let { feedViewModel.eventRepo.getProfileData(it) }
            val dmResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val dmUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            var showDmEmojiLibrary by remember { mutableStateOf(false) }
            DmConversationScreen(
                viewModel = dmConvoViewModel,
                relayPool = feedViewModel.relayPool,
                peerProfile = peerProfile,
                userProfile = userProfile,
                userPubkey = userPubkey,
                eventRepo = feedViewModel.eventRepo,
                relayInfoRepo = feedViewModel.relayInfoRepo,
                onBack = { navController.popBackStack() },
                onProfileClick = { pk -> navController.navigate("profile/$pk") },
                onNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                peerPubkey = pubkey,
                signer = activeSigner,
                socialActionManager = feedViewModel.socialActions,
                isWalletConnected = feedViewModel.activeWalletProvider.hasConnection(),
                onGoToWallet = { navController.navigate(Routes.WALLET) },
                noteActions = remember {
                    com.wisp.app.ui.component.NoteActions(
                        nip05Repo = feedViewModel.nip05Repo,
                        onAddEmojiSet = { pk, dTag -> feedViewModel.addSetToEmojiList(pk, dTag) },
                        onRemoveEmojiSet = { pk, dTag -> feedViewModel.removeSetFromEmojiList(pk, dTag) },
                        isEmojiSetAdded = { pk, dTag ->
                            val ref = com.wisp.app.nostr.Nip30.buildSetReference(pk, dTag)
                            feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                        },
                        resolvedEmojisProvider = { feedViewModel.customEmojiRepo.resolvedEmojis.value },
                        unicodeEmojisProvider = { feedViewModel.customEmojiRepo.sortedUnicodeEmojis.value },
                        onOpenEmojiLibrary = { showDmEmojiLibrary = true }
                    )
                },
                resolvedEmojis = dmResolvedEmojis,
                unicodeEmojis = dmUnicodeEmojis,
                onOpenEmojiLibrary = { showDmEmojiLibrary = true },
                onEmojiUsed = { feedViewModel.customEmojiRepo.recordEmojiUsage(it) },
                blossomRepo = feedViewModel.blossomRepo
            )
            if (showDmEmojiLibrary) {
                com.wisp.app.ui.component.WispEmojiPickerSheet(
                    customEmojiRepo = feedViewModel.customEmojiRepo,
                    onOpenManagePacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                    onDismiss = { showDmEmojiLibrary = false }
                )
            }
        }

        composable(
            Routes.DM_CONVERSATION_GROUP,
            arguments = listOf(navArgument("conversationKey") { type = NavType.StringType })
        ) { backStackEntry ->
            val encodedKey = backStackEntry.arguments?.getString("conversationKey") ?: return@composable
            val convKey = encodedKey.replace("~", ",")
            val participantList = convKey.split(",").filter { it != feedViewModel.getUserPubkey() }
            val dmConvoViewModel: DmConversationViewModel = viewModel()
            val userPubkey = feedViewModel.getUserPubkey()
            LaunchedEffect(convKey) {
                refreshInboxSubscriptionsIfStale()
                dmConvoViewModel.init(
                    peerPubkeyHex = participantList.firstOrNull() ?: "",
                    dmRepository = feedViewModel.dmRepo,
                    relayListRepository = feedViewModel.relayListRepo,
                    relayPool = feedViewModel.relayPool,
                    powPreferences = feedViewModel.powPrefs,
                    myPubkeyHex = userPubkey,
                    participantPubkeys = participantList
                )
                activeSigner?.let { dmConvoViewModel.decryptPending(it, feedViewModel.muteRepo) }
                for (pubkey in participantList) {
                    feedViewModel.metadataFetcher.queueProfileFetch(pubkey)
                }
            }
            val peerProfile = participantList.firstOrNull()?.let { feedViewModel.eventRepo.getProfileData(it) }
            val userProfile = userPubkey?.let { feedViewModel.eventRepo.getProfileData(it) }
            val dmGroupResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val dmGroupUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            var showDmGroupEmojiLibrary by remember { mutableStateOf(false) }
            DmConversationScreen(
                viewModel = dmConvoViewModel,
                relayPool = feedViewModel.relayPool,
                peerProfile = peerProfile,
                userProfile = userProfile,
                userPubkey = userPubkey,
                eventRepo = feedViewModel.eventRepo,
                relayInfoRepo = feedViewModel.relayInfoRepo,
                onBack = { navController.popBackStack() },
                onProfileClick = { pk -> navController.navigate("profile/$pk") },
                onNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                peerPubkey = participantList.firstOrNull() ?: "",
                participants = participantList,
                signer = activeSigner,
                socialActionManager = feedViewModel.socialActions,
                isWalletConnected = feedViewModel.activeWalletProvider.hasConnection(),
                onGoToWallet = { navController.navigate(Routes.WALLET) },
                noteActions = remember {
                    com.wisp.app.ui.component.NoteActions(
                        nip05Repo = feedViewModel.nip05Repo,
                        onAddEmojiSet = { pk, dTag -> feedViewModel.addSetToEmojiList(pk, dTag) },
                        onRemoveEmojiSet = { pk, dTag -> feedViewModel.removeSetFromEmojiList(pk, dTag) },
                        isEmojiSetAdded = { pk, dTag ->
                            val ref = com.wisp.app.nostr.Nip30.buildSetReference(pk, dTag)
                            feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                        },
                        resolvedEmojisProvider = { feedViewModel.customEmojiRepo.resolvedEmojis.value },
                        unicodeEmojisProvider = { feedViewModel.customEmojiRepo.sortedUnicodeEmojis.value },
                        onOpenEmojiLibrary = { showDmGroupEmojiLibrary = true }
                    )
                },
                resolvedEmojis = dmGroupResolvedEmojis,
                unicodeEmojis = dmGroupUnicodeEmojis,
                onOpenEmojiLibrary = { showDmGroupEmojiLibrary = true },
                onEmojiUsed = { feedViewModel.customEmojiRepo.recordEmojiUsage(it) },
                blossomRepo = feedViewModel.blossomRepo
            )
            if (showDmGroupEmojiLibrary) {
                com.wisp.app.ui.component.WispEmojiPickerSheet(
                    customEmojiRepo = feedViewModel.customEmojiRepo,
                    onOpenManagePacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                    onDismiss = { showDmGroupEmojiLibrary = false }
                )
            }
        }

        composable(
            Routes.GROUP_ROOM,
            arguments = listOf(
                navArgument("encodedRelay") { type = NavType.StringType },
                navArgument("groupId") { type = NavType.StringType },
                navArgument("scrollTo") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            val encodedRelay = backStackEntry.arguments?.getString("encodedRelay") ?: return@composable
            val groupId = backStackEntry.arguments?.getString("groupId") ?: return@composable
            val scrollToMessageId = backStackEntry.arguments?.getString("scrollTo")
            val relayUrl = String(
                android.util.Base64.decode(encodedRelay, android.util.Base64.URL_SAFE),
                Charsets.UTF_8
            )
            val groupRoomViewModel: com.wisp.app.viewmodel.GroupRoomViewModel = viewModel()
            // Pre-compute from current repo state so the first composition doesn't flash
            // the join screen for groups the user has already joined.
            val initialRoom = remember(relayUrl, groupId) {
                feedViewModel.groupRepo.getRoom(relayUrl, groupId)
            }
            LaunchedEffect(relayUrl, groupId) {
                groupRoomViewModel.init(groupId, relayUrl, feedViewModel.groupRepo, feedViewModel.relayPool)
                feedViewModel.metadataFetcher.queueProfileFetch(feedViewModel.getUserPubkey() ?: "")
                groupListViewModel.markGroupRead(relayUrl, groupId)
            }
            // Only subscribe eagerly if the group is already joined locally —
            // otherwise messages arrive before the room exists in the repo and get
            // silently dropped.  joinGroup/silentJoin handle their own subscriptions.
            DisposableEffect(relayUrl, groupId) {
                if (initialRoom != null) {
                    groupListViewModel.subscribeToGroup(relayUrl, groupId)
                }
                onDispose {
                    groupListViewModel.markGroupRead(relayUrl, groupId)
                    groupListViewModel.unsubscribeFromGroup(relayUrl, groupId)
                }
            }
            val groupRoomContext = LocalContext.current
            val groupRoomUploadScope = rememberCoroutineScope()
            var groupRoomUploadProgress by remember { mutableStateOf<String?>(null) }
            var groupRoomZapTarget by remember { mutableStateOf<com.wisp.app.nostr.NostrEvent?>(null) }
            var groupRoomZapInitialSats by remember { mutableStateOf<Int?>(null) }
            var showGroupRoomEmojiLibrary by remember { mutableStateOf(false) }
            val groupRoomResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val groupRoomUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            val groupRoomZapVersion by feedViewModel.eventRepo.zapVersion.collectAsState()
            val groupRoomZapInProgress by feedViewModel.zapInProgress.collectAsState()
            var groupRoomZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    groupRoomZapAnimatingIds = groupRoomZapAnimatingIds + eventId
                    kotlinx.coroutines.delay(1500)
                    groupRoomZapAnimatingIds = groupRoomZapAnimatingIds - eventId
                }
            }
            val isNwcConnected = feedViewModel.activeWalletProvider.hasConnection()

            if (groupRoomZapTarget != null) {
                val zapRecipient = groupRoomZapTarget!!.pubkey
                var recipientHasDmRelays by remember(zapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(zapRecipient))
                }
                if (feedViewModel.relayPool.hasDmRelays() && !recipientHasDmRelays) {
                    LaunchedEffect(zapRecipient) {
                        recipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(zapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = isNwcConnected,
                    onDismiss = {
                        groupRoomZapTarget = null
                        groupRoomZapInitialSats = null
                    },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = groupRoomZapTarget ?: return@ZapDialog
                        groupRoomZapTarget = null
                        groupRoomZapInitialSats = null
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    canPrivateZap = feedViewModel.hasLocalKeypair && feedViewModel.relayPool.hasDmRelays() && recipientHasDmRelays,
                    initialSatsHint = groupRoomZapInitialSats,
                    recipientPubkey = groupRoomZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }
            val groupRoomMediaLauncher = rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia()
            ) { uris ->
                if (uris.isNotEmpty()) {
                    groupRoomUploadScope.launch {
                        val total = uris.size
                        for ((index, uri) in uris.withIndex()) {
                            try {
                                groupRoomUploadProgress = if (total > 1) "Uploading ${index + 1}/$total..." else "Uploading..."
                                val uploaded = com.wisp.app.ui.util.MediaUploadHelper.uploadUri(
                                    context = groupRoomContext,
                                    uri = uri,
                                    blossomRepo = feedViewModel.blossomRepo,
                                    signer = activeSigner
                                )
                                groupRoomViewModel.appendToText(uploaded.url)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(
                                    groupRoomContext,
                                    e.message ?: "Media upload failed",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        groupRoomUploadProgress = null
                    }
                }
            }
            com.wisp.app.ui.screen.GroupRoomScreen(
                viewModel = groupRoomViewModel,
                initialRoom = initialRoom,
                scrollToMessageId = scrollToMessageId,
                relayPool = feedViewModel.relayPool,
                eventRepo = feedViewModel.eventRepo,
                signer = activeSigner,
                onBack = { navController.popBackStack() },
                onProfileClick = { pk -> navController.navigate("profile/$pk") },
                onNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                onGroupDetail = { navController.navigate("group_detail/$encodedRelay/${android.net.Uri.encode(groupId)}") },
                onJoin = { groupListViewModel.joinGroup(relayUrl, groupId, activeSigner) },
                onAlreadyMember = { groupListViewModel.silentJoin(relayUrl, groupId, activeSigner) },
                fetchGroupPreview = { rUrl, gId -> groupListViewModel.fetchGroupPreview(rUrl, gId) },
                onPickMedia = {
                    groupRoomMediaLauncher.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo
                        )
                    )
                },
                onUploadMedia = { uris, onUrl ->
                    groupRoomUploadScope.launch {
                        val total = uris.size
                        for ((index, uri) in uris.withIndex()) {
                            try {
                                groupRoomUploadProgress = if (total > 1) "Uploading ${index + 1}/$total..." else "Uploading..."
                                val uploaded = com.wisp.app.ui.util.MediaUploadHelper.uploadUri(
                                    context = groupRoomContext,
                                    uri = uri,
                                    blossomRepo = feedViewModel.blossomRepo,
                                    signer = activeSigner
                                )
                                onUrl(uploaded.url)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(
                                    groupRoomContext,
                                    e.message ?: "Media upload failed",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        groupRoomUploadProgress = null
                    }
                },
                uploadProgress = groupRoomUploadProgress,
                myPubkey = feedViewModel.getUserPubkey(),
                onZap = { msgId, senderPubkey ->
                    groupRoomZapInitialSats = null
                    groupRoomZapTarget = com.wisp.app.nostr.NostrEvent(
                        id = msgId,
                        pubkey = senderPubkey,
                        created_at = 0L,
                        kind = com.wisp.app.nostr.Nip29.KIND_CHAT_MESSAGE,
                        tags = listOf(listOf("h", groupId)),
                        content = "",
                        sig = ""
                    )
                    feedViewModel.relayPool.sendToRelayOrEphemeral(
                        relayUrl,
                        com.wisp.app.nostr.ClientMessage.req(
                            subscriptionId = "zap-rcpt-grp-${msgId.take(12)}",
                            filter = com.wisp.app.nostr.Filter(kinds = listOf(9735), eTags = listOf(msgId))
                        ),
                        skipBadCheck = true
                    )
                },
                onZapPreset = { msgId, senderPubkey, sats ->
                    groupRoomZapInitialSats = sats
                    groupRoomZapTarget = com.wisp.app.nostr.NostrEvent(
                        id = msgId,
                        pubkey = senderPubkey,
                        created_at = 0L,
                        kind = com.wisp.app.nostr.Nip29.KIND_CHAT_MESSAGE,
                        tags = listOf(listOf("h", groupId)),
                        content = "",
                        sig = ""
                    )
                    feedViewModel.relayPool.sendToRelayOrEphemeral(
                        relayUrl,
                        com.wisp.app.nostr.ClientMessage.req(
                            subscriptionId = "zap-rcpt-grp-${msgId.take(12)}",
                            filter = com.wisp.app.nostr.Filter(kinds = listOf(9735), eTags = listOf(msgId))
                        ),
                        skipBadCheck = true
                    )
                },
                resolvedEmojis = groupRoomResolvedEmojis,
                unicodeEmojis = groupRoomUnicodeEmojis,
                zapVersion = groupRoomZapVersion,
                zapAnimatingIds = groupRoomZapAnimatingIds,
                zapInProgressIds = groupRoomZapInProgress,
                onOpenEmojiLibrary = { showGroupRoomEmojiLibrary = true },
                onFollowAuthor = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                onBlockAuthor = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                isFollowing = { pubkey -> feedViewModel.contactRepo.isFollowing(pubkey) },
                noteActions = remember {
                    com.wisp.app.ui.component.NoteActions(
                        nip05Repo = feedViewModel.nip05Repo,
                        onNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                        onAddEmojiSet = { pk, dTag -> feedViewModel.addSetToEmojiList(pk, dTag) },
                        onRemoveEmojiSet = { pk, dTag -> feedViewModel.removeSetFromEmojiList(pk, dTag) },
                        isEmojiSetAdded = { pk, dTag ->
                            val ref = com.wisp.app.nostr.Nip30.buildSetReference(pk, dTag)
                            feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                        },
                        resolvedEmojisProvider = { feedViewModel.customEmojiRepo.resolvedEmojis.value },
                        unicodeEmojisProvider = { feedViewModel.customEmojiRepo.sortedUnicodeEmojis.value },
                        onOpenEmojiLibrary = { showGroupRoomEmojiLibrary = true }
                    )
                },
                onEmojiUsed = { feedViewModel.customEmojiRepo.recordEmojiUsage(it) }
            )
            if (showGroupRoomEmojiLibrary) {
                com.wisp.app.ui.component.WispEmojiPickerSheet(
                    customEmojiRepo = feedViewModel.customEmojiRepo,
                    onOpenManagePacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                    onDismiss = { showGroupRoomEmojiLibrary = false }
                )
            }
        }

        composable(
            Routes.GROUP_DETAIL,
            arguments = listOf(
                navArgument("encodedRelay") { type = NavType.StringType },
                navArgument("groupId") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val encodedRelay = backStackEntry.arguments?.getString("encodedRelay") ?: return@composable
            val groupId = backStackEntry.arguments?.getString("groupId") ?: return@composable
            val relayUrl = String(
                android.util.Base64.decode(encodedRelay, android.util.Base64.URL_SAFE),
                Charsets.UTF_8
            )
            val groupDetailContext = LocalContext.current
            val groupPictureUploadScope = rememberCoroutineScope()
            var pendingPictureCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
            val groupPictureLauncher = rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
            ) { uri ->
                val callback = pendingPictureCallback ?: return@rememberLauncherForActivityResult
                pendingPictureCallback = null
                uri ?: run { callback(""); return@rememberLauncherForActivityResult }
                groupPictureUploadScope.launch {
                    try {
                        val uploaded = com.wisp.app.ui.util.MediaUploadHelper.uploadUri(
                            context = groupDetailContext,
                            uri = uri,
                            blossomRepo = feedViewModel.blossomRepo,
                            signer = activeSigner
                        )
                        callback(uploaded.url)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(
                            groupDetailContext,
                            e.message ?: "Group picture upload failed",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        callback("")
                    }
                }
            }
            com.wisp.app.ui.screen.GroupDetailScreen(
                groupId = groupId,
                relayUrl = relayUrl,
                groupListViewModel = groupListViewModel,
                eventRepo = feedViewModel.eventRepo,
                myPubkey = feedViewModel.getUserPubkey(),
                signer = activeSigner,
                relayPool = feedViewModel.relayPool,
                onBack = { navController.popBackStack() },
                onLeave = {
                    navController.navigate(Routes.DM_LIST) {
                        popUpTo(Routes.DM_LIST) { inclusive = false }
                    }
                },
                onDelete = {
                    navController.navigate(Routes.DM_LIST) {
                        popUpTo(Routes.DM_LIST) { inclusive = false }
                    }
                },
                onPickPicture = { callback ->
                    pendingPictureCallback = callback
                    groupPictureLauncher.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                }
            )
        }

        composable(
            Routes.THREAD,
            arguments = listOf(navArgument("eventId") { type = NavType.StringType })
        ) { backStackEntry ->
            val eventId = backStackEntry.arguments?.getString("eventId") ?: return@composable
            val threadViewModel: ThreadViewModel = viewModel()
            LaunchedEffect(eventId) {
                feedViewModel.pauseEngagement()
                threadViewModel.loadThread(
                    eventId = eventId,
                    eventRepo = feedViewModel.eventRepo,
                    relayPool = feedViewModel.relayPool,
                    outboxRouter = feedViewModel.outboxRouter,
                    subManager = feedViewModel.subManager,
                    metadataFetcher = feedViewModel.metadataFetcher,
                    muteRepo = feedViewModel.muteRepo,
                    relayListRepo = feedViewModel.relayListRepo,
                    relayHintStore = feedViewModel.relayHintStore,
                    spamClassifier = feedViewModel.nspamClassifier,
                    spamAuthorCache = feedViewModel.spamAuthorCache,
                    safetyPrefs = feedViewModel.safetyPrefs,
                    contactRepo = feedViewModel.contactRepo
                )
            }
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose { feedViewModel.resumeEngagement() }
            }
            var threadZapTarget by remember { mutableStateOf<NostrEvent?>(null) }
            val threadZapInProgress by feedViewModel.zapInProgress.collectAsState()
            var threadZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            val isNwcConnected = feedViewModel.activeWalletProvider.hasConnection()
            var showThreadEmojiLibrary by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    threadZapAnimatingIds = threadZapAnimatingIds + eventId
                    kotlinx.coroutines.delay(1500)
                    threadZapAnimatingIds = threadZapAnimatingIds - eventId
                }
            }

            if (threadZapTarget != null) {
                val threadZapRecipient = threadZapTarget!!.pubkey
                val threadUserHasDmRelays = feedViewModel.relayPool.hasDmRelays()
                var threadRecipientHasDmRelays by remember(threadZapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(threadZapRecipient))
                }
                if (threadUserHasDmRelays && !threadRecipientHasDmRelays) {
                    LaunchedEffect(threadZapRecipient) {
                        threadRecipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(threadZapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = isNwcConnected,
                    onDismiss = { threadZapTarget = null },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = threadZapTarget ?: return@ZapDialog
                        threadZapTarget = null
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    canPrivateZap = feedViewModel.hasLocalKeypair && threadUserHasDmRelays && threadRecipientHasDmRelays,
                    forcePrivate = threadZapTarget?.id?.let { feedViewModel.eventRepo.isPrivate(it) } == true,
                    recipientPubkey = threadZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }
            val threadSetListedIds by feedViewModel.bookmarkSetRepo.allListedEventIds.collectAsState()
            val threadBookmarkedIds by feedViewModel.bookmarkRepo.bookmarkedIds.collectAsState()
            val threadListedIds = remember(threadSetListedIds, threadBookmarkedIds) { threadSetListedIds + threadBookmarkedIds }
            val threadPinnedIds by feedViewModel.pinRepo.pinnedIds.collectAsState()
            val threadResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val threadUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            ThreadScreen(
                viewModel = threadViewModel,
                eventRepo = feedViewModel.eventRepo,
                contactRepo = feedViewModel.contactRepo,
                relayInfoRepo = feedViewModel.relayInfoRepo,
                nip05Repo = feedViewModel.nip05Repo,
                userPubkey = feedViewModel.getUserPubkey(),
                onBack = { navController.popBackStack() },
                onReply = { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onProfileClick = { pubkey ->
                    navController.navigate("profile/$pubkey")
                },
                onNoteClick = { event ->
                    navController.navigate("thread/${event.id}")
                },
                onQuotedNoteClick = { eventId ->
                    navController.navigate("thread/$eventId")
                },
                onReact = { event, emoji ->
                    feedViewModel.toggleReaction(event, emoji)
                },
                onRepost = { event ->
                    feedViewModel.sendRepost(event)
                },
                onQuote = { event ->
                    quoteTarget = event
                    replyTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onToggleFollow = { pubkey ->
                    feedViewModel.toggleFollow(pubkey)
                },
                onBlockUser = { pubkey ->
                    feedViewModel.requestBlockUser(pubkey)
                },
                onZap = { event -> threadZapTarget = event },
                zapAnimatingIds = threadZapAnimatingIds,
                zapInProgressIds = threadZapInProgress,
                listedIds = threadListedIds,
                pinnedIds = threadPinnedIds,
                onTogglePin = { eventId -> feedViewModel.togglePin(eventId) },
                onDeleteEvent = { eventId, kind -> feedViewModel.deleteEvent(eventId, kind) },
                onAddToList = { eventId -> addToListEventId = eventId },
                onHashtagClick = { tag ->
                    navController.navigate("hashtag/${java.net.URLEncoder.encode(tag, "UTF-8")}")
                },
                onRelayClick = { url ->
                    feedViewModel.setSelectedRelay(url)
                    feedViewModel.setFeedType(FeedType.RELAY)
                    navController.popBackStack(Routes.FEED, inclusive = false)
                },
                onArticleClick = { kind, author, dTag ->
                    navController.navigate(Routes.article(kind, author, dTag))
                },
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate(),
                resolvedEmojis = threadResolvedEmojis,
                unicodeEmojis = threadUnicodeEmojis,
                onOpenEmojiLibrary = { showThreadEmojiLibrary = true },
                onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                onPayInvoice = { bolt11 -> feedViewModel.payInvoice(bolt11) },
                onGroupRoom = { relayUrl, groupId ->
                    val encodedRelay = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(relayUrl.toByteArray())
                    navController.navigate("group_room/$encodedRelay/${android.net.Uri.encode(groupId)}")
                },
                onLiveStreamClick = { hostPubkey, dTag, relayHint ->
                    navController.navigate(Routes.liveStream(hostPubkey, dTag, relayHint))
                },
                fetchGroupPreview = { relayUrl, groupId -> groupListViewModel.fetchGroupPreview(relayUrl, groupId) },
                onAddEmojiSet = { pubkey, dTag -> feedViewModel.addSetToEmojiList(pubkey, dTag) },
                onRemoveEmojiSet = { pubkey, dTag -> feedViewModel.removeSetFromEmojiList(pubkey, dTag) },
                isEmojiSetAdded = { pubkey, dTag ->
                    val ref = com.wisp.app.nostr.Nip30.buildSetReference(pubkey, dTag)
                    feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                },
                canPrivateZapFor = { event ->
                    feedViewModel.hasLocalKeypair &&
                        feedViewModel.relayPool.hasDmRelays() &&
                        feedViewModel.relayListRepo.hasDmRelays(event.pubkey)
                }
            )

            if (showThreadEmojiLibrary) {
                com.wisp.app.ui.component.WispEmojiPickerSheet(
                    customEmojiRepo = feedViewModel.customEmojiRepo,
                    onOpenManagePacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                    onDismiss = { showThreadEmojiLibrary = false }
                )
            }
        }

        composable(
            Routes.HASHTAG_FEED,
            arguments = listOf(navArgument("tag") { type = NavType.StringType })
        ) { backStackEntry ->
            val encodedTag = backStackEntry.arguments?.getString("tag") ?: return@composable
            val tag = java.net.URLDecoder.decode(encodedTag, "UTF-8")
            val hashtagFeedViewModel: HashtagFeedViewModel = viewModel()
            LaunchedEffect(tag) {
                hashtagFeedViewModel.loadHashtag(
                    tag = tag,
                    relayPool = feedViewModel.relayPool,
                    eventRepo = feedViewModel.eventRepo,
                    muteRepo = feedViewModel.muteRepo,
                    outboxRouter = feedViewModel.outboxRouter,
                    relayScoreBoard = feedViewModel.relayScoreBoard
                )
            }
            var hashtagZapTarget by remember { mutableStateOf<NostrEvent?>(null) }
            val hashtagZapInProgress by feedViewModel.zapInProgress.collectAsState()
            var hashtagZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            val isHashtagNwcConnected = feedViewModel.activeWalletProvider.hasConnection()

            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    hashtagZapAnimatingIds = hashtagZapAnimatingIds + eventId
                    kotlinx.coroutines.delay(1500)
                    hashtagZapAnimatingIds = hashtagZapAnimatingIds - eventId
                }
            }

            if (hashtagZapTarget != null) {
                val hashtagZapRecipient = hashtagZapTarget!!.pubkey
                val hashtagUserHasDmRelays = feedViewModel.relayPool.hasDmRelays()
                var hashtagRecipientHasDmRelays by remember(hashtagZapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(hashtagZapRecipient))
                }
                if (hashtagUserHasDmRelays && !hashtagRecipientHasDmRelays) {
                    LaunchedEffect(hashtagZapRecipient) {
                        hashtagRecipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(hashtagZapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = isHashtagNwcConnected,
                    onDismiss = { hashtagZapTarget = null },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = hashtagZapTarget ?: return@ZapDialog
                        hashtagZapTarget = null
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    canPrivateZap = feedViewModel.hasLocalKeypair && hashtagUserHasDmRelays && hashtagRecipientHasDmRelays,
                    recipientPubkey = hashtagZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }

            val hashtagNoteActions = remember {
                com.wisp.app.ui.component.NoteActions(
                    onReply = { event ->
                        replyTarget = event
                        quoteTarget = null
                        composeViewModel.clear()
                        navController.navigate(Routes.COMPOSE)
                    },
                    onReact = { event, emoji -> feedViewModel.toggleReaction(event, emoji) },
                    onRepost = { event -> feedViewModel.sendRepost(event) },
                    onQuote = { event ->
                        quoteTarget = event
                        replyTarget = null
                        composeViewModel.clear()
                        navController.navigate(Routes.COMPOSE)
                    },
                    onZap = { event -> hashtagZapTarget = event },
                    onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                    onNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                    onAddToList = { eventId -> addToListEventId = eventId },
                    onFollowAuthor = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                    onBlockAuthor = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                    onPin = { eventId -> feedViewModel.togglePin(eventId) },
                    isFollowing = { pubkey -> feedViewModel.contactRepo.isFollowing(pubkey) },
                    userPubkey = feedViewModel.getUserPubkey(),
                    nip05Repo = feedViewModel.nip05Repo,
                    onHashtagClick = { clickedTag ->
                        navController.navigate("hashtag/${java.net.URLEncoder.encode(clickedTag, "UTF-8")}")
                    },
                    onRelayClick = { url ->
                        feedViewModel.setSelectedRelay(url)
                        feedViewModel.setFeedType(FeedType.RELAY)
                        navController.popBackStack(Routes.FEED, inclusive = false)
                    },
                    onArticleClick = { kind, author, dTag ->
                        navController.navigate(Routes.article(kind, author, dTag))
                    },
                    onPayInvoice = { bolt11 -> feedViewModel.payInvoice(bolt11) },
                    onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                    onGroupRoom = { relayUrl, groupId ->
                        val encoded = android.util.Base64.encodeToString(
                            relayUrl.toByteArray(Charsets.UTF_8),
                            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                        )
                        navController.navigate("group_room/$encoded/${android.net.Uri.encode(groupId)}")
                    },
                    groupMetadataProvider = { relayUrl, groupId -> feedViewModel.groupRepo.getRoom(relayUrl, groupId)?.metadata },
                    fetchGroupPreview = { relayUrl, groupId -> groupListViewModel.fetchGroupPreview(relayUrl, groupId) },
                    onAddEmojiSet = { pubkey, dTag -> feedViewModel.addSetToEmojiList(pubkey, dTag) },
                    onRemoveEmojiSet = { pubkey, dTag -> feedViewModel.removeSetFromEmojiList(pubkey, dTag) },
                    isEmojiSetAdded = { pubkey, dTag ->
                        val ref = com.wisp.app.nostr.Nip30.buildSetReference(pubkey, dTag)
                        feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                    },
                    resolvedEmojisProvider = { feedViewModel.customEmojiRepo.resolvedEmojis.value },
                    unicodeEmojisProvider = { feedViewModel.customEmojiRepo.sortedUnicodeEmojis.value }
                )
            }
            val interestSets by feedViewModel.interestRepo.sets.collectAsState()
            val interestSetsFetched by feedViewModel.interestSetsFetched.collectAsState()
            LaunchedEffect(Unit) {
                feedViewModel.fetchInterestSetsIfMissing()
            }
            HashtagFeedScreen(
                viewModel = hashtagFeedViewModel,
                eventRepo = feedViewModel.eventRepo,
                userPubkey = feedViewModel.getUserPubkey(),
                noteActions = hashtagNoteActions,
                interestSets = interestSets,
                interestSetsLoaded = interestSetsFetched,
                onFollowHashtag = { dTag -> feedViewModel.followHashtag(tag, dTag) },
                onUnfollowHashtag = { dTag -> feedViewModel.unfollowHashtag(tag, dTag) },
                onCreateDefaultSet = {
                    feedViewModel.createInterestSet("Interests")
                    feedViewModel.followHashtag(tag, "interests")
                },
                nip05Repo = feedViewModel.nip05Repo,
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate(),
                onHashtagPicker = {
                    feedViewModel.requestHashtagPicker()
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() },
                onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                zapAnimatingIds = hashtagZapAnimatingIds,
                zapInProgressIds = hashtagZapInProgress
            )
        }

        composable(
            Routes.HASHTAG_SET_FEED,
            arguments = listOf(
                navArgument("name") { type = NavType.StringType },
                navArgument("tags") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val encodedName = backStackEntry.arguments?.getString("name") ?: return@composable
            val encodedTags = backStackEntry.arguments?.getString("tags") ?: return@composable
            val name = java.net.URLDecoder.decode(encodedName, "UTF-8")
            val tags = java.net.URLDecoder.decode(encodedTags, "UTF-8").split(",").filter { it.isNotBlank() }
            if (tags.isEmpty()) return@composable

            val hashtagFeedViewModel: HashtagFeedViewModel = viewModel()
            LaunchedEffect(tags) {
                hashtagFeedViewModel.loadHashtags(
                    tags = tags,
                    name = name,
                    relayPool = feedViewModel.relayPool,
                    eventRepo = feedViewModel.eventRepo,
                    muteRepo = feedViewModel.muteRepo,
                    outboxRouter = feedViewModel.outboxRouter,
                    relayScoreBoard = feedViewModel.relayScoreBoard
                )
            }
            var setFeedZapTarget by remember { mutableStateOf<NostrEvent?>(null) }
            val setFeedZapInProgress by feedViewModel.zapInProgress.collectAsState()
            var setFeedZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            val isSetFeedNwcConnected = feedViewModel.activeWalletProvider.hasConnection()

            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    setFeedZapAnimatingIds = setFeedZapAnimatingIds + eventId
                    kotlinx.coroutines.delay(1500)
                    setFeedZapAnimatingIds = setFeedZapAnimatingIds - eventId
                }
            }

            if (setFeedZapTarget != null) {
                val setFeedZapRecipient = setFeedZapTarget!!.pubkey
                val setFeedUserHasDmRelays = feedViewModel.relayPool.hasDmRelays()
                var setFeedRecipientHasDmRelays by remember(setFeedZapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(setFeedZapRecipient))
                }
                if (setFeedUserHasDmRelays && !setFeedRecipientHasDmRelays) {
                    LaunchedEffect(setFeedZapRecipient) {
                        setFeedRecipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(setFeedZapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = isSetFeedNwcConnected,
                    onDismiss = { setFeedZapTarget = null },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = setFeedZapTarget ?: return@ZapDialog
                        setFeedZapTarget = null
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    canPrivateZap = feedViewModel.hasLocalKeypair && setFeedUserHasDmRelays && setFeedRecipientHasDmRelays,
                    recipientPubkey = setFeedZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }

            val setFeedNoteActions = remember {
                com.wisp.app.ui.component.NoteActions(
                    onReply = { event ->
                        replyTarget = event
                        quoteTarget = null
                        composeViewModel.clear()
                        navController.navigate(Routes.COMPOSE)
                    },
                    onReact = { event, emoji -> feedViewModel.toggleReaction(event, emoji) },
                    onRepost = { event -> feedViewModel.sendRepost(event) },
                    onQuote = { event ->
                        quoteTarget = event
                        replyTarget = null
                        composeViewModel.clear()
                        navController.navigate(Routes.COMPOSE)
                    },
                    onZap = { event -> setFeedZapTarget = event },
                    onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                    onNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                    onAddToList = { eventId -> addToListEventId = eventId },
                    onFollowAuthor = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                    onBlockAuthor = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                    onPin = { eventId -> feedViewModel.togglePin(eventId) },
                    isFollowing = { pubkey -> feedViewModel.contactRepo.isFollowing(pubkey) },
                    userPubkey = feedViewModel.getUserPubkey(),
                    nip05Repo = feedViewModel.nip05Repo,
                    onHashtagClick = { clickedTag ->
                        navController.navigate("hashtag/${java.net.URLEncoder.encode(clickedTag, "UTF-8")}")
                    },
                    onRelayClick = { url ->
                        feedViewModel.setSelectedRelay(url)
                        feedViewModel.setFeedType(FeedType.RELAY)
                        navController.popBackStack(Routes.FEED, inclusive = false)
                    },
                    onArticleClick = { kind, author, dTag ->
                        navController.navigate(Routes.article(kind, author, dTag))
                    },
                    onPayInvoice = { bolt11 -> feedViewModel.payInvoice(bolt11) },
                    onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                    onGroupRoom = { relayUrl, groupId ->
                        val encoded = android.util.Base64.encodeToString(
                            relayUrl.toByteArray(Charsets.UTF_8),
                            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                        )
                        navController.navigate("group_room/$encoded/${android.net.Uri.encode(groupId)}")
                    },
                    groupMetadataProvider = { relayUrl, groupId -> feedViewModel.groupRepo.getRoom(relayUrl, groupId)?.metadata },
                    fetchGroupPreview = { relayUrl, groupId -> groupListViewModel.fetchGroupPreview(relayUrl, groupId) },
                    onAddEmojiSet = { pubkey, dTag -> feedViewModel.addSetToEmojiList(pubkey, dTag) },
                    onRemoveEmojiSet = { pubkey, dTag -> feedViewModel.removeSetFromEmojiList(pubkey, dTag) },
                    isEmojiSetAdded = { pubkey, dTag ->
                        val ref = com.wisp.app.nostr.Nip30.buildSetReference(pubkey, dTag)
                        feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                    },
                    resolvedEmojisProvider = { feedViewModel.customEmojiRepo.resolvedEmojis.value },
                    unicodeEmojisProvider = { feedViewModel.customEmojiRepo.sortedUnicodeEmojis.value }
                )
            }
            val interestSets by feedViewModel.interestRepo.sets.collectAsState()
            val interestSetsFetched by feedViewModel.interestSetsFetched.collectAsState()
            LaunchedEffect(Unit) {
                feedViewModel.fetchInterestSetsIfMissing()
            }
            HashtagFeedScreen(
                viewModel = hashtagFeedViewModel,
                eventRepo = feedViewModel.eventRepo,
                userPubkey = feedViewModel.getUserPubkey(),
                noteActions = setFeedNoteActions,
                interestSets = interestSets,
                interestSetsLoaded = interestSetsFetched,
                onFollowHashtag = { dTag -> tags.forEach { feedViewModel.followHashtag(it, dTag) } },
                onUnfollowHashtag = { dTag -> tags.forEach { feedViewModel.unfollowHashtag(it, dTag) } },
                onCreateDefaultSet = {
                    feedViewModel.createInterestSet("Interests")
                    tags.forEach { feedViewModel.followHashtag(it, "interests") }
                },
                nip05Repo = feedViewModel.nip05Repo,
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate(),
                onHashtagPicker = {
                    feedViewModel.requestHashtagPicker()
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() },
                onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                zapAnimatingIds = setFeedZapAnimatingIds,
                zapInProgressIds = setFeedZapInProgress
            )
        }

        composable(
            Routes.ARTICLE,
            arguments = listOf(
                navArgument("kind") { type = NavType.IntType },
                navArgument("author") { type = NavType.StringType },
                navArgument("dTag") { type = NavType.StringType; defaultValue = "" }
            )
        ) { backStackEntry ->
            val kind = backStackEntry.arguments?.getInt("kind") ?: return@composable
            val author = backStackEntry.arguments?.getString("author") ?: return@composable
            val dTag = backStackEntry.arguments?.getString("dTag") ?: ""
            val articleViewModel: ArticleViewModel = viewModel()
            LaunchedEffect(kind, author, dTag) {
                articleViewModel.loadArticle(kind, author, dTag, feedViewModel.eventRepo)
                val articleEvent = feedViewModel.eventRepo.findAddressableEvent(kind, author, dTag)
                articleViewModel.loadComments(
                    author = author,
                    dTag = dTag,
                    articleEventId = articleEvent?.id,
                    eventRepo = feedViewModel.eventRepo,
                    relayPool = feedViewModel.relayPool,
                    outboxRouter = feedViewModel.outboxRouter,
                    subManager = feedViewModel.subManager,
                    metadataFetcher = feedViewModel.metadataFetcher,
                    relayListRepo = feedViewModel.relayListRepo,
                    relayHintStore = feedViewModel.relayHintStore
                )
            }
            var articleZapTarget by remember { mutableStateOf<com.wisp.app.nostr.NostrEvent?>(null) }
            val articleZapInProgress by feedViewModel.zapInProgress.collectAsState()
            var articleZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            val isNwcConnected = feedViewModel.activeWalletProvider.hasConnection()
            val articleSetListedIds by feedViewModel.bookmarkSetRepo.allListedEventIds.collectAsState()
            val articleBookmarkedIds by feedViewModel.bookmarkRepo.bookmarkedIds.collectAsState()
            val articleListedIds = remember(articleSetListedIds, articleBookmarkedIds) { articleSetListedIds + articleBookmarkedIds }
            val articlePinnedIds by feedViewModel.pinRepo.pinnedIds.collectAsState()
            val articleResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val articleUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            var showArticleEmojiLibrary by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    articleZapAnimatingIds = articleZapAnimatingIds + eventId
                    kotlinx.coroutines.delay(1500)
                    articleZapAnimatingIds = articleZapAnimatingIds - eventId
                }
            }

            if (articleZapTarget != null) {
                val zapRecipient = articleZapTarget!!.pubkey
                val articleUserHasDmRelays = feedViewModel.relayPool.hasDmRelays()
                var articleRecipientHasDmRelays by remember(zapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(zapRecipient))
                }
                if (articleUserHasDmRelays && !articleRecipientHasDmRelays) {
                    LaunchedEffect(zapRecipient) {
                        articleRecipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(zapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = isNwcConnected,
                    onDismiss = { articleZapTarget = null },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = articleZapTarget ?: return@ZapDialog
                        articleZapTarget = null
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    canPrivateZap = feedViewModel.hasLocalKeypair && articleUserHasDmRelays && articleRecipientHasDmRelays,
                    recipientPubkey = articleZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }

            val articleNoteActions = remember {
                com.wisp.app.ui.component.NoteActions(
                    onReply = { event ->
                        replyTarget = event
                        quoteTarget = null
                        composeViewModel.clear()
                        navController.navigate(Routes.COMPOSE)
                    },
                    onReact = { event, emoji -> feedViewModel.toggleReaction(event, emoji) },
                    onRepost = { event -> feedViewModel.sendRepost(event) },
                    onQuote = { event ->
                        quoteTarget = event
                        replyTarget = null
                        composeViewModel.clear()
                        navController.navigate(Routes.COMPOSE)
                    },
                    onZap = { event -> articleZapTarget = event },
                    onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                    onNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                    onAddToList = { eventId -> addToListEventId = eventId },
                    onFollowAuthor = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                    onBlockAuthor = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                    onPin = { eventId -> feedViewModel.togglePin(eventId) },
                    isFollowing = { pubkey -> feedViewModel.contactRepo.isFollowing(pubkey) },
                    userPubkey = feedViewModel.getUserPubkey(),
                    nip05Repo = feedViewModel.nip05Repo,
                    onHashtagClick = { tag ->
                        navController.navigate("hashtag/${java.net.URLEncoder.encode(tag, "UTF-8")}")
                    },
                    onArticleClick = { k, a, d ->
                        navController.navigate(Routes.article(k, a, d))
                    },
                    onPayInvoice = { bolt11 -> feedViewModel.payInvoice(bolt11) },
                    onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                    onGroupRoom = { relayUrl, groupId ->
                        val encoded = android.util.Base64.encodeToString(
                            relayUrl.toByteArray(Charsets.UTF_8),
                            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                        )
                        navController.navigate("group_room/$encoded/${android.net.Uri.encode(groupId)}")
                    },
                    groupMetadataProvider = { relayUrl, groupId -> feedViewModel.groupRepo.getRoom(relayUrl, groupId)?.metadata },
                    fetchGroupPreview = { relayUrl, groupId -> groupListViewModel.fetchGroupPreview(relayUrl, groupId) },
                    onAddEmojiSet = { pubkey, dTag -> feedViewModel.addSetToEmojiList(pubkey, dTag) },
                    onRemoveEmojiSet = { pubkey, dTag -> feedViewModel.removeSetFromEmojiList(pubkey, dTag) },
                    isEmojiSetAdded = { pubkey, dTag ->
                        val ref = com.wisp.app.nostr.Nip30.buildSetReference(pubkey, dTag)
                        feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                    },
                    resolvedEmojisProvider = { feedViewModel.customEmojiRepo.resolvedEmojis.value },
                    unicodeEmojisProvider = { feedViewModel.customEmojiRepo.sortedUnicodeEmojis.value },
                    onOpenEmojiLibrary = { showArticleEmojiLibrary = true }
                )
            }

            ArticleScreen(
                viewModel = articleViewModel,
                eventRepo = feedViewModel.eventRepo,
                onBack = { navController.popBackStack() },
                onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                onHashtagClick = { tag ->
                    navController.navigate("hashtag/${java.net.URLEncoder.encode(tag, "UTF-8")}")
                },
                onReply = { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onReact = { event, emoji -> feedViewModel.toggleReaction(event, emoji) },
                onRepost = { event -> feedViewModel.sendRepost(event) },
                onQuote = { event ->
                    quoteTarget = event
                    replyTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onZap = { event -> articleZapTarget = event },
                onAddToList = { eventId -> addToListEventId = eventId },
                noteActions = articleNoteActions,
                zapAnimatingIds = articleZapAnimatingIds,
                zapInProgressIds = articleZapInProgress,
                listedIds = articleListedIds,
                pinnedIds = articlePinnedIds,
                userPubkey = feedViewModel.getUserPubkey(),
                resolvedEmojis = articleResolvedEmojis,
                unicodeEmojis = articleUnicodeEmojis,
                onOpenEmojiLibrary = { showArticleEmojiLibrary = true }
            )

            if (showArticleEmojiLibrary) {
                com.wisp.app.ui.component.WispEmojiPickerSheet(
                    customEmojiRepo = feedViewModel.customEmojiRepo,
                    onOpenManagePacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                    onDismiss = { showArticleEmojiLibrary = false }
                )
            }
        }

        composable(Routes.LIVE_STREAMS) {
            val streams by feedViewModel.allLiveStreams.collectAsState()
            val mobileDataSaving by com.wisp.app.repo.InterfacePreferences.effectiveMobileDataSavingFlow(context).collectAsState()
            val liveOwnLists by feedViewModel.listRepo.ownLists.collectAsState()
            com.wisp.app.ui.screen.LiveStreamsScreen(
                streams = streams,
                eventRepo = feedViewModel.eventRepo,
                mobileDataSaving = mobileDataSaving,
                probeResults = liveProbeResults,
                pendingScrollToTop = pendingLiveScrollToTop,
                onScrollToTopConsumed = { pendingLiveScrollToTop = false },
                onOpenDrawer = openDrawer,
                onSearchQuery = navigateToSearchQuery,
                isFollowing = { pk -> feedViewModel.contactRepo.isFollowing(pk) },
                isInExtended = { pk -> feedViewModel.extendedNetworkRepo.isInQualifiedNetwork(pk) },
                ownLists = liveOwnLists,
                onRefresh = {
                    liveProbeResults = emptyMap()
                    feedViewModel.refreshLiveStreams()
                },
                onStreamClick = { hostPubkey, dTag, relayHint ->
                    navController.navigate(Routes.liveStream(hostPubkey, dTag, relayHint))
                }
            )
        }

        composable(Routes.ARCADE) {
            val arcadePubkey = feedViewModel.getUserPubkey()
            val arcadeDisplayName = arcadePubkey?.let { feedViewModel.eventRepo.getProfileData(it)?.displayString }
            com.wisp.app.ui.screen.ArcadeScreen(
                relayPool = feedViewModel.relayPool,
                accountPubkeyHex = arcadePubkey,
                accountDisplayName = arcadeDisplayName,
                signer = activeSigner,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            Routes.LIVE_STREAM,
            arguments = listOf(
                navArgument("hostPubkey") { type = NavType.StringType },
                navArgument("dTag") { type = NavType.StringType; defaultValue = "" },
                navArgument("relayHint") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            val hostPubkey = backStackEntry.arguments?.getString("hostPubkey") ?: return@composable
            // NavType.StringType already percent-decodes path/query args once; do not double-decode (AUD-05).
            val dTag = backStackEntry.arguments?.getString("dTag") ?: ""
            val relayHint = backStackEntry.arguments?.getString("relayHint")
            val naddrHints = listOfNotNull(relayHint)
            val liveStreamViewModel: LiveStreamViewModel = viewModel()
            LaunchedEffect(hostPubkey, dTag) {
                liveStreamViewModel.init(
                    hostPubkey, dTag, feedViewModel.liveStreamRepo,
                    feedViewModel.relayPool, feedViewModel.relayListRepo,
                    feedViewModel.outboxRouter, feedViewModel.subManager,
                    feedViewModel.contactRepo, feedViewModel.profileRepo, naddrHints,
                    keyRepo = feedViewModel.keyRepo,
                    eventPersistence = feedViewModel.eventPersistence
                )
            }
            DisposableEffect(hostPubkey, dTag) {
                onDispose { liveStreamViewModel.cleanup(feedViewModel.relayPool) }
            }
            val liveResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val liveUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            val liveZapVersion by feedViewModel.eventRepo.zapVersion.collectAsState()
            val liveZapInProgress by feedViewModel.zapInProgress.collectAsState()
            val liveStreamZapTotal by liveStreamViewModel.streamZapTotal.collectAsState()
            var liveZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            var liveZapTarget by remember { mutableStateOf<NostrEvent?>(null) }
            var liveZapRecipientOverride by remember { mutableStateOf<String?>(null) }
            var liveZapATag by remember { mutableStateOf<String?>(null) }
            var liveZapError by remember { mutableStateOf<String?>(null) }
            val isNwcConnected = feedViewModel.activeWalletProvider.hasConnection()
            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    liveZapAnimatingIds = liveZapAnimatingIds + eventId
                    kotlinx.coroutines.delay(1500)
                    liveZapAnimatingIds = liveZapAnimatingIds - eventId
                }
            }
            LaunchedEffect(Unit) {
                feedViewModel.zapError.collect { error ->
                    liveZapError = error
                }
            }
            if (liveZapError != null) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { liveZapError = null },
                    title = { androidx.compose.material3.Text("Zap Failed") },
                    text = { androidx.compose.material3.Text(liveZapError ?: "") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { liveZapError = null }) {
                            androidx.compose.material3.Text("OK")
                        }
                    }
                )
            }
            if (liveZapTarget != null) {
                val zapRecipient = liveZapRecipientOverride ?: liveZapTarget!!.pubkey
                var recipientHasDmRelays by remember(zapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(zapRecipient))
                }
                if (feedViewModel.relayPool.hasDmRelays() && !recipientHasDmRelays) {
                    LaunchedEffect(zapRecipient) {
                        recipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(zapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = isNwcConnected,
                    onDismiss = { liveZapTarget = null; liveZapRecipientOverride = null; liveZapATag = null },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = liveZapTarget ?: return@ZapDialog
                        val recipientPubkey = liveZapRecipientOverride
                        val aTag = liveZapATag
                        liveZapTarget = null
                        liveZapRecipientOverride = null
                        liveZapATag = null
                        // Include stream chat relays so the receipt arrives on relays
                        // the streamer and chat room are subscribed to
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate,
                            extraRelayHints = liveStreamViewModel.chatRelays,
                            recipientOverride = recipientPubkey,
                            eventATag = aTag)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    // DIP-03 needs a concrete note id for the ephemeral key
                    // derivation; live-stream zaps target an addressable event
                    // (a-tag) instead, so private zaps don't apply here.
                    canPrivateZap = false,
                    // Live streams: use the streamer override pubkey when set
                    // (the chat host is what's interesting to identify), else
                    // fall back to the post author.
                    recipientPubkey = liveZapRecipientOverride ?: liveZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }
            val streamActivityEventId = remember(hostPubkey, dTag) {
                feedViewModel.eventRepo.findAddressableEvent(
                    com.wisp.app.nostr.Nip53.KIND_LIVE_ACTIVITY, hostPubkey, dTag
                )?.id
            }
            val liveChatContext = androidx.compose.ui.platform.LocalContext.current
            val liveUploadScope = rememberCoroutineScope()
            var liveUploadProgress by remember { mutableStateOf<String?>(null) }
            var liveUploadError by remember { mutableStateOf<String?>(null) }
            val liveMediaLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(4)
            ) { uris ->
                if (uris.isNotEmpty()) {
                    liveUploadScope.launch {
                        liveUploadError = null
                        val total = uris.size
                        for ((index, uri) in uris.withIndex()) {
                            try {
                                liveUploadProgress = if (total > 1) "Uploading ${index + 1}/$total..." else "Uploading media..."
                                val uploaded = com.wisp.app.ui.util.MediaUploadHelper.uploadUri(
                                    context = liveChatContext,
                                    uri = uri,
                                    blossomRepo = feedViewModel.blossomRepo,
                                    signer = activeSigner
                                )
                                liveStreamViewModel.appendToText(uploaded.url)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                liveUploadError = e.message ?: "Media upload failed"
                            }
                        }
                        liveUploadProgress = null
                    }
                }
            }
            var showLiveBlossomGallery by remember { mutableStateOf(false) }
            if (showLiveBlossomGallery) {
                com.wisp.app.ui.component.BlossomGallerySheet(
                    blossomRepo = feedViewModel.blossomRepo,
                    pubkeyHex = feedViewModel.getUserPubkey(),
                    signer = activeSigner,
                    onInsertBlob = { blob -> liveStreamViewModel.appendToText(blob.url) },
                    onDismiss = { showLiveBlossomGallery = false }
                )
            }
            LiveStreamScreen(
                viewModel = liveStreamViewModel,
                eventRepo = feedViewModel.eventRepo,
                signer = activeSigner,
                myPubkey = feedViewModel.getUserPubkey(),
                onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                onFullScreenVideo = { url, positionMs ->
                    FullScreenVideoState.enter(
                        url = url,
                        positionMs = positionMs,
                        isLiveStream = true,
                        liveHostPubkey = hostPubkey,
                        liveDTag = dTag,
                        streamTitle = liveStreamViewModel.activity.value?.title
                    )
                },
                resolvedEmojis = liveResolvedEmojis,
                unicodeEmojis = liveUnicodeEmojis,
                onFollowAuthor = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                onBlockAuthor = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                isFollowing = { pubkey -> feedViewModel.contactRepo.isFollowing(pubkey) },
                onEmojiUsed = { feedViewModel.customEmojiRepo.recordEmojiUsage(it) },
                onZap = { messageId, senderPubkey ->
                    // Create a minimal event for the zap sender to target
                    val chatEvent = feedViewModel.eventRepo.getEvent(messageId)
                    if (chatEvent != null) liveZapTarget = chatEvent
                },
                onZapStream = {
                    // Target the 30311 activity event for stream-level zaps.
                    // The event pubkey is the stream provider — the actual streamer
                    // is in the p-tag with role "Host", so override the recipient.
                    // Per NIP-57, use "a" tag (not "e") for parameterized replaceable events.
                    val activityEvent = feedViewModel.eventRepo.findAddressableEvent(
                        com.wisp.app.nostr.Nip53.KIND_LIVE_ACTIVITY, hostPubkey, dTag
                    )
                    if (activityEvent != null) {
                        liveZapTarget = activityEvent
                        val activity = liveStreamViewModel.activity.value
                        liveZapRecipientOverride = activity?.streamerPubkey ?: activity?.hostPubkey
                        liveZapATag = com.wisp.app.nostr.Nip53.aTagValue(hostPubkey, dTag)
                    }
                },
                onPickMedia = {
                    liveMediaLauncher.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo
                        )
                    )
                },
                onOpenBlossomGallery = if (activeSigner != null) {{ showLiveBlossomGallery = true }} else null,
                uploadProgress = liveUploadProgress,
                uploadError = liveUploadError,
                onClearUploadError = { liveUploadError = null },
                streamZapTotal = liveStreamZapTotal,
                streamActivityEventId = streamActivityEventId,
                zapVersion = liveZapVersion,
                zapAnimatingIds = liveZapAnimatingIds,
                zapInProgressIds = liveZapInProgress,
                allLiveStreams = feedViewModel.allLiveStreams.collectAsState().value,
                onNavigateToStream = { nextHost, nextDTag, nextRelay ->
                    navController.navigate(Routes.liveStream(nextHost, nextDTag, nextRelay)) {
                        popUpTo(Routes.LIVE_STREAM) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.SAFETY) {
            SafetyScreen(
                muteRepo = feedViewModel.muteRepo,
                profileRepo = feedViewModel.profileRepo,
                profileVersion = feedViewModel.eventRepo.profileVersion,
                fetchProfile = { feedViewModel.forceProfileFetch(it) },
                onBack = { navController.popBackStack() },
                onChanged = { feedViewModel.updateMutedWords() },
                safetyPrefs = feedViewModel.safetyPrefs,
                cachedNetwork = feedViewModel.extendedNetworkRepo.cachedNetwork,
                discoveryState = feedViewModel.extendedNetworkRepo.discoveryState,
                isNetworkReady = { feedViewModel.extendedNetworkRepo.isNetworkReady() },
                onRefreshWot = { feedViewModel.refreshWotNetwork() },
                onWotToggled = { feedViewModel.eventRepo.refilterFeedForWot() },
                onSyncNip85Providers = { feedViewModel.syncNip85Providers() },
                onClearNip85Cache = { feedViewModel.nip85Repo.clear() }
            )
        }

        composable(Routes.POW_SETTINGS) {
            PowSettingsScreen(
                powPrefs = feedViewModel.powPrefs,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.INTERFACE_SETTINGS) {
            val context = LocalContext.current
            val app = context.applicationContext as android.app.Application
            val interfacePrefs = remember { com.wisp.app.repo.InterfacePreferences(context) }
            val connectedRelayCount by feedViewModel.relayPool.connectedCount.collectAsState()
            val allLiveStreams by feedViewModel.allLiveStreams.collectAsState()
            InterfaceScreen(
                application = app,
                interfacePrefs = interfacePrefs,
                translationRepo = feedViewModel.translationRepo,
                notificationsViewModel = notificationsViewModel,
                notifSoundEnabled = notifSoundEnabled,
                onToggleNotifSound = {
                    notifSoundEnabled = !notifSoundEnabled
                    notifPrefs.edit().putBoolean("notif_sound_enabled", notifSoundEnabled).apply()
                },
                nip46Signer = activeSigner as? com.wisp.app.nostr.Nip46Signer,
                liveStreams = allLiveStreams,
                onRefreshLiveStreams = { feedViewModel.refreshLiveStreams() },
                onLiveProbeResultsUpdated = { liveProbeResults = it },
                connectedRelayCount = connectedRelayCount,
                onRelays = { navController.navigate(Routes.RELAYS) },
                onMediaServers = { navController.navigate(Routes.BLOSSOM_SERVERS) },
                onWallet = { navController.navigate(Routes.WALLET) },
                onPowSettings = { navController.navigate(Routes.POW_SETTINGS) },
                onSafety = { navController.navigate(Routes.SAFETY) },
                onKeys = { navController.navigate(Routes.KEYS) },
                onCustomEmojis = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                onBack = { navController.popBackStack() },
                onChanged = onInterfaceChanged
            )
        }

        composable(Routes.CUSTOM_EMOJIS) {
            val emojiUploadScope = androidx.compose.runtime.rememberCoroutineScope()
            CustomEmojiScreen(
                customEmojiRepo = feedViewModel.customEmojiRepo,
                onBack = { navController.popBackStack() },
                onCreateSet = { name, emojis -> feedViewModel.createEmojiSet(name, emojis) },
                onUpdateSet = { dTag, title, emojis -> feedViewModel.updateEmojiSet(dTag, title, emojis) },
                onDeleteSet = { dTag -> feedViewModel.deleteEmojiSet(dTag) },
                onPublishEmojiList = { emojis, refs -> feedViewModel.publishUserEmojiList(emojis, refs) },
                onAddSet = { pubkey, dTag -> feedViewModel.addSetToEmojiList(pubkey, dTag) },
                onRemoveSet = { pubkey, dTag -> feedViewModel.removeSetFromEmojiList(pubkey, dTag) },
                onUploadEmoji = { contentResolver, uri, onResult ->
                    emojiUploadScope.launch {
                        try {
                            val uploaded = com.wisp.app.ui.util.MediaUploadHelper.uploadUri(
                                context = appContext,
                                uri = uri,
                                blossomRepo = feedViewModel.blossomRepo,
                                signer = feedViewModel.signer
                            )
                            onResult(uploaded.url)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.e("CustomEmoji", "Upload failed: ${e.message}")
                            android.widget.Toast.makeText(
                                appContext,
                                e.message ?: "Emoji upload failed",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            onResult("")
                        }
                    }
                }
            )
        }

        composable(
            Routes.RELAY_DETAIL,
            arguments = listOf(navArgument("relayUrl") { type = NavType.StringType })
        ) { backStackEntry ->
            val encodedUrl = backStackEntry.arguments?.getString("relayUrl") ?: return@composable
            val relayUrl = java.net.URLDecoder.decode(encodedUrl, "UTF-8")
            val consoleLog by feedViewModel.relayPool.consoleLog.collectAsState()
            val profileVersion by feedViewModel.eventRepo.profileVersion.collectAsState()
            val operatorPubkey = feedViewModel.relayInfoRepo.getInfo(relayUrl)?.pubkey
            val operatorProfile = remember(operatorPubkey, profileVersion) {
                operatorPubkey?.let { feedViewModel.eventRepo.getProfileData(it) }
            }
            // Queue profile fetch for operator if needed
            LaunchedEffect(operatorPubkey) {
                if (operatorPubkey != null && feedViewModel.eventRepo.getProfileData(operatorPubkey) == null) {
                    feedViewModel.forceProfileFetch(operatorPubkey)
                }
            }
            val favoriteRelays by feedViewModel.relaySetRepo.favoriteRelays.collectAsState()
            val relaySets by feedViewModel.relaySetRepo.ownRelaySets.collectAsState()
            RelayDetailScreen(
                relayUrl = relayUrl,
                relayInfoRepo = feedViewModel.relayInfoRepo,
                healthTracker = feedViewModel.healthTracker,
                consoleEntries = consoleLog,
                operatorProfile = operatorProfile,
                isFavorite = relayUrl in favoriteRelays,
                relaySets = relaySets,
                onBack = { navController.popBackStack() },
                onOperatorClick = if (operatorPubkey != null) {{ navController.navigate("profile/$operatorPubkey") }} else null,
                onToggleFavorite = { feedViewModel.toggleFavoriteRelay(relayUrl) },
                onAddToRelaySet = { dTag -> feedViewModel.addRelayToSet(relayUrl, dTag) },
                onCreateRelaySet = { name ->
                    feedViewModel.createRelaySet(name, setOf(relayUrl))
                }
            )
        }

        composable(Routes.KEYS) {
            val pubkeyHex = authViewModel.keyRepo.getPubkeyHex()
            val avatarUrl = pubkeyHex?.let { feedViewModel.eventRepo.getProfileData(it)?.picture }
            KeysScreen(
                keyRepository = authViewModel.keyRepo,
                onBack = { navController.popBackStack() },
                avatarUrl = avatarUrl
            )
        }

        composable(
            Routes.LIST_DETAIL,
            arguments = listOf(
                navArgument("pubkey") { type = NavType.StringType },
                navArgument("dTag") { type = NavType.StringType; defaultValue = "" }
            )
        ) { backStackEntry ->
            val listPubkey = backStackEntry.arguments?.getString("pubkey") ?: return@composable
            val dTag = backStackEntry.arguments?.getString("dTag") ?: ""
            val isOwnList = listPubkey == feedViewModel.getUserPubkey()

            LaunchedEffect(listPubkey) {
                feedViewModel.fetchUserLists(listPubkey)
            }

            val ownLists by feedViewModel.listRepo.ownLists.collectAsState()
            val followSet = remember(ownLists, listPubkey, dTag) {
                feedViewModel.listRepo.getList(listPubkey, dTag)
            }

            ListScreen(
                followSet = followSet,
                eventRepo = feedViewModel.eventRepo,
                isOwnList = isOwnList,
                onBack = { navController.popBackStack() },
                onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                onRemoveMember = if (isOwnList) { pubkey ->
                    feedViewModel.removeFromList(dTag, pubkey)
                } else null,
                onAddMember = if (isOwnList) { pubkey ->
                    feedViewModel.addToList(dTag, pubkey)
                } else null,
                onUseAsFeed = {
                    followSet?.let {
                        feedViewModel.setSelectedList(it)
                        feedViewModel.setFeedType(FeedType.LIST)
                        navController.navigate(Routes.FEED) {
                            popUpTo(Routes.FEED) { inclusive = true }
                        }
                    }
                },
                onDeleteList = if (isOwnList) {{
                    feedViewModel.deleteList(dTag)
                    navController.popBackStack()
                }} else null,
                onFollowAll = if (!isOwnList) { members ->
                    feedViewModel.followAll(members)
                } else null,
                contactRepo = feedViewModel.contactRepo
            )
        }

        composable(Routes.LISTS_HUB) {
            ListsHubScreen(
                listRepo = feedViewModel.listRepo,
                bookmarkSetRepo = feedViewModel.bookmarkSetRepo,
                bookmarkRepo = feedViewModel.bookmarkRepo,
                eventRepo = feedViewModel.eventRepo,
                onBack = { navController.popBackStack() },
                onListDetail = { list ->
                    navController.navigate(Routes.listDetail(list.pubkey, list.dTag))
                },
                onBookmarkSetDetail = { set ->
                    navController.navigate(Routes.bookmarkSetDetail(set.pubkey, set.dTag))
                },
                onBookmarksClick = { navController.navigate(Routes.BOOKMARKS) },
                onCreateList = { name, isPrivate -> feedViewModel.createList(name, isPrivate) },
                onCreateBookmarkSet = { name, isPrivate -> feedViewModel.createBookmarkSet(name, isPrivate) },
                onDeleteList = { dTag -> feedViewModel.deleteList(dTag) },
                onDeleteBookmarkSet = { dTag -> feedViewModel.deleteBookmarkSet(dTag) }
            )
        }

        composable(Routes.BOOKMARKS) {
            val bookmarkedIds by feedViewModel.bookmarkRepo.bookmarkedIds.collectAsState()

            LaunchedEffect(Unit) {
                feedViewModel.fetchBookmarkEvents()
            }

            BookmarksScreen(
                bookmarkedIds = bookmarkedIds,
                eventRepo = feedViewModel.eventRepo,
                userPubkey = feedViewModel.getUserPubkey(),
                onBack = { navController.popBackStack() },
                onNoteClick = { event -> navController.navigate("thread/${event.id}") },
                onQuotedNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                onReply = { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onReact = { event, emoji -> feedViewModel.toggleReaction(event, emoji) },
                onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                onRemoveBookmark = { eventId -> feedViewModel.removeBookmark(eventId) },
                onToggleFollow = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                onBlockUser = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate(),
                onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) }
            )
        }

        composable(
            Routes.BOOKMARK_SET_DETAIL,
            arguments = listOf(
                navArgument("pubkey") { type = NavType.StringType },
                navArgument("dTag") { type = NavType.StringType; defaultValue = "" }
            )
        ) { backStackEntry ->
            val setPubkey = backStackEntry.arguments?.getString("pubkey") ?: return@composable
            val dTag = backStackEntry.arguments?.getString("dTag") ?: ""
            val isOwnList = setPubkey == feedViewModel.getUserPubkey()

            LaunchedEffect(dTag) {
                feedViewModel.fetchBookmarkSetEvents(dTag)
            }

            val ownSets by feedViewModel.bookmarkSetRepo.ownSets.collectAsState()
            val bookmarkSet = remember(ownSets, setPubkey, dTag) {
                feedViewModel.bookmarkSetRepo.getSet(setPubkey, dTag)
            }

            BookmarkSetScreen(
                bookmarkSet = bookmarkSet,
                eventRepo = feedViewModel.eventRepo,
                userPubkey = feedViewModel.getUserPubkey(),
                isOwnList = isOwnList,
                onBack = { navController.popBackStack() },
                onDeleteList = if (isOwnList) {{
                    feedViewModel.deleteBookmarkSet(dTag)
                    navController.popBackStack()
                }} else null,
                onNoteClick = { event -> navController.navigate("thread/${event.id}") },
                onQuotedNoteClick = { eventId -> navController.navigate("thread/$eventId") },
                onReply = { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onReact = { event, emoji -> feedViewModel.toggleReaction(event, emoji) },
                onProfileClick = { pubkey -> navController.navigate("profile/$pubkey") },
                onRemoveFromSet = if (isOwnList) { eventId ->
                    feedViewModel.removeNoteFromBookmarkSet(dTag, eventId)
                } else null,
                onToggleFollow = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                onBlockUser = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate()
            )
        }

        navigation(
            startDestination = Routes.ONBOARDING_PROFILE,
            route = Routes.ONBOARDING_GRAPH
        ) {
            composable(Routes.ONBOARDING_PROFILE) { entry ->
                val onboardingEntry = remember(entry) { navController.getBackStackEntry(Routes.ONBOARDING_GRAPH) }
                val onboardingViewModel: OnboardingViewModel = viewModel(onboardingEntry)
                val scope = rememberCoroutineScope()
                BackHandler(onBack = onCancelOnboarding)
                LaunchedEffect(Unit) {
                    onboardingViewModel.startDiscovery()
                }
                OnboardingScreen(
                    viewModel = onboardingViewModel,
                    onContinue = {
                        scope.launch {
                            if (onboardingViewModel.finishProfile(
                                    feedViewModel.relayPool,
                                    signer = activeSigner
                                )) {
                                navController.navigate(Routes.ONBOARDING_SUGGESTIONS) {
                                    popUpTo(Routes.ONBOARDING_PROFILE) { inclusive = true }
                                }
                            }
                        }
                    },
                    onBack = onCancelOnboarding,
                    signer = activeSigner
                )
            }

            composable(Routes.ONBOARDING_SUGGESTIONS) { entry ->
                val onboardingEntry = remember(entry) { navController.getBackStackEntry(Routes.ONBOARDING_GRAPH) }
                val onboardingViewModel: OnboardingViewModel = viewModel(onboardingEntry)
                LaunchedEffect(Unit) {
                    onboardingViewModel.loadSuggestions(feedViewModel.relayPool)
                }
                val activeNow by onboardingViewModel.activeNow.collectAsState()
                val creators by onboardingViewModel.creators.collectAsState()
                val news by onboardingViewModel.news.collectAsState()
                val selectedPubkeys by onboardingViewModel.selectedPubkeys.collectAsState()
                val scope = rememberCoroutineScope()

                OnboardingSuggestionsScreen(
                    activeNow = activeNow,
                    creators = creators,
                    news = news,
                    selectedPubkeys = selectedPubkeys,
                    onToggleFollowAll = { section -> onboardingViewModel.toggleFollowAll(section) },
                    onTogglePubkey = { pubkey -> onboardingViewModel.togglePubkey(pubkey) },
                    totalSelected = selectedPubkeys.size,
                    onContinue = {
                        scope.launch {
                            feedViewModel.awaitAccountSwitch()
                            authViewModel.isAddingAccount = false
                            feedViewModel.setFeedType(FeedType.FOLLOWS)
                            feedViewModel.reloadForNewAccount()
                            notificationsViewModel.resetForAccountSwitch()
                            scheduledPostRepo.reload(feedViewModel.getUserPubkey())
                            searchViewModel.reload()
                            composeViewModel.reloadBlossomRepo()
                            walletViewModel.refreshState()
                            onboardingViewModel.finishOnboarding(
                                relayPool = feedViewModel.relayPool,
                                contactRepo = feedViewModel.contactRepo,
                                selectedPubkeys = selectedPubkeys,
                                signer = activeSigner
                            )
                            navController.navigate(Routes.ONBOARDING_TOPICS)
                        }
                    },
                    onSkip = {
                        scope.launch {
                            feedViewModel.awaitAccountSwitch()
                            authViewModel.isAddingAccount = false
                            feedViewModel.setFeedType(FeedType.EXTENDED_FOLLOWS)
                            feedViewModel.reloadForNewAccount()
                            notificationsViewModel.resetForAccountSwitch()
                            scheduledPostRepo.reload(feedViewModel.getUserPubkey())
                            searchViewModel.reload()
                            composeViewModel.reloadBlossomRepo()
                            walletViewModel.refreshState()
                            onboardingViewModel.finishOnboarding(
                                relayPool = feedViewModel.relayPool,
                                contactRepo = feedViewModel.contactRepo,
                                selectedPubkeys = emptySet(),
                                signer = activeSigner
                            )
                            navController.navigate(Routes.ONBOARDING_TOPICS)
                        }
                    }
                )
            }

            composable(Routes.ONBOARDING_TOPICS) { entry ->
                val onboardingEntry = remember(entry) { navController.getBackStackEntry(Routes.ONBOARDING_GRAPH) }
                val topicOnboardingViewModel: com.wisp.app.viewmodel.TopicOnboardingViewModel = viewModel(onboardingEntry)
                LaunchedEffect(Unit) {
                    topicOnboardingViewModel.load(feedViewModel.relayPool)
                }
                OnboardingTopicsScreen(
                    viewModel = topicOnboardingViewModel,
                    onContinue = {
                        val selected = topicOnboardingViewModel.selectedTopics.value
                        if (selected.isNotEmpty()) {
                            feedViewModel.followHashtags(selected, dTag = "interests", setTitle = "Interests")
                        }
                        navController.navigate(Routes.ONBOARDING_FIRST_POST)
                    },
                    onSkip = {
                        navController.navigate(Routes.ONBOARDING_FIRST_POST)
                    }
                )
            }

            composable(Routes.ONBOARDING_FIRST_POST) { firstPostEntry ->
                val onboardingEntry = remember(firstPostEntry) { navController.getBackStackEntry(Routes.ONBOARDING_GRAPH) }
                val topicOnboardingViewModel: com.wisp.app.viewmodel.TopicOnboardingViewModel = viewModel(onboardingEntry)
                LaunchedEffect(Unit) {
                    feedViewModel.initRelays()
                }
                OnboardingFirstPostScreen(
                    viewModel = composeViewModel,
                    relayPool = feedViewModel.relayPool,
                    outboxRouter = feedViewModel.outboxRouter,
                    signer = activeSigner,
                    onPosted = {
                        if (navController.currentBackStackEntry != firstPostEntry) return@OnboardingFirstPostScreen
                        topicOnboardingViewModel.reset()
                        navController.navigate(Routes.FEED) {
                            popUpTo(0) { inclusive = true }
                        }
                    },
                    onSkip = {
                        topicOnboardingViewModel.reset()
                        navController.navigate(Routes.FEED) {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                )
            }
        }

        composable(Routes.NOTIFICATIONS) {
            DisposableEffect(Unit) {
                feedViewModel.notifRepo.isViewing = true
                onDispose { feedViewModel.notifRepo.isViewing = false }
            }
            LaunchedEffect(Unit) {
                refreshInboxSubscriptionsIfStale()
                notificationsViewModel.markRead()
            }

            val notifReplyScope = rememberCoroutineScope()
            val notifInterfacePrefs = remember { com.wisp.app.repo.InterfacePreferences(context) }
            var notifZapTarget by remember { mutableStateOf<NostrEvent?>(null) }
            data class NotifDmZapInfo(val peerPubkey: String, val rumorId: String, val senderPubkey: String)
            var notifDmZapTarget by remember { mutableStateOf<NotifDmZapInfo?>(null) }
            var notifDmZapPendingSats by remember { mutableStateOf(0L) }
            var lastNotifDmZapSenderPubkey by remember { mutableStateOf<String?>(null) }
            var notifDmZapSatsMap by remember { mutableStateOf(mapOf<String, Long>()) }
            val notifZapInProgress by feedViewModel.zapInProgress.collectAsState()
            var notifZapAnimatingIds by remember { mutableStateOf(emptySet<String>()) }
            val notifSetListedIds by feedViewModel.bookmarkSetRepo.allListedEventIds.collectAsState()
            val notifBookmarkedIds by feedViewModel.bookmarkRepo.bookmarkedIds.collectAsState()
            val notifListedIds = remember(notifSetListedIds, notifBookmarkedIds) { notifSetListedIds + notifBookmarkedIds }
            val isNwcConnected = feedViewModel.activeWalletProvider.hasConnection()
            var showNotifEmojiLibrary by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                feedViewModel.zapSuccess.collect { eventId ->
                    notifZapAnimatingIds = notifZapAnimatingIds + eventId
                    if (eventId == lastNotifDmZapSenderPubkey && notifDmZapPendingSats > 0) {
                        notifDmZapSatsMap = notifDmZapSatsMap +
                            (eventId to (notifDmZapSatsMap.getOrDefault(eventId, 0L) + notifDmZapPendingSats))
                        lastNotifDmZapSenderPubkey = null
                        notifDmZapPendingSats = 0L
                    }
                    kotlinx.coroutines.delay(1500)
                    notifZapAnimatingIds = notifZapAnimatingIds - eventId
                }
            }

            if (notifZapTarget != null) {
                val notifZapRecipient = notifZapTarget!!.pubkey
                val notifUserHasDmRelays = feedViewModel.relayPool.hasDmRelays()
                var notifRecipientHasDmRelays by remember(notifZapRecipient) {
                    mutableStateOf(feedViewModel.relayListRepo.hasDmRelays(notifZapRecipient))
                }
                if (notifUserHasDmRelays && !notifRecipientHasDmRelays) {
                    LaunchedEffect(notifZapRecipient) {
                        notifRecipientHasDmRelays = feedViewModel.fetchDmRelaysIfMissing(notifZapRecipient)
                    }
                }
                ZapDialog(
                    isWalletConnected = isNwcConnected,
                    onDismiss = { notifZapTarget = null },
                    onZap = { amountMsats, message, isAnonymous, isPrivate ->
                        val event = notifZapTarget ?: return@ZapDialog
                        notifZapTarget = null
                        feedViewModel.sendZap(event, amountMsats, message, isAnonymous, isPrivate)
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    canPrivateZap = feedViewModel.hasLocalKeypair && notifUserHasDmRelays && notifRecipientHasDmRelays,
                    forcePrivate = notifZapTarget?.id?.let { feedViewModel.eventRepo.isPrivate(it) } == true,
                    recipientPubkey = notifZapTarget?.pubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }

            if (notifDmZapTarget != null) {
                ZapDialog(
                    isWalletConnected = isNwcConnected,
                    onDismiss = { notifDmZapTarget = null },
                    onZap = { amountMsats, message, isAnonymous, _ ->
                        val target = notifDmZapTarget ?: return@ZapDialog
                        notifDmZapTarget = null
                        notifDmZapPendingSats = amountMsats / 1000
                        lastNotifDmZapSenderPubkey = target.senderPubkey
                        feedViewModel.socialActions.sendZapToPubkey(
                            target.senderPubkey, amountMsats, message, isAnonymous,
                            rumorId = target.rumorId.ifEmpty { null }
                        )
                    },
                    onGoToWallet = { navController.navigate(Routes.WALLET) },
                    recipientPubkey = notifDmZapTarget?.senderPubkey,
                    profileLookup = { feedViewModel.profileRepo.get(it) }
                )
            }

            val notifResolvedEmojis by feedViewModel.customEmojiRepo.resolvedEmojis.collectAsState()
            val notifUnicodeEmojis by feedViewModel.customEmojiRepo.sortedUnicodeEmojis.collectAsState()
            val scrupleClaimedIds by feedViewModel.scrupleTipReceiver.claimedEventIds.collectAsState()
            val scrupleClaimingIds by feedViewModel.scrupleTipReceiver.claimingEventIds.collectAsState()

            NotificationsScreen(
                viewModel = notificationsViewModel,
                pendingScrollToTop = pendingNotifScrollToTop,
                onScrollToTopConsumed = { pendingNotifScrollToTop = false },
                userPubkey = feedViewModel.getUserPubkey(),
                onOpenDrawer = openDrawer,
                onSearch = {
                    navController.navigate(Routes.SEARCH) {
                        popUpTo(Routes.FEED) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onSearchQuery = navigateToSearchQuery,
                onLiveStreamClick = { hostPubkey, dTag ->
                    navController.navigate(Routes.liveStream(hostPubkey, dTag))
                },
                onNoteClick = { eventId ->
                    navController.navigate("thread/$eventId")
                },
                onProfileClick = { pubkey ->
                    navController.navigate("profile/$pubkey")
                },
                onRefresh = { feedViewModel.refreshDmsAndNotifications() },
                onSendReply = { replyToEvent, content ->
                    val signer = activeSigner ?: return@NotificationsScreen
                    notifReplyScope.launch {
                        try {
                            val hint = feedViewModel.outboxRouter?.getRelayHint(replyToEvent.pubkey) ?: ""
                            val replyingToComment = replyToEvent.kind == com.wisp.app.nostr.Nip22.KIND_COMMENT
                            val replyTags = if (replyingToComment) {
                                com.wisp.app.nostr.Nip22.buildCommentTags(replyToEvent, hint)
                            } else {
                                com.wisp.app.nostr.Nip10.buildReplyTags(replyToEvent, hint)
                            }
                            val tags = replyTags +
                                com.wisp.app.nostr.Nip30.buildEmojiTagsForContent(content, notifResolvedEmojis) +
                                if (notifInterfacePrefs.isClientTagEnabled()) listOf(listOf("client", "Fire Wisp")) else emptyList()
                            val replyKind = if (replyingToComment) com.wisp.app.nostr.Nip22.KIND_COMMENT else 1

                            // If the parent is a private reply we received, keep the thread encrypted
                            // by gift-wrapping this reply too. Otherwise fall through to the public path.
                            if (feedViewModel.eventRepo.isPrivate(replyToEvent.id)) {
                                val difficulty = if (feedViewModel.powPrefs.isNotePowEnabled()) feedViewModel.powPrefs.getNoteDifficulty() else 0
                                com.wisp.app.repo.PrivateReplyPublisher.send(
                                    signer = signer,
                                    relayPool = feedViewModel.relayPool,
                                    dmRepo = feedViewModel.dmRepo,
                                    relayListRepo = feedViewModel.relayListRepo,
                                    eventRepo = feedViewModel.eventRepo,
                                    replyTo = replyToEvent,
                                    content = content,
                                    baseTags = tags,
                                    targetDifficulty = difficulty
                                )
                                return@launch
                            }

                            val stampedTags = com.wisp.app.repo.BlockClockRepository.appendBlockHeightTagIfEnabled(
                                tags,
                                enabled = notifInterfacePrefs.isBlockHeightTagEnabled()
                            )

                            if (feedViewModel.powPrefs.isNotePowEnabled()) {
                                feedViewModel.powManager.submitNote(
                                    signer = signer,
                                    content = content,
                                    tags = stampedTags,
                                    kind = replyKind,
                                    replyToPubkey = replyToEvent.pubkey,
                                    onPublished = {
                                        feedViewModel.eventRepo.addReplyCount(replyToEvent.id, "pow-pending")
                                        val rootId = com.wisp.app.nostr.Nip10.getRootId(replyToEvent)
                                        if (rootId != null && rootId != replyToEvent.id) {
                                            feedViewModel.eventRepo.addReplyCount(rootId, "pow-pending")
                                        }
                                    }
                                )
                            } else {
                                val event = signer.signEvent(kind = replyKind, content = content, tags = stampedTags)
                                val msg = com.wisp.app.nostr.ClientMessage.event(event)
                                if (feedViewModel.outboxRouter != null) {
                                    feedViewModel.outboxRouter!!.publishToInbox(msg, replyToEvent.pubkey)
                                } else {
                                    feedViewModel.relayPool.sendToWriteRelays(msg)
                                }
                                feedViewModel.eventRepo.cacheEvent(event)
                                feedViewModel.eventRepo.addReplyCount(replyToEvent.id, event.id)
                                val rootId = com.wisp.app.nostr.Nip10.getRootId(replyToEvent)
                                if (rootId != null && rootId != replyToEvent.id) {
                                    feedViewModel.eventRepo.addReplyCount(rootId, event.id)
                                }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(
                                context,
                                com.wisp.app.nostr.formatSigningError("Reply", e),
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                onReply = { event ->
                    replyTarget = event
                    quoteTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onReact = { event, emoji ->
                    feedViewModel.toggleReaction(event, emoji)
                },
                onRepost = { event ->
                    feedViewModel.sendRepost(event)
                },
                onQuote = { event ->
                    quoteTarget = event
                    replyTarget = null
                    composeViewModel.clear()
                    navController.navigate(Routes.COMPOSE)
                },
                onZap = { event -> notifZapTarget = event },
                onFollowToggle = { pubkey -> feedViewModel.toggleFollow(pubkey) },
                onBlockUser = { pubkey -> feedViewModel.requestBlockUser(pubkey) },
                onMuteThread = { rootEventId -> feedViewModel.muteThread(rootEventId) },
                onAddToList = { eventId -> addToListEventId = eventId },
                nip05Repo = feedViewModel.nip05Repo,
                isZapAnimating = { it in notifZapAnimatingIds },
                isZapInProgress = { it in notifZapInProgress },
                isInList = { it in notifListedIds },
                resolvedEmojis = notifResolvedEmojis,
                unicodeEmojis = notifUnicodeEmojis,
                onOpenEmojiLibrary = { showNotifEmojiLibrary = true },
                zapError = feedViewModel.zapError,
                translationRepo = feedViewModel.translationRepo,
                autoTranslate = feedViewModel.interfacePrefs.isAutoTranslate(),
                onPollVote = { pollId, optionIds -> feedViewModel.publishPollVote(pollId, optionIds) },
                blossomRepo = feedViewModel.blossomRepo,
                signer = activeSigner,
                onUploadMedia = { uris, onUrl ->
                    notifReplyScope.launch {
                        for (uri in uris) {
                            try {
                                val uploaded = com.wisp.app.ui.util.MediaUploadHelper.uploadUri(
                                    context = context,
                                    uri = uri,
                                    blossomRepo = feedViewModel.blossomRepo,
                                    signer = activeSigner
                                )
                                onUrl(uploaded.url)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(
                                    context,
                                    e.message ?: "Media upload failed",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                },
                onSendDm = { peerPubkey, content ->
                    notificationsViewModel.sendDm(peerPubkey, content, activeSigner)
                },
                onDmReact = { peerPubkey, rumorId, senderPubkey, emoji ->
                    notificationsViewModel.sendDmReaction(peerPubkey, rumorId, senderPubkey, emoji, activeSigner)
                },
                onDmZap = { peerPubkey, rumorId, senderPubkey ->
                    notifDmZapTarget = NotifDmZapInfo(peerPubkey, rumorId, senderPubkey)
                },
                dmZapSats = { senderPubkey -> notifDmZapSatsMap[senderPubkey] ?: 0L },
                onDmConversationClick = { conversationKey ->
                    if (conversationKey.contains(",")) {
                        navController.navigate("dm/group/${conversationKey.replace(",", "~")}")
                    } else {
                        navController.navigate("dm/$conversationKey")
                    }
                },
                onPayInvoice = { bolt11 -> feedViewModel.payInvoice(bolt11) },
                onGroupRoom = { relayUrl, groupId ->
                    val encodedRelay = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(relayUrl.toByteArray())
                    navController.navigate("group_room/$encodedRelay/${android.net.Uri.encode(groupId)}")
                },
                onGroupNotificationClick = { groupChatId, messageId ->
                    val relayUrl = feedViewModel.groupRepo.getRelayForGroup(groupChatId)
                    if (relayUrl != null) {
                        val encodedRelay = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(relayUrl.toByteArray())
                        navController.navigate("group_room/$encodedRelay/${android.net.Uri.encode(groupChatId)}?scrollTo=${android.net.Uri.encode(messageId)}")
                    }
                },
                resolveGroupMessage = { groupChatId, messageId ->
                    val result = feedViewModel.groupRepo.findGroupMessage(groupChatId, messageId)
                    Triple(result?.content, result?.groupName, result?.emojiTags ?: emptyMap())
                },
                fetchGroupPreview = { relayUrl, groupId -> groupListViewModel.fetchGroupPreview(relayUrl, groupId) },
                onAddEmojiSet = { pk, dTag -> feedViewModel.addSetToEmojiList(pk, dTag) },
                onRemoveEmojiSet = { pk, dTag -> feedViewModel.removeSetFromEmojiList(pk, dTag) },
                isEmojiSetAdded = { pk, dTag ->
                    val ref = com.wisp.app.nostr.Nip30.buildSetReference(pk, dTag)
                    feedViewModel.customEmojiRepo.userEmojiList.value?.setReferences?.contains(ref) ?: false
                },
                scrupleClaimedEventIds = scrupleClaimedIds,
                scrupleClaimingEventIds = scrupleClaimingIds,
                onRedeemScrupleTip = { item ->
                    val tipEventId = item.scrupleTipEventId ?: return@NotificationsScreen
                    val token = item.scrupleToken ?: return@NotificationsScreen
                    notifReplyScope.launch {
                        when (val result = feedViewModel.scrupleTipReceiver.redeemTip(
                            eventId = tipEventId,
                            token = token,
                            senderPubkey = item.actorPubkey,
                            fedId = item.scrupleFedId,
                            fedUrl = item.scrupleFedUrl,
                            targetEventId = item.referencedEventId.ifBlank { null },
                            salt = item.scrupleSalt
                        )) {
                            is com.wisp.app.viewmodel.ScrupleTipReceiver.RedeemResult.Redeemed -> {
                                // Toast handled by feedViewModel.scrupleTipReceiver.claimed collector.
                            }
                            com.wisp.app.viewmodel.ScrupleTipReceiver.RedeemResult.AlreadyRedeemed -> {
                                android.widget.Toast.makeText(
                                    context,
                                    "Already redeemed to your wallet",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            com.wisp.app.viewmodel.ScrupleTipReceiver.RedeemResult.NoWallet -> {
                                android.widget.Toast.makeText(
                                    context,
                                    "Set up or restore your Scruple wallet to redeem",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                navController.navigate(Routes.WALLET) { launchSingleTop = true }
                            }
                            is com.wisp.app.viewmodel.ScrupleTipReceiver.RedeemResult.Failed -> {
                                android.widget.Toast.makeText(
                                    context,
                                    "Redeem failed: ${result.message}",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
            )

            if (showNotifEmojiLibrary) {
                com.wisp.app.ui.component.WispEmojiPickerSheet(
                    customEmojiRepo = feedViewModel.customEmojiRepo,
                    onOpenManagePacks = { navController.navigate(Routes.CUSTOM_EMOJIS) },
                    onDismiss = { showNotifEmojiLibrary = false }
                )
            }
        }
    }

    val hostActivity = LocalContext.current as? MainActivity
    FloatingVideoPlayer(
        onExpandToFullScreen = { pip, positionMs ->
            pipFullScreenState = pip
            pipFullScreenStartPosition = positionMs
        },
        onReturnToLiveStream = { hostPubkey, dTag ->
            navController.navigate(Routes.liveStream(hostPubkey, dTag)) {
                launchSingleTop = true
            }
        },
        onEnterSystemPip = { hostActivity?.requestSystemPip() },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 12.dp, bottom = 72.dp)
    )

    val expandedPip = pipFullScreenState
    if (expandedPip != null) {
        FullScreenVideoPlayer(
            videoUrl = expandedPip.url,
            startPositionMs = pipFullScreenStartPosition,
            existingPlayer = expandedPip.player,
            isLiveStream = expandedPip.isLiveStream,
            liveHostPubkey = expandedPip.liveHostPubkey,
            liveDTag = expandedPip.liveDTag,
            streamTitle = expandedPip.streamTitle,
            onMinimizeToPip = { player, _ ->
                PipController.enterPip(
                    url = expandedPip.url,
                    player = player,
                    aspectRatio = expandedPip.aspectRatio,
                    isLiveStream = expandedPip.isLiveStream,
                    liveHostPubkey = expandedPip.liveHostPubkey,
                    liveDTag = expandedPip.liveDTag,
                    streamTitle = expandedPip.streamTitle
                )
            },
            onDismiss = {
                pipFullScreenState = null
            }
        )
    }

    val inlineFullScreenRequest by FullScreenVideoState.request.collectAsState()
    if (inlineFullScreenRequest != null) {
        val req = inlineFullScreenRequest!!
        FullScreenVideoPlayer(
            videoUrl = req.url,
            startPositionMs = req.startPositionMs,
            existingPlayer = req.existingPlayer,
            isLiveStream = req.isLiveStream,
            inlineAlive = req.inlineAlive,
            liveHostPubkey = req.liveHostPubkey,
            liveDTag = req.liveDTag,
            streamTitle = req.streamTitle,
            onReturnPosition = req.onReturnPosition,
            onEnterPip = { player, ratio ->
                PipController.enterPip(
                    url = req.url,
                    player = player,
                    aspectRatio = ratio,
                    isLiveStream = req.isLiveStream,
                    liveHostPubkey = req.liveHostPubkey,
                    liveDTag = req.liveDTag,
                    streamTitle = req.streamTitle
                )
            },
            onDismiss = { FullScreenVideoState.dismiss() }
        )
    }

    BroadcastStatusBar(
        broadcastState = broadcastState,
        powStatus = powStatus,
        onCancelMining = { feedViewModel.powManager.cancel() },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 16.dp)
    )
    val pendingBlockTarget by feedViewModel.pendingBlockTarget.collectAsState()
    pendingBlockTarget?.let { target ->
        val displayName = remember(target.pubkey) {
            feedViewModel.eventRepo.getProfileData(target.pubkey)?.displayString
                ?: try {
                    com.wisp.app.nostr.Nip19.npubEncode(
                        target.pubkey.let { hex ->
                            ByteArray(hex.length / 2) { i ->
                                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                            }
                        }
                    ).let { it.take(12) + "…" + it.takeLast(4) }
                } catch (_: Exception) {
                    target.pubkey.take(12) + "…"
                }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { feedViewModel.dismissBlockUser() },
            title = {
                androidx.compose.material3.Text(
                    androidx.compose.ui.res.stringResource(R.string.title_block_user, displayName)
                )
            },
            text = {
                androidx.compose.material3.Text(
                    androidx.compose.ui.res.stringResource(R.string.msg_block_user_confirm)
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { feedViewModel.confirmBlockUser() }
                ) {
                    androidx.compose.material3.Text(
                        androidx.compose.ui.res.stringResource(R.string.btn_block),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { feedViewModel.dismissBlockUser() }
                ) {
                    androidx.compose.material3.Text(
                        androidx.compose.ui.res.stringResource(R.string.btn_cancel)
                    )
                }
            }
        )
    }
    val pendingNip46AuthUrl by com.wisp.app.nostr.Nip46AuthBridge.pendingAuthUrl.collectAsState()
    pendingNip46AuthUrl?.let { authUrl ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { com.wisp.app.nostr.Nip46AuthBridge.dismissAuthUrl() },
            title = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.nip46_auth_url_title)) },
            text = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.nip46_auth_url_body, authUrl)) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        com.wisp.app.nostr.Nip46AuthBridge.dismissAuthUrl()
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(authUrl))
                            )
                        }
                    }
                ) {
                    androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.nip46_auth_url_open))
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { com.wisp.app.nostr.Nip46AuthBridge.dismissAuthUrl() }
                ) {
                    androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.btn_cancel))
                }
            }
        )
    }
    if (accountSwitching && currentRoute != Routes.LOADING && currentRoute != Routes.SPLASH) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) {},
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(14.dp))
                Text(
                    text = if (logoutInProgress) "Logging out..." else "Switching account...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White
                )
            }
        }
    }
    NsecPasteWarningOverlay()
    } // CompositionLocalProvider
    } // Box

    } // Scaffold
    } // ModalNavigationDrawer
}
