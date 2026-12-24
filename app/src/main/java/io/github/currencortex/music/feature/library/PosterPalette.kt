package io.github.currencortex.music.feature.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.github.currencortex.music.ui.theme.LocalDarkTheme
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.DarkStyle
import io.github.suqi8.coui.kmp.theme.darkColorScheme
import kotlin.math.*

internal val LocalPosterSurface = compositionLocalOf<Color?> { null }

// Vote by hue instead of averaging complementary artwork into gray.
// Almost monochrome photographs retain their neutral character.
internal fun posterSeed(samples: IntArray): Color {
    val weights = FloatArray(24)
    val rgb = Array(24) { FloatArray(3) }
    var light = 0f
    for (pixel in samples) {
        val c = Color(pixel)
        val r = c.red; val g = c.green; val b = c.blue
        val hi = maxOf(r,g,b); val lo = minOf(r,g,b)
        val span = hi - lo
        light += (hi + lo) * .5f
        if (span < .07f || c.alpha < .5f) continue
        val hue = when (hi) {
            r -> (g - b) / span
            g -> 2f + (b - r) / span
            else -> 4f + (r - g) / span
        }
        val bin = ((hue + 6f) * 4f).roundToInt() % 24
        val vote = span * span * c.alpha
        weights[bin] += vote
        rgb[bin][0] += r * vote
        rgb[bin][1] += g * vote
        rgb[bin][2] += b * vote
    }
    val peak = weights.indices.maxBy { weights[it] + .45f * (weights[(it+23)%24] + weights[(it+1)%24]) }
    val w = weights[peak]
    if (w <= samples.size * .0015f) {
        val level = .10f + light / samples.size.coerceAtLeast(1) * .27f
        return Color(level, level, level + .012f)
    }
    val mean = rgb[peak].map { (it / w).coerceIn(0f,1f) }
    val value = mean.max().coerceAtLeast(.01f)
    val target = (.27f + value * .35f).coerceIn(.32f, .62f)
    fun channel(i: Int) = target * (.12f + .88f * mean[i] / value)
    return Color(channel(0),channel(1),channel(2))
}

internal fun posterInk(color: Color?): Color {
    val seed = color ?: Color(0xFF343844)
    // White labels retain at least 5:1 contrast on the solid field.
    var result = seed
    while (result.luminance() > .155f) result = lerp(result, Color.Black, .08f)
    return result
}

@Composable internal fun PosterTheme(enabled: Boolean, tint: MutableState<Color?>?, content: @Composable () -> Unit) {
    if (!enabled) { content(); return }
    val field by animateColorAsState(posterInk(tint?.value), tween(340), label = "封面色")
    val colors = remember(field) {
        darkColorScheme(background = field, surface = lerp(field, Color.White, .095f),
            primary = lerp(field, Color.White, .84f), labelPrimary = Color.White)
    }
    CompositionLocalProvider(LocalDarkTheme provides true, LocalPosterSurface provides field) {
        COUITheme(colors = colors, textStyles = COUITheme.textStyles, darkStyle = DarkStyle.Enhanced) { content() }
    }
}
