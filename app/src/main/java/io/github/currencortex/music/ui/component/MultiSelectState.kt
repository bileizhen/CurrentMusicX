// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.state.ToggleableState
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import java.util.Locale

/**
 * Canonical track identity ignoring per-playlist entry IDs (such as KuGou `fileId`) and row
 * occurrences, used to deduplicate track-level operations like favorite, download, or adding to a
 * playlist.
 */
fun songTrackDedupeKey(song: Song): String = buildString {
    append(song.musicSource.name)
    if (song.neteaseCloud) append(":cloud")
    if (song.video) append(":video")
    append(':')
    when (song.musicSource) {
        MusicSource.EMBY -> {
            val identity = song.emby?.identity?.trim().orEmpty()
            val trackId = song.emby?.id?.trim()?.takeIf(String::isNotBlank)
            append("emby:")
            append(identity.length).append(':').append(identity).append(':')
            if (trackId != null) append("track:").append(trackId) else append("id:").append(song.id)
        }
        MusicSource.NAVIDROME -> {
            val identity = song.navidrome?.identity?.trim().orEmpty()
            val trackId = song.navidrome?.id?.trim()?.takeIf(String::isNotBlank)
            append("navidrome:")
            append(identity.length).append(':').append(identity).append(':')
            if (trackId != null) append("track:").append(trackId) else append("id:").append(song.id)
        }
        MusicSource.QISHUI -> {
            val trackId = song.qishui?.id?.trim()?.takeIf(String::isNotBlank)
                ?: song.externalIds.qishuiId?.trim()?.takeIf(String::isNotBlank)
            if (trackId != null) append("qishui:").append(trackId) else append("id:").append(song.id)
        }
        MusicSource.LOCAL -> {
            val uri = song.localUri.trim().takeIf(String::isNotBlank)
            if (uri != null) append("local:").append(uri) else append("id:").append(song.id)
        }
        MusicSource.KUGOU -> {
            val hash = song.kugou?.hash?.trim()?.takeIf(String::isNotBlank)?.uppercase(Locale.ROOT)
                ?: song.externalIds.kugouId?.trim()?.takeIf(String::isNotBlank)?.uppercase(Locale.ROOT)
            val mvHash = if (song.video) {
                song.kugou?.mvHash?.trim()?.takeIf(String::isNotBlank)?.uppercase(Locale.ROOT)
            } else {
                null
            }
            val albumAudioId = song.kugou?.albumAudioId?.takeIf { it > 0L }
            val audioId = song.kugou?.audioId?.takeIf { it > 0L }
            when {
                hash != null -> append("kugou:hash:").append(hash)
                mvHash != null -> append("kugou:mv:").append(mvHash)
                albumAudioId != null -> append("kugou:aaid:").append(albumAudioId)
                audioId != null -> append("kugou:aid:").append(audioId)
                else -> append("id:").append(song.id)
            }
        }
        MusicSource.QQ_MUSIC -> {
            val mid = song.qqMusic?.mid?.trim()?.takeIf(String::isNotBlank)
                ?: song.externalIds.qqMusicId?.trim()?.takeIf(String::isNotBlank)
            val songId = song.qqMusic?.songId?.takeIf { it > 0L }
            val mvVid = if (song.video) {
                song.qqMusic?.mvVid?.trim()?.takeIf(String::isNotBlank)
            } else {
                null
            }
            when {
                mid != null -> append("qq:mid:").append(mid)
                songId != null -> append("qq:songId:").append(songId)
                mvVid != null -> append("qq:mv:").append(mvVid)
                else -> append("id:").append(song.id)
            }
        }
        MusicSource.BILIBILI -> {
            val bvid = song.externalIds.bilibiliBvid?.trim()?.takeIf(String::isNotBlank)
            val cid = song.externalIds.bilibiliCid?.trim()?.takeIf(String::isNotBlank)
            if (bvid != null) {
                append("bili:").append(bvid.length).append(':').append(bvid)
            } else {
                append("id:").append(song.id)
            }
            if (cid != null) {
                append(":cid:").append(cid)
            }
        }
        MusicSource.NETEASE -> {
            val neteaseId = song.id.takeIf { it != 0L }?.toString()
                ?: song.externalIds.neteaseId?.trim()?.takeIf(String::isNotBlank)
            if (neteaseId != null) append("id:").append(neteaseId) else append("id:").append(song.id)
        }
        MusicSource.APPLE_MUSIC -> {
            val appleId = song.externalIds.appleMusicId?.trim()?.takeIf(String::isNotBlank)
            if (appleId != null) append("apple:").append(appleId) else append("id:").append(song.id)
        }
        MusicSource.SPOTIFY -> {
            val spotifyId = song.externalIds.spotifyId?.trim()?.takeIf(String::isNotBlank)
            if (spotifyId != null) append("spotify:").append(spotifyId) else append("id:").append(song.id)
        }
        MusicSource.SERVICE -> {
            append("id:").append(song.id)
        }
    }
}

/**
 * Canonical selection identity distinguishing per-playlist entries (including KuGou `fileId`),
 * Qishui IDs, Emby/Navidrome `(serverIdentity, trackId)` pairs, local URIs, NetEase cloud flag,
 * video flag, and song ID.
 */
fun songSelectionIdentity(song: Song): String {
    val base = songTrackDedupeKey(song)
    val kugouFileId = if (song.musicSource == MusicSource.KUGOU) song.kugou?.fileId ?: 0 else 0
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
