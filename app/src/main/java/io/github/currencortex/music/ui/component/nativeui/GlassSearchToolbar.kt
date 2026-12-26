// SPDX-License-Identifier: GPL-3.0-only
// Native search toolbar unified on COUI 17 material panel & icons.
package io.github.currencortex.music.ui.component.nativeui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.ToolbarTextButton
import io.github.suqi8.coui.kmp.effect.COUIMaterialEffect.materialPanel
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.basic.Search
import io.github.suqi8.coui.kmp.icon.extended.Back
import io.github.suqi8.coui.kmp.icon.extended.Close
import io.github.suqi8.coui.kmp.theme.COUIRoundCorner
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic
import kotlin.math.*

internal data class GlassToolbarAction(val icon: ImageVector, val label: String,
    val onClick: () -> Unit, val tag: String)
internal val BarSearchGeometry = SemanticsPropertyKey<Rect>("BarSearchGeometry")
internal data class BarSearchPanes(val field: Rect, val left: Rect, val right: Rect)
internal val BarSearchPanesKey = SemanticsPropertyKey<BarSearchPanes>("BarSearchPanes")

/** COUI 17 expandable search toolbar: grouped action capsule expands into an inline search bar. */
@Composable internal fun GlassSearchToolbar(title: String, titleOpacity: Float, onBack: () -> Unit,
    active: Boolean, onActiveChange: (Boolean) -> Unit, value: String, onValueChange: (String) -> Unit,
    action: GlassToolbarAction, trailing: GlassToolbarAction, modifier: Modifier = Modifier,
    inputTag: String = "bar_query", searchTag: String = "bar_search_toggle", placeholder: String = "搜索",
    onSubmit: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selectionTitle: String = "",
    allSelected: Boolean = false,
    selectionBusy: Boolean = false,
    onSelectionClose: (() -> Unit)? = null,
    onSelectionToggleAll: (() -> Unit)? = null) {
    val colors = COUITheme.colorScheme
    val haptic = rememberCouiHaptic()
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val requester = remember { FocusRequester() }
    val motion = remember { BarSearchMotion(active) }
    val frame = motion.frame
    val groupInteraction = remember { MutableInteractionSource() }
    val fieldInteraction = remember { MutableInteractionSource() }
    val actionInteraction = remember { MutableInteractionSource() }
    val cancelInteraction = remember { MutableInteractionSource() }
    var origin by remember { mutableStateOf(Rect.Zero) }
    var withoutSearch by remember { mutableStateOf(Rect.Zero) }
    var leading by remember { mutableStateOf(Rect.Zero) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var measuredGroup by remember { mutableStateOf(Rect.Zero) }
    var measuredBack by remember { mutableStateOf(Rect.Zero) }
    val cancel by rememberUpdatedState<() -> Unit>({
        focus.clearFocus(); keyboard?.hide(); onValueChange(""); onActiveChange(false)
    })
    LaunchedEffect(selectionMode) {
        if (selectionMode && active) cancel()
    }
    BackHandler(active && !selectionMode) { cancel() }
    LaunchedEffect(active) { motion.animate(active) }
    LaunchedEffect(active, selectionMode) {
        if (active && !selectionMode) { withFrameNanos { }; requester.requestFocus(); keyboard?.show() }
    }
    fun open() {
        origin = measuredGroup
        val h = with(density) { 44.dp.toPx() }
        withoutSearch = if (rtl) Rect(origin.left, origin.top, origin.left + h, origin.bottom)
            else Rect(origin.right - h, origin.top, origin.right, origin.bottom)
        leading = measuredBack
        onActiveChange(true)
    }
    Crossfade(
        targetState = selectionMode,
        animationSpec = tween(200),
        modifier = modifier.fillMaxWidth().height(SettingsToolbarHeight),
        label = "glass_search_toolbar_selection",
    ) { inSelection ->
        if (inSelection) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .testTag("multi_select_toolbar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassIconButton(
                    onClick = {
                        haptic(CouiHapticEffect.Switch)
                        (onSelectionClose ?: onBack)()
                    },
                    description = "关闭",
                    modifier = Modifier.testTag("multi_select_close"),
                    enabled = !selectionBusy,
                ) {
                    Icon(COUIIcons.Close, null)
                }
                Text(
                    text = selectionTitle.ifBlank { "选择歌曲" },
                    modifier = Modifier.weight(1f).testTag("multi_select_title"),
                    style = COUITheme.textStyles.headlineS,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.labelPrimary,
                )
                ToolbarTextButton(
                    text = if (allSelected) "取消全选" else "全选",
                    onClick = {
                        haptic(CouiHapticEffect.Switch)
                        onSelectionToggleAll?.invoke()
                    },
                    modifier = Modifier.testTag("multi_select_toggle_all"),
                    enabled = !selectionBusy && onSelectionToggleAll != null,
                )
            }
            return@Crossfade
        }
    BoxWithConstraints(Modifier.fillMaxSize()
        .onGloballyPositioned { rootOrigin = it.positionInWindow() }) {
        val width = constraints.maxWidth.toFloat()
        val height = with(density) { 44.dp.toPx() }
        val gap = with(density) { 12.dp.toPx() }
        val inset = with(density) { 16.dp.toPx() }
        val top = (constraints.maxHeight - height) / 2f
        fun place(start: Float, end: Float) = Rect(if (rtl) width - end else start, top,
            if (rtl) width - start else end, top + height)
        val slot = place(inset + height + gap, width - inset - height - gap)
        val actionRest = place(inset, inset + height)
        val cancelRest = place(width - inset - height, width - inset)
        // A restored open search has not measured its closed buttons yet.
        val source = if (origin.isEmpty) place(width - inset - height * 3 - gap, width - inset - height - gap) else origin
        val home = if (!withoutSearch.isEmpty) withoutSearch else if (rtl)
            Rect(source.left, source.top, source.left + height, source.bottom)
            else Rect(source.right - height, source.top, source.right, source.bottom)
        val back = leading.takeUnless { it.isEmpty } ?: actionRest
        fun lifted(rect: Rect, lift: Float): Rect {
            val scale = 1 + lift * min(.25f, with(density) { 16.dp.toPx() } / rect.size.maxDimension.coerceAtLeast(1f))
            return Rect(rect.center - Offset(rect.width * scale, rect.height * scale) / 2f, rect.size * scale)
        }
        val grown = max(0f, frame.growth)
        val group = glassLerp(source, home, frame.collapse)
        val from = glassLerp(group, back, frame.towardLeading)
        val field = lifted(glassLerp(from, slot, frame.growth), frame.lift)
        fun flank(rest: Rect, leads: Boolean, home: Rect? = null): Rect {
            val facesRight = leads != rtl
            val reach = glassLerp(height / 2, -gap, grown)
            val anchor = if (facesRight) field.left + reach else field.right - reach
            val size = rest.size * grown
            var rect = Rect(Offset(if (facesRight) anchor - size.width else anchor, rest.center.y - size.height / 2), size)
            if (home != null) rect = glassLerp(rect, glassLerp(home, rest, grown), frame.towardLeading)
            return lifted(rect, frame.lift)
        }
        val left = flank(actionRest, true)
        val right = flank(cancelRest, false, home)
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp)
            .then(if (active) Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(false, PointerEventPass.Initial).consume()
                    do { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.forEach { it.consume() } }
                    while (e.changes.any { it.pressed })
                }
            } else Modifier), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassIconButton(onBack, "返回", Modifier.testTag("navigate_back")
                .onGloballyPositioned { measuredBack = it.boundsInWindow().translate(-rootOrigin) }
                .graphicsLayer { alpha = frame.leading }, enabled = !active) { Icon(COUIIcons.Back, null) }
            Text(title, Modifier.weight(1f).barSearchFade(frame.title * titleOpacity),
                style = COUITheme.textStyles.headlineS,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelPrimary)
            Row(
                Modifier
                    .height(44.dp)
                    .width(44.dp * (2 - frame.collapse))
                    .onGloballyPositioned { if (!active && frame.growth == 0f) measuredGroup = it.boundsInWindow().translate(-rootOrigin) }
                    .graphicsLayer {
                        alpha = frame.actions
                        val scale = 1 + (frame.lift + frame.swell) * min(.25f, 16.dp.toPx() / size.width.coerceAtLeast(1f))
                        scaleX = scale; scaleY = scale
                    }
                    .materialPanel(
                        interactionSource = groupInteraction,
                        cornerRadius = COUIRoundCorner.Full,
                        motionEnabled = !active,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BareBarButton(COUIIcons.Basic.Search, "搜索", ::open, Modifier.width(44.dp * (1 - frame.collapse).coerceAtLeast(0f))
                    .fillMaxHeight().barSearchFade(frame.glyph).testTag(searchTag), !active)
                BareBarButton(action.icon, action.label, action.onClick, Modifier.size(44.dp).testTag(action.tag), !active)
            }
            GlassIconButton(trailing.onClick, trailing.label,
                Modifier.testTag(trailing.tag).barSearchFade(frame.actions), enabled = !active) { Icon(trailing.icon, null) }
        }
        if (active || frame.surface > 0f) {
            Box(
                Modifier.matchParentSize().testTag("${inputTag}_surface").semantics {
                    this[BarSearchGeometry] = field
                    this[BarSearchPanesKey] = BarSearchPanes(field, left, right)
                },
            )
            Box(
                Modifier
                    .barSearchRect(field, density)
                    .graphicsLayer { alpha = frame.surface }
                    .materialPanel(
                        interactionSource = fieldInteraction,
                        cornerRadius = COUIRoundCorner.Full,
                        motionEnabled = false,
                        spotLightSuppressed = { true },
                    ),
            ) {
                Box(Modifier.fillMaxSize().clip(CircleShape)) {
                    GlassSearchField(value, onValueChange,
                        Modifier.wrapContentSize(Alignment.CenterStart, unbounded = true).width(with(density) { slot.width.toDp() })
                            .height(44.dp).barSearchFade(frame.content)
                            .then(if (!active) Modifier.clearAndSetSemantics {} else Modifier),
                        requester, inputTag, placeholder, onSubmit = { onSubmit?.invoke(); focus.clearFocus(); keyboard?.hide() }, enabled = active)
                }
            }
            Box(
                Modifier
                    .barSearchFlank(left, height)
                    .graphicsLayer { alpha = frame.surface }
                    .materialPanel(
                        interactionSource = actionInteraction,
                        cornerRadius = 22.dp,
                        motionEnabled = active,
                    )
                    .barSearchFade(frame.flank)
                    .then(if (!active) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                BareBarButton(action.icon, action.label, action.onClick, Modifier.fillMaxSize().testTag(action.tag), active, actionInteraction)
            }
            Box(
                Modifier
                    .barSearchFlank(right, height)
                    .graphicsLayer { alpha = frame.surface }
                    .materialPanel(
                        interactionSource = cancelInteraction,
                        cornerRadius = 22.dp,
                        motionEnabled = active,
                    )
                    .barSearchFade(frame.flank)
                    .then(if (!active) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .testTag("${inputTag}_cancel")
                        .clickable(
                            enabled = active,
                            role = Role.Button,
                            interactionSource = cancelInteraction,
                            indication = null,
                        ) { cancel() }
                        .semantics { contentDescription = "取消搜索" },
                    contentAlignment = Alignment.Center,
                ) { Icon(MusicIcons.Close, null, Modifier.size(22.dp), tint = colors.labelPrimary) }
            }
        }
    }
    }
}

@Composable private fun BareBarButton(
    icon: ImageVector,
    label: String,
    click: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    Box(
        modifier
            .couiPressScale(interactionSource, enabled = enabled)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = click,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = COUITheme.colorScheme.labelPrimary)
    }
}

private fun Modifier.barSearchFade(opacity: Float): Modifier = graphicsLayer {
    alpha = opacity.coerceIn(0f, 1f)
}.blur((6 * (1 - opacity.coerceIn(0f, 1f))).dp, BlurredEdgeTreatment.Unbounded)

private fun Modifier.barSearchRect(rect: Rect, density: Density): Modifier = absoluteOffset {
    IntOffset(rect.left.roundToInt(), rect.top.roundToInt())
}.size(with(density) { rect.width.coerceAtLeast(1f).toDp() }, with(density) { rect.height.coerceAtLeast(1f).toDp() })

private fun Modifier.barSearchFlank(rect: Rect, height: Float): Modifier = size(44.dp).graphicsLayer {
    transformOrigin = TransformOrigin(0f, 0f)
    translationX = rect.left; translationY = rect.top
    scaleX = rect.width / height; scaleY = rect.height / height
}
