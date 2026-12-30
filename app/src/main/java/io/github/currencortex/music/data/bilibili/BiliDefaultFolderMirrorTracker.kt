package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Extracts Bilibili's default created folder ID from `/x/v3/fav/folder/created/list` or `list-all`.
 * Bit 1 of `attr` is 0 for the default folder and 1 for user-created custom folders; falls back
 * to the first entry when `attr` is omitted.
 */
internal fun defaultBiliFolderIdFromList(data: JsonObject): Long? {
    val objects = (data["list"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val byAttr = objects.firstOrNull { item ->
        val attr = item["attr"]?.jsonPrimitive?.intOrNull
        attr != null && (attr and 2) == 0
    }
    return (byAttr ?: objects.firstOrNull())?.get("id")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
}

/**
 * Tracks Bilibili's default folder identity and defers aggregate favorite mirrors when a folder
 * write succeeds while the default folder ID could not yet be resolved.
 *
 * All [record] and [flush] calls run serialized under `BilibiliRepository.writes`.
 * Storing deferred writes per `(biliRevision, bvid, folderId)` guarantees that:
 * - touching a non-default folder never overwrites an unresolved default-folder intent;
 * - each entry pins the aggregate mirror callback (and CurrentMusic session) from write time;
 * - once the default folder ID is resolved, only default-folder entries are replayed in order.
 */
internal class BiliDefaultFolderMirrorTracker {
    private data class Key(val revision: Long, val bvid: String, val folderId: Long)
    private data class Entry(
        val song: Song,
        val selected: Boolean,
        val mirror: (Song, Boolean) -> Unit,
    )

    private val lock = Any()
    private var cachedKey: Pair<Long, Long>? = null
    private var cachedDefaultFolderId: Long? = null
    private val pending = LinkedHashMap<Key, Entry>()

    fun cachedDefaultFolderId(revision: Long, mid: Long): Long? = synchronized(lock) {
        if (cachedKey == (revision to mid)) cachedDefaultFolderId else null
    }

    fun rememberDefaultFolderId(revision: Long, mid: Long, folderId: Long?) {
        if (mid <= 0L || folderId == null || folderId <= 0L) return
        synchronized(lock) {
            cachedKey = revision to mid
            cachedDefaultFolderId = folderId
        }
    }

    fun dropStale(currentRevision: Long) {
        synchronized(lock) {
            if (cachedKey?.first != currentRevision) {
                cachedKey = null
                cachedDefaultFolderId = null
            }
            val iterator = pending.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().key.revision != currentRevision) iterator.remove()
            }
        }
    }

    fun hasPendingFor(revision: Long): Boolean = synchronized(lock) {
        pending.keys.any { it.revision == revision }
    }

    fun record(
        revision: Long,
        bvid: String,
        song: Song,
        folderStates: Map<Long, Boolean>,
        mirror: (Song, Boolean) -> Unit,
        defaultFolderId: Long?,
    ) {
        if (folderStates.isEmpty()) return
        if (defaultFolderId == null) {
            synchronized(lock) {
                folderStates.forEach { (folderId, selected) ->
                    if (folderId > 0L) {
                        val key = Key(revision, bvid, folderId)
                        pending.remove(key)
                        pending[key] = Entry(song, selected, mirror)
                    }
                }
            }
            return
        }
        val defaultChange = folderStates[defaultFolderId]
        val replay = synchronized(lock) {
            if (defaultChange != null) {
                pending.remove(Key(revision, bvid, defaultFolderId))
            }
            drainForFlushLocked(revision, defaultFolderId)
        }
        replay.forEach { entry -> entry.mirror(entry.song, entry.selected) }
        if (defaultChange != null) {
            mirror(song, defaultChange)
        }
    }

    fun flush(revision: Long, defaultFolderId: Long) {
        val replay = synchronized(lock) { drainForFlushLocked(revision, defaultFolderId) }
        replay.forEach { entry -> entry.mirror(entry.song, entry.selected) }
    }

    private fun drainForFlushLocked(revision: Long, defaultFolderId: Long): List<Entry> {
        val replay = mutableListOf<Entry>()
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val (key, entry) = iterator.next()
            if (key.revision == revision) {
                if (key.folderId == defaultFolderId) replay += entry
                iterator.remove()
            }
        }
        return replay
    }
}
