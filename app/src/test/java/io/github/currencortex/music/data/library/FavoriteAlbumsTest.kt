package io.github.currencortex.music.data.library

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FavoriteAlbumsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun identitiesAreSourceScopedAndOpenTheRightAlbum() {
        val song = Song(1, "Song", album = "Album", albumId = 123)
        val entries = listOf(
            song,
            song.copy(musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef("track", albumMid = "123")),
            song.copy(musicSource = MusicSource.KUGOU, kugou = KugouTrackRef("hash", albumId = "123")),
            song.copy(musicSource = MusicSource.QISHUI, qishui = QishuiTrackRef("track", albumId = "123")),
        ).map { requireNotNull(it.favoriteAlbum()) }
        assertEquals(4, entries.map { it.key }.distinct().size)
        assertEquals(listOf("lib/album/123", "qq/album/123", "kugou/album/123", "lib/favorite-album/123"),
            entries.map { it.route })
        assertNull(song.copy(musicSource = MusicSource.LOCAL).favoriteAlbum())
        assertNull(song.copy(neteaseCloud = true).favoriteAlbum())
    }

    @Test fun qishuiTracksAreAddedWithoutDuplicatesAndRemovedWithTheirAlbum() = runTest {
        val albums = FavoriteAlbums(PreferenceDataStoreFactory.create(scope = backgroundScope) {
            folder.root.resolve("favorite.preferences_pb")
        })
        val first = Song(1, "First", artists = "Artist", album = "Album", musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef("track1", albumId = "123"))
        val second = first.copy(id = 2, name = "Second", qishui = QishuiTrackRef("track2", albumId = "123"))
        val album = requireNotNull(first.favoriteAlbum())
        albums.save(album)
        albums.save(requireNotNull(second.favoriteAlbum()))
        albums.save(album)
        assertEquals(listOf(first, second), albums.items.first().single().tracks)
        albums.remove(album)
        assertEquals(emptyList<FavoriteAlbum>(), albums.items.first())
    }
}
