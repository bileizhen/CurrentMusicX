package io.github.currencortex.music.feature.profile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.R
import io.github.currencortex.music.data.profile.ListeningPlatform
import io.github.currencortex.music.data.profile.ListeningStatus
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.MusicCover
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.SongRow
import io.github.currencortex.music.ui.component.SongRowUi
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Folder
import io.github.suqi8.coui.kmp.icon.extended.Phone
import io.github.suqi8.coui.kmp.theme.COUITheme

internal fun listeningPlatformIconRes(platform: String): Int? = when (ListeningPlatform.canonicalize(platform)) {
    ListeningPlatform.NETEASE -> R.drawable.ic_platform_netease
    ListeningPlatform.QQ_MUSIC -> R.drawable.ic_platform_qq_music
    ListeningPlatform.KUGOU -> R.drawable.ic_platform_kugou
    ListeningPlatform.QISHUI -> R.drawable.ic_platform_qishui
    ListeningPlatform.BILIBILI -> R.drawable.ic_platform_bilibili
    ListeningPlatform.SPOTIFY -> R.drawable.ic_platform_spotify
    ListeningPlatform.YTMUSIC -> R.drawable.ic_platform_youtube_music
    else -> null
}

private fun listeningPlatformFallbackVector(platform: String): ImageVector =
    when (ListeningPlatform.canonicalize(platform)) {
        ListeningPlatform.LOCAL -> COUIIcons.Phone
        ListeningPlatform.NAVIDROME, ListeningPlatform.EMBY -> COUIIcons.Folder
        else -> MusicIcons.Headphones
    }

@Composable
internal fun ListeningPlatformIcon(
    platform: String,
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    tint: Color = COUITheme.colorScheme.primary,
) {
    val iconRes = listeningPlatformIconRes(platform)
    if (iconRes != null) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = modifier.size(size).clip(CircleShape),
        )
    } else {
        Icon(
            imageVector = listeningPlatformFallbackVector(platform),
            contentDescription = null,
            modifier = modifier.size(size),
            tint = tint,
        )
    }
}

@Composable
internal fun ListeningPlatformBadge(
    label: String,
    platform: String,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    Row(
        modifier = modifier
            .background(colors.primary.copy(alpha = 0.1f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ListeningPlatformIcon(platform, size = 12.dp, tint = colors.primary)
        Text(
            text = label,
            style = MusicTheme.typography.navLabel,
            color = colors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun SquareListeningRow(
    listening: ListeningStatus,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    val summary = if (listening.hasTrackName) {
        val track = MusicTextFormat.joinMetadata(listening.name.trim(), listening.artists.trim())
        "正在听：$track"
    } else {
        "正在听歌"
    }
    Row(
        modifier = modifier
            .testTag("discover_user_listening_${listening.canonicalPlatform.ifBlank { "other" }}")
            .semantics(mergeDescendants = true) {
                contentDescription = "${listening.resolvedPlatformLabel}，$summary"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ListeningPlatformBadge(listening.resolvedPlatformLabel, listening.canonicalPlatform)
        Text(
            text = summary,
            modifier = Modifier.weight(1f, fill = false),
            style = COUITheme.textStyles.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = colors.primary,
        )
    }
}

internal fun normalizedPlatformCounts(
    platforms: Map<String, Int>,
    selectedPlatform: String?,
): List<Pair<String, Int>> {
    val merged = LinkedHashMap<String, Int>()
    platforms.forEach { (rawKey, count) ->
        val key = ListeningPlatform.canonicalize(rawKey)
        if (key.isNotEmpty() && count > 0) {
            merged[key] = (merged[key] ?: 0) + count
        }
    }
    val selected = selectedPlatform?.let(ListeningPlatform::canonicalize)?.takeIf { it.isNotEmpty() }
    if (selected != null && selected !in merged) {
        merged[selected] = 0
    }
    return merged.entries.map { it.key to it.value }
}

@Composable
internal fun ListeningPlatformFilterRow(
    platforms: Map<String, Int>,
    selectedPlatform: String?,
    listeningOnly: Boolean,
    onSelectPlatform: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = remember(platforms, selectedPlatform) {
        normalizedPlatformCounts(platforms, selectedPlatform)
    }
    if (items.isEmpty()) return
    val activeSelected = selectedPlatform?.let(ListeningPlatform::canonicalize)?.takeIf { it.isNotEmpty() }
    LazyRow(
        modifier = modifier.fillMaxWidth().testTag("discover_platform_filters"),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (listeningOnly || activeSelected != null) {
            item(key = "all") {
                PlatformFilterPill(
                    label = "全部平台",
                    platform = null,
                    count = null,
                    selected = activeSelected == null,
                    tag = "discover_platform_all",
                    onClick = { onSelectPlatform(null) },
                )
            }
        }
        items(items, key = { (platform, _) -> "platform-$platform" }) { (platform, count) ->
            val selected = activeSelected == platform
            PlatformFilterPill(
                label = ListeningPlatform.label(platform),
                platform = platform,
                count = count.takeIf { it > 0 },
                selected = selected,
                tag = "discover_platform_$platform",
                onClick = { onSelectPlatform(if (selected) null else platform) },
            )
        }
    }
}

@Composable
private fun PlatformFilterPill(
    label: String,
    platform: String?,
    count: Int?,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val colors = COUITheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (selected) colors.primary.copy(alpha = 0.14f) else colors.cardBackground,
        animationSpec = tween(180),
        label = "platform filter background",
    )
    val contentColor = if (selected) colors.primary else colors.labelSecondaryVariant
    val countColor = if (selected) colors.primary else colors.labelSecondaryVariant
    Row(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (platform != null) {
            ListeningPlatformIcon(platform, size = 14.dp, tint = contentColor)
        }
        Text(
            text = label,
            style = if (selected) MusicTheme.typography.chipLabel else MusicTheme.typography.trackSubtitle,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null) {
            Text(
                text = count.toString(),
                style = MusicTheme.typography.numericTimer,
                color = countColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ProfileListeningStatusContent(
    listening: ListeningStatus,
    playableSong: Song?,
    onPlay: (Song) -> Unit,
    onNext: (Song) -> Unit,
    onQueue: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    if (playableSong != null) {
        Column(
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SongRow(
                row = SongRowUi(playableSong),
                onPlay = { onPlay(playableSong) },
                onNext = { onNext(playableSong) },
                onQueue = { onQueue(playableSong) },
            )
            ListeningPlatformBadge(
                label = listening.resolvedPlatformLabel,
                platform = listening.canonicalPlatform,
                modifier = Modifier.padding(bottom = 4.dp).testTag("profile_listening_platform"),
            )
        }
        return
    }
    if (listening.hasTrackName) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .testTag("profile_listening_track")
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (listening.safePicUrl.isNotEmpty()) {
                MusicCover(listening.safePicUrl, Modifier.size(52.dp), cornerRadius = 12.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.fillThin),
                    contentAlignment = Alignment.Center,
                ) {
                    ListeningPlatformIcon(listening.canonicalPlatform, size = 26.dp, tint = colors.primary)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight),
            ) {
                Text(
                    text = listening.name.trim(),
                    style = MusicTheme.typography.trackTitle,
                    color = colors.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (listening.trackSubtitle.isNotEmpty()) {
                    Text(
                        text = listening.trackSubtitle,
                        style = MusicTheme.typography.trackSubtitle,
                        color = colors.labelSecondaryVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ListeningPlatformBadge(
                    label = listening.resolvedPlatformLabel,
                    platform = listening.canonicalPlatform,
                    modifier = Modifier.padding(top = 2.dp).testTag("profile_listening_platform"),
                )
            }
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("profile_listening_platform_only")
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.primary.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center,
        ) {
            ListeningPlatformIcon(listening.canonicalPlatform, size = 22.dp, tint = colors.primary)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight),
        ) {
            Text(
                text = "正在使用 ${listening.resolvedPlatformLabel} 听歌",
                style = MusicTheme.typography.trackTitle,
                color = colors.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (listening.isPrivacyLibrary) {
                Text(
                    text = "隐私曲库仅展示收听平台",
                    style = MusicTheme.typography.trackSubtitle,
                    color = colors.labelSecondaryVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
