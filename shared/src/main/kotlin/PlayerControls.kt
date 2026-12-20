package io.github.currencortex.music.feature.player

import io.github.currencortex.music.ui.component.nativeui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntSize
import io.github.suqi8.coui.kmp.basic.Text
import io.github.currencortex.music.data.song.ChorusSegment

internal data class PlayerButtonVisual(val pressed: Boolean, val scale: Float, val glyphProgress: Float, val alpha: Float)
internal val PlayerButtonVisuals = SemanticsPropertyKey<PlayerButtonVisual>("PlayerButtonVisuals")
internal val PlayerBufferedProgress = SemanticsPropertyKey<Float>("PlayerBufferedProgress")
internal data class PlayerSeekVisual(val pressed: Boolean, val dragging: Boolean, val thicknessDp: Float)
internal val PlayerSeekVisuals = SemanticsPropertyKey<PlayerSeekVisual>("PlayerSeekVisuals")

@Composable internal fun PlayerSeekBar(value: Float, enabled: Boolean, onPreview: (Float) -> Unit,
    onSeek: (Float) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier, bufferedValue: Float = 0f,
    chorusSegments: List<ChorusSegment> = emptyList(), durationMs: Long = 0, tint: Color = Color.White, isVolume: Boolean = false) {
    val chorus = remember(chorusSegments, durationMs) { playerChorusSegments(chorusSegments, durationMs) }
    val chorusDescription = remember(chorus) {
        chorus.joinToString("；") { "高潮 ${formatPlayerTime(it.startMs)}–${formatPlayerTime(it.endMs)}" }
    }
    val preview by rememberUpdatedState(onPreview)
    val seek by rememberUpdatedState(onSeek)
    val cancel by rememberUpdatedState(onCancel)
    val progress = value.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f
    val currentProgress by rememberUpdatedState(progress)
    val buffer = bufferedValue.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f
    var pressed by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var target by remember { mutableFloatStateOf(progress) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val chorusTracks = remember(chorus, durationMs, bounds.width, density) {
        playerSeekChorusTracks(chorus, durationMs, bounds.width.toFloat(), with(density) { 10.dp.toPx() })
    }
    val positionMs = (if (pressed) target else progress).toDouble() * durationMs
    val inChorus = chorus.any { positionMs >= it.startMs && positionMs < it.endMs }
    val chorusGlow by animateFloatAsState(if (inChorus) 1f else 0f, tween(280), label = "seek chorus colour")
    val glowTint = lerp(tint, PlayerSeekChorusGold, chorusGlow)
    val glow = remember(glowTint) { PlayerSeekGlow(glowTint) }
    val thickness = animateFloatAsState(if (dragging) 6f else 4f,
        tween(if (dragging) 220 else 280, easing = LinearEasing), label = "seek press")
    val glowAlpha = animateFloatAsState(if (enabled && !dragging) 1f else 0f,
        tween(if (dragging || !enabled) 220 else 280, easing = LinearEasing), label = "seek glow visibility")
    val buffered = animateFloatAsState(buffer, tween(180), label = "audio buffer progress")
    Canvas(modifier.fillMaxWidth().height(34.dp).onSizeChanged { bounds = it }.testTag(if (isVolume) "player_volume" else "player_seek").semantics {
        progressBarRangeInfo = ProgressBarRangeInfo(if (pressed) target else progress, 0f..1f)
        contentDescription = if (isVolume) "音量" else "播放进度"
        this[PlayerBufferedProgress] = buffer
        this[PlayerSeekVisuals] = PlayerSeekVisual(pressed, dragging, thickness.value)
        stateDescription = if (isVolume) "${((if (pressed) target else progress) * 100).toInt()}%" else "已加载 ${(buffer * 100).toInt()}%" + if (chorus.isEmpty()) "" else "；$chorusDescription"
        if (enabled) setProgress {
            if (!it.isFinite()) false else { seek(it.coerceIn(0f, 1f)); true }
        } else disabled()
    }.pointerInput(enabled, bounds) {
        if (!enabled || size.width <= 0) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture
            val width = size.width.toFloat()
            val initial = currentProgress
            val slop = viewConfiguration.touchSlop
            var previousX = down.position.x
            var committed = false
            pressed = true
            target = initial
            // Freeze the preview where playback was when the finger landed, never at the touch X.
            preview(target)
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    if (!change.pressed) {
                        val quickTap = !dragging && change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis &&
                            kotlin.math.abs(dx) <= slop && kotlin.math.abs(dy) <= slop &&
                            change.position.x in 0f..width && change.position.y in 0f..size.height.toFloat()
                        if (dragging || quickTap) {
                            // A short tap retains direct seeking; holding still only reveals the track.
                            change.consume()
                            committed = true
                            seek(if (dragging) target else (change.position.x / width).coerceIn(0f, 1f))
                        }
                        break
                    }
                    if (!dragging) {
                        if (kotlin.math.abs(dy) > slop && kotlin.math.abs(dy) >= kotlin.math.abs(dx)) break
                        if (kotlin.math.abs(dx) > slop) {
                            dragging = true
                            target = (initial + dx / width).coerceIn(0f, 1f)
                        } else if (change.position.x !in 0f..width || change.position.y !in 0f..size.height.toFloat()) break
                    } else {
                        // Accumulate clamped deltas so reversing at either edge responds immediately.
                        target = (target + (change.position.x - previousX) / width).coerceIn(0f, 1f)
                    }
                    previousX = change.position.x
                    if (dragging) { change.consume(); preview(target) }
                    // Leave a vertical gesture available to the surrounding player/pager.
                    val final = awaitPointerEvent(PointerEventPass.Final)
                    if (!dragging && final.changes.firstOrNull { it.id == down.id }?.isConsumed == true) break
                }
            } finally {
                // Also runs on disable, a new track, rotation or disposal of the player.
                pressed = false
                dragging = false
                if (!committed) cancel()
            }
        }
    }) {
        val y = size.height / 2
        val end = size.width * if (pressed) target else progress
        val stroke = thickness.value.dp.toPx()
        val ink = if (enabled) tint else tint.copy(alpha = .28f)
        if (!isVolume && glowAlpha.value > 0f) with(glow) { drawHalo(end, stroke, glowAlpha.value) }
        drawLine(tint.copy(alpha = .18f), Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
        if (buffered.value > 0f) drawLine(tint.copy(alpha = .42f), Offset(0f, y),
            Offset(size.width * buffered.value, y), stroke, StrokeCap.Round)
        if (end > 0f) drawLine(ink, Offset(0f, y), Offset(end, y), stroke, StrokeCap.Round)
        // Draw above the buffer/progress so markers remain visible after playback passes them.
        // Distinct played/unplayed shades preserve the playhead position inside a chorus.
        chorusTracks.forEach { track -> with(track) { draw(end, stroke, enabled) } }
        // Continue the highlight through the gold section and rounded cap without a separate white tip.
        if (!isVolume && enabled) with(glow) { drawHighlight(end, stroke) }
    }
}

@Composable internal fun PlayerTransportButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, playing: Boolean = false, direction: Int = 0, compact: Boolean = false) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed && enabled) .9f else 1f,
        tween(if (pressed) 90 else 140, easing = CubicBezierEasing(.2f, 0f, 0f, 1f)), label = "transport press")
    val glyph = animateFloatAsState(if (playing) 1f else 0f, tween(180, easing = LinearEasing), label = "play pause glyph")
    Box(modifier.size(if (compact) 48.dp else 68.dp).clip(androidx.compose.foundation.shape.CircleShape).pointerGlow(enabled).clickable(enabled = enabled, role = Role.Button, interactionSource = interactions,
        indication = LocalIndication.current, onClick = onClick).semantics {
            contentDescription = label; if (!enabled) disabled()
            this[PlayerButtonVisuals] = PlayerButtonVisual(pressed, scale.value, glyph.value, if (enabled) 1f else .28f)
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(if (compact) { if (direction == 0) 32.dp else 26.dp } else if (direction == 0) 40.dp else 30.dp).graphicsLayer {
            scaleX = scale.value; scaleY = scaleX
            translationX = direction * 3.dp.toPx() * ((1 - scale.value) / .1f)
        }) {
            val ink = (if(LocalDesktopLight.current)Color(0xff191c22) else Color.White).copy(alpha = if (enabled) 1f else .28f)
            if (direction == 0) {
                val progress=glyph.value
                Box(Modifier.fillMaxSize()){Symbol("play_arrow_fill1",ink,1f-progress);Symbol("pause_fill1",ink,progress)}
            }else Symbol(if(direction<0)"skip_previous_fill1" else "skip_next_fill1",ink)
        }
    }
}
internal fun formatPlayerTime(value: Long): String { val seconds = value.coerceAtLeast(0) / 1000; return "%d:%02d".format(seconds / 60, seconds % 60) }
internal fun playerChorusSegments(segments:List<ChorusSegment>,durationMs:Long)=segments.filter{it.startMs>=0&&it.endMs>it.startMs&&it.startMs<durationMs}
@Composable internal fun WidePlayerRightTabBar(
    selected: Int,
    queueCount: Int,
    onSelect: (Int) -> Unit,
) {
    val tabs = listOf("歌词", if (queueCount > 0) "队列 · $queueCount" else "队列", "详情")
    val pillShape = remember { RoundedCornerShape(20.dp) }
    Row(
        Modifier.glassSurface(LocalGlassBackdrop.current,pillShape)
            .border(1.dp, Color.White.copy(alpha = .09f), pillShape)
            .padding(3.dp)
            .testTag("player_wide_right_tabs"),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, title ->
            val active = selected == index
            val chipBg by animateColorAsState(
                if (active) Color.White.copy(alpha = .20f) else Color.Transparent,
                tween(180),
                label = "wide player tab bg",
            )
            val textColor by animateColorAsState(
                Color.White.copy(alpha = if (active) .96f else .58f),
                tween(180),
                label = "wide player tab text",
            )
            Box(
                Modifier.clip(RoundedCornerShape(17.dp))
                    .background(chipBg)
                    .pointerGlow().clickable(role = Role.Tab) { onSelect(index) }
                    .testTag("player_wide_tab_$index")
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title,
                    fontFamily=io.github.currencortex.music.ui.theme.LocalAppFont.current,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = textColor,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable internal fun PlayerFunctionBar(modifier: Modifier = Modifier, actionCount: Int = 3,
    transportAligned: Boolean = false, content: @Composable RowScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth().then(if (transportAligned) Modifier.padding(horizontal = 8.dp) else Modifier)
        .height(56.dp).testTag("player_function_bar")) {
        val gap = if (transportAligned) 0.dp else if (actionCount <= 3) 24.dp
            else ((maxWidth - 48.dp * actionCount) / (actionCount - 1)).coerceIn(0.dp, 12.dp)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically, content = content)
    }
}
