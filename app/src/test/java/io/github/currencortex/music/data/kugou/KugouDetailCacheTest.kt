package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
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

/** Details are cached per song, so an answer assembled from failed lookups must not become the cached one. */
class KugouDetailCacheTest {
    private enum class Answer { NORMAL, FAIL, HOLD }

    private val base = "A925B6F4818F1F73FFD6B7E146010046"
    private val hq = "1B56126A8A03924F1DD066259C095CBC"
    private val sq = "0A69169202DE95AAF24A9944CCF0730D"
    private val release = CountDownLatch(1)
    private val requests = AtomicInteger()
    @Volatile private var metadata = Answer.NORMAL
    @Volatile private var privilege = Answer.NORMAL
    private val server = MockWebServer()

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.incrementAndGet()
                return if (request.requestUrl?.encodedPath == "/v3/album_audio/audio") answer(metadata, """
                    {"status":1,"data":[[{"album_audio_id":"321006050","ori_audio_name":"晴天","author_name":"周杰伦",
                    "audio_info":{"hash_128":"$base"}}]]}""")
                else answer(privilege, """
                    {"status":1,"data":[{"album_audio_id":321006050,"relate_goods":[{"quality":"128","hash":"$base"},
                    {"quality":"320","hash":"$hq"},{"quality":"flac","hash":"$sq"}]}]}""")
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
        KugouMusicRepository(client = KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()),
            newMid = { "0123456789abcdef0123456789abcdef" }, gatewayBase = server.url("/").toString())
    }

    /** A row that only carries the base hash; the other tiers come from the privilege lookup. */
    private val row = Song(id = 321_006_050L, name = "晴天", musicSource = MusicSource.KUGOU,
        kugou = KugouTrackRef(hash = base, albumAudioId = 321_006_050L))
    private val fromRow = setOf(AudioQuality.STANDARD)
    private val everyTier = setOf(AudioQuality.STANDARD, AudioQuality.EXHIGH, AudioQuality.LOSSLESS)

    @Test fun finishedLookupIsCached() = runBlocking {
        assertEquals(everyTier, repository.qualities(row))
        assertEquals(everyTier, repository.qualities(row))
        assertEquals(2, requests.get())
    }

    @Test fun failedPrivilegeLookupIsRetriedNextTime() = runBlocking {
        privilege = Answer.FAIL
        assertEquals(fromRow, repository.qualities(row))
        privilege = Answer.NORMAL
        assertEquals(everyTier, repository.qualities(row))
    }

    @Test fun failedMetadataLookupIsRetriedNextTime() = runBlocking {
        metadata = Answer.FAIL
        assertEquals("", repository.detailById(row.id).name)
        metadata = Answer.NORMAL
        assertEquals("晴天", repository.detailById(row.id).name)
    }

    /** Playback and the quality probe both give the detail lookup a deadline. */
    @Test fun timedOutLookupIsRetriedNextTime() = runBlocking {
        privilege = Answer.HOLD
        assertNull(withTimeoutOrNull(500) { repository.detail(row) })
        privilege = Answer.NORMAL
        release.countDown()
        assertEquals(everyTier, repository.qualities(row))
    }
}
