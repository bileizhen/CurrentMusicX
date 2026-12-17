package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class QqPlaylistTracksTest {
    private val credential = mapOf(
        "credential" to """{"musicid":1234,"musickey":"test-key","encrypt_uin":"enc1234"}""",
    )

    @Test
    fun editPlaylistTracksResolvesDirIdAndUsesAndroidWriteTransport() = runBlocking {
        val writeRequests = mutableListOf<JsonObject>()
        var playlistBaseReads = 0
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    val req0 = body["req_0"]?.jsonObject
                    if (req0 != null) {
                        val module = req0["module"]!!.jsonPrimitive.content
                        val method = req0["method"]!!.jsonPrimitive.content
                        return when ("$module.$method") {
                            "music.getSession.session.GetSession" -> MockResponse().setBody(
                                """{"code":0,"req_0":{"code":0,"data":{"session":{"uid":"u1","sid":"s1"}}}}""",
                            )
                            "music.musicasset.PlaylistDetailWrite.AddSonglist",
                            "music.musicasset.PlaylistDetailWrite.DelSonglist",
                            -> {
                                writeRequests += body
                                MockResponse().setBody(
                                    """{"code":0,"req_0":{"code":0,"data":{"retCode":0}}}""",
                                )
                            }
                            else -> MockResponse().setResponseCode(404)
                        }
                    }
                    return when {
                        body.containsKey("music.musicasset.PlaylistBaseRead.GetPlaylistByUin") -> {
                            playlistBaseReads++
                            MockResponse().setBody(
                                """{"code":0,"music.musicasset.PlaylistBaseRead.GetPlaylistByUin":{"code":0,"data":{"v_playlist":[{"tid":9482716253,"dirId":12,"dirName":"收藏夹"}]}}}""",
                            )
                        }
                        body.containsKey("music.musicasset.PlaylistFavRead.CgiGetPlaylistFavInfo") ->
                            MockResponse().setBody(
                                """{"code":0,"music.musicasset.PlaylistFavRead.CgiGetPlaylistFavInfo":{"code":0,"data":{"playlists":[]}}}""",
                            )
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }

            val client = QqDirectMusicClient(
                OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
                cgiUrl = server.url("/cgi").toString(),
            )

            val addResult = client.call(
                path = "native/user/playlist/tracks",
                query = credential,
                body = buildJsonObject {
                    put("tid", "9482716253")
                    put("op", "add")
                    put("songs", buildJsonArray {
                        add(buildJsonObject { put("id", 556677L); put("type", 0) })
                    })
                },
                method = "POST",
                requiresSession = true,
                qr = false,
                login = false,
            )["data"]!!.jsonObject

            assertTrue(addResult["changed"]!!.jsonPrimitive.boolean)
            assertEquals("present", addResult["verification"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            assertEquals(1, playlistBaseReads)

            val delResult = client.call(
                path = "native/user/playlist/tracks",
                query = credential,
                body = buildJsonObject {
                    put("tid", "9482716253")
                    put("op", "del")
                    put("songs", buildJsonArray {
                        add(buildJsonObject { put("id", 556677L); put("type", 0) })
                    })
                },
                method = "POST",
                requiresSession = true,
                qr = false,
                login = false,
            )["data"]!!.jsonObject

            assertTrue(delResult["changed"]!!.jsonPrimitive.boolean)
            assertEquals("absent", delResult["verification"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            // Second edit reuses the cached tid -> dirId mapping.
            assertEquals(1, playlistBaseReads)
            assertEquals(2, writeRequests.size)

            val addReq = writeRequests[0]["req_0"]!!.jsonObject
            assertEquals("music.musicasset.PlaylistDetailWrite", addReq["module"]!!.jsonPrimitive.content)
            assertEquals("AddSonglist", addReq["method"]!!.jsonPrimitive.content)
            val addParam = addReq["param"]!!.jsonObject
            assertEquals(12L, addParam["dirId"]!!.jsonPrimitive.long)
            assertNull(addParam["tid"])
            assertNull(addParam["bFmtUtf8"])
            val songInfo = addParam["v_songInfo"]!!.jsonArray.single().jsonObject
            assertEquals(556677L, songInfo["songId"]!!.jsonPrimitive.long)
            assertEquals(0, songInfo["songType"]!!.jsonPrimitive.int)

            val delReq = writeRequests[1]["req_0"]!!.jsonObject
            assertEquals("DelSonglist", delReq["method"]!!.jsonPrimitive.content)
            assertEquals(12L, delReq["param"]!!.jsonObject["dirId"]!!.jsonPrimitive.long)
        }
    }

    @Test
    fun editPlaylistTracksHandlesDuplicateAndUnknownPlaylist() = runBlocking {
        var nextRetCode = 80092
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    val req0 = body["req_0"]?.jsonObject
                    if (req0 != null) {
                        val method = req0["method"]!!.jsonPrimitive.content
                        return when (method) {
                            "GetSession" -> MockResponse().setBody(
                                """{"code":0,"req_0":{"code":0,"data":{"session":{"uid":"u1","sid":"s1"}}}}""",
                            )
                            "AddSonglist" -> MockResponse().setBody(
                                """{"code":0,"req_0":{"code":0,"data":{"retCode":$nextRetCode}}}""",
                            )
                            else -> MockResponse().setResponseCode(404)
                        }
                    }
                    return when {
                        body.containsKey("music.musicasset.PlaylistBaseRead.GetPlaylistByUin") ->
                            MockResponse().setBody(
                                """{"code":0,"music.musicasset.PlaylistBaseRead.GetPlaylistByUin":{"code":0,"data":{"v_playlist":[{"tid":9482716253,"dirId":12,"dirName":"收藏夹"}]}}}""",
                            )
                        body.containsKey("music.musicasset.PlaylistFavRead.CgiGetPlaylistFavInfo") ->
                            MockResponse().setBody(
                                """{"code":0,"music.musicasset.PlaylistFavRead.CgiGetPlaylistFavInfo":{"code":0,"data":{"playlists":[]}}}""",
                            )
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }

            val client = QqDirectMusicClient(
                OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
                cgiUrl = server.url("/cgi").toString(),
            )

            val alreadyPresent = client.call(
                path = "native/user/playlist/tracks",
                query = credential,
                body = buildJsonObject {
                    put("tid", "9482716253")
                    put("op", "add")
                    put("songs", buildJsonArray { add(buildJsonObject { put("id", 1L); put("type", 0) }) })
                },
                method = "POST",
                requiresSession = true,
                qr = false,
                login = false,
            )["data"]!!.jsonObject
            assertTrue(alreadyPresent["changed"]!!.jsonPrimitive.boolean)

            nextRetCode = 10001
            val failed = client.call(
                path = "native/user/playlist/tracks",
                query = credential,
                body = buildJsonObject {
                    put("tid", "9482716253")
                    put("op", "add")
                    put("songs", buildJsonArray { add(buildJsonObject { put("id", 1L); put("type", 0) }) })
                },
                method = "POST",
                requiresSession = true,
                qr = false,
                login = false,
            )["data"]!!.jsonObject
            assertFalse(failed["changed"]!!.jsonPrimitive.boolean)

            val missingError = runCatching {
                client.call(
                    path = "native/user/playlist/tracks",
                    query = credential,
                    body = buildJsonObject {
                        put("tid", "9999999999")
                        put("op", "add")
                        put("songs", buildJsonArray { add(buildJsonObject { put("id", 1L); put("type", 0) }) })
                    },
                    method = "POST",
                    requiresSession = true,
                    qr = false,
                    login = false,
                )
            }.exceptionOrNull() as? ApiException
            assertEquals(ErrorKind.NotFound, missingError?.kind)
        }
    }
}
