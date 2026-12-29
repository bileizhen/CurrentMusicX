package io.github.currencortex.music.feature.download

import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import android.content.Intent
import android.net.Uri
import android.os.Build
import io.github.currencortex.music.ui.util.showMusicMessage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.provider.DocumentsContract
import androidx.work.WorkInfo
import io.github.currencortex.music.ui.util.showMusicError
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.download.songDownloadKey
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.player.AudioQualitySheet
import io.github.currencortex.music.ui.component.MusicDestinationRow
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.SettingsSwitch
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.LinearProgressIndicator
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable fun SongDownloadDialog(song: Song, container: AppContainer, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val manager = container.songDownloads
    val directory by manager.directory.collectAsStateWithLifecycle()
    val project by container.accountRepository.state.collectAsStateWithLifecycle()
    val qqAccount by container.qqMusic.state.collectAsStateWithLifecycle()
    val kugouAccount by container.kugou.state.collectAsStateWithLifecycle()
    val qishuiAccount by container.qishui.state.collectAsStateWithLifecycle()
    val settings by container.musicSettings.state.collectAsStateWithLifecycle()
    val audioProvider by container.audioSettings.state.collectAsStateWithLifecycle()
    val owner = remember(song.id, song.musicSource, song.directPlaybackOnly, project.account?.id, settings.server, qqAccount.revision,
        kugouAccount.revision, qishuiAccount.revision, audioProvider.identity, audioProvider.serverSource) {
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI) {
            val identity = if (song.directPlaybackOnly) container.qishui.audioIdentity else container.qishuiAudioIdentity()
            manager.ownerKey(song, 0L, "qishui://account", identity, qishuiAccount.revision.toString())
        } else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC) {
            if (!song.directPlaybackOnly && container.usesServerAudioSourceForQq()) {
                manager.ownerKey(song, project.account?.id ?: 0L, container.accountRepository.server,
                    container.qqAudioIdentity())
            } else {
                container.qqMusic.selectOwner()
                val identity = if (song.directPlaybackOnly) container.qqMusic.audioIdentity else container.qqAudioIdentity()
                manager.ownerKey(song, project.account?.id ?: 0L, container.accountRepository.server,
                    identity, container.qqMusic.state.value.revision.toString())
            }
        } else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU) {
            if (!song.directPlaybackOnly && container.usesServerAudioSourceForKugou()) {
                manager.ownerKey(song, project.account?.id ?: 0L, container.accountRepository.server,
                    container.kugouAudioIdentity())
            } else {
                val identity = if (song.directPlaybackOnly) container.kugou.audioIdentity else container.kugouAudioIdentity()
                manager.ownerKey(song, 0L, "kugou://account", identity, kugouAccount.revision.toString())
            }
        } else ""
    }
    val info by key(songDownloadKey(song, owner)) {
        remember(manager) { manager.observe(song, owner) }.collectAsStateWithLifecycle(null)
    }
    var selectedQuality by rememberSaveable(song.id, song.musicSource, song.directPlaybackOnly) { mutableStateOf<String?>(null) }
    val quality = selectedQuality?.let(AudioQuality::from) ?: settings.downloadQualityFor(song.musicSource)
    // Per-download overrides; the persistent defaults live under Settings → Playback → Download files.
    var saveLyricsFileOverride by rememberSaveable(song.id, song.musicSource) { mutableStateOf<Boolean?>(null) }
    var saveCoverFileOverride by rememberSaveable(song.id, song.musicSource) { mutableStateOf<Boolean?>(null) }
    val saveLyricsFile = saveLyricsFileOverride ?: settings.downloadLyricsFile
    val saveCoverFile = saveCoverFileOverride ?: settings.downloadCoverFile
    var choosingQuality by rememberSaveable { mutableStateOf(false) }
    var afterFolder by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val active = info?.state in setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)
    val saved = info?.state == WorkInfo.State.SUCCEEDED
    fun start() {
        try {
            if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI) {
                val viaLx = !song.directPlaybackOnly && audioProvider.provider == io.github.currencortex.music.data.settings.AudioProvider.LX
                if (!viaLx && !container.qishui.state.value.hasPlaybackSession) { context.showMusicError("请先登录汽水音乐"); return }
                val identity = if (song.directPlaybackOnly) container.qishui.audioIdentity else container.qishuiAudioIdentity()
                manager.start(song, quality, 0L, "qishui://account", identity,
                    navidromeRevision = container.qishui.state.value.revision.toString(),
                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
            } else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU) {
                if (!song.directPlaybackOnly && container.usesServerAudioSourceForKugou()) {
                    manager.start(song, quality, container.accountRepository.state.value.account?.id ?: 0L,
                        container.accountRepository.server, container.kugouAudioIdentity(),
                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                } else {
                    val identity = if (song.directPlaybackOnly) container.kugou.audioIdentity else container.kugouAudioIdentity()
                    manager.start(song, quality, 0L, "kugou://account", identity,
                        navidromeRevision = container.kugou.state.value.revision.toString(),
                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                }
            } else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC) {
                if (!song.directPlaybackOnly && container.usesServerAudioSourceForQq()) {
                    manager.start(song, quality, container.accountRepository.state.value.account?.id ?: 0L,
                        container.accountRepository.server, container.qqAudioIdentity(),
                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                } else {
                    container.qqMusic.selectOwner()
                    val account = container.qqMusic.state.value
                    if (!account.loggedIn) { context.showMusicError("请先登录 QQ 音乐"); return }
                    val identity = if (song.directPlaybackOnly) container.qqMusic.audioIdentity else container.qqAudioIdentity()
                    manager.start(song, quality, container.accountRepository.state.value.account?.id ?: 0L,
                        container.accountRepository.server, identity,
                        navidromeRevision = account.revision.toString(),
                        lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
                }
            } else if (song.emby != null) {
                val account = container.emby.state.value
                if (!account.download) { context.showMusicError("此 Emby 账号不允许下载"); return }
                manager.start(song, quality, 0, account.server, "emby:" + account.identity,
                    navidromeRevision = account.revision,
                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
            } else if (song.navidrome != null) {
                val account = container.navidrome.state.value
                manager.start(song, quality, 0, account.server, "navidrome:" + account.identity,
                    navidromeRevision = account.revision,
                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
            } else {
                val identity = if (song.directPlaybackOnly) {
                    io.github.currencortex.music.data.settings.AudioSourceAccess(
                        io.github.currencortex.music.data.settings.AudioProvider.NETEASE
                    ).identity
                } else container.audioSettings.access().identity
                manager.start(song, quality, container.accountRepository.state.value.account?.id ?: 0L,
                    container.accountRepository.server, identity,
                    if (container.nativeNetease != null) container.neteaseSessions.state.value.profile?.uid ?: 0L else -1,
                    lyricsFile = saveLyricsFile, coverFile = saveCoverFile)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { context.showMusicError("无法开始下载，请重试") }
    }
    // Deletes only the URIs this task published; a stale/missing file must not abort the rest.
    fun deleteSaved() {
        val completed = info?.takeIf { it.state == WorkInfo.State.SUCCEEDED } ?: return
        if (deleting) return
        val output = completed.outputData
        val uris = (output?.getStringArray("files").orEmpty().toList() + listOfNotNull(output?.getString("uri")))
            .filter { it.isNotBlank() }.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }.distinct()
        deleting = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                val failed = withContext(Dispatchers.IO) { uris.filter { uri -> runCatching {
                    if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.deleteDocument(context.contentResolver, uri)
                    else { context.contentResolver.delete(uri, null, null); true }
                }.getOrDefault(false).not() } }
                if (failed.isEmpty()) withContext(Dispatchers.IO) {
                    manager.removeCompleted(song, owner, completed.id)
                    container.audioSources.invalidate()
                }
                if (failed.isEmpty()) context.showMusicMessage("已删除下载文件", longDuration = true)
                else context.showMusicError("部分文件删除失败，请重新尝试或到保存位置检查")
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (_: Exception) { context.showMusicError("下载记录更新失败，请重试") }
              finally { deleting = false }
        }
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) try { manager.setDirectory(uri); if (afterFolder) start() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { context.showMusicError("此文件夹不可写，请重新选择") }
        afterFolder = false
    }
    // Reuse the playback picker so both quality sheets stay visually identical.
    if (choosingQuality) AudioQualitySheet(quality, { selectedQuality = it.value },
        { choosingQuality = false }, enabled = !active, title = "下载音质", song = song, container = container)
    else MusicDialog("下载歌曲", onDismiss) {
        Column(Modifier.testTag("song_download_dialog").heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                Text(song.name, style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
                Text(song.artists, style = MusicTheme.typography.playerHeaderArtist, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            if (song.privateLibrary) Text(
                text = song.originalQualityLabel,
                style = MusicTheme.typography.chipLabel,
                color = COUITheme.colorScheme.labelSecondaryVariant,
            ) else MusicDestinationRow("下载音质", { choosingQuality = true }, summary = quality.label,
                enabled = !active && !deleting, modifier = Modifier.testTag("song_download_quality"))
            val location = directory?.let { Uri.decode(it.lastPathSegment.orEmpty()).substringAfter(':') }
                ?: if (Build.VERSION.SDK_INT >= 29) "Download/CurrentMusic" else "请选择文件夹"
            MusicDestinationRow("保存位置", { afterFolder = false; folderLauncher.launch(directory) }, summary = location,
                enabled = !active && !deleting, modifier = Modifier.testTag("song_download_directory"))
            Text(
                text = "原格式保存，歌词与封面始终写入歌曲文件；这两个选项仅影响本次下载。",
                modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                style = MusicTheme.typography.bodyCompact,
                color = COUITheme.colorScheme.labelSecondaryVariant,
            )
            if (active) {
                val data = info?.progress
                val received = data?.getLong("received", 0) ?: 0
                val total = data?.getLong("total", -1) ?: -1
                Text(
                    text = data?.getString("phase") ?: "等待下载",
                    modifier = Modifier.testTag("song_download_phase"),
                    style = MusicTheme.typography.bodyCompact,
                    color = COUITheme.colorScheme.labelPrimary,
                )
                if (total > 0) {
                    LinearProgressIndicator(progress = (received.toDouble() / total).toFloat().coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "${downloadSize(received)} / ${downloadSize(total)}",
                        style = MusicTheme.typography.numericCounter,
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (received > 0) Text(
                        text = downloadSize(received),
                        style = MusicTheme.typography.numericCounter,
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                }
            }
            SettingsSwitch("保存歌词文件", saveLyricsFile, { saveLyricsFileOverride = it },
                summary = "另存同名 LRC 文件", enabled = !active && !deleting,
                modifier = Modifier.testTag("song_download_lyrics_file"))
            SettingsSwitch("保存封面文件", saveCoverFile, { saveCoverFileOverride = it },
                summary = "另存同名封面图片", enabled = !active && !deleting,
                modifier = Modifier.testTag("song_download_cover_file"))
            when (info?.state) {
                WorkInfo.State.SUCCEEDED -> {
                    Text(
                        text = MusicTextFormat.joinMetadata("下载完成", info?.outputData?.getString("quality")),
                        modifier = Modifier.testTag("song_download_complete"),
                        style = MusicTheme.typography.trackTitleCompact,
                        color = COUITheme.colorScheme.primary,
                    )
                    Text(
                        text = info?.outputData?.getString("name").orEmpty(),
                        style = MusicTheme.typography.codeInline,
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                    info?.outputData?.getString("warning")?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            text = it,
                            modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                            style = MusicTheme.typography.bodyCompact,
                            color = COUITheme.colorScheme.labelSecondaryVariant,
                        )
                    }
                    MusicDestinationRow("重新下载", ::start, summary = "按当前所选音质保存另一份", enabled = !deleting, chevron = false)
                }
                WorkInfo.State.FAILED -> Text(
                    text = info?.outputData?.getString("error") ?: "下载失败，请重试",
                    modifier = Modifier.testTag("song_download_error").widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                    style = MusicTheme.typography.bodyCompact,
                    color = COUITheme.colorScheme.error,
                )
                WorkInfo.State.CANCELLED -> Text(
                    text = "已取消下载",
                    style = MusicTheme.typography.bodyCompact,
                    color = COUITheme.colorScheme.labelSecondaryVariant,
                )
                else -> Unit
            }
        }
        // Three buttons must still fit the longest label ("打开歌曲") on one line, so the primary
        // action keeps the extra width instead of splitting the row into equal thirds.
        MusicDialogActions(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MusicDialogButton("关闭", onClick = onDismiss, modifier = Modifier.weight(0.9f))
            if (saved) MusicDialogButton(if (deleting) "删除中" else "删除", onClick = { deleteSaved() }, enabled = !deleting,
                destructive = true,
                modifier = Modifier.weight(0.9f).testTag("song_download_delete"))
            MusicDialogButton(when { active -> "取消下载"; info?.state == WorkInfo.State.FAILED -> "重试下载"
                saved -> "打开歌曲"; else -> "开始下载" }, onClick = {
                when {
                    active -> manager.cancel(song, owner)
                    saved -> try {
                        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(info?.outputData?.getString("uri")), "audio/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { context.showMusicError("无法打开文件，请到保存位置查看") }
                    Build.VERSION.SDK_INT < 29 && directory == null -> { afterFolder = true; folderLauncher.launch(null) }
                    else -> start()
                }
            }, enabled = !deleting, modifier = Modifier.weight(1.45f).testTag("song_download_start"))
        }
    }
}

private fun downloadSize(bytes: Long) =
    MusicTextFormat.valueWithUnit(String.format(java.util.Locale.ROOT, "%.1f", bytes / (1024.0 * 1024)), "MB")
