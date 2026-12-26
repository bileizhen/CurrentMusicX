package io.github.currencortex.music.data.effects

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Test

class KugouVpfEqualizerTest {
    // One gain per stored slot; only even slots belong to the 10 native bands.
    private val slotDb = List(18) { slot -> if (slot % 2 == 0) (slot / 2 + 1).toFloat() else -20f }
    private val expected = listOf(100, 100, 200, 300, 400, 500, 600, 700, 800, 900)

    @Test fun speakerPresetReadsItsOwnTenBands() {
        assertBands(expected, KugouVpfParser.parseFreestyleCommands(preset(freestyle = true)))
    }

    @Test fun compressorSwitchIsNotReadAsTheHighestBand() {
        assertBands(expected, KugouVpfParser.parseFreestyleCommands(preset(freestyle = true, compressor = 1)))
    }

    @Test fun speakerAndMusicBlocksMapTheSameEqualizerAlike() {
        assertEquals(
            bands(KugouVpfParser.parseCommands(preset(freestyle = false)), 0x10010),
            bands(KugouVpfParser.parseCommands(preset(freestyle = true), preferFreestyle = true), 0x10010),
        )
    }

    @Test fun musicBlockKeepsItsMapping() {
        assertBands(expected, KugouVpfParser.parseCommands(preset(freestyle = false, compressor = 1)))
    }

    @Test fun disabledEqualizerSendsNoBands() {
        val commands = KugouVpfParser.parseFreestyleCommands(preset(freestyle = true, equalizer = 0))
        assertEquals(emptyList<Int>(), bands(commands, 0x10010))
    }

    private fun assertBands(expected: List<Int>, commands: IntArray) {
        for (param in listOf(0x10010, 0x1003c)) {
            val actual = bands(commands, param)
            assertEquals(expected.size, actual.size)
            // Converting dB to a stored linear float and back can lose one hundredth of a dB.
            expected.zip(actual).forEach { (want, got) -> assertEquals(want.toDouble(), got.toDouble(), 1.0) }
        }
    }

    private fun bands(commands: IntArray, param: Int): List<Int> = buildList {
        var i = 0
        while (i < commands.size) {
            if (commands[i] == 2) {
                if (commands[i + 1] == param) add(commands[i + 3])
                i += 4
            } else i += 3
        }
    }

    private fun preset(freestyle: Boolean, equalizer: Int = 1, compressor: Int = 0): ByteArray {
        val size = if (freestyle) 796 else 740
        val equalizerAt = 18 + if (freestyle) 0xaf8 - 0x88c else 0x25c
        return ByteBuffer.allocate(18 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("ViPER4WindowsX".toByteArray(Charsets.US_ASCII))
            put(if (freestyle) 17 else 15, 1)
            putInt(equalizerAt, equalizer)
            slotDb.forEachIndexed { slot, db -> putFloat(equalizerAt + 4 + slot * 4, 10f.pow(db / 20f)) }
            putInt(equalizerAt + 4 + 18 * 4, compressor)
        }.array()
    }
}
