package io.github.currencortex.music.feature.home

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.HomeBrandTitle
import io.github.currencortex.music.ui.component.LocalSideRailAvatarDocked
import io.github.currencortex.music.ui.component.LocalWideHeaderLyrics
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsRootTopBar
import io.github.currencortex.music.ui.component.nativeui.couiPressScale
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.squircle.SquircleDefaults
import io.github.suqi8.coui.kmp.squircle.squircleClip
import io.github.suqi8.coui.kmp.squircle.squircleSurface
import io.github.suqi8.coui.kmp.theme.COUITheme

internal data class HomeShortcutItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val tag: String,
    val onClick: () -> Unit,
)

internal fun defaultHomeShortcuts(
    navigate: (String) -> Unit,
    inRoom: Boolean,
    likesRoute: String = "lib/likes",
    playlistsRoute: String = "lib/playlists",
    fourthTitle: String? = null,
    fourthSubtitle: String? = null,
    fourthIcon: ImageVector = MusicIcons.Headphones,
    fourthTag: String = "open_rooms",
    fourthRoute: String = "room/list",
): List<HomeShortcutItem> = listOf(
    HomeShortcutItem("我喜欢", "红心收藏歌曲", MusicIcons.Heart, "open_likes") { navigate(likesRoute) },
    HomeShortcutItem("歌单", "自建与收藏", MusicIcons.List, "open_playlists") { navigate(playlistsRoute) },
    HomeShortcutItem("听歌识曲", "识别身边旋律", MusicIcons.Microphone, "open_recognition") { navigate("lib/recognition") },
    HomeShortcutItem(
        title = fourthTitle ?: if (inRoom) "回到房间" else "一起听",
        subtitle = fourthSubtitle ?: if (inRoom) "继续同步播放" else "与好友同频",
        icon = fourthIcon,
        tag = fourthTag,
    ) { navigate(fourthRoute) },
)

/**
 * Single-row wide Home top bar that pairs the brand wordmark, centered search capsule, and live
 * synced lyrics capsule (once the profile avatar moves to the right DuoSideRail) on one line.
 */
@Composable
internal fun HomeRootTopBar(
    toolbarTag: String,
    inlineSearch: Boolean,
    searchBar: @Composable () -> Unit,
    avatar: @Composable RowScope.() -> Unit,
) {
    val avatarDockedInRail = inlineSearch && LocalSideRailAvatarDocked.current
    val wideLyrics = LocalWideHeaderLyrics.current
    SettingsRootTopBar(
        title = "Current Music",
        modifier = Modifier.testTag(toolbarTag),
        titleContent = { HomeBrandTitle() },
        centerContent = if (inlineSearch) {
            {
                Box(
                    Modifier.weight(1f).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.widthIn(max = if (avatarDockedInRail) 460.dp else 520.dp).fillMaxWidth()) {
                        searchBar()
                    }
                }
            }
        } else null,
        actions = {
            if (avatarDockedInRail) {
                wideLyrics?.invoke()
            } else {
                avatar()
            }
        },
    )
}

/**
 * Asymmetric 2-column iPhone Duo bento header:
 * Left pane hosts the interactive 3D Daily Recommendation deck inside a squircle card;
 * Right pane pairs the Personal Roaming quick-launcher with a 2x2 tactile shortcuts grid.
 */
@Composable
internal fun HomeWideHeroBento(
    hero: @Composable () -> Unit,
    roaming: @Composable () -> Unit,
    shortcuts: List<HomeShortcutItem>,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Measure the hero pane first (avoiding IntrinsicSize queries on BoxWithConstraints inside
        // DailyRecommendationHero), then match the right bento pane to the hero's exact height.
        Layout(
            content = {
                SettingsGroup(Modifier.heightIn(min = 276.dp)) {
                    hero()
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HomeShortcutTileGrid(
                        items = shortcuts,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    roaming()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { measurables, constraints ->
            val gapPx = 16.dp.roundToPx()
            val totalWidth = constraints.maxWidth.coerceAtLeast(0)
            val usableWidth = (totalWidth - gapPx).coerceAtLeast(0)
            val leftWidth = (usableWidth * 1.26f / 2.26f).toInt().coerceAtLeast(0)
            val rightWidth = (usableWidth - leftWidth).coerceAtLeast(0)
            val leftPlaceable = measurables[0].measure(
                Constraints(
                    minWidth = leftWidth,
                    maxWidth = leftWidth,
                    minHeight = 0,
                    maxHeight = constraints.maxHeight,
                ),
            )
            val rightHeight = leftPlaceable.height.coerceIn(0, constraints.maxHeight)
            val rightPlaceable = measurables[1].measure(
                Constraints.fixed(rightWidth, rightHeight),
            )
            val height = maxOf(leftPlaceable.height, rightPlaceable.height)
            layout(totalWidth, height) {
                leftPlaceable.placeRelative(0, 0)
                rightPlaceable.placeRelative(leftWidth + gapPx, 0)
            }
        }
        footer?.invoke()
    }
}

@Composable
internal fun HomeShortcutTileGrid(
    items: List<HomeShortcutItem>,
    modifier: Modifier = Modifier,
) {
    val rows = remember(items) { items.chunked(2) }
    Column(
        modifier = modifier.testTag("home_shortcuts"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { row ->
            Row(
                Modifier.fillMaxWidth().weight(1f, fill = true),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { item ->
                    HomeShortcutBentoTile(item, Modifier.weight(1f).fillMaxHeight())
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HomeShortcutBentoTile(item: HomeShortcutItem, modifier: Modifier = Modifier) {
    val colors = COUITheme.colorScheme
    val dark = COUITheme.isDark
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .couiPressScale(interaction)
            .squircleSurface(
                color = colors.cardBackground,
                cornerRadius = 20.dp,
                weight = SquircleDefaults.Weight,
            )
            .squircleClip(20.dp)
            .testTag(item.tag)
            .clickable(
                role = Role.Button,
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = item.onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp)
                .squircleSurface(
                    color = colors.labelPrimary.copy(alpha = if (dark) 0.10f else 0.055f),
                    cornerRadius = 12.dp,
                    weight = SquircleDefaults.Weight,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(item.icon, null, Modifier.size(21.dp), tint = colors.labelPrimary.copy(alpha = 0.88f))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                item.title,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.labelPrimary,
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    item.subtitle,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.labelSecondaryVariant,
                )
            }
        }
    }
}

/** Multi-column song grid card block for dense tablet / desktop Recent & New tracks sections. */
@Composable
internal fun HomeMultiColumnSongGrid(
    songs: List<Song>,
    columns: Int,
    modifier: Modifier = Modifier,
    rowContent: @Composable (index: Int, song: Song) -> Unit,
) {
    val colors = COUITheme.colorScheme
    val indexedRows = remember(songs, columns) {
        songs.mapIndexed { index, song -> index to song }.chunked(columns.coerceAtLeast(1))
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        indexedRows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (index, song) ->
                    Box(
                        Modifier.weight(1f)
                            .squircleSurface(
                                color = colors.cardBackground,
                                cornerRadius = 20.dp,
                                weight = SquircleDefaults.Weight,
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        rowContent(index, song)
                    }
                }
                repeat(columns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
