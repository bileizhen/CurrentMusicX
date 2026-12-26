package io.github.currencortex.music.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Pure lyrics typography metric calculator used across Classic lyrics, Apple Music lyrics,
 * Karaoke rasterization, Cover preview, and Desktop floating island lyrics.
 *
 * Strictly preserves user-configured `lyricsFontSize`, `lyricsWeight`, `lyricsDisplay.fontWeight`,
 * `appleMusic.{lineSpacing,lineHeight}`, and `desktop.islandFontSize` while harmonizing leading,
 * optical tracking, auxiliary line ratios, and `includeFontPadding = false`.
 */
object LyricsTypographyMetrics {
    const val MIN_LYRICS_SIZE_SP: Float = 22f
    const val MAX_LYRICS_SIZE_SP: Float = 40f
    const val DEFAULT_LYRICS_SIZE_SP: Float = 30f

    const val MIN_DESKTOP_SIZE_SP: Float = 12f
    const val MAX_DESKTOP_SIZE_SP: Float = 32f
    const val MIN_DESKTOP_SUBTITLE_SIZE_SP: Float = 11f

    const val TRANSLATION_ALPHA: Float = 0.70f
    const val ROMANIZATION_ALPHA: Float = 0.56f
    const val COVER_PREVIEW_ALPHA: Float = 0.78f

    fun primarySizeSp(lyricsFontSize: Float): Float =
        lyricsFontSize.coerceIn(MIN_LYRICS_SIZE_SP, MAX_LYRICS_SIZE_SP)

    fun primaryLineHeightRatio(baseSizeSp: Float): Float =
        if (primarySizeSp(baseSizeSp) >= 36f) 1.22f else 1.26f

    fun primaryLineHeightSp(baseSizeSp: Float): Float {
        val base = primarySizeSp(baseSizeSp)
        return base * primaryLineHeightRatio(base)
    }

    fun primaryLetterSpacingEm(baseSizeSp: Float): Float {
        val base = primarySizeSp(baseSizeSp)
        return when {
            base >= 28f -> -0.015f
            base >= 24f -> -0.01f
            else -> 0f
        }
    }

    fun backgroundVocalSizeSp(baseSizeSp: Float): Float =
        (primarySizeSp(baseSizeSp) * 0.72f).coerceAtLeast(15f)

    fun backgroundVocalLineHeightSp(baseSizeSp: Float): Float =
        backgroundVocalSizeSp(baseSizeSp) * 1.28f

    fun backgroundVocalLetterSpacingEm(): Float = -0.005f

    fun translationSizeSp(baseSizeSp: Float): Float =
        (primarySizeSp(baseSizeSp) * 0.56f).coerceIn(13f, 20f)

    fun translationLineHeightSp(baseSizeSp: Float): Float =
        translationSizeSp(baseSizeSp) * 1.34f

    fun romanizationSizeSp(baseSizeSp: Float): Float =
        (primarySizeSp(baseSizeSp) * 0.48f).coerceIn(11.5f, 17f)

    fun romanizationLineHeightSp(baseSizeSp: Float): Float =
        romanizationSizeSp(baseSizeSp) * 1.30f

    fun romanizationLetterSpacingEm(): Float = 0.01f

    fun desktopPrimarySizeSp(desktopFontSize: Float): Float =
        desktopFontSize.coerceIn(MIN_DESKTOP_SIZE_SP, MAX_DESKTOP_SIZE_SP)

    fun desktopPrimaryLineHeightSp(desktopFontSize: Float): Float =
        desktopPrimarySizeSp(desktopFontSize) * 1.26f

    fun desktopPrimaryLetterSpacingEm(desktopFontSize: Float): Float =
        if (desktopPrimarySizeSp(desktopFontSize) >= 24f) -0.01f else 0f

    fun desktopSubtitleSizeSp(desktopFontSize: Float): Float =
        (desktopPrimarySizeSp(desktopFontSize) * 0.72f).coerceAtLeast(MIN_DESKTOP_SUBTITLE_SIZE_SP)

    fun desktopSubtitleLineHeightSp(desktopFontSize: Float): Float =
        desktopSubtitleSizeSp(desktopFontSize) * 1.30f

    /**
     * Caps WenKai weight at 500 (genuine bundled `lxgw_wenkai_medium`) unless the user explicitly
     * chose an extra-heavy weight (`> 600`), preventing smeared calligraphy strokes at default weights.
     */
    fun effectiveWeight(requestedWeight: Int, isWenkai: Boolean): FontWeight {
        val clamped = requestedWeight.coerceIn(400, 900)
        return if (isWenkai && clamped in 501..600) FontWeight.Medium else FontWeight(clamped)
    }

    fun effectiveSynthesis(requestedWeight: Int, isWenkai: Boolean): FontSynthesis {
        val clamped = requestedWeight.coerceIn(400, 900)
        return when {
            isWenkai -> if (clamped > 600) FontSynthesis.Weight else FontSynthesis.None
            clamped > 500 -> FontSynthesis.Weight
            else -> FontSynthesis.None
        }
    }

    fun primaryTextStyle(
        baseSizeSp: Float,
        fontFamily: FontFamily? = null,
        weight: FontWeight = FontWeight.Medium,
        isWenkai: Boolean = false,
        lineHeightMultiplier: Float? = null,
    ): TextStyle {
        val size = primarySizeSp(baseSizeSp)
        val effectiveWeight = effectiveWeight(weight.weight, isWenkai)
        val lineHeight = if (lineHeightMultiplier != null) {
            size * lineHeightMultiplier.coerceIn(0.9f, 1.8f)
        } else {
            primaryLineHeightSp(size)
        }
        return TextStyle(
            fontFamily = fontFamily,
            fontSize = size.sp,
            lineHeight = lineHeight.sp,
            letterSpacing = primaryLetterSpacingEm(size).em,
            fontWeight = effectiveWeight,
            fontSynthesis = effectiveSynthesis(weight.weight, isWenkai),
            fontFeatureSettings = buildOpenTypeFeatures(tabular = false, wenkai = isWenkai),
            lineBreak = LineBreak.Heading,
            platformStyle = MusicPlatformTextStyle,
            lineHeightStyle = MusicReadingLineHeightStyle,
        )
    }

    fun backgroundVocalTextStyle(
        baseSizeSp: Float,
        fontFamily: FontFamily? = null,
        primaryWeight: FontWeight = FontWeight.Medium,
        isWenkai: Boolean = false,
    ): TextStyle {
        val size = backgroundVocalSizeSp(baseSizeSp)
        val weight = FontWeight((primaryWeight.weight - 100).coerceIn(400, 600))
        return TextStyle(
            fontFamily = fontFamily,
            fontSize = size.sp,
            lineHeight = backgroundVocalLineHeightSp(baseSizeSp).sp,
            letterSpacing = backgroundVocalLetterSpacingEm().em,
            fontWeight = effectiveWeight(weight.weight, isWenkai),
            fontSynthesis = effectiveSynthesis(weight.weight, isWenkai),
            fontFeatureSettings = buildOpenTypeFeatures(tabular = false, wenkai = isWenkai),
            lineBreak = LineBreak.Heading,
            platformStyle = MusicPlatformTextStyle,
            lineHeightStyle = MusicReadingLineHeightStyle,
        )
    }

    fun translationTextStyle(
        baseSizeSp: Float,
        fontFamily: FontFamily? = null,
        primaryWeight: FontWeight = FontWeight.Medium,
        isWenkai: Boolean = false,
    ): TextStyle {
        val size = translationSizeSp(baseSizeSp)
        // Translation should never be heavier than the primary lyric line.
        val weight = if (primaryWeight.weight >= 600) FontWeight.Medium else FontWeight.Normal
        return TextStyle(
            fontFamily = fontFamily,
            fontSize = size.sp,
            lineHeight = translationLineHeightSp(baseSizeSp).sp,
            letterSpacing = 0.em,
            fontWeight = weight,
            fontSynthesis = if (isWenkai) FontSynthesis.None else null,
            fontFeatureSettings = buildOpenTypeFeatures(tabular = false, wenkai = isWenkai),
            lineBreak = LineBreak.Paragraph,
            platformStyle = MusicPlatformTextStyle,
            lineHeightStyle = MusicReadingLineHeightStyle,
        )
    }

    fun romanizationTextStyle(
        baseSizeSp: Float,
        fontFamily: FontFamily? = null,
        isWenkai: Boolean = false,
    ): TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = romanizationSizeSp(baseSizeSp).sp,
        lineHeight = romanizationLineHeightSp(baseSizeSp).sp,
        letterSpacing = romanizationLetterSpacingEm().em,
        fontWeight = FontWeight.Normal,
        fontSynthesis = if (isWenkai) FontSynthesis.None else null,
        fontFeatureSettings = buildOpenTypeFeatures(tabular = false, wenkai = isWenkai),
        lineBreak = LineBreak.Simple,
        platformStyle = MusicPlatformTextStyle,
        lineHeightStyle = MusicUiLineHeightStyle,
    )

    fun coverPreviewStyle(
        fontFamily: FontFamily? = null,
        isWenkai: Boolean = false,
    ): TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.em,
        fontWeight = FontWeight.Medium,
        fontSynthesis = if (isWenkai) FontSynthesis.None else null,
        fontFeatureSettings = buildOpenTypeFeatures(tabular = false, wenkai = isWenkai),
        lineBreak = LineBreak.Simple,
        platformStyle = MusicPlatformTextStyle,
        lineHeightStyle = MusicUiLineHeightStyle,
    )

    fun desktopPrimaryStyle(
        desktopFontSize: Float,
        fontFamily: FontFamily? = null,
        weight: FontWeight = FontWeight.Medium,
        isWenkai: Boolean = false,
    ): TextStyle {
        val size = desktopPrimarySizeSp(desktopFontSize)
        return TextStyle(
            fontFamily = fontFamily,
            fontSize = size.sp,
            lineHeight = desktopPrimaryLineHeightSp(size).sp,
            letterSpacing = desktopPrimaryLetterSpacingEm(size).em,
            fontWeight = effectiveWeight(weight.weight, isWenkai),
            fontSynthesis = effectiveSynthesis(weight.weight, isWenkai),
            fontFeatureSettings = buildOpenTypeFeatures(tabular = false, wenkai = isWenkai),
            lineBreak = LineBreak.Simple,
            platformStyle = MusicPlatformTextStyle,
            lineHeightStyle = MusicUiLineHeightStyle,
        )
    }

    fun desktopSubtitleStyle(
        desktopFontSize: Float,
        fontFamily: FontFamily? = null,
        isWenkai: Boolean = false,
    ): TextStyle {
        val size = desktopSubtitleSizeSp(desktopFontSize)
        return TextStyle(
            fontFamily = fontFamily,
            fontSize = size.sp,
            lineHeight = desktopSubtitleLineHeightSp(desktopFontSize).sp,
            letterSpacing = 0.em,
            fontWeight = FontWeight.Normal,
            fontSynthesis = if (isWenkai) FontSynthesis.None else null,
            fontFeatureSettings = buildOpenTypeFeatures(tabular = false, wenkai = isWenkai),
            lineBreak = LineBreak.Simple,
            platformStyle = MusicPlatformTextStyle,
            lineHeightStyle = MusicUiLineHeightStyle,
        )
    }

    fun desktopIslandTitleStyle(fontFamily: FontFamily? = null): TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.01.em,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "kern",
        lineBreak = LineBreak.Simple,
        platformStyle = MusicPlatformTextStyle,
        lineHeightStyle = MusicUiLineHeightStyle,
    )

    fun desktopIslandArtistStyle(fontFamily: FontFamily? = null): TextStyle = TextStyle(
        fontFamily = fontFamily,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.01.em,
        fontWeight = FontWeight.Normal,
        fontFeatureSettings = "kern",
        lineBreak = LineBreak.Simple,
        platformStyle = MusicPlatformTextStyle,
        lineHeightStyle = MusicUiLineHeightStyle,
    )
}

/**
 * Text, punctuation, and numeric-unit formatting helpers implementing cuvii.dev/notes/zh/typography/:
 * - Bind numeric values and units with non-breaking spaces (`\u00A0`) to prevent orphan units.
 * - Strip trailing full-width periods (`。`) from centered titles/headers to eliminate -0.25em leftward optical shift.
 * - Standardize metadata separators on `" · "` and remaining time prefixes on true typographic minus (`−`).
 */
object MusicTextFormat {
    const val NBSP: Char = '\u00A0'
    const val METADATA_SEPARATOR: String = " · "
    const val MINUS_SIGN: Char = '\u2212'

    /** Binds a numeric value and its unit with a non-breaking space (e.g., `42\u00A0首`, `320\u00A0kbps`). */
    fun valueWithUnit(value: Any, unit: String): String {
        val cleanUnit = unit.trim()
        return if (cleanUnit.isEmpty()) value.toString() else "$value$NBSP$cleanUnit"
    }

    /** Joins non-blank metadata fragments with the standard `" · "` middle-dot separator. */
    fun joinMetadata(vararg parts: String?): String =
        parts.asSequence().mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.joinToString(METADATA_SEPARATOR)

    /** Joins non-blank metadata fragments with the standard `" · "` middle-dot separator. */
    fun joinMetadata(parts: Iterable<String?>): String =
        parts.asSequence().mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.joinToString(METADATA_SEPARATOR)

    /**
     * Removes trailing full-width Chinese periods (`。`) from centered titles, dialog headers,
     * and short labels so the right-hand empty half of `。` never visually shifts the line left.
     * Leaves question marks, exclamation marks, ellipses, and ASCII abbreviations untouched.
     */
    fun stripTrailingTitlePeriod(text: String): String =
        text.trimEnd().trimEnd('。').trimEnd()

    /**
     * Formats audio technical specs with non-breaking unit spaces and consistent separators,
     * e.g. `"FLAC · 24\u00A0bit / 96\u00A0kHz"` or `"MP3 · 320\u00A0kbps"`.
     */
    fun formatAudioSpec(
        format: String? = null,
        bitDepth: Int? = null,
        sampleRateKhz: Number? = null,
        bitrateKbps: Int? = null,
    ): String {
        val pcmParts = buildList {
            bitDepth?.takeIf { it > 0 }?.let { add(valueWithUnit(it, "bit")) }
            sampleRateKhz?.takeIf { it.toDouble() > 0.0 }?.let { add(valueWithUnit(formatCleanDecimal(it), "kHz")) }
        }
        val detail = when {
            pcmParts.isNotEmpty() -> pcmParts.joinToString(" / ")
            bitrateKbps != null && bitrateKbps > 0 -> valueWithUnit(bitrateKbps, "kbps")
            else -> null
        }
        return joinMetadata(format, detail)
    }

    /** Prefixes a formatted remaining playback duration with the typographic minus sign (`−3:45`). */
    fun formatRemainingTime(formattedDuration: String): String {
        val trimmed = formattedDuration.trim()
        if (trimmed.isEmpty() || trimmed == "0:00" || trimmed == "00:00") return trimmed
        if (trimmed.startsWith(MINUS_SIGN)) return trimmed
        return "$MINUS_SIGN${trimmed.removePrefix("-")}"
    }

    private fun formatCleanDecimal(value: Number): String {
        val asDouble = value.toDouble()
        val asLong = asDouble.toLong()
        return if (asDouble == asLong.toDouble()) asLong.toString() else value.toString()
    }
}
