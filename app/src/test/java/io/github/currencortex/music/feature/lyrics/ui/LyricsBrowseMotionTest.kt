// SPDX-License-Identifier: AGPL-3.0-only
package io.github.currencortex.music.feature.lyrics.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LyricsBrowseMotionTest {
    @Test fun monetScrollPreservesExactScreenPositionAcrossUnequalRowHeights() {
        // Reproduces a tall multi-line copyright notice (700px) followed by normal single-line verses (80px).
        val heights = listOf(700f, 80f, 80f)
        val gap = 30f
        val viewport = 900f

        // Just before crossing the bottom edge of row 0 (-(700/2 + 30/2) = -365f).
        val before = advanceMonetBrowseScroll(
            anchor = 0,
            offset = 0f,
            delta = -364f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = gap,
            allowOverscroll = true,
            rowHeight = { heights[it] },
        )
        assertEquals(0, before.anchor)
        assertEquals(-364f, before.offset, 1e-3f)

        // Screen top of row 1 relative to focusY before crossing:
        // y_0[1] + offset = (+h0/2 + gap) + offset = 350 + 30 - 364 = +16f.
        val row1TopBefore = (heights[0] * .5f + gap) + before.offset

        // Move 2px further up to cross into row 1.
        val after = advanceMonetBrowseScroll(
            anchor = before.anchor,
            offset = before.offset,
            delta = -2f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = gap,
            allowOverscroll = true,
            rowHeight = { heights[it] },
        )
        assertEquals(1, after.anchor)

        // Screen top of row 1 relative to focusY after crossing:
        // y_1[1] + offset = (-h1/2) + offset. Should shift by exactly -2f from before (14f).
        val row1TopAfter = -heights[1] * .5f + after.offset
        assertEquals(row1TopBefore - 2f, row1TopAfter, 1e-3f)

        // Continuous focus position should not jump across the anchor switch either.
        val focusBefore = monetBrowseFocusPosition(before.anchor, before.offset, heights.size, gap) { heights[it] }
        val focusAfter = monetBrowseFocusPosition(after.anchor, after.offset, heights.size, gap) { heights[it] }
        assertTrue("Focus position jumped across unequal row boundary: $focusBefore -> $focusAfter",
            abs(focusAfter - focusBefore) < 0.01f)
    }

    @Test fun monetScrollTinyReverseJitterNeverResetsProgress() {
        val heights = listOf(700f, 80f)
        val first = advanceMonetBrowseScroll(
            anchor = 0,
            offset = 0f,
            delta = -300f,
            lineCount = heights.size,
            viewportHeight = 900f,
            rowGap = 30f,
            allowOverscroll = true,
            rowHeight = { heights[it] },
        )
        assertEquals(0, first.anchor)
        assertEquals(-300f, first.offset, 1e-3f)

        // 2px downward finger jitter must only adjust by +2px, never wipe progress back to 0.
        val jitter = advanceMonetBrowseScroll(
            anchor = first.anchor,
            offset = first.offset,
            delta = +2f,
            lineCount = heights.size,
            viewportHeight = 900f,
            rowGap = 30f,
            allowOverscroll = true,
            rowHeight = { heights[it] },
        )
        assertEquals(0, jitter.anchor)
        assertEquals(-298f, jitter.offset, 1e-3f)
    }

    @Test fun monetSettlePreservesInteriorOfTallParagraphAndCentersNormalRow() {
        val heights = listOf(700f, 80f)
        val viewport = 800f

        // Row 0 (700px > 800 * 0.65 = 520px): interior offset -140f is preserved instead of snapping back.
        val tallTarget = monetBrowseSettleTarget(0, -140f, heights.size, viewport) { heights[it] }
        assertEquals(-140f, tallTarget, 1e-3f)

        // Overscrolled past the tall row's readable span clamps back cleanly.
        val tallClamped = monetBrowseSettleTarget(0, 500f, heights.size, viewport) { heights[it] }
        assertEquals(700f * .5f - viewport * .22f, tallClamped, 1e-3f)

        // Normal row settles cleanly to center (0f).
        val normalTarget = monetBrowseSettleTarget(1, -28f, heights.size, viewport) { heights[it] }
        assertEquals(0f, normalTarget, 1e-3f)
    }

    @Test fun monetScrollStopsFlingAtBoundariesAndRubberBandsOnFingerDrag() {
        val heights = listOf(80f, 80f, 80f)
        val viewport = 800f

        // Flinging past top boundary consumes only the travel up to rest (0f).
        val flingTop = advanceMonetBrowseScroll(
            anchor = 0,
            offset = -20f,
            delta = +100f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = 24f,
            allowOverscroll = false,
            rowHeight = { heights[it] },
        )
        assertEquals(0, flingTop.anchor)
        assertEquals(0f, flingTop.offset, 1e-3f)
        assertEquals(20f, flingTop.consumed, 1e-3f)

        // Active finger drag past top applies damped rubber-band overscroll.
        val dragTop = advanceMonetBrowseScroll(
            anchor = 0,
            offset = 0f,
            delta = +100f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = 24f,
            allowOverscroll = true,
            rowHeight = { heights[it] },
        )
        assertEquals(0, dragTop.anchor)
        assertEquals(100f * LYRICS_OVERSCROLL_FACTOR, dragTop.offset, 1e-3f)
        assertEquals(100f, dragTop.consumed, 1e-3f)

        // Flinging past bottom boundary consumes only remaining travel to bottomRest (0f).
        val flingBottom = advanceMonetBrowseScroll(
            anchor = 2,
            offset = +15f,
            delta = -100f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = 24f,
            allowOverscroll = false,
            rowHeight = { heights[it] },
        )
        assertEquals(2, flingBottom.anchor)
        assertEquals(0f, flingBottom.offset, 1e-3f)
        assertEquals(-15f, flingBottom.consumed, 1e-3f)
    }

    @Test fun appleScrollTraversesRowsAndStopsFlingCleanlyAtEdges() {
        val pitches = listOf(100f, 300f, 100f)
        val viewport = 800f
        fun readingOffset(index: Int) = minOf(pitches[index] * .5f, viewport * .25f)

        // Drag up 160px from row 0 at -50f -> offset -210f crosses row 0 (100f) into row 1 at -110f.
        val scrolled = advanceAppleBrowseScroll(
            anchor = 0,
            offset = -50f,
            delta = -160f,
            lineCount = pitches.size,
            viewportHeight = viewport,
            allowOverscroll = true,
            pitch = { pitches[it] },
            readingOffset = ::readingOffset,
        )
        assertEquals(1, scrolled.anchor)
        assertEquals(-110f, scrolled.offset, 1e-3f)

        // Flinging past top of row 0 clamps to -readingOffset(0) = -50f and reports exact consumed delta.
        val flingTop = advanceAppleBrowseScroll(
            anchor = 0,
            offset = -70f,
            delta = +120f,
            lineCount = pitches.size,
            viewportHeight = viewport,
            allowOverscroll = false,
            pitch = { pitches[it] },
            readingOffset = ::readingOffset,
        )
        assertEquals(0, flingTop.anchor)
        assertEquals(-50f, flingTop.offset, 1e-3f)
        assertEquals(20f, flingTop.consumed, 1e-3f)
    }

    @Test fun monetRailToneIsContinuousAcrossZeroAndMatchesDiscreteIntegerRows() {
        val neg = monetRailTone(-0.0001f, lift = MONET_RAIL_LIFT)
        val pos = monetRailTone(+0.0001f, lift = MONET_RAIL_LIFT)
        assertEquals(neg.opacity, pos.opacity, 0.001f)
        assertEquals(neg.scale, pos.scale, 0.001f)
        assertEquals(neg.blur, pos.blur, 0.001f)
        assertEquals(neg.baseAlpha, pos.baseAlpha, 0.001f)

        for (offset in listOf(-3, -2, -1, 1, 2, 3)) {
            val expected = monetTone(false, offset)
            val actual = monetRailTone(offset.toFloat())
            assertEquals("opacity at $offset", expected.opacity, actual.opacity, 1e-4f)
            assertEquals("scale at $offset", expected.scale, actual.scale, 1e-4f)
            assertEquals("blur at $offset", expected.blur, actual.blur, 1e-4f)
            assertEquals("baseAlpha at $offset", expected.baseAlpha, actual.baseAlpha, 1e-4f)
        }
    }

    @Test fun monetBrowseToneGivesClearFocusAndPlayingContrastWithoutBlur() {
        val focused = monetBrowseTone(0f)
        val neighbor = monetBrowseTone(1f)
        val distant = monetBrowseTone(2f)
        val playingElsewhere = monetBrowseTone(2f, isPlayingLine = true)

        assertEquals(1f, focused.opacity, 1e-4f)
        assertEquals(1f, focused.baseAlpha, 1e-4f)
        assertEquals(0f, focused.blur, 1e-4f)
        assertEquals(MONET_BROWSE_FOCUS_SCALE, focused.scale, 1e-4f)

        assertTrue("Focused row should be clearly brighter than neighbors", focused.opacity - neighbor.opacity >= 0.4f)
        assertEquals(0f, neighbor.blur, 1e-4f)
        assertEquals(1f, neighbor.baseAlpha, 1e-4f)

        assertTrue("Currently playing row should stand out from ordinary distant rows",
            playingElsewhere.opacity - distant.opacity >= 0.3f)
        assertTrue(playingElsewhere.opacity < focused.opacity)
    }
}
