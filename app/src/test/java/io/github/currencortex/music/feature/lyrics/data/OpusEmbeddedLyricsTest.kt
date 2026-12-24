package io.github.currencortex.music.feature.lyrics.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

/** Opus keeps its comments in the second Ogg packet, which a cover can stretch over many pages. */
class OpusEmbeddedLyricsTest {
    @get:Rule val folder = TemporaryFolder()

    private val lyrics = "[00:01.00]第一句\n[00:02.00]第二句"
    private val head = "OpusHead".toByteArray() + ByteArray(11)

    private fun le32(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }

    private fun tags(vararg entries: String, declared: Int = entries.size) = ByteArrayOutputStream().apply {
        write("OpusTags".toByteArray())
        val vendor = "test".toByteArray()
        write(le32(vendor.size)); write(vendor); write(le32(declared))
        entries.map { it.toByteArray(Charsets.UTF_8) }.forEach { write(le32(it.size)); write(it) }
    }.toByteArray()

    private fun page(serial: Int, lacing: List<Int>, body: ByteArray) = "OggS".toByteArray() + ByteArray(10) +
        le32(serial) + ByteArray(8) + byteArrayOf(lacing.size.toByte()) +
        lacing.map { it.toByte() }.toByteArray() + body

    /** Splits one packet into pages of at most 255 segments. */
    private fun pages(packet: ByteArray, serial: Int = 7): List<ByteArray> {
        val lacing = List(packet.size / 255) { 255 } + packet.size % 255
        var offset = 0
        return lacing.chunked(255).map { part ->
            page(serial, part, packet.copyOfRange(offset, offset + part.sum())).also { offset += part.sum() }
        }
    }

    private fun file(pages: List<ByteArray>): File = folder.newFile().apply {
        outputStream().use { out -> pages.forEach(out::write) }
    }

    private fun opus(tags: ByteArray) = file(pages(head) + pages(tags))

    @Test fun lyricsAreReadWhateverTheKeyCase() {
        assertEquals(listOf(lyrics), opusEmbeddedLyricsCandidates(opus(tags("TITLE=歌", "LYRICS=$lyrics"))))
        assertEquals(listOf(lyrics), opusEmbeddedLyricsCandidates(opus(tags("unsyncedlyrics=$lyrics", "ARTIST=人"))))
        assertEquals(listOf("a", "b"), opusEmbeddedLyricsCandidates(opus(tags("SYNCEDLYRICS=a", "LYRICS=b"))))
    }

    @Test fun lyricsBehindALargeCoverAreRead() {
        val cover = "METADATA_BLOCK_PICTURE=" + "A".repeat(4_000_000)
        assertEquals(listOf(lyrics), opusEmbeddedLyricsCandidates(opus(tags(cover, "LYRICS=$lyrics"))))
    }

    @Test fun packetSizedInWholeSegmentsAndForeignPagesAreHandled() {
        val size = tags("LYRICS=").size
        val text = "x".repeat(510 - size)
        assertEquals(listOf(text), opusEmbeddedLyricsCandidates(opus(tags("LYRICS=$text"))))
        val long = "y".repeat(100_000)
        val (first, second) = pages(tags("LYRICS=$long"))
        val foreign = pages(ByteArray(300), serial = 9)
        assertEquals(listOf(long), opusEmbeddedLyricsCandidates(file(pages(head) + foreign + first + foreign + second)))
    }

    @Test fun damagedCommentsKeepWhatWasRead() {
        val bogusLength = tags("LYRICS=$lyrics", declared = 2) + le32(-1)
        assertEquals(listOf(lyrics), opusEmbeddedLyricsCandidates(opus(bogusLength)))
        val truncated = tags("LYRICS=$lyrics", declared = 2) + le32(Int.MAX_VALUE)
        assertEquals(listOf(lyrics), opusEmbeddedLyricsCandidates(opus(truncated)))
        assertEquals(emptyList<String>(), opusEmbeddedLyricsCandidates(file(pages(head))))
    }

    @Test fun oversizedLyricsAreSkipped() {
        val huge = "LYRICS=" + "x".repeat(LyricsFileCodec.MAX_BYTES)
        assertEquals(listOf(lyrics), opusEmbeddedLyricsCandidates(opus(tags(huge, "LYRICS=$lyrics"))))
    }

    @Test fun otherContainersAreLeftToTheTagLibrary() {
        assertNull(opusEmbeddedLyricsCandidates(file(pages("\u0001vorbis".toByteArray() + ByteArray(23)))))
        assertNull(opusEmbeddedLyricsCandidates(file(listOf("ID3".toByteArray() + ByteArray(60)))))
        assertNull(opusEmbeddedLyricsCandidates(file(emptyList())))
    }
}
