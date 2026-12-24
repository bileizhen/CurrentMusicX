package io.github.currencortex.music.core.media

import android.util.AtomicFile
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/** Lives outside SimpleCache: replacing a rendition or releasing its last span may erase metadata. */
internal class CachePlayIndex(directory: File) {
    private val file = AtomicFile(File(directory.parentFile, "${directory.name}.played.json"))
    @Serializable
    data class Entry(val song: Song, val time: Long)

    private val entries by lazy {
        runCatching { ApiJson.decodeFromString<LinkedHashMap<String, Entry>>(file.readFully().decodeToString()) }
            .getOrElse { linkedMapOf() }
    }

    @Synchronized fun snapshot() = entries.toMap()

    @Synchronized fun record(prefix: String, song: Song, time: Long) {
        entries.remove(prefix)
        entries[prefix] = Entry(song, time)
        while (entries.size > CACHED_PLAYLIST_LIMIT) entries.remove(entries.keys.first())
        val bytes = ApiJson.encodeToString(entries).encodeToByteArray()
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    @Synchronized fun clear() {
        entries.clear()
        file.delete()
    }
}
