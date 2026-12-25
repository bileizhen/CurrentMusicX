package io.github.currencortex.music.feature.share

import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import io.github.currencortex.music.ui.util.showMusicMessage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.currencortex.music.ui.util.showMusicError
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.LocalDocumentRequests
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.currencortex.music.ui.theme.LocalAppearanceFontProfile
import io.github.currencortex.music.ui.theme.LocalCustomTypeface
import io.github.currencortex.music.ui.theme.MusicTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun SongShareDialog(song: Song, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val customTypeface = LocalCustomTypeface.current
    val isWenkai = LocalAppearanceFontProfile.current.isWenkai
    var style by rememberSaveable { mutableStateOf(SongShareStyle.SQUARE) }
    var attempt by remember(song) { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val documents = LocalDocumentRequests.current
    // A new state holder immediately hides the old file on a song/style/retry change.
    // Otherwise produceState retains its previous value until its new coroutine starts.
    val result by key(song, style, attempt, customTypeface, isWenkai) { produceState<Result<SongShareFile>?>(null) {
        value = null
        value = try {
            Result.success(
                SongShareFiles.create(
                    context = context.applicationContext,
                    song = song,
                    style = style,
                    customTypeface = customTypeface,
                    wenkaiPunctuation = isWenkai,
                )
            )
        }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Result.failure(error) }
    } }
    val poster = result?.getOrNull()
    fun message(text: String, error: Boolean = false) {
        if (error) context.showMusicError(text) else context.showMusicMessage(text)
    }
    val previewHeight = (LocalConfiguration.current.screenHeightDp * .42f).coerceIn(170f, 420f).dp
    MusicDialog("分享歌曲", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .72f).dp)
            .verticalScroll(rememberScrollState()).testTag("song_share_dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsSegmentedControl(SongShareStyle.entries.map { it.label }, style.ordinal,
                { style = SongShareStyle.entries[it] }, tag = "song_share_style")
            if (poster != null) AsyncImage(poster.file, "${poster.content.title} 分享海报",
                Modifier.fillMaxWidth().height(previewHeight).testTag("song_share_preview"), contentScale = ContentScale.Fit)
            else Box(Modifier.fillMaxWidth().height(previewHeight), contentAlignment = Alignment.Center) {
                if (result == null) Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("正在生成海报…", style = MusicTheme.typography.bodyCompact,
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                } else Text("海报生成失败，请重试", Modifier.testTag("song_share_error"),
                    style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            if (poster != null && !poster.coverLoaded) Text("封面暂未加载，可重新生成海报",
                style = MusicTheme.typography.trackSubtitle,
                color = COUITheme.colorScheme.labelSecondaryVariant)
            MusicDialogActions(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicDialogButton("保存图片", onClick = {
                    if (poster != null) scope.launch {
                        saving = true
                        try { documents.exportFile(poster.file, poster.content.filename) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { message("无法打开保存位置", error = true) }
                        finally { saving = false }
                    }
                }, enabled = poster != null && !saving && !documents.busy, modifier = Modifier.weight(1f).testTag("song_share_save"))
                MusicDialogButton("分享图片", onClick = {
                    if (poster != null) try { context.startActivity(Intent.createChooser(SongShareFiles.shareIntent(context, poster), "分享歌曲海报")) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { message("无法打开分享面板，请保存图片后分享", error = true) }
                }, enabled = poster != null, colors = ButtonDefaults.textButtonColors(
                    color = COUITheme.colorScheme.primary, textColor = COUITheme.colorScheme.labelOnColor),
                    modifier = Modifier.weight(1f).testTag("song_share_send"))
            }
            MusicDialogActions(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicDialogButton(if (SongShareContent.from(song).publicUrl == null) "复制歌曲信息" else "复制链接", onClick = {
                    val content = SongShareContent.from(song)
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                        ClipData.newPlainText(SongShareContent.CLIPBOARD_LABEL, content.publicUrl ?: content.text))
                    message(if (content.publicUrl == null) "已复制歌曲信息" else "已复制链接")
                }, modifier = Modifier.weight(1f).testTag("song_share_copy"))
                if (result?.isFailure == true || poster?.coverLoaded == false) MusicDialogButton("重新生成", onClick = { attempt++ },
                    modifier = Modifier.weight(1f).testTag("song_share_retry"))
            }
        }
    }
}
