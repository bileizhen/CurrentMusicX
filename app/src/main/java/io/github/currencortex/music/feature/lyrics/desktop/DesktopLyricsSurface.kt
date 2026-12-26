package io.github.currencortex.music.feature.lyrics.desktop

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.feature.lyrics.data.PlaybackLyricsState
import io.github.currencortex.music.feature.lyrics.data.SongLyricsStore
import io.github.currencortex.music.feature.lyrics.domain.LyricsSynchronizer
import io.github.currencortex.music.feature.lyrics.ui.rememberLyricsPosition
import io.github.currencortex.music.ui.theme.LyricsTypographyMetrics
import io.github.currencortex.music.ui.theme.MusicTextFormat
import kotlinx.coroutines.flow.StateFlow

@Composable internal fun DesktopLyricsSurface(lyrics: StateFlow<PlaybackLyricsState>, playback: StateFlow<PlayerState>,
    preferences: StateFlow<DesktopLyricsSettings>, maxIslandWidth: () -> Float = { 640f },
    onIslandSize: (IntSize) -> Unit = {}, islandTapRequest: Int = 0, onIslandModeChanged: (Boolean) -> Unit = {},
    changeSong: (Int) -> Unit = {}, onIslandTop: (Int) -> Unit = {},
    togglePlayback: () -> Unit = {}, onCoverBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    defaultFpsMode: Boolean = false, noticeOnly: Boolean = false,
    collapsed: Boolean = false,
    onCollapseTransition: (Boolean) -> Unit = {},
    effectNotices: StateFlow<io.github.currencortex.music.core.media.SoundEffectNotice?> = remember { kotlinx.coroutines.flow.MutableStateFlow(null) },
    installUpdate: () -> Unit = {},
    audioLevel: io.github.currencortex.music.core.media.DockAudioLevel? = null) {
    val recognitionActive by io.github.currencortex.music.feature.recognition.RecognitionDesktopSession.attached.collectAsStateWithLifecycle()
    val recognition by io.github.currencortex.music.feature.recognition.RecognitionDesktopSession.state.collectAsStateWithLifecycle()
    val recognitionOptions by preferences.collectAsStateWithLifecycle()
    val recognitionContext = androidx.compose.ui.platform.LocalContext.current
    if (recognitionActive) {
        SideEffect { onCoverBounds(androidx.compose.ui.geometry.Rect.Zero) }
        RecognitionIslandContent(recognition, recognitionOptions, maxIslandWidth(), onIslandSize, onIslandTop,
            { io.github.currencortex.music.feature.recognition.RecognitionDesktopService.islandAction(recognitionContext) },
            { io.github.currencortex.music.feature.recognition.RecognitionDesktopService.stop(recognitionContext) })
        return
    }
    val effectNotice by effectNotices.collectAsStateWithLifecycle()
    val content by lyrics.collectAsStateWithLifecycle()
    val player by playback.collectAsStateWithLifecycle()
    val songKey = remember(player.song) { player.song?.let(SongLyricsStore::identity) }
    val options by preferences.collectAsStateWithLifecycle()
    val hasLyrics = content.matches(player.song) &&
        remember(content.document) { desktopIslandHasLyrics(content.document) }
    var selectedFps by remember(songKey, defaultFpsMode) { mutableStateOf(defaultFpsMode) }
    val fpsMode = !hasLyrics || selectedFps
    SideEffect { onIslandModeChanged(fpsMode) }
    val toggle by rememberUpdatedState({ if (hasLyrics) selectedFps = !selectedFps })
    val navigate by rememberUpdatedState({ direction: Int -> if (player.song != null && player.canControlPlayback) changeSong(direction) })
    LaunchedEffect(islandTapRequest) { if (islandTapRequest > 0) toggle() }
    val frameRate = rememberIslandFrameRate()
    val position = rememberLyricsPosition(player, fpsMode, if (fpsMode) frameRate::onFrame else null)
    val timeline = remember(content.document) { LyricsSynchronizer(content.document) }
    val totalOffset = options.offsetMs - content.songOffsetMs
    val effective = remember(position, totalOffset) { derivedStateOf { LyricsSynchronizer.lyricPosition(position.value, totalOffset) } }
    val index by remember(timeline, effective) { derivedStateOf { desktopIslandLineIndex(content.document, timeline, effective.value) } }
    val line = content.document.lines.getOrNull(index).takeIf { content.matches(player.song) }
    val motion = rememberDesktopMotion()
    val coverTransition = rememberIslandCoverTransition(player.song, motion && player.listenTogether == null)
    val coverFlying by remember(coverTransition) { derivedStateOf { coverTransition.progress.value < 1f } }
    val font = options.displayFontSize
    val size = rememberIslandSize(player.song, if (fpsMode) MusicTextFormat.valueWithUnit("000.0", "FPS") else line?.text.orEmpty(), font, fpsMode, false,
        line?.translation?.takeIf { options.translation && !fpsMode }, listeningPair = player.listenTogether != null)
    val reveal = rememberIslandPresentation(songKey, fpsMode || (!content.loading && content.matches(player.song)), motion).value
    val introWidth = size.headingWidth.coerceAtMost(maxIslandWidth())
    // Keep the measured heading space until its labels have completely faded.
    val desiredWidth = (size.width + (introWidth - size.width) * (1f - reveal / .55f).coerceIn(0f, 1f))
        .coerceAtMost(maxIslandWidth())
    var widthTarget by remember { mutableFloatStateOf(desiredWidth) }
    val width = rememberIslandWidth(widthTarget, motion)
    val entrance = rememberIslandEntrance(motion)
    SideEffect { if (reveal == 0f || fpsMode || player.song == null || (!content.loading && content.matches(player.song))) widthTarget = desiredWidth }
    val density = LocalDensity.current
    val morphEnvelope = if (reveal > 0f && reveal < 1f) {
        with(density) {
            (LyricsTypographyMetrics.desktopPrimaryLineHeightSp(font) +
                if (options.translation && !line?.translation.isNullOrBlank()) LyricsTypographyMetrics.desktopSubtitleLineHeightSp(font) else 0f).sp.toDp()
        } + 28.dp
    } else 0.dp
    val drawingEnvelope = with(density) { (if (coverFlying) coverTransition.startDrawingHeight else 0).toDp() }
    // Hold the native buffer during the flight; only the visible pill resizes.
    Column(Modifier.fillMaxWidth().heightIn(min = maxOf(morphEnvelope, drawingEnvelope))
        .onSizeChanged { coverTransition.drawingHeight = it.height }
        .testTag("desktop_lyrics_window"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LaunchedEffect(effectNotice?.id) { if (effectNotice != null) onCoverBounds(androidx.compose.ui.geometry.Rect.Zero) }
        val collapseProgress = rememberIslandCollapseProgress(collapsed, motion, onCollapseTransition)
        DesktopIslandEffectTransition(effectNotice, Modifier.align(Alignment.CenterHorizontally)
            .widthIn(max = maxIslandWidth().dp).padding(vertical = desktopIslandDrawingSpace)
            .onSizeChanged(onIslandSize)
            .onGloballyPositioned { onIslandTop(kotlin.math.round(it.positionInRoot().y).toInt()) }
            .graphicsLayer {
                alpha = entrance.value; scaleX = .94f + .06f * entrance.value; scaleY = scaleX
                transformOrigin = TransformOrigin(.5f, 0f)
            }, effectHeight = rememberIslandFpsHeight(font), font = font, onUpdateInstall = installUpdate,
            collapseProgress = collapseProgress) {
        if (noticeOnly) Spacer(Modifier.width(112.dp).height(rememberIslandFpsHeight(font)))
        else DesktopIslandCollapseTransition(collapseProgress, 80f.coerceAtMost(maxIslandWidth())) {
        DesktopIslandFrame(player.song, Modifier.islandAnimatedWidth(width).fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures(onTap = { toggle() }) }
            .pointerInput(Unit) {
                var dx = 0f; var dy = 0f
                val threshold = 32.dp.toPx()
                detectDragGestures(onDragStart = { dx = 0f; dy = 0f }, onDragEnd = {
                    if (kotlin.math.abs(dx) >= threshold && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) navigate(if (dx < 0f) 1 else -1)
                }, onDrag = { change, amount -> change.consume(); dx += amount.x; dy += amount.y })
            }, metadata = size.metadata, presentation = reveal, coverPosition = position, motion = motion,
            durationMs = player.durationMs.takeIf { it > 0 } ?: player.song?.durationMs ?: 0L, transition = coverTransition,
            coverPlaying = player.showPause, onCoverBounds = onCoverBounds, material = false,
            listenTogether = player.listenTogether,
            backgroundEffect = if (audioLevel != null && player.song != null) rememberDesktopIslandGlow(
                player.song?.cover.orEmpty(), songKey, player.playing, audioLevel, motion,
                active = effectNotice == null && desktopIslandBackgroundGlowActive(options),
                playbackRate = player.playbackSpeed) else Modifier,
            onCoverTap = { if (player.song != null && player.canControlPlayback) togglePlayback() }) {
            DesktopIslandDisplay(fpsMode, motion, lyrics = {
                if (line != null) {
                    val next = remember(content.document, index) { desktopIslandNextLineIndex(content.document, index) }
                    DesktopIslandCueHost(songKey, index, line, next, content.document.lines.getOrNull(next), options to motion) { cue ->
                        DesktopIslandLyrics(cue, effective, options, motion, "desktop_window_translation")
                    }
                } else Spacer(Modifier.height(0.dp))
            }, fps = { DesktopIslandFrameRate(frameRate.rate, font, Color(options.textColor.toInt())) })
        }
        }
        }
    }
}
