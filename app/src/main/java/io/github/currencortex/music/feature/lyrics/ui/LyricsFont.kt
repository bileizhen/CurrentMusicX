package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import io.github.currencortex.music.data.settings.LyricsFont
import io.github.currencortex.music.data.settings.LyricsWeight
import io.github.currencortex.music.data.settings.MusicSettings
import io.github.currencortex.music.ui.theme.LyricsTypographyMetrics
import io.github.currencortex.music.ui.theme.WenkaiFontFamily
import io.github.currencortex.music.ui.theme.rememberCustomFont

/** Follow the device's default typeface unless the user imports a custom font. */
val LyricsFontFamily: FontFamily = FontFamily.Default

/** Shared two-weight LXGW WenKai family reused with global appearance to avoid duplicate loading. */
val WenkaiLyricsFontFamily: FontFamily
    get() = WenkaiFontFamily

val LocalLyricsFont = staticCompositionLocalOf<FontFamily> { LyricsFontFamily }

@Composable
fun rememberLyricsFont(settings: MusicSettings): FontFamily {
    val imported = rememberCustomFont(settings.lyricsFontFile)
    return when (settings.lyricsFont) {
        LyricsFont.SYSTEM -> LyricsFontFamily
        LyricsFont.WENKAI -> WenkaiLyricsFontFamily
        LyricsFont.IMPORTED -> imported ?: LyricsFontFamily
    }
}

@Composable
fun currentLyricsFontFamily(): FontFamily = LocalLyricsFont.current

@Composable
fun isWenkaiLyricsFont(): Boolean = LocalLyricsFont.current === WenkaiFontFamily

internal fun isWenkaiLyricsFontFamily(fontFamily: FontFamily?): Boolean =
    fontFamily === WenkaiFontFamily

// Preserve user lyrics weight mode & strength (400..900).
fun lyricsFontWeight(mode: LyricsWeight, current: Boolean, strength: Int = 500): FontWeight =
    if (mode.isBold(current)) FontWeight(strength.coerceIn(400, 900)) else FontWeight.Normal

/** Optical weight resolution protecting WenKai calligraphy from faux bold at default weights. */
fun lyricsEffectiveFontWeight(
    mode: LyricsWeight,
    current: Boolean,
    strength: Int = 500,
    isWenkai: Boolean = false,
): FontWeight = if (mode.isBold(current)) {
    LyricsTypographyMetrics.effectiveWeight(strength, isWenkai)
} else {
    FontWeight.Normal
}

fun lyricsFontSynthesis(weight: FontWeight, isWenkai: Boolean = false): FontSynthesis =
    LyricsTypographyMetrics.effectiveSynthesis(weight.weight, isWenkai)
