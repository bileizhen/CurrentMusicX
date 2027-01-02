package io.github.currencortex.music.feature.artist

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.feature.library.PlaylistPageLayout
import io.github.currencortex.music.feature.library.posterInk
import io.github.currencortex.music.feature.style.rememberStyleTint
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.SelectAll
import io.github.suqi8.coui.kmp.theme.COUITheme

internal data class ArtistRelease(val name: String, val cover: String, val route: String)

@Composable internal fun ArtistStage(
    home: Boolean, title: String, image: String, summary: String, scroll: LazyListState,
    back: () -> Unit, reload: () -> Unit, about: () -> Unit, enabled: Boolean, start: (Boolean) -> Unit,
    release: ArtistRelease?, navigate: (String) -> Unit, prefix: String = "artist",
    follow: @Composable (Boolean) -> Unit = {},
    selectionMode: Boolean = false,
    selectionCount: Int = 0,
    allSelected: Boolean = false,
    selectionBusy: Boolean = false,
    onSelectionClose: (() -> Unit)? = null,
    onSelectionToggleAll: (() -> Unit)? = null,
    onMultiSelect: (() -> Unit)? = null,
    body: @Composable (androidx.compose.ui.unit.Dp, @Composable () -> Unit) -> Unit,
) {
    val tint = rememberStyleTint(image)
    val closeSelection = { if (!selectionBusy) (onSelectionClose ?: back)() }
    if (!home) {
        MusicSubpage(
            title = title,
            tag = "${prefix}_page",
            onBack = if (selectionMode) closeSelection else back,
            backTag = "${prefix}_back",
            toolbar = {
                Crossfade(
                    targetState = selectionMode,
                    animationSpec = tween(200),
                    label = "${prefix}_subpage_toolbar",
                ) { inSelection ->
                    if (inSelection) {
                        MultiSelectTopBar(
                            selectedCount = selectionCount,
                            allSelected = allSelected,
                            busy = selectionBusy,
                            onClose = closeSelection,
                            onToggleSelectAll = { onSelectionToggleAll?.invoke() },
                        )
                    } else {
                        SettingsTopBar(
                            title = title,
                            onBack = back,
                            tag = "${prefix}_page_toolbar",
                            backTag = "${prefix}_back",
                            actions = {
                                if (onMultiSelect != null) {
                                    GlassIconButton(
                                        onClick = onMultiSelect,
                                        description = "多选",
                                        modifier = Modifier.testTag("${prefix}_multi_select"),
                                        enabled = !selectionBusy,
                                    ) {
                                        Icon(
                                            COUIIcons.SelectAll,
                                            null,
                                            Modifier.size(21.dp),
                                            tint = COUITheme.colorScheme.labelPrimary,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            },
        ) { body(it) {} }
        return
    }
    var height by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val space = (maxHeight * .33f).coerceIn(62.dp, 340.dp)
        PlaylistPageLayout(image, scroll, height, "${prefix}_page", poster = true, posterTint = tint,
            initialHeroHeight = space + 216.dp, portrait = true, toolbar = { progress ->
                Crossfade(
                    targetState = selectionMode,
                    animationSpec = tween(200),
                    modifier = Modifier.fillMaxWidth().height(SettingsToolbarHeight),
                    label = "${prefix}_stage_toolbar",
                ) { inSelection ->
                    if (inSelection) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MultiSelectTopBar(
                                selectedCount = selectionCount,
                                allSelected = allSelected,
                                busy = selectionBusy,
                                onClose = closeSelection,
                                onToggleSelectAll = { onSelectionToggleAll?.invoke() },
                                titlePill = true,
                            )
                        }
                    } else {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassIconButton(back, "返回", Modifier.testTag("${prefix}_back")) {
                                Icon(MusicIcons.Back, null, Modifier.size(22.dp), tint = COUITheme.colorScheme.labelPrimary)
                            }
                            Text(
                                title,
                                Modifier.weight(1f).padding(horizontal = 2.dp),
                                style = MusicTheme.typography.sectionTitle,
                                color = COUITheme.colorScheme.labelPrimary.copy(alpha = ((progress - .65f) / .35f).coerceIn(0f, 1f)),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (onMultiSelect != null) {
                                GlassIconButton(
                                    onClick = onMultiSelect,
                                    description = "多选",
                                    modifier = Modifier.testTag("${prefix}_multi_select"),
                                    enabled = !selectionBusy,
                                ) {
                                    Icon(COUIIcons.SelectAll, null, Modifier.size(21.dp), tint = COUITheme.colorScheme.labelPrimary)
                                }
                            }
                            GlassIconButton(reload, "刷新音乐人") {
                                Icon(MusicIcons.Update, null, Modifier.size(21.dp), tint = COUITheme.colorScheme.labelPrimary)
                            }
                        }
                    }
                }
            }) { inset ->
            body(inset) {
                val heroInteractive = !selectionMode
                val heroPlayEnabled = enabled && heroInteractive
                Column(Modifier.fillMaxWidth().onSizeChanged { height = it.height }.testTag("${prefix}_hero"),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(space))
                    Text(title, Modifier.testTag("${prefix}_name").clickable(enabled = heroInteractive, onClick = about),
                        color = MusicInk.MediaPrimary, style = MusicTheme.typography.heroDisplay,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (summary.isNotBlank()) Text(summary, Modifier.padding(top = MusicTypographySpacing.InnerGapDefault),
                        style = MusicTheme.typography.numericCounter, color = MusicInk.PosterSubtitle,
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.padding(top = 10.dp)) { follow(heroInteractive) }
                    Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = .16f))
                            .testTag(if (prefix == "artist") "artist_open_about" else "qq_artist_open_brief")
                            .clickable(enabled = heroInteractive, role = Role.Button, onClick = about), contentAlignment = Alignment.Center) {
                            Icon(MusicIcons.Info, "音乐人简介", Modifier.size(24.dp), tint = Color.White)
                        }
                        Box(Modifier.size(72.dp).clip(CircleShape).background(Color.White.copy(alpha = if (heroPlayEnabled) 1f else .6f))
                            .testTag(if (prefix == "artist") "play_library_all" else "qq_artist_play_all")
                            .clickable(heroPlayEnabled, role = Role.Button) { start(false) }, contentAlignment = Alignment.Center) {
                            Icon(MusicIcons.Play, "播放热门歌曲", Modifier.size(45.dp), tint = posterInk(tint.value))
                        }
                        Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = .16f))
                            .clickable(heroPlayEnabled, role = Role.Button) { start(true) }, contentAlignment = Alignment.Center) {
                            Icon(MusicIcons.Shuffle, "随机播放", Modifier.size(23.dp), tint = Color.White)
                        }
                    }
                    if (release != null) {
                        val source = rememberAlbumSource(release.cover, release.name)
                        Row(Modifier.padding(top = 23.dp).widthIn(max = 440.dp).fillMaxWidth().then(source.modifier)
                            .clip(squircleDp(22.dp)).background(Color.White.copy(alpha = .16f))
                            .clickable(enabled = heroInteractive, role = Role.Button) { source.open { navigate(release.route) } }
                            .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            MusicCover(release.cover, Modifier.size(56.dp), 240, cornerRadius = 10.dp)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                                Text("专辑", color = MusicInk.MediaSecondary, style = MusicTheme.typography.trackSubtitle)
                                Text(release.name, color = MusicInk.MediaPrimary, style = MusicTheme.typography.subsectionTitle,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text("›", Modifier.padding(end = 6.dp), style = COUITheme.textStyles.displayXS.copy(fontWeight = FontWeight.Normal), color = MusicInk.MediaPrimary)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}
