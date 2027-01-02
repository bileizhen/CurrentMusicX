package io.github.currencortex.music.data.kugou

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** MV details are merged from several lookups, so an answer missing one of them must not be cached. */
class KugouMvDetailCacheTest {
    private enum class Answer { NORMAL, FAIL, HOLD }

    private val hd = "1B56126A8A03924F1DD066259C095CBC"
    private val fhd = "0A69169202DE95AAF24A9944CCF0730D"
    private val release = CountDownLatch(1)
    private val requests = AtomicInteger()
    @Volatile private var play = Answer.NORMAL
    @Volatile private var metadata = Answer.NORMAL
    private val server = MockWebServer()

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                return when (request.requestUrl?.encodedPath) {
                    "/openapi/v1/unique/union_mv_play" -> answer(play, """
                        {"status":1,"data":[{"video_id":778899,"h264":{"hd_hash":"$hd"}}]}""")
                    "/openapi/kmr/v1/mv" -> answer(metadata, """
                        {"status":1,"data":[{"base":{"video_id":778899,"mv_name":"晴天"},"h264":{"fhd_hash":"$fhd"}}]}""")
                    else -> MockResponse().setResponseCode(502)
                }
            }
        }
        server.start()
    }

    @After fun tearDown() {
        release.countDown()
        server.shutdown()
    }

    private fun answer(kind: Answer, body: String): MockResponse = when (kind) {
        Answer.NORMAL -> MockResponse().setBody(body)
        Answer.FAIL -> MockResponse().setResponseCode(502)
        Answer.HOLD -> {
            release.await(10, TimeUnit.SECONDS)
            MockResponse().setResponseCode(502)
        }
    }

    private val repository by lazy {
        val base = server.url("/").toString()
        KugouMusicRepository(client = KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()),
            newMid = { "0123456789abcdef0123456789abcdef" }, gatewayBase = base, openApiBase = base)
    }

    private suspend fun load() = repository.mvDetail("vid_778899")

    @Test fun directHashRemainsCandidateWhenQualityMetadataIsEmpty() {
        val detail = KugouMvDetail(id = 778899, hash = hd)
        assertEquals(listOf(1080 to hd), kugouMvPlaybackCandidates(detail, 1080))
    }

    @Test fun qualityCandidatesStayWithinCapAndDeduplicateHash() {
        val detail = KugouMvDetail(
            id = 778899,
            hash = hd,
            qualityHashes = mapOf(2160 to "too-high", 1080 to fhd, 720 to hd.lowercase()),
        )
        assertEquals(listOf(1080 to fhd, 720 to hd.lowercase()), kugouMvPlaybackCandidates(detail, 1080))
    }

    @Test fun directHashCannotReintroduceAnOverCapRendition() {
        val detail = KugouMvDetail(id = 778899, hash = fhd.lowercase(), qualityHashes = mapOf(1080 to fhd))
        assertEquals(emptyList<Pair<Int, String>>(), kugouMvPlaybackCandidates(detail, 720))
        assertEquals(listOf(1080 to fhd), kugouMvPlaybackCandidates(detail, 2160))
        val mixed = detail.copy(qualityHashes = mapOf(1080 to fhd, 720 to hd))
        assertEquals(listOf(720 to hd), kugouMvPlaybackCandidates(mixed, 720))
    }

    @Test fun videoIdCannotBypassKnownQualityLimit() = runBlocking {
        play = Answer.FAIL
        assertNull(repository.playbackMv("vid_778899", 720))
        assertEquals(2, requests.get())
    }

    @Test fun finishedLookupIsCached() = runBlocking {
        repeat(2) {
            val detail = load()
            assertEquals("晴天", detail.name)
            assertEquals(mapOf(1080 to fhd, 720 to hd), detail.qualityHashes)
        }
        assertEquals(2, requests.get())
    }

    @Test fun failedMetadataLookupIsRetriedNextTime() = runBlocking {
        metadata = Answer.FAIL
        val partial = load()
        assertEquals("", partial.name)
        assertEquals(mapOf(720 to hd), partial.qualityHashes)
        metadata = Answer.NORMAL
        val detail = load()
        assertEquals("晴天", detail.name)
        assertEquals(mapOf(1080 to fhd, 720 to hd), detail.qualityHashes)
    }

    @Test fun failedPlayLookupIsRetriedNextTime() = runBlocking {
        play = Answer.FAIL
        assertEquals(mapOf(1080 to fhd), load().qualityHashes)
        play = Answer.NORMAL
        assertEquals(mapOf(1080 to fhd, 720 to hd), load().qualityHashes)
    }

    /** Leaving the page cancels the lookup half way through. */
    @Test fun cancelledLookupIsRetriedNextTime() = runBlocking {
        metadata = Answer.HOLD
        assertNull(withTimeoutOrNull(500) { load() })
        metadata = Answer.NORMAL
        release.countDown()
        assertEquals("晴天", load().name)
    }
}
