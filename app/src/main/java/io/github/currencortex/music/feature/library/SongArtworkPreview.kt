package io.github.currencortex.music.feature.library

import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository
import androidx.compose.ui.geometry.Rect
import io.github.currencortex.music.data.bilibili.biliCreatorRoute
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*

/** Shared by artwork cards and long-pressed search results. */
@Composable internal fun SongArtworkPreview(vm: LibraryViewModel, song: Song, anchor: Rect,
    play: () -> Unit, queue: () -> Unit, roomRequest: Boolean, playEnabled: Boolean = true,
    playVersion: (Song) -> Unit, navigate: (String) -> Unit, share: (Song) -> Unit,
    download: ((Song) -> Unit)?, onDismiss: () -> Unit, onMultiSelect: (() -> Unit)? = null,
    next: (() -> Unit)? = null) {
    val libraryActions = librarySongMenuItems(vm, song, navigate)
    val like = libraryActions.firstOrNull { it.id == "song_like_${song.id}" }
    val nativeLikes by vm.container.neteaseSongActions.likedState.collectAsStateWithLifecycle()
    val qqLikes by vm.container.qqMusic.likedState.collectAsStateWithLifecycle()
    val kugouLikes by vm.container.kugou.likedState.collectAsStateWithLifecycle()
    val qishuiLikes by vm.container.qishui.likedState.collectAsStateWithLifecycle()
    val likesUseNetease by vm.container.primaryLibrary.likesUseNetease.collectAsStateWithLifecycle()
    val statuses by vm.statuses.collectAsStateWithLifecycle()
    val embyLikes by vm.container.emby.likes.collectAsStateWithLifecycle()
    val navidromeLikes by vm.container.navidrome.likes.collectAsStateWithLifecycle()
    val likeBusy by vm.primaryLikeBusy.collectAsStateWithLifecycle()
    LaunchedEffect(song.id, song.musicSource, likesUseNetease) {
        if (song.musicSource == MusicSource.EMBY) appResult { vm.container.emby.detail(song) }
        else if (song.musicSource == MusicSource.QQ_MUSIC) appResult { vm.container.qqMusic.refreshLiked(song) }
        else if (song.musicSource == MusicSource.KUGOU) appResult { vm.container.kugou.refreshLiked(song) }
        else if (song.musicSource == MusicSource.QISHUI) appResult { vm.container.qishui.refreshLiked(song) }
        else vm.refreshSearchLikes(listOf(song))
    }
    val biliStates by vm.container.bilibili.states.collectAsStateWithLifecycle()
    val biliRevision by vm.container.biliSession.revision.collectAsStateWithLifecycle()
    val biliState = remember(biliStates, song.id, biliRevision) {
        biliStates[song.id]?.takeIf { vm.container.biliSession.isSameAuthSession(it.revision) }
    }
    val liked = when (song.musicSource) {
        MusicSource.BILIBILI -> biliState?.liked == true
        MusicSource.QQ_MUSIC -> song.id in qqLikes
        MusicSource.KUGOU -> song.id in kugouLikes
        MusicSource.QISHUI -> song.id in qishuiLikes
        MusicSource.EMBY -> embyLikes[song.id] == true
        MusicSource.NAVIDROME -> navidromeLikes[song.id] == true
        else -> if (song.musicSource == MusicSource.NETEASE)
            NeteaseSongActionsRepository.songId(song) in nativeLikes
        else statuses[song.id]?.liked == true
    }
    val insights = songInsightsMenuItems(vm.container.musicRepository.insights, song, playVersion)
    val more = buildList {
        if (song.canDownload) {
            if (download != null) add(GlassMenuItem("song_download", "下载歌曲", MusicIcons.Download, onClick = { download(song) }))
            add(GlassMenuItem("song_share", "分享歌曲", onClick = { share(song) }))
        }
        addAll(libraryActions.filterNot {
            (!roomRequest && it.id == like?.id) ||
                it.id == "bili_creator_${song.id}" ||
                (song.musicSource == MusicSource.BILIBILI && it.id == "song_playlist_${song.id}")
        })
        addAll(insights)
    }
    MusicArtworkPreview(song.cover, song.name, anchor,
        actions = buildList {
            add(GlassMenuItem("play", if (roomRequest) "点歌" else "播放", MusicIcons.Play, enabled = playEnabled, onClick = play))
            if (!roomRequest) {
                like?.let { add(it.copy(id = "like", label = if (song.musicSource == MusicSource.BILIBILI) it.label else if (liked) "已喜欢" else "喜欢",
                    icon = if (liked) Icons.Default.Favorite else MusicIcons.Heart,
                    enabled = it.enabled && !likeBusy, keepOpen = true)) }
                // A searched song is usually wanted right away, so search offers play next in the queue slot.
                if (next != null) add(GlassMenuItem("next", "下一首播放", MusicIcons.List, onClick = next))
                else add(GlassMenuItem("queue", "加入队列", MusicIcons.List, onClick = queue))
            }
        }, destinations = buildList {
            onMultiSelect?.let { add(GlassMenuItem("playlist_multi_select", "多选", onClick = it)) }
            if (song.musicSource == MusicSource.QQ_MUSIC) {
                song.qqMusic?.singerMids?.firstOrNull()?.let { mid ->
                    add(GlassMenuItem("artist", "查看歌手", onClick = { navigate("qq/artist/$mid") }))
                }
                song.qqMusic?.albumMid?.takeIf { it.isNotBlank() }?.let { mid ->
                    add(GlassMenuItem("album", "查看专辑", onClick = { navigate("qq/album/$mid") }))
                }
            } else if (song.musicSource == MusicSource.KUGOU) {
                song.artistIds.firstOrNull()?.let { id ->
                    add(GlassMenuItem("artist", "查看歌手", onClick = { navigate("kugou/artist/$id") }))
                }
                song.kugou?.albumId?.takeIf { it.isNotBlank() && it != "0" }?.let { albumId ->
                    add(GlassMenuItem("album", "查看专辑", onClick = { navigate("kugou/album/$albumId") }))
                }
            } else if (song.musicSource == MusicSource.BILIBILI) {
                add(GlassMenuItem("song_playlist_${song.id}",
                    if (biliState?.favorite == true) "管理收藏夹" else "收藏到收藏夹",
                    onClick = { vm.choosePlaylist(song) }))
                add(GlassMenuItem("artist", "查看 UP 主", onClick = { navigate(song.biliCreatorRoute()) }))
            } else if (song.musicSource == MusicSource.QISHUI) {
                val ids = song.qishui?.artistIds.orEmpty()
                ids.forEachIndexed { index, id ->
                    val name = song.artists.split(",", "、", " / ").getOrNull(index).orEmpty()
                    add(GlassMenuItem("artist_$id", "歌手 · $name",
                        onClick = { navigate("qishui/artist/${java.net.URLEncoder.encode(id, "UTF-8")}") }))
                }
                if (ids.isEmpty() && song.artists.isNotBlank()) add(GlassMenuItem("artist_search", "搜索歌手",
                    onClick = { navigate("qishui/search/artist/${java.net.URLEncoder.encode(song.artists, "UTF-8")}") }))
            } else {
            if (song.artists.isNotBlank()) add(GlassMenuItem("artist", "查看歌手",
                onClick = { navigate(song.artistIds.singleOrNull()?.let { "lib/artist/$it" } ?: catalogRoute(false, song.artists)) }))
            if (song.album.isNotBlank()) add(GlassMenuItem("album", "查看专辑", onClick = { navigate(catalogRoute(true, song.album)) }))
            }
            if (more.isNotEmpty()) add(GlassMenuItem("more", "更多操作", children = more))
        }, onDismiss = onDismiss)
}
