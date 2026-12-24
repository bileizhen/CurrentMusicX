package io.github.currencortex.music.feature.player

// Adapted from QsMusic 5b538aa. See assets/legal/QsMusic-MIT.txt.

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import io.github.currencortex.music.core.media.DockAudioLevel
import io.github.currencortex.music.ui.component.coverRequestUrl
import io.github.currencortex.music.ui.component.blurBackgroundPixels
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private data class ArtLayer(val key: String, val image: ImageBitmap, val color: Color, val weight: Float)

private class AlbumScene {
    var layers by mutableStateOf<List<ArtLayer>>(emptyList())
    var changedAt by mutableLongStateOf(0L)
    private val BLEND_MS = 1600f

    fun blend(time: Long): Float =
        ((time - changedAt) / BLEND_MS).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

    fun publish(key: String, image: ImageBitmap, average: Color) {
        val last = layers.lastOrNull()
        if (last?.key == key && last.image === image) return
        val now = SystemClock.elapsedRealtime()
        val p = blend(now)
        val old = if (p >= 0.999f) {
            listOfNotNull(last?.copy(weight = 1f))
        } else {
            layers
                .mapIndexed { i, art -> art.copy(weight = if (i == layers.lastIndex) p else art.weight * (1f - p)) }
                .filter { it.weight > .001f }
        }
        layers = old + ArtLayer(key, image, average, 1f)
        changedAt = if (old.isEmpty()) now - BLEND_MS.toLong() else now
    }

    fun averageColor(image: ImageBitmap): Color {
        val px = image.toPixelMap()
        var r = 0f; var g = 0f; var b = 0f; var n = 0
        for (y in 0 until px.height step 8) for (x in 0 until px.width step 8) {
            val c = px[x, y]; r += c.red; g += c.green; b += c.blue; n++
        }
        n = n.coerceAtLeast(1)
        return Color(r / n, g / n, b / n)
    }
}

/** Follows the system "animator duration scale", so reduced-motion users get a still background. */
@Composable
private fun rememberMotionEnabled(): Boolean {
    val context = LocalContext.current
    val motion = remember { mutableStateOf(animationsOn(context)) }
    DisposableEffect(context) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { motion.value = animationsOn(context) }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return motion.value
}

private fun animationsOn(context: android.content.Context) =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

/**
 * Apple Music's moving background: the cover, enlarged, saturated and heavily blurred,
 * drawn as a few slowly drifting and rotating layers.
 */
@Composable
internal fun ConceptBackdrop(cover: String, meter: DockAudioLevel, isPlaying: Boolean, modifier: Modifier) {
    val scene = remember { AlbumScene() }
    val coverUrl = cover.takeIf { it.isNotBlank() }
    val motion = rememberMotionEnabled()
    val context = LocalContext.current
    LaunchedEffect(context, coverUrl) {
        // Keep the previous layers only while the replacement is in flight.
        if (coverUrl == null) {
            scene.layers = emptyList()
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context).data(coverRequestUrl(coverUrl, 300))
            .size(300).allowHardware(false).build()
        val result = SingletonImageLoader.get(context).execute(request)
        currentCoroutineContext().ensureActive()
        if (result !is SuccessResult) {
            scene.layers = emptyList()
            return@LaunchedEffect
        }
        val (texture, color) = withContext(Dispatchers.Default) {
            val bitmap = result.image.toBitmap().asImageBitmap()
            val average = scene.averageColor(bitmap)
            if (Build.VERSION.SDK_INT >= 31) bitmap to average else {
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w * h)
                bitmap.readPixels(pixels)
                android.graphics.Bitmap.createBitmap(blurBackgroundPixels(pixels, w, h, 28), w, h,
                    android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() to average
            }
        }
        scene.publish(coverUrl, texture, color)
    }

    var frame by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var reactLevel by remember { mutableFloatStateOf(0f) }
    var reactPulse by remember { mutableFloatStateOf(0f) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    LifecycleResumeEffect(meter, motion && active && isPlaying) {
        val subscription = if (motion && active && isPlaying) meter.acquire() else null
        onPauseOrDispose { subscription?.close() }
    }
    val sceneChangedAt = scene.changedAt
    LaunchedEffect(motion, active, isPlaying, sceneChangedAt) {
        if (!motion || !active) return@LaunchedEffect
        while (isActive) {
            val now = SystemClock.elapsedRealtime()
            frame = now
            val sample = meter.sample
            val live = isPlaying && System.nanoTime() - sample.timestampNanos in 0L..300_000_000L
            val targetL = if (live) sample.energy else 0f
            val targetP = if (live) sample.pulse else 0f
            reactLevel += (targetL - reactLevel) * 0.28f
            reactPulse += (targetP - reactPulse) * 0.36f
            if (!isPlaying && scene.blend(now) >= 0.999f && reactLevel < 0.002f && reactPulse < 0.002f) {
                reactLevel = 0f
                reactPulse = 0f
                break
            }
            delay(33L)
        }
    }
    val filter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply {
            setToSaturation(1.85f)
            for (row in 0..2) for (column in 0..4) this[row, column] *= .72f
        })
    }
    val blendPaint = remember { Paint().apply { blendMode = BlendMode.Plus } }
    BoxWithConstraints(modifier.clipToBounds()) {
        Canvas(
            Modifier
                .size(maxWidth / 4, maxHeight / 4)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f); scaleX = 4f; scaleY = 4f
                    if (Build.VERSION.SDK_INT >= 31) renderEffect = BlurEffect(18.dp.toPx(), 18.dp.toPx(), TileMode.Mirror)
                },
        ) {
            val now = frame
            val p = if (motion) scene.blend(now) else 1f
            val layers = scene.layers
            if (layers.isEmpty()) {
                drawRect(Color(0xFF30303B))
                return@Canvas
            }
            val seconds = if (motion) now / 1000.0 else 0.0
            if (layers.size == 1 || p >= 0.999f) {
                val layer = layers.last()
                drawRect(lerp(layer.color, Color.Black, (.55f - reactPulse * .06f).coerceIn(.42f, .55f)))
                drawAlbum(layer.image, seconds, filter, reactLevel, reactPulse)
            } else {
                layers.forEachIndexed { i, layer ->
                    val weight = if (i == layers.lastIndex) p else layer.weight * (1f - p)
                    if (weight > .001f) {
                        blendPaint.alpha = weight
                        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), blendPaint)
                        drawRect(lerp(layer.color, Color.Black, (.55f - reactPulse * .06f).coerceIn(.42f, .55f)))
                        drawAlbum(layer.image, seconds, filter, reactLevel, reactPulse)
                        drawContext.canvas.restore()
                    }
                }
            }
        }
        val liftStep = ((reactPulse * 0.065f + reactLevel * 0.025f).coerceIn(0f, 0.08f) * 200f).roundToInt()
        val scrimBrush = remember(liftStep) {
            val lift = liftStep / 200f
            Brush.verticalGradient(
                listOf(
                    Color.Black.copy(alpha = (.14f - lift * 0.7f).coerceAtLeast(0.06f)),
                    Color.Black.copy(alpha = (.30f - lift).coerceAtLeast(0.20f)),
                    Color.Black.copy(alpha = (.50f - lift * 0.8f).coerceAtLeast(0.40f)),
                ),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(scrimBrush)
        }
    }
}

private fun DrawScope.drawAlbum(image: ImageBitmap, time: Double, filter: ColorFilter, level: Float, pulse: Float) {
    for (i in 0..3) {
        val speed = 0.24 - i * 0.042
        val a = time * speed * (if (i % 2 == 1) -1.0 else 1.0) + i * 1.65
        val cx = size.width * (.5 + .34 * cos(a)).toFloat()
        val cy = size.height * (.48 + .30 * sin(a * 0.85 + i * 0.6)).toFloat()
        val breathe = 1f + 0.12f * sin(time * 0.38 + i * 1.4).toFloat() + level * 0.035f + pulse * 0.045f
        val edge = size.maxDimension * (1.28f - i * 0.14f) * breathe
        rotate(((a * 180.0 / PI * 0.9) % 360.0).toFloat(), Offset(cx, cy)) {
            drawImage(
                image,
                dstOffset = IntOffset((cx - edge / 2).roundToInt(), (cy - edge / 2).roundToInt()),
                dstSize = IntSize(edge.roundToInt(), edge.roundToInt()),
                colorFilter = filter,
                alpha = (if (i == 0) 0.95f else 0.72f + pulse * 0.08f).coerceAtMost(1f),
            )
        }
    }
}

// Keep the subject above the measured song title even with large text or a short window.
internal fun conceptHeight(width: Float, height: Float, title: Float, tall: Boolean): Float {
    val native = if (tall) width * 4f / 3f else width
    val target = height * title.coerceIn(.25f, .85f) / if (tall) .72f else .87f
    return target.coerceIn(native, native * 1.3f).coerceAtMost(height)
}

// The final transparent stop is at 95% of the gradient, not of the video.
// Clamp the mask independently of the minimum height needed for the artwork crop.
internal const val PortraitVideoClearStop = .95f

internal fun portraitVideoMaskHeight(videoHeight: Float, fadeEndPx: Float): Float =
    minOf(videoHeight, fadeEndPx / PortraitVideoClearStop).coerceAtLeast(0f)

internal fun conceptMask(wide: Boolean, start: Float, extent: Float, boundary: Float, progress: Float): Brush {
    val edge = boundary.coerceIn(.32f, .95f)
    val amount = progress.coerceIn(0f, 1f)
    fun opacity(value: Float) = Color.White.copy(alpha = 1f - amount * (1f - value))
    val stops = arrayOf(
        0f to opacity(if (wide) .92f else .46f),
        edge * .24f to opacity(1f),
        edge * .61f to opacity(1f),
        edge * .83f to opacity(.64f),
        edge to opacity(.18f),
        1f to opacity(0f),
    )
    return if (wide) Brush.horizontalGradient(*stops, startX = start, endX = start + extent)
    else Brush.verticalGradient(*stops, startY = start, endY = start + extent)
}


// QsMusic NowPlaying: the movie and the ordinary album background are separate scenes.
// Place the base *under* the video. Do not re-tint the lower controls with the album image.
@Composable
internal fun MotionBase(color: Int?, title: Float, opacity: () -> Float, modifier: Modifier) {
    val base = color?.let { Color(it) } ?: Color.Black
    val bright = base.luminance() > .55f
    Canvas(modifier.graphicsLayer { alpha = opacity() }) {
        drawRect(base)
        if (bright) {
            val fadeTop = (title - 110.dp.toPx()).coerceAtLeast(0f)
            drawRect(Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0f),
                0.2f to Color.Black.copy(alpha = 0.26f),
                0.5f to Color.Black.copy(alpha = 0.36f),
                1f to Color.Black.copy(alpha = 0.42f),
                startY = fadeTop, endY = size.height,
            ))
        }
    }
}
