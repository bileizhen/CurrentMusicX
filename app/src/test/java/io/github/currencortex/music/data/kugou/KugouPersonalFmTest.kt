package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.roaming.KugouRoamingRepository
import io.github.currencortex.music.data.roaming.RoamingChoice
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.TimeUnit

class KugouPersonalFmTest {
    private val server = MockWebServer().apply { start() }

    @After fun tearDown() { server.shutdown() }

    private val member = """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":123456,"token":"dummy_token","appId":"1005","vipType":6}"""

    private fun repository(saved: String? = null): KugouMusicRepository {
        val tokens = object : TokenStore {
            private var value: String? = saved
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        return KugouMusicRepository(
            tokenStore = tokens,
            client = KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()),
            newMid = { "0123456789abcdef0123456789abcdef" },
            gatewayBase = server.url("/").toString(),
        )
    }

    private fun fmBatch(
        vararg items: Triple<Long, String, String>,
        curMark: Long = 99999998L,
        markList: String = "",
    ): MockResponse {
        val songsJson = items.joinToString(",") { (mixId, hash, title) ->
            """
            {
                "hash":"$hash",
                "hash_128":"$hash",
                "songname":"$title",
                "author_name":"测试歌手",
                "mixsongid":"$mixId",
                "songid":${mixId + 1000},
                "album_id":"9001",
                "time_length":215,
                "sizable_cover":"http://imge.kugou.com/stdmusic/{size}/cover.jpg",
                "relate_goods":[
                    {"level":2,"quality":"128","hash":"$hash","albumname":"测试专辑"}
                ]
            }
            """.trimIndent()
        }
        return MockResponse().setBody(
            """{"status":1,"error_code":0,"data":{"cur_mark":$curMark,"mark_list":"$markList","song_list":[$songsJson]}}""",
        )
    }

    private fun takeBody(): JsonObject {
        val req = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("/persnfm.service/personal_recommend", req.requestUrl?.encodedPath)
        return Json.parseToJsonElement(req.body.readUtf8()).jsonObject
    }

    @Test fun personalFmUserInfoMatchesLibjAes256HexEnvelope() {
        assertEquals(
            "166531341c05c0d70cb80be7bfeaac76a497fc703cc6a42bbcc6ae2a4e3f8452",
            KugouProtocol.personalFmUserInfo("dummy_token"),
        )
        assertEquals("", KugouProtocol.personalFmUserInfo("   "))
    }

    @Test fun personalFmUsesLoginPlayAndChangeSongPoolActionsWithAuthEnvelope() = runBlocking {
        val hash1 = "11111111111111111111111111111111"
        val hash2 = "22222222222222222222222222222222"
        val hash3 = "33333333333333333333333333333333"
        val hash4 = "44444444444444444444444444444444"
        server.enqueue(fmBatch(Triple(101L, hash1, "第一首"), curMark = 10001L, markList = "m1"))
        server.enqueue(fmBatch(Triple(102L, hash2, "第二首"), curMark = 10002L, markList = "m2"))
        server.enqueue(fmBatch(Triple(103L, hash3, "尝鲜一"), curMark = 10003L, markList = "m3"))
        server.enqueue(fmBatch(Triple(104L, hash4, "尝鲜二"), curMark = 10004L, markList = "m4"))

        val roaming = KugouRoamingRepository(repository(member))
        val defaultChoice = RoamingChoice("0", "默认模式", poolId = "0")
        val freshChoice = RoamingChoice("1000002", "尝鲜模式", poolId = "1000002")

        val batch1 = roaming.songs(defaultChoice, emptyList())
        assertEquals(listOf(101L), batch1.map { it.id })
        assertEquals("测试专辑", batch1.single().album)

        val batch2 = roaming.songs(defaultChoice, listOf(101L))
        assertEquals(listOf(102L), batch2.map { it.id })

        val batch3 = roaming.songs(freshChoice, emptyList())
        assertEquals(listOf(103L), batch3.map { it.id })

        val batch4 = roaming.songs(freshChoice, listOf(103L))
        assertEquals(listOf(104L), batch4.map { it.id })

        val req1 = takeBody()
        assertEquals("login", req1["action"]?.jsonPrimitive?.content)
        assertEquals(0, req1["song_pool_id"]?.jsonPrimitive?.intOrNull)
        assertEquals(123456L, req1["userid"]?.jsonPrimitive?.longOrNull)
        assertEquals(123456L, req1["kguid"]?.jsonPrimitive?.longOrNull)
        assertEquals("dummy_token", req1["token"]?.jsonPrimitive?.content)
        assertEquals(KugouProtocol.personalFmUserInfo("dummy_token"), req1["u_info"]?.jsonPrimitive?.content)
        assertEquals(6, req1["vip_type"]?.jsonPrimitive?.intOrNull)

        val req2 = takeBody()
        assertEquals("play", req2["action"]?.jsonPrimitive?.content)
        assertEquals(0, req2["song_pool_id"]?.jsonPrimitive?.intOrNull)
        assertEquals(0, req2["remain_songcnt"]?.jsonPrimitive?.intOrNull)
        assertEquals(1, req2["is_overplay"]?.jsonPrimitive?.intOrNull)
        assertEquals(hash1, req2["hash"]?.jsonPrimitive?.content)
        assertEquals(1101L, req2["songid"]?.jsonPrimitive?.longOrNull)
        assertEquals("10001", req2["cur_mark"]?.jsonPrimitive?.content)
        assertEquals("m1", req2["mark_list"]?.jsonPrimitive?.content)
        assertEquals(hash1, req2["hash_like_list"]?.jsonPrimitive?.content)

        val req3 = takeBody()
        assertEquals("change_song_pool", req3["action"]?.jsonPrimitive?.content)
        assertEquals(1000002, req3["song_pool_id"]?.jsonPrimitive?.intOrNull)
        assertEquals(0, req3["remain_songcnt"]?.jsonPrimitive?.intOrNull)
        assertEquals(hash2, req3["hash"]?.jsonPrimitive?.content)

        val req4 = takeBody()
        assertEquals("play", req4["action"]?.jsonPrimitive?.content)
        assertEquals(1000002, req4["song_pool_id"]?.jsonPrimitive?.intOrNull)
        assertEquals(0, req4["remain_songcnt"]?.jsonPrimitive?.intOrNull)
        assertEquals(hash3, req4["hash"]?.jsonPrimitive?.content)
    }

    @Test fun anonymousPersonalFmOmitsAuthEnvelopeAndRetriesDuplicateBatch() = runBlocking {
        val dupHash = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        val freshHash = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        server.enqueue(fmBatch(Triple(201L, dupHash, "已听过")))
        server.enqueue(fmBatch(Triple(202L, freshHash, "新推荐")))

        val songs = repository().personalFmSongs(songPoolId = 88104, excludedIds = listOf(201L))
        assertEquals(listOf(202L), songs.map { it.id })

        val req1 = takeBody()
        assertEquals("login", req1["action"]?.jsonPrimitive?.content)
        assertEquals(0L, req1["userid"]?.jsonPrimitive?.longOrNull)
        assertNull(req1["token"])
        assertNull(req1["u_info"])
        assertFalse("kguid" in req1)

        val req2 = takeBody()
        assertEquals("play", req2["action"]?.jsonPrimitive?.content)
        assertEquals(88104, req2["song_pool_id"]?.jsonPrimitive?.intOrNull)
        assertEquals(0, req2["remain_songcnt"]?.jsonPrimitive?.intOrNull)
        assertTrue(req2["is_overplay"]?.jsonPrimitive?.intOrNull == 1)
    }
}
