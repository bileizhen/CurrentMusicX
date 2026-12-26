package io.github.currencortex.music.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.suqi8.coui.kmp.theme.TextStyles
import kotlin.math.ceil

/**
 * Optical capabilities of the active app typeface.
 * Drives continuous variable-weight selection, dark-mode halation compensation,
 * OpenType feature selection (`chws`), font synthesis safety, and small-size x-height floors.
 */
enum class FontOpticalProfile {
    /** System default (Roboto + Noto Sans CJK) or named system font family. */
    SYSTEM,
    /** Bundled variable OPPO Sans (`wght` 100..700, native `tnum` & `kern`, 51.8% x-height). */
    OPPO_SANS_VAR,
    /** Bundled static 2-weight LXGW WenKai (400 + 500, 46.8% x-height, native `chws`). */
    WENKAI,
    /** User-imported `.font` file with an SFNT `fvar` `wght` axis. */
    IMPORTED_VAR,
    /** User-imported static `.font` file without a variable weight axis. */
    IMPORTED_STATIC;

    val supportsVariableWeight: Boolean
        get() = this == OPPO_SANS_VAR || this == IMPORTED_VAR

    val isWenkai: Boolean
        get() = this == WENKAI

    val needsWeightSynthesis: Boolean
        get() = this == IMPORTED_STATIC
}

/** Eliminates legacy Android font padding so baselines and CJK/Latin fallbacks align optically. */
val MusicPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)

/** Centers single-line / compact UI text vertically inside its explicit line-height box. */
val MusicUiLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

/** Proportional vertical distribution for multi-line CJK + Latin reading paragraphs. */
val MusicReadingLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Proportional,
    trim = LineHeightStyle.Trim.None,
)

/**
 * Semantic ink hierarchy for dark-media and blurred-artwork surfaces (Player, Posters, Widgets).
 * Standard UI surfaces should use `COUITheme.colorScheme.labelPrimary / labelSecondaryVariant / labelTertiary`.
 */
object MusicInk {
    /** Primary titles and prominent controls over dark media scrims. */
    val MediaPrimary: Color = Color.White

    /** Soft white for long-form lyrics or body copy over dark surfaces to soften OLED halation. */
    val MediaReadingPrimary: Color = Color(0xF7FFFFFF)

    /** Secondary metadata (artist, album, subtitles) over dark media — replaces muddy 0.55f alphas. */
    val MediaSecondary: Color = Color.White.copy(alpha = 0.72f)

    /** Tertiary readouts (elapsed/remaining timers, subtle counters) over dark media — replaces 0.48f. */
    val MediaTertiary: Color = Color.White.copy(alpha = 0.60f)

    /** Disabled ink on dark media surfaces. */
    val MediaDisabled: Color = Color.White.copy(alpha = 0.34f)

    /** High-contrast subtitle over artwork poster bottom gradient scrims. */
    val PosterSubtitle: Color = Color.White.copy(alpha = 0.82f)
}

/**
 * Proximity spacing and optimal reading-measure tokens derived from cuvii.dev/notes/zh/typography/.
 * Enforces asymmetric outer-to-inner ratios ("内紧外松") instead of uniform spacing and hairline dividers.
 */
object MusicTypographySpacing {
    /** Maximum line measure for multi-line prose on wide/tablet layouts (~40ic CJK / ~65ch Latin). */
    val ProseMaxWidth: Dp = 640.dp

    /** Tight inner gap binding a track title to its immediate subtitle (`SongRow`). */
    val InnerGapTight: Dp = 2.dp

    /** Default inner gap inside title + summary pairs (`SettingsPreference`, cards). */
    val InnerGapDefault: Dp = 4.dp

    /** Generous inner gap inside dialogs (title to summary) and hero header stacks. */
    val InnerGapLoose: Dp = 8.dp

    /** Outer separation above a section header to break cleanly from the preceding section. */
    val SectionGapAbove: Dp = 22.dp

    /** Inner separation below a section header so it binds tightly to its own content (>= 2.5:1 ratio). */
    val SectionGapBelow: Dp = 8.dp

    /** Outer separation between distinct setting/list groups without decorative hairline dividers. */
    val GroupGap: Dp = 20.dp
}

/**
 * Layer 2 semantic typography tokens for all CurrentMusic product, playback, dialog, and numeric surfaces.
 * Consumed via [MusicTheme.typography] (`LocalMusicTypography.current`).
 */
@Immutable
data class CurrentMusicTypography(
    // A. Display, Hero & Page Structure
    val heroDisplay: TextStyle,
    val pageTitle: TextStyle,
    val sectionTitle: TextStyle,
    val subsectionTitle: TextStyle,
    val dialogTitle: TextStyle,
    val cardPosterTitle: TextStyle,
    val cardTitle: TextStyle,

    // B. Track, Artist & Music List Hierarchy (1sp precision band)
    val playerTitle: TextStyle,
    val playerArtist: TextStyle,
    val playerHeaderTitle: TextStyle,
    val playerHeaderArtist: TextStyle,
    val trackTitle: TextStyle,
    val trackTitleCompact: TextStyle,
    val trackSubtitle: TextStyle,
    val miniPlayerTitle: TextStyle,
    val miniPlayerSubtitle: TextStyle,
    val wideHeaderLyric: TextStyle,
    val wideHeaderMeta: TextStyle,

    // C. Body, Reading Prose, Settings & Dialogs
    val bodyPrimary: TextStyle,
    val bodyReading: TextStyle,
    val bodySecondary: TextStyle,
    val bodyCompact: TextStyle,
    val preferenceTitle: TextStyle,
    val preferenceSummary: TextStyle,

    // D. Controls, Navigation, Badges & Chips
    val buttonPrimary: TextStyle,
    val buttonSecondary: TextStyle,
    val actionLink: TextStyle,
    val navLabel: TextStyle,
    val chipLabel: TextStyle,
    val badgeMicro: TextStyle,
    val overline: TextStyle,

    // E. Tabular Numerics & Technical Mono (tnum, lnum mandatory)
    val numericTimer: TextStyle,
    val numericCounter: TextStyle,
    val numericBadge: TextStyle,
    val numericRank: TextStyle,
    val numericStat: TextStyle,
    val codeInline: TextStyle,

    val fontProfile: FontOpticalProfile,
    val isDark: Boolean,
) {
    /** Complete token map for automated invariant audits and diagnostics. */
    fun allTokens(): Map<String, TextStyle> = linkedMapOf(
        "heroDisplay" to heroDisplay,
        "pageTitle" to pageTitle,
        "sectionTitle" to sectionTitle,
        "subsectionTitle" to subsectionTitle,
        "dialogTitle" to dialogTitle,
        "cardPosterTitle" to cardPosterTitle,
        "cardTitle" to cardTitle,
        "playerTitle" to playerTitle,
        "playerArtist" to playerArtist,
        "playerHeaderTitle" to playerHeaderTitle,
        "playerHeaderArtist" to playerHeaderArtist,
        "trackTitle" to trackTitle,
        "trackTitleCompact" to trackTitleCompact,
        "trackSubtitle" to trackSubtitle,
        "miniPlayerTitle" to miniPlayerTitle,
        "miniPlayerSubtitle" to miniPlayerSubtitle,
        "wideHeaderLyric" to wideHeaderLyric,
        "wideHeaderMeta" to wideHeaderMeta,
        "bodyPrimary" to bodyPrimary,
        "bodyReading" to bodyReading,
        "bodySecondary" to bodySecondary,
        "bodyCompact" to bodyCompact,
        "preferenceTitle" to preferenceTitle,
        "preferenceSummary" to preferenceSummary,
        "buttonPrimary" to buttonPrimary,
        "buttonSecondary" to buttonSecondary,
        "actionLink" to actionLink,
        "navLabel" to navLabel,
        "chipLabel" to chipLabel,
        "badgeMicro" to badgeMicro,
        "overline" to overline,
        "numericTimer" to numericTimer,
        "numericCounter" to numericCounter,
        "numericBadge" to numericBadge,
        "numericRank" to numericRank,
        "numericStat" to numericStat,
        "codeInline" to codeInline,
    )

    /** Tabular-figure tokens that must always advertise OpenType `tnum`. */
    fun tabularTokens(): Map<String, TextStyle> = linkedMapOf(
        "badgeMicro" to badgeMicro,
        "overline" to overline,
        "numericTimer" to numericTimer,
        "numericCounter" to numericCounter,
        "numericBadge" to numericBadge,
        "numericRank" to numericRank,
        "numericStat" to numericStat,
        "codeInline" to codeInline,
    )
}

val LocalMusicTypography = staticCompositionLocalOf {
    buildCurrentMusicTypography(fontFamily = null, profile = FontOpticalProfile.SYSTEM, isDark = false)
}

/** Primary Compose entry point for CurrentMusic's semantic typography and ink system. */
object MusicTheme {
    val typography: CurrentMusicTypography
        @Composable @ReadOnlyComposable get() = LocalMusicTypography.current
}

/**
 * Pure builder for Layer 1 calibrated COUI 2.1.0 [TextStyles] (all 20 slots).
 * Safe for both Compose runtime and pure JVM unit tests.
 */
fun buildCurrentMusicCouiTextStyles(
    fontFamily: FontFamily?,
    profile: FontOpticalProfile,
    isDark: Boolean,
): TextStyles {
    fun slot(
        sizeSp: Float,
        lineHeightSp: Float,
        trackingEm: Float,
        lightWeight: Int,
        darkWeight: Int,
        lineBreak: LineBreak,
        reading: Boolean = false,
        tabular: Boolean = false,
    ): TextStyle = calibratedTextStyle(
        sizeSp = sizeSp,
        lineHeightSp = lineHeightSp,
        trackingEm = trackingEm,
        lightWeight = lightWeight,
        darkWeight = darkWeight,
        lineBreak = lineBreak,
        fontFamily = fontFamily,
        profile = profile,
        isDark = isDark,
        reading = reading,
        tabular = tabular,
    )

    return TextStyles(
        displayL = slot(56f, 62f, -0.03f, 600, 560, LineBreak.Heading),
        display = slot(44f, 48f, -0.03f, 600, 560, LineBreak.Heading),
        displayM = slot(36f, 42f, -0.025f, 600, 560, LineBreak.Heading),
        displayS = slot(30f, 36f, -0.022f, 600, 560, LineBreak.Heading),
        displayXS = slot(24f, 30f, -0.02f, 600, 560, LineBreak.Heading),
        headlineL = slot(26f, 33f, -0.02f, 600, 560, LineBreak.Heading),
        headlineM = slot(20f, 27f, -0.015f, 600, 560, LineBreak.Heading),
        headlineS = slot(18f, 24f, -0.012f, 550, 550, LineBreak.Heading),
        headlineXS = slot(16f, 22f, -0.008f, 550, 500, LineBreak.Heading),
        bodyXL = slot(16f, 24f, 0f, 430, 400, LineBreak.Paragraph, reading = true),
        bodyL = slot(15f, 23f, 0f, 430, 400, LineBreak.Paragraph, reading = true),
        bodyM = slot(14f, 21f, 0f, 400, 400, LineBreak.Paragraph, reading = true),
        bodyS = slot(13f, 19f, 0f, 400, 400, LineBreak.Paragraph, reading = true),
        bodyXS = slot(12f, 17f, 0f, 400, 400, LineBreak.Simple),
        buttonL = slot(15f, 20f, 0f, 550, 500, LineBreak.Simple),
        buttonM = slot(14f, 18f, 0f, 550, 500, LineBreak.Simple),
        buttonS = slot(12f, 16f, 0.01f, 550, 500, LineBreak.Simple),
        description = slot(12f, 17f, 0f, 400, 400, LineBreak.Paragraph, reading = true),
        caption = slot(11f, 15f, 0.01f, 400, 400, LineBreak.Simple),
        tag = slot(10f, 13f, 0.06f, 600, 550, LineBreak.Simple, tabular = true),
    )
}

@Composable
fun rememberCurrentMusicCouiTextStyles(
    fontFamily: FontFamily?,
    profile: FontOpticalProfile,
    isDark: Boolean,
): TextStyles = remember(fontFamily, profile, isDark) {
    buildCurrentMusicCouiTextStyles(fontFamily, profile, isDark)
}

/**
 * Pure builder for Layer 2 [CurrentMusicTypography] (all 37 semantic tokens).
 * Safe for both Compose runtime and pure JVM unit tests.
 */
fun buildCurrentMusicTypography(
    fontFamily: FontFamily?,
    profile: FontOpticalProfile,
    isDark: Boolean,
): CurrentMusicTypography {
    fun token(
        sizeSp: Float,
        lineHeightSp: Float,
        trackingEm: Float,
        lightWeight: Int,
        darkWeight: Int,
        lineBreak: LineBreak,
        reading: Boolean = false,
        tabular: Boolean = false,
        overrideFamily: FontFamily? = fontFamily,
        overrideProfile: FontOpticalProfile = profile,
    ): TextStyle = calibratedTextStyle(
        sizeSp = sizeSp,
        lineHeightSp = lineHeightSp,
        trackingEm = trackingEm,
        lightWeight = lightWeight,
        darkWeight = darkWeight,
        lineBreak = lineBreak,
        fontFamily = overrideFamily,
        profile = overrideProfile,
        isDark = isDark,
        reading = reading,
        tabular = tabular,
    )

    return CurrentMusicTypography(
        // A. Display, Hero & Page Structure
        heroDisplay = token(30f, 36f, -0.025f, 600, 560, LineBreak.Heading),
        pageTitle = token(24f, 30f, -0.02f, 600, 560, LineBreak.Heading),
        sectionTitle = token(18f, 24f, -0.012f, 600, 560, LineBreak.Heading),
        subsectionTitle = token(16f, 22f, -0.008f, 600, 550, LineBreak.Heading),
        dialogTitle = token(19f, 26f, -0.015f, 600, 560, LineBreak.Heading),
        cardPosterTitle = token(18f, 23f, -0.015f, 600, 600, LineBreak.Heading),
        cardTitle = token(14f, 19f, -0.005f, 550, 500, LineBreak.Heading),

        // B. Track, Artist & Music List Hierarchy
        playerTitle = token(24f, 30f, -0.02f, 600, 600, LineBreak.Simple),
        playerArtist = token(16f, 22f, -0.005f, 450, 400, LineBreak.Simple),
        playerHeaderTitle = token(16f, 21f, -0.008f, 600, 560, LineBreak.Simple),
        playerHeaderArtist = token(13f, 18f, 0f, 400, 400, LineBreak.Simple),
        trackTitle = token(15f, 21f, -0.005f, 520, 500, LineBreak.Simple),
        trackTitleCompact = token(14f, 19f, -0.004f, 520, 500, LineBreak.Simple),
        trackSubtitle = token(12f, 17f, 0f, 400, 400, LineBreak.Simple),
        miniPlayerTitle = token(14f, 18f, -0.004f, 520, 500, LineBreak.Simple),
        miniPlayerSubtitle = token(11.5f, 15f, 0.005f, 400, 400, LineBreak.Simple),
        wideHeaderLyric = token(13f, 17f, 0f, 500, 500, LineBreak.Simple),
        wideHeaderMeta = token(11f, 14f, 0.01f, 400, 400, LineBreak.Simple),

        // C. Body, Reading Prose, Settings & Dialogs
        bodyPrimary = token(15f, 24f, 0f, 430, 400, LineBreak.Paragraph, reading = true),
        bodyReading = token(15f, 26f, 0f, 430, 400, LineBreak.Paragraph, reading = true),
        bodySecondary = token(14f, 21f, 0f, 400, 400, LineBreak.Paragraph, reading = true),
        bodyCompact = token(13f, 19f, 0f, 400, 400, LineBreak.Paragraph, reading = true),
        preferenceTitle = token(15f, 21f, -0.004f, 450, 450, LineBreak.Simple),
        preferenceSummary = token(13f, 18f, 0f, 400, 400, LineBreak.Paragraph, reading = true),

        // D. Controls, Navigation, Badges & Chips
        buttonPrimary = token(15f, 20f, 0f, 550, 500, LineBreak.Simple),
        buttonSecondary = token(14f, 18f, 0f, 520, 500, LineBreak.Simple),
        actionLink = token(13f, 18f, 0f, 520, 500, LineBreak.Simple),
        navLabel = token(11f, 14f, 0.01f, 520, 500, LineBreak.Simple),
        chipLabel = token(12f, 16f, 0.01f, 520, 500, LineBreak.Simple),
        badgeMicro = token(10f, 13f, 0.06f, 600, 560, LineBreak.Simple, tabular = true),
        overline = token(11f, 15f, 0.08f, 600, 550, LineBreak.Simple, tabular = true),

        // E. Tabular Numerics & Technical Mono
        numericTimer = token(11f, 14f, 0.02f, 500, 450, LineBreak.Simple, tabular = true),
        numericCounter = token(12f, 16f, 0f, 500, 450, LineBreak.Simple, tabular = true),
        numericBadge = token(10f, 12f, 0f, 600, 550, LineBreak.Simple, tabular = true),
        numericRank = token(15f, 20f, -0.01f, 600, 560, LineBreak.Simple, tabular = true),
        numericStat = token(28f, 32f, -0.025f, 600, 560, LineBreak.Simple, tabular = true),
        // Inline monospace scaled to ~0.87x of 15sp body (cuvii InlineCodePairingFigure).
        codeInline = token(
            sizeSp = 13f,
            lineHeightSp = 19f,
            trackingEm = 0f,
            lightWeight = 400,
            darkWeight = 400,
            lineBreak = LineBreak.Simple,
            tabular = true,
            overrideFamily = FontFamily.Monospace,
            overrideProfile = FontOpticalProfile.SYSTEM,
        ),

        fontProfile = profile,
        isDark = isDark,
    )
}

@Composable
fun rememberCurrentMusicTypography(
    fontFamily: FontFamily?,
    profile: FontOpticalProfile,
    isDark: Boolean,
): CurrentMusicTypography = remember(fontFamily, profile, isDark) {
    buildCurrentMusicTypography(fontFamily, profile, isDark)
}

internal fun calibratedTextStyle(
    sizeSp: Float,
    lineHeightSp: Float,
    trackingEm: Float,
    lightWeight: Int,
    darkWeight: Int,
    lineBreak: LineBreak,
    fontFamily: FontFamily?,
    profile: FontOpticalProfile,
    isDark: Boolean,
    reading: Boolean = false,
    tabular: Boolean = false,
): TextStyle {
    // WenKai's x-height (46.8%) is ~10% smaller than OPPO Sans / Roboto; lift micro tokens
    // (<= 12sp) by +0.5sp with proportional leading so small labels never fall below legibility.
    val wenkaiMicroLift = profile.isWenkai && sizeSp <= 12f
    val effectiveSizeSp = if (wenkaiMicroLift) sizeSp + 0.5f else sizeSp
    val effectiveLineHeightSp = if (wenkaiMicroLift) {
        val scaled = effectiveSizeSp * (lineHeightSp / sizeSp)
        ceil(scaled * 2f) / 2f
    } else {
        lineHeightSp
    }

    // In dark mode on non-variable system fonts, slightly open tracking on small text (<= 12sp)
    // to counteract OLED halation closing letter counters.
    val darkMicroTrackingLift = if (isDark && profile == FontOpticalProfile.SYSTEM && sizeSp <= 12f) {
        0.004f
    } else {
        0f
    }
    val effectiveTrackingEm = trackingEm + darkMicroTrackingLift

    val effectiveWeight = resolveOpticalWeight(lightWeight, darkWeight, profile, isDark)
    val features = buildOpenTypeFeatures(tabular = tabular, wenkai = profile.isWenkai)
    val synthesis = when (profile) {
        FontOpticalProfile.WENKAI -> FontSynthesis.None
        FontOpticalProfile.OPPO_SANS_VAR, FontOpticalProfile.IMPORTED_VAR -> FontSynthesis.Style
        FontOpticalProfile.IMPORTED_STATIC -> FontSynthesis.Weight
        FontOpticalProfile.SYSTEM -> null
    }

    return TextStyle(
        fontFamily = fontFamily,
        fontSize = effectiveSizeSp.sp,
        lineHeight = effectiveLineHeightSp.sp,
        letterSpacing = effectiveTrackingEm.em,
        fontWeight = effectiveWeight,
        fontSynthesis = synthesis,
        fontFeatureSettings = features,
        lineBreak = lineBreak,
        platformStyle = MusicPlatformTextStyle,
        lineHeightStyle = if (reading) MusicReadingLineHeightStyle else MusicUiLineHeightStyle,
    )
}

internal fun resolveOpticalWeight(
    lightWeight: Int,
    darkWeight: Int,
    profile: FontOpticalProfile,
    isDark: Boolean,
): FontWeight {
    val target = if (isDark) darkWeight else lightWeight
    return when (profile) {
        FontOpticalProfile.OPPO_SANS_VAR, FontOpticalProfile.IMPORTED_VAR -> FontWeight(target.coerceIn(100, 900))
        FontOpticalProfile.WENKAI -> if (target >= 480) FontWeight.Medium else FontWeight.Normal
        FontOpticalProfile.SYSTEM, FontOpticalProfile.IMPORTED_STATIC -> when {
            target >= 560 -> FontWeight.SemiBold
            target >= 480 -> FontWeight.Medium
            else -> FontWeight.Normal
        }
    }
}

internal fun buildOpenTypeFeatures(tabular: Boolean, wenkai: Boolean): String = buildString {
    if (tabular) append("tnum, lnum, ")
    append("kern")
    if (wenkai) append(", chws")
}
