// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component.nativeui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyKey
import io.github.suqi8.coui.kmp.basic.Switch

val GlassSwitchPosition = SemanticsPropertyKey<Float>("GlassSwitchPosition")

@Immutable
data class GlassSwitchFrame(
    val raw: Float,
    val position: Float,
    val lift: Float,
    val width: Float,
    val height: Float,
    val dragging: Boolean,
    val glass: Boolean,
)

val GlassSwitchGeometry = SemanticsPropertyKey<GlassSwitchFrame>("GlassSwitchGeometry")

/** Unified COUI 17 switch adapter preserving the existing call signature. */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pressed: Boolean = false,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}
