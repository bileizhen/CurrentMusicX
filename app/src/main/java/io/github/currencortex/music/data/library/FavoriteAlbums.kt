package io.github.currencortex.music.data.library

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.qishui.QishuiProtocol
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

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
        MusicSource.KUGOU -> "kugou/album/$id"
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
                MessageDigest.getInstance("SHA-256").digest(album.normalizedAlbumTitle().toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
            }
        }
        else -> null
    } ?: return null
    val tracks = if (musicSource == MusicSource.QISHUI) listOf(this) else emptyList()
    return FavoriteAlbum(musicSource, id, album, artists, cover, tracks)
}

internal fun favoriteAlbumFromRoute(route: String, title: String, artist: String, cover: String): FavoriteAlbum? {
    val source = when {
        route.startsWith("lib/album/") -> MusicSource.NETEASE
        route.startsWith("kugou/album/") -> MusicSource.KUGOU
        else -> return null
    }
    val id = route.substringAfterLast('/')
    if (id.isBlank() || id == "0") return null
    return FavoriteAlbum(source, id, title, artist, cover)
}

private val albumTitleWhitespace = Regex("\\s+")
private fun String.normalizedAlbumTitle(): String = trim().replace(albumTitleWhitespace, " ").lowercase(Locale.ROOT)

private fun FavoriteAlbum.hasQishuiAlbumId(): Boolean = QishuiProtocol.MEDIA_ID.matches(id)

internal fun List<FavoriteAlbum>.matchingEntries(album: FavoriteAlbum): List<FavoriteAlbum> {
    val exact = filter { it.key == album.key }
    if (album.source != MusicSource.QISHUI) return exact

    val title = album.title.normalizedAlbumTitle()
    val sameTitle = filter { it.source == MusicSource.QISHUI && it.title.normalizedAlbumTitle() == title }
    val knownIds = (sameTitle + album).filter { it.hasQishuiAlbumId() }.map { it.id }.toSet()
    // Different explicit IDs can share a title. Keep the fallback separate when the title is ambiguous.
    if (knownIds.size > 1) return exact
    return (exact + sameTitle).distinctBy(FavoriteAlbum::key)
}

internal class FavoriteAlbums(private val storage: DataStore<Preferences>) {
    private val key = stringPreferencesKey("library.favoriteAlbums")
    val items = storage.data.map { it[key] }.distinctUntilChanged().map(::decode)

    private fun decode(value: String?): List<FavoriteAlbum> =
        try {
            value?.let { ApiJson.decodeFromString<List<FavoriteAlbum>>(it) }.orEmpty()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }

    suspend fun save(album: FavoriteAlbum) {
        storage.edit { prefs ->
            val current = decode(prefs[key])
            val previous = current.matchingEntries(album)
            val canonical = if (album.source == MusicSource.QISHUI && !album.hasQishuiAlbumId()) {
                previous.firstOrNull { it.hasQishuiAlbumId() } ?: album
            } else {
                album
            }
            val entry = canonical.copy(
                artist = canonical.artist.ifBlank { previous.firstOrNull { it.artist.isNotBlank() }?.artist.orEmpty() },
                cover = canonical.cover.ifBlank { previous.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
                tracks = (previous.flatMap { it.tracks } + album.tracks).distinctBy { it.qishui?.id ?: it.id.toString() },
            )
            val mergedKeys = previous.mapTo(mutableSetOf(), FavoriteAlbum::key)
            prefs[key] = ApiJson.encodeToString(listOf(entry) + current.filterNot { it.key in mergedKeys })
        }
    }

    suspend fun remove(album: FavoriteAlbum) {
        storage.edit { prefs -> prefs[key] = ApiJson.encodeToString(decode(prefs[key]).filterNot { it.key == album.key }) }
    }
}
