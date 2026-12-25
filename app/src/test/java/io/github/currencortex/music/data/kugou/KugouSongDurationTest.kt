package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class KugouSongDurationTest {
    private val hash = "0123456789ABCDEF0123456789ABCDEF"

    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private fun duration(fields: String) =
        KugouParsing.song(json("""{"hash":"$hash","songname":"间奏","mixsongid":1,$fields}"""))!!.durationMs

    @Test fun shortCloudPlaylistTrackStaysInMilliseconds() = assertEquals(28_500L, duration(""""timelen":28500"""))

    @Test fun shortKmrRowStaysInMilliseconds() =
        assertEquals(28_500L, duration(""""audio_info":{"timelength":"28500"}"""))

    @Test fun shortKmrDetailStaysInMilliseconds() {
        val song = Song(id = 1, name = "间奏", kugou = KugouTrackRef(hash = hash))
        val item = json("""{"audio_info":{"hash_128":"$hash","timelength":"28500"}}""")
        assertEquals(28_500L, KugouParsing.kmrSongDetail(song, item).first.durationMs)
    }

    @Test fun secondsFieldsAreStillConverted() {
        assertEquals(28_000L, duration(""""duration":28"""))
        assertEquals(215_000L, duration(""""time_length":215"""))
        assertEquals(269_000L, duration(""""Duration":269"""))
    }

    @Test fun ordinaryMillisecondValuesAreUnchanged() {
        assertEquals(269_000L, duration(""""timelen":269000"""))
        assertEquals(180_000L, duration(""""duration":180000"""))
        assertEquals(269_000L, duration(""""duration":0,"audio_info":{"timelength":"269000"}"""))
    }

    @Test fun missingDurationKeepsTheKnownOne() {
        val song = Song(id = 1, name = "间奏", durationMs = 28_500, kugou = KugouTrackRef(hash = hash))
        assertEquals(28_500L, KugouParsing.kmrSongDetail(song, json("""{"audio_info":{"timelength":0}}""")).first.durationMs)
        assertEquals(0L, duration(""""timelen":0"""))
    }
}
