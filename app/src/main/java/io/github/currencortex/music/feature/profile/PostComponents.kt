package io.github.currencortex.music.feature.profile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.currencortex.music.ui.component.nativeui.GlassIconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.profile.PostAttachment
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

internal fun postAttachmentLabel(type: String) = when (type) {
    "song" -> "单曲"; "album" -> "专辑"; "artist" -> "歌手"; "playlist" -> "歌单"; else -> "音乐内容"
}

@Composable internal fun PostAttachmentTile(card: PostAttachment, modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null, enabled: Boolean = true, trailing: @Composable RowScope.() -> Unit = {}) {
    val colors = COUITheme.colorScheme
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.labelPrimary.copy(alpha = .04f))
        .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
        .heightIn(min = 68.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MusicCover(card.pic, Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(card.name, style = MusicTheme.typography.trackTitleCompact, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(MusicTextFormat.joinMetadata(postAttachmentLabel(card.type), card.sub),
                style = COUITheme.textStyles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelSecondaryVariant)
        }
        trailing()
    }
}

@Composable internal fun PostAction(icon: ImageVector, label: String, click: () -> Unit, modifier: Modifier = Modifier,
    count: Int? = null, selected: Boolean = false, enabled: Boolean = true) {
    val color = if (selected) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelSecondaryVariant
    GlassIconButton(click, label, modifier.semantics { this.selected = selected }, enabled = enabled) {
        if (count == null) {
            Icon(icon, null, Modifier.size(21.dp), tint = color.copy(alpha = if (enabled) 1f else .4f))
        } else Row(Modifier.height(23.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            Icon(icon, null, Modifier.align(Alignment.Bottom).size(20.dp),
                tint = color.copy(alpha = if (enabled) 1f else .4f))
            Text("$count", Modifier.align(Alignment.Top).widthIn(max = 18.dp).clearAndSetSemantics {},
                style = MusicTheme.typography.numericBadge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = color.copy(alpha = if (enabled) 1f else .4f))
        }
    }
}
