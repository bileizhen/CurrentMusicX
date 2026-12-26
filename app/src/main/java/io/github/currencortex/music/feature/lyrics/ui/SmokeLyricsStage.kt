package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.settings.*
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.ui.theme.LyricsTypographyMetrics
import io.github.currencortex.music.ui.theme.MusicInk

private const val PREVIEW_SCALE = .62f
private class SmokeStageGeometry {
    var current = -1
    var preview = -1
    var previewTopFraction = 1f
    var height = 0
    var mainY = 0
}
private data class SmokeFlight(val from: Int, val topFraction: Float)

/** Current ink stays at the viewport center; auxiliary visibility never moves that anchor. */
@Composable internal fun SmokeLyricsStage(document: LyricsDocument, target: Int, position: State<Long>,
    onSeek: (Long) -> Unit, modifier: Modifier, canSeek: Boolean, translation: Boolean, romanization: Boolean,
    fontSize: Float, weightMode: LyricsWeight, display: LyricsDisplayOptions, colors: LyricsSmokeColors?,
    particles: Boolean = false, onLineAction: (Int) -> Unit) {
    val line = document.lines.getOrNull(target) ?: return
    val next = document.lines.getOrNull(target + 1)
    val geometry = remember(document, particles) { SmokeStageGeometry() }
    val flight = remember(document, target, particles) {
        if (!particles && geometry.preview == target && geometry.current == target - 1)
            SmokeFlight(geometry.current, geometry.previewTopFraction) else null
    }
    val rise = remember(document, target, particles) { Animatable(if (flight == null) 1f else 0f) }
    LaunchedEffect(rise) { rise.animateTo(1f, tween(620, easing = CubicBezierEasing(.22f, 0f, .18f, 1f))) }
    val inFlight by remember(rise) { derivedStateOf { rise.value < 1f } }
    val previous = remember(document, target, particles) { geometry.current.takeIf { it == target - 1 } }
    val retiring by remember(position, line) { derivedStateOf {
        position.value in line.startTimeMs until line.startTimeMs + PARTICLE_EXIT_MS
    } }
    val oldLine = if (particles) previous?.takeIf { retiring && colors != null }?.let(document.lines::getOrNull)
        else if (inFlight) flight?.from?.let(document.lines::getOrNull) else null
    val oldPosition = if (particles) position else remember(document, target) { mutableLongStateOf(oldLine?.endTimeMs?.minus(1) ?: 0) }
    val focused by remember(line, position) { derivedStateOf { position.value in line.startTimeMs until line.endTimeMs } }
    val family = currentLyricsFontFamily()
    val isWenkai = isWenkaiLyricsFont()
    val rawWeight = lyricsFontWeight(weightMode, true, display.fontWeight)
    val primaryStyle = LyricsTypographyMetrics.primaryTextStyle(fontSize, family, rawWeight, isWenkai)
        .copy(textAlign = TextAlign.Center)
    val effectiveWeight = primaryStyle.fontWeight ?: FontWeight.Medium
    val translationStyle = LyricsTypographyMetrics.translationTextStyle(fontSize, family, effectiveWeight, isWenkai)
        .copy(textAlign = TextAlign.Center)
    val romanizationStyle = LyricsTypographyMetrics.romanizationTextStyle(fontSize, family, isWenkai)
        .copy(textAlign = TextAlign.Center)
    val previewRevealAt = remember(line) { smokePreviewRevealAt(line) }
    Layout(modifier = modifier.testTag("lyrics_panel").semantics { this[LyricsPerspectiveAngle] = 0f }
        .padding(horizontal = 16.dp).clipToBounds(), content = {
        // Keep the five measured slots attached while keyed text/subcomposition changes.
        Box(Modifier.fillMaxWidth()) { key(target) {
            KaraokeText(line, position, display.wordAnimation,
                Modifier.fillMaxWidth().testTag("lyric_line_$target").semantics { selected = focused }
                    .lyricLineActions(canSeek, { onSeek(line.startTimeMs) }) { onLineAction(target) },
                fontSize = primaryStyle.fontSize.value, fontWeight = effectiveWeight, reservedFontWeight = effectiveWeight,
                textAlign = TextAlign.Center, color = MusicInk.MediaReadingPrimary,
                smokeColors = colors.takeUnless { particles },
                particleColors = colors.takeIf { particles },
                smokeFlight = { flight?.let { LyricsSmokeFlight(it.topFraction * geometry.height - geometry.mainY) } },
                textStyle = primaryStyle)
        } }
        Column(Modifier.fillMaxWidth().clipToBounds()) {
            key(target) {
                LyricsAuxiliaryText(line.romanization, position, romanization && focused,
                    romanizationStyle.fontSize.value, romanizationStyle.fontWeight ?: FontWeight.Normal,
                    TextAlign.Center, "lyric_romanization", LyricsTypographyMetrics.ROMANIZATION_ALPHA,
                    reserveSpace = true, textStyle = romanizationStyle)
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clipToBounds()) {
            key(target) {
                LyricsAuxiliaryText(line.translation, position, translation && focused &&
                    !(romanization && line.romanization.isNotBlank()), translationStyle.fontSize.value,
                    translationStyle.fontWeight ?: FontWeight.Normal, TextAlign.Center, "lyric_translation",
                    LyricsTypographyMetrics.TRANSLATION_ALPHA, reserveSpace = true, textStyle = translationStyle)
            }
        }
        Box(Modifier.fillMaxWidth()) { if (next != null) key(target + 1) {
            // Same paragraph and font geometry as the current line. Layer scaling
            // makes the preview smaller without rewrapping it during promotion.
            KaraokeText(next, position, false,
                Modifier.fillMaxWidth().testTag("smoke_next_line")
                    .lyricLineActions(canSeek, { onSeek(next.startTimeMs) }) { onLineAction(target + 1) },
                fontSize = primaryStyle.fontSize.value, fontWeight = effectiveWeight, reservedFontWeight = effectiveWeight,
                textAlign = TextAlign.Center, color = MusicInk.MediaReadingPrimary, textStyle = primaryStyle)
        } }
        Box(Modifier.fillMaxWidth()) { if (oldLine != null) key(oldLine) {
            KaraokeText(oldLine, oldPosition, false, Modifier.fillMaxWidth().clearAndSetSemantics {},
                fontSize = primaryStyle.fontSize.value, fontWeight = effectiveWeight, reservedFontWeight = effectiveWeight,
                textAlign = TextAlign.Center, color = MusicInk.MediaReadingPrimary, exposeText = false,
                particleColors = colors.takeIf { particles }, particleExitAt = line.startTimeMs.takeIf { particles },
                textStyle = primaryStyle)
        } }
    }) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val nextPlaceable = measurables[3].measure(loose)
        val bottomGap = 16.dp.roundToPx()
        val previewHeight = nextPlaceable.height * PREVIEW_SCALE
        val nextY = height - bottomGap - previewHeight
        val main = measurables[0].measure(loose)
        val mainY = ((height - main.height) / 2).coerceAtLeast(0)
        val gap = 10.dp.roundToPx()
        val translatedY = minOf(16.dp.roundToPx(), mainY)
        val translated = measurables[2].measure(loose.copy(maxHeight = (mainY - translatedY - gap).coerceAtLeast(0)))
        val auxiliary = measurables[1].measure(loose.copy(maxHeight = (nextY.toInt() - mainY - main.height - gap * 2).coerceAtLeast(0)))
        val old = measurables[4].measure(loose)
        geometry.current = target
        geometry.preview = if (next != null) target + 1 else -1
        geometry.previewTopFraction = nextY / height.coerceAtLeast(1)
        geometry.height = height
        geometry.mainY = mainY
        layout(width, height) {
            // Retire the previous center line gently while the preview rises into it.
            old.placeRelativeWithLayer(0, (height - old.height) / 2) {
                alpha = if (particles) 1f else (1f - rise.value * 2.5f).coerceIn(0f, 1f)
                translationY = if (particles) 0f else -16.dp.toPx() * rise.value
            }
            main.placeRelative(0, mainY)
            auxiliary.placeRelativeWithLayer(0, mainY + main.height + gap) { alpha = rise.value }
            translated.placeRelativeWithLayer(0, translatedY) { alpha = rise.value }
            nextPlaceable.placeRelativeWithLayer(0, nextY.toInt()) {
                scaleX = PREVIEW_SCALE; scaleY = PREVIEW_SCALE
                transformOrigin = TransformOrigin(.5f, 0f)
                alpha = .48f * if (flight != null && colors != null)
                    ((position.value - previewRevealAt) / 180f).coerceIn(0f, 1f)
                else ((rise.value - .25f) / .75f).coerceIn(0f, 1f)
            }
        }
    }
}
