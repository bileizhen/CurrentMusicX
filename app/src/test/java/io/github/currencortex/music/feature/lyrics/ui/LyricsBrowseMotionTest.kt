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

    @Test fun monetBrowseFocusedTallParagraphNeverOverlapsAdjacentRow() {
        val rawHeights = listOf(1600f, 80f)
        val fontPx = 80f
        val gap = fontPx * .38f
        val scales = List(rawHeights.size) { MONET_BROWSE_LAYOUT_SCALE }
        val positions = monetTrackPositions(rawHeights, scales, anchor = 0, focusY = 0f, fontPx = fontPx, active = emptySet())

        for (distance in listOf(-2f, -1f, -0.5f, 0f, 0.5f, 1f, 2f)) {
            assertTrue("Visual scale must never exceed reserved browse layout scale at d=$distance",
                monetBrowseTone(distance).scale <= MONET_BROWSE_LAYOUT_SCALE + 1e-6f)
        }

        val focusedTone = monetBrowseTone(0f)
        val nextTone = monetBrowseTone(1f)
        val focusedTop = positions[0] - (focusedTone.scale - MONET_BROWSE_LAYOUT_SCALE) * rawHeights[0] * .5f
        val focusedBottom = focusedTop + rawHeights[0] * focusedTone.scale
        val nextTop = positions[1] - (nextTone.scale - MONET_BROWSE_LAYOUT_SCALE) * rawHeights[1] * .5f
        assertTrue("Tall focused paragraph overlapped next row: bottom=$focusedBottom, nextTop=$nextTop",
            nextTop - focusedBottom >= gap - 1e-3f)
    }

    @Test fun monetBouncePlanPreservesBoundaryRowOffsetsWithoutInitialJump() {
        val heights = listOf(1000f, 80f, 1000f)
        val gap = 30f

        // Tall last row settled at -200px must start gliding from exact -200px and land at 0px.
        val lastPlan = planMonetBounce(anchor = 2, offset = -200f, lineCount = heights.size, rowGap = gap) { heights[it] }
        val (lastStartAnchor, lastStartOffset) = lastPlan.frameAt(target = 0, eased = 0f, lineCount = heights.size, rowGap = gap) { heights[it] }
        assertEquals(2, lastStartAnchor)
        assertEquals(-200f, lastStartOffset, 1e-3f)
        val (lastEndAnchor, lastEndOffset) = lastPlan.frameAt(target = 0, eased = 1f, lineCount = heights.size, rowGap = gap) { heights[it] }
        assertEquals(0, lastEndAnchor)
        assertEquals(0f, lastEndOffset, 1e-3f)

        // Tall first row settled at +200px must start gliding from exact +200px and land at 0px.
        val firstPlan = planMonetBounce(anchor = 0, offset = +200f, lineCount = heights.size, rowGap = gap) { heights[it] }
        val (firstStartAnchor, firstStartOffset) = firstPlan.frameAt(target = 2, eased = 0f, lineCount = heights.size, rowGap = gap) { heights[it] }
        assertEquals(0, firstStartAnchor)
        assertEquals(+200f, firstStartOffset, 1e-3f)
        val (firstEndAnchor, firstEndOffset) = firstPlan.frameAt(target = 2, eased = 1f, lineCount = heights.size, rowGap = gap) { heights[it] }
        assertEquals(2, firstEndAnchor)
        assertEquals(0f, firstEndOffset, 1e-3f)

        // Mid-list positive offset (+100px at anchor=2) must preserve exact screen position at eased=0f.
        val midPlan = planMonetBounce(anchor = 2, offset = +100f, lineCount = heights.size, rowGap = gap) { heights[it] }
        val (midStartAnchor, midStartOffset) = midPlan.frameAt(target = 0, eased = 0f, lineCount = heights.size, rowGap = gap) { heights[it] }
        val step12 = (heights[1] + heights[2]) * .5f + gap
        val row2CenterBefore = 100f
        val row2CenterAfter = (if (midStartAnchor == 1) step12 else 0f) + midStartOffset
        assertEquals(row2CenterBefore, row2CenterAfter, 1e-3f)
    }

    @Test fun flingHandoffPreservesExistingOverscrollForSettleSpring() {
        val heights = listOf(80f, 80f, 80f)
        val viewport = 800f

        // Monet top overscroll (+28px) released with outward fling (+1px): preserve +28px, consume 0px.
        val monetTopOut = advanceMonetBrowseScroll(
            anchor = 0,
            offset = 28f,
            delta = +1f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = 24f,
            allowOverscroll = false,
            rowHeight = { heights[it] },
        )
        assertEquals(0, monetTopOut.anchor)
        assertEquals(28f, monetTopOut.offset, 1e-3f)
        assertEquals(0f, monetTopOut.consumed, 1e-3f)

        // Monet top overscroll (+28px) released with inward fling (-10px): glide smoothly to +18px.
        val monetTopIn = advanceMonetBrowseScroll(
            anchor = 0,
            offset = 28f,
            delta = -10f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = 24f,
            allowOverscroll = false,
            rowHeight = { heights[it] },
        )
        assertEquals(0, monetTopIn.anchor)
        assertEquals(18f, monetTopIn.offset, 1e-3f)
        assertEquals(-10f, monetTopIn.consumed, 1e-3f)

        // Monet bottom overscroll (-28px) released with outward fling (-1px): preserve -28px, consume 0px.
        val monetBottomOut = advanceMonetBrowseScroll(
            anchor = 2,
            offset = -28f,
            delta = -1f,
            lineCount = heights.size,
            viewportHeight = viewport,
            rowGap = 24f,
            allowOverscroll = false,
            rowHeight = { heights[it] },
        )
        assertEquals(2, monetBottomOut.anchor)
        assertEquals(-28f, monetBottomOut.offset, 1e-3f)
        assertEquals(0f, monetBottomOut.consumed, 1e-3f)

        // Apple top overscroll (-22px when topRest is -50px) released with outward fling (+1px): preserve -22px.
        val pitches = listOf(100f, 100f, 100f)
        fun readingOffset(index: Int) = minOf(pitches[index] * .5f, viewport * .25f)
        val appleTopOut = advanceAppleBrowseScroll(
            anchor = 0,
            offset = -22f,
            delta = +1f,
            lineCount = pitches.size,
            viewportHeight = viewport,
            allowOverscroll = false,
            pitch = { pitches[it] },
            readingOffset = ::readingOffset,
        )
        assertEquals(0, appleTopOut.anchor)
        assertEquals(-22f, appleTopOut.offset, 1e-3f)
        assertEquals(0f, appleTopOut.consumed, 1e-3f)

        // Apple bottom overscroll (-78px when bottomRest is -50px) released with outward fling (-1px): preserve -78px.
        val appleBottomOut = advanceAppleBrowseScroll(
            anchor = 2,
            offset = -78f,
            delta = -1f,
            lineCount = pitches.size,
            viewportHeight = viewport,
            allowOverscroll = false,
            pitch = { pitches[it] },
            readingOffset = ::readingOffset,
        )
        assertEquals(2, appleBottomOut.anchor)
        assertEquals(-78f, appleBottomOut.offset, 1e-3f)
        assertEquals(0f, appleBottomOut.consumed, 1e-3f)
    }
}
