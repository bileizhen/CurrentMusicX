package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.qqmusic.QqDirectMusicClient
import io.github.currencortex.music.data.qqmusic.QqMusicRepository
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class QqLyricsTranslationTest {
    private fun b64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun qrcXml(content: String): String =
        """<?xml version="1.0" encoding="utf-8"?><QrcInfos><LyricInfo LyricCount="1"><Lyric_1 LyricType="1" LyricContent="$content"/></LyricInfo></QrcInfos>"""

    private fun directClient(): OkHttpClient = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()

    @Test fun searchUsesLiteMusicuAndFallsBackToLegacySearch() = runBlocking {
        val failMusicu = AtomicBoolean(false)
        LocalHttpTestServer { request ->
            when {
                request.path.endsWith("/musicu.fcg") && failMusicu.get() ->
                    LocalHttpResponse(code = 500, body = "error", contentType = "text/plain; charset=utf-8")
                request.path.endsWith("/musicu.fcg") -> {
                    assertTrue(request.body.contains("DoSearchForQQMusicLite"))
                    LocalHttpResponse(
                        body = """
                            {"code":0,"req":{"code":0,"data":{"body":{"item_song":[
                              {"mid":"001AdB7w12o1XY","id":635041270,"name":"星降る海","interval":253,
                               "singer":[{"name":"Aqu3ra"},{"name":"早見沙織"}],
                               "album":{"mid":"000GFM7M3igU02","name":"超かぐや姫！"}}
                            ]}}}}
                        """.trimIndent()
                    )
                }
                request.path.endsWith("/soso/fcgi-bin/search_for_qq_cp") ->
                    LocalHttpResponse(
                        body = """
                            {"code":0,"retcode":0,"subcode":0,"data":{"song":{"list":[
                              {"songmid":"004UgE7o1Gvsui","songid":635041291,"songname":"Reply","interval":269,
                               "singer":[{"name":"livetune"}],"albumname":"超かぐや姫！","albummid":"000GFM7M3igU02"}
                            ]}}}
                        """.trimIndent()
                    )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }.use { server ->
            val source = QqLyricsMatchSource(
                client = directClient(),
                baseUrl = server.url("/"),
                musicuUrl = server.url("/musicu.fcg"),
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
        }
    }

    @Test fun stalledLiteSearchTimesOutAndFallsBackWithinAutoMatchBudget() = runBlocking {
        val releaseStall = CountDownLatch(1)
        val musicuCalls = AtomicInteger(0)
        val legacyCalls = AtomicInteger(0)
        LocalHttpTestServer { request ->
            if (request.path.endsWith("/musicu.fcg")) {
                musicuCalls.incrementAndGet()
                releaseStall.await(5, TimeUnit.SECONDS)
            }
            LocalHttpResponse(code = 504, body = "timeout", contentType = "text/plain; charset=utf-8")
        }.use { stalledMusicu ->
            LocalHttpTestServer { request ->
                when {
                    request.path.endsWith("/soso/fcgi-bin/search_for_qq_cp") -> {
                        legacyCalls.incrementAndGet()
                        LocalHttpResponse(
                            body = """
                                {"code":0,"retcode":0,"subcode":0,"data":{"song":{"list":[
                                  {"songmid":"004UgE7o1Gvsui","songid":635041291,"songname":"Reply","interval":269,
                                   "singer":[{"name":"livetune"}],"albumname":"超かぐや姫！","albummid":"000GFM7M3igU02"}
                                ]}}}
                            """.trimIndent()
                        )
                    }
                    else -> LocalHttpResponse(code = 404, body = "")
                }
            }.use { legacyServer ->
                try {
                    val source = QqLyricsMatchSource(
                        client = directClient(),
                        baseUrl = legacyServer.url("/"),
                        musicuUrl = stalledMusicu.url("/musicu.fcg"),
                    )
                    val qrcDoc = QqLyricsDecoder.parseDocument(
                        mainRaw = qrcXml("[1000,500]星(1000,250)空(1250,250)"),
                        transRaw = "[00:01.000]星空",
                        romaRaw = "",
                        source = "QQ Music QRC",
                    )
                    val matcher = OnlineLyricsMatcher(
                        searchNetease = { emptyList() },
                        loadNetease = { error("should not load netease") },
                        additionalSources = mapOf(
                            LyricsMatchSource.QQ_MUSIC to LyricsMatchAdapter(
                                search = source::search,
                                load = { qrcDoc },
                            )
                        ),
                    )
                    val song = Song(
                        id = 999L,
                        name = "Reply",
                        artists = "livetune",
                        durationMs = 269_000L,
                        musicSource = MusicSource.LOCAL,
                    )
                    val matched = matcher.bestMatchDetailed(song, preferred = LyricsMatchSource.QQ_MUSIC)
                    assertEquals(1, musicuCalls.get())
                    assertEquals(1, legacyCalls.get())
                    assertEquals("004UgE7o1Gvsui", matched?.candidate?.id)
                    assertEquals(listOf("星空"), matched?.saved?.document?.lines?.map { it.translation })
                } finally {
                    releaseStall.countDown()
                }
            }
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
        LocalHttpTestServer { request ->
            if (!request.path.endsWith("/musicu.fcg")) {
                return@LocalHttpTestServer LocalHttpResponse(code = 404, body = "")
            }
            val json = Json.parseToJsonElement(request.body).jsonObject
            val param = json["req"]!!.jsonObject["param"]!!.jsonObject
            assertEquals("001AdB7w12o1XY", param["songMID"]!!.jsonPrimitive.content)
            assertEquals("1", param["qrc"]!!.jsonPrimitive.content)
            assertEquals("1", param["trans"]!!.jsonPrimitive.content)
            assertEquals("1", param["roma"]!!.jsonPrimitive.content)
            LocalHttpResponse(
                body = buildJsonObject {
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
        }.use { server ->
            val source = QqLyricsMatchSource(
                client = directClient(),
                baseUrl = server.url("/"),
                musicuUrl = server.url("/musicu.fcg"),
            )
            val doc = source.load(
                LyricsCandidate(LyricsMatchSource.QQ_MUSIC, "001AdB7w12o1XY", "星降る海", "Aqu3ra", "", 253_000L, "635041270")
            )
            assertEquals("QRC", doc.metadata.format)
            assertEquals("QQ Music QRC", doc.metadata.source)
            assertEquals(listOf("", "", "群星坠落", "我们相遇"), doc.lines.map { it.translation })
            assertEquals(listOf("", "", "hoshifu", "boku"), doc.lines.map { it.romanization })
            assertTrue(doc.lines[2].words.isNotEmpty())
        }
    }

    @Test fun playLyricInfoFailureFallsBackToLegacyQrcAndLrc() = runBlocking {
        val mode = AtomicInteger(0)
        LocalHttpTestServer { request ->
            when {
                request.path.endsWith("/musicu.fcg") ->
                    LocalHttpResponse(code = 500, body = "error", contentType = "text/plain; charset=utf-8")
                request.path.endsWith("/qqmusic/fcgi-bin/lyric_download.fcg") && mode.get() == 0 -> {
                    val xml = """
                        <result>
                          <content><![CDATA[${qrcXml("[1000,500]君(1000,250)へ(1250,250)")}]]></content>
                          <contentts><![CDATA[[00:00.00]TME享有本翻译作品的著作权
                        [00:01.005]致你]]></contentts>
                        </result>
                    """.trimIndent()
                    LocalHttpResponse(body = xml, contentType = "text/xml; charset=utf-8")
                }
                request.path.endsWith("/qqmusic/fcgi-bin/lyric_download.fcg") ->
                    LocalHttpResponse(code = 500, body = "error", contentType = "text/plain; charset=utf-8")
                request.path.endsWith("/lyric/fcgi-bin/fcg_query_lyric_new.fcg") ->
                    LocalHttpResponse(
                        body = buildJsonObject {
                            put("code", 0)
                            put("lyric", b64("[00:01.000]Hello\n[00:03.000]World"))
                            put("trans", b64("[00:00.00]TME享有本翻译作品的著作权\n[00:01.180]你好\n[00:03.220]世界"))
                        }.toString()
                    )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }.use { server ->
            val source = QqLyricsMatchSource(
                client = directClient(),
                baseUrl = server.url("/"),
                musicuUrl = server.url("/musicu.fcg"),
            )
            val candidate = LyricsCandidate(LyricsMatchSource.QQ_MUSIC, "001AdB7w12o1XY", "Song", "Artist", "", 0, "635041270")
            val qrcDoc = source.load(candidate)
            assertEquals(listOf("致你"), qrcDoc.lines.map { it.translation })

            mode.set(1)
            val lrcDoc = source.load(candidate)
            assertEquals("LRC", lrcDoc.metadata.format)
            assertEquals(listOf("你好", "世界"), lrcDoc.lines.map { it.translation })
        }
    }

    @Test fun onlineMatcherSkipsSearchForKnownQqSongId() = runBlocking {
        val searchCalls = AtomicInteger(0)
        val loadCalls = AtomicInteger(0)
        val qrcDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml("[1000,500]星(1000,250)空(1250,250)"),
            transRaw = "[00:01.005]星空之下",
            romaRaw = "",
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
        val mode = AtomicInteger(0)
        val seenParamKeys = mutableListOf<Pair<String?, String?>>()
        LocalHttpTestServer { request ->
            val key = "music.musichallSong.PlayLyricInfo.GetPlayLyricInfo"
            val reqJson = Json.parseToJsonElement(request.body).jsonObject
            val param = reqJson[key]!!.jsonObject["param"]!!.jsonObject
            seenParamKeys += (param["songMID"]?.jsonPrimitive?.content to param["songID"]?.jsonPrimitive?.content)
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
            LocalHttpResponse(
                body = buildJsonObject {
                    put("code", 0)
                    put(key, buildJsonObject {
                        put("code", 0)
                        put("data", data)
                    })
                }.toString()
            )
        }.use { server ->
            val direct = QqDirectMusicClient(
                baseClient = directClient(),
                cgiUrl = server.url("/cgi-bin/musicu.fcg"),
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
            val numericLeadingZeroMidSong = Song(
                id = 2L,
                name = "Hello",
                musicSource = MusicSource.QQ_MUSIC,
                qqMusic = QqMusicTrackRef(mid = "00123456789012"),
            )
            val lrcDoc = repo.lyrics(numericLeadingZeroMidSong)
            assertEquals("LRC", lrcDoc.metadata.format)
            assertEquals(listOf("你好", "天空"), lrcDoc.lines.map { it.translation })
            // Leading-zero all-digit MID must stay songMID rather than being coerced to songID.
            assertEquals("00123456789012" to null, seenParamKeys.last())

            // Server-proxy normalized payload must still go through LyricsParser unchanged
            val proxyDoc = QqLyricsDecoder.parseDirectPayload(
                Json.parseToJsonElement(
                    """{"source":"lddc:qm","wordLevel":true,"lines":[{"t":1000,"txt":"Hi","trans":"嗨","roma":"hai"}]}"""
                ).jsonObject
            )
            assertEquals("lddc:qm", proxyDoc.metadata.source)
            assertEquals(listOf("嗨"), proxyDoc.lines.map { it.translation })
        }
    }

    @Test fun alignmentLocksExactAndCloserMatchesBeforeToleranceFallback() {
        val exactDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]作词：A\n[00:01.200]Hello",
            transRaw = "[00:01.200]你好",
            romaRaw = "[00:01.200]he-llo",
            source = "QQ Music",
        )
        assertEquals(listOf("", "你好"), exactDoc.lines.map { it.translation })
        assertEquals(listOf("", "he-llo"), exactDoc.lines.map { it.romanization })

        val closerDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]作词：A\n[00:01.200]Hello",
            transRaw = "[00:01.220]你好",
            romaRaw = "[00:01.220]he-llo",
            source = "QQ Music",
        )
        assertEquals(listOf("", "你好"), closerDoc.lines.map { it.translation })
        assertEquals(listOf("", "he-llo"), closerDoc.lines.map { it.romanization })

        // QRC without "//" placeholders must also keep translations 1-to-1 on the exact lyric line.
        val qrcNoPlaceholder = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml(
                "[1331,15]词(1331,5)：(1336,5)A(1341,5)\n" +
                    "[1348,15]曲(1348,5)：(1353,5)A(1358,5)\n" +
                    "[1370,1500]星(1370,500)降(1870,500)る(2370,500)"
            ),
            transRaw = "[00:01.370]群星坠落",
            romaRaw = "[00:01.370]hoshifuru",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("", "", "群星坠落"), qrcNoPlaceholder.lines.map { it.translation })
        assertEquals(listOf("", "", "hoshifuru"), qrcNoPlaceholder.lines.map { it.romanization })
    }

    @Test fun alignmentPreservesOrderForEqualTimestampLinesAndInlineTranslations() {
        val equalTimestampDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]First\n[00:01.000]Second",
            transRaw = "[00:01.050]第一\n[00:01.050]第二",
            romaRaw = "",
            source = "QQ Music",
        )
        assertEquals(listOf("第一", "第二"), equalTimestampDoc.lines.map { it.translation })

        val singleAuxEqualTimestampDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]First\n[00:01.000]Second",
            transRaw = "[00:01.050]第一",
            romaRaw = "",
            source = "QQ Music",
        )
        assertEquals(listOf("第一", ""), singleAuxEqualTimestampDoc.lines.map { it.translation })

        val singleMainEqualAuxBeforeDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]Only",
            transRaw = "[00:00.950]第一\n[00:00.950]第二",
            romaRaw = "[00:00.950]//",
            source = "QQ Music",
        )
        assertEquals(listOf("第一"), singleMainEqualAuxBeforeDoc.lines.map { it.translation })
        assertEquals(listOf(""), singleMainEqualAuxBeforeDoc.lines.map { it.romanization })

        val inlineAnchorReservedDoc = QqLyricsDecoder.parseDirectPayload(
            buildJsonObject {
                put("lrc", "[00:01.000]First[tr]一[/tr]\n[00:01.100]Second")
                put("tlyric", "[00:01.000]一")
                put("source", "QQ 音乐直连")
            }
        )
        assertEquals(listOf("一", ""), inlineAnchorReservedDoc.lines.map { it.translation })

        val inlinePlusSecondAuxDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]First[tr]内联译文[/tr]\n[00:01.100]Second",
            transRaw = "[00:01.000]外部译文\n[00:01.120]第二译文",
            romaRaw = "",
            source = "QQ Music",
        )
        assertEquals(listOf("内联译文", "第二译文"), inlinePlusSecondAuxDoc.lines.map { it.translation })
    }

    @Test fun directClientBoundsStalledPlayLyricInfoAndFallsBackToLegacyPromptly() = runBlocking {
        val releaseStall = CountDownLatch(1)
        val playLyricCalls = AtomicInteger(0)
        val legacyCalls = AtomicInteger(0)
        LocalHttpTestServer {
            playLyricCalls.incrementAndGet()
            releaseStall.await(10, TimeUnit.SECONDS)
            LocalHttpResponse(code = 504, body = "timeout", contentType = "text/plain; charset=utf-8")
        }.use { stalledCgi ->
            LocalHttpTestServer {
                legacyCalls.incrementAndGet()
                LocalHttpResponse(
                    body = buildJsonObject {
                        put("code", 0)
                        put("lyric", b64("[00:01.000]Fallback Line"))
                        put("trans", b64("[00:01.000]回退翻译"))
                    }.toString()
                )
            }.use { legacyServer ->
                try {
                    // Simulate AppContainer's long-timeout base client (75s read / 90s call).
                    val longTimeoutBase = OkHttpClient.Builder()
                        .proxy(Proxy.NO_PROXY)
                        .readTimeout(75, TimeUnit.SECONDS)
                        .callTimeout(90, TimeUnit.SECONDS)
                        .build()
                    val direct = QqDirectMusicClient(
                        baseClient = longTimeoutBase,
                        cgiUrl = stalledCgi.url("/cgi-bin/musicu.fcg"),
                        legacyLyricUrl = legacyServer.url("/lyric/fcgi-bin/fcg_query_lyric_new.fcg"),
                        lyricPrimaryTimeoutMillis = 800L,
                    )
                    val repo = QqMusicRepository(
                        api = ApiClient({ "https://example.invalid" }, { null }, {}),
                        owner = { RequestSession("https://example.invalid", null) },
                        direct = direct,
                    )
                    val song = Song(
                        id = 7L,
                        name = "Fallback",
                        musicSource = MusicSource.QQ_MUSIC,
                        qqMusic = QqMusicTrackRef(mid = "001AdB7w12o1XY"),
                    )
                    val startNs = System.nanoTime()
                    val doc = repo.lyrics(song)
                    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
                    assertEquals(1, playLyricCalls.get())
                    assertEquals(1, legacyCalls.get())
                    assertTrue("Expected prompt fallback (< 3000ms), got ${elapsedMs}ms", elapsedMs < 3_000L)
                    assertEquals(listOf("Fallback Line"), doc.lines.map { it.text })
                    assertEquals(listOf("回退翻译"), doc.lines.map { it.translation })
                } finally {
                    releaseStall.countDown()
                }
            }
        }
    }

    @Test fun alignmentKeepsChronologicalOrderWithoutCrossingAndPreservesDuplicateAuxRows() {
        // Closely spaced lines with a uniform +100ms auxiliary offset must never cross into ["二", "一"].
        val shiftedOrderDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]First\n[00:01.150]Second",
            transRaw = "[00:01.100]一\n[00:01.250]二",
            romaRaw = "[00:01.100]yi\n[00:01.250]er",
            source = "QQ Music",
        )
        assertEquals(listOf("一", "二"), shiftedOrderDoc.lines.map { it.translation })
        assertEquals(listOf("yi", "er"), shiftedOrderDoc.lines.map { it.romanization })

        // Duplicate identical auxiliary LRC rows for simultaneous QRC vocal lines must not be collapsed.
        val simultaneousDuplicateAuxDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml(
                "[1000,500]A(1000,500)\n" +
                    "[1000,500]B(1000,500)"
            ),
            transRaw = "[00:01.000]你好\n[00:01.000]你好",
            romaRaw = "[00:01.000]ni hao\n[00:01.000]ni hao",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("你好", "你好"), simultaneousDuplicateAuxDoc.lines.map { it.translation })
        assertEquals(listOf("ni hao", "ni hao"), simultaneousDuplicateAuxDoc.lines.map { it.romanization })

        // Single shared exact-timestamp auxiliary row also populates simultaneous vocal lines.
        val simultaneousSharedAuxDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml(
                "[1000,500]Vocal1(1000,500)\n" +
                    "[1000,500]Vocal2(1000,500)"
            ),
            transRaw = "[00:01.000]合唱",
            romaRaw = "[00:01.000]he chang",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("合唱", "合唱"), simultaneousSharedAuxDoc.lines.map { it.translation })
        assertEquals(listOf("he chang", "he chang"), simultaneousSharedAuxDoc.lines.map { it.romanization })

        // Duplicate "//" anchors at the same timestamp keep both credit rows anchored without stealing the next line.
        val duplicateSlashAnchorsDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml(
                "[1000,10]词(1000,5)A(1005,5)\n" +
                    "[1000,10]曲(1000,5)B(1005,5)\n" +
                    "[1050,500]星(1050,250)空(1300,250)"
            ),
            transRaw = "[00:01.000]//\n[00:01.000]//\n[00:01.050]星空",
            romaRaw = "",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("", "", "星空"), duplicateSlashAnchorsDoc.lines.map { it.translation })

        // Shared single exact-timestamp anchor must reserve all simultaneous credit rows before tolerance DP.
        val sharedSlashAnchorBeforeToleranceDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml(
                "[1000,10]词(1000,5)A(1005,5)\n" +
                    "[1000,10]曲(1000,5)B(1005,5)\n" +
                    "[1050,500]星(1050,250)空(1300,250)"
            ),
            transRaw = "[00:01.000]//\n[00:01.010]星空",
            romaRaw = "[00:01.000]//\n[00:01.010]hoshizora",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("", "", "星空"), sharedSlashAnchorBeforeToleranceDoc.lines.map { it.translation })
        assertEquals(listOf("", "", "hoshizora"), sharedSlashAnchorBeforeToleranceDoc.lines.map { it.romanization })

        // Surplus duplicate auxiliary rows (exact or shifted) must not leak onto the next LRC line
        // when LyricsParser.lrc deduplicates identical main rows.
        val deduplicatedMainExactAuxDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]First\n[00:01.000]First\n[00:01.100]Second",
            transRaw = "[00:01.000]一\n[00:01.000]一",
            romaRaw = "[00:01.000]yi\n[00:01.000]yi",
            source = "QQ Music",
        )
        assertEquals(listOf("一", ""), deduplicatedMainExactAuxDoc.lines.map { it.translation })
        assertEquals(listOf("yi", ""), deduplicatedMainExactAuxDoc.lines.map { it.romanization })

        val deduplicatedMainShiftedAuxDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]First\n[00:01.000]First\n[00:01.100]Second",
            transRaw = "[00:01.005]一\n[00:01.005]一",
            romaRaw = "[00:01.005]yi\n[00:01.005]yi",
            source = "QQ Music",
        )
        assertEquals(listOf("一", ""), deduplicatedMainShiftedAuxDoc.lines.map { it.translation })
        assertEquals(listOf("yi", ""), deduplicatedMainShiftedAuxDoc.lines.map { it.romanization })

        // Distinct QRC cues (not deduplicated) must retain centisecond-rounded duplicate auxiliary rows.
        val qrcRoundedDuplicatesDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml(
                "[1001,500]A(1001,500)\n" +
                    "[1008,500]B(1008,500)"
            ),
            transRaw = "[00:01.00]你好\n[00:01.00]你好",
            romaRaw = "[00:01.00]ni hao\n[00:01.00]ni hao",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("你好", "你好"), qrcRoundedDuplicatesDoc.lines.map { it.translation })
        assertEquals(listOf("ni hao", "ni hao"), qrcRoundedDuplicatesDoc.lines.map { it.romanization })

        val qrcExactPlusRoundedDuplicatesDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml(
                "[1000,500]A(1000,500)\n" +
                    "[1008,500]B(1008,500)"
            ),
            transRaw = "[00:01.00]你好\n[00:01.00]你好",
            romaRaw = "[00:01.00]ni hao\n[00:01.00]ni hao",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("你好", "你好"), qrcExactPlusRoundedDuplicatesDoc.lines.map { it.translation })
        assertEquals(listOf("ni hao", "ni hao"), qrcExactPlusRoundedDuplicatesDoc.lines.map { it.romanization })

        // Background [bg:...] auxiliary cues must not be promoted into primary-line alignment.
        val backgroundAuxExcludedDoc = QqLyricsDecoder.parseDirectPayload(
            buildJsonObject {
                put("lrc", "[00:01.000]First\n[00:01.200]Second")
                put("tlyric", "[00:01.000]一\n[bg:[00:01.100]回声]")
                put("romalrc", "[00:01.000]yi\n[bg:[00:01.100]hui sheng]")
                put("source", "QQ 音乐直连")
            }
        )
        assertEquals(listOf("一", ""), backgroundAuxExcludedDoc.lines.map { it.translation })
        assertEquals(listOf("yi", ""), backgroundAuxExcludedDoc.lines.map { it.romanization })

        // Enhanced-LRC rows sharing start time and text with different word/end times are kept by
        // LrcParser.distinct(), so duplicate auxiliary rows must not be falsely dropped.
        val enhancedLrcDistinctEndTimesDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]<00:01.000>A<00:01.200>\n[00:01.000]<00:01.000>A<00:01.300>",
            transRaw = "[00:01.005]一\n[00:01.005]一",
            romaRaw = "[00:01.005]yi\n[00:01.005]yi",
            source = "QQ Music",
        )
        assertEquals(2, enhancedLrcDistinctEndTimesDoc.lines.size)
        assertEquals(listOf("一", "一"), enhancedLrcDistinctEndTimesDoc.lines.map { it.translation })
        assertEquals(listOf("yi", "yi"), enhancedLrcDistinctEndTimesDoc.lines.map { it.romanization })

        // Deduplicated drops at an earlier timestamp must not suppress duplicate auxiliary rows for
        // later distinct enhanced-LRC cues within the same tolerance window.
        val mixedDedupAndEnhancedLrcDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[00:01.000]Intro\n[00:01.000]Intro\n[00:01.200]<00:01.200>A<00:01.400>\n[00:01.200]<00:01.200>A<00:01.500>",
            transRaw = "[00:01.000]前奏\n[00:01.205]甲\n[00:01.205]甲",
            romaRaw = "[00:01.005]qian zou\n[00:01.205]jia\n[00:01.205]jia",
            source = "QQ Music",
        )
        assertEquals(listOf("前奏", "甲", "甲"), mixedDedupAndEnhancedLrcDoc.lines.map { it.translation })
        assertEquals(listOf("qian zou", "jia", "jia"), mixedDedupAndEnhancedLrcDoc.lines.map { it.romanization })

        // Deduplicated drop timestamps must also track LRC [offset:...] shifts.
        val offsetDedupLrcDoc = QqLyricsDecoder.parseDocument(
            mainRaw = "[offset:500]\n[00:01.500]First\n[00:01.500]First\n[00:01.600]Second",
            transRaw = "[00:01.000]一\n[00:01.000]一",
            romaRaw = "[00:01.005]yi\n[00:01.005]yi",
            source = "QQ Music",
        )
        assertEquals(listOf("一", ""), offsetDedupLrcDoc.lines.map { it.translation })
        assertEquals(listOf("yi", ""), offsetDedupLrcDoc.lines.map { it.romanization })
    }

    @Test fun decoderHandlesXmlEntitiesLrcWithQrcHintAndPureMusicPayloads() {
        val xmlEntityDoc = QqLyricsDecoder.parseDocument(
            mainRaw = qrcXml("""[1000,500]&quot;&gt;(1000,250)&amp;lt;(1250,250)"""),
            transRaw = "[00:01.000]引号与转义",
            romaRaw = "",
            source = "QQ Music QRC",
        )
        assertEquals(listOf("\">&lt;"), xmlEntityDoc.lines.map { it.text })
        assertEquals(listOf("引号与转义"), xmlEntityDoc.lines.map { it.translation })

        // Even if upstream flags qrc=1, decoded LRC content must parse cleanly as LRC.
        val lrcWithQrcHint = QqLyricsDecoder.parseDirectPayload(
            Json.parseToJsonElement(
                """{"qrc":"${b64("[00:01.000]Hello\n[00:02.000]World")}","tlyric":"${b64("[00:01.000]你好\n[00:02.000]世界")}","source":"QQ 音乐直连"}"""
            ).jsonObject
        )
        assertEquals("LRC", lrcWithQrcHint.metadata.format)
        assertEquals(listOf("你好", "世界"), lrcWithQrcHint.lines.map { it.translation })

        val pureMusicDoc = QqLyricsDecoder.parseDirectPayload(
            Json.parseToJsonElement(
                """{"pureMusic":true,"lrc":"[00:00.00]纯音乐，请欣赏","source":"QQ 音乐直连"}"""
            ).jsonObject
        )
        assertEquals(true, pureMusicDoc.metadata.instrumental)
        assertEquals(listOf("true"), pureMusicDoc.metadata.values["pureMusic"])

        // Encrypted QRC hex (valid Base64 alphabet) must not be corrupted by decodeBase64Strict.
        val hexSample = "0123456789ABCDEF0123456789ABCDEF"
        assertEquals(hexSample, QqLyricsDecoder.decodeBase64Strict(hexSample))

        // UTF-8 BOM before a single raw QRC row (unencrypted or Base64-encoded) must still detect QRC.
        val bomRawQrc = "\uFEFF[1000,500]A(1000,500)"
        val bomRawQrcDoc = QqLyricsDecoder.parseDocument(
            mainRaw = bomRawQrc,
            transRaw = "[00:01.000]甲",
            romaRaw = "\uFEFF[1000,500]ro(1000,250)ma(1250,250)",
            source = "QQ Music QRC",
        )
        assertEquals("QRC", bomRawQrcDoc.metadata.format)
        assertEquals(listOf("A"), bomRawQrcDoc.lines.map { it.text })
        assertEquals(listOf("甲"), bomRawQrcDoc.lines.map { it.translation })
        assertEquals(listOf("roma"), bomRawQrcDoc.lines.map { it.romanization })
        assertEquals(1, bomRawQrcDoc.lines.single().words.size)

        val bomBase64DirectDoc = QqLyricsDecoder.parseDirectPayload(
            buildJsonObject {
                put("qrc", b64(bomRawQrc))
                put("tlyric", b64("\uFEFF[00:01.000]甲"))
                put("romalrc", b64("\uFEFF[1000,500]ro(1000,250)ma(1250,250)"))
                put("source", "QQ 音乐直连")
            }
        )
        assertEquals("QRC", bomBase64DirectDoc.metadata.format)
        assertEquals(listOf("A"), bomBase64DirectDoc.lines.map { it.text })
        assertEquals(listOf("甲"), bomBase64DirectDoc.lines.map { it.translation })
        assertEquals(listOf("roma"), bomBase64DirectDoc.lines.map { it.romanization })

        val bomDirectRawLrcFieldDoc = QqLyricsDecoder.parseDirectPayload(
            buildJsonObject {
                put("lrc", QqLyricsDecoder.decodeBase64Strict(b64(bomRawQrc)))
                put("tlyric", "[00:01.000]甲")
                put("source", "QQ 音乐直连")
            }
        )
        assertEquals("QRC", bomDirectRawLrcFieldDoc.metadata.format)
        assertEquals(listOf("A"), bomDirectRawLrcFieldDoc.lines.map { it.text })
        assertEquals(listOf("甲"), bomDirectRawLrcFieldDoc.lines.map { it.translation })
    }
}
