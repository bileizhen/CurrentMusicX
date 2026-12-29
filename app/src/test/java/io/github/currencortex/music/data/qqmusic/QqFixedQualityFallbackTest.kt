package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.AudioStreamInfo
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.feature.player.shouldShowQqQualityFallbackNotice
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QqFixedQualityFallbackTest {
    @Test fun fixedTiersOnlyUseTheirOwnEncodingsAndLowerRegularTiers() {
        fun prefixes(level: String) =
            QqMusicStreamQuality.candidates(
                level, supportsDolby = true, supportsDtsX = true, supports360ra = true,
            ).map { it.prefix }
        val standard = listOf("M500", "C400")
        val hq = listOf("M800", "O800", "C600", "O601") + standard
        val lossless = listOf("F000", "O801") + hq
        assertEquals(standard, prefixes("standard"))
        assertEquals(hq, prefixes("higher"))
        assertEquals(hq, prefixes("exhigh"))
        assertEquals(lossless, prefixes("lossless"))
        assertEquals(listOf("RS01") + lossless, prefixes("hires"))
        assertEquals(listOf("AI00", "Q001", "Q003", "Q005", "Q000", "RS01") + lossless, prefixes("qq_master"))
        assertEquals(listOf("Q000") + lossless, prefixes("qq_studio"))
        assertEquals(listOf("D003", "D002", "D001", "D008", "D004") + lossless, prefixes("dolby"))
        assertEquals(listOf("RA04", "RA03", "RA02", "RA01") + lossless, prefixes("qq_360ra"))
        assertEquals(listOf("Q001", "Q003", "Q005") + lossless, prefixes("qq_surround"))
        assertEquals(listOf("DT03") + lossless, prefixes("qq_dts_x"))
        assertEquals(listOf("TL01") + lossless, prefixes("qq_nac"))
        assertEquals(
            listOf("D003", "D002", "D001", "D008", "D004", "RA04", "RA03", "RA02", "RA01", "DT03",
                "AI00", "Q001", "Q003", "Q005", "Q000", "RS01") + lossless,
            prefixes("auto"),
        )
        assertEquals(
            listOf("AI00", "Q001", "Q003", "Q005", "Q000", "RS01") + lossless,
            QqMusicStreamQuality.candidates(
                "auto", supportsDolby = false, supportsDtsX = false, supports360ra = false,
            ).map { it.prefix },
        )
        for (level in listOf("dolby", "qq_360ra", "qq_dts_x")) {
            assertEquals(lossless, QqMusicStreamQuality.candidates(
                level, supportsDolby = false, supportsDtsX = false, supports360ra = false,
            ).map { it.prefix })
        }
    }

    @Test fun losslessPrefersFlacAndReportsTheActualFallbackForEachSong() = runBlocking {
        val fixture = PlaybackFixture()
        for ((file, expectedLevel, expectedFormat) in listOf(
            Triple("F000", "lossless", "flac"),
            Triple("O801", "qq_ogg_640", "ogg"),
            Triple("M800", "exhigh", "mp3"),
            Triple("M500", "standard", "mp3"),
            Triple("F000", "lossless", "flac"),
        )) {
            fixture.playablePrefix = file
            fixture.attempts.clear()
            val data = fixture.resolve()
            assertEquals("F000", fixture.attempts.first())
            assertEquals(file, fixture.attempts.last())
            assertEquals("lossless", data.getValue("requestedLevel").jsonPrimitive.content)
            assertEquals(expectedLevel, data.getValue("level").jsonPrimitive.content)
            assertEquals(expectedFormat, data.getValue("type").jsonPrimitive.content)
            if (file == "O801") {
                assertEquals("640 kbps OGG", AudioSource("", expectedLevel, 0, 0, format = expectedFormat).qualityLabel)
            }
        }
    }

    @Test fun missingFilesExhaustTheLadderButRejectedSessionsStopAtTheFirstEncoding() = runBlocking {
        val fixture = PlaybackFixture()
        val unavailable = runCatching { fixture.resolve() }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.AudioUnavailable, unavailable.kind)
        assertEquals(listOf("F000", "O801", "M800", "O800", "C600", "O601", "M500", "C400"),
            fixture.attempts.distinct())

        fixture.attempts.clear()
        fixture.result = 104009
        val rejected = runCatching { fixture.resolve() }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.Server, rejected.kind)
        assertEquals(104009, rejected.status)
        assertTrue(fixture.attempts.isNotEmpty())
        assertEquals(listOf("F000"), fixture.attempts.distinct())
    }

    @Test fun autoUses640KbpsOggBeforeHqWithASeparateDeadlinePerCandidate() = runBlocking {
        val fixture = PlaybackFixture().apply { playablePrefix = "O801" }
        val startedAt = System.nanoTime()
        val data = fixture.resolve("auto")
        assertEquals("qq_ogg_640", data.getValue("level").jsonPrimitive.content)
        assertEquals(listOf("AI00", "Q001", "Q003", "Q005", "Q000", "RS01", "F000", "O801"), fixture.attempts.distinct())
        val deadlines = fixture.deadlines.groupBy({ it.first }, { it.second })
        assertTrue(deadlines.values.all { it.distinct().size == 1 })
        assertTrue(deadlines.values.flatten().distinct().size > 1)
        assertTrue(fixture.deadlines.size > fixture.attempts.size) // Includes the CDN probe.
        val firstBudgetMs = TimeUnit.NANOSECONDS.toMillis(deadlines.getValue("AI00").first() - startedAt)
        assertTrue("Expected first auto candidate to keep ~2.9s budget across 14 candidates, got ${firstBudgetMs}ms",
            firstBudgetMs in 2_400..3_400)
    }

    @Test fun autoDirectPlaybackGatesSpatialTiersAndIncludes360RaAfterDolby() = runBlocking {
        val fixture = PlaybackFixture().apply { playablePrefix = "AI00" }
        val unsupported = fixture.resolve("auto")
        assertEquals("qq_master", unsupported.getValue("level").jsonPrimitive.content)
        assertEquals(listOf("AI00"), fixture.attempts.distinct())

        val spatialQuery = mapOf("supportsDolby" to "1", "supports360ra" to "1", "supportsDtsX" to "1")
        for ((target, expectedLevel, expectedAttempts) in listOf(
            Triple("D003", "dolby", listOf("D003")),
            Triple("RA04", "qq_360ra", listOf("D003", "D002", "D001", "D008", "D004", "RA04")),
            Triple("DT03", "qq_dts_x", listOf("D003", "D002", "D001", "D008", "D004", "RA04", "RA03", "RA02", "RA01", "DT03")),
            Triple("AI00", "qq_master", listOf("D003", "D002", "D001", "D008", "D004", "RA04", "RA03", "RA02", "RA01", "DT03", "AI00")),
        )) {
            fixture.attempts.clear()
            fixture.playablePrefix = target
            val data = fixture.resolve("auto", spatialQuery)
            assertEquals(expectedLevel, data.getValue("level").jsonPrimitive.content)
            assertEquals(expectedAttempts, fixture.attempts.distinct())
        }
    }

    @Test fun songQualitiesExposes360RaFromSize360Ra() = runBlocking {
        val capturedComms = mutableListOf<kotlinx.serialization.json.JsonObject>()
        var ra360SizesJson = "[6482401,12861110]"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val bodyText = Buffer().apply { requireNotNull(request.body).writeTo(this) }.readUtf8()
            val cgi = Json.parseToJsonElement(bodyText).jsonObject
            capturedComms += cgi.getValue("comm").jsonObject
            val (method, _) = cgi.entries.single { it.key != "comm" }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK").code(200).body(
                """{"code":0,"$method":{"code":0,"data":{"track_info":{"file":{"size_128mp3":100,"size_360ra":$ra360SizesJson,"size_dolby":0,"size_new":[0,1,2,0,0,0,0,1,0,0,1]}}}}}"""
                    .toResponseBody(),
            ).build()
        }.build()
        val direct = QqDirectMusicClient(http, cgiUrl = "https://cgi.example.test/musicu.fcg")
        val with360 = direct.call("song/qualities", mapOf("mid" to "song1"), null, "GET", false, false, false)
            .getValue("data").jsonObject.getValue("available").jsonObject
        assertEquals(11, capturedComms.last()["ct"]?.jsonPrimitive?.intOrNull)
        assertEquals(14_090_008, capturedComms.last()["cv"]?.jsonPrimitive?.intOrNull)
        assertEquals(14_090_008, capturedComms.last()["v"]?.jsonPrimitive?.intOrNull)
        assertEquals(true, with360["qq_360ra"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(true, with360["dolby"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(true, with360["qq_surround"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(true, with360["qq_studio"]?.jsonPrimitive?.booleanOrNull)

        ra360SizesJson = "[]"
        val without360 = direct.call("song/qualities", mapOf("mid" to "song1"), null, "GET", false, false, false)
            .getValue("data").jsonObject.getValue("available").jsonObject
        assertEquals(false, without360["qq_360ra"]?.jsonPrimitive?.booleanOrNull)
    }

    @Test fun repositoryForwardsSpatialCapabilitiesOnAuto() = runBlocking {
        val base = "https://music.20110208.xyz/cm"
        val account = RequestSession(base, "project-token")
        val captured = mutableListOf<Triple<String?, String?, String?>>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            captured += Triple(
                request.url.queryParameter("supportsDolby"),
                request.url.queryParameter("supports360ra"),
                request.url.queryParameter("supportsDtsX"),
            )
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK").code(200)
                .body("""{"code":200,"data":{"url":"https://stream.example.test/song.flac","level":"lossless"}}""".toResponseBody())
                .build()
        }.build()
        val ownerKey = MessageDigest.getInstance("SHA-256")
            .digest(listOf(base, account.token.orEmpty()).joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }
        val tokens = object : TokenStore {
            private var value: String? = """{"$ownerKey":{"session":"qq-test-session","uin":"1234"}}"""
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        val repo = QqMusicRepository(ApiClient({ base }, { account.token }, {}, client = http), { account }, tokens)
        val song = Song(1, "Song", musicSource = MusicSource.QQ_MUSIC,
            externalIds = SongExternalIds(qqMusicId = "song1"))
        repo.source(song, AudioQuality.AUTO, supportsDolby = false, supportsDtsX = false, supports360ra = false)
        repo.source(song, AudioQuality.AUTO, supportsDolby = true, supportsDtsX = true, supports360ra = true)
        assertEquals(listOf(Triple(null, null, null), Triple("1", "1", "1")), captured)
    }

    @Test fun candidateBudgetKeepsFullLimitWhenRoomyAndSplitsTightBudgetsProportionally() {
        fun ms(value: Long) = TimeUnit.MILLISECONDS.toNanos(value)
        // Roomy default budget (12s total, 4s candidate limit) for auto (11 candidates):
        // first candidate keeps the full 4s limit while subsequent candidates still retain 700ms each.
        assertEquals(ms(4_000), qqPlaybackCandidateBudgetNanos(ms(12_000), ms(4_000), 11))
        assertEquals(ms(1_700), qqPlaybackCandidateBudgetNanos(ms(8_000), ms(4_000), 10))
        assertEquals(ms(700), qqPlaybackCandidateBudgetNanos(ms(6_300), ms(4_000), 9))
        // Tight total budget smaller than remainingCandidates * preferredReserve splits proportionally.
        assertEquals(ms(200), qqPlaybackCandidateBudgetNanos(ms(2_200), ms(4_000), 11))
        assertEquals(ms(350), qqPlaybackCandidateBudgetNanos(ms(700), ms(1_500), 2))
        // Last candidate uses up to candidateLimit of whatever remains.
        assertEquals(ms(4_000), qqPlaybackCandidateBudgetNanos(ms(5_000), ms(4_000), 1))
        assertEquals(ms(500), qqPlaybackCandidateBudgetNanos(ms(500), ms(4_000), 1))
    }

    @Test fun qqFallbackNoticeExcludesHigherToExhighAndMatchedSources() {
        assertTrue(shouldShowQqQualityFallbackNotice(
            isQq = true,
            selected = AudioQuality.LOSSLESS,
            info = AudioStreamInfo(label = "标准品质", level = "standard", requestedLevel = "lossless", matched = false),
        ))
        assertFalse(shouldShowQqQualityFallbackNotice(
            isQq = true,
            selected = AudioQuality.HIGHER,
            info = AudioStreamInfo(label = "HQ 高品质", level = "exhigh", requestedLevel = "higher", matched = false),
        ))
        assertFalse(shouldShowQqQualityFallbackNotice(
            isQq = true,
            selected = AudioQuality.LOSSLESS,
            info = AudioStreamInfo(label = "标准品质", level = "standard", requestedLevel = "lossless", matched = true),
        ))
        assertFalse(shouldShowQqQualityFallbackNotice(
            isQq = true,
            selected = AudioQuality.AUTO,
            info = AudioStreamInfo(label = "标准品质", level = "standard", requestedLevel = "auto", matched = false),
        ))
        assertFalse(shouldShowQqQualityFallbackNotice(
            isQq = true,
            selected = AudioQuality.LOSSLESS,
            info = AudioStreamInfo(label = "SQ 无损品质", level = "lossless", requestedLevel = "lossless", matched = false),
        ))
    }

    @Test fun threeStalledHighQualityResponsesAreCancelledAndStandardStillPlays() = runBlocking {
        // 3 * stepTimeout (9.6s) exceeds totalTimeout (8.5s), so reaching M500 requires reserving
        // budget for lower tiers while keeping >= 700ms per non-stalled candidate to avoid CI jitter.
        PlaybackServer(totalTimeoutMillis = 8_500, stepTimeoutMillis = 3_200, stallDelayMillis = 3_000).use { fixture ->
            fixture.stalledBodies = setOf("AI00", "Q000", "RS01")
            fixture.playablePrefix = "M500"

            val audio = fixture.resolve("auto")

            assertEquals("standard", audio.getValue("level").jsonPrimitive.content)
            assertEquals(listOf("AI00", "Q001", "Q003", "Q005", "Q000", "RS01", "F000", "O801", "M800", "O800",
                "C600", "O601", "M500"), fixture.attempts.distinct())
            assertEquals(listOf("cgi", "cgi", "cgi"), fixture.cancelled.toList())
        }
    }

    @Test fun aStalledCdnProbeIsCancelledAndTheNextQualityPlays() = runBlocking {
        PlaybackServer(totalTimeoutMillis = 6_000, stepTimeoutMillis = 600).use { fixture ->
            fixture.stalledProbe = "F000"
            fixture.playablePrefix = "O801"

            val audio = fixture.resolve("lossless")

            assertEquals("qq_ogg_640", audio.getValue("level").jsonPrimitive.content)
            assertEquals(listOf("F000", "O801"), fixture.attempts.distinct())
            assertEquals(listOf("stream/F000"), fixture.cancelled.toList())
        }
    }

    @Test fun confirmedUnavailableRetainsItsResultEvenAfterAStalledResponse() = runBlocking {
        PlaybackServer(totalTimeoutMillis = 2_500, stepTimeoutMillis = 500).use { fixture ->
            fixture.stalledBodies = setOf("M500")

            val failure = runCatching { fixture.resolve("standard") }.exceptionOrNull() as ApiException

            assertEquals(ErrorKind.AudioUnavailable, failure.kind)
            assertEquals(104003, failure.status)
            assertTrue(failure.userMessage.orEmpty().contains("104003"))
            assertEquals(listOf("M500", "C400"), fixture.attempts.distinct())
            assertEquals(listOf("cgi"), fixture.cancelled.toList())
        }
    }

    @Test fun whenEveryEncodingStallsTheOverallDeadlineStopsPlayback() = runBlocking {
        PlaybackServer(totalTimeoutMillis = 700, stepTimeoutMillis = 1_500).use { fixture ->
            fixture.stalledBodies = setOf("M500", "C400")

            val failure = runCatching { fixture.resolve("standard") }.exceptionOrNull() as ApiException

            assertEquals(ErrorKind.AudioUnavailable, failure.kind)
            assertEquals("QQ 音乐取址超时，请稍后重试", failure.userMessage)
            assertEquals(listOf("M500", "C400"), fixture.attempts.distinct())
            assertEquals(listOf("cgi", "cgi"), fixture.cancelled.toList())
        }
    }

    @Test fun malformedAbsolutePlaybackAddressFallsThroughToTheNextEncoding() = runBlocking {
        val fixture = PlaybackFixture().apply {
            malformedPrefix = "F000"
            playablePrefix = "O801"
        }
        val audio = fixture.resolve()
        assertEquals("qq_ogg_640", audio.getValue("level").jsonPrimitive.content)
        assertEquals(listOf("F000", "O801"), fixture.attempts.distinct())
    }

    @Test fun repositorySkipsInvalidAddressesButStopsOnOtherFailures() = runBlocking {
        val base = "https://music.20110208.xyz/cm"
        val account = RequestSession(base, "project-token")
        val levels = mutableListOf<String>()
        var failRequest = false
        var standardAvailable = true
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val level = requireNotNull(request.url.queryParameter("level"))
            levels += level
            val body = when (level) {
                "lossless" -> """{"code":200,"data":{"url":"/invalid"}}"""
                "exhigh" -> """{"code":200,"data":{"url":""}}"""
                else -> if (standardAvailable) """{"code":200,"data":{"url":"https://stream.example.test/song.mp3"}}"""
                    else """{"code":200,"data":{"url":""}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Test")
                .code(if (failRequest) 503 else 200).body(body.toResponseBody()).build()
        }.build()
        val ownerKey = MessageDigest.getInstance("SHA-256")
            .digest(listOf(base, account.token.orEmpty()).joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }
        val tokens = object : TokenStore {
            private var value: String? = """{"$ownerKey":{"session":"qq-test-session","uin":"1234"}}"""
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        val repo = QqMusicRepository(ApiClient({ base }, { account.token }, {}, client = http), { account }, tokens)
        val song = Song(1, "Song", musicSource = MusicSource.QQ_MUSIC,
            externalIds = SongExternalIds(qqMusicId = "song1"))
        val source = repo.source(song, AudioQuality.LOSSLESS)
        assertEquals("standard", source.level)
        assertEquals("lossless", source.requestedLevel)
        assertEquals(listOf("lossless", "exhigh", "standard"), levels)

        levels.clear()
        standardAvailable = false
        val unavailable = runCatching { repo.source(song, AudioQuality.LOSSLESS) }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.AudioUnavailable, unavailable.kind)
        assertEquals(listOf("lossless", "exhigh", "standard"), levels)

        levels.clear()
        failRequest = true
        val serverFailure = runCatching { repo.source(song, AudioQuality.LOSSLESS) }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.Server, serverFailure.kind)
        assertEquals(listOf("lossless"), levels)
    }

    @Test fun qqDirectStreamProbeReportsTotalSizeFromContentRange() = runBlocking {
        val fixture = PlaybackFixture().apply {
            playablePrefix = "O801"
            probedContentRange = "bytes 0-1/9876543"
        }
        val data = fixture.resolve("lossless")
        assertEquals(9_876_543L, data.getValue("size").jsonPrimitive.content.toLong())
    }

    private class PlaybackServer(
        totalTimeoutMillis: Long,
        stepTimeoutMillis: Long,
        private val stallDelayMillis: Long = 2_000,
    ) : AutoCloseable {
        val attempts = ConcurrentLinkedQueue<String>()
        val cancelled = ConcurrentLinkedQueue<String>()
        var stalledBodies = emptySet<String>()
        var stalledProbe: String? = null
        var playablePrefix: String? = null
        private val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path.startsWith("/stream/")) {
                        val reply = MockResponse().setResponseCode(206).setBody("ok")
                        val prefix = path.substringAfterLast('/').take(4)
                        return if (prefix == stalledProbe) reply.setHeadersDelay(stallDelayMillis, TimeUnit.MILLISECONDS) else reply
                    }
                    val cgi = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    val (method, node) = cgi.entries.single { it.key != "comm" }
                    val filename = node.jsonObject.getValue("param").jsonObject.getValue("filename")
                        .jsonArray.single().jsonPrimitive.content
                    val prefix = filename.take(4)
                    attempts.add(prefix)
                    val purl = if (prefix == playablePrefix || prefix == stalledProbe)
                        url("/stream/$filename").toString() else ""
                    val result = if (purl.isEmpty()) 104003 else 0
                    val response = MockResponse().setBody(
                        """{"code":0,"$method":{"code":0,"data":{"midurlinfo":[{"result":$result,"purl":"$purl"}]}}}""",
                    )
                    return if (prefix in stalledBodies) response.setBodyDelay(stallDelayMillis, TimeUnit.MILLISECONDS) else response
                }
            }
            start()
        }
        private val http = OkHttpClient.Builder()
            .callTimeout(5, TimeUnit.SECONDS)
            .eventListener(object : EventListener() {
                override fun callFailed(call: Call, ioe: IOException) {
                    if (call.isCanceled()) {
                        cancelled.add(call.request().url.encodedPath.removePrefix("/").take(11))
                    }
                }
            })
            .build()
        private val direct = QqDirectMusicClient(http,
            cgiUrl = server.url("/cgi").toString(),
            playbackTimeoutMillis = totalTimeoutMillis,
            playbackCandidateTimeoutMillis = stepTimeoutMillis,
        )

        suspend fun resolve(level: String) = direct.call(
            "song/url",
            mapOf("id" to "song1", "level" to level,
                "credential" to """{"musicid":1234,"musickey":"test"}"""),
            null, "GET", true, false, false,
        ).getValue("data").jsonObject

        override fun close() = server.close()
    }

    private class PlaybackFixture(
        totalTimeoutMillis: Long = 12_000, stepTimeoutMillis: Long = 4_000,
    ) {
        val attempts = mutableListOf<String>()
        val deadlines = mutableListOf<Pair<String, Long>>()
        var playablePrefix: String? = null
        var malformedPrefix: String? = null
        var probedContentRange: String? = null
        var result = 104003
        private val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val deadline = chain.call().timeout().deadlineNanoTime()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
            if (request.url.host == "stream.example.test") {
                deadlines += request.url.encodedPath.removePrefix("/").take(4) to deadline
                probedContentRange?.let { response.header("Content-Range", it) }
                response.code(206).body("ok".toResponseBody()).build()
            } else {
                val requestBody = Buffer().apply { requireNotNull(request.body).writeTo(this) }
                val cgi = Json.parseToJsonElement(requestBody.readUtf8()).jsonObject
                val (method, node) = cgi.entries.single { it.key != "comm" }
                val filename = node.jsonObject.getValue("param").jsonObject.getValue("filename")
                    .jsonArray.single().jsonPrimitive.content
                val prefix = filename.take(4)
                attempts += prefix
                deadlines += prefix to deadline
                val purl = when (prefix) {
                    playablePrefix -> "https://stream.example.test/$filename"
                    malformedPrefix -> "https://"
                    else -> ""
                }
                val status = if (purl.isNotEmpty()) 0 else result
                response.code(200).body(
                    """{"code":0,"$method":{"code":0,"data":{"midurlinfo":[{"result":$status,"purl":"$purl"}]}}}"""
                        .toResponseBody(),
                ).build()
            }
        }.build()
        private val direct = QqDirectMusicClient(http, cgiUrl = "https://cgi.example.test/musicu.fcg",
            playbackTimeoutMillis = totalTimeoutMillis, playbackCandidateTimeoutMillis = stepTimeoutMillis)

        suspend fun resolve(level: String = "lossless", extraQuery: Map<String, String> = emptyMap()) = direct.call(
            "song/url",
            buildMap {
                put("id", "song1")
                put("level", level)
                put("credential", """{"musicid":1234,"musickey":"test"}""")
                putAll(extraQuery)
            },
            null, "GET", true, false, false,
        ).getValue("data").jsonObject
    }
}
