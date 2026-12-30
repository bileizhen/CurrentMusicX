// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** The account's top quality comes from its own request, which may fail while the profile succeeds. */
class QishuiMobileMaxQualityTest {
    private class MemoryTokenStore(var value: String?) : TokenStore {
        override fun read(): String? = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }

    @Volatile private var maxLevel: Int? = null
    @Volatile private var userId = "987654321"
    @Volatile private var stage = "vip"
    @Volatile private var commerceBodyOverride: String? = null
    @Volatile private var lastCommerceRequestBody: String = ""
    @Volatile private var commerceEntered: CountDownLatch? = null
    @Volatile private var commerceGate: CountDownLatch? = null
    @Volatile private var passportGate: CountDownLatch? = null
    private lateinit var server: LocalHttpTestServer

    // A VIP whose benefits reach Hi-Res, above the lossless default of that membership.
    private val store = MemoryTokenStore(
        """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=quality_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"VIP","mobileMaxQuality":"hi_res"}""",
    )

    @Before fun setUp() {
        server = LocalHttpTestServer { request ->
            when (request.path) {
                "/passport/token/beat/v2/" -> LocalHttpResponse(body = """{"message":"success","data":{}}""")
                "/luna/pc/me" -> LocalHttpResponse(
                    body = """{"status_code":0,"my_info":{"id":"$userId","nickname":"User","vip_stage":"$stage","is_vip":${stage.isNotEmpty() && stage != "free"}}}""",
                )
                "/luna/commerce/v2/commerce_info" -> {
                    lastCommerceRequestBody = request.body
                    commerceEntered?.countDown()
                    commerceGate?.await(10, TimeUnit.SECONDS)
                    commerceBodyOverride?.let { override ->
                        LocalHttpResponse(body = override)
                    } ?: maxLevel?.let { level ->
                        LocalHttpResponse(body = """{"status_code":0,"benefit_base":{"quality":{"max_level":$level}}}""")
                    } ?: LocalHttpResponse(code = 502, body = "")
                }
                "/passport/web/get_qrcode/", "/passport/callback" -> {
                    passportGate?.await(10, TimeUnit.SECONDS)
                    LocalHttpResponse(body = """{"message":"success","data":{}}""")
                }
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
    }

    @After fun tearDown() {
        commerceGate?.countDown()
        passportGate?.countDown()
        server.close()
    }

    private fun repository(
        callTimeoutMs: Long = QishuiMobileClient.DEFAULT_CALL_TIMEOUT_MS,
    ): QishuiMusicRepository {
        val base = server.url("/")
        return QishuiMusicRepository(
            tokenStore = store,
            httpClient = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
            newDeviceId = { "1234567890123456789" },
            mobileApiBaseUrl = base,
            mobileBeatBaseUrl = base,
            mobilePassportBaseUrl = base,
            mobileMinIntervalMs = 0L,
            mobileCallTimeoutMs = callTimeoutMs,
        )
    }

    private fun mobileClient(
        callTimeoutMs: Long = QishuiMobileClient.DEFAULT_CALL_TIMEOUT_MS,
    ): QishuiMobileClient {
        val base = server.url("/")
        return QishuiMobileClient(
            client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
            deviceId = "1234567890123456789",
            apiBaseUrl = base,
            beatBaseUrl = base,
            passportBaseUrl = base,
            minIntervalMs = 0L,
            callTimeoutMs = callTimeoutMs,
        )
    }

    private inline fun withCommerceGate(block: () -> Unit) {
        val gate = CountDownLatch(1)
        commerceGate = gate
        try {
            block()
        } finally {
            gate.countDown()
            commerceGate = null
        }
    }

    private inline fun withPassportGate(block: () -> Unit) {
        val gate = CountDownLatch(1)
        passportGate = gate
        try {
            block()
        } finally {
            gate.countDown()
            passportGate = null
        }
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

    @Test fun changedAccountDropsTheOldTierWhenItsLookupFails() = runBlocking {
        userId = "111222333"
        assertEquals("lossless", repository().verifyMobileSession().mobileMaxQuality)
    }

    @Test fun firstLoginShowsTheMembershipDefaultWhenTheLookupFails() = runBlocking {
        store.value = null
        assertEquals("lossless", repository().completeMobileCookieLogin("sessionid=new_cookie").mobileMaxQuality)
    }

    @Test fun callTimeoutOnCommerceInfoFallsBackInsteadOfAborting() = runBlocking {
        withCommerceGate {
            assertEquals("hi_res", repository(callTimeoutMs = 500L).renewMobileSession().mobileMaxQuality)
        }
        withCommerceGate {
            assertEquals("hi_res", repository(callTimeoutMs = 500L).verifyMobileSession().mobileMaxQuality)
        }
        store.value = null
        withCommerceGate {
            assertEquals(
                "lossless",
                repository(callTimeoutMs = 500L).completeMobileCookieLogin("sessionid=new_cookie").mobileMaxQuality,
            )
        }
    }

    @Test fun mobileClientCallTimeoutThrowsNetworkErrorNotCancellation() = runBlocking {
        val client = mobileClient(callTimeoutMs = 300L)

        withCommerceGate {
            try {
                client.postJson("/luna/commerce/v2/commerce_info", buildJsonObject {}, "sessionid=quality_cookie")
                fail("Expected ApiException(Network) on execute callTimeout")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Network, error.kind)
            }
        }

        withPassportGate {
            try {
                client.getQrCode()
                fail("Expected ApiException(Network) on executePassport callTimeout")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Network, error.kind)
            }
        }

        withPassportGate {
            try {
                client.followPassportRedirect(server.url("/passport/callback"), "sessionid=quality_cookie")
                fail("Expected ApiException(Network) on executeRawHeaders callTimeout")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Network, error.kind)
            }
        }
    }

    @Test fun coroutineCancellationDuringCommerceInfoStillPropagates() = runBlocking {
        val entered = CountDownLatch(1)
        commerceEntered = entered
        val repo = repository()
        val initialStored = store.value
        val completedNormally = AtomicBoolean(false)
        val caughtCancellation = AtomicBoolean(false)

        withCommerceGate {
            val job = launch(Dispatchers.IO) {
                try {
                    repo.renewMobileSession()
                    completedNormally.set(true)
                } catch (cancelled: CancellationException) {
                    caughtCancellation.set(true)
                    throw cancelled
                }
            }
            assertTrue("Expected /commerce_info request to reach server", entered.await(5, TimeUnit.SECONDS))
            job.cancel()
            job.join()
        }
        assertFalse("Cancelled renewal must not complete normally", completedNormally.get())
        assertTrue("Cancelled renewal must propagate CancellationException", caughtCancellation.get())
        assertEquals(initialStored, store.value)
    }

    @Test fun freeVipIncentiveAndPlayTrackBenefitsUpgradeMembershipToMember() = runBlocking {
        stage = "free"
        val futureSec = (System.currentTimeMillis() / 1000L) + 86_400L
        commerceBodyOverride = """
            {
              "status_code": 0,
              "membership": {"is_membership": false, "membership_type": "free", "expire_time": 0, "last_membership_type": "incentive_vip"},
              "benefit_base": {
                "play_track": {"expire_time": $futureSec},
                "quality": {"max_level": 3}
              },
              "incentive": {"available": true, "expire_time": $futureSec}
            }
        """.trimIndent()
        store.value = null
        val state = repository().completeMobileCookieLogin("sessionid=free_vip_cookie")
        assertTrue(lastCommerceRequestBody.contains(""""incentive""""))
        assertTrue(lastCommerceRequestBody.contains(""""activity_free_vip""""))
        assertEquals(QishuiMembership.MEMBER, state.mobileMembership)
        assertEquals("highest", state.mobileMaxQuality)
    }

    @Test fun expiredFreeVipIncentiveRemainsNoneMembership() = runBlocking {
        stage = "free"
        val expiredSec = 1_600_000_000L
        commerceBodyOverride = """
            {
              "status_code": 0,
              "membership": {"is_membership": false, "membership_type": "free", "expire_time": 0},
              "benefit_base": {
                "play_track": {"expire_time": $expiredSec},
                "quality": {"max_level": 3}
              },
              "incentive": {"available": true, "expire_time": $expiredSec}
            }
        """.trimIndent()
        store.value = null
        val state = repository().completeMobileCookieLogin("sessionid=expired_free_vip_cookie")
        assertEquals(QishuiMembership.NONE, state.mobileMembership)
    }
}
