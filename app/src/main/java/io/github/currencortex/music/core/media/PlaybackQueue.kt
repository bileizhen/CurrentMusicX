package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random

@Serializable enum class PlaybackMode(val label: String) { LIST("列表循环"), ONE("单曲循环"), SHUFFLE("随机播放"), HEART("心动模式") }
@Serializable data class QueueSnapshot(val songs: List<Song> = emptyList(), val index: Int = -1,
    val positionMs: Long = 0, val mode: PlaybackMode = PlaybackMode.LIST, val quality: AudioQuality = AudioQuality.AUTO,
    val shuffleHistory: List<Int> = emptyList(), val shuffleHistoryIndex: Int = -1,
    val heartPlaylistId: Long = 0, val radioSession: String? = null, val completeCacheOnly: Boolean = false) {
    val current get() = songs.getOrNull(index)
}
class PlaybackQueue {
    val state = MutableStateFlow(QueueSnapshot())
    private data class NextChoice(val songs: List<Song>, val index: Int, val history: List<Int>, val historyIndex: Int, val target: Int)
    private var plannedShuffle: NextChoice? = null
    private fun QueueSnapshot.hasHistory() = shuffleHistoryIndex in shuffleHistory.indices &&
        shuffleHistory[shuffleHistoryIndex] == index && shuffleHistory.all { it in songs.indices }
    private fun resetHistory(s: QueueSnapshot): QueueSnapshot {
        plannedShuffle = null
        return s.copy(shuffleHistory = emptyList(), shuffleHistoryIndex = -1)
    }
    private fun nextIndex(s: QueueSnapshot, automatic: Boolean, random: Random): Int = when {
        s.songs.isEmpty() || s.radioSession != null && s.index == s.songs.lastIndex -> -1
        automatic && s.mode == PlaybackMode.ONE -> s.index
        s.mode == PlaybackMode.SHUFFLE && s.songs.size > 1 -> {
            if (s.hasHistory() && s.shuffleHistoryIndex < s.shuffleHistory.lastIndex)
                s.shuffleHistory[s.shuffleHistoryIndex + 1]
            else plannedShuffle?.takeIf { it.songs == s.songs && it.index == s.index &&
                it.history == s.shuffleHistory && it.historyIndex == s.shuffleHistoryIndex }?.target
                ?: ((s.index + random.nextInt(1, s.songs.size)) % s.songs.size).also {
                    plannedShuffle = NextChoice(s.songs, s.index, s.shuffleHistory, s.shuffleHistoryIndex, it)
                }
        }
        else -> (s.index + 1) % s.songs.size
    }
    /** Planning must use the same shuffle choice as the eventual transport command. */
    fun previewNext(random: Random = Random.Default): Song? {
        val s = state.value
        return s.songs.getOrNull(nextIndex(s, automatic = true, random = random))?.takeIf { !it.samePlaybackTrack(s.current) && !it.video }
    }
    fun replace(songs: List<Song>, index: Int, completeCacheOnly: Boolean = false) {
        state.value = resetHistory(state.value.copy(songs = songs.toList(), index = if (songs.isEmpty()) -1 else index.coerceIn(songs.indices), positionMs = 0,
            mode = if (completeCacheOnly || state.value.mode == PlaybackMode.HEART) PlaybackMode.LIST else state.value.mode,
            heartPlaylistId = 0, radioSession = null, completeCacheOnly = completeCacheOnly))
    }
    /** Drop tracks persisted by the removed external-service feature before they reach playback or song actions. */
    private fun QueueSnapshot.withoutRemovedServiceTracks(): QueueSnapshot {
        if (songs.none { it.musicSource == MusicSource.SERVICE }) return this
        val kept = songs.indices.filter { songs[it].musicSource != MusicSource.SERVICE }
        if (kept.isEmpty()) return copy(songs = emptyList(), index = -1, positionMs = 0,
            shuffleHistory = emptyList(), shuffleHistoryIndex = -1)
        val current = songs.getOrNull(index)
        val currentKept = current != null && current.musicSource != MusicSource.SERVICE
        val nearest = kept.firstOrNull { it >= index } ?: kept.last()
        val remapped = if (currentKept) kept.indexOf(index) else kept.indexOf(nearest)
        return copy(songs = kept.map { songs[it] }, index = remapped,
            positionMs = if (currentKept) positionMs else 0,
            shuffleHistory = emptyList(), shuffleHistoryIndex = -1)
    }
    fun restore(value: QueueSnapshot) {
        plannedShuffle = null
        val clean = value.withoutRemovedServiceTracks()
        val restored = clean.copy(index = if (clean.songs.isEmpty()) -1 else clean.index.coerceIn(clean.songs.indices), positionMs = clean.positionMs.coerceAtLeast(0), radioSession = null,
            // A killed process cannot resume an unfinished optimistic recommendation request.
            mode = if (clean.mode == PlaybackMode.HEART && clean.heartPlaylistId <= 0) PlaybackMode.LIST else clean.mode)
        state.value = if (restored.mode == PlaybackMode.SHUFFLE && restored.hasHistory()) restored else resetHistory(restored)
    }
    fun next(automatic: Boolean = false, random: Random = Random.Default): Boolean {
        val s = state.value
        if (s.songs.isEmpty()) return false
        val next = nextIndex(s, automatic, random)
        if (next < 0) return false
        return advance(s, next)
    }
    private fun advance(s: QueueSnapshot, next: Int): Boolean {
        plannedShuffle = null
        state.value = if (s.mode == PlaybackMode.SHUFFLE && s.songs.size > 1) {
            val history = if (s.hasHistory()) s.shuffleHistory else listOf(s.index)
            val cursor = if (s.hasHistory()) s.shuffleHistoryIndex else 0
            if (cursor < history.lastIndex) s.copy(index = next, positionMs = 0, shuffleHistoryIndex = cursor + 1)
            else {
                val extended = (history + next).takeLast(1000)
                s.copy(index = next, positionMs = 0, shuffleHistory = extended, shuffleHistoryIndex = extended.lastIndex)
            }
        } else resetHistory(s.copy(index = next, positionMs = 0))
        return true
    }
    /** Moves like [next] while excluding rejected tracks. Leaves the queue in place if none can play. */
    fun nextSkipping(skip: (Song) -> Boolean, automatic: Boolean = false, random: Random = Random.Default): Boolean {
        val s = state.value
        val next = nextIndex(s, automatic, random)
        if (next < 0) return false
        if (!skip(s.songs[next])) return advance(s, next)
        val shuffled = s.mode == PlaybackMode.SHUFFLE && s.songs.size > 1
        // Replayed shuffle order is walked like a list.
        if (shuffled && s.hasHistory()) for (step in 1..s.shuffleHistory.lastIndex - s.shuffleHistoryIndex) {
            val index = s.shuffleHistory[s.shuffleHistoryIndex + step]
            if (!skip(s.songs[index])) {
                plannedShuffle = null
                state.value = s.copy(index = index, positionMs = 0, shuffleHistoryIndex = s.shuffleHistoryIndex + step)
                return true
            }
        }
        if (shuffled) {
            // A fresh draw must not fall back on the track that was just left.
            val candidates = s.songs.indices.filter { it != s.index && !skip(s.songs[it]) }
            if (candidates.isNotEmpty()) {
                // Whatever was replayed is replaced from here on, so the order stays a consistent path.
                val base = if (s.hasHistory()) s.copy(shuffleHistory = s.shuffleHistory.take(s.shuffleHistoryIndex + 1)) else s
                return advance(base, candidates[random.nextInt(candidates.size)])
            }
        } else for (step in 1 until s.songs.size) {
            var forward = s.index + step
            // A radio queue ends at its last recommendation instead of wrapping.
            if (forward > s.songs.lastIndex) { if (s.radioSession != null) break; forward -= s.songs.size }
            if (!skip(s.songs[forward])) return advance(s, forward)
        }
        if (!automatic || s.radioSession != null || s.current?.let(skip) != false) return false
        state.value = s.copy(positionMs = 0)
        return true
    }
    /** Moves back past rejected tracks, or restarts the current one if it is eligible. */
    fun previousSkipping(skip: (Song) -> Boolean): Boolean {
        val s = state.value
        val current = s.current ?: return false
        // Shuffle only knows the order it already played, which may be longer than the queue.
        val steps = if (s.mode == PlaybackMode.SHUFFLE) {
            if (s.hasHistory()) s.shuffleHistoryIndex else 0
        } else s.songs.lastIndex
        for (step in 1..steps) {
            val index = if (s.mode == PlaybackMode.SHUFFLE) {
                s.shuffleHistory.getOrNull(s.shuffleHistoryIndex - step) ?: break
            } else {
                var target = s.index - step
                if (target < 0) { if (s.radioSession != null) break; target += s.songs.size }
                target
            }
            if (!skip(s.songs[index])) {
                plannedShuffle = null
                state.value = if (s.mode == PlaybackMode.SHUFFLE) s.copy(index = index, positionMs = 0,
                    shuffleHistoryIndex = s.shuffleHistoryIndex - step)
                else resetHistory(s.copy(index = index, positionMs = 0))
                return true
            }
        }
        if (skip(current)) return false
        state.value = s.copy(positionMs = 0)
        return true
    }
    fun previous() {
        val s = state.value
        if (s.songs.isEmpty()) return
        if (s.radioSession != null && s.index <= 0) { state.value = s.copy(positionMs = 0); return }
        plannedShuffle = null
        state.value = if (s.mode == PlaybackMode.SHUFFLE) {
            if (s.hasHistory()) {
                val cursor = (s.shuffleHistoryIndex - 1).coerceAtLeast(0)
                s.copy(index = s.shuffleHistory[cursor], positionMs = 0, shuffleHistoryIndex = cursor)
            } else s.copy(positionMs = 0, shuffleHistory = listOf(s.index), shuffleHistoryIndex = 0)
        } else resetHistory(s.copy(index = (s.index - 1 + s.songs.size) % s.songs.size, positionMs = 0))
    }
    fun select(index: Int) { if (index in state.value.songs.indices) state.value = resetHistory(state.value.copy(index = index, positionMs = 0)) }
    internal fun previewPlaySong(song: Song): Song =
        state.value.songs.firstOrNull { sameTrack(it, song) }?.let { mergeTrackPolicy(it, song) } ?: song

    /** A search selection keeps the current queue and reuses a track already in it. */
    fun playSong(song: Song) {
        val current = state.value
        val existing = current.songs.indexOfFirst { sameTrack(it, song) }
        val index = if (existing >= 0) existing else (current.index + 1).coerceIn(0, current.songs.size)
        val songs = if (existing >= 0) {
            val updated = mergeTrackPolicy(current.songs[existing], song)
            if (updated === current.songs[existing]) current.songs
            else current.songs.toMutableList().apply { set(existing, updated) }
        } else current.songs.toMutableList().apply { add(index, song) }
        state.value = resetHistory(current.copy(songs = songs, index = index, positionMs = 0, radioSession = null, completeCacheOnly = false))
    }
    private fun mergeTrackPolicy(existing: Song, incoming: Song): Song =
        if (incoming.directPlaybackOnly && !existing.directPlaybackOnly) {
            existing.copy(directPlaybackOnly = true)
        } else existing
    private fun sameTrack(first: Song, second: Song) = first.samePlaybackTrack(second)
    fun setMode(mode: PlaybackMode) {
        if (state.value.mode != mode) state.value = resetHistory(state.value.copy(mode = mode, heartPlaylistId = 0, radioSession = null))
    }
    fun startHeart(songs: List<Song>, playlistId: Long, positionMs: Long) {
        val current = state.value.current ?: return
        require(playlistId > 0)
        state.value = resetHistory(state.value.copy(songs = (listOf(current) + songs).distinctBy { it.id },
            index = 0, positionMs = positionMs.coerceAtLeast(0), mode = PlaybackMode.HEART, heartPlaylistId = playlistId, radioSession = null, completeCacheOnly = false))
    }
    fun appendHeart(songs: List<Song>, playlistId: Long) {
        val s = state.value
        if (s.mode != PlaybackMode.HEART || s.heartPlaylistId != playlistId) return
        val existing = s.songs.map { it.id }.toSet()
        val additions = songs.distinctBy { it.id }.filter { it.id !in existing }
        if (additions.isNotEmpty()) state.value = s.copy(songs = s.songs + additions)
    }
    /** Returns true when the queue changes. Play next keeps a single copy of the requested track. */
    fun add(song: Song, next: Boolean = false): Boolean = addAll(listOf(song), next)
    /**
     * Atomically inserts or appends [songs] in their exact given order.
     * When [next] is true, inserts `[s1, s2, ...]` immediately after the current track without
     * reversing order, keeping a single copy of each requested track. Shuffle plays them next too.
     */
    fun addAll(songs: List<Song>, next: Boolean = false): Boolean {
        if (songs.isEmpty()) return false
        val s = state.value
        // A song from outside the cached playlist, or upgraded to direct-only routing, may need the network.
        val completeCacheOnly = s.completeCacheOnly && songs.all { incoming ->
            s.songs.any { existing ->
                sameTrack(existing, incoming) && (!incoming.directPlaybackOnly || existing.directPlaybackOnly)
            }
        }
        if (!next) {
            // Existing indices are unchanged, so tracks already queued to play next stay next.
            plannedShuffle = null
            state.value = s.copy(
                songs = s.songs + songs,
                index = s.index.coerceAtLeast(0),
                completeCacheOnly = completeCacheOnly,
            )
            return true
        }

        val ordered = ArrayList<Song>(songs.size)
        for (incoming in songs) {
            val dup = ordered.indexOfFirst { sameTrack(it, incoming) }
            if (dup < 0) ordered.add(incoming)
            else ordered[dup] = mergeTrackPolicy(ordered[dup], incoming)
        }
        val remaining = ArrayList<Song>(s.songs.size + ordered.size)
        val keptIndex = IntArray(s.songs.size) { -1 }
        val requestOf = IntArray(s.songs.size) { -1 }
        val preserved = HashMap<Int, Song>(ordered.size)
        var currentIndex = -1
        for ((index, entry) in s.songs.withIndex()) {
            if (index == s.index) {
                currentIndex = remaining.size
                keptIndex[index] = remaining.size
                remaining.add(entry)
                continue
            }
            val match = ordered.indexOfFirst { sameTrack(entry, it) }
            if (match >= 0) {
                requestOf[index] = match
                preserved[match] = preserved[match]?.let { mergeTrackPolicy(it, entry) } ?: entry
            } else {
                keptIndex[index] = remaining.size
                remaining.add(entry)
            }
        }
        val current = s.current
        val toInsert = ArrayList<Song>(ordered.size)
        // Where the single remaining copy of each requested track ends up.
        val requestIndex = IntArray(ordered.size) { currentIndex }
        ordered.forEachIndexed { idx, incoming ->
            val chosen = preserved[idx]?.let { mergeTrackPolicy(it, incoming) } ?: incoming
            if (current != null && sameTrack(current, incoming)) {
                remaining[currentIndex] = mergeTrackPolicy(remaining[currentIndex], chosen)
            } else {
                requestIndex[idx] = currentIndex + 1 + toInsert.size
                toInsert.add(chosen)
            }
        }
        if (toInsert.isNotEmpty()) {
            remaining.addAll(currentIndex + 1, toInsert)
        }
        val nextIndex = currentIndex.coerceAtLeast(0)
        val updated = s.copy(songs = remaining, index = nextIndex, completeCacheOnly = completeCacheOnly)
        if (s.mode == PlaybackMode.SHUFFLE) {
            fun moved(index: Int) = keptIndex[index].let { if (it > currentIndex) it + toInsert.size else it }
            val inserted = (currentIndex + 1..currentIndex + toInsert.size).filter { it != nextIndex }
            val order = withUpcoming(s, updated, inserted,
                playedIndex = { if (requestOf[it] >= 0) requestIndex[requestOf[it]] else moved(it) }, upcomingIndex = ::moved)
            if (order == s) return false
            plannedShuffle = null
            state.value = order
            return true
        }
        if (nextIndex == s.index && remaining == s.songs && completeCacheOnly == s.completeCacheOnly) return false
        state.value = resetHistory(updated)
        return true
    }
    /**
     * Shuffle follows its recorded order before drawing, so requested tracks go right after the current one.
     * Tracks already played stay in the past order; only their upcoming repeats are dropped.
     */
    private fun withUpcoming(before: QueueSnapshot, after: QueueSnapshot, inserted: List<Int>,
        playedIndex: (Int) -> Int, upcomingIndex: (Int) -> Int): QueueSnapshot {
        val known = before.hasHistory()
        val played = if (known) before.shuffleHistory.take(before.shuffleHistoryIndex).map(playedIndex) else emptyList()
        val upcoming = if (known) before.shuffleHistory.drop(before.shuffleHistoryIndex + 1).map(upcomingIndex).filter { it >= 0 } else emptyList()
        if (!known && inserted.isEmpty()) return after.copy(shuffleHistory = emptyList(), shuffleHistoryIndex = -1)
        return after.copy(shuffleHistory = played + after.index + inserted + upcoming, shuffleHistoryIndex = played.size)
    }
    /** Move one occurrence without restarting playback or losing shuffle navigation history. */
    fun move(from: Int, to: Int, expectedSongs: List<Song>): Boolean {
        val s = state.value
        // A drag must not apply stale indices after another queue edit.
        if (s.songs !== expectedSongs || from !in s.songs.indices || to !in s.songs.indices || from == to) return false
        fun remap(index: Int): Int = when {
            index == from -> to
            from < to && index in (from + 1)..to -> index - 1
            from > to && index in to until from -> index + 1
            else -> index
        }
        plannedShuffle = null
        state.value = s.copy(
            songs = s.songs.toMutableList().apply { add(to, removeAt(from)) },
            index = remap(s.index),
            shuffleHistory = s.shuffleHistory.map(::remap),
        )
        return true
    }
    fun remove(index: Int): Boolean {
        val s = state.value
        if (index !in s.songs.indices) return false
        val songs = s.songs.toMutableList().apply { removeAt(index) }
        val changed = index == s.index
        state.value = resetHistory(s.copy(songs = songs, index = when {
            songs.isEmpty() -> -1; index < s.index -> s.index - 1; else -> s.index.coerceAtMost(songs.lastIndex)
        }, positionMs = if (changed) 0 else s.positionMs))
        return changed
    }
    fun startRadio(songs: List<Song>, session: String) {
        require(songs.isNotEmpty() && session.isNotBlank())
        state.value = resetHistory(state.value.copy(songs = songs.distinctBy { it.id }, index = 0,
            positionMs = 0, mode = PlaybackMode.LIST, heartPlaylistId = 0, radioSession = session, completeCacheOnly = false))
    }
    fun appendRadio(songs: List<Song>, session: String): Boolean {
        val current = state.value
        if (current.radioSession != session) return false
        val existing = current.songs.map { it.id }.toSet()
        val additions = songs.distinctBy { it.id }.filter { it.id !in existing }
        if (additions.isEmpty()) return false
        val trim = (current.index - 20).coerceAtLeast(0)
        state.value = current.copy(songs = current.songs.drop(trim) + additions, index = current.index - trim)
        return true
    }
    fun clear() { state.value = resetHistory(state.value.copy(songs = emptyList(), index = -1, positionMs = 0, radioSession = null, completeCacheOnly = false)) }
}
