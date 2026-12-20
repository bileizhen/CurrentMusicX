package io.github.currencortex.music.feature.player

// Adapted from QsMusic 5b538aa. See assets/legal/QsMusic-MIT.txt.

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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
        val now = (System.nanoTime()/1000000L)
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

@Composable internal fun ConceptBackdrop(cover:String, image:ImageBitmap?,meter:DockAudioLevel,isPlaying:Boolean,modifier:Modifier){
    val motion=true
    val scene=remember{AlbumScene()}
    LaunchedEffect(cover,image){
        if(image==null)scene.layers=emptyList() else scene.publish(cover,image,scene.averageColor(image))
    }
    var frame by remember { mutableLongStateOf((System.nanoTime()/1000000L)) }
    var reactLevel by remember { mutableFloatStateOf(0f) }
    var reactPulse by remember { mutableFloatStateOf(0f) }
    val active=true
    DisposableEffect(meter, motion, active, isPlaying) {
        val subscription = if (motion && active && isPlaying) meter.acquire() else null
        onDispose { subscription?.close() }
    }
    val sceneChangedAt = scene.changedAt
    LaunchedEffect(motion, active, isPlaying, sceneChangedAt) {
        if (!motion || !active) return@LaunchedEffect
        while (isActive) {
            val now = (System.nanoTime()/1000000L)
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
                    renderEffect = BlurEffect(18.dp.toPx(), 18.dp.toPx(), TileMode.Mirror)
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
