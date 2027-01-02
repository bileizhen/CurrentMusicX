// Navigation adapted from XBlocker MainActivity / SukiSU-Ultra v4.1.3 (0ca744a).
// SPDX-License-Identifier: GPL-3.0-only.
package io.github.currencortex.music.ui

import io.github.currencortex.music.feature.library.DetailBarStyle
import kotlinx.coroutines.flow.map as flowMap
import kotlinx.coroutines.flow.emitAll

import android.os.Build
import io.github.currencortex.music.BuildConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.CurrentMusicServer
import io.github.currencortex.music.ui.util.openExternalLink
import io.github.currencortex.music.ui.component.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.toMutableStateList
import io.github.suqi8.coui.kmp.nav.core.NavDisplay
import io.github.suqi8.coui.kmp.nav.core.NavDisplayEffects
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPanelMaterialBlur
import io.github.suqi8.coui.kmp.nav.core.NavKey
import io.github.suqi8.coui.kmp.nav.core.rememberNavSystemCornerRadius
import io.github.suqi8.coui.kmp.nav.transition.NavSwipeDirection
import io.github.suqi8.coui.kmp.nav.transition.NavTransitions
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.feature.about.AboutScreen
import io.github.currencortex.music.feature.support.SupportConfig
import io.github.currencortex.music.feature.support.SupportScreen
import io.github.currencortex.music.feature.about.LegalDocument
import io.github.currencortex.music.feature.about.LegalDocumentScreen
import io.github.currencortex.music.feature.about.MemberFocus
import io.github.currencortex.music.feature.about.MemberDetailDialog
import io.github.currencortex.music.feature.update.UpdatePage
import io.github.currencortex.music.feature.home.MusicHomeScreen
import io.github.currencortex.music.feature.logs.LogExportDialog
import io.github.currencortex.music.feature.settings.FontSettingsScreen
import io.github.currencortex.music.feature.settings.AppearanceScreen
import io.github.currencortex.music.feature.settings.ScaleDialog
import io.github.currencortex.music.feature.settings.SettingsScreen
import io.github.currencortex.music.feature.settings.FEEDBACK_ROUTE
import io.github.currencortex.music.feature.settings.FeedbackScreen
import io.github.currencortex.music.feature.settings.FeedbackViewModel
import io.github.currencortex.music.feature.settings.StorageScreen
import io.github.currencortex.music.feature.settings.StorageViewModel
import io.github.currencortex.music.feature.settings.SettingsViewModel
import io.github.currencortex.music.ui.component.PlainFloatingBar
import io.github.currencortex.music.ui.component.StandardNavigationBar
import io.github.currencortex.music.ui.component.HighApiFloatingNavigation
import io.github.currencortex.music.ui.theme.LeiTheme
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.util.viewModelFactory
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.scrollEndHaptic
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import io.github.currencortex.music.feature.search.*
import io.github.currencortex.music.feature.auth.*
import io.github.currencortex.music.feature.player.*
import io.github.currencortex.music.feature.settings.MusicSettingsViewModel
import io.github.currencortex.music.feature.settings.MusicSettingsScreen
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.suqi8.coui.kmp.basic.Text
import io.github.currencortex.music.feature.library.*
import io.github.currencortex.music.core.links.MusicWebLink
import io.github.currencortex.music.core.links.MusicWebLinkResolver
import io.github.currencortex.music.core.links.WebLinkRequest
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.song.Song
import java.net.URLDecoder
import io.github.currencortex.music.feature.profile.*
import io.github.currencortex.music.feature.account.MusicAccountScreen
import io.github.currencortex.music.feature.account.musicAccountRoutes
import io.github.currencortex.music.feature.room.*

private fun isPlaylistRoute(route: String) = route == "lib/local" || route == "lib/cached" ||
    route.startsWith("lib/playlist/") || route.startsWith("lib/ncmplaylist/") ||
    route.startsWith("lib/album/") || route.startsWith("qq/playlist/") ||
    route.startsWith("qq/chart/") || route.startsWith("qq/album/") ||
    route.startsWith("kugou/playlist/") || route.startsWith("kugou/user-playlist/") ||
    route.startsWith("kugou/rank/") || route.startsWith("kugou/album/") ||
    route.startsWith("bili/folder/") || route.startsWith("bili/season/") ||
    route in setOf("bili/daily", "bili/chart", "bili/new", "bili/recent", "bili/later") ||
    route.startsWith("qishui/playlist/") || route.startsWith("qishui/artist/") ||
    route.startsWith("qishui/scene/") || route.startsWith("qishui/search/artist/") ||
    route in setOf("lib/likes", "lib/aggregate-favorites", "lib/daily", "lib/foryou", "lib/recent", "lib/cloud",
        "qq/daily", "qq/foryou", "qq/likes", "qq/recent", "qq/recently-played",
        "kugou/daily", "kugou/new", "kugou/likes", "kugou/recent",
        "qishui/explore", "qishui/foryou", "qishui/likes", "qishui/recent") ||
    route.startsWith("lib/aggregate/")

/** These detail screens do not implement the playlist shelf/ribbon overlays. */
private fun supportsPlaylistOverlay(route: String) =
    isPlaylistRoute(route) && !route.startsWith("qq/album/") && !route.startsWith("kugou/album/") &&
        !route.startsWith("qishui/artist/")

private val UnifiedMiniScrollClearance = 36.dp
private const val ROOT = 0
private const val APPEARANCE = 1
private const val ABOUT = 2
private const val SETTINGS = 20
private const val NETWORK = 21
private const val PLAYER = 22
private const val SEARCH = 23
private const val STORAGE = 24
private const val EQUALIZER = 25
private const val DEVELOPER_OPTIONS = 26
private const val HOME_TAB = 0
private const val DISCOVER_TAB = 1
private const val ME_TAB = 2
private const val SETTINGS_TAB = 3
private val SIDE_TAB_ORDER = listOf(ME_TAB, HOME_TAB, DISCOVER_TAB, SETTINGS_TAB)
private val SIDE_TAB_TAGS = SIDE_TAB_ORDER.map { "tab_$it" }
private fun LegalDocument.route() = 3 + ordinal
private data class MusicPageKey(val route: String, val position: Int) : NavKey
private val NavigationStackSaver = androidx.compose.runtime.saveable.listSaver<List<String>, String>(
    save = { it },
    // An older app version may have saved routes that have since been removed.
    restore = { saved -> saved.filterNot { it == "cast/devices" || it == "qq/cloud" }.ifEmpty { listOf(ROOT.toString()) } }
)

@Composable
fun CurrentMusicApp(container: AppContainer, animateLaunch: Boolean = false, launchWindowReady: Boolean = true, openDesktopRequest: Int = 0, openRecognitionRequest: Int = 0, openQueueRequest: Int = 0,
    webLinkRequest: WebLinkRequest? = null, onWebLinkConsumed: (String) -> Unit = {},
    onWebLinkRetry: (String) -> Unit = {}) {
    val documentRequests = rememberDocumentRequests(container)
    var embyNavigation by remember { mutableStateOf<io.github.currencortex.music.feature.emby.EmbyNavigation?>(null) }
    var launchFinished by rememberSaveable { mutableStateOf(!animateLaunch) }
    val launchBrand = remember { LaunchBrandState() }
    val avatarFlight = remember { AvatarFlightState() }
    var openingMedia by remember { mutableStateOf<LaunchSource?>(null) }
    var launchStyle by remember { mutableStateOf<io.github.currencortex.music.data.settings.LaunchStyle?>(null) }
    var launchPreview by remember { mutableStateOf<io.github.currencortex.music.data.settings.LaunchStyle?>(null) }
    launchBrand.active = !launchFinished
    val launchReady by androidx.compose.runtime.produceState(!animateLaunch, container) {
        if (animateLaunch) {
            container.ready.await()
            val appearance = container.settings.snapshot()
            openingMedia = container.launchMedia.file(appearance.launchMedia)?.let { LaunchSource(appearance.launchMedia, it) }
            launchStyle = appearance.launchStyle
            if (launchStyle == io.github.currencortex.music.data.settings.LaunchStyle.NONE) {
                launchBrand.active = false
                launchFinished = true
            }
            if (launchStyle == io.github.currencortex.music.data.settings.LaunchStyle.SIGNATURE) {
                // Cached identity normally restores immediately; online auth validation must not
                // turn a short signature into an unbounded loading screen.
                kotlinx.coroutines.withTimeoutOrNull(300) { container.sessionRestored.await() }
            } else container.sessionRestored.await()
        }
        value = true
    }
    LaunchedEffect(animateLaunch) { if (!animateLaunch) launchFinished = true }
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val lyricsFontSettings by container.musicSettings.state.collectAsStateWithLifecycle()
    val qqSelected = lyricsFontSettings.musicPlatform == io.github.currencortex.music.data.settings.MusicPlatform.QQ_MUSIC
    val kugouSelected = lyricsFontSettings.musicPlatform == io.github.currencortex.music.data.settings.MusicPlatform.KUGOU
    val qishuiSelected = lyricsFontSettings.musicPlatform == io.github.currencortex.music.data.settings.MusicPlatform.QISHUI
    val bilibiliSelected = lyricsFontSettings.musicPlatform == io.github.currencortex.music.data.settings.MusicPlatform.BILIBILI
    val lyricsFont = io.github.currencortex.music.feature.lyrics.ui.rememberLyricsFont(lyricsFontSettings)
    AppRefreshRateRequest(settings.refreshRate)
    val settingsVm: SettingsViewModel = viewModel(factory = viewModelFactory { SettingsViewModel(container.settings, container.rootBackgrounds, container.launchMedia) })
    val musicSnackbar = io.github.currencortex.music.ui.component.rememberMusicSnackbar()
    val feedbackVm: FeedbackViewModel = viewModel(factory = viewModelFactory { FeedbackViewModel(container) })
    val announcementVm: io.github.currencortex.music.feature.announcement.AnnouncementViewModel =
        viewModel(factory = viewModelFactory { io.github.currencortex.music.feature.announcement.AnnouncementViewModel(container) })
    val announcementLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(announcementVm, announcementLifecycle) {
        fun update() = announcementVm.setForeground(
            announcementLifecycle.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        val observer = androidx.lifecycle.LifecycleEventObserver { _, _ -> update() }
        announcementLifecycle.lifecycle.addObserver(observer)
        update()
        onDispose { announcementLifecycle.lifecycle.removeObserver(observer); announcementVm.setForeground(false) }
    }
    val announcements by announcementVm.items.collectAsStateWithLifecycle()
    val suppressReadAnnouncements by announcementVm.suppressRead.collectAsStateWithLifecycle()
    val updateRequested by container.updates.dialogVisible.collectAsStateWithLifecycle()
    val updatePrompt by container.updates.prompt.collectAsStateWithLifecycle()
    val updateState by container.updates.state.collectAsStateWithLifecycle()
    var updateTransitionVisible by remember { mutableStateOf(false) }
    var updateLaunchOrigin by remember { mutableStateOf<io.github.currencortex.music.feature.update.UpdatePageOrigin?>(null) }
    var updatePreviewVersion by rememberSaveable { mutableStateOf(BuildConfig.UPDATE_ANIMATION_PREVIEW_VERSION) }
    var showUpdatePreview by rememberSaveable { mutableStateOf(false) }
    val updateDialogVisible = updateRequested || updateTransitionVisible
    val updateTransferState by container.updateTransfer.state.collectAsStateWithLifecycle()
    val announcementVisible = launchFinished && launchPreview == null && announcements.isNotEmpty() && !updateDialogVisible

    // Decide from DataStore directly: the StateFlow's initial value can race the first disk read.
    LaunchedEffect(Unit) {
        if (container.updateSettings.snapshot().autoCheckOnLaunch) container.updates.checkOnLaunch()
    }

    val searchVm: SearchViewModel = viewModel(factory = viewModelFactory { SearchViewModel(container) })
    val authVm: AuthViewModel = viewModel(factory = viewModelFactory { AuthViewModel(container) })
    val musicSettingsVm: MusicSettingsViewModel = viewModel(factory = viewModelFactory { MusicSettingsViewModel(container) })
    val playerVm: PlayerViewModel = viewModel(factory = viewModelFactory { PlayerViewModel(container) })
    val libraryVm: LibraryViewModel = viewModel(factory = viewModelFactory { LibraryViewModel(container) })
    val libraryHome by libraryVm.home.collectAsStateWithLifecycle()
    val navidromeAccount by container.navidrome.state.collectAsStateWithLifecycle()
    val navidromeVm: io.github.currencortex.music.feature.navidrome.NavidromeViewModel = viewModel(factory = viewModelFactory {
        io.github.currencortex.music.feature.navidrome.NavidromeViewModel(container)
    })
    val profileVm: ProfileViewModel = viewModel(key = "my-profile", factory = viewModelFactory { ProfileViewModel(container) })
    val myProfile by profileVm.state.collectAsStateWithLifecycle()
    val settingsAvatarVersions by container.profileRepository.avatarVersions.collectAsStateWithLifecycle()
    val settingsAvatarScales by container.profileRepository.scales.collectAsStateWithLifecycle()
    val nativeNeteaseAccount by container.neteaseSessions.state.collectAsStateWithLifecycle()
    val discoverVm: DiscoverViewModel = viewModel(factory = viewModelFactory { DiscoverViewModel(container) })
    val profileDialog by profileVm.dialog.collectAsStateWithLifecycle()
    val profileMessage by profileVm.message.collectAsStateWithLifecycle()
    val account by container.accountRepository.state.collectAsStateWithLifecycle()
    val sessionRevision by container.accountRepository.sessionRevision.collectAsStateWithLifecycle()
    val settingsProfileUser = myProfile.profile?.user?.takeIf { it.id == account.account?.id }
    val platformAccounts = io.github.currencortex.music.feature.account.musicAccounts(container)
    val activePlatformAccount = platformAccounts.firstOrNull {
        it.platform == lyricsFontSettings.musicPlatform &&
            it.status == io.github.currencortex.music.feature.account.AccountStatus.SignedIn
    } ?: platformAccounts.firstOrNull {
        it.status == io.github.currencortex.music.feature.account.AccountStatus.SignedIn
    }
    val settingsAccountName = settingsProfileUser?.nickname?.trim()?.takeIf { it.isNotBlank() }
        ?: account.account?.nickname?.trim()?.takeIf { it.isNotBlank() }
        ?: account.account?.username?.trim()?.takeIf { it.isNotBlank() }
        ?: activePlatformAccount?.let { it.nickname.trim().ifBlank { it.platform.label } }
    val settingsAvatar = settingsProfileUser?.avatar?.takeIf { it.isNotBlank() }
        ?: account.account?.avatar?.takeIf { it.isNotBlank() }
        ?: activePlatformAccount?.avatar.orEmpty()
    val settingsAvatarUrl = remember(lyricsFontSettings.server, settingsAvatar, settingsAvatarVersions) {
        container.profileRepository.avatarUrl(lyricsFontSettings.server, settingsAvatar, settingsAvatarVersions)
    }
    val sideAvatarRaw = settingsAvatar.ifBlank { nativeNeteaseAccount.profile?.avatar.orEmpty() }
    val sideAvatarUrl = remember(lyricsFontSettings.server, sideAvatarRaw, settingsAvatarVersions) {
        container.profileRepository.avatarUrl(lyricsFontSettings.server, sideAvatarRaw, settingsAvatarVersions)
    }
    val sideDecoration = settingsProfileUser?.decoration.orEmpty()
    val sideDecorationUrl = remember(lyricsFontSettings.server, sideDecoration) {
        container.profileRepository.decorationUrl(lyricsFontSettings.server, sideDecoration)
    }
    val sideDecorationScale = settingsAvatarScales[sideDecoration] ?: 1.0
    val sideAvatarReady = !account.loading || container.nativeNetease != null
    LaunchedEffect(sessionRevision) { profileVm.dialog.value = null; profileVm.avatar.value = null; profileVm.message.value = null }
    val libraryMessage by libraryVm.message.collectAsStateWithLifecycle()
    val libraryDialogSong by libraryVm.selectedSong.collectAsStateWithLifecycle()
    // Position and loading updates belong to the player, not the entire navigation tree.
    val playerState by playerVm.navigation.collectAsStateWithLifecycle()
    val currentSong by playerVm.currentSong.collectAsStateWithLifecycle()
    val searchState = searchVm.state.collectAsStateWithLifecycle()
    val searchQuery by remember(searchState) {
        derivedStateOf(structuralEqualityPolicy()) { searchState.value.query }
    }
    val searchKeyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val searchFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val roomLive by container.roomSession.state.collectAsStateWithLifecycle()
    val nativeTogether by container.listenTogether.state.collectAsStateWithLifecycle()
    val tabsState = rememberSaveableStateHolder()
    var backStack by rememberSaveable(stateSaver = NavigationStackSaver) { mutableStateOf(listOf(ROOT.toString())) }
    var listenInvitationUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var listenInvitationId by rememberSaveable { mutableStateOf<String?>(null) }
    var miniQueueOpen by rememberSaveable { mutableStateOf(false) }
    val playlistPage = isPlaylistRoute(backStack.last())
    val artistPage = (backStack.last().substringBeforeLast('/') in setOf(
        "lib/artist", "qq/artist", "kugou/artist", "qishui/artist", "bili/creator"))
    val systemBarDensity = LocalDensity.current
    val systemBarDirection = LocalLayoutDirection.current
    val navigationInsets = WindowInsets.navigationBars
    val sideSystemNavigation = navigationInsets.getLeft(systemBarDensity, systemBarDirection) > 0 ||
        navigationInsets.getRight(systemBarDensity, systemBarDirection) > 0
    val detailBars = remember(backStack.last()) { mutableStateOf<DetailBarStyle?>(null) }
    val publishDetailBars = remember(detailBars) { { style: DetailBarStyle? -> detailBars.value = style } }
    val pageBars = if (playlistPage || artistPage) detailBars.value else null
    val darkLaunchStyles = setOf(io.github.currencortex.music.data.settings.LaunchStyle.HALO,
        io.github.currencortex.music.data.settings.LaunchStyle.SIGNATURE)
    val haloVisible = (!launchFinished && launchStyle in darkLaunchStyles) || launchPreview in darkLaunchStyles
    val forceDarkBars = haloVisible || updateDialogVisible || miniQueueOpen ||
        (playlistPage && (settings.playlistDepthRibbon || settings.playlistRecordShelf)) ||
        backStack.last() in setOf(PLAYER.toString(), "lib/video")
    LeiTheme(settings, darkSystemBars = if (forceDarkBars) true else pageBars?.darkNavigation,
        darkStatusBars = if (forceDarkBars) true else pageBars?.darkStatus,
        // A side system bar can span both dark artwork and the light song list.
        // Let Android protect its icons without narrowing the full-bleed cover.
        enforceNavigationBarContrast = sideSystemNavigation && (artistPage ||
            (playlistPage && !settings.playlistDepthRibbon && !settings.playlistRecordShelf))) {
        CompositionLocalProvider(LocalDocumentRequests provides documentRequests,
            io.github.currencortex.music.feature.lyrics.ui.LocalLyricsFont provides lyricsFont,
            io.github.currencortex.music.feature.library.LocalDetailBarStyle provides publishDetailBars,
            LocalLaunchBrand provides launchBrand, LocalAvatarFlight provides avatarFlight,
            LocalPreviewingLaunch provides (launchPreview != null),
            LocalRefreshRatePreference provides settings.refreshRate) {
        Box(Modifier.fillMaxSize().musicRefreshRate(settings.refreshRate)) {
        var selected by rememberSaveable { mutableIntStateOf(HOME_TAB) }
        val discoverPager = androidx.compose.foundation.pager.rememberPagerState { 4 }
        var startupRouted by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(container) {
            if (!startupRouted) {
                container.sessionRestored.await()
                selected = if (container.nativeNetease != null || container.accountRepository.state.value.account != null) HOME_TAB else ME_TAB
                startupRouted = true
            }
        }
        var songMenu by remember { mutableStateOf<SongMenu?>(null) }
        var downloadSongJson by rememberSaveable { mutableStateOf<String?>(null) }
        var roomPending by remember { mutableStateOf(setOf<Long>()) }
        var miniHeight by remember { mutableStateOf(72.dp) }
        // Lifted above the dock, the tabs or the mini player, whichever is showing.
        var snackbarClearance by remember { mutableStateOf(92.dp) }
        var miniBounds by remember { mutableStateOf<Rect?>(null) }
        var miniCoordinates by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
        var dockOrigin by remember { mutableStateOf<(() -> PlayerSheetOrigin?)?>(null) }
        var playerOrigin by remember { mutableStateOf<PlayerSheetOrigin?>(null) }
        var miniOpenBounds by remember { mutableStateOf<Rect?>(null) }
        val queueCoverFlights = rememberQueueCoverFlights()
        var miniQueueBounds by remember { mutableStateOf<(() -> Rect?)?>(null) }
        val playerExpansion = remember { PlayerSheetState() }
        val artworkTransition = remember { PlayerArtworkTransition(playerExpansion::value) }
        val miniQueueTransition = remember { MiniQueueTransition() }
        val currentSongLocateRequests = remember {
            kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1,
                onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
        }
        var miniArtworkOrigin by remember { mutableStateOf<(() -> PlayerArtworkOrigin?)?>(null) }
        val playerOpen = backStack.last() == PLAYER.toString()
        val playerPresented by remember(playerOpen) { derivedStateOf { playerOpen || playerExpansion.value > .0001f } }
        val artworkRotation = rememberPlayerArtworkRotation(playerVm, playerPresented)
        val hideDesktopIsland = updateDialogVisible || playerPresented || backStack.last() == "lib/video"
        SideEffect { container.desktopIslandPageHidden.value = hideDesktopIsland }
        androidx.compose.runtime.DisposableEffect(container) { onDispose { container.desktopIslandPageHidden.value = false } }
        val searchOpen = SEARCH.toString() in backStack
        val searchSheet = remember { io.github.currencortex.music.feature.search.SearchSheetState(searchOpen) }
        var searchBounds by remember { mutableStateOf<Rect?>(null) }
        var searchFocus by remember { mutableStateOf(false) }
        val searchPresented by remember(searchOpen) {
            derivedStateOf { searchOpen || searchSheet.progress > io.github.currencortex.music.feature.search.SearchSheetSettleThreshold }
        }
        val sceneStack = remember(backStack) { backStack.filter { it != PLAYER.toString() && it != SEARCH.toString() } }
        // Search belongs to the retained root scene. Keep it ready for back navigation,
        // but it must not pause a detail page that was opened from its results.
        val searchCoversScene = sceneStack.last() == ROOT.toString() && searchPresented
        val playerSavedState = rememberSaveableStateHolder()
        var navigationBounds by remember { mutableStateOf<Rect?>(null) }
        var playerSheetMotion by remember { mutableStateOf(PlayerSheetMotion.NONE) }

        val density = LocalDensity.current
        val multiSelectChrome = remember { MultiSelectChromeRegistry() }
        val hideMiniForMultiSelect by remember(multiSelectChrome) {
            derivedStateOf { multiSelectChrome.hasActiveSuppression }
        }
        LaunchedEffect(hideMiniForMultiSelect) {
            if (hideMiniForMultiSelect) miniQueueOpen = false
        }
        val rootPage = sceneStack.last() == ROOT.toString() && !searchPresented
        val hideDockForChat = rootPage && selected == DISCOVER_TAB && discoverPager.targetPage == 3
        val imeInsets = WindowInsets.ime
        val keyboardOpen by remember(imeInsets, density) { derivedStateOf { imeInsets.getBottom(density) > 0 } }
        val miniRetainedAvailable = currentSong != null || playerState.mode == PlayerMode.ROOM
        val miniAvailable = !keyboardOpen && miniRetainedAvailable
        val showMini = miniAvailable && !hideMiniForMultiSelect && !hideDockForChat && !playerPresented && sceneStack.last() !in setOf("lib/video", "appearance-font") &&
            !(settings.playlistRecordShelf && supportsPlaylistOverlay(sceneStack.last()))
        PreloadMusicCovers(listOf(currentSong?.cover.orEmpty()), 800)
        LaunchedEffect(sessionRevision) { songMenu = null; roomPending = emptySet() }
        var roomDialogOpen by remember { mutableStateOf(false) }
        var playerDialogOpen by remember { mutableStateOf(false) }
        var playerEffectsOpen by rememberSaveable { mutableStateOf(false) }
        var playerEffectsPresented by remember { mutableStateOf(false) }
        val linkedPostViews: LinkedPostViewModels = viewModel()
        var directRoamingJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        // A direct start returns from openRoamingEntry as soon as the controller launches its fetch,
        // so cancelling the navigation coroutine alone leaves that fetch able to start playback later.
        fun cancelPendingRoamingStart() {
            directRoamingJob?.cancel()
            directRoamingJob = null
            container.cancelPendingRoamingStarts()
        }
        fun resetToRoot() {
            cancelPendingRoamingStart()
            playerSheetMotion = PlayerSheetMotion.NONE
            if ("lib/video" in backStack) container.playerController.closeVideo()
            backStack = listOf(ROOT.toString())
        }
        val feedbackBackOverride = remember { mutableStateOf<(() -> Unit)?>(null) }
        val accountBackOverride = remember { mutableStateOf<(() -> Unit)?>(null) }
        fun navigateBack() {
            cancelPendingRoamingStart()
            if (roomDialogOpen || playerDialogOpen || miniQueueOpen || songMenu != null) return
            if (!playerPresented && multiSelectChrome.dispatchBack()) return
            if (backStack.size > 1) {
                val route = backStack.last()
                if (route == FEEDBACK_ROUTE) feedbackBackOverride.value?.let { it(); return }
                if (route in musicAccountRoutes) accountBackOverride.value?.let { it(); return }
                if (linkedPostViews[route]?.state?.value?.busy == true) return
                if (backStack.last() == SEARCH.toString()) { searchFocusManager.clearFocus(); searchKeyboard?.hide() }
                playerSheetMotion = if (backStack.last() == PLAYER.toString()) PlayerSheetMotion.CLOSE else PlayerSheetMotion.NONE
                if (backStack.last() == "lib/video") container.playerController.closeVideo()
                backStack = backStack.dropLast(1)
            }
        }
        fun navigateTo(route: Int, fromRoaming: Boolean = false) {
            if (!fromRoaming) cancelPendingRoamingStart()
            if (backStack.last() == route.toString()) return
            if (route == PLAYER) {
                if (playerExpansion.value <= .0001f) {
                    val bounds = miniCoordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: miniBounds
                    playerOrigin = dockOrigin?.invoke() ?: bounds?.let { PlayerSheetOrigin(it, it.height / 2f) }
                    // Keep these endpoints when reversing an unfinished close. Re-measuring
                    // the retained dock mid-transition can move the cover and panel suddenly.
                    artworkTransition.origin = miniArtworkOrigin?.invoke()
                    artworkTransition.text.captureOrigin()
                    artworkTransition.controls.captureOrigin()
                }
                playerSheetMotion = PlayerSheetMotion.OPEN
            }
            else playerSheetMotion = PlayerSheetMotion.NONE
            if (route == SEARCH) { searchSheet.source = searchBounds; searchFocus = true }
            backStack = backStack + route.toString()
        }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var roamingRequest by rememberSaveable { mutableIntStateOf(0) }
        var roamingProvider by rememberSaveable { mutableStateOf<String?>(null) }
        fun navigateLibrary(route: String) {
            if (backStack.last() == SEARCH.toString()) {
                searchFocus = false
                searchFocusManager.clearFocus()
                searchKeyboard?.hide()
            }
            cancelPendingRoamingStart()
            if (io.github.currencortex.music.feature.roaming.isRoamingEntryRoute(route)) {
                directRoamingJob = scope.launch {
                    io.github.currencortex.music.feature.roaming.openRoamingEntry(
                        container = container,
                        route = route,
                        openPlayer = { navigateTo(PLAYER, fromRoaming = true) },
                        openDialog = { provider ->
                            roamingProvider = provider
                            roamingRequest++
                            navigateTo(PLAYER, fromRoaming = true)
                        },
                    )
                }
                return
            }
            if (backStack.last() != route) { playerSheetMotion = PlayerSheetMotion.NONE; backStack = backStack + route }
        }
        LaunchedEffect(Unit) {
            if ("lib/roaming" in backStack) {
                val reopen = backStack.last() in setOf("lib/roaming", PLAYER.toString())
                backStack = backStack.filter { it != "lib/roaming" }
                if (reopen) { roamingProvider = "lib"; roamingRequest++; navigateTo(PLAYER) }
            }
        }
        LaunchedEffect(openDesktopRequest) { if (openDesktopRequest > 0) navigateLibrary("desktop-lyrics") }
        LaunchedEffect(openRecognitionRequest) { if (openRecognitionRequest > 0) navigateLibrary("lib/recognition") }
        LaunchedEffect(openQueueRequest) { if (openQueueRequest > 0) miniQueueOpen = true }
        var showLogs by rememberSaveable { mutableStateOf(false) }
        var showScale by rememberSaveable { mutableStateOf(false) }
        var memberFocus by remember { mutableStateOf<MemberFocus?>(null) }
        var shownMember by remember { mutableStateOf<MemberFocus?>(null) }
        LaunchedEffect(memberFocus) { memberFocus?.let { shownMember = it } }
        val context = androidx.compose.ui.platform.LocalContext.current
        val requestedPredictiveBack = Build.VERSION.SDK_INT >= 34 && settings.predictiveBack
        var previousPredictiveBack by remember { mutableStateOf(requestedPredictiveBack) }
        LaunchedEffect(requestedPredictiveBack) {
            if (previousPredictiveBack != requestedPredictiveBack) {
                (context.applicationContext as? android.app.Application)?.let { application ->
                    io.github.currencortex.music.ui.util.PredictiveBackOptIn.apply(
                        application.applicationInfo,
                        requestedPredictiveBack,
                    )
                }
                previousPredictiveBack = requestedPredictiveBack
                (context as? android.app.Activity)?.recreate()
            }
        }
        fun launchUpdates() {
            scope.launch { container.updates.present(container.updateTransfer) }
        }
        val openUpdates: (io.github.currencortex.music.feature.update.UpdatePageOrigin?) -> Unit = { origin ->
            updateLaunchOrigin = origin
            if (BuildConfig.UPDATE_ANIMATION_PREVIEW_VERSION.isNotBlank() &&
                container.updateTransfer.state.value.download is io.github.currencortex.music.core.update.UpdateDownloadState.Idle)
                showUpdatePreview = true
            else launchUpdates()
        }
        var pendingPlay by remember { mutableStateOf<(() -> Unit)?>(null) }
        var pendingWebLinkId by remember { mutableStateOf<String?>(null) }
        var notificationPromptLoaded by remember { mutableStateOf(false) }
        var notificationPrompted by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(container) {
            if (container.musicSettings.isNotificationPermissionPrompted()) notificationPrompted = true
            notificationPromptLoaded = true
        }
        fun markNotificationPrompted() {
            notificationPrompted = true
            notificationPromptLoaded = true
            scope.launch {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    container.musicSettings.markNotificationPermissionPrompted()
                }
            }
        }
        val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            val action = pendingPlay
            pendingPlay = null
            action?.invoke()
        }
        fun playWithPermission(action: () -> Unit) {
            val permissionGranted = Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!shouldPromptNotificationPermission(Build.VERSION.SDK_INT, notificationPrompted, permissionGranted)) {
                action()
                return
            }
            if (notificationPromptLoaded) {
                pendingPlay = action
            } else {
                scope.launch {
                    if (container.musicSettings.isNotificationPermissionPrompted()) notificationPrompted = true
                    notificationPromptLoaded = true
                    val grantedNow = Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    if (shouldPromptNotificationPermission(Build.VERSION.SDK_INT, notificationPrompted, grantedNow)) {
                        pendingPlay = action
                    } else {
                        action()
                    }
                }
            }
        }
        val webLinkResolver = remember { MusicWebLinkResolver() }
        var failedWebLinkId by rememberSaveable { mutableStateOf<String?>(null) }
        var failedWebLinkMessage by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(webLinkRequest?.id, launchFinished, startupRouted) {
            val request = webLinkRequest ?: return@LaunchedEffect
            if (!launchFinished || !startupRouted || failedWebLinkId == request.id) return@LaunchedEffect
            if (pendingWebLinkId != null) {
                pendingPlay = null
                pendingWebLinkId = null
            }
            // Startup routing must finish first, so a cold link cannot be overwritten by restoration.
            container.sessionRestored.await()
            fun reportFailure(message: String, retryable: Boolean) {
                if (retryable && request.clipboardTimestamp != null) {
                    failedWebLinkMessage = message
                    failedWebLinkId = request.id
                } else {
                    libraryVm.message.value = message
                    onWebLinkConsumed(request.id)
                }
            }
            var songLinkResolved = false
            try {
                val target = webLinkResolver.resolve(request)
                when (target) {
                    MusicWebLink.Home -> {
                        resetToRoot()
                        selected = HOME_TAB
                    }
                    is MusicWebLink.Page -> navigateLibrary(target.route)
                    is MusicWebLink.Post -> {
                        if (CurrentMusicServer.builtIn(container.projectSession().server)) {
                            val route = "user/post/${target.id}"
                            linkedPostViews.open(container, route, target.id, request.id)
                            navigateLibrary(route)
                        } else openExternalLink(context, target.webUrl.toString(), excludeCurrentApp = true)
                    }
                    is MusicWebLink.ListenTogether -> {
                        listenInvitationUrl = target.invitation.shareUrl()
                        listenInvitationId = request.id
                        navigateLibrary("room/invitation")
                    }
                    is MusicWebLink.SongTarget -> {
                        songLinkResolved = true
                        val song = when (target) {
                            is MusicWebLink.Song -> container.musicRepository.detail(target.id)
                            is MusicWebLink.QqSong -> container.qqMusic.detail(target.mid)
                            is MusicWebLink.QishuiSong -> container.qishui.detailById(target.id)
                            is MusicWebLink.KugouSong -> container.kugou.detailById(target.id, requireMetadata = true)
                            is MusicWebLink.KugouHashSong -> container.kugou.detailByHash(target.hash)
                        }
                        if (song.name.isBlank()) throw ApiException(ErrorKind.NotFound)
                        if (container.playerController.state.value.mode != PlayerMode.LOCAL) {
                            libraryVm.message.value = "请先退出一起听，再打开歌曲链接"
                        } else {
                            pendingWebLinkId = request.id
                            playWithPermission {
                                pendingWebLinkId = null
                                val local = container.playerController.state.value.mode == PlayerMode.LOCAL
                                if (local) {
                                    container.playerController.playSong(song)
                                    navigateTo(PLAYER)
                                } else libraryVm.message.value = "请先退出一起听，再打开歌曲链接"
                                onWebLinkConsumed(request.id)
                            }
                            // Keep the request through recreation until the notification prompt is answered.
                            return@LaunchedEffect
                        }
                    }
                    else -> libraryVm.message.value = "暂不支持此链接，请在浏览器中打开"
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                val message = when (failure.kind) {
                    ErrorKind.NotFound -> "这首歌不存在或已下架"
                    ErrorKind.RateLimited, ErrorKind.NeteaseRateLimited -> "请求过于频繁，请稍后再试"
                    ErrorKind.Parse -> failure.userMessage ?: "歌曲信息暂时无法读取，请稍后重试"
                    else -> "链接打开失败，请检查网络后重试"
                }
                val retryable = when (failure.kind) {
                    ErrorKind.Network, ErrorKind.Timeout, ErrorKind.Server -> true
                    ErrorKind.Parse -> songLinkResolved
                    else -> false
                }
                reportFailure(message, retryable)
                return@LaunchedEffect
            } catch (_: Exception) {
                reportFailure("链接打开失败，请检查网络后重试", retryable = true)
                return@LaunchedEffect
            }
            onWebLinkConsumed(request.id)
        }
        fun requestSong(song: Song) {
            if (song.musicSource in setOf(io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC,
                    io.github.currencortex.music.data.song.MusicSource.KUGOU,
                    io.github.currencortex.music.data.song.MusicSource.BILIBILI,
                    io.github.currencortex.music.data.song.MusicSource.QISHUI)) {
                libraryVm.message.value = "一起听房间当前支持网易云歌曲"; return
            }
            if (song.musicSource in setOf(io.github.currencortex.music.data.song.MusicSource.NAVIDROME, io.github.currencortex.music.data.song.MusicSource.EMBY, io.github.currencortex.music.data.song.MusicSource.LOCAL)) { libraryVm.message.value = "本地或私有曲库歌曲不能提交到一起听房间"; return }
            if (nativeTogether.active) { container.listenTogether.request(song); return }
            if (!container.roomSession.active || song.id in roomPending) return
            val revision = container.accountRepository.sessionRevision.value
            val roomId = roomLive.detail?.room?.id
            roomPending = roomPending + song.id
            scope.launch {
                try {
                    val result = container.roomSession.submit(song)
                    if (revision == container.accountRepository.sessionRevision.value && roomId == container.roomSession.state.value.detail?.room?.id) {
                        libraryVm.message.value = when (result) {
                            is AppResult.Success -> "已提交点歌：${song.name}，可返回房间查看队列"
                            is AppResult.Failure -> "点歌失败：${result.kind.message}"
                        }
                    }
                } finally { if (revision == container.accountRepository.sessionRevision.value) roomPending = roomPending - song.id }
            }
        }
        LaunchedEffect(roomLive.detail?.room?.id, playerState.mode, nativeTogether.active) {
            if (backStack.last() == "room/search" && !container.roomSession.active && !nativeTogether.active) navigateBack()
        }
        val roomRequest = when {
            nativeTogether.active -> RoomSongRequest(::requestSong) { nativeTogether.busy }
            container.roomSession.active && roomLive.detail != null -> RoomSongRequest(::requestSong) { it in roomPending }
            else -> null
        }
        val playerDrag = remember(playerExpansion, scope) { PlayerSheetDragController(playerExpansion, scope) }
        SideEffect {
            playerDrag.onOpen = { navigateTo(PLAYER) }
            playerDrag.onClose = ::navigateBack
            playerDrag.onSettled = { playerSheetMotion = PlayerSheetMotion.NONE }
            playerDrag.distance = { ((playerOrigin?.bounds?.top ?: navigationBounds?.height ?: 1f) - (navigationBounds?.top ?: 0f)).coerceAtLeast(1f) }
            playerDrag.flingThreshold = with(density) { 600.dp.toPx() }
        }
        val predictiveBack = settings.predictiveBack && Build.VERSION.SDK_INT >= 34
        val labels = listOf("首页", "发现", "我的", "设置")
        val icons = listOf(MusicIcons.Home, MusicIcons.Star, MusicIcons.Account, MusicIcons.Settings)
        val selectedIcons = listOf(MusicIcons.HomeFilled, MusicIcons.StarFilled, MusicIcons.AccountFilled, MusicIcons.SettingsFilled)
        fun selectTab(index: Int) {
            if (selected == index) return
            cancelPendingRoamingStart()
            when {
                selected == HOME_TAB && index == ME_TAB && account.account != null -> avatarFlight.beginFromHome()
                selected == ME_TAB && index == HOME_TAB && account.account != null -> avatarFlight.beginFromProfile()
                else -> avatarFlight.cancel()
            }
            selected = index
        }
        fun switchRootTab(index: Int) {
            if (miniQueueOpen) miniQueueOpen = false
            if (backStack.size > 1) {
                searchFocus = false
                searchFocusManager.clearFocus()
                searchKeyboard?.hide()
                resetToRoot()
            }
            selectTab(index)
        }
        androidx.activity.compose.BackHandler(enabled = backStack.size == 1 && (selected == SETTINGS_TAB || selected == ME_TAB) && !announcementVisible) {
            selectTab(HOME_TAB)
        }

        val dialogBackdrop = rememberMusicDialogBackdrop()
        val panelMaterialBlur = io.github.currencortex.music.ui.component.nativeui.rememberCouiPopupMaterialBlur(dialogBackdrop)
        CompositionLocalProvider(
            LocalMusicDialogBackdrop provides dialogBackdrop,
            LocalPanelMaterialBlur provides panelMaterialBlur,
        ) {
        io.github.suqi8.coui.kmp.basic.Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = COUITheme.colorScheme.background,
            // The floating dock and mini player sit at the bottom, so snackbars ride above them.
            snackbarHost = {
                io.github.currencortex.music.ui.component.MusicSnackbarHost(musicSnackbar,
                    Modifier.navigationBarsPadding().padding(bottom = snackbarClearance))
            }) {
        CompositionLocalProvider(LocalSongMenu provides { songMenu = it },
            LocalMultiSelectChrome provides multiSelectChrome,
            io.github.currencortex.music.ui.component.LocalMusicSnackbar provides musicSnackbar,
            LocalSongDownload provides { song -> downloadSongJson = io.github.currencortex.music.core.network.ApiJson.encodeToString(Song.serializer(), song) },
            LocalRoomSongRequest provides roomRequest,
            LocalPlayerSheetDrag provides playerDrag, LocalPlayerArtworkRotation provides artworkRotation,
            LocalPlayerSheetText provides artworkTransition.text, LocalPlayerSheetControls provides artworkTransition.controls,
            LocalMiniQueueTransition provides miniQueueTransition,
            LocalCurrentSongLocateRequests provides currentSongLocateRequests,
            LocalRecordFlightTarget provides { miniArtworkOrigin?.invoke()?.bounds }) {
        BoxWithConstraints(Modifier.fillMaxSize().musicDialogBackdropSource().testTag("music_window")
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.isCtrlPressed && event.key == Key.F -> {
                        if (!playerPresented && !searchOpen && !miniQueueOpen) {
                            navigateTo(SEARCH)
                            true
                        } else false
                    }
                    event.isCtrlPressed && event.key in setOf(Key.One, Key.Two, Key.Three, Key.Four) -> {
                        val targetTab = when (event.key) {
                            Key.One -> HOME_TAB
                            Key.Two -> DISCOVER_TAB
                            Key.Three -> ME_TAB
                            else -> SETTINGS_TAB
                        }
                        switchRootTab(targetTab)
                        true
                    }
                    event.isCtrlPressed && event.key == Key.DirectionLeft -> {
                        val playback = container.playerController.state.value
                        if (playback.canControlPlayback && currentSong != null) {
                            container.playerController.previous(playback.showPause)
                            true
                        } else false
                    }
                    event.isCtrlPressed && event.key == Key.DirectionRight -> {
                        val playback = container.playerController.state.value
                        if (playback.canControlPlayback && currentSong != null) {
                            container.playerController.next(playback.showPause)
                            true
                        } else false
                    }
                    event.isCtrlPressed && event.key == Key.P -> {
                        if (playerOpen) {
                            navigateBack()
                            true
                        } else if (miniRetainedAvailable && !hideMiniForMultiSelect) {
                            if (currentSong?.video == true) navigateLibrary("lib/video") else navigateTo(PLAYER)
                            true
                        } else false
                    }
                    event.isCtrlPressed && event.key == Key.Q -> {
                        if (!playerPresented && miniRetainedAvailable && !hideMiniForMultiSelect) {
                            miniQueueOpen = !miniQueueOpen
                            true
                        } else false
                    }
                    event.isAltPressed && event.key == Key.DirectionLeft -> {
                        when {
                            miniQueueOpen -> { miniQueueOpen = false; true }
                            !playerPresented && multiSelectChrome.dispatchBack() -> true
                            backStack.size > 1 -> { navigateBack(); true }
                            else -> false
                        }
                    }
                    else -> false
                }
            }
            .onGloballyPositioned { navigationBounds = it.boundsInRoot() }) {
        val windowLayout = remember(maxWidth, maxHeight) { MusicWindowLayout(maxWidth, maxHeight) }
        val wideLayout = windowLayout.isWide
        val rootWide = rootPage && wideLayout
        val wideFullScreenRoute = sceneStack.last() in setOf("lib/video", "appearance-font") ||
            ((settings.playlistRecordShelf || settings.playlistDepthRibbon) && supportsPlaylistOverlay(sceneStack.last()))
        val sideRailAvatarDocked = wideLayout && !wideFullScreenRoute
        val railPaddingEnd = if (windowLayout.compactSideRail) 10.dp else 12.dp
        val railPaddingVertical = if (windowLayout.compactSideRail) 8.dp else 12.dp
        val sideNavSpace = if (windowLayout.compactSideRail) SideNavigationSpaceCompact else SideNavigationSpace
        // The IME hides the dock separately. Keep its placement stable during keyboard animations.
        val railInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val railHeight = if (wideLayout && !wideFullScreenRoute) with(density) {
            (constraints.maxHeight - railInsets.getTop(this) - railInsets.getBottom(this) -
                2 * railPaddingVertical.roundToPx()).toDp()
        } else 0.dp
        val sideRailPlatformDocked = !windowLayout.compactSideRail && railHeight >= 460.dp
        val miniDockedInSideRail = railHeight >= SideMiniDockedMinHeight
        val openPlayerFromHeader: () -> Unit = {
            if (currentSong?.video == true) navigateLibrary("lib/video") else navigateTo(PLAYER)
        }
        CompositionLocalProvider(
            LocalMusicWindowLayout provides windowLayout,
            LocalSideRailAvatarDocked provides sideRailAvatarDocked,
            LocalSideRailPlatformDocked provides sideRailPlatformDocked,
            LocalWideHeaderLyrics provides if (sideRailAvatarDocked) {
                {
                    WideHeaderLyricsPill(
                        vm = playerVm,
                        onOpen = openPlayerFromHeader,
                        active = !playerPresented && !miniQueueOpen,
                    )
                }
            } else null,
        ) {
        val showSideRail = wideLayout && !playerPresented && !keyboardOpen && !wideFullScreenRoute
        val renderSideRail = wideLayout && !keyboardOpen && !wideFullScreenRoute && (!playerPresented || playerExpansion.value < 0.995f)
        val showRootNavigation = rootPage && !playerPresented && (!hideDockForChat || wideLayout)
        val embyDock = embyNavigation.takeIf { backStack.lastOrNull { it != PLAYER.toString() } == "emby" }
        val hasEmbyDock = embyDock != null
        val dockSelected = embyDock?.selected ?: selected
        val dockLabels = if (hasEmbyDock) io.github.currencortex.music.feature.emby.EmbyNavigation.labels else labels
        val dockIcons = if (hasEmbyDock) io.github.currencortex.music.feature.emby.EmbyNavigation.icons else icons
        val dockSelectedIcons = if (hasEmbyDock) io.github.currencortex.music.feature.emby.EmbyNavigation.selectedIcons else selectedIcons
        val dockSelect: (Int) -> Unit = embyDock?.onSelect ?: ::selectTab
        val sideRailSelect: (Int) -> Unit = embyDock?.onSelect ?: ::switchRootTab
        val dockPage = if (hasEmbyDock) 100 + dockSelected else selected * 4 + if (selected == DISCOVER_TAB) discoverPager.targetPage else 0
        val dockScroll = rememberRootDockScrollBehavior(dockPage, miniRetainedAvailable,
            enabled = (rootPage || hasEmbyDock) && !hideDockForChat && !playerPresented && !miniQueueOpen && miniAvailable && !wideLayout)
        val dockCollapsed = miniRetainedAvailable && !wideLayout && dockScroll.collapsed
        // Reserve page space once. Animate only the overlay's GPU translation, never the page height.
        val miniRoot = backStack.lastOrNull { it != PLAYER.toString() } == ROOT.toString()
        val navigationSpace = if ((miniRoot || hasEmbyDock) && !wideLayout && !keyboardOpen && !dockCollapsed) 92.dp else 0.dp
        val miniLift = animateDpAsState(navigationSpace, tween(if (settings.floatingBar) 180 else 320), label = "mini player lift")
        // The dock is one surface: 64dp mini row, 58dp of tabs and its own 12dp bottom padding.
        // Otherwise the tabs keep 92dp and the mini player stacks on top of them. Measured
        // heights, not a fixed 92dp, so a snackbar never covers the playback controls.
        val dockExpanded = (miniRoot || hasEmbyDock) && !keyboardOpen && !dockCollapsed
        val tabsShown = !keyboardOpen && !dockCollapsed && !wideLayout &&
            (showRootNavigation || hasEmbyDock && !playerPresented)
        val snackbarSpace = if (hideMiniForMultiSelect)
            multiSelectChrome.activeBottomBarHeight + 12.dp
        else if (settings.floatingBar && !wideLayout)
            (if (miniRetainedAvailable) 64.dp else 0.dp) + (if (dockExpanded) 58.dp else 0.dp) + 12.dp
        else if (miniDockedInSideRail) 12.dp
        else (if (miniAvailable) miniHeight else 0.dp) + (if (tabsShown) 92.dp else 0.dp)
        SideEffect { snackbarClearance = snackbarSpace }
        // A scene's insets must not depend on which route is currently on top. Predictive back
        // renders both scenes before committing; changing the shared viewport makes them jump.
        val rootFloating = (settings.floatingBar || wideLayout) && !keyboardOpen
        val rootTabSpace = if (!wideLayout && !keyboardOpen && !settings.floatingBar) 92.dp else 0.dp
        val ribbonEnabled = androidx.compose.runtime.rememberUpdatedState(settings.playlistDepthRibbon || settings.playlistRecordShelf)
        val availableMini = androidx.compose.runtime.rememberUpdatedState(miniAvailable)
        val multiSelectHidesMini = androidx.compose.runtime.rememberUpdatedState(hideMiniForMultiSelect)
        val pageStack = remember(sceneStack) {
            sceneStack.mapIndexed { position, route -> MusicPageKey(route, position) as NavKey }.toMutableStateList()
        }
        var poster by remember { mutableStateOf<PosterOrigin?>(null) }
        val previousRoute = remember { arrayOf(sceneStack.last()) }
        // Freeze the transition for this stack change, even if the source is disposed during pop.
        val transitionOrigin = remember(sceneStack) {
            poster?.takeIf { (sceneStack.last() == it.route && previousRoute[0] == it.parent) ||
                (previousRoute[0] == it.route && sceneStack.last() == it.parent) }
        }
        SideEffect { previousRoute[0] = sceneStack.last() }
        val pageMotion = remember(transitionOrigin) {
            transitionOrigin?.let { posterTransition(it.bounds) } ?: NavTransitions.COUIDefault
        }
        var pageTransitionRunning by remember { mutableStateOf(false) }
        LaunchedEffect(pageStack.toList()) {
            pageTransitionRunning = true
            kotlinx.coroutines.delay(if (transitionOrigin != null) PosterMotionMillis.toLong() else 450L)
            pageTransitionRunning = false
            if (poster?.route !in sceneStack) poster = null
        }
        LaunchedEffect(backStack, pageTransitionRunning) {
            if (!pageTransitionRunning) linkedPostViews.retain(backStack.toSet())
        }
        val currentPagePosition = (pageStack.lastOrNull() as? MusicPageKey)?.position ?: 0
        val pageBackEnabled = shouldEnablePageBackDispatcher(
            predictiveBack = predictiveBack,
            playerPresented = playerPresented,
            multiSelectActive = multiSelectChrome.hasBackHandler,
        )
        val pageBackOwner = rememberNavigationEventDispatcherOwner(enabled = pageBackEnabled)
        // Synchronize immediately on composition commit so entering/exiting multi-select never
        // leaves a frame where NavDisplay's predictive-back handler can start a doomed seek.
        SideEffect {
            pageBackOwner.navigationEventDispatcher.isEnabled = pageBackEnabled
        }
        val overlayBackOwner = checkNotNull(LocalNavigationEventDispatcherOwner.current)
        val pageContent: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().then(if (launchBrand.active || launchPreview != null || playerPresented || miniQueueOpen || updateDialogVisible) Modifier.semantics { hideFromAccessibility() } else Modifier)) {
        Column(Modifier.fillMaxSize().then(if (searchCoversScene) Modifier else Modifier.imePadding())) {
        val pages = buildMap<String, @Composable () -> Unit> {
                fun entry(route: String, content: @Composable () -> Unit) {
                    put(route, content)
                }
                entry(ROOT.toString()) {
                    val rootBackgroundFile = remember(settings.rootBackground) { container.rootBackgrounds.file(settings.rootBackground) }
                    val rootBackdrop = if (rootBackgroundFile != null && Build.VERSION.SDK_INT >= 33 &&
                        LocalView.current.isHardwareAccelerated && isRuntimeShaderSupported()
                    ) {
                        rememberLayerBackdrop()
                    } else null
                    Box(Modifier.fillMaxSize()) {
                    if (rootBackgroundFile != null) {
                        RootPageBackground(
                            file = rootBackgroundFile,
                            blurPercent = settings.rootBackgroundBlur,
                            dark = io.github.currencortex.music.ui.theme.isInDarkTheme(),
                            surfaceColor = COUITheme.colorScheme.background,
                            modifier = Modifier.fillMaxSize().then(
                                if (rootBackdrop != null) Modifier.layerBackdrop(rootBackdrop) else Modifier,
                            ),
                        )
                    }
                    CompositionLocalProvider(
                        LocalRootBackgroundActive provides (rootBackgroundFile != null),
                        LocalRootBackgroundBackdrop provides rootBackdrop,
                    ) {
                    Box(Modifier.fillMaxSize()
                        .then(if (wideLayout) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier)
                        .padding(end = if (wideLayout) sideNavSpace else 0.dp,
                        bottom = if (rootFloating || hideMiniForMultiSelect) 0.dp else rootTabSpace + resolveMiniBottomInset(
                            miniAvailable = miniAvailable,
                            hideMiniForMultiSelect = hideMiniForMultiSelect,
                            miniDockedInSideRail = miniDockedInSideRail,
                            miniHeight = miniHeight,
                        ))) {
                        val scrollBottom = if (hideMiniForMultiSelect) 0.dp
                        else if (rootFloating)
                            (if (wideLayout) 0.dp else 92.dp) + resolveMiniBottomInset(
                                miniAvailable = miniAvailable,
                                hideMiniForMultiSelect = hideMiniForMultiSelect,
                                miniDockedInSideRail = miniDockedInSideRail,
                                miniHeight = miniHeight,
                            ) else 0.dp
                        val composerBottom = (scrollBottom - if (rootFloating && miniAvailable && settings.floatingBar && !wideLayout)
                            UnifiedMiniScrollClearance else 0.dp).coerceAtLeast(0.dp)
                        CompositionLocalProvider(LocalMusicBottomInset provides scrollBottom,
                            LocalMusicComposerBottomInset provides composerBottom) {
                        Box(Modifier.fillMaxSize().nestedScroll(dockScroll)
                            .then(if (searchPresented) Modifier.semantics { hideFromAccessibility() } else Modifier)) {
                        RootTabTransition(selected, tabsState, onSelected = ::selectTab) { tab ->
                            // Each main page owns its floating header and status inset. The alternate library keeps its own layout.
                            Box(Modifier.fillMaxSize().then(if (tab == HOME_TAB && navidromeAccount.configured && navidromeAccount.home)
                                Modifier.statusBarsPadding() else Modifier)) {
                            when (tab) {
                                HOME_TAB -> if (bilibiliSelected)
                                    io.github.currencortex.music.feature.bilibili.BilibiliHomeScreen(
                                        container = container,
                                        libraryVm = libraryVm,
                                        play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        searchQuery = searchQuery,
                                        hideSearch = searchPresented,
                                        onSearch = { navigateTo(SEARCH) },
                                        onSearchBounds = { searchBounds = it },
                                        onSearchSubmit = {
                                            navigateTo(SEARCH)
                                            val query = searchVm.state.value.query
                                            if (query.isNotBlank()) { searchVm.search(query); searchFocus = false }
                                        },
                                        onProfile = { selectTab(ME_TAB) },
                                        navigate = ::navigateLibrary,
                                    )
                                else if (qishuiSelected)
                                    io.github.currencortex.music.feature.qishui.QishuiHomeScreen(
                                        container = container,
                                        libraryVm = libraryVm,
                                        onSearch = { navigateTo(SEARCH) },
                                        onProfile = { _, _ -> selectTab(ME_TAB) },
                                        navigate = ::navigateLibrary,
                                        play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        profile = myProfile.profile?.user,
                                        onSearchBounds = { searchBounds = it },
                                        hideSearch = searchPresented,
                                        searchQuery = searchQuery,
                                        onSearchSubmit = {
                                            navigateTo(SEARCH)
                                            val query = searchVm.state.value.query
                                            if (query.isNotBlank()) { searchVm.search(query); searchFocus = false }
                                        })
                                else if (kugouSelected)
                                    io.github.currencortex.music.feature.kugou.KugouHomeScreen(
                                        container = container,
                                        libraryVm = libraryVm,
                                        onSearch = { navigateTo(SEARCH) },
                                        onProfile = { _, _ -> selectTab(ME_TAB) },
                                        navigate = ::navigateLibrary,
                                        play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        profile = myProfile.profile?.user,
                                        onSearchBounds = { searchBounds = it },
                                        hideSearch = searchPresented,
                                        searchQuery = searchQuery,
                                        onSearchSubmit = {
                                            navigateTo(SEARCH)
                                            val query = searchVm.state.value.query
                                            if (query.isNotBlank()) { searchVm.search(query); searchFocus = false }
                                        })
                                else if (qqSelected)
                                    io.github.currencortex.music.feature.qqmusic.QqMusicHomeScreen(
                                        libraryVm = libraryVm,
                                        onSearch = { navigateTo(SEARCH) },
                                        onProfile = { _, _ -> selectTab(ME_TAB) },
                                        navigate = ::navigateLibrary,
                                        play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        profile = myProfile.profile?.user,
                                        onSearchBounds = { searchBounds = it },
                                        hideSearch = searchPresented,
                                        searchQuery = searchQuery,
                                        onSearchSubmit = {
                                            navigateTo(SEARCH)
                                            val query = searchVm.state.value.query
                                            if (query.isNotBlank()) { searchVm.search(query); searchFocus = false }
                                        })
                                else if (navidromeAccount.configured && navidromeAccount.home)
                                    io.github.currencortex.music.feature.navidrome.NavidromeScreen(navidromeVm, libraryVm, ::navigateLibrary,
                                        { songs, index -> playWithPermission { container.playerController.playList(songs, index) } }, root = true)
                                else MusicHomeScreen(libraryVm, onSearch = { navigateTo(SEARCH) }, onProfile = { _, _ -> selectTab(ME_TAB) },
                                    navigate = ::navigateLibrary, play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                    profile = myProfile.profile?.user, onSearchBounds = { searchBounds = it }, hideSearch = searchPresented,
                                    searchQuery = searchQuery, onSearchSubmit = {
                                        navigateTo(SEARCH)
                                        val query = searchVm.state.value.query
                                        if (query.isNotBlank()) { searchVm.search(query); searchFocus = false }
                                    })
                                DISCOVER_TAB -> CompositionLocalProvider(
                                    LocalMusicBottomInset provides if (discoverPager.targetPage == 3) 0.dp else scrollBottom,
                                    LocalMusicComposerBottomInset provides if (discoverPager.targetPage == 3) 0.dp else composerBottom) {
                                    if (qishuiSelected) DiscoverScreen(discoverVm, discoverPager, ::navigateLibrary,
                                        musicPage = {
                                            io.github.currencortex.music.feature.qishui.QishuiDiscoverMusicPage(container, ::navigateLibrary)
                                        })
                                    else if (bilibiliSelected) DiscoverScreen(discoverVm, discoverPager, ::navigateLibrary,
                                        musicPage = { io.github.currencortex.music.feature.bilibili.BilibiliDiscoverMusicPage(container, ::navigateLibrary, { navigateTo(SEARCH) }) })
                                    else if (kugouSelected) DiscoverScreen(discoverVm, discoverPager, ::navigateLibrary,
                                        musicPage = {
                                            io.github.currencortex.music.feature.kugou.KugouDiscoverMusicPage(container, ::navigateLibrary)
                                        })
                                    else if (qqSelected) DiscoverScreen(discoverVm, discoverPager, ::navigateLibrary,
                                        musicPage = {
                                            io.github.currencortex.music.feature.qqmusic.QqMusicDiscoverMusicPage(container, ::navigateLibrary)
                                        })
                                    else DiscoverScreen(discoverVm, discoverPager, ::navigateLibrary)
                                }
                                ME_TAB -> if (bilibiliSelected)
                                    io.github.currencortex.music.feature.profile.BilibiliMeScreen(container, ::navigateLibrary,
                                        { selectTab(SETTINGS_TAB) })
                                else if (qishuiSelected)
                                    MeScreen(profileVm, authVm, ::navigateLibrary, { selectTab(SETTINGS_TAB) },
                                        play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        platform = io.github.currencortex.music.data.settings.MusicPlatform.QISHUI)
                                else if (kugouSelected)
                                    MeScreen(profileVm, authVm, ::navigateLibrary, { selectTab(SETTINGS_TAB) },
                                        play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        platform = io.github.currencortex.music.data.settings.MusicPlatform.KUGOU)
                                else if (qqSelected)
                                    MeScreen(profileVm, authVm, ::navigateLibrary, { selectTab(SETTINGS_TAB) },
                                        play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        platform = io.github.currencortex.music.data.settings.MusicPlatform.QQ_MUSIC)
                                else MeScreen(profileVm, authVm, ::navigateLibrary, { selectTab(SETTINGS_TAB) },
                                    play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } })
                                SETTINGS_TAB -> if (windowLayout.isExpanded) {
                                    var activeSettingsPane by rememberSaveable { mutableStateOf("appearance") }
                                    val resolvedPane = if (activeSettingsPane == "developer_options" && !settings.developerMode) "appearance" else activeSettingsPane
                                    androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().testTag("settings_split_view")) {
                                        Box(Modifier.width(windowLayout.masterPaneWidth).fillMaxHeight()) {
                                            SettingsScreen(
                                                onAppearance = { activeSettingsPane = "appearance" },
                                                onNetwork = { activeSettingsPane = "network" },
                                                onLogs = { showLogs = true },
                                                onAbout = { activeSettingsPane = "about" },
                                                onUpdates = openUpdates,
                                                onDesktopLyrics = { activeSettingsPane = "desktop_lyrics" },
                                                onAudioOutput = { activeSettingsPane = "audio_output" },
                                                onPlayback = { activeSettingsPane = "playback" },
                                                onEffects = { activeSettingsPane = "effects" },
                                                updateTransfer = updateTransferState,
                                                onSupport = { activeSettingsPane = "support" },
                                                onFeedback = { activeSettingsPane = "feedback" },
                                                accountName = settingsAccountName,
                                                accountAvatarUrl = settingsAvatarUrl,
                                                onAccount = { activeSettingsPane = "account" },
                                                onCommentBlocks = { activeSettingsPane = "comment_blocks" },
                                                developerMode = settings.developerMode,
                                                onDeveloperOptions = { activeSettingsPane = "developer_options" },
                                                selectedKey = resolvedPane,
                                            )
                                        }
                                        Box(Modifier.width(0.5.dp).fillMaxHeight().background(COUITheme.colorScheme.divider.copy(alpha = 0.55f)))
                                        Box(Modifier.weight(1f).fillMaxHeight().testTag("settings_detail_pane")) {
                                            CompositionLocalProvider(LocalInSplitDetailPane provides true) {
                                                androidx.compose.animation.Crossfade(
                                                    targetState = resolvedPane,
                                                    animationSpec = tween(180),
                                                    label = "settings split detail",
                                                ) { pane ->
                                                    when (pane) {
                                                        "appearance" -> AppearanceScreen(
                                                            settingsVm,
                                                            onBack = {},
                                                            onOpenScale = { showScale = true },
                                                            onOpenFont = { navigateLibrary("appearance-font") },
                                                            onPreviewLaunch = {
                                                                if (settings.launchStyle != io.github.currencortex.music.data.settings.LaunchStyle.NONE)
                                                                    launchPreview = settings.launchStyle
                                                            },
                                                        )
                                                        "desktop_lyrics" -> io.github.currencortex.music.feature.lyrics.desktop.DesktopLyricsSettingsScreen(container)
                                                        "playback" -> io.github.currencortex.music.feature.settings.PlaybackSettingsScreen(musicSettingsVm)
                                                        "network" -> MusicSettingsScreen(
                                                            musicSettingsVm,
                                                            onNavidrome = { navigateLibrary("navidrome") },
                                                            onEmby = { navigateLibrary("emby") },
                                                            onLogin = { authVm.begin(); navigateLibrary("user/login") },
                                                        )
                                                        "effects" -> {
                                                            val effectsVm: io.github.currencortex.music.feature.settings.SoundEffectsViewModel = viewModel(
                                                                key = "split-effects",
                                                                factory = viewModelFactory { io.github.currencortex.music.feature.settings.SoundEffectsViewModel(container) },
                                                            )
                                                            io.github.currencortex.music.feature.settings.SoundEffectsScreen(effectsVm, {}, { navigateLibrary("sound-equalizer") })
                                                        }
                                                        "audio_output" -> io.github.currencortex.music.feature.settings.AudioOutputScreen(container)
                                                        "comment_blocks" -> io.github.currencortex.music.feature.settings.CommentBlocksScreen(container)
                                                        "feedback" -> {
                                                            val owner = remember(account.account?.id, sessionRevision) { feedbackVm.owner() }
                                                            FeedbackScreen(feedbackVm, owner, container.logger, {},
                                                                onLogin = { authVm.begin(); navigateLibrary("user/login") })
                                                        }
                                                        "support" -> SupportScreen(onBack = {}, onOfficialDonation = { navigateLibrary(SupportConfig.donationRoute) })
                                                        "about" -> {
                                                            val storageVm: StorageViewModel = viewModel(
                                                                key = "split-about-storage",
                                                                factory = viewModelFactory { StorageViewModel(container) },
                                                            )
                                                            AboutScreen(
                                                                onBack = {}, enableBlur = settings.blur,
                                                                storageVm = storageVm, onStorage = { navigateTo(STORAGE) },
                                                                onOpenDocument = { navigateTo(it.route()) },
                                                                onOpenMember = { member, group -> memberFocus = MemberFocus(member, group) },
                                                                onSupport = { activeSettingsPane = "support" },
                                                                updateState = updateState, onCheckUpdates = { origin -> openUpdates(origin) },
                                                                accountName = account.account?.username?.trim()?.takeIf { it.isNotBlank() },
                                                                developerMode = settings.developerMode,
                                                                onDeveloperModeUnlocked = { settingsVm.edit { it.copy(developerMode = true) } },
                                                            )
                                                        }
                                                        "account" -> io.github.currencortex.music.feature.profile.AccountHubScreen(
                                                            container,
                                                            { target ->
                                                                if (target == "user/login") authVm.begin()
                                                                navigateLibrary(target)
                                                            },
                                                            onBack = {},
                                                        )
                                                        "developer_options" -> io.github.currencortex.music.feature.settings.DeveloperOptionsScreen(settingsVm, {})
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else SettingsScreen(
                                    onAppearance = { navigateTo(APPEARANCE) }, onNetwork = { navigateTo(NETWORK) },
                                    onLogs = { showLogs = true }, onAbout = { navigateTo(ABOUT) }, onUpdates = openUpdates,
                                    onDesktopLyrics = { navigateLibrary("desktop-lyrics") }, onAudioOutput = { navigateLibrary("audio-output") },
                                    onPlayback = { navigateLibrary("playback-settings") }, onEffects = { navigateTo(EQUALIZER) },
                                    updateTransfer = updateTransferState,
                                    onSupport = { navigateLibrary(SupportConfig.route) },
                                    onFeedback = { navigateLibrary(FEEDBACK_ROUTE) },
                                    accountName = settingsAccountName, accountAvatarUrl = settingsAvatarUrl,
                                    onAccount = { navigateLibrary("user/account") },
                            onCommentBlocks = { navigateLibrary("comment-blocks") },
                                    developerMode = settings.developerMode,
                                    onDeveloperOptions = { navigateTo(DEVELOPER_OPTIONS) })
                            }
                            }
                        }
                        }
                    }
                    }
                    }
                    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides overlayBackOwner) {
                    io.github.currencortex.music.feature.search.SearchSheetHost(searchOpen, searchSheet, predictiveBack,
                        backEnabled = shouldEnableSearchSheetBack(
                            topRouteIsSearch = backStack.last() == SEARCH.toString(),
                            playerPresented = playerPresented,
                            overlayBlocking = songMenu != null || miniQueueOpen || libraryDialogSong != null,
                            multiSelectActive = multiSelectChrome.hasBackHandler,
                        ),
                        onBack = ::navigateBack) {
                        val searchNavBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        CompositionLocalProvider(
                            LocalMusicBottomInset provides resolveSearchSheetBottomInset(
                                miniAvailable = miniAvailable,
                                hideMiniForMultiSelect = hideMiniForMultiSelect,
                                miniDockedInSideRail = miniDockedInSideRail,
                                miniHeight = miniHeight,
                                navigationBarBottom = searchNavBottom,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().then(
                                if (wideLayout) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                    .padding(end = sideNavSpace) else Modifier
                            )) {
                            SearchScreen(searchVm, container.playerController,
                                quickActions = { song, showLike, playNext ->
                                    io.github.currencortex.music.feature.search.SearchResultLibraryActions(libraryVm, song, showLike, playNext)
                                },
                                onQueuedNext = { song, from ->
                                    if (showMini) queueCoverFlights.launch(song.cover, from, miniQueueBounds?.invoke())
                                },
                                onResults = { songs -> libraryVm.refreshSearchLikes(songs) },
                                onPlayAll = { songs -> playWithPermission { container.playerController.playList(songs, 0) } },
                                actions = { LibrarySongActions(libraryVm, it, ::navigateLibrary) }, navigate = ::navigateLibrary,
                                onBack = ::navigateBack, sheet = searchSheet, autoFocus = searchFocus, onFocused = { searchFocus = false },
                                recommendations = if (qqSelected || kugouSelected || qishuiSelected || bilibiliSelected) emptyList() else libraryHome.daily + libraryHome.forYou,
                                recent = if (qqSelected || kugouSelected || qishuiSelected || bilibiliSelected) emptyList() else libraryHome.recent,
                                qqMusic = qqSelected,
                                kugouMusic = kugouSelected,
                                qishuiMusic = qishuiSelected,
                                bilibiliMusic = bilibiliSelected,
                                onPlay = { song -> playWithPermission { container.playerController.playSong(song) } })
                            }
                        }
                    }
                    }
                    }
                }
                entry(SETTINGS.toString()) {
                    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                        SettingsScreen(
                            onAppearance = { navigateTo(APPEARANCE) }, onNetwork = { navigateTo(NETWORK) },
                            onLogs = { showLogs = true }, onAbout = { navigateTo(ABOUT) }, onUpdates = openUpdates,
                            onDesktopLyrics = { navigateLibrary("desktop-lyrics") }, onAudioOutput = { navigateLibrary("audio-output") },
                            onPlayback = { navigateLibrary("playback-settings") }, onEffects = { navigateTo(EQUALIZER) },
                            updateTransfer = updateTransferState, onBack = ::navigateBack,
                            onSupport = { navigateLibrary(SupportConfig.route) },
                            onFeedback = { navigateLibrary(FEEDBACK_ROUTE) },
                            accountName = settingsAccountName, accountAvatarUrl = settingsAvatarUrl,
                            onAccount = { navigateLibrary("user/account") },
                            onCommentBlocks = { navigateLibrary("comment-blocks") },
                            developerMode = settings.developerMode,
                            onDeveloperOptions = { navigateTo(DEVELOPER_OPTIONS) })
                    }
                }
                entry(DEVELOPER_OPTIONS.toString()) {
                    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                        io.github.currencortex.music.feature.settings.DeveloperOptionsScreen(settingsVm, ::navigateBack)
                    }
                }
                entry(NETWORK.toString()) {
                    MusicSettingsScreen(musicSettingsVm, onNavidrome = { navigateLibrary("navidrome") },
                        onEmby = { navigateLibrary("emby") }, onLogin = { authVm.begin(); navigateLibrary("user/login") })
                }
                entry("comment-blocks") { io.github.currencortex.music.feature.settings.CommentBlocksScreen(container) }
                entry("playback-settings") { io.github.currencortex.music.feature.settings.PlaybackSettingsScreen(musicSettingsVm) }
                entry("audio-output") { io.github.currencortex.music.feature.settings.AudioOutputScreen(container) }
                entry("desktop-lyrics") { io.github.currencortex.music.feature.lyrics.desktop.DesktopLyricsSettingsScreen(container) }
                entry("emby") {
                    val vm: io.github.currencortex.music.feature.emby.EmbyViewModel = viewModel(factory = viewModelFactory {
                        io.github.currencortex.music.feature.emby.EmbyViewModel(container)
                    })
                    Box(Modifier.fillMaxSize().nestedScroll(dockScroll)) {
                        io.github.currencortex.music.feature.emby.EmbyScreen(vm,
                            { songs, index -> playWithPermission { container.playerController.playList(songs, index) } }, ::navigateBack,
                            onNavigationChange = { embyNavigation = it })
                    }
                }
                entry("navidrome") {
                    io.github.currencortex.music.feature.navidrome.NavidromeScreen(navidromeVm, libraryVm, ::navigateLibrary,
                        { songs, index -> playWithPermission { container.playerController.playList(songs, index) } }, onBack = ::navigateBack)
                }
                entry(EQUALIZER.toString()) {
                    val vm: io.github.currencortex.music.feature.settings.SoundEffectsViewModel = viewModel(factory = viewModelFactory {
                        io.github.currencortex.music.feature.settings.SoundEffectsViewModel(container)
                    })
                    io.github.currencortex.music.feature.settings.SoundEffectsScreen(vm, ::navigateBack, { navigateLibrary("sound-equalizer") })
                }
                entry("sound-equalizer") {
                    val vm: io.github.currencortex.music.feature.settings.EqualizerViewModel = viewModel(factory = viewModelFactory {
                        io.github.currencortex.music.feature.settings.EqualizerViewModel(container)
                    })
                    io.github.currencortex.music.feature.settings.EqualizerScreen(vm)
                }
                entry(STORAGE.toString()) {
                    val vm: StorageViewModel = viewModel(key = "storage", factory = viewModelFactory { StorageViewModel(container) })
                    StorageScreen(vm)
                }
                entry("room/search") {
                    val roomSearchNavBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    CompositionLocalProvider(LocalMusicBottomInset provides (LocalMusicBottomInset.current + roomSearchNavBottom)) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))) {
                            SearchScreen(searchVm, container.playerController, actions = { LibrarySongActions(libraryVm, it, ::navigateLibrary) },
                                navigate = ::navigateLibrary,
                                roomName = if (nativeTogether.active) "网易云双人一起听" else roomLive.detail?.room?.name.orEmpty(),
                                onBack = ::navigateBack, onPlay = ::requestSong)
                        }
                    }
                }
                entry("room/list") {
                    val vm: RoomViewModel = viewModel(factory = viewModelFactory { RoomViewModel(container) })
                    RoomScreen(vm, ::navigateBack, { navigateLibrary("room/search") }, { navigateTo(PLAYER) }, { roomDialogOpen = it },
                        onBinding = { navigateLibrary("user/binding") })
                }
                entry("room/invitation") {
                    key(listenInvitationId) {
                        io.github.currencortex.music.ui.component.nativeui.SettingsUiScope {
                            io.github.currencortex.music.feature.room.NeteaseListenTogetherScreen(container,
                                onBack = ::navigateBack, onSearch = { navigateLibrary("room/search") },
                                onPlayer = { navigateTo(PLAYER) }, onBinding = { navigateLibrary("user/binding") },
                                onDialogActive = { roomDialogOpen = it }, initialInvitation = listenInvitationUrl)
                        }
                    }
                }
                entry(APPEARANCE.toString()) {
                    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                        AppearanceScreen(settingsVm, onBack = ::navigateBack, onOpenScale = { showScale = true },
                            onOpenFont = { navigateLibrary("appearance-font") },
                            onPreviewLaunch = {
                                if (settings.launchStyle != io.github.currencortex.music.data.settings.LaunchStyle.NONE)
                                    launchPreview = settings.launchStyle
                            })
                    }
                }
                entry("appearance-font") {
                    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                        FontSettingsScreen(settingsVm, onBack = ::navigateBack)
                    }
                }
                entry(ABOUT.toString()) {
                    val storageVm: StorageViewModel = viewModel(key = "about-storage", factory = viewModelFactory {
                        StorageViewModel(container)
                    })
                    AboutScreen(onBack = ::navigateBack, enableBlur = settings.blur,
                        storageVm = storageVm, onStorage = { navigateTo(STORAGE) },
                        onOpenDocument = { navigateTo(it.route()) },
                        onOpenMember = { member, group -> memberFocus = MemberFocus(member, group) },
                        onSupport = { navigateLibrary(SupportConfig.route) },
                        updateState = updateState, onCheckUpdates = { origin -> openUpdates(origin) },
                        accountName = account.account?.username?.trim()?.takeIf { it.isNotBlank() },
                        developerMode = settings.developerMode,
                        onDeveloperModeUnlocked = { settingsVm.edit { it.copy(developerMode = true) } })
                }
                entry(FEEDBACK_ROUTE) {
                    val owner = remember(account.account?.id, sessionRevision) { feedbackVm.owner() }
                    FeedbackScreen(feedbackVm, owner, container.logger, ::navigateBack, backOverride = feedbackBackOverride,
                        onLogin = { authVm.begin(); navigateLibrary("user/login") })
                }
                entry(SupportConfig.route) {
                    // The page scrolls under the floating player; keep it above the navigation bar
                    // so the standard bottom inset keeps the last paragraph clear of both.
                    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                        SupportScreen(onBack = ::navigateBack,
                            onOfficialDonation = { navigateLibrary(SupportConfig.donationRoute) })
                    }
                }
                entry(SupportConfig.donationRoute) {
                    val vm: io.github.currencortex.music.feature.support.DonationViewModel = viewModel(factory = viewModelFactory {
                        io.github.currencortex.music.feature.support.DonationViewModel(
                            io.github.currencortex.music.data.support.DonationRepository(container.apiClient),
                            kotlinx.coroutines.flow.flow {
                                container.sessionRestored.await()
                                emitAll(kotlinx.coroutines.flow.combine(container.accountRepository.sessionRevision,
                                    container.musicSettings.state.flowMap { it.server }) { _, _ -> container.projectSession() })
                            })
                    })
                    io.github.currencortex.music.feature.support.OfficialDonationScreen(vm, ::navigateBack,
                        onLogin = { authVm.begin(); navigateLibrary("user/login") })
                }
                LegalDocument.entries.forEach { document ->
                    entry(document.route().toString()) {
                        Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                            LegalDocumentScreen(document, onBack = ::navigateBack,
                                onOpenDocument = { navigateTo(it.route()) })
                        }
                    }
                }
                backStack.filter { it in musicAccountRoutes }.distinct().forEach { route ->
                    entry(route) {
                        MusicAccountScreen(container, musicAccountRoutes.getValue(route), ::navigateBack, accountBackOverride) {
                            authVm.begin()
                            navigateLibrary("user/login")
                        }
                    }
                }
                backStack.filter { it.startsWith("user/") && it !in musicAccountRoutes }.distinct().forEach { route ->
                    entry(route) {
                        Box(Modifier.fillMaxSize()) {
                            when {
                                route == "user/admin" -> {
                                    val vm: io.github.currencortex.music.feature.admin.AdminViewModel = viewModel(key = route,
                                        factory = viewModelFactory { io.github.currencortex.music.feature.admin.AdminViewModel(container) })
                                    io.github.currencortex.music.feature.admin.AdminScreen(vm, ::navigateBack)
                                }
                                route == "user/announcements" -> {
                                    val vm: io.github.currencortex.music.feature.announcement.AnnouncementArchiveViewModel =
                                        viewModel(key = route, factory = viewModelFactory {
                                            io.github.currencortex.music.feature.announcement.AnnouncementArchiveViewModel(
                                                container.announcements, container.musicSettings.state.flowMap { it.server })
                                        })
                                    io.github.currencortex.music.feature.announcement.AnnouncementArchiveScreen(vm, ::navigateBack)
                                }
                                route == "user/account" -> io.github.currencortex.music.feature.profile.AccountHubScreen(
                                    container, { target ->
                                        if (target == "user/login") authVm.begin()
                                        navigateLibrary(target)
                                    }, ::navigateBack)
                                route == "user/security" -> AccountSecurityScreen(profileVm, authVm, add = {
                                    authVm.begin(); navigateLibrary("user/login")
                                }, onBack = ::navigateBack)
                                route == "user/login" -> LoginScreen(authVm, addingAccount = true, onDone = ::navigateBack, onBack = ::navigateBack)
                                route == "user/levels" -> {
                                    val vm: LevelsViewModel = viewModel(key = route, factory = viewModelFactory {
                                        LevelsViewModel(io.github.currencortex.music.data.profile.LevelsRepository(container.apiClient),
                                            kotlinx.coroutines.flow.combine(container.accountRepository.sessionRevision,
                                                container.musicSettings.state.flowMap { it.server }) { _, _ ->
                                                io.github.currencortex.music.core.network.RequestSession(container.accountRepository.server,
                                                    container.accountRepository.token)
                                            }) { owner, progress ->
                                            container.authRepository.updateProgress(owner, progress.level, progress.points)
                                        }
                                    })
                                    LevelsScreen(vm, ::navigateBack)
                                }
                                route == "user/listening" -> io.github.currencortex.music.feature.listening.ListeningScreen(
                                    container, ::navigateBack, onLogin = { navigateLibrary("user/binding") },
                                    onNavigate = ::navigateLibrary, onPlay = { song -> playWithPermission { container.playerController.playSong(song) } },
                                    onPlayList = { songs,index -> playWithPermission { container.playerController.playList(songs,index) } })
                                route == "user/decorations" -> {
                                    val vm: DecorationViewModel = viewModel(key = route, factory = viewModelFactory { DecorationViewModel(container) })
                                    DecorationScreen(vm, ::navigateBack)
                                }
                                route == "user/netease-tasks" -> {
                                    val vm: io.github.currencortex.music.feature.tasks.NeteaseTasksViewModel = viewModel(key = route,
                                        factory = viewModelFactory {
                                            io.github.currencortex.music.feature.tasks.NeteaseTasksViewModel(container.neteaseTasks,
                                                container.neteaseTaskAutomation) { container.errorNotices.show(it) }
                                        })
                                    io.github.currencortex.music.feature.tasks.NeteaseTasksScreen(vm, ::navigateBack,
                                        onLogin = { navigateLibrary("user/binding") }, onNavigate = ::navigateLibrary)
                                }
                                route == "user/playlist-import" -> {
                                    val vm: io.github.currencortex.music.feature.playlistimport.PlaylistImportViewModel = viewModel(key = route,
                                        factory = viewModelFactory {
                                            io.github.currencortex.music.feature.playlistimport.PlaylistImportViewModel(container.playlistImporter) {
                                                container.neteaseLibrary.invalidate()
                                            }
                                        })
                                    io.github.currencortex.music.feature.playlistimport.PlaylistImportScreen(vm, ::navigateBack,
                                        onLogin = { navigateLibrary("user/binding") },
                                        onPlaylist = { id -> container.neteaseLibrary.invalidate(); navigateLibrary("lib/ncmplaylist/$id") })
                                }
                                route.startsWith("user/post/") -> {
                                    val id = route.substringAfterLast('/').toLongOrNull()?.takeIf { it > 0 }
                                    val vm = linkedPostViews[route]
                                    if (vm != null) {
                                        LinkedPostScreen(vm, ::navigateLibrary,
                                            onBack = { if (backStack.lastOrNull() == route) navigateBack() },
                                            onDeleted = {
                                                if (backStack.lastOrNull() == route) backStack = backStack.dropLast(1)
                                            })
                                    } else if (id != null && route in backStack) {
                                        LaunchedEffect(route, linkedPostViews) { linkedPostViews.open(container, route, id) }
                                    }
                                }
                                route.startsWith("user/posts/") -> {
                                    val author = route.substringAfterLast('/').toLongOrNull()?.takeIf { it > 0 }
                                    if (author != null) {
                                        val vm: PostsViewModel = viewModel(key = route,
                                            factory = viewModelFactory { PostsViewModel(container, author) })
                                        ProfilePostsScreen(vm, ::navigateLibrary, ::navigateBack)
                                    }
                                }
                                route.startsWith("user/profile/") -> {
                                    val id = route.substringAfterLast('/').toLongOrNull() ?: 0L
                                    val vm: ProfileViewModel = viewModel(key = route,
                                        factory = viewModelFactory { ProfileViewModel(container, id) })
                                    ProfileScreen(vm, ::navigateLibrary,
                                        { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                        onBack = ::navigateBack, platform = lyricsFontSettings.musicPlatform)
                                }
                            }
                        }
                    }
                }
                backStack.filter { it.startsWith("qq/") && it !in musicAccountRoutes }.distinct().forEach { route ->
                    entry(route) {
                        when (route) {
                            "qq/community" -> DiscoverScreen(discoverVm, discoverPager, ::navigateLibrary,
                                musicPage = {
                                    io.github.currencortex.music.feature.qqmusic.QqMusicDiscoverMusicPage(container, ::navigateLibrary)
                                })
                            "qq/community-profile" -> MeScreen(profileVm, authVm, ::navigateLibrary, { selectTab(SETTINGS_TAB) },
                                play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                platform = io.github.currencortex.music.data.settings.MusicPlatform.QQ_MUSIC,
                                requireProjectAccount = true)
                            else if (route.startsWith("qq/playlist/") || route.startsWith("qq/chart/") ||
                                route.startsWith("qq/mv/") ||
                                route in setOf("qq/daily", "qq/foryou", "qq/likes", "qq/recent", "qq/recently-played")) -> {
                                val detailVm: LibraryDetailViewModel = viewModel(key = route,
                                    factory = viewModelFactory { LibraryDetailViewModel(container, route) })
                                LibraryDetailScreen(detailVm, libraryVm, ::navigateBack, ::navigateLibrary,
                                    play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                    playMv = { mv -> playWithPermission {
                                        container.playerController.playVideo(mv.toVideoSong())
                                        navigateLibrary("lib/video")
                                    } }, deleted = ::navigateBack, onDialogActive = { playerDialogOpen = it })
                            }
                            else -> io.github.currencortex.music.feature.qqmusic.QqMusicScreen(container, route, ::navigateBack,
                                navigate = ::navigateLibrary,
                                play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                libraryVm = libraryVm)
                        }
                    }
                }
                backStack.filter { it.startsWith("kugou/") && it !in musicAccountRoutes }.distinct().forEach { route ->
                    entry(route) {
                        when {
                            route.startsWith("kugou/artist/") && route.endsWith("/bio") -> {
                                val artistVm: io.github.currencortex.music.feature.artist.ArtistViewModel = viewModel(key = route,
                                    factory = viewModelFactory {
                                        io.github.currencortex.music.feature.artist.ArtistViewModel(
                                            container,
                                            route.removeSuffix("/bio").substringAfterLast('/').toLongOrNull() ?: 0L,
                                            kugou = true,
                                        )
                                    })
                                val artistState by artistVm.state.collectAsStateWithLifecycle()
                                io.github.currencortex.music.feature.artist.ArtistEncyclopedia(artistState, ::navigateBack,
                                    { artistVm.loadBiography() }, artistVm::loadProfile)
                            }
                            route.startsWith("kugou/artist/") -> {
                                val artistVm: io.github.currencortex.music.feature.artist.ArtistViewModel = viewModel(key = route,
                                    factory = viewModelFactory {
                                        io.github.currencortex.music.feature.artist.ArtistViewModel(
                                            container,
                                            route.substringAfterLast('/').toLongOrNull() ?: 0L,
                                            kugou = true,
                                        )
                                    })
                                io.github.currencortex.music.feature.artist.ArtistScreen(artistVm, libraryVm, ::navigateBack, ::navigateLibrary) {
                                    songs, index -> playWithPermission { container.playerController.playList(songs, index) }
                                }
                            }
                            route.startsWith("kugou/playlist/") ||
                                route.startsWith("kugou/user-playlist/") ||
                                route.startsWith("kugou/rank/") ||
                                route.startsWith("kugou/album/") ||
                                route.startsWith("kugou/mv/") ||
                                route in setOf("kugou/daily", "kugou/new", "kugou/likes", "kugou/recent") -> {
                                val detailVm: LibraryDetailViewModel = viewModel(key = route,
                                    factory = viewModelFactory { LibraryDetailViewModel(container, route) })
                                LibraryDetailScreen(detailVm, libraryVm, ::navigateBack, ::navigateLibrary,
                                    play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                    playMv = { mv -> playWithPermission {
                                        container.playerController.playVideo(mv.toVideoSong())
                                        navigateLibrary("lib/video")
                                    } }, deleted = ::navigateBack, onDialogActive = { playerDialogOpen = it })
                            }
                            else -> io.github.currencortex.music.feature.kugou.KugouScreen(container, route, ::navigateBack,
                                ::navigateLibrary, { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                libraryVm = libraryVm)
                        }
                    }
                }
                backStack.filter { it.startsWith("qishui/") && it !in musicAccountRoutes }.distinct().forEach { route ->
                    entry(route) {
                        when {
                            route in setOf("qishui/scenes", "qishui/playlists") ||
                                route == "qishui/roaming" -> io.github.currencortex.music.feature.qishui.QishuiScreen(
                                container = container,
                                route = route,
                                onBack = ::navigateBack,
                                navigate = ::navigateLibrary,
                                play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                libraryVm = libraryVm,
                            )
                            route.startsWith("qishui/artist/") -> {
                                val remoteId = URLDecoder.decode(route.substringAfterLast('/'), "UTF-8")
                                val artistVm: io.github.currencortex.music.feature.artist.ArtistViewModel = viewModel(key = route,
                                    factory = viewModelFactory {
                                        io.github.currencortex.music.feature.artist.ArtistViewModel(
                                            container = container,
                                            id = io.github.currencortex.music.data.qishui.QishuiParsing.localId(remoteId),
                                            qishuiId = remoteId,
                                        )
                                    })
                                io.github.currencortex.music.feature.artist.ArtistScreen(
                                    artistVm, libraryVm, ::navigateBack, ::navigateLibrary,
                                ) { songs, index ->
                                    playWithPermission { container.playerController.playList(songs, index) }
                                }
                            }
                            else -> {
                                val detailVm: LibraryDetailViewModel = viewModel(key = route,
                                    factory = viewModelFactory { LibraryDetailViewModel(container, route) })
                                LibraryDetailScreen(detailVm, libraryVm, ::navigateBack, ::navigateLibrary,
                                    play = { songs, index ->
                                        playWithPermission { container.playerController.playList(songs, index) }
                                    }, playMv = {}, deleted = ::navigateBack,
                                    onDialogActive = { playerDialogOpen = it })
                            }
                        }
                    }
                }
                backStack.filter { it.startsWith("bili/") && it !in musicAccountRoutes }.distinct().forEach { route ->
                    entry(route) {
                        val playBili: (List<Song>, Int) -> Unit = { songs, index ->
                            playWithPermission { container.playerController.playList(songs, index) }
                        }
                        when {
                            route in setOf("bili/playlists", "bili/folders", "bili/collected") ->
                                io.github.currencortex.music.feature.bilibili.BiliPlaylistIndex(
                                    libraryVm, route, ::navigateLibrary, ::navigateBack, playBili)
                            route.startsWith("bili/creator/") -> {
                                val key = route.substringAfterLast('/')
                                val artistVm: io.github.currencortex.music.feature.artist.ArtistViewModel = viewModel(key = route,
                                    factory = viewModelFactory {
                                        io.github.currencortex.music.feature.artist.ArtistViewModel(
                                            container, key.toLongOrNull() ?: 0L, biliId = key)
                                    })
                                io.github.currencortex.music.feature.artist.ArtistScreen(
                                    artistVm, libraryVm, ::navigateBack, ::navigateLibrary, playBili)
                            }
                            else -> {
                                val detailVm: LibraryDetailViewModel = viewModel(key = route,
                                    factory = viewModelFactory { LibraryDetailViewModel(container, route) })
                                LibraryDetailScreen(detailVm, libraryVm, ::navigateBack, ::navigateLibrary,
                                    play = playBili, playMv = {}, deleted = ::navigateBack,
                                    onDialogActive = { playerDialogOpen = it })
                            }
                        }
                    }
                }
                backStack.filter { it.startsWith("lib/") }.distinct().forEach { route ->
                    entry(route) {
                        when {
                            route == "lib/recognition" -> io.github.currencortex.music.feature.recognition.MusicRecognitionScreen(::navigateBack) { songs, index ->
                                playWithPermission { container.playerController.playList(songs, index) }
                            }
                            route == "lib/playlists" -> PlaylistIndexScreen(libraryVm, ::navigateLibrary,
                                play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                onBack = ::navigateBack)
                            route == "lib/followed-artists" ->
                                io.github.currencortex.music.feature.artist.FollowedArtistsScreen(container, ::navigateBack, ::navigateLibrary)
                            route == "lib/favorite-albums" || route.startsWith("lib/favorite-album/") ->
                                FavoriteAlbumsScreen(container, route.substringAfter("lib/favorite-album/", ""),
                                    ::navigateBack, ::navigateLibrary) { songs, index ->
                                    playWithPermission { container.playerController.playList(songs, index) }
                                }
                            route == "lib/cached" -> {
                                val detailVm: LibraryDetailViewModel = viewModel(key = route, factory = viewModelFactory { LibraryDetailViewModel(container, route) })
                                CachedPlaylistScreen(detailVm, libraryVm, ::navigateBack, ::navigateLibrary,
                                    playComplete = { songs -> playWithPermission { container.playerController.playCompleteCache(songs) } }) { songs, index ->
                                    playWithPermission { container.playerController.playList(songs, index) }
                                }
                            }
                            route == "lib/local" -> {
                                val detailVm: LibraryDetailViewModel = viewModel(key = route, factory = viewModelFactory { LibraryDetailViewModel(container, route) })
                                LocalMusicScreen(detailVm, libraryVm, ::navigateBack, ::navigateLibrary) { songs, index ->
                                    playWithPermission { container.playerController.playList(songs, index) }
                                }
                            }
                            route.startsWith("lib/artist/") && route.endsWith("/bio") -> {
                                val artistVm: io.github.currencortex.music.feature.artist.ArtistViewModel = viewModel(key = route,
                                    factory = viewModelFactory { io.github.currencortex.music.feature.artist.ArtistViewModel(container,
                                        route.removeSuffix("/bio").substringAfterLast('/').toLongOrNull() ?: 0L) })
                                val artistState by artistVm.state.collectAsStateWithLifecycle()
                                io.github.currencortex.music.feature.artist.ArtistEncyclopedia(artistState, ::navigateBack,
                                    { artistVm.loadBiography() }, artistVm::loadProfile)
                            }
                            route.startsWith("lib/artist/") -> {
                                val artistVm: io.github.currencortex.music.feature.artist.ArtistViewModel = viewModel(key = route,
                                    factory = viewModelFactory { io.github.currencortex.music.feature.artist.ArtistViewModel(container,
                                        route.substringAfterLast('/').toLongOrNull() ?: 0L) })
                                io.github.currencortex.music.feature.artist.ArtistScreen(artistVm, libraryVm, ::navigateBack, ::navigateLibrary) {
                                    songs, index -> playWithPermission { container.playerController.playList(songs, index) }
                                }
                            }
                            route.startsWith("lib/style/") -> {
                                val styleVm: io.github.currencortex.music.feature.style.MusicStyleViewModel = viewModel(key = route,
                                    factory = viewModelFactory { io.github.currencortex.music.feature.style.MusicStyleViewModel(container,
                                        route.substringAfterLast('/').toLongOrNull() ?: 0L) })
                                io.github.currencortex.music.feature.style.MusicStyleScreen(styleVm, libraryVm, ::navigateBack, ::navigateLibrary) {
                                    songs, index -> playWithPermission { container.playerController.playList(songs, index) }
                                }
                            }
                            route == "lib/video" -> if (currentSong?.video == true) io.github.currencortex.music.feature.mv.MvPlayerScreen(container, ::navigateBack,
                                onDialogActive = { playerDialogOpen = it })
                                else PlayerScreen(playerVm, ::navigateBack, { playWithPermission { container.playerController.toggle() } },
                                    onLike = if (currentSong?.emby == null) ({ currentSong?.let(libraryVm::choosePlaylist); Unit }) else null,
                                    onAiNavigate = ::navigateLibrary)
                            route.startsWith("lib/browse/") -> {
                                val parts = route.split('/')
                                val catalogVm: CatalogViewModel = viewModel(key = route, factory = viewModelFactory {
                                    CatalogViewModel(container, parts[2] == "album", URLDecoder.decode(parts.getOrElse(3) { "" }, "UTF-8"))
                                })
                                CatalogScreen(catalogVm, ::navigateBack, ::navigateLibrary)
                            }
                            else -> {
                                val detailVm: LibraryDetailViewModel = viewModel(key = route, factory = viewModelFactory { LibraryDetailViewModel(container, route) })
                                LibraryDetailScreen(detailVm, libraryVm, ::navigateBack, ::navigateLibrary,
                                    play = { songs, index -> playWithPermission { container.playerController.playList(songs, index) } },
                                    playMv = { mv -> playWithPermission {
                                        container.playerController.playVideo(mv.toVideoSong())
                                        navigateLibrary("lib/video")
                                    } }, deleted = ::navigateBack, onDialogActive = { playerDialogOpen = it })
                            }
                        }
                    }
                }
        }
        NavDisplay(
            backStack = pageStack,
            modifier = Modifier.weight(1f).fillMaxSize().testTag("music_navigation")
                .background(COUITheme.colorScheme.background)
                // 滚动边缘触感: the developer option buzzes once when a list flings into its end.
                .then(if (settings.scrollEdgeHaptic) Modifier.scrollEndHaptic() else Modifier),
            transition = pageMotion,
            effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
            onBack = ::navigateBack,
        ) {
            entry<MusicPageKey>(swipeDismiss = NavSwipeDirection.None) { page ->
                val content = pages[page.route]
                val lastContent = remember(page) { mutableStateOf(content) }
                SideEffect { if (content != null) lastContent.value = content }
                val ribbonScene = ribbonEnabled.value && supportsPlaylistOverlay(page.route)
                val miniSpace = if (page.route !in setOf(ROOT.toString(), "lib/video", "appearance-font")) {
                    resolveMiniBottomInset(
                        miniAvailable = availableMini.value,
                        hideMiniForMultiSelect = multiSelectHidesMini.value,
                        miniDockedInSideRail = miniDockedInSideRail,
                        miniHeight = miniHeight,
                    )
                } else 0.dp
                val pageEndInset = if (wideLayout && page.route !in setOf(ROOT.toString(), "lib/video", "appearance-font") && !ribbonScene) sideNavSpace else 0.dp
                MusicNavigationPage(
                    route = page.route,
                    background = when {
                        ribbonScene -> androidx.compose.ui.graphics.Color(0xFF0A0A0A)
                        // The scene paints behind both the side rail and horizontal system insets.
                        pageEndInset > 0.dp && page.route == backStack.last() ->
                            pageBars?.widePosterBackground ?: COUITheme.colorScheme.background
                        else -> COUITheme.colorScheme.background
                    },
                    active = !playerPresented && !searchCoversScene && page == pageStack.last(),
                    bottomInset = miniSpace,
                    moving = pageTransitionRunning,
                    covered = page.position < currentPagePosition,
                    entering = pageTransitionRunning && page.route == (pageStack.lastOrNull() as? MusicPageKey)?.route,
                    endInset = pageEndInset,
                ) {
                    CompositionLocalProvider(
                        LocalPlaylistContainerMotion provides poster?.takeIf { it.route == page.route }?.motion,
                        LocalPageContainerSource provides { origin, action ->
                            val motion = origin.playlistMotion
                            val bounds = if (motion != null && origin.coordinates.isAttached)
                                origin.coordinates.boundsInRoot() else null
                            action()
                            val target = backStack.last()
                            if (motion != null && bounds != null && !bounds.isEmpty &&
                                target != page.route && isPlaylistRoute(target) && !wideLayout && !ribbonEnabled.value) {
                                poster = PosterOrigin(target, page.route, bounds, motion)
                            }
                        }
                    ) { (content ?: lastContent.value)?.invoke() }
                }
            }
        }
        }
        }
        }
        val page: @Composable () -> Unit = {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides pageBackOwner) { pageContent() }
        }
        val dockVisible by remember(keyboardOpen, sceneStack, settings.playlistRecordShelf, hideDockForChat) { derivedStateOf {
            !hideMiniForMultiSelect && !hideDockForChat && sceneStack.last() !in setOf("lib/video", "appearance-font") && playerExpansion.value < .9999f &&
                !(settings.playlistRecordShelf && supportsPlaylistOverlay(sceneStack.last()))
        } }
        val miniOverlay: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        KeyboardDockOverlay(keyboardOpen) {
        val unifiedDock = settings.floatingBar && !wideLayout
        val standardNavigation = !unifiedDock && !keyboardOpen && !wideLayout && !hideMiniForMultiSelect && (showRootNavigation || hasEmbyDock && !playerPresented)
        // When the tabs are absent or collapsed, the mini is the bottommost visible surface.
        val glowOnStandardBar = standardNavigation && !dockCollapsed
        val glow: (@Composable (Modifier) -> Unit)? = if (settings.navigationGlow && currentSong != null) {
            { modifier -> NavigationGlow(currentSong?.cover.orEmpty(), playerVm.state, container.dockAudioLevel, modifier,
                active = dockVisible && !keyboardOpen && !playerPresented && !miniQueueOpen) }
        } else null
        val toggleMiniQueue: () -> Unit = {
            if (playerState.mode == PlayerMode.ROOM && !container.listenTogether.state.value.active) {
                navigateLibrary("room/list")
            } else if (miniQueueOpen) {
                miniQueueOpen = false
            } else {
                if (wideLayout) {
                    miniQueueTransition.clear()
                } else {
                    miniQueueTransition.capture(currentSong, miniArtworkOrigin?.invoke(), artworkTransition.text)
                }
                miniQueueOpen = true
            }
        }
        val openPlayerFromMini: () -> Unit = {
            if (currentSong?.video == true) navigateLibrary("lib/video") else navigateTo(PLAYER)
        }
        val togglePlaybackFromMini: () -> Unit = { playWithPermission { container.playerController.toggle() } }
        val nextTrackFromMini: () -> Unit = { container.playerController.next(container.playerController.state.value.showPause) }
        val prevTrackFromMini: () -> Unit = { container.playerController.previous(container.playerController.state.value.showPause) }
        val miniBody: @Composable () -> Unit = {
        MiniPlayer(playerVm, openPlayerFromMini,
            togglePlaybackFromMini,
            if (unifiedDock) Modifier.onSizeChanged { miniHeight = with(density) { it.height.toDp() } + UnifiedMiniScrollClearance }
            else if (wideLayout) Modifier.navigationBarsPadding()
                .widthIn(min = 400.dp, max = 600.dp)
                .onSizeChanged { miniHeight = with(density) { it.height.toDp() } + 16.dp }
                .padding(horizontal = 16.dp, vertical = 10.dp)
            else Modifier.navigationBarsPadding().graphicsLayer {
                    translationY = -miniLift.value.toPx()
                }
                .onSizeChanged { miniHeight = with(density) { it.height.toDp() } }.padding(horizontal = 12.dp, vertical = 8.dp),
            onNext = nextTrackFromMini,
            onPrevious = prevTrackFromMini,
            onQueue = toggleMiniQueue,
            onSurfaceBounds = { miniBounds = it }, active = showMini, onSurfaceCoordinates = { miniCoordinates = it },
            onArtworkOrigin = { miniArtworkOrigin = it }, artworkVisible = { !artworkTransition.moving && !miniQueueTransition.coverMoving },
            onOpenBounds = { miniOpenBounds = it }, glow = if (!unifiedDock && !glowOnStandardBar) glow else null,
            onLocateCurrentSong = { currentSongLocateRequests.tryEmit(Unit) },
            onQueueBounds = { miniQueueBounds = it },
            expandedControls = wideLayout)
        }
        if (unifiedDock) {
            val glassNavigation = LocalMusicDockNavigation.current
            UnifiedMusicDock(expanded = (miniRoot || hasEmbyDock) && !keyboardOpen && !dockCollapsed,
                visible = dockVisible,
                miniPresent = miniRetainedAvailable, navigationInteractive = (showRootNavigation || hasEmbyDock) && !keyboardOpen && !dockCollapsed,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .then(if (playerPresented || miniQueueOpen) Modifier.clearAndSetSemantics {} else Modifier)
                    .graphicsLayer { alpha = 1f - playerSheetSurfaceAlpha(playerExpansion.value) },
                onOrigin = { dockOrigin = it }, mini = miniBody,
                navigation = glassNavigation ?: { mod -> PlainFloatingBar(dockSelected, dockLabels, dockIcons, dockSelect, mod, embedded = true, selectedIcons = dockSelectedIcons) },
                glow = {
                    glow?.invoke(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(88.dp))
                })
        } else if (miniRetainedAvailable && !miniDockedInSideRail) RetainedOverlay(dockVisible && !(wideLayout && miniQueueOpen), Modifier.align(Alignment.BottomCenter)
            .then(if (wideLayout) Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(end = if (showSideRail) sideNavSpace else 0.dp) else Modifier)
            .then(if (playerPresented || miniQueueOpen) Modifier.clearAndSetSemantics {} else Modifier)
            .graphicsLayer { alpha = 1f - playerSheetSurfaceAlpha(playerExpansion.value) }) {
            if (wideLayout) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) { miniBody() }
            } else {
                miniBody()
            }
        }
        if (standardNavigation) ScrollCollapsingNavigation(
            expanded = !dockCollapsed, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().widthIn(max = 480.dp)) {
            StandardNavigationBar(dockSelected, dockLabels, dockIcons, dockSelect, selectedIcons = dockSelectedIcons)
            if (glowOnStandardBar) glow?.invoke(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp))
        }
        if (renderSideRail) {
            val showSideMini = miniRetainedAvailable && miniDockedInSideRail && !hideMiniForMultiSelect
            val homeInlineSearchVisible = rootPage && selected == HOME_TAB && !hasEmbyDock && !searchOpen
            val railActions = buildList {
                if (backStack.size > 1) add(DuoSideAction("back", "返回", MusicIcons.Back, onClick = ::navigateBack))
                if (!searchOpen && !homeInlineSearchVisible) add(DuoSideAction("search", "搜索", MusicIcons.Search, onClick = { navigateTo(SEARCH) }))
            }
            // Wide side rail order: 我的 (avatar only) -> 首页 -> 发现 -> 设置, keeping Emby's own dock intact.
            val railSelected = if (hasEmbyDock) dockSelected else SIDE_TAB_ORDER.indexOf(selected).coerceAtLeast(0)
            val railLabels = if (hasEmbyDock) dockLabels else remember(labels) { SIDE_TAB_ORDER.map { labels[it] } }
            val railIcons = if (hasEmbyDock) dockIcons else remember(icons) { SIDE_TAB_ORDER.map { icons[it] } }
            val railSelectedIcons = if (hasEmbyDock) dockSelectedIcons else remember(selectedIcons) { SIDE_TAB_ORDER.map { selectedIcons[it] } }
            val railTabTags = if (hasEmbyDock) null else SIDE_TAB_TAGS
            val railOnSelect: (Int) -> Unit = if (hasEmbyDock) sideRailSelect else { pos -> sideRailSelect(SIDE_TAB_ORDER[pos]) }
            val avatarSize = if (windowLayout.compactSideRail) 32.dp else 36.dp
            DuoSideRail(
                selected = railSelected,
                labels = railLabels,
                icons = railIcons,
                onSelect = railOnSelect,
                selectedIcons = railSelectedIcons,
                actions = if (showSideMini) emptyList() else railActions,
                compact = windowLayout.compactSideRail,
                tabTags = railTabTags,
                avatarTabIndex = if (hasEmbyDock) null else 0,
                avatarContent = if (hasEmbyDock) null else {
                    { mirror ->
                        if (mirror) {
                            SideRailMirrorAvatar(
                                url = sideAvatarUrl,
                                avatarSize = avatarSize,
                                decorationUrl = sideDecorationUrl,
                                decorationScale = sideDecorationScale,
                            )
                        } else {
                            HomeProfileAvatar(
                                url = sideAvatarUrl,
                                ready = sideAvatarReady,
                                onOpen = { _, _ -> sideRailSelect(ME_TAB) },
                                decorationUrl = sideDecorationUrl,
                                decorationScale = sideDecorationScale,
                                avatarSize = avatarSize,
                                interactive = false,
                            )
                        }
                    }
                },
                middleContent = if (sideRailPlatformDocked && !hasEmbyDock) {
                    {
                        SidePlatformSwitcher(
                            platform = lyricsFontSettings.musicPlatform,
                            onSelect = { platform ->
                                scope.launch { container.musicSettings.setMusicPlatform(platform) }
                            },
                        )
                    }
                } else null,
                bottomContent = if (showSideMini) {
                    { compactMini, denseMini ->
                        SideMiniPlayer(
                            vm = playerVm,
                            onOpen = openPlayerFromMini,
                            onToggle = togglePlaybackFromMini,
                            onNext = nextTrackFromMini,
                            onPrevious = prevTrackFromMini,
                            onQueue = toggleMiniQueue,
                            modifier = Modifier.graphicsLayer { alpha = if (wideLayout && miniQueueOpen) 0f else 1f },
                            onSurfaceBounds = { miniBounds = it },
                            active = showMini && !(wideLayout && miniQueueOpen),
                            onSurfaceCoordinates = { miniCoordinates = it },
                            onArtworkOrigin = { miniArtworkOrigin = it },
                            artworkVisible = { !artworkTransition.moving },
                            onOpenBounds = { miniOpenBounds = it },
                            glow = glow,
                            onLocateCurrentSong = { currentSongLocateRequests.tryEmit(Unit) },
                            onQueueBounds = { miniQueueBounds = it },
                            compact = compactMini,
                            dense = denseMini,
                        )
                    }
                } else null,
                modifier = Modifier.align(Alignment.CenterEnd).windowInsetsPadding(railInsets)
                    .padding(end = railPaddingEnd, top = railPaddingVertical, bottom = railPaddingVertical)
                    .then(if (playerPresented || miniQueueOpen) Modifier.clearAndSetSemantics {} else Modifier)
                    .graphicsLayer { alpha = 1f - playerSheetSurfaceAlpha(playerExpansion.value) },
            )
        }
        }
        }
        if (Build.VERSION.SDK_INT >= 33 && LocalView.current.isHardwareAccelerated) {
            HighApiFloatingNavigation(dockSelected, dockLabels, dockIcons, dockSelect, settings.blur, settings.liquidGlass,
                content = page, overlay = miniOverlay, selectedIcons = dockSelectedIcons)
        } else {
            Box(Modifier.fillMaxSize()) {
                page()
                miniOverlay()
            }
        }
        QueueCoverFlyOverlay(queueCoverFlights)
        Box(Modifier.fillMaxSize().then(if (playerEffectsPresented) Modifier.clearAndSetSemantics {} else Modifier)) {
        PlayerSheetHost(open = playerOpen, motion = playerSheetMotion, expansion = playerExpansion,
            origin = playerOrigin, viewport = navigationBounds, artwork = artworkTransition,
            artworkUrl = currentSong?.cover.orEmpty(), predictiveBack = predictiveBack,
            backEnabled = !playerEffectsPresented && !showLogs && pendingPlay == null && !updateDialogVisible && !announcementVisible &&
                !showScale && launchPreview == null && memberFocus == null && libraryDialogSong == null && profileDialog == null && profileMessage == null &&
                !roomDialogOpen && songMenu == null && !playerDialogOpen && !miniQueueOpen,
            // Only the tap target that reverses a closing sheet needs the moving dock bounds.
            miniOpenBounds = if (miniAvailable && !hideMiniForMultiSelect && playerSheetMotion == PlayerSheetMotion.CLOSE) miniOpenBounds else null,
            onReopen = { if (currentSong?.video == true) navigateLibrary("lib/video") else navigateTo(PLAYER) },
            onBack = ::navigateBack, onSettled = { playerSheetMotion = PlayerSheetMotion.NONE }) {
            CompositionLocalProvider(LocalMusicPageActive provides !playerEffectsPresented) {
            playerSavedState.SaveableStateProvider(PLAYER) {
                PlayerScreen(playerVm, ::navigateBack, { playWithPermission { container.playerController.toggle() } },
                    actions = { song -> LibrarySongActions(libraryVm, song, ::navigateLibrary) },
                    onRoom = { navigateLibrary("room/list") },
                    onDialogActive = { playerDialogOpen = it }, onNetwork = { navigateTo(NETWORK) },
                    onLike = if (currentSong?.emby == null) ({ currentSong?.let(libraryVm::choosePlaylist); Unit }) else null, onEqualizer = { playerEffectsOpen = true },
                    onAiNavigate = ::navigateLibrary, roamingRequest = roamingRequest, roamingProvider = roamingProvider,
                    onRoamingRequestConsumed = { roamingRequest = 0 })
            }
        }
        }
        }
        PlayerEffectsOverlay(playerEffectsOpen, onDismiss = { playerEffectsOpen = false },
            onPresentedChanged = { playerEffectsPresented = it }, effects = { back, equalizer ->
                val vm: io.github.currencortex.music.feature.settings.SoundEffectsViewModel = viewModel(key = "player-effects",
                    factory = viewModelFactory { io.github.currencortex.music.feature.settings.SoundEffectsViewModel(container) })
                io.github.currencortex.music.feature.settings.SoundEffectsScreen(vm, back, equalizer)
            }, equalizer = { back ->
                val vm: io.github.currencortex.music.feature.settings.EqualizerViewModel = viewModel(key = "player-equalizer",
                    factory = viewModelFactory { io.github.currencortex.music.feature.settings.EqualizerViewModel(container) })
                io.github.currencortex.music.feature.settings.EqualizerScreen(vm, onBack = back)
            })
        if (miniQueueOpen) io.github.currencortex.music.feature.player.PlaybackQueueSheet(
            vm = playerVm,
            onDismiss = { miniQueueOpen = false },
            actions = { song -> LibrarySongActions(libraryVm, song, ::navigateLibrary) },
            originBounds = { miniCoordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: miniBounds },
            onOpenPlayer = {
                miniQueueOpen = false
                if (currentSong?.video == true) navigateLibrary("lib/video") else navigateTo(PLAYER)
            },
            onTogglePlayback = { playWithPermission { container.playerController.toggle() } },
        )
        }
        }
        }
        songMenu?.let { menu ->
            val download: (Song) -> Unit = { song ->
                downloadSongJson = io.github.currencortex.music.core.network.ApiJson.encodeToString(Song.serializer(), song)
            }
            if (menu.previewAnchor != null) SongArtworkPreview(libraryVm, menu.song, menu.previewAnchor,
                play = menu.play, queue = menu.queue, roomRequest = menu.roomRequest,
                playEnabled = roomRequest?.pending?.invoke(menu.song.id) != true,
                playVersion = { song -> if (menu.roomRequest) requestSong(song)
                    else playWithPermission { container.playerController.playSong(song) } },
                navigate = ::navigateLibrary, share = { songMenu = menu.copy(previewAnchor = null, shareInitially = true) },
                download = download, onDismiss = { songMenu = null }, onMultiSelect = menu.onMultiSelect,
                next = menu.next.takeIf { menu.queueAsNext })
            else SongActionsSheet(menu, onDismiss = { songMenu = null }, onDownload = download)
        }
        downloadSongJson?.let { raw ->
            val song = remember(raw) { io.github.currencortex.music.core.network.ApiJson.decodeFromString(Song.serializer(), raw) }
            io.github.currencortex.music.feature.download.SongDownloadDialog(song, container) { downloadSongJson = null }
        }
        val rootOverlayBlockingBack = showLogs || pendingPlay != null || updateDialogVisible ||
            updatePrompt != null || announcementVisible || showScale || launchPreview != null ||
            memberFocus != null || libraryDialogSong != null || profileDialog != null ||
            profileMessage != null || roomDialogOpen || songMenu != null ||
            downloadSongJson != null || playerDialogOpen || miniQueueOpen
        // XBlocker pattern: intercept completion when prediction is disabled. Navigation 3
        // owns seeking, cancellation and settling otherwise. Popups are hosted after
        // navigation, once, and take precedence over returning to the parent page.
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = shouldEnableLegacyRouteBackHandler(
                backStackSize = backStack.size,
                predictiveBack = predictiveBack,
                playerPresented = playerPresented,
                searchCoversScene = searchCoversScene,
                overlayBlocking = rootOverlayBlockingBack,
                multiSelectActive = multiSelectChrome.hasBackHandler,
            ),
            onBackCompleted = ::navigateBack,
        )
        // With predictive back off the page dispatcher is disabled, so the ribbon/shelf
        // BackHandlers inside the playlist page never fire and the legacy pop above would
        // exit the page. Registered after it, this closes the overlay first instead.
        androidx.activity.compose.BackHandler(enabled = !predictiveBack && !playerPresented &&
            supportsPlaylistOverlay(sceneStack.last()) && (settings.playlistDepthRibbon || settings.playlistRecordShelf) &&
            io.github.currencortex.music.feature.library.PlaylistOverlayVisibility.visible[sceneStack.last()] == true) {
            scope.launch { container.settings.edit { it.copy(playlistDepthRibbon = false, playlistRecordShelf = false) } }
        }
        // Exit active multi-select before popping routes in both predictive-back and legacy modes.
        // pageBackOwner is disabled while multiSelectChrome.hasBackHandler is true (and
        // SearchSheetHost disables its predictive-back handler), so NavDisplay/SearchSheetHost
        // never start a predictive-back seek whose commit would return early without popping.
        // Root-hosted dialogs/popups mount dynamically in Scaffold's COUIPopupHost ahead of this
        // handler so Back still dismisses them first without exiting multi-select.
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = shouldEnableMultiSelectBackHandler(
                playerPresented = playerPresented,
                overlayBlocking = rootOverlayBlockingBack,
                multiSelectActive = multiSelectChrome.hasBackHandler,
            ),
            onBackCompleted = { multiSelectChrome.dispatchBack() },
        )
        ScaleDialog(showScale, settingsVm) { showScale = false }
        MemberDetailDialog(show = memberFocus != null, focus = shownMember, onDismiss = { memberFocus = null })
        LogExportDialog(showLogs, container.logger) { showLogs = false }
        if (announcementVisible) io.github.currencortex.music.feature.announcement.AnnouncementDialog(announcements,
            suppressByDefault = suppressReadAnnouncements, onDismiss = announcementVm::dismiss)
        LaunchedEffect(container) {
            if (BuildConfig.UPDATE_DOWNLOAD_EXPERIENCE) {
                container.desktopLyrics.ready.await()
                if (container.desktopLyrics.state.value.enabled) container.playerController.connect()
            }
        }
        if (showUpdatePreview) io.github.currencortex.music.feature.update.UpdatePreviewDialog(updatePreviewVersion,
            onDismiss = { showUpdatePreview = false }, onConfirm = { version ->
                updatePreviewVersion = version
                launchUpdates()
            })
        if (!launchBrand.active && !announcementVisible) UpdatePage(container.updates, container.updateTransfer,
            currentSong?.cover.orEmpty(), origin = updateLaunchOrigin, onPresentedChanged = { presented ->
                if (updateTransitionVisible && !presented) updateLaunchOrigin = null
                updateTransitionVisible = presented
            }, versionPreview = updatePreviewVersion, sourceCheck = container.updateSourceCheck)
        LibraryDialogs(libraryVm, ::navigateLibrary)
        ProfileDialogs(profileVm, authVm)
        if (profileMessage != null) MusicDialog("账号操作", onDismiss = { profileVm.message.value = null }) {
            Text(profileMessage.orEmpty(), style = MusicTheme.typography.bodyPrimary); MusicDialogButton("关闭", onClick = { profileVm.message.value = null })
        }
        LaunchedEffect(playerState.error) {
            playerState.error?.let { message ->
                container.errorNotices.show(message)
            }
        }
        LaunchedEffect(libraryMessage) {
            libraryMessage?.let {
                container.errorNotices.showMessage(it)
                libraryVm.message.value = null
            }
        }
        webLinkRequest?.takeIf { it.id == failedWebLinkId }?.let { failed ->
            MusicDialog("歌曲链接打开失败", onDismiss = {
                failedWebLinkId = null
                onWebLinkConsumed(failed.id)
            }) {
                Text(failedWebLinkMessage, style = MusicTheme.typography.bodyPrimary)
                MusicDialogButton("重试", onClick = {
                    failedWebLinkId = null
                    onWebLinkRetry(failed.id)
                })
            }
        }
        if (pendingPlay != null) MusicDialog("后台播放通知", onDismiss = {
            markNotificationPrompted()
            pendingPlay = null
            pendingWebLinkId?.let(onWebLinkConsumed)
            pendingWebLinkId = null
        }) {
            Text("允许通知后，可从通知栏控制播放；锁屏和蓝牙媒体控制也由播放服务提供。", style = MusicTheme.typography.bodyPrimary)
            MusicDialogButton("允许通知并播放", onClick = {
                markNotificationPrompted()
                if (Build.VERSION.SDK_INT >= 33) permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            })
            MusicDialogButton("继续播放", onClick = {
                markNotificationPrompted()
                val action = pendingPlay
                pendingPlay = null
                action?.invoke()
            })
        }
        val recommendingLyrics = io.github.currencortex.music.feature.lyrics.desktop.DesktopLyricsRecommendation(container,
            eligible = launchFinished && announcements.isEmpty() && !updateDialogVisible && pendingPlay == null)
        if (BuildConfig.CI_FEATURE_POLLS) {
            io.github.currencortex.music.feature.polls.FeaturePollPrompt(
                container, account.account?.id, sessionRevision,
                eligible = launchFinished && startupRouted && !account.loading && selected == HOME_TAB &&
                    backStack.last() == ROOT.toString() && !rootOverlayBlockingBack && !playerPresented &&
                    !searchPresented && !recommendingLyrics,
            )
        }
        }
        }
        AvatarFlightOverlay(avatarFlight)
        io.github.currencortex.music.feature.lyrics.desktop.SoundEffectIslandFallback(container)
        // 显示帧率: a developer pill over everything, tucked under the status bar by default.
        if (settings.developerMode && settings.showFrameRate) io.github.currencortex.music.ui.component.DeveloperFrameRateOverlay()
        val landingOnHome = selected == HOME_TAB && backStack.last() == ROOT.toString()
        val pageReady = launchReady && startupRouted && (!account.loading || container.nativeNetease != null) &&
            (!landingOnHome || (libraryHome.loaded && !libraryHome.loading))
        if (!launchFinished) {
            val finish = { launchBrand.active = false; launchFinished = true }
            val source = openingMedia
            if (source != null && source.media.standalone) MediaOnlyLaunch(source, launchWindowReady, finish)
            else CompositionLocalProvider(LocalLaunchSource provides source) {
                when (launchStyle) {
                    io.github.currencortex.music.data.settings.LaunchStyle.SIGNATURE -> {
                        if (launchReady) SignatureLaunchOverlay(launchUsername(account.account), launchWindowReady, onFinished = finish)
                        else LaunchPreparationOverlay(dark = true)
                    }
                    io.github.currencortex.music.data.settings.LaunchStyle.HALO -> HaloLaunchOverlay(
                        launchUsername(account.account), pageReady, launchWindowReady, onFinished = finish)
                    io.github.currencortex.music.data.settings.LaunchStyle.CLASSIC -> LaunchBrandOverlay(launchBrand, pageReady,
                        canLandOnHome = landingOnHome, windowReady = launchWindowReady, enableBlur = settings.blur, onFinished = finish)
                    io.github.currencortex.music.data.settings.LaunchStyle.NONE -> Unit
                    null -> LaunchPreparationOverlay()
                }
            }
        }
        launchPreview?.let { style ->
            val previewBrand = remember(style) { LaunchBrandState() }
            androidx.activity.compose.BackHandler { launchPreview = null }
            val source = remember { container.launchMedia.file(settings.launchMedia)?.let { LaunchSource(settings.launchMedia, it) } }
            if (source != null && source.media.standalone) MediaOnlyLaunch(source, true) { launchPreview = null }
            else CompositionLocalProvider(LocalLaunchSource provides source) {
                when (style) {
                    io.github.currencortex.music.data.settings.LaunchStyle.SIGNATURE -> SignatureLaunchOverlay(
                        launchUsername(account.account), preview = true, onFinished = { launchPreview = null })
                    io.github.currencortex.music.data.settings.LaunchStyle.HALO -> HaloLaunchOverlay(
                        launchUsername(account.account), ready = true, preview = true, onFinished = { launchPreview = null })
                    io.github.currencortex.music.data.settings.LaunchStyle.CLASSIC -> LaunchBrandOverlay(previewBrand,
                        ready = true, canLandOnHome = false, enableBlur = settings.blur, onFinished = { launchPreview = null })
                    io.github.currencortex.music.data.settings.LaunchStyle.NONE -> Unit
                }
            }
        }
        }
        }
    }
}

internal fun shouldPromptNotificationPermission(
    sdkInt: Int,
    alreadyPrompted: Boolean,
    permissionGranted: Boolean,
): Boolean = sdkInt >= 33 && !alreadyPrompted && !permissionGranted

internal fun shouldEnablePageBackDispatcher(
    predictiveBack: Boolean,
    playerPresented: Boolean,
    multiSelectActive: Boolean,
): Boolean = predictiveBack && !playerPresented && !multiSelectActive

internal fun shouldEnableSearchSheetBack(
    topRouteIsSearch: Boolean,
    playerPresented: Boolean,
    overlayBlocking: Boolean,
    multiSelectActive: Boolean,
): Boolean = topRouteIsSearch && !playerPresented && !overlayBlocking && !multiSelectActive

internal fun shouldEnableLegacyRouteBackHandler(
    backStackSize: Int,
    predictiveBack: Boolean,
    playerPresented: Boolean,
    searchCoversScene: Boolean,
    overlayBlocking: Boolean,
    multiSelectActive: Boolean,
): Boolean = backStackSize > 1 && !playerPresented && !searchCoversScene && !predictiveBack &&
    !overlayBlocking && !multiSelectActive

internal fun shouldEnableMultiSelectBackHandler(
    playerPresented: Boolean,
    overlayBlocking: Boolean,
    multiSelectActive: Boolean,
): Boolean = !playerPresented && !overlayBlocking && multiSelectActive

internal fun resolveMiniBottomInset(
    miniAvailable: Boolean,
    hideMiniForMultiSelect: Boolean,
    miniDockedInSideRail: Boolean,
    miniHeight: Dp,
): Dp = if (miniAvailable && !hideMiniForMultiSelect && !miniDockedInSideRail) miniHeight else 0.dp

internal fun resolveSearchSheetBottomInset(
    miniAvailable: Boolean,
    hideMiniForMultiSelect: Boolean,
    miniDockedInSideRail: Boolean,
    miniHeight: Dp,
    navigationBarBottom: Dp,
): Dp = resolveMiniBottomInset(
    miniAvailable = miniAvailable,
    hideMiniForMultiSelect = hideMiniForMultiSelect,
    miniDockedInSideRail = miniDockedInSideRail,
    miniHeight = miniHeight,
) + navigationBarBottom
