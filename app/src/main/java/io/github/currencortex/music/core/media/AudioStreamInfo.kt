package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.song.AudioSource
import kotlinx.serialization.Serializable

/** Public playback metadata only: never place signed URLs or credentials in a media session. */
@Serializable data class AudioStreamInfo(val label: String, val matched: Boolean = false,
    val format: String = "", val bitrate: Long = 0, val sampleRate: Int = 0, val channels: Int = 0,
    val preview: Boolean = false, val clipStartMs: Long = 0,
    val requestedLevel: String = "", val level: String = "",
    val provider: AudioProvider? = null, val lxSourceId: String? = null, val resolveTimeMs: Long? = null,
    val fromDownload: Boolean = false, val fromCache: Boolean = false,
    val bits: Int = 0, val size: Long = 0, val matchSource: String = "") {
    val summary get() = listOfNotNull(label, format.uppercase().takeIf { it.isNotBlank() },
        bitrate.takeIf { it > 0 }?.let { "${if (it >= 10_000L) it / 1000 else it} kbps" },
        sampleRate.takeIf { it > 0 }?.let { "$it Hz" }, channels.takeIf { it > 0 }?.let { "$it 声道" }).joinToString(" · ")
    companion object {
        fun from(source: AudioSource) = AudioStreamInfo(source.qualityLabel, source.matched,
            source.format, source.bitrate, source.sampleRate, source.channelCount,
            source.preview, source.clipStartMs.coerceAtLeast(0), source.requestedLevel, source.level,
            source.provider, source.lxSourceId,
            source.resolveTimeMs?.takeUnless { source.url.startsWith("cache://audio/") || source.source == "download" },
            fromDownload = source.source == "download",
            fromCache = source.url.startsWith("cache://audio/"),
            bits = source.bits, size = source.size, matchSource = source.matchSource)
        fun decode(value: String?): AudioStreamInfo? = value?.let {
            runCatching { ApiJson.decodeFromString(serializer(), it) }.getOrNull()
        }
    }
}
