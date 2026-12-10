package io.github.currencortex.music.data.song

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Most recent audio playback on this device, partitioned by source and account. */
class RecentPlaybackStore(
    context: Context,
    private val source: MusicSource,
    preferenceName: String,
) {
    private val preferences = context.applicationContext.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableRevision = MutableStateFlow(0L)
    val revision = mutableRevision.asStateFlow()

    @Synchronized
    fun add(song: Song, ownerId: String = "") {
        if (song.musicSource != source || song.video) return
        val key = preferenceKey(ownerId)
        val previous = read(key)
        write(key, (listOf(song) + previous.filterNot { it.id == song.id }).take(MAX_ENTRIES))
        mutableRevision.value++
    }

    @Synchronized
    fun songs(ownerId: String, limit: Int = MAX_ENTRIES): List<Song> =
        read(preferenceKey(ownerId)).take(limit.coerceIn(1, MAX_ENTRIES))

    private fun preferenceKey(ownerId: String) = "songs:${ownerId.ifBlank { "guest" }}"

    private fun read(key: String): List<Song> = runCatching {
        preferences.getString(key, null)?.let { json.decodeFromString<List<Song>>(it) }
    }.getOrNull().orEmpty().filter { it.musicSource == source && !it.video }

    private fun write(key: String, songs: List<Song>) {
        preferences.edit().putString(key, json.encodeToString(songs)).apply()
    }

    private companion object { const val MAX_ENTRIES = 200 }
}
