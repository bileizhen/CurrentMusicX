package io.github.currencortex.music.feature.library

import androidx.compose.animation.core.*
import androidx.compose.foundation.lazy.LazyListState
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.currencortex.music.ui.component.*

@Composable internal fun PlaylistPoster(cover: String, surface: Color, modifier: Modifier, visible: Boolean,
    list: LazyListState, pull: PlaylistPullMotion?, tint: MutableState<Color?>?, portrait: Boolean) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, tween(780, easing = CubicBezierEasing(.18f,.68f,.26f,1f)))
    }
    val ink = surface
    var loaded by remember(cover) { mutableStateOf<coil3.Image?>(null) }
    LaunchedEffect(loaded, tint) {
        val image = loaded ?: return@LaunchedEffect
        if (tint != null) tint.value = withContext(Dispatchers.Default) {
            val bitmap = android.graphics.Bitmap.createScaledBitmap(image.toBitmap(), 32, 32, true)
            val samples = IntArray(1024)
            bitmap.getPixels(samples, 0, 32, 0, 0, 32, 32)
            posterSeed(samples)
        }
    }
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = visible && LocalMusicPageActive.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val drift = if (active && cover.isNotBlank()) rememberInfiniteTransition(label = "海报").animateFloat(
        initialValue = 0f, targetValue = 1f, animationSpec = infiniteRepeatable(
            tween(8600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "封面缓移") else null
    Box(modifier.clipToBounds().background(Color(0xFF252831)).testTag("playlist_artwork_background")) {
        if (cover.isNotBlank()) {
            // Leave room for the zoom and crop without decoding the full camera original.
            val pixels = (LocalWindowInfo.current.containerSize.width * 3 / 2).coerceIn(1200, 1920)
            val hd = remember(cover, pixels) { posterArtworkUrl(cover, pixels) }
            var fallback by remember(cover, pixels) { mutableStateOf(false) }
            val image = remember(context, cover, pixels, fallback) {
                ImageRequest.Builder(context).data(if (fallback) cover else hd)
                    .placeholderMemoryCacheKey(coverRequestUrl(cover, 900))
                    .size(pixels).allowHardware(false).crossfade(120).build()
            }
            AsyncImage(image, if (portrait) "音乐人照片" else "封面", contentScale = ContentScale.Crop,
                alignment = if (portrait) androidx.compose.ui.Alignment.TopCenter else androidx.compose.ui.Alignment.Center,
                onSuccess = { loaded = it.result.image },
                onError = { if (!fallback && hd != cover) fallback = true },
                modifier = Modifier.matchParentSize().testTag("playlist_cover").graphicsLayer {
                    val t = drift?.value ?: 0f
                    // Keep the mask tied to the text. The photo moves more slowly than the mask.
                    val y = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else 0f
                    val scroll = (y / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val stretch = (pull?.offset ?: 0f) / size.height.coerceAtLeast(1f)
                    val opening = 1f - reveal.value
                    scaleX = if (portrait) 1.03f + .035f * t + .12f * opening + .42f * scroll
                        else 1.065f + .085f * t + .28f * opening + .42f * scroll + 2.6f * stretch
                    scaleY = scaleX
                    translationX = size.width * (if (portrait) .012f * t else .05f * t - .02f)
                    translationY = y * .205f + size.height * (if (portrait) .06f * opening else .8f * stretch - .038f * t + .07f * opening)
                })
        }
        Box(Modifier.matchParentSize().background(if (portrait) Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .3f), .24f to Color.Transparent, .36f to ink.copy(alpha = .11f),
            .54f to ink.copy(alpha = .78f), .71f to ink, 1f to ink
        ) else Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .20f), .26f to Color.Transparent,
            .42f to ink.copy(alpha = .06f), .61f to ink.copy(alpha = .84f),
            .76f to ink, 1f to ink)))
    }
}
