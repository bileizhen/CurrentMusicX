package io.github.currencortex.music.data.kugou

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

/** End times of a lapsed membership must not decide the current one. */
class KugouVipInfoTest {
    private val account = """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":123456,"token":"t0ken","appId":"1005","vipType":0}"""
    private val server = MockWebServer()
    @Volatile private var data = "{}"

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setBody("""{"status":1,"error_code":0,"data":$data}""")
        }
        server.start()
    }

    @After fun tearDown() = server.shutdown()

    private fun membership(json: String): KugouVipInfo = runBlocking {
        data = json
        val tokens = object : TokenStore {
            private var value: String? = account
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        KugouMusicRepository(tokens, KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()),
            { "0123456789abcdef0123456789abcdef" }, gatewayBase = server.url("/").toString()).vipInfo()
    }

    @Test fun aLapsedSuperMembershipLeavesTheOrdinaryOneInPlace() {
        val vip = membership("""{"is_vip":1,"vip_type":1,"su_vip_end_time":"2021-03-01 00:00:00",
            "su_vip_y_endtime":1614528000,"vip_end_time":"2099-03-01 00:00:00"}""")
        assertEquals(KugouVipInfo(true, 1, "酷狗 VIP", "2099-03-01 00:00:00"), vip)
    }

    @Test fun aLapsedSuperMembershipAloneIsNoMembership() {
        val vip = membership("""{"is_vip":0,"vip_type":0,"su_vip_end_time":"2021-03-01 00:00:00"}""")
        assertEquals(KugouVipInfo(false, 0, "普通用户", "2021-03-01 00:00:00"), vip)
    }

    @Test fun anUnsetEndTimeIsNoSuperMembership() {
        val vip = membership("""{"is_vip":1,"vip_type":1,"su_vip_end_time":"0000-00-00 00:00:00","vip_end_time":"2099-03-01"}""")
        assertEquals(KugouVipInfo(true, 1, "酷狗 VIP", "2099-03-01"), vip)
    }

    @Test fun aRunningSuperMembershipStillWins() {
        val vip = membership("""{"is_vip":1,"vip_type":1,"su_vip_end_time":"2099-03-01 00:00:00","vip_end_time":"2098-03-01 00:00:00"}""")
        assertEquals(KugouVipInfo(true, 6, "超级 VIP", "2099-03-01 00:00:00"), vip)
    }

    @Test fun aBareDateLastsThroughItsDay() {
        val noon = 1_798_344_000_000L // 2026-12-27 12:00 in Shanghai
        assertEquals(listOf(true, false), listOf("2026-12-27", "2026-12-26").map { KugouParsing.isAhead(it, noon) })
    }
}
