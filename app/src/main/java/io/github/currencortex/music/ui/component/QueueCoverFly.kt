package io.github.currencortex.music.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.github.suqi8.coui.kmp.squircle.squircleClip
import kotlin.math.min
import kotlin.math.roundToInt

private const val COVER_FLIGHT_MS = 600

/** One cover on its way from a song row to the play-queue control, in window coordinates. */
internal class CoverFlight(val id: Long, val cover: String, val from: Rect, val target: Offset)

/** Covers waiting for [QueueCoverFlyOverlay] to fly them to the play-queue control. */
@Stable class QueueCoverFlights {
    internal val active = mutableStateListOf<CoverFlight>()
    private var nextId = 0L
    /** Without a target nothing flies; the action that started the flight still happens. */
    fun launch(cover: String, from: Rect, target: Rect?) {
        if (target == null || cover.isBlank() || from.width <= 0f || target.width <= 0f) return
        active += CoverFlight(nextId++, cover, from, target.center)
    }
}

@Composable fun rememberQueueCoverFlights() = remember { QueueCoverFlights() }

/** Drawn above the page and the dock, so a cover can cross from a list into the mini player. */
@Composable fun QueueCoverFlyOverlay(flights: QueueCoverFlights) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().testTag("queue_cover_flights").clearAndSetSemantics {}
        .onGloballyPositioned { origin = it.positionInWindow() }) {
        flights.active.forEach { flight ->
            key(flight.id) { FlyingCover(flight, origin) { flights.active -= flight } }
        }
    }
}

@Composable private fun FlyingCover(flight: CoverFlight, origin: Offset, onFinished: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val progress = remember { Animatable(0f) }
    val currentOnFinished by rememberUpdatedState(onFinished)
    val from = flight.from.translate(-origin)
    val target = flight.target - origin
    val endSide = with(density) { 18.dp.toPx() }
    // Rises off the row before falling into the queue control, the way a thrown card travels.
    val lift = min((target - from.center).getDistance() * .3f, with(density) { 160.dp.toPx() })
    val control = Offset((from.center.x + target.x) / 2f, min(from.center.y, target.y) - lift)
    LaunchedEffect(flight) {
        if ((coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f) progress.snapTo(1f)
        else progress.animateTo(1f, tween(COVER_FLIGHT_MS, easing = LinearOutSlowInEasing))
        currentOnFinished()
    }
    // The row shows this request at the same size, so it leaves the memory cache without a placeholder.
    AsyncImage(remember(context, flight.cover) {
        ImageRequest.Builder(context).data(coverRequestUrl(flight.cover, 160)).size(160).build() },
        contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.offset { IntOffset(from.left.roundToInt(), from.top.roundToInt()) }
            .size(with(density) { from.width.toDp() })
            // Outside the corner clip, which would otherwise pin the flying copy to the row's cover.
            .graphicsLayer {
                // Only the layer changes per frame; nothing here recomposes.
                transformOrigin = TransformOrigin(.5f, .5f)
                val p = progress.value
                val q = 1f - p
                val point = from.center * (q * q) + control * (2f * q * p) + target * (p * p)
                translationX = point.x - from.center.x
                translationY = point.y - from.center.y
                scaleX = 1f + (endSide / from.width - 1f) * p
                scaleY = scaleX
                alpha = ((1f - p) / .2f).coerceIn(0f, 1f)
            }
            .squircleClip(10.dp))
}
