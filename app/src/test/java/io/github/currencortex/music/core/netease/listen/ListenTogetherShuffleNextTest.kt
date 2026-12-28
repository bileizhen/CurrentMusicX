// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.core.netease.listen

import io.github.currencortex.music.core.media.ExternalPlayback
import io.github.currencortex.music.core.media.ExternalPlayer
import io.github.currencortex.music.core.media.PlaybackQueue
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.netease.NeteaseCredential
import io.github.currencortex.music.core.netease.NeteaseSession
import io.github.currencortex.music.data.binding.BoundProfile
import io.github.currencortex.music.data.netease.listen.ListenTogetherInvitation
import io.github.currencortex.music.data.netease.listen.ListenTogetherPlayback
import io.github.currencortex.music.data.netease.listen.ListenTogetherProtocol
import io.github.currencortex.music.data.netease.listen.ListenTogetherQueue
import io.github.currencortex.music.data.netease.listen.ListenTogetherRoom
import io.github.currencortex.music.data.netease.listen.ListenTogetherSnapshot
import io.github.currencortex.music.data.netease.listen.ListenTogetherStatus
import io.github.currencortex.music.data.netease.listen.ListenTogetherVersion
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenTogetherShuffleNextTest {
    /** Song 3 is playing; the shared random order is 2, 3, 1, 4. */
    private val shuffled = ListenTogetherQueue(songIds = listOf(1L, 2L, 3L, 4L), randomSongIds = listOf(2L, 3L, 1L, 4L),
        playMode = "RANDOM", anchorSongId = 3L, anchorPosition = 2)

    private class SilentPlayer : ExternalPlayer {
        override val state = MutableStateFlow(PlayerState())
        override val queue = PlaybackQueue()
        override var external: ExternalPlayback? = null
        override suspend fun beginExternal(mode: PlayerMode, controls: ExternalPlayback): Boolean {
            external = controls
            state.value = state.value.copy(mode = mode)
            return true
        }
        override fun endExternal(controls: ExternalPlayback) { external = null; state.value = PlayerState() }
        override suspend fun roomTrack(song: Song?, url: String?, position: Long, playing: Boolean) {
            state.value = state.value.copy(song = song, playing = playing, positionMs = position)
        }
        override suspend fun roomCorrection(position: Long, seek: Boolean, speed: Float, playing: Boolean) = Unit
    }

    private class FakeProtocol(var queue: ListenTogetherQueue) : ListenTogetherProtocol {
        private val session = NeteaseSession(NeteaseCredential(profile = BoundProfile(uid = 7L)), 1L)
        private val room = ListenTogetherRoom("room", 7L)
        val played = mutableListOf<Long>()
        override suspend fun captureSession() = session
        override fun checkSession(expected: NeteaseSession) = Unit
        override suspend fun create(expected: NeteaseSession, refer: String, inviteUid: Long?) = room
        override suspend fun accept(expected: NeteaseSession, invitation: ListenTogetherInvitation, refer: String) = room
        override suspend fun status(expected: NeteaseSession) = ListenTogetherStatus(true, room)
        override suspend fun requestSync(expected: NeteaseSession, roomId: String) = Unit
        override suspend fun heartbeat(expected: NeteaseSession, roomId: String, songId: Long, playing: Boolean,
            positionMs: Long, version: List<ListenTogetherVersion>) = true
        override suspend fun playlist(expected: NeteaseSession, roomId: String, local: ListenTogetherQueue) =
            ListenTogetherSnapshot(queue, ListenTogetherPlayback("PLAY", 3L, playing = true, serverSeq = 1L, userId = 7L))
        override suspend fun reportPlayback(expected: NeteaseSession, roomId: String, playback: ListenTogetherPlayback) {
            played += playback.targetSongId
        }
        override suspend fun reportQueue(expected: NeteaseSession, roomId: String, queue: ListenTogetherQueue) { this.queue = queue }
        override suspend fun leave(expected: NeteaseSession, roomId: String) = Unit
    }

    private fun inRoom(queue: ListenTogetherQueue, block: (NeteaseListenTogetherSession, FakeProtocol) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val protocol = FakeProtocol(queue)
        val session = NeteaseListenTogetherSession(protocol, SilentPlayer(), scope, detail = { Song(it, "Song $it") },
            source = { "https://example.test/${it.id}" }, monotonic = { 0L }, pollIntervalMs = 60_000L)
        try {
            session.resume()
            assertTrue(session.state.value.active)
            block(session, protocol)
        } finally {
            session.disconnect()
            scope.cancel()
        }
    }

    @Test
    fun playNextFollowsTheCurrentSongInTheRandomOrder() = inRoom(shuffled) { session, protocol ->
        assertTrue(session.enqueueAll(listOf(Song(8L, "Eight"), Song(9L, "Nine")), next = true))
        assertEquals(listOf(1L, 2L, 3L, 8L, 9L, 4L), protocol.queue.songIds)
        assertEquals(listOf(2L, 3L, 8L, 9L, 1L, 4L), protocol.queue.randomSongIds)
        repeat(3) { session.next() }
        assertEquals(listOf(8L, 9L, 1L), protocol.played)
    }

    @Test
    fun playNextAlsoWorksWhileTheRandomOrderIsMissing() =
        inRoom(shuffled.copy(randomSongIds = emptyList())) { session, protocol ->
            assertTrue(session.enqueueAll(listOf(Song(8L, "Eight")), next = true))
            session.next()
            assertEquals(listOf(8L), protocol.played)
            assertEquals(protocol.queue.songIds.sorted(), protocol.queue.randomSongIds.sorted())
        }

    @Test
    fun appendedSongsStayAtTheEndOfTheRandomOrder() = inRoom(shuffled) { session, protocol ->
        assertTrue(session.enqueueAll(listOf(Song(8L, "Eight")), next = false))
        assertEquals(listOf(2L, 3L, 1L, 4L, 8L), protocol.queue.randomSongIds)
    }

    @Test
    fun listOrderIsUnchanged() = inRoom(shuffled.copy(playMode = "ORDER_LOOP", randomSongIds = emptyList())) { session, protocol ->
        assertTrue(session.enqueueAll(listOf(Song(8L, "Eight")), next = true))
        assertEquals(listOf(1L, 2L, 3L, 8L, 4L), protocol.queue.songIds)
        assertTrue(protocol.queue.randomSongIds.isEmpty())
    }
}
