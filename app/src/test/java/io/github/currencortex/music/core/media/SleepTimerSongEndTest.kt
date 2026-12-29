// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerSongEndTest {
    /** Song 1 is three minutes long and has ten seconds left. */
    private val nearEnd = PlayerState(song = Song(1L, "One"), playing = true, playRequested = true,
        positionMs = 170_000L, durationMs = 180_000L)
    private val playback = MutableStateFlow(nearEnd)
    private val completed = MutableStateFlow(0L)
    private var pauses = 0

    /** A timer that ran out while the song was playing. */
    private fun TestScope.expired(extend: Boolean = true): SleepTimer =
        SleepTimer(playback, completed, backgroundScope, now = { 0L }, pause = { pauses++ }).also {
            it.startForTesting(0L, extendToSongEnd = extend)
            runCurrent()
        }

    @Test
    fun seekingBackKeepsWaitingForTheEnd() = runTest {
        val timer = expired()
        playback.value = nearEnd.copy(positionMs = 5_000L, timelineRevision = 1L)
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(0, pauses)
        assertTrue(timer.state.value.waitingForSongEnd)
        playback.value = nearEnd.copy(song = Song(2L, "Two"), positionMs = 0L)
        runCurrent()
        assertEquals(1, pauses)
        assertFalse(timer.state.value.enabled)
        assertEquals("已播完当前歌曲，已暂停播放", timer.state.value.notice)
    }

    @Test
    fun bufferingKeepsWaitingForTheEnd() = runTest {
        expired()
        playback.value = nearEnd.copy(playing = false, loading = true)
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(0, pauses)
    }

    @Test
    fun aRepeatingSongStopsAtItsReportedEnd() = runTest {
        expired()
        playback.value = nearEnd.copy(playing = false, loading = true, resolving = true, positionMs = 0L)
        runCurrent()
        assertEquals(0, pauses)
        completed.value += 1
        runCurrent()
        assertEquals(1, pauses)
    }

    @Test
    fun aFailedOrPausedSongEndsTheWait() = runTest {
        val timer = expired()
        playback.value = nearEnd.copy(playing = false, playRequested = false)
        runCurrent()
        assertFalse(timer.state.value.enabled)
    }

    @Test
    fun aRoomSongStillHasABoundedWait() = runTest {
        playback.value = nearEnd.copy(mode = PlayerMode.ROOM)
        expired()
        advanceTimeBy(39_000L)
        runCurrent()
        assertEquals(0, pauses)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, pauses)
    }

    @Test
    fun withoutExtendingItPausesAtOnce() = runTest {
        expired(extend = false)
        assertEquals(1, pauses)
    }

    @Test
    fun disablingExtendWhileBufferingPausesImmediately() = runTest {
        val timer = expired()
        playback.value = nearEnd.copy(playing = false, playRequested = true, loading = true)
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(0, pauses)
        assertTrue(timer.state.value.waitingForSongEnd)

        timer.setExtendToSongEnd(false)
        runCurrent()
        assertEquals(1, pauses)
        assertFalse(timer.state.value.enabled)
        assertFalse(timer.state.value.waitingForSongEnd)
        assertEquals("定时关闭已生效，已暂停播放", timer.state.value.notice)
    }

    @Test
    fun disablingExtendInRoomModePausesBeforeTimeout() = runTest {
        playback.value = nearEnd.copy(mode = PlayerMode.ROOM)
        val timer = expired()
        playback.value = playback.value.copy(playing = false, playRequested = true, loading = true)
        runCurrent()
        assertEquals(0, pauses)

        timer.setExtendToSongEnd(false)
        runCurrent()
        assertEquals(1, pauses)
        assertFalse(timer.state.value.enabled)
        assertEquals("定时关闭已生效，已暂停播放", timer.state.value.notice)
    }

    @Test
    fun restartingWithoutExtendWhileWaitingDoesNotPauseImmediately() = runTest(UnconfinedTestDispatcher()) {
        val timer = SleepTimer(playback, completed, backgroundScope, now = { testScheduler.currentTime }, pause = { pauses++ })
        timer.startForTesting(0L, extendToSongEnd = true)
        assertTrue(timer.state.value.waitingForSongEnd)
        assertEquals(0, pauses)

        timer.startForTesting(60_000L, extendToSongEnd = false)
        assertEquals(0, pauses)
        assertTrue(timer.state.value.enabled)
        assertFalse(timer.state.value.waitingForSongEnd)
        assertFalse(timer.state.value.extendToSongEnd)
    }
}
