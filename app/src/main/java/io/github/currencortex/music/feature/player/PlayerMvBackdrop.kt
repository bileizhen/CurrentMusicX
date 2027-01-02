package io.github.currencortex.music.feature.player

import io.github.currencortex.music.core.logging.DiagnosticEvents

import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import io.github.currencortex.music.feature.mv.MvCropPreloader
import io.github.currencortex.music.feature.mv.MvFraming
import io.github.currencortex.music.feature.mv.MvRendition
import io.github.currencortex.music.feature.mv.withMvFraming
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import io.github.currencortex.music.feature.mv.MvVideoView
import io.github.currencortex.music.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

@OptIn(UnstableApi::class)
internal data class PlayerMvSource(
    val urls: List<String>,
    val referer: String,
    val headers: Map<String, String> = emptyMap(),
    val userAgent: String = "Mozilla/5.0 (Linux; Android 13)",
    val mimeType: String? = null,
    val rendition: MvRendition? = null,
    val framing: MvFraming? = null,
) {
    constructor(url: String, referer: String) : this(listOf(url), referer)

    fun requestHeaders() = mapOf("Referer" to referer, "User-Agent" to userAgent) + headers

    fun httpFactory() = DefaultHttpDataSource.Factory()
        .setDefaultRequestProperties(requestHeaders())
        .setConnectTimeoutMs(12_000)
        .setReadTimeoutMs(20_000)

    fun item(url: String) = MediaItem.Builder().setUri(url).setMimeType(mimeType).build()
}

/** A muted looping MV layer. Audio remains owned by MusicService and the subtitle clock stays unchanged. */
@OptIn(UnstableApi::class)
@Composable
internal fun PlayerMvBackdrop(source: PlayerMvSource, cropPreloader: MvCropPreloader, playing: Boolean, active: Boolean,
    positionMs: Long, timelineRevision: Long, playbackSpeed: Float, onError: (String) -> Unit,
    modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val currentError by rememberUpdatedState(onError)
    val trackSelector = remember(source.referer, source.headers, source.userAgent) {
        DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }
    }
    val mediaSourceFactory = remember(source.referer, source.headers, source.userAgent) {
        DefaultMediaSourceFactory(source.httpFactory())
    }
    val player = remember(source.referer, source.headers, source.userAgent) {
        ExoPlayer.Builder(context)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
            }
    }
    val latest by rememberUpdatedState(MvClock(active, positionMs))
    var attempt by remember(source.urls) { mutableIntStateOf(0) }
    val latestAttempt by rememberUpdatedState(attempt)
    val currentUrl = source.urls.getOrNull(attempt) ?: source.urls.firstOrNull().orEmpty()

    var visible by remember(player, currentUrl) { mutableStateOf(false) }
    val opacity by animateFloatAsState(if (visible) 1f else 0f, tween(240), label = "MV first frame")
    val latestUrls by rememberUpdatedState(source.urls)
    DisposableEffect(player, currentUrl) {
        val firstFrame = object : Player.Listener {
            override fun onRenderedFirstFrame() { visible = true }
        }
        player.addListener(firstFrame)
        onDispose { player.removeListener(firstFrame) }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val urls = latestUrls
                val next = latestAttempt + 1
                DiagnosticEvents.failure("MvBackdrop", "candidate ${latestAttempt + 1}/${urls.size} ${error.errorCodeName}", error)
                if (next < urls.size) attempt = next
                else currentError("MV 背景播放失败，已尝试全部线路")
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, currentUrl, source) {
        if (currentUrl.isBlank()) return@LaunchedEffect
        val item = source.item(currentUrl)
        val framing = if (attempt == 0) source.framing else {
            player.stop()
            player.clearMediaItems()
            cropPreloader.framing(source.rendition, item, source.requestHeaders())
        }
        player.setMediaItem(item.withMvFraming(framing))
        player.prepare()
        player.seekTo(latest.positionMs.coerceAtLeast(0))
    }
    LaunchedEffect(player, playing, active, lifecycleState, playbackSpeed) {
        player.playWhenReady = active && playing && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
        // 一起听会按房间校正改倍速，MV 必须跟着走，否则与音频持续漂移
        player.playbackParameters = PlaybackParameters(playbackSpeed.coerceIn(0.25f, 4f))
    }
    LaunchedEffect(player, timelineRevision) {
        val target = positionMs.coerceAtLeast(0)
        if (abs(player.currentPosition - target) > 600) player.seekTo(target)
    }
    LaunchedEffect(player, currentUrl) {
        while (isActive) {
            val clock = latest
            if (clock.active && !player.isLoading) {
                val drift = abs(player.currentPosition - clock.positionMs)
                if (drift > 1_800) player.seekTo(clock.positionMs.coerceAtLeast(0))
            }
            delay(1_000)
        }
    }

    Box(modifier.graphicsLayer { alpha = opacity }.background(Color.Black).testTag("player_mv_backdrop")) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF12211F), Color.Black)),
            ),
        )
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.mv_video, null) as MvVideoView).apply {
                    useController = false
                    backdropFill = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    this.player = player
                }
            },
            update = { view ->
                view.player = player
            },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
            Color.Black.copy(alpha = .28f),
            Color.Black.copy(alpha = .14f),
            Color.Black.copy(alpha = .62f),
            Color.Black.copy(alpha = .82f),
        ))))
    }
}

private data class MvClock(val active: Boolean, val positionMs: Long)
