package io.github.currencortex.music.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.suqi8.coui.kmp.basic.*

@Composable internal fun PosterControls(
    enabled: Boolean, play: () -> Unit, shuffle: () -> Unit, ink: Color,
    actionIcon: ImageVector, actionLabel: String, actionEnabled: Boolean, action: () -> Unit,
    actionTag: String, tagPrefix: String = "playlist",
) {
    Row(Modifier.fillMaxWidth().padding(top = 19.dp).testTag("${tagPrefix}_playback_panel"),
        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        SideControl(MusicIcons.Shuffle, "随机播放", enabled, "${tagPrefix}_shuffle", shuffle)
        Row(Modifier.widthIn(max = 176.dp).weight(1f, fill = false).width(164.dp).heightIn(min = 50.dp)
            .clip(CircleShape).background(Color.White.copy(alpha = if (enabled) 1f else .65f))
            .testTag(if (tagPrefix == "playlist") "play_library_all" else "${tagPrefix}_play_all").semantics { contentDescription = "播放全部" }
            .clickable(enabled, role = Role.Button, onClick = play).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(Icons.Default.PlayArrow, null, Modifier.size(26.dp), tint = ink)
            Text("播放", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1)
            Spacer(Modifier.width(5.dp))
        }
        SideControl(actionIcon, actionLabel, actionEnabled, actionTag, action)
    }
}

@Composable private fun SideControl(icon: ImageVector, label: String, enabled: Boolean, tag: String, action: () -> Unit) {
    Box(Modifier.size(50.dp).clip(CircleShape).background(Color.White.copy(alpha = .17f))
        .testTag(tag).clickable(enabled, role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(23.dp), tint = Color.White.copy(alpha = if (enabled) 1f else .5f))
    }
}
