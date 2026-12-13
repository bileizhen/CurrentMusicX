package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Asked for the top tier with `quality_demotion=1`, `v5/url` answers for the whole ladder: it grants
 * that tier, serves the best one the account may play and names it, or refuses the song. Playback
 * must therefore be one round trip instead of one denied request per rung.
 */
class KugouPlaybackResolutionTest {
    private val server = MockWebServer().apply { start() }

    @After fun tearDown() { server.shutdown() }

    private val base = "A925B6F4818F1F73FFD6B7E146010046"
    private val hq = "1B56126A8A03924F1DD066259C095CBC"
    private val sq = "0A69169202DE95AAF24A9944CCF0730D"
    private val high = "D667BC5EE93F201126697CB3BA745009"
    private val member = """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":123456,"token":"t0ken","appId":"1005","vipType":6}"""

    private fun repository(saved: String? = null): KugouMusicRepository {
        val tokens = object : TokenStore {
            private var value: String? = saved
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        return KugouMusicRepository(tokens, KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()),
            { "0123456789abcdef0123456789abcdef" }, gatewayBase = server.url("/").toString())
    }

    /** A chart row: the id and the hashes for 128, 320, FLAC and Hi-Res, and nothing above. */
    private fun row(albumAudioId: Long = 321_006_050L) = Song(
        id = albumAudioId, name = "晴天", artists = "周杰伦", musicSource = MusicSource.KUGOU, durationMs = 269_000,
        kugou = KugouTrackRef(hash = base, albumId = "966846", albumAudioId = albumAudioId, hqHash = hq, sqHash = sq, resHash = high),
    )

    private class Sent(request: RecordedRequest) {
        val path = request.requestUrl?.encodedPath.orEmpty().trimStart('/')
        val router = request.getHeader("x-router")
        val albumAudioId = request.requestUrl?.queryParameter("album_audio_id")
        val quality = request.requestUrl?.queryParameter("quality").orEmpty()
        val hash = request.requestUrl?.queryParameter("hash").orEmpty().uppercase()
        val demotion = request.requestUrl?.queryParameter("quality_demotion")
        val tier = quality to demotion
    }

    private fun drain(): List<Sent> = generateSequence { server.takeRequest(300, TimeUnit.MILLISECONDS) }
        .mapNotNull { it?.let(::Sent) }.toList()

    /** A granted answer; [demotedTo] names the tier actually served when the tracker demoted. */
    private fun served(demotedTo: String? = null, ext: String = "mp3", bitRate: Long = 128_016) = MockResponse().setBody(
        buildJsonObject {
            put("status", 1)
            put("priv_status", 1)
            if (demotedTo != null) {
                put("is_quality_demotion", 1)
                put("quality_demotion", demotedTo)
                put("demotion_reason", "priv_demotion")
            }
            put("extName", ext)
            put("bitRate", bitRate)
            put("fileSize", 2_145_846)
            put("timeLength", 269)
            put("url", buildJsonArray { add("http://fsandroid.tx.kugou.com/share/v3/file.$ext") })
            put("backupUrl", buildJsonArray { add("http://fsmobile.kugou.com/share/v3/file.$ext") })
        }.toString())

    private fun refused() = MockResponse().setBody("""{"status":2,"priv_status":0,"fail_process":["pkg","buy"]}""")

    private fun membership() = MockResponse().setBody("""{"status":1,"error_code":0,"data":{"is_vip":1,"vip_type":6}}""")

    @Test fun recentlyPlayedPaginatesAndHydratesSongIdsInPlaybackOrder() = runBlocking {
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":{"songs":[{"mxid":22,"ot":100}],"bp":"continue","has_more":1}}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":{"songs":[{"mxid":33,"ot":200},{"mxid":22,"ot":90}],"has_more":0}}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":[
                [{"album_audio_id":22,"ori_audio_name":"早一些","audio_info":{"hash_128":"$base"}}],
                [{"album_audio_id":33,"ori_audio_name":"刚播放","audio_info":{"hash_128":"$hq"}}]
            ]}
        """.trimIndent()))

        val songs = repository(member).recentlyPlayed()
        assertEquals(listOf(33L, 22L), songs.map(Song::id))
        assertEquals(listOf("刚播放", "早一些"), songs.map(Song::name))
        assertEquals(listOf(hq, base), songs.map { it.kugou?.hash })

        val first = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        val second = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        val details = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("/playhistory/v1/get_songs", first.requestUrl?.encodedPath)
        val body = Json.parseToJsonElement(second.body.readUtf8()).jsonObject
        assertEquals("continue", body["bp"]?.jsonPrimitive?.content)
        assertEquals("/v3/album_audio/audio", details.requestUrl?.encodedPath)
    }

    @Test fun recentlyPlayedHydratesWhenMxidDiffersFromAlbumAudioIdAndHashOnlyRow() = runBlocking {
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":{"songs":[
                {"mxid":22,"album_audio_id":99,"ot":300},
                {"mxid":44,"ot":200},
                {"hash":"$sq","ot":100}
            ],"has_more":0}}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":[
                [{"album_audio_id":99,"ori_audio_name":"显式专辑音频ID","audio_info":{"hash_128":"$base"}}],
                [{"album_audio_id":555,"mixsongid":44,"ori_audio_name":"混音ID回填","audio_info":{"hash_128":"$hq"}}],
                [{"album_audio_id":777,"ori_audio_name":"哈希补全","audio_info":{"hash_128":"$sq"}}]
            ]}
        """.trimIndent()))

        val songs = repository(member).recentlyPlayed()
        assertEquals(listOf("显式专辑音频ID", "混音ID回填", "哈希补全"), songs.map(Song::name))
        assertEquals(listOf(99L, 555L, 777L), songs.map { it.kugou?.albumAudioId })
        assertEquals(listOf(base, hq, sq), songs.map { it.kugou?.hash })

        server.takeRequest(1, TimeUnit.SECONDS)
        val kmrBody = Json.parseToJsonElement(
            requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)).body.readUtf8(),
        ).jsonObject
        val requested = kmrBody["data"].toString()
        assertTrue(requested.contains("\"album_audio_id\":\"99\""))
        assertTrue(requested.contains("\"album_audio_id\":\"44\""))
        assertTrue(requested.contains("\"hash\":\"${sq.lowercase()}\""))
    }

    @Test fun recentlyPlayedHydratesPositionalSlotAndKeepsPlaceholderWhenKmrOmitsOrFails() = runBlocking {
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":{"songs":[
                {"mxid":101,"ot":300},
                {"mxid":102,"ot":200}
            ],"has_more":0}}
        """.trimIndent()))
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":[
                [{"album_audio_id":888,"ori_audio_name":"重定向歌曲","audio_info":{"hash_128":"$base"}}],
                []
            ]}
        """.trimIndent()))

        val partial = repository(member).recentlyPlayed()
        assertEquals(listOf(101L, 102L), partial.map(Song::id))
        assertEquals(listOf("重定向歌曲", "未知歌曲"), partial.map(Song::name))
        assertEquals(888L, partial[0].kugou?.albumAudioId)
        assertEquals(102L, partial[1].kugou?.albumAudioId)

        // When KMR fails completely, history entries are retained as placeholders instead of dropped.
        server.enqueue(MockResponse().setBody("""
            {"status":1,"data":{"songs":[{"mxid":201,"ot":500}],"has_more":0}}
        """.trimIndent()))
        server.enqueue(MockResponse().setResponseCode(502))
        val fallback = repository(member).recentlyPlayed()
        assertEquals(listOf(201L), fallback.map(Song::id))
        assertEquals(listOf("未知歌曲"), fallback.map(Song::name))
        assertEquals(201L, fallback.single().kugou?.albumAudioId)
    }

    @Test fun sharedSongIdWithoutMetadataFailsBeforeRequestingPlayback() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"status":1,"data":[[]]}"""))
        val failure = runCatching {
            repository().detailById(321_006_050L, requireMetadata = true)
        }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.NotFound, failure.kind)
        assertEquals(listOf("v3/album_audio/audio"), drain().map(Sent::path))
    }

    @Test fun anonymousPlaybackIsOneTrackerRoundTrip() = runBlocking {
        server.enqueue(served("128"))
        val source = repository().source(row(), AudioQuality.AUTO)
        val sent = drain()
        assertEquals(listOf("v5/url"), sent.map { it.path })
        val ask = sent.single()
        assertEquals("trackercdn.kugou.com", ask.router)
        assertEquals("viper_clear", ask.quality)
        assertEquals("1", ask.demotion)
        assertEquals("321006050", ask.albumAudioId)
        assertEquals("standard", source.level)
        assertEquals("auto", source.requestedLevel)
        assertEquals("mp3", source.format)
        assertEquals(2, source.channelCount)
        assertEquals(269_000L, source.durationMs)
        assertTrue(source.url.startsWith("http://fsandroid.tx.kugou.com/"))
    }

    @Test fun trackerPicksTheTierSoTheBestHashTheRowCarriesIsEnough() = runBlocking {
        server.enqueue(served("128"))
        repository().source(row(), AudioQuality.AUTO)
        assertEquals(high, drain().single().hash)
    }

    @Test fun demotedAnswerIsLabelledWithTheTierTheTrackerServed() = runBlocking {
        server.enqueue(served("flac", ext = "flac", bitRate = 937_000))
        val source = repository().source(row(), AudioQuality.AUTO)
        assertEquals("lossless", source.level)
        assertEquals("flac", source.format)
        assertEquals("auto", source.requestedLevel)
        assertEquals(1, drain().size)
    }

    @Test fun entitledTierIsServedUnchanged() = runBlocking {
        server.enqueue(served(ext = "flac", bitRate = 3_611_000))
        val source = repository().source(row(), AudioQuality.AUTO)
        assertEquals("kugou_viper_clear", source.level)
        val ask = drain().single()
        assertEquals("viper_clear", ask.quality)
        assertEquals("1", ask.demotion)
    }

    @Test fun requestedQualityIsNeverExceeded() = runBlocking {
        server.enqueue(served("128"))
        repository().source(row(), AudioQuality.LOSSLESS)
        val ask = drain().single()
        assertEquals("flac", ask.quality)
        assertEquals(sq, ask.hash)
    }

    @Test fun hiResMovesToTheRungBelowWhenSuperIsRefused() = runBlocking {
        // The tracker refuses `super` for a song without such a file instead of demoting it.
        server.enqueue(refused())
        server.enqueue(served("flac", ext = "flac", bitRate = 937_000))
        val source = repository().source(row(), AudioQuality.HIRES)
        assertEquals("lossless", source.level)
        assertEquals(listOf("super" to "1", "high" to "1"), drain().map { it.tier })
    }

    @Test fun hiResSongWithoutAnyPlayableTierStopsAfterThreeRequests() = runBlocking {
        repeat(3) { server.enqueue(refused()) }
        try {
            repository().source(row(), AudioQuality.HIRES)
            fail("A song with no playable tier must not resolve")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.AudioUnavailable, error.kind)
        }
        assertEquals(listOf("super" to "1", "high" to "1", "128" to null), drain().map { it.tier })
    }

    @Test fun panoramaKeepsSixChannels() = runBlocking {
        server.enqueue(served(ext = "flac", bitRate = 22_346_086))
        val source = repository().source(row(), AudioQuality.KUGOU_VIPER_ATMOS)
        assertEquals("kugou_viper_atmos", source.level)
        assertEquals(6, source.channelCount)
        assertEquals("viper_atmos", drain().single().quality)
    }

    @Test fun refusedSongFailsAfterOneBaseTierProbe() = runBlocking {
        server.enqueue(refused())
        server.enqueue(refused())
        try {
            repository().source(row(), AudioQuality.AUTO)
            fail("A song with no playable tier must not resolve")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.AudioUnavailable, error.kind)
        }
        assertEquals(listOf("viper_clear" to "1", "128" to null), drain().map { it.tier })
    }

    @Test fun baseTierIsTakenWhenTheTrackerIgnoresTheFlag() = runBlocking {
        server.enqueue(refused())
        server.enqueue(served())
        assertEquals("standard", repository().source(row(), AudioQuality.AUTO).level)
        assertEquals(listOf("viper_clear" to "1", "128" to null), drain().map { it.tier })
    }

    @Test fun standardQualityAsksOnce() = runBlocking {
        server.enqueue(refused())
        try {
            repository().source(row(), AudioQuality.STANDARD)
            fail("A refused song must not resolve")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.AudioUnavailable, error.kind)
        }
        val ask = drain().single()
        assertEquals("128", ask.quality)
        assertEquals(base, ask.hash)
    }

    @Test fun tierOutsideTheRequestedLadderIsReplacedByItsTopPlayableRung() = runBlocking {
        server.enqueue(served("viper_atmos", ext = "flac"))
        server.enqueue(served(ext = "flac", bitRate = 1_642_000))
        val source = repository().source(row(), AudioQuality.AUTO)
        assertEquals("hires", source.level)
        assertEquals(listOf("viper_clear" to "1", "high" to null), drain().map { it.tier })
    }

    @Test fun servedTierStandsWhenNoRungOfTheLadderIsPlayable() = runBlocking {
        server.enqueue(served("viper_atmos", ext = "flac"))
        server.enqueue(refused())
        val source = repository().source(row(), AudioQuality.AUTO)
        assertEquals("kugou_viper_atmos", source.level)
        assertEquals(6, source.channelCount)
        // The outside tier stands as soon as the best rung the row carries is refused.
        assertEquals(2, drain().size)
    }

    @Test fun transientFailureWhileProbingKeepsTheServedUrl() = runBlocking {
        server.enqueue(served("viper_atmos", ext = "flac"))
        server.enqueue(MockResponse().setResponseCode(502))
        val source = repository().source(row(), AudioQuality.AUTO)
        assertEquals("kugou_viper_atmos", source.level)
        assertEquals("http://fsandroid.tx.kugou.com/share/v3/file.flac", source.url)
        assertEquals(2, drain().size)
    }

    @Test fun hashOnlyRowAsksTheTierItsHashBelongsTo() = runBlocking {
        // The detail lookup fails, so the row keeps only the hashes it carried; the tier asked for
        // must be the best one of those, not the ladder ceiling the row has no hash for.
        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(served("flac", ext = "flac", bitRate = 937_000))
        val hashOnly = row(albumAudioId = 0)
        assertEquals("lossless", repository().source(hashOnly, AudioQuality.AUTO).level)
        val ask = drain().last()
        assertEquals("v5/url", ask.path)
        assertEquals("high", ask.quality)
        assertEquals(high, ask.hash)
    }

    @Test fun rowCarryingOnlyAnIdIsAskedOnce() = runBlocking {
        val idOnly = row().copy(kugou = KugouTrackRef(hash = "", albumAudioId = 321_006_050L))
        server.enqueue(served("128"))
        server.enqueue(refused())
        assertEquals("standard", repository().source(idOnly, AudioQuality.AUTO).level)
        try {
            repository().source(idOnly, AudioQuality.AUTO)
            fail("A refused song must not resolve")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.AudioUnavailable, error.kind)
        }
        val sent = drain()
        assertEquals(listOf("viper_clear" to "1", "viper_clear" to "1"), sent.map { it.tier })
        assertTrue(sent.all { it.hash.isEmpty() && it.albumAudioId == "321006050" })
    }

    @Test fun memberKeepsATierTheDemotingAnswerWithheld() = runBlocking {
        server.enqueue(membership())
        server.enqueue(served("128"))
        server.enqueue(served(ext = "flac", bitRate = 3_611_000))
        val source = repository(member).source(row(), AudioQuality.AUTO)
        assertEquals("kugou_viper_clear", source.level)
        // The same question twice: once allowing demotion, once without it.
        assertEquals(listOf("viper_clear" to "1", "viper_clear" to null), drain().filter { it.path == "v5/url" }.map { it.tier })
    }

    @Test fun memberAcceptsDemotionOnceTheSecondRequestConfirmsIt() = runBlocking {
        server.enqueue(membership())
        server.enqueue(served("flac", ext = "flac", bitRate = 937_000))
        server.enqueue(refused())
        assertEquals("lossless", repository(member).source(row(), AudioQuality.AUTO).level)
        assertEquals(3, drain().size)
    }

    @Test fun memberKeepsTheMiddleRungWhenSuperIsRefused() = runBlocking {
        // 无损 is the best rung this member may play: the refused `super` must not cost it.
        server.enqueue(membership())
        server.enqueue(refused())
        server.enqueue(served("flac", ext = "flac", bitRate = 937_000))
        server.enqueue(refused())
        assertEquals("lossless", repository(member).source(row(), AudioQuality.HIRES).level)
        assertEquals(listOf("super" to "1", "high" to "1", "high" to null),
            drain().filter { it.path == "v5/url" }.map { it.tier })
    }

    @Test fun memberKeepsTheServedTierWhenTheSecondRequestFailsOnTheWire() = runBlocking {
        server.enqueue(membership())
        server.enqueue(served("128"))
        server.enqueue(MockResponse().setResponseCode(502))
        assertEquals("standard", repository(member).source(row(), AudioQuality.AUTO).level)
        assertEquals(3, drain().size)
    }

    @Test fun unknownMembershipStillGetsTheNoDemotionCheck() = runBlocking {
        // The status refresh fails on the wire, so the cached vipType 0 is not trusted as a non-member.
        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(served("128"))
        server.enqueue(served(ext = "flac", bitRate = 3_611_000))
        assertEquals("kugou_viper_clear", repository(member).source(row(), AudioQuality.AUTO).level)
        assertEquals(listOf("viper_clear" to "1", "viper_clear" to null),
            drain().filter { it.path == "v5/url" }.map { it.tier })
    }

    @Test fun memberGrantedTheCeilingNeedsNoSecondRequest() = runBlocking {
        server.enqueue(membership())
        server.enqueue(served(ext = "flac", bitRate = 3_611_000))
        assertEquals("kugou_viper_clear", repository(member).source(row(), AudioQuality.AUTO).level)
        assertEquals(2, drain().size)
    }

    @Test fun expiredSessionIsReportedWithoutAnotherRequest() = runBlocking {
        server.enqueue(membership())
        server.enqueue(MockResponse().setBody("""{"status":2,"error_code":20018}"""))
        try {
            repository(member).source(row(), AudioQuality.AUTO)
            fail("An expired session must not resolve")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.Unauthorized, error.kind)
        }
        assertEquals(listOf("vipos/v1/vip_info/detail/query", "v5/url"), drain().map { it.path })
    }

    @Test fun rowWithoutAnIdIsResolvedBeforeTheTrackerIsAsked() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"status":1,"error_code":0,"data":[[{
            "album_audio_id":"321006050","audio_id":"20505418","author_name":"周杰伦","ori_audio_name":"晴天",
            "album_info":{"album_id":"966846","album_name":"叶惠美"},
            "audio_info":{"audio_id":"20505418","hash_128":"$base","hash_320":"$hq","hash_flac":"$sq","timelength":"269000"}}]]}"""))
        server.enqueue(MockResponse().setBody("""{"status":1,"error_code":0,"data":[{"album_audio_id":321006050,
            "relate_goods":[{"quality":"128","hash":"$base"},{"quality":"320","hash":"$hq"}]}]}"""))
        server.enqueue(served())
        assertEquals("standard", repository().source(row(albumAudioId = 0), AudioQuality.STANDARD).level)
        val sent = drain()
        assertEquals(listOf("v3/album_audio/audio", "v2/get_res_privilege/lite", "v5/url"), sent.map { it.path })
        assertEquals("321006050", sent.last().albumAudioId)
        assertEquals("128", sent.last().quality)
    }

    @Test fun playbackRequestDoesNotQueueBehindOtherCallsToTheSameHost() = runBlocking<Unit> {
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/hold" -> {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    MockResponse().setBody("""{"status":1}""")
                }
                "/queued", "/playback" -> MockResponse().setBody("""{"status":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        // One slot per host is the limit OkHttp applies to ordinary calls; five is the default.
        val shared = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 1 }).build()
        val client = KugouClient(shared)
        val base = server.url("/").toString()
        val holding = async(Dispatchers.IO) { client.call(base, "hold") }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val queued = async(Dispatchers.IO) { client.call(base, "queued") }
        val playback = async(Dispatchers.IO) { client.call(base, "playback", priority = true) }
        withTimeout(5_000) { playback.await() }
        assertTrue("An ordinary call must still wait for the slot", !queued.isCompleted)
        release.countDown()
        holding.await()
        queued.await()
    }
}
