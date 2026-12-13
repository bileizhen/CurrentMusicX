package io.github.currencortex.music.feature.share

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song

internal data class SongShareContent(val title: String, val artists: String, val publicUrl: String?) {
    val text: String get() = listOf("分享歌曲《$title》", artists, publicUrl.orEmpty())
        .filter(String::isNotBlank).joinToString("\n")
    val filename: String get() = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .take(64).trim().ifBlank { "歌曲分享" } + ".png"

    companion object {
        const val CLIPBOARD_LABEL = "歌曲分享"

        fun from(song: Song): SongShareContent {
            fun clean(value: String) = value.replace(Regex("[\\r\\n\\t]+"), " ").trim()
            // IDs from other sources and private Navidrome credentials are never public song URLs.
            val id = if (!song.video && song.musicSource == MusicSource.NETEASE && song.navidrome == null && song.emby == null)
                (song.externalIds.neteaseId?.toLongOrNull() ?: song.id).takeIf { it > 0 } else null
            return SongShareContent(clean(song.name).ifBlank { "未命名歌曲" },
                clean(song.artists).ifBlank { "未知歌手" },
                when {
                    !song.video && song.musicSource == MusicSource.QQ_MUSIC ->
                        song.externalIds.qqMusicId?.takeIf { it.matches(Regex("[A-Za-z0-9]+")) }
                            ?.let { "https://y.qq.com/n/ryqq/songDetail/$it" }
                    !song.video && song.musicSource == MusicSource.KUGOU ->
                        song.kugou?.albumAudioId?.takeIf { it > 0 }?.let { "https://www.kugou.com/mixsong/$it.html" }
                            ?: song.kugou?.hash?.takeIf { it.matches(Regex("[A-Fa-f0-9]{32}")) }
                                ?.let { "https://www.kugou.com/song/#hash=$it" }
                    !song.video && song.musicSource == MusicSource.QISHUI ->
                        song.qishui?.id?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
                            ?.let { "https://music.douyin.com/qishui/share/track?track_id=$it" }
                    else -> id?.let { "https://music.20110208.xyz/app/#/song/$it" }
                })
        }
    }
}
