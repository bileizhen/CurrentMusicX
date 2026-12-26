package io.github.currencortex.music.feature.lyrics.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.lyrics.ui.currentLyricsFontFamily
import io.github.currencortex.music.feature.lyrics.ui.isWenkaiLyricsFont
import io.github.currencortex.music.ui.component.listeningPairArtworkAspectRatio
import io.github.currencortex.music.ui.theme.LocalAppearanceFontProfile
import io.github.currencortex.music.ui.theme.LocalCustomFont
import io.github.currencortex.music.ui.theme.LyricsTypographyMetrics

internal data class DesktopIslandSize(val width: Float, val metadata: Dp, val headingWidth: Float)

internal fun desktopIslandTitleStyle(fontFamily: FontFamily? = null): TextStyle =
    LyricsTypographyMetrics.desktopIslandTitleStyle(fontFamily)

internal fun desktopIslandArtistStyle(fontFamily: FontFamily? = null): TextStyle =
    LyricsTypographyMetrics.desktopIslandArtistStyle(fontFamily)

/** Measure once per cue/style, never from word-progress frames or the current window width. */
@Composable internal fun rememberIslandSize(song: Song?, text: String, font: Float, compact: Boolean,
    editing: Boolean, translation: String? = null, listeningPair: Boolean = false): DesktopIslandSize {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val lyricsFont = currentLyricsFontFamily()
    val isLyricsWenkai = isWenkaiLyricsFont()
    val customFont = LocalCustomFont.current
    val isAppWenkai = LocalAppearanceFontProfile.current.isWenkai
    val face by resolver.resolve(lyricsFont, fontWeight = FontWeight.Medium)
    return remember(song?.name, song?.artists, text, translation, font, compact, editing, density,
        face, customFont, isLyricsWenkai, isAppWenkai, listeningPair) {
        val artworkRatio = if (listeningPair) listeningPairArtworkAspectRatio else 1f
        fun width(value: String, style: TextStyle) = with(density) {
            measurer.measure(AnnotatedString(islandSingleLine(value)), style, softWrap = false, maxLines = 1).size.width.toDp().value
        }
        val name = song?.name?.takeIf(String::isNotBlank) ?: "CurrentMusic"
        val artist = song?.artists.orEmpty()
        val titleLayout = measurer.measure(AnnotatedString(islandSingleLine(name)), desktopIslandTitleStyle(customFont),
            softWrap = false, maxLines = 1)
        val artistLayout = measurer.measure(AnnotatedString(islandSingleLine(artist.ifBlank {
            if (song == null) "等待播放" else "未知歌手"
        })), desktopIslandArtistStyle(customFont), softWrap = false, maxLines = 1)
        // A subpixel lost between dp and physical pixels can ellipsize several otherwise
        // fitting characters. Give both shaped labels a small, explicit rounding margin.
        val metadataText = with(density) { maxOf(titleLayout.size.width, artistLayout.size.width).toDp().value } + 2f
        val metadata = (28f + metadataText).coerceIn(28f, 626f)
        val headingHeight = with(density) { (titleLayout.size.height + artistLayout.size.height).toDp().value } + 1f
        val headingCover = (maxOf(30f, headingHeight) - 8f).coerceAtLeast(22f)
        val headingWidth = (headingCover * artworkRatio + desktopIslandCoverGap.value + metadataText + 14f)
            .coerceIn(if (editing) 240f else 48f, 640f)
        val primaryStyle = LyricsTypographyMetrics.desktopPrimaryStyle(font, lyricsFont, FontWeight.Medium, isLyricsWenkai)
        val subtitleStyle = LyricsTypographyMetrics.desktopSubtitleStyle(font, customFont, isAppWenkai)
        val lyricWidth = width(text, if (compact) islandFpsStyle(font, Color.White) else primaryStyle)
        val subtitleWidth = if (compact || translation.isNullOrBlank()) 0f else width(translation, subtitleStyle)
        val primaryHeight = with(density) { measurer.measure(AnnotatedString(islandSingleLine(text)), primaryStyle,
            softWrap = false, maxLines = 1).size.height.toDp().value }
        val subtitleHeight = if (compact || translation.isNullOrBlank()) 0f else with(density) {
            measurer.measure(AnnotatedString(islandSingleLine(translation)), subtitleStyle,
                softWrap = false, maxLines = 1).size.height.toDp().value + desktopLineSpacing().value + desktopIslandTranslationBottomPadding.value
        }
        val cover = if (compact) 22f else (maxOf(30f, primaryHeight + desktopEffectPadding().value * 2 + subtitleHeight) - 8f).coerceAtLeast(22f)
        // Match the frame's 2 dp outer + 5 dp inner horizontal insets exactly.
        // Extra spare width would get centered around the paragraph and widen its 6 dp gap.
        val textPadding = if (compact) 12f else desktopEffectPadding().value * 2
        val preferred = cover * artworkRatio + desktopIslandCoverGap.value + desktopIslandProgressWidth.value +
            maxOf(lyricWidth, subtitleWidth) + textPadding + 14f - desktopIslandLyricInset.value * 2
        DesktopIslandSize(preferred.coerceIn(if (editing) 240f else 48f, 640f), metadata.dp, headingWidth)
    }
}
