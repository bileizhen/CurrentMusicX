package io.github.currencortex.music.core.media

import android.net.Uri
import io.github.currencortex.music.core.download.DownloadedSongRecord
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class AudioSourceResolverTest {
    private class FakeAudioCacheStore : AudioCacheStore {
        val sources = mutableMapOf<String, AudioSource>()
        val completeKeys = mutableSetOf<String>()
        val selections = mutableMapOf<String, String>()

        fun putComplete(key: String, source: AudioSource) {
            sources[key] = source.copy(url = "cache://audio/${key.removePrefix("cm-audio-v1:")}")
            completeKeys += key
        }

        override fun validateLocalUri(uri: Uri) = Unit

        override fun rememberedSourceKey(requestKey: String): String? = selections[requestKey]

        override fun completePreviewKey(requestKey: String): String? =
            completeKeys.firstOrNull { it.startsWith("$requestKey:preview:") && sources[it]?.preview == true }

        override fun rememberSelection(requestKey: String, sourceKey: String) {
            if (sourceKey == requestKey) selections.remove(requestKey) else selections[requestKey] = sourceKey
        }

        override fun rememberSource(key: String, source: AudioSource) {
            sources[key] = source.copy(url = "cache://audio/${key.removePrefix("cm-audio-v1:")}")
        }

        override fun completeSource(key: String): AudioSource? =
            if (key in completeKeys) sources[key] else null

        override fun completeSourcesForPrefix(songPrefix: String): List<Pair<String, AudioSource>> =
            completeKeys.asSequence()
                .filter { it.startsWith(songPrefix) }
                .mapNotNull { key -> sources[key]?.let { key to it } }
                .toList()
    }

    private val session = RequestSession("https://music.example.test", "token-1")
    private val song = Song(id = 471385043L, name = "暧昧", artists = "薛之谦")

    @Test
    fun `downloaded lossless song plays directly without network calls online and offline`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val networkCalls = AtomicInteger(0)
        val downloaded = DownloadedSongRecord(
            uri = "content://media/external/downloads/123",
            name = "暧昧 - 薛之谦 [471385043].flac",
            qualityLabel = "无损",
            format = "flac",
        ).toAudioSource()
        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { "server-source:main" },
            lookupDownload = { downloaded },
            load = { _, _, _ ->
                networkCalls.incrementAndGet()
                throw IOException("offline")
            },
        )

        val autoResult = resolver.resolve(AudioRequest(song.id, AudioQuality.AUTO, 7L, session, "server-source:main", song))
        assertEquals("content://media/external/downloads/123", autoResult.source.url)
        assertEquals("download", autoResult.source.source)
        assertEquals("lossless", autoResult.source.level)
        assertEquals("", autoResult.key)
        assertEquals(0, networkCalls.get())

        val mobileResult = resolver.resolve(AudioRequest(song.id, AudioQuality.EXHIGH, 7L, session, "server-source:main", song))
        assertEquals("content://media/external/downloads/123", mobileResult.source.url)
        assertEquals(0, networkCalls.get())

        // Requesting higher quality (Hi-Res) tries network online, and falls back to the downloaded lossless file when offline.
        val hiresOffline = resolver.resolve(AudioRequest(song.id, AudioQuality.HIRES, 7L, session, "server-source:main", song))
        assertEquals("content://media/external/downloads/123", hiresOffline.source.url)
        assertEquals(1, networkCalls.get())
    }

    @Test
    fun `wifi lossless cache is reused on mobile lower quality without eating cellular data`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val networkCalls = AtomicInteger(0)
        val wifiRequest = AudioRequest(song.id, AudioQuality.LOSSLESS, 7L, session, "server-source:main", song)
        cache.putComplete(
            wifiRequest.key,
            AudioSource("https://cdn.example/lossless.flac", "lossless", 44100, 2, "flac"),
        )

        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { "server-source:main" },
            isMeteredNetwork = { true },
            load = { _, _, _ ->
                networkCalls.incrementAndGet()
                AudioSource("https://cdn.example/exhigh.mp3", "exhigh", 44100, 2, "mp3")
            },
        )

        val mobileRequest = AudioRequest(song.id, AudioQuality.EXHIGH, 7L, session, "server-source:main", song)
        val resolved = resolver.resolve(mobileRequest)
        assertTrue(resolved.source.url.startsWith("cache://audio/"))
        assertEquals("lossless", resolved.source.level)
        assertEquals(wifiRequest.key, resolved.key)
        assertEquals(0, networkCalls.get())

        // Metered AUTO also reuses cached lossless instead of re-streaming over mobile data.
        val meteredAuto = resolver.resolve(AudioRequest(song.id, AudioQuality.AUTO, 7L, session, "server-source:main", song))
        assertTrue(meteredAuto.source.url.startsWith("cache://audio/"))
        assertEquals(0, networkCalls.get())
    }

    @Test
    fun `offline restart with different quality falls back to cached track and treats Network and Timeout ApiExceptions as unavailable`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val wifiRequest = AudioRequest(song.id, AudioQuality.LOSSLESS, 7L, session, "server-source:main", song)
        cache.putComplete(
            wifiRequest.key,
            AudioSource("https://cdn.example/lossless.flac", "lossless", 44100, 2, "flac"),
        )

        var errorToThrow: Exception = ApiException(ErrorKind.Network)
        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { "server-source:main" },
            load = { _, _, _ -> throw errorToThrow },
        )

        // Higher requested quality online fails with Network ApiException -> falls back to cached lossless offline.
        val hiresRequest = AudioRequest(song.id, AudioQuality.HIRES, 7L, session, "server-source:main", song)
        val firstOffline = resolver.resolve(hiresRequest)
        assertTrue(firstOffline.source.url.startsWith("cache://audio/"))
        assertEquals(wifiRequest.key, firstOffline.key)

        // Timeout ApiException must also trigger offline fallback and must NOT poison denied[].
        errorToThrow = ApiException(ErrorKind.Timeout)
        val secondOffline = resolver.resolve(hiresRequest)
        assertTrue(secondOffline.source.url.startsWith("cache://audio/"))

        // Unauthorized errors must still be rejected and never turned into offline cache playback.
        errorToThrow = ApiException(ErrorKind.Unauthorized)
        try {
            resolver.resolve(hiresRequest)
            fail("Unauthorized error must not succeed via offline cache")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.Unauthorized, error.kind)
        }
    }

    @Test
    fun `lx source keeps stable cache key across signed URL changes and reuses complete cache online`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val networkCalls = AtomicInteger(0)
        val lxProvider = "lx:plugin123"
        val request = AudioRequest(song.id, AudioQuality.LOSSLESS, 7L, session, lxProvider, song)

        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { lxProvider },
            load = { _, _, _ ->
                val attempt = networkCalls.incrementAndGet()
                AudioSource(
                    url = "https://cdn.example/signed?token=$attempt",
                    level = "lossless",
                    sampleRate = 44100,
                    channelCount = 2,
                    format = "flac",
                    source = "lx:plugin123",
                )
            },
        )

        val first = resolver.resolve(request)
        val secondRefreshed = resolver.resolve(request, refresh = true)
        assertEquals("Signed URL refresh for the same LX plugin must reuse the same cache key", first.key, secondRefreshed.key)
        assertEquals(2, networkCalls.get())

        // Simulate complete caching of that key.
        cache.completeKeys += first.key

        val third = resolver.resolve(request)
        assertTrue(third.source.url.startsWith("cache://audio/"))
        assertEquals(first.key, third.key)
        assertEquals("Complete LX cache must be reused directly without network calls", 2, networkCalls.get())
    }

    @Test
    fun `resolveOfflineFallback prefers readable download over cache and returns cache when no download exists`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val request = AudioRequest(song.id, AudioQuality.STANDARD, 7L, session, "server-source:main", song)
        val wifiKey = AudioRequest(song.id, AudioQuality.LOSSLESS, 7L, session, "server-source:main", song).key
        cache.putComplete(wifiKey, AudioSource("https://cdn.example/lossless.flac", "lossless", 44100, 2, "flac"))

        var downloaded: AudioSource? = DownloadedSongRecord(
            uri = "content://media/external/downloads/999",
            name = "暧昧 - 薛之谦 [471385043].flac",
            qualityLabel = "无损",
        ).toAudioSource()

        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { "server-source:main" },
            lookupDownload = { downloaded },
            load = { _, _, _ -> throw AssertionError("Offline fallback must never call network") },
        )

        val withDownload = resolver.resolveOfflineFallback(request)
        assertEquals("content://media/external/downloads/999", withDownload?.source?.url)

        downloaded = null
        val withCacheOnly = resolver.resolveOfflineFallback(request)
        assertNotNull(withCacheOnly)
        assertTrue(withCacheOnly!!.source.url.startsWith("cache://audio/"))
        assertEquals(wifiKey, withCacheOnly.key)
    }

    @Test
    fun `audio stream info flags download and cache origins accurately`() {
        val downloadInfo = AudioStreamInfo.from(
            DownloadedSongRecord(
                uri = "content://media/external/downloads/1",
                name = "暧昧 - 薛之谦 [471385043].flac",
                qualityLabel = "无损",
            ).toAudioSource(),
        )
        assertTrue(downloadInfo.fromDownload)
        assertFalse(downloadInfo.fromCache)
        assertEquals("无损", downloadInfo.label)
        assertNull(downloadInfo.resolveTimeMs)

        val cacheInfo = AudioStreamInfo.from(
            AudioSource(
                url = "cache://audio/test",
                level = "lossless",
                sampleRate = 44100,
                channelCount = 2,
                format = "flac",
                resolveTimeMs = 123L,
            ),
        )
        assertFalse(cacheInfo.fromDownload)
        assertTrue(cacheInfo.fromCache)
        assertNull(cacheInfo.resolveTimeMs)
    }
}
