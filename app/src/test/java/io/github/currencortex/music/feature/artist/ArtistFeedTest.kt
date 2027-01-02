package io.github.currencortex.music.feature.artist

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.currencortex.music.data.library.FollowedArtist
import io.github.currencortex.music.data.library.FollowedArtists
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtistFeedTest {
    @get:Rule val folder = TemporaryFolder()
    private val artist = FollowedArtist(MusicSource.NETEASE, "123", "同名")

    @Test fun independentConcurrentWritesAndRemoval() = runTest {
        val storage = PreferenceDataStoreFactory.create(scope = backgroundScope) { folder.root.resolve("artists.preferences_pb") }
        val store = FollowedArtists(storage)
        val artists = MusicSource.entries.filter { it.aggregateProviderKey != null }.map { artist.copy(source = it) }
        artists.map { launch { store.set(it, true) } }.forEach { it.join() }
        store.set(artist, true)
        assertEquals(5, store.items.first().size)
        assertEquals(setOf("lib/artist/123", "qq/artist/123", "kugou/artist/123", "qishui/artist/123",
            "bili/creator/123"), store.items.first().map { it.route }.toSet())
        repeat(2) { store.set(artist, false) }
        assertEquals(artists.toSet() - artist, FollowedArtists(storage).items.first().toSet())
    }

    @Test fun batchRotatesWithoutDuplicates() {
        val artists = (1..25).map { artist.copy(id = it.toString()) }
        val batches = (0..5).map { artistBatch(artists, 9, it) }
        assertTrue(batches.all { it.distinct().size == 6 && it.first() == artists.first() })
        assertEquals(artists.toSet(), batches.flatten().toSet())
        assertEquals(emptyList<FollowedArtist>(), artistBatch(emptyList(), 1, 1))
    }

    @Test fun unseenTracksFirstAndCollaborationsAppearOnce() {
        val songs = (1L..20L).map { Song(it, "歌") }
        val result = artistPicks(listOf(songs.take(3), songs.drop(2)), listOf(songs.first()), setOf(2L))
        assertEquals(listOf(3L, 2L, 4L, 1L, 5L), result.take(5).map { it.id })
        assertEquals(12, result.distinct().size)
    }

    @Test fun compilationDoesNotRecommendUnrelatedTracks() {
        val song = Song(1, "歌", artist.name, artistIds = listOf(456))
        assertFalse(song.creditedTo(listOf(artist)))
        assertTrue(song.copy(artistIds = listOf(456, 123)).creditedTo(listOf(artist)))
        assertTrue(song.copy(artistIds = emptyList()).creditedTo(listOf(artist)))
        assertFalse(song.copy(artistIds = emptyList(), artists = "同名乐队").creditedTo(listOf(artist)))
    }

    @Test fun refreshAndDayInvalidateAnUnchangedBatchForEverySource() {
        val refreshes = FeedRefresh()
        for (source in MusicSource.entries.filter { it.aggregateProviderKey != null }) {
            val artists = listOf(artist.copy(source = source))
            assertEquals(artistBatch(artists, 1, 0), artistBatch(artists, 2, 0))
            val generation = refreshes.generation(source)
            val before = FeedVersion("session", 1, generation.value)
            assertNotEquals(before, before.copy(day = 2))
            refreshes.refresh(source)
            assertNotEquals(before, before.copy(generation = generation.value))
            assertEquals(1L, generation.value)
        }
    }

    @Test fun failedHalfKeepsEarlierWorksAndExpiresSooner() {
        val songs = listOf(Song(1, "歌"))
        val albums = listOf(FeedAlbum("1", "专辑", "", artist.name, "lib/album/1"))
        val full = artistWorks(songs, albums, null)!!
        assertEquals(ArtistWorks(songs, albums), full)

        val withoutSongs = artistWorks(null, albums, null)!!
        assertEquals(emptyList<Song>(), withoutSongs.songs)
        assertTrue(withoutSongs.cacheNanos < full.cacheNanos)
        assertEquals(songs, artistWorks(null, albums, full)!!.songs)
        assertEquals(albums, artistWorks(songs, null, full)!!.albums)

        // An empty answer is a real answer, not a failure.
        assertEquals(full.cacheNanos, artistWorks(songs, emptyList(), full)!!.cacheNanos)
        assertEquals(emptyList<FeedAlbum>(), artistWorks(songs, emptyList(), full)!!.albums)
        assertNull(artistWorks(null, null, full))
        assertNull(artistWorks(null, emptyList(), full))
    }

    @Test fun sharedQishuiAlbumMergesEvenOutsideAnotherArtistsPreview() {
        fun song(id: String) = Song(1, "歌曲", "歌手", "合辑", musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef(id, albumId = "123"))
        val first = groupedAlbums(listOf(song("100"))).single()
        val other = groupedAlbums(listOf(song("200"), song("100").copy(id = 3))).single()
        val preview = (1..3).map { first.copy(id = it.toString(), tracks = emptyList()) }
        val result = mergeFeedAlbums(listOf(ArtistWorks(emptyList(), listOf(first)),
            ArtistWorks(emptyList(), preview + other)))
        assertEquals(4, result.size)
        assertEquals(listOf("100", "200"), result.first().tracks.map { it.qishui?.id })
    }

    @Test fun qishuiKeepsFullIdsAndSeparatesSameNameAlbums() {
        val id = "18446744073709551612"
        val track = Song(1, "歌", "歌手", "专辑", musicSource = MusicSource.QISHUI, qishui = QishuiTrackRef(id, albumId = id))
        val next = track.copy(id = 2, qishui = QishuiTrackRef("2", albumId = "345"))
        val albums = groupedAlbums(listOf(track, track, next))
        assertEquals(listOf(id, "345"), albums.map { it.id })
        assertEquals(listOf(track), albums.first().tracks)
        assertEquals("qishui/artist/$id", artist.copy(source = MusicSource.QISHUI, id = id).route)
    }
}
