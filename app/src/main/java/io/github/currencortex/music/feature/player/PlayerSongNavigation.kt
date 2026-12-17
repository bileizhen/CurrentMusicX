package io.github.currencortex.music.feature.player

import io.github.currencortex.music.data.bilibili.biliCreatorRoute
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.feature.library.catalogRoute
import io.github.currencortex.music.ui.component.MusicChoiceDialog
import io.github.currencortex.music.ui.component.MusicDestinationRow
import kotlinx.coroutines.withTimeoutOrNull

internal data class PlayerArtistLink(val name: String, val id: Long, val kugou: Boolean = false,
    val qishui: Boolean = false, val remoteId: String = "") {
    fun route(biography: Boolean) = when {
        qishui -> "qishui/artist/${java.net.URLEncoder.encode(remoteId, "UTF-8")}"
        kugou -> "kugou/artist/$id"
        else -> "lib/artist/$id"
    } + if (biography && !qishui) "/bio" else ""
}

internal fun playerArtistLinks(song: Song?): List<PlayerArtistLink> {
    if (song == null || song.musicSource !in setOf(MusicSource.NETEASE, MusicSource.KUGOU, MusicSource.QISHUI)) return emptyList()
    if (song.musicSource == MusicSource.QISHUI) {
        val names = song.artists.split(",", "、", " / ").map(String::trim)
        return song.qishui?.artistIds.orEmpty().mapIndexedNotNull { index, remoteId ->
            if (!remoteId.matches(Regex("[0-9]{1,30}"))) null else PlayerArtistLink(
                names.getOrNull(index)?.ifBlank { "歌手 ${index + 1}" } ?: "歌手 ${index + 1}",
                io.github.currencortex.music.data.qishui.QishuiParsing.localId(remoteId),
                qishui = true, remoteId = remoteId,
            )
        }.distinctBy { it.remoteId }
    }
    val isKugou = song.musicSource == MusicSource.KUGOU
    val names = if (isKugou) song.artists.split("、", " / ") else song.artists.split(" / ")
    return song.artistIds.mapIndexedNotNull { index, id ->
        if (id <= 0) null else PlayerArtistLink(
            if (names.size == song.artistIds.size) names[index].ifBlank { "艺人 ${index + 1}" }
            else "艺人 ${index + 1}", id, kugou = isKugou)
    }.distinctBy { it.id }
}

internal fun playerAlbumRoute(song: Song): String = when {
    song.musicSource == MusicSource.KUGOU ->
        song.kugou?.albumId?.takeIf { it.isNotBlank() && it != "0" }?.let { "kugou/album/$it" }
            ?: catalogRoute(true, song.album)
    song.musicSource == MusicSource.QQ_MUSIC ->
        song.qqMusic?.albumMid?.takeIf(String::isNotBlank)?.let { "qq/album/$it" }
            ?: "qq/search/album/${java.net.URLEncoder.encode(song.album, "UTF-8")}"
    song.musicSource == MusicSource.NETEASE && song.albumId > 0 -> "lib/album/${song.albumId}"
    else -> catalogRoute(true, song.album)
}

internal class PlayerSongNavigation(val artistsEnabled: Boolean, val albumEnabled: Boolean,
    val albumLoading: Boolean, val dialogActive: Boolean, val openArtists: (Boolean) -> Unit, val openAlbum: () -> Unit)

/** Requests belong to the displayed song; changing songs or servers cancels an unfinished lookup. */
@Composable internal fun rememberPlayerSongNavigation(song: Song?, repository: MusicRepository,
    server: String, navigate: (String) -> Unit): PlayerSongNavigation {
    val artists = remember(song) { playerArtistLinks(song) }
    val currentNavigate by rememberUpdatedState(navigate)
    var chooseBiography by remember(song, server) { mutableStateOf<Boolean?>(null) }
    var albumLoading by remember(song, server) { mutableStateOf(false) }
    val artistsEnabled = artists.isNotEmpty() || !song?.artists.isNullOrBlank()
    val albumEnabled = song?.musicSource != MusicSource.QISHUI && (!song?.album.isNullOrBlank() ||
        song?.let { (it.musicSource == MusicSource.NETEASE && it.albumId > 0) ||
            (it.musicSource == MusicSource.KUGOU && !it.kugou?.albumId.isNullOrBlank() && it.kugou?.albumId != "0") } == true)
    LaunchedEffect(song, server, albumLoading) {
        if (!albumLoading || song == null) return@LaunchedEffect
        val id = NeteaseSongActionsRepository.songId(song)
        val detail = if (id != null) withTimeoutOrNull(5_000) { appResult { repository.detail(id) } } else null
        val resolved = (detail as? AppResult.Success)?.value?.takeIf { it.id == id && it.albumId > 0 }
        albumLoading = false
        currentNavigate(playerAlbumRoute(resolved ?: song))
    }
    chooseBiography?.let { biography ->
        MusicChoiceDialog(if (biography) "选择艺人百科" else "选择歌手", { chooseBiography = null }) {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                artists.forEach { artist ->
                    MusicDestinationRow(artist.name, {
                        chooseBiography = null
                        currentNavigate(artist.route(biography))
                    }, modifier = Modifier.testTag("player_choose_artist_${artist.id}"))
                }
            }
        }
    }
    return PlayerSongNavigation(artistsEnabled, albumEnabled, albumLoading, chooseBiography != null,
        openArtists = { biography ->
            when {
                song?.musicSource == MusicSource.BILIBILI -> currentNavigate(song.biliCreatorRoute())
                song?.musicSource == MusicSource.QQ_MUSIC -> currentNavigate(
                    song.qqMusic?.singerMids?.firstOrNull()?.let { "qq/artist/$it" }
                        ?: "qq/search/artist/${java.net.URLEncoder.encode(song.artists, "UTF-8")}")
                song?.musicSource == MusicSource.QISHUI && artists.size == 1 ->
                    currentNavigate(artists.single().route(false))
                song?.musicSource == MusicSource.QISHUI && artists.size > 1 -> chooseBiography = biography
                song?.musicSource == MusicSource.QISHUI -> currentNavigate(
                    "qishui/search/artist/${java.net.URLEncoder.encode(song.artists, "UTF-8")}")
                artists.size == 1 -> currentNavigate(artists.single().route(biography))
                artists.size > 1 -> chooseBiography = biography
                song != null && artistsEnabled -> currentNavigate(catalogRoute(false, song.artists))
            }
        }, openAlbum = {
            if (song != null && albumEnabled && !albumLoading) {
                if (song.musicSource == MusicSource.NETEASE && song.albumId <= 0) albumLoading = true
                else currentNavigate(playerAlbumRoute(song))
            }
        })
}
