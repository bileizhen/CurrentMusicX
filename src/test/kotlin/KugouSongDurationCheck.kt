import io.github.currencortex.music.data.kugou.KugouParsing
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** `timelen` and `timelength` are milliseconds, even for tracks shorter than 36 seconds. */
internal fun kugouSongDurationCheck() {
    val hash = "0123456789ABCDEF0123456789ABCDEF"
    fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
    fun expect(fields: String, durationMs: Long) =
        KugouParsing.song(json("""{"hash":"$hash","songname":"间奏","mixsongid":1,$fields}"""))!!.durationMs
            .let { check(it == durationMs) { "$fields -> $it" } }
    fun expectDetail(known: Long, info: String, durationMs: Long) =
        KugouParsing.kmrSongDetail(
            Song(id = 1, name = "间奏", durationMs = known, kugou = KugouTrackRef(hash = hash)),
            json("""{"audio_info":$info}"""),
        ).first.durationMs.let { check(it == durationMs) { "$info -> $it" } }

    // Short tracks from cloud playlists and song details.
    expect(""""timelen":28500""", 28_500)
    expect(""""audio_info":{"timelength":"28500"}""", 28_500)
    expectDetail(0, """{"hash_128":"$hash","timelength":"28500"}""", 28_500)
    // Search and catalog rows are still seconds.
    expect(""""duration":28""", 28_000)
    expect(""""time_length":215""", 215_000)
    expect(""""Duration":269""", 269_000)
    // Ordinary millisecond values and missing durations are unchanged.
    expect(""""timelen":269000""", 269_000)
    expect(""""duration":0,"audio_info":{"timelength":"269000"}""", 269_000)
    expect(""""timelen":0""", 0)
    expectDetail(28_500, """{"timelength":0}""", 28_500)
    println("PASS KugouSongDurationCheck")
}
