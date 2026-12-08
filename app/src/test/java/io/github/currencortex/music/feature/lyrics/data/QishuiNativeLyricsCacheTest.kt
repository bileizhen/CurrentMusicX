package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.local.*
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.feature.lyrics.model.*
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.Flow
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class QishuiNativeLyricsCacheTest {
    private val music = MusicRepository(ApiClient({ "https://unused.invalid" }, { null }, {}))
    private val song = Song(42, "Fixture", musicSource = MusicSource.QISHUI,
        qishui = QishuiTrackRef("7000000000000000042"))
    private val document = LyricsDocument(lines = listOf(LyricLine(1_000, 2_000, "Native line")),
        metadata = LyricsMetadata(source = "qishui"))

    @Test fun nativeLyricsSurviveProviderAndCacheRecreationOffline() = runBlocking {
        val root = Files.createTempDirectory("qishui-native-lyrics").toFile()
        try {
            val online = CurrentMusicLyricsProvider(music, FileLyricsDao(root),
                nativeLyrics = { AppResult.Success(document) })
            assertEquals(document, (online.findLyrics(song) as LyricsProviderResult.Parsed).document)
            val offline = CurrentMusicLyricsProvider(music, FileLyricsDao(root),
                nativeLyrics = { AppResult.Failure(ErrorKind.Network) })
            assertEquals(document, (offline.findLyrics(song) as LyricsProviderResult.Parsed).document)
            val collision = song.copy(qishui = QishuiTrackRef("7000000000000000099"))
            assertTrue(offline.findLyrics(collision) is LyricsProviderResult.Failure)
        } finally { root.deleteRecursively() }
    }

    @Test fun emptyNativeResponseFallsBackWithoutOverwritingStoredLyrics() = runBlocking {
        val root = Files.createTempDirectory("qishui-native-empty").toFile()
        try {
            CurrentMusicLyricsProvider(music, FileLyricsDao(root),
                nativeLyrics = { AppResult.Success(document) }).findLyrics(song)
            val provider = CurrentMusicLyricsProvider(music, FileLyricsDao(root),
                nativeLyrics = { AppResult.Success(LyricsDocument()) })
            assertEquals(document, (provider.findLyrics(song) as LyricsProviderResult.Parsed).document)
        } finally { root.deleteRecursively() }
    }

    private class FileLyricsDao(private val directory: File) : MusicDao {
        private fun file(id: Long, scope: String) = File(directory,
            "$id-" + Base64.getUrlEncoder().withoutPadding().encodeToString(scope.toByteArray()))
        override suspend fun cacheLyrics(value: CachedLyrics) { file(value.id, value.scope).writeText(value.payload) }
        override suspend fun lyrics(id: Long, scope: String): CachedLyrics? = file(id, scope)
            .takeIf { it.isFile }?.let { CachedLyrics(id, it.readText(), scope) }
        override fun history(): Flow<List<SearchHistoryEntity>> = error("Unused")
        override suspend fun remember(value: SearchHistoryEntity) = error("Unused")
        override suspend fun deleteHistory(keyword: String) = error("Unused")
        override suspend fun clearHistory() = error("Unused")
        override suspend fun queue(): QueueSnapshotEntity? = error("Unused")
        override suspend fun saveQueue(value: QueueSnapshotEntity) = error("Unused")
        override suspend fun cacheSong(value: CachedSong) = error("Unused")
        override suspend fun clearLyrics() = error("Unused")
        override suspend fun lyricsBytes(): Long = error("Unused")
    }
}
