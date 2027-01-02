package io.github.currencortex.music.core.media

import android.net.Uri
import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.core.alt.BiliMediaApi
import io.github.currencortex.music.core.alt.BiliPlayback
import io.github.currencortex.music.core.alt.BiliSessionStore
import io.github.currencortex.music.core.download.DownloadedSongRecord
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.validateBilibiliAudioRequest
import io.github.currencortex.music.trackUsesDetachedServerSource
import io.github.currencortex.music.validateQqAudioRequest
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioSourceAccess
import io.github.currencortex.music.data.song.ServerAudioSource
import io.github.currencortex.music.data.song.ServerAudioSourceOwner
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.EmbyTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NavidromeTrackRef
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Test fun sameSongPressReusesActiveWarmup() = runBlocking {
        val warmup = PressWarmup(this)
        val started = CompletableDeferred<Unit>()
        val first = warmup.start(song.id) { started.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        withTimeout(3000) { started.await() }
        val second = warmup.start(song.id) { error("same song must reuse active warmup") }
        second.cancelAndJoin()
        assertTrue(first.isActive)
        first.cancelAndJoin()
    }

    @Test fun laterPressDoesNotCancelForegroundLookup() = runBlocking {
        val first = AudioRequest(song.id, AudioQuality.AUTO, 7L, session)
        val second = first.copy(songId = song.id + 1)
        val started = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }) { id, _, _ ->
            calls.incrementAndGet()
            if (id == first.songId) {
                started.complete(Unit)
                kotlinx.coroutines.delay(5_000)
            }
            AudioSource("https://example.invalid/" + id, "standard", 0, 0)
        }
        val warmup = PressWarmup(this)
        val foreground = warmup.start(first.songId) { resolver.warm(first) }
        withTimeout(3000) { started.await() }
        val later = warmup.start(second.songId) { resolver.warm(second) }
        foreground.join()
        later.join()
        assertFalse(foreground.isCancelled)
        assertEquals("https://example.invalid/" + first.songId, resolver.resolve(first).source.url)
        assertEquals(2, calls.get())
    }

    @Test fun switchingSongCancelsOnlyUnusedPressLookup() = runBlocking {
        val first = AudioRequest(song.id, AudioQuality.AUTO, 7L, session)
        val started = CompletableDeferred<Unit>()
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }) { id, _, _ ->
            started.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        val warmup = PressWarmup(this)
        val old = warmup.start(first.songId) { resolver.warm(first) }
        withTimeout(3000) { started.await() }
        warmup.cancelExcept(first.songId + 1)
        withTimeout(3000) { old.join() }
        assertTrue(old.isCancelled)
    }

    @Test fun foregroundKeepsSlowPressLookupBeyondFourSeconds() = runBlocking {
        val request = AudioRequest(song.id, AudioQuality.AUTO, 7L, session)
        val started = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }) { _, _, _ ->
            if (calls.incrementAndGet() == 1) {
                started.complete(Unit)
                kotlinx.coroutines.delay(5_000)
            }
            AudioSource("https://example.invalid/slow", "standard", 0, 0)
        }
        val press = PressWarmup(this).start(request.songId) { resolver.warm(request) }
        withTimeout(10_000) {
            started.await()
            assertTrue(resolver.resolve(request).source.url.endsWith("/slow"))
            press.join()
        }
        assertFalse(press.isCancelled)
        assertEquals(1, calls.get())
    }

    @Test fun foregroundJoinsWarmLookupAndRechecksExpiry() = runBlocking {
        val request = AudioRequest(song.id, AudioQuality.AUTO, 7L, session, song = song)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        var time = 0L
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }, now = { time }) { _, _, _ ->
            val n = calls.incrementAndGet()
            started.complete(Unit)
            release.await()
            AudioSource("https://example.invalid/$n", "standard", 0, 0, validForSeconds = 10)
        }
        val warm = async { resolver.warm(request) }
        withTimeout(3000) { started.await() }
        val play = async { resolver.resolve(request) }
        try {
            kotlinx.coroutines.yield()
            assertFalse(play.isCompleted)
        } finally { release.complete(Unit) }
        assertEquals(warm.await().source, play.await().source)
        assertEquals(1, calls.get())
        time = 10_000_000_000L
        assertTrue(resolver.resolve(request).source.url.endsWith("/2"))
    }

    @Test fun slowWarmLookupDoesNotBlockAnotherTrackInSameOldLockBucket() = runBlocking {
        val first = AudioRequest(song.id, AudioQuality.AUTO, 7L, session)
        val other = (1L..1000L).map { first.copy(songId = it) }
            .first { (it.key.hashCode() and 7) == (first.key.hashCode() and 7) }
        val started = CompletableDeferred<Unit>()
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }) { id, _, _ ->
            if (id == first.songId) {
                started.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
            AudioSource("https://example.invalid/$id", "standard", 0, 0)
        }
        val warm = async { resolver.warm(first) }
        try {
            withTimeout(3000) { started.await() }
            val played = withTimeout(3000) { resolver.resolve(other) }
            assertTrue(played.source.url.endsWith("/${other.songId}"))
        } finally { warm.cancelAndJoin() }
    }

    @Test fun speculativeFailureDoesNotDenyLaterPlay() = runBlocking {
        val request = AudioRequest(song.id, AudioQuality.AUTO, 7L, session)
        val calls = AtomicInteger()
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }) { _, _, _ ->
            if (calls.incrementAndGet() == 1) throw ApiException(ErrorKind.Forbidden)
            AudioSource("https://example.invalid/retry", "standard", 0, 0)
        }
        assertTrue(runCatching { resolver.warm(request) }.exceptionOrNull() is ApiException)
        assertTrue(resolver.resolve(request).source.url.endsWith("/retry"))
        assertEquals(2, calls.get())
    }

    @Test fun failedPreloadRenewalDoesNotDenyForegroundRetry() = kotlinx.coroutines.test.runTest {
        val request = AudioRequest(song.id, AudioQuality.AUTO, 7L, session)
        val calls = AtomicInteger()
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }) { _, _, _ ->
            when (calls.incrementAndGet()) {
                1 -> throw IOException("temporary failure")
                2 -> throw ApiException(ErrorKind.Forbidden)
                else -> AudioSource("https://example.invalid/retry", "standard", 0, 0)
            }
        }
        NextAudioPreloader(
            resolve = { refresh -> resolver.warm(request, refresh) },
            preload = { false },
        ).run()
        assertEquals(2, calls.get())
        assertTrue(resolver.resolve(request).source.url.endsWith("/retry"))
        assertEquals(3, calls.get())
    }

    @Test fun openingBytesWaitForBufferAndStopWhenItRunsLow() {
        val budget = AudioPreloadBudget()
        assertFalse(budget.allow("a", 0, 1_000, 60_000))
        assertTrue(budget.allow("a", 0, 20_000, 60_000))
        assertTrue(budget.allow("a", 10_000, 20_000, 60_000))
        assertFalse(budget.allow("a", 13_000, 20_000, 60_000))
        assertTrue(budget.allow("a", 58_000, 60_000, 60_000))
        assertFalse(budget.allow("b", 0, 10_000, 60_000))
    }

    @Test fun completeCachePlaybackNeverLoadsNetworkOrPreviewAfterEviction() = runBlocking {
        val cache = FakeAudioCacheStore()
        val request = AudioRequest(song.id, AudioQuality.AUTO, 7L, session, song = song)
        val standard = request.copy(quality = AudioQuality.STANDARD)
        val preview = request.copy(quality = AudioQuality.LOSSLESS)
        val wrongOwner = standard.copy(accountId = 8L)
        val source = AudioSource("https://example.invalid/audio", "standard", 44100, 2)
        cache.putComplete(standard.key, source)
        cache.putComplete(preview.key + ":preview:test", source.copy(level = "lossless", preview = true))
        cache.putComplete(wrongOwner.key, source.copy(level = "lossless"))
        var remoteLoads = 0
        val resolver = AudioSourceResolver(cache, { session }, lookupDownload = {
            fail("Complete cache playback must not substitute downloads")
            null
        }) { _, _, _ ->
            remoteLoads++
            error("Complete cache playback must not resolve a stream")
        }
        val resolved = resolver.resolveCompleteCache(request, AudioQuality.LOSSLESS)
        assertEquals(standard.key, resolved.key)
        assertTrue(resolved.source.url.startsWith("cache://audio/"))
        cache.completeKeys.remove(standard.key)
        try {
            resolver.resolveCompleteCache(request, AudioQuality.LOSSLESS)
            fail("Expected the missing complete cache to fail closed")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.NotFound, error.kind)
        }
        assertEquals(0, remoteLoads)
        Unit
    }

    @Test fun completeCacheSpatialFallbackUsesOnlyNonSpatialRenditions() = runBlocking {
        val cache = FakeAudioCacheStore()
        val request = AudioRequest(song.id, AudioQuality.AUTO, 7L, session, song = song)
        val sky = request.copy(quality = AudioQuality.SKY)
        val master = request.copy(quality = AudioQuality.JYMASTER)
        val standard = request.copy(quality = AudioQuality.STANDARD)
        val source = AudioSource("https://example.invalid/audio", "standard", 44100, 2)
        for (rendition in listOf(sky, master, standard,
            request.copy(quality = AudioQuality.DOLBY), request.copy(quality = AudioQuality.VIVID))) {
            cache.putComplete(rendition.key, source.copy(level = rendition.quality.value))
        }
        var remoteLoads = 0
        val resolver = AudioSourceResolver(cache, { session }) { _, _, _ ->
            remoteLoads++
            error("Complete cache playback must not resolve a stream")
        }
        assertEquals(sky.key, resolver.resolveCompleteCache(request, AudioQuality.SKY).key)
        assertEquals(master.key, resolver.resolveCompleteCache(request, AudioQuality.JYMASTER,
            excludeSpatial = true).key)
        cache.completeKeys.remove(master.key)
        // Even if the previous preference is retained, a failed spatial stream cannot win.
        assertEquals(standard.key, resolver.resolveCompleteCache(request, AudioQuality.SKY,
            excludeSpatial = true).key)
        cache.completeKeys.remove(standard.key)
        try {
            resolver.resolveCompleteCache(request, AudioQuality.JYMASTER, excludeSpatial = true)
            fail("Expected cache-only retry to fail when only spatial data remains")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.NotFound, error.kind)
        }
        assertEquals(0, remoteLoads)
        Unit
    }

    @Test fun bilibiliRetryAfterDisconnectUsesSameRequestWithoutForcedRefresh() = runBlocking {
        var online = false
        val api = BiliMediaApi { _, _, _ ->
            if (!online) throw IOException("offline")
            """{"code":0,"data":{"dash":{"audio":[{"baseUrl":"https://cdn.example/audio"}]}}}"""
        }
        val request = AudioRequest(song.id, AudioQuality.STANDARD, 7L, session, "bilibili",
            song.copy(musicSource = MusicSource.BILIBILI))
        val resolver = AudioSourceResolver(FakeAudioCacheStore(), { session }, currentProvider = { "bilibili" }) { _, _, _ ->
            val resolved = BiliPlayback.resolveAudio("BV", "2", "", api) { _, _ -> 206 }
            AudioSource(requireNotNull(resolved.url), "standard", 44100, 2)
        }
        try {
            resolver.resolve(request)
            fail("Expected an offline error")
        } catch (e: ApiException) {
            assertEquals(ErrorKind.Network, e.kind)
        }
        online = true
        assertEquals("https://cdn.example/audio", resolver.resolve(request).source.url)
    }

    @Test fun bilibiliAutoSkipsCachedDolbyWhenDeviceDoesNotSupportDolby() = runBlocking {
        val cache = FakeAudioCacheStore()
        val biliSong = song.copy(musicSource = MusicSource.BILIBILI)
        val provider = "bilibili:42:account:42:hash:vip"
        val dolbyReq = AudioRequest(biliSong.id, AudioQuality.AUTO, 42L, session, provider, biliSong, supportsDolby = true)
        val dolbySource = AudioSource("https://cdn.bilivideo.com/dolby.m4s", AudioQuality.DOLBY.value, 0, 0,
            format = "atmos", source = "bilibili", trackIdentity = "dolby-id")
        val dolbyKey = sourceCacheKey(dolbyReq.key, dolbySource)
        cache.putComplete(dolbyKey, dolbySource)
        cache.rememberSelection(dolbyReq.key, dolbyKey)

        val resolver = AudioSourceResolver(cache, { session }, currentProvider = { provider }) { _, _, _ ->
            AudioSource("https://cdn.bilivideo.com/hires.m4s", AudioQuality.HIRES.value, 0, 0,
                format = "flac", source = "bilibili", trackIdentity = "hires-id")
        }

        val noDolbyReq = AudioRequest(biliSong.id, AudioQuality.AUTO, 42L, session, provider, biliSong, supportsDolby = false)
        assertNull(resolver.resolveOfflineFallback(noDolbyReq))
        val resolved = resolver.resolve(noDolbyReq)
        assertEquals(AudioQuality.HIRES.value, resolved.source.level)
        assertEquals("flac", resolved.source.format)
    }

    @Test fun bilibiliStaleDegradedFallbackCacheRevalidatesOnlineAndUpgradesToHiRes() = runBlocking {
        val cache = FakeAudioCacheStore()
        val biliSong = song.copy(musicSource = MusicSource.BILIBILI)
        val provider = "bilibili:42:account:42:hash:vip"
        val hiresReq = AudioRequest(biliSong.id, AudioQuality.HIRES, 42L, session, provider, biliSong)
        val degraded = AudioSource("https://mcdn.bilivideo.cn/132k.m4s", AudioQuality.HIGHER.value, 0, 0,
            format = "aac", source = "bilibili", requestedLevel = AudioQuality.HIRES.value, trackIdentity = "132k-id")
        val degradedKey = sourceCacheKey(hiresReq.key, degraded)
        cache.putComplete(degradedKey, degraded)
        cache.rememberSelection(hiresReq.key, degradedKey)

        // Offline playback still uses the cached degraded fallback.
        val offlineResolver = AudioSourceResolver(cache, { session }, currentProvider = { provider }) { _, _, _ ->
            throw IOException("offline")
        }
        assertEquals(AudioQuality.HIGHER.value, offlineResolver.resolve(hiresReq).source.level)

        // Online playback must not stay stuck on a cached degraded fallback when Hi-Res is requested.
        val networkCalls = AtomicInteger(0)
        val onlineResolver = AudioSourceResolver(cache, { session }, currentProvider = { provider }) { _, _, _ ->
            networkCalls.incrementAndGet()
            AudioSource("https://upos-sz-mirrorcoso1.bilivideo.com/hires.m4s", AudioQuality.HIRES.value, 0, 0,
                format = "flac", source = "bilibili", requestedLevel = AudioQuality.HIRES.value, trackIdentity = "hires-id")
        }
        val upgraded = onlineResolver.resolve(hiresReq)
        assertEquals(AudioQuality.HIRES.value, upgraded.source.level)
        assertEquals("flac", upgraded.source.format)
        assertEquals(1, networkCalls.get())

        // Once the matching Hi-Res track is cached completely, online playback reuses it without network calls.
        cache.putComplete(upgraded.key, upgraded.source)
        val freshResolver = AudioSourceResolver(cache, { session }, currentProvider = { provider }) { _, _, _ ->
            error("unexpected network call when exact Hi-Res cache is complete")
        }
        val cachedHiRes = freshResolver.resolve(hiresReq)
        assertEquals(AudioQuality.HIRES.value, cachedHiRes.source.level)
        assertEquals("flac", cachedHiRes.source.format)

        // AUTO mode also revalidates a cached 132K fallback online and upgrades to Hi-Res.
        val autoReq = AudioRequest(biliSong.id, AudioQuality.AUTO, 42L, session, provider, biliSong, supportsDolby = false)
        val autoDegradedKey = sourceCacheKey(autoReq.key, degraded)
        cache.putComplete(autoDegradedKey, degraded)
        cache.rememberSelection(autoReq.key, autoDegradedKey)
        val autoNetworkCalls = AtomicInteger(0)
        val autoResolver = AudioSourceResolver(cache, { session }, currentProvider = { provider }) { _, _, _ ->
            autoNetworkCalls.incrementAndGet()
            AudioSource("https://upos-sz-mirrorcoso1.bilivideo.com/hires.m4s", AudioQuality.HIRES.value, 0, 0,
                format = "flac", source = "bilibili", requestedLevel = AudioQuality.AUTO.value, trackIdentity = "hires-id")
        }
        val autoUpgraded = autoResolver.resolve(autoReq)
        assertEquals(AudioQuality.HIRES.value, autoUpgraded.source.level)
        assertEquals(1, autoNetworkCalls.get())
    }

    @Test fun bilibiliMetadataSyncDoesNotInvalidateInFlightAudioResolution() = runBlocking {
        val storage = object : TokenStore {
            var value: String? = null
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        val biliSession = BiliSessionStore(storage)
        val initial = BiliAuth.Profile("User", "", 5, 42L)
        assertTrue(biliSession.login(0, mapOf("SESSDATA" to "sess-1", "bili_jct" to "csrf-1"), initial))
        val biliSong = song.copy(musicSource = MusicSource.BILIBILI)

        fun buildRequest() = AudioRequest(
            biliSong.id,
            AudioQuality.AUTO,
            biliSession.profile?.mid ?: 0L,
            RequestSession("https://api.bilibili.com/", null, biliSession.revision.value),
            "bilibili:${biliSession.profile?.mid ?: 0L}:${biliSession.audioIdentity}",
            biliSong,
        )

        // Metadata-only refresh (coins/exp/synced) while resolving must not reject the resolved audio.
        val metadataResolver = AudioSourceResolver(
            FakeAudioCacheStore(),
            { RequestSession("https://api.bilibili.com/", null, biliSession.revision.value) },
            validateRequest = { req -> validateBilibiliAudioRequest(req, biliSession) },
        ) { _, _, _ ->
            assertTrue(biliSession.refreshProfile(biliSession.revision.value, initial.copy(coins = 88.0, currentExp = 12000, synced = true)))
            AudioSource("https://cdn.bilivideo.com/192k.m4s", AudioQuality.EXHIGH.value, 0, 0, format = "aac", source = "bilibili")
        }
        val resolved = metadataResolver.resolve(buildRequest())
        assertEquals("https://cdn.bilivideo.com/192k.m4s", resolved.source.url)

        // VIP tier upgrade changes audioIdentity and surfaces AudioSourceChanged so playback reloads cleanly.
        val vipResolver = AudioSourceResolver(
            FakeAudioCacheStore(),
            { RequestSession("https://api.bilibili.com/", null, biliSession.revision.value) },
            validateRequest = { req -> validateBilibiliAudioRequest(req, biliSession) },
        ) { _, _, _ ->
            assertTrue(biliSession.refreshProfile(biliSession.revision.value, initial.copy(vipStatus = 1, vipType = 2, synced = true)))
            AudioSource("https://cdn.bilivideo.com/192k.m4s", AudioQuality.EXHIGH.value, 0, 0, format = "aac", source = "bilibili")
        }
        try {
            vipResolver.resolve(buildRequest())
            fail("Expected AudioSourceChanged when VIP entitlement changes mid-resolution")
        } catch (e: ApiException) {
            assertEquals(ErrorKind.AudioSourceChanged, e.kind)
        }

        // Logout still fails the in-flight request with Unauthorized.
        val logoutResolver = AudioSourceResolver(
            FakeAudioCacheStore(),
            { RequestSession("https://api.bilibili.com/", null, biliSession.revision.value) },
            validateRequest = { req -> validateBilibiliAudioRequest(req, biliSession) },
        ) { _, _, _ ->
            biliSession.clear()
            AudioSource("https://cdn.bilivideo.com/hires.m4s", AudioQuality.HIRES.value, 0, 0, format = "flac", source = "bilibili")
        }
        try {
            logoutResolver.resolve(buildRequest())
            fail("Expected Unauthorized after logout")
        } catch (e: ApiException) {
            assertEquals(ErrorKind.Unauthorized, e.kind)
        }
    }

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

    @Test
    fun `offline fallback rejects unsupported spatial renditions and selects compatible cached entry`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val dolbyRequest = AudioRequest(
            song.id, AudioQuality.AUTO, 7L, session, "server-source:main", song,
            supportsDolby = true,
        )
        cache.putComplete(
            dolbyRequest.key,
            AudioSource("https://cdn.example/dolby.m4a", AudioQuality.DOLBY.value, 48000, 6, "m4a"),
        )

        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { "server-source:main" },
            load = { _, _, _ -> throw IOException("offline") },
        )

        // When supportsDolby is false and only Dolby is cached, offline fallback must reject it.
        val noDolbyAuto = AudioRequest(
            song.id, AudioQuality.AUTO, 7L, session, "server-source:main", song,
            supportsDolby = false,
        )
        assertNull(resolver.resolveOfflineFallback(noDolbyAuto))
        try {
            resolver.resolve(noDolbyAuto)
            fail("Unsupported Dolby cache must not be returned when supportsDolby is false")
        } catch (_: IOException) {
        }

        val noDolbyLossless = AudioRequest(
            song.id, AudioQuality.LOSSLESS, 7L, session, "server-source:main", song,
            supportsDolby = false,
        )
        assertNull(resolver.resolveOfflineFallback(noDolbyLossless))

        // Adding a compatible stereo cached entry allows offline fallback to pick it cleanly.
        val exhighKey = AudioRequest(song.id, AudioQuality.EXHIGH, 7L, session, "server-source:main", song).key
        cache.putComplete(exhighKey, AudioSource("https://cdn.example/exhigh.mp3", AudioQuality.EXHIGH.value, 44100, 2, "mp3"))
        val fallback = resolver.resolve(noDolbyLossless)
        assertEquals(AudioQuality.EXHIGH.value, fallback.source.level)
        assertEquals(exhighKey, fallback.key)
    }

    @Test
    fun `navidrome and emby original-quality downloads are reused even when explicit quality is selected`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val networkCalls = AtomicInteger(0)
        val navSong = Song(
            id = 1001L,
            name = "Private Track",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef("nd-1", "nav-id-1", "flac"),
        )
        val navDownload = DownloadedSongRecord(
            uri = "content://media/external/downloads/501",
            name = "Private Track [1001].flac",
            qualityLabel = "Navidrome 原音质",
            level = "Navidrome 原音质",
            format = "flac",
        ).toAudioSource()
        val navSession = RequestSession("https://nav.example.test", "tok")
        val navResolver = AudioSourceResolver(
            cache = cache,
            currentSession = { navSession },
            currentProvider = { "navidrome:nav-id-1" },
            validateRequest = { true },
            lookupDownload = { navDownload },
            load = { _, _, _ ->
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be called when Navidrome original download exists")
            },
        )
        val navResolved = navResolver.resolve(
            AudioRequest(navSong.id, AudioQuality.HIRES, 0L, navSession, "navidrome:nav-id-1", navSong),
        )
        assertEquals("content://media/external/downloads/501", navResolved.source.url)
        assertEquals(0, networkCalls.get())

        val embySong = Song(
            id = 2002L,
            name = "Emby Track",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef("emby-1", "emby-id-1", format = "mp3"),
        )
        val embyDownload = DownloadedSongRecord(
            uri = "content://media/external/downloads/502",
            name = "Emby Track [2002].mp3",
            qualityLabel = "Emby 原音质",
            level = "Emby 原音质",
            format = "mp3",
        ).toAudioSource()
        val embySession = RequestSession("https://emby.example.test", "tok")
        val embyResolver = AudioSourceResolver(
            cache = cache,
            currentSession = { embySession },
            currentProvider = { "emby:emby-id-1" },
            validateRequest = { true },
            lookupDownload = { embyDownload },
            load = { _, _, _ ->
                networkCalls.incrementAndGet()
                throw AssertionError("Network must not be called when Emby original download exists")
            },
        )
        val embyResolved = embyResolver.resolve(
            AudioRequest(embySong.id, AudioQuality.LOSSLESS, 0L, embySession, "emby:emby-id-1", embySong),
        )
        assertEquals("content://media/external/downloads/502", embyResolved.source.url)
        assertEquals(0, networkCalls.get())
    }

    @Test
    fun `netease preview audio is never reused as a full cached track`() = runBlocking {
        val cache = FakeAudioCacheStore()
        val req = AudioRequest(song.id, AudioQuality.AUTO, 7L, session, "netease", song)
        val preview = AudioSource(
            url = "https://m701.music.126.net/trial.mp3",
            level = AudioQuality.STANDARD.value,
            sampleRate = 44100,
            channelCount = 2,
            format = "mp3",
            durationMs = 30040L,
            preview = true,
            clipStartMs = 0L,
        )
        val previewKey = sourceCacheKey(req.key, preview)
        cache.putComplete(previewKey, preview)
        cache.rememberSelection(req.key, previewKey)

        val resolver = AudioSourceResolver(cache, { session }, currentProvider = { "netease" }) { _, _, _ ->
            AudioSource(
                url = "https://m801.music.126.net/full.flac",
                level = AudioQuality.JYMASTER.value,
                sampleRate = 48000,
                channelCount = 2,
                format = "flac",
                durationMs = 215000L,
                preview = false,
            )
        }
        assertNull(resolver.resolveOfflineFallback(req))
        val resolved = resolver.resolve(req)
        assertFalse(resolved.source.preview)
        assertEquals("https://m801.music.126.net/full.flac", resolved.source.url)
        assertEquals(AudioQuality.JYMASTER.value, resolved.source.level)
    }

    @Test
    fun `qq server audio source validation checks project session and active source`() {
        val qqSong = song.copy(musicSource = MusicSource.QQ_MUSIC)
        val owner = ServerAudioSourceOwner(session.server, 7L)
        val qqServer = ServerAudioSource("currentmusic-engine", "流声引擎", listOf("qqmusic"))
        val otherServer = ServerAudioSource("other-engine", "其他音源", listOf("qqmusic"))
        val neteaseOnlyServer = ServerAudioSource("ncm-engine", "网易音源", listOf("netease"))
        val serverAccess = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = qqServer,
            serverSourceOwner = owner,
        )
        val usesServer: (AudioSourceAccess) -> Boolean = { access ->
            access.provider == AudioProvider.SERVER &&
                access.serverSource?.let { it.supportsQqmusic() || it.supportsYtmusic() } == true
        }
        val personalSession = RequestSession("https://y.qq.com/", "qq-cookie")
        var qqSessionCalls = 0
        val serverRequest = AudioRequest(
            qqSong.id,
            AudioQuality.QQ_MASTER,
            7L,
            session,
            "qqmusic:${serverAccess.identity}",
            qqSong,
        )

        assertTrue(
            validateQqAudioRequest(
                request = serverRequest,
                projectSession = session,
                accountId = 7L,
                access = serverAccess,
                usesServerForQq = usesServer,
                qqMusicSession = { qqSessionCalls++; personalSession },
                qqAccountIdentity = { "qq:10001" },
                resolveIdentity = { id, access -> if (usesServer(access)) "qqmusic:${access.identity}" else id },
            )
        )
        assertEquals(0, qqSessionCalls)

        assertFalse(
            validateQqAudioRequest(
                request = serverRequest,
                projectSession = RequestSession(session.server, "other-token"),
                accountId = 7L,
                access = serverAccess,
                usesServerForQq = usesServer,
                qqMusicSession = { personalSession },
                qqAccountIdentity = { "qq:10001" },
                resolveIdentity = { id, access -> if (usesServer(access)) "qqmusic:${access.identity}" else id },
            )
        )
        assertFalse(
            validateQqAudioRequest(
                request = serverRequest,
                projectSession = session,
                accountId = 8L,
                access = serverAccess,
                usesServerForQq = usesServer,
                qqMusicSession = { personalSession },
                qqAccountIdentity = { "qq:10001" },
                resolveIdentity = { id, access -> if (usesServer(access)) "qqmusic:${access.identity}" else id },
            )
        )

        for (changedAccess in listOf(
            AudioSourceAccess(provider = AudioProvider.SERVER, serverSource = otherServer, serverSourceOwner = owner),
            AudioSourceAccess(provider = AudioProvider.SERVER, serverSource = neteaseOnlyServer, serverSourceOwner = owner),
            AudioSourceAccess(provider = AudioProvider.NETEASE),
        )) {
            try {
                validateQqAudioRequest(
                    request = serverRequest,
                    projectSession = session,
                    accountId = 7L,
                    access = changedAccess,
                    usesServerForQq = usesServer,
                    qqMusicSession = { personalSession },
                    qqAccountIdentity = { "qq:10001" },
                    resolveIdentity = { id, access -> if (usesServer(access)) "qqmusic:${access.identity}" else id },
                )
                fail("Expected AudioSourceChanged for access=$changedAccess")
            } catch (e: ApiException) {
                assertEquals(ErrorKind.AudioSourceChanged, e.kind)
            }
        }
    }

    @Test
    fun `qq server quality aliases participate in ranking matching and cache selection`() = runBlocking {
        assertEquals("qq_dts_x", canonicalAudioQualityLevel("dtsx"))
        assertEquals("qq_master", canonicalAudioQualityLevel("master"))
        assertEquals("qq_studio", canonicalAudioQualityLevel("atmos2"))
        assertEquals("qq_surround", canonicalAudioQualityLevel("atmos"))
        assertEquals("exhigh", canonicalAudioQualityLevel("ogg320"))
        assertEquals("higher", canonicalAudioQualityLevel("ogg192"))
        assertEquals("standard", canonicalAudioQualityLevel("m4a"))

        assertEquals(AudioQuality.QQ_DTS_X, AudioQuality.from("dtsx"))
        assertEquals(AudioQuality.QQ_MASTER, AudioQuality.from("master"))
        assertEquals(AudioQuality.QQ_STUDIO, AudioQuality.from("atmos2"))
        assertEquals(AudioQuality.QQ_SURROUND, AudioQuality.from("atmos"))
        assertEquals(AudioQuality.EXHIGH, AudioQuality.from("ogg320"))
        assertEquals(AudioQuality.HIGHER, AudioQuality.from("ogg192"))
        assertEquals(AudioQuality.STANDARD, AudioQuality.from("m4a"))

        assertTrue(audioQualityRank("master") > audioQualityRank("lossless"))
        assertTrue(audioQualityRank("atmos2") > audioQualityRank("hires"))
        assertTrue(audioQualityRank("ogg320") == audioQualityRank("exhigh"))
        assertTrue(audioQualityRank("ogg192") == audioQualityRank("higher"))
        assertTrue(audioQualityRank("m4a") == audioQualityRank("standard"))
        assertTrue(isSpatialAudioLevel("dtsx"))
        assertTrue(isSpatialAudioLevel("atmos"))

        val masterDownload = AudioSource("content://dl/master.flac", "master", 96000, 2, "flac", source = "download")
        val atmosDownload = AudioSource("content://dl/atmos.flac", "atmos", 48000, 6, "flac", source = "download")
        val ogg320Download = AudioSource("content://dl/320.ogg", "ogg320", 48000, 2, "ogg", source = "download")
        assertTrue(downloadSatisfiesRequest(masterDownload, AudioQuality.QQ_MASTER))
        assertTrue(downloadSatisfiesRequest(masterDownload, AudioQuality.LOSSLESS))
        assertTrue(downloadSatisfiesRequest(atmosDownload, AudioQuality.QQ_SURROUND))
        assertFalse(downloadSatisfiesRequest(atmosDownload, AudioQuality.LOSSLESS))
        assertTrue(downloadSatisfiesRequest(ogg320Download, AudioQuality.EXHIGH))
        assertTrue(cachedSatisfiesOnlineRequest(masterDownload.copy(source = "currentmusic-engine:qqmusic"), AudioQuality.QQ_MASTER))

        val cache = FakeAudioCacheStore()
        val qqSong = song.copy(musicSource = MusicSource.QQ_MUSIC)
        val provider = "qqmusic:server-source:currentmusic-engine"
        val stdReq = AudioRequest(qqSong.id, AudioQuality.STANDARD, 7L, session, provider, qqSong)
        val masterReq = AudioRequest(qqSong.id, AudioQuality.QQ_MASTER, 7L, session, provider, qqSong)
        cache.putComplete(stdReq.key, AudioSource("https://cdn.example/std.m4a", "m4a", 44100, 2, "m4a"))
        cache.putComplete(masterReq.key, AudioSource("https://cdn.example/master.flac", "master", 96000, 2, "flac"))

        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { provider },
            load = { _, _, _ -> throw IOException("offline") },
        )
        val offline = resolver.resolveOfflineFallback(AudioRequest(qqSong.id, AudioQuality.LOSSLESS, 7L, session, provider, qqSong))
        assertNotNull(offline)
        assertEquals("master", offline!!.source.level)
    }

    @Test
    fun `trackUsesDetachedServerSource covers qqmusic netease and kugou server tracks`() {
        val owner = ServerAudioSourceOwner(session.server, 7L)
        val qqOnly = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = ServerAudioSource("qq-engine", "QQ 音源", listOf("qqmusic")),
            serverSourceOwner = owner,
        )
        val ytOnly = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = ServerAudioSource("yt-engine", "YT 音源", listOf("ytmusic")),
            serverSourceOwner = owner,
        )
        val neteaseOnly = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = ServerAudioSource("ncm-engine", "网易音源", listOf("netease")),
            serverSourceOwner = owner,
        )
        val qqSong = song.copy(musicSource = MusicSource.QQ_MUSIC)
        val kugouSong = song.copy(musicSource = MusicSource.KUGOU)
        val neteaseCloudSong = song.copy(musicSource = MusicSource.NETEASE, neteaseCloud = true)
        val videoSong = qqSong.copy(video = true)

        assertTrue(trackUsesDetachedServerSource(qqSong, qqOnly))
        assertTrue(trackUsesDetachedServerSource(qqSong, ytOnly))
        assertFalse(trackUsesDetachedServerSource(qqSong, neteaseOnly))
        assertFalse(trackUsesDetachedServerSource(qqSong, AudioSourceAccess(AudioProvider.NETEASE)))
        assertFalse(trackUsesDetachedServerSource(qqSong, null))

        assertTrue(trackUsesDetachedServerSource(song, qqOnly))
        assertTrue(trackUsesDetachedServerSource(kugouSong, qqOnly))
        assertFalse(trackUsesDetachedServerSource(neteaseCloudSong, qqOnly))
        assertFalse(trackUsesDetachedServerSource(videoSong, qqOnly))
        assertFalse(trackUsesDetachedServerSource(null, qqOnly))
    }

    @Test
    fun `dtsx auto preference checks decoder gates cache key and filters unsupported cache`() = runBlocking {
        assertTrue(canPreferDtsX(PlayerMode.LOCAL, io.github.currencortex.music.data.settings.AudioOutputMode.AUDIO_TRACK) { true })
        assertFalse(canPreferDtsX(PlayerMode.LOCAL, io.github.currencortex.music.data.settings.AudioOutputMode.AUDIO_TRACK) { false })
        assertFalse(canPreferDtsX(PlayerMode.LOCAL, io.github.currencortex.music.data.settings.AudioOutputMode.BIT_PERFECT) { true })
        assertFalse(canPreferDtsX(PlayerMode.LOCAL, io.github.currencortex.music.data.settings.AudioOutputMode.NETEASE_USB) { true })

        val qqSong = song.copy(musicSource = MusicSource.QQ_MUSIC)
        val provider = "qqmusic:server-source:currentmusic-engine"
        val autoNoDts = AudioRequest(qqSong.id, AudioQuality.AUTO, 7L, session, provider, qqSong, supportsDtsX = false)
        val autoWithDts = AudioRequest(qqSong.id, AudioQuality.AUTO, 7L, session, provider, qqSong, supportsDtsX = true)
        assertNotEquals(autoNoDts.key, autoWithDts.key)
        assertTrue(autoWithDts.key.endsWith(":prefer-dtsx"))

        val dtsSource = AudioSource("https://cdn.example/dt03.mp4", "dtsx", 48000, 6, "mp4")
        val masterSource = AudioSource("https://cdn.example/master.flac", "master", 192000, 2, "flac")
        assertFalse(autoNoDts.accepts(dtsSource))
        assertTrue(autoWithDts.accepts(dtsSource))

        val cache = FakeAudioCacheStore()
        cache.putComplete(autoWithDts.key, dtsSource)
        cache.putComplete(autoNoDts.key, masterSource)
        val resolver = AudioSourceResolver(
            cache = cache,
            currentSession = { session },
            currentProvider = { provider },
            load = { _, _, _ -> throw IOException("offline") },
        )
        val offline = resolver.resolveOfflineFallback(autoNoDts)
        assertNotNull(offline)
        assertEquals("master", offline!!.source.level)

        // Non-server QQ direct/LX keeps legacy cache key and respects detected DTS:X capability for complete cache.
        val directProvider = "qq:10001"
        val directNoDts = AudioRequest(qqSong.id, AudioQuality.AUTO, 7L, session, directProvider, qqSong, supportsDtsX = false)
        val directWithDts = AudioRequest(qqSong.id, AudioQuality.AUTO, 7L, session, directProvider, qqSong, supportsDtsX = true)
        assertEquals(directNoDts.key, directWithDts.key)
        assertFalse(directWithDts.key.endsWith(":prefer-dtsx"))

        val directCache = FakeAudioCacheStore()
        directCache.putComplete(directWithDts.key, AudioSource("https://cdn.example/direct_dtsx.mp4", "qq_dts_x", 48000, 6, "mp4"))
        val directResolver = AudioSourceResolver(
            cache = directCache,
            currentSession = { session },
            currentProvider = { directProvider },
            load = { _, _, _ -> throw IOException("offline") },
        )
        val cachedDts = directResolver.resolveCompleteCache(directWithDts, AudioQuality.AUTO)
        assertEquals("qq_dts_x", cachedDts.source.level)
        try {
            directResolver.resolveCompleteCache(directNoDts, AudioQuality.AUTO)
            fail("Expected NotFound when device does not support DTS:X")
        } catch (e: ApiException) {
            assertEquals(ErrorKind.NotFound, e.kind)
        }

        // Fixed quality offline fallback preserves device DTS:X capability while keeping cache key untouched.
        val fixedWithDts = AudioRequest(qqSong.id, AudioQuality.EXHIGH, 7L, session, directProvider, qqSong, supportsDtsX = true)
        val fixedNoDts = AudioRequest(qqSong.id, AudioQuality.EXHIGH, 7L, session, directProvider, qqSong, supportsDtsX = false)
        assertEquals(fixedNoDts.key, fixedWithDts.key)
        assertEquals("qq_dts_x", directResolver.resolveOfflineFallback(fixedWithDts)!!.source.level)
        assertNull(directResolver.resolveOfflineFallback(fixedNoDts))

        // USB/non-AudioTrack output disables online AUTO preference but preserves decoder capability for offline/cache playback.
        val usbServerAuto = AudioRequest(
            qqSong.id, AudioQuality.AUTO, 7L, session, provider, qqSong,
            supportsDtsX = false, canDecodeDtsX = true,
        )
        assertFalse(usbServerAuto.key.endsWith(":prefer-dtsx"))
        assertFalse(usbServerAuto.accepts(dtsSource))
        assertTrue(usbServerAuto.acceptsOffline(dtsSource))

        val usbCachedDts = AudioSource("cache://audio/dt03.mp4", "dtsx", 48000, 6, "mp4")
        val usbLegacyCache = FakeAudioCacheStore()
        usbLegacyCache.putComplete(usbServerAuto.key, usbCachedDts)
        var usbOnline = false
        var usbLoadCalls = 0
        val usbLegacyResolver = AudioSourceResolver(
            cache = usbLegacyCache,
            currentSession = { session },
            currentProvider = { provider },
            load = { _, _, _ ->
                usbLoadCalls++
                if (!usbOnline) throw IOException("offline")
                masterSource
            },
        )
        assertEquals("dtsx", usbLegacyResolver.resolveOfflineFallback(usbServerAuto)!!.source.level)
        assertEquals("dtsx", usbLegacyResolver.resolveCompleteCache(usbServerAuto, AudioQuality.AUTO).source.level)
        try {
            usbLegacyResolver.resolveCompleteCache(usbServerAuto, AudioQuality.AUTO, excludeSpatial = true)
            fail("Expected NotFound when spatial audio is excluded")
        } catch (e: ApiException) {
            assertEquals(ErrorKind.NotFound, e.kind)
        }
        assertEquals("dtsx", usbLegacyResolver.resolve(usbServerAuto).source.level)
        usbOnline = true
        assertEquals("master", usbLegacyResolver.resolve(usbServerAuto).source.level)
        assertEquals(2, usbLoadCalls)

        val usbPreferKeyCache = FakeAudioCacheStore()
        usbPreferKeyCache.putComplete(autoWithDts.key, usbCachedDts)
        val usbPreferResolver = AudioSourceResolver(
            cache = usbPreferKeyCache,
            currentSession = { session },
            currentProvider = { provider },
            load = { _, _, _ -> throw IOException("offline") },
        )
        assertEquals("dtsx", usbPreferResolver.resolveOfflineFallback(usbServerAuto)!!.source.level)
        assertEquals("dtsx", usbPreferResolver.resolveCompleteCache(usbServerAuto, AudioQuality.AUTO).source.level)

        val usbDirectAuto = AudioRequest(
            qqSong.id, AudioQuality.AUTO, 7L, session, directProvider, qqSong,
            supportsDtsX = false, canDecodeDtsX = true,
        )
        val usbDirectFixed = AudioRequest(
            qqSong.id, AudioQuality.EXHIGH, 7L, session, directProvider, qqSong,
            supportsDtsX = false, canDecodeDtsX = true,
        )
        assertEquals("qq_dts_x", directResolver.resolveCompleteCache(usbDirectAuto, AudioQuality.AUTO).source.level)
        assertEquals("qq_dts_x", directResolver.resolveOfflineFallback(usbDirectFixed)!!.source.level)

        // Device without a DTS:X decoder still rejects cached DTS:X on AUTO/fixed, but allows explicit QQ_DTS_X.
        val noDecoderAuto = AudioRequest(
            qqSong.id, AudioQuality.AUTO, 7L, session, provider, qqSong,
            supportsDtsX = false, canDecodeDtsX = false,
        )
        assertNull(usbPreferResolver.resolveOfflineFallback(noDecoderAuto))
        try {
            usbPreferResolver.resolveCompleteCache(noDecoderAuto, AudioQuality.AUTO)
            fail("Expected NotFound when device lacks DTS:X decoder")
        } catch (e: ApiException) {
            assertEquals(ErrorKind.NotFound, e.kind)
        }
        val explicitDtsNoPref = AudioRequest(
            qqSong.id, AudioQuality.QQ_DTS_X, 7L, session, directProvider, qqSong,
            supportsDtsX = false, canDecodeDtsX = false,
        )
        assertEquals("qq_dts_x", directResolver.resolveOfflineFallback(explicitDtsNoPref)!!.source.level)
    }
}
