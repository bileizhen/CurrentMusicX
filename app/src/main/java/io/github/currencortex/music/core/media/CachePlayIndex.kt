package io.github.currencortex.music.core.media

import android.util.AtomicFile
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/** Lives outside SimpleCache: replacing a rendition or releasing its last span may erase metadata. */
internal class CachePlayIndex internal constructor(
    private val readBytes: () -> ByteArray?,
    private val writeBytes: (ByteArray) -> Unit,
    private val deleteFile: () -> Unit,
) {
    constructor(directory: File) : this(
        AtomicFile(File(directory.parentFile, "${directory.name}.played.json")),
    )

    private constructor(file: AtomicFile) : this(
        readBytes = { file.readFully() },
        writeBytes = { bytes ->
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (failure: Exception) {
                file.failWrite(stream)
                throw failure
            }
        },
        deleteFile = { file.delete() },
    )

    @Serializable
    data class Entry(val song: Song, val time: Long)

    private val entries by lazy {
        runCatching {
            val raw = readBytes() ?: return@runCatching linkedMapOf<String, Entry>()
            ApiJson.decodeFromString<LinkedHashMap<String, Entry>>(raw.decodeToString())
        }.getOrElse { linkedMapOf() }
    }

    @Synchronized fun snapshot() = entries.toMap()

    @Synchronized fun record(prefix: String, song: Song, time: Long) {
        entries.remove(prefix)
        entries[prefix] = Entry(song, time)
        while (entries.size > CACHED_PLAYLIST_LIMIT) entries.remove(entries.keys.first())
        writeLocked()
    }

    @Synchronized fun removeAll(prefixes: Set<String>): Int {
        val valid = prefixes.filter { it.isNotEmpty() }.toSet()
        if (valid.isEmpty()) return 0
        var removed = 0
        val iterator = entries.keys.iterator()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (valid.any { prefix -> key == prefix || key.startsWith(prefix) }) {
                iterator.remove()
                removed++
            }
        }
        if (removed > 0) {
            if (entries.isEmpty()) deleteFile() else writeLocked()
        }
        return removed
    }

    private fun writeLocked() {
        writeBytes(ApiJson.encodeToString(entries).encodeToByteArray())
    }

    @Synchronized fun clear() {
        entries.clear()
        deleteFile()
    }
}
