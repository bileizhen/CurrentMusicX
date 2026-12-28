package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.qqmusic.QqDirectMusicClient
import io.github.currencortex.music.data.qqmusic.QqMusicRepository
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class QqLyricsTranslationTest {
    private fun b64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun qrcXml(content: String): String =
        """<?xml version="1.0" encoding="utf-8"?><QrcInfos><LyricInfo LyricCount="1"><Lyric_1 LyricType="1" LyricContent="$content"/></LyricInfo></QrcInfos>"""

    @Test fun searchUsesLiteMusicuAndFallsBackToLegacySearch() = runBlocking {
        val server = MockWebServer()
        val failMusicu = java.util.concurrent.atomic.AtomicBoolean(false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    path.endsWith("/musicu.fcg") && failMusicu.get() ->
                        MockResponse().setResponseCode(500).setBody("error")
                    path.endsWith("/musicu.fcg") -> {
                        val body = request.body.readUtf8()
                        assertTrue(body.contains("DoSearchForQQMusicLite"))
                        MockResponse().setHeader("Content-Type", "application/json").setBody(
                            """
                            {"code":0,"req":{"code":0,"data":{"body":{"item_song":[
                              {"mid":"001AdB7w12o1XY","id":635041270,"name":"星降る海","interval":253,
                               "singer":[{"name":"Aqu3ra"},{"name":"早見沙織"}],
                               "album":{"mid":"000GFM7M3igU02","name":"超かぐや姫！"}}
                            ]}}}}
                            """.trimIndent()
                        )
                    }
                    path.endsWith("/soso/fcgi-bin/search_for_qq_cp") ->
                        MockResponse().setHeader("Content-Type", "application/json").setBody(
                            """
                            {"code":0,"retcode":0,"subcode":0,"data":{"song":{"list":[
                              {"songmid":"004UgE7o1Gvsui","songid":635041291,"songname":"Reply","interval":269,
                               "singer":[{"name":"livetune"}],"albumname":"超かぐや姫！","albummid":"000GFM7M3igU02"}
                            ]}}}
                            """.trimIndent()
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val source = QqLyricsMatchSource(
                baseUrl = server.url("/").toString(),
                musicuUrl = server.url("/musicu.fcg").toString(),
            )
            val lite = source.search("星降る海 - Aqu3ra")
            assertEquals(1, lite.size)
            assertEquals("001AdB7w12o1XY", lite[0].id)
            assertEquals("635041270", lite[0].reference)
            assertEquals("Aqu3ra, 早見沙織", lite[0].artists)
            assertEquals(253_000L, lite[0].durationMs)

            failMusicu.set(true)
            val fallback = source.search("Reply - livetune")
            assertEquals(1, fallback.size)
            assertEquals("004UgE7o1Gvsui", fallback[0].id)
        } finally {
            server.shutdown()
        }
    }

    @Test fun playLyricInfoAlignsQrcAndStripsCopyrightAndSlashPlaceholders() = runBlocking {
        val qrc = qrcXml(
            "[1331,15]词(1331,5)：(1336,5)A(1341,5)\n" +
                "[1348,15]曲(1348,5)：(1353,5)A(1358,5)\n" +
                "[1370,1500]星(1370,500)降(1870,500)る(2370,500)\n" +
                "[7255,1000]僕(7255,500)ら(7755,500)"
        )
        val trans = "[00:00.00]TME享有本翻译作品的著作权\n" +
            "[00:01.330]//\n" +
            "[00:01.340]／／\n" +
            "[00:01.370]群星坠落\n" +
            "[00:07.250]我们相遇"
        val roma = "[1370,1500]ho(1370,500)shi(1870,500)fu(2370,500)\n" +
            "[7255,1000]bo(7255,500)ku(7755,500)"
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.requestUrl?.encodedPath.orEmpty().endsWith("/musicu.fcg")) {
                    return MockResponse().setResponseCode(404)
                }
                val json = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val param = json["req"]!!.jsonObject["param"]!!.jsonObject
                assertEquals("001AdB7w12o1XY", param["songMID"]!!.jsonPrimitive.content)
                assertEquals("1", param["qrc"]!!.jsonPrimitive.content)
                assertEquals("1", param["trans"]!!.jsonPrimitive.content)
                assertEquals("1", param["roma"]!!.jsonPrimitive.content)
                return MockResponse().setHeader("Content-Type", "application/json").setBody(
                    buildJsonObject {
                        put("code", 0)
                        put("req", buildJsonObject {
                            put("code", 0)
                            put("data", buildJsonObject {
                                put("qrc", 1)
                                put("lyric", qrc)
                                put("trans", b64(trans))
                                put("roma", b64(roma))
                            })
                        })
                    }.toString()
                )
            }
        }
        server.start()
        try {
            val source = QqLyricsMatchSource(
                baseUrl = server.url("/").toString(),
                musicuUrl = server.url("/musicu.fcg").toString(),
            )
            val doc = source.load(
                LyricsCandidate(LyricsMatchSource.QQ_MUSIC, "001AdB7w12o1XY", "星降る海", "Aqu3ra", "", 253_000L, "635041270")
            )
            assertEquals("QRC", doc.metadata.format)
            assertEquals("QQ Music QRC", doc.metadata.source)
            assertEquals(listOf("", "", "群星坠落", "我们相遇"), doc.lines.map { it.translation })
            assertEquals(listOf("", "", "hoshifu", "boku"), doc.lines.map { it.romanization })
            assertTrue(doc.lines[2].words.isNotEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test fun playLyricInfoFailureFallsBackToLegacyQrcAndLrc() = runBlocking {
        val server = MockWebServer()
        val mode = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    path.endsWith("/musicu.fcg") -> MockResponse().setResponseCode(500)
                    path.endsWith("/qqmusic/fcgi-bin/lyric_download.fcg") && mode.get() == 0 -> {
                        val xml = """
                            <result>
                              <content><![CDATA[${qrcXml("[1000,500]君(1000,250)へ(1250,250)")}]]></content>
                              <contentts><![CDATA[[00:00.00]TME享有本翻译作品的著作权
                            [00:01.005]致你]]></contentts>
                            </result>
                        """.trimIndent()
                        MockResponse().setHeader("Content-Type", "text/xml").setBody(xml)
                    }
                    path.endsWith("/qqmusic/fcgi-bin/lyric_download.fcg") -> MockResponse().setResponseCode(500)
                    path.endsWith("/lyric/fcgi-bin/fcg_query_lyric_new.fcg") ->
                        MockResponse().setHeader("Content-Type", "application/json").setBody(
                            buildJsonObject {
                                put("code", 0)
                                put("lyric", b64("[00:01.000]Hello\n[00:03.000]World"))
                                put("trans", b64("[00:00.00]TME享有本翻译作品的著作权\n[00:01.180]你好\n[00:03.220]世界"))
                            }.toString()
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val source = QqLyricsMatchSource(
                baseUrl = server.url("/").toString(),
                musicuUrl = server.url("/musicu.fcg").toString(),
            )
            val candidate = LyricsCandidate(LyricsMatchSource.QQ_MUSIC, "001AdB7w12o1XY", "Song", "Artist", "", 0, "635041270")
            val qrcDoc = source.load(candidate)
            assertEquals(listOf("致你"), qrcDoc.lines.map { it.translation })

            mode.set(1)
            val lrcDoc = source.load(candidate)
            assertEquals("LRC", lrcDoc.metadata.format)
            assertEquals(listOf("你好", "世界"), lrcDoc.lines.map { it.translation })
        } finally {
            server.shutdown()
        }
    }

    @Test fun onlineMatcherSkipsSearchForKnownQqSongId() = runBlocking {
        val searchCalls = AtomicInteger(0)
        val loadCalls = AtomicInteger(0)
        val qrcDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml("[1000,500]星(1000,250)空(1250,250)"),
            transRaw = "[00:01.005]星空之下",
            romaRaw = "",
            isQrcHint = true,
            source = "QQ Music QRC",
        )
        val matcher = OnlineLyricsMatcher(
            searchNetease = { emptyList() },
            loadNetease = { error("should not load netease") },
            additionalSources = mapOf(
                LyricsMatchSource.QQ_MUSIC to LyricsMatchAdapter(
                    search = { searchCalls.incrementAndGet(); emptyList() },
                    load = { candidate ->
                        loadCalls.incrementAndGet()
                        assertEquals("001AdB7w12o1XY", candidate.id)
                        assertEquals("635041270", candidate.reference)
                        qrcDoc
                    },
                )
            ),
        )
        val song = Song(
            id = 123L,
            name = "星降る海",
            artists = "Aqu3ra",
            musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef(mid = "001AdB7w12o1XY", songId = 635041270L),
        )
        val result = matcher.bestMatchDetailed(song)
        assertEquals(0, searchCalls.get())
        assertEquals(1, loadCalls.get())
        assertEquals(listOf("星空之下"), result?.saved?.document?.lines?.map { it.translation })
        assertTrue(result?.assessment?.metadataReliable == true)
    }

    @Test fun directClientAndRepositoryParseQrcLrcAndProxyPayloads() = runBlocking {
        val server = MockWebServer()
        val mode = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val key = "music.musichallSong.PlayLyricInfo.GetPlayLyricInfo"
                val data = if (mode.get() == 0) {
                    buildJsonObject {
                        put("qrc", 1)
                        put("lyric", qrcXml("[1000,600]さ(1000,300)くら(1300,300)"))
                        put("trans", b64("[00:00.00]腾讯音乐享有本翻译作品的著作权\n[00:01.006]樱花"))
                        put("roma", b64("[1000,600]sa(1000,300)ku(1300,300)"))
                    }
                } else {
                    buildJsonObject {
                        put("qrc", 0)
                        put("lyric", b64("[00:01.000]Hello\n[00:04.000]Sky"))
                        put("trans", b64("[00:01.200]你好\n[00:04.250]天空"))
                        put("roma", "")
                    }
                }
                return MockResponse().setHeader("Content-Type", "application/json").setBody(
                    buildJsonObject {
                        put("code", 0)
                        put(key, buildJsonObject {
                            put("code", 0)
                            put("data", data)
                        })
                    }.toString()
                )
            }
        }
        server.start()
        try {
            val direct = QqDirectMusicClient(
                baseClient = OkHttpClient(),
                cgiUrl = server.url("/cgi-bin/musicu.fcg").toString(),
            )
            val repo = QqMusicRepository(
                api = ApiClient({ "https://example.invalid" }, { null }, {}),
                owner = { RequestSession("https://example.invalid", null) },
                direct = direct,
            )
            val song = Song(
                id = 1L,
                name = "さくら",
                musicSource = MusicSource.QQ_MUSIC,
                qqMusic = QqMusicTrackRef(mid = "001AdB7w12o1XY"),
            )
            val qrcDoc = repo.lyrics(song)
            assertEquals("QRC", qrcDoc.metadata.format)
            assertEquals(listOf("樱花"), qrcDoc.lines.map { it.translation })
            assertEquals(listOf("saku"), qrcDoc.lines.map { it.romanization })
            assertEquals(2, qrcDoc.lines.single().words.size)

            mode.set(1)
            val lrcDoc = repo.lyrics(song)
            assertEquals("LRC", lrcDoc.metadata.format)
            assertEquals(listOf("你好", "天空"), lrcDoc.lines.map { it.translation })

            // Server-proxy normalized payload must still go through LyricsParser unchanged
            val proxyDoc = QqLyricsDecoder.parseDirectPayload(
                Json.parseToJsonElement(
                    """{"source":"lddc:qm","wordLevel":true,"lines":[{"t":1000,"txt":"Hi","trans":"嗨","roma":"hai"}]}"""
                ).jsonObject
            )
            assertEquals("lddc:qm", proxyDoc.metadata.source)
            assertEquals(listOf("嗨"), proxyDoc.lines.map { it.translation })
        } finally {
            server.shutdown()
        }
    }
}
