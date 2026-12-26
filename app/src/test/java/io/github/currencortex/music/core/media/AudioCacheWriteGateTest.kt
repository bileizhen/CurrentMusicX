package io.github.currencortex.music.core.media

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.DefaultContentMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.NavigableSet
import java.util.TreeSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@androidx.annotation.OptIn(UnstableApi::class)
class AudioCacheWriteGateTest {

    /**
     * In-memory model of SimpleCache + CacheDataSink semantics:
     * - Data written while a sink is open sits in a pending buffer until close() commits it
     *   into [committedSpans] (mirroring CacheDataSink.closeCurrentOutputStream -> commitFile).
     * - [removeResource] deletes all currently committed spans for a key.
     */
    private class InMemorySpanStore {
        val committedSpans = mutableMapOf<String, MutableList<ByteArray>>()
        val metadata = mutableMapOf<String, ContentMetadata>()
        val lockedHoles = mutableSetOf<CacheSpan>()

        @Synchronized
        fun seedSpan(key: String, bytes: ByteArray) {
            committedSpans.getOrPut(key) { mutableListOf() }.add(bytes.copyOf())
        }

        @Synchronized
        fun commit(key: String, bytes: ByteArray) {
            if (bytes.isEmpty()) return
            committedSpans.getOrPut(key) { mutableListOf() }.add(bytes.copyOf())
        }

        @Synchronized
        fun removeResource(key: String) {
            committedSpans.remove(key)
            if (lockedHoles.none { it.key == key }) {
                metadata.remove(key)
            }
        }

        @Synchronized
        fun totalBytes(key: String): Int = committedSpans[key]?.sumOf { it.size } ?: 0

        @Synchronized
        fun hasKey(key: String): Boolean = key in committedSpans || key in metadata
    }

    private class RecordingDataSink(
        private val store: InMemorySpanStore,
        private val key: String,
        private val onWriteHook: (() -> Unit)? = null,
        private val onOpenHook: (() -> Unit)? = null,
    ) : DataSink {
        private var buffer: ByteArrayOutputStream? = null
        val openCount = AtomicInteger(0)
        val writeCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)

        fun openForTest() {
            openCount.incrementAndGet()
            buffer = ByteArrayOutputStream()
            onOpenHook?.invoke()
        }

        override fun open(dataSpec: DataSpec) {
            openForTest()
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            writeCount.incrementAndGet()
            onWriteHook?.invoke()
            checkNotNull(this.buffer) { "Delegate sink written while closed" }.write(buffer, offset, length)
        }

        override fun close() {
            closeCount.incrementAndGet()
            val pending = buffer ?: return
            buffer = null
            store.commit(key, pending.toByteArray())
        }
    }

    private class FakeCache(private val store: InMemorySpanStore) : Cache {
        val metadataMutationCount = AtomicInteger(0)
        val releaseHoleCount = AtomicInteger(0)
        val startReadWriteNonBlockingCount = AtomicInteger(0)

        override fun getUid(): Long = 1L
        override fun release() = Unit
        override fun addListener(key: String, listener: Cache.Listener): NavigableSet<CacheSpan> = TreeSet()
        override fun removeListener(key: String, listener: Cache.Listener) = Unit
        override fun getCachedSpans(key: String): NavigableSet<CacheSpan> = TreeSet()
        override fun getKeys(): Set<String> = synchronized(store) {
            (store.committedSpans.keys + store.metadata.keys).toSet()
        }
        override fun getCacheSpace(): Long = synchronized(store) {
            store.committedSpans.values.flatten().sumOf { it.size.toLong() }
        }

        override fun startReadWrite(key: String, position: Long, length: Long): CacheSpan {
            val hole = CacheSpan(key, position, length)
            synchronized(store) { store.lockedHoles.add(hole) }
            return hole
        }

        override fun startReadWriteNonBlocking(key: String, position: Long, length: Long): CacheSpan {
            startReadWriteNonBlockingCount.incrementAndGet()
            val hole = CacheSpan(key, position, length)
            synchronized(store) { store.lockedHoles.add(hole) }
            return hole
        }

        override fun startFile(key: String, position: Long, length: Long): File =
            throw UnsupportedOperationException()

        override fun commitFile(file: File, length: Long) =
            throw UnsupportedOperationException()

        override fun releaseHoleSpan(holeSpan: CacheSpan) {
            releaseHoleCount.incrementAndGet()
            synchronized(store) {
                store.lockedHoles.remove(holeSpan)
                if (store.committedSpans[holeSpan.key].isNullOrEmpty() &&
                    store.lockedHoles.none { it.key == holeSpan.key }
                ) {
                    store.metadata.remove(holeSpan.key)
                }
            }
        }

        override fun removeResource(key: String) = store.removeResource(key)
        override fun removeSpan(span: CacheSpan) = Unit
        override fun isCached(key: String, position: Long, length: Long): Boolean = false
        override fun getCachedLength(key: String, position: Long, length: Long): Long = 0L
        override fun getCachedBytes(key: String, position: Long, length: Long): Long = 0L

        override fun applyContentMetadataMutations(key: String, mutations: ContentMetadataMutations) {
            metadataMutationCount.incrementAndGet()
            synchronized(store) {
                val current = (store.metadata[key] as? DefaultContentMetadata) ?: DefaultContentMetadata.EMPTY
                store.metadata[key] = current.copyWithMutationsApplied(mutations)
            }
        }

        override fun getContentMetadata(key: String): ContentMetadata = synchronized(store) {
            store.metadata[key] ?: DefaultContentMetadata.EMPTY
        }
    }

    private val prefixA = AudioCache.songKeyPrefix("https://music.example.test", 7L, 101L, "netease")
    private val keyA = "${prefixA}exhigh"
    private val prefixB = AudioCache.songKeyPrefix("https://music.example.test", 7L, 202L, "netease")
    private val keyB = "${prefixB}exhigh"

    @Test
    fun activePlaybackSinkStopsWritingOnRemoveWithoutThrowingWhileUnaffectedTrackContinues() {
        val gate = AudioCacheWriteGate()
        val store = InMemorySpanStore()
        // Track A starts partially cached, and an active playback stream is filling missing ranges.
        store.seedSpan(keyA, ByteArray(128) { 1 })
        store.seedSpan(keyB, ByteArray(64) { 2 })

        val guardA = gate.registerStream(keyA)
        val guardB = gate.registerStream(keyB)
        val rawSinkA = RecordingDataSink(store, keyA)
        val rawSinkB = RecordingDataSink(store, keyB)
        val sinkA = gate.wrapDataSink(rawSinkA, guardA)
        val sinkB = gate.wrapDataSink(rawSinkB, guardB)

        sinkA.openForKey(keyA) { rawSinkA.openForTest() }
        sinkB.openForKey(keyB) { rawSinkB.openForTest() }

        // Both active playback streams write their first uncached chunks.
        sinkA.write(ByteArray(256) { 3 }, 0, 256)
        sinkB.write(ByteArray(256) { 4 }, 0, 256)

        // User removes track A from cache while track A is still playing.
        gate.beginRemoval(setOf(prefixA)).use {
            // beginRemoval must have aborted and closed rawSinkA before removeResource runs.
            assertTrue(guardA.isInvalidated)
            assertTrue(sinkA.isAborted)
            assertFalse(guardB.isInvalidated)
            assertFalse(sinkB.isAborted)
            assertEquals(1, rawSinkA.closeCount.get())
            assertEquals(0, rawSinkB.closeCount.get())

            // Simulate cache.removeResource(keyA) inside removeTracks.
            store.removeResource(keyA)
        }

        // Playback of track A continues reading from network and calling write()/close() on sinkA:
        // must NOT throw (playback stays smooth) and must NOT write or recreate any spans in store.
        sinkA.write(ByteArray(512) { 5 }, 0, 512)
        sinkA.write(ByteArray(512) { 6 }, 0, 512)
        sinkA.close()

        // Even if the same playing CacheDataSource tries to open a later uncached range after
        // removal finished, its invalidated sink drops the open/write/close silently.
        sinkA.openForKey(keyA) { rawSinkA.openForTest() }
        sinkA.write(ByteArray(256) { 7 }, 0, 256)
        sinkA.close()

        assertEquals(0, store.totalBytes(keyA))
        assertFalse(store.hasKey(keyA))
        assertEquals(1, rawSinkA.openCount.get())
        assertEquals(1, rawSinkA.writeCount.get())
        assertEquals(1, rawSinkA.closeCount.get())

        // Meanwhile unaffected track B keeps writing and commits all spans normally.
        sinkB.write(ByteArray(128) { 8 }, 0, 128)
        sinkB.close()
        assertEquals(64 + 256 + 128, store.totalBytes(keyB))
        assertEquals(1, rawSinkB.closeCount.get())

        guardA.release()
        guardB.release()
    }

    @Test
    fun gatedCacheBypassesSpanLocksAndDropsMetadataMutationsAfterRemovalWhileReleasingOldHoles() {
        val gate = AudioCacheWriteGate()
        val store = InMemorySpanStore()
        val rawCache = FakeCache(store)

        val guardA = gate.registerStream(keyA)
        val gatedCacheA = gate.wrapCache(rawCache, guardA)
        val guardB = gate.registerStream(keyB)
        val gatedCacheB = gate.wrapCache(rawCache, guardB)

        // Track A locks a hole span before removal begins (as CacheDataSource does while streaming).
        val holeA = gatedCacheA.startReadWriteNonBlocking(keyA, 1024L, 4096L)
        assertNotNull(holeA)
        gatedCacheA.applyContentMetadataMutations(
            keyA,
            ContentMetadataMutations().set("exo_len", 8192L),
        )
        assertTrue(store.hasKey(keyA))

        gate.beginRemoval(setOf(prefixA)).use {
            store.removeResource(keyA)
        }

        // Subsequent range open on the still-playing CacheDataSource gets null so CacheDataSource
        // seamlessly falls back to upstream without locking a new hole or caching.
        assertNull(gatedCacheA.startReadWriteNonBlocking(keyA, 5120L, 3072L))

        // EOF metadata update on the still-playing CacheDataSource is dropped as a no-op.
        val mutationsBefore = rawCache.metadataMutationCount.get()
        gatedCacheA.applyContentMetadataMutations(
            keyA,
            ContentMetadataMutations().set("exo_len", 8192L),
        )
        assertEquals(mutationsBefore, rawCache.metadataMutationCount.get())

        // Blocking writer path (CacheWriter) fails fast with CacheException instead of blocking.
        try {
            gatedCacheA.startReadWrite(keyA, 0L, 1024L)
            fail("Expected CacheException when starting blocking write for invalidated stream")
        } catch (_: Cache.CacheException) {
            // expected
        }

        // Closing the stream still releases the previously locked hole span, allowing SimpleCache
        // to purge the unlocked key completely.
        gatedCacheA.releaseHoleSpan(checkNotNull(holeA))
        assertEquals(1, rawCache.releaseHoleCount.get())
        assertFalse(store.hasKey(keyA))

        // Unaffected stream B continues locking spans and writing metadata normally.
        val holeB = gatedCacheB.startReadWriteNonBlocking(keyB, 0L, 1024L)
        assertNotNull(holeB)
        gatedCacheB.applyContentMetadataMutations(
            keyB,
            ContentMetadataMutations().set("exo_len", 4096L),
        )
        assertTrue(store.hasKey(keyB))
        gatedCacheB.releaseHoleSpan(checkNotNull(holeB))

        guardA.release()
        guardB.release()
    }

    @Test
    fun beginRemovalSynchronizesWithInFlightDelegateWriteBeforeRemoveResourceRuns() {
        val gate = AudioCacheWriteGate()
        val store = InMemorySpanStore()
        val enteredWrite = CountDownLatch(1)
        val allowWriteToFinish = CountDownLatch(1)
        val removalCompleted = CountDownLatch(1)
        val writerError = AtomicReference<Throwable?>(null)
        val removerError = AtomicReference<Throwable?>(null)

        val guardA = gate.registerStream(keyA)
        val rawSinkA = RecordingDataSink(
            store = store,
            key = keyA,
            onWriteHook = {
                enteredWrite.countDown()
                assertTrue(allowWriteToFinish.await(5, TimeUnit.SECONDS))
            },
        )
        val sinkA = gate.wrapDataSink(rawSinkA, guardA)
        sinkA.openForKey(keyA) { rawSinkA.openForTest() }

        val writerThread = Thread {
            try {
                // First write pauses mid-flight inside delegate.write().
                sinkA.write(ByteArray(300) { 1 }, 0, 300)
                // Subsequent writes after removal must be dropped silently without throwing.
                sinkA.write(ByteArray(400) { 2 }, 0, 400)
                sinkA.close()
            } catch (t: Throwable) {
                writerError.set(t)
            }
        }
        writerThread.start()
        assertTrue(enteredWrite.await(5, TimeUnit.SECONDS))

        val removerThread = Thread {
            try {
                gate.beginRemoval(setOf(prefixA)).use {
                    // By the time beginRemoval returns, the in-flight write has finished AND
                    // rawSinkA.close() has flushed it, so removeResource deletes everything cleanly.
                    store.removeResource(keyA)
                }
            } catch (t: Throwable) {
                removerError.set(t)
            } finally {
                removalCompleted.countDown()
            }
        }
        removerThread.start()

        // Wait deterministically until removerThread has entered beginRemoval and marked removal active.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!gate.isRemoving(keyA) && System.nanoTime() < deadline) {
            Thread.sleep(1)
        }
        assertTrue(gate.isRemoving(keyA))
        assertTrue(sinkA.isAborted)

        // While delegate.write() is still blocked, beginRemoval must NOT have completed yet.
        assertFalse(removalCompleted.await(150, TimeUnit.MILLISECONDS))

        // Release the in-flight write; removal now flushes & removes everything deterministically.
        allowWriteToFinish.countDown()
        assertTrue(removalCompleted.await(5, TimeUnit.SECONDS))
        writerThread.join(5_000)
        removerThread.join(5_000)

        assertNull(writerError.get())
        assertNull(removerError.get())
        assertEquals(0, store.totalBytes(keyA))
        assertFalse(store.hasKey(keyA))
        assertEquals(1, rawSinkA.writeCount.get())
        assertEquals(1, rawSinkA.closeCount.get())

        guardA.release()
    }

    @Test
    fun beginRemovalSynchronizesWithInFlightDelegateOpenAndLeavesZeroSpans() {
        val gate = AudioCacheWriteGate()
        val store = InMemorySpanStore()
        val enteredOpen = CountDownLatch(1)
        val allowOpenToFinish = CountDownLatch(1)
        val removalCompleted = CountDownLatch(1)
        val writerError = AtomicReference<Throwable?>(null)
        val removerError = AtomicReference<Throwable?>(null)

        val guardA = gate.registerStream(keyA)
        val rawSinkA = RecordingDataSink(
            store = store,
            key = keyA,
            onOpenHook = {
                enteredOpen.countDown()
                assertTrue(allowOpenToFinish.await(5, TimeUnit.SECONDS))
            },
        )
        val sinkA = gate.wrapDataSink(rawSinkA, guardA)

        val writerThread = Thread {
            try {
                sinkA.openForKey(keyA) { rawSinkA.openForTest() }
                sinkA.write(ByteArray(256) { 9 }, 0, 256)
                sinkA.close()
            } catch (t: Throwable) {
                writerError.set(t)
            }
        }
        writerThread.start()
        assertTrue(enteredOpen.await(5, TimeUnit.SECONDS))

        val removerThread = Thread {
            try {
                gate.beginRemoval(setOf(prefixA)).use {
                    store.removeResource(keyA)
                }
            } catch (t: Throwable) {
                removerError.set(t)
            } finally {
                removalCompleted.countDown()
            }
        }
        removerThread.start()

        val openDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!gate.isRemoving(keyA) && System.nanoTime() < openDeadline) {
            Thread.sleep(1)
        }
        assertTrue(gate.isRemoving(keyA))
        assertTrue(sinkA.isAborted)

        assertFalse(removalCompleted.await(150, TimeUnit.MILLISECONDS))

        allowOpenToFinish.countDown()
        assertTrue(removalCompleted.await(5, TimeUnit.SECONDS))
        writerThread.join(5_000)
        removerThread.join(5_000)

        assertNull(writerError.get())
        assertNull(removerError.get())
        assertEquals(0, store.totalBytes(keyA))
        assertEquals(0, rawSinkA.writeCount.get())
        assertEquals(1, rawSinkA.closeCount.get())

        guardA.release()
    }

    @Test
    fun sequenceGatingBlocksStalePlayIndexAndAllowsFreshPlaybackAfterRemovalAndClear() {
        val gate = AudioCacheWriteGate()
        val store = InMemorySpanStore()

        // Operation started before removal must see itself blocked both during and after removal.
        val seqBeforeRemoval = gate.currentSequence()
        assertFalse(gate.isBlocked(keyA, seqBeforeRemoval))
        assertFalse(gate.isBlocked(keyB, seqBeforeRemoval))

        val removal = gate.beginRemoval(setOf(prefixA))
        assertTrue(gate.isRemoving(keyA))
        assertFalse(gate.isRemoving(keyB))
        assertTrue(gate.isBlocked(keyA, seqBeforeRemoval))
        assertFalse(gate.isBlocked(keyB, seqBeforeRemoval))

        // A sink opening during active removal is rejected immediately without touching delegate.
        val duringRemovalRaw = RecordingDataSink(store, keyA)
        val duringRemovalSink = gate.wrapDataSink(duringRemovalRaw)
        duringRemovalSink.openForKey(keyA) { duringRemovalRaw.openForTest() }
        duringRemovalSink.write(ByteArray(128) { 1 }, 0, 128)
        duringRemovalSink.close()
        assertEquals(0, duringRemovalRaw.openCount.get())
        assertEquals(0, store.totalBytes(keyA))

        removal.close()
        assertFalse(gate.isRemoving(keyA))
        // Stale operation captured before removal stays blocked so delayed playIndex/metadata
        // writes cannot resurrect the removed track.
        assertTrue(gate.isBlocked(keyA, seqBeforeRemoval))
        assertFalse(gate.isBlocked(keyB, seqBeforeRemoval))

        // A brand-new playback of track A started AFTER removal completes caches normally again.
        val seqAfterRemoval = gate.currentSequence()
        assertFalse(gate.isBlocked(keyA, seqAfterRemoval))
        val freshGuard = gate.registerStream(keyA)
        val freshRaw = RecordingDataSink(store, keyA)
        val freshSink = gate.wrapDataSink(freshRaw, freshGuard)
        freshSink.openForKey(keyA) { freshRaw.openForTest() }
        freshSink.write(ByteArray(100) { 3 }, 0, 100)

        // beginClear invalidates every active stream regardless of prefix.
        gate.beginClear().use {
            assertTrue(freshGuard.isInvalidated)
            assertTrue(freshSink.isAborted)
            assertTrue(gate.isRemoving(keyA))
            assertTrue(gate.isRemoving(keyB))
            store.removeResource(keyA)
        }
        freshSink.write(ByteArray(200) { 4 }, 0, 200)
        freshSink.close()
        assertEquals(0, store.totalBytes(keyA))
        assertTrue(gate.isBlocked(keyB, seqAfterRemoval))

        freshGuard.release()
    }
}
