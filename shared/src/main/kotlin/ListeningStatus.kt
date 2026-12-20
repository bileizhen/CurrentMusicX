package io.github.currencortex.music.data.profile

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongDto
import io.github.currencortex.music.data.song.SongExternalIds
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val DEFAULT_LISTENING_WINDOW_SECONDS = 300
internal const val MAX_LISTENING_TRACK_ID_LENGTH = 128
internal const val MAX_LISTENING_TEXT_LENGTH = 160
internal const val MAX_LISTENING_PIC_LENGTH = 512
internal const val MAX_LISTENING_DURATION_MS = 24L * 60L * 60L * 1000L
internal const val LISTENING_CLIENT_ID = "x"

object ListeningPlatform {
    const val NETEASE = "netease"
    const val QQ_MUSIC = "qqmusic"
    const val KUGOU = "kugou"
    const val QISHUI = "qishui"
    const val BILIBILI = "bilibili"
    const val YTMUSIC = "ytmusic"
    const val APPLE_MUSIC = "apple_music"
    const val SPOTIFY = "spotify"
    const val NAVIDROME = "navidrome"
    const val EMBY = "emby"
    const val LOCAL = "local"
    const val KUWO = "kuwo"
    const val MIGU = "migu"
    const val OTHER = "other"

    private val aliasMap = mapOf(
        NETEASE to NETEASE,
        "ncm" to NETEASE,
        QQ_MUSIC to QQ_MUSIC,
        "qq" to QQ_MUSIC,
        "qq_music" to QQ_MUSIC,
        "qq-music" to QQ_MUSIC,
        KUGOU to KUGOU,
        "kg" to KUGOU,
        QISHUI to QISHUI,
        "soda" to QISHUI,
        "luna" to QISHUI,
        BILIBILI to BILIBILI,
        "bili" to BILIBILI,
        YTMUSIC to YTMUSIC,
        "youtube" to YTMUSIC,
        "youtube_music" to YTMUSIC,
        "youtube-music" to YTMUSIC,
        "yt" to YTMUSIC,
        APPLE_MUSIC to APPLE_MUSIC,
        "apple" to APPLE_MUSIC,
        "applemusic" to APPLE_MUSIC,
        "apple-music" to APPLE_MUSIC,
        SPOTIFY to SPOTIFY,
        NAVIDROME to NAVIDROME,
        EMBY to EMBY,
        LOCAL to LOCAL,
        KUWO to KUWO,
        "kw" to KUWO,
        MIGU to MIGU,
        "mg" to MIGU,
        OTHER to OTHER,
    )

    private val privacyPlatforms = setOf(LOCAL, NAVIDROME, EMBY)

    private val labels = mapOf(
        NETEASE to "网易云音乐",
        QQ_MUSIC to "QQ 音乐",
        KUGOU to "酷狗音乐",
        QISHUI to "汽水音乐",
        BILIBILI to "哔哩哔哩",
        YTMUSIC to "YouTube Music",
        APPLE_MUSIC to "Apple Music",
        SPOTIFY to "Spotify",
        NAVIDROME to "Navidrome",
        EMBY to "Emby",
        LOCAL to "本地音乐",
        KUWO to "酷我音乐",
        MIGU to "咪咕音乐",
        OTHER to "其他平台",
    )

    fun canonicalize(raw: String?): String {
        val normalized = raw?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return ""
        return aliasMap[normalized] ?: normalized
    }

    fun isSupported(raw: String?): Boolean {
        val normalized = raw?.trim()?.lowercase().orEmpty()
        return normalized.isNotEmpty() && normalized in aliasMap
    }

    fun from(source: MusicSource): String = when (source) {
        MusicSource.NETEASE -> NETEASE
        MusicSource.QQ_MUSIC -> QQ_MUSIC
        MusicSource.KUGOU -> KUGOU
        MusicSource.QISHUI -> QISHUI
        MusicSource.BILIBILI -> BILIBILI
        MusicSource.APPLE_MUSIC -> APPLE_MUSIC
        MusicSource.SPOTIFY -> SPOTIFY
        MusicSource.NAVIDROME -> NAVIDROME
        MusicSource.EMBY -> EMBY
        MusicSource.LOCAL -> LOCAL
        MusicSource.SERVICE -> OTHER
    }

    fun isPrivacyLibrary(platform: String): Boolean = canonicalize(platform) in privacyPlatforms

    fun isPrivacyLibrary(source: MusicSource): Boolean =
        source == MusicSource.LOCAL || source == MusicSource.NAVIDROME || source == MusicSource.EMBY

    fun label(platform: String): String {
        val canonical = canonicalize(platform)
        return labels[canonical] ?: platform.trim().ifBlank { labels.getValue(OTHER) }
    }
}

@Serializable
data class ListeningStatus(
    val platform: String = "",
    val platformLabel: String = "",
    val trackId: String = "",
    val name: String = "",
    val artists: String = "",
    val album: String = "",
    val pic: String = "",
    val duration: Long = 0,
    val client: String = "",
    val updatedAt: Long = 0,
) {
    val canonicalPlatform: String get() = ListeningPlatform.canonicalize(platform)
    val resolvedPlatformLabel: String get() = platformLabel.trim().ifBlank { ListeningPlatform.label(canonicalPlatform) }
    val isPrivacyLibrary: Boolean get() = ListeningPlatform.isPrivacyLibrary(canonicalPlatform)
    val hasTrackName: Boolean get() = name.isNotBlank()
    val safePicUrl: String get() = sanitizePublicListeningPic(pic).orEmpty()

    /** Subtitle shown beneath the track name on public profiles. */
    val trackSubtitle: String get() = listOf(artists.trim(), album.trim()).filter { it.isNotEmpty() }.joinToString(" · ")

    fun toNeteaseSongOrNull(): Song? {
        if (canonicalPlatform != ListeningPlatform.NETEASE || name.isBlank()) return null
        val ncmId = trackId.trim().toLongOrNull()?.takeIf { it > 0L } ?: return null
        return Song(
            id = ncmId,
            name = name.trim(),
            artists = artists.trim(),
            album = album.trim(),
            cover = safePicUrl.replace("http://", "https://"),
            durationMs = duration.coerceAtLeast(0L),
            musicSource = MusicSource.NETEASE,
            externalIds = SongExternalIds(neteaseId = ncmId.toString()),
        )
    }

    companion object {
        fun fromLegacySong(song: SongDto): ListeningStatus = ListeningStatus(
            platform = ListeningPlatform.NETEASE,
            platformLabel = ListeningPlatform.label(ListeningPlatform.NETEASE),
            trackId = song.id.takeIf { it > 0L }?.toString().orEmpty(),
            name = song.name,
            artists = song.artists,
            album = song.album,
            pic = song.pic,
            duration = song.duration,
        )
    }
}

@Serializable
data class ListeningStatusStateDto(
    val listening: ListeningStatus? = null,
    val windowSeconds: Int = DEFAULT_LISTENING_WINDOW_SECONDS,
    val platforms: JsonElement? = null,
)

@Serializable
data class ListeningStatusUpdateDto(
    val ok: Boolean = true,
    val listening: ListeningStatus? = null,
    val expiresIn: Int = DEFAULT_LISTENING_WINDOW_SECONDS,
)

data class ListeningStatusPayload(
    val platform: String,
    val trackId: String? = null,
    val name: String? = null,
    val artists: String? = null,
    val album: String? = null,
    val pic: String? = null,
    val duration: Long? = null,
    val client: String = LISTENING_CLIENT_ID,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("platform", platform)
        trackId?.let { put("trackId", it) }
        name?.let { put("name", it) }
        artists?.let { put("artists", it) }
        album?.let { put("album", it) }
        pic?.let { put("pic", it) }
        duration?.let { put("duration", it) }
        put("client", client)
    }

    companion object {
        fun fromSong(song: Song, fallbackDurationMs: Long = 0L): ListeningStatusPayload? {
            if (song.video) return null
            val platform = ListeningPlatform.from(song.musicSource)
            if (ListeningPlatform.isPrivacyLibrary(song.musicSource)) {
                return ListeningStatusPayload(platform = platform, client = LISTENING_CLIENT_ID)
            }
            val durationMs = song.durationMs.takeIf { it > 0L } ?: fallbackDurationMs.takeIf { it > 0L }
            return ListeningStatusPayload(
                platform = platform,
                trackId = extractTrackId(song)?.take(MAX_LISTENING_TRACK_ID_LENGTH),
                name = song.name.trim().takeIf { it.isNotEmpty() }?.take(MAX_LISTENING_TEXT_LENGTH),
                artists = song.artists.trim().takeIf { it.isNotEmpty() }?.take(MAX_LISTENING_TEXT_LENGTH),
                album = song.album.trim().takeIf { it.isNotEmpty() }?.take(MAX_LISTENING_TEXT_LENGTH),
                pic = sanitizePublicListeningPic(song.cover),
                duration = durationMs?.coerceIn(0L, MAX_LISTENING_DURATION_MS),
                client = LISTENING_CLIENT_ID,
            )
        }

        private fun extractTrackId(song: Song): String? {
            val raw = when (song.musicSource) {
                MusicSource.NETEASE -> song.externalIds.neteaseId?.takeIf(String::isNotBlank)
                    ?: song.id.takeIf { it > 0L }?.toString()
                MusicSource.QQ_MUSIC -> song.qqMusic?.mid?.takeIf(String::isNotBlank)
                    ?: song.externalIds.qqMusicId?.takeIf(String::isNotBlank)
                    ?: song.id.takeIf { it > 0L }?.toString()
                MusicSource.KUGOU -> song.kugou?.hash?.takeIf(String::isNotBlank)
                    ?: song.externalIds.kugouId?.takeIf(String::isNotBlank)
                    ?: song.id.takeIf { it > 0L }?.toString()
                MusicSource.QISHUI -> song.qishui?.id?.takeIf(String::isNotBlank)
                    ?: song.externalIds.qishuiId?.takeIf(String::isNotBlank)
                    ?: song.id.takeIf { it > 0L }?.toString()
                MusicSource.BILIBILI -> song.externalIds.bilibiliBvid?.takeIf(String::isNotBlank)
                    ?: song.id.takeIf { it > 0L }?.toString()
                MusicSource.APPLE_MUSIC -> song.externalIds.appleMusicId?.takeIf(String::isNotBlank)
                    ?: song.id.takeIf { it > 0L }?.toString()
                MusicSource.SPOTIFY -> song.externalIds.spotifyId?.takeIf(String::isNotBlank)
                    ?: song.id.takeIf { it > 0L }?.toString()
                MusicSource.SERVICE -> song.id.takeIf { it > 0L }?.toString()
                MusicSource.NAVIDROME, MusicSource.EMBY, MusicSource.LOCAL -> null
            }
            return raw?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
}

/** Public http/https cover URL without embedded credentials, within the 512-character API cap. */
internal fun sanitizePublicListeningPic(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val parsed = trimmed.toHttpUrlOrNull() ?: return null
    if (parsed.scheme !in setOf("http", "https")) return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    val normalized = parsed.toString()
    return normalized.takeIf { it.length <= MAX_LISTENING_PIC_LENGTH }
}
