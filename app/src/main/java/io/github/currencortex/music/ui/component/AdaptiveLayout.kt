package io.github.currencortex.music.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Window width breakpoints following iPhone Duo / adaptive large-screen size classes.
 * All layout restructuring decisions derive from window metrics rather than device checks.
 */
enum class MusicWidthClass {
    /** < 600dp: standard phone portrait or narrow split window. */
    Compact,
    /** 600dp..<840dp: unfolded portrait, small tablet, or medium split window. */
    Medium,
    /** 840dp..<1200dp: iPhone Duo landscape or standard tablet. */
    Expanded,
    /** >= 1200dp: large tablet or desktop window. */
    Large,
}

@Immutable
data class MusicWindowLayout(
    val width: Dp,
    val height: Dp,
) {
    val widthClass: MusicWidthClass = classifyMusicWidth(width)

    /** Wide chrome threshold: activates the vertical iPhone Duo side rail and floating mini island. */
    val isWide: Boolean = width >= WideLayoutMinWidth

    /** Dual-pane / Bento split threshold: activates side-by-side master-detail and two-column layouts. */
    val isExpanded: Boolean = width >= ExpandedLayoutMinWidth

    /** Ultra-spacious threshold: activates 3-column song grids and wider multi-pane density. */
    val isLarge: Boolean = width >= LargeLayoutMinWidth

    /** Landscape posture with constrained vertical height (e.g. folded/compact landscape). */
    val isShortLandscape: Boolean = width > height && height < ShortLandscapeMaxHeight

    /** Whether the vertical side rail compresses tab items to symbol-only (iPhone Duo HIG). */
    val compactSideRail: Boolean = isShortLandscape || height < 460.dp

    /** Maximum content width for scrollable pages; avoids narrow phone columns on large screens. */
    val contentMaxWidth: Dp = when (widthClass) {
        MusicWidthClass.Compact -> width
        MusicWidthClass.Medium -> width
        MusicWidthClass.Expanded -> 1240.dp
        MusicWidthClass.Large -> 1520.dp
    }

    /** Horizontal outer margin for page content. */
    val horizontalPadding: Dp = if (isExpanded) 24.dp else 16.dp

    /** Master column width for two-pane screens (Settings, Profile/Me, Playlist detail). */
    val masterPaneWidth: Dp = (width * 0.30f).coerceIn(312.dp, 380.dp)

    /** Floating side-drawer width for Playback Queue and contextual inspectors. */
    val sideDrawerWidth: Dp = (width * 0.34f).coerceIn(368.dp, 456.dp)

    /**
     * Optimal square artwork card width for horizontal shelves.
     * Preserves the existing 2.5-card phone rhythm on Compact screens, while keeping tiles
     * crisp and dense (152..176dp) on Medium/Expanded/Large canvases so 4–8 cards fit at once.
     */
    fun artworkCardWidth(availableWidth: Dp): Dp = computeArtworkCardWidth(availableWidth)

    /** Computes an adaptive grid column count for [availableWidth] and [minCellWidth]. */
    fun gridColumns(
        availableWidth: Dp,
        minCellWidth: Dp,
        horizontalPadding: Dp = this.horizontalPadding * 2,
        spacing: Dp = 12.dp,
        minColumns: Int = 1,
        maxColumns: Int = 6,
    ): Int = computeAdaptiveGridColumns(
        availableWidth = availableWidth,
        minCellWidth = minCellWidth,
        horizontalPadding = horizontalPadding,
        spacing = spacing,
        minColumns = minColumns,
        maxColumns = maxColumns,
    )

    companion object {
        val WideLayoutMinWidth = 700.dp
        val ExpandedLayoutMinWidth = 840.dp
        val LargeLayoutMinWidth = 1200.dp
        val ShortLandscapeMaxHeight = 520.dp
        val Default = MusicWindowLayout(400.dp, 800.dp)
    }
}

internal fun classifyMusicWidth(width: Dp): MusicWidthClass = when {
    width >= MusicWindowLayout.LargeLayoutMinWidth -> MusicWidthClass.Large
    width >= MusicWindowLayout.ExpandedLayoutMinWidth -> MusicWidthClass.Expanded
    width >= 600.dp -> MusicWidthClass.Medium
    else -> MusicWidthClass.Compact
}

internal fun computeArtworkCardWidth(availableWidth: Dp): Dp {
    if (availableWidth < 600.dp) {
        return ((availableWidth - 64.dp) / 2.5f).coerceAtLeast(124.dp)
    }
    val contentWidth = (availableWidth - 48.dp).coerceAtLeast(320.dp)
    // Fit 3.5..7.5 cards smoothly across wide shelves with crisp 152..176dp tile sizing.
    val idealTile = if (availableWidth >= 1200.dp) 168.dp else 158.dp
    val approxCards = (contentWidth / (idealTile + 12.dp)).toInt().coerceIn(3, 8)
    val fitted = (contentWidth - 12.dp * approxCards) / (approxCards + 0.35f)
    return fitted.coerceIn(148.dp, 178.dp)
}

internal fun computeAdaptiveGridColumns(
    availableWidth: Dp,
    minCellWidth: Dp,
    horizontalPadding: Dp = 32.dp,
    spacing: Dp = 12.dp,
    minColumns: Int = 1,
    maxColumns: Int = 6,
): Int {
    val usable = (availableWidth - horizontalPadding).coerceAtLeast(minCellWidth)
    val count = ((usable + spacing) / (minCellWidth + spacing)).toInt()
    return count.coerceIn(minColumns, maxColumns)
}

/** Root window layout metrics provided by CurrentMusicApp. */
val LocalMusicWindowLayout = compositionLocalOf { MusicWindowLayout.Default }

/**
 * True when a screen is hosted inside a Master-Detail split view's detail pane
 * (e.g. Settings subpage on wide screens). Detail panes drop narrow centering caps
 * and omit redundant root back buttons.
 */
val LocalInSplitDetailPane = compositionLocalOf { false }

/** True when the user's profile avatar is docked in the right DuoSideRail instead of the Home header. */
val LocalSideRailAvatarDocked = compositionLocalOf { false }

/** True when the music platform switcher is docked in the middle of the right DuoSideRail. */
val LocalSideRailPlatformDocked = compositionLocalOf { false }

/** Live synced lyrics pill rendered in the wide Home top bar when the avatar is docked in the side rail. */
val LocalWideHeaderLyrics = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }
