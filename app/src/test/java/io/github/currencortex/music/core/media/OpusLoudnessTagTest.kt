package io.github.currencortex.music.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

/** Opus files carry R128 gains in a packet jaudiotagger cannot read. */
class OpusLoudnessTagTest {
    @get:Rule val folder = TemporaryFolder()

    private fun le32(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }

    private fun tags(vararg entries: String) = ByteArrayOutputStream().apply {
        write("OpusTags".toByteArray())
        write(le32(0)); write(le32(entries.size))
        entries.map { it.toByteArray(Charsets.UTF_8) }.forEach { write(le32(it.size)); write(it) }
    }.toByteArray()

    private fun pages(packet: ByteArray): List<ByteArray> {
        val lacing = List(packet.size / 255) { 255 } + packet.size % 255
        var offset = 0
        return lacing.chunked(255).map { part ->
            val body = packet.copyOfRange(offset, offset + part.sum())
            offset += part.sum()
            "OggS".toByteArray() + ByteArray(10) + le32(7) + ByteArray(8) + part.size.toByte() +
                part.map { it.toByte() }.toByteArray() + body
        }
    }

    private fun file(vararg packets: ByteArray): File = folder.newFile().apply {
        outputStream().use { out -> packets.flatMap(::pages).forEach(out::write) }
    }

    private fun loudness(vararg entries: String): TrackLoudnessMetadata? {
        val file = file("OpusHead".toByteArray() + ByteArray(11), tags(*entries))
        return LocalLoudnessTagReader.parseTagPairs(LocalLoudnessTagReader.readOpusTagPairs(file)!!)
    }

    @Test fun r128GainsAreRead() {
        val result = loudness("TITLE=歌", "R128_TRACK_GAIN=-2560", "r128_album_gain=-2048")!!
        assertEquals(-13f, result.trackLufs!!, .001f)
        assertEquals(-15f, result.albumLufs!!, .001f)
    }

    @Test fun gainBehindALargeCoverIsRead() {
        val cover = "METADATA_BLOCK_PICTURE=" + "A".repeat(4_000_000)
        assertEquals(-13f, loudness(cover, "R128_TRACK_GAIN=-2560")!!.trackLufs!!, .001f)
    }

    @Test fun replayGainIsReadLikeInOtherContainers() {
        val expected = LocalLoudnessTagReader.parseTagPairs(
            listOf("REPLAYGAIN_TRACK_GAIN" to "-6.50 dB", "REPLAYGAIN_TRACK_PEAK" to "0.98"))
        assertEquals(expected, loudness("replaygain_track_gain=-6.50 dB", "REPLAYGAIN_TRACK_PEAK=0.98"))
    }

    @Test fun filesWithoutLoudnessTagsHaveNone() {
        assertNull(loudness("TITLE=歌", "R128_TRACK_GAIN=abc"))
    }

    @Test fun oggVorbisIsLeftToTheTagLibrary() {
        assertNull(LocalLoudnessTagReader.readOpusTagPairs(file("\u0001vorbis".toByteArray() + ByteArray(23))))
    }
}
