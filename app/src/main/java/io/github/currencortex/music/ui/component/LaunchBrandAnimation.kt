package io.github.currencortex.music.ui.component

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.currencortex.music.ui.theme.LocalCustomFont
import kotlin.coroutines.coroutineContext

private const val BRAND = "Current Music"
private const val CLASSIC_MAX_DURATION_MS = 5_000L
private const val INTRO_MS = 1_020
private const val HOLD_MS = 100
private const val FLIGHT_MS = 750
private val brandStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
private val flightEasing = CubicBezierEasing(.32f, 0f, .2f, 1f)

@Stable class LaunchBrandState {
    var active by mutableStateOf(false)
    var anchor by mutableStateOf<Rect?>(null)
    var avatar by mutableStateOf<AvatarFlightOrigin?>(null)
    var avatarPending by mutableStateOf(false)
    var landedAvatarUrl by mutableStateOf<String?>(null)
    val reveal = Animatable(0f)
    val flight = Animatable(0f)
}
val LocalLaunchBrand = staticCompositionLocalOf<LaunchBrandState?> { null }

/** The destination and animated wordmark share one font and measurement, including user scaling. */
@Composable fun HomeBrandTitle() {
    val launch = LocalLaunchBrand.current
    BasicText(BRAND, style = brandStyle.copy(color = COUITheme.colorScheme.labelPrimary,
        fontFamily = LocalCustomFont.current ?: FontFamily.SansSerif),
        modifier = Modifier.testTag("home_brand_title").onGloballyPositioned { launch?.anchor = it.boundsInRoot() }
            .graphicsLayer { alpha = if (launch?.active == true) 0f else 1f })
}

private fun Float.phase(start: Float, end: Float): Float {
    val t = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
private fun mix(a: Float, b: Float, value: Float) = a + (b - a) * value
private fun curve(start: Offset, control: Offset, end: Offset, progress: Float): Offset {
    val q = 1f - progress
    return start * (q * q) + control * (2f * q * progress) + end * (progress * progress)
}

/** Only canvas transforms change per frame; the already-loading home keeps its full viewport. */
@Composable fun LaunchBrandOverlay(state: LaunchBrandState, ready: Boolean, canLandOnHome: Boolean,
    windowReady: Boolean = true, enableBlur: Boolean = true, onFinished: () -> Unit) {
    val latestReady by rememberUpdatedState(ready)
    val latestCanLand by rememberUpdatedState(canLandOnHome)
    val latestWindowReady by rememberUpdatedState(windowReady)
    val finish = rememberLaunchCompletion(onFinished)
    var destination by remember { mutableStateOf<Rect?>(null) }
    var departing by remember { mutableStateOf(false) }
    var departureAvatar by remember { mutableStateOf<AvatarFlightOrigin?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(state, finish.finished) {
        if (finish.finished) return@LaunchedEffect
        val durationScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        val reduced = durationScale == 0f
        // Compose applies the system multiplier to tweens, but the timeout is wall time.
        // Limit slow-motion playback to 2x so the two lines can finish joining and land.
        val adjustment = maxOf(1f, durationScale / 2f)
        val introMs = (INTRO_MS / adjustment).toInt()
        val holdMs = (HOLD_MS / adjustment).toInt()
        val flightMs = (FLIGHT_MS / adjustment).toInt()
        val landingBudget = if (reduced) 0L else ((holdMs + flightMs) * durationScale).toLong() + 50L
        withTimeoutOrNull(CLASSIC_MAX_DURATION_MS) {
            withTimeoutOrNull(CLASSIC_MAX_DURATION_MS - landingBudget) {
                // Avoid animating underneath Android's system splash.
                withTimeoutOrNull(600) { snapshotFlow { latestWindowReady }.first { it } }
                if (reduced) state.reveal.snapTo(1f) else state.reveal.animateTo(1f, tween(introMs, easing = LinearEasing))
                snapshotFlow { latestReady }.first { it }
                if (latestCanLand) withTimeoutOrNull(800) { snapshotFlow { state.avatarPending }.first { !it } }
            }
            state.reveal.snapTo(1f)
            destination = state.anchor?.takeIf { latestCanLand }
            departureAvatar = state.avatar
            departing = true
            if (!reduced) state.flight.animateTo(1f, tween(flightMs, delayMillis = holdMs, easing = flightEasing))
        }
        state.landedAvatarUrl = departureAvatar?.url?.takeIf { latestCanLand }
        finish()
    }
    val avatar = if (departing) departureAvatar else state.avatar
    val avatarReveal = remember { Animatable(0f) }
    LaunchedEffect(avatar != null) {
        // A refreshed account may briefly lose its cached image. Ease the title back too.
        avatarReveal.animateTo(if (avatar == null) 0f else 1f, tween(280))
    }
    val colors = COUITheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val layout = measurer.measure(BRAND, brandStyle.copy(fontFamily = LocalCustomFont.current ?: FontFamily.SansSerif),
        softWrap = false)
    // Split only at the space. Both layers retain the home's exact glyph positions and kerning.
    val space = layout.getBoundingBox(BRAND.indexOf(' '))
    val width = layout.size.width.toFloat()
    val height = layout.size.height.toFloat()
    val blur = enableBlur && Build.VERSION.SDK_INT >= 31 && LocalView.current.isHardwareAccelerated
    BoxWithConstraints(Modifier.fillMaxSize().testTag("launch_animation")
        .clearAndSetSemantics { contentDescription = "Current Music 正在打开" }
        .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
        .skipLaunchOnDoubleTap(finish)) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = 1f - state.flight.value.phase(.18f, 1f)
        }.background(colors.background))

        val viewportWidth = with(density) { maxWidth.toPx() }
        val viewportHeight = with(density) { maxHeight.toPx() }
        val middle = Offset(viewportWidth * .5f, viewportHeight * .5f)
        val lineScale = minOf(1.65f, viewportWidth * .79f / width, viewportHeight * .15f / height).coerceAtLeast(.01f)
        val stackScale = minOf(lineScale * 1.55f, viewportWidth * .72f / maxOf(space.left, width - space.right))
            .coerceAtLeast(lineScale)
        val lineHeight = height * stackScale
        val diameter = minOf(with(density) { 72.dp.toPx() }, viewportHeight * .15f, viewportWidth * .2f)
        fun portrait() = avatarReveal.value * state.reveal.value.phase(.42f, .84f)
        fun center() = middle + Offset(0f, diameter * .62f * portrait() - viewportHeight * .025f)
        fun join() = state.reveal.value.phase(.44f, .91f)

        avatar?.let { photo ->
            val baseSize = with(density) { 64.dp.toPx() }
            AvatarFlightPicture(photo.url, Modifier.align(Alignment.Center).size(64.dp)
                .testTag("launch_avatar").graphicsLayer {
                    val opening = portrait()
                    val start = center() - Offset(0f,
                        mix(lineHeight, height * lineScale * .5f, join()) + diameter * .76f)
                    val target = photo.bounds.takeIf { departing && latestCanLand }
                    val end = target?.center?.minus(origin) ?: start
                    val control = Offset(mix(start.x, end.x, .5f),
                        minOf(start.y, end.y) - minOf(viewportHeight * .12f, 80.dp.toPx()))
                    val position = curve(start, control, end, state.flight.value)
                    translationX = position.x - middle.x
                    translationY = position.y - middle.y
                    scaleX = mix(diameter * mix(.72f, 1f, opening), target?.width ?: diameter, state.flight.value) / baseSize
                    scaleY = scaleX
                    alpha = opening * (if (target == null) 1f - state.flight.value else 1f)
                }, photo.decorationUrl, photo.decorationScale)
        }

        // Record the text at its largest size. A translucent or blurred layer rasterised at
        // toolbar size would visibly soften the glyphs when enlarged for the opening.
        val wordmark = Modifier.align(Alignment.Center)
            .requiredSize(with(density) { (width * stackScale).toDp() }, with(density) { lineHeight.toDp() })
            .testTag("launch_wordmark")
        // Two lines take focus like consecutive lyrics, then open sideways before closing
        // the gap vertically. Once joined they follow a single path to the toolbar.
        Box(wordmark.graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val target = destination?.takeIf { latestCanLand }
            val start = center()
            val end = target?.center?.minus(origin) ?: start - Offset(0f, height * lineScale * .45f)
            val control = Offset(start.x, mix(start.y, end.y, .65f))
            val flight = state.flight.value
            val position = curve(start, control, end, flight)
            translationX = position.x - middle.x
            translationY = position.y - middle.y
            scaleX = mix(lineScale, target?.width?.div(width) ?: lineScale * .92f, flight) / stackScale
            scaleY = scaleX
            alpha = if (target == null) 1f - flight.phase(0f, .7f) else 1f
        }) {
            repeat(2) { line ->
                val second = line == 1
                Canvas(Modifier.fillMaxSize().graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    val t = state.reveal.value
                    val enter = if (second) t.phase(.13f, .46f) else t.phase(0f, .32f)
                    val emphasis = t.phase(.23f, .49f) - t.phase(.54f, .86f)
                    val spread = t.phase(.46f, .79f)
                    val align = t.phase(.67f, .97f)
                    scaleX = mix(stackScale / lineScale, 1f, join())
                    scaleY = scaleX
                    val toCenter = if (second) -space.right / 2f else (width - space.left) / 2f
                    translationX = toCenter * stackScale * scaleX * (1f - spread)
                    translationY = lineHeight * scaleY * ((if (second) .45f else -.45f) * (1f - align) +
                        .62f * (1f - enter))
                    alpha = enter * if (second) 1f else 1f - emphasis * .52f
                    val radius = (1f - enter.phase(0f, .8f)) * 1.8.dp.toPx() * stackScale
                    renderEffect = if (blur && radius > .1f) BlurEffect(radius, radius, TileMode.Decal) else null
                }) {
                    scale(stackScale, pivot = Offset.Zero) {
                        clipRect(if (second) space.center.x else 0f, 0f,
                            if (second) width else space.center.x, height) {
                            drawText(layout, color = colors.labelPrimary)
                        }
                    }
                }
            }
        }
    }
}
