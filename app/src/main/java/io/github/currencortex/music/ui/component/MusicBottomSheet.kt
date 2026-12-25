package io.github.currencortex.music.ui.component

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.nativeui.LocalGlassBlurEnabled
import io.github.currencortex.music.ui.component.nativeui.LocalLiquidGlassEnabled
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.NestedMusicTheme
import io.github.suqi8.coui.kmp.overlay.OverlayBottomSheet

private val MusicBottomSheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)

/** Native gestures and motion, with the same full-panel material as MusicOverlayDialog. */
@Composable internal fun MusicBottomSheet(show: Boolean, title: String?, onDismissRequest: () -> Unit,
    onDismissFinished: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val backdrop = LocalMusicDialogBackdrop.current
    val liveMaterial = backdrop != null && Build.VERSION.SDK_INT >= 33 &&
        (LocalLiquidGlassEnabled.current || LocalGlassBlurEnabled.current)
    NestedMusicTheme(colors = musicDialogColors()) {
        // COUI's OverlayBottomSheet paints its fallback fill inside a Squircle(32.dp) whose
        // corners extend further out than a circular RoundedCornerShape(32.dp). When drawing
        // live glass/blur material, keep COUI's native fill transparent and attach the sampled
        // material directly to backgroundModifier so no dark corner ears poke out behind the arc.
        OverlayBottomSheet(
            show = show,
            title = title?.let(MusicTextFormat::stripTrailingTitlePeriod),
            backgroundColor = if (liveMaterial) Color.Transparent else musicDialogFallbackColor(),
            cornerRadius = 32.dp,
            insideMargin = DpSize(24.dp, 0.dp),
            outsideMargin = DpSize(0.dp, 0.dp),
            modifier = modifier,
            backgroundModifier = if (liveMaterial) {
                Modifier.musicDialogMaterial(
                    backdrop = backdrop,
                    shape = MusicBottomSheetShape,
                    drawFallback = false,
                    drawShadow = false,
                )
            } else {
                Modifier
            },
            enablePullUp = !liveMaterial,
            materialStroke = !liveMaterial,
            onDismissRequest = onDismissRequest,
            onDismissFinished = onDismissFinished,
            content = content,
        )
    }
}
