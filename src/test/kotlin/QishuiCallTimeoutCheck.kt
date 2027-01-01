import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.qishui.QishuiClient
import io.github.currencortex.music.data.qishui.QishuiMobileClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket

/** OkHttp cancels its own call when the call timeout fires; the waiting coroutine was never cancelled. */
internal fun qishuiCallTimeoutCheck() {
    val base = "http://127.0.0.1:9/"
    val device = "1234567890123456789"
    fun client(listener: EventListener) =
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY).eventListener(listener).build()
    val timedOut = client(object : EventListener() {
        override fun callStart(call: Call) = call.cancel()
    })
    val car = QishuiClient(timedOut, device, base, base, base)
    val mobile = QishuiMobileClient(timedOut, device, apiBaseUrl = base, beatBaseUrl = base, minIntervalMs = 0L)

    fun expectNetwork(name: String, block: suspend () -> Unit) = runBlocking {
        // appResult rethrows cancellation, which would leave the page without any message.
        val result = try { appResult(block) } catch (e: CancellationException) { null }
        check((result as? AppResult.Failure)?.kind == ErrorKind.Network) { "$name -> $result" }
    }
    expectNetwork("car request") { car.raw(base.toHttpUrl()) }
    expectNetwork("car public read") { car.platform("search") }
    expectNetwork("share page") { car.page(base.toHttpUrl()) }
    expectNetwork("mobile request") { mobile.beat("sessionid=a") }
    expectNetwork("mobile QR") { mobile.checkQrConnect("token", "") }
    expectNetwork("mobile redirect") { mobile.followPassportRedirect(base, "") }

    // A caller that really is cancelled still ends as cancelled.
    runBlocking {
        val started = CompletableDeferred<Call>()
        val waiting = QishuiClient(client(object : EventListener() {
            override fun callStart(call: Call) { started.complete(call) }
        }), device)
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { silent ->
            var failure: Throwable? = null
            val job = launch {
                try { waiting.raw("http://127.0.0.1:${silent.localPort}/".toHttpUrl()) }
                catch (error: Throwable) { failure = error; throw error }
            }
            val call = started.await()
            job.cancel()
            job.join()
            check(call.isCanceled())
            check(failure is CancellationException) { "cancelled caller -> $failure" }
        }
    }
    println("PASS QishuiCallTimeoutCheck")
}
