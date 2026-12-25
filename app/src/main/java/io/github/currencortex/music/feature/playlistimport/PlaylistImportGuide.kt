package io.github.currencortex.music.feature.playlistimport

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun ImportStep(number: Int, label: String) {
    val colors = COUITheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            number.toString().padStart(2, '0'),
            color = colors.primary,
            style = MusicTheme.typography.numericCounter,
            modifier = Modifier.background(colors.primary.copy(alpha = .1f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp),
        )
        Text(label, style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary)
    }
}

/** The record motif shares the player's visual language and follows the user's theme. */
@Composable internal fun PlaylistImportHero(mode: PlaylistImportMode) {
    val title = when (mode) {
        PlaylistImportMode.LINKS -> "把歌单带过来"
        PlaylistImportMode.TEXT -> "把歌名变成歌单"
        PlaylistImportMode.IMAGES -> "从一张截图开始"
        PlaylistImportMode.LOCAL -> "导入本地收藏"
    }
    val summary = when (mode) {
        PlaylistImportMode.LINKS -> "复制链接，继续听你的收藏。"
        PlaylistImportMode.TEXT -> "用歌名和歌手匹配歌曲。"
        PlaylistImportMode.IMAGES -> "识别截图，收藏喜欢的歌曲。"
        PlaylistImportMode.LOCAL -> "只匹配信息，音频留在本机。"
    }
    SettingsGroup { SettingsPreference(title, summary) }
}

@Composable internal fun PlaylistImportGuide() {
    val colors = COUITheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GuideRow("↗", "在原应用里分享歌单", "复制歌单、个人主页或文章的链接。")
        Box(Modifier.padding(start = 19.dp).width(1.dp).height(12.dp).background(colors.labelSecondaryVariant.copy(alpha = .2f)))
        GuideRow("↙", "回到这里粘贴", "支持整段分享文字，一次最多 ${MusicTextFormat.valueWithUnit(10, "个链接")}。")
    }
}

@Composable private fun GuideRow(symbol: String, title: String, detail: String) {
    val colors = COUITheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp).background(colors.cardBackground, CircleShape), contentAlignment = Alignment.Center) {
            Text(symbol, style = COUITheme.textStyles.headlineM, color = colors.primary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(title, style = MusicTheme.typography.cardTitle, color = colors.labelPrimary)
            Text(detail, style = COUITheme.textStyles.description, color = colors.labelSecondaryVariant)
        }
    }
}
