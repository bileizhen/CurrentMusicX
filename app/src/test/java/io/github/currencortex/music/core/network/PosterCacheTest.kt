package io.github.currencortex.music.core.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PosterCacheTest {
    @Test fun cachedFirstFrameRespectsSessionLibraryAndExpiration() = runBlocking {
        var now = 0L
        var identity = RequestSession("a", "one", 7)
        var revision = 0L
        val cache = SessionReadCache({ identity }, { revision }, { now })
        val key = "playlist/8"
        assertNull(cache.peek(key))
        cache.read(key) { "original" }
        assertEquals("original", cache.peek(key))
        assertNull(cache.peek("playlist/9"))
        identity = RequestSession("a", "two", 7)
        assertNull(cache.peek(key))
        identity = RequestSession("a", "one", 8)
        assertNull(cache.peek(key))
        identity = RequestSession("b", "one", 7)
        assertNull(cache.peek(key))
        identity = RequestSession("a", "one", 7)
        revision++
        assertNull(cache.peek(key))
        cache.read(key) { "new" }
        now = 59_999_999_999L
        assertEquals("new", cache.peek(key))
        now++
        assertNull(cache.peek(key))
        cache.read(key) { "last" }
        cache.clear()
        assertNull(cache.peek(key))
    }
}
