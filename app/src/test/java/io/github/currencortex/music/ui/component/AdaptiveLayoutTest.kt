package io.github.currencortex.music.ui.component

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {
    @Test
    fun classifiesWindowWidthClassesAccurately() {
        assertEquals(MusicWidthClass.Compact, classifyMusicWidth(390.dp))
        assertEquals(MusicWidthClass.Compact, classifyMusicWidth(599.dp))
        assertEquals(MusicWidthClass.Medium, classifyMusicWidth(600.dp))
        assertEquals(MusicWidthClass.Medium, classifyMusicWidth(839.dp))
        assertEquals(MusicWidthClass.Expanded, classifyMusicWidth(840.dp))
        assertEquals(MusicWidthClass.Expanded, classifyMusicWidth(1199.dp))
        assertEquals(MusicWidthClass.Large, classifyMusicWidth(1200.dp))
        assertEquals(MusicWidthClass.Large, classifyMusicWidth(1600.dp))
    }

    @Test
    fun enablesWideExpandedAndShortLandscapeFlagsProperly() {
        val phone = MusicWindowLayout(393.dp, 852.dp)
        assertFalse(phone.isWide)
        assertFalse(phone.isExpanded)
        assertFalse(phone.isLarge)
        assertFalse(phone.compactSideRail)

        val duoFoldedLandscape = MusicWindowLayout(760.dp, 420.dp)
        assertTrue(duoFoldedLandscape.isWide)
        assertFalse(duoFoldedLandscape.isExpanded)
        assertTrue(duoFoldedLandscape.isShortLandscape)
        assertTrue(duoFoldedLandscape.compactSideRail)

        val duoUnfolded = MusicWindowLayout(1024.dp, 768.dp)
        assertTrue(duoUnfolded.isWide)
        assertTrue(duoUnfolded.isExpanded)
        assertFalse(duoUnfolded.isLarge)
        assertFalse(duoUnfolded.compactSideRail)

        val desktopTablet = MusicWindowLayout(1440.dp, 840.dp)
        assertTrue(desktopTablet.isWide)
        assertTrue(desktopTablet.isExpanded)
        assertTrue(desktopTablet.isLarge)
        assertEquals(1520.dp, desktopTablet.contentMaxWidth)
    }

    @Test
    fun keepsArtworkCardsDenseOnLargeScreensAndUnchangedOnPhones() {
        val phoneCard = computeArtworkCardWidth(400.dp)
        assertEquals((400f - 64f) / 2.5f, phoneCard.value, 0.5f)

        val tabletCard = computeArtworkCardWidth(1000.dp)
        assertTrue("Expected dense tablet tile, was $tabletCard", tabletCard in 148.dp..178.dp)

        val desktopCard = computeArtworkCardWidth(1440.dp)
        assertTrue("Expected dense desktop tile, was $desktopCard", desktopCard in 148.dp..178.dp)
    }

    @Test
    fun computesResponsiveGridColumnsAndBoundedPanes() {
        assertEquals(1, computeAdaptiveGridColumns(360.dp, minCellWidth = 240.dp))
        assertEquals(2, computeAdaptiveGridColumns(720.dp, minCellWidth = 280.dp))
        assertEquals(4, computeAdaptiveGridColumns(1200.dp, minCellWidth = 240.dp))

        val layout = MusicWindowLayout(1400.dp, 860.dp)
        assertTrue(layout.masterPaneWidth in 312.dp..380.dp)
        assertTrue(layout.sideDrawerWidth in 368.dp..456.dp)
    }
}
