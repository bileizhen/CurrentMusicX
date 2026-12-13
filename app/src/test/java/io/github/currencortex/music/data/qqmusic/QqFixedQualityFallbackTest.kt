package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QqFixedQualityFallbackTest {
    @Test fun fixedTiersOnlyUseTheirOwnEncodingsAndLowerRegularTiers() {
        fun prefixes(level: String) =
            QqMusicStreamQuality.candidates(level, supportsDolby = true, supportsDtsX = true).map { it.prefix }
        val standard = listOf("M500", "C400")
        val hq = listOf("M800", "O800", "C600", "O601") + standard
        val lossless = listOf("F000", "O801") + hq
        assertEquals(standard, prefixes("standard"))
        assertEquals(hq, prefixes("higher"))
        assertEquals(hq, prefixes("exhigh"))
        assertEquals(lossless, prefixes("lossless"))
        assertEquals(listOf("RS01") + lossless, prefixes("hires"))
        assertEquals(listOf("AI00", "RS01") + lossless, prefixes("qq_master"))
        assertEquals(listOf("Q000") + lossless, prefixes("qq_studio"))
        assertEquals(listOf("D008", "D004") + lossless, prefixes("dolby"))
        assertEquals(listOf("Q001", "Q003", "Q005") + lossless, prefixes("qq_surround"))
        assertEquals(listOf("DT03") + lossless, prefixes("qq_dts_x"))
        assertEquals(listOf("TL01") + lossless, prefixes("qq_nac"))
        assertEquals(listOf("AI00", "Q000", "RS01") + lossless, prefixes("auto"))
        for (level in listOf("dolby", "qq_dts_x")) {
            assertEquals(lossless, QqMusicStreamQuality.candidates(
                level, supportsDolby = false, supportsDtsX = false,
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
        val data = fixture.resolve("auto")
        assertEquals("qq_ogg_640", data.getValue("level").jsonPrimitive.content)
        assertEquals(listOf("AI00", "Q000", "RS01", "F000", "O801"), fixture.attempts.distinct())
        val deadlines = fixture.deadlines.groupBy({ it.first }, { it.second })
        assertTrue(deadlines.values.all { it.distinct().size == 1 })
        assertTrue(deadlines.values.flatten().distinct().size > 1)
        assertTrue(fixture.deadlines.size > fixture.attempts.size) // Includes the CDN probe.
    }

    @Test fun aSlowCandidateLeavesTimeForTheNextQuality() = runBlocking {
        val fixture = PlaybackFixture(totalTimeoutMillis = 2_000, stepTimeoutMillis = 200).apply {
            stalledPrefix = "F000"
            stallMillis = 260
            playablePrefix = "O801"
        }
        val audio = fixture.resolve()
        assertEquals("qq_ogg_640", audio.getValue("level").jsonPrimitive.content)
        assertEquals(listOf("F000", "O801"), fixture.attempts.distinct())
    }

    @Test fun theTotalDeadlineStopsPlaybackAndReportsAudioUnavailable() = runBlocking {
        val fixture = PlaybackFixture(totalTimeoutMillis = 240, stepTimeoutMillis = 1_500).apply {
            stalledPrefix = "F000"
            stallMillis = 320
            playablePrefix = "O801"
        }
        val failure = runCatching { fixture.resolve() }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.AudioUnavailable, failure.kind)
        assertTrue(failure.userMessage.orEmpty().contains("超时"))
        assertEquals(listOf("F000"), fixture.attempts.distinct())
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

    private class PlaybackFixture(
        totalTimeoutMillis: Long = 12_000, stepTimeoutMillis: Long = 4_000,
    ) {
        val attempts = mutableListOf<String>()
        val deadlines = mutableListOf<Pair<String, Long>>()
        var playablePrefix: String? = null
        var stalledPrefix: String? = null
        var stallMillis = 0L
        var malformedPrefix: String? = null
        var result = 104003
        private val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val deadline = chain.call().timeout().deadlineNanoTime()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
            if (request.url.host == "stream.example.test") {
                deadlines += request.url.encodedPath.removePrefix("/").take(4) to deadline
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
                if (prefix == stalledPrefix) Thread.sleep(stallMillis)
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

        suspend fun resolve(level: String = "lossless") = direct.call(
            "song/url",
            mapOf("id" to "song1", "level" to level,
                "credential" to """{"musicid":1234,"musickey":"test"}"""),
            null, "GET", true, false, false,
        ).getValue("data").jsonObject
    }
}
