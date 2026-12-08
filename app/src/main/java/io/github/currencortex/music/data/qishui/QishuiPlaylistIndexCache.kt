package io.github.currencortex.music.data.qishui

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Reuses a complete account playlist index between home, picker, and paged index reads. */
internal class QishuiPlaylistIndexCache(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = 60_000,
) {
    private val lock = Mutex()
    private var generation = 0L
    private var cachedRevision: Long? = null
    private var cachedEntries: List<QishuiCatalogEntry>? = null
    private var cachedAtMs = 0L

    fun invalidate() {
        synchronized(this) {
            generation++
            cachedRevision = null
            cachedEntries = null
            cachedAtMs = 0L
        }
    }

    suspend fun get(
        revision: Long,
        load: suspend () -> List<QishuiCatalogEntry>,
        fresh: Boolean = false,
    ): List<QishuiCatalogEntry> {
        if (fresh) invalidate()
        return lock.withLock {
        while (true) {
            val requestGeneration = synchronized(this) {
                cachedEntries?.takeIf {
                    cachedRevision == revision && nowMs() - cachedAtMs in 0 until ttlMs
                }?.let { return@withLock it }
                generation
            }
            val entries = load()
            val accepted = synchronized(this) {
                if (generation != requestGeneration) false
                else {
                    cachedRevision = revision
                    cachedEntries = entries
                    cachedAtMs = nowMs()
                    true
                }
            }
            if (accepted) return@withLock entries
        }
        @Suppress("UNREACHABLE_CODE") emptyList()
        }
    }
}
