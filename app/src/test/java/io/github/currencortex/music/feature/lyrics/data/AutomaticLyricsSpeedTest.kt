package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class AutomaticLyricsSpeedTest {
    private val sources = listOf(LyricsMatchSource.QQ_MUSIC, LyricsMatchSource.NETEASE, LyricsMatchSource.AMLL)
    private val matcher = OnlineLyricsMatcher({ emptyList() }, { error("unexpected lookup") })
    private fun doc(text: String) = LyricsDocument(listOf(LyricLine(0, 1000, text)))
    private fun result(source: LyricsMatchSource, word: Boolean = true) = LyricsMatchResult(
        SavedLyrics(doc(source.name), LyricsOrigin(source.label)),
        LyricsMatchAssessment(100, word, metadataReliable = true, hasRenderableLyrics = true))

    @Test fun exactIdsAreScopedToPlatformAndQrcUsesTheNumericReference() {
        val song = Song(-1, "one", musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef("abc012", 123), qishui = QishuiTrackRef("7000000000000000001"),
            kugou = KugouTrackRef("a".repeat(32)))
        val qq = matcher.exactCandidate(song, LyricsMatchSource.QQ_MUSIC)!!
        assertEquals("abc012", qq.id)
        assertEquals("123", qq.reference)
        assertNull(matcher.exactCandidate(song, LyricsMatchSource.KUGOU))
        assertNull(matcher.exactCandidate(song.copy(qqMusic = QqMusicTrackRef("abc012")), LyricsMatchSource.QQ_MUSIC))
        assertEquals("A".repeat(32), matcher.exactCandidate(song.copy(musicSource = MusicSource.KUGOU),
            LyricsMatchSource.KUGOU)?.id)
        assertEquals(song.qishui!!.id, matcher.exactCandidate(song.copy(musicSource = MusicSource.QISHUI),
            LyricsMatchSource.QISHUI)?.id)
    }

    @Test fun immediateWinnerAvoidsExtraSearches() = runTest {
        val calls = mutableListOf<LyricsMatchSource>()
        val winner = matcher.chooseAutomaticMatch(sources) { calls += it; result(it) }
        assertEquals(listOf(sources.first()), calls)
        assertEquals(result(sources.first()), winner)
    }

    @Test fun stalledSourceCannotBlockOtherWordTiming() = runTest {
        var cancelled = false
        val winner = matcher.chooseAutomaticMatch(sources) {
            if (it == sources[0]) try { awaitCancellation() } finally { cancelled = true }
            result(it)
        }
        assertTrue(cancelled)
        assertEquals(result(sources[1]), winner)
        assertTrue(currentTime < 500)
    }

    @Test fun preferredSourceWinsWhenRepliesAreClose() = runTest {
        val winner = matcher.chooseAutomaticMatch(sources) {
            if (it == sources[0]) delay(200)
            result(it)
        }
        assertEquals(result(sources.first()), winner)
        assertEquals(200L, currentTime)
    }

    @Test fun lineFallbackWaitsBrieflyForWordsButNotStalledSources() = runTest {
        val winner = matcher.chooseAutomaticMatch(sources) {
            if (it != sources[0]) awaitCancellation()
            result(it, false)
        }
        assertEquals(result(sources.first(), false), winner)
        assertEquals(1000L, currentTime)
    }

    @Test fun previewIsVisibleBeforeRefreshAndOldSongCannotReplaceNewOne() = runTest {
        val requests = MutableStateFlow(LyricsRequest(Song(1, "one")))
        val playback = PlaybackLyrics(requests, { song ->
            withContext(NonCancellable) { delay(if (song.id == 1L) 500 else 150) }
            LyricsResult(doc(song.name))
        }, backgroundScope, cachedPreview = { LyricsResult(doc("cached ${it.name}")) })
        runCurrent()
        assertEquals(doc("cached one"), playback.state.value.document)
        assertFalse(playback.state.value.loading)
        requests.value = LyricsRequest(Song(2, "two"))
        runCurrent()
        assertEquals(doc("cached two"), playback.state.value.document)
        advanceTimeBy(600)
        assertEquals(doc("two"), playback.state.value.document)
    }

    @Test fun unrelatedDownloadCannotBlockCurrentTrack() = runBlocking {
        val root = Files.createTempDirectory("lyrics-parallel").toFile()
        try {
            val started = CompletableDeferred<Unit>()
            val provider = LyricsProvider { song ->
                if (song.id == 1L) { started.complete(Unit); awaitCancellation() }
                LyricsProviderResult.Parsed(doc(song.name))
            }
            val repo = LyricsRepository(provider, provider, LyricsCache(root))
            val download = launch { repo.load(Song(1, "download")) }
            try {
                withTimeout(3000) {
                    started.await()
                    assertEquals(doc("current"), repo.load(Song(2, "current")).document)
                }
            } finally { download.cancelAndJoin() }
        } finally { root.deleteRecursively() }
    }
}
