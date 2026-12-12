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
            ref.albumId.takeIf(QishuiProtocol.MEDIA_ID::matches)?.takeUnless { it == "0" }
                ?: qishuiFallbackAlbumId(album, artists, ref.id)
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

private val albumWhitespace = Regex("\\s+")
private val artistSeparators = Regex("[,，、]|\\s+/\\s+")

private fun String.normalizedAlbumText(): String = trim().replace(albumWhitespace, " ").lowercase(Locale.ROOT)

private fun String.normalizedQishuiArtists(): String = split(artistSeparators)
    .map(String::normalizedAlbumText)
    .filter { it.isNotEmpty() && it != "汽水音乐" }
    .distinct().sorted().joinToString("\u0000")

private fun qishuiFallbackAlbumId(title: String, artists: String, trackId: String): String {
    val credit = artists.normalizedQishuiArtists()
    val evidence = if (credit.isEmpty()) "track\u0000$trackId" else "artists\u0000$credit"
    val identity = "${title.normalizedAlbumText()}\u0000$evidence"
    return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

private fun FavoriteAlbum.hasQishuiAlbumId(): Boolean = id != "0" && QishuiProtocol.MEDIA_ID.matches(id)

internal fun List<FavoriteAlbum>.matchingEntries(album: FavoriteAlbum): List<FavoriteAlbum> {
    val exact = filter { it.key == album.key }
    if (album.source != MusicSource.QISHUI) return exact

    val title = album.title.normalizedAlbumText()
    val credit = album.artist.normalizedQishuiArtists()
    val trackIds = album.tracks.mapNotNull { it.qishui?.id }.toSet()
    val compatible = filter { candidate ->
        if (candidate.source != MusicSource.QISHUI || candidate.title.normalizedAlbumText() != title) return@filter false
        val candidateCredit = candidate.artist.normalizedQishuiArtists()
        // A title-only entry may already contain tracks from different albums.
        if (!candidate.hasQishuiAlbumId() && candidate.tracks.any {
                val trackCredit = it.artists.normalizedQishuiArtists()
                trackCredit.isNotEmpty() && trackCredit != candidateCredit
            }) return@filter false
        (credit.isNotEmpty() && credit == candidateCredit) || candidate.tracks.any { it.qishui?.id in trackIds }
    }
    val knownIds = (compatible + album).filter { it.hasQishuiAlbumId() }.map { it.id }.toSet()
    // Keep a fallback separate when its metadata matches multiple explicit album IDs.
    if (knownIds.size > 1) return exact
    return (exact + compatible).distinctBy(FavoriteAlbum::key)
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
