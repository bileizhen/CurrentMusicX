package io.github.currencortex.music.feature.player

import org.junit.Assert.*
import org.junit.Test

class CoverLoopTest {
    @Test fun bothTurnsSkipDuplicateEndpoints() {
        assertEquals(listOf(3L,2L,1L,0L,1L,2L,3L,2L), (0L..7L).map { reversePosition(it,3) })
    }
    @Test fun cacheIsBounded() {
        for (length in listOf(500L,3000L,10000L,20000L)) {
            val edge = loopEdge(length,256L shl 20)
            assertTrue(edge * edge * 4 * (length / 42 + 2) <= (32L shl 20))
        }
        assertEquals(0,loopEdge(-1,256L shl 20))
        assertEquals(0,loopEdge(30000,256L shl 20))
    }
}
