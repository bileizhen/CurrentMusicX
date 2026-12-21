package io.github.currencortex.music.core.media

import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

@androidx.annotation.OptIn(UnstableApi::class)
internal class NeteaseUsbChannelProcessor(
    private val recordDiagnostic: (String) -> Unit = CurrentMusicAudioDiagnostics::record,
    private val enabled: () -> Boolean,
) : BaseAudioProcessor() {
    private var weights: StereoDownmixWeights? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val converting = enabled() && inputAudioFormat.channelCount > 2 &&
            inputAudioFormat.encoding in MultichannelDownmixAudioProcessor.SUPPORTED_ENCODINGS
        if (!converting) {
            weights = null
            return inputAudioFormat
        }
        weights = stereoDownmixWeights(inputAudioFormat.channelCount)
        recordDiagnostic("usbHost.channelAdaptation=${inputAudioFormat.channelCount}ch_to_2ch downmix=itu_matrix")
        return AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding)
    }

    override fun onFlush(streamMetadata: StreamMetadata) = Unit

    override fun onReset() {
        weights = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val activeWeights = weights
        if (activeWeights == null || !inputBuffer.hasRemaining()) {
            if (inputBuffer.hasRemaining()) replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
            return
        }
        val format = inputAudioFormat
        val frameBytes = format.bytesPerFrame
        if (frameBytes <= 0 || inputBuffer.remaining() < frameBytes) return
        val sampleBytes = frameBytes / format.channelCount
        val frames = inputBuffer.remaining() / frameBytes
        val output = replaceOutputBuffer(frames * sampleBytes * 2)
        downmixMultichannelPcmToStereo(inputBuffer, output, format.encoding, activeWeights, frames)
        inputBuffer.position(inputBuffer.position() + frames * frameBytes)
        output.flip()
    }
}
