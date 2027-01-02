// SPDX-License-Identifier: AGPL-3.0-only
package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.squircleDp
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Icon
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

// Light exponential friction for effortless verse-to-verse gliding without feeling slippery.
internal const val LYRICS_FLING_FRICTION = 0.72f
internal const val LYRICS_OVERSCROLL_FACTOR = 0.28f
internal const val LYRICS_OVERSCROLL_FRACTION = 0.14f
internal const val LYRICS_TALL_ROW_FRACTION = 0.65f

internal data class LyricsBrowseStep(
    val anchor: Int,
    val offset: Float,
    val consumed: Float,
)

/**
 * Shared light-damping fling behavior for lyric rails. Stops immediately when the scroll scope
 * reports boundary clamping so the settle spring never waits on invisible edge decay.
 */
@Composable
internal fun rememberLyricsFlingBehavior(): FlingBehavior {
    val density = LocalDensity.current
    val stopVelocityPx = with(density) { 24.dp.toPx() }
    return remember(stopVelocityPx) {
        LyricsFlingBehavior(
            exponentialDecay(
                frictionMultiplier = LYRICS_FLING_FRICTION,
                absVelocityThreshold = stopVelocityPx,
            )
        )
    }
}

private class LyricsFlingBehavior(
    private val decay: DecayAnimationSpec<Float>,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) <= 1f) return initialVelocity
        var velocityLeft = initialVelocity
        var lastValue = 0f
        AnimationState(initialValue = 0f, initialVelocity = initialVelocity).animateDecay(decay) {
            val delta = value - lastValue
            val consumed = scrollBy(delta)
            lastValue = value
            velocityLeft = this.velocity
            if (abs(delta - consumed) > 0.5f || (delta != 0f && consumed == 0f)) cancelAnimation()
        }
        return velocityLeft
    }
}

/**
 * Exact variable-height scroll stepper for the centered Monet lyric rail.
 *
 * Sign convention matches Compose vertical `scrollable`: dragging finger UP yields negative
 * [delta], moving [offset] negative and advancing [anchor] toward later lines. Every row transition
 * preserves exact screen coordinates (`(h[a] + h[b]) / 2 + gap`) so crossing between unequal
 * paragraphs never jumps.
 */
internal fun advanceMonetBrowseScroll(
    anchor: Int,
    offset: Float,
    delta: Float,
    lineCount: Int,
    viewportHeight: Float,
    rowGap: Float,
    allowOverscroll: Boolean,
    rowHeight: (Int) -> Float,
): LyricsBrowseStep {
    if (lineCount <= 0 || delta == 0f) return LyricsBrowseStep(anchor.coerceAtLeast(0), offset, 0f)
    val lastIndex = lineCount - 1
    var index = anchor.coerceIn(0, lastIndex)
    val safeViewport = viewportHeight.coerceAtLeast(0f)
    val topRestForFirst = (rowHeight(0).coerceAtLeast(1f) * .5f - safeViewport * .30f).coerceAtLeast(0f)
    val bottomRestForLast = -(rowHeight(lastIndex).coerceAtLeast(1f) * .5f - safeViewport * .30f).coerceAtLeast(0f)
    val startedOverscrolledTop = index == 0 && offset > topRestForFirst
    val startedOverscrolledBottom = index == lastIndex && offset < bottomRestForLast
    if (!allowOverscroll) {
        // When releasing an overscrolled rail with outward velocity, stop the boundary fling
        // immediately while preserving existing displacement so the settle spring eases it back.
        if (startedOverscrolledTop && delta > 0f) return LyricsBrowseStep(0, offset, 0f)
        if (startedOverscrolledBottom && delta < 0f) return LyricsBrowseStep(lastIndex, offset, 0f)
    }

    var pos = offset + delta
    val safeGap = rowGap.coerceAtLeast(0f)

    while (index < lastIndex) {
        val currentHeight = rowHeight(index).coerceAtLeast(1f)
        val exitEdge = -(currentHeight * .5f + safeGap * .5f)
        if (pos >= exitEdge) break
        val nextHeight = rowHeight(index + 1).coerceAtLeast(1f)
        val step = (currentHeight + nextHeight) * .5f + safeGap
        index++
        pos += step
    }
    while (index > 0) {
        val currentHeight = rowHeight(index).coerceAtLeast(1f)
        val exitEdge = currentHeight * .5f + safeGap * .5f
        if (pos <= exitEdge) break
        val prevHeight = rowHeight(index - 1).coerceAtLeast(1f)
        val step = (currentHeight + prevHeight) * .5f + safeGap
        index--
        pos -= step
    }

    val overscrollLimit = (safeViewport * LYRICS_OVERSCROLL_FRACTION).coerceAtLeast(48f)
    val topRest = if (index == 0) topRestForFirst else Float.POSITIVE_INFINITY
    val bottomRest = if (index == lastIndex) bottomRestForLast else Float.NEGATIVE_INFINITY

    var unconsumed = 0f
    if (index == 0 && pos > topRest) {
        if (allowOverscroll) {
            val base = if (startedOverscrolledTop) offset else topRest
            val excess = pos - base
            pos = (base + excess * LYRICS_OVERSCROLL_FACTOR).coerceAtMost(topRest + overscrollLimit)
        } else if (!startedOverscrolledTop) {
            unconsumed = pos - topRest
            pos = topRest
        }
    } else if (index == lastIndex && pos < bottomRest) {
        if (allowOverscroll) {
            val base = if (startedOverscrolledBottom) offset else bottomRest
            val excess = pos - base
            pos = (base + excess * LYRICS_OVERSCROLL_FACTOR).coerceAtLeast(bottomRest - overscrollLimit)
        } else if (!startedOverscrolledBottom) {
            unconsumed = pos - bottomRest
            pos = bottomRest
        }
    }

    val consumed = if (allowOverscroll) delta else delta - unconsumed
    return LyricsBrowseStep(index, pos, consumed)
}

/**
 * Target offset after a Monet browse gesture settles. Normal lines center cleanly on the focus
 * guide (`0f`), while tall multi-line paragraphs stay where the reader stopped inside them instead
 * of snapping back to the top.
 */
internal fun monetBrowseSettleTarget(
    anchor: Int,
    offset: Float,
    lineCount: Int,
    viewportHeight: Float,
    rowHeight: (Int) -> Float,
): Float {
    if (lineCount <= 0) return 0f
    val index = anchor.coerceIn(0, lineCount - 1)
    val height = rowHeight(index).coerceAtLeast(1f)
    val safeViewport = viewportHeight.coerceAtLeast(0f)
    if (safeViewport <= 0f || height <= safeViewport * LYRICS_TALL_ROW_FRACTION) return 0f
    val span = (height * .5f - safeViewport * .22f).coerceAtLeast(0f)
    return offset.coerceIn(-span, span)
}

/**
 * Continuous fractional row index under the Monet focus line. Guaranteed continuous across anchor
 * boundaries even when adjacent lines have very different wrapped heights.
 */
internal fun monetBrowseFocusPosition(
    anchor: Int,
    offset: Float,
    lineCount: Int,
    rowGap: Float,
    rowHeight: (Int) -> Float,
): Float {
    if (lineCount <= 0) return 0f
    val lastIndex = lineCount - 1
    val index = anchor.coerceIn(0, lastIndex)
    val safeGap = rowGap.coerceAtLeast(0f)
    val here = rowHeight(index).coerceAtLeast(1f)
    return when {
        offset < 0f && index < lastIndex -> {
            val step = ((here + rowHeight(index + 1).coerceAtLeast(1f)) * .5f + safeGap).coerceAtLeast(1f)
            index + (-offset / step).coerceIn(0f, 1f)
        }
        offset > 0f && index > 0 -> {
            val step = ((here + rowHeight(index - 1).coerceAtLeast(1f)) * .5f + safeGap).coerceAtLeast(1f)
            index - (offset / step).coerceIn(0f, 1f)
        }
        else -> index.toFloat()
    }
}

internal data class MonetBouncePlan(
    val startPos: Float,
    val initialExcessOffset: Float,
) {
    /** Computes `(anchor, scrollOffset)` at eased progress [eased] in `0f..1f` toward [target]. */
    fun frameAt(
        target: Int,
        eased: Float,
        lineCount: Int,
        rowGap: Float,
        rowHeight: (Int) -> Float,
    ): Pair<Int, Float> {
        if (lineCount <= 0) return 0 to 0f
        val maxIndex = lineCount - 1
        val clampedTarget = target.coerceIn(0, maxIndex)
        val t = eased.coerceIn(0f, 1f)
        val pos = startPos + (clampedTarget - startPos) * t
        val anchor = floor(pos).toInt().coerceIn(0, maxIndex)
        val frac = (pos - anchor).coerceIn(0f, 1f)
        val safeGap = rowGap.coerceAtLeast(0f)
        val step = if (anchor < maxIndex) {
            (rowHeight(anchor).coerceAtLeast(1f) + rowHeight(anchor + 1).coerceAtLeast(1f)) * .5f + safeGap
        } else 0f
        val offset = -frac * step + initialExcessOffset * (1f - t)
        return anchor to offset
    }
}

/**
 * Captures both the continuous fractional row position and any boundary-row pixel displacement
 * that cannot be represented by an adjacent-row fraction (such as a tall first/last paragraph
 * settled away from center), so the return glide starts with zero visual jump.
 */
internal fun planMonetBounce(
    anchor: Int,
    offset: Float,
    lineCount: Int,
    rowGap: Float,
    rowHeight: (Int) -> Float,
): MonetBouncePlan {
    if (lineCount <= 0) return MonetBouncePlan(0f, 0f)
    val maxIndex = lineCount - 1
    val from = anchor.coerceIn(0, maxIndex)
    val safeGap = rowGap.coerceAtLeast(0f)
    val startPos = monetBrowseFocusPosition(from, offset, lineCount, safeGap, rowHeight)
    val startAnchor = floor(startPos).toInt().coerceIn(0, maxIndex)
    val startStep = if (startAnchor < maxIndex) {
        (rowHeight(startAnchor).coerceAtLeast(1f) + rowHeight(startAnchor + 1).coerceAtLeast(1f)) * .5f + safeGap
    } else 0f
    val reconstructed = -(startPos - startAnchor) * startStep
    val initialInStartFrame = when (startAnchor) {
        from -> offset
        from - 1 -> {
            val stepUp = (rowHeight(from - 1).coerceAtLeast(1f) + rowHeight(from).coerceAtLeast(1f)) * .5f + safeGap
            offset - stepUp
        }
        else -> reconstructed
    }
    return MonetBouncePlan(startPos = startPos, initialExcessOffset = initialInStartFrame - reconstructed)
}

/**
 * Exact variable-height scroll stepper for the Apple Music lyric rail (`offset` tracks the top of
 * [anchor] relative to the 35% focus origin). Returns exact consumed pixels during flings so edge
 * collisions terminate decay immediately.
 */
internal fun advanceAppleBrowseScroll(
    anchor: Int,
    offset: Float,
    delta: Float,
    lineCount: Int,
    viewportHeight: Float,
    allowOverscroll: Boolean,
    pitch: (Int) -> Float,
    readingOffset: (Int) -> Float,
): LyricsBrowseStep {
    if (lineCount <= 0 || delta == 0f) return LyricsBrowseStep(anchor.coerceAtLeast(0), offset, 0f)
    val lastIndex = lineCount - 1
    var index = anchor.coerceIn(0, lastIndex)
    val safeViewport = viewportHeight.coerceAtLeast(0f)
    val topRestForFirst = -readingOffset(0)
    val bottomRestForLast = run {
        val lastPitch = pitch(lastIndex).coerceAtLeast(1f)
        val tallBottom = -(lastPitch - safeViewport * .30f)
        minOf(-readingOffset(lastIndex), tallBottom)
    }
    val startedOverscrolledTop = index == 0 && offset > topRestForFirst
    val startedOverscrolledBottom = index == lastIndex && offset < bottomRestForLast
    if (!allowOverscroll) {
        if (startedOverscrolledTop && delta > 0f) return LyricsBrowseStep(0, offset, 0f)
        if (startedOverscrolledBottom && delta < 0f) return LyricsBrowseStep(lastIndex, offset, 0f)
    }

    var pos = offset + delta

    while (pos < -pitch(index).coerceAtLeast(1f) && index < lastIndex) {
        pos += pitch(index).coerceAtLeast(1f)
        index++
    }
    while (pos > 0f && index > 0) {
        index--
        pos -= pitch(index).coerceAtLeast(1f)
    }

    val overscrollLimit = (safeViewport * LYRICS_OVERSCROLL_FRACTION).coerceAtLeast(48f)
    val topRest = if (index == 0) topRestForFirst else Float.POSITIVE_INFINITY
    val bottomRest = if (index == lastIndex) bottomRestForLast else Float.NEGATIVE_INFINITY

    var unconsumed = 0f
    if (index == 0 && pos > topRest) {
        if (allowOverscroll) {
            val base = if (startedOverscrolledTop) offset else topRest
            val excess = pos - base
            pos = (base + excess * LYRICS_OVERSCROLL_FACTOR).coerceAtMost(topRest + overscrollLimit)
        } else if (!startedOverscrolledTop) {
            unconsumed = pos - topRest
            pos = topRest
        }
    } else if (index == lastIndex && pos < bottomRest) {
        if (allowOverscroll) {
            val base = if (startedOverscrolledBottom) offset else bottomRest
            val excess = pos - base
            pos = (base + excess * LYRICS_OVERSCROLL_FACTOR).coerceAtLeast(bottomRest - overscrollLimit)
        } else if (!startedOverscrolledBottom) {
            unconsumed = pos - bottomRest
            pos = bottomRest
        }
    }

    val consumed = if (allowOverscroll) delta else delta - unconsumed
    return LyricsBrowseStep(index, pos, consumed)
}

/** Compact `mm:ss` label for a browsing target line; negative cues clamp to `00:00`. */
internal fun lyricsBrowseTimestamp(startTimeMs: Long): String {
    val safe = startTimeMs.coerceAtLeast(0L)
    return String.format(Locale.ROOT, "%02d:%02d", safe / 60_000L, safe % 60_000L / 1_000L)
}

/**
 * Subtle focus crosshair drawn behind the lyrics rail during manual browsing so the reader always
 * sees where the alignment band sits without crossing or occluding lyric text.
 */
@Composable
internal fun LyricsBrowseGuideOverlay(
    focusFraction: Float,
    visible: Boolean,
    modifier: Modifier = Modifier,
    motionEnabled: Boolean = true,
) {
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (motionEnabled) tween(160, easing = FastOutSlowInEasing) else snap(),
        label = "Lyrics browse guide",
    )
    if (alpha <= 0.001f) return
    Canvas(modifier) {
        val y = size.height * focusFraction
        val tickWidth = 12.dp.toPx().coerceAtMost(size.width * .08f)
        val inset = 4.dp.toPx()
        val stroke = 1.5.dp.toPx()
        val hairline = Brush.horizontalGradient(
            0f to Color.Transparent,
            0.08f to Color.White.copy(alpha = 0.14f * alpha),
            0.5f to Color.White.copy(alpha = 0.05f * alpha),
            0.92f to Color.White.copy(alpha = 0.14f * alpha),
            1f to Color.Transparent,
        )
        drawLine(
            brush = hairline,
            start = Offset(inset + tickWidth, y),
            end = Offset((size.width - inset - tickWidth).coerceAtLeast(inset + tickWidth), y),
            strokeWidth = 1.dp.toPx(),
        )
        val tickColor = Color.White.copy(alpha = 0.36f * alpha)
        drawLine(
            color = tickColor,
            start = Offset(inset, y),
            end = Offset(inset + tickWidth, y),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tickColor,
            start = Offset(size.width - inset - tickWidth, y),
            end = Offset(size.width - inset, y),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * Zero-layout-shift highlight plate for the browse-focused lyric row and subtle edge accent for
 * the currently playing row while browsing elsewhere.
 */
internal fun Modifier.lyricsBrowseRowHighlight(
    focused: Boolean,
    pressed: Boolean,
    playingIndicator: Boolean,
    rightAligned: Boolean,
    motionEnabled: Boolean,
    instant: Boolean = false,
    outsetX: Dp = 0.dp,
    outsetY: Dp = 0.dp,
): Modifier = composed {
    val spec = if (motionEnabled && !instant) tween<Float>(150, easing = FastOutSlowInEasing) else snap()
    val fillAlpha by animateFloatAsState(
        targetValue = when {
            pressed -> 0.17f
            focused -> 0.10f
            playingIndicator -> 0.045f
            else -> 0f
        },
        animationSpec = spec,
        label = "Lyrics browse plate",
    )
    val borderAlpha by animateFloatAsState(
        targetValue = if (focused || pressed) 0.16f else 0f,
        animationSpec = spec,
        label = "Lyrics browse rim",
    )
    val barAlpha by animateFloatAsState(
        targetValue = if (playingIndicator && !focused) 0.80f else 0f,
        animationSpec = spec,
        label = "Lyrics playing marker",
    )
    drawBehind {
        val padX = outsetX.toPx()
        val padY = outsetY.toPx()
        val plateLeft = -padX
        val plateTop = -padY
        val plateWidth = size.width + padX * 2f
        val plateHeight = size.height + padY * 2f
        if (fillAlpha > 0.001f) {
            val radius = CornerRadius(14.dp.toPx())
            drawRoundRect(
                color = Color.White.copy(alpha = fillAlpha),
                topLeft = Offset(plateLeft, plateTop),
                size = Size(plateWidth, plateHeight),
                cornerRadius = radius,
            )
            if (borderAlpha > 0.001f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = borderAlpha),
                    topLeft = Offset(plateLeft, plateTop),
                    size = Size(plateWidth, plateHeight),
                    cornerRadius = radius,
                    style = Stroke(width = 0.6.dp.toPx()),
                )
            }
        }
        if (barAlpha > 0.001f) {
            val barWidth = 3.dp.toPx()
            val barHeight = minOf(22.dp.toPx(), size.height * .46f).coerceAtLeast(8.dp.toPx())
            val inset = 3.dp.toPx()
            val barX = if (rightAligned) plateLeft + plateWidth - barWidth - inset else plateLeft + inset
            val barY = (size.height - barHeight) * .5f
            drawRoundRect(
                color = Color.White.copy(alpha = barAlpha),
                topLeft = Offset(barX, barY),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth * .5f),
            )
        }
    }
}

/**
 * Floating translucent browse action dock shared by Classic (Monet) and Apple Music lyric modes.
 * Displays the focused line's tabular timestamp, an explicit tap-to-seek trigger when browsing a
 * different line, and a directional "return to currently playing lyric" control.
 */
@Composable
internal fun LyricsBrowseActionBar(
    visible: Boolean,
    browseLineStartMs: Long,
    browseIndex: Int,
    playbackIndex: Int,
    canSeek: Boolean,
    onSeekToBrowse: (() -> Unit)?,
    onFollowPlayback: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(160, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 3 },
        exit = fadeOut(tween(130, easing = FastOutSlowInEasing)),
    ) {
        val timestamp = lyricsBrowseTimestamp(browseLineStartMs)
        val atPlayback = browseIndex == playbackIndex
        val seekable = canSeek && !atPlayback && onSeekToBrowse != null
        val arrowRotation by animateFloatAsState(
            targetValue = if (playbackIndex > browseIndex) 180f else 0f,
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            label = "Lyrics follow direction",
        )
        val shape = squircleDp(24.dp)
        Row(
            modifier = Modifier
                .testTag("lyrics_browse_bar")
                .clip(shape)
                .background(Color(0x78101318), shape)
                .border(0.6.dp, Color.White.copy(alpha = 0.22f), shape)
                .padding(horizontal = if (compact) 4.dp else 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (seekable) {
                val seekShape = squircleDp(20.dp)
                Row(
                    modifier = Modifier
                        .testTag("lyrics_browse_seek")
                        .clip(seekShape)
                        .background(Color.White.copy(alpha = 0.14f), seekShape)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "跳到 $timestamp",
                            onClick = onSeekToBrowse,
                        )
                        .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 7.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        MusicIcons.Play,
                        contentDescription = null,
                        tint = MusicInk.MediaPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                    BasicText(
                        timestamp,
                        modifier = Modifier.padding(start = 5.dp),
                        style = MusicTheme.typography.numericTimer.copy(color = MusicInk.MediaPrimary),
                    )
                    BasicText(
                        "跳转",
                        modifier = Modifier.padding(start = 5.dp),
                        style = MusicTheme.typography.actionLink.copy(color = MusicInk.MediaPrimary),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .testTag("lyrics_browse_time")
                        .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 7.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (atPlayback) {
                        Box(
                            Modifier
                                .padding(end = 6.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MusicInk.MediaPrimary),
                        )
                    }
                    BasicText(
                        timestamp,
                        style = MusicTheme.typography.numericTimer.copy(color = MusicInk.MediaSecondary),
                    )
                    if (atPlayback && !compact) {
                        BasicText(
                            "当前",
                            modifier = Modifier.padding(start = 5.dp),
                            style = MusicTheme.typography.chipLabel.copy(color = MusicInk.MediaSecondary),
                        )
                    }
                }
            }
            Box(
                Modifier
                    .padding(horizontal = 3.dp)
                    .width(1.dp)
                    .height(16.dp)
                    .background(Color.White.copy(alpha = 0.18f)),
            )
            val followShape = squircleDp(20.dp)
            Row(
                modifier = Modifier
                    .testTag("lyrics_follow")
                    .semantics { contentDescription = "回到当前歌词" }
                    .clip(followShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "回到当前歌词",
                        onClick = onFollowPlayback,
                    )
                    .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 7.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (atPlayback) MusicIcons.Location else MusicIcons.ArrowUp,
                    contentDescription = null,
                    tint = MusicInk.MediaPrimary,
                    modifier = Modifier
                        .size(14.dp)
                        .graphicsLayer {
                            if (!atPlayback) rotationZ = arrowRotation
                        },
                )
                BasicText(
                    if (compact) "回到当前" else "回到当前歌词",
                    modifier = Modifier.padding(start = 5.dp),
                    style = MusicTheme.typography.actionLink.copy(color = MusicInk.MediaPrimary),
                )
            }
        }
    }
}
