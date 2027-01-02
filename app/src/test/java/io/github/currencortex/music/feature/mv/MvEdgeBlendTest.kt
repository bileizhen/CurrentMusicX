package io.github.currencortex.music.feature.mv

import org.junit.Assert.*
import org.junit.Test

class MvEdgeBlendTest {
    @Test fun textureSeamsAreOpaqueAndCenterRemainsSharp() {
        for (fraction in listOf(.61f, .75f, .79f)) {
            for (x in listOf(0f, .2f, .5f, 1f)) {
                val seam = (1f - fraction) / 2f
                assertEquals(255, mvEdgeOpacity(x, seam + .02f, fraction))
                assertEquals(255, mvEdgeOpacity(x, 1f - seam - .02f, fraction))
                assertEquals(0, mvEdgeOpacity(x, .5f, fraction))
                val ramp = (0..100).map { mvEdgeOpacity(x, it / 200f, fraction) }
                assertTrue(ramp.zipWithNext().all { (a,b) -> a >= b && a - b < 14 })
            }
        }
    }

    @Test fun suddenCutsBoundAllChannels() {
        assertEquals(0x1d1d1d, mvTintTarget(0, 0xffffff))
        assertEquals(0xe2e2e2, mvTintTarget(0xffffff, 0))
        assertEquals(0xe21d1d, mvTintTarget(0xff0000, 0x00ffff))
    }

    @Test fun interruptedFadeStartsAtCurrentlyDisplayedTint() {
        val tint = mvInterpolate(0xff0080, 0x01fe40, 128)
        assertEquals(0x807f60, tint)
        assertEquals(tint, mvInterpolate(tint, 0xffffff, 0))
        assertEquals(0xffffff, mvInterpolate(tint, 0xffffff, 256))
    }
}

class MvResidualBarsTest {
    private fun frame(top: Int, bottom: Int) = IntArray(1600) {
        if (it / 40 in top until 40 - bottom) 0x436598 else 0x0b0b0b
    }

    @Test fun thickUnevenBarsAreCoveredAndExcludedFromTint() {
        val edges = MvResidualEdges()
        val pixels = frame(12, 10)
        pixels[3] = 0xffffff
        edges.update(pixels)
        assertEquals(12, edges.top)
        assertEquals(10, edges.bottom)
        assertTrue(pixels.all { it == 0x436598 })
        for (row in listOf(12, 30)) {
            val y = .195f + .61f * row / 40f
            assertEquals(255, mvEdgeOpacity(.5f, y, .61f, edges.top, edges.bottom))
        }
        assertEquals(0, mvEdgeOpacity(.5f, .515f, .61f, edges.top, edges.bottom))
    }

    @Test fun darkOpeningAndShortCutsDoNotMoveTheMask() {
        val edges = MvResidualEdges()
        edges.update(IntArray(1600))
        edges.update(frame(9, 6))
        edges.update(frame(0, 0))
        edges.update(IntArray(1600))
        assertEquals(9, edges.top)
        assertEquals(6, edges.bottom)
        repeat(4) { edges.update(frame(0, 0)) }
        assertEquals(0, edges.top)
        assertEquals(0, edges.bottom)
    }
}
