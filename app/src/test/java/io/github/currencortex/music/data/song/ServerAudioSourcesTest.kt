package io.github.currencortex.music.data.song

import io.github.currencortex.music.core.media.AudioCache
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioSourceAccess
import io.github.currencortex.music.feature.player.formatMatchPlatform
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerAudioSourcesTest {

    private val serverUrl = "https://music.example.test/cm/"
    private val session = RequestSession(serverUrl, "session-token")
    private val owner = ServerAudioSourceOwner(serverUrl, 42L)
    private val multiPlatformSource = ServerAudioSource(
        id = "currentmusic-engine",
        name = "流声引擎",
        platforms = listOf("netease", "kugou", "ytmusic"),
    )

    private fun buildApi(handler: (okhttp3.HttpUrl) -> Pair<Int, String>): ApiClient {
        val http = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val (code, body) = handler(request.url)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        return ApiClient(
            server = { serverUrl },
            token = { session.token },
            onUnauthorized = {},
            client = http,
        )
    }

    @Test
    fun platformSummaryAndSupportChecksCoverAllPlatforms() {
        val neteaseOnly = ServerAudioSource("currentmusic-engine", "流声引擎", listOf("netease"))
        assertTrue(neteaseOnly.supported())
        assertTrue(neteaseOnly.supportsNetease())
        assertFalse(neteaseOnly.supportsKugou())
        assertFalse(neteaseOnly.supportsYtmusic())
        assertEquals("支持网易云曲库", neteaseOnly.platformSummary())

        assertTrue(multiPlatformSource.supported())
        assertTrue(multiPlatformSource.supportsNetease())
        assertTrue(multiPlatformSource.supportsKugou())
        assertTrue(multiPlatformSource.supportsYtmusic())
        assertEquals("支持网易云、酷狗概念版、YouTube Music 曲库", multiPlatformSource.platformSummary())

        val unknownOnly = ServerAudioSource("other", "未知", listOf("spotify"))
        assertFalse(unknownOnly.supported())
        assertEquals("YouTube Music", formatMatchPlatform("ytmusic"))
    }

    @Test
    fun kugouSongRoutesThroughServerAudioSourceWithoutLocalKugouLogin() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val hash = "C758A19E10F820D866FE97E2B2C59A97"
        val api = buildApi { url ->
            requests += url
            200 to """
                {
                  "url": "https://music.example.test/cm/kugou/media/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "level": "lossless",
                  "quality": "lossless",
                  "type": "flac",
                  "br": 980000,
                  "expi": 480,
                  "provider": "kugou",
                  "source": "currentmusic-engine:kugou"
                }
            """.trimIndent()
        }
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = multiPlatformSource,
            serverSourceOwner = owner,
        )
        // kugou repository intentionally null to prove local Kugou login/client is never touched.
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
        val song = Song(
            id = 32100650L,
            name = "起风了",
            artists = "买辣椒也用券",
            durationMs = 325_000L,
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = hash, albumAudioId = 32100650L),
        )

        val audio = repo.source(song, AudioQuality.HIRES, session = session)
        assertEquals("https://music.example.test/cm/kugou/media/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", audio.url)
        assertEquals("lossless", audio.level)
        assertEquals("flac", audio.format)
        assertEquals(980_000L, audio.bitrate)
        assertEquals(480L, audio.validForSeconds)
        assertEquals(AudioProvider.SERVER, audio.provider)
        assertEquals(1, requests.size)
        assertEquals("kugou", requests.first().queryParameter("platform"))
        assertEquals("${hash.lowercase()}-32100650", requests.first().queryParameter("id"))
        // Hi-Res maps smoothly to auto for normal Kugou server playback.
        assertEquals("auto", requests.first().queryParameter("level"))
    }

    @Test
    fun kugouPlaybackUnavailableFallsBackToServerYtmusicMatch() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val hash = "a".repeat(32)
        val api = buildApi { url ->
            requests += url
            when (url.queryParameter("platform")) {
                "kugou" -> 403 to """{"code":"playback_unavailable","error":"酷狗未返回可验证的完整音频"}"""
                "ytmusic" -> 200 to """
                    {
                      "url": "https://music.example.test/cm/ytmusic/media/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                      "level": "matched",
                      "quality": "high",
                      "type": "webm",
                      "codec": "opus",
                      "br": 135000,
                      "durationMs": 258000,
                      "expi": 300,
                      "provider": "ytmusic",
                      "source": "currentmusic-engine:ytmusic",
                      "matchSource": "ytmusic",
                      "sourceId": "hpSrLjc5SMs",
                      "sourceTitle": "Wonderwall"
                    }
                """.trimIndent()
                else -> 404 to """{"code":"not_found","error":"not found"}"""
            }
        }
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = multiPlatformSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
        val song = Song(
            id = 100L,
            name = "Wonderwall",
            artists = "Oasis",
            durationMs = 258_000L,
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = hash),
        )

        val audio = repo.source(song, AudioQuality.LOSSLESS, session = session)
        assertEquals("https://music.example.test/cm/ytmusic/media/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", audio.url)
        assertEquals("matched", audio.level)
        assertEquals("ytmusic", audio.matchSource)
        assertEquals("YT Music 匹配", audio.qualityLabel)
        assertTrue(audio.matched)
        assertEquals(AudioProvider.SERVER, audio.provider)
        assertEquals(2, requests.size)
        assertEquals("kugou", requests[0].queryParameter("platform"))
        assertEquals("ytmusic", requests[1].queryParameter("platform"))
        assertEquals("Wonderwall", requests[1].queryParameter("title"))
        assertEquals("Oasis", requests[1].queryParameter("artist"))
        assertEquals("258000", requests[1].queryParameter("durationMs"))
    }

    @Test
    fun accountAccessRestrictedDoesNotTriggerYtmusicFallback() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            403 to """{"code":"account_access_restricted","error":"当前账号没有酷狗播放权限"}"""
        }
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = multiPlatformSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
        val song = Song(
            id = 100L,
            name = "Wonderwall",
            artists = "Oasis",
            durationMs = 258_000L,
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "a".repeat(32)),
        )

        try {
            repo.source(song, AudioQuality.AUTO, session = session)
            fail("Expected Forbidden ApiException")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.Forbidden, error.kind)
        }
        assertEquals(1, requests.size)
    }

    @Test
    fun neteaseServerMatchFailedFallsBackToYtmusicAndDirectYtmusicResolves() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            when (url.queryParameter("platform")) {
                null, "netease" -> 502 to """{"code":"playback_match_failed","error":"未匹配到音频"}"""
                "ytmusic" -> 200 to """
                    {
                      "url": "https://music.example.test/cm/ytmusic/media/cccccccccccccccccccccccccccccccc",
                      "level": "${if (url.queryParameter("id") != null) "high" else "matched"}",
                      "quality": "high",
                      "type": "webm",
                      "br": 135000,
                      "expi": 300,
                      "provider": "ytmusic",
                      "source": "currentmusic-engine:ytmusic",
                      "matchSource": "${if (url.queryParameter("id") != null) "" else "ytmusic"}"
                    }
                """.trimIndent()
                else -> 400 to """{"code":"invalid_input","error":"bad"}"""
            }
        }
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = multiPlatformSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access })
        val neteaseSong = Song(
            id = 186001L,
            name = "七里香",
            artists = "周杰伦",
            durationMs = 299_000L,
            musicSource = MusicSource.NETEASE,
        )

        val fallbackAudio = repo.source(neteaseSong, AudioQuality.AUTO, session = session)
        assertEquals("matched", fallbackAudio.level)
        assertEquals("ytmusic", fallbackAudio.matchSource)
        assertEquals(2, requests.size)
        assertEquals("ytmusic", requests[1].queryParameter("platform"))
        assertEquals("七里香", requests[1].queryParameter("title"))

        val directDto = ServerAudioSources(api).resolveYtmusic(
            source = multiPlatformSource,
            videoId = "hpSrLjc5SMs",
            level = "high",
            session = session,
            format = "opus",
        )
        assertEquals("high", directDto.level)
        assertEquals("hpSrLjc5SMs", requests[2].queryParameter("id"))
        assertEquals("opus", requests[2].queryParameter("format"))
        assertEquals("高品质", AudioSource(directDto.url!!, directDto.level, 0, 0).qualityLabel)
    }

    @Test
    fun serverKugouCacheKeyIsNamespacedFromNetease() {
        val neteaseKey = AudioCache.key(
            server = serverUrl,
            accountId = 42L,
            songId = 12345L,
            quality = AudioQuality.AUTO,
            providerIdentity = "server-source:currentmusic-engine",
        )
        val kugouKey = AudioCache.key(
            server = serverUrl,
            accountId = 42L,
            songId = 12345L,
            quality = AudioQuality.AUTO,
            providerIdentity = "kugou:server-source:currentmusic-engine",
        )
        assertNotEquals(neteaseKey, kugouKey)
    }

    @Test
    fun downloadPathRequestsM4aFormatOnYtmusicFallback() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            when (url.queryParameter("platform")) {
                "kugou" -> 403 to """{"code":"playback_unavailable","error":"unavailable"}"""
                "ytmusic" -> 200 to """
                    {
                      "url": "https://music.example.test/cm/ytmusic/media/dddddddddddddddddddddddddddddddd",
                      "level": "matched",
                      "quality": "high",
                      "type": "${if (url.queryParameter("format") == "m4a") "m4a" else "webm"}",
                      "br": 128000,
                      "expi": 300,
                      "provider": "ytmusic",
                      "source": "currentmusic-engine:ytmusic",
                      "matchSource": "ytmusic"
                    }
                """.trimIndent()
                else -> 404 to """{"code":"not_found","error":"not found"}"""
            }
        }
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = multiPlatformSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
        val song = Song(
            id = 101L,
            name = "Wonderwall",
            artists = "Oasis",
            durationMs = 258_000L,
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "b".repeat(32)),
        )

        val playback = repo.source(song, AudioQuality.AUTO, session = session, forDownload = false)
        assertEquals("webm", playback.format)
        assertNull(requests[1].queryParameter("format"))

        val download = repo.source(song, AudioQuality.AUTO, session = session, forDownload = true)
        assertEquals("m4a", download.format)
        assertEquals("m4a", requests[3].queryParameter("format"))
    }

    @Test
    fun http200TrialAndEmptyUrlFallBackToYtmusic() = runBlocking {
        val scenarios = listOf(
            "netease_trial" to """{"url":"https://audio.example.test/trial.mp3","level":"standard","type":"mp3","freeTrialInfo":{"start":15,"end":45}}""",
            "netease_empty_url" to """{"url":null,"level":"standard","type":"mp3"}""",
            "netease_unusable_dolby" to """{"url":"https://audio.example.test/dolby.m4a","level":"dolby","type":"m4a"}""",
            "netease_quality_only_dolby" to """{"url":"https://audio.example.test/dolby.m4a","level":"","quality":"dolby","type":"m4a"}""",
            "kugou_empty_url" to """{"url":null,"level":"standard","type":"mp3","provider":"kugou"}""",
            "kugou_trial" to """{"url":"https://audio.example.test/trial.mp3","level":"standard","type":"mp3","freeTrialInfo":{"start":0,"end":30}}""",
        )
        for ((name, primaryBody) in scenarios) {
            val requests = mutableListOf<okhttp3.HttpUrl>()
            val api = buildApi { url ->
                requests += url
                if (url.queryParameter("platform") == "ytmusic") {
                    200 to """
                        {
                          "url": "https://music.example.test/cm/ytmusic/media/eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
                          "level": "matched",
                          "quality": "high",
                          "type": "webm",
                          "br": 135000,
                          "expi": 300,
                          "provider": "ytmusic",
                          "source": "currentmusic-engine:ytmusic",
                          "matchSource": "ytmusic"
                        }
                    """.trimIndent()
                } else {
                    200 to primaryBody
                }
            }
            val access = AudioSourceAccess(
                provider = AudioProvider.SERVER,
                serverSource = multiPlatformSource,
                serverSourceOwner = owner,
            )
            val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
            val song = if (name.startsWith("kugou_")) {
                Song(
                    id = 200L,
                    name = "晴天",
                    artists = "周杰伦",
                    durationMs = 269_000L,
                    musicSource = MusicSource.KUGOU,
                    kugou = KugouTrackRef(hash = "c".repeat(32)),
                )
            } else {
                Song(
                    id = 186016L,
                    name = "晴天",
                    artists = "周杰伦",
                    durationMs = 269_000L,
                    musicSource = MusicSource.NETEASE,
                )
            }
            val result = repo.source(song, AudioQuality.AUTO, session = session, supportsDolby = false)
            assertEquals("Scenario $name should fall back to ytmusic", "matched", result.level)
            assertEquals("Scenario $name matchSource", "ytmusic", result.matchSource)
            assertEquals("Scenario $name request count", 2, requests.size)
            assertEquals("ytmusic", requests[1].queryParameter("platform"))
        }
    }

    @Test
    fun ytOnlyServerSourceDispatchesNeteaseAndKugouDirectlyToYtmusic() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            200 to """
                {
                  "url": "https://music.example.test/cm/ytmusic/media/ffffffffffffffffffffffffffffffff",
                  "level": "matched",
                  "quality": "high",
                  "type": "webm",
                  "br": 135000,
                  "expi": 300,
                  "provider": "ytmusic",
                  "source": "currentmusic-engine:ytmusic",
                  "matchSource": "ytmusic"
                }
            """.trimIndent()
        }
        val ytOnlySource = ServerAudioSource("yt-only", "仅 YT", listOf("ytmusic"))
        assertTrue(ytOnlySource.supported())
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = ytOnlySource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)

        val neteaseSong = Song(123L, "Wonderwall", "Oasis", durationMs = 258_000L, musicSource = MusicSource.NETEASE)
        val kugouSong = Song(456L, "Wonderwall", "Oasis", durationMs = 258_000L, musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "d".repeat(32)))

        val neteaseAudio = repo.source(neteaseSong, AudioQuality.AUTO, session = session)
        assertEquals("ytmusic", neteaseAudio.matchSource)
        assertEquals("ytmusic", requests[0].queryParameter("platform"))
        assertEquals("Wonderwall", requests[0].queryParameter("title"))

        val kugouAudio = repo.source(kugouSong, AudioQuality.AUTO, session = session)
        assertEquals("ytmusic", kugouAudio.matchSource)
        assertEquals("ytmusic", requests[1].queryParameter("platform"))
        assertEquals(2, requests.size)

        try {
            repo.source(123L, AudioQuality.AUTO, session = session)
            fail("Expected AudioUnavailable without fallbackSong")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.AudioUnavailable, error.kind)
        }
    }

    @Test
    fun neteaseAndYtmusicServerSourceRoutesKugouToYtmusicMatch() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            200 to """
                {
                  "url": "https://music.example.test/cm/ytmusic/media/22222222222222222222222222222222",
                  "level": "matched",
                  "quality": "high",
                  "type": "webm",
                  "br": 135000,
                  "expi": 300,
                  "provider": "ytmusic",
                  "source": "currentmusic-engine:ytmusic",
                  "matchSource": "ytmusic"
                }
            """.trimIndent()
        }
        val mixedSource = ServerAudioSource("netease-yt", "网易云与 YT", listOf("netease", "ytmusic"))
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = mixedSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
        val kugouSong = Song(
            id = 456L,
            name = "Wonderwall",
            artists = "Oasis",
            durationMs = 258_000L,
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "e".repeat(32)),
        )

        val audio = repo.source(kugouSong, AudioQuality.AUTO, session = session)
        assertEquals("ytmusic", audio.matchSource)
        assertEquals(1, requests.size)
        assertEquals("ytmusic", requests[0].queryParameter("platform"))
        assertEquals("Wonderwall", requests[0].queryParameter("title"))
    }

    @Test
    fun kugouAlbumAudioIdOnlyTrackResolvesViaServerSource() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            200 to """
                {
                  "url": "https://music.example.test/cm/kugou/media/11111111111111111111111111111111",
                  "level": "lossless",
                  "quality": "lossless",
                  "type": "flac",
                  "br": 980000,
                  "expi": 480,
                  "provider": "kugou",
                  "source": "currentmusic-engine:kugou"
                }
            """.trimIndent()
        }
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = multiPlatformSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
        val idOnlySong = Song(
            id = 32100650L,
            name = "起风了",
            artists = "买辣椒也用券",
            durationMs = 325_000L,
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "", albumAudioId = 32100650L),
        )

        assertFalse(serverKugouHasHash(idOnlySong))
        assertEquals("32100650", serverKugouTrackId(idOnlySong))

        val audio = repo.source(idOnlySong, AudioQuality.AUTO, session = session)
        assertEquals("lossless", audio.level)
        assertEquals(1, requests.size)
        assertEquals("kugou", requests[0].queryParameter("platform"))
        assertEquals("32100650", requests[0].queryParameter("id"))
    }

    @Test
    fun ytmusicFallbackForbiddenPropagatesOverPrimaryServerError() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            if (url.queryParameter("platform") == "ytmusic") {
                403 to """{"code":"account_access_restricted","error":"当前账号没有 YouTube Music 播放权限"}"""
            } else {
                502 to """{"code":"upstream_error","error":"上游暂不可用"}"""
            }
        }
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = multiPlatformSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, kugou = null)
        val song = Song(
            id = 186001L,
            name = "七里香",
            artists = "周杰伦",
            durationMs = 299_000L,
            musicSource = MusicSource.NETEASE,
        )

        try {
            repo.source(song, AudioQuality.AUTO, session = session)
            fail("Expected Forbidden ApiException from YT Music fallback")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.Forbidden, error.kind)
        }
        assertEquals(2, requests.size)
        assertEquals("ytmusic", requests[1].queryParameter("platform"))
    }

    @Test
    fun qqmusicPlatformHelpersSupportAllTiersAndLabels() {
        val fullSource = ServerAudioSource(
            id = "currentmusic-engine",
            name = "流声引擎",
            platforms = listOf("netease", "qqmusic", "kugou", "ytmusic"),
        )
        assertTrue(fullSource.supported())
        assertTrue(fullSource.supportsQqmusic())
        assertEquals("支持网易云、QQ 音乐、酷狗概念版、YouTube Music 曲库", fullSource.platformSummary())

        val qqOnly = ServerAudioSource("qq-engine", "QQ 音源", listOf("qqmusic"))
        assertTrue(qqOnly.supported())
        assertTrue(qqOnly.supportsQqmusic())
        assertEquals("支持QQ 音乐曲库", qqOnly.platformSummary())

        assertEquals("auto", serverQqPlaybackLevel(AudioQuality.AUTO))
        assertEquals("dolby", serverQqPlaybackLevel(AudioQuality.DOLBY))
        assertEquals("360ra", serverQqPlaybackLevel(AudioQuality.QQ_360RA))
        assertEquals("dtsx", serverQqPlaybackLevel(AudioQuality.QQ_DTS_X))
        assertEquals("master", serverQqPlaybackLevel(AudioQuality.QQ_MASTER))
        assertEquals("master", serverQqPlaybackLevel(AudioQuality.JYMASTER))
        assertEquals("atmos", serverQqPlaybackLevel(AudioQuality.QQ_SURROUND))
        assertEquals("atmos", serverQqPlaybackLevel(AudioQuality.SKY))
        assertEquals("atmos", serverQqPlaybackLevel(AudioQuality.VIVID))
        assertEquals("atmos2", serverQqPlaybackLevel(AudioQuality.QQ_STUDIO))
        assertEquals("atmos2", serverQqPlaybackLevel(AudioQuality.JYEFFECT))
        assertEquals("hires", serverQqPlaybackLevel(AudioQuality.HIRES))
        assertEquals("lossless", serverQqPlaybackLevel(AudioQuality.LOSSLESS))
        assertEquals("exhigh", serverQqPlaybackLevel(AudioQuality.EXHIGH))
        assertEquals("ogg192", serverQqPlaybackLevel(AudioQuality.HIGHER))
        assertEquals("nac", serverQqPlaybackLevel(AudioQuality.QQ_NAC))
        assertEquals("standard", serverQqPlaybackLevel(AudioQuality.STANDARD))

        val qqSong = Song(
            id = 0L,
            name = "Reply",
            artists = "livetune",
            musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef(mid = "004UgE7o1Gvsui"),
        )
        assertEquals("004UgE7o1Gvsui", serverQqTrackId(qqSong))

        val extSong = Song(
            id = 123L,
            name = "Reply",
            musicSource = MusicSource.NETEASE,
            externalIds = SongExternalIds(qqMusicId = "004UgE7o1Gvsui"),
        )
        assertEquals("004UgE7o1Gvsui", serverQqTrackId(extSong))

        assertEquals("360 Reality Audio", AudioSource("https://music.example.test/ra", "360ra", 0, 0).qualityLabel)
        assertTrue(AudioSource("https://music.example.test/ra", "360ra", 0, 0).highSpec)
        assertEquals("DTS:X", AudioSource("https://music.example.test/dx", "dtsx", 0, 0).qualityLabel)
        assertTrue(AudioSource("https://music.example.test/dx", "dtsx", 0, 0).highSpec)
        assertEquals("臻品母带 4.0", AudioSource("https://music.example.test/m", "master", 0, 0).qualityLabel)
        assertEquals("臻品全景声 4.0", AudioSource("https://music.example.test/a", "atmos", 0, 0).qualityLabel)
        assertEquals("臻品音质 2.0", AudioSource("https://music.example.test/a2", "atmos2", 0, 0).qualityLabel)
        assertEquals("OGG 320k", AudioSource("https://music.example.test/o3", "ogg320", 0, 0).qualityLabel)
        assertEquals("OGG 192k", AudioSource("https://music.example.test/o1", "ogg192", 0, 0).qualityLabel)
        assertEquals("NAC 品质", AudioSource("https://music.example.test/n", "nac", 0, 0).qualityLabel)
        assertEquals("M4A 96k", AudioSource("https://music.example.test/m4a", "m4a", 0, 0).qualityLabel)
        assertEquals(
            "QQ 音乐匹配",
            AudioSource("https://music.example.test/q", "matched", 0, 0, matchSource = "qqmusic").qualityLabel,
        )
        assertEquals("QQ 音乐", formatMatchPlatform("qqmusic"))
    }

    @Test
    fun qqSongRoutesThroughServerAudioSourceWithoutLocalQqLogin() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            200 to """
                {
                  "url": "https://music.example.test/cm/qqmusic/media/qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq",
                  "level": "master",
                  "quality": "master",
                  "type": "flac",
                  "br": 6100000,
                  "size": 205223732,
                  "durationMs": 269000,
                  "expi": 480,
                  "provider": "qqmusic",
                  "source": "currentmusic-engine:qqmusic",
                  "sourceId": "004UgE7o1Gvsui"
                }
            """.trimIndent()
        }
        val fullSource = ServerAudioSource(
            id = "currentmusic-engine",
            name = "流声引擎",
            platforms = listOf("netease", "qqmusic", "kugou", "ytmusic"),
        )
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = fullSource,
            serverSourceOwner = owner,
        )
        // qqMusic repository intentionally null to prove personal QQ session is never touched.
        val repo = MusicRepository(api = api, audioAccess = { access }, qqMusic = null)
        val song = Song(
            id = 0L,
            name = "Reply",
            artists = "livetune",
            durationMs = 269_000L,
            musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef(mid = "004UgE7o1Gvsui"),
        )

        val audio = repo.source(song, AudioQuality.QQ_MASTER, session = session)
        assertEquals("https://music.example.test/cm/qqmusic/media/qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq", audio.url)
        assertEquals("master", audio.level)
        assertEquals("flac", audio.format)
        assertEquals(6_100_000L, audio.bitrate)
        assertEquals(480L, audio.validForSeconds)
        assertEquals(AudioProvider.SERVER, audio.provider)
        assertEquals("qqmusic", requests.single().queryParameter("platform"))
        assertEquals("004UgE7o1Gvsui", requests.single().queryParameter("id"))
        assertEquals("master", requests.single().queryParameter("level"))
        assertNull(requests.single().queryParameter("supportsDtsX"))

        repo.source(song, AudioQuality.AUTO, session = session, supportsDtsX = false)
        assertNull(requests.last().queryParameter("supportsDtsX"))

        repo.source(song, AudioQuality.AUTO, session = session, supportsDtsX = true)
        assertEquals("1", requests.last().queryParameter("supportsDtsX"))

        repo.source(song, AudioQuality.QQ_MASTER, session = session, supportsDtsX = true)
        assertNull(requests.last().queryParameter("supportsDtsX"))
    }

    @Test
    fun neteaseFallbackPrefersQqmusicBeforeYtmusic() = runBlocking {
        val requests = mutableListOf<okhttp3.HttpUrl>()
        val api = buildApi { url ->
            requests += url
            when (url.queryParameter("platform")) {
                "qqmusic" -> 200 to """
                    {
                      "url": "https://music.example.test/cm/qqmusic/media/qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq",
                      "level": "matched",
                      "quality": "master",
                      "format": "flac",
                      "bitrate": 6100000,
                      "durationMs": 269000,
                      "expi": 480,
                      "provider": "qqmusic",
                      "matchSource": "qqmusic",
                      "source": "currentmusic-engine:qqmusic"
                    }
                """.trimIndent()
                else -> 502 to """{"code":"playback_match_failed","error":"unavailable"}"""
            }
        }
        val fullSource = ServerAudioSource(
            id = "currentmusic-engine",
            name = "流声引擎",
            platforms = listOf("netease", "qqmusic", "kugou", "ytmusic"),
        )
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = fullSource,
            serverSourceOwner = owner,
        )
        val repo = MusicRepository(api = api, audioAccess = { access }, qqMusic = null, kugou = null)
        val song = Song(
            id = 186001L,
            name = "Reply",
            artists = "livetune",
            durationMs = 269_000L,
            musicSource = MusicSource.NETEASE,
        )

        val audio = repo.source(song, AudioQuality.AUTO, session = session)
        assertEquals("matched", audio.level)
        assertEquals("qqmusic", audio.matchSource)
        assertEquals(2, requests.size)
        assertEquals("qqmusic", requests[1].queryParameter("platform"))
        assertEquals("Reply", requests[1].queryParameter("title"))
    }

    @Test
    fun neteaseTrackFallsBackToYtmusicWhenQqPrimaryMatchReturnsNullUrlOrTrial() = runBlocking {
        val qqYtOnly = ServerAudioSource(
            id = "currentmusic-engine",
            name = "流声引擎",
            platforms = listOf("qqmusic", "ytmusic"),
        )
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = qqYtOnly,
            serverSourceOwner = owner,
        )
        val song = Song(
            id = 186001L,
            name = "Reply",
            artists = "livetune",
            durationMs = 269_000L,
            musicSource = MusicSource.NETEASE,
        )
        for (qqPayload in listOf(
            """{"url":null,"level":"matched","provider":"qqmusic"}""",
            """{"url":"https://music.example.test/cm/qqmusic/media/trial","level":"matched","provider":"qqmusic","freeTrialInfo":{"start":0,"end":30}}""",
        )) {
            val requests = mutableListOf<okhttp3.HttpUrl>()
            val api = buildApi { url ->
                requests += url
                when (url.queryParameter("platform")) {
                    "qqmusic" -> 200 to qqPayload
                    "ytmusic" -> 200 to """
                        {
                          "url": "https://music.example.test/cm/ytmusic/media/yyyyyyyyyyyyyyyyyyyyyyyyyyyyyyyy",
                          "level": "matched",
                          "quality": "high",
                          "format": "m4a",
                          "bitrate": 128000,
                          "durationMs": 269000,
                          "expi": 300,
                          "provider": "ytmusic",
                          "matchSource": "ytmusic",
                          "source": "currentmusic-engine:ytmusic"
                        }
                    """.trimIndent()
                    else -> 404 to """{"code":"not_found"}"""
                }
            }
            val repo = MusicRepository(api = api, audioAccess = { access }, qqMusic = null, kugou = null)
            val audio = repo.source(song, AudioQuality.AUTO, session = session)
            assertEquals("ytmusic", audio.matchSource)
            assertEquals(2, requests.size)
            assertEquals("qqmusic", requests[0].queryParameter("platform"))
            assertEquals("ytmusic", requests[1].queryParameter("platform"))
        }
    }
}
