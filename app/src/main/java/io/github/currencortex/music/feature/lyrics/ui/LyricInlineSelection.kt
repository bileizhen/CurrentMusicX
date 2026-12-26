package io.github.currencortex.music.feature.lyrics.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.MAX_SHARED_LYRIC_LINES
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.showMusicMessage
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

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
    val initialRow = rows.indexOf(initial)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (initialRow - 2).coerceAtLeast(0))
    BackHandler(enabled = active, onBack = onClose)

    Column(modifier.testTag("lyric_selection_mode").padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text("选择歌词", style = MusicTheme.typography.subsectionTitle, color = MusicInk.MediaPrimary)
            Text("已选 ${selected.size}/$MAX_SHARED_LYRIC_LINES", style = MusicTheme.typography.numericCounter,
                color = MusicInk.MediaSecondary, modifier = Modifier.testTag("lyric_selection_count"))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
            contentPadding = PaddingValues(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(rows, key = { it }) { index ->
                val line = document.lines[index]
                val checked = index in selected
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = if (checked) .17f else .04f))
                    .toggleable(value = checked, role = Role.Checkbox, onValueChange = {
                        val next = toggleSharedLyric(selected, index)
                        if (next == selected) context.showMusicMessage("最多选择三条歌词")
                        else selected = next
                    })
                    .testTag("select_lyric_$index").heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(23.dp).background(if (checked) Color(0xffb9dbff) else Color.White.copy(alpha = .12f), CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (checked) Text("✓", style = MusicTheme.typography.buttonSecondary.copy(fontWeight = FontWeight.SemiBold),
                            color = Color(0xff132b43))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                        Text(line.text, style = MusicTheme.typography.bodyPrimary, color = MusicInk.MediaReadingPrimary)
                        if (translation && line.translation.isNotBlank()) Text(line.translation,
                            style = MusicTheme.typography.bodyCompact, color = MusicInk.MediaSecondary)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MusicDialogButton("取消", onClose, Modifier.weight(1f))
            MusicDialogButton("复制", {
                val excerpt = selected.sorted().joinToString("\n") { index ->
                    val line = document.lines[index]
                    if (translation && line.translation.isNotBlank()) "${line.text}\n${line.translation}" else line.text
                }
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("歌词", excerpt))
                context.showMusicMessage("已复制歌词")
                onClose()
            }, enabled = selected.isNotEmpty(), modifier = Modifier.weight(1f).testTag("copy_selected_lyrics"))
            if (onSharePoster != null) MusicDialogButton("生成海报", {
                onSharePoster(selected.sorted().map { document.lines[it].text.trim() })
            }, enabled = selected.isNotEmpty(), colors = ButtonDefaults.textButtonColors(
                color = COUITheme.colorScheme.primary, textColor = COUITheme.colorScheme.labelOnColor),
                modifier = Modifier.weight(1.35f).testTag("share_selected_lyrics"))
        }
    }
}
