package io.github.currencortex.music.data.song

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import kotlinx.serialization.Serializable
import java.util.Locale

internal const val SERVER_AUDIO_SOURCE_IDENTITY_PREFIX = "server-source:"
internal const val SERVER_PLATFORM_NETEASE = "netease"
internal const val SERVER_PLATFORM_QQMUSIC = "qqmusic"
internal const val SERVER_PLATFORM_KUGOU = "kugou"
internal const val SERVER_PLATFORM_YTMUSIC = "ytmusic"
internal val SERVER_KNOWN_PLATFORMS = listOf(
    SERVER_PLATFORM_NETEASE,
    SERVER_PLATFORM_QQMUSIC,
    SERVER_PLATFORM_KUGOU,
    SERVER_PLATFORM_YTMUSIC,
)

private val audioSourceId = Regex("[a-z][a-z0-9-]{0,63}")
private val qqSongMidPattern = Regex("[A-Za-z0-9]{1,64}")
private val kugouHashPattern = Regex("[a-fA-F0-9]{32}")
private val kugouRecordPattern = Regex("[a-fA-F0-9]{32}-[1-9][0-9]{0,14}")
private val kugouAlbumAudioIdPattern = Regex("[1-9][0-9]{0,14}")
private val ytmusicVideoIdPattern = Regex("[A-Za-z0-9_-]{11}")

@Serializable
data class ServerAudioSource(val id: String, val name: String, val platforms: List<String>) {
    private val normalizedPlatforms get() = platforms.map { it.trim().lowercase(Locale.ROOT) }

    internal fun supportsPlatform(platform: String): Boolean = platform.lowercase(Locale.ROOT) in normalizedPlatforms

    internal fun supportsNetease(): Boolean = supportsPlatform(SERVER_PLATFORM_NETEASE)

    internal fun supportsQqmusic(): Boolean = supportsPlatform(SERVER_PLATFORM_QQMUSIC)

    internal fun supportsKugou(): Boolean = supportsPlatform(SERVER_PLATFORM_KUGOU)

    internal fun supportsYtmusic(): Boolean = supportsPlatform(SERVER_PLATFORM_YTMUSIC)

    internal fun supported(): Boolean = id.matches(audioSourceId) && name.isNotBlank() &&
        name.length <= 80 && name.none(Char::isISOControl) &&
        SERVER_KNOWN_PLATFORMS.any(::supportsPlatform)

    internal fun supportedPlatformLabels(): List<String> = buildList {
        if (supportsNetease()) add("网易云")
        if (supportsQqmusic()) add("QQ 音乐")
        if (supportsKugou()) add("酷狗概念版")
        if (supportsYtmusic()) add("YouTube Music")
    }

    internal fun platformSummary(): String {
        val labels = supportedPlatformLabels()
        return if (labels.isEmpty()) "支持网易云曲库" else "支持${labels.joinToString("、")}曲库"
    }
}

@Serializable
internal data class ServerAudioSourceCatalog(val version: Int, val sources: List<ServerAudioSource>) {
    fun supportedSources(): List<ServerAudioSource> {
        if (version != 1) throw ApiException(ErrorKind.Parse, userMessage = "当前 App 不支持此音源协议版本")
        return sources.filter(ServerAudioSource::supported).distinctBy(ServerAudioSource::id)
    }
}

@Serializable
data class ServerAudioSourceOwner(val server: String, val accountId: Long)

@Serializable
internal data class ImportedServerAudioSource(val owner: ServerAudioSourceOwner, val source: ServerAudioSource)

internal fun serverQqTrackId(song: Song): String? {
    val mid = song.qqMusic?.mid?.trim()?.takeIf(qqSongMidPattern::matches)
    if (mid != null) return mid
    return song.externalIds.qqMusicId?.trim()?.takeIf(qqSongMidPattern::matches)
}

internal fun serverQqPlaybackLevel(quality: AudioQuality): String = when (quality) {
    AudioQuality.AUTO -> "auto"
    AudioQuality.DOLBY -> "dolby"
    AudioQuality.QQ_360RA -> "360ra"
    AudioQuality.QQ_DTS_X -> "dtsx"
    AudioQuality.QQ_MASTER, AudioQuality.JYMASTER -> "master"
    AudioQuality.QQ_SURROUND, AudioQuality.SKY, AudioQuality.VIVID -> "atmos"
    AudioQuality.QQ_STUDIO, AudioQuality.JYEFFECT -> "atmos2"
    AudioQuality.HIRES -> "hires"
    AudioQuality.LOSSLESS -> "lossless"
    AudioQuality.EXHIGH -> "exhigh"
    AudioQuality.HIGHER -> "ogg192"
    AudioQuality.QQ_NAC -> "nac"
    AudioQuality.STANDARD -> "standard"
    else -> "auto"
}

internal fun serverKugouHasHash(song: Song): Boolean {
    val hash = song.kugou?.hash?.trim()
    if (hash != null && kugouHashPattern.matches(hash)) return true
    val external = song.externalIds.kugouId?.trim() ?: return false
    return kugouRecordPattern.matches(external) || kugouHashPattern.matches(external)
}

internal fun serverKugouTrackId(song: Song): String? {
    val ref = song.kugou
    val hash = ref?.hash?.trim()?.takeIf(kugouHashPattern::matches)?.lowercase(Locale.ROOT)
    val albumAudioId = ref?.albumAudioId?.takeIf { it > 0L }
    if (hash != null && albumAudioId != null) return "$hash-$albumAudioId"
    if (hash != null) return hash
    val external = song.externalIds.kugouId?.trim()
    return when {
        external != null && kugouRecordPattern.matches(external) -> external.lowercase(Locale.ROOT)
        external != null && kugouHashPattern.matches(external) -> external.lowercase(Locale.ROOT)
        albumAudioId != null -> albumAudioId.toString()
        else -> null
    }
}

internal fun serverKugouPlaybackLevel(quality: AudioQuality): String = when (quality) {
    AudioQuality.STANDARD -> "standard"
    AudioQuality.EXHIGH -> "exhigh"
    AudioQuality.LOSSLESS -> "lossless"
    else -> "auto"
}

internal fun serverYtmusicPlaybackLevel(quality: AudioQuality): String = when (quality) {
    AudioQuality.STANDARD -> "standard"
    AudioQuality.AUTO -> "auto"
    else -> "high"
}

class ServerAudioSources(private val api: ApiClient) {
    suspend fun catalog(session: RequestSession): List<ServerAudioSource> {
        val value = api.request("GET", "audio-sources", authenticated = true, expectedSession = session,
            projectOnly = true, callTimeoutMillis = 10_000)
        return api.decode<ServerAudioSourceCatalog>(value).supportedSources()
    }

    suspend fun resolve(source: ServerAudioSource, id: Long, quality: AudioQuality, session: RequestSession,
        refresh: Boolean, supportsDolby: Boolean, supportsDtsX: Boolean = false): SongUrlDto {
        require(source.supported() && source.supportsNetease())
        val query = buildMap {
            put("id", id.toString())
            put("level", quality.value)
            if (refresh) put("refresh", "1")
            if (quality == AudioQuality.AUTO && supportsDolby) put("supportsDolby", "1")
            if (quality == AudioQuality.AUTO && supportsDtsX) put("supportsDtsX", "1")
        }
        val value = api.request("GET", "audio-sources/${source.id}/resolve", query, authenticated = true,
            expectedSession = session, projectOnly = true)
        return api.decode(value)
    }

    suspend fun resolveQqmusic(source: ServerAudioSource, songMid: String, level: String, session: RequestSession,
        refresh: Boolean = false, supportsDtsX: Boolean = false, supportsDolby: Boolean = false,
        supports360ra: Boolean = false): SongUrlDto {
        require(source.supported() && source.supportsQqmusic())
        val cleanId = songMid.trim()
        require(qqSongMidPattern.matches(cleanId))
        val query = buildMap {
            put("platform", SERVER_PLATFORM_QQMUSIC)
            put("id", cleanId)
            put("level", level)
            if (refresh) put("refresh", "1")
            if (level == "auto" && supportsDolby) put("supportsDolby", "1")
            if (level == "auto" && supports360ra) put("supports360ra", "1")
            if (level == "auto" && supportsDtsX) put("supportsDtsX", "1")
        }
        val value = api.request("GET", "audio-sources/${source.id}/resolve", query, authenticated = true,
            expectedSession = session, projectOnly = true)
        return api.decode(value)
    }

    suspend fun resolveQqmusicMatch(source: ServerAudioSource, title: String, artist: String, durationMs: Long,
        level: String, session: RequestSession, supportsDtsX: Boolean = false, supportsDolby: Boolean = false,
        supports360ra: Boolean = false, refresh: Boolean = false): SongUrlDto {
        require(source.supported() && source.supportsQqmusic())
        val cleanTitle = title.trim().take(200)
        require(cleanTitle.isNotEmpty())
        val query = buildMap {
            put("platform", SERVER_PLATFORM_QQMUSIC)
            put("title", cleanTitle)
            artist.trim().take(200).takeIf(String::isNotEmpty)?.let { put("artist", it) }
            if (durationMs > 0L) put("durationMs", durationMs.toString())
            put("level", level)
            if (refresh) put("refresh", "1")
            if (level == "auto" && supportsDolby) put("supportsDolby", "1")
            if (level == "auto" && supports360ra) put("supports360ra", "1")
            if (level == "auto" && supportsDtsX) put("supportsDtsX", "1")
        }
        val value = api.request("GET", "audio-sources/${source.id}/resolve", query, authenticated = true,
            expectedSession = session, projectOnly = true)
        return api.decode(value)
    }

    suspend fun resolveKugou(source: ServerAudioSource, kugouId: String, level: String, session: RequestSession,
        refresh: Boolean = false): SongUrlDto {
        require(source.supported() && source.supportsKugou())
        val normalizedId = kugouId.trim().lowercase(Locale.ROOT)
        require(
            kugouRecordPattern.matches(normalizedId) ||
                kugouHashPattern.matches(normalizedId) ||
                kugouAlbumAudioIdPattern.matches(normalizedId),
        )
        val query = buildMap {
            put("platform", SERVER_PLATFORM_KUGOU)
            put("id", normalizedId)
            put("level", level)
            if (refresh) put("refresh", "1")
        }
        val value = api.request("GET", "audio-sources/${source.id}/resolve", query, authenticated = true,
            expectedSession = session, projectOnly = true)
        return api.decode(value)
    }

    suspend fun resolveYtmusic(source: ServerAudioSource, videoId: String, level: String, session: RequestSession,
        format: String = "auto"): SongUrlDto {
        require(source.supported() && source.supportsYtmusic())
        val cleanId = videoId.trim()
        require(ytmusicVideoIdPattern.matches(cleanId))
        val query = buildMap {
            put("platform", SERVER_PLATFORM_YTMUSIC)
            put("id", cleanId)
            put("level", level)
            if (format.isNotBlank() && format != "auto") put("format", format)
        }
        val value = api.request("GET", "audio-sources/${source.id}/resolve", query, authenticated = true,
            expectedSession = session, projectOnly = true)
        return api.decode(value)
    }

    suspend fun resolveYtmusicMatch(source: ServerAudioSource, title: String, artist: String, durationMs: Long,
        level: String, session: RequestSession, format: String = "auto"): SongUrlDto {
        require(source.supported() && source.supportsYtmusic())
        val cleanTitle = title.trim().take(200)
        require(cleanTitle.isNotEmpty())
        val query = buildMap {
            put("platform", SERVER_PLATFORM_YTMUSIC)
            put("title", cleanTitle)
            artist.trim().take(200).takeIf(String::isNotEmpty)?.let { put("artist", it) }
            if (durationMs > 0L) put("durationMs", durationMs.toString())
            put("level", level)
            if (format.isNotBlank() && format != "auto") put("format", format)
        }
        val value = api.request("GET", "audio-sources/${source.id}/resolve", query, authenticated = true,
            expectedSession = session, projectOnly = true)
        return api.decode(value)
    }
}
