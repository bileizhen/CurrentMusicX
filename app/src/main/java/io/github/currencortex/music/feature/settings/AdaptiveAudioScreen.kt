package io.github.currencortex.music.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.data.settings.*
import io.github.currencortex.music.ui.component.LocalMusicPageActive
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Slider
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.squircle.SquircleDefaults
import io.github.suqi8.coui.kmp.squircle.squircleSurface
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.roundToInt

@Composable internal fun AdaptiveAudioScreen(vm: SoundEffectsViewModel, onBack: () -> Unit) {
    val settings by vm.adaptiveEffective.collectAsStateWithLifecycle()
    val runtime by vm.adaptiveRuntime.collectAsStateWithLifecycle()
    val output by vm.audioOutput.collectAsStateWithLifecycle()
    val playback by vm.presentation.collectAsStateWithLifecycle()
    var selectedBand by rememberSaveable { mutableIntStateOf(0) }
    val active = LocalMusicPageActive.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(vm, active, lifecycle) {
        if (!active) vm.clearAdaptivePreview()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vm.clearAdaptivePreview()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); vm.clearAdaptivePreview() }
    }
    val bypass = output.mode.bypassProcessing
    val live = settings.enabled && playback.playing && runtime.processing && !bypass
    val liveEq = live && settings.dynamicEq
    val status = when {
        !settings.enabled -> "已关闭 · 调节参数已保留"
        output.mode.bypassProcessing -> "${output.mode.label} 已旁路音频处理和马达驱动"
        !playback.playing -> "已开启 · 播放后生效"
        else -> runtime.message
    }
    val enabled = settings.enabled && active
    fun band(value: Float): (AdaptiveAudioSettings) -> AdaptiveAudioSettings {
        val index = selectedBand
        return { it.copy(gains = it.gains.toMutableList().apply { set(index, value) }) }
    }
    SettingsNativePage(
        title = "流声音频系统",
        tag = "adaptive_audio_screen",
        onBack = { vm.clearAdaptivePreview(); onBack() },
        padding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
        verticalSpacing = 12.dp,
    ) {
                item("master") {
                    SettingsGroup {
                        SettingsToggle("启用流声音频系统", settings.enabled, { value -> vm.editAdaptive { it.copy(enabled = value) } },
                            Modifier.testTag("adaptive_enabled"))
                        Row(Modifier.fillMaxWidth().background(COUITheme.colorScheme.primary.copy(alpha = if (live) .08f else .03f))
                            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(
                                if (live) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelSecondaryVariant))
                            Text(status, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("adaptive_status"),
                                style = COUITheme.textStyles.description,
                                color = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                }
                item("equalizer") {
                    SettingsGroup {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                Text("十段均衡器", style = COUITheme.textStyles.headlineM, color = COUITheme.colorScheme.labelPrimary)
                                Text(
                                    text = if (liveEq) {
                                        MusicTextFormat.joinMetadata("实时增益", "含动态 EQ", MusicTextFormat.valueWithUnit("±9", "dB"))
                                    } else {
                                        MusicTextFormat.joinMetadata("手动调节", MusicTextFormat.valueWithUnit("±6", "dB"))
                                    },
                                    modifier = Modifier.testTag("adaptive_band_mode"),
                                    style = MusicTheme.typography.numericCounter,
                                    color = COUITheme.colorScheme.labelSecondaryVariant,
                                )
                            }
                            IconButton(onClick = { vm.editAdaptive { it.copy(gains = List(10) { 0f }) } },
                                modifier = Modifier.testTag("adaptive_reset"),
                                enabled = enabled && settings.gains.any { it != 0f }) {
                                Icon(MusicIcons.Reset, "重置十段均衡器")
                            }
                        }
                        AdaptiveEqBands(settings.gains, selectedBand, enabled, onSelect = { selectedBand = it },
                            onPreview = { index, value -> vm.previewAdaptive { it.copy(gains = it.gains.toMutableList().apply { set(index, value) }) } },
                            onSave = { index, value -> vm.commitAdaptive { it.copy(gains = it.gains.toMutableList().apply { set(index, value) }) } },
                            onCancel = vm::clearAdaptivePreview, liveGains = runtime.gains.takeIf { liveEq })
                        Column(Modifier.padding(horizontal = 12.dp).squircleSurface(
                            color = COUITheme.colorScheme.primary.copy(alpha = if (enabled) .07f else .025f),
                            cornerRadius = 14.dp,
                            weight = SquircleDefaults.Weight,
                        )) {
                            AudioAdjustment(
                                MusicTextFormat.joinMetadata(
                                    MusicTextFormat.valueWithUnit(AdaptiveAudioSettings.FREQUENCIES[selectedBand], "Hz"),
                                    "手动增益",
                                ),
                                settings.gains[selectedBand],
                                -6f..6f,
                                ::gainLabel, enabled, "adaptive_band_fine", key = selectedBand,
                                onPreview = { vm.previewAdaptive(band(it)) },
                                onSave = { vm.commitAdaptive(band(it)) })
                        }
                    }
                }
                item("dynamic") {
                    SettingsGroup {
                        SettingsToggle("动态 EQ", settings.dynamicEq, { value -> vm.editAdaptive { it.copy(dynamicEq = value) } },
                            Modifier.testTag("adaptive_dynamic"), "跟随音乐调整，叠加在手动曲线上", enabled = enabled)
                        if (settings.dynamicEq) {
                            val controls = enabled && settings.dynamicEq
                            AdaptiveEqCurve(if (live) runtime.gains else settings.gains, live)
                            AudioSectionLabel("音色方向")
                            BoxWithConstraints(Modifier.padding(horizontal = 16.dp).semantics { selectableGroup() }) {
                                val columns = if (maxWidth < 240.dp * LocalDensity.current.fontScale) 1 else 2
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    DynamicEqCurve.entries.chunked(columns).forEach { pair ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            pair.forEach { curve ->
                                                AudioCurveChoice(curve, settings.curve == curve, controls,
                                                    Modifier.weight(1f).testTag("adaptive_curve_${curve.name}")) {
                                                    vm.editAdaptive { it.copy(curve = curve) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            SettingsDivider()
                            AudioAdjustment("效果强度", settings.strength.toFloat(), 0f..4f,
                                { listOf("弱", "默认", "中", "强", "超强")[it.roundToInt().coerceIn(0, 4)] }, controls,
                                "adaptive_strength", steps = 3, onPreview = { value -> vm.previewAdaptive { it.copy(strength = value.roundToInt()) } },
                                onSave = { value -> vm.commitAdaptive { it.copy(strength = value.roundToInt()) } })
                            AudioAdjustment("响应速度", settings.speed.toFloat(), 0f..4f,
                                { listOf("舒缓", "标准", "灵敏", "快速", "极快")[it.roundToInt().coerceIn(0, 4)] }, controls,
                                "adaptive_speed", steps = 3, onPreview = { value -> vm.previewAdaptive { it.copy(speed = value.roundToInt()) } },
                                onSave = { value -> vm.commitAdaptive { it.copy(speed = value.roundToInt()) } })
                        }
                    }
                }
                item("bass") {
                    SettingsGroup {
                        SettingsToggle("虚拟低频", settings.virtualBass, { value -> vm.editAdaptive { it.copy(virtualBass = value) } },
                            Modifier.testTag("adaptive_bass"), "用低频谐波补充厚度，适合小型扬声器", enabled = enabled)
                        if (settings.virtualBass) {
                            AudioAdjustment("低频力度", settings.bassStrength.toFloat(), 0f..100f, { "${it.roundToInt()}%" },
                                enabled, "adaptive_bass_strength", onPreview = { value -> vm.previewAdaptive { it.copy(bassStrength = value.roundToInt()) } },
                                onSave = { value -> vm.commitAdaptive { it.copy(bassStrength = value.roundToInt()) } })
                        }
                    }
                }
                item("haptics") {
                    SettingsGroup {
                        SettingsToggle("马达驱动", settings.haptics, { value -> vm.editAdaptive { it.copy(haptics = value) } },
                            Modifier.testTag("adaptive_haptics"), if (vm.hapticsSupported) "随音乐震动，暂停即停止" else "此设备没有可用马达",
                            enabled = enabled && vm.hapticsSupported)
                        if (settings.haptics && vm.hapticsSupported) {
                            val bpmText = when {
                                !live -> "等待音乐播放 · 自动分析 BPM 节拍"
                                runtime.hapticBpm != null && runtime.hapticConfidence >= 0.30f ->
                                    MusicTextFormat.joinMetadata(
                                        MusicTextFormat.valueWithUnit(runtime.hapticBpm!!.roundToInt(), "BPM"),
                                        "节拍已同步",
                                    )
                                runtime.hapticBpm != null ->
                                    MusicTextFormat.joinMetadata(
                                        "约 ${MusicTextFormat.valueWithUnit(runtime.hapticBpm!!.roundToInt(), "BPM")}",
                                        "持续校准中",
                                    )
                                else -> "正在分析音乐节奏…"
                            }
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                                    .squircleSurface(
                                        color = COUITheme.colorScheme.primary.copy(alpha = if (live && runtime.hapticBpm != null) .10f else .04f),
                                        cornerRadius = 12.dp,
                                        weight = SquircleDefaults.Weight,
                                    ).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(
                                    if (live && runtime.hapticBpm != null) COUITheme.colorScheme.primary
                                    else COUITheme.colorScheme.labelSecondaryVariant))
                                Text(bpmText, Modifier.weight(1f).testTag("adaptive_haptic_status"),
                                    style = MusicTheme.typography.numericCounter,
                                    color = if (live && runtime.hapticBpm != null) COUITheme.colorScheme.primary
                                    else COUITheme.colorScheme.labelSecondaryVariant)
                            }
                            AudioSectionLabel("震动模式")
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { selectableGroup() }) {
                                val columns = if (maxWidth < 240.dp * LocalDensity.current.fontScale) 1 else 2
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (columns == 2) {
                                        val featured = MusicHapticMode.BEAT
                                        AudioModeCard(featured.label, featured.summary, settings.hapticMode == featured, enabled,
                                            Modifier.fillMaxWidth().testTag("adaptive_haptic_mode_${featured.name}")) {
                                            vm.editAdaptive { it.copy(hapticMode = featured) }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(MusicHapticMode.BASS, MusicHapticMode.FULL).forEach { mode ->
                                                AudioModeCard(mode.label, mode.summary, settings.hapticMode == mode, enabled,
                                                    Modifier.weight(1f).testTag("adaptive_haptic_mode_${mode.name}")) {
                                                    vm.editAdaptive { it.copy(hapticMode = mode) }
                                                }
                                            }
                                        }
                                    } else {
                                        MusicHapticMode.entries.forEach { mode ->
                                            AudioModeCard(mode.label, mode.summary, settings.hapticMode == mode, enabled,
                                                Modifier.fillMaxWidth().testTag("adaptive_haptic_mode_${mode.name}")) {
                                                vm.editAdaptive { it.copy(hapticMode = mode) }
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            SettingsDivider()
                            AudioAdjustment("震动力度", settings.hapticStrength.toFloat(), 0f..100f, { "${it.roundToInt()}%" },
                                enabled, "adaptive_haptic_strength", onPreview = { value -> vm.previewAdaptive { it.copy(hapticStrength = value.roundToInt()) } },
                                onSave = { value -> vm.commitAdaptive { it.copy(hapticStrength = value.roundToInt()) } })
                            if (!vm.hapticsAmplitudeControl) SettingsHint("此设备采用短脉冲模式，通过时长与间隔调节震感。")
                        }
                    }
                }
    }
}

@Composable private fun AudioSectionLabel(title: String) {
    Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
        style = MusicTheme.typography.chipLabel, color = COUITheme.colorScheme.labelSecondaryVariant)
}

@Composable private fun AudioCurveChoice(curve: DynamicEqCurve, selected: Boolean, enabled: Boolean,
    modifier: Modifier, onClick: () -> Unit) {
    val summary = when (curve) {
        DynamicEqCurve.WARM -> "柔和、厚实"
        DynamicEqCurve.V_SHAPE -> "低音与高音更突出"
        DynamicEqCurve.VOCAL -> "突出人声层次"
        DynamicEqCurve.BRIGHT -> "清晰、明亮"
    }
    AudioModeCard(curve.label, summary, selected, enabled, modifier, onClick)
}

@Composable private fun AudioModeCard(title: String, summary: String, selected: Boolean, enabled: Boolean,
    modifier: Modifier, onClick: () -> Unit) {
    val colors = COUITheme.colorScheme
    ElasticPress(modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick), enabled) {
        Column(Modifier.fillMaxWidth().squircleSurface(
            color = if (selected) colors.primary.copy(alpha = .12f) else colors.labelPrimary.copy(alpha = .035f),
            cornerRadius = 14.dp,
            weight = SquircleDefaults.Weight,
        )
            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, Modifier.weight(1f), style = MusicTheme.typography.cardTitle,
                    color = (if (selected) colors.primary else colors.labelPrimary).copy(alpha = if (enabled) 1f else .38f))
                if (selected) Icon(MusicIcons.Check, null, Modifier.size(16.dp), tint = colors.primary.copy(alpha = if (enabled) 1f else .38f))
            }
            Text(summary, style = COUITheme.textStyles.caption,
                color = colors.labelSecondaryVariant.copy(alpha = if (enabled) 1f else .45f))
        }
    }
}

@Composable private fun AudioAdjustment(title: String, value: Float, range: ClosedFloatingPointRange<Float>,
    label: (Float) -> String, enabled: Boolean, tag: String, steps: Int = 0, key: Any = tag,
    onPreview: (Float) -> Unit, onSave: (Float) -> Unit) {
    // A stable key prevents switching bands midway through an accessibility/keyboard adjustment.
    key(key) {
        var preview by remember(value) { mutableFloatStateOf(value) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, Modifier.padding(end = 12.dp), style = MusicTheme.typography.bodyCompact,
                    color = COUITheme.colorScheme.labelPrimary)
                Text(label(preview), style = MusicTheme.typography.numericRank,
                    color = if (enabled) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelSecondaryVariant)
            }
            Slider(preview, { preview = if (steps == 0 && range.start < 0) (it * 10).roundToInt() / 10f else it; onPreview(preview) },
                Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = title }, enabled = enabled,
                valueRange = range, steps = steps, showKeyPoints = true,
                keyPoints = if (range.start < 0) listOf(-6f, 0f, 6f) else null,
                onValueChangeFinished = { onSave(preview) })
        }
    }
}
