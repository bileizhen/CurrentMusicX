package io.github.currencortex.music.feature.announcement

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable fun AnnouncementArchiveScreen(vm: AnnouncementArchiveViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    AnnouncementArchivePage(state, onBack, vm::refresh)
}

@Composable internal fun AnnouncementArchivePage(state: AnnouncementArchiveState, onBack: () -> Unit,
    refresh: () -> Unit, onOpenLink: ((String) -> Unit)? = null) {
    val colors = COUITheme.colorScheme
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    // A refreshed catalog cannot leave a detail dialog pointing at a different announcement.
    LaunchedEffect(state.items) { selected = null }
    MusicSnackbarLoadError(state.error, active = LocalMusicPageActive.current,
        loading = state.loading, onAction = { refresh() })
    MusicSubpage("公告", "announcement_archive", onBack, backTag = "announcement_back", actions = {
        MusicTextAction(if (state.loading) "加载中" else "刷新", refresh,
            Modifier.testTag("announcement_refresh"), enabled = !state.loading)
    }) { topInset ->
        SpringLazyColumn(Modifier.fillMaxSize().testTag("announcement_list"),
            contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 32.dp)),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state.loading && state.items.isEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Text("正在加载公告…", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
                }
            }
            if (!state.loading && state.error == null && state.items.isEmpty()) item {
                Text("暂无公告", Modifier.padding(vertical = 24.dp).testTag("announcement_empty"),
                    style = MusicTheme.typography.bodyPrimary, color = colors.labelSecondaryVariant)
            }
            if (state.items.isNotEmpty()) item {
                Text(MusicTextFormat.joinMetadata("全部公告", MusicTextFormat.valueWithUnit(state.items.size, "条")),
                    style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant)
            }
            itemsIndexed(state.items, key = { index, item -> "${item.id}:$index" }) { index, item ->
                SettingsGroup {
                    SettingsPreference(item.title, modifier = Modifier.testTag("announcement_item_${item.id}"),
                        onClick = { selected = index }, footer = {
                    Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                        if (item.pinned) Text("置顶", style = MusicTheme.typography.chipLabel, color = colors.primary)
                        val date = remember(item.createdAt) {
                            if (item.createdAt <= 0) "" else runCatching {
                                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
                                    .format(Instant.ofEpochSecond(item.createdAt))
                            }.getOrDefault("")
                        }
                        Text(MusicTextFormat.joinMetadata(item.author.ifBlank { "CurrentStation" }, date),
                            style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant)
                    }
                    })
                }
            }
        }
    }
    selected?.takeIf { it in state.items.indices }?.let { index ->
        key(state.items) {
            AnnouncementDialog(state.items, initialIndex = index, showSuppressionAction = false,
                onOpenLink = onOpenLink, onDismiss = { selected = null })
        }
    }
}
