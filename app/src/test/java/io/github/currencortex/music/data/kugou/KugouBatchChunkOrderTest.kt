package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class KugouBatchChunkOrderTest {
    private fun accountJson(userId: Long, token: String): String =
        """{"mid":"0123456789abcdef0123456789abcdef","dfid":"-","userId":$userId,"token":"$token","appId":"1005","vipType":0}"""

    private fun hashFor(index: Int): String = "%032x".format(index)

    private fun kgSong(index: Int, fileId: Int = 0): Song = Song(
        id = index.toLong(),
        name = "Track $index",
        artists = "Artist $index",
        durationMs = 200_000L,
        musicSource = MusicSource.KUGOU,
        kugou = KugouTrackRef(
            hash = hashFor(index),
            albumAudioId = 10_000L + index,
            fileId = fileId,
        ),
    )

    private fun repository(
        gatewayBase: String,
        saved: String = accountJson(111L, "token_a"),
    ): KugouMusicRepository {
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
            gatewayBase = gatewayBase,
        )
    }

    private fun addSongSuccessResponse(ver: Int, bodyText: String): LocalHttpResponse {
        val root = Json.parseToJsonElement(bodyText).jsonObject
        val items = root["data"]!!.jsonArray
        val infoJson = items.mapIndexed { idx, elem ->
            val obj = elem.jsonObject
            val hash = obj["hash"]!!.jsonPrimitive.content
            val mixId = obj["mixsongid"]!!.jsonPrimitive.longOrNull ?: 0L
            """{"fileid":${ver * 1000 + idx + 1},"hash":"$hash","mixsongid":$mixId,"code":1}"""
        }.joinToString(",")
        return LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"list_ver":$ver,"info":[$infoJson]}}""")
    }

    @Test
    fun addToPlaylistReversesChunksOver100SoHeadInsertionPreservesOrder() = runBlocking {
        val dispatchedChunks = CopyOnWriteArrayList<List<String>>()
        val verCounter = AtomicInteger(1)
        val serverPlaylist = mutableListOf(hashFor(999))

        LocalHttpTestServer { request ->
            when (request.path) {
                "/cloudlist.service/v6/add_song" -> {
                    val root = Json.parseToJsonElement(request.body).jsonObject
                    val items = root["data"]!!.jsonArray.map { it.jsonObject }
                    assertTrue(items.all { it["sort"]?.jsonPrimitive?.intOrNull == 0 })
                    val hashes = items.map { it["hash"]!!.jsonPrimitive.content }
                    dispatchedChunks += hashes
                    // Simulate KuGou `sort=0` head insertion for this request.
                    synchronized(serverPlaylist) {
                        serverPlaylist.addAll(0, hashes)
                    }
                    addSongSuccessResponse(verCounter.getAndIncrement(), request.body)
                }
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            val repo = repository(server.url("/"))
            val songs = (1..250).map { kgSong(it) }
            repo.addToPlaylist(listId = 42, songs = songs)

            // 250 tracks split as [1..100], [101..200], [201..250] and dispatched back-to-front.
            assertEquals(listOf(50, 100, 100), dispatchedChunks.map { it.size })
            assertEquals((201..250).map(::hashFor), dispatchedChunks[0])
            assertEquals((101..200).map(::hashFor), dispatchedChunks[1])
            assertEquals((1..100).map(::hashFor), dispatchedChunks[2])
            assertEquals((1..250).map(::hashFor) + hashFor(999), serverPlaylist)

            // Single-chunk batches (<= 100) keep their exact item order.
            dispatchedChunks.clear()
            val small = (1..5).map { kgSong(it) }
            repo.addToPlaylist(listId = 42, songs = small)
            assertEquals(1, dispatchedChunks.size)
            assertEquals((1..5).map(::hashFor), dispatchedChunks[0])
        }
    }

    @Test
    fun setLikedBatchLikedReversesChunksOver100AndPreservesLocalLikedCacheOrder() = runBlocking {
        val dispatchedChunks = CopyOnWriteArrayList<List<String>>()
        val verCounter = AtomicInteger(1)
        val serverLiked = mutableListOf(hashFor(999))

        LocalHttpTestServer { request ->
            when (request.path) {
                "/pubsongs/v2/get_other_list_file_nofilt" -> LocalHttpResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"count":1,"songs":[
                        {"hash":"${hashFor(999)}","name":"Existing - Track 999","timelen":200000,"mixsongid":10999,"fileid":9999}
                    ]}}""",
                )
                "/cloudlist.service/v6/add_song" -> {
                    val root = Json.parseToJsonElement(request.body).jsonObject
                    val hashes = root["data"]!!.jsonArray.map { it.jsonObject["hash"]!!.jsonPrimitive.content }
                    dispatchedChunks += hashes
                    synchronized(serverLiked) {
                        serverLiked.addAll(0, hashes)
                    }
                    addSongSuccessResponse(verCounter.getAndIncrement(), request.body)
                }
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            val repo = repository(server.url("/"))
            // Seed local likedCache so we verify cached order matches server head-insertion order.
            val initialLiked = repo.likedSongs(fresh = true)
            assertEquals(listOf(hashFor(999)), initialLiked.map { it.kugou?.hash?.lowercase() })

            val songs = (1..250).map { kgSong(it) }
            val progress = mutableListOf<Pair<Int, Int>>()
            val likedCount = repo.setLikedBatch(songs, liked = true, onProgress = { done, total ->
                progress += done to total
            })

            assertEquals(250, likedCount)
            assertEquals(listOf(50 to 250, 150 to 250, 250 to 250), progress)
            assertEquals(listOf(50, 100, 100), dispatchedChunks.map { it.size })
            assertEquals((1..250).map(::hashFor) + hashFor(999), serverLiked)

            val cachedLiked = repo.likedSongs(fresh = false)
            assertEquals((1..250).map(::hashFor) + hashFor(999), cachedLiked.map { it.kugou?.hash?.lowercase() })
        }
    }

    @Test
    fun setLikedBatchAbortsBeforeNextChunkWhenAccountSwitchesMidBatch() = runBlocking {
        val addRequestUserIds = CopyOnWriteArrayList<String>()
        val verCounter = AtomicInteger(1)

        LocalHttpTestServer { request ->
            when (request.path) {
                "/cloudlist.service/v6/add_song" -> {
                    val root = Json.parseToJsonElement(request.body).jsonObject
                    addRequestUserIds += root["userid"]!!.jsonPrimitive.content
                    addSongSuccessResponse(verCounter.getAndIncrement(), request.body)
                }
                "/cloudlist.service/v8/get_all_list" ->
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"list_count":0,"info":[]}}""")
                "/vipos/v1/vip_info/detail/query" ->
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"is_vip":0,"vip_type":0,"nickname":"UserB"}}""")
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            val repo = repository(server.url("/"), accountJson(111L, "token_a"))
            val songs = (1..250).map { kgSong(it) }
            var switched = false

            try {
                repo.setLikedBatch(songs, liked = true, onProgress = { _, _ ->
                    if (!switched) {
                        switched = true
                        runBlocking { repo.loginByToken(222L, "token_b") }
                    }
                })
                fail("Expected AudioSourceChanged when KuGou account switches mid-batch")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.AudioSourceChanged, error.kind)
            }

            // Only chunk 1 for account 111 ran; chunks 2 and 3 were never sent to account 222.
            assertEquals(listOf("111"), addRequestUserIds.toList())
            assertEquals(222L, repo.state.value.userId)
            assertTrue(repo.likedState.value.isEmpty())
        }
    }

    @Test
    fun addToPlaylistAbortsWhenAccountChangesDuringInFlightChunk() = runBlocking {
        val enteredChunk1 = CountDownLatch(1)
        val releaseChunk1 = CountDownLatch(1)
        val addRequests = AtomicInteger(0)

        LocalHttpTestServer { request ->
            when (request.path) {
                "/cloudlist.service/v6/add_song" -> {
                    val callIndex = addRequests.incrementAndGet()
                    if (callIndex == 1) {
                        enteredChunk1.countDown()
                        releaseChunk1.await(5, TimeUnit.SECONDS)
                    }
                    addSongSuccessResponse(callIndex, request.body)
                }
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            val repo = repository(server.url("/"), accountJson(111L, "token_a"))
            val songs = (1..250).map { kgSong(it) }

            val job = async(Dispatchers.IO) { runCatching { repo.addToPlaylist(listId = 42, songs = songs) } }
            assertTrue(enteredChunk1.await(5, TimeUnit.SECONDS))
            repo.logout()
            val revisionAfterLogout = repo.playlistRevision.value
            releaseChunk1.countDown()

            val error = job.await().exceptionOrNull() as? ApiException
                ?: fail("Expected AudioSourceChanged after logout during in-flight addToPlaylist chunk").let { throw AssertionError() }
            assertEquals(ErrorKind.AudioSourceChanged, error.kind)

            assertEquals(1, addRequests.get())
            assertEquals(revisionAfterLogout, repo.playlistRevision.value)
        }
    }

    @Test
    fun removeFromPlaylistAndPaginationAbortWhenAccountChangesMidBatch() = runBlocking {
        val enteredDelete = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        val deleteRequests = AtomicInteger(0)
        val pageRequests = AtomicInteger(0)
        val enteredPage1 = CountDownLatch(1)
        val releasePage1 = CountDownLatch(1)

        LocalHttpTestServer { request ->
            when (request.path) {
                "/cloudlist.service/v4/delete_songs" -> {
                    val callIndex = deleteRequests.incrementAndGet()
                    if (callIndex == 1) {
                        enteredDelete.countDown()
                        releaseDelete.await(5, TimeUnit.SECONDS)
                    }
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"list_ver":$callIndex}}""")
                }
                "/cloudlist.service/v8/get_all_list" ->
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"list_count":0,"info":[]}}""")
                "/pubsongs/v2/get_other_list_file_nofilt" -> {
                    val callIndex = pageRequests.incrementAndGet()
                    if (callIndex == 1) {
                        enteredPage1.countDown()
                        releasePage1.await(5, TimeUnit.SECONDS)
                    }
                    LocalHttpResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"count":600,"songs":[
                            {"hash":"${hashFor(1)}","name":"Artist 1 - Track 1","timelen":200000,"mixsongid":10001,"fileid":501}
                        ]}}""",
                    )
                }
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            // 1. Multi-chunk removeFromPlaylist (>100 fileIds) aborts before chunk 2 on logout.
            val repo1 = repository(server.url("/"), accountJson(111L, "token_a"))
            val deleteJob = async(Dispatchers.IO) { runCatching { repo1.removeFromPlaylist(42, (1..150).toList()) } }
            assertTrue(enteredDelete.await(5, TimeUnit.SECONDS))
            repo1.logout()
            releaseDelete.countDown()
            val deleteError = deleteJob.await().exceptionOrNull() as? ApiException
                ?: fail("Expected AudioSourceChanged during removeFromPlaylist").let { throw AssertionError() }
            assertEquals(ErrorKind.AudioSourceChanged, deleteError.kind)
            assertEquals(1, deleteRequests.get())

            // 2. removeSongsFromPlaylist aborts during multi-page fileId lookup before page 2 or delete.
            val repo2 = repository(server.url("/"), accountJson(111L, "token_a"))
            val missingFileIdSongs = listOf(kgSong(1, fileId = 0), kgSong(2, fileId = 0))
            val lookupJob = async(Dispatchers.IO) { runCatching { repo2.removeSongsFromPlaylist(42, missingFileIdSongs) } }
            assertTrue(enteredPage1.await(5, TimeUnit.SECONDS))
            repo2.logout()
            releasePage1.countDown()
            val lookupError = lookupJob.await().exceptionOrNull() as? ApiException
                ?: fail("Expected AudioSourceChanged during removeSongsFromPlaylist pagination").let { throw AssertionError() }
            assertEquals(ErrorKind.AudioSourceChanged, lookupError.kind)
            assertEquals(1, pageRequests.get())
            assertEquals(1, deleteRequests.get())
        }
    }

    @Test
    fun setLikedBatchUnlikeAbortsBeforeNextDeleteChunkWhenAccountSwitchesMidBatch() = runBlocking {
        val deleteUserIds = CopyOnWriteArrayList<Long>()
        val verCounter = AtomicInteger(1)

        val likedItems = (1..150).joinToString(",") {
            """{"hash":"${hashFor(it)}","name":"Artist $it - Track $it","timelen":200000,"mixsongid":${10_000 + it},"fileid":${1000 + it}}"""
        }

        LocalHttpTestServer { request ->
            when (request.path) {
                "/pubsongs/v2/get_other_list_file_nofilt" ->
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"count":150,"songs":[$likedItems]}}""")
                "/cloudlist.service/v4/delete_songs" -> {
                    val root = Json.parseToJsonElement(request.body).jsonObject
                    deleteUserIds += root["userid"]!!.jsonPrimitive.longOrNull ?: -1L
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"list_ver":${verCounter.getAndIncrement()}}}""")
                }
                "/cloudlist.service/v8/get_all_list" ->
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"list_count":0,"info":[]}}""")
                "/vipos/v1/vip_info/detail/query" ->
                    LocalHttpResponse(200, """{"status":1,"error_code":0,"data":{"is_vip":0,"vip_type":0,"nickname":"UserB"}}""")
                else -> LocalHttpResponse(404, "{}")
            }
        }.use { server ->
            val repo = repository(server.url("/"), accountJson(111L, "token_a"))
            val songs = (1..150).map { kgSong(it, fileId = 1000 + it) }
            var switched = false

            try {
                repo.setLikedBatch(songs, liked = false, onProgress = { _, _ ->
                    if (!switched) {
                        switched = true
                        runBlocking { repo.loginByToken(222L, "token_b") }
                    }
                })
                fail("Expected AudioSourceChanged when KuGou account switches during unlike batch")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.AudioSourceChanged, error.kind)
            }

            assertEquals(listOf(111L), deleteUserIds.toList())
            assertEquals(222L, repo.state.value.userId)
        }
    }
}
