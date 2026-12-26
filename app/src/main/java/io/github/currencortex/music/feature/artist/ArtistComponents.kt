package io.github.currencortex.music.feature.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.library.*
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun albumCategory(type: String): String = when (type.trim().lowercase(java.util.Locale.ROOT)) {
    "专辑", "album" -> "album"
    "单曲", "single" -> "single"
    "ep", "ep/单曲" -> "ep"
    else -> "other"
}
private fun albumTypeLabel(type: String) = when (albumCategory(type)) {
    "album" -> "专辑"; "single" -> "单曲"; "ep" -> "EP"; else -> type
}
internal fun artistAlbumsForDisplay(albums: List<Album>, filter: String): List<Album> =
    albums.filter { filter == "all" || albumCategory(it.type) == filter }

internal fun artistCount(value: Long): String = when {
    value >= 100_000_000 -> "%.1f亿".format(java.util.Locale.ROOT, value / 100_000_000.0)
    value >= 10_000 -> "%.1f万".format(java.util.Locale.ROOT, value / 10_000.0)
    else -> value.toString()
}

private fun albumDate(album: Album): String = if (album.publishTime > 0)
    Instant.ofEpochMilli(album.publishTime).atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ISO_LOCAL_DATE) else "发行日期未知"
private fun albumCaption(album: Album) = MusicTextFormat.joinMetadata(
    albumDate(album),
    if (album.size > 0) MusicTextFormat.valueWithUnit(album.size, "首") else null,
)

@Composable internal fun ArtistSectionTitle(title: String, action: String? = null, onClick: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.InnerGapLoose, bottom = MusicTypographySpacing.SectionGapBelow),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
        if (action != null) MusicTextAction("$action ›", onClick)
    }
}
@Composable internal fun ArtistEmpty(message: String) {
    Text(
        MusicTextFormat.stripTrailingTitlePeriod(message),
        Modifier.padding(vertical = 12.dp),
        style = MusicTheme.typography.bodySecondary,
        color = COUITheme.colorScheme.labelSecondaryVariant,
    )
}
@Composable internal fun ArtistSectionError(message: String, retry: String, onRetry: () -> Unit, loading: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
        Text(message, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
        MusicTextAction(retry, onRetry, enabled = !loading)
    }
}
@Composable internal fun ArtistPlayHeader(title: String, count: Int, enabled: Boolean, onPlay: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("play_library_all"), verticalAlignment = Alignment.CenterVertically) {
        MusicTransportButton(title, onPlay, Modifier.size(48.dp), prominent = true, enabled = enabled)
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(title, style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
            Text(MusicTextFormat.valueWithUnit(count, "首"), style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}
@Composable internal fun ArtistAlbumCard(album: Album, modifier: Modifier, navigate: (String) -> Unit, kugou: Boolean = false) {
    MusicArtworkCard(album.cover, album.name, albumDate(album),
        { navigate(if (kugou) "kugou/album/${album.id}" else "lib/album/${album.id}") },
        modifier.testTag("catalog_entry_${album.id}"), enabled = album.id > 0, pixels = 480, playlistTransition = true)
}
@Composable internal fun ArtistAlbumRow(album: Album, navigate: (String) -> Unit, kugou: Boolean = false) {
    val source = io.github.currencortex.music.ui.component.rememberAlbumSource(album.cover, album.name)
    Row(Modifier.fillMaxWidth().then(source.modifier).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) {
        source.open { navigate(if (kugou) "kugou/album/${album.id}" else "lib/album/${album.id}") }
    }
        .testTag("catalog_entry_${album.id}").padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        MusicCover(album.cover, Modifier.size(88.dp), 240, cornerRadius = 12.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(album.name, style = MusicTheme.typography.trackTitle, color = COUITheme.colorScheme.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(albumCaption(album), style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
            if (album.type.isNotBlank()) Text(albumTypeLabel(album.type), style = MusicTheme.typography.navLabel, color = COUITheme.colorScheme.primary)
        }
    }
}
@Composable internal fun ArtistAlbumFilters(filter: String, onFilter: (String) -> Unit, order: String,
    onSort: (String) -> Unit, visible: Int, loaded: Int, total: Int, more: Boolean) {
    val colors = COUITheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("all" to "全部", "album" to "专辑", "single" to "单曲", "ep" to "EP", "other" to "其他")) { (key, title) ->
                Text(title, Modifier.clip(RoundedCornerShape(24.dp))
                    .background(if (key == filter) colors.primary.copy(alpha = .14f) else colors.cardBackground)
                    .semantics { selected = key == filter }.clickable(role = Role.Tab) { onFilter(key) }
                    .testTag("artist_album_filter_$key").padding(horizontal = 22.dp, vertical = 14.dp),
                    color = if (key == filter) colors.primary else colors.labelSecondaryVariant, style = MusicTheme.typography.buttonSecondary)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (more) MusicTextFormat.joinMetadata(
                    "已加载 $loaded / ${MusicTextFormat.valueWithUnit(maxOf(total, loaded), "张")}",
                    "显示 ${MusicTextFormat.valueWithUnit(visible, "张")}",
                ) else "共 ${MusicTextFormat.valueWithUnit(visible, "张")}",
                Modifier.weight(1f),
                style = MusicTheme.typography.numericCounter,
                color = colors.labelSecondaryVariant,
            )
            MusicTextAction(if (order == "time") "按时间排序 ↓" else "按热度排序 ↓",
                { onSort(if (order == "time") "hot" else "time") }, Modifier.testTag("artist_album_sort"))
        }
        if (more) Text("类型筛选适用于已加载的专辑", style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant)
    }
}
@Composable internal fun ArtistMvCard(mv: MvDto, modifier: Modifier, navigate: (String) -> Unit, kugou: Boolean = false) {
    val route = when {
        mv.qqMusic -> "qq/mv/${mv.mvVid.ifBlank { "vid_${mv.id}" }}"
        kugou || mv.kugou -> "kugou/mv/${mv.mvHash.ifBlank { "vid_${mv.id}" }}"
        else -> "lib/mv/${mv.id}"
    }
    val mvTagId = mv.mvVid.ifBlank { mv.mvHash }.ifBlank { mv.id.toString() }
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { navigate(route) }
        .testTag("artist_mv_$mvTagId"), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))) {
            MusicCover(mv.cover, Modifier.matchParentSize(), 640, cornerRadius = 16.dp)
            Text("MV", Modifier.align(Alignment.TopStart).padding(10.dp).background(Color.Black.copy(alpha = .6f), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp), color = MusicInk.MediaPrimary, style = MusicTheme.typography.badgeMicro)
            if (mv.duration > 0) Text("${mv.duration / 60000}:${(mv.duration / 1000 % 60).toString().padStart(2, '0')}",
                Modifier.align(Alignment.BottomEnd).padding(10.dp).background(Color.Black.copy(alpha = .6f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp), color = MusicInk.MediaPrimary, style = MusicTheme.typography.numericTimer)
        }
        Text(mv.name, style = MusicTheme.typography.trackTitle, color = COUITheme.colorScheme.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
@Composable internal fun ArtistBiographyPreview(state: ArtistUiState, onOpen: () -> Unit) {
    ArtistSectionTitle("艺人百科", "查看详情", onOpen)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(COUITheme.colorScheme.cardBackground)
        .clickable(role = Role.Button, onClick = onOpen).testTag("artist_bio_preview").padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicCover(state.displayArtist?.cover.orEmpty(), Modifier.size(48.dp), 160, cornerRadius = 24.dp)
            Text(state.displayArtist?.name ?: "艺人百科", style = MusicTheme.typography.subsectionTitle, color = COUITheme.colorScheme.labelPrimary)
        }
        val brief = state.biography?.briefDesc?.takeIf { it.isNotBlank() } ?: state.displayArtist?.briefDesc.orEmpty()
        when {
            brief.isNotBlank() -> Text(
                brief,
                Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                style = MusicTheme.typography.bodyReading,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                color = COUITheme.colorScheme.labelSecondaryVariant,
            )
            state.biographyLoading -> LoadingTextList(2)
            state.biographyError != null -> Text("简介暂未加载，点击查看详情并重试", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            else -> Text("查看基本信息与艺人资料", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
        state.overview?.takeIf { it.awardTitle.isNotBlank() || it.awardCount > 0 }?.let { ArtistAwards(it) }
    }
}
@Composable internal fun ArtistAwards(overview: ArtistOverview) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        overview.awardImages.firstOrNull()?.let { MusicCover(it, Modifier.size(48.dp), 160, cornerRadius = 8.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            if (overview.awardTitle.isNotBlank()) Text(overview.awardTitle, style = MusicTheme.typography.cardTitle, color = COUITheme.colorScheme.labelPrimary)
            if (overview.awardCount > 0) Text(MusicTextFormat.valueWithUnit(overview.awardCount, "项成就"), style = MusicTheme.typography.numericCounter,
                color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}
