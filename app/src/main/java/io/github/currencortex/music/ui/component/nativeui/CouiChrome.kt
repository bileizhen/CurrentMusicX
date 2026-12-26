// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component.nativeui

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.blur.Backdrop
import io.github.suqi8.coui.kmp.blur.LayerBackdrop
import io.github.suqi8.coui.kmp.blur.MaterialBlendMode
import io.github.suqi8.coui.kmp.blur.MaterialBlurStyle
import io.github.suqi8.coui.kmp.blur.TopAppBarGlow
import io.github.suqi8.coui.kmp.blur.TopAppBarGlowDefaults
import io.github.suqi8.coui.kmp.blur.ViewBlurStyle
import io.github.suqi8.coui.kmp.blur.couiMaterialBlur
import io.github.suqi8.coui.kmp.blur.couiViewBlur
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.effect.MaterialBackdropProvider
import io.github.suqi8.coui.kmp.effect.MaterialBlurBlendMode
import io.github.suqi8.coui.kmp.effect.MaterialBlurProvider
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Whether COUI 17 runtime-shader blur is active for the current composition. */
@Composable
internal fun isCouiMaterialBlurActive(): Boolean =
    Build.VERSION.SDK_INT >= 33 &&
        LocalGlassBlurEnabled.current &&
        LocalView.current.isHardwareAccelerated &&
        isRuntimeShaderSupported()

/**
 * Records a page over its solid [background] for COUI 17 [TopAppBarGlow] and popup blur.
 * Callers must only sample this backdrop from siblings outside the recorded container.
 */
@Composable
internal fun rememberCouiGlowBackdrop(
    background: Color = COUITheme.colorScheme.background,
    enabled: Boolean = true,
): LayerBackdrop? {
    if (!enabled || !isCouiMaterialBlurActive()) return null
    return rememberLayerBackdrop(backgroundColor = background)
}

/**
 * Bridges a page backdrop to COUI 17 material controls (`LocalMaterialBackdrop` — floating bars,
 * toolbars, FABs, and material buttons). Callers must never sample a backdrop that records the
 * control itself.
 */
@Composable
fun rememberCouiMaterialBackdrop(backdrop: Backdrop?): MaterialBackdropProvider? {
    val activeBackdrop = backdrop?.takeIf { isCouiMaterialBlurActive() }
    return remember(activeBackdrop) {
        activeBackdrop?.let { resolvedBackdrop ->
            MaterialBackdropProvider { spec, shape ->
                Modifier.couiViewBlur(
                    backdrop = resolvedBackdrop,
                    style = ViewBlurStyle(
                        blurRadiusPx = spec.blurRadiusPx,
                        layer1 = spec.layer1,
                        mode1 = spec.mode1,
                        layer2 = spec.layer2,
                        mode2 = spec.mode2,
                    ),
                    shape = shape,
                )
            }
        }
    }
}

/**
 * Bridges a page backdrop to COUI 17 popup blur (`LocalPopupMaterialBlur`) and
 * panel blur (`LocalPanelMaterialBlur`).
 */
@Composable
internal fun rememberCouiPopupMaterialBlur(backdrop: Backdrop?): MaterialBlurProvider? {
    val activeBackdrop = backdrop?.takeIf { isCouiMaterialBlurActive() }
    return remember(activeBackdrop) {
        activeBackdrop?.let { resolvedBackdrop ->
            MaterialBlurProvider { spec, shape ->
                Modifier.couiMaterialBlur(
                    backdrop = resolvedBackdrop,
                    style = MaterialBlurStyle(
                        blurRadiusPx = spec.blurRadiusPx,
                        mixColor = spec.mixColor,
                        blendColor = spec.blendColor,
                        blendMode = when (spec.blendMode) {
                            MaterialBlurBlendMode.Overlay -> MaterialBlendMode.Overlay
                            MaterialBlurBlendMode.ColorDodge -> MaterialBlendMode.ColorDodge
                            MaterialBlurBlendMode.GlowOverlay -> MaterialBlendMode.GlowOverlay
                            MaterialBlurBlendMode.GlowColorDodge -> MaterialBlendMode.GlowColorDodge
                        },
                    ),
                    shape = shape,
                )
            }
        }
    }
}

/** COUI responsive wide-window threshold: 840dp wide, or 600dp wide in landscape. */
@Composable
internal fun isCouiWideWindow(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        val width = size.width.toDp()
        val height = size.height.toDp()
        width >= 840.dp || (width >= 600.dp && height < width)
    }
}

private val CouiPressInSpring = spring(dampingRatio = 1f, stiffness = 438.65f, visibilityThreshold = 0.001f)
private val CouiPressReleaseSpring = spring(dampingRatio = 0.5f, stiffness = 157.91f, visibilityThreshold = 0.0001f)

/** COUI 17 press-scale spring matching ColorOS `COUIPressAnimatorUnit` candy press/release curves. */
@Composable
internal fun Modifier.couiPressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    targetScale: Float = 0.965f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) targetScale else 1f,
        animationSpec = if (enabled && pressed) CouiPressInSpring else CouiPressReleaseSpring,
        label = "coui_press_scale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * COUI 17 top-bar backing layer: condensed-light [TopAppBarGlow] over the recorded page, or
 * a subtle scrim when a custom root wallpaper is active behind a root tab.
 */
@Composable
internal fun rememberCouiTopBarGlow(
    backdrop: LayerBackdrop?,
    scrollOffsetPx: () -> Float,
    baseColor: Color = COUITheme.colorScheme.background,
    isDark: Boolean = COUITheme.isDark,
    rootBackgroundActive: Boolean = false,
): (@Composable BoxScope.() -> Unit)? {
    if (rootBackgroundActive) {
        val thresholdPx = with(LocalDensity.current) { TopAppBarGlowDefaults.AlphaScrollThreshold.toPx() }
        return {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val progress = if (thresholdPx > 0f) (scrollOffsetPx() / thresholdPx).coerceIn(0f, 1f) else 0f
                        drawRect(
                            Brush.verticalGradient(
                                listOf(
                                    baseColor.copy(alpha = 0.22f + 0.56f * progress),
                                    baseColor.copy(alpha = 0.08f + 0.36f * progress),
                                    Color.Transparent,
                                ),
                            ),
                        )
                    },
            )
        }
    }
    if (backdrop == null) return null
    return {
        TopAppBarGlow(
            backdrop = backdrop,
            scrollOffsetPx = scrollOffsetPx,
            isDark = isDark,
            baseColor = baseColor,
            enabled = true,
        )
    }
}
