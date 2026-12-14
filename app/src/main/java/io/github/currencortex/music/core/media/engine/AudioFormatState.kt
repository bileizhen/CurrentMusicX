package io.github.currencortex.music.core.media.engine

import android.media.MediaCodecList
import android.os.Build
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/** Per-deck evidence, cached even during silent pre-roll and published only by the current owner. */
class AudioFormatState {
    private data class Formats(
        val source: AudioPcmFormat = AudioPcmFormat(),
        val decoded: AudioPcmFormat = AudioPcmFormat(),
        val decoderName: String? = null,
        val hardwareDecoder: Boolean? = null,
        val inputMimeType: String? = null,
        val inputBitrate: Long? = null,
    )
    private val latest = AtomicReference(Formats())
    fun source(value: AudioPcmFormat) {
        // A new codec/source notification must not retain the previous track's decoded precision.
        latest.updateAndGet { it.copy(source = value, decoded = AudioPcmFormat()) }
    }
    fun decoded(value: AudioPcmFormat) { latest.updateAndGet { it.copy(decoded = value) } }
    fun decoder(name: String?, hardware: Boolean?) {
        latest.updateAndGet { it.copy(decoderName = name?.takeIf(String::isNotBlank), hardwareDecoder = hardware) }
    }
    fun input(mimeType: String?, bitrate: Long?, source: AudioPcmFormat? = null) {
        latest.updateAndGet { old ->
            val mergedSource = if (source == null) old.source else AudioPcmFormat(
                sampleRate = source.sampleRate ?: old.source.sampleRate,
                encoding = source.encoding ?: old.source.encoding,
                channels = source.channels ?: old.source.channels,
            )
            old.copy(
                source = mergedSource,
                inputMimeType = mimeType?.takeIf(String::isNotBlank) ?: old.inputMimeType,
                inputBitrate = bitrate?.takeIf { it > 0L } ?: old.inputBitrate,
            )
        }
    }
    fun clearTrack() {
        latest.updateAndGet { it.copy(source = AudioPcmFormat(), decoded = AudioPcmFormat(), inputMimeType = null, inputBitrate = null) }
    }
    fun clear() { latest.set(Formats()) }
    fun publish(diagnostics: AudioDiagnostics) {
        val value = latest.get()
        diagnostics.update {
            it.copy(
                source = value.source,
                decoded = value.decoded,
                decoderName = value.decoderName,
                hardwareDecoder = value.hardwareDecoder,
                inputMimeType = value.inputMimeType,
                inputBitrate = value.inputBitrate,
            )
        }
    }
}

private val codecHardwareMap: Map<String, Boolean> by lazy {
    if (Build.VERSION.SDK_INT < 29) return@lazy emptyMap()
    runCatching {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            .filter { !it.isEncoder }
            .associate { info ->
                info.name.lowercase(Locale.ROOT) to (info.isHardwareAccelerated && !info.isSoftwareOnly)
            }
    }.getOrDefault(emptyMap())
}

internal fun isHardwareAudioDecoder(decoderName: String?): Boolean? {
    val clean = decoderName?.trim()?.takeIf(String::isNotBlank) ?: return null
    val lower = clean.lowercase(Locale.ROOT)
    codecHardwareMap[lower]?.let { return it }
    return when {
        lower.startsWith("c2.android.") || lower.startsWith("omx.google.") ||
            lower.contains(".sw.") || lower.contains("software") || lower.contains("ffmpeg") -> false
        lower.startsWith("c2.qti.") || lower.startsWith("c2.mtk.") || lower.startsWith("c2.exynos.") ||
            lower.startsWith("omx.qcom.") || lower.startsWith("omx.mtk.") || lower.startsWith("omx.exynos.") -> true
        else -> null
    }
}
