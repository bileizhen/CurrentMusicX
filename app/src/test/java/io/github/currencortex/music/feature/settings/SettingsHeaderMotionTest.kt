package io.github.currencortex.music.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsHeaderMotionTest {
    private val titleHeightPx = 330f // 110dp @ 3x
    private val contentTopGapPx = 36f // 12dp @ 3x
    private val glowThresholdPx = 90f // 30dp @ 3x

    @Test
    fun expandedAtTopShowsFullTitleAndZeroGlow() {
        val scrollCollapse = computeSettingsScrollCollapsePx(0, 0, titleHeightPx)
        val mainGlow = computeSettingsMainGlowOffsetPx(0, 0, titleHeightPx, contentTopGapPx, glowThresholdPx)
        val motion = computeSettingsHeaderMotion(
            scrollCollapsePx = scrollCollapse,
            titleHeightPx = titleHeightPx,
            searchProgress = 0f,
            searchContentAlpha = 1f,
            mainGlowOffsetPx = mainGlow,
            resultsGlowOffsetPx = 0f,
            glowThresholdPx = glowThresholdPx,
        )

        assertEquals(0f, motion.scrollCollapseFraction, 1e-4f)
        assertEquals(0f, motion.effectiveCollapseFraction, 1e-4f)
        assertEquals(330, motion.visibleTitleHeightPx)
        assertEquals(1f, motion.titleAlpha, 1e-4f)
        assertEquals(1f, motion.titleScale, 1e-4f)
        assertEquals(0f, motion.glowScrollOffsetPx, 1e-4f)
    }

    @Test
    fun titleDissolvesCompletelyByHalfCollapseBeforeReachingStatusBar() {
        val quarter = computeSettingsHeaderMotion(
            scrollCollapsePx = titleHeightPx * 0.25f,
            titleHeightPx = titleHeightPx,
            searchProgress = 0f,
            searchContentAlpha = 1f,
            mainGlowOffsetPx = 0f,
            resultsGlowOffsetPx = 0f,
            glowThresholdPx = glowThresholdPx,
        )
        assertEquals(0.5f, quarter.titleAlpha, 1e-4f)
        assertEquals(0.85f, quarter.titleScale, 1e-4f)
        assertEquals(248, quarter.visibleTitleHeightPx)

        val half = computeSettingsHeaderMotion(
            scrollCollapsePx = titleHeightPx * 0.50f,
            titleHeightPx = titleHeightPx,
            searchProgress = 0f,
            searchContentAlpha = 1f,
            mainGlowOffsetPx = 0f,
            resultsGlowOffsetPx = 0f,
            glowThresholdPx = glowThresholdPx,
        )
        assertEquals(0f, half.titleAlpha, 1e-4f)
        assertEquals(0.70f, half.titleScale, 1e-4f)
        assertEquals(165, half.visibleTitleHeightPx)
    }

    @Test
    fun searchBarStaysPinnedWhileScrolledMidListAndGlowIsContinuousAcrossSpacerBoundary() {
        assertEquals(titleHeightPx, computeSettingsScrollCollapsePx(1, 0, titleHeightPx), 1e-4f)
        assertEquals(titleHeightPx, computeSettingsScrollCollapsePx(4, 120, titleHeightPx), 1e-4f)

        // Resting right at pinned state: zero glow.
        assertEquals(0f, computeSettingsMainGlowOffsetPx(0, 330, titleHeightPx, contentTopGapPx, glowThresholdPx), 1e-4f)

        // Just before and just at the spacer -> first card boundary (330 + 36 = 366px): continuous.
        val beforeBoundary = computeSettingsMainGlowOffsetPx(0, 365, titleHeightPx, contentTopGapPx, glowThresholdPx)
        val atBoundary = computeSettingsMainGlowOffsetPx(1, 0, titleHeightPx, contentTopGapPx, glowThresholdPx)
        assertEquals(35f, beforeBoundary, 1e-4f)
        assertEquals(36f, atBoundary, 1e-4f)

        // Clamps cleanly at threshold once scrolled further.
        assertEquals(glowThresholdPx, computeSettingsMainGlowOffsetPx(1, 100, titleHeightPx, contentTopGapPx, glowThresholdPx), 1e-4f)
        assertEquals(glowThresholdPx, computeSettingsMainGlowOffsetPx(2, 0, titleHeightPx, contentTopGapPx, glowThresholdPx), 1e-4f)
    }

    @Test
    fun enteringSearchWhileCollapsedKeepsSearchBarPinnedAndBlendsGlowToResults() {
        val midSearch = computeSettingsHeaderMotion(
            scrollCollapsePx = titleHeightPx,
            titleHeightPx = titleHeightPx,
            searchProgress = 0.5f,
            searchContentAlpha = 0.125f,
            mainGlowOffsetPx = glowThresholdPx,
            resultsGlowOffsetPx = 0f,
            glowThresholdPx = glowThresholdPx,
        )
        assertEquals(1f, midSearch.effectiveCollapseFraction, 1e-4f)
        assertEquals(0, midSearch.visibleTitleHeightPx)
        assertEquals(0f, midSearch.titleAlpha, 1e-4f)
        assertEquals(45f, midSearch.glowScrollOffsetPx, 1e-4f)

        val scrolledResults = computeSettingsHeaderMotion(
            scrollCollapsePx = 0f,
            titleHeightPx = titleHeightPx,
            searchProgress = 1f,
            searchContentAlpha = 0f,
            mainGlowOffsetPx = 0f,
            resultsGlowOffsetPx = computeSettingsResultsGlowOffsetPx(0, 60, glowThresholdPx),
            glowThresholdPx = glowThresholdPx,
        )
        assertEquals(1f, scrolledResults.effectiveCollapseFraction, 1e-4f)
        assertEquals(0, scrolledResults.visibleTitleHeightPx)
        assertEquals(60f, scrolledResults.glowScrollOffsetPx, 1e-4f)
    }

    @Test
    fun snapTargetResolvesExpandCollapseAndShortListGuard() {
        // Already settled or past spacer -> no snap.
        assertNull(computeSettingsHeaderSnapTargetPx(0, 0, 330, canScrollForward = true, remainingForwardScrollPx = null))
        assertNull(computeSettingsHeaderSnapTargetPx(0, 330, 330, canScrollForward = true, remainingForwardScrollPx = null))
        assertNull(computeSettingsHeaderSnapTargetPx(1, 40, 330, canScrollForward = true, remainingForwardScrollPx = null))

        // Below midpoint -> expand back to 0.
        assertEquals(0, computeSettingsHeaderSnapTargetPx(0, 120, 330, canScrollForward = true, remainingForwardScrollPx = null))

        // At or above midpoint with enough remaining room -> collapse to pinned search bar.
        assertEquals(330, computeSettingsHeaderSnapTargetPx(0, 165, 330, canScrollForward = true, remainingForwardScrollPx = null))
        assertEquals(330, computeSettingsHeaderSnapTargetPx(0, 200, 330, canScrollForward = true, remainingForwardScrollPx = 130))

        // Short list without enough room to finish collapsing -> expand cleanly to 0 instead of stalling.
        assertEquals(0, computeSettingsHeaderSnapTargetPx(0, 200, 330, canScrollForward = true, remainingForwardScrollPx = 80))
        assertEquals(0, computeSettingsHeaderSnapTargetPx(0, 200, 330, canScrollForward = false, remainingForwardScrollPx = 0))
    }
}
