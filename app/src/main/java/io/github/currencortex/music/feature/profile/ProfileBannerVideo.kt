package io.github.currencortex.music.feature.profile

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.*
import io.github.currencortex.music.ui.component.squircleDp
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.currencortex.music.R
import io.github.currencortex.music.core.media.BannerVideoCache
import io.github.currencortex.music.data.profile.BannerTrimSelection
import io.github.currencortex.music.data.profile.BannerVideoInfo
import io.github.currencortex.music.data.profile.BannerVideoRules
import io.github.currencortex.music.data.profile.loadBannerVideoThumbnails
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.SettingsSwitch
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Non-intercepting TextureView PlayerView so banner taps and pager/list swipes pass through. */
@OptIn(UnstableApi::class)
class BannerVideoPlayerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : PlayerView(context, attrs) {
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false
}

internal enum class BannerVideoAudio { Disabled, Muted, Audible }

/** Loops banner clips without taking audio focus from the music player. */
@OptIn(UnstableApi::class)
@Composable
internal fun BannerVideoSurface(
    source: Any,
    httpClient: OkHttpClient?,
    active: Boolean,
    modifier: Modifier = Modifier,
    videoCache: BannerVideoCache? = null,
    trimRange: BannerTrimSelection? = null,
    scrubPositionMs: Long? = null,
    onPositionUpdate: ((Long) -> Unit)? = null,
    fit: Boolean = false,
    audio: BannerVideoAudio = BannerVideoAudio.Disabled,
    onFirstFrame: (() -> Unit)? = null,
    onAudioAvailable: ((Boolean) -> Unit)? = null,
    onAudioInterrupted: (() -> Unit)? = null,
    onError: (() -> Unit)? = null,
    externalCrop: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val audioTracksEnabled = audio != BannerVideoAudio.Disabled
    var renderedFirstFrame by remember(source, audioTracksEnabled, fit) { mutableStateOf(false) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    val shouldPlay = active && lifecycleStarted && scrubPositionMs == null
    val firstFrameCallback by rememberUpdatedState(onFirstFrame)
    val audioAvailableCallback by rememberUpdatedState(onAudioAvailable)
    val audioInterruptedCallback by rememberUpdatedState(onAudioInterrupted)
    val errorCallback by rememberUpdatedState(onError)

    DisposableEffect(context, source, httpClient, videoCache, audioTracksEnabled, fit) {
        val builder = ExoPlayer.Builder(context)
        if (source is String && httpClient != null) {
            val mediaSourceFactory = videoCache?.mediaSourceFactory(httpClient)
                ?: DefaultMediaSourceFactory(OkHttpDataSource.Factory(httpClient))
            builder.setMediaSourceFactory(mediaSourceFactory)
        }
        val exo = builder.build().apply {
            volume = 0f
            setAudioAttributes(AudioAttributes.DEFAULT, false)
            if (!audioTracksEnabled) {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build()
            }
            repeatMode = Player.REPEAT_MODE_ONE
            videoScalingMode = if (fit || externalCrop) C.VIDEO_SCALING_MODE_SCALE_TO_FIT else C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            setMediaItem(
                when (source) {
                    is Uri -> MediaItem.fromUri(source)
                    else -> MediaItem.fromUri(source.toString())
                },
            )
        }
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                renderedFirstFrame = true
                firstFrameCallback?.invoke()
            }

            override fun onTracksChanged(tracks: Tracks) {
                audioAvailableCallback?.invoke(tracks.isTypeSupported(C.TRACK_TYPE_AUDIO))
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                    exo.volume = 0f
                    audioInterruptedCallback?.invoke()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                errorCallback?.invoke()
            }
        }
        exo.addListener(listener)
        exo.prepare()
        exo.playWhenReady = shouldPlay
        player = exo
        onDispose {
            exo.removeListener(listener)
            player = null
            exo.release()
        }
    }

    LaunchedEffect(player, audio, shouldPlay) {
        val exo = player ?: return@LaunchedEffect
        val audible = audio == BannerVideoAudio.Audible
        exo.setHandleAudioBecomingNoisy(audible)
        exo.volume = if (audible) 1f else 0f
        exo.playWhenReady = shouldPlay
    }

    LaunchedEffect(player, externalCrop, scrubPositionMs != null) {
        if (externalCrop) player?.setScrubbingModeEnabled(scrubPositionMs != null)
    }
    LaunchedEffect(player, scrubPositionMs) {
        val exo = player ?: return@LaunchedEffect
        val target = scrubPositionMs ?: return@LaunchedEffect
        exo.seekTo(target.coerceAtLeast(0L))
        onPositionUpdate?.invoke(target)
    }

    val currentRange by rememberUpdatedState(trimRange)
    val positionCallback by rememberUpdatedState(onPositionUpdate)
    LaunchedEffect(player, trimRange != null, shouldPlay) {
        val exo = player ?: return@LaunchedEffect
        val range = currentRange ?: return@LaunchedEffect
        if (shouldPlay && (externalCrop || exo.currentPosition < range.startMs || exo.currentPosition >= range.endMs)) {
            exo.seekTo(range.startMs)
        }
        while (shouldPlay) {
            val activeRange = currentRange ?: break
            val pos = exo.currentPosition
            if (pos >= activeRange.endMs || pos < activeRange.startMs - 80L) {
                exo.seekTo(activeRange.startMs)
                positionCallback?.invoke(activeRange.startMs)
            } else {
                positionCallback?.invoke(pos.coerceIn(activeRange.startMs, activeRange.endMs))
            }
            delay(33L)
        }
    }

    val videoAlpha by animateFloatAsState(
        targetValue = if (renderedFirstFrame) 1f else 0f,
        animationSpec = tween(220),
        label = "banner_video_alpha",
    )

    AndroidView(
        factory = { ctx ->
            (LayoutInflater.from(ctx).inflate(R.layout.profile_banner_video, null, false) as PlayerView).apply {
                this.player = player
                useController = false
                setKeepContentOnPlayerReset(true)
            }
        },
        update = { view ->
            view.resizeMode = when {
                externalCrop -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                fit -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                else -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            if (view.player !== player) view.player = player
        },
        onRelease = { view ->
            view.player = null
        },
        modifier = modifier.graphicsLayer { alpha = videoAlpha },
    )
}

@Composable
internal fun ProfileBannerVideoDialog(
    uri: Uri,
    info: BannerVideoInfo,
    maxDurationMs: Long,
    busy: Boolean,
    statusText: String?,
    onCancel: () -> Unit,
    allowsOriginalAudio: Boolean,
    onSave: (startMs: Long, endMs: Long, keepAudio: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val canKeepAudio = info.hasAudio && allowsOriginalAudio
    val durationMs = info.durationMs
    val defaultRange = BannerVideoRules.defaultRange(durationMs, maxDurationMs)
    var selection by remember(uri, durationMs, maxDurationMs) { mutableStateOf(defaultRange) }
    var scrubMs by remember(uri) { mutableStateOf<Long?>(null) }
    var playheadMs by remember(uri) { mutableStateOf(selection.startMs) }
    var keepAudio by remember(uri) { mutableStateOf(false) }
    var auditionAudio by remember(uri) { mutableStateOf(false) }

    // The overlay can still draw these small bitmaps during its exit animation.
    // Let the backing bitmaps live as long as the renderer holds a reference.
    val thumbnails by produceState<List<Bitmap>>(emptyList(), uri, durationMs) {
        value = loadBannerVideoThumbnails(context, uri, durationMs)
    }

    MusicDialog("编辑视频横幅", onDismiss = { if (!busy) onCancel() }) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(PROFILE_BANNER_ASPECT)
                .clip(squircleDp(16.dp))
                .background(Color(0xFF141519)),
            contentAlignment = Alignment.Center,
        ) {
            DefaultProfileBannerBackdrop(Modifier.matchParentSize())
            BannerVideoSurface(
                source = uri,
                httpClient = null,
                active = !busy,
                trimRange = selection,
                scrubPositionMs = scrubMs,
                onPositionUpdate = { playheadMs = it },
                audio = when {
                    !canKeepAudio -> BannerVideoAudio.Disabled
                    auditionAudio -> BannerVideoAudio.Audible
                    else -> BannerVideoAudio.Muted
                },
                onAudioInterrupted = { auditionAudio = false },
                modifier = Modifier
                    .matchParentSize()
                    .testTag("banner_video_preview"),
            )
            if (busy) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = statusText ?: "正在处理视频…",
                            color = MusicInk.MediaPrimary,
                            style = MusicTheme.typography.bodyCompact,
                        )
                    }
                }
            }
        }

        val colors = COUITheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (durationMs > maxDurationMs) {
                    stringResource(R.string.profile_banner_video_trim_limit, maxDurationMs / 1_000)
                } else {
                    stringResource(R.string.profile_banner_video_trim_hint)
                },
                style = MusicTheme.typography.trackSubtitle,
                color = colors.labelSecondaryVariant,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${BannerVideoRules.formatSeconds(selection.startMs)} - ${BannerVideoRules.formatSeconds(selection.endMs)}（${BannerVideoRules.formatSeconds(selection.durationMs)}）",
                style = MusicTheme.typography.numericCounter,
                color = colors.primary,
            )
        }

        BannerVideoTrimBar(
            durationMs = durationMs,
            maxDurationMs = maxDurationMs,
            selection = selection,
            playheadMs = scrubMs ?: playheadMs,
            thumbnails = thumbnails,
            enabled = !busy,
            onSelectionChange = { selection = it },
            onScrub = { scrubMs = it },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("banner_video_trim_bar"),
        )

        if (canKeepAudio) {
            SettingsSwitch(
                title = stringResource(R.string.profile_banner_video_keep_audio),
                summary = stringResource(R.string.profile_banner_video_keep_audio_summary),
                checked = keepAudio,
                onCheckedChange = { keepAudio = it; auditionAudio = it },
                enabled = !busy,
                modifier = Modifier.testTag("profile_banner_keep_audio"),
            )
        } else if (info.hasAudio) {
            Text(
                text = stringResource(R.string.profile_banner_video_remove_audio),
                style = MusicTheme.typography.trackSubtitle,
                color = colors.labelSecondaryVariant,
            )
        }

        val isDefault = selection == defaultRange
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MusicDialogButton(
                text = "重置",
                onClick = {
                    selection = defaultRange
                    scrubMs = null
                    playheadMs = defaultRange.startMs
                },
                enabled = !busy && !isDefault,
                modifier = Modifier
                    .weight(1f)
                    .testTag("banner_video_reset"),
            )
            MusicDialogButton(
                text = if (busy) "处理中…" else "保存横幅",
                onClick = {
                    scrubMs = null
                    onSave(selection.startMs, selection.endMs, canKeepAudio && keepAudio)
                },
                enabled = !busy && selection.durationMs > 0L,
                modifier = Modifier
                    .weight(1f)
                    .testTag("banner_video_confirm"),
            )
        }
        MusicDialogButton(
            text = "取消",
            onClick = onCancel,
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("banner_video_cancel"),
        )
    }
}

private enum class TrimDragTarget { START, END, WINDOW }

@Composable
internal fun BannerVideoTrimBar(
    durationMs: Long,
    maxDurationMs: Long,
    selection: BannerTrimSelection,
    playheadMs: Long,
    thumbnails: List<Bitmap>,
    enabled: Boolean,
    onSelectionChange: (BannerTrimSelection) -> Unit,
    onScrub: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    minDurationMs: Long = BannerVideoRules.MIN_TRIM_DURATION_MS,
    description: String = "视频横幅时间轴裁切条",
    onCancel: (() -> Unit)? = null,
    frameCount: Int = thumbnails.size,
) {
    val accentColor = COUITheme.colorScheme.primary
    val handleWidthPx = with(LocalDensity.current) { 12.dp.toPx() }
    val touchSlopPx = with(LocalDensity.current) { 20.dp.toPx() }
    val currentSelection by rememberUpdatedState(selection)
    val selectionChanged by rememberUpdatedState(onSelectionChange)
    val scrubCallback by rememberUpdatedState(onScrub)
    val cancelCallback by rememberUpdatedState(onCancel)
    val images = remember(thumbnails) { thumbnails.map { it.asImageBitmap() } }
    var barWidthPx by remember { mutableFloatStateOf(1f) }
    val downX = remember { mutableFloatStateOf(0f) }

    Canvas(
        modifier = modifier
            .height(56.dp)
            .clip(squircleDp(12.dp))
            .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .semantics { contentDescription = description }
            // The drag callback can arrive well beyond the handle on a busy frame.
            .pointerInput(enabled) {
                if (enabled) awaitEachGesture {
                    downX.floatValue = awaitFirstDown(false, PointerEventPass.Initial).position.x
                }
            }
            .pointerInput(durationMs, maxDurationMs, minDurationMs, enabled) {
                if (!enabled || durationMs <= 0L) return@pointerInput
                var dragTarget: TrimDragTarget? = null
                var active = currentSelection
                var originX = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        active = currentSelection
                        originX = downX.floatValue
                        val usable = (barWidthPx - handleWidthPx * 2f).coerceAtLeast(1f)
                        val startX = handleWidthPx + usable * (currentSelection.startMs.toFloat() / durationMs)
                        val endX = handleWidthPx + usable * (currentSelection.endMs.toFloat() / durationMs)
                        val x = downX.floatValue
                        val inner = endX - startX
                        val target = when {
                            inner >= touchSlopPx * 1.8f && abs(x - startX) <= touchSlopPx &&
                                abs(x - startX) <= abs(x - endX) -> TrimDragTarget.START
                            inner >= touchSlopPx * 1.8f && abs(x - endX) <= touchSlopPx -> TrimDragTarget.END
                            x in (startX - touchSlopPx)..startX -> TrimDragTarget.START
                            x in endX..(endX + touchSlopPx) -> TrimDragTarget.END
                            x in startX..endX -> TrimDragTarget.WINDOW
                            else -> {
                                val clickFraction = ((x - handleWidthPx) / usable).coerceIn(0f, 1f)
                                val clickMs = (clickFraction * durationMs).roundToLong()
                                val halfLen = currentSelection.durationMs / 2L
                                val jumped = BannerVideoRules.shiftWindow(
                                    durationMs,
                                    currentSelection.startMs,
                                    currentSelection.endMs,
                                    clickMs - halfLen,
                                    maxDurationMs, minDurationMs,
                                )
                                active = jumped
                                selectionChanged(jumped)
                                TrimDragTarget.WINDOW
                            }
                        }
                        dragTarget = target
                        scrubCallback(
                            when (target) {
                                TrimDragTarget.START -> active.startMs
                                TrimDragTarget.END -> active.endMs
                                TrimDragTarget.WINDOW -> active.startMs
                            },
                        )
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val usable = (barWidthPx - handleWidthPx * 2f).coerceAtLeast(1f)
                        val deltaMs = ((change.position.x - originX).toDouble() / usable * durationMs).roundToLong()
                        val updated = when (dragTarget) {
                            TrimDragTarget.START -> BannerVideoRules.moveStart(
                                durationMs, active.endMs, active.startMs + deltaMs, maxDurationMs, minDurationMs,
                            )
                            TrimDragTarget.END -> BannerVideoRules.moveEnd(
                                durationMs, active.startMs, active.endMs + deltaMs, maxDurationMs, minDurationMs,
                            )
                            TrimDragTarget.WINDOW -> BannerVideoRules.shiftWindow(
                                durationMs, active.startMs, active.endMs, active.startMs + deltaMs, maxDurationMs, minDurationMs,
                            )
                            null -> active
                        }
                        selectionChanged(updated)
                        scrubCallback(
                            when (dragTarget) {
                                TrimDragTarget.END -> updated.endMs
                                TrimDragTarget.START, TrimDragTarget.WINDOW -> updated.startMs
                                null -> null
                            },
                        )
                    },
                    onDragEnd = {
                        dragTarget = null
                        scrubCallback(null)
                    },
                    onDragCancel = {
                        dragTarget = null
                        cancelCallback?.invoke() ?: scrubCallback(null)
                    },
                )
            },
    ) {
        val usable = (size.width - handleWidthPx * 2f).coerceAtLeast(1f)
        drawRect(Color(0xFF1A1C22))

        if (images.isNotEmpty()) {
            val cellWidth = usable / maxOf(frameCount, images.size)
            images.forEachIndexed { index, bitmap ->
                val x0 = (handleWidthPx + index * cellWidth).roundToInt()
                val x1 = (handleWidthPx + (index + 1) * cellWidth).roundToInt()
                drawImage(
                    image = bitmap,
                    dstOffset = IntOffset(x0, 0),
                    dstSize = IntSize((x1 - x0).coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                )
            }
        }

        if (durationMs <= 0L) return@Canvas
        val startX = handleWidthPx + usable * (selection.startMs.toFloat() / durationMs).coerceIn(0f, 1f)
        val endX = handleWidthPx + usable * (selection.endMs.toFloat() / durationMs).coerceIn(0f, 1f)

        val scrim = Color.Black.copy(alpha = 0.58f)
        if (startX > 0f) drawRect(scrim, topLeft = Offset.Zero, size = Size(startX, size.height))
        if (endX < size.width) drawRect(scrim, topLeft = Offset(endX, 0f), size = Size(size.width - endX, size.height))

        val strokePx = 2.dp.toPx()
        drawRect(
            color = accentColor,
            topLeft = Offset(startX, strokePx / 2f),
            size = Size((endX - startX).coerceAtLeast(1f), size.height - strokePx),
            style = Stroke(width = strokePx),
        )

        drawRoundRect(
            color = accentColor,
            topLeft = Offset((startX - handleWidthPx).coerceAtLeast(0f), 0f),
            size = Size(handleWidthPx, size.height),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
        )
        drawRoundRect(
            color = accentColor,
            topLeft = Offset(endX.coerceAtMost(size.width - handleWidthPx), 0f),
            size = Size(handleWidthPx, size.height),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
        )

        val gripColor = Color.White.copy(alpha = 0.9f)
        val gripHeight = size.height * 0.4f
        val gripTop = (size.height - gripHeight) / 2f
        val leftHandleCenter = (startX - handleWidthPx / 2f).coerceAtLeast(handleWidthPx / 2f)
        val rightHandleCenter = (endX + handleWidthPx / 2f).coerceAtMost(size.width - handleWidthPx / 2f)
        drawLine(gripColor, Offset(leftHandleCenter, gripTop), Offset(leftHandleCenter, gripTop + gripHeight), strokeWidth = 2.dp.toPx())
        drawLine(gripColor, Offset(rightHandleCenter, gripTop), Offset(rightHandleCenter, gripTop + gripHeight), strokeWidth = 2.dp.toPx())

        val headFraction = (playheadMs.toFloat() / durationMs).coerceIn(0f, 1f)
        val headX = (handleWidthPx + usable * headFraction).coerceIn(startX, endX)
        drawLine(
            color = Color.White,
            start = Offset(headX, strokePx),
            end = Offset(headX, size.height - strokePx),
            strokeWidth = 2.dp.toPx(),
        )
    }
}
