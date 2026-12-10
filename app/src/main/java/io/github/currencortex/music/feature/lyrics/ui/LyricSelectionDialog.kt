package io.github.currencortex.music.feature.lyrics.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.MusicDialogChoiceRow
import io.github.currencortex.music.ui.util.showMusicMessage

internal fun Modifier.lyricLineActions(canSeek: Boolean, seek: () -> Unit, openActions: () -> Unit) =
    combinedClickable(role = Role.Button, onClickLabel = if (canSeek) "跳到此句" else "歌词操作",
        onLongClickLabel = "复制或分享歌词", onLongClick = openActions, onClick = if (canSeek) seek else openActions)

@Composable internal fun LyricSelectionDialog(document: LyricsDocument, initial: Int, translation: Boolean,
    onShareSong: ((String) -> Unit)?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var selected by remember(document, initial) { mutableStateOf(setOf(initial)) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (initial - 1).coerceAtLeast(0))
    val excerpt = remember(document, translation, selected) {
        selected.sorted().joinToString("\n") { index ->
            val line = document.lines[index]
            if (translation && line.translation.isNotBlank()) "${line.text}\n${line.translation}" else line.text
        }.trim()
    }
    MusicDialog("选择歌词", onDismiss) {
        Column(Modifier.testTag("lyric_selection_dialog")) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), state = list) {
                itemsIndexed(document.lines) { index, line ->
                    MusicDialogChoiceRow(line.text, index in selected, {
                        selected = if (index in selected && selected.size > 1) selected - index else selected + index
                    })
                }
            }
            MusicDialogButton("复制歌词", {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("歌词", excerpt))
                context.showMusicMessage("已复制歌词")
                onDismiss()
            }, enabled = excerpt.isNotEmpty(), modifier = Modifier.fillMaxWidth().testTag("copy_selected_lyrics"))
            MusicDialogButton(if (onShareSong == null) "分享歌词" else "带歌词分享歌曲", {
                onDismiss()
                if (onShareSong != null) {
                    onShareSong(excerpt)
                } else {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, excerpt)
                    }, "分享歌词"))
                }
            }, enabled = excerpt.isNotEmpty(), modifier = Modifier.fillMaxWidth().testTag("share_selected_lyrics"))
        }
    }
}
