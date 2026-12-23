package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Skipping a song cancels the membership lookup its playback was waiting for. */
class KugouVipSyncTest {
    private val hash = "A925B6F4818F1F73FFD6B7E146010046"
    private val nonMember = """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":123456,"token":"t0ken","appId":"1005","vipType":0}"""
    private val entered = CountDownLatch(1)
    private val release = CountDownLatch(1)
    private val requests = CopyOnWriteArrayList<String>()
    private val server = MockWebServer()

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                requests += path
                if (path != "/v5/url") {
                    if (entered.count > 0) {
                        entered.countDown()
                        release.await(10, TimeUnit.SECONDS)
                    }
                    return MockResponse().setBody("""{"status":1,"error_code":0,"data":{"is_vip":0,"vip_type":0}}""")
                }
                return MockResponse().setBody("""{"status":1,"priv_status":1,"is_quality_demotion":1,"quality_demotion":"128",
                    "extName":"mp3","bitRate":128016,"fileSize":2145846,"timeLength":269,
                    "url":["http://fsandroid.tx.kugou.com/share/v3/file.mp3"]}""")
            }
        }
        server.start()
    }

    @After fun tearDown() {
        release.countDown()
        server.shutdown()
    }

    @Test fun membershipIsReadAgainAfterACancelledLookup() = runBlocking {
        val tokens = object : TokenStore {
            private var value: String? = nonMember
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        val repository = KugouMusicRepository(tokens, KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()),
            { "0123456789abcdef0123456789abcdef" }, gatewayBase = server.url("/").toString())
        val song = Song(id = 321_006_050L, name = "晴天", musicSource = MusicSource.KUGOU, durationMs = 269_000,
            kugou = KugouTrackRef(hash = hash, albumAudioId = 321_006_050L))

        val skipped = async(Dispatchers.IO) { repository.source(song, AudioQuality.AUTO) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        skipped.cancelAndJoin()
        release.countDown()
        requests.clear()

        // A known non-member takes the demoted answer as it is; an unknown status costs a second tracker request.
        assertEquals("standard", repository.source(song, AudioQuality.AUTO).level)
        assertEquals(listOf("/vipos/v1/vip_info/detail/query", "/v5/url"), requests.toList())
    }
}
