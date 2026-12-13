package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.song.AudioSource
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
        assertEquals(listOf("AI00", "Q000", "RS01", "F000") + hq, prefixes("auto"))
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

    private class PlaybackFixture {
        val attempts = mutableListOf<String>()
        var playablePrefix: String? = null
        var result = 104003
        private val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
            if (request.url.host == "stream.example.test") {
                response.code(206).body("ok".toResponseBody()).build()
            } else {
                val requestBody = Buffer().apply { requireNotNull(request.body).writeTo(this) }
                val cgi = Json.parseToJsonElement(requestBody.readUtf8()).jsonObject
                val (method, node) = cgi.entries.single { it.key != "comm" }
                val filename = node.jsonObject.getValue("param").jsonObject.getValue("filename")
                    .jsonArray.single().jsonPrimitive.content
                val prefix = filename.take(4)
                attempts += prefix
                val playable = prefix == playablePrefix
                val purl = if (playable) "https://stream.example.test/$filename" else ""
                val status = if (playable) 0 else result
                response.code(200).body(
                    """{"code":0,"$method":{"code":0,"data":{"midurlinfo":[{"result":$status,"purl":"$purl"}]}}}"""
                        .toResponseBody(),
                ).build()
            }
        }.build()
        private val direct = QqDirectMusicClient(http, cgiUrl = "https://cgi.example.test/musicu.fcg")

        suspend fun resolve() = direct.call(
            "song/url",
            mapOf("id" to "song1", "level" to "lossless",
                "credential" to """{"musicid":1234,"musickey":"test"}"""),
            null, "GET", true, false, false,
        ).getValue("data").jsonObject
    }
}
