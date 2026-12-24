package io.github.currencortex.music.feature.home

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.squircle.SquircleDefaults
import io.github.suqi8.coui.kmp.squircle.squircleClip
import io.github.suqi8.coui.kmp.squircle.squircleSurface
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun HomeLibraryShortcuts(navigate: (String) -> Unit, inRoom: Boolean,
    likesRoute: String = "lib/likes", playlistsRoute: String = "lib/playlists",
    fourthTitle: String? = null, fourthIcon: ImageVector = MusicIcons.Headphones,
    fourthTag: String = "open_rooms", fourthRoute: String = "room/list") {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("home_shortcuts"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HomeShortcut("我喜欢", MusicIcons.Heart, "open_likes", { navigate(likesRoute) }, Modifier.weight(1f))
        HomeShortcut("歌单", MusicIcons.List, "open_playlists", { navigate(playlistsRoute) }, Modifier.weight(1f))
        HomeShortcut("听歌识曲", MusicIcons.Microphone, "open_recognition", { navigate("lib/recognition") }, Modifier.weight(1f))
        HomeShortcut(fourthTitle ?: if (inRoom) "回到房间" else "一起听", fourthIcon, fourthTag,
            { navigate(fourthRoute) }, Modifier.weight(1f))
    }
}

@Composable internal fun HomeShortcut(title: String, icon: ImageVector, tag: String, onClick: () -> Unit, modifier: Modifier) {
    val colors = COUITheme.colorScheme
    val dark = COUITheme.isDark
    val rootBgActive = LocalRootBackgroundActive.current
    val interaction = remember { MutableInteractionSource() }
    val tileFill = if (rootBgActive) {
        colors.cardBackground.copy(alpha = if (dark) 0.56f else 0.72f)
    } else {
        colors.labelPrimary.copy(alpha = if (dark) 0.085f else 0.055f)
    }
    Column(
        modifier
            .couiPressScale(interaction)
            .squircleClip(16.dp)
            .testTag(tag)
            .clickable(
                role = Role.Button,
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(46.dp)
                .squircleSurface(
                    color = tileFill,
                    cornerRadius = 15.dp,
                    weight = SquircleDefaults.Weight,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = colors.labelPrimary.copy(alpha = 0.88f))
        }
        Text(
            title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = colors.labelPrimary.copy(alpha = 0.88f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
