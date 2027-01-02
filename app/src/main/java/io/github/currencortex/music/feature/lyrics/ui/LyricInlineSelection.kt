package io.github.currencortex.music.feature.lyrics.ui


import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.MAX_SHARED_LYRIC_LINES
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.fadeEdges
import io.github.currencortex.music.ui.component.squircleDp
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.showMusicMessage
import io.github.suqi8.coui.kmp.basic.Text
import kotlinx.coroutines.flow.first

internal fun toggleSharedLyric(selected: Set<Int>, index: Int): Set<Int> = when {
    index in selected -> selected - index
    selected.size < MAX_SHARED_LYRIC_LINES -> selected + index
    else -> selected
}

internal fun Modifier.lyricLineActions(canSeek: Boolean, seek: () -> Unit, openActions: () -> Unit) =
    combinedClickable(role = Role.Button, onClickLabel = if (canSeek) "跳到此句" else "选择歌词",
        onLongClickLabel = "选择歌词", onLongClick = openActions, onClick = if (canSeek) seek else openActions)

@Composable internal fun LyricInlineSelection(document: LyricsDocument, initial: Int, translation: Boolean,
    modifier: Modifier, active: Boolean, onSharePoster: ((List<String>) -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    val rows = remember(document) { document.lines.indices.filter { document.lines[it].text.isNotBlank() } }
    var selected by remember(document, initial) { mutableStateOf(setOf(initial)) }
    val initialRow = remember(rows, initial) { rows.indexOf(initial).coerceAtLeast(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initialRow)
    LaunchedEffect(list) {
        // Leave context above the pressed line even with wrapping translations.
        val height = snapshotFlow { list.layoutInfo.viewportSize.height }.first { it > 0 }
        list.scrollToItem(initialRow, -height / 3)
    }
    BackHandler(enabled = active, onBack = onClose)

    // Match the player's media ink even over white artwork or a bright MV frame.
    Column(modifier.testTag("lyric_selection_mode").padding(vertical = 8.dp)
        .background(Color.Black.copy(alpha = .68f), squircleDp(22.dp)).padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("选择歌词", style = MusicTheme.typography.subsectionTitle, color = MusicInk.MediaPrimary)
            Text("已选 ${selected.size}/$MAX_SHARED_LYRIC_LINES", style = MusicTheme.typography.numericCounter,
                color = MusicInk.MediaSecondary, modifier = Modifier.weight(1f).padding(start = 10.dp)
                    .testTag("lyric_selection_count").semantics { liveRegion = LiveRegionMode.Polite })
            Box(Modifier.clip(squircleDp(12.dp)).clickable(role = Role.Button, onClick = onClose)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentAlignment = Alignment.Center) {
                Text("取消", style = MusicTheme.typography.buttonSecondary, color = MusicInk.MediaPrimary)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().then(fadeEdges(list.canScrollBackward, list.canScrollForward)),
            state = list, contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(rows, key = { it }) { index ->
                val line = document.lines[index]
                val checked = index in selected
                val fill by animateColorAsState(Color.White.copy(alpha = if (checked) .11f else 0f),
                    tween(150), label = "lyric selection")
                Row(Modifier.fillMaxWidth().clip(squircleDp(12.dp)).background(fill)
                    .toggleable(value = checked, role = Role.Checkbox, onValueChange = {
                        val next = toggleSharedLyric(selected, index)
                        if (next == selected) context.showMusicMessage("最多选择 ${MAX_SHARED_LYRIC_LINES} 句，请先取消一项")
                        else selected = next
                    })
                    .testTag("select_lyric_$index").heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(20.dp).then(if (checked) Modifier.background(MusicInk.MediaPrimary, CircleShape)
                        else Modifier.border(1.5.dp, MusicInk.MediaTertiary, CircleShape)), contentAlignment = Alignment.Center) {
                        if (checked) Image(MusicIcons.Check, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Color.Black))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                        Text(line.text, style = MusicTheme.typography.bodyPrimary, color = MusicInk.MediaReadingPrimary)
                        if (translation && line.translation.isNotBlank()) Text(line.translation,
                            style = MusicTheme.typography.bodyCompact, color = MusicInk.MediaSecondary)
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .12f)))
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectionAction("复制", MusicIcons.Copy, selected.isNotEmpty(), primary = onSharePoster == null,
                modifier = Modifier.weight(1f).testTag("copy_selected_lyrics")) {
                val excerpt = selected.sorted().joinToString("\n") { index ->
                    val line = document.lines[index]
                    if (translation && line.translation.isNotBlank()) "${line.text}\n${line.translation}" else line.text
                }
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("歌词", excerpt))
                context.showMusicMessage("已复制歌词")
                onClose()
            }
            if (onSharePoster != null) SelectionAction("生成海报", MusicIcons.Share, selected.isNotEmpty(), primary = true,
                modifier = Modifier.weight(1.4f).testTag("share_selected_lyrics")) {
                onSharePoster(selected.sorted().map { document.lines[it].text.trim() })
            }
        }
    }
}

@Composable
private fun SelectionAction(label: String, icon: ImageVector, enabled: Boolean, primary: Boolean,
    modifier: Modifier, onClick: () -> Unit) {
    // Keep foreground and surface paired, independent of COUI's labelOnColor.
    val filled = primary && enabled
    val ink = when {
        filled -> Color(0xFF282629)
        enabled -> MusicInk.MediaPrimary
        else -> MusicInk.MediaSecondary
    }
    Row(modifier.heightIn(min = 48.dp).clip(squircleDp(14.dp))
        .background(if (filled) MusicInk.MediaPrimary else Color.Transparent)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(ink))
        Text(label, style = MusicTheme.typography.buttonSecondary, color = ink)
    }
}
