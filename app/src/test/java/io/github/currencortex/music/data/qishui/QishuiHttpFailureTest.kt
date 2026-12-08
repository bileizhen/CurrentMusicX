package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.net.Proxy

class QishuiHttpFailureTest {
    @Test fun serverErrorsRemainTransientButAuthErrorsRemainDenials() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val client = QishuiClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), "1234567890123456789")
            for ((status, kind) in listOf(500 to ErrorKind.Server, 503 to ErrorKind.Server,
                401 to ErrorKind.Unauthorized, 403 to ErrorKind.Unauthorized, 429 to ErrorKind.RateLimited)) {
                server.enqueue(MockResponse().setResponseCode(status))
                try {
                    client.raw(server.url("/metadata"))
                    fail("Expected HTTP $status to fail")
                } catch (failure: ApiException) {
                    assertEquals("HTTP $status", kind, failure.kind)
                    assertEquals(status, failure.status)
                }
            }
        } finally { server.shutdown() }
    }
}
