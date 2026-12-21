package io.github.currencortex.music.core.media

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val ANALYSIS_SECONDS = 12
private const val MIN_ACTIVE_BLOCKS = 20 // At least ~2 seconds, not a transient or silence.
private const val ANALYSIS_BUDGET_MS = 2_500L
private const val CODEC_POLL_US = 5_000L

/** Decode a cached prefix without a player, audio output, or network access. Call on IO. */
internal suspend fun analyzeStartupLoudness(prefix: ByteArray): Float? {
    val deadline = SystemClock.elapsedRealtime() + ANALYSIS_BUDGET_MS
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(object : MediaDataSource() {
            override fun getSize() = prefix.size.toLong()
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (size == 0) return 0
                if (position !in 0 until getSize()) return -1
                val start = position.toInt()
                val count = minOf(size, prefix.size - start)
                prefix.copyInto(buffer, offset, start, start + count)
                return count
            }
            override fun close() = Unit
        })
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return null
        val format = extractor.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        extractor.selectTrack(track)
        currentCoroutineContext().ensureActive()
        val decoder = MediaCodec.createDecoderByType(mime)
        try {
            format.setInteger(MediaFormat.KEY_PRIORITY, 1) // Background, non-real-time decode.
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var pcm: PcmLoudnessPreview? = null
            while (SystemClock.elapsedRealtime() < deadline) {
                currentCoroutineContext().ensureActive()
                if (!inputEnded) {
                    val index = decoder.dequeueInputBuffer(CODEC_POLL_US)
                    if (index >= 0) {
                        val buffer = decoder.getInputBuffer(index) ?: return null
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            val flags = extractor.sampleFlags
                            if (flags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) return null
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime,
                                if (flags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) MediaCodec.BUFFER_FLAG_PARTIAL_FRAME else 0)
                            extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, CODEC_POLL_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && pcm != null) break
                if (index < 0) continue
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val preview = pcm ?: PcmLoudnessPreview.create(decoder.getOutputFormat(index), format)
                            ?.also { pcm = it } ?: return null
                        val buffer = decoder.getOutputBuffer(index) ?: return null
                        buffer.limit(info.offset + info.size)
                        buffer.position(info.offset)
                        if (preview.add(buffer)) break
                    }
                } finally {
                    decoder.releaseOutputBuffer(index, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            return pcm?.estimate()
        } finally {
            decoder.release()
        }
    } finally {
        extractor.release()
    }
}

private class PcmLoudnessPreview(sampleRate: Int, private val channels: Int, private val floatingPoint: Boolean) {
    private val meter = EbuR128Meter(sampleRate, channels)
    private val frame = DoubleArray(channels)
    private val frameBytes = channels * if (floatingPoint) Float.SIZE_BYTES else Short.SIZE_BYTES
    private var remainingFrames = sampleRate * ANALYSIS_SECONDS

    fun add(pcm: ByteBuffer): Boolean {
        pcm.order(ByteOrder.nativeOrder())
        while (remainingFrames > 0 && pcm.remaining() >= frameBytes) {
            for (channel in frame.indices) {
                frame[channel] = if (floatingPoint) {
                    val sample = pcm.float
                    if (sample.isFinite()) sample.coerceIn(-1f, 1f).toDouble() else 0.0
                } else pcm.short / 32768.0
            }
            meter.processFrame(frame)
            remainingFrames--
        }
        return remainingFrames == 0
    }

    fun estimate(): Float? {
        if (meter.activeSignalBlocks < MIN_ACTIVE_BLOCKS) return null
        val lufs = meter.flushIntegration() ?: return null
        return lufs.toFloat().takeIf { meter.gatedIntegratedBlocks >= MIN_ACTIVE_BLOCKS && it.isFinite() && it in -65f..6f }
    }

    companion object {
        fun create(format: MediaFormat, inputFormat: MediaFormat? = null): PcmLoudnessPreview? {
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val reportedChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val inputMime = inputFormat?.getString(MediaFormat.KEY_MIME)
            val inputChannels = if (inputFormat != null && inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                -1
            }
            val csd0 = inputFormat?.getByteBuffer("csd-0")?.let { buffer ->
                val duplicate = buffer.duplicate()
                ByteArray(duplicate.remaining()).also(duplicate::get)
            }
            val channels = repairedVorbisOutputChannelCount(
                sampleMimeType = inputMime,
                declaredChannelCount = inputChannels,
                initializationData = listOfNotNull(csd0),
                reportedChannelCount = reportedChannels,
            ) ?: reportedChannels
            if (rate !in 8_000..192_000 || channels !in 1..24) return null
            val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
                format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
            return when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> PcmLoudnessPreview(rate, channels, false)
                AudioFormat.ENCODING_PCM_FLOAT -> PcmLoudnessPreview(rate, channels, true)
                else -> null
            }
        }
    }
}
