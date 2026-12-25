package io.github.currencortex.music.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun HomeLibraryShortcuts(navigate: (String) -> Unit, inRoom: Boolean,
    likesRoute: String = "lib/likes", playlistsRoute: String = "lib/playlists",
    fourthTitle: String? = null, fourthIcon: ImageVector = MusicIcons.Headphones,
    fourthTag: String = "open_rooms", fourthRoute: String = "room/list") {
    Column(Modifier.fillMaxWidth().testTag("home_shortcuts")) {
        SettingsGroup {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
            HomeShortcut("我喜欢", MusicIcons.Heart, "open_likes", { navigate(likesRoute) }, Modifier.weight(1f))
            HomeShortcut("歌单", MusicIcons.List, "open_playlists", { navigate(playlistsRoute) }, Modifier.weight(1f))
            HomeShortcut("听歌识曲", MusicIcons.Microphone, "open_recognition", { navigate("lib/recognition") }, Modifier.weight(1f))
            HomeShortcut(fourthTitle ?: if (inRoom) "回到房间" else "一起听", fourthIcon, fourthTag,
                { navigate(fourthRoute) }, Modifier.weight(1f))
        }
        }
    }
}

@Composable internal fun HomeShortcut(title: String, icon: ImageVector, tag: String, onClick: () -> Unit, modifier: Modifier) {
    ElasticPress(modifier.testTag(tag).clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() },
        indication = null, onClick = onClick)) {
    Column(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(icon, null, Modifier.size(23.dp), tint = COUITheme.colorScheme.primary)
        Text(title, style = MusicTheme.typography.chipLabel, color = COUITheme.colorScheme.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    }
}
