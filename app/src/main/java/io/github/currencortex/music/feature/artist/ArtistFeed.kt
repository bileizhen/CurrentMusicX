package io.github.currencortex.music.feature.artist

import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.data.library.Album
import io.github.currencortex.music.data.library.FollowedArtist
import io.github.currencortex.music.data.library.favoriteAlbum
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.qqmusic.qqRoute
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate
import java.time.ZoneOffset

internal data class FeedAlbum(
    val id: String, val name: String, val cover: String, val artist: String, val route: String,
    val date: Long = 0, val tracks: List<Song> = emptyList(),
)
/** [complete] is false when the song or album request failed, so the missing half must be fetched again soon. */
internal data class ArtistWorks(val songs: List<Song>, val albums: List<FeedAlbum>, val complete: Boolean = true) {
    val cacheNanos get() = if (complete) 1_800_000_000_000L else 60_000_000_000L
}

/** A null half means its request failed; keep what the same session loaded before instead of blanking it. */
internal fun artistWorks(songs: List<Song>?, albums: List<FeedAlbum>?, previous: ArtistWorks?): ArtistWorks? {
    if (songs == null && albums.isNullOrEmpty()) return null
    return ArtistWorks(songs ?: previous?.songs.orEmpty(), albums ?: previous?.albums.orEmpty(),
        complete = songs != null && albums != null)
}

internal fun artistBatch(artists: List<FollowedArtist>, day: Long, batch: Int): List<FollowedArtist> {
    if (artists.size <= 6) return artists
    // Keep the latest follow visible and rotate the rest without fetching the entire library.
    val others = artists.drop(1)
    return listOf(artists.first()) + List(5) { others[((day + batch * 5L + it) % others.size).toInt()] }
}

internal fun artistPicks(groups: List<List<Song>>, recent: List<Song>, liked: Set<Long>): List<Song> {
    val played = recent.mapTo(hashSetOf()) { it.id }
    val ranked = groups.map { group ->
        group.distinctBy { it.id to it.externalIds.bilibiliCid }.sortedBy {
            when (it.id) { in played -> 2; in liked -> 1; else -> 0 }
        }
    }
    return (0 until 12).flatMap { index -> ranked.mapNotNull { it.getOrNull(index) } }
        .distinctBy { it.id to it.externalIds.bilibiliCid }.take(12)
}

internal fun groupedAlbums(songs: List<Song>): List<FeedAlbum> =
    songs.mapNotNull { song -> song.favoriteAlbum()?.let { it to song } }
        .groupBy { it.first.key }.values.map { entries ->
            val album = entries.first().first
            FeedAlbum(album.id, album.title, album.cover, album.artist, "",
                tracks = entries.map { it.second }.distinctBy { it.qishui?.id ?: it.id.toString() })
        }

internal fun Song.creditedTo(artists: List<FollowedArtist>): Boolean {
    val ids = when (musicSource) {
        MusicSource.QQ_MUSIC -> qqMusic?.singerMids.orEmpty()
        else -> artistIds.filter { it > 0 }.map { it.toString() }
    }.filter { it.isNotBlank() && it != "0" }
    val names = if (ids.isEmpty()) this.artists.split(" / ", "、", "，", ",").map { it.trim() } else emptyList()
    return artists.any { it.source == musicSource && (it.id in ids || it.name in names) }
}

internal fun mergeFeedAlbums(works: List<ArtistWorks>): List<FeedAlbum> {
    // Limit visible cards, but collect tracks even from albums beyond another artist's preview.
    val visible = works.flatMap { it.albums.take(3) }.distinctBy { it.id }
    val byAlbum = works.flatMap { it.albums }.groupBy { it.id }
    return visible.map { album ->
        val tracks = byAlbum.getValue(album.id).flatMap { it.tracks }
            .distinctBy { it.qishui?.id ?: it.id.toString() }
        album.copy(tracks = tracks)
    }.sortedByDescending { it.date }
}

internal data class FeedVersion(val session: Any, val day: Long, val generation: Long)

internal class FeedRefresh {
    private val versions = MusicSource.entries.associateWith { MutableStateFlow(0L) }
    fun generation(source: MusicSource) = versions.getValue(source)
    fun refresh(source: MusicSource) = generation(source).update { it + 1 }
}

private fun Album.card(artistName: String, prefix: String) =
    FeedAlbum(id.toString(), name, cover, artistName, prefix + id, publishTime)

private val datePattern = Regex("""\d{4}-\d{2}-\d{2}""")
private fun albumDate(text: String): Long = datePattern.find(text)?.value?.let {
    try { LocalDate.parse(it).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }
    catch (_: java.time.DateTimeException) { null }
} ?: 0L

/** Session-bound, in-memory cache. Failed requests remain retryable. */
internal class ArtistFeed(private val container: AppContainer) {
    val refreshes = FeedRefresh()
    fun refresh(source: MusicSource) = refreshes.refresh(source)
    private data class Entry(val session: FeedVersion, val time: Long, val works: ArtistWorks)
    private val cache = LinkedHashMap<String, Entry>()
    private val permits = Semaphore(2)

    suspend fun load(artists: List<FollowedArtist>, session: FeedVersion, refresh: Boolean): List<ArtistWorks?> =
        coroutineScope {
            artists.map { artist -> async {
                permits.withPermit {
                    val cached = synchronized(cache) { cache[artist.key] }?.takeIf { it.session == session }
                    if (!refresh && cached != null && System.nanoTime() - cached.time < cached.works.cacheNanos)
                        return@withPermit cached.works
                    val result = request(artist, cached?.works) ?: return@withPermit cached?.works
                    ensureActive()
                    if (result.songs.isNotEmpty() || result.albums.isNotEmpty()) synchronized(cache) {
                        cache[artist.key] = Entry(session, System.nanoTime(), result)
                        if (cache.size > 36) cache.remove(cache.keys.first())
                    }
                    result
                }
            } }.awaitAll()
        }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        withTimeoutOrNull(12_000) { block() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { null }

    private suspend fun request(artist: FollowedArtist, previous: ArtistWorks?): ArtistWorks? = coroutineScope {
        val id = artist.id
        val name = artist.name
        val songs = async {
            optional {
                when (artist.source) {
                    MusicSource.NETEASE -> container.libraryRepository.artist(id.toLong()).songs
                    MusicSource.KUGOU -> container.kugou.artist(id).songs
                    MusicSource.QQ_MUSIC -> container.qqMusic.artistSongs(id).songs
                    MusicSource.QISHUI -> container.qishui.artistSongs(id).songs
                    MusicSource.BILIBILI -> container.bilibili.creatorPage(id, 1, container.biliSession.revision.value, null).songs
                    else -> emptyList()
                }.take(30)
            }
        }
        val albums = optional {
            when (artist.source) {
                MusicSource.NETEASE -> container.libraryRepository.artistAlbums(id.toLong(), 0).first
                    .filter { it.id > 0 }.map { it.card(name, "lib/album/") }
                MusicSource.KUGOU -> container.kugou.artistAlbumPage(id).albums
                    .filter { it.id > 0 }.map { it.card(name, "kugou/album/") }
                MusicSource.QQ_MUSIC -> container.qqMusic.artistAlbums(id).entries.map {
                    FeedAlbum(it.id, it.name, it.cover, name, qqRoute("album", it.id), albumDate(it.subtitle))
                }
                MusicSource.QISHUI -> groupedAlbums(songs.await().orEmpty())
                else -> emptyList()
            }
        }
        val ordered = albums?.sortedByDescending { it.date }
        return@coroutineScope artistWorks(songs.await(),
            if (artist.source == MusicSource.QISHUI) ordered else ordered?.take(3), previous)
    }

    suspend fun releaseSongs(source: MusicSource, albums: List<FeedAlbum>, artists: List<FollowedArtist>): List<Song> = coroutineScope {
        albums.take(4).map { album -> async {
            permits.withPermit {
                optional {
                    when (source) {
                        MusicSource.NETEASE -> container.libraryRepository.album(album.id.toLong()).songs
                        MusicSource.KUGOU -> container.kugou.album(album.id).songs
                        MusicSource.QQ_MUSIC -> container.qqMusic.album(album.id).songs
                        else -> emptyList()
                    }.filter { it.creditedTo(artists) }.take(3)
                }.orEmpty()
            }
        } }.awaitAll().flatten().distinctBy { it.id }
    }
}
