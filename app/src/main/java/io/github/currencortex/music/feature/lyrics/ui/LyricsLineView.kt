package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import kotlin.math.ceil
import kotlin.math.roundToInt
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import io.github.currencortex.music.data.settings.LyricsWeight
import io.github.currencortex.music.data.settings.LyricsDisplayOptions
import io.github.currencortex.music.data.settings.KaraokeScope
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.ui.theme.LyricsTypographyMetrics
import io.github.currencortex.music.ui.theme.MusicInk

@Composable internal fun LyricsLineView(line: LyricLine, index: Int, position: State<Long>, focused: Boolean,
    resting: Boolean, distance: Int, canSeek: Boolean, onSeek: (Long) -> Unit, translation: Boolean,
    romanization: Boolean, wordAnimation: Boolean, effects: Boolean, fontSize: Float, weightMode: LyricsWeight,
    display: LyricsDisplayOptions, monetTone: MonetTone, browsing: Boolean = false,
    browseFocused: Boolean = false, playingWhileBrowsing: Boolean = false, scrubbing: Boolean = false,
    rhythmGlow: State<Float>? = null, onLineAction: () -> Unit) {
    val mainFocused by remember(line, position) {
        derivedStateOf { position.value >= line.startTimeMs && position.value < line.endTimeMs }
    }
    Box(Modifier.fillMaxWidth().testTag("lyric_line_$index").semantics { selected = focused }
        .lyricsBrowseRowHighlight(
            focused = browsing && browseFocused,
            pressed = false,
            playingIndicator = browsing && playingWhileBrowsing,
            rightAligned = !display.centered && line.isDuet,
            motionEnabled = true,
            instant = scrubbing,
            outsetX = 10.dp,
            outsetY = 6.dp,
        )
        .lyricLineActions(canSeek, { onSeek(line.startTimeMs) }, onLineAction)) {
        // Keep the app's existing effective font size. Monet owns the independent track scale outside.
        Column(Modifier.fillMaxWidth().layout { measurable, constraints ->
            val width = (constraints.maxWidth / 1.12f).roundToInt()
            val child = measurable.measure(constraints.copy(minWidth = minOf(constraints.minWidth, width), maxWidth = width))
            val height = ceil(child.height * 1.12f).toInt()
            layout(constraints.maxWidth, height) {
                child.placeRelative(if (display.centered) (constraints.maxWidth - child.width) / 2
                    else if (line.isDuet) constraints.maxWidth - child.width else 0, (height - child.height) / 2)
            }
        }.graphicsLayer {
            scaleX = 1.12f; scaleY = 1.12f
            transformOrigin = TransformOrigin(if (display.centered) .5f else if (line.isDuet) 1f else 0f, .5f)
        }) {
            LyricsVocalView(line, position, mainFocused, resting, translation, romanization, wordAnimation,
                fontSize, weightMode, display, effects, distance,
                isBackground = line.isBackground,
                vocalModifier = Modifier.testTag("lyric_vocal_$index"), monetTone = monetTone,
                browsing = browsing,
                rhythmGlow = rhythmGlow.takeIf { line.roles.any { role -> role.equals("chorus", true) } },
                reserveAuxiliarySpace = line.backgroundVocals.isNotEmpty())
            line.backgroundVocals.forEachIndexed { bgIndex, bg ->
                val bgFocused by remember(bg, position) { derivedStateOf { position.value >= bg.startTimeMs && position.value < bg.endTimeMs } }
                val bgVisible = browsing || bgFocused
                val bgAlpha = animateFloatAsState(if (browsing) .55f else if (bgFocused) 1f else 0f,
                    tween(180), label = "background vocal opacity")
                // Measure every backing vocal at its full height even before it is sung.
                // Only the ink fades; translations and wrapped lines must not shift the next row.
                Column(Modifier.padding(top = 10.dp).testTag("lyric_bg_${index}_$bgIndex")
                    .then(if (bgVisible) Modifier else Modifier.clearAndSetSemantics {})
                    .semantics { selected = bgFocused }
                    .then(if (bgVisible) Modifier.lyricLineActions(canSeek, { onSeek(bg.startTimeMs) }, onLineAction) else Modifier)
                    .graphicsLayer { alpha = bgAlpha.value }) {
                    LyricsVocalView(bg, position, bgFocused, false, translation, romanization, wordAnimation,
                        fontSize, weightMode, display, effects, distance, isBackground = true,
                        monetTone = monetTone, browsing = browsing, reserveAuxiliarySpace = true)
                }
            }
        }
    }
}

@Composable private fun LyricsVocalView(line: LyricLine, position: State<Long>, focused: Boolean,
    resting: Boolean, translation: Boolean, romanization: Boolean, wordAnimation: Boolean, baseFontSize: Float, weightMode: LyricsWeight,
    display: LyricsDisplayOptions, effects: Boolean, distance: Int, isBackground: Boolean = false,
    vocalModifier: Modifier = Modifier, monetTone: MonetTone, browsing: Boolean = false, reserveAuxiliarySpace: Boolean = false,
    rhythmGlow: State<Float>? = null) {
    val family = currentLyricsFontFamily()
    val isWenkai = isWenkaiLyricsFont()
    val rawPrimaryWeight = lyricsFontWeight(weightMode, focused || resting, display.fontWeight)
    val rawReservedWeight = lyricsFontWeight(LyricsWeight.ALL, true, display.fontWeight)
    val primaryStyle = if (isBackground) {
        LyricsTypographyMetrics.backgroundVocalTextStyle(baseFontSize, family, rawPrimaryWeight, isWenkai)
    } else {
        LyricsTypographyMetrics.primaryTextStyle(baseFontSize, family, rawPrimaryWeight, isWenkai)
    }
    val reservedWeight = if (isBackground) {
        LyricsTypographyMetrics.backgroundVocalTextStyle(baseFontSize, family, rawReservedWeight, isWenkai).fontWeight ?: FontWeight.Normal
    } else {
        LyricsTypographyMetrics.effectiveWeight(rawReservedWeight.weight, isWenkai)
    }
    val auxBaseSize = if (isBackground) LyricsTypographyMetrics.backgroundVocalSizeSp(baseFontSize) else baseFontSize
    val translationStyle = LyricsTypographyMetrics.translationTextStyle(auxBaseSize, family, primaryStyle.fontWeight ?: FontWeight.Medium, isWenkai)
    val romanizationStyle = LyricsTypographyMetrics.romanizationTextStyle(auxBaseSize, family, isWenkai)
    val size = primaryStyle.fontSize.value
    val align = if (display.centered) TextAlign.Center else if (line.isDuet) TextAlign.End else TextAlign.Start
    val beforeStart by remember(line, position) { derivedStateOf { position.value < line.startTimeMs } }
    val preview = resting && beforeStart
    // The intro preview eases into normal unsung ink at the first word, rather
    // than abruptly replacing fully white text with the karaoke base layer.
    // During manual browsing `monetTone.opacity` owns the full brightness hierarchy, so keep
    // base ink opaque instead of dimming timed rows down to the 0.34 karaoke track alpha.
    val baseOpacity = animateFloatAsState(
        if (browsing) 1f else if (preview) .55f else monetTone.baseAlpha,
        if (browsing) snap() else tween(220),
        label = "lyric preview ink",
    )
    val glowOpacity = animateFloatAsState(if (display.glow && focused) 1f else 0f,
        tween(220), label = "lyric glow")
    val glowing by remember(glowOpacity) { derivedStateOf { glowOpacity.value > .001f } }
    // Blur each vocal independently so an active background vocal never inherits main-vocal blur.
    // Silence keeps one readable paragraph; it never counts as an active vocal
    // for translation, glow or karaoke progress.
    val blur = if ((monetTone.blur == 0f) && effects && android.os.Build.VERSION.SDK_INT >= 31 && !focused && !resting && !browsing)
        Modifier.blur(if (distance <= 1) 1.4.dp else 2.2.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded) else Modifier
    val phonetics = remember(line, romanization) {
        if (romanization) classicLyricPhonetics(line) else ClassicPhoneticLine(emptyList(), line.romanization)
    }
    val aligned = phonetics.cells.isNotEmpty()
    val hasRomanization = phonetics.fallbackRomanization.isNotBlank() || phonetics.cells.any { it.romanization.isNotBlank() }
    val showTranslation = translation && !(romanization && hasRomanization)
    val sourceWordTiming = line.words.isNotEmpty() && !line.wordsEstimated
    val vocalText: @Composable (LyricLine, Modifier, TextAlign) -> Unit = { vocal, modifier, textAlign ->
        KaraokeText(vocal, position, wordAnimation && (focused || preview || (!resting && display.karaokeScope != KaraokeScope.CURRENT)),
            modifier, size, primaryStyle.fontWeight ?: FontWeight.Normal, textAlign,
            forceLineAnimation = !aligned && display.karaokeScope == KaraokeScope.ALWAYS,
            reservedFontWeight = reservedWeight, color = MusicInk.MediaReadingPrimary,
            glow = display.glow && (!aligned || sourceWordTiming) &&
                (focused || glowing || (!beforeStart && distance <= 4)),
            wordLift = false, monet = wordAnimation, glowOpacity = glowOpacity, baseOpacity = baseOpacity,
            prepareDrawResources = true, prewarmGlow = display.glow && (!aligned || sourceWordTiming) && beforeStart && distance == 1,
            alignFirstBaseline = aligned, rhythmGlow = rhythmGlow,
            textStyle = primaryStyle.copy(textAlign = textAlign))
    }
    Column(Modifier.fillMaxWidth().then(blur)) {
    if (line.text.isNotBlank()) {
        if (aligned) ClassicPhoneticText(line, phonetics, size, reservedWeight,
            romanizationStyle.fontWeight ?: FontWeight.Normal, align, focused,
            forceLineAnimation = display.karaokeScope == KaraokeScope.ALWAYS,
            modifier = vocalModifier, baseFontSize = baseFontSize, isBackground = isBackground) { vocal, modifier ->
            vocalText(vocal, modifier, TextAlign.Center)
        }
        else vocalText(line, Modifier.fillMaxWidth().then(vocalModifier), align)
    }
    LyricsAuxiliaryText(line.translation, position, showTranslation && focused, translationStyle.fontSize.value,
        translationStyle.fontWeight ?: FontWeight.Normal, align, "lyric_translation",
        LyricsTypographyMetrics.TRANSLATION_ALPHA,
        reserveSpace = reserveAuxiliarySpace && showTranslation, animateHeight = false,
        textStyle = translationStyle)
    LyricsAuxiliaryText(phonetics.fallbackRomanization, position, romanization && focused, romanizationStyle.fontSize.value,
        romanizationStyle.fontWeight ?: FontWeight.Normal, align, "lyric_romanization",
        LyricsTypographyMetrics.ROMANIZATION_ALPHA,
        reserveSpace = reserveAuxiliarySpace && romanization, animateHeight = false,
        textStyle = romanizationStyle)
    }
}
