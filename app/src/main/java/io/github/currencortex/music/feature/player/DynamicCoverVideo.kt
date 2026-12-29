package io.github.currencortex.music.feature.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.TextureView
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import io.github.currencortex.music.R
import okhttp3.OkHttpClient

/** Decorative album motion texture must never intercept pager or sheet gestures. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class DynamicCoverPlayerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : PlayerView(context, attrs) {
    private val loopFrame = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = GONE
    }
    private val frameTimeout = Runnable {
        onLoopFrameTimeout?.invoke()
        clearLoopFrame()
    }
    internal var onLoopFrameTimeout: (() -> Unit)? = null

    init {
        addView(loopFrame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setKeepContentOnPlayerReset(true)
    }

    private data class Sample(val time: Long, val image: Bitmap)
    private val frames = ArrayList<Sample>()
    private var elapsed = 0L
    private var lastTick = 0L
    private var displayed = -1
    private var replaying = false
    private var frameLimit = 0L
    private var edge = 0
    private val tick = Runnable { updateLoop() }

    internal fun updateLoop() {
        removeCallbacks(tick)
        val source = player ?: return
        if (!isAttachedToWindow || !source.playWhenReady || !ValueAnimator.areAnimatorsEnabled()) {
            lastTick = 0L
            return
        }
        if (replaying) {
            val now = android.os.SystemClock.uptimeMillis()
            if (lastTick != 0L) elapsed += now - lastTick
            lastTick = now
            val start = frames.first().time
            val target = start + reversePosition(elapsed, frames.last().time - start)
            val result = frames.binarySearchBy(target) { it.time }
            // Select the nearest timestamp so neither turn holds its endpoint twice.
            val index = if (result >= 0) result else {
                val right = -result - 1
                if (target - frames[right - 1].time < frames[right].time - target) right - 1 else right
            }
            if (displayed != index) {
                displayed = index
                loopFrame.setImageBitmap(frames[index].image)
                loopFrame.visibility = VISIBLE
            }
            postOnAnimation(tick)
            return
        }
        if (!source.isPlaying) return
        val time = source.currentPosition
        if (frames.isEmpty()) {
            if (time > 180L) return
            edge = loopEdge(source.duration, Runtime.getRuntime().maxMemory())
            if (edge < 128) return
            frameLimit = source.duration / 42 + 2
        }
        if (frames.isEmpty() || time - frames.last().time >= 32L) {
            if (frames.size >= frameLimit) return
            val runtime = Runtime.getRuntime()
            if (runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory() < (12L shl 20)) {
                frames.clear()
                return
            }
            val image = snapshot(edge) ?: return
            frames.add(Sample(time, image))
        }
        val next = frames.first().time + frames.size * 42L
        postDelayed(tick, (next - time).coerceIn(12L, 42L))
    }

    internal fun beginSampling() {
        // The renderer callback can precede the TextureView's first buffer latch.
        removeCallbacks(tick)
        postOnAnimationDelayed(tick, 24L)
    }

    internal fun startReplay(): Boolean {
        if (!ValueAnimator.areAnimatorsEnabled() || frames.size < 6 ||
            (player?.duration ?: return false) - frames.last().time > 200L) return false
        replaying = true
        updateLoop()
        return true
    }

    internal fun resetLoop() {
        removeCallbacks(tick)
        frames.clear()
        replaying = false
        elapsed = 0L
        lastTick = 0L
        displayed = -1
        clearLoopFrame()
    }

    private fun snapshot(maxEdge: Int): Bitmap? {
        val texture = videoSurfaceView as? TextureView ?: return null
        val largest = maxOf(texture.width, texture.height)
        if (!texture.isAvailable || texture.width <= 0 || texture.height <= 0) return null
        val scale = minOf(1f, maxEdge.toFloat() / largest)
        return try {
            texture.getBitmap(
                (texture.width * scale).toInt().coerceAtLeast(1),
                (texture.height * scale).toInt().coerceAtLeast(1),
            )
        } catch (_: IllegalStateException) {
            null
        }
    }

    internal fun holdLoopFrame(): Boolean {
        if (!ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow) return false
        val frame = snapshot(LOOP_FRAME_MAX_EDGE) ?: return false
        clearLoopFrame()
        loopFrame.setImageBitmap(frame)
        loopFrame.visibility = VISIBLE
        postDelayed(frameTimeout, LOOP_FRAME_TIMEOUT_MS)
        return true
    }

    internal fun revealLoopStart() {
        removeCallbacks(frameTimeout)
        if (loopFrame.visibility != VISIBLE) return
        loopFrame.animate().alpha(0f).setDuration(LOOP_DISSOLVE_MS)
            .setInterpolator { FastOutSlowInEasing.transform(it) }
            .withEndAction { clearLoopFrame() }.start()
    }

    internal fun clearLoopFrame() {
        removeCallbacks(frameTimeout)
        loopFrame.animate().withEndAction(null).cancel()
        loopFrame.visibility = GONE
        loopFrame.alpha = 1f
        loopFrame.setImageDrawable(null)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = false
}

/**
 * Silent, looping video cover overlay rendered only when [active] and [videoUrl] has decoded its
 * first frame, leaving the static cover underneath visible as fallback at all other times.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable internal fun DynamicCoverVideo(
    videoUrl: String?,
    active: Boolean,
    httpClient: OkHttpClient,
    modifier: Modifier = Modifier,
    visible: Boolean = active,
    playing: Boolean = true,
    frameAlpha: androidx.compose.runtime.MutableFloatState? = null,
    instantHide: Boolean = false,
    compactLoop: Boolean = false,
    onPlaybackError: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    var failedUrl by remember(videoUrl) { mutableStateOf<String?>(null) }
    val effectiveUrl = videoUrl?.takeIf { it != failedUrl }
    val playable = active && effectiveUrl != null && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    val latestPlaybackError by rememberUpdatedState(onPlaybackError)
    var view by remember { mutableStateOf<DynamicCoverPlayerView?>(null) }
    var rendered by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }

    LaunchedEffect(effectiveUrl) {
        if (currentUrl != effectiveUrl) view?.resetLoop()
        if (effectiveUrl == null) {
            rendered = false
            currentUrl = null
            player?.stop()
            player?.clearMediaItems()
        } else if (currentUrl != effectiveUrl) {
            rendered = false
        }
    }

    LaunchedEffect(playable, effectiveUrl, playing) {
        val url = if (playable) effectiveUrl else null
        if (url != null) {
            val instance = player ?: run {
                val dataSourceFactory = OkHttpDataSource.Factory(httpClient)
                    .setUserAgent(VIDEO_USER_AGENT)
                ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                    .build()
                    .apply {
                        volume = 0f
                        setAudioAttributes(AudioAttributes.DEFAULT, false)
                        trackSelectionParameters = trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                            .build()
                        repeatMode = Player.REPEAT_MODE_OFF
                        setSeekParameters(SeekParameters.EXACT)
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                        addListener(object : Player.Listener {
                            override fun onRenderedFirstFrame() {
                                rendered = true
                                view?.revealLoopStart()
                                if (compactLoop) view?.beginSampling()
                            }

                            override fun onIsPlayingChanged(isPlaying: Boolean) {
                                if (compactLoop && rendered) {
                                    if (isPlaying) view?.beginSampling() else view?.updateLoop()
                                }
                            }

                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == Player.STATE_ENDED && playWhenReady) restartLoop()
                            }

                            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                                if (!playWhenReady && compactLoop) view?.updateLoop()
                                if (playWhenReady && playbackState == Player.STATE_ENDED) restartLoop()
                            }

                            // Capture the outgoing texture before the seek can flush the decoder.
                            private fun restartLoop() {
                                val cover = view
                                if (compactLoop && rendered && cover?.startReplay() == true) return
                                if (compactLoop) cover?.resetLoop()
                                if (!rendered || cover?.holdLoopFrame() != true) rendered = false
                                seekTo(0)
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                val failing = currentUrl ?: return
                                failedUrl = failing
                                rendered = false
                                view?.resetLoop()
                                latestPlaybackError(failing)
                            }
                        })
                    }
                    .also { player = it }
            }
            if (currentUrl != url) {
                view?.resetLoop()
                currentUrl = url
                rendered = false
                instance.setMediaItem(MediaItem.fromUri(url))
                instance.prepare()
            }
            instance.playWhenReady = playing
        } else {
            player?.pause()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            player?.release()
            player = null
        }
    }

    val shown = playable && visible && rendered && currentUrl == effectiveUrl
    val animatedAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = if (!shown) 160 else if (frameAlpha != null) 700 else 280),
        label = "dynamicCoverVideoAlpha",
    )
    val visibleAlpha = if ((instantHide && !shown) || !rendered || currentUrl != effectiveUrl) 0f else animatedAlpha

    androidx.compose.runtime.SideEffect { frameAlpha?.floatValue = visibleAlpha }
    androidx.compose.runtime.DisposableEffect(frameAlpha) {
        onDispose { frameAlpha?.floatValue = 0f }
    }
    if (effectiveUrl == null && visibleAlpha <= 0.001f) return

    Box(
        modifier
            .semantics { hideFromAccessibility() }
            .testTag("player_dynamic_cover_video")
            .graphicsLayer { alpha = visibleAlpha },
    ) {
        if (player != null && (playable || visibleAlpha > 0.001f)) {
            AndroidView(
                modifier = Modifier.matchParentSize(),
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.dynamic_cover_video, null, false) as DynamicCoverPlayerView).also { cover ->
                        rendered = false
                        view = cover
                        cover.onLoopFrameTimeout = { rendered = false }
                        cover.player = player
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                },
                onRelease = { cover ->
                    cover.onLoopFrameTimeout = null
                    cover.resetLoop()
                    cover.player = null
                    if (view === cover) view = null
                },
            )
        }
    }
}

private const val LOOP_FRAME_MAX_EDGE = 720
private const val LOOP_FRAME_TIMEOUT_MS = 700L
private const val LOOP_DISSOLVE_MS = 220L

private const val VIDEO_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
