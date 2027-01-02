package io.github.currencortex.music.feature.player

import io.github.currencortex.music.feature.mv.matchMv
import io.github.currencortex.music.feature.mv.mvProviders
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.ui.component.nativeui.GlassMenu
import io.github.currencortex.music.ui.component.nativeui.GlassMenuItem
import io.github.currencortex.music.ui.component.nativeui.GlassMenuTags
import androidx.compose.ui.layout.boundsInWindow
import io.github.currencortex.music.data.settings.PlayerCoverStyle
import io.github.currencortex.music.data.song.DynamicCoverMedia
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.*
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.currencortex.music.ui.component.nativeui.rememberGlassBackdrop
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.*
import io.github.currencortex.music.feature.lyrics.ui.*
import io.github.currencortex.music.data.settings.LyricsWeight
import io.github.currencortex.music.data.settings.KaraokeScope
import io.github.currencortex.music.data.settings.LyricsStyle
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.share.SongShareDialog
import io.github.currencortex.music.feature.share.LyricPosterDialog
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.theme.NestedMusicTheme
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.DarkStyle
import io.github.suqi8.coui.kmp.theme.darkColorScheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

private enum class PlayerContent { COVER, LYRICS }
private data class SongLyricShare(val song: Song, val lines: List<String>, val closeSelection: () -> Unit)
private enum class PlayerOverlay { NONE, QUEUE, COMMENTS, OPTIONS, OUTPUT, MV_SOURCE, SHARE, LYRIC_POSTER, QUALITY, ACTIONS, MODE, LYRICS, WEIGHT, KARAOKE, SLEEP, AI, ROAMING, BACKGROUND, LYRICS_MANAGEMENT, IMMERSION }
internal val PlayerPagePosition = SemanticsPropertyKey<Float>("PlayerPagePosition")

@OptIn(ExperimentalLayoutApi::class)
@Composable fun PlayerScreen(vm: PlayerViewModel, onBack: () -> Unit, onToggle: () -> Unit,
    actions: (@Composable (io.github.currencortex.music.data.song.Song) -> Unit)? = null,
    onRoom: (() -> Unit)? = null, onDialogActive: (Boolean) -> Unit = {},
    onNetwork: (() -> Unit)? = null, onLike: (() -> Unit)? = null, onEqualizer: (() -> Unit)? = null,
    onAiNavigate: (String) -> Unit = {}, roamingRequest: Int = 0, roamingProvider: String? = null, onRoamingRequestConsumed: () -> Unit = {}) {
    val state by vm.state.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val isQq = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC
    val isKugou = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU
    val isQishui = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI
    val isBilibili = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI
    val playbackNetworkStatus by vm.container.playbackNetworkStatus.collectAsStateWithLifecycle()
    val requestedQuality = settings.qualityFor(queue.current?.musicSource, playbackNetworkStatus.kind)
    val mvMaxQuality = settings.mvQualityFor(playbackNetworkStatus.kind)
    val displayedQuality = if (state.song?.privateLibrary == true) state.song?.originalQualityLabel.orEmpty()
        else state.audioInfo?.label?.takeIf(String::isNotBlank)
            ?: requestedQuality.qualityLabel(isQq, isKugou, isQishui, isBilibili)
    val playbackSource = state.audioInfo?.takeIf { state.song == queue.current && !state.resolving && queue.current?.video == false }?.let { info ->
        val platform = musicSourceLabelRes(state.song?.musicSource)?.let { stringResource(it) }
        val provider = if (info.fromDownload) "已下载" else info.lxSourceId?.let { id ->
            val sources by vm.container.lxSources.state.collectAsStateWithLifecycle()
            sources.firstOrNull { it.id == id }?.name?.ifBlank { "落雪音源" } ?: "落雪音源"
        } ?: info.provider?.label ?: "匹配音源".takeIf { info.matched }
        val cacheTag = "已缓存".takeIf { info.fromCache && !info.fromDownload }
        MusicTextFormat.joinMetadata(
            platform,
            provider,
            cacheTag,
            info.resolveTimeMs?.let { "取链 ${MusicTextFormat.valueWithUnit(it, "ms")}" },
        ).ifBlank { null }
    }
    val appearance by vm.container.settings.state.collectAsStateWithLifecycle()
    val backgroundImage = remember(appearance.playerBackground) { vm.container.playerBackgrounds.file(appearance.playerBackground) }
    val songActions by vm.actions.collectAsStateWithLifecycle()
    val comments by vm.comments.collectAsStateWithLifecycle()
    val commentComposer by vm.commentComposer.collectAsStateWithLifecycle()
    val sleepState by vm.sleepTimer.state.collectAsStateWithLifecycle()
    val together by vm.together.state.collectAsStateWithLifecycle()
    val sharedQueue by vm.together.queue.collectAsStateWithLifecycle()
    val roaming by vm.container.activePersonalRoaming.state.collectAsStateWithLifecycle()
    val playbackMode = if (together.active) sharedQueue.mode else queue.mode
    val context = LocalContext.current
    // The timer can expire while the sheet is closed; report it once, on the next composition.
    LaunchedEffect(sleepState.notice) {
        sleepState.notice?.let {
            vm.container.errorNotices.showMessage(it, longDuration = true)
            vm.sleepTimer.consumeNotice()
        }
    }
    var content by rememberSaveable { mutableStateOf(PlayerContent.COVER) }
    val pager = rememberPagerState(initialPage = content.ordinal) { 2 }
    val queueMotion = remember { QueuePageMotion() }
    val pagerArtwork = remember(pager, queueMotion) { PlayerPagerArtworkTransition(
        { pager.currentPage + pager.currentPageOffsetFraction }, { queueMotion.progress }) }
    val scope = rememberCoroutineScope()
    val sidePage = remember(scope) { PlayerSidePageState(scope) }
    var sideDialog by remember { mutableStateOf(false) }
    LaunchedEffect(pager.settledPage) { content = PlayerContent.entries[pager.settledPage] }
    var overlay by rememberSaveable { mutableStateOf(PlayerOverlay.NONE) }
    var lyricShare by remember { mutableStateOf<SongLyricShare?>(null) }
    val shareLyrics: (Song, List<String>, () -> Unit) -> Unit = { song, lines, closeSelection ->
        lyricShare = SongLyricShare(song, lines, closeSelection)
        overlay = PlayerOverlay.LYRIC_POSTER
    }
    // MV: 在本页把 MV 当静音背景播放；音频仍归 MusicService，歌词时钟不变。
    var mvBackground by rememberSaveable { mutableStateOf(false) }
    val sheetProgress = LocalPlayerSheetProgress.current
    val expanded by remember(sheetProgress) { derivedStateOf { sheetProgress() >= .995f } }
    val mvSong = state.song?.takeIf { !it.video && !it.neteaseCloud && it.musicSource in mvProviders }
    val mvSongKey = mvSong?.let { "${it.musicSource}:${it.id}" }
    var mvChoice by remember(mvSongKey) { mutableStateOf<MusicSource?>(null) }
    var mvReady by remember(mvSongKey) { mutableStateOf(false) }
    val foreground by vm.container.appForeground.collectAsStateWithLifecycle()
    val mvVisible = expanded && foreground && LocalMusicPageActive.current
    LaunchedEffect(mvSongKey, mvBackground, overlay == PlayerOverlay.MV_SOURCE) {
        if (mvSongKey == null) {
            mvBackground = false
            if (overlay == PlayerOverlay.MV_SOURCE) overlay = PlayerOverlay.NONE
            return@LaunchedEffect
        }
        if (!mvReady && (mvBackground || overlay == PlayerOverlay.MV_SOURCE)) {
            mvChoice = try { vm.container.musicSettings.mvChoice(mvSongKey) } catch (_: java.io.IOException) { null }
            mvReady = true
        }
    }
    // A cancelled lookup can finish after a replacement has already started.
    val mvRequest = remember(mvBackground, mvSongKey, mvMaxQuality, mvChoice, mvReady, mvVisible, playbackNetworkStatus.kind) { Any() }
    var mvStreams by remember(mvRequest) { mutableStateOf(emptyList<PlayerMvSource>()) }
    var mvResolving by remember(mvRequest) { mutableStateOf(false) }
    LaunchedEffect(mvRequest) {
        if (!mvVisible || !mvBackground || !mvReady || mvSong == null) return@LaunchedEffect
        mvResolving = true
        try {
            val failed = mutableSetOf<PlayerMvSource>()
            var published = emptyList<PlayerMvSource>()
            var announced = false
            vm.container.matchMv(mvSong, mvMaxQuality, mvChoice) { options ->
                failed.addAll(published - mvStreams.toSet())
                mvStreams = options.filterNot { it in failed }
                published = mvStreams
                if (!announced && mvChoice != null && mvStreams.firstOrNull()?.rendition?.source != mvChoice) {
                    vm.container.errorNotices.show("首选 MV 暂不可用，已自动切换来源")
                }
                announced = true
            }
            if (mvStreams.isEmpty()) {
                mvBackground = false
                vm.container.errorNotices.show("当前画质上限内未找到匹配的 MV")
            }
        } finally { mvResolving = false }
    }
    val mvSource = mvStreams.firstOrNull()

    var requestedRoamingProvider by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(roamingRequest) {
        if (roamingRequest > 0) {
            requestedRoamingProvider = roamingProvider
            overlay = PlayerOverlay.ROAMING
            onRoamingRequestConsumed()
        }
    }
    LaunchedEffect(roaming.error) { if (roaming.active) roaming.error?.let(vm.container.errorNotices::show) }
    var queueGesture by remember { mutableStateOf(false) }
    var queueGestureJob by remember { mutableStateOf<Job?>(null) }
    var controlsRevealed by rememberSaveable { mutableStateOf(false) }
    var controlsHidden by rememberSaveable { mutableStateOf(false) }
    var controlsAutoHidden by rememberSaveable { mutableStateOf(false) }
    var revealHintHidden by rememberSaveable { mutableStateOf(false) }
    var controlsInteraction by remember { mutableIntStateOf(0) }
    var controlsReleaseCount by remember { mutableIntStateOf(0) }
    var controlsTouching by remember { mutableStateOf(false) }
    LaunchedEffect(appearance.playerCoverHideControls, settings.lyricsDisplay.hideControls) {
        controlsRevealed = false
        revealHintHidden = false
        if (!appearance.playerCoverHideControls && !settings.lyricsDisplay.hideControls) controlsAutoHidden = false
        if (!settings.lyricsDisplay.hideControls) controlsHidden = false
    }
    LaunchedEffect(pager.settledPage) {
        controlsRevealed = false
        revealHintHidden = false
        val pageAutoHide = if (pager.settledPage == PlayerContent.COVER.ordinal) {
            appearance.playerCoverHideControls
        } else {
            settings.lyricsDisplay.hideControls
        }
        if (!pageAutoHide) controlsAutoHidden = false
    }
    val menuHost = LocalSongMenu.current
    val songNavigation = rememberPlayerSongNavigation(queue.current, vm.container.musicRepository, settings.server) {
        sidePage.close()
        onAiNavigate(it)
    }
    val artistLink = Modifier.testTag("player_song_artist").clickable(
        enabled = songNavigation.artistsEnabled, role = Role.Button,
        onClickLabel = "查看歌手") { songNavigation.openArtists(false) }
    val albumLink = Modifier.testTag("player_song_title").clickable(
        enabled = songNavigation.albumEnabled && !songNavigation.albumLoading, role = Role.Button,
        onClickLabel = "查看所在专辑", onClick = songNavigation.openAlbum)
    val dismiss = {
        queueGestureJob?.cancel()
        queueGestureJob = null
        queueGesture = false
        lyricShare = null
        overlay = PlayerOverlay.NONE
    }
    LaunchedEffect(overlay, queueGesture, sidePage.active, songNavigation.dialogActive) {
        onDialogActive(overlay != PlayerOverlay.NONE || queueGesture || sidePage.active || songNavigation.dialogActive)
    }
    LaunchedEffect(overlay) { if (overlay != PlayerOverlay.AI) vm.ai.close() }
    LaunchedEffect(overlay, songActions.songId) {
        if (overlay == PlayerOverlay.COMMENTS) vm.loadComments()
    }
    DisposableEffect(Unit) { onDispose { onDialogActive(false) } }
    val indication = LocalIndication.current
    var lyricsCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var previewCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var controlsCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var wideRightPaneCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val windowLayout = LocalMusicWindowLayout.current
    val spaciousWideHint = (windowLayout.width > windowLayout.height || windowLayout.width >= 760.dp) && windowLayout.height >= 500.dp
    val puzzleCover = roaming.active && roaming.choice.code == "PUZZLE_MODE_RCMD"
    val concept = !puzzleCover && appearance.playerCoverStyle == PlayerCoverStyle.CONCEPT
    val backgroundSpeed = rememberPlayerFluidSpeed(vm.container.dockAudioLevel, state.playing,
        !concept && expanded && !sidePage.active && backgroundImage == null && appearance.playerDynamicBackground,
        queue.current, state.playbackSpeed)
    val sheetSettled by remember(sheetProgress) { derivedStateOf { sheetProgress() >= 1f } }
    val sheetDrag = LocalPlayerSheetDrag.current
    val colors = remember { darkColorScheme(primary = Color.White, onPrimary = Color(0xFF282629),
        background = Color(0xFF262428), surface = Color(0xFF262428)) }
    val queueFling = with(LocalDensity.current) { 700.dp.toPx() }
    val controlsHideDistance = with(LocalDensity.current) { 48.dp.toPx() }
    var controlsPull by remember { mutableFloatStateOf(0f) }
    val controlsDownDrag = PlayerControlsDownDrag({ controlsCoordinates }, PlayerUpDrag(
        begin = { controlsPull = 0f },
        drag = { controlsPull = (controlsPull + it).coerceAtLeast(0f) },
        end = { velocity, cancelled ->
            if (!cancelled && (controlsPull >= controlsHideDistance || (controlsPull > 0f && velocity > queueFling))) {
                controlsHidden = true; controlsRevealed = false
            }
        }))
    var queueHeight by remember { mutableFloatStateOf(1f) }
    val upDrag = PlayerUpDrag(begin = {
            queueMotion.dragged = 0f
            queueGesture = true
        }, drag = { delta ->
            queueMotion.dragged?.let { queueMotion.dragged = (it - delta / queueHeight).coerceIn(0f, 1f) }
        }, end = end@{ velocity, cancelled ->
            // Back or the queue's close gesture may already have taken over this drag.
            if (!queueGesture || queueMotion.dragged == null) return@end
            val start = queueMotion.progress
            val open = !cancelled && (if (kotlin.math.abs(velocity) > queueFling) velocity < 0 else start >= .14f)
            queueGestureJob = scope.launch {
                queueMotion.animation.snapTo(start)
                queueMotion.dragged = null
                queueMotion.animation.animateTo(if (open) 1f else 0f,
                    tween((300 * (if (open) 1 - start else start)).toInt().coerceAtLeast(120),
                        easing = CubicBezierEasing(.2f, 0f, .2f, 1f)))
                if (open) overlay = PlayerOverlay.QUEUE
                queueGesture = false
                queueGestureJob = null
            }
    })
    BoxWithConstraints(Modifier.fillMaxSize().testTag("player_screen")
        .onSizeChanged { queueHeight = it.height.toFloat().coerceAtLeast(1f) }
        .then(if (overlay == PlayerOverlay.NONE) Modifier.playerSheetDrag(fromMini = false,
            upDrag = if (expanded && !spaciousWideHint) upDrag else null,
            controlsDownDrag = if (expanded && !spaciousWideHint && pager.settledPage == PlayerContent.LYRICS.ordinal && !pager.isScrollInProgress)
                controlsDownDrag else null, enabled = !queueGesture && !sidePage.active) {
                listOfNotNull(lyricsCoordinates, previewCoordinates, wideRightPaneCoordinates)
            } else Modifier)) {
        val widePlayer = maxWidth > maxHeight || maxWidth >= 760.dp
        val spaciousWidePlayer = widePlayer && maxHeight >= 500.dp
        DisposableEffect(spaciousWidePlayer) {
            onDispose { wideRightPaneCoordinates = null }
        }
        var wideRightTab by rememberSaveable { mutableIntStateOf(0) }
        val currentSong = queue.current
        // MV changes only the backdrop. Keep the cover URL, decoder and loop position stable.
        val allowMotion = appearance.playerDynamicCover && !puzzleCover
        var appleFailed by remember(currentSong, concept, allowMotion) { mutableStateOf(false) }
        val media by key(currentSong, concept, allowMotion, appleFailed) {
            produceState<DynamicCoverMedia?>(null) {
                val song = currentSong ?: return@produceState
                if (!allowMotion) return@produceState
                val covers = vm.container.dynamicCovers
                value = if (appleFailed) covers.resolveCompactCover(song) else covers.resolve(song, concept)
            }
        }
        val fullMotion = concept && media?.isAppleMotion == true
        val immersiveCover = fullMotion || (!puzzleCover && appearance.playerCoverStyle == PlayerCoverStyle.IMMERSIVE)
        val coverMotion = rememberPlayerCoverMotion(queue.current, enabled = expanded && !immersiveCover &&
            !puzzleCover &&
            (widePlayer || pager.currentPage == 0) && !pager.isScrollInProgress &&
            queueMotion.progress == 0f && overlay == PlayerOverlay.NONE && !sidePage.active)
        val squareCover = (concept && !fullMotion) || appearance.playerCoverStyle == PlayerCoverStyle.SQUARE
        val artworkTransition = LocalPlayerArtworkTransition.current
        SideEffect {
            pagerArtwork.square = squareCover
            artworkTransition?.squareArtwork = squareCover
            pagerArtwork.immersive = immersiveCover && !widePlayer
            pagerArtwork.updateBounds()
        }
        val pageActive = LocalMusicPageActive.current
        val dynamicCoverUrl = media?.urlFor(immersiveCover)
        val onMotionFailure: (String) -> Unit = { failedUrl ->
            if (failedUrl == dynamicCoverUrl) {
                vm.container.dynamicCovers.invalidate(currentSong)
                if (fullMotion) appleFailed = true
            }
        }
        val conceptVideoAlpha = remember(dynamicCoverUrl) { mutableFloatStateOf(0f) }
        val dynamicCoverMotionAtRest by remember(widePlayer, pager, queueMotion, sidePage, sheetProgress, sheetDrag, artworkTransition) {
            derivedStateOf {
                sheetProgress() >= .995f && artworkTransition?.moving != true &&
                    (widePlayer || (pager.currentPage == 0 && !pager.isScrollInProgress)) &&
                    queueMotion.progress <= .0001f && !sidePage.active && sheetDrag?.state?.dragging != true
            }
        }
        val dynamicCoverAtRest = dynamicCoverMotionAtRest && !queueGesture && !sideDialog &&
            !songNavigation.dialogActive && (overlay == PlayerOverlay.NONE || overlay == PlayerOverlay.MV_SOURCE)
        var tossSettled by remember { mutableStateOf(true) }
        val songMotionKey = currentSong?.coverMotionKey()
        LaunchedEffect(songMotionKey, coverMotion.active, immersiveCover, widePlayer) {
            if (!immersiveCover && !widePlayer && coverMotion.active && songMotionKey != null) {
                tossSettled = false
                delay(COVER_ARC_DURATION.toLong())
                tossSettled = true
            } else {
                tossSettled = true
            }
        }
        val dynamicCoverActive = dynamicCoverUrl != null && pageActive && dynamicCoverAtRest
        val hideStatusBar = appearance.playerHideStatusBar
        PlayerSystemBars(immersive = pageActive && (widePlayer || (hideStatusBar && sheetProgress() > .05f)))
        PlayerKeepScreenOn(settings.playerKeepScreenOn && state.showPause && expanded && pageActive)
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        // Hiding the status bar must not resize the cover midway through its flight.
        // Landscape still avoids the cutout and navigation bar, including transient bars.
        val wideInsets = WindowInsets.displayCutout.union(WindowInsets.navigationBarsIgnoringVisibility)
        val wideSafeInset = with(density) { maxOf(wideInsets.getLeft(density, layoutDirection),
            wideInsets.getRight(density, layoutDirection)).toDp() }
        val wideVerticalInset = with(density) { maxOf(wideInsets.getTop(density), wideInsets.getBottom(density)).toDp() }
        val portraitTopInset = with(density) { maxOf(WindowInsets.displayCutout.getTop(density).toDp(), 8.dp) }
        LaunchedEffect(widePlayer) {
            if (widePlayer) {
                sidePage.close()
                pager.scrollToPage(PlayerContent.LYRICS.ordinal)
            }
        }
        val coverAutoHide = appearance.playerCoverHideControls
        val lyricsAutoHide = settings.lyricsDisplay.hideControls
        val coverControlsHidden = coverAutoHide && controlsAutoHidden && !controlsRevealed
        val lyricsControlsHidden = (controlsHidden || (lyricsAutoHide && controlsAutoHidden)) && !controlsRevealed
        val controlsTargetHidden = if (pager.settledPage == PlayerContent.COVER.ordinal) {
            coverControlsHidden
        } else {
            lyricsControlsHidden
        }
        val coverHideAmount = animateFloatAsState(
            if (coverControlsHidden) 1f else 0f,
            tween(260, easing = LinearOutSlowInEasing), label = "coverControls")
        val lyricsHideAmount = animateFloatAsState(
            if (lyricsControlsHidden) 1f else 0f,
            tween(260, easing = LinearOutSlowInEasing), label = "lyricsControls")
        val revealHintAlpha = animateFloatAsState(
            if (controlsTargetHidden && !revealHintHidden) 1f else 0f,
            tween(260, easing = LinearOutSlowInEasing), label = "revealControlsHint")
        // The neighbour page used to mount its complete Apple rail on the first drag frame.
        // Prepare it after the opening flight and other player transitions have settled,
        // while preserving the cheaper classic-page deferral and the immediate-swipe fallback.
        val idleForLyrics by remember(pager, queueMotion, sidePage, sheetProgress, sheetDrag, coverHideAmount, lyricsHideAmount) {
            derivedStateOf {
                sheetProgress() >= 1f && !pager.isScrollInProgress && !queueGesture &&
                    queueMotion.progress <= .0001f && !sidePage.active && !sideDialog &&
                    overlay == PlayerOverlay.NONE && sheetDrag?.state?.dragging != true &&
                    (coverHideAmount.value <= .0001f || coverHideAmount.value >= .9999f) &&
                    (lyricsHideAmount.value <= .0001f || lyricsHideAmount.value >= .9999f)
            }
        }
        LaunchedEffect(controlsTargetHidden) {
            if (!controlsTargetHidden) revealHintHidden = false
        }
        LaunchedEffect(controlsReleaseCount) {
            if (controlsReleaseCount > 0 && controlsTargetHidden && revealHintHidden) {
                revealHintHidden = false
            }
        }
        LaunchedEffect(coverAutoHide, lyricsAutoHide, pager.settledPage, pager.isScrollInProgress, expanded,
            idleForLyrics, controlsRevealed, controlsHidden, controlsAutoHidden, controlsInteraction, controlsTouching,
            overlay, widePlayer) {
            val pageAutoHide = if (pager.settledPage == PlayerContent.COVER.ordinal) coverAutoHide else lyricsAutoHide
            if (!pageAutoHide || pager.isScrollInProgress || !expanded || !idleForLyrics || controlsHidden || controlsAutoHidden ||
                controlsTouching || overlay != PlayerOverlay.NONE || widePlayer) return@LaunchedEffect
            delay(3_000)
            controlsAutoHidden = true
            controlsRevealed = false
        }
        LaunchedEffect(controlsTargetHidden, revealHintHidden, pager.isScrollInProgress, expanded,
            idleForLyrics, controlsInteraction, controlsTouching, overlay, widePlayer) {
            if (!controlsTargetHidden || revealHintHidden || pager.isScrollInProgress || !expanded ||
                !idleForLyrics || controlsTouching || overlay != PlayerOverlay.NONE || widePlayer) return@LaunchedEffect
            delay(3_000)
            revealHintHidden = true
        }
        val appleLyrics = settings.lyricsDisplay.style == LyricsStyle.APPLE_MUSIC
        var lyricsPrepared by remember { mutableStateOf(false) }
        LaunchedEffect(appleLyrics, idleForLyrics) {
            if (appleLyrics && idleForLyrics && !lyricsPrepared) {
                delay(120)
                withFrameNanos { }
                lyricsPrepared = true
            }
        }
        val pageFraction = { (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f) }
        val controlsVisibility = {
            val p = pageFraction()
            1f - (coverHideAmount.value * (1f - p) + lyricsHideAmount.value * p)
        }
        val headerVisibility = {
            val p = pageFraction()
            1f - coverHideAmount.value * (1f - p)
        }
        val openQueue: () -> Unit = { scope.launch { queueMotion.animation.snapTo(0f); overlay = PlayerOverlay.QUEUE } }
        val functions: @Composable () -> Unit = {
            PlayerSongActionsBar(vm, {
                overlay = PlayerOverlay.COMMENTS
            }, openQueue,
                { overlay = PlayerOverlay.SLEEP }, onLike, onEffects = onEqualizer,
                onOptions = if (widePlayer && !spaciousWidePlayer) null else ({ overlay = PlayerOverlay.OPTIONS }),
                onBiliLogin = { onAiNavigate("bili/account") })
        }
        val outputs = rememberPlayerOutputs(vm.container, state.playing)
        var mvAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        var outputAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        val outputBackdrop = rememberGlassBackdrop()
        val header: @Composable () -> Unit = {
            val headerAlpha = if (widePlayer) 1f else headerVisibility().coerceIn(0f, 1f)
            val headerEnabled = headerAlpha > .5f
            Box(Modifier.fillMaxWidth().height(if (widePlayer) 50.dp else 52.dp)
                .then(if (headerEnabled) Modifier else Modifier.clearAndSetSemantics {})
                .graphicsLayer { alpha = headerAlpha }) {
                Row(
                    Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlayerIconButton(PlayerIcon.COLLAPSE, "收起播放器", onBack, Modifier.testTag("navigate_back"),
                        enabled = headerEnabled)
                    if (roaming.active) {
                        val roamingPrefix = if (state.song?.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC ||
                            state.song?.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU ||
                            state.song?.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI || isBilibili)
                            "猜你喜欢" else "私人漫游"
                        Text(MusicTextFormat.joinMetadata(roamingPrefix, roaming.choice.title),
                            Modifier.widthIn(max = if (spaciousWidePlayer) 156.dp else (this@BoxWithConstraints.maxWidth / 2 - 122.dp).coerceAtLeast(40.dp)).testTag("open_roaming_modes")
                                .clip(squircleDp(16.dp))
                                .background(Color.White.copy(alpha = .08f))
                                .clickable(enabled = headerEnabled, role = Role.Button) { requestedRoamingProvider = null; overlay = PlayerOverlay.ROAMING }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            color = MusicInk.MediaSecondary,
                            style = MusicTheme.typography.chipLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                    if (spaciousWidePlayer) {
                        WidePlayerRightTabBar(
                            selected = wideRightTab,
                            queueCount = queue.songs.size,
                            onSelect = { wideRightTab = it },
                        )
                    } else {
                        PlayerOutputButton(outputs.current, headerEnabled, { outputAnchor = it }) { overlay = PlayerOverlay.OUTPUT }
                    }
                }
                Row(
                    Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (spaciousWidePlayer) {
                        PlayerOutputButton(outputs.current, headerEnabled, { outputAnchor = it }) { overlay = PlayerOverlay.OUTPUT }
                    }
                    if (mvSongKey != null && !widePlayer) {
                        PlayerIconButton(PlayerIcon.VIDEO,
                            if (mvBackground) "关闭 MV 背景" else "把 MV 当背景播放",
                            { mvBackground = !mvBackground },
                            Modifier.testTag("player_mv_background").onGloballyPositioned { mvAnchor = it.boundsInWindow() },
                            selected = mvBackground, enabled = headerEnabled, loading = mvResolving && mvSource == null,
                            onLongClick = { overlay = PlayerOverlay.MV_SOURCE }, onLongClickLabel = "选择 MV 来源")
                    }
                    PlayerIconButton(PlayerIcon.SHARE, "分享歌曲", { overlay = PlayerOverlay.SHARE }, Modifier.testTag("player_share"),
                        enabled = headerEnabled && queue.current != null)
                    if (widePlayer && !spaciousWidePlayer) {
                        PlayerIconButton(PlayerIcon.MORE, "播放与歌词设置", { overlay = PlayerOverlay.OPTIONS },
                            Modifier.testTag("lyrics_options"), enabled = headerEnabled)
                    }
                }
            }
        }
        PlayerSidePageLayout(sidePage,
            enabled = expanded && !widePlayer && !sideDialog && !songNavigation.dialogActive && overlay == PlayerOverlay.NONE && !queueGesture && sheetDrag?.state?.dragging != true,
            openingDirection = { if (kotlin.math.abs(pager.currentPageOffsetFraction) > .001f) 0f
                else if (pager.currentPage == 0) 1f else -1f },
            pagerScrolling = { pager.isScrollInProgress },
            excludedArea = { controlsCoordinates },
            side = {
                NestedMusicTheme(colors = colors, isDark = true, darkStyle = DarkStyle.Enhanced) {
                    if (sidePage.direction > 0f) PlayerListeningPage(vm.container, onPlay = sidePage::close,
                        onBinding = { sidePage.close(); onAiNavigate(when {
                            vm.container.activePersonalRoamingIsKugou -> "kugou/account"
                            vm.container.activePersonalRoamingIsQq -> "qq/account"
                            vm.container.activePersonalRoaming === vm.container.biliPersonalRoaming -> "bili/account"
                            vm.container.activePersonalRoamingIsQishui -> "qishui/account"
                            else -> "user/binding"
                        }) },
                        onListening = { sidePage.close(); onAiNavigate("user/listening") },
                        onDialogActive = { sideDialog = it })
                    else PlayerDetailsPage(
                        vm = vm,
                        song = queue.current,
                        displayedQuality = displayedQuality,
                        navigation = songNavigation,
                        aiEnabled = io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(queue.current) != null,
                        onAi = {
                            vm.openAi()
                            vm.ai.draft("请解读这首歌的创作背景和歌词含义。")
                            overlay = PlayerOverlay.AI
                        },
                        onOpenQuality = { overlay = PlayerOverlay.QUALITY },
                        onOpenLyricsManagement = queue.current?.takeUnless { it.video }?.let {
                            { overlay = PlayerOverlay.LYRICS_MANAGEMENT }
                        },
                    )
                }
            }) {
        if (concept && backgroundImage == null && appearance.playerDynamicBackground) {
            ConceptBackdrop(currentSong?.cover.orEmpty(), vm.container.dockAudioLevel,
                state.playing && !(fullMotion && dynamicCoverActive) && pageActive && expanded && !sidePage.active && !queueGesture &&
                    overlay == PlayerOverlay.NONE && !mvBackground,
                Modifier.matchParentSize())
        } else PlayerBackdrop(queue.current?.cover.orEmpty(), Modifier.matchParentSize(), backgroundImage, appearance.playerBackgroundBlur,
            active = expanded && !sidePage.active, dynamicBackground = appearance.playerDynamicBackground,
            motionSpeed = { backgroundSpeed.value })
        val mvFrame = mvSource
        if (mvBackground && mvFrame != null && !widePlayer) {
            PlayerMvBackdrop(
                mvFrame, vm.container.mvCrop,
                playing = state.playing,
                active = expanded && overlay == PlayerOverlay.NONE && !sidePage.active && !songNavigation.dialogActive,
                positionMs = state.positionMs, timelineRevision = state.timelineRevision,
                playbackSpeed = state.playbackSpeed,
                onError = { message ->
                    mvStreams = mvStreams.drop(1)
                    if (mvStreams.isEmpty() && !mvResolving) { mvBackground = false; vm.container.errorNotices.show(message) }
                },
                modifier = Modifier.matchParentSize(),
            )
        }
        // The artwork viewport uses light ink; dialogs below inherit the app appearance.
        NestedMusicTheme(colors = colors, isDark = true, darkStyle = DarkStyle.Enhanced) {
        CompositionLocalProvider(LocalIndication provides indication) {
        CompositionLocalProvider(LocalPlayerPagerArtwork provides pagerArtwork, LocalPlayerCoverMotion provides coverMotion) {
        Box(Modifier.fillMaxSize().then(if (outputBackdrop != null) Modifier.layerBackdrop(outputBackdrop) else Modifier)
            .onGloballyPositioned { pagerArtwork.root = it; pagerArtwork.updateBounds() }) {
        if (immersiveCover && !widePlayer) PlayerPagerArtwork(pagerArtwork, queue.current, drawText = false,
            concept = concept, videoAlpha = { conceptVideoAlpha.floatValue })
        if (immersiveCover && !widePlayer && dynamicCoverUrl != null) {
            val rootWidthPx = with(density) { this@BoxWithConstraints.maxWidth.toPx() }
            val rootHeightPx = with(density) { this@BoxWithConstraints.maxHeight.toPx() }
            val boundary = pagerArtwork.coverFadeEndFraction(with(density) { 12.dp.toPx() }) ?: .52f
            val imageHeightPx = if (concept) conceptHeight(rootWidthPx, rootHeightPx, boundary,
                dynamicCoverUrl == media?.tallUrl) else minOf(rootHeightPx, rootWidthPx * 1.55f)
            if (concept && backgroundImage == null && !mvBackground) {
                MotionBase(media?.previewColor, rootHeightPx * boundary,
                    { conceptVideoAlpha.floatValue * playerSheetContentAlpha(sheetProgress()) }, Modifier.matchParentSize())
            }
            ImmersiveDynamicCoverLayer(
                videoUrl = dynamicCoverUrl,
                active = dynamicCoverActive,
                instantHide = !dynamicCoverAtRest,
                httpClient = vm.container.dynamicCovers.mediaHttpClient,
                alpha = { playerSheetContentAlpha(sheetProgress()) },
                fadeEndPx = minOf(imageHeightPx, rootHeightPx * boundary),
                wideViewport = false,
                conceptAlpha = conceptVideoAlpha.takeIf { concept },
                bright = media?.previewColor?.let { Color(it).luminance() > .55f } == true,
                playing = !concept || state.playing,
                onPlaybackError = onMotionFailure,
                modifier = Modifier.fillMaxWidth().height(with(density) { imageHeightPx.toDp() }),
            )
        }
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = -size.height * queueMotion.progress }
            .onGloballyPositioned { pagerArtwork.mainPage = it; pagerArtwork.updateBounds() }) {
        if (widePlayer && immersiveCover) {
            PlayerImmersiveCover(queue.current?.cover.orEmpty(),
                Modifier.fillMaxSize().testTag("player_wide_immersive_cover"), bounds = { null }, radius = { 0f },
                immersion = { 1f }, concept = concept,
                alpha = { playerSheetContentAlpha(sheetProgress()) * (if (concept) 1f - conceptVideoAlpha.floatValue else 1f) },
                wideViewport = true)
            if (dynamicCoverUrl != null) {
                val rootWidthPx = with(density) { this@BoxWithConstraints.maxWidth.toPx() }
                val rootHeightPx = with(density) { this@BoxWithConstraints.maxHeight.toPx() }
                val imageWidthPx = if (concept) rootWidthPx else minOf(rootWidthPx * .7f, rootHeightPx * 1.4f)
                if (concept && backgroundImage == null) {
                    MotionBase(media?.previewColor, 0f,
                        { conceptVideoAlpha.floatValue * playerSheetContentAlpha(sheetProgress()) }, Modifier.matchParentSize())
                }
                ImmersiveDynamicCoverLayer(
                    videoUrl = dynamicCoverUrl,
                    active = dynamicCoverActive,
                    instantHide = !dynamicCoverAtRest,
                    httpClient = vm.container.dynamicCovers.mediaHttpClient,
                    alpha = { playerSheetContentAlpha(sheetProgress()) },
                    fadeEndPx = minOf(imageWidthPx, rootWidthPx * .5f),
                    wideViewport = true,
                    conceptAlpha = conceptVideoAlpha.takeIf { concept },
                    bright = media?.previewColor?.let { Color(it).luminance() > .55f } == true,
                    playing = !concept || state.playing,
                    onPlaybackError = onMotionFailure,
                    modifier = Modifier.width(with(density) { imageWidthPx.toDp() }).fillMaxHeight(),
                )
            }
        }
        Column(Modifier.fillMaxSize()
            .then(if (overlay == PlayerOverlay.QUEUE || queueGesture) Modifier.semantics { hideFromAccessibility() } else Modifier)
            .then(if (widePlayer) Modifier.padding(horizontal = wideSafeInset, vertical = wideVerticalInset)
                else if (hideStatusBar) Modifier.padding(top = portraitTopInset).navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Horizontal))
                else Modifier.statusBarsPadding().navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)))
            .padding(horizontal = 24.dp).testTag("player_safe_content")
            .graphicsLayer { alpha = playerSheetContentAlpha(sheetProgress()) * (1 - queueMotion.progress / .35f).coerceIn(0f, 1f) }) {
            header()
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (spaciousWidePlayer) {
                    val stageHeight = (maxHeight - 16.dp).coerceAtLeast(0.dp)
                    val stageWidth = minOf(maxWidth, 1380.dp)
                    Box(Modifier.fillMaxSize().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Row(Modifier.size(stageWidth, stageHeight).testTag("player_wide_stage"),
                            horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
                            WideSimultaneousControlPane(
                                vm = vm,
                                modifier = Modifier.weight(0.45f).fillMaxHeight(),
                                immersive = immersiveCover,
                                squareCover = squareCover,
                                dynamicCoverUrl = dynamicCoverUrl,
                                dynamicCoverActive = dynamicCoverActive,
                                dynamicCoverAtRest = dynamicCoverAtRest,
                                onToggle = onToggle,
                                functions = functions,
                                artistLink = artistLink,
                                albumLink = albumLink,
                                displayedQuality = displayedQuality,
                                canSelectQuality = state.mode == PlayerMode.LOCAL && state.song?.privateLibrary != true,
                                onOpenQuality = { overlay = PlayerOverlay.QUALITY },
                                onOpenQueue = { wideRightTab = 1 },
                                sourceSummary = playbackSource,
                            )
                            Box(Modifier.weight(0.55f).fillMaxHeight()
                                .onGloballyPositioned { wideRightPaneCoordinates = it }
                                .testTag("player_wide_right_pane")) {
                                when (wideRightTab) {
                                    1 -> WidePlayerInlineQueue(
                                        vm = vm,
                                        onOpenMode = { overlay = PlayerOverlay.MODE },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    2 -> PlayerDetailsPage(
                                        vm = vm,
                                        song = queue.current,
                                        displayedQuality = displayedQuality,
                                        navigation = songNavigation,
                                        aiEnabled = io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(queue.current) != null,
                                        onAi = {
                                            vm.openAi()
                                            vm.ai.draft("请解读这首歌的创作背景和歌词含义。")
                                            overlay = PlayerOverlay.AI
                                        },
                                        onOpenQuality = { overlay = PlayerOverlay.QUALITY },
                                        onOpenLyricsManagement = queue.current?.takeUnless { it.video }?.let {
                                            { overlay = PlayerOverlay.LYRICS_MANAGEMENT }
                                        },
                                        embedded = true,
                                    )
                                    else -> LyricsPanel(vm, Modifier.fillMaxSize()
                                        .onGloballyPositioned { lyricsCoordinates = it },
                                        active = sheetSettled, minimal = false,
                                        prepare = appleLyrics && lyricsPrepared, onShareLyrics = shareLyrics)
                                }
                            }
                        }
                    }
                } else if (widePlayer) {
                    val stageHeight = (maxHeight - 16.dp).coerceAtLeast(0.dp)
                    val stageWidth = minOf(maxWidth, stageHeight * 2.7f, 1000.dp)
                    Box(Modifier.fillMaxSize().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Row(Modifier.size(stageWidth, stageHeight).testTag("player_wide_stage"),
                            horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                            WideCoverContent(
                                vm = vm,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                immersive = immersiveCover,
                                squareCover = squareCover,
                                dynamicCoverUrl = dynamicCoverUrl,
                                dynamicCoverActive = dynamicCoverActive,
                                dynamicCoverAtRest = dynamicCoverAtRest,
                            )
                            HorizontalPager(pager, Modifier.weight(1f).fillMaxHeight().testTag("player_wide_pager")
                                .semantics { this[PlayerPagePosition] = pager.currentPage + pager.currentPageOffsetFraction },
                                beyondViewportPageCount = 1,
                                userScrollEnabled = expanded && !sidePage.active && sheetDrag?.state?.dragging != true,
                                flingBehavior = PagerDefaults.flingBehavior(pager,
                                    snapAnimationSpec = tween(240, easing = LinearOutSlowInEasing))) { page ->
                                Box(Modifier.fillMaxSize().then(if (pager.currentPage != page && !pager.isScrollInProgress)
                                    Modifier.clearAndSetSemantics {} else Modifier)) {
                                    if (page == 0) WideControlsContent(vm, onToggle, functions, artistLink, albumLink, playbackSource)
                                    else LyricsPanel(vm, Modifier.fillMaxSize()
                                        .onGloballyPositioned { lyricsCoordinates = it },
                                        // Rasterizing the lyric rail competes with the mini-cover flight.
                                        // Reveal it after expansion; LyricsPanel retains it while collapsing.
                                        active = sheetSettled && (pager.currentPage == 1 || pager.isScrollInProgress), minimal = true,
                                        prepare = appleLyrics && lyricsPrepared, onShareLyrics = shareLyrics)
                                }
                            }
                        }
                    }
                } else Column(Modifier.fillMaxSize().pointerInput(coverAutoHide || lyricsAutoHide || controlsHidden) {
                    if (coverAutoHide || lyricsAutoHide || controlsHidden) {
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.any { it.pressed && !it.previousPressed }) {
                                        controlsTouching = true
                                        controlsInteraction++
                                    }
                                    if (event.changes.any { !it.pressed && it.previousPressed }) {
                                        controlsInteraction++
                                        controlsReleaseCount++
                                        controlsTouching = false
                                    }
                                }
                            }
                        } finally {
                            controlsTouching = false
                        }
                    }
                }) {
                    Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { pagerArtwork.container = it; pagerArtwork.updateBounds() }) {
                    HorizontalPager(pager, Modifier.fillMaxSize().testTag("player_content_pager")
                        .semantics { this[PlayerPagePosition] = pager.currentPage + pager.currentPageOffsetFraction },
                        beyondViewportPageCount = 1,
                        userScrollEnabled = expanded && (!sidePage.active || sidePage.pagerDragging) && sheetDrag?.state?.dragging != true,
                        overscrollEffect = null,
                        flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(240, easing = LinearOutSlowInEasing))) { page ->
                        Box(Modifier.fillMaxSize().then(if (pager.currentPage != page && !pager.isScrollInProgress)
                            Modifier.clearAndSetSemantics {} else Modifier).onGloballyPositioned {
                            if (page == 0) pagerArtwork.coverPage = it else pagerArtwork.lyricsPage = it
                            pagerArtwork.updateBounds()
                        }) {
                        if (page == 1) Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)
                                .testTag("player_lyrics_header"), verticalAlignment = Alignment.CenterVertically) {
                                PlayerArtwork(queue.current?.cover.orEmpty(), Modifier.size(46.dp).testTag("player_lyrics_cover"), pixels = 800,
                                    pagerRole = PlayerPagerArtworkRole.LYRICS)
                                Column(Modifier.weight(1f).padding(start = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                                    PlayerSongText(queue.current?.name ?: "还没有选择歌曲", albumLink, role = PlayerPagerArtworkRole.LYRICS,
                                        color = MusicInk.MediaPrimary, style = MusicTheme.typography.playerHeaderTitle,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    PlayerSongText(queue.current?.artists.orEmpty(), artistLink, role = PlayerPagerArtworkRole.LYRICS,
                                        subtitle = true, color = MusicInk.MediaSecondary, style = MusicTheme.typography.playerHeaderArtist,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            LyricsPanel(vm, Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { lyricsCoordinates = it },
                                active = pager.currentPage == 1 || pager.isScrollInProgress,
                                expandLyricsWindow = controlsHidden ||
                                    (lyricsAutoHide && controlsAutoHidden && !controlsRevealed),
                                prepare = appleLyrics && lyricsPrepared, onShareLyrics = shareLyrics)
                        } else CoverContent(vm, Modifier.fillMaxSize(), transitionTarget = pager.currentPage == 0,
                            active = pager.currentPage == 0 || pager.isScrollInProgress,
                            pagerRole = PlayerPagerArtworkRole.COVER,
                            immersive = immersiveCover, artistLink = artistLink, albumLink = albumLink,
                            onPreviewCoordinates = { previewCoordinates = it },
                            onStageTap = if (coverAutoHide) ({
                                val hidden = controlsAutoHidden && !controlsRevealed
                                controlsAutoHidden = !hidden
                                controlsRevealed = hidden
                            }) else null)
                        }
                    }
                    }
                    Column(Modifier.fillMaxWidth().testTag("player_controls")
                        .onGloballyPositioned { controlsCoordinates = it }) {
                        PlayerControlsRegion(controlsVisibility) { functions() }
                        PlayerControlsRegion(controlsVisibility, Modifier.testTag("player_transport_transition")) {
                            PlayerTransport(vm, onToggle, quality = {
                                Text(displayedQuality,
                                    Modifier.testTag("open_quality_sheet")
                                        .clickable(enabled = state.mode == PlayerMode.LOCAL && state.song?.privateLibrary != true, role = Role.Button) {
                                            overlay = PlayerOverlay.QUALITY
                                        }.padding(horizontal = 8.dp), color = MusicInk.MediaSecondary,
                                    style = MusicTheme.typography.chipLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }, leadingAction = { PlayerPlaybackModeButton(vm) }, trailingAction = { PlayerQueueButton(vm, openQueue) },
                                sourceSummary = playbackSource)
                        }
                    }
                }
            }
            if (!widePlayer) {
                PlayerControlsRegion({ 1f - controlsVisibility() }) {
                    val hintAlpha = revealHintAlpha.value.coerceIn(0f, 1f)
                    val hintEnabled = hintAlpha > .5f
                    Box(Modifier.fillMaxWidth().height(48.dp)
                        .then(if (!hintEnabled) Modifier.pointerInput(coverAutoHide) {
                            detectTapGestures(onTap = {
                                if (pager.settledPage == PlayerContent.COVER.ordinal && coverAutoHide) {
                                    controlsAutoHidden = false; controlsRevealed = true; revealHintHidden = false
                                } else {
                                    revealHintHidden = false
                                }
                            })
                        } else Modifier),
                        contentAlignment = Alignment.Center) {
                        Text("显示控制面板", color = MusicInk.MediaSecondary, style = MusicTheme.typography.chipLabel,
                            modifier = Modifier.testTag("lyrics_reveal_controls")
                                .then(if (hintEnabled) Modifier else Modifier.clearAndSetSemantics {})
                                .graphicsLayer { alpha = hintAlpha }
                                .clickable(enabled = hintEnabled, role = Role.Button) {
                                    controlsHidden = false; controlsAutoHidden = false; controlsRevealed = true; revealHintHidden = false
                                }
                                .padding(horizontal = 24.dp, vertical = 14.dp))
                    }
                }
            }
        }
        }
        if (queueGesture || overlay == PlayerOverlay.QUEUE)
            PlaybackQueuePage(vm, queueMotion, false, "player_queue_sheet", dismiss, actions)
        if (!widePlayer && !puzzleCover) {
            if (immersiveCover) {
                PlayerPagerSongText(pagerArtwork)
            } else {
                PlayerPagerArtwork(pagerArtwork, queue.current)
                val settledBounds = pagerArtwork.settledCoverBounds()
                if (dynamicCoverUrl != null && settledBounds != null && !settledBounds.isEmpty) {
                    val cornerPx = settledBounds.size.minDimension * if (squareCover) .05f else .5f
                    DynamicCoverVideo(
                        videoUrl = dynamicCoverUrl,
                        compactLoop = true,
                        active = dynamicCoverActive,
                        visible = dynamicCoverActive && tossSettled,
                        instantHide = !dynamicCoverAtRest,
                        httpClient = vm.container.dynamicCovers.mediaHttpClient,
                        onPlaybackError = onMotionFailure,
                        modifier = Modifier
                            .offset { IntOffset(settledBounds.left.roundToInt(), settledBounds.top.roundToInt()) }
                            .size(
                                width = with(density) { settledBounds.width.toDp() },
                                height = with(density) { settledBounds.height.toDp() },
                            )
                            .clip(squircleDp(with(density) { cornerPx.toDp() })),
                    )
                }
            }
        }
        }
        }
        }
        }
        }
        NestedMusicTheme(colors = colors, isDark = true, darkStyle = DarkStyle.Enhanced) {
            if (mvSongKey != null) {
                val choices = listOf<MusicSource?>(null) + mvProviders.keys
                val items = choices.map { source ->
                    GlassMenuItem(source?.name ?: "auto", mvProviders[source] ?: "自动择优",
                        checked = mvChoice == source, enabled = mvReady,
                        subtitle = if (source != null && source == mvSource?.rendition?.source) "正在播放" else null,
                        onClick = {
                            mvChoice = source
                            mvBackground = true
                            scope.launch {
                                try { vm.container.musicSettings.setMvChoice(mvSongKey, source) }
                                catch (_: java.io.IOException) { vm.container.errorNotices.show("MV 来源未能保存") }
                            }
                        })
                }
                val menu = if (!mvBackground) items else items + GlassMenuItem(
                    "disable", "关闭 MV 背景", MusicIcons.Close, separated = true,
                    onClick = { mvBackground = false; dismiss() })
                GlassMenu(overlay == PlayerOverlay.MV_SOURCE, { if (!it) dismiss() }, menu, mvAnchor, outputBackdrop,
                    tags = GlassMenuTags("player_mv_panel", "player_mv_dismiss", "player_mv_choice"),
                    menuWidth = 236.dp, centerBelowAnchor = true, showDividers = false, toolbar = {})
            }
            PlayerOutputPicker(vm.container, outputs, outputAnchor,
                expanded && pageActive && !sidePage.active && !queueGesture && overlay == PlayerOverlay.NONE &&
                    (widePlayer || headerVisibility() > .5f),
                overlay == PlayerOverlay.OUTPUT, dismiss, outputBackdrop)
        }
        BackHandler(enabled = sidePage.active && !sideDialog && overlay == PlayerOverlay.NONE && !queueGesture) { sidePage.close() }
        when (overlay) {
            PlayerOverlay.NONE, PlayerOverlay.OUTPUT, PlayerOverlay.MV_SOURCE -> Unit
            PlayerOverlay.BACKGROUND -> PlayerBackgroundDialog(vm.container, dismiss)
            PlayerOverlay.LYRICS_MANAGEMENT -> queue.current?.let { PlayerLyricsManagementDialog(vm.container, it, dismiss) }
            PlayerOverlay.SHARE -> queue.current?.let { SongShareDialog(it, dismiss) }
            PlayerOverlay.LYRIC_POSTER -> lyricShare?.let { share ->
                LyricPosterDialog(share.song, share.lines, onDismiss = dismiss, onShareLaunched = {
                    share.closeSelection()
                    dismiss()
                })
            }
            PlayerOverlay.COMMENTS -> PlayerCommentsDialog(comments, dismiss, { vm.loadComments() }, { vm.loadComments(more = true) },
                commentComposer, vm::onCommentEdited, vm::replyTo, vm::sendComment,
                vm::selectCommentSort, vm::loadCommentReplies, vm::likeComment, vm::deleteComment,
                title = when (queue.current?.musicSource) {
                    io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC -> "QQ 音乐评论"
                    io.github.currencortex.music.data.song.MusicSource.KUGOU -> "酷狗评论"
                    io.github.currencortex.music.data.song.MusicSource.QISHUI -> "汽水音乐评论"
                    io.github.currencortex.music.data.song.MusicSource.BILIBILI -> "哔哩哔哩评论"
                    else -> "网易云评论"
                },
                fallbackUser = when (queue.current?.musicSource) {
                    io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC -> "QQ 音乐用户"
                    io.github.currencortex.music.data.song.MusicSource.KUGOU -> "酷狗用户"
                    io.github.currencortex.music.data.song.MusicSource.QISHUI -> "汽水音乐用户"
                    io.github.currencortex.music.data.song.MusicSource.BILIBILI -> "哔哩哔哩用户"
                    else -> "网易云用户"
                }, readOnly = isQishui, showRecommended = !isBilibili)
            PlayerOverlay.QUEUE -> Unit
            PlayerOverlay.ROAMING -> {
                val container = vm.container
                val station = when (requestedRoamingProvider) {
                    "lib" -> container.personalRoaming
                    "qq" -> container.qqMusicPersonalRoaming
                    "kugou" -> container.kugouPersonalRoaming
                    "bili" -> container.biliPersonalRoaming
                    "qishui" -> container.qishuiPersonalRoaming
                    else -> container.activePersonalRoaming
                }
                io.github.currencortex.music.feature.roaming.PersonalRoamingDialog(container, dismiss, station) {
                    onAiNavigate(when (station) {
                        container.kugouPersonalRoaming -> "kugou/account"
                        container.qqMusicPersonalRoaming -> "qq/account"
                        container.biliPersonalRoaming -> "bili/account"
                        container.qishuiPersonalRoaming -> "qishui/account"
                        else -> "user/binding"
                    })
                }
            }
            PlayerOverlay.MODE -> MusicChoiceDialog("播放模式", dismiss) {
                PlaybackMode.entries.filter { !together.active || it != PlaybackMode.HEART }.forEach { mode -> MusicDialogChoiceRow(mode.label, mode == playbackMode,
                    onClick = { vm.setPlaybackMode(mode); overlay = PlayerOverlay.QUEUE },
                    enabled = (if (together.active) !together.busy else state.mode == PlayerMode.LOCAL) && (mode != PlaybackMode.HEART ||
                        io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(queue.current) != null),
                    modifier = Modifier.testTag("playback_mode_${mode.name}").semantics { selected = mode == playbackMode }) }
            }
            PlayerOverlay.QUALITY -> AudioQualitySheet(requestedQuality, vm::quality, dismiss, state.mode == PlayerMode.LOCAL,
                onNetwork = onNetwork, song = queue.current, insights = vm.container.musicRepository.insights,
                audioInfo = state.audioInfo, sourceSummary = playbackSource, onRefresh = if (state.mode == PlayerMode.LOCAL && !state.resolving &&
                    state.song?.musicSource in setOf(io.github.currencortex.music.data.song.MusicSource.NETEASE,
                        io.github.currencortex.music.data.song.MusicSource.QISHUI,
                        io.github.currencortex.music.data.song.MusicSource.BILIBILI))
                    ({ vm.container.playerController.refreshSource() }) else null, container = vm.container,
                onEffects = if (onEqualizer != null) ({ dismiss(); onEqualizer() }) else null,
                onAccount = when (queue.current?.musicSource) {
                    io.github.currencortex.music.data.song.MusicSource.NETEASE -> ({ dismiss(); onAiNavigate("user/binding") })
                    io.github.currencortex.music.data.song.MusicSource.QISHUI -> ({ dismiss(); onAiNavigate("qishui/account") })
                    io.github.currencortex.music.data.song.MusicSource.BILIBILI -> ({ dismiss(); onAiNavigate("bili/account") })
                    else -> null
                })
            PlayerOverlay.ACTIONS -> if (queue.current != null) MusicChoiceDialog("歌曲操作", dismiss) { actions?.invoke(queue.current!!) }
            PlayerOverlay.OPTIONS -> MusicChoiceDialog("播放与歌词", dismiss) {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(queue.current) != null)
                    MusicDestinationRow("问AI", summary = "了解这首歌 · 私有对话", modifier = Modifier.testTag("open_player_ai"),
                        onClick = { vm.openAi(); overlay = PlayerOverlay.AI })
                MusicDestinationRow(if (content == PlayerContent.LYRICS) {
                    if (widePlayer) "显示控制栏" else "显示封面"
                } else "显示歌词",
                    modifier = Modifier.testTag("open_lyrics"), onClick = {
                        dismiss()
                        scope.launch { pager.animateScrollToPage(if (pager.targetPage == 0) 1 else 0,
                            animationSpec = tween(260, easing = LinearOutSlowInEasing)) }
                    })
                if (controlsRevealed && (if (content == PlayerContent.COVER) coverAutoHide else lyricsAutoHide) && !widePlayer)
                    MusicDestinationRow("隐藏控制面板", modifier = Modifier.testTag("lyrics_conceal_controls"),
                        onClick = { controlsAutoHidden = true; controlsRevealed = false; dismiss() })
                if (actions != null && queue.current != null) MusicDestinationRow("歌曲操作", onClick = {
                    val song = queue.current ?: return@MusicDestinationRow
                    if (menuHost == null) overlay = PlayerOverlay.ACTIONS
                    else { dismiss(); menuHost(SongMenu(song, {}, {}, {}, extra = { actions(song) }, transport = false)) }
                })
                MusicDestinationRow("播放音质", summary = displayedQuality, onClick = { overlay = PlayerOverlay.QUALITY }, enabled = state.mode == PlayerMode.LOCAL && state.song?.privateLibrary != true)
                MusicDestinationRow("播放背景", summary = if (backgroundImage != null) "自定义图片 · 模糊 ${appearance.playerBackgroundBlur.toInt()}%"
                    else if (appearance.playerDynamicBackground) "流动背景 · 跟随歌曲封面"
                    else "封面毛玻璃 · 模糊 ${appearance.playerBackgroundBlur.toInt()}%",
                    modifier = Modifier.testTag("open_player_background"), onClick = { overlay = PlayerOverlay.BACKGROUND })
                if (!widePlayer) MusicDestinationRow("沉浸显示",
                    summary = listOfNotNull(
                        if (appearance.playerHideStatusBar) "隐藏状态栏" else null,
                        if (coverAutoHide) "封面自动隐藏" else null,
                        if (lyricsAutoHide) "歌词自动隐藏" else null
                    ).ifEmpty { listOf("关闭") }.joinToString(" · "),
                    modifier = Modifier.testTag("open_player_immersion"),
                    onClick = { overlay = PlayerOverlay.IMMERSION })
                MusicDestinationRow(if (queue.current?.musicSource in setOf(
                        io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC,
                        io.github.currencortex.music.data.song.MusicSource.KUGOU,
                        io.github.currencortex.music.data.song.MusicSource.QISHUI) || isBilibili) "猜你喜欢" else "私人漫游",
                    summary = if (roaming.active) roaming.choice.title else "推荐歌曲",
                    modifier = Modifier.testTag("open_player_roaming"), onClick = { requestedRoamingProvider = null; overlay = PlayerOverlay.ROAMING })
                if (onEqualizer != null) MusicDestinationRow("音效", onClick = { dismiss(); onEqualizer() },
                    modifier = Modifier.testTag("open_player_equalizer"))
                MusicDestinationRow("播放模式", summary = playbackMode.label, onClick = { overlay = PlayerOverlay.MODE }, enabled = state.mode == PlayerMode.LOCAL || (together.active && !together.busy))
                MusicDestinationRow("定时关闭", summary = sleepSummary(sleepState), modifier = Modifier.testTag("open_sleep_timer"),
                    onClick = { overlay = PlayerOverlay.SLEEP })
                SettingsSwitch("屏幕常亮", settings.playerKeepScreenOn, vm::playerKeepScreenOn,
                    Modifier.testTag("player_keep_screen_on"), summary = "播放时保持屏幕常亮")
                MusicDestinationRow("歌词显示", summary = "${settings.lyricsDisplay.style.label} · ${settings.lyricsFont.label} · 字号 ${settings.lyricsFontSize.toInt()}",
                    modifier = Modifier.testTag("open_lyrics_display"), onClick = { overlay = PlayerOverlay.LYRICS })
                if (queue.current != null && queue.current?.video != true)
                    MusicDestinationRow(if (isBilibili) "字幕管理" else "歌词管理",
                        summary = if (isBilibili) "AI 字幕语言 · 单曲偏移 · 导入导出" else "来源 · 在线匹配 · 单曲偏移 · 导入导出",
                        modifier = Modifier.testTag("open_lyrics_management"), onClick = { overlay = PlayerOverlay.LYRICS_MANAGEMENT })
                if (onRoom != null && !isBilibili && state.song?.privateLibrary != true &&
                    state.song?.musicSource !in setOf(io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC,
                        io.github.currencortex.music.data.song.MusicSource.KUGOU,
                        io.github.currencortex.music.data.song.MusicSource.QISHUI)) MusicDestinationRow(if (state.mode == PlayerMode.ROOM) "房间控制" else "一起听", onClick = { dismiss(); onRoom() })
                }
            }
            PlayerOverlay.AI -> PlayerAiDialog(vm.ai, dismiss) { card ->
                vm.ai.close(); dismiss()
                if (card.type == "song") vm.playAiCard(card)
                else onAiNavigate("lib/${if (card.type == "playlist") "ncmplaylist" else card.type}/${card.id}")
            }
            PlayerOverlay.WEIGHT -> MusicChoiceDialog("歌词字重", { overlay = PlayerOverlay.LYRICS }) {
                LyricsWeight.entries.forEach { weight ->
                    MusicDialogChoiceRow(weight.label, weight == settings.lyricsWeight,
                        modifier = Modifier.testTag("lyrics_weight_${weight.name}"),
                        onClick = { vm.lyricsWeight(weight); overlay = PlayerOverlay.LYRICS })
                }
            }
            PlayerOverlay.KARAOKE -> MusicChoiceDialog("卡拉OK（逐字）歌词动画兼容策略", { overlay = PlayerOverlay.LYRICS }) {
                KaraokeScope.entries.forEach { scope ->
                    MusicDialogChoiceRow(scope.label, scope == settings.lyricsDisplay.karaokeScope,
                        summary = when (scope) {
                            KaraokeScope.CURRENT -> "只对正在播放的行逐字高亮"
                            KaraokeScope.ALL -> "所有含逐字时间的可见行跟随进度高亮"
                            KaraokeScope.ALWAYS -> "全部行启用；普通歌词按行时长近似扫亮"
                        },
                        modifier = Modifier.testTag("karaoke_scope_${scope.name}"),
                        onClick = { vm.lyricsDisplay { it.copy(karaokeScope = scope) }; overlay = PlayerOverlay.LYRICS })
                }
            }
            PlayerOverlay.SLEEP -> SleepTimerSheet(vm.sleepTimer, dismiss)
            PlayerOverlay.LYRICS -> {
                val lyrics by vm.lyrics.collectAsStateWithLifecycle()
                val song by vm.currentSong.collectAsStateWithLifecycle()
                val currentLyric = currentSettingsLyric(lyrics, state, song, settings.lyricsOffsetMs)
                MusicDialog("歌词显示", dismiss) {
                    LyricsDisplaySettings(settings.lyricsFontSize, vm::lyricsFontSize, settings.lyricsWeight, { overlay = PlayerOverlay.WEIGHT },
                        settings.lyricsDisplay, vm::lyricsDisplay, { overlay = PlayerOverlay.KARAOKE },
                        settings.lyricsFont, settings.lyricsFontFile, vm::lyricsFont, vm::lyricsFontFile, currentLyric)
                }
            }
            PlayerOverlay.IMMERSION -> MusicDialog("沉浸显示", dismiss) {
                Column(Modifier.fillMaxWidth()) {
                    SettingsSwitch("动态封面", appearance.playerDynamicCover,
                        onCheckedChange = { checked ->
                            scope.launch { vm.container.settings.edit { it.copy(playerDynamicCover = checked) } }
                        },
                        modifier = Modifier.testTag("player_immersion_dynamic_cover"),
                        summary = "支持时展示动态封面视频，无动态封面时自动显示静态封面")
                    SettingsSwitch("隐藏状态栏", appearance.playerHideStatusBar,
                        onCheckedChange = { checked ->
                            scope.launch { vm.container.settings.edit { it.copy(playerHideStatusBar = checked) } }
                        },
                        modifier = Modifier.testTag("player_immersion_status_bar"),
                        summary = "在全屏播放界面隐藏顶部状态栏，下拉屏幕顶部可临时查看")
                    SettingsSwitch("封面页自动隐藏控制栏", appearance.playerCoverHideControls,
                        onCheckedChange = { checked ->
                            scope.launch { vm.container.settings.edit { it.copy(playerCoverHideControls = checked) } }
                        },
                        modifier = Modifier.testTag("player_immersion_cover_controls"),
                        summary = "3\u00A0秒无操作自动收起顶部栏与底部控制栏，轻触封面或底部提示可呼出")
                    SettingsSwitch("歌词页自动隐藏控制栏", settings.lyricsDisplay.hideControls,
                        onCheckedChange = { checked -> vm.lyricsDisplay { it.copy(hideControls = checked) } },
                        modifier = Modifier.testTag("player_immersion_lyrics_controls"),
                        summary = "在歌词页播放时自动隐藏底部控制栏，上拉或点按可显示")
                }
            }
        }
    }
}

@Composable private fun CoverContent(vm: PlayerViewModel, modifier: Modifier, transitionTarget: Boolean = true,
    active: Boolean = true, pagerRole: PlayerPagerArtworkRole? = null, showPreview: Boolean = true,
    immersive: Boolean = false, artistLink: Modifier = Modifier, albumLink: Modifier = Modifier,
    onPreviewCoordinates: (LayoutCoordinates) -> Unit = {}, onStageTap: (() -> Unit)? = null) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val song = queue.current
    val roaming by vm.container.activePersonalRoaming.state.collectAsStateWithLifecycle()
    BoxWithConstraints(modifier.fillMaxWidth()
        .then(if (onStageTap != null) Modifier.pointerInput(onStageTap) {
            detectTapGestures(onTap = { onStageTap() })
        } else Modifier)) {
        val coverSize = minOf(maxWidth * .92f, (maxHeight - if (showPreview) 200.dp else 128.dp).coerceAtLeast(72.dp), 360.dp)
        Column(Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val puzzle = roaming.active && roaming.choice.code == "PUZZLE_MODE_RCMD"
            if (immersive) {
                Spacer(Modifier.weight(1f))
                // Retain an endpoint owner; the drawing bounds use the entire player viewport.
                PlayerArtwork(song?.cover.orEmpty(), Modifier.size(1.dp).testTag("player_cover").graphicsLayer { alpha = 0f },
                    transitionTarget = transitionTarget, pagerRole = pagerRole)
            } else if (puzzle) Box(Modifier.size(coverSize)) {
                PlayerArtwork(song?.cover.orEmpty(), Modifier.fillMaxSize().testTag("player_cover")
                    .graphicsLayer { alpha = 0f }, transitionTarget = transitionTarget)
                io.github.currencortex.music.feature.roaming.RoamingCoverPuzzle(song?.cover.orEmpty(), song?.id, showCaption = false)
            } else PlayerArtwork(song?.cover.orEmpty(), Modifier.size(coverSize).testTag("player_cover"),
                transitionTarget = transitionTarget, pagerRole = pagerRole)
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                // A long title scrolls instead of wrapping, so the cover block keeps its height.
                PlayerMarqueeText(song?.name ?: "还没有选择歌曲", albumLink, role = pagerRole, color = MusicInk.MediaPrimary,
                    style = MusicTheme.typography.playerTitle)
                PlayerMarqueeText(song?.artists.orEmpty(), artistLink, role = pagerRole, subtitle = true,
                    color = MusicInk.MediaSecondary, style = MusicTheme.typography.playerArtist)
            }
            if (showPreview) CoverLyricPreview(vm, Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                .onGloballyPositioned(onPreviewCoordinates), active)
        }
    }
}

/** Artwork stays at the center of its pane while controls and lyrics slide beside it. */
@Composable private fun WideCoverContent(
    vm: PlayerViewModel,
    modifier: Modifier,
    immersive: Boolean,
    squareCover: Boolean,
    dynamicCoverUrl: String?,
    dynamicCoverActive: Boolean,
    dynamicCoverAtRest: Boolean,
) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val roaming by vm.container.activePersonalRoaming.state.collectAsStateWithLifecycle()
    BoxWithConstraints(modifier.fillMaxWidth().testTag("player_wide_cover_content")) {
        val coverSize = minOf(maxWidth * .96f, (maxHeight - 8.dp).coerceAtLeast(0.dp), 360.dp)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val puzzle = roaming.active && roaming.choice.code == "PUZZLE_MODE_RCMD"
            if (puzzle) Box(Modifier.size(coverSize)) {
                PlayerArtwork(queue.current?.cover.orEmpty(), Modifier.fillMaxSize().testTag("player_cover")
                    .graphicsLayer { alpha = 0f })
                io.github.currencortex.music.feature.roaming.RoamingCoverPuzzle(queue.current?.cover.orEmpty(), queue.current?.id, showCaption = false)
            } else if (!immersive) Box(Modifier.size(coverSize)) {
                PlayerArtwork(queue.current?.cover.orEmpty(), Modifier.matchParentSize().testTag("player_cover"))
                if (dynamicCoverUrl != null) {
                    DynamicCoverVideo(
                        videoUrl = dynamicCoverUrl,
                        compactLoop = true,
                        active = dynamicCoverActive,
                        visible = dynamicCoverActive,
                        instantHide = !dynamicCoverAtRest,
                        httpClient = vm.container.dynamicCovers.mediaHttpClient,
                        onPlaybackError = { vm.container.dynamicCovers.invalidate(queue.current) },
                        modifier = Modifier
                            .matchParentSize()
                            .clip(if (squareCover) RoundedCornerShape(5) else CircleShape),
                    )
                }
            }
        }
    }
}

@Composable private fun ImmersiveDynamicCoverLayer(
    videoUrl: String,
    active: Boolean,
    instantHide: Boolean,
    httpClient: okhttp3.OkHttpClient,
    alpha: () -> Float,
    fadeEndPx: Float,
    wideViewport: Boolean,
    conceptAlpha: MutableFloatState?,
    bright: Boolean,
    playing: Boolean,
    onPlaybackError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    DynamicCoverVideo(
        videoUrl = videoUrl,
        active = active,
        instantHide = instantHide,
        playing = playing,
        frameAlpha = conceptAlpha,
        httpClient = httpClient,
        onPlaybackError = onPlaybackError,
        modifier = modifier
            .graphicsLayer {
                this.alpha = alpha()
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                if (conceptAlpha != null && !wideViewport) {
                    val maskHeight = portraitVideoMaskHeight(size.height, fadeEndPx)
                    if (maskHeight <= 0f) {
                        drawRect(Color.Transparent, blendMode = BlendMode.Clear)
                        return@drawWithContent
                    }
                    drawRect(Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = if (bright) .4f else .32f), Color.Transparent),
                        endY = 90.dp.toPx(),
                    ))
                    drawRect(Brush.verticalGradient(
                        0f to Color.Transparent,
                        (56.dp.toPx() / maskHeight).coerceAtMost(.44f) to Color.White,
                        .45f to Color.White,
                        .70f to Color.White.copy(alpha = .30f),
                        PortraitVideoClearStop to Color.Transparent,
                        endY = maskHeight,
                    ), blendMode = BlendMode.DstIn)
                    return@drawWithContent
                }
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = .18f), Color.Transparent),
                        0f,
                        size.height * .4f,
                    ),
                    size = size,
                )
                if (fadeEndPx > 0f) {
                    val brush = if (conceptAlpha != null) {
                        val extent = if (wideViewport) size.width else size.height
                        conceptMask(wideViewport, 0f, extent, fadeEndPx / extent.coerceAtLeast(1f), 1f)
                    } else if (wideViewport) {
                        Brush.horizontalGradient(
                            *ImmersiveCoverFadeStops,
                            startX = fadeEndPx * .4f,
                            endX = fadeEndPx,
                        )
                    } else {
                        Brush.verticalGradient(
                            *ImmersiveCoverFadeStops,
                            startY = fadeEndPx * .48f,
                            endY = fadeEndPx,
                        )
                    }
                    drawRect(brush = brush, blendMode = BlendMode.DstIn)
                }
            },
    )
}

@Composable private fun WideControlsContent(vm: PlayerViewModel, onToggle: () -> Unit,
    functions: @Composable () -> Unit, artistLink: Modifier, albumLink: Modifier, sourceSummary: String?) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize().testTag("player_wide_controls")) {
        val compact = maxHeight < 360.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 24.dp, Alignment.CenterVertically)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                PlayerMarqueeText(queue.current?.name ?: "还没有选择歌曲", albumLink,
                    color = MusicInk.MediaPrimary,
                    style = if (compact) MusicTheme.typography.sectionTitle else MusicTheme.typography.playerTitle)
                Text(queue.current?.artists.orEmpty(), Modifier.then(artistLink),
                    color = MusicInk.MediaSecondary,
                    style = if (compact) MusicTheme.typography.playerHeaderArtist else MusicTheme.typography.playerArtist,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PlayerTransport(vm, onToggle, compact = compact, sourceSummary = sourceSummary)
            functions()
        }
    }
}

/**
 * Simultaneous left-pane cover + track info + transport + song actions for tablets and iPhone Duo
 * landscape, so users never have to swipe lyrics away just to pause, seek, or like a song.
 */
@Composable private fun WideSimultaneousControlPane(
    vm: PlayerViewModel,
    modifier: Modifier,
    immersive: Boolean,
    squareCover: Boolean,
    dynamicCoverUrl: String?,
    dynamicCoverActive: Boolean,
    dynamicCoverAtRest: Boolean,
    onToggle: () -> Unit,
    functions: @Composable () -> Unit,
    artistLink: Modifier,
    albumLink: Modifier,
    displayedQuality: String,
    canSelectQuality: Boolean,
    onOpenQuality: () -> Unit,
    onOpenQueue: () -> Unit,
    sourceSummary: String?,
) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val roaming by vm.container.activePersonalRoaming.state.collectAsStateWithLifecycle()
    BoxWithConstraints(modifier.fillMaxWidth().testTag("player_wide_cover_content")) {
        val compact = maxHeight < 580.dp
        val controlsReserve = if (compact) 258.dp else 296.dp
        val coverSize = minOf(maxWidth * .82f, (maxHeight - controlsReserve).coerceAtLeast(132.dp), 312.dp)
        // Avoid verticalScroll here: scroll containers clip vertically and slice the circular artwork's
        // upward ambient drop shadow. Keeping controlsReserve + top breathing room fits cleanly unclipped.
        Column(
            Modifier.fillMaxSize().padding(top = if (compact) 8.dp else 14.dp, bottom = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp, Alignment.CenterVertically),
        ) {
            val puzzle = roaming.active && roaming.choice.code == "PUZZLE_MODE_RCMD"
            if (puzzle) Box(Modifier.size(coverSize)) {
                PlayerArtwork(queue.current?.cover.orEmpty(), Modifier.fillMaxSize().testTag("player_cover")
                    .graphicsLayer { alpha = 0f })
                io.github.currencortex.music.feature.roaming.RoamingCoverPuzzle(queue.current?.cover.orEmpty(), queue.current?.id, showCaption = false)
            } else if (!immersive) Box(Modifier.size(coverSize)) {
                PlayerArtwork(queue.current?.cover.orEmpty(), Modifier.matchParentSize().testTag("player_cover"))
                if (dynamicCoverUrl != null) {
                    DynamicCoverVideo(
                        videoUrl = dynamicCoverUrl,
                        compactLoop = true,
                        active = dynamicCoverActive,
                        visible = dynamicCoverActive,
                        instantHide = !dynamicCoverAtRest,
                        httpClient = vm.container.dynamicCovers.mediaHttpClient,
                        onPlaybackError = { vm.container.dynamicCovers.invalidate(queue.current) },
                        modifier = Modifier
                            .matchParentSize()
                            .clip(if (squareCover) RoundedCornerShape(5) else CircleShape),
                    )
                }
            }
            Column(Modifier.fillMaxWidth().widthIn(max = 420.dp).padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                PlayerMarqueeText(queue.current?.name ?: "还没有选择歌曲", albumLink,
                    color = MusicInk.MediaPrimary,
                    style = if (compact) MusicTheme.typography.dialogTitle else MusicTheme.typography.playerTitle)
                Text(queue.current?.artists.orEmpty(), Modifier.then(artistLink),
                    color = MusicInk.MediaSecondary,
                    style = if (compact) MusicTheme.typography.playerHeaderArtist else MusicTheme.typography.playerArtist,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(Modifier.fillMaxWidth().widthIn(max = 420.dp).testTag("player_wide_controls"),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PlayerTransport(
                    vm = vm,
                    onToggle = onToggle,
                    compact = compact,
                    quality = {
                        Text(displayedQuality,
                            Modifier.testTag("open_quality_sheet")
                                .clickable(enabled = canSelectQuality, role = Role.Button, onClick = onOpenQuality)
                                .padding(horizontal = 8.dp),
                            color = MusicInk.MediaSecondary,
                            style = MusicTheme.typography.chipLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingAction = { PlayerPlaybackModeButton(vm) },
                    trailingAction = { PlayerQueueButton(vm, onOpenQueue) },
                    sourceSummary = sourceSummary,
                )
                functions()
            }
        }
    }
}

@Composable private fun WidePlayerRightTabBar(
    selected: Int,
    queueCount: Int,
    onSelect: (Int) -> Unit,
) {
    val tabs = listOf("歌词", if (queueCount > 0) "队列 · $queueCount" else "队列", "详情")
    val pillShape = remember { squircleDp(20.dp) }
    Row(
        Modifier.clip(pillShape)
            .background(Color.White.copy(alpha = .08f))
            .border(1.dp, Color.White.copy(alpha = .09f), pillShape)
            .padding(3.dp)
            .testTag("player_wide_right_tabs"),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, title ->
            val active = selected == index
            val chipBg by animateColorAsState(
                if (active) Color.White.copy(alpha = .20f) else Color.Transparent,
                tween(180),
                label = "wide player tab bg",
            )
            val textColor by animateColorAsState(
                if (active) MusicInk.MediaPrimary else MusicInk.MediaTertiary,
                tween(180),
                label = "wide player tab text",
            )
            Box(
                Modifier.clip(squircleDp(17.dp))
                    .background(chipBg)
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .testTag("player_wide_tab_$index")
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title,
                    style = MusicTheme.typography.actionLink.copy(fontFeatureSettings = "tnum, lnum, kern"),
                    color = textColor,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable private fun WidePlayerInlineQueue(
    vm: PlayerViewModel,
    onOpenMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val player by vm.state.collectAsStateWithLifecycle()
    val together by vm.together.state.collectAsStateWithLifecycle()
    val sharedQueue by vm.together.queue.collectAsStateWithLifecycle()
    val shared = together.active
    val displayed = if (shared) sharedQueue else queue
    val editable = if (shared) !together.busy else player.mode == PlayerMode.LOCAL
    val listState = androidx.compose.foundation.lazy.rememberLazyListState((displayed.index - 2).coerceAtLeast(0))
    LaunchedEffect(displayed.current?.id) {
        if (displayed.index >= 0) listState.animateScrollToItem((displayed.index - 2).coerceAtLeast(0))
    }
    Column(modifier.clip(squircleDp(22.dp)).background(Color.White.copy(alpha = .06f))
        .padding(horizontal = 14.dp, vertical = 12.dp).testTag("player_wide_inline_queue")) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${if (shared) "一起听歌单" else "播放队列"} · ${if (displayed.index >= 0) displayed.index + 1 else 0} / ${displayed.songs.size}",
                Modifier.weight(1f),
                style = MusicTheme.typography.numericCounter,
                color = MusicInk.MediaSecondary,
            )
            Box(
                Modifier.clip(squircleDp(14.dp)).background(Color.White.copy(alpha = .10f))
                    .clickable(enabled = editable, role = Role.Button, onClick = onOpenMode)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(displayed.mode.label, style = MusicTheme.typography.chipLabel,
                    color = if (editable) MusicInk.MediaPrimary else MusicInk.MediaDisabled)
            }
        }
        if (displayed.songs.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("播放队列为空", color = MusicInk.MediaSecondary, style = MusicTheme.typography.bodySecondary)
            }
        } else {
            androidx.compose.foundation.lazy.LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(displayed.songs, key = { index, song -> "${song.id}-$index" }) { index, song ->
                    val current = index == displayed.index
                    Row(
                        Modifier.fillMaxWidth().clip(squircleDp(14.dp))
                            .background(if (current) Color.White.copy(alpha = .14f) else Color.Transparent)
                            .clickable(enabled = editable) {
                                if (index != displayed.index) {
                                    if (shared) vm.together.selectSong(song.id) else vm.player.select(index)
                                }
                            }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MusicCover(song.cover, Modifier.size(40.dp), 120, cornerRadius = 8.dp)
                        Column(Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                            Text(
                                song.name,
                                color = if (current) MusicInk.MediaPrimary else MusicInk.MediaReadingPrimary,
                                style = MusicTheme.typography.trackTitleCompact,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                MusicTextFormat.joinMetadata(song.artists, song.album),
                                color = MusicInk.MediaTertiary,
                                style = MusicTheme.typography.trackSubtitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (editable) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button) {
                                    if (shared) vm.together.removeSong(song.id) else vm.player.remove(index)
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("−", color = MusicInk.MediaTertiary,
                                    style = MusicTheme.typography.dialogTitle.copy(fontWeight = FontWeight.Normal))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun LyricsPanel(vm: PlayerViewModel, modifier: Modifier, active: Boolean = true, minimal: Boolean = false,
    expandLyricsWindow: Boolean = false, prepare: Boolean = false, onShareLyrics: (Song, List<String>, () -> Unit) -> Unit) {
    // The pager keeps its neighbouring header measured for shared-element endpoints.
    // Apple paragraphs are prepared in the settled player's idle interval; waiting for
    // the first horizontal drag would put shaping and raster work on that gesture frame.
    // Keep the prepared/visited composition so returning does not repeat that work.
    var revealed by remember { mutableStateOf(false) }
    if (!active && !prepare && !revealed) {
        Box(modifier.testTag("player_lyrics_deferred"))
        return
    }
    SideEffect { revealed = true }
    val lyrics by vm.lyrics.collectAsStateWithLifecycle()
    val player by vm.state.collectAsStateWithLifecycle()
    val position = rememberLyricsPosition(if (active) player else player.copy(playing = false))
    if (lyrics.matches(player.song) && lyrics.document.lines.isNotEmpty()) key(lyrics.songKey, lyrics.document) {
        val settings by vm.settings.collectAsStateWithLifecycle()
        // Power saver turns glow off, and the Apple Music / smoke stages never consume the
        // envelope, so the meter must not be held for an effect that cannot render.
        val effectiveGlow = rememberEffectiveLyricsGlow(settings.lyricsDisplay)
        val stageUsesGlow = settings.lyricsDisplay.style !=
            io.github.currencortex.music.data.settings.LyricsStyle.APPLE_MUSIC &&
            !settings.lyricsDisplay.smoke && !settings.lyricsDisplay.particles
        val rhythmGlow = rememberLyricsRhythmGlow(vm.container.dockAudioLevel,
            active && effectiveGlow && stageUsesGlow, active && player.playing && !player.loading)
        LyricsScreen(lyrics.document, position, vm.player::seek, modifier, player.canControlPlayback,
            settings.lyricsDisplay.translation, settings.lyricsDisplay.romanization, settings.lyricsDisplay.wordAnimation,
            settings.lyricsDisplay.blur, if (minimal) settings.lyricsFontSize * .75f else settings.lyricsFontSize,
            settings.lyricsWeight, settings.lyricsOffsetMs - lyrics.songOffsetMs,
            settings.lyricsDisplay.copy(hideControls = expandLyricsWindow),
            minimal = minimal, perspective = settings.lyricsDisplay.perspective, cover = player.song?.cover.orEmpty(),
            mediaDurationMs = player.durationMs, playbackRunning = active && player.playing && !player.loading,
            rhythmGlow = rhythmGlow, onShareLyrics = player.song?.let { song ->
                { lines, closeSelection -> onShareLyrics(song, lines, closeSelection) }
            }, selectionActive = active)
    } else Box(modifier.testTag("lyrics_panel"), contentAlignment = Alignment.Center) {
        if (lyrics.loading) Column(Modifier.fillMaxWidth().padding(28.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            MusicPlaceholder(Modifier.fillMaxWidth(.8f).height(30.dp))
            MusicPlaceholder(Modifier.fillMaxWidth().height(30.dp))
            MusicPlaceholder(Modifier.fillMaxWidth(.6f).height(30.dp))
            Text("正在加载歌词", style = MusicTheme.typography.bodyCompact, color = MusicInk.MediaTertiary)
        } else Text(MusicTextFormat.stripTrailingTitlePeriod(lyrics.error ?: "暂无歌词"),
            Modifier.padding(28.dp), color = MusicInk.MediaSecondary, style = MusicTheme.typography.sectionTitle)
    }
}
