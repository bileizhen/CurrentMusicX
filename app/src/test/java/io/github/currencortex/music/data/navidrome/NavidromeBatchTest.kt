package io.github.currencortex.music.data.navidrome

import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NavidromeTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavidromeBatchTest {
    private fun navSong(id: Long, remoteId: String, identity: String = "id1") = Song(
        id = id,
        name = "Track $remoteId",
        musicSource = MusicSource.NAVIDROME,
        navidrome = NavidromeTrackRef(remoteId, identity),
    )

    private class MemoryTokenStore : TokenStore {
        private var value: String? = null
        override fun read(): String? = value
        override fun write(token: String) { this.value = token }
        override fun clear() { value = null }
    }

    @Test
    fun resolveNavidromeRemovalIndicesHandlesDuplicatesAndSortsDescending() {
        val fresh = listOf(
            navSong(1, "A"), // 0
            navSong(2, "B"), // 1
            navSong(3, "A"), // 2
            navSong(4, "C"), // 3
            navSong(5, "A"), // 4
        )

        val resolved = resolveNavidromeRemovalIndices(
            fresh,
            listOf(
                "A" to 0, // index 0
                "A" to 2, // index 4
                "B" to 0, // index 1
                "A" to 2, // duplicate target -> deduped
                "A" to 9, // stale/out-of-range -> ignored
                "MISSING" to 0,
            ),
        )
        assertEquals(listOf(4, 1, 0), resolved)
    }

    @Test
    fun addAllRemoveAllAndSetLikedBatchUseRepeatedSubsonicParamsAndChunking() = runBlocking {
        val recordedUpdateAdd = mutableListOf<List<String>>()
        val recordedUpdateRemove = mutableListOf<List<String>>()
        val recordedStar = mutableListOf<List<String>>()
        val recordedUnstar = mutableListOf<List<String>>()

        LocalHttpTestServer { request ->
            val endpoint = request.path.substringAfterLast('/').removeSuffix(".view")
            val params = request.queryParams
            when (endpoint) {
                "ping" -> LocalHttpResponse(200, """{"subsonic-response":{"status":"ok","serverVersion":"0.52"}}""")
                "getUser" -> LocalHttpResponse(200, """{"subsonic-response":{"status":"ok","user":{"downloadRole":true}}}""")
                "getPlaylist" -> LocalHttpResponse(
                    200,
                    """{"subsonic-response":{"status":"ok","playlist":{"id":"pl1","entry":[
                        {"id":"s1","title":"A"},{"id":"s2","title":"B"},{"id":"s1","title":"A"},{"id":"s3","title":"C"}
                    ]}}}""",
                )
                "updatePlaylist" -> {
                    val adds = params["songIdToAdd"].orEmpty()
                    val removes = params["songIndexToRemove"].orEmpty()
                    if (adds.isNotEmpty()) recordedUpdateAdd += adds
                    if (removes.isNotEmpty()) recordedUpdateRemove += removes
                    LocalHttpResponse(200, """{"subsonic-response":{"status":"ok"}}""")
                }
                "star" -> {
                    recordedStar += params["id"].orEmpty()
                    LocalHttpResponse(200, """{"subsonic-response":{"status":"ok"}}""")
                }
                "unstar" -> {
                    recordedUnstar += params["id"].orEmpty()
                    LocalHttpResponse(200, """{"subsonic-response":{"status":"ok"}}""")
                }
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val repo = NavidromeRepository(MemoryTokenStore(), scope)
                repo.connect(server.url("/"), "alice", "secret")
                val identity = repo.state.value.identity

                // 65 tracks should split into chunks of 50 + 15.
                val many = (1..65).map { navSong(it.toLong(), "track-$it", identity) }
                repo.addAll("pl1", many)
                assertEquals(2, recordedUpdateAdd.size)
                assertEquals(50, recordedUpdateAdd[0].size)
                assertEquals(15, recordedUpdateAdd[1].size)
                assertEquals("track-1", recordedUpdateAdd[0].first())
                assertEquals("track-65", recordedUpdateAdd[1].last())

                // removeAll resolves fresh occurrences and sends descending indices.
                val removed = repo.removeAll("pl1", listOf("s1" to 0, "s1" to 1, "s3" to 0))
                assertEquals(3, removed)
                assertEquals(listOf(listOf("3", "2", "0")), recordedUpdateRemove)

                // setLikedBatch chunks repeated `id` params and updates local likes flow.
                val starred = repo.setLikedBatch(many.take(55), liked = true)
                assertEquals(55, starred)
                assertEquals(2, recordedStar.size)
                assertEquals(50, recordedStar[0].size)
                assertEquals(5, recordedStar[1].size)
                assertTrue(repo.likes.value[many[0].id] == true)
                assertTrue(repo.likes.value[many[54].id] == true)

                val unstarred = repo.setLikedBatch(many.take(3), liked = false)
                assertEquals(3, unstarred)
                assertEquals(listOf(listOf("track-1", "track-2", "track-3")), recordedUnstar)
                assertFalse(repo.likes.value[many[0].id] == true)
            } finally {
                scope.cancel()
            }
        }
    }
}
