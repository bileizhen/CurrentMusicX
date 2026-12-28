package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class QqDeletePlaylistTest {
    private val credential = mapOf(
        "credential" to """{"musicid":1234,"musickey":"test-key","encrypt_uin":"enc1234"}""",
    )
    private val deletedDirectories = mutableListOf<Long>()

    private fun delete(tid: String): Boolean = MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val key = body.keys.single { it != "comm" }
                val data = when (key) {
                    "music.musicasset.PlaylistBaseRead.GetPlaylistByUin" ->
                        """{"v_playlist":[{"tid":9482716253,"dirId":12,"dirName":"收藏夹"}]}"""
                    "music.musicasset.PlaylistFavRead.CgiGetPlaylistFavInfo" -> """{"playlists":[]}"""
                    "music.musicasset.PlaylistBaseWrite.DelPlaylist" -> {
                        deletedDirectories += body[key]!!.jsonObject["param"]!!.jsonObject["dirId"]!!.jsonPrimitive.long
                        """{"retCode":0}"""
                    }
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody("""{"code":0,"$key":{"code":0,"data":$data}}""")
            }
        }
        val client = QqDirectMusicClient(
            OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
            cgiUrl = server.url("/cgi").toString(),
        )
        runBlocking {
            client.call(
                path = "native/user/playlist/delete",
                query = credential,
                body = buildJsonObject { put("tid", tid) },
                method = "POST",
                requiresSession = true,
                qr = false,
                login = false,
            )["data"]!!.jsonObject["verified"]!!.jsonPrimitive.boolean
        }
    }

    @Test
    fun deletesByDirectoryIdInsteadOfPlaylistId() {
        assertTrue(delete("9482716253"))
        assertEquals(listOf(12L), deletedDirectories)
    }

    @Test
    fun unknownPlaylistIsReportedInsteadOfConfirmed() {
        val failure = runCatching { delete("9999999999") }.exceptionOrNull() as? ApiException
        assertEquals(ErrorKind.NotFound, failure?.kind)
        assertEquals(emptyList<Long>(), deletedDirectories)
    }
}
