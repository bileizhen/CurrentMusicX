package io.github.currencortex.music.feature.lyrics.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.data.settings.LyricsTypography
import io.github.currencortex.music.data.settings.LyricsWeight
import io.github.currencortex.music.data.settings.LyricsDisplayOptions
import io.github.currencortex.music.feature.lyrics.model.*
import io.github.currencortex.music.feature.lyrics.timeline.*
import io.github.currencortex.music.feature.lyrics.domain.LyricsSynchronizer
import io.github.currencortex.music.feature.lyrics.domain.withDetectedChorus
import io.github.currencortex.music.feature.lyrics.data.SongLyricsStore

internal val LyricsPerspectiveAngle = SemanticsPropertyKey<Float>("LyricsPerspectiveAngle")

@Composable fun rememberLyricsPosition(player: PlayerState, sampleDisplayFrames: Boolean = false,
    onFrameNanos: ((Long) -> Unit)? = null): State<Long> {
    val frameObserver = rememberUpdatedState(onFrameNanos)
    // Like Folia's displayed-song read-head, reset exactly when the displayed playback changes.
    // Platform-local ids may coincide, and two Navidrome libraries can expose the same track id.
    val songKey = remember(player.song) { player.song?.let(SongLyricsStore::identity) }
    val identity = remember(songKey, player.mode) { songKey to player.mode }
    val anchor = remember(identity, player.positionMs, player.playing, player.loading, player.durationMs, player.playbackSpeed, player.anchorRealtimeMs, player.timelineRevision) {
        PlaybackAnchor(player.positionMs, player.anchorRealtimeMs.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
            player.playing && !player.loading, player.durationMs, player.playbackSpeed, player.timelineRevision)
    }
    val position = remember { mutableLongStateOf(player.positionMs) }
    val clock = remember { LyricsPlaybackClock() }
    SideEffect {
        clock.update(identity, anchor)
        position.longValue = clock.positionAt(SystemClock.elapsedRealtime())
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(identity, anchor.playing, lifecycle, sampleDisplayFrames) {
        position.longValue = clock.positionAt(SystemClock.elapsedRealtime())
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            frameObserver.value?.invoke(0L)
            if (anchor.playing || sampleDisplayFrames) while (true) {
                // FPS-only mode needs real display callbacks even while paused.
                // It uses this same clock loop, not a second animation driver.
                val frame = if (sampleDisplayFrames) awaitLyricsDisplayFrame() else withFrameNanos { it }
                position.longValue = clock.positionAt(SystemClock.elapsedRealtime())
                frameObserver.value?.invoke(frame)
            }
        }
    }
    return position
}

private suspend fun awaitLyricsDisplayFrame(): Long = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
    val choreographer = android.view.Choreographer.getInstance()
    val callback = android.view.Choreographer.FrameCallback { time ->
        if (continuation.isActive) continuation.resumeWith(Result.success(time))
    }
    continuation.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
    choreographer.postFrameCallback(callback)
}

/** Foundation-only lyric viewport; playback and network ownership stay outside the renderer. */
@Composable fun LyricsScreen(document: LyricsDocument, position: State<Long>, onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier, canSeek: Boolean = true, translation: Boolean = true,
    romanization: Boolean = false, wordAnimation: Boolean = true, effects: Boolean = true,
    fontSize: Float = LyricsTypography.DEFAULT_SIZE, weightMode: LyricsWeight = LyricsWeight.CURRENT, lyricsOffsetMs: Long = 0,
    display: LyricsDisplayOptions = LyricsDisplayOptions(), minimal: Boolean = false, perspective: Boolean = false,
    cover: String = "", mediaDurationMs: Long = 0, playbackRunning: Boolean = true,
    rhythmGlow: State<Float>? = null, onShareLyrics: ((List<String>, () -> Unit) -> Unit)? = null,
    selectionActive: Boolean = true) {
    var actionLine by remember(document) { mutableStateOf<Int?>(null) }
    val openLineActions: (Int) -> Unit = { index ->
        if (document.lines.getOrNull(index)?.text?.isNotBlank() == true) actionLine = index
    }
    actionLine?.let { index ->
        val closeSelection = { actionLine = null }
        LyricInlineSelection(document, index, translation, modifier, selectionActive, onShareLyrics?.let { share ->
            { lines -> share(lines, closeSelection) }
        }, onClose = closeSelection)
        return
    }
    // Resolve the quality once, then render with the reduced options; the saved preference is untouched.
    val context = LocalContext.current
    val lowRam = remember(context) {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
    }
    val renderQuality = remember(display.renderQuality, lowRam) {
        effectiveLyricsRenderQuality(display.renderQuality, lowRam, android.os.Build.VERSION.SDK_INT)
    }
    val renderDisplay = remember(display, renderQuality) { display.withRenderQuality(renderQuality) }
    // Blur is the expensive part; a POWER_SAVER device must not keep drawing it just because the
    // saved preference asked for it.
    val renderEffects = effects && renderDisplay.blur
    // Chorus detection runs once per document; it only tags roles, it never rewrites the text.
    val renderedDocument = remember(document) { document.withDetectedChorus() }
    if (renderDisplay.style == io.github.currencortex.music.data.settings.LyricsStyle.APPLE_MUSIC) {
        AppleMusicLyrics(renderedDocument, position, onSeek, modifier, canSeek, translation, romanization,
            wordAnimation, renderEffects, LyricsTypography.normalize(fontSize), weightMode,
            lyricsOffsetMs, renderDisplay, mediaDurationMs, playbackRunning, openLineActions)
        return
    }
    // The saved mode picks the stage: flipping it to power saver must not move the lyrics layout.
    val smokeStage = display.smoke || display.particles
    val smokeEffects = renderDisplay.smoke || renderDisplay.particles
    val smokeColors = if (smokeStage) rememberLyricsSmokeColors(cover).takeIf { smokeEffects } else null
    val size = LyricsTypography.normalize(fontSize)
    val timeline = remember(document) { LyricsSynchronizer(document) }
    val effectivePosition = remember(position, lyricsOffsetMs) { derivedStateOf { LyricsSynchronizer.lyricPosition(position.value, lyricsOffsetMs) } }
    // While the reader holds a manual anchor, every highlight derives from that line, not the playing position.
    var browseAnchor by remember(document) { mutableStateOf<Int?>(null) }
    val visualPosition = remember(document, effectivePosition) { derivedStateOf {
        val anchor = browseAnchor
        if (anchor != null && anchor in document.lines.indices) document.lines[anchor].startTimeMs + 1
        else effectivePosition.value
    } }
    val activeLines by remember(timeline, visualPosition) { derivedStateOf { timeline.activeLines(visualPosition.value) } }
    val playbackActiveLines by remember(timeline, effectivePosition) { derivedStateOf { timeline.activeLines(effectivePosition.value).toSet() } }
    val target by remember(timeline, visualPosition) { derivedStateOf { timeline.scrollTarget(visualPosition.value) } }
    val playbackTarget by remember(timeline, effectivePosition) { derivedStateOf { timeline.scrollTarget(effectivePosition.value) } }
    val interlude by remember(timeline, effectivePosition) { derivedStateOf { timeline.interlude(effectivePosition.value) } }
    if (smokeStage) {
        SmokeLyricsStage(renderedDocument, target, effectivePosition, onSeek = {
            LyricsSynchronizer.seekPositionOrNull(it, lyricsOffsetMs, mediaDurationMs)?.let(onSeek)
        },
            modifier = modifier, canSeek = canSeek, translation = translation, romanization = romanization,
            fontSize = size, weightMode = weightMode, display = renderDisplay.normalized(), colors = smokeColors,
            particles = renderDisplay.particles, onLineAction = openLineActions)
        return
    }
    var followRequest by remember(document) { mutableIntStateOf(0) }
    var instantFollowRequest by remember(document) { mutableIntStateOf(0) }
    val browsingOffStage = remember { mutableLongStateOf(-1L) }
    val currentBrowseIndex = (browseAnchor ?: playbackTarget).coerceIn(0, renderedDocument.lines.lastIndex.coerceAtLeast(0))
    val currentBrowseLine = renderedDocument.lines.getOrNull(currentBrowseIndex)
    val browseSeekTarget = if (canSeek && currentBrowseLine != null) {
        LyricsSynchronizer.seekPositionOrNull(currentBrowseLine.startTimeMs, lyricsOffsetMs, mediaDurationMs)
    } else null
    val playingRows = if (playbackActiveLines.isNotEmpty()) playbackActiveLines else setOf(playbackTarget)
    Box(modifier.testTag("lyrics_panel")) {
        LyricsBrowseGuideOverlay(
            focusFraction = if (minimal) .5f else .46f,
            visible = browseAnchor != null,
            modifier = Modifier.fillMaxSize(),
        )
        MonetLyricsRail(renderedDocument, target, activeLines.toSet(), Modifier.fillMaxSize(), size,
            renderDisplay.centered, minimal, perspective, renderEffects, followRequest,
            onBrowse = { browseAnchor = it },
            expandWindow = renderDisplay.hideControls && !minimal, playbackTarget = playbackTarget,
            playbackActive = playbackActiveLines, instantFollowRequest = instantFollowRequest) { index, browsing, scrubbing, tone, focused, focusIndex ->
            val line = renderedDocument.lines[index]
            // Browsing rows never self-match: karaoke sweep, glow and translation belong to
            // playback alone, while clear focus elevation and a subtle playing marker distinguish
            // the target line from the currently playing line.
            LyricsLineView(line, index, if (browsing) browsingOffStage else visualPosition, focused,
                !browsing && activeLines.isEmpty() && index == target, kotlin.math.abs(index - focusIndex),
                canSeek, {
                    LyricsSynchronizer.seekPositionOrNull(it, lyricsOffsetMs, mediaDurationMs)?.let { seekTarget ->
                        onSeek(seekTarget)
                        instantFollowRequest++
                    }
                }, translation, romanization, wordAnimation, renderEffects, size, weightMode, renderDisplay, monetTone = tone,
                browsing = browsing,
                browseFocused = browsing && index == focusIndex,
                playingWhileBrowsing = browsing && index in playingRows,
                scrubbing = scrubbing,
                rhythmGlow = rhythmGlow, onLineAction = { openLineActions(index) })
        }
        if (!minimal && interlude != null && browseAnchor == null)
            LyricsInterludeView(interlude!!, effectivePosition, Modifier.align(Alignment.TopStart).padding(16.dp))
        LyricsBrowseActionBar(
            visible = browseAnchor != null,
            browseLineStartMs = currentBrowseLine?.startTimeMs ?: 0L,
            browseIndex = currentBrowseIndex,
            playbackIndex = playbackTarget,
            canSeek = canSeek,
            onSeekToBrowse = browseSeekTarget?.let { seekTarget ->
                {
                    onSeek(seekTarget)
                    instantFollowRequest++
                }
            },
            onFollowPlayback = { followRequest++ },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (minimal) 8.dp else 12.dp),
            compact = minimal,
        )
    }
}
