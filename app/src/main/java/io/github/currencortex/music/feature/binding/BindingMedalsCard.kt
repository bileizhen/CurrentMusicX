package io.github.currencortex.music.feature.binding

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun BindingMedalsCard(state: BindingMedalsState, onRetry: () -> Unit) {
    SettingsGroup(Modifier.fillMaxWidth().testTag("binding_medals")) {
        Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("我的勋章", Modifier.weight(1f), style = MusicTheme.typography.subsectionTitle)
                state.value?.let { Text(MusicTextFormat.valueWithUnit(it.total, "枚"),
                    style = MusicTheme.typography.numericCounter,
                    color = COUITheme.colorScheme.labelSecondaryVariant) }
            }
            when {
                state.loading -> Text("正在加载勋章…", Modifier.padding(horizontal = 16.dp),
                    style = MusicTheme.typography.bodyCompact,
                    color = COUITheme.colorScheme.labelSecondaryVariant)
                state.error != null -> Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(state.error, Modifier.weight(1f), style = MusicTheme.typography.bodyCompact,
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                    GlassActionButton("重试", onRetry, Modifier.testTag("binding_medals_retry"), fillWidth = false)
                }
                state.value != null -> if (state.value.medals.isEmpty()) {
                    Text("还没有获得勋章", Modifier.padding(horizontal = 16.dp).testTag("binding_medals_empty"),
                        style = MusicTheme.typography.bodyCompact,
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                } else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(state.value.medals) { index, medal ->
                        Column(Modifier.width(96.dp).testTag("binding_medal_$index"),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AsyncImage(medal.image, null, Modifier.size(72.dp), contentScale = ContentScale.Fit)
                            Text(medal.name, style = MusicTheme.typography.trackSubtitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}
