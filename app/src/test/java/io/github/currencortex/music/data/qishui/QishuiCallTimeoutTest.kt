// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.appResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

/** OkHttp cancels its own call when the call timeout fires; the waiting coroutine was never cancelled. */
class QishuiCallTimeoutTest {
    private val base = "http://127.0.0.1:9/"
    private val timeout = object : EventListener() {
        override fun callStart(call: Call) = call.cancel()
    }
    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).eventListener(timeout).build()
    private val car = QishuiClient(http, "1234567890123456789", base, base, base)
    private val mobile = QishuiMobileClient(http, "1234567890123456789",
        apiBaseUrl = base, beatBaseUrl = base, minIntervalMs = 0L)

    private fun assertNetworkFailure(block: suspend () -> Unit) = runBlocking {
        // appResult rethrows cancellation, which would leave the screen without any message.
        assertEquals(ErrorKind.Network, (appResult(block) as AppResult.Failure).kind)
    }

    @Test fun carRequest() = assertNetworkFailure { car.raw(base.toHttpUrl()) }
    @Test fun carPublicRead() = assertNetworkFailure { car.platform("search") }
    @Test fun sharePage() = assertNetworkFailure { car.page(base.toHttpUrl()) }
    @Test fun mobileRequest() = assertNetworkFailure { mobile.beat("sessionid=a") }
    @Test fun mobileQr() = assertNetworkFailure { mobile.checkQrConnect("token", "") }
    @Test fun mobileRedirect() = assertNetworkFailure { mobile.followPassportRedirect(base, "") }

    @Test fun cancelledCallerStillEndsAsCancelled() = runBlocking {
        val started = CompletableDeferred<Call>()
        val client = QishuiClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).eventListener(object : EventListener() {
            override fun callStart(call: Call) { started.complete(call) }
        }).build(), "1234567890123456789")
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            var failure: Throwable? = null
            val job = launch {
                try { client.raw("http://127.0.0.1:${silent.localPort}/".toHttpUrl()) }
                catch (error: Throwable) { failure = error; throw error }
            }
            val call = started.await()
            job.cancel()
            job.join()
            assertTrue(call.isCanceled())
            assertTrue(failure is kotlinx.coroutines.CancellationException)
        }
    }
}
