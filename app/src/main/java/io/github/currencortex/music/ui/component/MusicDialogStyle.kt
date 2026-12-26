package io.github.currencortex.music.ui.component

import android.os.Build
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.component.nativeui.LiquidGlassOpticsKey
import io.github.currencortex.music.ui.component.nativeui.isCouiMaterialBlurActive
import io.github.suqi8.coui.kmp.basic.RadioButton
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.blur.*
import io.github.suqi8.coui.kmp.layout.DialogDefaults
import io.github.suqi8.coui.kmp.theme.*

internal val MusicDialogShape = RoundedCornerShape(32.dp)
internal val LocalMusicDialogBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }
internal val LocalMusicDialogEdgeToEdge = staticCompositionLocalOf { false }

@Composable internal fun musicDialogColors() = COUITheme.colorScheme

@Composable internal fun musicDialogFallbackColor() = DialogDefaults.backgroundColor()

/** Capture page content, never the root overlay itself (which would feed back into the blur). */
@Composable internal fun rememberMusicDialogBackdrop(): LayerBackdrop? =
    if (Build.VERSION.SDK_INT >= 33 && LocalView.current.isHardwareAccelerated && isRuntimeShaderSupported())
        rememberLayerBackdrop(backgroundColor = COUITheme.colorScheme.background) else null

@Composable internal fun Modifier.musicDialogBackdropSource(): Modifier {
    val backdrop = LocalMusicDialogBackdrop.current
    return if (backdrop != null) then(Modifier.layerBackdrop(backdrop)) else this
}

/** COUI 17 blurred dialog / floating panel material with native opaque fallback. */
@Composable internal fun Modifier.musicDialogMaterial(backdrop: Backdrop? = LocalMusicDialogBackdrop.current,
    shape: Shape = MusicDialogShape, drawFallback: Boolean = true, drawShadow: Boolean = true,
    visibility: (() -> Float)? = null): Modifier {
    val dark = COUITheme.isDark
    val blurBackdrop = backdrop?.takeIf { isCouiMaterialBlurActive() }
    val fadeContent = if (visibility != null) Modifier.graphicsLayer {
        alpha = visibility().coerceIn(0f, 1f)
    } else Modifier
    val shadow = if (drawShadow) Modifier.dropShadow(shape) {
        radius = 29.dp.toPx()
        offset = Offset(0f, 8.dp.toPx())
        color = Color.Black
        alpha = (if (dark) .22f else .12f) * (visibility?.invoke()?.coerceIn(0f, 1f) ?: 1f)
    } else Modifier
    val material = if (blurBackdrop != null) {
        Modifier.couiMaterialBlur(
            backdrop = blurBackdrop,
            style = MaterialBlurDefaults.dialog(dark),
            shape = shape,
        )
    } else if (drawFallback) {
        Modifier.background(musicDialogFallbackColor(), shape)
    } else Modifier
    return then(shadow)
        .then(fadeContent)
        .then(material)
        .semantics { this[LiquidGlassOpticsKey] = false }
        .border(.67.dp, Color.White.copy(alpha = if (dark) .12f else .55f), shape)
}

/** Full panel-width COUI 17 choice row with native [RadioButton] and divider. */
@Composable fun MusicDialogChoiceRow(label: String, selected: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true, showDivider: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null) {
    val colors = COUITheme.colorScheme
    if (io.github.currencortex.music.ui.component.nativeui.LocalSettingsComponents.current) {
        io.github.currencortex.music.ui.component.nativeui.SettingsChoiceRow(label, selected, onClick,
            modifier.drawBehind {
                if (showDivider) drawLine(colors.divider,
                    Offset((if (leadingContent == null) 16.dp else 52.dp).toPx(), size.height),
                    Offset(size.width - 16.dp.toPx(), size.height), .5.dp.toPx())
            }, summary, enabled, leadingContent)
        return
    }
    val clicks = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind {
                if (showDivider) drawLine(
                    colors.divider,
                    Offset(24.dp.toPx(), size.height),
                    Offset(size.width - 24.dp.toPx(), size.height),
                    .5.dp.toPx(),
                )
            }
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = clicks,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .heightIn(min = 52.dp)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingContent != null) {
            leadingContent()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                label,
                color = if (enabled) colors.labelPrimary else colors.labelTertiary,
                style = MusicTheme.typography.preferenceTitle,
            )
            summary?.let {
                Text(
                    it,
                    color = if (enabled) colors.labelSecondary else colors.labelTertiary,
                    style = MusicTheme.typography.preferenceSummary,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        RadioButton(selected = selected, onClick = null, enabled = enabled)
    }
}

@Composable fun MusicChoiceDialog(title: String, onDismiss: () -> Unit,
    footer: @Composable ColumnScope.() -> Unit = { MusicDialogButton("取消", onDismiss) },
    content: @Composable ColumnScope.() -> Unit) {
    MusicDialog(title, onDismiss, footer, edgeToEdgeContent = true, content = content)
}
