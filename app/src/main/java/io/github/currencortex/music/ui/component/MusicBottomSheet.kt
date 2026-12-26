package io.github.currencortex.music.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.suqi8.coui.kmp.overlay.OverlayBottomSheet

/** COUI 17 native bottom sheet with blurred panel material and fallback surface. */
@Composable internal fun MusicBottomSheet(show: Boolean, title: String?, onDismissRequest: () -> Unit,
    onDismissFinished: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    OverlayBottomSheet(
        show = show,
        title = title?.let(MusicTextFormat::stripTrailingTitlePeriod),
        cornerRadius = 32.dp,
        insideMargin = DpSize(24.dp, 0.dp),
        outsideMargin = DpSize(0.dp, 0.dp),
        modifier = modifier,
        enablePullUp = true,
        onDismissRequest = onDismissRequest,
        onDismissFinished = onDismissFinished,
        content = content,
    )
}
