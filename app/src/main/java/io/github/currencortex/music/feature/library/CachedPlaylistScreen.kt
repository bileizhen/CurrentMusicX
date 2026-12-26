package io.github.currencortex.music.feature.library

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.AudioCache
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.CACHED_PLAYLIST_LIMIT
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.distinctSelectedTracks
import io.github.currencortex.music.ui.theme.MusicTextFormat
import kotlinx.coroutines.flow.*

@Composable
internal fun CachedPlaylistScreen(vm: LibraryDetailViewModel, library: LibraryViewModel,
    onBack: () -> Unit, navigate: (String) -> Unit, playComplete: (List<Song>) -> Unit,
    play: (List<Song>, Int) -> Unit) {
    val container = vm.container
    val refresh = remember { MutableStateFlow(0) }
    val playlist = remember(container) {
        val cache = container.audioCache
        // Re-check ownership after account changes, even if no cache files changed.
        combine(listOf<Flow<Any?>>(
            refresh, cache.playlistRevision, cache.entries,
            container.kugouRecent.revision, container.qqRecent.revision, container.biliRecent.revision, container.qishuiRecent.revision,
            container.playbackQueue.state.map { it.songs }.distinctUntilChanged(), cache.clearing, cache.maxBytes,
            container.accountRepository.sessionRevision, container.neteaseSessions.state,
            container.audioSettings.state, container.qqMusic.state, container.kugou.state,
            container.qishui.state, container.biliSession.revision, container.navidrome.state, container.emby.state,
        )) { Unit }.conflate().map {
            container.sessionRestored.await()
            if (cache.clearing.value) emptyList()
            else {
                val history = container.qqRecent.loadSongs(container.qqMusic.state.value.uin) +
                    container.kugouRecent.loadSongs(container.kugou.state.value.userId.takeIf { it > 0 }?.toString().orEmpty()) +
                    container.qishuiRecent.loadSongs(container.qishui.state.value.effectiveUserId) +
                    container.biliRecent.loadSongs(container.biliSession.profile?.mid?.toString().orEmpty())
                cache.playlist(history, container.playbackQueue.state.value.songs, lookupListening = { keys ->
                    try {
                        container.todayListening.cachedSongMetadata(keys)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }) {
                    container.audioRequest(it, AudioQuality.AUTO).songPrefix
                }
            }
        }
    }
    val songs by playlist.collectAsStateWithLifecycle(initialValue = null)
    val entries = songs.orEmpty()
    val tracks = remember(entries) { entries.map { it.song } }
    val complete = remember(entries) { entries.filter { it.complete }.map { it.song }.toSet() }
    PlaylistDetailBody(
        LibraryDetailState(title = "缓存歌单", description = "按最近播放排序，最多显示 ${MusicTextFormat.valueWithUnit(CACHED_PLAYLIST_LIMIT, "首")}。部分缓存的歌曲需要联网播放。",
            songs = tracks, loading = songs == null, loaded = songs != null),
        vm, library, onBack, navigate, play, onRename = {}, onDelete = {},
        previewTracks = remember(entries) { entries.filter { it.preview }.map { it.song }.toSet() },
        cachedTracks = complete, refreshCache = { refresh.value++ }, playCompleteCache = playComplete,
        canRemoveOverride = true,
        removeLabel = "移除缓存",
        removeConfirmMessage = { "确定从本地缓存中移除已选的 $it 首歌曲吗？" },
        onRemoveSelectedOverride = { selectedEntries ->
            appResult<Unit> {
                val distinct = distinctSelectedTracks(selectedEntries.map { it.value })
                val prefixes = distinct.mapNotNull { song ->
                    runCatching {
                        AudioCache.songKeyPrefix(container.audioRequest(song, AudioQuality.AUTO))
                    }.getOrNull()?.takeIf(String::isNotBlank)
                }.toSet()
                val removed = container.audioCache.removeTracks(prefixes)
                refresh.value++
                val count = if (removed > 0) removed else distinct.size
                container.errorNotices.showMessage("已移除 $count 首歌曲的本地缓存")
                Unit
            }
        })
}

internal fun cacheSubtitle(song: Song, status: String): String {
    val source = when (song.musicSource) {
        MusicSource.NETEASE -> "网易云音乐"
        MusicSource.QQ_MUSIC -> "QQ 音乐"
        MusicSource.KUGOU -> "酷狗音乐"
        MusicSource.QISHUI -> "汽水音乐"
        MusicSource.BILIBILI -> "哔哩哔哩"
        MusicSource.NAVIDROME -> "Navidrome"
        MusicSource.EMBY -> "Emby"
        else -> song.musicSource.name
    }
    return MusicTextFormat.joinMetadata(status, source, song.artists)
}
