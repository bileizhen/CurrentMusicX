// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.netease.NeteaseCredential
import io.github.currencortex.music.core.netease.NeteaseSession
import io.github.currencortex.music.core.netease.listen.NeteaseListenTogetherSession
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.room.RoomSession
import io.github.currencortex.music.core.room.RoomSseClient
import io.github.currencortex.music.data.binding.BoundProfile
import io.github.currencortex.music.data.netease.listen.ListenTogetherInvitation
import io.github.currencortex.music.data.netease.listen.ListenTogetherPlayback
import io.github.currencortex.music.data.netease.listen.ListenTogetherProtocol
import io.github.currencortex.music.data.netease.listen.ListenTogetherQueue
import io.github.currencortex.music.data.netease.listen.ListenTogetherRoom
import io.github.currencortex.music.data.netease.listen.ListenTogetherStatus
import io.github.currencortex.music.data.netease.listen.ListenTogetherSnapshot
import io.github.currencortex.music.data.netease.listen.ListenTogetherVersion
import io.github.currencortex.music.data.room.RoomRepository
import io.github.currencortex.music.data.song.EmbyTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NavidromeTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class RoomBatchEnqueueTest {

    private val s1 = Song(1L, "One", musicSource = MusicSource.NETEASE)
    private val s2 = Song(2L, "Two", musicSource = MusicSource.NETEASE)
    private val s3 = Song(3L, "Three", musicSource = MusicSource.NETEASE)
    private val s4 = Song(4L, "Four", musicSource = MusicSource.NETEASE)
    private val s5 = Song(5L, "Five", musicSource = MusicSource.NETEASE)

    private class RecordingExternalPlayback(
        override val supportsEnqueueNext: Boolean,
        private val acceptBatch: Boolean = true,
    ) : ExternalPlayback {
        val singleCalls = mutableListOf<Pair<Long, Boolean>>()
        val batchCalls = mutableListOf<Pair<List<Long>, Boolean>>()

        override fun play(playing: Boolean) = Unit
        override fun seek(position: Long) = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun request(song: Song) = Unit
        override fun enqueue(song: Song, next: Boolean) {
            singleCalls += song.id to next
        }

        override fun enqueueAll(songs: List<Song>, next: Boolean): Boolean {
            if (!acceptBatch) return false
            batchCalls += songs.map { it.id } to next
            return true
        }

        override fun stop() = Unit
    }

    private class SilentExternalPlayer : ExternalPlayer {
        override val state = MutableStateFlow(PlayerState())
        override val queue = PlaybackQueue()
        override var external: ExternalPlayback? = null
            private set

        override suspend fun beginExternal(mode: PlayerMode, controls: ExternalPlayback): Boolean {
            external = controls
            state.value = state.value.copy(mode = mode)
            return true
        }

        override fun endExternal(controls: ExternalPlayback) {
            if (external === controls) {
                external = null
                state.value = PlayerState()
            }
        }

        override suspend fun roomTrack(song: Song?, url: String?, position: Long, playing: Boolean) {
            state.value = state.value.copy(song = song, playing = playing, positionMs = position, loading = false)
        }

        override suspend fun roomCorrection(position: Long, seek: Boolean, speed: Float, playing: Boolean) {
            state.value = state.value.copy(positionMs = position, playing = playing)
        }
    }

    private class FakeListenTogetherProtocol(
        initialQueueIds: List<Long>,
        private val currentSongId: Long,
        private val onReportQueueGate: (() -> CompletableDeferred<Unit>?)? = null,
    ) : ListenTogetherProtocol {
        val session = NeteaseSession(
            credential = NeteaseCredential(profile = BoundProfile(uid = 10001L, nickname = "Host")),
            revision = 1L,
        )
        val room = ListenTogetherRoom(roomId = "room-1", creatorId = 10001L)
        var currentQueue = ListenTogetherQueue(
            songIds = initialQueueIds,
            anchorSongId = currentSongId,
            anchorPosition = initialQueueIds.indexOf(currentSongId).coerceAtLeast(0),
        )
        val reportedQueues = mutableListOf<List<Long>>()

        override suspend fun captureSession(): NeteaseSession = session
        override fun checkSession(expected: NeteaseSession) = Unit
        override suspend fun create(expected: NeteaseSession, refer: String, inviteUid: Long?): ListenTogetherRoom = room
        override suspend fun accept(expected: NeteaseSession, invitation: ListenTogetherInvitation, refer: String): ListenTogetherRoom = room
        override suspend fun status(expected: NeteaseSession): ListenTogetherStatus = ListenTogetherStatus(true, room, "IN_ROOM")
        override suspend fun requestSync(expected: NeteaseSession, roomId: String) = Unit
        override suspend fun heartbeat(
            expected: NeteaseSession,
            roomId: String,
            songId: Long,
            playing: Boolean,
            positionMs: Long,
            version: List<ListenTogetherVersion>,
        ): Boolean = true

        override suspend fun playlist(expected: NeteaseSession, roomId: String, local: ListenTogetherQueue): ListenTogetherSnapshot {
            return ListenTogetherSnapshot(
                queue = currentQueue,
                playback = if (currentSongId > 0L) {
                    ListenTogetherPlayback("PLAY", currentSongId, 0L, true, 0L, serverSeq = 1L, userId = 10001L)
                } else null,
            )
        }

        override suspend fun reportPlayback(expected: NeteaseSession, roomId: String, playback: ListenTogetherPlayback) = Unit

        override suspend fun reportQueue(expected: NeteaseSession, roomId: String, queue: ListenTogetherQueue) {
            onReportQueueGate?.invoke()?.await()
            currentQueue = queue
            reportedQueues += queue.songIds
        }

        override suspend fun leave(expected: NeteaseSession, roomId: String) = Unit
    }

    @Test
    fun playerControllerAddAllInRoomDelegatesAtomicallyAndEnforcesRoomGuards() = runTest {
        val controller = PlayerController(PlaybackQueue(), this) { error("unused") }
        val roomWithNext = RecordingExternalPlayback(supportsEnqueueNext = true)
        controller.attachExternalForTest(PlayerMode.ROOM, roomWithNext)

        assertTrue(controller.supportsEnqueueNext)
        assertTrue(controller.addAll(listOf(s2, s3, s4), next = true))
        assertTrue(controller.addAll(listOf(s2, s3, s4), next = false))
        assertEquals(
            listOf(listOf(2L, 3L, 4L) to true, listOf(2L, 3L, 4L) to false),
            roomWithNext.batchCalls,
        )
        assertTrue(roomWithNext.singleCalls.isEmpty())

        // Non-NetEase, video, private library tracks are rejected with zero room calls.
        val qq = Song(10L, "QQ", musicSource = MusicSource.QQ_MUSIC)
        val video = Song(11L, "MV", video = true, musicSource = MusicSource.NETEASE)
        val emby = Song(12L, "Emby", musicSource = MusicSource.EMBY, emby = EmbyTrackRef("e1", "srv"))
        val nav = Song(13L, "Nav", musicSource = MusicSource.NAVIDROME, navidrome = NavidromeTrackRef("n1", "srv"))
        val local = Song(14L, "Local", musicSource = MusicSource.LOCAL, localUri = "content://local/1")

        assertFalse(controller.addAll(listOf(s2, qq), next = false))
        assertFalse(controller.addAll(listOf(video), next = true))
        assertFalse(controller.addAll(listOf(emby), next = false))
        assertFalse(controller.addAll(listOf(nav), next = false))
        assertFalse(controller.addAll(listOf(local), next = false))
        assertEquals(2, roomWithNext.batchCalls.size)

        // Backend without insert-next rejects next=true and accepts next=false.
        val roomAppendOnly = RecordingExternalPlayback(supportsEnqueueNext = false)
        controller.attachExternalForTest(PlayerMode.ROOM, roomAppendOnly)
        assertFalse(controller.supportsEnqueueNext)
        assertFalse(controller.addAll(listOf(s2, s3), next = true))
        assertTrue(controller.addAll(listOf(s2, s3), next = false))
        assertEquals(listOf(listOf(2L, 3L) to false), roomAppendOnly.batchCalls)

        // Rejected/busy backend propagates false without falsely claiming success.
        val busyRoom = RecordingExternalPlayback(supportsEnqueueNext = true, acceptBatch = false)
        controller.attachExternalForTest(PlayerMode.ROOM, busyRoom)
        assertFalse(controller.addAll(listOf(s2, s3), next = false))
    }

    @Test
    fun neteaseListenTogetherEnqueueAllPreservesOrderAtomicallyForNextAndAppend() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sessionScope = TestScope(dispatcher)
        val player = SilentExternalPlayer()
        val protocol = FakeListenTogetherProtocol(initialQueueIds = listOf(1L, 5L), currentSongId = 1L)
        val songsById = mapOf(1L to s1, 2L to s2, 3L to s3, 4L to s4, 5L to s5)
        val session = NeteaseListenTogetherSession(
            repo = protocol,
            player = player,
            scope = sessionScope,
            detail = { id -> songsById.getValue(id) },
            source = { "https://example.test/${it.id}.mp3" },
            monotonic = { 0L },
            pollIntervalMs = 60_000L,
        )

        try {
            session.resume()
            sessionScope.runCurrent()
            assertTrue(session.state.value.active)
            assertFalse(session.state.value.busy)
            assertTrue(session.supportsEnqueueNext)

            val controller = PlayerController(PlaybackQueue(), sessionScope) { error("unused") }
            controller.attachExternalForTest(PlayerMode.ROOM, session)

            // Batch play-next inserts [s2, s3, s4] right after current s1 in exact selection order in 1 atomic reportQueue.
            assertTrue(controller.addAll(listOf(s2, s3, s4), next = true))
            sessionScope.runCurrent()
            assertEquals(1, protocol.reportedQueues.size)
            assertEquals(listOf(1L, 2L, 3L, 4L, 5L), protocol.currentQueue.songIds)
            assertEquals(listOf(1L, 2L, 3L, 4L, 5L), session.queue.value.songs.map { it.id })

            // Batch append preserves order, deduplicates incoming duplicates & already-present songs in 1 atomic reportQueue.
            val s6 = Song(6L, "Six", musicSource = MusicSource.NETEASE)
            val s7 = Song(7L, "Seven", musicSource = MusicSource.NETEASE)
            assertTrue(controller.addAll(listOf(s6, s3, s7, s6), next = false))
            sessionScope.runCurrent()
            assertEquals(2, protocol.reportedQueues.size)
            assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L), protocol.currentQueue.songIds)
        } finally {
            session.disconnect()
            sessionScope.cancel()
        }
    }

    @Test
    fun neteaseListenTogetherEnqueueAllRejectsUnsupportedTracksAndBusyOverlap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sessionScope = TestScope(dispatcher)
        val player = SilentExternalPlayer()
        val gate = CompletableDeferred<Unit>()
        val protocol = FakeListenTogetherProtocol(
            initialQueueIds = listOf(1L, 5L),
            currentSongId = 1L,
            onReportQueueGate = { gate },
        )
        val songsById = mapOf(1L to s1, 2L to s2, 3L to s3, 4L to s4, 5L to s5)
        val session = NeteaseListenTogetherSession(
            repo = protocol,
            player = player,
            scope = sessionScope,
            detail = { id -> songsById.getValue(id) },
            source = { "https://example.test/${it.id}.mp3" },
            monotonic = { 0L },
            pollIntervalMs = 60_000L,
        )

        try {
            session.resume()
            sessionScope.runCurrent()
            assertTrue(session.state.value.active)

            // Reject mixed non-NetEase batch directly on session with zero reportQueue calls.
            val qqSong = Song(99L, "QQ", musicSource = MusicSource.QQ_MUSIC)
            assertFalse(session.enqueueAll(listOf(s2, qqSong), next = false))
            assertNotNull(session.state.value.error)
            assertTrue(protocol.reportedQueues.isEmpty())

            // Start first batch which suspends on reportQueue gate; overlapping call returns false rather than silently dropping.
            assertTrue(session.enqueueAll(listOf(s2, s3), next = false))
            sessionScope.runCurrent()
            assertTrue(session.state.value.busy)
            assertFalse(session.enqueueAll(listOf(s4), next = false))

            gate.complete(Unit)
            sessionScope.runCurrent()
            assertFalse(session.state.value.busy)
            assertEquals(1, protocol.reportedQueues.size)
            assertEquals(listOf(1L, 5L, 2L, 3L), protocol.currentQueue.songIds)
        } finally {
            session.disconnect()
            sessionScope.cancel()
        }
    }

    @Test
    fun roomSessionEnqueueAllSubmitsSequentiallyWithoutDroppingAndRejectsNext() = runBlocking {
        val submittedIds = Collections.synchronizedList(mutableListOf<Long>())
        val refreshCount = Collections.synchronizedList(mutableListOf<String>())
        val refreshDone = CountDownLatch(1)

        val server = LocalHttpTestServer { request ->
            when {
                request.method == "POST" && request.path == "/rooms/room-42/queue" -> {
                    val root = ApiJson.parseToJsonElement(request.body).jsonObject
                    val ncmId = root["meta"]!!.jsonObject["ncm_id"]!!.jsonPrimitive.long
                    submittedIds += ncmId
                    LocalHttpResponse(200, """{"ok":true}""")
                }
                request.method == "GET" && request.path == "/rooms/room-42" -> {
                    refreshCount += request.path
                    refreshDone.countDown()
                    LocalHttpResponse(
                        200,
                        """{"room":{"id":"room-42","name":"Test","code":"123456","archived":false},"members":[{"userId":7,"nickname":"Me","role":"host"}],"queue":[],"latestSeq":1,"role":"host"}""",
                    )
                }
                else -> LocalHttpResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val baseUrl = server.url("/")
            val expectedSession = RequestSession(baseUrl, "token-123")
            val api = ApiClient(
                server = { baseUrl },
                token = { "token-123" },
                onUnauthorized = {},
            )
            val repo = RoomRepository(api) { expectedSession }
            val player = SilentExternalPlayer()
            val roomSession = RoomSession(
                repo = repo,
                sse = RoomSseClient(),
                player = player,
                scope = sessionScope,
                userId = { 7L },
                expire = {},
                monotonic = { 0L },
            )
            roomSession.attachForTest("room-42", expectedSession)

            val controller = PlayerController(PlaybackQueue(), sessionScope) { error("unused") }
            controller.attachExternalForTest(PlayerMode.ROOM, roomSession)

            assertFalse(roomSession.supportsEnqueueNext)
            assertFalse(controller.supportsEnqueueNext)

            // next=true must be rejected cleanly with zero HTTP requests.
            assertFalse(controller.addAll(listOf(s1, s2, s3), next = true))
            assertTrue(submittedIds.isEmpty())

            // Non-NetEase songs must be rejected cleanly with zero HTTP requests.
            val bili = Song(88L, "Bili", musicSource = MusicSource.BILIBILI)
            assertFalse(controller.addAll(listOf(s1, bili), next = false))
            assertTrue(submittedIds.isEmpty())

            // Batch enqueue (next=false) submits all 3 songs sequentially in exact order, then refreshes once.
            assertTrue(controller.addAll(listOf(s1, s2, s3), next = false))
            assertTrue("Timed out waiting for room refresh", refreshDone.await(5, TimeUnit.SECONDS))
            // Give the single coroutine a moment to exit lock cleanly.
            delay(50)

            assertEquals(listOf(1L, 2L, 3L), submittedIds.toList())
            assertEquals(1, refreshCount.size)
        } finally {
            sessionScope.cancel()
            server.close()
        }
    }
}
