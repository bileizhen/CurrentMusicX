package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Proxy

/** End times of a lapsed membership must not decide the current one. */
class KugouVipInfoTest {
    private val account = """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":123456,"token":"t0ken","appId":"1005","vipType":0}"""
    private lateinit var server: LocalHttpTestServer
    @Volatile private var data = "{}"

    @Before fun setUp() {
        server = LocalHttpTestServer {
            LocalHttpResponse(body = """{"status":1,"error_code":0,"data":$data}""")
        }
    }

    @After fun tearDown() = server.close()

    private fun membership(json: String, nowMs: Long = System.currentTimeMillis()): KugouVipInfo = runBlocking {
        data = json
        val tokens = object : TokenStore {
            private var value: String? = account
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        KugouMusicRepository(tokens, KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), clock = { nowMs }),
            { "0123456789abcdef0123456789abcdef" }, gatewayBase = server.url("/")).vipInfo()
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
        val endOfDay = noon + 12 * 3_600_000L // 2026-12-28 00:00 in Shanghai
        assertEquals(listOf(true, false), listOf("2026-12-27", "2026-12-26").map { KugouParsing.isAhead(it, noon) })
        assertTrue(KugouParsing.isAhead("2026-12-27", endOfDay - 1L))
        assertFalse(KugouParsing.isAhead("2026-12-27", endOfDay))
    }

    @Test fun aMinutePrecisionSuperMembershipLaterTodayStillWins() {
        val noon = 1_798_344_000_000L // 2026-12-27 12:00 in Shanghai
        val vip = membership(
            """{"is_vip":1,"vip_type":1,"su_vip_end_time":"2026-12-27 23:59","vip_end_time":"2026-12-27 23:59"}""",
            nowMs = noon,
        )
        assertEquals(KugouVipInfo(true, 6, "超级 VIP", "2026-12-27 23:59"), vip)
    }

    @Test fun aMinutePrecisionSuperMembershipEarlierTodayLeavesOrdinaryVipInPlace() {
        val noon = 1_798_344_000_000L // 2026-12-27 12:00 in Shanghai
        val vip = membership(
            """{"is_vip":1,"vip_type":1,"su_vip_end_time":"2026-12-27 11:59","vip_end_time":"2026-12-27 23:59"}""",
            nowMs = noon,
        )
        assertEquals(KugouVipInfo(true, 1, "酷狗 VIP", "2026-12-27 23:59"), vip)
    }

    @Test fun parseExpireMillisAndIsAheadRespectMinutePrecisionAndStrictFormatMatching() {
        val noon = 1_798_344_000_000L // 2026-12-27 12:00 in Shanghai
        val minuteTarget = noon + (11 * 60 + 59) * 60_000L // 2026-12-27 23:59 in Shanghai
        val endOfDay = noon + 12 * 3_600_000L // 2026-12-28 00:00 in Shanghai

        assertEquals(minuteTarget, KugouParsing.parseExpireMillis("2026-12-27 23:59"))
        assertEquals(minuteTarget + 59_000L, KugouParsing.parseExpireMillis("2026-12-27 23:59:59"))
        assertEquals(endOfDay, KugouParsing.parseExpireMillis("2026-12-27"))
        assertEquals(1_614_528_000_000L, KugouParsing.parseExpireMillis("1614528000"))
        assertEquals(1_614_528_000_000L, KugouParsing.parseExpireMillis("1614528000000"))

        assertNull(KugouParsing.parseExpireMillis(""))
        assertNull(KugouParsing.parseExpireMillis("0"))
        assertNull(KugouParsing.parseExpireMillis("0000-00-00 00:00:00"))
        assertNull(KugouParsing.parseExpireMillis("2026-12-27T23:59:59"))
        assertNull(KugouParsing.parseExpireMillis("2026-12-27 25:00"))
        assertNull(KugouParsing.parseExpireMillis("2026-12-27 23:59:99"))

        assertTrue(KugouParsing.isAhead("2026-12-27 23:59", noon))
        assertFalse(KugouParsing.isAhead("2026-12-27 12:00", noon))
        assertFalse(KugouParsing.isAhead("2026-12-27 11:59", noon))
        assertTrue(KugouParsing.isAhead("2026-12-27T23:59:59", noon))
        assertFalse(KugouParsing.isAhead("0000-00-00 00:00:00", noon))
        assertFalse(KugouParsing.isAhead("0", noon))
    }
}
