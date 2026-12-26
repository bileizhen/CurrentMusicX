package io.github.currencortex.music.core.media

import androidx.test.platform.app.InstrumentationRegistry
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.MusicSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CachedPlaylistDiskTest {
    @Test fun severalSourcesSurviveMetadataReplacementAndRestart() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "multi-test-${System.nanoTime()}")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ByteArray(4096).toResponseBody()).build()
        }.build()
        val tracks = listOf(MusicSource.NETEASE, MusicSource.QQ_MUSIC, MusicSource.KUGOU,
            MusicSource.QISHUI, MusicSource.BILIBILI).flatMap { provider ->
            listOf(7L, -32L, 55L).map { Song(it, "$provider $it", musicSource = provider) }
        }
        fun prefix(song: Song) = AudioCache.songKeyPrefix("test", 1L, song.id, song.musicSource.name)
        val source = AudioSource("https://cache.invalid/test", "standard", 44100, 2, size = 4096L)
        try {
            AudioCache(context, dir, client).use { cache ->
                tracks.forEachIndexed { index, song ->
                    val key = prefix(song) + "standard"
                    cache.rememberSource(key, source)
                    cache.recordCachedPlay(key, song)
                    // A changed rendition removes the old metadata. The play index must survive.
                    cache.rememberSource(key, source.copy(sampleRate = 48000))
                    cache.preload(key, source, if (index % 2 == 0) 4096L else 1024L)
                }
            }
            AudioCache(context, dir, client).use { cache ->
                val rows = cache.playlist(prefix = ::prefix)
                assertEquals(tracks.toSet(), rows.map { it.song }.toSet())
                assertEquals(8, rows.count { it.complete })
                assertTrue(cache.playlist { AudioCache.songKeyPrefix("test", 2L, it.id, it.musicSource.name) }.isEmpty())
                cache.clear()
                assertTrue(cache.playlist(prefix = ::prefix).isEmpty())
            }
        } finally { dir.deleteRecursively() }
        Unit
    }

    @Test fun legacyHistoryLookupIsUnrankedAndRecoversAccountScopedCloudIdentity() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val suffix = "-legacy-cache-test-${System.nanoTime()}"
        val dir = File(context.cacheDir, suffix)
        val history = ListeningHistoryStore(context, suffix, emptyMap())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ByteArray(4096).toResponseBody()).build()
        }.build()
        val zone = java.time.ZoneOffset.UTC
        val day = java.time.LocalDate.of(2025, 1, 1)
        val time = day.atTime(12, 0).toInstant(zone).toEpochMilli()
        val old = Song(1001, "legacy", artists = "artist")
        val cloud = old.copy(neteaseCloud = true)
        fun prefix(song: Song, account: Long) = AudioCache.songKeyPrefix("test", account, song.id,
            if (song.neteaseCloud) "netease-cloud" else "netease")
        val source = AudioSource("https://cache.invalid/legacy", "standard", 44100, 2, size = 4096L)
        try {
            (1L..105L).forEach { history.add(60_000, time, zone, listeningHistorySong(Song(it, "ranked"))) }
            history.add(1_000, time, zone, listeningHistorySong(old))
            val key = listeningHistorySong(old).key
            assertEquals(100, history.read(day, day).songs.size)
            assertFalse(history.read(day, day).songs.any { it.key == key })
            assertEquals("legacy", history.songMetadata(setOf(key)).getValue(key).name)
            AudioCache(context, dir, client).use { cache ->
                for (song in listOf(old, cloud)) {
                    val scopedKey = prefix(song, 1L) + "standard"
                    cache.rememberSource(scopedKey, source)
                    assertTrue(cache.cacheFullTrack(scopedKey, source))
                }
                val rows = cache.playlist(lookupListening = history::songMetadata) { prefix(it, 1L) }
                assertEquals(setOf(false, true), rows.map { it.song.neteaseCloud }.toSet())
                assertTrue(rows.all { it.complete && it.song.name == old.name && it.song.artists == old.artists })
                assertTrue(cache.playlist(lookupListening = history::songMetadata) { prefix(it, 2L) }.isEmpty())
            }
        } finally {
            history.close()
            history.awaitClosed()
            context.deleteDatabase("listening-history$suffix.db")
            dir.deleteRecursively()
        }
        Unit
    }

    @Test fun completePlaybackSurvivesRestartAndRespectsOwnerAndClear() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "playlist-test-${System.nanoTime()}")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ByteArray(4096).toResponseBody()).build()
        }.build()
        val track = Song(7, "test")
        val prefix = AudioCache.songKeyPrefix("test", 1L, track.id)
        val key = prefix + "standard"
        val source = AudioSource("https://cache.invalid/audio", "standard", 44100, 2, size = 4096L)
        try {
            AudioCache(context, dir, client).use { cache ->
                cache.rememberSource(key, source)
                cache.recordCachedPlay(key, track)
                assertTrue(cache.playlist { prefix }.isEmpty())
                val complete = cache.cacheFullTrack(key, source)
                assertTrue("bytes=${cache.bytes.value} source=${cache.cachedSource(key)}", complete)
                assertTrue(cache.playlist { prefix }.single().complete)
                assertEquals(listOf(track), cache.playlist { prefix }.map { it.song })
            }
            AudioCache(context, dir, client).use { cache ->
                assertEquals(listOf(track), cache.playlist { prefix }.map { it.song })
                assertTrue(cache.playlist { AudioCache.songKeyPrefix("test", 2L, it.id) }.isEmpty())
                cache.clear()
                cache.rememberSource(key, source)
                cache.preload(key, source, 1024)
                assertTrue(cache.bytes.value > 0)
                assertTrue(cache.playlist(queue = listOf(track)) { prefix }.isEmpty())
                assertFalse(cache.playlist(history = listOf(track)) { prefix }.single().complete)
                cache.recordCachedPlay(key, track)
                assertFalse(cache.playlist { prefix }.single().complete)
                assertTrue(cache.cacheFullTrack(key, source))
                assertTrue(cache.playlist { prefix }.single().complete)
                cache.clear()
                cache.rememberSource(key, source)
                assertTrue(cache.cacheFullTrack(key, source))
                assertTrue(cache.playlist { prefix }.isEmpty())
                assertEquals(track, cache.playlist(queue = listOf(track)) { prefix }.single().song)
                cache.clear()
                assertTrue(cache.playlist { prefix }.isEmpty())
            }
        } finally { dir.deleteRecursively() }
        Unit
    }
}
