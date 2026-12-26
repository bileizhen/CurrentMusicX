package io.github.currencortex.music.feature.library

import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.library.PlaylistLikeImportState
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun PlaylistLikeImportDialog(state: PlaylistLikeImportState,
    onClose: () -> Unit, onStop: () -> Unit, onRetry: () -> Unit) {
    MusicDialog(if (state.running) "正在导入网易云我喜欢" else "网易云导入结果", onDismiss = onClose) {
        val colors = COUITheme.colorScheme
        Column(Modifier.testTag("playlist_like_import").heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.name, style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary)
            Text(
                if (state.running && state.total == 0) "正在读取歌单与网易云账号…"
                else "${state.processed} / ${MusicTextFormat.valueWithUnit(state.total, "首")}",
                style = MusicTheme.typography.numericRank,
                color = colors.labelPrimary,
            )
            if (state.running) Box(Modifier.fillMaxWidth().height(6.dp)
                .background(colors.labelPrimary.copy(alpha = .08f), RoundedCornerShape(3.dp))) {
                val progress = if (state.total > 0) state.processed.toFloat() / state.total else 0f
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight()
                    .background(colors.primary, RoundedCornerShape(3.dp)))
            }
            Text(
                MusicTextFormat.joinMetadata("成功 ${state.imported}", "跳过 ${state.skipped}", "失败 ${state.failed}"),
                style = MusicTheme.typography.numericCounter,
                color = colors.labelPrimary,
            )
            Text("跳过已喜欢、重复及非网易云歌曲。", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
            state.error?.let { Text(it, style = MusicTheme.typography.bodySecondary, color = colors.error) }
            if (state.processed < state.total && !state.running)
                Text(
                    "还有 ${MusicTextFormat.valueWithUnit(state.total - state.processed, "首")}未处理，可重试补齐。",
                    style = MusicTheme.typography.numericCounter,
                    color = colors.labelSecondaryVariant,
                )
            state.failures.forEach { Text(it, style = MusicTheme.typography.bodyCompact, color = colors.error) }
        }
        if (state.running) {
            Text("关闭面板后仍会继续导入；请保持应用运行。", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
            MusicDialogActions(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicDialogButton("后台导入", onClick = onClose, modifier = Modifier.weight(1f).testTag("playlist_import_background"))
                MusicDialogButton("停止导入", onClick = onStop, modifier = Modifier.weight(1f).testTag("playlist_import_stop"))
            }
        } else {
            MusicDialogActions(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicDialogButton("关闭", onClick = onClose, modifier = Modifier.weight(1f))
                if (state.error != null || state.failed > 0)
                    MusicDialogButton("重试补齐", onClick = onRetry, modifier = Modifier.weight(1f).testTag("playlist_import_retry"))
            }
        }
    }
}
