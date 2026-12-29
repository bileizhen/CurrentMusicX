package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.core.alt.loadBiliSubtitle
import io.github.currencortex.music.core.alt.parseBiliTracks
import io.github.currencortex.music.core.alt.selectBiliTrack
import io.github.currencortex.music.data.roaming.roamingTracks
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.feature.library.PlaylistCategory
import io.github.currencortex.music.feature.lyrics.data.*
import io.github.currencortex.music.feature.roaming.*
import io.github.currencortex.music.feature.player.playerCountText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BiliIntegrationTest {
    private fun track(id: Long) = Song(id, "歌$id", "UP$id", musicSource = MusicSource.BILIBILI)

    @Test fun subtitleOptionsFollowVideoLanguagesAndNeverSubstituteAnotherTrack() {
        val tracks = parseBiliTracks("""{"data":{"subtitle":{"subtitles":[
            {"lan":"zh-CN","lan_doc":"中文","subtitle_url":"//example.org/zh"},
            {"lan":"ai-en","lan_doc":"英语","subtitle_url":"https://example.org/en"},
            {"lan":"ai-ja","subtitle_url":"//example.org/ja"},
            {"lan":"ai-fr","subtitle_url":""},
            {"lan":"ai-en","subtitle_url":"//example.org/en2"},
            {"lan":"ai-es","subtitle_url":"//example.org/es"}
        ]}}}""")
        assertEquals(listOf("zh-cn", "ai-en", "ai-ja", "ai-es"), tracks.map { it.code })
        assertEquals("英语", selectBiliTrack(tracks, "ai-en", true)?.label)
        assertEquals("https://example.org/ja", selectBiliTrack(tracks, "ai-ja", false)?.url)
        assertNull(selectBiliTrack(tracks, "ai-fr", false))
        assertNull(selectBiliTrack(tracks, "ai-zh", true))
        assertNull(selectBiliTrack(emptyList(), "", true))
        assertEquals("zh-cn", selectBiliTrack(tracks, "", true)?.code)
        assertEquals("ai-en", selectBiliTrack(tracks, "", false)?.code)
    }

    @Test fun multiPartBilibiliSongsIsolatePersistedLyricsAndSettingsByCid() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("bili-multipart-lyrics").toFile()
        try {
            val sharedId = BilibiliRepository.stableId("BV1xx411c7mD")
            val p1 = Song(
                sharedId, "Video P1", "UP", musicSource = MusicSource.BILIBILI,
                externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"),
            )
            val p2 = p1.copy(
                name = "Video P2",
                externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"),
            )
            val plain = p1.copy(
                name = "Video Plain",
                externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD"),
            )
            assertEquals("bilibili:BV1xx411c7mD:101", SongLyricsStore.identity(p1))
            assertEquals("bilibili:BV1xx411c7mD:102", SongLyricsStore.identity(p2))
            assertEquals("bilibili:BV1xx411c7mD", SongLyricsStore.identity(plain))

            val store = SongLyricsStore(dir)
            val p1Doc = io.github.currencortex.music.feature.lyrics.parser.LrcParser.parse("[00:01.00]part one imported")
            val p2Doc = io.github.currencortex.music.feature.lyrics.parser.LrcParser.parse("[00:01.00]part two imported")
            store.setOffset(p1, 300)
            store.selectBiliSubtitle(p1, "ai-ja")
            store.saveImported(p1, SavedLyrics(p1Doc, LyricsOrigin("p1.lrc", "imported")))

            val forbidden = LyricsProvider { throw AssertionError("unexpected external lyrics") }
            val repo = LyricsRepository(forbidden, forbidden, LyricsCache(dir), overrides = store)
            repo.directBili = { song ->
                if (song.externalIds.bilibiliCid == "102")
                    io.github.currencortex.music.feature.lyrics.parser.LrcParser.parse("[00:01.00]part two subtitle")
                else null
            }

            assertEquals("part one imported", repo.load(p1).document.lines.single().text)
            assertEquals("part two subtitle", repo.load(p2).document.lines.single().text)
            assertNull(store.settings(p2).importedOrigin)
            assertNull(store.settings(p2).biliSubtitle)
            assertEquals(0L, store.settings(p2).offsetMs)

            store.setOffset(p2, -250)
            store.saveImported(p2, SavedLyrics(p2Doc, LyricsOrigin("p2.lrc", "imported")))

            val reloaded = SongLyricsStore(dir)
            assertEquals(300L, reloaded.settings(p1).offsetMs)
            assertEquals("p1.lrc", reloaded.settings(p1).importedOrigin?.label)
            assertEquals("part one imported", reloaded.active(p1)?.document?.lines?.single()?.text)
            assertEquals(-250L, reloaded.settings(p2).offsetMs)
            assertEquals("p2.lrc", reloaded.settings(p2).importedOrigin?.label)
            assertEquals("part two imported", reloaded.active(p2)?.document?.lines?.single()?.text)
            assertNull(reloaded.active(plain))
        } finally { dir.deleteRecursively() }
    }

    @Test fun languageChoiceSurvivesRestartAndDoesNotChangeOtherSongsOrOffset() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("bili-preference").toFile()
        try {
            val store = SongLyricsStore(dir)
            store.setOffset(track(1), 500)
            store.selectBiliSubtitle(track(1), "ai-en")
            val restored = SongLyricsStore(dir)
            val choice = restored.settings(track(1))
            assertEquals("ai-en", choice.biliSubtitle)
            assertNull(restored.settings(track(2)).biliSubtitle)
            assertEquals(500L, choice.offsetMs)
            restored.selectBiliSubtitle(track(1), "")
            assertTrue(restored.settings(track(1)).contentRevision > choice.contentRevision)
            assertEquals("", restored.settings(track(1)).biliSubtitle)
        } finally { dir.deleteRecursively() }
    }

    @Test fun missingSubtitlesIgnorePreviouslyMatchedLyricsButKeepUserImports() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("bili-override").toFile()
        try {
            val store = SongLyricsStore(dir)
            val song = track(9)
            val document = io.github.currencortex.music.feature.lyrics.parser.LrcParser.parse("[00:01.00]test")
            store.saveMatched(song, SavedLyrics(document, LyricsOrigin("match", "qq_music")))
            val forbidden = LyricsProvider { throw AssertionError("unexpected external lyrics") }
            val repo = LyricsRepository(forbidden, forbidden, LyricsCache(dir), overrides = store)
            repo.directBili = { null }
            assertEquals("暂无字幕", repo.load(song).error)
            store.saveImported(song, SavedLyrics(document, LyricsOrigin("file", "imported")))
            assertEquals("test", repo.load(song).document.lines.single().text)
            store.selectBiliSubtitle(song, "ai-en")
            assertEquals("暂无字幕", repo.load(song).error)
            assertNotNull(store.settings(song).importedOrigin)
        } finally { dir.deleteRecursively() }
    }

    @Test fun offlineCacheSeparatesAutoAndExplicitLanguages() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("bili-languages").toFile()
        try {
            val cache = BiliSubtitleCache(dir)
            val languages = mapOf("ai-en" to "英语", "ai-zh" to "中文")
            cache.rememberTracks("BV1", "1", languages)
            cache.load("BV1", null, true, { "1" }) { "中文" }
            cache.load("BV1", "1", true, { error("explicit") }, "ai-en") { "English" }
            val offline = BiliSubtitleCache(dir)
            assertEquals(languages, offline.tracks("BV1", "1"))
            assertTrue(offline.tracks("BV1", "2").isEmpty())
            assertEquals("English", offline.load("BV1", null, false, { error("offline") }, "ai-en") { error("offline") })
            assertEquals("中文", offline.load("BV1", null, true, { error("offline") }) { error("offline") })
            assertNull(offline.load("BV1", "1", true, { error("explicit") }, "ai-ja") { null })
        } finally { dir.deleteRecursively() }
    }

    @Test fun actionCountBoundaries() {
        assertNull(playerCountText(null, null))
        assertNull(playerCountText(0, null))
        assertNull(playerCountText(null, "0"))
        assertEquals("1", playerCountText(1, null))
        assertEquals("9", playerCountText(9, null))
        assertEquals("10", playerCountText(10, null))
        assertEquals("99", playerCountText(99, null))
        assertEquals("100", playerCountText(100, null))
        assertEquals("1w+", playerCountText(10500, null))
        assertEquals("1.2万", playerCountText(null, "1.2万"))
    }

    @Test fun stopOnFirstSubtitle() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        assertEquals("ok", loadBiliSubtitle { attempts.add(it); "ok" })
        assertEquals(listOf(true), attempts)
    }

    @Test fun secondEndpointCanRecover() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        assertEquals("ok", loadBiliSubtitle { attempts.add(it); if (it) error("timeout") else "ok" })
        assertEquals(listOf(true, false), attempts)
    }

    @Test fun twoFailuresNeverMatchAnotherSong() = runBlocking {
        val forbidden = LyricsProvider { throw AssertionError("unrelated lyrics") }
        val repository = LyricsRepository(forbidden, forbidden, LyricsCache(File("unused")),
            autoMatch = { throw AssertionError("auto match") })
        val attempts = mutableListOf<Boolean>()
        repository.directBili = {
            loadBiliSubtitle { attempts.add(it); if (it) " " else error("network") }
            null
        }
        val result = repository.load(track(1))
        assertEquals(listOf(true, false), attempts)
        assertTrue(result.document.lines.isEmpty())
        assertEquals("暂无字幕", result.error)
    }

    @Test(expected = CancellationException::class)
    fun cancelStopsImmediately() {
        runBlocking { loadBiliSubtitle { throw CancellationException() } }
    }

    @Test fun distinguishFoldersAndSeasons() {
        val own = BiliFolder(7, "原创", 5, false).playlist(true)
        val saved = BiliFolder(7, "精选", 6, false, season = true).playlist(false)
        assertNotEquals(own.id, saved.id)
        assertEquals("bili/folder/7", own.remoteId)
        assertEquals("bili/season/7", saved.remoteId)
        assertTrue(PlaylistCategory.CREATED.includes(own, 0))
        assertFalse(PlaylistCategory.COLLECTED.includes(own, 0))
        assertTrue(PlaylistCategory.COLLECTED.includes(saved, 0))
    }

    @Test fun roamingUsesItsOwnModesAndSkipsPlayedTracks() {
        assertTrue(isRoamingEntryRoute("bili/roaming"))
        val feed = BiliHome(listOf(track(1)), listOf(track(2), track(1)), listOf(track(3), track(2)))
        assertEquals(1L, feed.roamingTracks("DEFAULT", emptyList()).first().id)
        assertEquals(2L, feed.roamingTracks("CHART", emptyList()).first().id)
        assertEquals(3L, feed.roamingTracks("EXPLORE", emptyList()).first().id)
        assertEquals(listOf(3L, 2L), feed.roamingTracks("DEFAULT", listOf(1L)).map { it.id })
        assertTrue(feed.roamingTracks("CHART", listOf(1L, 2L, 3L)).isEmpty())
    }
}
