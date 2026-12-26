package io.github.currencortex.music.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
fun HomeScreen() {
    val colors = COUITheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.GroupGap),
    ) {
        Column(
            Modifier.fillMaxWidth().then(io.github.currencortex.music.ui.component.LocalRootTabSwipe.current),
            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault),
        ) {
            Text("CurrentMusic", style = MusicTheme.typography.heroDisplay, color = colors.labelPrimary)
            Text("音乐，从这里开始", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
        }
        Card {
            Column(
                Modifier.padding(20.dp).widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose),
            ) {
                Text("欢迎使用 CurrentMusic", style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary)
                Text(
                    "使用搜索寻找歌曲，登录你的 CurrentMusic 账户。",
                    style = MusicTheme.typography.bodySecondary,
                    color = colors.labelSecondaryVariant,
                )
            }
        }
    }
}
