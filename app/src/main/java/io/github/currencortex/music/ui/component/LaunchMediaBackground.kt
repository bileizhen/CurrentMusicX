package io.github.currencortex.music.ui.component

import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import io.github.currencortex.music.data.settings.LaunchEffect
import io.github.currencortex.music.data.settings.LaunchMedia
import io.github.currencortex.music.data.settings.launchPoster
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal data class LaunchSource(val media: LaunchMedia, val file: File)
internal val LocalPreviewingLaunch = staticCompositionLocalOf { false }
internal val LocalLaunchSource = staticCompositionLocalOf<LaunchSource?> { null }

@Composable
internal fun LaunchMediaBackground(
    source: LaunchSource,
    modifier: Modifier = Modifier,
    light: Boolean = false,
    onReady: () -> Unit = {},
    onFailure: () -> Unit = {},
    editorVideo: (@Composable (Modifier, () -> Unit) -> Unit)? = null,
) {
    val media = source.media
    val progress = remember(source.file) { Animatable(0f) }
    var ready by remember(source.file, if (editorVideo == null) media.start else 0L, if (editorVideo == null) media.length else 0L) { mutableStateOf(false) }
    var reduced by remember { mutableStateOf(false) }
    val latestReady by rememberUpdatedState(onReady)
    LaunchedEffect(ready, media.effect, media.length) {
        reduced = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        if (ready) {
            latestReady()
            progress.snapTo(0f)
            if (!reduced && media.effect != LaunchEffect.STILL) {
                progress.animateTo(1f, tween(if (media.effect == LaunchEffect.FADE) 480 else media.length.toInt()))
            }
        }
    }
    Box(modifier.fillMaxSize().clipToBounds().background(if (light) Color.White else Color.Black)) {
        val frame = Modifier.fillMaxSize().graphicsLayer {
            val t = progress.value
            val extra = if (reduced) 0f else when (media.effect) {
                LaunchEffect.PUSH -> t * .14f
                LaunchEffect.PULL -> (1f - t) * .14f
                else -> 0f
            }
            val ratio = media.width.toFloat() / media.height * size.height / size.width.coerceAtLeast(1f)
            scaleX = maxOf(1f, ratio) * media.zoom * (1 + extra)
            scaleY = maxOf(1f, 1 / ratio.coerceAtLeast(.001f)) * media.zoom * (1 + extra)
            translationX = (.5f - media.x) * (scaleX - 1) * size.width
            translationY = (.5f - media.y) * (scaleY - 1) * size.height
            alpha = if (!reduced && media.effect == LaunchEffect.FADE) t else 1f
        }
        if (media.video && editorVideo != null) {
            editorVideo(frame) { ready = true }
        } else if (media.video) {
            var rendered by remember(source.file, media.start, media.length) { mutableStateOf(false) }
            var failed by remember(source.file, media.start, media.length) { mutableStateOf(false) }
            var missingPoster by remember(source.file, media.start) { mutableStateOf(false) }
            if (!rendered) AsyncImage(source.file.launchPoster(media.start), null, frame,
                contentScale = ContentScale.FillBounds, onSuccess = { ready = true },
                onError = { missingPoster = true })
            if (!failed) LaunchClip(source, frame.graphicsLayer { alpha = if (rendered) 1f else 0f },
                reduced, { rendered = true; ready = true }, { failed = true; rendered = false })
            LaunchedEffect(failed, missingPoster) { if (failed && missingPoster) onFailure() }
        } else {
            AsyncImage(source.file, null, frame, contentScale = ContentScale.FillBounds,
                onSuccess = { ready = true }, onError = { onFailure() })
        }
        Box(Modifier.matchParentSize().background((if (light) Color.White else Color.Black).copy(alpha = media.shade)))
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun LaunchClip(source: LaunchSource, modifier: Modifier, reduced: Boolean,
    onReady: () -> Unit, onFailure: () -> Unit) {
    val context = LocalContext.current
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val latestReady by rememberUpdatedState(onReady)
    val latestFailure by rememberUpdatedState(onFailure)
    val media = source.media
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    DisposableEffect(source.file) {
        val instance = runCatching { ExoPlayer.Builder(context).build() }.getOrNull()
        player = instance
        if (instance == null) latestFailure()
        else {
            instance.volume = 0f
            instance.trackSelectionParameters = instance.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            instance.repeatMode = Player.REPEAT_MODE_ONE
            instance.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() = latestReady()
                override fun onPlayerError(error: PlaybackException) = latestFailure()
            })
        }
        onDispose { instance?.release() }
    }
    LaunchedEffect(player, media.start, media.length) {
        val current = player ?: return@LaunchedEffect
        val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(media.start)
            .setEndPositionMs(media.start + media.length).build()
        current.setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(source.file)).setClippingConfiguration(clip).build())
        current.prepare()
    }
    LaunchedEffect(player, state, reduced) {
        player?.playWhenReady = !reduced && state.isAtLeast(Lifecycle.State.RESUMED)
    }
    AndroidView(factory = { TextureView(it) }, modifier = modifier, update = { player?.setVideoTextureView(it) })
}

@Composable
internal fun MediaOnlyLaunch(source: LaunchSource, windowReady: Boolean, onFinished: () -> Unit) {
    val finish = rememberLaunchCompletion(onFinished)
    val window by rememberUpdatedState(windowReady)
    var ready by remember { mutableStateOf(false) }
    val exit = remember { Animatable(0f) }
    LaunchedEffect(source) {
        withTimeoutOrNull(2000) { snapshotFlow { ready && window }.first { it } }
        if (ready && coroutineContext[MotionDurationScale]?.scaleFactor != 0f) {
            delay(source.media.length - 240)
            withTimeoutOrNull(300) { exit.animateTo(1f, tween(240)) }
        }
        finish()
    }
    BackHandler { finish() }
    Box(Modifier.fillMaxSize().testTag("launch_animation").graphicsLayer { alpha = 1f - exit.value }
        .skipLaunchOnDoubleTap(finish)) {
        LaunchMediaBackground(source, onReady = { ready = true }, onFailure = { finish() })
    }
}
