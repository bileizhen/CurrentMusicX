package io.github.currencortex.music.data.song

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
}
