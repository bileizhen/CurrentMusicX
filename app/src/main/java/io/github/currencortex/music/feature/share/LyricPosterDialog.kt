package io.github.currencortex.music.feature.share

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.*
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
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.LocalDocumentRequests
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.currencortex.music.ui.theme.LocalAppearanceFontProfile
import io.github.currencortex.music.ui.theme.LocalCustomTypeface
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.util.showMusicError
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun LyricPosterDialog(song: Song, lyrics: List<String>,
    onDismiss: () -> Unit, onShareLaunched: () -> Unit) {
    val context = LocalContext.current
    val documents = LocalDocumentRequests.current
    val scope = rememberCoroutineScope()
    val customTypeface = LocalCustomTypeface.current
    val isWenkai = LocalAppearanceFontProfile.current.isWenkai
    var style by rememberSaveable(song, lyrics) { mutableStateOf(LyricPosterStyle.IMMERSIVE) }
    var attempt by remember(song, lyrics, style) { mutableIntStateOf(0) }
    val result by key(song, lyrics, style, attempt, customTypeface, isWenkai) { produceState<Result<SongShareFile>?>(null) {
        value = try {
            Result.success(
                SongShareFiles.createLyrics(
                    context = context.applicationContext,
                    song = song,
                    lines = lyrics,
                    style = style,
                    customTypeface = customTypeface,
                    wenkaiPunctuation = isWenkai,
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    } }
    val poster = result?.getOrNull()
    val panelHeight = (LocalConfiguration.current.screenHeightDp * .60f).dp
    MusicDialog("歌词海报", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = panelHeight), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingsSegmentedControl(LyricPosterStyle.entries.map(LyricPosterStyle::label), style.ordinal,
                { style = LyricPosterStyle.entries[it] }, tag = "lyric_poster_style")
            Box(Modifier.fillMaxWidth().weight(1f).testTag("lyric_poster_preview"),
                contentAlignment = Alignment.Center) {
                if (poster != null) AsyncImage(poster.file, "《${song.name}》歌词海报",
                    Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else if (result == null) CircularProgressIndicator()
                else Text("海报生成失败", style = MusicTheme.typography.bodySecondary,
                    color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            MusicDialogActions(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (result?.isFailure == true) MusicDialogButton("重试", { attempt++ }, Modifier.weight(1f))
                else {
                    MusicDialogButton("保存图片", {
                        if (poster != null) scope.launch {
                            try {
                                documents.exportFile(poster.file, poster.content.filename.removeSuffix(".png") + "-歌词-${style.label}.png")
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                context.showMusicError("无法打开保存位置")
                            }
                        }
                    }, enabled = poster != null && !documents.busy, modifier = Modifier.weight(1f).testTag("save_lyric_poster"))
                    MusicDialogButton("分享海报", {
                        if (poster != null) try {
                            context.startActivity(Intent.createChooser(
                                SongShareFiles.shareIntent(context, poster, includeSongText = false), "分享歌词海报"))
                            onShareLaunched()
                        } catch (_: ActivityNotFoundException) {
                            context.showMusicError("无法打开分享面板")
                        }
                    }, enabled = poster != null, colors = ButtonDefaults.textButtonColors(
                        color = COUITheme.colorScheme.primary, textColor = COUITheme.colorScheme.labelOnColor),
                        modifier = Modifier.weight(1f).testTag("send_lyric_poster"))
                }
            }
        }
    }
}
