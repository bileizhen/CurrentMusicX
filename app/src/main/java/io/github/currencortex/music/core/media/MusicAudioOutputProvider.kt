package io.github.currencortex.music.core.media

import android.content.Context
import android.media.AudioManager
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.*
import io.github.currencortex.music.data.settings.AudioOutputMode
import io.github.currencortex.music.data.settings.AudioOutputSettings
import io.github.currencortex.music.data.settings.AudioBufferPolicy
import io.github.currencortex.music.core.media.engine.AudioFormatNegotiator
import io.github.currencortex.music.core.media.engine.AudioPcmFormat
import io.github.currencortex.music.core.media.engine.AudioDeviceCapabilities

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class MusicAudioOutputProvider(
    private val manager: AudioManager?,
    private val settings: () -> AudioOutputSettings,
    private val report: (String) -> Unit,
    private val fallback: AudioOutputProvider,
    private val diagnostics: io.github.currencortex.music.core.media.engine.AudioDiagnostics? = null,
    private val primary: () -> Boolean = { true },
    private val router: io.github.currencortex.music.core.media.engine.AudioOutputRouter? = null,
    private val recordDiagnostic: (String) -> Unit = CurrentMusicAudioDiagnostics::record,
) : AudioOutputProvider by fallback {
    constructor(
        context: Context,
        settings: () -> AudioOutputSettings,
        report: (String) -> Unit,
        fallback: AudioOutputProvider = AudioTrackAudioOutputProvider.Builder(context).build(),
        diagnostics: io.github.currencortex.music.core.media.engine.AudioDiagnostics? = null,
        primary: () -> Boolean = { true },
        router: io.github.currencortex.music.core.media.engine.AudioOutputRouter? = null,
    ) : this(
        manager = context.getSystemService(AudioManager::class.java),
        settings = settings,
        report = report,
        fallback = fallback,
        diagnostics = diagnostics,
        primary = primary,
        router = router,
    )

    override fun setClock(clock: androidx.media3.common.util.Clock) = fallback.setClock(clock)
    override fun hasPendingReleases() = fallback.hasPendingReleases()
    override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport {
        // Always decode to PCM so native output, DSP and output-rate selection share one path.
        if (formatConfig.format.sampleMimeType != MimeTypes.AUDIO_RAW) return AudioOutputProvider.FormatSupport.Builder()
            .setFormatSupportLevel(AudioOutputProvider.FORMAT_UNSUPPORTED).build()
        return fallback.getFormatSupport(formatConfig)
    }

    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
        val format = formatConfig.format
        if (format.sampleMimeType == MimeTypes.AUDIO_RAW) {
            if (!Util.isEncodingLinearPcm(format.pcmEncoding)) {
                throw AudioOutputProvider.ConfigurationException(
                    "Unsupported linear PCM encoding: ${format.pcmEncoding}",
                )
            }
            if (format.sampleRate <= 0 || format.channelCount <= 0) {
                throw AudioOutputProvider.ConfigurationException(
                    "Invalid PCM format: rate=${format.sampleRate}, channels=${format.channelCount}",
                )
            }
        }
        val sanitizedConfig = if (format.sampleMimeType == MimeTypes.AUDIO_RAW &&
            format.channelMask != Format.NO_VALUE &&
            !isValidAndroidOutputChannelMask(format.channelMask, format.channelCount)
        ) {
            recordDiagnostic(
                "audio.outputConfigChannelMaskCleared mask=0x${format.channelMask.toString(16)} channels=${format.channelCount}",
            )
            formatConfig.withFormat(format.buildUpon().setChannelMask(Format.NO_VALUE).build())
        } else {
            formatConfig
        }
        return try {
            fallback.getOutputConfig(sanitizedConfig)
        } catch (error: RuntimeException) {
            if (error !is IllegalStateException && error !is IllegalArgumentException) throw error
            if (sanitizedConfig.format.sampleMimeType == MimeTypes.AUDIO_RAW &&
                sanitizedConfig.format.channelMask != Format.NO_VALUE
            ) {
                recordDiagnostic(
                    "audio.outputConfigRetryWithoutChannelMask mask=0x${sanitizedConfig.format.channelMask.toString(16)} " +
                        "cause=${error.javaClass.simpleName}",
                )
                try {
                    return fallback.getOutputConfig(
                        sanitizedConfig.withFormat(
                            sanitizedConfig.format.buildUpon().setChannelMask(Format.NO_VALUE).build(),
                        ),
                    )
                } catch (retryError: RuntimeException) {
                    if (retryError !is IllegalStateException && retryError !is IllegalArgumentException) throw retryError
                    throw AudioOutputProvider.ConfigurationException(
                        "Audio output configuration failed (${retryError.javaClass.simpleName}): ${retryError.message.orEmpty()}",
                    )
                }
            }
            throw AudioOutputProvider.ConfigurationException(
                "Audio output configuration failed (${error.javaClass.simpleName}): ${error.message.orEmpty()}",
            )
        }
    }

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        val requested = settings()
        if (requested.mode.rawPcm) {
            throw AudioOutputProvider.InitializationException(
                IllegalStateException("${requested.mode.label} 必须通过独立的原始 PCM 输出链路"),
            )
        }
        if (requested.mode != AudioOutputMode.AUDIO_TRACK) {
            try {
                val api = when (requested.mode) { AudioOutputMode.OPENSL_ES -> 1; AudioOutputMode.AAUDIO, AudioOutputMode.DIRECT -> 2; else -> 0 }
                val device = manager?.preferredOutput(requested.deviceKey)
                val capabilities = device?.let { AudioDeviceCapabilities(it.sampleRates.toSet(), it.encodings.toSet(), it.channelCounts.toSet()) }
                    ?: AudioDeviceCapabilities()
                val decision = AudioFormatNegotiator.negotiate(AudioPcmFormat(config.sampleRate, config.encoding,
                    Integer.bitCount(config.channelMask)), requested.mode, capabilities)
                require(decision.accepted) { decision.reason.orEmpty() }
                require(config.encoding == C.ENCODING_PCM_16BIT) { "当前原生后端仅支持 PCM 16 bit" }
                val queueMs = when (requested.bufferPolicy) {
                    AudioBufferPolicy.BALANCED -> 500
                    AudioBufferPolicy.RESPONSIVE -> 120
                    AudioBufferPolicy.RESILIENT -> 1000
                }
                val output = NativeAudioOutput(config, api, requested.mode == AudioOutputMode.DIRECT, device?.id ?: 0, queueMs)
                val actual = if (output.actualApi == 2) "AAudio" else "OpenSL ES"
                report("${requested.mode.label} · $actual · PCM 16 bit · ${config.sampleRate} Hz" +
                    if (requested.mode == AudioOutputMode.DIRECT && output.actualExclusive) " · 流已报告独占" else if (actual == "OpenSL ES" && device != null) " · 设备路由跟随系统" else "")
                return tracked(output, config, actual)
            } catch (error: Exception) {
                if (primary()) router?.fallback("${requested.mode.label} 创建失败（${error.javaClass.simpleName}）")
                report("${requested.mode.label} 不可用，已回退 AudioTrack · ${config.sampleRate} Hz：${error.message}")
                return tracked(createFallbackOutput(config), config, "AudioTrack")
            }
        }
        val output = createFallbackOutput(config)
        report("AudioTrack · ${config.sampleRate} Hz")
        return tracked(output, config, "AudioTrack")
    }

    private fun createFallbackOutput(config: AudioOutputProvider.OutputConfig): AudioOutput = try {
        fallback.getAudioOutput(config)
    } catch (error: IllegalStateException) {
        throw AudioOutputProvider.InitializationException(error)
    } catch (error: IllegalArgumentException) {
        throw AudioOutputProvider.InitializationException(error)
    }

    private fun tracked(output: AudioOutput, config: AudioOutputProvider.OutputConfig, backend: String): AudioOutput = diagnostics?.let {
        io.github.currencortex.music.core.media.engine.DiagnosticAudioOutput(output, config, it, primary, backend) { id ->
            manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { device -> device.id == id }?.outputLabel()
        }
    } ?: output
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun AudioOutputProvider.FormatConfig.withFormat(newFormat: Format): AudioOutputProvider.FormatConfig =
    AudioOutputProvider.FormatConfig.Builder(newFormat)
        .setAudioAttributes(audioAttributes)
        .setPreferredDevice(preferredDevice)
        .setEnableHighResolutionPcmOutput(enableHighResolutionPcmOutput)
        .setEnablePlaybackParameters(enablePlaybackParameters)
        .setEnableOffload(enableOffload)
        .setAudioSessionId(audioSessionId)
        .setVirtualDeviceId(virtualDeviceId)
        .setEnableTunneling(enableTunneling)
        .setPreferredBufferSize(preferredBufferSize)
        .build()
