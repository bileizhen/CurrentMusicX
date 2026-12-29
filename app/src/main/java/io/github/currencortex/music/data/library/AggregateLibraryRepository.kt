package io.github.currencortex.music.data.library

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.bilibili.BilibiliRepository
import io.github.currencortex.music.data.qishui.QishuiParsing
import io.github.currencortex.music.data.qqmusic.QqMusicParsing
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale

internal val AGGREGATE_PROVIDER_ORDER = listOf("netease", "kugou", "qqmusic", "qishui", "bilibili")

internal fun aggregateProviderLabel(provider: String): String = when (provider) {
    "netease" -> "网易云音乐"
    "kugou" -> "酷狗概念版"
    "qqmusic" -> "QQ 音乐"
    "qishui" -> "汽水音乐"
    "bilibili" -> "哔哩哔哩"
    else -> provider
}

@Serializable
data class AggregatePlaylistResource(
    val id: String = "",
    val kind: String = "playlist",
    val source: String = "aggregate",
    val name: String = "流声聚合歌单",
    val description: String = "",
    val artwork: String = "",
    val trackCount: Int = 0,
    val version: Int = 1,
    val shared: Boolean = false,
    val editable: Boolean = true,
    val liked: Boolean = false,
    val isFavorites: Boolean = false,
    val deletable: Boolean = true,
)

@Serializable
data class AggregateTrackDto(
    val provider: String = "",
    val id: String = "",
    val kind: String = "song",
    val name: String = "",
    val artists: String = "",
    val album: String = "",
    val artwork: String = "",
    val durationMs: Long = 0L,
    val videoId: String = "",
    val qq_id: String = "",
    val origin: String = "server",
    val directOnly: Boolean = false,
    val playbackMode: String = "engine",
    val meta: JsonObject? = null,
) {
    fun toDomain(): Song? = aggregateTrackToSong(this)
}

@Serializable
data class AggregateFavoritesPageDto(
    val resource: AggregatePlaylistResource = AggregatePlaylistResource(),
    val items: List<AggregateTrackDto> = emptyList(),
    val tracks: List<AggregateTrackDto> = emptyList(),
    val providerCounts: Map<String, Int> = emptyMap(),
    val enginePlatforms: List<String> = emptyList(),
    val nextOffset: Int? = null,
)

@Serializable
data class AggregatePlaylistListDto(
    val items: List<AggregatePlaylistResource> = emptyList(),
    val nextOffset: Int? = null,
)

@Serializable
data class AggregateSyncResult(
    val resource: AggregatePlaylistResource = AggregatePlaylistResource(),
    val added: Int = 0,
    val total: Int = 0,
    val providerCounts: Map<String, Int> = emptyMap(),
    val enginePlatforms: List<String> = emptyList(),
)

data class AggregateFavoritesPage(
    val resource: AggregatePlaylistResource,
    val songs: List<Song>,
    val providerCounts: Map<String, Int>,
    val enginePlatforms: List<String>,
    val nextOffset: Int?,
)

private fun JsonObject?.str(key: String): String =
    this?.get(key)?.jsonPrimitive?.takeIf { it.isString }?.content?.trim()
        ?: this?.get(key)?.jsonPrimitive?.content?.trim().orEmpty()

private fun JsonObject?.longVal(key: String): Long =
    this?.get(key)?.jsonPrimitive?.longOrNull
        ?: this?.get(key)?.jsonPrimitive?.content?.toLongOrNull()
        ?: 0L

private fun JsonObject?.strList(key: String): List<String> =
    (this?.get(key) as? JsonArray)?.mapNotNull { el ->
        (el as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty)
    }.orEmpty()

private fun secureArtwork(url: String): String =
    if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

private val kugouHashRegex = Regex("^[a-fA-F0-9]{32}$")
private val kugouFullRegex = Regex("^[a-fA-F0-9]{32}-[1-9][0-9]{0,14}$")
private val biliIdRegex = Regex("^(BV[0-9A-Za-z]{10})(?::([1-9][0-9]{0,17}))?$")

internal fun aggregateTrackToSong(dto: AggregateTrackDto): Song? {
    val provider = dto.provider.trim().lowercase(Locale.ROOT)
    val ident = dto.id.trim()
    if (ident.isEmpty()) return null
    val cover = secureArtwork(dto.artwork)
    val directOnly = dto.directOnly || dto.playbackMode == "direct"
    val meta = dto.meta
    return when (provider) {
        "netease" -> {
            val ncmId = ident.toLongOrNull()?.takeIf { it > 0L } ?: return null
            val mv = dto.videoId.toLongOrNull() ?: 0L
            Song(
                id = ncmId,
                name = dto.name.ifBlank { "网易云歌曲" },
                artists = dto.artists,
                album = dto.album,
                cover = cover,
                durationMs = dto.durationMs.coerceAtLeast(0L),
                mv = mv,
                musicSource = MusicSource.NETEASE,
                externalIds = SongExternalIds(neteaseId = ident),
                directPlaybackOnly = directOnly,
            )
        }
        "kugou" -> {
            val norm = ident.lowercase(Locale.ROOT)
            val hash: String
            val albumAudioId: Long
            when {
                kugouFullRegex.matches(norm) -> {
                    hash = norm.substringBefore('-')
                    albumAudioId = norm.substringAfter('-').toLongOrNull() ?: 0L
                }
                kugouHashRegex.matches(norm) -> {
                    hash = norm
                    albumAudioId = meta.longVal("albumAudioId")
                }
                else -> return null
            }
            val audioId = meta.longVal("audioId")
            val albumId = meta.str("kugouAlbumId").ifBlank { meta.str("albumId") }
            val localId = albumAudioId.takeIf { it > 0L }
                ?: audioId.takeIf { it > 0L }
                ?: hash.take(15).toLongOrNull(16)
                ?: return null
            Song(
                id = localId,
                name = dto.name.ifBlank { "酷狗歌曲" },
                artists = dto.artists,
                album = dto.album,
                cover = cover,
                durationMs = dto.durationMs.coerceAtLeast(0L),
                musicSource = MusicSource.KUGOU,
                externalIds = SongExternalIds(kugouId = norm),
                kugou = KugouTrackRef(
                    hash = hash,
                    albumId = albumId,
                    albumAudioId = albumAudioId,
                    audioId = audioId,
                    fileId = meta.longVal("fileId").toInt(),
                ),
                directPlaybackOnly = directOnly,
            )
        }
        "qqmusic" -> {
            val numericId = dto.qq_id.toLongOrNull() ?: meta.longVal("qq_id")
            val localId = QqMusicParsing.localId(ident)
            Song(
                id = localId,
                name = dto.name.ifBlank { "QQ 音乐歌曲" },
                artists = dto.artists,
                album = dto.album,
                cover = cover,
                durationMs = dto.durationMs.coerceAtLeast(0L),
                musicSource = MusicSource.QQ_MUSIC,
                externalIds = SongExternalIds(qqMusicId = ident),
                qqMusic = QqMusicTrackRef(
                    mid = ident,
                    songId = numericId,
                    albumMid = meta.str("albumMid"),
                    singerMids = meta.strList("singerMids"),
                    mediaMid = meta.str("mediaMid"),
                    mvVid = meta.str("mvVid").ifBlank { dto.videoId },
                ),
                directPlaybackOnly = directOnly,
            )
        }
        "qishui" -> {
            if (!ident.matches(Regex("[0-9]{1,30}"))) return null
            val artistIds = meta.strList("artistIds")
            Song(
                id = QishuiParsing.localId(ident),
                name = dto.name.ifBlank { "汽水音乐" },
                artists = dto.artists,
                album = dto.album,
                cover = cover,
                durationMs = dto.durationMs.coerceAtLeast(0L),
                musicSource = MusicSource.QISHUI,
                externalIds = SongExternalIds(qishuiId = ident),
                qishui = QishuiTrackRef(
                    id = ident,
                    previewClipStartMs = meta.longVal("previewClipStartMs"),
                    artistIds = artistIds,
                    albumId = meta.str("albumId"),
                ),
                directPlaybackOnly = directOnly,
            )
        }
        "bilibili" -> {
            val match = biliIdRegex.matchEntire(ident) ?: return null
            val bvid = match.groupValues[1]
            val cid = match.groupValues[2].ifBlank { meta.str("cid") }.ifBlank { null }
            val localId = BilibiliRepository.stableId(bvid)
            Song(
                id = localId,
                name = dto.name.ifBlank { bvid },
                artists = dto.artists,
                album = dto.album,
                cover = cover,
                durationMs = dto.durationMs.coerceAtLeast(0L),
                musicSource = MusicSource.BILIBILI,
                externalIds = SongExternalIds(bilibiliBvid = bvid, bilibiliCid = cid),
                directPlaybackOnly = directOnly,
            )
        }
        else -> null
    }
}

internal fun normalizeAggregateFavoriteSong(song: Song): Song =
    if (song.musicSource == MusicSource.BILIBILI && song.externalIds.bilibiliCid != null) {
        song.copy(externalIds = song.externalIds.copy(bilibiliCid = null))
    } else {
        song
    }

internal fun toAggregateTrackJson(song: Song): JsonObject? {
    val provider = song.musicSource.aggregateProviderKey ?: return null
    val id = when (song.musicSource) {
        MusicSource.NETEASE -> {
            val raw = song.externalIds.neteaseId?.trim()?.takeIf { it.matches(Regex("[1-9][0-9]{0,18}")) }
                ?: song.id.takeIf { it > 0L }?.toString()
                ?: return null
            raw
        }
        MusicSource.KUGOU -> {
            val hash = song.kugou?.hash?.trim()?.lowercase(Locale.ROOT)?.takeIf(kugouHashRegex::matches)
            val aaId = song.kugou?.albumAudioId?.takeIf { it > 0L }
            val ext = song.externalIds.kugouId?.trim()?.lowercase(Locale.ROOT)
            when {
                hash != null && aaId != null -> "$hash-$aaId"
                ext != null && (kugouFullRegex.matches(ext) || kugouHashRegex.matches(ext)) -> ext
                hash != null -> hash
                else -> return null
            }
        }
        MusicSource.QQ_MUSIC -> {
            song.qqMusic?.mid?.trim()?.takeIf(String::isNotBlank)
                ?: song.externalIds.qqMusicId?.trim()?.takeIf(String::isNotBlank)
                ?: return null
        }
        MusicSource.QISHUI -> {
            song.qishui?.id?.trim()?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
                ?: song.externalIds.qishuiId?.trim()?.takeIf { it.matches(Regex("[0-9]{1,30}")) }
                ?: return null
        }
        MusicSource.BILIBILI -> {
            val bvid = song.externalIds.bilibiliBvid?.trim()?.takeIf { it.matches(Regex("BV[0-9A-Za-z]{10}")) }
                ?: return null
            val cid = song.externalIds.bilibiliCid?.trim()?.takeIf { it.matches(Regex("[1-9][0-9]{0,17}")) }
            if (cid != null) "$bvid:$cid" else bvid
        }
        else -> return null
    }
    val meta = buildJsonObject {
        when (song.musicSource) {
            MusicSource.KUGOU -> song.kugou?.let { ref ->
                if (ref.hash.isNotBlank()) put("hash", ref.hash.lowercase(Locale.ROOT))
                if (ref.albumAudioId > 0L) put("albumAudioId", ref.albumAudioId)
                if (ref.audioId > 0L) put("audioId", ref.audioId)
                if (ref.albumId.isNotBlank()) put("kugouAlbumId", ref.albumId)
                if (ref.fileId > 0) put("fileId", ref.fileId)
            }
            MusicSource.QQ_MUSIC -> song.qqMusic?.let { ref ->
                if (ref.songId > 0L) put("qq_id", ref.songId.toString())
                if (ref.albumMid.isNotBlank()) put("albumMid", ref.albumMid)
                if (ref.mediaMid.isNotBlank()) put("mediaMid", ref.mediaMid)
                if (ref.mvVid.isNotBlank()) put("mvVid", ref.mvVid)
                if (ref.singerMids.isNotEmpty()) {
                    put("singerMids", buildJsonArray { ref.singerMids.forEach { add(JsonPrimitive(it)) } })
                }
            }
            MusicSource.QISHUI -> song.qishui?.let { ref ->
                if (ref.albumId.isNotBlank()) put("albumId", ref.albumId)
                if (ref.previewClipStartMs > 0L) put("previewClipStartMs", ref.previewClipStartMs)
                if (ref.artistIds.isNotEmpty()) {
                    put("artistIds", buildJsonArray { ref.artistIds.forEach { add(JsonPrimitive(it)) } })
                }
            }
            MusicSource.BILIBILI -> {
                song.externalIds.bilibiliBvid?.let { put("bvid", it) }
                song.externalIds.bilibiliCid?.let { put("cid", it) }
            }
            else -> Unit
        }
    }
    return buildJsonObject {
        put("provider", provider)
        put("id", id)
        put("name", song.name)
        put("artists", song.artists)
        put("album", song.album)
        put("artwork", song.cover)
        put("durationMs", song.durationMs.coerceAtLeast(0L))
        if (meta.isNotEmpty()) put("meta", meta)
    }
}

class AggregateLibraryRepository(
    private val api: ApiClient,
    private val session: () -> RequestSession,
    private val hasAccount: () -> Boolean,
) {
    val revision = MutableStateFlow(0L)

    fun invalidate() {
        revision.update { it + 1L }
    }

    internal fun captureProjectSession(): RequestSession? {
        if (!hasAccount()) return null
        val current = session()
        return if (current.token.isNullOrBlank()) null else RequestSession(current.server, current.token)
    }

    private fun requireProjectSession(): RequestSession {
        val current = session()
        if (!hasAccount() || current.token.isNullOrBlank()) {
            throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录 CurrentMusic 账号")
        }
        return current
    }

    suspend fun favorites(
        provider: String? = null,
        offset: Int = 0,
        limit: Int = 50,
    ): AggregateFavoritesPage = withContext(Dispatchers.IO) {
        val expected = requireProjectSession()
        val query = buildMap {
            put("source", "aggregate")
            put("offset", offset.coerceAtLeast(0).toString())
            put("limit", limit.coerceIn(1, 50).toString())
            provider?.takeIf(String::isNotBlank)?.let { put("provider", it) }
        }
        val raw = api.request("GET", "library/v2/favorites", query,
            authenticated = true, expectedSession = expected, projectOnly = true)
        val dto = api.decode<AggregateFavoritesPageDto>(raw)
        val rows = dto.items.ifEmpty { dto.tracks }
        AggregateFavoritesPage(
            resource = dto.resource,
            songs = rows.mapNotNull(AggregateTrackDto::toDomain),
            providerCounts = dto.providerCounts,
            enginePlatforms = dto.enginePlatforms,
            nextOffset = dto.nextOffset,
        )
    }

    suspend fun allFavorites(provider: String? = null): AggregateFavoritesPage = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        var offset: Int? = 0
        var last: AggregateFavoritesPage? = null
        while (offset != null) {
            val page = favorites(provider = provider, offset = offset, limit = 50)
            last = page
            songs += page.songs
            offset = page.nextOffset
        }
        val final = last ?: AggregateFavoritesPage(AggregatePlaylistResource(), emptyList(), emptyMap(), emptyList(), null)
        final.copy(songs = songs, nextOffset = null)
    }

    suspend fun playlists(offset: Int = 0, limit: Int = 50): AggregatePlaylistListDto = withContext(Dispatchers.IO) {
        val expected = requireProjectSession()
        val query = mapOf(
            "platform" to "netease",
            "source" to "aggregate",
            "offset" to offset.coerceAtLeast(0).toString(),
            "limit" to limit.coerceIn(1, 50).toString(),
        )
        val raw = api.request("GET", "library/v2/playlists", query,
            authenticated = true, expectedSession = expected, projectOnly = true)
        api.decode(raw)
    }

    suspend fun playlistDetail(
        aggregateId: String,
        provider: String? = null,
    ): AggregateFavoritesPage = withContext(Dispatchers.IO) {
        val expected = requireProjectSession()
        val ref = if (aggregateId.startsWith("aggregate:")) aggregateId else "aggregate:$aggregateId"
        val songs = mutableListOf<Song>()
        var offset: Int? = 0
        var last: AggregateFavoritesPageDto? = null
        while (offset != null) {
            val query = buildMap {
                put("offset", offset.toString())
                put("limit", "50")
                provider?.takeIf(String::isNotBlank)?.let { put("provider", it) }
            }
            val raw = api.request("GET", "library/v2/playlists/$ref", query,
                authenticated = true, expectedSession = expected, projectOnly = true)
            val dto = api.decode<AggregateFavoritesPageDto>(raw)
            last = dto
            songs += dto.tracks.ifEmpty { dto.items }.mapNotNull(AggregateTrackDto::toDomain)
            offset = dto.nextOffset
        }
        val final = last ?: AggregateFavoritesPageDto()
        AggregateFavoritesPage(
            resource = final.resource,
            songs = songs,
            providerCounts = final.providerCounts,
            enginePlatforms = final.enginePlatforms,
            nextOffset = null,
        )
    }

    suspend fun setFavorite(
        song: Song,
        selected: Boolean,
        origin: String = "direct",
        expectedSession: RequestSession? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val expected = expectedSession ?: captureProjectSession() ?: return@withContext false
        if (expected.token.isNullOrBlank()) return@withContext false
        if (captureProjectSession() != expected) return@withContext false
        val trackJson = toAggregateTrackJson(song) ?: return@withContext false
        val body = buildJsonObject {
            put("track", trackJson)
            put("selected", selected)
            put("origin", origin)
        }
        api.request("PUT", "library/v2/favorites", mapOf("source" to "aggregate"),
            body = body, authenticated = true, expectedSession = expected, projectOnly = true)
        invalidate()
        true
    }

    suspend fun syncPlatformFavorites(
        provider: String,
        songs: List<Song>,
        origin: String = "direct",
    ): AggregateSyncResult = withContext(Dispatchers.IO) {
        val expected = requireProjectSession()
        val payloads = songs.mapNotNull { song ->
            toAggregateTrackJson(song)?.takeIf { it["provider"]?.jsonPrimitive?.content == provider }
        }
        if (payloads.isEmpty()) {
            return@withContext AggregateSyncResult()
        }
        var added = 0
        var lastResult = AggregateSyncResult()
        payloads.chunked(BATCH_SIZE).forEach { chunk ->
            val body = buildJsonObject {
                put("provider", provider)
                put("origin", origin)
                put("mode", "merge")
                put("tracks", JsonArray(chunk))
            }
            val raw = api.request("POST", "library/v2/favorites/sync",
                body = body, authenticated = true, expectedSession = expected, projectOnly = true)
            val result = api.decode<AggregateSyncResult>(raw)
            added += result.added
            lastResult = result
        }
        if (added > 0) invalidate()
        lastResult.copy(added = added)
    }

    companion object {
        const val BATCH_SIZE = 200
    }
}
