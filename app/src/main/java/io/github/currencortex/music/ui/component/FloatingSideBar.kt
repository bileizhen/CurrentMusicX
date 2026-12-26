package io.github.currencortex.music.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.SemanticsPropertyKey
import io.github.currencortex.music.ui.component.miuix.animation.DampedDragAnimation
import io.github.currencortex.music.ui.component.nativeui.ElasticPress
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.isInDarkTheme
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.roundToInt

/** The page and mini player reserve this strip; the actual floating panel is narrower. */
internal val SideNavigationSpace = 84.dp
internal val SideNavigationSpaceCompact = 72.dp
internal val SideMiniDockedMinHeight = 292.dp
internal data class SideWaterDropFrame(val index: Float, val press: Float, val scaleX: Float, val scaleY: Float)
internal val SideWaterDropVisual = SemanticsPropertyKey<SideWaterDropFrame>("SideWaterDropVisual")
internal val LocalMusicSideWaterDrop = staticCompositionLocalOf<(@Composable
    (Modifier, DampedDragAnimation, @Composable (Modifier) -> Unit) -> Unit)?> { null }
internal val LocalMusicNeutralSideWaterDrop = staticCompositionLocalOf<(@Composable
    (Modifier, DampedDragAnimation, @Composable (Modifier) -> Unit) -> Unit)?> { null }

internal data class DuoSideAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val active: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * iPhone Duo vertical side column:
 * - Top: primary tab navigation capsule (`FloatingSideBar`, starting with the profile avatar as "我的")
 * - Middle: scrollable music platform switcher (`SidePlatformSwitcher`)
 * - Bottom: playback control console (`SideMiniPlayer`) anchored in the bottom-right thumb zone
 */
@Composable internal fun DuoSideRail(
    selected: Int,
    labels: List<String>,
    icons: List<ImageVector>,
    onSelect: (Int) -> Unit,
    selectedIcons: List<ImageVector> = icons,
    actions: List<DuoSideAction> = emptyList(),
    compact: Boolean = false,
    tabTags: List<String>? = null,
    avatarTabIndex: Int? = null,
    avatarContent: (@Composable (mirror: Boolean) -> Unit)? = null,
    middleContent: (@Composable () -> Unit)? = null,
    bottomContent: (@Composable (compact: Boolean, dense: Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val railWidth = if (compact) 52.dp else 60.dp
    BoxWithConstraints(modifier.fillMaxHeight().width(railWidth).testTag("duo_side_rail")) {
        val densePlayer = compact && maxHeight < 420.dp
        val compactPlayer = compact || maxHeight < 630.dp
        val bottomReserve = when {
            bottomContent != null -> when {
                densePlayer -> 124.dp
                compactPlayer -> 150.dp
                else -> 242.dp
            }
            actions.isNotEmpty() -> {
                val itemSize = if (compact) 40.dp else 48.dp
                itemSize * actions.size + 4.dp * (actions.size - 1) + 12.dp
            }
            else -> 0.dp
        }
        val middleReserve = when {
            middleContent != null -> 160.dp
            bottomReserve > 0.dp -> 8.dp
            else -> 0.dp
        }
        val maxTopHeight = (maxHeight - bottomReserve - middleReserve).coerceAtLeast(120.dp)
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FloatingSideBar(
                selected = selected,
                labels = labels,
                icons = icons,
                onSelect = onSelect,
                modifier = Modifier.heightIn(max = maxTopHeight),
                selectedIcons = selectedIcons,
                showLabels = !compact,
                railWidth = railWidth,
                tabTags = tabTags,
                avatarTabIndex = avatarTabIndex,
                avatarContent = avatarContent,
            )
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = if (compact) 4.dp else 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                middleContent?.invoke()
            }
            if (bottomContent != null) {
                bottomContent(compactPlayer, densePlayer)
            } else if (actions.isNotEmpty()) {
                DuoSideUtilityCapsule(actions, compact = compact, railWidth = railWidth)
            }
        }
    }
}

@Composable private fun DuoSideUtilityCapsule(
    actions: List<DuoSideAction>,
    compact: Boolean,
    railWidth: Dp = if (compact) 52.dp else 60.dp,
    modifier: Modifier = Modifier,
) {
    val surface = LocalMusicDockSurface.current
    val dark = isInDarkTheme()
    val shape = remember(railWidth) { RoundedCornerShape(railWidth / 2) }
    val primary = COUITheme.colorScheme.primary
    val itemSize = if (compact) 40.dp else 48.dp
    ElasticPress(modifier.width(railWidth).testTag("duo_side_utility_capsule")) {
        surface(
            Modifier.fillMaxWidth()
                .dropShadow(shape, Shadow(radius = 8.dp, color = Color.Black, alpha = if (dark) .18f else .07f)),
            { shape },
        ) {
            Column(
                Modifier.fillMaxWidth().clip(shape).padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                actions.forEach { action ->
                    val interactions = remember { MutableInteractionSource() }
                    val pressed by interactions.collectIsPressedAsState()
                    val scale by animateFloatAsState(
                        if (pressed) .92f else 1f,
                        tween(if (pressed) 80 else 140),
                        label = "duo utility press",
                    )
                    val tint by animateColorAsState(
                        if (action.active) primary else COUITheme.colorScheme.labelPrimary,
                        tween(180),
                        label = "duo utility tint",
                    )
                    val bg by animateColorAsState(
                        if (action.active) primary.copy(alpha = if (dark) .22f else .14f) else Color.Transparent,
                        tween(180),
                        label = "duo utility bg",
                    )
                    Box(
                        Modifier.size(itemSize)
                            .testTag("duo_side_action_${action.id}")
                            .clip(CircleShape)
                            .background(bg)
                            .clickable(
                                interactionSource = interactions,
                                indication = null,
                                role = Role.Button,
                                onClick = action.onClick,
                            )
                            .semantics { contentDescription = action.label }
                            .graphicsLayer { scaleX = scale; scaleY = scale },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(action.icon, null, Modifier.size(21.dp), tint = tint)
                    }
                }
            }
        }
    }
}

/** A vertical tab capsule using the same material as the music dock. */
@Composable internal fun FloatingSideBar(selected: Int, labels: List<String>, icons: List<ImageVector>,
    onSelect: (Int) -> Unit, modifier: Modifier = Modifier, showLabels: Boolean = true,
    railWidth: Dp = if (showLabels) 60.dp else 52.dp,
    tabTags: List<String>? = null, avatarTabIndex: Int? = null,
    avatarContent: (@Composable (mirror: Boolean) -> Unit)? = null,
    selectedIcons: List<ImageVector> = icons) {
    val surface = LocalMusicDockSurface.current
    val dark = isInDarkTheme()
    val shape = remember(railWidth) { RoundedCornerShape(railWidth / 2) }
    val primary = COUITheme.colorScheme.primary
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val waterDrop = LocalMusicSideWaterDrop.current
    val scope = rememberCoroutineScope()
    val select by rememberUpdatedState(onSelect)
    val currentSelected by rememberUpdatedState(selected)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    BoxWithConstraints(modifier.width(railWidth).testTag("wide_navigation")) {
        val gap = if (showLabels) 4.dp else 2.dp
        val padding = 6.dp
        // Keep every tab button and selection highlight a concentric circle inside the pill.
        val minItem = if (showLabels) 44.dp else 36.dp
        val maxItem = if (showLabels) 48.dp else 40.dp
        val itemHeight = ((maxHeight - padding * 2 - gap * (labels.size - 1)) / labels.size).coerceIn(minItem, maxItem)
        val stride = itemHeight + gap
        val contentHeight = itemHeight * labels.size + gap * (labels.size - 1) + padding * 2
        val panelHeight = contentHeight.coerceAtMost(maxHeight)
        val scrollable = contentHeight > maxHeight
        val stridePx = with(density) { stride.toPx() }
        val indicatorCenter = with(density) { (padding + itemHeight / 2).toPx() }
        var dragging by remember { mutableStateOf(false) }
        val motion = remember(scope, stridePx, indicatorCenter, labels.size, touchSlop) {
            var distance = Offset.Zero
            var draggedPastSlop = false
            var startIndex = selected.toFloat()
            var dragTarget = startIndex
            DampedDragAnimation(scope, selected.toFloat(), 0f..labels.lastIndex.toFloat(), .001f, 1f, 78f / 56f,
                onDragStarted = { position ->
                    dragging = true
                    distance = Offset.Zero
                    draggedPastSlop = false
                    startIndex = ((position.y - indicatorCenter) / stridePx).roundToInt().coerceIn(labels.indices).toFloat()
                    dragTarget = startIndex
                    updateValue(dragTarget)
                },
                onDragStopped = {
                    val target = if (draggedPastSlop) dragTarget.roundToInt().coerceIn(labels.indices) else currentSelected
                    dragging = false
                    animateToValue(target.toFloat())
                    if (target != currentSelected) select(target)
                },
                onDragCancelled = {
                    dragging = false
                    animateToValue(currentSelected.toFloat())
                },
                onDrag = { _, amount ->
                    distance += amount
                    if (distance.getDistance() >= touchSlop) draggedPastSlop = true
                    dragTarget = (startIndex + distance.y / stridePx).coerceIn(0f, labels.lastIndex.toFloat())
                    updateValue(dragTarget)
                })
        }
        LaunchedEffect(selected, motion) {
            if (!dragging && motion.targetValue != selected.toFloat()) motion.animateToValue(selected.toFloat())
        }
        // In short split windows keep touch targets intact and reveal the selected item.
        LaunchedEffect(selected, itemHeight, panelHeight, scrollable) {
            if (!scrollable) {
                scroll.scrollTo(0)
                return@LaunchedEffect
            }
            val top = with(density) { (padding + stride * selected).toPx() }
            val bottom = top + with(density) { itemHeight.toPx() }
            val viewport = with(density) { panelHeight.toPx() }
            val offset = scroll.value.toFloat()
            val target = when {
                top < offset -> top
                bottom > offset + viewport -> bottom - viewport
                else -> offset
            }
            scroll.animateScrollTo(target.toInt().coerceAtLeast(0))
        }
        ElasticPress(Modifier.fillMaxWidth().height(panelHeight).testTag("side_surface_press")
            .then(if (scrollable) Modifier else motion.modifier)) {
            Box(Modifier.fillMaxSize()) {
                surface(Modifier.fillMaxSize()
                    .dropShadow(shape, Shadow(radius = 8.dp, color = Color.Black, alpha = if (dark) .18f else .07f)), { shape }) {
                    Box(Modifier.fillMaxSize().clip(shape)) {
                        // A fitted rail is a tab control. Even a zero-range verticalScroll installs
                        // overscroll handling and steals drags that start on unselected tabs.
                        Box(Modifier.fillMaxWidth().then(if (scrollable) Modifier.verticalScroll(scroll) else Modifier)) {
                            if (waterDrop == null) Box(Modifier.align(Alignment.TopCenter).padding(top = padding).size(itemHeight)
                                .graphicsLayer { translationY = motion.value * stridePx; scaleX = motion.scaleX; scaleY = motion.scaleY }
                                .testTag("side_tab_indicator").clip(CircleShape)
                                .background(primary.copy(alpha = if (dark) .20f else .12f)))
                            SideTabLabels(selected, labels, icons, onSelect, itemHeight, padding = padding, gap = gap,
                                showLabels = showLabels, tabTags = tabTags, avatarTabIndex = avatarTabIndex,
                                avatarContent = avatarContent, selectedIcons = selectedIcons)
                        }
                    }
                }
                if (waterDrop != null) Box(Modifier.fillMaxSize().then(if (scrollable) Modifier.clipToBounds() else Modifier)) {
                    waterDrop(Modifier.align(Alignment.TopCenter).padding(top = padding).size(itemHeight)
                        .graphicsLayer { translationY = motion.value * stridePx - if (scrollable) scroll.value else 0 }, motion) { mirrorModifier ->
                        Box(mirrorModifier.fillMaxSize().clip(shape)) {
                            SideTabLabels(selected, labels, icons, {}, itemHeight, padding = padding, gap = gap,
                                showLabels = showLabels, mirror = true,
                                modifier = Modifier.graphicsLayer { translationY = if (scrollable) -scroll.value.toFloat() else 0f },
                                mirrorScale = { 1f + .2f * motion.pressProgress },
                                tabTags = tabTags, avatarTabIndex = avatarTabIndex, avatarContent = avatarContent,
                                selectedIcons = selectedIcons)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SideTabLabels(selected: Int, labels: List<String>, icons: List<ImageVector>,
    onSelect: (Int) -> Unit, itemHeight: Dp, padding: Dp = 6.dp, gap: Dp = 4.dp,
    showLabels: Boolean = true, mirror: Boolean = false,
    modifier: Modifier = Modifier, mirrorScale: () -> Float = { 1f },
    tabTags: List<String>? = null, avatarTabIndex: Int? = null,
    avatarContent: (@Composable (mirror: Boolean) -> Unit)? = null,
    selectedIcons: List<ImageVector> = icons) {
    Column(modifier.fillMaxWidth().padding(padding).then(if (mirror) Modifier else Modifier.selectableGroup()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(gap)) {
        labels.forEachIndexed { index, label ->
            val interactions = remember { MutableInteractionSource() }
            val pressed by interactions.collectIsPressedAsState()
            val scale = animateFloatAsState(if (pressed) .94f else 1f,
                tween(if (pressed) 90 else 150), label = "side tab press")
            val tint = animateColorAsState(if (selected == index) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelPrimary,
                tween(180), label = "side tab tint")
            val itemTint = if (mirror) COUITheme.colorScheme.primary else tint.value
            val isAvatarTab = avatarTabIndex == index && avatarContent != null
            val tag = tabTags?.getOrNull(index) ?: "tab_$index"
            Column(Modifier.size(itemHeight)
                .then(if (mirror) Modifier else Modifier.testTag(tag).clip(CircleShape)
                    .selectable(selected == index, role = Role.Tab, interactionSource = interactions,
                        indication = null, onClick = { onSelect(index) })
                    .semantics { contentDescription = label })
                .graphicsLayer { scaleX = scale.value; scaleY = scaleX },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically)) {
                if (isAvatarTab) {
                    Box(Modifier.graphicsLayer { if (mirror) { scaleX = mirrorScale(); scaleY = scaleX } },
                        contentAlignment = Alignment.Center) {
                        avatarContent(mirror)
                    }
                } else {
                    Column(Modifier.graphicsLayer { if (mirror) { scaleX = mirrorScale(); scaleY = scaleX } },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Icon(if (mirror || selected == index) selectedIcons[index] else icons[index], null, Modifier.size(if (showLabels) 20.dp else 21.dp), tint = itemTint)
                        if (showLabels) {
                            val labelStyle = MusicTheme.typography.navLabel
                            Text(label, Modifier.clearAndSetSemantics {}, color = itemTint,
                                style = if (mirror || selected == index) labelStyle.copy(
                                    fontWeight = MusicTheme.typography.subsectionTitle.fontWeight,
                                ) else labelStyle,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
