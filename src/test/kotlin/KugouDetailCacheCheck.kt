import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.data.kugou.KugouClient
import io.github.currencortex.music.data.kugou.KugouMusicRepository
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private enum class DetailAnswer { NORMAL, FAIL, HOLD }

/** Answers the two KuGou song lookups and the comment list in memory, so no request leaves the machine. */
private class DetailGateway {
    @Volatile var metadata = DetailAnswer.NORMAL
    @Volatile var privilege = DetailAnswer.NORMAL
    val lookups = AtomicInteger()
    val held = CountDownLatch(1)
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val (answer, body) = when (chain.request().url.encodedPath) {
            "/v3/album_audio/audio" -> metadata.also { lookups.incrementAndGet() } to
                """{"status":1,"data":[[{"album_audio_id":"321006050","ori_audio_name":"晴天","author_name":"周杰伦",
                    "audio_info":{"audio_id":"1024","hash_128":"$BASE"}}]]}"""
            "/v2/get_res_privilege/lite" -> privilege.also { lookups.incrementAndGet() } to
                """{"status":1,"data":[{"album_audio_id":321006050,"relate_goods":[{"quality":"128","hash":"$BASE"},
                    {"quality":"flac","hash":"$SQ"}]}]}"""
            "/mcomment/r/v1/rank/topliked" -> DetailAnswer.NORMAL to """{"status":1,"count":7,"list":[]}"""
            else -> DetailAnswer.FAIL to ""
        }
        if (answer == DetailAnswer.HOLD) held.await(10, TimeUnit.SECONDS)
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (answer == DetailAnswer.NORMAL) 200 else 502).message("check")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()
    val repository = KugouMusicRepository(client = KugouClient(http),
        newMid = { "0123456789abcdef0123456789abcdef" }, gatewayBase = "http://kugou.invalid/")

    fun close() {
        held.countDown()
        http.dispatcher.executorService.shutdown()
    }

    companion object {
        const val BASE = "A925B6F4818F1F73FFD6B7E146010046"
        const val SQ = "0A69169202DE95AAF24A9944CCF0730D"
        /** A row without the audio id that comments need; the detail lookup supplies it. */
        val ROW = Song(id = 321_006_050L, name = "晴天", musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = BASE, albumAudioId = 321_006_050L))
    }
}

private fun detailGateway(block: suspend DetailGateway.() -> Unit) {
    val gateway = DetailGateway()
    try {
        runBlocking { gateway.block() }
    } finally {
        gateway.close()
    }
}

/** Song details are cached for the session, so an answer assembled from failed lookups must not be cached. */
internal fun kugouDetailCacheCheck() {
    // A finished lookup is still cached.
    detailGateway {
        repeat(2) { check(repository.detail(DetailGateway.ROW).kugou?.sqHash == DetailGateway.SQ) }
        check(lookups.get() == 2) { "lookups=${lookups.get()}" }
    }
    // One dropped request must not leave the song without comments until the app restarts.
    detailGateway {
        metadata = DetailAnswer.FAIL
        val first = try { repository.comments(DetailGateway.ROW) } catch (_: ApiException) { null }
        check(first == null) { "comments without an audio id: $first" }
        metadata = DetailAnswer.NORMAL
        val second = try { repository.comments(DetailGateway.ROW) } catch (_: ApiException) { null }
        check(second?.total == 7L) { "the failed lookup was cached: $second" }
    }
    // The other lookup failing is retried as well.
    detailGateway {
        privilege = DetailAnswer.FAIL
        check(repository.detail(DetailGateway.ROW).kugou?.sqHash.isNullOrEmpty())
        privilege = DetailAnswer.NORMAL
        check(repository.detail(DetailGateway.ROW).kugou?.sqHash == DetailGateway.SQ) { "privilege lookup was not retried" }
    }
    // The MV backdrop gives up after a few seconds, or when the song changes.
    detailGateway {
        metadata = DetailAnswer.HOLD
        check(withTimeoutOrNull(500) { repository.detail(DetailGateway.ROW) } == null)
        metadata = DetailAnswer.NORMAL
        held.countDown()
        check(repository.detail(DetailGateway.ROW).kugou?.audioId == 1024L) { "a cancelled lookup was cached" }
    }
    println("PASS KugouDetailCacheCheck")
}
