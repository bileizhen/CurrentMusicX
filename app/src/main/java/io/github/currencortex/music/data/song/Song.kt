package io.github.currencortex.music.data.song

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

@Serializable data class Song(val id: Long, val name: String, val artists: String = "",
                             val album: String = "", val cover: String = "", val durationMs: Long = 0, val mv: Long = 0,
                             val artistIds: List<Long> = emptyList(), val video: Boolean = false,
                             val musicSource: MusicSource = MusicSource.NETEASE,
                             val externalIds: SongExternalIds = SongExternalIds(),
                             val navidrome: NavidromeTrackRef? = null, val videoQuality: Int = 1080, val localUri: String = "", val emby: EmbyTrackRef? = null,
                              val albumId: Long = 0, val translatedName: String = "",
                              val aliases: List<String> = emptyList(), val neteaseCloud: Boolean = false,
                              val qqMusic: QqMusicTrackRef? = null,
                              val kugou: KugouTrackRef? = null,
                              val qishui: QishuiTrackRef? = null,
                              val directPlaybackOnly: Boolean = false) {
    val canDownload get() = !video && musicSource != MusicSource.LOCAL && musicSource != MusicSource.BILIBILI
    val privateLibrary get() = musicSource == MusicSource.NAVIDROME || musicSource == MusicSource.EMBY
    val privateIdentity get() = emby?.identity ?: navidrome?.identity
    internal fun samePlaybackTrack(other: Song?): Boolean = other != null &&
        id == other.id && musicSource == other.musicSource && video == other.video &&
        privateIdentity == other.privateIdentity && neteaseCloud == other.neteaseCloud &&
        externalIds.bilibiliCid?.takeIf(String::isNotBlank) == other.externalIds.bilibiliCid?.takeIf(String::isNotBlank)
    val hasMv get() = mv > 0 || !kugou?.mvHash.isNullOrBlank() || !qqMusic?.mvVid.isNullOrBlank()
    val originalQualityLabel get() = if (musicSource == MusicSource.EMBY) "Emby 原音质" else "Navidrome 原音质"
    /** Names a Chinese search result may carry besides its original title. */
    val alternateNames get() = (listOf(translatedName) + aliases).map(String::trim)
        .filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }.distinct()
    val displayNames get() = listOf(name) + alternateNames
}
@Serializable enum class MusicSource { NETEASE, QQ_MUSIC, KUGOU, QISHUI, APPLE_MUSIC, SPOTIFY, NAVIDROME, LOCAL, EMBY,
    /** Persisted by the removed external-service feature; filtered when restoring a saved queue. */
    SERVICE, BILIBILI;

    val aggregateProviderKey: String?
        get() = when (this) {
            NETEASE -> "netease"
            KUGOU -> "kugou"
            QQ_MUSIC -> "qqmusic"
            QISHUI -> "qishui"
            BILIBILI -> "bilibili"
            else -> null
        }

    val aggregateLabel: String
        get() = when (this) {
            NETEASE -> "网易云音乐"
            KUGOU -> "酷狗概念版"
            QQ_MUSIC -> "QQ 音乐"
            QISHUI -> "汽水音乐"
            BILIBILI -> "哔哩哔哩"
            NAVIDROME -> "Navidrome"
            EMBY -> "Emby"
            LOCAL -> "本地音乐"
            APPLE_MUSIC -> "Apple Music"
            SPOTIFY -> "Spotify"
            SERVICE -> "外部服务"
        }
}
@Serializable data class QqMusicTrackRef(val mid: String, val songId: Long = 0, val albumMid: String = "",
    val singerMids: List<String> = emptyList(), val mediaMid: String = "", val mvVid: String = "")
/** KuGou identifies a recording by file hash; the other hashes are the higher-quality files of the same song. */
@Serializable data class KugouTrackRef(val hash: String, val albumId: String = "", val albumAudioId: Long = 0, val audioId: Long = 0,
    val hqHash: String = "", val sqHash: String = "", val resHash: String = "",
    val superHash: String = "", val dolbyHash: String = "", val mvHash: String = "", val fileId: Int = 0,
    val viperMasterHash: String = "", val viperClearHash: String = "", val viperAtmosHash: String = "")
/** Qishui media IDs exceed Long, so the exact protocol ID lives here and Song.id is only a local key. */
@Serializable data class QishuiTrackRef(val id: String, val previewClipStartMs: Long = 0,
    val artistIds: List<String> = emptyList(), val albumId: String = "")
@Serializable data class NavidromeTrackRef(val id: String, val identity: String, val format: String = "",
    val sampleRate: Int = 0, val channels: Int = 0,
    val trackGainDb: Float? = null, val albumGainDb: Float? = null,
    val trackPeak: Float? = null, val albumPeak: Float? = null)
@Serializable data class SongExternalIds(val neteaseId: String? = null, val qqMusicId: String? = null,
    val kugouId: String? = null, val qishuiId: String? = null,
    val appleMusicId: String? = null, val spotifyId: String? = null,
    val bilibiliBvid: String? = null, val bilibiliCid: String? = null)
@Serializable data class LyricContextDto(val t: Long? = null, val txt: String = "", val matched: Boolean = false)
@Serializable data class SongDto(@SerialName("ncm_id") val id: Long, val name: String, val artists: String = "",
                                val album: String = "", val pic: String = "", val duration: Long = 0, val mv: Long = 0,
                                @SerialName("artist_ids") val artistIds: List<Long> = emptyList(), val lyric: String = "",
                                @SerialName("lyricMatch") val lyricMatch: String = "",
                                @SerialName("lyricContext") val lyricContext: List<LyricContextDto> = emptyList(),
                                val lyricContextStatus: String? = null, val lyricContextRetryable: Boolean = false,
                                @SerialName("album_id") val albumId: Long = 0,
                                val tns: List<String> = emptyList(), val transNames: List<String> = emptyList(),
                                val alias: List<String> = emptyList(), val alia: List<String> = emptyList(),
                                val cloud: Boolean = false) {
    fun toDomain() = Song(id, name, artists, album, pic.replace("http:", "https:"), duration, mv, artistIds, albumId = albumId,
        translatedName = NeteaseSongNames.translated(tns + transNames), aliases = NeteaseSongNames.aliases(alia + alias, name),
        neteaseCloud = cloud)
}

internal object NeteaseSongNames {
    fun translated(values: List<String>) = values.map(String::trim).filter(String::isNotBlank).distinct().firstOrNull().orEmpty()
    fun aliases(values: List<String>, name: String) = values.map(String::trim).filter(String::isNotBlank)
        .filterNot { it.equals(name, ignoreCase = true) }.distinct()
}

/** Restore translated/alias titles omitted by the project search adapter. Original metadata wins. */
internal fun mergeNativeSearchNames(project: List<Song>, native: List<Song>): List<Song> {
    val byId = native.associateBy(Song::id)
    return project.map { song ->
        val enrichment = byId[song.id] ?: return@map song
        song.copy(translatedName = song.translatedName.ifBlank { enrichment.translatedName },
            aliases = (song.aliases + enrichment.aliases).distinct())
    }
}
@Serializable data class SearchDto(val songs: List<SongDto> = emptyList(), val totals: SearchTotals = SearchTotals(), val hasMore: SearchMore = SearchMore(),
    val catalogSongs: List<SongDto> = emptyList())
@Serializable data class SearchTotals(val song: Int = 0)
@Serializable data class SearchMore(val song: Boolean = false)
/** One line of a lyric-search hit with its immediate neighbours, when the source provides them. */
data class SearchLyricContext(val before: String?, val matched: String, val after: String?,
    val status: String? = null, val retryable: Boolean = false)
enum class SearchBackend { PROJECT, NATIVE }
data class SearchPage(val songs: List<Song>, val total: Int, val hasMore: Boolean,
    val matchedLyrics: Map<Long, SearchLyricContext> = emptyMap(), val upstreamCount: Int = songs.size,
    val backend: SearchBackend? = null)
@Serializable data class SongDetailDto(val songs: List<SongDto> = emptyList())
@Serializable data class SongUrlDto(val url: String? = null, val type: String = "", val level: String = "",
                                  val sr: Int = 0, val ch: Int = 0, val sampleRate: Int = 0, val channelCount: Int = 0, val md5: String = "",
                                  val expi: Long = 0, val source: String = "", val requestedLevel: String = "",
    val matchSource: String = "", val br: Long = 0, val bits: Int = 0, val size: Long = 0,
    val durationMs: Long = 0, val expectedDurationMs: Long = 0, val time: Long = 0, val encodeType: String = "",
    val freeTrialInfo: kotlinx.serialization.json.JsonElement? = null,
    val gain: Float? = null, val peak: Float? = null,
    val quality: String = "", val format: String = "", val codec: String = "",
    val bitrate: Long = 0, val expiresIn: Long = 0, val provider: String = "",
    val sourceId: String = "", val sourceTitle: String = "") {
    val effectiveLevel: String get() = level.ifBlank { quality }
}
@Serializable data class AudioSource(val url: String, val level: String, val sampleRate: Int, val channelCount: Int, val format: String = "", val md5: String = "",
                                    val validForSeconds: Long = 30, val source: String = "", val requestedLevel: String = "",
    val matchSource: String = "", val bitrate: Long = 0, val bits: Int = 0, val size: Long = 0,
    val durationMs: Long = 0, val expectedDurationMs: Long = 0,
    val gainDb: Float? = null, val peak: Float? = null,
    val preview: Boolean = false, val clipStartMs: Long = 0,
    val provider: io.github.currencortex.music.data.settings.AudioProvider? = null, val resolveTimeMs: Long? = null,
    val trackIdentity: String = "") {
    val lxSourceId get() = source.takeIf { it.startsWith("lx:") }?.removePrefix("lx:")
    val matched get() = level == "matched" || source == "netease-match"
    val qualityLabel get() = if (matched) {
        when (matchSource.lowercase(java.util.Locale.ROOT)) {
            "ytmusic" -> "YT Music 匹配"
            "qqmusic" -> "QQ 音乐匹配"
            "kugou" -> "酷狗匹配"
            else -> "匹配音源"
        }
    } else when (level) {
        "dtsx" -> "DTS:X"
        "master" -> "臻品母带"
        "atmos2" -> "臻品音质 2.0"
        "atmos" -> "臻品全景声"
        "ogg320" -> "OGG 320k"
        "ogg192" -> "OGG 192k"
        "m4a" -> "M4A 96k"
        "high" -> "高品质"
        "flac24bit" -> "24bit"
        "qq_ogg_640" -> "640 kbps OGG"
        "local" -> if (source == "download") "已下载" else "本地"
        else -> io.github.currencortex.music.core.media.AudioQuality.entries.firstOrNull { it.value == level }?.label ?: "未知音质"
    }
    // Without a file digest, two signed URLs may point to different recordings.
    val cacheIdentity: String get() = if (!matched && !source.startsWith("lx:")) "" else md5.takeIf { it.matches(Regex("[a-fA-F0-9]{32}")) }
        ?.lowercase() ?: java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    val highSpec get() = sampleRate > 48000 || channelCount > 2 ||
        // Some audio providers omit numeric specifications for these high-spec levels.
        ((sampleRate <= 0 || channelCount <= 0) && level in setOf(
            "hires", "jymaster", "sky", "jyeffect", "flac24bit",
            "dtsx", "master", "atmos2", "atmos",
            "qq_master", "qq_surround", "qq_studio", "qq_nac", "qq_dts_x",
            "kugou_viper_master", "kugou_viper_clear", "kugou_viper_atmos",
        ))
}
@Serializable data class LyricDto(val lines: List<LyricLine> = emptyList())
@Serializable data class LyricLine(val t: Long, val txt: String, val trans: String = "")

@Serializable data class EmbyTrackRef(val id: String, val identity: String, val mediaSourceId: String = "",
    val format: String = "", val sampleRate: Int = 0, val channels: Int = 0, val normalizationGainDb: Float? = null)
