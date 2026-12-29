import io.github.currencortex.music.data.kugou.KugouClient
import io.github.currencortex.music.data.kugou.KugouMusicRepository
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

private enum class MvAnswer { NORMAL, FAIL, HOLD }

/** Answers the two KuGou MV lookups in memory, so no request leaves the machine. */
private class MvGateway {
    @Volatile var play = MvAnswer.NORMAL
    @Volatile var metadata = MvAnswer.NORMAL
    val requests = AtomicInteger()
    val held = CountDownLatch(1)
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        requests.incrementAndGet()
        val (answer, body) = when (chain.request().url.encodedPath) {
            "/openapi/v1/unique/union_mv_play" ->
                play to """{"status":1,"data":[{"video_id":778899,"h264":{"hd_hash":"$HD"}}]}"""
            "/openapi/kmr/v1/mv" ->
                metadata to """{"status":1,"data":[{"base":{"video_id":778899,"mv_name":"晴天"},"h264":{"fhd_hash":"$FHD"}}]}"""
            else -> MvAnswer.FAIL to ""
        }
        if (answer == MvAnswer.HOLD) held.await(10, TimeUnit.SECONDS)
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (answer == MvAnswer.NORMAL) 200 else 502).message("check")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()
    private val base = "http://kugou.invalid/"
    private val repository = KugouMusicRepository(client = KugouClient(http),
        newMid = { "0123456789abcdef0123456789abcdef" }, gatewayBase = base, openApiBase = base)

    suspend fun load() = repository.mvDetail("vid_778899")

    fun close() {
        held.countDown()
        http.dispatcher.executorService.shutdown()
    }

    companion object {
        const val HD = "1B56126A8A03924F1DD066259C095CBC"
        const val FHD = "0A69169202DE95AAF24A9944CCF0730D"
        val ALL = mapOf(1080 to FHD, 720 to HD)
    }
}

private fun mvGateway(block: suspend MvGateway.() -> Unit) {
    val gateway = MvGateway()
    try {
        runBlocking { gateway.block() }
    } finally {
        gateway.close()
    }
}

/** MV details are merged from several lookups, so an answer missing one of them must not be cached. */
internal fun kugouMvDetailCheck() {
    // A finished lookup is still cached.
    mvGateway {
        repeat(2) { check(load().qualityHashes == MvGateway.ALL) }
        check(requests.get() == 2) { "requests=${requests.get()}" }
    }
    // Either lookup failing once is retried the next time the MV is opened.
    mvGateway {
        metadata = MvAnswer.FAIL
        check(load().qualityHashes == mapOf(720 to MvGateway.HD))
        metadata = MvAnswer.NORMAL
        val detail = load()
        check(detail.name == "晴天" && detail.qualityHashes == MvGateway.ALL) { "metadata: $detail" }
    }
    mvGateway {
        play = MvAnswer.FAIL
        check(load().qualityHashes == mapOf(1080 to MvGateway.FHD))
        play = MvAnswer.NORMAL
        check(load().qualityHashes == MvGateway.ALL) { "play lookup was not retried" }
    }
    // The backdrop gives up on a slow quality after a few seconds, or when the song changes.
    mvGateway {
        metadata = MvAnswer.HOLD
        check(withTimeoutOrNull(500) { load() } == null)
        metadata = MvAnswer.NORMAL
        held.countDown()
        check(load().qualityHashes == MvGateway.ALL) { "a cancelled lookup was cached" }
    }
    println("PASS KugouMvDetailCheck")
}
