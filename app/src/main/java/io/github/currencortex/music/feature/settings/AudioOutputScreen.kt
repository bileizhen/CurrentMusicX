package io.github.currencortex.music.feature.settings


import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.engine.BitPerfectEvidence
import io.github.currencortex.music.core.media.outputKey
import io.github.currencortex.music.core.media.outputLabel
import io.github.currencortex.music.data.settings.AudioBufferPolicy
import io.github.currencortex.music.data.settings.AudioOutputMode
import io.github.currencortex.music.data.settings.AudioOutputSettings
import io.github.currencortex.music.data.settings.UsbVolumeMode
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.component.nativeui.SettingsOption
import io.github.currencortex.music.ui.component.nativeui.SettingsOptionsRow
import io.github.currencortex.music.ui.component.nativeui.SettingsPage
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable fun AudioOutputScreen(container: AppContainer) {
    SettingsUiScope {
    val settings by container.audioOutput.state.collectAsStateWithLifecycle()
    val outputStatus by container.audioOutput.status.collectAsStateWithLifecycle()
    val diagnostics by container.audioDiagnostics.state.collectAsStateWithLifecycle()
    val devices by container.audioDevices.devices.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val supportedRates = remember { AudioOutputSettings.rates.filter { it == 0 ||
        AudioTrack.getMinBufferSize(it, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT) > 0 } }
    val selectedDevice = devices.firstOrNull { it.outputKey() == settings.deviceKey }
    var bitPerfectDevices by remember(manager, devices, settings.deviceKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(manager, devices, settings.deviceKey) {
        bitPerfectDevices = withContext(Dispatchers.IO) {
            audioOutputUsbCapabilities(manager, settings.deviceKey, devices)
        }
    }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var diagnosticMessage by remember { mutableStateOf<String?>(null) }
    val exportDiagnostics = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try {
                val report = audioOutputDiagnosticReport(container, bitPerfectDevices)
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri)) { "无法打开文件" }.bufferedWriter(Charsets.UTF_8).use { it.write(report) }
                }
                diagnosticMessage = "完整诊断已导出"
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { diagnosticMessage = "导出失败，请重试" }
        }
    }
    fun save(action: suspend () -> Unit) { scope.launch {
        try { action(); error = null } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { error = "保存失败，请重试" }
    } }
    val hint = COUITheme.colorScheme.labelSecondaryVariant

    val modeDescriptions = mapOf(
        AudioOutputMode.AUDIO_TRACK to "系统音轨，支持系统音效",
        AudioOutputMode.OPENSL_ES to "固定 OpenSL ES，设备路由跟随系统",
        AudioOutputMode.AAUDIO to "固定 AAudio，原生低延迟输出",
        AudioOutputMode.OBOE to "自动选择 AAudio 或 OpenSL ES",
        AudioOutputMode.DIRECT to "PCM 16 bit，按音源采样率请求 AAudio 独占，跳过音效与重采样",
        AudioOutputMode.BIT_PERFECT to "Android 14+ 与兼容 USB / 内置 DAC，保留解码后的 PCM 位深、采样率和声道",
        AudioOutputMode.NETEASE_USB to "USB Host 独占与手机内置 3.5mm / 4.4mm DAC 直连；不回退混音"
    )
    var capabilitiesOpen by remember { mutableStateOf(false) }
    SettingsPage("音频输出", "audio_output_settings") {
        item("mode") { SettingsSection("输出方式") {
            SettingsOptionsRow("输出模式", settings.mode.label, AudioOutputMode.entries.map { mode ->
                SettingsOption("output_mode_${mode.name}", mode.label, settings.mode == mode,
                    summary = modeDescriptions.getValue(mode), onSelect = { save { container.audioOutput.setMode(mode) } })
            }, Modifier.testTag("output_mode"))
            if (settings.mode == AudioOutputMode.NETEASE_USB) {
                SettingsDivider()
                SettingsOptionsRow("USB 音量模式", settings.usbVolumeMode.label, UsbVolumeMode.entries.map { volumeMode ->
                    SettingsOption(
                        "usb_volume_mode_${volumeMode.name}",
                        volumeMode.label,
                        settings.usbVolumeMode == volumeMode,
                        summary = when (volumeMode) {
                            UsbVolumeMode.AUTO_HARDWARE -> "优先使用 DAC 硬件音量调节，保持 PCM 零衰减；无硬件音量时回退系统媒体音量"
                            UsbVolumeMode.FIXED_FULL_SCALE -> "始终输出满幅未衰减 PCM（仅由 DAC 或外接耳放控制音量）"
                        },
                        onSelect = { save { container.audioOutput.setUsbVolumeMode(volumeMode) } },
                    )
                }, Modifier.testTag("usb_volume_mode"))
            }
            SettingsDivider()
            SettingsPreference("运行状态", outputStatus, Modifier.testTag("output_status"))
            diagnostics.fallbackReason?.let { reason ->
                SettingsHint(reason, Modifier.testTag("output_fallback_reason"))
                SettingsPreference("重试所选输出模式", "重新检查设备、权限与格式", Modifier.testTag("output_retry"), onClick = {
                    diagnosticMessage = if (container.audioOutputRetry.tryEmit(Unit)) "已请求重试输出模式" else "正在处理，请稍后重试"
                })
            }
            if (settings.mode == AudioOutputMode.BIT_PERFECT)
                SettingsHint(bitPerfectDevices ?: "正在读取 DAC 逐位输出能力…", Modifier.testTag("bit_perfect_capability"))
        } }
        item("format") { SettingsSection("音频格式") {
            SettingsOptionsRow(
                "输出采样率",
                if (settings.mode.bypassProcessing || settings.sampleRate == 0) "跟随音源" else MusicTextFormat.valueWithUnit(settings.sampleRate, "Hz"),
                supportedRates.map { rate ->
                    SettingsOption(
                        "output_rate_$rate",
                        if (rate == 0) "跟随音源" else MusicTextFormat.valueWithUnit(rate, "Hz"),
                        settings.sampleRate == rate,
                        onSelect = { save { container.audioOutput.setSampleRate(rate) } },
                    )
                },
                Modifier.testTag("output_sample_rate"),
                summary = if (settings.mode.bypassProcessing) "${settings.mode.label} 使用音源采样率" else null,
                enabled = !settings.mode.bypassProcessing,
            )
            SettingsDivider()
            SettingsOptionsRow("缓冲策略", settings.bufferPolicy.label, AudioBufferPolicy.entries.map { policy ->
                SettingsOption("output_buffer_${policy.name}", policy.label, settings.bufferPolicy == policy,
                    summary = when (policy) {
                        AudioBufferPolicy.BALANCED -> "兼顾起播速度与播放稳定性"
                        AudioBufferPolicy.RESPONSIVE -> "较快起播，减少提前缓冲"
                        AudioBufferPolicy.RESILIENT -> "增加提前缓冲，应对网络波动"
                    }, onSelect = { save { container.audioOutput.setBufferPolicy(policy) } })
            }, Modifier.testTag("output_buffer_policy"), summary = "调整解码与网络缓冲；设备缓冲以实际输出为准")
        } }
        if (settings.mode == AudioOutputMode.NETEASE_USB) item("usb") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsListHeader("输出设备",
                    marginStartType = io.github.suqi8.coui.kmp.preference.PreferenceCategoryMarginStartType.Small)
                NeteaseUsbOutputSettings(
                    settings = settings,
                    audioDevices = devices,
                    select = { key -> save { container.audioOutput.setUsbDevice(key) } },
                    onRetry = { container.audioOutputRetry.tryEmit(Unit) },
                )
            }
        } else item("device") { SettingsSection("输出设备") {
            SettingsOptionsRow("首选设备", selectedDevice?.outputLabel() ?: if (settings.deviceKey.isEmpty()) "跟随系统" else "设备未连接",
                listOf(SettingsOption("output_device_system", "跟随系统", settings.deviceKey.isEmpty(),
                    onSelect = { save { container.audioOutput.setDevice("") } })) + devices.map { device ->
                    SettingsOption("output_device_${device.id}", device.outputLabel(), settings.deviceKey == device.outputKey(),
                        onSelect = { save { container.audioOutput.setDevice(device.outputKey()) } })
                }, Modifier.testTag("output_device"))
        } }
        item("live_diagnostics") { SettingsSection("播放诊断") {
            val rows = listOf(
                "引擎请求模式" to diagnostics.requestedMode.label,
                "实际音频后端" to (diagnostics.backend ?: "系统未提供"),
                "播放状态" to if (diagnostics.playing) "播放中" else "暂停或未播放",
                "输入音频声明" to diagnostics.source.describe(),
                "解码后的 PCM" to diagnostics.decoded.describe(),
                "请求输出采样率" to (diagnostics.requestedRate?.let { MusicTextFormat.valueWithUnit(it, "Hz") } ?: "跟随音源"),
                "可验证的输出格式" to diagnostics.output.describe(),
                "输出格式证据" to diagnostics.formatEvidence,
                "当前输出设备" to ((diagnostics.device ?: "系统未提供") + (diagnostics.deviceId?.let { " · ID $it" } ?: "")),
                "USB DAC 声明能力" to (diagnostics.usbCapabilities ?: "系统未提供"),
                "软件 / 设备缓冲帧" to "${diagnostics.softwareBufferFrames ?: "系统未提供"} / ${diagnostics.deviceBufferFrames ?: "系统未提供"}",
                "设备缓冲容量" to (diagnostics.capacityFrames?.let { MusicTextFormat.valueWithUnit(it, "帧") } ?: "系统未提供"),
                "缓冲欠载次数" to (diagnostics.underruns?.toString() ?: "系统未提供"),
                "输出延迟" to MusicTextFormat.joinMetadata(
                    diagnostics.latencyMs?.let { MusicTextFormat.valueWithUnit("%.2f".format(java.util.Locale.ROOT, it), "ms") } ?: "无法验证",
                    diagnostics.latencyEvidence,
                ),
                "请求的 DSP" to diagnostics.requestedEffects.joinToString("、").ifBlank { "无" },
                "已观察到的 DSP" to diagnostics.appliedEffects.joinToString("、").ifBlank { "未观察到处理" },
                "处理策略" to (diagnostics.processingBypass ?: "正常处理链"),
                "Bit-perfect 验证状态" to when (diagnostics.bitPerfect) {
                    BitPerfectEvidence.INACTIVE -> "未启用"
                    BitPerfectEvidence.REQUESTED -> "已请求，等待验证"
                    BitPerfectEvidence.ANDROID_CONFIGURATION_VERIFIED -> "Android 路由与格式配置已核实，最终硬件未验证"
                    BitPerfectEvidence.USB_HOST_BIT_EXACT -> "USB Host 逐位直出已启用（物理 DAC 时钟未实测）"
                    BitPerfectEvidence.BUILTIN_DAC_DIRECT -> "手机内置 DAC 直连已启用（物理 DAC 时钟未实测）"
                    BitPerfectEvidence.UNVERIFIED -> "无法验证"
                    BitPerfectEvidence.FALLBACK -> "已回退标准路径"
                },
                "蓝牙当前编码格式" to "系统未提供",
                "最终 DAC 逐位透明度" to "未验证"
            )
            rows.forEachIndexed { index, (title, value) ->
                if (index > 0) SettingsDivider()
                SettingsPreference(title, value, Modifier.testTag("audio_diagnostic_$index"))
            }
        } }
        item("diagnostics") { SettingsSection("设备与诊断") {
            SettingsPreference("设备报告的能力", if (capabilitiesOpen) "收起设备信息" else "采样率与系统首选配置",
                Modifier.testTag("output_capabilities"), onClick = { capabilitiesOpen = !capabilitiesOpen },
                trailing = { Icon(MusicIcons.Forward, null, Modifier.size(18.dp).rotate(if (capabilitiesOpen) 90f else 0f)) })
            androidx.compose.animation.AnimatedVisibility(capabilitiesOpen) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "系统首选采样率：${manager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.let { MusicTextFormat.valueWithUnit(it, "Hz") } ?: "未报告"}",
                        style = MusicTheme.typography.numericCounter,
                        color = COUITheme.colorScheme.labelPrimary,
                    )
                    Text(
                        text = "系统默认值不代表 AudioTrack 或 DAC 的实际采样率。",
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                        style = MusicTheme.typography.bodyCompact,
                        color = hint,
                    )
                    (selectedDevice?.let(::listOf) ?: devices).forEach { device ->
                        Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                            Text(
                                text = device.outputLabel(),
                                style = MusicTheme.typography.preferenceTitle,
                                color = COUITheme.colorScheme.labelPrimary,
                            )
                            Text(
                                text = if (device.sampleRates.isEmpty()) "未限定采样率" else device.sampleRates.sorted().joinToString(" / ") { MusicTextFormat.valueWithUnit(it, "Hz") },
                                style = MusicTheme.typography.numericCounter,
                                color = hint,
                            )
                        }
                    }
                }
            }
            SettingsDivider()
            SettingsPreference("复制音频诊断", "实时状态与完整原生记录",
                Modifier.testTag("copy_audio_diagnostics"), onClick = {
                    scope.launch {
                        try {
                            clipboard.setText(AnnotatedString(audioOutputDiagnosticReport(container, bitPerfectDevices)))
                            diagnosticMessage = "已复制完整音频诊断"
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { diagnosticMessage = "复制失败，请重试" }
                    }
                })
            SettingsDivider()
            SettingsPreference("导出完整音频诊断", "保存完整记录，便于分享与排查",
                Modifier.testTag("export_audio_diagnostics"), onClick = { exportDiagnostics.launch("CurrentMusicAudio.txt") })
            diagnosticMessage?.let { SettingsHint(it) }
        } }
        error?.let { message -> item { SettingsHint(message, error = true) } }
    }
    }
}
