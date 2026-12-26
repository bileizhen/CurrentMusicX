package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.Proxy

/** Unliking songs picked in another playlist must never send that playlist's entry IDs. */
class KugouBatchUnlikeTest {
    /** "我喜欢" on the server: entry ID to track number. */
    private val serverLiked = linkedMapOf(501 to 1, 502 to 2, 503 to 3)
    private val deleted = mutableListOf<Int>()

    private fun hashFor(track: Int) = "%032x".format(track)

    private fun picked(track: Int, fileId: Int) = Song(
        id = 10_000L + track,
        name = "Track $track",
        musicSource = MusicSource.KUGOU,
        kugou = KugouTrackRef(hash = hashFor(track), albumAudioId = 10_000L + track, fileId = fileId),
    )

    private fun withRepository(block: suspend (KugouMusicRepository) -> Unit) = runBlocking {
        LocalHttpTestServer { request ->
            when (request.path) {
                "/pubsongs/v2/get_other_list_file_nofilt" -> {
                    val items = serverLiked.entries.joinToString(",") { (fileId, track) ->
                        """{"hash":"${hashFor(track)}","name":"Artist - Track $track","timelen":200000,"mixsongid":${10_000 + track},"fileid":$fileId}"""
                    }
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"count":${serverLiked.size},"songs":[$items]}}""")
                }
                "/cloudlist.service/v4/delete_songs" -> {
                    val root = Json.parseToJsonElement(request.body).jsonObject
                    val ids = root["data"]!!.jsonArray.map { it.jsonObject["fileid"]!!.jsonPrimitive.int }
                    deleted += ids
                    ids.forEach(serverLiked::remove)
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"list_ver":2}}""")
                }
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            val saved = """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":111,"token":"token_a","appId":"1005","vipType":0}"""
            block(
                KugouMusicRepository(
                    tokenStore = object : TokenStore {
                        private var value: String? = saved
                        override fun read() = value
                        override fun write(token: String) { value = token }
                        override fun clear() { value = null }
                    },
                    client = KugouClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()),
                    newMid = { "0123456789abcdef0123456789abcdef" },
                    gatewayBase = server.url("/"),
                ),
            )
        }
    }

    @Test
    fun songsPickedInAnotherPlaylistAreRemovedByTheirLikedEntryId() = withRepository { repo ->
        repo.likedSongs(fresh = true)
        // In the other playlist track 1 happens to use the entry ID that track 2 has in "我喜欢".
        repo.setLikedBatch(listOf(picked(1, fileId = 502), picked(3, fileId = 77)), liked = false)

        assertEquals(listOf(501, 503), deleted)
        assertEquals(listOf(2), serverLiked.values.toList())
        assertEquals(setOf(10_002L), repo.likedState.value)
    }

    @Test
    fun likedEntryIdIsLookedUpWhenTheLikedListWasNotLoadedYet() = withRepository { repo ->
        repo.setLikedBatch(listOf(picked(1, fileId = 502)), liked = false)

        assertEquals(listOf(501), deleted)
        assertEquals(listOf(2, 3), serverLiked.values.toList())
    }

    @Test
    fun songThatIsNotLikedDeletesNothing() = withRepository { repo ->
        repo.likedSongs(fresh = true)
        repo.setLikedBatch(listOf(picked(9, fileId = 502)), liked = false)

        assertEquals(emptyList<Int>(), deleted)
        assertEquals(listOf(1, 2, 3), serverLiked.values.toList())
    }

    @Test
    fun songsPickedInTheLikedListItselfStillWork() = withRepository { repo ->
        val liked = repo.likedSongs(fresh = true)
        repo.setLikedBatch(liked.take(2), liked = false)

        assertEquals(listOf(501, 502), deleted)
        assertEquals(listOf(3), serverLiked.values.toList())
    }
}
