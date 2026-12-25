package io.github.currencortex.music.feature.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import io.github.suqi8.coui.kmp.theme.COUITheme

internal data class ArtistRelease(val name: String, val cover: String, val route: String)

@Composable internal fun ArtistStage(
    home: Boolean, title: String, image: String, summary: String, scroll: LazyListState,
    back: () -> Unit, reload: () -> Unit, about: () -> Unit, enabled: Boolean, start: (Boolean) -> Unit,
    release: ArtistRelease?, navigate: (String) -> Unit, prefix: String = "artist",
    body: @Composable (androidx.compose.ui.unit.Dp, @Composable () -> Unit) -> Unit,
) {
    val tint = rememberStyleTint(image)
    if (!home) {
        MusicSubpage(title, "${prefix}_page", back, backTag = "${prefix}_back") { body(it) {} }
        return
    }
    var height by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val space = (maxHeight * .33f).coerceIn(62.dp, 340.dp)
        PlaylistPageLayout(image, scroll, height, "${prefix}_page", poster = true, posterTint = tint,
            initialHeroHeight = space + 216.dp, portrait = true, toolbar = { progress ->
                Row(Modifier.fillMaxWidth().height(SettingsToolbarHeight).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(back, "返回", Modifier.testTag("${prefix}_back")) {
                        Icon(MusicIcons.Back, null, Modifier.size(22.dp), tint = COUITheme.colorScheme.labelPrimary)
                    }
                    Text(title, Modifier.weight(1f).padding(horizontal = 10.dp), style = MusicTheme.typography.sectionTitle,
                        color = COUITheme.colorScheme.labelPrimary.copy(alpha = ((progress - .65f) / .35f).coerceIn(0f, 1f)),
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    GlassIconButton(reload, "刷新音乐人") {
                        Icon(Icons.Default.Refresh, null, Modifier.size(21.dp), tint = COUITheme.colorScheme.labelPrimary)
                    }
                }
            }) { inset ->
            body(inset) {
                Column(Modifier.fillMaxWidth().onSizeChanged { height = it.height }.testTag("${prefix}_hero"),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(space))
                    Text(title, Modifier.testTag("${prefix}_name").clickable(onClick = about),
                        color = MusicInk.MediaPrimary, style = MusicTheme.typography.heroDisplay,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (summary.isNotBlank()) Text(summary, Modifier.padding(top = MusicTypographySpacing.InnerGapDefault),
                        style = MusicTheme.typography.numericCounter, color = MusicInk.PosterSubtitle,
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = .16f))
                            .testTag(if (prefix == "artist") "artist_open_about" else "qq_artist_open_brief")
                            .clickable(role = Role.Button, onClick = about), contentAlignment = Alignment.Center) {
                            Icon(MusicIcons.Info, "音乐人简介", Modifier.size(24.dp), tint = Color.White)
                        }
                        Box(Modifier.size(72.dp).clip(CircleShape).background(Color.White.copy(alpha = if (enabled) 1f else .6f))
                            .testTag(if (prefix == "artist") "play_library_all" else "qq_artist_play_all")
                            .clickable(enabled, role = Role.Button) { start(false) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.PlayArrow, "播放热门歌曲", Modifier.size(45.dp), tint = posterInk(tint.value))
                        }
                        Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = .16f))
                            .clickable(enabled, role = Role.Button) { start(true) }, contentAlignment = Alignment.Center) {
                            Icon(MusicIcons.Shuffle, "随机播放", Modifier.size(23.dp), tint = Color.White)
                        }
                    }
                    if (release != null) {
                        val source = rememberAlbumSource(release.cover, release.name)
                        Row(Modifier.padding(top = 23.dp).widthIn(max = 440.dp).fillMaxWidth().then(source.modifier)
                            .clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = .16f))
                            .clickable(role = Role.Button) { source.open { navigate(release.route) } }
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
