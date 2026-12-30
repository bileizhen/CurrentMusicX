package io.github.currencortex.music.data.library

import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

internal fun aggregateFavoriteOrigin(provider: String, directNetease: Boolean): String =
    if (provider == "netease" && !directNetease) "server" else "direct"

/**
 * Session-pinned queue for mirroring individual platform favorite changes into CurrentMusic's
 * built-in aggregate favorites playlist.
 *
 * - Only the latest intent per `(projectSession, provider, trackId)` is retained.
 * - Failed mirrors (e.g. transient network/5xx on an un-favorite) remain queued for retry on the
 *   next [flushPending] call, and [hasPendingRemoval] prevents `mode="merge"` backfills from
 *   resurrecting them.
 * - Intents whose initiating [RequestSession] no longer matches [currentSession] are discarded.
 */
internal class AggregateFavoriteMirrorQueue(
    private val scope: CoroutineScope,
    private val mutex: Mutex,
    private val currentSession: () -> RequestSession?,
    private val push: suspend (Song, Boolean, String, RequestSession) -> Boolean,
    private val onFailure: (provider: String, kind: ErrorKind, retry: Boolean) -> Unit = { _, _, _ -> },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class Key(val session: RequestSession, val provider: String, val trackId: String)
    private class Intent(val song: Song, val selected: Boolean, val origin: String)

    private val pending = ConcurrentHashMap<Key, Intent>()

    fun enqueue(expected: RequestSession, song: Song, selected: Boolean, directNetease: Boolean) {
        if (currentSession() != expected) return
        val normalized = normalizeAggregateFavoriteSong(song)
        val provider = normalized.musicSource.aggregateProviderKey ?: return
        val trackId = aggregateTrackId(normalized) ?: return
        val key = Key(expected, provider, trackId)
        val intent = Intent(normalized, selected, aggregateFavoriteOrigin(provider, directNetease))
        pending[key] = intent
        scope.launch(dispatcher) {
            mutex.withLock {
                if (pending[key] !== intent) return@withLock
                if (currentSession() != expected) {
                    pending.remove(key, intent)
                    return@withLock
                }
                when (val result = appResult { push(intent.song, intent.selected, intent.origin, expected) }) {
                    is AppResult.Success -> pending.remove(key, intent)
                    is AppResult.Failure -> {
                        if (currentSession() != expected) pending.remove(key, intent)
                        else onFailure(provider, result.kind, false)
                    }
                }
            }
        }
    }

    fun dropStale(current: RequestSession?) {
        pending.keys.removeAll { it.session != current }
    }

    fun hasPendingRemoval(expected: RequestSession, provider: String, song: Song): Boolean {
        val trackId = aggregateTrackId(normalizeAggregateFavoriteSong(song)) ?: return false
        return pending[Key(expected, provider, trackId)]?.selected == false
    }

    /**
     * Caller must hold [mutex]. Retries all pending intents belonging to [expected], updating
     * [flushedRemovals] with `(provider, trackId)` pairs of flushed removal intents (and removing
     * entries superseded by a flushed addition) so an in-progress `mode="merge"` backfill cannot
     * re-add removed tracks from an earlier snapshot.
     */
    suspend fun flushPendingLocked(
        expected: RequestSession,
        flushedRemovals: MutableSet<Pair<String, String>> = mutableSetOf(),
    ): Set<Pair<String, String>> {
        dropStale(expected)
        val snapshot = pending.entries.filter { it.key.session == expected }
        for ((key, intent) in snapshot) {
            if (currentSession() != expected) {
                dropStale(null)
                return flushedRemovals
            }
            if (pending[key] !== intent) continue
            when (val result = appResult { push(intent.song, intent.selected, intent.origin, expected) }) {
                is AppResult.Success -> {
                    pending.remove(key, intent)
                    if (intent.selected) flushedRemovals.remove(key.provider to key.trackId)
                    else flushedRemovals.add(key.provider to key.trackId)
                }
                is AppResult.Failure -> {
                    if (currentSession() != expected) {
                        dropStale(null)
                        return flushedRemovals
                    }
                    onFailure(key.provider, result.kind, true)
                }
            }
        }
        return flushedRemovals
    }
}
