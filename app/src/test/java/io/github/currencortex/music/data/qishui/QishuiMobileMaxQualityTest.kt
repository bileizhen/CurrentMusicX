// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.net.Proxy

/** The account's top quality comes from its own request, which may fail while the profile succeeds. */
class QishuiMobileMaxQualityTest {
    private class MemoryTokenStore(var value: String?) : TokenStore {
        override fun read(): String? = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }

    @Volatile private var maxLevel: Int? = null
    @Volatile private var stage = "vip"
    private val server = MockWebServer()

    // A VIP whose benefits reach Hi-Res, above the lossless default of that membership.
    private val store = MemoryTokenStore(
        """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=quality_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"VIP","mobileMaxQuality":"hi_res"}""",
    )

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/passport/token/beat/v2/" -> MockResponse().setBody("""{"message":"success","data":{}}""")
                "/luna/pc/me" -> MockResponse().setBody(
                    """{"status_code":0,"my_info":{"id":"987654321","nickname":"User","vip_stage":"$stage","is_vip":${stage.isNotEmpty()}}}""")
                "/luna/commerce/v2/commerce_info" -> maxLevel?.let { level ->
                    MockResponse().setBody("""{"status_code":0,"benefit_base":{"quality":{"max_level":$level}}}""")
                } ?: MockResponse().setResponseCode(502)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown() }

    private fun repository(): QishuiMusicRepository {
        val base = server.url("/").toString()
        return QishuiMusicRepository(
            tokenStore = store,
            httpClient = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
            newDeviceId = { "1234567890123456789" },
            mobileApiBaseUrl = base,
            mobileBeatBaseUrl = base,
            mobilePassportBaseUrl = base,
            mobileMinIntervalMs = 0L,
        )
    }

    @Test fun renewKeepsTheKnownTierWhenItsLookupFails() = runBlocking {
        assertEquals("hi_res", repository().renewMobileSession().mobileMaxQuality)
        assertEquals("hi_res", repository().state.value.mobileMaxQuality)
    }

    @Test fun verifyKeepsTheKnownTierWhenItsLookupFails() = runBlocking {
        assertEquals("hi_res", repository().verifyMobileSession().mobileMaxQuality)
        assertEquals("hi_res", repository().state.value.mobileMaxQuality)
    }

    @Test fun renewTakesTheTierTheServerReports() = runBlocking {
        maxLevel = 4
        assertEquals("lossless", repository().renewMobileSession().mobileMaxQuality)
    }

    @Test fun changedMembershipDropsTheOldTierWhenItsLookupFails() = runBlocking {
        stage = ""
        assertEquals("highest", repository().renewMobileSession().mobileMaxQuality)
    }

    @Test fun firstLoginShowsTheMembershipDefaultWhenTheLookupFails() = runBlocking {
        store.value = null
        assertEquals("lossless", repository().completeMobileCookieLogin("sessionid=new_cookie").mobileMaxQuality)
    }
}
