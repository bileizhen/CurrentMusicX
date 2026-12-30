package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class QqBatchPlaylistChunkTest {
    private fun qqSong(index: Int) = Song(
        id = index.toLong(),
        name = "QQ $index",
        musicSource = MusicSource.QQ_MUSIC,
        externalIds = SongExternalIds(qqMusicId = "mid$index"),
        qqMusic = QqMusicTrackRef(mid = "mid$index", songId = 10_000L + index),
    )

    private class PreloadedTokenStore(private var value: String?) : TokenStore {
        override fun read(): String? = value
        override fun write(token: String) { this.value = token }
        override fun clear() { value = null }
    }

    @Test
    fun addAndRemoveChunkOver100SongsAndSetLikedBatchTracksProgress() = runBlocking {
        val addChunkSizes = mutableListOf<Int>()
        val delChunkSizes = mutableListOf<Int>()
        val likedOnServer = mutableSetOf<String>()

        LocalHttpTestServer { request ->
            val body = Json.parseToJsonElement(request.body).jsonObject
            val req0 = body["req_0"]?.jsonObject
            if (req0 != null) {
                val method = req0["method"]!!.jsonPrimitive.content
                val param = req0["param"]!!.jsonObject
                when (method) {
                    "GetSession" -> LocalHttpResponse(
                        200,
                        """{"code":0,"req_0":{"code":0,"data":{"session":{"uid":"u1","sid":"s1"}}}}""",
                    )
                    "AddSonglist" -> {
                        val dirId = param["dirId"]!!.jsonPrimitive.content.toInt()
                        val items = param["v_songInfo"]!!.jsonArray
                        if (dirId == 201) {
                            items.forEach { likedOnServer += "mid${it.jsonObject["songId"]!!.jsonPrimitive.content.toLong() - 10_000L}" }
                        } else {
                            addChunkSizes += items.size
                        }
                        LocalHttpResponse(200, """{"code":0,"req_0":{"code":0,"data":{"retCode":0}}}""")
                    }
                    "DelSonglist" -> {
                        val dirId = param["dirId"]!!.jsonPrimitive.content.toInt()
                        val items = param["v_songInfo"]!!.jsonArray
                        if (dirId == 201) {
                            items.forEach { likedOnServer -= "mid${it.jsonObject["songId"]!!.jsonPrimitive.content.toLong() - 10_000L}" }
                        } else {
                            delChunkSizes += items.size
                        }
                        LocalHttpResponse(200, """{"code":0,"req_0":{"code":0,"data":{"retCode":0}}}""")
                    }
                    else -> LocalHttpResponse(404, "{}")
                }
            } else {
                when {
                    body.containsKey("music.musicasset.PlaylistBaseRead.GetPlaylistByUin") -> LocalHttpResponse(
                        200,
                        """{"code":0,"music.musicasset.PlaylistBaseRead.GetPlaylistByUin":{"code":0,"data":{"v_playlist":[{"tid":9482716253,"dirId":12,"dirName":"Mine"}]}}}""",
                    )
                    body.containsKey("music.musicasset.PlaylistFavRead.CgiGetPlaylistFavInfo") -> LocalHttpResponse(
                        200,
                        """{"code":0,"music.musicasset.PlaylistFavRead.CgiGetPlaylistFavInfo":{"code":0,"data":{"playlists":[]}}}""",
                    )
                    body.containsKey("music.musicasset.SongFavRead.IsSongFanByMid") -> {
                        val req = body["music.musicasset.SongFavRead.IsSongFanByMid"]!!.jsonObject["param"]!!.jsonObject
                        val mids = req["v_songMid"]!!.jsonArray.map { it.jsonPrimitive.content }
                        val mapJson = mids.joinToString(",") { mid ->
                            "\"$mid\":${if (mid in likedOnServer) 1 else 0}"
                        }
                        LocalHttpResponse(
                            200,
                            """{"code":0,"music.musicasset.SongFavRead.IsSongFanByMid":{"code":0,"data":{"m_fan":{$mapJson}}}}""",
                        )
                    }
                    else -> LocalHttpResponse(404, "{}")
                }
            }
        }.use { server ->
            val session = RequestSession("https://example.com", "tok")
            val ownerKey = java.security.MessageDigest.getInstance("SHA-256")
                .digest("qq-direct\nhttps://example.com".toByteArray())
                .joinToString("") { "%02x".format(it) }
            val stored = """{"$ownerKey":{"session":"{\"musicid\":1234,\"musickey\":\"k\",\"encrypt_uin\":\"enc\"}","nickname":"Alice","uin":"1234"}}"""
            val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
            val direct = QqDirectMusicClient(http, cgiUrl = server.url("/cgi"))
            val api = ApiClient(server = { session.server }, token = { session.token }, onUnauthorized = {}, client = http)
            val repo = QqMusicRepository(api, { session }, PreloadedTokenStore(stored), direct)

            val songs = (1..125).map(::qqSong)
            repo.addToPlaylist("9482716253", songs)
            assertEquals(listOf(100, 25), addChunkSizes)

            repo.removeFromPlaylist("9482716253", songs)
            assertEquals(listOf(100, 25), delChunkSizes)

            val progress = mutableListOf<Pair<Int, Int>>()
            val likedCount = repo.setLikedBatch(songs.take(3), liked = true, onProgress = { done, total ->
                progress += done to total
            })
            assertEquals(3, likedCount)
            assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
            assertTrue(repo.isLiked(songs[0]))
            assertTrue(repo.isLiked(songs[2]))

            val unlikedCount = repo.setLikedBatch(songs.take(2), liked = false)
            assertEquals(2, unlikedCount)
            assertFalse(repo.isLiked(songs[0]))
            assertFalse(repo.isLiked(songs[1]))
            assertTrue(repo.isLiked(songs[2]))
        }
    }
}
