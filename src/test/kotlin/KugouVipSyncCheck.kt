import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.kugou.KugouClient
import io.github.currencortex.music.data.kugou.KugouMusicRepository
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Skipping a KuGou song cancels the membership lookup its playback was waiting for; the next song must ask again. */
internal fun kugouVipSyncCheck() {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val requests = CopyOnWriteArrayList<String>()
    val http = OkHttpClient.Builder().addInterceptor { chain ->
        val path = chain.request().url.encodedPath
        requests += path
        val body = if (path == "/v5/url") """{"status":1,"priv_status":1,"is_quality_demotion":1,"quality_demotion":"128",
            "extName":"mp3","bitRate":128016,"fileSize":2145846,"timeLength":269,
            "url":["http://fsandroid.tx.kugou.com/share/v3/file.mp3"]}"""
        else {
            if (entered.count > 0) {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
            """{"status":1,"error_code":0,"data":{"is_vip":0,"vip_type":0}}"""
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("check")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()
    val tokens = object : TokenStore {
        private var value: String? =
            """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":123456,"token":"t0ken","appId":"1005","vipType":0}"""
        override fun read() = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }
    val repository = KugouMusicRepository(tokens, KugouClient(http),
        { "0123456789abcdef0123456789abcdef" }, gatewayBase = "http://kugou.invalid/")
    val song = Song(id = 321_006_050L, name = "晴天", musicSource = MusicSource.KUGOU, durationMs = 269_000,
        kugou = KugouTrackRef(hash = "A925B6F4818F1F73FFD6B7E146010046", albumAudioId = 321_006_050L))
    try {
        runBlocking {
            val skipped = async(Dispatchers.IO) { repository.source(song, AudioQuality.AUTO) }
            check(entered.await(5, TimeUnit.SECONDS)) { "membership was not read" }
            skipped.cancelAndJoin()
            release.countDown()
            requests.clear()

            // A known non-member takes the demoted answer as it is; an unknown status costs a second tracker request.
            check(repository.source(song, AudioQuality.AUTO).level == "standard")
            check(requests.toList() == listOf("/vipos/v1/vip_info/detail/query", "/v5/url")) { "requests=$requests" }
        }
    } finally {
        release.countDown()
        http.dispatcher.executorService.shutdown()
    }
    println("PASS KugouVipSyncCheck")
}
