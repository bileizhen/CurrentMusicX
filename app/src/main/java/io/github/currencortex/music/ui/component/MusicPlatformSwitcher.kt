package io.github.currencortex.music.ui.component

import androidx.activity.compose.BackHandler
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import io.github.currencortex.music.ui.component.miuix.animation.DampedDragAnimation
import io.github.currencortex.music.ui.component.nativeui.ElasticPress
import io.github.currencortex.music.ui.theme.isInDarkTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.currencortex.music.R
import io.github.currencortex.music.data.settings.MusicPlatform
import kotlin.math.roundToInt

private val PlatformRevealEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)
private val DisabledPlatformFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

private data class PlatformOption(
    val label: String,
    val icon: Int,
    val tag: String,
    val platform: MusicPlatform? = null,
)

/** The reveal, search-text displacement and selected icon share one horizontal position. */
@Composable
fun MusicPlatformSwitcher(
    platform: MusicPlatform,
    onSelect: (MusicPlatform) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by rememberSaveable(platform) { mutableStateOf(false) }
    var pendingSelection by rememberSaveable(platform) { mutableStateOf<MusicPlatform?>(null) }
    val selectionMotion = remember(platform) { Animatable(0f) }
    val onSelectLatest by rememberUpdatedState(onSelect)
    val active = LocalMusicPageActive.current && enabled
    val switching = pendingSelection != null
    val reveal by animateFloatAsState(
        targetValue = if (expanded || switching) 1f else 0f,
        animationSpec = tween(if (expanded) 300 else 240, easing = PlatformRevealEasing),
        label = "Platform reveal",
    )
    val progress = selectionMotion.value
    val position = reveal * (1f - progress)
    val scroll = rememberScrollState()
    val alternatives = remember(platform) {
        MusicPlatform.entries.filter { it != platform }.map {
            PlatformOption(it.label, platformIcon(it), it.name, it)
        } + listOf(
            PlatformOption("Spotify", R.drawable.ic_platform_spotify, "SPOTIFY"),
            PlatformOption("YouTube Music", R.drawable.ic_platform_youtube_music, "YOUTUBE_MUSIC"),
        )
    }

    BackHandler(enabled = expanded && active && !switching) { expanded = false }

    LaunchedEffect(active) {
        if (!active) expanded = false
    }
    LaunchedEffect(expanded) {
        if (!expanded) scroll.scrollTo(0)
    }
    LaunchedEffect(pendingSelection, platform) {
        val selection = pendingSelection ?: return@LaunchedEffect
        // Compose applies the system animation-duration scale, including zero duration.
        selectionMotion.animateTo(1f, tween(280, easing = PlatformRevealEasing))
        onSelectLatest(selection)
        // Keep the selected icon in place until the persisted platform reaches this page.
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.height(48.dp)) {
            val step = (maxWidth / (alternatives.size + 1)).coerceAtLeast(40.dp)
            val stepPx = with(LocalDensity.current) { step.toPx() }
            val cellWidth = 48.dp + (step - 48.dp) * position
            val contentWidth = cellWidth + step * alternatives.size * position
            Box(Modifier.width(contentWidth.coerceAtMost(maxWidth)).height(48.dp)
                .horizontalScroll(scroll, enabled = expanded && !switching)) {
                Box(Modifier.width(contentWidth).height(48.dp)) {
                    if (reveal > 0f || expanded || switching) {
                        alternatives.forEachIndexed { index, option ->
                            val selected = option.platform != null && option.platform == pendingSelection
                            val interactive = option.platform != null
                            Box(
                                Modifier.offset { IntOffset((stepPx * (index + 1) * position).roundToInt(), 0) }
                                    .width(cellWidth).height(48.dp)
                                    .zIndex(if (selected) 2f else 1f)
                                    .graphicsLayer {
                                        alpha = if (selected) 1f else reveal * (1f - progress)
                                        val scale = .88f + .12f * reveal
                                        scaleX = scale
                                        scaleY = scale
                                    }
                                    .clip(CircleShape)
                                    .testTag("home_platform_${option.tag}")
                                    .semantics {
                                        contentDescription = if (interactive) "切换至${option.label}" else "${option.label}，暂未开放"
                                        if (!interactive) disabled()
                                    }
                                    .then(if (interactive) Modifier.clickable(
                                        enabled = active && expanded && !switching && reveal > .95f,
                                        role = Role.Button,
                                        onClickLabel = "切换至${option.label}",
                                        onClick = { pendingSelection = option.platform },
                                    ) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                MusicPlatformIcon(option.icon, enabled = interactive)
                            }
                        }
                    }
                    Box(
                        Modifier.width(cellWidth).height(48.dp).zIndex(3f)
                            .graphicsLayer {
                                alpha = (1f - progress * 1.5f).coerceAtLeast(0f)
                                translationX = -stepPx * .25f * progress
                                val scale = 1f - .16f * progress
                                scaleX = scale
                                scaleY = scale
                            }
                            .clip(CircleShape)
                            .testTag("home_platform_toggle")
                            .semantics {
                                contentDescription = "当前平台，${platform.label}"
                                stateDescription = when {
                                    switching -> "正在切换至${pendingSelection?.label}"
                                    expanded -> "已展开"
                                    else -> "已收起"
                                }
                            }
                            .clickable(
                                enabled = active && !switching,
                                role = Role.Button,
                                onClickLabel = if (expanded) "收起平台选择" else "展开平台选择",
                                onClick = { expanded = !expanded },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        MusicPlatformIcon(platformIcon(platform))
                    }
                }
            }
        }
    }
}

/**
 * Compact 3-slot circular damped-scroll platform switcher docked in the center of DuoSideRail.
 * Features uniform circular icons, neutral frosted selection (no blue tint clash), snap-to-detent
 * scrolling with haptic ticks, and the signature Liquid-Glass waterdrop lens on long-press drag.
 */
@Composable
internal fun SidePlatformSwitcher(
    platform: MusicPlatform,
    onSelect: (MusicPlatform) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = remember {
        MusicPlatform.entries.map { PlatformOption(it.label, platformIcon(it), it.name, it) } + listOf(
            PlatformOption("Spotify", R.drawable.ic_platform_spotify, "SPOTIFY"),
            PlatformOption("YouTube Music", R.drawable.ic_platform_youtube_music, "YOUTUBE_MUSIC"),
        )
    }
    val maxOptionIndex = (options.size - 1).coerceAtLeast(0)
    val surface = LocalMusicDockSurface.current
    val waterDrop = LocalMusicNeutralSideWaterDrop.current
    val dark = isInDarkTheme()
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val shape = remember { RoundedCornerShape(30.dp) }
    val slotSize = 44.dp
    val padding = 6.dp
    val visibleSlots = 3
    val viewportHeight = slotSize * visibleSlots
    val panelHeight = viewportHeight + padding * 2
    val slotPx = with(density) { slotSize.toPx() }
    val paddingPx = with(density) { padding.toPx() }
    val viewportPx = slotPx * visibleSlots
    val maxWindowIndex = (options.size - visibleSlots).coerceAtLeast(0)
    val selectedIndex = remember(platform) { MusicPlatform.entries.indexOf(platform).coerceAtLeast(0) }
    val currentSelected by rememberUpdatedState(selectedIndex)
    val onSelectLatest by rememberUpdatedState(onSelect)
    val initialWindow = remember { (selectedIndex - 1).coerceIn(0, maxWindowIndex) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialWindow)
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState, snapPosition = SnapPosition.Start)

    var longPressDragging by remember { mutableStateOf(false) }
    var dragMoved by remember { mutableStateOf(false) }
    var rawPointerY by remember { mutableStateOf(0f) }
    var dragTarget by remember { mutableStateOf(selectedIndex.toFloat()) }

    val motion = remember(scope, maxOptionIndex) {
        DampedDragAnimation(
            animationScope = scope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..maxOptionIndex.toFloat(),
            visibilityThreshold = .001f,
            initialScale = 1f,
            pressedScale = 76f / 56f,
            onDragStarted = {},
            onDragStopped = {},
            onDrag = { _, _ -> },
        )
    }

    LaunchedEffect(selectedIndex, motion) {
        if (!longPressDragging) {
            if (motion.targetValue != selectedIndex.toFloat()) {
                motion.animateToValue(selectedIndex.toFloat())
            }
            val targetWindow = (selectedIndex - 1).coerceIn(0, maxWindowIndex)
            if (listState.firstVisibleItemIndex != targetWindow || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(targetWindow)
            }
        }
    }

    // Crisp mechanical detent tick each time scrolling crosses a discrete slot boundary.
    LaunchedEffect(listState) {
        var lastDetent = listState.firstVisibleItemIndex
        snapshotFlow {
            val scrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
            (scrollPx / slotPx).roundToInt().coerceIn(0, maxWindowIndex)
        }.distinctUntilChanged().collect { detent ->
            if (detent != lastDetent && listState.isScrollInProgress) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            lastDetent = detent
        }
    }

    // Smooth frame-locked edge scrolling while dragging the liquid waterdrop near or past the
    // top/bottom rim, keeping the waterdrop pinned under the finger as all icons glide through it.
    LaunchedEffect(longPressDragging) {
        if (!longPressDragging) return@LaunchedEffect
        val minCenterY = paddingPx + slotPx * 0.5f
        val maxCenterY = paddingPx + viewportPx - slotPx * 0.5f
        val topTriggerY = minCenterY - slotPx * 0.10f
        val bottomTriggerY = maxCenterY + slotPx * 0.10f
        var lastFrameNs = 0L
        var lastTickSlot = dragTarget.roundToInt()
        while (longPressDragging) {
            val nowNs = withFrameNanos { it }
            val dtSec = if (lastFrameNs == 0L) 0f else ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNs = nowNs
            if (!dragMoved || dtSec <= 0f) continue

            val deltaPx = when {
                rawPointerY < topTriggerY -> {
                    val push = ((topTriggerY - rawPointerY) / slotPx).coerceIn(0f, 1.5f)
                    -slotPx * (2.6f + 2.4f * push) * dtSec
                }
                rawPointerY > bottomTriggerY -> {
                    val push = ((rawPointerY - bottomTriggerY) / slotPx).coerceIn(0f, 1.5f)
                    slotPx * (2.6f + 2.4f * push) * dtSec
                }
                else -> 0f
            }
            if (deltaPx != 0f) {
                val consumed = listState.scrollBy(deltaPx)
                if (consumed != 0f) {
                    val clampedY = rawPointerY.coerceIn(minCenterY, maxCenterY)
                    val scrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                    val updated = ((clampedY - paddingPx + scrollPx - slotPx * 0.5f) / slotPx)
                        .coerceIn(0f, maxOptionIndex.toFloat())
                    dragTarget = updated
                    motion.updateValue(updated)
                    val snapped = updated.roundToInt()
                    if (snapped != lastTickSlot) {
                        lastTickSlot = snapped
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
            } else {
                lastTickSlot = dragTarget.roundToInt()
            }
        }
    }

    val neutralRestColor = (if (dark) Color.White else Color.Black).copy(alpha = if (dark) .15f else .08f)

    ElasticPress(
        modifier.width(60.dp).height(panelHeight)
            .testTag("side_platform_switcher")
            .pointerInput(listState, motion, slotPx, paddingPx, maxOptionIndex, maxWindowIndex) {
                val holdTimeoutMs = 180L
                val touchSlop = viewConfiguration.touchSlop
                val minCenterY = paddingPx + slotPx * 0.5f
                val maxCenterY = paddingPx + viewportPx - slotPx * 0.5f
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val pointerId = down.id
                    val downScrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                    val downSlot = ((down.position.y - paddingPx + downScrollPx) / slotPx).toInt()
                    val startedOnActive = downSlot == currentSelected
                    var activated = false
                    var activatedByDrag = false
                    var cancelled = false
                    val startTime = System.currentTimeMillis()
                    var latestPos = down.position

                    // Engage waterdrop either after a brief hold on any icon OR immediately when
                    // dragging the currently active icon (matching the top navigation capsule).
                    while (!activated && !cancelled) {
                        val remaining = holdTimeoutMs - (System.currentTimeMillis() - startTime)
                        if (remaining <= 0L) {
                            activated = true
                            break
                        }
                        val event = withTimeoutOrNull(remaining) {
                            awaitPointerEvent(PointerEventPass.Initial)
                        }
                        if (event == null) {
                            activated = true
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == pointerId }
                        if (change == null || !change.pressed || change.changedToUpIgnoreConsumed()) {
                            cancelled = true
                            break
                        }
                        latestPos = change.position
                        if ((latestPos - down.position).getDistance() > touchSlop) {
                            if (startedOnActive) {
                                change.consume()
                                activated = true
                                activatedByDrag = true
                            } else {
                                cancelled = true
                            }
                            break
                        }
                    }

                    if (!activated) return@awaitEachGesture

                    // Waterdrop engaged: inflate liquid lens and own all pointer events on Initial pass
                    // so neither LazyColumn nor item clickable can steal the drag or fire an extra click.
                    val anchorPos = latestPos
                    longPressDragging = true
                    dragMoved = activatedByDrag
                    rawPointerY = latestPos.y
                    val initialClampedY = latestPos.y.coerceIn(minCenterY, maxCenterY)
                    val initialScrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                    val startSlot = ((initialClampedY - paddingPx + initialScrollPx - slotPx * 0.5f) / slotPx)
                        .coerceIn(0f, maxOptionIndex.toFloat())
                    dragTarget = startSlot
                    var lastHapticSlot = startSlot.roundToInt()
                    motion.updateValue(startSlot)
                    motion.press()
                    view.performHapticFeedback(
                        if (activatedByDrag) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.LONG_PRESS,
                    )

                    var endedNormally = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            change.consume()
                            if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                                endedNormally = true
                                break
                            }
                            if (!dragMoved && (change.position - anchorPos).getDistance() >= touchSlop * 0.35f) {
                                dragMoved = true
                            }
                            rawPointerY = change.position.y
                            val clampedY = rawPointerY.coerceIn(minCenterY, maxCenterY)
                            val scrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                            val updated = ((clampedY - paddingPx + scrollPx - slotPx * 0.5f) / slotPx)
                                .coerceIn(0f, maxOptionIndex.toFloat())
                            dragTarget = updated
                            motion.updateValue(updated)
                            val snapped = updated.roundToInt()
                            if (snapped != lastHapticSlot) {
                                lastHapticSlot = snapped
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    } finally {
                        longPressDragging = false
                        dragMoved = false
                        val finalScrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                        val nearestWindow = (finalScrollPx / slotPx).roundToInt().coerceIn(0, maxWindowIndex)
                        if (endedNormally) {
                            val targetIndex = dragTarget.roundToInt().coerceIn(0, maxOptionIndex)
                            val targetPlatform = options.getOrNull(targetIndex)?.platform
                            if (targetPlatform != null) {
                                motion.updateValue(targetIndex.toFloat())
                                motion.release()
                                if (targetIndex != currentSelected) {
                                    onSelectLatest(targetPlatform)
                                } else {
                                    scope.launch { listState.animateScrollToItem(nearestWindow) }
                                }
                            } else {
                                // Dropped on a coming-soon placeholder: spring back cleanly to active platform.
                                motion.updateValue(currentSelected.toFloat())
                                motion.release()
                                val activeWindow = (currentSelected - 1).coerceIn(0, maxWindowIndex)
                                scope.launch { listState.animateScrollToItem(activeWindow) }
                            }
                        } else {
                            motion.updateValue(currentSelected.toFloat())
                            motion.release()
                            scope.launch { listState.animateScrollToItem(nearestWindow) }
                        }
                    }
                }
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            surface(
                Modifier.fillMaxSize()
                    .dropShadow(shape, Shadow(radius = 8.dp, color = Color.Black, alpha = if (dark) .18f else .07f)),
                { shape },
            ) {
                Box(
                    modifier = Modifier.fillMaxSize().clip(shape),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (waterDrop == null) {
                        Box(
                            Modifier.padding(top = padding).size(slotSize)
                                .graphicsLayer {
                                    val scrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                                    translationY = motion.value * slotPx - scrollPx
                                    scaleX = motion.scaleX
                                    scaleY = motion.scaleY
                                }
                                .clip(CircleShape)
                                .background(neutralRestColor),
                        )
                    }
                    LazyColumn(
                        state = listState,
                        flingBehavior = flingBehavior,
                        overscrollEffect = null,
                        userScrollEnabled = !longPressDragging,
                        contentPadding = PaddingValues(vertical = padding),
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        itemsIndexed(options, key = { _, option -> option.tag }) { _, option ->
                            val active = option.platform != null && option.platform == platform
                            val interactive = option.platform != null
                            val interactions = remember { MutableInteractionSource() }
                            val pressed by interactions.collectIsPressedAsState()
                            val pressScale by animateFloatAsState(
                                targetValue = if (pressed && interactive && !longPressDragging) .90f else 1f,
                                animationSpec = tween(if (pressed) 80 else 150),
                                label = "side platform press",
                            )
                            Box(
                                modifier = Modifier
                                    .size(slotSize)
                                    .clip(CircleShape)
                                    .testTag("home_platform_${option.tag}")
                                    .semantics {
                                        contentDescription = if (active) "当前平台，${option.label}"
                                        else if (interactive) "切换至${option.label}"
                                        else "${option.label}，暂未开放"
                                        if (!interactive) disabled()
                                    }
                                    .then(
                                        if (interactive) Modifier.clickable(
                                            enabled = !longPressDragging,
                                            interactionSource = interactions,
                                            indication = null,
                                            role = Role.Button,
                                            onClickLabel = "切换至${option.label}",
                                            onClick = { if (!active) onSelect(option.platform) },
                                        ) else Modifier,
                                    )
                                    .graphicsLayer { scaleX = pressScale; scaleY = pressScale },
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(option.icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(32.dp).clip(CircleShape),
                                    colorFilter = if (interactive) null else DisabledPlatformFilter,
                                    alpha = when {
                                        !interactive -> .32f
                                        active -> 1f
                                        else -> .86f
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (waterDrop != null) {
                val clipRestToPill = !longPressDragging && motion.pressProgress <= 0.01f
                Box(Modifier.fillMaxSize().then(if (clipRestToPill) Modifier.clip(shape) else Modifier)) {
                    waterDrop(
                        Modifier.align(Alignment.TopCenter).padding(top = padding).size(slotSize)
                            .graphicsLayer {
                                val scrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                                val offsetY = motion.value * slotPx - scrollPx
                                translationY = offsetY
                                val overTop = (-offsetY / (slotPx * 0.85f)).coerceIn(0f, 1f)
                                val overBottom = ((offsetY - (viewportPx - slotPx)) / (slotPx * 0.85f)).coerceIn(0f, 1f)
                                val edgeFade = (1f - maxOf(overTop, overBottom)).coerceIn(0f, 1f)
                                alpha = if (longPressDragging || motion.pressProgress > 0.01f) 1f else edgeFade
                            },
                        motion,
                    ) { mirrorModifier ->
                        Box(
                            mirrorModifier.fillMaxSize().clip(shape),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            options.forEachIndexed { index, option ->
                                val interactive = option.platform != null
                                Box(
                                    Modifier.size(slotSize)
                                        .offset {
                                            val scrollPx = listState.firstVisibleItemIndex * slotPx + listState.firstVisibleItemScrollOffset
                                            IntOffset(0, (paddingPx + index * slotPx - scrollPx).roundToInt())
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        painter = painterResource(option.icon),
                                        contentDescription = null,
                                        modifier = Modifier.size(32.dp)
                                            .graphicsLayer {
                                                val s = 1f + .16f * motion.pressProgress
                                                scaleX = s
                                                scaleY = s
                                            }
                                            .clip(CircleShape),
                                        colorFilter = if (interactive) null else DisabledPlatformFilter,
                                        alpha = if (interactive) 1f else .32f,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicPlatformIcon(icon: Int, enabled: Boolean = true) {
    Image(
        painter = painterResource(icon),
        contentDescription = null,
        modifier = Modifier.size(32.dp).clip(CircleShape),
        colorFilter = if (enabled) null else DisabledPlatformFilter,
        alpha = if (enabled) 1f else .38f,
    )
}

internal fun platformIcon(platform: MusicPlatform): Int = when (platform) {
    MusicPlatform.NETEASE -> R.drawable.ic_platform_netease
    MusicPlatform.QQ_MUSIC -> R.drawable.ic_platform_qq_music
    MusicPlatform.KUGOU -> R.drawable.ic_platform_kugou
    MusicPlatform.QISHUI -> R.drawable.ic_platform_qishui
    MusicPlatform.BILIBILI -> R.drawable.ic_platform_bilibili
}
