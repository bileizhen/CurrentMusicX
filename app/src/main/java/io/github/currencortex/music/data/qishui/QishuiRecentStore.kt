package io.github.currencortex.music.data.qishui

import android.content.Context
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/** Local fallback for the car API, which exposes recent playback reads but no write command. */
class QishuiRecentStore(context: Context, suffix: String = "") {
    private val preferences = context.applicationContext.getSharedPreferences("qishui-recent$suffix", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableRevision = MutableStateFlow(0L)
    val revision = mutableRevision.asStateFlow()

    @Synchronized
    fun add(song: Song, ownerId: String = "") {
        if (song.musicSource != MusicSource.QISHUI || song.video) return
        val key = preferenceKey(ownerId)
        val previous = read(key)
        write(key, (listOf(song) + previous.filterNot { it.id == song.id }).take(MAX_ENTRIES))
        mutableRevision.value++
    }

    @Synchronized
    fun page(ownerId: String = "", offset: Int = 0, limit: Int = 30): QishuiSongPage {
        val all = read(preferenceKey(ownerId))
        val start = offset.coerceAtLeast(0)
        val size = limit.coerceIn(1, MAX_ENTRIES)
        val rows = all.drop(start).take(size)
        return QishuiSongPage(rows, all.size, start + rows.size < all.size)
    }

    private fun preferenceKey(ownerId: String) = "songs:${ownerId.ifBlank { "guest" }}"

    private fun read(key: String): List<Song> = runCatching {
        preferences.getString(key, null)?.let { json.decodeFromString<List<Song>>(it) }
    }.getOrNull().orEmpty().filter { it.musicSource == MusicSource.QISHUI && !it.video }

    private fun write(key: String, songs: List<Song>) {
        preferences.edit().putString(key, json.encodeToString(songs)).apply()
    }

    private companion object { const val MAX_ENTRIES = 200 }
}

/** Local playback wins for ordering while remote entries fill in history from other devices. */
internal fun mergeQishuiRecent(local: List<Song>, remote: List<Song>): List<Song> =
    (local + remote).distinctBy(Song::id)
