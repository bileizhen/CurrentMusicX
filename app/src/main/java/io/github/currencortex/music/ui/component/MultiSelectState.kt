// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.state.ToggleableState
import io.github.currencortex.music.data.song.Song

/**
 * Canonical track identity ignoring per-playlist entry IDs (such as KuGou `fileId`) and row
 * occurrences, used to deduplicate track-level operations like favorite, download, or adding to a
 * playlist.
 */
fun songTrackDedupeKey(song: Song): String = buildString {
    append(song.musicSource.name)
    append(':')
    when {
        !song.qishui?.id.isNullOrBlank() -> append("qishui:").append(song.qishui.id)
        !song.privateIdentity.isNullOrBlank() -> append("private:").append(song.privateIdentity)
        song.localUri.isNotBlank() -> append("local:").append(song.localUri)
        !song.kugou?.hash.isNullOrBlank() -> append("kugou:").append(song.kugou.hash)
        !song.qqMusic?.mid.isNullOrBlank() -> append("qq:").append(song.qqMusic.mid)
        !song.externalIds.bilibiliBvid.isNullOrBlank() -> {
            append("bili:").append(song.externalIds.bilibiliBvid)
            song.externalIds.bilibiliCid?.takeIf(String::isNotBlank)?.let { cid ->
                append(':').append(cid)
            }
        }
        else -> append("id:").append(song.id)
    }
    if (song.neteaseCloud) append(":cloud")
    if (song.video) append(":video")
}

/**
 * Canonical selection identity distinguishing per-playlist entries (including KuGou `fileId`),
 * Qishui IDs, private library identities, local URIs, NetEase cloud flag, video flag, and song ID.
 */
fun songSelectionIdentity(song: Song): String {
    val base = songTrackDedupeKey(song)
    val kugouFileId = song.kugou?.fileId ?: 0
    return if (kugouFileId != 0) "$base:file:$kugouFileId" else base
}

/**
 * Occurrence-aware row keys (`"${songSelectionIdentity(song)}#$occurrence"`) so duplicate tracks
 * in the same playlist can be selected and removed independently.
 */
fun buildSongSelectionKeys(songs: List<Song>): List<String> {
    val seen = HashMap<String, Int>(songs.size)
    return songs.map { song ->
        val identity = songSelectionIdentity(song)
        val occurrence = seen[identity] ?: 0
        seen[identity] = occurrence + 1
        "$identity#$occurrence"
    }
}

/** Preserves selection order while deduplicating by [songTrackDedupeKey]. */
fun distinctSelectedTracks(songs: List<Song>): List<Song> {
    val seen = HashSet<String>(songs.size)
    return songs.filter { seen.add(songTrackDedupeKey(it)) }
}

/** Shared multi-select state holder for song-list and playlist screens. */
@Stable
class MultiSelectState {
    var active: Boolean by mutableStateOf(false)
        private set

    var selectedKeys: Set<String> by mutableStateOf(emptySet())
        private set

    val selectedCount: Int
        get() = selectedKeys.size

    var busy: Boolean by mutableStateOf(false)
        private set

    var busyMessage: String? by mutableStateOf(null)
        private set

    fun enter(initialKey: String? = null) {
        if (busy) return
        if (!active) {
            selectedKeys = if (initialKey != null) linkedSetOf(initialKey) else emptySet()
            active = true
        } else if (initialKey != null) {
            selectedKeys = selectedKeys + initialKey
        }
    }

    fun toggle(key: String) {
        if (busy) return
        selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
    }

    fun selectAll(keys: Collection<String>) {
        if (busy || keys.isEmpty()) return
        selectedKeys = selectedKeys + keys
    }

    fun clearSelection() {
        if (busy) return
        if (selectedKeys.isNotEmpty()) selectedKeys = emptySet()
    }

    fun toggleSelectAll(selectableKeys: Collection<String>) {
        if (busy || selectableKeys.isEmpty()) return
        selectedKeys = if (allSelected(selectableKeys)) {
            selectedKeys - selectableKeys.toSet()
        } else {
            selectedKeys + selectableKeys
        }
    }

    fun exit() {
        active = false
        selectedKeys = emptySet()
        busy = false
        busyMessage = null
    }

    fun retain(availableKeys: Set<String>) {
        val retained = selectedKeys.intersect(availableKeys)
        if (retained.size != selectedKeys.size) {
            selectedKeys = retained
        }
    }

    fun setBusy(busy: Boolean, message: String? = null) {
        this.busy = busy
        this.busyMessage = if (busy) message else null
    }

    fun isSelected(key: String): Boolean = key in selectedKeys

    fun allSelected(selectableKeys: Collection<String>): Boolean =
        selectableKeys.isNotEmpty() && selectableKeys.all { it in selectedKeys }

    fun selectAllToggleState(selectableKeys: Collection<String>): ToggleableState {
        val unique = selectableKeys.toSet()
        if (unique.isEmpty()) return ToggleableState.Off
        val matched = unique.count { it in selectedKeys }
        return when (matched) {
            0 -> ToggleableState.Off
            unique.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    }

    fun selectedSongs(
        songs: List<Song>,
        rowKeys: List<String> = buildSongSelectionKeys(songs),
    ): List<Song> = selectedEntries(songs, rowKeys).map { it.value }

    fun selectedEntries(
        songs: List<Song>,
        rowKeys: List<String> = buildSongSelectionKeys(songs),
    ): List<IndexedValue<Song>> {
        val limit = minOf(songs.size, rowKeys.size)
        val result = ArrayList<IndexedValue<Song>>(selectedKeys.size.coerceAtMost(limit))
        for (index in 0 until limit) {
            if (rowKeys[index] in selectedKeys) {
                result.add(IndexedValue(index, songs[index]))
            }
        }
        return result
    }

    /**
     * Maps selected rows to `(trackId, occurrenceIndexWithinThatId)` pairs against [songs],
     * enabling position-accurate batch removal (e.g. Navidrome playlist `songIndexToRemove`).
     */
    fun selectedOccurrenceTargets(
        songs: List<Song>,
        rowKeys: List<String> = buildSongSelectionKeys(songs),
        idSelector: (Song) -> String?,
    ): List<Pair<String, Int>> {
        val limit = minOf(songs.size, rowKeys.size)
        val seenById = HashMap<String, Int>(limit)
        val targets = ArrayList<Pair<String, Int>>(selectedKeys.size.coerceAtMost(limit))
        for (index in 0 until limit) {
            val id = idSelector(songs[index])?.takeIf(String::isNotBlank) ?: continue
            val occurrence = seenById[id] ?: 0
            seenById[id] = occurrence + 1
            if (rowKeys[index] in selectedKeys) {
                targets.add(id to occurrence)
            }
        }
        return targets
    }
}

@Composable
fun rememberMultiSelectState(vararg keys: Any?): MultiSelectState =
    remember(*keys) { MultiSelectState() }
