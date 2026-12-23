package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.core.media.LocalLoudnessTagReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

/** A FLAC picture block may hold up to 16 MB and may come before the comments. */
class FlacLargeCoverTagsTest {
    @get:Rule val folder = TemporaryFolder()

    private val lyrics = "[00:01.00]第一句"

    private fun le32(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }

    private fun comments(vararg entries: String) = ByteArrayOutputStream().apply {
        val vendor = "test".toByteArray()
        write(le32(vendor.size)); write(vendor); write(le32(entries.size))
        entries.map { it.toByteArray(Charsets.UTF_8) }.forEach { write(le32(it.size)); write(it) }
    }.toByteArray()

    /** Metadata blocks only: the readers never look at the audio frames. */
    private fun flac(vararg blocks: Pair<Int, ByteArray>): File = folder.newFile().apply {
        outputStream().use { out ->
            out.write("fLaC".toByteArray(Charsets.US_ASCII))
            blocks.forEachIndexed { index, (type, data) ->
                out.write(if (index == blocks.lastIndex) type or 0x80 else type)
                out.write(data.size shr 16); out.write(data.size shr 8); out.write(data.size)
                out.write(data)
            }
        }
    }

    private fun tagged(coverBytes: Int) = flac(0 to ByteArray(34), 6 to ByteArray(coverBytes),
        4 to comments("LYRICS=$lyrics", "REPLAYGAIN_TRACK_GAIN=-6.50 dB"))

    @Test fun lyricsBehindALargeCoverAreRead() {
        assertEquals(listOf(lyrics), flacEmbeddedLyricsCandidates(tagged(coverBytes = 500_000)))
        assertEquals(listOf(lyrics), flacEmbeddedLyricsCandidates(tagged(coverBytes = 3_000_000)))
    }

    @Test fun replayGainBehindALargeCoverIsRead() {
        val gain = "REPLAYGAIN_TRACK_GAIN" to "-6.50 dB"
        assertTrue(gain in LocalLoudnessTagReader.readFlacVorbisTagPairs(tagged(coverBytes = 500_000)))
        assertTrue(gain in LocalLoudnessTagReader.readFlacVorbisTagPairs(tagged(coverBytes = 3_000_000)))
    }

    @Test fun oversizedCommentBlockIsStillRejected() {
        val file = flac(0 to ByteArray(34), 4 to comments("LYRICS=$lyrics", "PADDING=" + "x".repeat(3_000_000)))
        assertTrue(flacEmbeddedLyricsCandidates(file).isEmpty())
        assertTrue(LocalLoudnessTagReader.readFlacVorbisTagPairs(file).isEmpty())
    }
}
