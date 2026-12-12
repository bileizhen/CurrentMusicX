package io.github.currencortex.music.data.library

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.security.MessageDigest

@Serializable
internal data class FavoriteAlbum(
    val source: MusicSource,
    val id: String,
    val title: String,
    val artist: String,
    val cover: String,
    val tracks: List<Song> = emptyList(),
) {
    val key: String get() = "${source.name}:$id"
    val route: String get() = when (source) {
        MusicSource.NETEASE -> "lib/album/$id"
        MusicSource.QQ_MUSIC -> "qq/album/${URLEncoder.encode(id, "UTF-8")}"
        MusicSource.KUGOU -> "kugou/album/${URLEncoder.encode(id, "UTF-8")}"
        else -> "lib/favorite-album/$id"
    }
}

internal fun Song.favoriteAlbum(): FavoriteAlbum? {
    if (video || neteaseCloud || album.isBlank()) return null
    val id = when (musicSource) {
        MusicSource.NETEASE -> albumId.takeIf { it > 0 }?.toString()
        MusicSource.QQ_MUSIC -> qqMusic?.albumMid?.takeIf { it.isNotBlank() && it != "0" }
        MusicSource.KUGOU -> kugou?.albumId?.takeIf { it.isNotBlank() && it != "0" }
        MusicSource.QISHUI -> qishui?.let { ref ->
            ref.albumId.ifBlank {
                MessageDigest.getInstance("SHA-256").digest("$album\u0000$artists".toByteArray())
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
            }
        }
        else -> null
    } ?: return null
    val tracks = if (musicSource == MusicSource.QISHUI) listOf(this) else emptyList()
    return FavoriteAlbum(musicSource, id, album, artists, cover, tracks)
}

internal class FavoriteAlbums(private val storage: DataStore<Preferences>) {
    private val key = stringPreferencesKey("library.favoriteAlbums")
    val items = storage.data.map { it[key] }.distinctUntilChanged().map(::decode)

    private fun decode(value: String?): List<FavoriteAlbum> =
        value?.let { ApiJson.decodeFromString<List<FavoriteAlbum>>(it) }.orEmpty()

    suspend fun save(album: FavoriteAlbum) {
        storage.edit { prefs ->
            val current = decode(prefs[key])
            val previous = current.firstOrNull { it.key == album.key }
            val entry = album.copy(
                artist = album.artist.ifBlank { previous?.artist.orEmpty() },
                cover = album.cover.ifBlank { previous?.cover.orEmpty() },
                tracks = (previous?.tracks.orEmpty() + album.tracks).distinctBy { it.qishui?.id ?: it.id.toString() },
            )
            prefs[key] = ApiJson.encodeToString(listOf(entry) + current.filterNot { it.key == entry.key })
        }
    }

    suspend fun remove(album: FavoriteAlbum) {
        storage.edit { prefs -> prefs[key] = ApiJson.encodeToString(decode(prefs[key]).filterNot { it.key == album.key }) }
    }
}
