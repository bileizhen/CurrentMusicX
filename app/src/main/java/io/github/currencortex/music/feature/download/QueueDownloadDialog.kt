package io.github.currencortex.music.feature.download

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

internal fun queueDownloadSongs(songs: List<Song>): List<Song> =
    songs.filter(Song::canDownload).groupBy(::songTrackDedupeKey).values.map { copies ->
        copies.firstOrNull(Song::directPlaybackOnly) ?: copies.first()
    }

/** Submit the captured shared list to the existing download manager only after confirmation. */
@Composable internal fun QueueDownloadDialog(container: AppContainer, songs: List<Song>, show: Boolean, onDismiss: () -> Unit) {
    val directory by container.songDownloads.directory.collectAsStateWithLifecycle()
    val settings by container.musicSettings.state.collectAsStateWithLifecycle()
    val downloadable = remember(songs) { queueDownloadSongs(songs) }
    val skippedCount = remember(songs) { songs.count { !it.canDownload } }
    val qualityLabels = remember(downloadable, settings) {
        downloadable.map { song ->
            if (song.privateLibrary) song.originalQualityLabel
            else settings.downloadQualityFor(song.musicSource).label
        }.distinct()
    }
    var error by remember { mutableStateOf<String?>(null) }
    // Per-batch overrides; the persistent defaults live under Settings → Playback → Download files.
    var saveLyricsFileOverride by remember { mutableStateOf<Boolean?>(null) }
    var saveCoverFileOverride by remember { mutableStateOf<Boolean?>(null) }
    val saveLyricsFile = saveLyricsFileOverride ?: settings.downloadLyricsFile
    val saveCoverFile = saveCoverFileOverride ?: settings.downloadCoverFile
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) try { container.songDownloads.setDirectory(uri); error = null }
        catch (_: Exception) { error = "此文件夹不可写，请重新选择" }
    }
    LaunchedEffect(show) {
        if (show) {
            error = null; saveLyricsFileOverride = null; saveCoverFileOverride = null
        }
    }
    MusicOverlayDialog(show = show, title = "下载 ${MusicTextFormat.valueWithUnit(downloadable.size, "首歌曲")}", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (qualityLabels.isNotEmpty()) Text(
                    text = "下载音质：${qualityLabels.joinToString(MusicTextFormat.METADATA_SEPARATOR)}",
                    style = MusicTheme.typography.bodySecondary,
                    color = COUITheme.colorScheme.labelPrimary,
                )
                if (skippedCount > 0) Text(
                    text = "已自动跳过 ${MusicTextFormat.valueWithUnit(skippedCount, "首")}不支持下载的歌曲。",
                    modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                    style = MusicTheme.typography.bodyCompact,
                    color = COUITheme.colorScheme.labelSecondaryVariant,
                )
                MusicDestinationRow("保存位置", { folder.launch(directory) }, summary = directory?.let { android.net.Uri.decode(it.lastPathSegment.orEmpty()) }
                    ?: if (Build.VERSION.SDK_INT >= 29) "Download/CurrentMusic" else "请选择文件夹")
                SettingsSwitch("保存歌词文件", saveLyricsFile, { saveLyricsFileOverride = it },
                    summary = "另存同名 LRC 文件；歌词始终写入歌曲文件", modifier = Modifier.testTag("queue_download_lyrics_file"))
                SettingsSwitch("保存封面文件", saveCoverFile, { saveCoverFileOverride = it },
                    summary = "另存同名封面图片；封面始终写入歌曲文件", modifier = Modifier.testTag("queue_download_cover_file"))
                Text(
                    text = "按当前下载选项加入任务，已在下载的歌曲会保留原任务。",
                    modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                    style = MusicTheme.typography.bodyCompact,
                    color = COUITheme.colorScheme.labelSecondaryVariant,
                )
                error?.let {
                    Text(
                        text = it,
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                        style = MusicTheme.typography.bodyCompact,
                        color = COUITheme.colorScheme.error,
                    )
                }
            }
            MusicDialogActions(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicDialogButton("取消", onDismiss, modifier = Modifier.weight(1f))
                MusicDialogButton("开始下载", {
                    try {
                        val account = container.accountRepository.state.value.account?.id ?: 0L
                        val server = container.accountRepository.server
                        val access = container.audioSettings.access()
                        val uid = if (container.nativeNetease != null) container.neteaseSessions.state.value.profile?.uid ?: 0L else -1L
                        val qqViaServer = container.usesServerAudioSourceForQq(access)
                        val qqNeedsDirect = downloadable.any {
                            it.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC &&
                                (it.directPlaybackOnly || !qqViaServer)
                        }
                        if (qqNeedsDirect) container.qqMusic.selectOwner()
                        val qq = container.qqMusic.state.value
                        if (qqNeedsDirect) check(qq.loggedIn) { "请先登录 QQ 音乐" }
                        val qishuiNeedsDirect = downloadable.any {
                            it.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI &&
                                (it.directPlaybackOnly || access.provider != io.github.currencortex.music.data.settings.AudioProvider.LX)
                        }
                        if (qishuiNeedsDirect)
                            check(container.qishui.state.value.hasPlaybackSession) { "请先登录汽水音乐" }
                        if (downloadable.any { it.emby != null }) {
                            val emby = container.emby.state.value
                            check(emby.configured) { "请先连接 Emby 服务器" }
                            check(emby.download) { "此 Emby 账号不允许下载" }
                        }
                        if (downloadable.any { it.navidrome != null }) {
                            val navidrome = container.navidrome.state.value
                            check(navidrome.configured) { "请先连接 Navidrome 服务器" }
                            check(navidrome.download) { "此 Navidrome 账号不允许下载" }
                        }
                        downloadable.forEach { song ->
                            val quality = settings.downloadQualityFor(song.musicSource)
                            if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI) {
                                val qishuiIdentity = if (song.directPlaybackOnly) container.qishui.audioIdentity
                                    else container.qishuiAudioIdentity(access)
                                container.songDownloads.start(song, quality, 0L, "qishui://account", qishuiIdentity,
                                    navidromeRevision = container.qishui.state.value.revision.toString(),
                                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                            }
                            else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU) {
                                val kugouViaServer = !song.directPlaybackOnly && container.usesServerAudioSourceForKugou(access)
                                val kugouIdentity = if (song.directPlaybackOnly) container.kugou.audioIdentity
                                    else container.kugouAudioIdentity(access)
                                if (kugouViaServer) {
                                    container.songDownloads.start(song, quality, account, server, kugouIdentity,
                                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                                } else {
                                    container.songDownloads.start(song, quality, 0L, "kugou://account", kugouIdentity,
                                        navidromeRevision = container.kugou.state.value.revision.toString(),
                                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                                }
                            }
                            else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC) {
                                val songQqViaServer = !song.directPlaybackOnly && qqViaServer
                                val qqIdentity = if (song.directPlaybackOnly) container.qqMusic.audioIdentity
                                    else container.qqAudioIdentity(access)
                                if (songQqViaServer) {
                                    container.songDownloads.start(song, quality, account, server, qqIdentity,
                                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                                } else {
                                    container.songDownloads.start(song, quality, account, server, qqIdentity,
                                        navidromeRevision = qq.revision.toString(),
                                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                                }
                            }
                            else if (song.emby != null) {
                                val emby = container.emby.state.value
                                container.songDownloads.start(song, quality, 0L, emby.server, "emby:" + emby.identity,
                                    navidromeRevision = emby.revision,
                                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                            }
                            else if (song.navidrome != null) {
                                val navidrome = container.navidrome.state.value
                                container.songDownloads.start(song, quality, 0L, navidrome.server, "navidrome:" + navidrome.identity,
                                    navidromeRevision = navidrome.revision,
                                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                            }
                            else {
                                val neteaseIdentity = if (song.directPlaybackOnly) {
                                    io.github.currencortex.music.data.settings.AudioSourceAccess(
                                        io.github.currencortex.music.data.settings.AudioProvider.NETEASE
                                    ).identity
                                } else access.identity
                                container.songDownloads.start(song, quality, account, server, neteaseIdentity, uid,
                                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                            }
                        }
                        onDismiss()
                    } catch (e: Exception) { error = e.message ?: "部分下载任务未能创建，请重试" }
                }, enabled = downloadable.isNotEmpty() && (Build.VERSION.SDK_INT >= 29 || directory != null),
                    modifier = Modifier.weight(1f).testTag("queue_download_confirm"))
            }
        }
    }
}
