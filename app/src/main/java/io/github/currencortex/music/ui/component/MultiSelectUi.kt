// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.nativeui.isCouiMaterialBlurActive
import io.github.currencortex.music.ui.component.nativeui.rememberCouiMaterialBackdrop
import io.github.currencortex.music.ui.component.nativeui.rememberCouiPopupMaterialBlur
import io.github.suqi8.coui.kmp.basic.Checkbox
import io.github.suqi8.coui.kmp.basic.DropdownDefaults
import io.github.suqi8.coui.kmp.basic.DropdownImpl
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.basic.FloatingEditToolbar
import io.github.suqi8.coui.kmp.basic.FloatingEditToolbarDefaults
import io.github.suqi8.coui.kmp.basic.FloatingEditToolbarItem
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarScrim
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.InfiniteProgressIndicator
import io.github.suqi8.coui.kmp.basic.ListPopupColumn
import io.github.suqi8.coui.kmp.basic.PopupPositionProvider
import io.github.suqi8.coui.kmp.basic.SmallTopAppBar
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.ToolbarTextButton
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.effect.COUIMaterialEffect.materialPanel
import io.github.suqi8.coui.kmp.effect.LocalCOUIMaterialEffectEnabled
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Close
import io.github.suqi8.coui.kmp.icon.extended.More
import io.github.suqi8.coui.kmp.overlay.OverlayListPopup
import io.github.suqi8.coui.kmp.theme.COUIRoundCorner
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Immutable
data class MultiSelectAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/** Extra bottom scroll padding so the last song clears the floating COUI edit bar. */
val MultiSelectBottomBarClearance: Dp = FloatingEditToolbarDefaults.MinHeight + 16.dp

/**
 * Shared COUI 17 multi-select container:
 * - Records [content] and the bottom [FloatingNavigationBarScrim] into one [LayerBackdrop].
 * - Draws COUI [FloatingEditToolbar] (plus optional busy pill and upward-opening overflow
 *   [OverlayListPopup]) outside the recording with [LocalMaterialBackdrop] so there is never
 *   self-sampling.
 */
@Composable
fun MultiSelectContainer(
    active: Boolean,
    actions: List<MultiSelectAction>,
    modifier: Modifier = Modifier,
    overflowActions: List<MultiSelectAction> = emptyList(),
    busy: Boolean = false,
    busyMessage: String? = null,
    scrimColor: Color = COUITheme.colorScheme.background,
    content: @Composable () -> Unit,
) {
    val haptic = rememberCouiHaptic()
    var overflowOpen by remember { mutableStateOf(false) }
    var toolbarSettledHidden by remember { mutableStateOf(!active) }
    LaunchedEffect(active) {
        if (active) {
            toolbarSettledHidden = false
        } else {
            overflowOpen = false
            delay(360L)
            toolbarSettledHidden = true
        }
    }
    LaunchedEffect(overflowActions.isEmpty()) {
        if (overflowActions.isEmpty()) overflowOpen = false
    }

    val blurActive = isCouiMaterialBlurActive()
    val backdrop = if (blurActive) rememberLayerBackdrop(backgroundColor = scrimColor) else null
    val recordBackdrop = backdrop != null && (active || !toolbarSettledHidden)
    val materialBackdrop = rememberCouiMaterialBackdrop(if (recordBackdrop) backdrop else null)
    val popupMaterialBlur = rememberCouiPopupMaterialBlur(if (recordBackdrop) backdrop else null)
    var moreAnchorBounds by remember { mutableStateOf(IntRect.Zero) }
    val showToolbar = active && (actions.isNotEmpty() || overflowActions.isNotEmpty())

    Box(modifier = modifier.fillMaxSize()) {
        // Keep content at a stable composition slot so toggling multi-select preserves scroll state.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (recordBackdrop) Modifier.layerBackdrop(backdrop) else Modifier),
        ) {
            content()
            AnimatedVisibility(
                visible = showToolbar,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                FloatingNavigationBarScrim(
                    modifier = Modifier.fillMaxWidth(),
                    color = scrimColor,
                )
            }
        }

        CompositionLocalProvider(
            LocalMaterialBackdrop provides materialBackdrop,
            LocalPopupMaterialBlur provides popupMaterialBlur,
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AnimatedVisibility(
                    visible = active && busy && !busyMessage.isNullOrBlank(),
                    enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 2 },
                ) {
                    MultiSelectBusyPill(
                        message = busyMessage.orEmpty(),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                // Dedicated Box pairing the FloatingEditToolbar with its overflow OverlayListPopup
                // so every FloatingEditToolbarItem remains a direct child of FloatingEditToolbar.
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    FloatingEditToolbar(
                        modifier = Modifier.testTag("multi_select_floating_bar"),
                        visible = showToolbar,
                        materialEffect = LocalCOUIMaterialEffectEnabled.current,
                        defaultWindowInsetsPadding = true,
                    ) {
                        actions.forEach { action ->
                            val itemEnabled = action.enabled && !busy
                            val itemColors = if (action.destructive) {
                                FloatingEditToolbarDefaults.itemColors(
                                    contentColor = COUITheme.colorScheme.error,
                                    disabledContentColor = COUITheme.colorScheme.error.copy(alpha = 0.35f),
                                )
                            } else {
                                FloatingEditToolbarDefaults.itemColors()
                            }
                            FloatingEditToolbarItem(
                                onClick = {
                                    overflowOpen = false
                                    haptic(CouiHapticEffect.Switch)
                                    action.onClick()
                                },
                                icon = action.icon,
                                label = action.label,
                                modifier = Modifier.testTag("multi_select_action_${action.id}"),
                                enabled = itemEnabled,
                                colors = itemColors,
                            )
                        }
                        if (overflowActions.isNotEmpty()) {
                            val anyOverflowEnabled = !busy && overflowActions.any { it.enabled }
                            FloatingEditToolbarItem(
                                onClick = {
                                    haptic(CouiHapticEffect.Switch)
                                    overflowOpen = !overflowOpen
                                },
                                icon = COUIIcons.More,
                                label = "更多",
                                modifier = Modifier
                                    .testTag("multi_select_action_more")
                                    .onGloballyPositioned { coords ->
                                        val rect = coords.boundsInWindow()
                                        moreAnchorBounds = IntRect(
                                            left = rect.left.roundToInt(),
                                            top = rect.top.roundToInt(),
                                            right = rect.right.roundToInt(),
                                            bottom = rect.bottom.roundToInt(),
                                        )
                                    },
                                enabled = anyOverflowEnabled,
                            )
                        }
                    }

                    if (overflowActions.isNotEmpty()) {
                        val positionProvider = remember {
                            AboveAnchorToolbarPopupPositionProvider { moreAnchorBounds }
                        }
                        OverlayListPopup(
                            show = overflowOpen && showToolbar,
                            popupPositionProvider = positionProvider,
                            alignment = PopupPositionProvider.Align.TopEnd,
                            onDismissRequest = { overflowOpen = false },
                            renderInRootScaffold = true,
                        ) {
                            val dropdownColors = DropdownDefaults.dropdownColors()
                            ListPopupColumn {
                                overflowActions.forEachIndexed { index, action ->
                                    val itemEnabled = action.enabled && !busy
                                    DropdownImpl(
                                        item = DropdownItem(
                                            text = action.label,
                                            enabled = itemEnabled,
                                            alert = action.destructive,
                                            icon = { iconModifier ->
                                                Icon(
                                                    imageVector = action.icon,
                                                    contentDescription = null,
                                                    modifier = iconModifier,
                                                )
                                            },
                                        ),
                                        optionSize = overflowActions.size,
                                        isSelected = false,
                                        index = index,
                                        dropdownColors = dropdownColors,
                                        enabled = itemEnabled,
                                        reserveIconSlot = true,
                                        onSelectedIndexChange = {
                                            overflowOpen = false
                                            haptic(CouiHapticEffect.Switch)
                                            action.onClick()
                                        },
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

/** Shared COUI 17 small top bar for multi-select mode on non-glass-search subpages. */
@Composable
fun MultiSelectTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    busy: Boolean,
    onClose: () -> Unit,
    onToggleSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Transparent,
) {
    val haptic = rememberCouiHaptic()
    val title = if (selectedCount > 0) "已选择 $selectedCount 首" else "选择歌曲"
    SmallTopAppBar(
        title = title,
        modifier = modifier.testTag("multi_select_top_bar"),
        color = color,
        navigationIcon = {
            IconButton(
                onClick = {
                    haptic(CouiHapticEffect.Switch)
                    onClose()
                },
                modifier = Modifier.testTag("multi_select_close"),
                enabled = !busy,
                minWidth = 44.dp,
                minHeight = 44.dp,
                cornerRadius = 22.dp,
            ) {
                Icon(
                    imageVector = COUIIcons.Close,
                    contentDescription = "关闭",
                    tint = COUITheme.colorScheme.labelPrimary,
                )
            }
        },
        actions = {
            ToolbarTextButton(
                text = if (allSelected) "取消全选" else "全选",
                onClick = {
                    haptic(CouiHapticEffect.Switch)
                    onToggleSelectAll()
                },
                modifier = Modifier.testTag("multi_select_toggle_all"),
                enabled = !busy,
            )
        },
        showDivider = false,
    )
}

/** Animated COUI 17 row checkbox; uses `onClick = null` so the enclosing clickable row owns input. */
@Composable
fun MultiSelectCheckbox(
    visible: Boolean,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandHorizontally(tween(200), expandFrom = Alignment.Start) + fadeIn(tween(180)),
        exit = shrinkHorizontally(tween(160), shrinkTowards = Alignment.Start) + fadeOut(tween(140)),
    ) {
        Box(
            modifier = Modifier.padding(end = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Checkbox(
                state = ToggleableState(checked),
                onClick = null,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun MultiSelectBusyPill(
    message: String,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .testTag("multi_select_busy_pill")
            .materialPanel(
                interactionSource = interactionSource,
                cornerRadius = COUIRoundCorner.Full,
                motionEnabled = false,
                spotLightSuppressed = { true },
            )
            .clip(CircleShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        InfiniteProgressIndicator(
            color = COUITheme.colorScheme.primary,
            size = 16.dp,
            strokeWidth = 2.dp,
        )
        Text(
            text = message,
            style = COUITheme.textStyles.bodyS,
            color = COUITheme.colorScheme.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private class AboveAnchorToolbarPopupPositionProvider(
    private val triggerBounds: () -> IntRect,
) : PopupPositionProvider {
    private val popupMargins: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

    override fun getMargins(): PaddingValues = popupMargins

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowBounds: IntRect,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
        popupMargin: IntRect,
        alignment: PopupPositionProvider.Align,
    ): IntOffset {
        val target = triggerBounds().takeUnless { it.isEmpty } ?: anchorBounds
        val minX = windowBounds.left + popupMargin.left
        val maxX = (windowBounds.right - popupMargin.right - popupContentSize.width).coerceAtLeast(minX)
        val rawX = if (layoutDirection == LayoutDirection.Ltr) {
            target.right - popupContentSize.width
        } else {
            target.left
        }
        val x = rawX.coerceIn(minX, maxX)
        val minY = windowBounds.top + popupMargin.top
        val maxY = (windowBounds.bottom - popupMargin.bottom - popupContentSize.height).coerceAtLeast(minY)
        val gap = popupMargin.bottom.coerceAtLeast(16)
        val aboveY = target.top - gap - popupContentSize.height
        val y = if (aboveY >= minY) aboveY else minY.coerceAtMost(maxY)
        return IntOffset(x, y)
    }
}
