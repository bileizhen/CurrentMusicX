package io.github.currencortex.music.feature.style

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.currencortex.music.ui.component.MusicPlaceholder
import io.github.currencortex.music.ui.component.coverRequestUrl
import io.github.currencortex.music.ui.theme.MusicTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Artwork and ambient surface share the first song's image, including Coil's existing cache. */
@Composable internal fun rememberStyleTint(cover: String): MutableState<Color?> =
    remember(cover) { mutableStateOf(null) }

@Composable internal fun styleSurface(tint: Color?): Color {
    val surface = COUITheme.colorScheme.cardBackground
    val dark = surface.luminance() < .3f
    return animateColorAsState(lerp(surface, tint ?: surface, if (dark) .28f else .20f), tween(220), label = "style tint").value
}

@Composable internal fun StyleArtwork(cover: String, modifier: Modifier, tint: MutableState<Color?>, pixels: Int = 360,
    pending: Boolean = false, contentDescription: String = "第一首歌曲封面",
    onArtworkReady: ((Boolean) -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember(cover) { mutableStateOf(cover.isNotBlank()) }
    var failed by remember(cover) { mutableStateOf(cover.isBlank()) }
    SideEffect { onArtworkReady?.invoke(!loading && !pending) }
    Box(modifier.background(COUITheme.colorScheme.labelPrimary.copy(alpha = .06f)), contentAlignment = Alignment.Center) {
        if (loading || pending) MusicPlaceholder(Modifier.matchParentSize())
        if (failed && !pending) Text("♪", style = MusicTheme.typography.heroDisplay, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .22f))
        if (cover.isNotBlank()) AsyncImage(
            model = remember(context, cover, pixels) { ImageRequest.Builder(context)
                .data(coverRequestUrl(cover, pixels)).size(pixels).allowHardware(false).build() },
            contentDescription = contentDescription, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
            onSuccess = { result ->
                loading = false; failed = false
                scope.launch {
                    // Sample a tiny software bitmap off the UI thread; no palette dependency or extra request.
                    tint.value = withContext(Dispatchers.Default) {
                        val samples = result.result.image.artworkSamples(12) ?: return@withContext null
                        var red = 0; var green = 0; var blue = 0
                        for (pixel in samples) {
                            red += android.graphics.Color.red(pixel)
                            green += android.graphics.Color.green(pixel)
                            blue += android.graphics.Color.blue(pixel)
                        }
                        Color(red / samples.size, green / samples.size, blue / samples.size)
                    }
                }
            },
            onError = { loading = false; failed = true })
    }
}

// Palette extraction is optional. A decoder may return a smaller bitmap or one without CPU access.
internal fun coil3.Image.artworkSamples(size: Int): IntArray? = try {
    val source = toBitmap()
    if (source.isRecycled || source.config == android.graphics.Bitmap.Config.HARDWARE || size <= 0) null
    else {
        // Scale the whole source before sampling, including non-square covers.
        val bitmap = android.graphics.Bitmap.createScaledBitmap(source, size, size, true)
        IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
    }
} catch (_: IllegalStateException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
