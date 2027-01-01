package io.github.currencortex.music.data.library

import io.github.currencortex.music.core.media.listeningHistorySong
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.kugou.KugouParsing
import io.github.currencortex.music.data.song.EmbyTrackRef
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NavidromeTrackRef
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.feature.lyrics.data.SongLyricsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AggregateLibraryRepositoryTest {

    @Test
    fun convertsAllFivePlatformsAndPreservesDirectOnlyFlags() {
        val ncm = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "netease",
                id = "123456",
                name = "夜曲",
                artists = "周杰伦",
                album = "十一月的萧邦",
                artwork = "http://img.example/ncm.jpg",
                durationMs = 226_000L,
                videoId = "9876",
                directOnly = false,
                playbackMode = "engine",
            ),
        )
        assertNotNull(ncm)
        assertEquals(MusicSource.NETEASE, ncm!!.musicSource)
        assertEquals(123456L, ncm.id)
        assertEquals("https://img.example/ncm.jpg", ncm.cover)
        assertFalse(ncm.directPlaybackOnly)

        val hash = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val kugou = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "kugou",
                id = "$hash-556677",
                name = "酷狗曲目",
                artists = "歌手",
                directOnly = true,
                meta = buildJsonObject {
                    put("audioId", 1122L)
                    put("kugouAlbumId", "9900")
                },
            ),
        )
        assertNotNull(kugou)
        assertEquals(MusicSource.KUGOU, kugou!!.musicSource)
        assertEquals(hash.uppercase(), kugou.kugou?.hash)
        assertEquals(556677L, kugou.kugou?.albumAudioId)
        assertTrue(kugou.directPlaybackOnly)

        val qq = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "qqmusic",
                id = "003OUlho2HcRHC",
                name = "告白气球",
                qq_id = "107192078",
                playbackMode = "direct",
                meta = buildJsonObject {
                    put("albumMid", "003RMaRI1iFoYd")
                    put("singerMids", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("0025NhlN2yWrP4")) })
                },
            ),
        )
        assertNotNull(qq)
        assertEquals(MusicSource.QQ_MUSIC, qq!!.musicSource)
        assertEquals("003OUlho2HcRHC", qq.qqMusic?.mid)
        assertEquals(107192078L, qq.qqMusic?.songId)
        assertTrue(qq.directPlaybackOnly)

        val qishui = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "qishui",
                id = "7123456789012345678",
                name = "汽水歌曲",
                directOnly = true,
                meta = buildJsonObject {
                    put("albumId", "7000001")
                    put("previewClipStartMs", 30_000L)
                },
            ),
        )
        assertNotNull(qishui)
        assertEquals(MusicSource.QISHUI, qishui!!.musicSource)
        assertEquals("7123456789012345678", qishui.qishui?.id)
        assertEquals("7000001", qishui.qishui?.albumId)
        assertTrue(qishui.directPlaybackOnly)

        val bili = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "bilibili",
                id = "BV1xx411c7mD:123456",
                name = "B站音乐",
                artwork = "//i0.hdslb.com/bfs/archive/test.jpg",
                directOnly = true,
            ),
        )
        assertNotNull(bili)
        assertEquals(MusicSource.BILIBILI, bili!!.musicSource)
        assertEquals("BV1xx411c7mD", bili.externalIds.bilibiliBvid)
        assertEquals("123456", bili.externalIds.bilibiliCid)
        assertEquals("https://i0.hdslb.com/bfs/archive/test.jpg", bili.cover)
        assertTrue(bili.directPlaybackOnly)
    }

    @Test
    fun kugouTrackKeepsTheSameIdentityAsTheOriginalPlaylist() {
        val hash = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val original = KugouParsing.song(
            buildJsonObject {
                put("hash", hash)
                put("songname", "酷狗曲目")
                put("album_audio_id", 556677L)
            },
        )!!
        val id = aggregateTrackId(original)
        assertEquals("$hash-556677", id)
        val restored = aggregateTrackToSong(AggregateTrackDto(provider = "kugou", id = id!!, name = original.name))!!

        assertEquals(original.id, restored.id)
        assertEquals(original.kugou?.hash, restored.kugou?.hash)
        assertEquals(SongLyricsStore.identity(original), SongLyricsStore.identity(restored))
        assertEquals(listeningHistorySong(original).key, listeningHistorySong(restored).key)
        assertEquals(id, aggregateTrackId(restored))
    }

    @Test
    fun excludesPrivateAndLocalSourcesAndNormalizesBilibiliFavoritesToVideoLevel() {
        val local = Song(1L, "本地", musicSource = MusicSource.LOCAL, localUri = "content://media/1")
        val emby = Song(2L, "Emby", musicSource = MusicSource.EMBY, emby = EmbyTrackRef("t1", "srv"))
        val nav = Song(3L, "Navidrome", musicSource = MusicSource.NAVIDROME, navidrome = NavidromeTrackRef("t2", "srv"))
        assertNull(toAggregateTrackJson(local))
        assertNull(toAggregateTrackJson(emby))
        assertNull(toAggregateTrackJson(nav))

        val biliPart = Song(
            id = 4L,
            name = "多分P视频",
            musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "98765"),
        )
        assertEquals("BV1xx411c7mD:98765", aggregateTrackId(biliPart))
        val normalized = normalizeAggregateFavoriteSong(biliPart)
        assertEquals("BV1xx411c7mD", aggregateTrackId(normalized))
        assertNull(normalized.externalIds.bilibiliCid)
    }

    private data class RecordedCall(val method: String, val path: String, val query: String?, val body: String)

    private fun stubClient(
        handler: (RecordedCall) -> Pair<Int, String>,
    ): Pair<OkHttpClient, MutableList<RecordedCall>> {
        val calls = mutableListOf<RecordedCall>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                val call = RecordedCall(req.method, req.url.encodedPath, req.url.encodedQuery, buf.readUtf8())
                calls += call
                val (code, payload) = handler(call)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "Error")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return client to calls
    }

    @Test
    fun rejectsNonAdvancingPaginationAndPaginatesToCompletion() = runBlocking {
        val baseUrl = "https://cm.example/"
        var token = "tok-a"
        val responses = ArrayDeque(
            listOf(
                200 to """{"resource":{"id":"aggregate:1","isFavorites":true,"trackCount":2},
                    "items":[{"provider":"netease","id":"101","name":"一"}],
                    "providerCounts":{"netease":2},"nextOffset":1}""",
                200 to """{"resource":{"id":"aggregate:1","isFavorites":true,"trackCount":2},
                    "items":[{"provider":"netease","id":"102","name":"二"}],
                    "providerCounts":{"netease":2},"nextOffset":null}""",
                200 to """{"resource":{"id":"aggregate:1","isFavorites":true,"trackCount":2},
                    "items":[{"provider":"netease","id":"101","name":"一"}],
                    "providerCounts":{"netease":2},"nextOffset":0}""",
            ),
        )
        val (client, _) = stubClient { responses.removeFirst() }
        val api = ApiClient(server = { baseUrl }, token = { token }, onUnauthorized = {}, client = client)
        val repo = AggregateLibraryRepository(api, { RequestSession(baseUrl, token) }, { true })

        val page = repo.allFavorites()
        assertEquals(listOf(101L, 102L), page.songs.map(Song::id))
        assertEquals(mapOf("netease" to 2), page.providerCounts)

        // Non-advancing nextOffset must fail with Parse instead of looping forever.
        var thrown: ApiException? = null
        try {
            repo.allFavorites()
        } catch (e: ApiException) {
            thrown = e
        }
        assertEquals(ErrorKind.Parse, thrown?.kind)
    }

    @Test
    fun invalidatesAfterPartialBatchSyncAndBlocksStaleSessionWrites() = runBlocking {
        val baseUrl = "https://cm.example/"
        var currentToken = "tok-1"
        val responses = ArrayDeque(
            listOf(
                200 to """{"added":0,"total":201}""",
                500 to """{"error":"boom"}""",
            ),
        )
        val (client, calls) = stubClient { responses.removeFirst() }
        val api = ApiClient(server = { baseUrl }, token = { currentToken }, onUnauthorized = {}, client = client)
        val repo = AggregateLibraryRepository(api, { RequestSession(baseUrl, currentToken) }, { true })
        val session1 = RequestSession(baseUrl, "tok-1")

        // 201 songs -> 2 batches; first succeeds (added=0, e.g. directOnly metadata updated), second fails 500.
        val songs = (1..201).map { Song(it.toLong(), "歌$it", musicSource = MusicSource.NETEASE) }
        val revBefore = repo.revision.value
        var failed = false
        try {
            repo.syncPlatformFavorites("netease", songs, session1, origin = "direct")
        } catch (_: ApiException) {
            failed = true
        }
        assertTrue(failed)
        assertTrue("Partial sync must still invalidate UI revision", repo.revision.value > revBefore)

        // Account switched: stale session1 setFavorite must be dropped without hitting server.
        currentToken = "tok-2"
        val requestCountBefore = calls.size
        val mirrored = repo.setFavorite(songs.first(), selected = false, origin = "direct", expectedSession = session1)
        assertFalse(mirrored)
        assertEquals(requestCountBefore, calls.size)
    }

    @Test
    fun mirrorQueueRetainsFailedRemovalsRetriesThemAndDropsStaleSessions() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val mutex = Mutex()
        val sessionA = RequestSession("https://cm.example/", "tok-A")
        val sessionB = RequestSession("https://cm.example/", "tok-B")
        var activeSession: RequestSession? = sessionA

        var failNext = true
        val pushed = mutableListOf<Triple<Long, Boolean, RequestSession>>()
        val queue = AggregateFavoriteMirrorQueue(
            scope = scope,
            mutex = mutex,
            currentSession = { activeSession },
            push = { song, selected, _, expected ->
                if (failNext) throw ApiException(ErrorKind.Network)
                pushed += Triple(song.id, selected, expected)
                true
            },
            dispatcher = dispatcher,
        )

        val song = Song(55L, "取消喜欢的歌", musicSource = MusicSource.NETEASE)
        queue.enqueue(sessionA, song, selected = false, directNetease = true)
        advanceUntilIdle()

        // Failed un-favorite stays pending so merge backfill will not resurrect it.
        assertTrue(pushed.isEmpty())
        assertTrue(queue.hasPendingRemoval(sessionA, "netease", song))

        // Once network recovers, flushing retries, returns the flushed removal key, and clears pending.
        failNext = false
        val flushed = mutex.withLock { queue.flushPendingLocked(sessionA) }
        assertEquals(setOf("netease" to "55"), flushed)
        assertEquals(listOf(Triple(55L, false, sessionA)), pushed)
        assertFalse(queue.hasPendingRemoval(sessionA, "netease", song))

        // Enqueue a failing intent under session A, then switch to session B before retry:
        // session B flush must discard A's intent and never write it.
        failNext = true
        val song2 = Song(66L, "换号前操作", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef("mid66"))
        queue.enqueue(sessionA, song2, selected = false, directNetease = false)
        advanceUntilIdle()
        assertTrue(queue.hasPendingRemoval(sessionA, "qqmusic", song2))

        failNext = false
        activeSession = sessionB
        val flushedB = mutex.withLock { queue.flushPendingLocked(sessionB) }
        assertTrue(flushedB.isEmpty())
        assertEquals(1, pushed.size)
        assertFalse(queue.hasPendingRemoval(sessionA, "qqmusic", song2))
    }

    @Test
    fun flushPendingReturnsOnlyFlushedRemovalsNotAdditions() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val mutex = Mutex()
        val session = RequestSession("https://cm.example/", "tok-1")
        val pushed = mutableListOf<Pair<String, Boolean>>()
        val queue = AggregateFavoriteMirrorQueue(
            scope = scope,
            mutex = mutex,
            currentSession = { session },
            push = { song, selected, _, _ ->
                pushed += aggregateTrackId(song)!! to selected
                true
            },
            dispatcher = dispatcher,
        )

        val removed = Song(1L, "移除视频", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD"))
        val added = Song(2L, "新增视频", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1yy411c7mD"))
        // Hold mutex while enqueuing (simulating backfill holding syncMutex during loadSongs).
        mutex.withLock {
            queue.enqueue(session, removed, selected = false, directNetease = false)
            queue.enqueue(session, added, selected = true, directNetease = false)
            assertTrue(queue.hasPendingRemoval(session, "bilibili", removed))
            assertFalse(queue.hasPendingRemoval(session, "bilibili", added))
            val flushedRemovals = queue.flushPendingLocked(session)
            assertEquals(setOf("bilibili" to "BV1xx411c7mD"), flushedRemovals)
        }
        advanceUntilIdle()
        // Launched coroutines see pending already drained and do not duplicate writes.
        assertEquals(2, pushed.size)
    }

    @Test
    fun aggregateFavoriteOriginMatchesNeteaseModeAndDirectPlatforms() {
        assertEquals("server", aggregateFavoriteOrigin("netease", directNetease = false))
        assertEquals("direct", aggregateFavoriteOrigin("netease", directNetease = true))
        assertEquals("direct", aggregateFavoriteOrigin("kugou", directNetease = false))
        assertEquals("direct", aggregateFavoriteOrigin("qqmusic", directNetease = false))
        assertEquals("direct", aggregateFavoriteOrigin("qishui", directNetease = false))
        assertEquals("direct", aggregateFavoriteOrigin("bilibili", directNetease = false))
    }

    @Test
    fun setFavoriteStripsBilibiliCidInPayload() = runBlocking {
        val baseUrl = "https://cm.example/"
        val session = RequestSession(baseUrl, "tok-1")
        val (client, calls) = stubClient { 200 to """{"selected":true,"directOnly":true,"playbackMode":"direct"}""" }
        val api = ApiClient(server = { baseUrl }, token = { "tok-1" }, onUnauthorized = {}, client = client)
        val repo = AggregateLibraryRepository(api, { session }, { true })

        val biliPart = Song(
            id = 77L,
            name = "分P",
            musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "88888"),
        )
        assertTrue(repo.setFavorite(biliPart, selected = true, origin = "direct", expectedSession = session))

        val body = Json.parseToJsonElement(calls.single().body).jsonObject
        val track = body["track"]!!.jsonObject
        assertEquals("BV1xx411c7mD", track["id"]!!.jsonPrimitive.content)
        val meta = track["meta"] as? JsonObject
        assertNull(meta?.get("cid"))
    }
}
