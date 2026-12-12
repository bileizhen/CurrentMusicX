package io.github.currencortex.music.data.library

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.currencortex.music.core.network.ApiJson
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

    @Test fun libraryAlbumRoutesMatchNowPlayingIdentities() {
        val song = Song(1, "Song", album = "Album", albumId = 42)
        val kugou = song.copy(musicSource = MusicSource.KUGOU, kugou = KugouTrackRef("hash", albumId = "42"))
        for (track in listOf(song, kugou)) {
            val album = requireNotNull(track.favoriteAlbum())
            val fromRoute = favoriteAlbumFromRoute(album.route, album.title, "", "")
            assertEquals(album.key, fromRoute?.key)
        }
        assertNull(favoriteAlbumFromRoute("lib/playlist/42", "Playlist", "", ""))
    }

    @Test fun damagedPreferencesCanBeReadAndReplacedOnSave() = runTest {
        val storage = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            folder.root.resolve("favorite.preferences_pb")
        }
        val albums = FavoriteAlbums(storage)
        val key = stringPreferencesKey("library.favoriteAlbums")
        val album = FavoriteAlbum(MusicSource.NETEASE, "42", "Album", "Artist", "cover")
        val unsupportedSource = ApiJson.encodeToString(listOf(album)).replace("NETEASE", "UNKNOWN_SOURCE")

        for (value in listOf("{", unsupportedSource)) {
            storage.edit { it[key] = value }
            assertEquals(emptyList<FavoriteAlbum>(), albums.items.first())
            albums.save(album)
            assertEquals(listOf(album), albums.items.first())
        }
    }

    @Test fun resavingRemoteAlbumPreservesExistingMetadataAndTracks() = runTest {
        val albums = FavoriteAlbums(PreferenceDataStoreFactory.create(scope = backgroundScope) {
            folder.root.resolve("favorite.preferences_pb")
        })
        val track = Song(1, "Song")
        val album = FavoriteAlbum(MusicSource.NETEASE, "42", "Album", "Artist", "cover", listOf(track))

        albums.save(album)
        albums.save(album.copy(title = "Updated", artist = "", cover = "", tracks = emptyList()))

        assertEquals(album.copy(title = "Updated"), albums.items.first().single())
    }

    @Test fun qishuiMergesLegacyFallbackAndKnownIdInEitherSaveOrder() = runTest {
        val storage = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            folder.root.resolve("favorite.preferences_pb")
        }
        val albums = FavoriteAlbums(storage)
        val first = Song(1, "First", album = " The   Album ", artists = "Artist",
            musicSource = MusicSource.QISHUI, qishui = QishuiTrackRef("one"))
        val second = first.copy(id = 2, name = "Second", album = "the album", artists = "Guest",
            qishui = QishuiTrackRef("two"))
        val known = second.copy(qishui = QishuiTrackRef("two", albumId = "42"))
        val fallback = requireNotNull(first.favoriteAlbum())
        val legacy = fallback.copy(id = "legacy-hash")
        val canonical = requireNotNull(known.favoriteAlbum())

        assertEquals(fallback.key, second.favoriteAlbum()?.key)
        storage.edit { it[stringPreferencesKey("library.favoriteAlbums")] = ApiJson.encodeToString(listOf(legacy)) }
        albums.save(canonical)
        assertEquals(canonical.copy(tracks = listOf(first, known)), albums.items.first().single())

        albums.remove(canonical)
        albums.save(canonical)
        albums.save(fallback)
        assertEquals(canonical.copy(tracks = listOf(known, first)), albums.items.first().single())
    }

    @Test fun qishuiDoesNotMergeDifferentExplicitIdsWithTheSameTitle() = runTest {
        val albums = FavoriteAlbums(PreferenceDataStoreFactory.create(scope = backgroundScope) {
            folder.root.resolve("favorite.preferences_pb")
        })
        val first = FavoriteAlbum(MusicSource.QISHUI, "42", "Same title", "Artist One", "")
        val second = first.copy(id = "43", artist = "Artist Two")
        val fallback = first.copy(id = "title-hash")

        albums.save(first)
        albums.save(second)
        albums.save(fallback)

        assertEquals(listOf(fallback, second, first), albums.items.first())
    }
}
