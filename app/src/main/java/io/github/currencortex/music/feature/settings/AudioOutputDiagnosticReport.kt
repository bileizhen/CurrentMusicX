package io.github.currencortex.music.feature.settings

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.logging.LogRedactor
import io.github.currencortex.music.core.media.CurrentMusicAudioDiagnostics
import io.github.currencortex.music.core.media.inspectBuiltInDac
import io.github.currencortex.music.core.media.isExclusiveDacCandidate
import io.github.currencortex.music.core.media.isWiredBuiltInDac
import io.github.currencortex.music.core.media.outputKey
import io.github.currencortex.music.core.media.outputLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun audioOutputDiagnosticReport(container: AppContainer): String =
    audioOutputDiagnosticReport(container, usbCapabilities = null)

internal suspend fun audioOutputDiagnosticReport(container: AppContainer, usbCapabilities: String?): String =
    withContext(Dispatchers.IO) {
        val structured = container.audioDiagnostics.text()
        val capability = usbCapabilities ?: audioOutputUsbCapabilities(
            manager = container.originalEffectsPageAudioManager(),
            deviceKey = container.audioOutput.state.value.deviceKey,
        )
        val nativeSnapshot = CurrentMusicAudioDiagnostics.fullSnapshot()
        LogRedactor.redact("$structured\nDAC 系统能力查询:\n$capability\n\n完整原生诊断:\n$nativeSnapshot")
    }

internal fun audioOutputUsbCapabilities(
    manager: AudioManager?,
    deviceKey: String,
    devices: List<AudioDeviceInfo>? = null,
): String {
    if (manager == null) return "系统未提供 AudioManager，无法查询 DAC 能力"

    val dacDevices = (devices ?: manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()).filter { device ->
        device.isExclusiveDacCandidate() && (deviceKey.isEmpty() || device.outputKey() == deviceKey)
    }
    if (dacDevices.isEmpty()) return "当前未连接或未选择 USB / 内置 DAC"

    return dacDevices.joinToString("\n") { device ->
        val builtInSummary = if (device.isWiredBuiltInDac()) "\n" + inspectBuiltInDac(manager, device).summary else ""
        if (Build.VERSION.SDK_INT >= 34) {
            CurrentMusicAudioDiagnostics.capabilities(manager, device) + builtInSummary
        } else {
            val rates = if (device.sampleRates.isEmpty()) "未限定采样率" else device.sampleRates.sorted().joinToString("/") { "${it}Hz" }
            "${device.outputLabel()}（API ${Build.VERSION.SDK_INT}）：$rates$builtInSummary"
        }
    }
}
