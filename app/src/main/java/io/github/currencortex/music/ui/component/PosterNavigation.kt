package io.github.currencortex.music.ui.component

import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.nav.transition.*

internal data class PosterOrigin(val route: String, val parent: String, val bounds: Rect, val motion: PlaylistContainerMotion)

// COUI owns the clock for both directions. No timer or second navigation stack.
internal const val PosterMotionMillis = 480
private val posterMotion = NavMotion(programmatic = NavSettleSpec.Tween(PosterMotionMillis, CubicBezierEasing(.32f, .04f, .20f, 1f)))

private class PosterClip(val start: Rect, val remaining: Float, val scale: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val x = (size.width * scale - start.width).coerceAtLeast(0f) * remaining / (2f * scale)
        val y = (size.height * scale - start.height).coerceAtLeast(0f) * remaining / (2f * scale)
        val radius = with(density) { 20.dp.toPx() } * remaining / scale
        return Outline.Rounded(RoundRect(Rect(x, y, size.width - x, size.height - y), CornerRadius(radius)))
    }
}

internal fun posterTransition(bounds: Rect) = navGraphicsTransition(motion = posterMotion) { scope ->
    val depth = scope.relativeDepth
    if (depth <= 0f && size.width > 0f && size.height > 0f) {
        val remaining = (-depth).coerceIn(0f, 1f)
        val start = maxOf(bounds.width / size.width, bounds.height / size.height).coerceIn(.2f, 1f)
        val scale = 1f - (1f - start) * remaining
        scaleX = scale
        scaleY = scale
        translationX = (bounds.center.x - size.width / 2f) * remaining
        translationY = (bounds.center.y - size.height / 2f) * remaining
        val fade = ((1f - remaining) / .65f).coerceIn(0f, 1f)
        alpha = fade * fade * (3f - 2f * fade)
        clip = remaining > .001f
        shape = PosterClip(bounds, remaining, scale)
    } else {
        // Leave the parent at full bleed. Scaling it exposes the navigation surface at both edges.
        scaleX = 1f
        scaleY = 1f
        translationX = 0f
        translationY = 0f
        alpha = 1f
        clip = false
    }
}
