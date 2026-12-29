package io.github.currencortex.music.core.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import io.github.currencortex.music.CurrentMusicApplication
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.decodeFromString
import java.io.File

internal fun canDownloadQishuiSong(
    account: io.github.currencortex.music.data.qishui.QishuiAccountState,
    viaLx: Boolean,
    acceptsSong: Boolean,
    expectedProvider: String?,
    currentProvider: String,
): Boolean = (viaLx || account.hasPlaybackSession) && acceptsSong && expectedProvider == currentProvider

open class SongDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val song = try { ApiJson.decodeFromString<Song>(inputData.getString("song") ?: return Result.failure()) }
            catch (_: Exception) { return Result.failure(workDataOf("error" to "歌曲信息无效")) }
        return try {
            setForeground(notification(song, SongDownloadProgress("准备下载")))
            val engine = createEngine()
            val result = engine.download(song, AudioQuality.from(inputData.getString("quality").orEmpty()),
                inputData.getString("directory")?.let(Uri::parse), id.toString(),
                SongDownloadOptions(inputData.getBoolean("lyrics_file", false),
                    inputData.getBoolean("cover_file", false))) { progress ->
                setProgress(workDataOf("phase" to progress.phase, "received" to progress.received, "total" to progress.total))
                setForeground(notification(song, progress))
            }
            val record = DownloadedSongRecord(
                uri = result.saved.audioUri.toString(),
                name = result.saved.name,
                qualityLabel = result.quality,
                level = result.level,
                format = result.format,
                sampleRate = result.sampleRate,
                channelCount = result.channelCount,
                bitrate = result.bitrate,
                bits = result.bits,
                size = result.size,
                durationMs = result.durationMs,
                workId = id.toString(),
            )
            runCatching {
                val container = (applicationContext as? CurrentMusicApplication)?.awaitContainer() ?: return@runCatching
                val owner = container.songDownloads.ownerKey(
                    song = song,
                    accountId = inputData.getLong("account", 0L),
                    server = inputData.getString("server").orEmpty(),
                    provider = inputData.getString("provider").orEmpty(),
                    revision = inputData.getString("navidrome_revision").orEmpty(),
                )
                container.songDownloads.recordCompleted(song, owner, record)
                container.audioSources.invalidate()
            }
            Result.success(workDataOf(
                "uri" to record.uri,
                "name" to record.name,
                "warning" to result.warning,
                "quality" to record.qualityLabel,
                "level" to record.level,
                "format" to record.format,
                "sample_rate" to record.sampleRate,
                "channels" to record.channelCount,
                "bitrate" to record.bitrate,
                "bits" to record.bits,
                "size" to record.size,
                "duration_ms" to record.durationMs,
                "files" to result.saved.files.map(Uri::toString).toTypedArray(),
            ))
        } catch (e: CancellationException) { throw e }
          catch (e: Exception) { Result.failure(workDataOf("error" to (e.message ?: "下载失败，请重试").take(300))) }
    }
    protected open suspend fun createEngine(): SongDownloadEngine {
        val container = (applicationContext as CurrentMusicApplication).awaitContainer()
        container.ready.await(); container.sessionRestored.await()
        val song = ApiJson.decodeFromString<Song>(requireNotNull(inputData.getString("song")))
        val nav = song.navidrome != null
        val emby = song.emby != null
        val qq = song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC
        val kugou = song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU
        val qishui = song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI
        fun verifySession() {
            if (qishui) {
                val account = container.qishui.state.value
                val viaLx = !song.directPlaybackOnly && container.audioSettings.access().provider ==
                    io.github.currencortex.music.data.settings.AudioProvider.LX
                val expectedIdentity = if (song.directPlaybackOnly) container.qishui.audioIdentity
                    else container.qishuiAudioIdentity()
                check(canDownloadQishuiSong(
                    account = account,
                    viaLx = viaLx,
                    acceptsSong = container.qishui.accepts(song),
                    expectedProvider = inputData.getString("provider"),
                    currentProvider = expectedIdentity,
                )) {
                    "汽水音乐账号或音源已变化，请重新开始下载"
                }
                return
            }
            if (kugou) {
                val viaServer = !song.directPlaybackOnly && container.usesServerAudioSourceForKugou()
                if (viaServer) {
                    check(container.kugou.accepts(song) &&
                        inputData.getLong("account", -1) == (container.accountRepository.state.value.account?.id ?: 0L) &&
                        inputData.getString("server") == container.accountRepository.server &&
                        inputData.getString("provider") == container.kugouAudioIdentity()) {
                        "酷狗音乐账号或音源已变化，请重新开始下载"
                    }
                    return
                }
                val account = container.kugou.state.value
                val expectedIdentity = if (song.directPlaybackOnly) container.kugou.audioIdentity
                    else container.kugouAudioIdentity()
                check(container.kugou.accepts(song) &&
                    inputData.getString("provider") == expectedIdentity &&
                    inputData.getString("navidrome_revision") == account.revision.toString()) {
                    "酷狗音乐账号或音源已变化，请重新开始下载"
                }
                return
            }
            if (qq) {
                if (!song.directPlaybackOnly && container.usesServerAudioSourceForQq()) {
                    check(inputData.getLong("account", -1) == (container.accountRepository.state.value.account?.id ?: 0L) &&
                        inputData.getString("server") == container.accountRepository.server &&
                        inputData.getString("provider") == container.qqAudioIdentity()) {
                        "QQ 音乐账号或音源已变化，请重新开始下载"
                    }
                    return
                }
                container.qqMusic.selectOwner()
                val account = container.qqMusic.state.value
                val expectedIdentity = if (song.directPlaybackOnly) container.qqMusic.audioIdentity
                    else container.qqAudioIdentity()
                check(account.loggedIn &&
                    inputData.getLong("account", -1) == (container.accountRepository.state.value.account?.id ?: 0L) &&
                    inputData.getString("server") == container.accountRepository.server &&
                    inputData.getString("provider") == expectedIdentity &&
                    inputData.getString("navidrome_revision") == account.revision.toString()) {
                    "QQ 音乐账号或音源已变化，请重新开始下载"
                }
                return
            }
            if (emby) {
                val account = container.emby.state.value
                check(container.emby.accepts(song) && inputData.getString("server") == account.server &&
                    inputData.getString("provider") == "emby:" + account.identity && inputData.getString("navidrome_revision") == account.revision) {
                    "Emby 账号已变化，请重新开始下载"
                }
                return
            }
            if (nav) {
                val account = container.navidrome.state.value
                check(container.navidrome.accepts(song) && inputData.getString("server") == account.server &&
                    inputData.getString("provider") == "navidrome:" + account.identity && inputData.getString("navidrome_revision") == account.revision) {
                    "Navidrome 账号已变化，请重新开始下载"
                }
                return
            }
            val expectedIdentity = if (song.directPlaybackOnly) {
                io.github.currencortex.music.data.settings.AudioSourceAccess(
                    io.github.currencortex.music.data.settings.AudioProvider.NETEASE
                ).identity
            } else container.audioSettings.access().identity
            check(inputData.getLong("account", -1) == (container.accountRepository.state.value.account?.id ?: 0L) &&
                inputData.getString("server") == container.accountRepository.server &&
                inputData.getString("provider") == expectedIdentity &&
                (inputData.getLong("netease_uid", -1) < 0 || inputData.getLong("netease_uid", -1) ==
                    (container.neteaseSessions.state.value.profile?.uid ?: 0L))) {
                "账号或音源已变化，请重新开始下载"
            }
        }
        if (!qq && !kugou && !qishui && !emby && !nav) container.neteaseSessions.ensureLoaded()
        verifySession()
        fun currentSession() = if (qishui) container.qishui.session()
            else if (kugou) {
                if (!song.directPlaybackOnly && container.usesServerAudioSourceForKugou()) container.projectSession()
                else container.kugou.session()
            } else if (qq) {
                if (!song.directPlaybackOnly && container.usesServerAudioSourceForQq()) container.projectSession()
                else container.qqMusic.session()
            }
            else if (emby) container.emby.session()
            else if (nav) container.navidrome.session()
            else if (song.directPlaybackOnly) container.directNeteaseSession()
            else container.musicSession()
        val session = currentSession()
        return SongDownloadEngine(File(applicationContext.cacheDir, "song-downloads"),
            resolve = { track, quality -> verifySession(); if (emby) container.emby.source(track, download = true)
                else if (nav) container.navidrome.source(track, quality, download = true)
                else container.musicRepository.source(track, quality,
                    if (qq || kugou || qishui || track.directPlaybackOnly) session else container.audioSession(),
                    forDownload = true) },
            detail = { track -> if (!track.directPlaybackOnly && ((kugou && container.usesServerAudioSourceForKugou()) || (qq && container.usesServerAudioSourceForQq()))) track else container.musicRepository.detail(track) },
            lyrics = { track -> container.lyricsRepository.load(track).document },
            store = SongDownloadStore(applicationContext),
            guard = { verifySession(); check(session == currentSession()) { "账号已变化，请重新开始下载" } },
            http = container.navidromeMedia,
            qishuiCencKey = container.qishui::cencKeyFor)
    }
    private fun notification(song: Song, progress: SongDownloadProgress): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("song-downloads", "歌曲下载", NotificationManager.IMPORTANCE_LOW))
        val percent = if (progress.total > 0) (progress.received.toDouble() / progress.total * 100).toInt().coerceIn(0, 100) else 0
        val notification = NotificationCompat.Builder(applicationContext, "song-downloads")
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(song.name)
            .setContentText(progress.phase).setOnlyAlertOnce(true).setOngoing(true)
            .setProgress(100, percent, progress.total <= 0)
            .addAction(0, "取消", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)).build()
        val notificationId = 0x40000000 or (id.hashCode() and 0x0fffffff)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else ForegroundInfo(notificationId, notification)
    }
}
