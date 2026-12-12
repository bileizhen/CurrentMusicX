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
        val second = first.copy(id = 2, name = "Second", album = "the album", artists = "  ARTIST ",
            qishui = QishuiTrackRef("two"))
        val known = second.copy(qishui = QishuiTrackRef("two", albumId = "42"))
        val fallback = requireNotNull(first.favoriteAlbum())
        val legacy = fallback.copy(id = "legacy-hash")
        val canonical = requireNotNull(known.favoriteAlbum())

        assertEquals(fallback.key, second.favoriteAlbum()?.key)
        val preference = stringPreferencesKey("library.favoriteAlbums")
        storage.edit { it[preference] = ApiJson.encodeToString(listOf(legacy)) }
        albums.save(canonical)
        val migrated = canonical.copy(tracks = listOf(first, known))
        assertEquals(migrated, albums.items.first().single())
        assertEquals(listOf(canonical.key),
            ApiJson.decodeFromString<List<FavoriteAlbum>>(requireNotNull(storage.data.first()[preference])).map { it.key })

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
        val second = first.copy(id = "43")
        val fallback = first.copy(id = "title-hash")

        albums.save(first)
        albums.save(second)
        albums.save(fallback)

        assertEquals(listOf(fallback, second, first), albums.items.first())
    }

    @Test fun removingSameTitleFallbackLeavesTheOtherArtistsAlbumInEitherSaveOrder() = runTest {
        val albums = FavoriteAlbums(PreferenceDataStoreFactory.create(scope = backgroundScope) {
            folder.root.resolve("favorite.preferences_pb")
        })
        val original = Song(1, "Original", album = "精选", artists = "Artist One", musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef("one", albumId = "42"))
        val cover = original.copy(id = 2, name = "Cover", artists = "Artist Two", qishui = QishuiTrackRef("two"))
        val known = requireNotNull(original.favoriteAlbum())
        val fallback = requireNotNull(cover.favoriteAlbum())

        for ((first, second) in listOf(known to fallback, fallback to known)) {
            albums.save(first)
            albums.save(second)
            assertEquals(setOf(known, fallback), albums.items.first().toSet())
            albums.remove(fallback)
            assertEquals(listOf(known), albums.items.first())
            albums.remove(known)
        }
    }

    @Test fun sameTitleFallbacksHaveSeparateKeysWhenCreditsDiffer() {
        val first = Song(1, "First", album = "精选", artists = "Artist A", musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef("one"))
        val second = first.copy(id = 2, name = "Second", artists = "Artist B", qishui = QishuiTrackRef("two"))
        val firstAlbum = requireNotNull(first.favoriteAlbum())
        val secondAlbum = requireNotNull(second.favoriteAlbum())
        assertEquals(2, setOf(firstAlbum.key, secondAlbum.key).size)
        assertEquals(emptyList<FavoriteAlbum>(), listOf(firstAlbum).matchingEntries(secondAlbum))
    }

    @Test fun sameTrackCanUpgradeToAnAlbumIdWhenArtistMetadataChanges() {
        val song = Song(1, "Song", album = "精选", artists = "汽水音乐", musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef("one"))
        val fallback = requireNotNull(song.favoriteAlbum())
        val known = requireNotNull(song.copy(artists = "Artist One",
            qishui = QishuiTrackRef("one", albumId = "42")).favoriteAlbum())
        val other = requireNotNull(song.copy(id = 2, qishui = QishuiTrackRef("two")).favoriteAlbum())

        assertEquals(listOf(fallback), listOf(fallback, other).matchingEntries(known))
    }

    @Test fun oldTitleOnlyEntryWithMixedCreditsIsNotAutomaticallyMerged() {
        val one = Song(1, "One", album = "精选", artists = "Artist One", musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef("one"))
        val two = one.copy(id = 2, name = "Two", artists = "Artist Two", qishui = QishuiTrackRef("two"))
        val legacy = requireNotNull(one.favoriteAlbum()).copy(id = "old-title-hash", tracks = listOf(one, two))
        val known = requireNotNull(one.copy(qishui = QishuiTrackRef("one", albumId = "42")).favoriteAlbum())

        assertEquals(emptyList<FavoriteAlbum>(), listOf(legacy).matchingEntries(known))
    }
}
