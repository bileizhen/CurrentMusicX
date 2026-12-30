package io.github.currencortex.music.feature.library

import io.github.currencortex.music.data.song.Song

/**
 * Holds the last fetched remote recent-playback list scoped to a specific account owner so
 * switching accounts clears stale cloud items and never mixes or falls back across owners.
 */
internal class RecentPlaybackFeed {
    var remote: List<Song> = emptyList()
        private set
    var loadedOwner: String? = null
        private set

    fun reset() {
        remote = emptyList()
        loadedOwner = null
    }

    fun fallbackRemote(owner: String): List<Song> =
        if (loadedOwner == owner) remote else emptyList()

    fun commit(owner: String, local: List<Song>, fetchedRemote: List<Song>): List<Song> {
        loadedOwner = owner
        remote = fetchedRemote
        return merge(local, remote)
    }

    fun mergeIfCurrent(owner: String, local: List<Song>): List<Song>? {
        if (loadedOwner != owner) return null
        return merge(local, remote)
    }

    companion object {
        fun merge(local: List<Song>, remote: List<Song>): List<Song> =
            (local + remote).distinctBy { it.id to it.externalIds.bilibiliCid?.takeIf(String::isNotBlank) }
    }
}
