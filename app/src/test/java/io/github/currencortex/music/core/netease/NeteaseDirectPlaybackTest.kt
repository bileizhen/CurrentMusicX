package io.github.currencortex.music.core.netease

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.AudioStreamInfo
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.media.fixedSpatialFallbackQuality
import io.github.currencortex.music.core.media.supportsVividPlayback
import io.github.currencortex.music.core.media.translateStreamTransitionPosition
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.binding.BoundProfile
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioSourceAccess
import io.github.currencortex.music.data.song.MusicRepository
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.parseNeteaseFreeTrial
import io.github.currencortex.music.feature.player.neteasePlaybackNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

class NeteaseDirectPlaybackTest {
    private class MemoryTokenStore(initial: String? = null) : TokenStore {
        @Volatile private var value: String? = initial
        override fun read(): String? = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }

    private data class CapturedUrlRequest(
        val level: String,
        val encodeType: String,
        val immerseType: String,
    )

    private class PlaybackFixture(
        loggedIn: Boolean = true,
        private val responder: (CapturedUrlRequest) -> String,
    ) : AutoCloseable {
        val requests = CopyOnWriteArrayList<CapturedUrlRequest>()
        val logs = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sessions: NeteaseSessionStore
        val gateway: NeteaseGateway
        val repo: MusicRepository

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val form = request.body.readUtf8()
                    val paramsHex = form.split('&')
                        .map { it.split('=', limit = 2) }
                        .first { it[0] == "params" }[1]
                        .let { URLDecoder.decode(it, "UTF-8") }
                    val decrypted = NeteaseCrypto.decryptResponse(paramsHex.hexToBytes()).decodeToString()
                    val payloadJson = decrypted.split("-36cd479b6b5-")[1]
                    val payload = ApiJson.parseToJsonElement(payloadJson).jsonObject
                    val captured = CapturedUrlRequest(
                        level = payload["level"]?.jsonPrimitive?.content.orEmpty(),
                        encodeType = payload["encodeType"]?.jsonPrimitive?.content.orEmpty(),
                        immerseType = payload["immerseType"]?.jsonPrimitive?.content.orEmpty(),
                    )
                    requests += captured
                    return MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody(responder(captured))
                }
            }
            server.start()
            val base = server.url("/").toString()
            val initial = if (loggedIn) {
                ApiJson.encodeToString(
                    NeteaseCredential.serializer(),
                    NeteaseCredential(
                        cookies = mapOf("MUSIC_U" to "secret-music-u-value"),
                        profile = BoundProfile(uid = 42L, nickname = "VipUser"),
                        deviceId = "test-device",
                    ),
                )
            } else null
            sessions = NeteaseSessionStore(MemoryTokenStore(initial), scope)
            val transport = NeteaseTransport(
                sessions = sessions,
                endpoints = NeteaseEndpoints(web = base, desktop = base, clientLog = base),
                log = { logs += it },
            )
            gateway = NeteaseGateway(transport)
            val api = ApiClient(
                server = { base },
                token = { null },
                onUnauthorized = {},
                netease = gateway,
                nativeMedia = { true },
            )
            repo = MusicRepository(
                api = api,
                audioAccess = { AudioSourceAccess(AudioProvider.NETEASE) },
            )
        }

        override fun close() {
            scope.cancel()
            server.shutdown()
        }
    }

    @Test
    fun autoSkipsVividWhenDeviceDoesNotSupportVivid() = runBlocking {
        assertFalse(supportsVividPlayback())
        val fixture = PlaybackFixture { req ->
            """{"code":200,"data":[{"id":1350101174,"url":"https://m801.music.126.net/full.flac","br":1731963,"size":46000000,"md5":"abc","code":200,"expi":1200,"type":"flac","encodeType":"flac","level":"${req.level}","sr":48000,"time":215000,"freeTrialInfo":null}]}"""
        }
        fixture.use { f ->
            val source = f.repo.source(
                Song(id = 1350101174L, name = "Song", musicSource = MusicSource.NETEASE),
                AudioQuality.AUTO,
                supportsDolby = false,
                supportsVivid = supportsVividPlayback(),
            )
            assertEquals(listOf("jymaster"), f.requests.map { it.level })
            assertEquals("auto", source.requestedLevel)
            assertEquals("jymaster", source.level)
            assertEquals(215000L, source.durationMs)
            assertFalse(source.preview)
            assertEquals(0L, source.clipStartMs)
        }
    }

    @Test
    fun explicitVividFallsBackDirectlyToJymasterWhenUnsupportedAndLogsSafely() = runBlocking {
        val fixture = PlaybackFixture { req ->
            """{"code":200,"data":[{"id":1350101174,"url":"https://m801.music.126.net/secret-token-url.flac","br":1731963,"size":46000000,"md5":"abc","code":200,"expi":1200,"type":"flac","encodeType":"flac","level":"${req.level}","sr":48000,"time":215000,"freeTrialInfo":null}]}"""
        }
        fixture.use { f ->
            val source = f.repo.source(
                Song(id = 1350101174L, name = "Song", musicSource = MusicSource.NETEASE),
                AudioQuality.VIVID,
                supportsVivid = false,
            )
            assertEquals(listOf("jymaster"), f.requests.map { it.level })
            assertEquals("vivid", source.requestedLevel)
            assertEquals("jymaster", source.level)
            val diag = f.logs.firstOrNull { it.startsWith("NetEase playback ") }
            assertNotNull(diag)
            assertTrue(diag!!.contains("req=vivid"))
            assertTrue(diag.contains("res=jymaster"))
            assertTrue(diag.contains("fallbackFrom=vivid"))
            assertTrue(diag.contains("localAuth=true"))
            assertFalse(diag.contains("secret-music-u-value"))
            assertFalse(diag.contains("secret-token-url"))
        }
    }

    @Test
    fun unplayableAv3aVividResponseFallsBackToJymaster() = runBlocking {
        val fixture = PlaybackFixture { req ->
            if (req.level == "vivid") {
                """{"code":200,"data":[{"id":1350101174,"url":"https://m801.music.126.net/vivid.m4a","br":1024000,"size":24000000,"md5":"v1","code":200,"expi":1200,"type":"m4a","encodeType":"av3a","level":"vivid","sr":48000,"time":215000,"freeTrialInfo":null}]}"""
            } else {
                """{"code":200,"data":[{"id":1350101174,"url":"https://m801.music.126.net/master.flac","br":1731963,"size":46000000,"md5":"m1","code":200,"expi":1200,"type":"flac","encodeType":"flac","level":"jymaster","sr":48000,"time":215000,"freeTrialInfo":null}]}"""
            }
        }
        fixture.use { f ->
            val raw = f.gateway.request("GET", "ncm/song/url", mapOf("id" to "1350101174", "level" to "vivid"), null) as JsonObject
            assertEquals(listOf("vivid", "jymaster"), f.requests.map { it.level })
            assertEquals("jymaster", raw["level"]?.jsonPrimitive?.content)
            assertEquals("vivid", raw["requestedLevel"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun explicitSkyWithoutUrlFallsBackToJymaster() = runBlocking {
        val fixture = PlaybackFixture { req ->
            if (req.level == "sky") {
                """{"code":200,"data":[{"id":1350101174,"url":null,"br":0,"size":0,"md5":null,"code":-110,"expi":1200,"type":null,"level":null,"time":0,"freeTrialInfo":null}]}"""
            } else {
                """{"code":200,"data":[{"id":1350101174,"url":"https://m801.music.126.net/master.flac","br":1731963,"size":46000000,"md5":"m1","code":200,"expi":1200,"type":"flac","encodeType":"flac","level":"jymaster","sr":48000,"time":215000,"freeTrialInfo":null}]}"""
            }
        }
        fixture.use { f ->
            val source = f.repo.source(
                Song(id = 1350101174L, name = "Song", musicSource = MusicSource.NETEASE),
                AudioQuality.SKY,
            )
            assertEquals(listOf("sky", "jymaster"), f.requests.map { it.level })
            assertEquals("c51", f.requests.first().immerseType)
            assertEquals("sky", source.requestedLevel)
            assertEquals("jymaster", source.level)
            assertFalse(source.preview)
        }
    }

    @Test
    fun directNeteaseFreeTrialMapsToPreviewWithClipStartAndDuration() = runBlocking {
        assertEquals(false to 0L, parseNeteaseFreeTrial(null))
        assertEquals(false to 0L, parseNeteaseFreeTrial(JsonNull))
        assertEquals(true to 0L, parseNeteaseFreeTrial(buildJsonObject { put("start", 0); put("end", 30) }))
        assertEquals(true to 15_000L, parseNeteaseFreeTrial(buildJsonObject { put("start", 15); put("end", 45) }))

        val fixture = PlaybackFixture(loggedIn = false) {
            """{"code":200,"data":[{"id":34380473,"url":"https://m701.music.126.net/trial.mp3","br":128000,"size":480664,"md5":"t1","code":200,"expi":1200,"type":"mp3","encodeType":"mp3","level":"standard","sr":44100,"time":30040,"freeTrialInfo":{"start":15,"end":45}}]}"""
        }
        fixture.use { f ->
            val source = f.repo.source(
                Song(id = 34380473L, name = "TrialSong", musicSource = MusicSource.NETEASE),
                AudioQuality.AUTO,
            )
            assertTrue(source.preview)
            assertEquals(15_000L, source.clipStartMs)
            assertEquals(30040L, source.durationMs)
            assertEquals("standard", source.level)
            val diag = f.logs.firstOrNull { it.startsWith("NetEase playback ") }
            assertNotNull(diag)
            assertTrue(diag!!.contains("trial=true"))
            assertTrue(diag.contains("localAuth=false"))
        }
    }

    @Test
    fun fixedSpatialFallbackQualityOnlyTriggersOnceForNeteaseSpatialTiers() {
        val localIdle = PlayerState(mode = PlayerMode.LOCAL, resolving = false)
        assertEquals(
            AudioQuality.JYMASTER,
            fixedSpatialFallbackQuality(
                musicSource = MusicSource.NETEASE,
                requestedQuality = AudioQuality.VIVID,
                playingLevel = "vivid",
                sameTrack = true,
                state = localIdle,
                alreadyRetried = false,
            ),
        )
        assertEquals(
            AudioQuality.JYMASTER,
            fixedSpatialFallbackQuality(
                musicSource = MusicSource.NETEASE,
                requestedQuality = AudioQuality.DOLBY,
                playingLevel = "dolby",
                sameTrack = true,
                state = localIdle,
                alreadyRetried = false,
            ),
        )
        assertEquals(
            AudioQuality.JYMASTER,
            fixedSpatialFallbackQuality(
                musicSource = MusicSource.NETEASE,
                requestedQuality = AudioQuality.SKY,
                playingLevel = "sky",
                sameTrack = true,
                state = localIdle,
                alreadyRetried = false,
            ),
        )
        // Must not loop after already retried.
        assertNull(
            fixedSpatialFallbackQuality(
                musicSource = MusicSource.NETEASE,
                requestedQuality = AudioQuality.VIVID,
                playingLevel = "vivid",
                sameTrack = true,
                state = localIdle,
                alreadyRetried = true,
            ),
        )
        // Must not fire for non-spatial quality, other platforms, or while resolving.
        assertNull(
            fixedSpatialFallbackQuality(
                musicSource = MusicSource.NETEASE,
                requestedQuality = AudioQuality.LOSSLESS,
                playingLevel = "lossless",
                sameTrack = true,
                state = localIdle,
                alreadyRetried = false,
            ),
        )
        assertNull(
            fixedSpatialFallbackQuality(
                musicSource = MusicSource.QQ_MUSIC,
                requestedQuality = AudioQuality.DOLBY,
                playingLevel = "dolby",
                sameTrack = true,
                state = localIdle,
                alreadyRetried = false,
            ),
        )
        assertNull(
            fixedSpatialFallbackQuality(
                musicSource = MusicSource.NETEASE,
                requestedQuality = AudioQuality.VIVID,
                playingLevel = "vivid",
                sameTrack = true,
                state = localIdle.copy(resolving = true),
                alreadyRetried = false,
            ),
        )
    }

    @Test
    fun neteasePlaybackNoticeExplainsMissingLocalLoginAndSpatialFallback() {
        val previewInfo = AudioStreamInfo(label = "标准", preview = true, level = "standard")
        val noLoginNotice = neteasePlaybackNotice(
            isNetease = true,
            directProvider = true,
            selected = AudioQuality.AUTO,
            info = previewInfo,
            localLoggedIn = false,
            localStale = false,
        )
        assertNotNull(noLoginNotice)
        assertTrue(noLoginNotice!!.contains("本机登录网易云账号"))

        val staleNotice = neteasePlaybackNotice(
            isNetease = true,
            directProvider = true,
            selected = AudioQuality.AUTO,
            info = previewInfo,
            localLoggedIn = true,
            localStale = true,
        )
        assertNotNull(staleNotice)
        assertTrue(staleNotice!!.contains("本机登录网易云账号"))

        val loggedInPreviewNotice = neteasePlaybackNotice(
            isNetease = true,
            directProvider = true,
            selected = AudioQuality.AUTO,
            info = previewInfo,
            localLoggedIn = true,
            localStale = false,
        )
        assertNotNull(loggedInPreviewNotice)
        assertTrue(loggedInPreviewNotice!!.contains("会员或歌曲版权权限"))

        val spatialFallbackNotice = neteasePlaybackNotice(
            isNetease = true,
            directProvider = true,
            selected = AudioQuality.VIVID,
            info = AudioStreamInfo(label = "超清母带", preview = false, level = "jymaster", requestedLevel = "vivid"),
            localLoggedIn = true,
            localStale = false,
        )
        assertNotNull(spatialFallbackNotice)
        assertTrue(spatialFallbackNotice!!.contains("暂不支持${AudioQuality.VIVID.label}"))

        assertNull(
            neteasePlaybackNotice(
                isNetease = true,
                directProvider = true,
                selected = AudioQuality.AUTO,
                info = previewInfo.copy(matched = true),
                localLoggedIn = false,
                localStale = false,
            ),
        )
        assertNull(
            neteasePlaybackNotice(
                isNetease = false,
                directProvider = true,
                selected = AudioQuality.VIVID,
                info = previewInfo,
                localLoggedIn = false,
                localStale = false,
            ),
        )
    }

    @Test
    fun translateStreamTransitionPositionPreservesSongPositionAcrossPreviewTransitions() {
        // Preview starting at 15s played to 10s represents 25s in the full recording.
        assertEquals(
            25_000L,
            translateStreamTransitionPosition(
                positionMs = 10_000L,
                outgoingPreview = true,
                outgoingClipStartMs = 15_000L,
                incomingPreview = false,
                incomingClipStartMs = 0L,
                incomingDurationMs = 215_000L,
            ),
        )
        // Preview starting at 15s upgraded at position 0 preserves the 15s mark.
        assertEquals(
            15_000L,
            translateStreamTransitionPosition(
                positionMs = 0L,
                outgoingPreview = true,
                outgoingClipStartMs = 15_000L,
                incomingPreview = false,
                incomingClipStartMs = 0L,
                incomingDurationMs = 215_000L,
            ),
        )
        // Preview starting at 0s keeps the same position when upgraded.
        assertEquals(
            10_000L,
            translateStreamTransitionPosition(
                positionMs = 10_000L,
                outgoingPreview = true,
                outgoingClipStartMs = 0L,
                incomingPreview = false,
                incomingClipStartMs = 0L,
                incomingDurationMs = 215_000L,
            ),
        )
        // If login still yields the same preview window (e.g. non-VIP account), do not jump forward.
        assertEquals(
            10_000L,
            translateStreamTransitionPosition(
                positionMs = 10_000L,
                outgoingPreview = true,
                outgoingClipStartMs = 15_000L,
                incomingPreview = true,
                incomingClipStartMs = 15_000L,
                incomingDurationMs = 30_000L,
            ),
        )
        // Full track downgraded to a preview window maps inside the slice or resets to 0 if outside.
        assertEquals(
            10_000L,
            translateStreamTransitionPosition(
                positionMs = 25_000L,
                outgoingPreview = false,
                outgoingClipStartMs = 0L,
                incomingPreview = true,
                incomingClipStartMs = 15_000L,
                incomingDurationMs = 30_000L,
            ),
        )
        assertEquals(
            0L,
            translateStreamTransitionPosition(
                positionMs = 120_000L,
                outgoingPreview = false,
                outgoingClipStartMs = 0L,
                incomingPreview = true,
                incomingClipStartMs = 15_000L,
                incomingDurationMs = 30_000L,
            ),
        )
        // Full-to-full keeps position unchanged; preview-to-full clamps to incoming duration.
        assertEquals(
            42_000L,
            translateStreamTransitionPosition(
                positionMs = 42_000L,
                outgoingPreview = false,
                outgoingClipStartMs = 0L,
                incomingPreview = false,
                incomingClipStartMs = 0L,
                incomingDurationMs = 215_000L,
            ),
        )
        assertEquals(
            40_000L,
            translateStreamTransitionPosition(
                positionMs = 30_000L,
                outgoingPreview = true,
                outgoingClipStartMs = 15_000L,
                incomingPreview = false,
                incomingClipStartMs = 0L,
                incomingDurationMs = 40_000L,
            ),
        )
    }

    private companion object {
        fun String.hexToBytes(): ByteArray {
            val out = ByteArray(length / 2)
            for (i in out.indices) {
                out[i] = substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            return out
        }
    }
}
