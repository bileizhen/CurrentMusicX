package io.github.currencortex.music.data.qishui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class QishuiPlaylistIndexCacheTest {
    @Test fun explicitRefreshLoadsANewSnapshotAndLaterPagesReuseIt() = runBlocking {
        val cache = QishuiPlaylistIndexCache()
        var loads = 0
        val load = suspend {
            loads++
            listOf(QishuiCatalogEntry("$loads", "Playlist $loads"))
        }
        assertEquals("1", cache.get(7, load).single().id)
        assertEquals("2", cache.get(7, load, fresh = true).single().id)
        assertEquals("2", cache.get(7, load).single().id)
        assertEquals(2, loads)
    }
    @Test fun reusesTheWholeIndexForPagedReadsInTheSameSession() = runBlocking {
        val cache = QishuiPlaylistIndexCache()
        var loads = 0
        val load = suspend {
            loads++
            listOf(QishuiCatalogEntry("a", "A"), QishuiCatalogEntry("b", "B"))
        }

        assertEquals("A", cache.get(7, load).drop(0).take(1).single().name)
        assertEquals("B", cache.get(7, load).drop(1).take(1).single().name)
        assertEquals(1, loads)
    }

    @Test fun reloadsAfterAccountChangesOrPlaylistIndexInvalidation() = runBlocking {
        val cache = QishuiPlaylistIndexCache()
        var loads = 0
        val load = suspend {
            loads++
            listOf(QishuiCatalogEntry("playlist-$loads", "Playlist $loads"))
        }

        assertEquals("Playlist 1", cache.get(1, load).single().name)
        assertEquals("Playlist 2", cache.get(2, load).single().name)
        cache.invalidate()
        assertEquals("Playlist 3", cache.get(2, load).single().name)
        assertEquals(3, loads)
    }

    @Test fun refreshesAnExpiredSnapshot() = runBlocking {
        var now = 1_000L
        var loads = 0
        val cache = QishuiPlaylistIndexCache(nowMs = { now }, ttlMs = 100)
        val load = suspend {
            loads++
            listOf(QishuiCatalogEntry("playlist-$loads", "Playlist $loads"))
        }

        assertEquals("Playlist 1", cache.get(1, load).single().name)
        now += 100
        assertEquals("Playlist 2", cache.get(1, load).single().name)
        assertEquals(2, loads)
    }
}
