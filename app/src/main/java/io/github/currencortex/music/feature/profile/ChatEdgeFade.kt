package io.github.currencortex.music.feature.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Fade scrolling messages into the page; the header and composer draw above this layer. */
@Composable
internal fun ChatEdgeFade(atTop: Boolean, modifier: Modifier = Modifier) {
    val surface = COUITheme.colorScheme.background
    Box(modifier.clearAndSetSemantics {}.drawWithCache {
        val fade = if (atTop) {
            Brush.verticalGradient(
                0f to surface,
                0.62f to surface.copy(alpha = 0.94f),
                0.85f to surface.copy(alpha = 0.52f),
                1f to surface.copy(alpha = 0f),
            )
        } else {
            Brush.verticalGradient(
                0f to surface.copy(alpha = 0f),
                0.35f to surface.copy(alpha = 0.72f),
                1f to surface,
            )
        }
        onDrawBehind { drawRect(fade) }
    })
}
