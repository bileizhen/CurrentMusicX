package io.github.currencortex.music.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.settings.RefreshRatePreference
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Slider
import io.github.suqi8.coui.kmp.basic.SliderDefaults
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun refreshRateSliderOptions(supported: List<Int>): List<RefreshRatePreference> =
    listOf(RefreshRatePreference.SYSTEM) + supported.filter { it in 1..1000 }.distinct().sorted().map(::RefreshRatePreference)

/** Drag previews a supported step; releasing commits once, avoiding display-mode thrash. */
@Composable internal fun RefreshRateSlider(selected: RefreshRatePreference, supported: List<Int>,
    onSelected: (RefreshRatePreference) -> Unit) {
    val options = remember(supported) { refreshRateSliderOptions(supported) }
    val selectedIndex = options.indices.minBy { abs(options[it].hz - selected.hz) }
    var position by remember(selected, options) { mutableFloatStateOf(selectedIndex.toFloat()) }
    val index = position.roundToInt().coerceIn(options.indices)
    val label = options[index].formattedLabel()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.testTag("refresh_rate_selection"), color = COUITheme.colorScheme.primary, style = MusicTheme.typography.numericRank)
        if (options.size > 1) {
            Slider(value = position, onValueChange = { position = it },
                onValueChangeFinished = {
                    val finalIndex=position.roundToInt().coerceIn(options.indices)
                    position = finalIndex.toFloat()
                    onSelected(options[finalIndex])
                }, valueRange = 0f..options.lastIndex.toFloat(), showKeyPoints = true,
                keyPoints = options.indices.map(Int::toFloat), magnetThreshold = .2f,
                hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                modifier = Modifier.testTag("refresh_rate_slider").semantics {
                    stateDescription = label
                    // Accessibility adjustments must persist without waiting for touch-up.
                    setProgress { target ->
                        val step = target.roundToInt().coerceIn(options.indices)
                        position = step.toFloat(); onSelected(options[step]); true
                    }
                })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("跟随系统", style = MusicTheme.typography.trackSubtitle, color = COUITheme.colorScheme.labelSecondaryVariant)
                Text(options.last().formattedLabel(), style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
        } else Text("正在读取屏幕刷新率…", style = MusicTheme.typography.trackSubtitle, color = COUITheme.colorScheme.labelSecondaryVariant)
    }
}

private fun RefreshRatePreference.formattedLabel(): String =
    if (hz <= 0) label else MusicTextFormat.valueWithUnit(hz, "Hz")
