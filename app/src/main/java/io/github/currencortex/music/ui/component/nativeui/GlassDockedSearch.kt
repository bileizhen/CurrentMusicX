// SPDX-License-Identifier: GPL-3.0-only
// Native search capsule unified on COUI 17 material panel & button motion.
package io.github.currencortex.music.ui.component.nativeui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.effect.COUIMaterialEffect.materialPanel
import io.github.suqi8.coui.kmp.theme.COUIRoundCorner
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

internal const val DockedSearchHeight = 48
internal const val DockedSearchMargin = 16
internal const val DockedSearchInset = DockedSearchHeight + DockedSearchMargin
internal val DockedSearchFrame = SemanticsPropertyKey<GlassPopupFrame>("DockedSearchFrame")
internal val DockedSearchExpansion = SemanticsPropertyKey<Float>("DockedSearchExpansion")

private val DockedSearchSpring = spring(dampingRatio = 1f, stiffness = 322.27f, visibilityThreshold = 0.001f)

/** common/search.dart: every whitespace-separated term must occur, regardless of order/case. */
internal class MusicSearchQuery(text: String) {
    private val terms = text.lowercase(Locale.ROOT).split(Regex("[\\p{Z}\\s]+"))
    fun matches(vararg fields: String): Boolean {
        val haystack = fields.joinToString("\n").lowercase(Locale.ROOT)
        return terms.filter(String::isNotEmpty).all(haystack::contains)
    }
}

/** COUI 17 search capsule; its close button springs out when focused, non-empty, or sheet-driven. */
@Composable internal fun GlassDockedSearch(value: String, onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier, inputTag: String = "settings_search",
    placeholder: String = "搜索", focusRequester: FocusRequester? = null,
    onInputFocus: (Boolean) -> Unit = {}, onSubmit: (() -> Unit)? = null,
    onActivate: (() -> Unit)? = null, submitTag: String? = null, clearTag: String = "${inputTag}_clear",
    onCancel: () -> Unit = {}, leadingContent: (@Composable () -> Unit)? = null,
    expansionOverride: (() -> Float)? = null) {
    val colors = COUITheme.colorScheme
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val ownedRequester = remember { FocusRequester() }
    val requester = focusRequester ?: ownedRequester
    var focused by remember { mutableStateOf(false) }
    val active = onActivate == null && (focused || value.isNotEmpty())
    val motion = if (expansionOverride == null) {
        animateFloatAsState(
            targetValue = if (active) 1f else 0f,
            animationSpec = DockedSearchSpring,
            label = "COUI docked search",
        )
    } else null
    val readExpansion = rememberUpdatedState(expansionOverride ?: { motion?.value ?: 0f })
    val cancelInteractive by remember(active, expansionOverride) {
        derivedStateOf { if (expansionOverride != null) readExpansion.value() > 0.5f else active }
    }
    val capsuleSettled by remember(expansionOverride) {
        derivedStateOf { readExpansion.value() >= 0.98f }
    }
    val pageBackground = colors.background
    val fieldInteraction = remember { MutableInteractionSource() }
    val change by rememberUpdatedState(onValueChange)
    val cancelSearch by rememberUpdatedState<() -> Unit>({
        focus.clearFocus(); keyboard?.hide(); change(""); onCancel()
    })
    val heightPx = with(density) { DockedSearchHeight.dp.toPx() }
    val gapPx = with(density) { 12.dp.toPx() }
    var lastWidthPx by remember { mutableFloatStateOf(0f) }
    Box(modifier.fillMaxWidth().height(DockedSearchHeight.dp)
        .then(if (onActivate != null && leadingContent == null) Modifier.semantics(mergeDescendants = true) {
            role = Role.Button
            onClick("搜索") { onActivate(); true }
        } else Modifier)
        .testTag("${inputTag}_dock")
        .semantics { this[DockedSearchExpansion] = readExpansion.value().coerceIn(0f, 1.15f) }) {
        // Keep the cancel button mounted while editable so opening the search sheet never compiles
        // or allocates IconButton shaders mid-flight. Anchor it to the trailing edge, reveal it only
        // after the capsule clears its space, and paint the page color inside its circle while the
        // layer animates so COUI's ColorDodge+Luminosity materialPanel never turns dark gray offscreen.
        if (onActivate == null) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(DockedSearchHeight.dp)
                    .zIndex(0f)
                    .graphicsLayer {
                        val expansion = readExpansion.value().coerceIn(0f, 1.15f)
                        val reveal = ((expansion - 0.25f) / 0.55f).coerceIn(0f, 1f)
                        val scale = 0.62f + 0.38f * reveal
                        transformOrigin = TransformOrigin(if (rtl) 0f else 1f, 0.5f)
                        scaleX = scale
                        scaleY = scale
                        alpha = ((expansion - 0.30f) / 0.45f).coerceIn(0f, 1f)
                    },
            ) {
                IconButton(
                    onClick = cancelSearch,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            if (readExpansion.value() < 0.999f) {
                                drawCircle(
                                    color = pageBackground,
                                    radius = (size.minDimension / 2f - 0.5.dp.toPx()).coerceAtLeast(0f),
                                )
                            }
                        }
                        .then(
                            if (cancelInteractive) Modifier.testTag("${inputTag}_cancel").semantics { contentDescription = "取消搜索" }
                            else Modifier.clearAndSetSemantics {},
                        ),
                    enabled = cancelInteractive,
                    minWidth = DockedSearchHeight.dp,
                    minHeight = DockedSearchHeight.dp,
                    cornerRadius = (DockedSearchHeight / 2).dp,
                ) {
                    Icon(MusicIcons.Close, null, Modifier.size(22.dp), tint = colors.labelPrimary)
                }
            }
        }
        // Measure the capsule width directly in layout phase from readExpansion so the bar narrows
        // and widens smoothly without recomposing GlassDockedSearch. Keep BasicTextField at a stable
        // measure width while animating (clipped to the capsule) so CJK placeholder ellipsis never
        // re-shapes text on every frame of the transition.
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .zIndex(1f)
                .layout { measurable, constraints ->
                    lastWidthPx = constraints.maxWidth.toFloat()
                    val grown = max(readExpansion.value().coerceIn(0f, 1.15f), 0f)
                    val endPx = (constraints.maxWidth - (heightPx + gapPx) * grown)
                        .roundToInt()
                        .coerceIn(1, constraints.maxWidth.coerceAtLeast(1))
                    val placeable = measurable.measure(Constraints.fixed(endPx, constraints.maxHeight))
                    layout(endPx, constraints.maxHeight) {
                        placeable.place(0, 0)
                    }
                }
                .materialPanel(
                    interactionSource = fieldInteraction,
                    cornerRadius = COUIRoundCorner.Full,
                    motionEnabled = onActivate != null,
                    spotLightSuppressed = { onActivate == null },
                )
                .testTag("${inputTag}_surface")
                .semantics {
                    val width = lastWidthPx
                    val expansion = readExpansion.value().coerceIn(0f, 1.15f)
                    val grown = max(expansion, 0f)
                    val endPx = (width - (heightPx + gapPx) * grown).coerceAtLeast(1f)
                    val fieldRect = if (rtl) Rect(width - endPx, 0f, width, heightPx) else Rect(0f, 0f, endPx, heightPx)
                    val cancelRect = if (grown <= 0.001f) Rect.Zero else {
                        val start = if (rtl) heightPx else width - heightPx
                        val shift = (if (rtl) -1 else 1) * heightPx / 2f * (1f - expansion)
                        if (rtl) Rect(start + shift - heightPx * grown, heightPx * (1f - grown) / 2f, start + shift, heightPx * (1f + grown) / 2f)
                        else Rect(start + shift, heightPx * (1f - grown) / 2f, start + shift + heightPx * grown, heightPx * (1f + grown) / 2f)
                    }
                    this[DockedSearchFrame] = GlassPopupFrame(fieldRect, heightPx / 2f, cancelRect, 1f, 1f, 1f, 0f)
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .layout { measurable, constraints ->
                        val childWidth = if (onActivate == null && !capsuleSettled && lastWidthPx > 0f) {
                            maxOf(constraints.maxWidth, lastWidthPx.roundToInt())
                        } else {
                            constraints.maxWidth
                        }
                        val placeable = measurable.measure(Constraints.fixed(childWidth, constraints.maxHeight))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.placeRelative(0, 0)
                        }
                    },
            ) {
                GlassSearchField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxSize(),
                    requester = requester,
                    inputTag = inputTag,
                    placeholder = placeholder,
                    onInputFocus = { focused = it; onInputFocus(it) },
                    onSubmit = onSubmit,
                    submitTag = submitTag,
                    clearTag = clearTag,
                    onActivate = onActivate,
                    leadingContent = leadingContent,
                )
            }
        }
    }
}
