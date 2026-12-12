package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.Proxy

class QqRecentlyPlayedTest {
    @Test fun recentHistoryIncludesOlderSongsAndSortsMixedTimestampUnits() = runBlocking {
        MockWebServer().use { server ->
            val playedAtSeconds = System.currentTimeMillis() / 1000 - 60
            val olderAtSeconds = playedAtSeconds - 14 * 24 * 60 * 60
            val response = """
                {"code":0,"music.musicasset.PlayRecentlyRead.GetPlayRecentlyInfo":{"code":0,"data":{
                    "songList":[
                        {"track":{"mid":"older","name":"以前听的"},"lastTime":$olderAtSeconds},
                        {"track":{"mid":"middle","name":"近期听的"},"lastTime":$playedAtSeconds},
                        {"track":{"mid":"latest","name":"刚播放"},"lastTime":${playedAtSeconds * 1000 + 200}}
                    ]
                }}}
            """.trimIndent()
            server.enqueue(MockResponse().setBody(response))
            server.enqueue(MockResponse().setBody(response))
            val client = QqDirectMusicClient(
                OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), cgiUrl = server.url("/cgi").toString())
            val credential = mapOf("credential" to """{"musicid":1234,"musickey":"test"}""")
            suspend fun fetch(path: String) =
                client.call("native/user/$path", credential, null, "GET", true, false, false)
                    .getValue("data").jsonObject

            val recent = QqMusicParsing.songs(fetch("recently-played"))
            assertEquals(listOf("latest", "middle", "older"), recent.map { it.qqMusic?.mid })
            val weekly = QqMusicParsing.listeningRankPage(fetch("listening-rank"))
            assertEquals(listOf("middle", "latest"), weekly.entries.map { it.song.qqMusic?.mid })
        }
    }

    @Test fun recentHistoryCapsDirectAndRepositoryResultsAt100Songs() = runBlocking {
        MockWebServer().use { server ->
            val nowSec = System.currentTimeMillis() / 1000
            val songList = buildJsonArray {
                for (i in 1..150) {
                    add(buildJsonObject {
                        put("track", buildJsonObject {
                            put("mid", "mid$i")
                            put("name", "Song $i")
                        })
                        put("lastTime", nowSec - (200 - i))
                    })
                }
            }
            val payload = buildJsonObject {
                put("code", 0)
                put("music.musicasset.PlayRecentlyRead.GetPlayRecentlyInfo", buildJsonObject {
                    put("code", 0)
                    put("data", buildJsonObject { put("songList", songList) })
                })
            }.toString()
            repeat(3) { server.enqueue(MockResponse().setBody(payload)) }

            val direct = QqDirectMusicClient(
                OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
                cgiUrl = server.url("/cgi").toString(),
            )
            val sessionJson = """{"musicid":1234,"musickey":"test"}"""
            val directRecent = QqMusicParsing.songs(
                direct.call("native/user/recently-played", mapOf("credential" to sessionJson), null, "GET", true, false, false)
                    .getValue("data").jsonObject,
            )
            assertEquals(100, directRecent.size)
            assertEquals("mid150", directRecent.first().qqMusic?.mid)
            assertEquals("mid51", directRecent.last().qqMusic?.mid)

            val savedStore = object : TokenStore {
                private var value: String? = buildJsonObject {
                    put("legacy", buildJsonObject {
                        put("session", sessionJson)
                        put("uin", "1234")
                    })
                }.toString()
                override fun read() = value
                override fun write(token: String) { value = token }
                override fun clear() { value = null }
            }
            val repo = QqMusicRepository(
                api = ApiClient({ "https://unused.invalid" }, { null }, {}),
                owner = { RequestSession("https://unused.invalid", null) },
                tokenStore = savedStore,
                direct = direct,
            )

            val repoDefault = repo.recentlyPlayed()
            assertEquals(100, repoDefault.size)
            assertEquals("mid150", repoDefault.first().qqMusic?.mid)
            assertEquals("mid51", repoDefault.last().qqMusic?.mid)

            val repoLimited = repo.recentlyPlayed(limit = 20)
            assertEquals(20, repoLimited.size)
            assertEquals("mid150", repoLimited.first().qqMusic?.mid)
            assertEquals("mid131", repoLimited.last().qqMusic?.mid)
        }
    }
}
