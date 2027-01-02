package io.github.currencortex.music.feature.mv

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.settings.mvLevels
import kotlin.math.abs

internal fun mvQualityLadder(source: MusicSource, maxQuality: Int) =
    if (source == MusicSource.QQ_MUSIC) listOf(2160, 1080, 720, 480, 360).filter { it <= maxQuality }
    else mvLevels.filter { it <= minOf(1080, maxQuality) }

internal val mvProviders = mapOf(MusicSource.QQ_MUSIC to "QQ 音乐", MusicSource.NETEASE to "网易云音乐",
    MusicSource.KUGOU to "酷狗音乐")

private val separators = Regex("[^\\p{L}\\p{N}]")
private fun String.normalized() = lowercase().replace(separators, "")
private fun String.performers() = split('/', '、', ',', '，', '&', ';').map { it.normalized() }.filter { it.isNotBlank() }

internal fun Song.matchesMvTrack(other: Song): Boolean {
    if (name.normalized().isEmpty() || name.normalized() != other.name.normalized()) return false
    if (artists.performers().intersect(other.artists.performers().toSet()).isEmpty()) return false
    return durationMs <= 0 || other.durationMs <= 0 || abs(durationMs - other.durationMs) <= 6000
}

private val mark = Regex("""(?:[?&](?:water_?mark|wm|logo)=(?:true|1)(?:&|$)|/watermark/)""", RegexOption.IGNORE_CASE)
internal data class MvSourceCandidate(val source: MusicSource, val quality: Int, val url: String,
    val height: Int = 0, val cornerMark: Boolean = false) {
    val likelyMarked get() = cornerMark || mark.containsMatchIn(url)
}

internal fun chooseBestMvSource(candidates: List<MvSourceCandidate>): MvSourceCandidate? =
    candidates.filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
        .maxWithOrNull(compareBy<MvSourceCandidate> { !it.likelyMarked }
            .thenBy { it.height.takeIf { h -> h > 0 } ?: it.quality }
            .thenBy { it.height > 0 })

// A stationary high-contrast corner graphic is only a hint, never proof of a watermark.
internal fun persistentCorner(frames: List<IntArray>, size: Int): Boolean {
    if (frames.size < 3 || frames.any { it.size != size * size }) return false
    fun luma(rgb: Int) = ((rgb shr 8) and 255)
    if (frames.first().indices.count { abs(luma(frames.first()[it]) - luma(frames.last()[it])) > 28 } < size * size / 5) return false
    for (left in listOf(1, size * 3 / 4)) for (top in listOf(1, size * 5 / 6)) {
        var fixed = 0
        for (y in top until top + size / 7) for (x in left until left + size / 5) {
            val i = y * size + x
            val value = luma(frames.first()[i])
            if (value > 165 && frames.all { abs(value - luma(it[i])) < 12 && luma(it[i]) - luma(it[i - 1]) > 45 }) fixed++
        }
        if (fixed >= 8) return true
    }
    return false
}
