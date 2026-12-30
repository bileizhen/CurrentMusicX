package io.github.currencortex.music.feature.lyrics.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Share anonymous catalogue results across automatic matching, the picker and its source tabs.
 * The caller owns the network request. A cancelled owner releases the key for surviving waiters.
 * No lyrics, failed lookups or empty results are retained. */
internal class LyricsSearchCache(private val now: () -> Long = System::nanoTime) {
    private data class Key(val source: LyricsMatchSource, val query: String, val session: Any?)
    private data class Entry(val time: Long, val hits: List<LyricsCandidate>)
    private val recent = LinkedHashMap<Key, Entry>(24, .75f, true)
    private val pending = mutableMapOf<Key, CompletableDeferred<List<LyricsCandidate>>>()

    // Match the providers' wire queries: Kugou uses title, the others use title + artist.
    // Folia also appends album evidence while the manual picker starts with a shorter query.
    private val separator = Regex("""\s+-\s+""")
    private fun keyword(source: LyricsMatchSource, query: String): String {
        val parts = query.split(separator, limit = 3)
        return when (source) {
            LyricsMatchSource.KUGOU -> parts.first()
            LyricsMatchSource.AMLL -> query // Its unstructured fallback can send the full text.
            else -> parts.take(2).joinToString(" - ")
        }
    }

    suspend fun search(source: LyricsMatchSource, query: String, session: () -> Any?,
        fetch: suspend () -> List<LyricsCandidate>): List<LyricsCandidate> {
        val key = Key(source, keyword(source, query), session())
        while (true) {
            currentCoroutineContext().ensureActive()
            if (key.session != session()) throw LyricsMatchException("搜索账号已切换，请重试")
            val own = CompletableDeferred<List<LyricsCandidate>>()
            val task = synchronized(this) {
                recent[key]?.takeIf { now() - it.time < 45_000_000_000L }?.let { return it.hits }
                pending.getOrPut(key) { own }
            }
            if (task !== own) {
                try {
                    return task.await()
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            try {
                val hits = fetch()
                currentCoroutineContext().ensureActive()
                if (key.session != session()) throw LyricsMatchException("搜索账号已切换，请重试")
                synchronized(this) {
                    pending.remove(key)
                    if (hits.isNotEmpty()) {
                        recent[key] = Entry(now(), hits)
                        if (recent.size > 24) recent.remove(recent.keys.first())
                    }
                }
                task.complete(hits)
                return hits
            } catch (error: Throwable) {
                synchronized(this) { pending.remove(key) }
                task.completeExceptionally(error)
                throw error
            }
        }
    }
}
