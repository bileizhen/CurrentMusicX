package io.github.currencortex.music.data.library

import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.profile.ListeningStatusPayload
import io.github.currencortex.music.data.profile.ListeningStatusStateDto
import io.github.currencortex.music.data.profile.ListeningStatusUpdateDto
import io.github.currencortex.music.data.song.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

/** Server data is authoritative. Like toggles are serialized and rollback on failure. */
class LibraryRepository(private val api: ApiClient, private val accountId: () -> Long,
    private val session: () -> RequestSession) {
    val statuses = MutableStateFlow<Map<Long, SongStatus>>(emptyMap())
    val revision = MutableStateFlow(0L)
    @Volatile
    var onLikeChanged: () -> Unit = {}
    private val mutationMutex = Mutex()
    private val reads = SessionReadCache(session, { revision.value })
    val hasCurrentMusicAccount get() = accountId() > 0 && session().token != null
    fun clearReads() = reads.clear()
    fun invalidate() { reads.clear(); revision.update { it + 1 } }
    fun clearSession() { reads.clear(); statuses.value = emptyMap(); revision.update { it + 1 } }
    private suspend inline fun <reified T> read(
        path: String,
        expected: RequestSession,
        query: Map<String, String> = emptyMap(),
        retryConnection: Boolean = true,
        callTimeoutMillis: Long? = null,
    ): T = api.decode(api.request("GET", path, query, authenticated = true, expectedSession = expected,
        retryConnection = retryConnection, callTimeoutMillis = callTimeoutMillis))
    private suspend fun <T : Any> backgroundRead(key: String, fresh: Boolean = false, load: suspend (RequestSession) -> T): T =
        withContext(Dispatchers.Default) { reads.read(key, fresh, load) }
    internal fun cachedDaily() = reads.peek("daily") as? Daily
    internal fun cachedPlaylist(id: Long) = reads.peek("playlist/$id") as? Playlist
    suspend fun daily(fresh: Boolean = false): Daily = backgroundRead("daily", fresh) { expected ->
        val native = api.netease
        val d = if (native != null && (api.nativeMediaEnabled || api.hasLocalNeteaseLogin || expected.token == null)) {
            api.decode<DailyDto>(native.daily(expected.neteaseRevision))
        } else if (native != null) {
            try {
                read<DailyDto>("daily", expected, retryConnection = false, callTimeoutMillis = 6_000L)
            } catch (error: ApiException) {
                if (error.kind in setOf(ErrorKind.Unauthorized, ErrorKind.NeteaseSessionChanged) || expected != session()) throw error
                api.decode<DailyDto>(native.daily(expected.neteaseRevision))
            } catch (_: IOException) {
                if (expected != session()) throw ApiException(ErrorKind.Unauthorized)
                api.decode<DailyDto>(native.daily(expected.neteaseRevision))
            }
        } else read<DailyDto>("daily", expected)
        val daily = d.daily.map(SongDto::toDomain)
        val recommended = d.forYou.map(SongDto::toDomain).distinctBy { it.id }
        // Preserve FM/server order; fill a short batch from the already loaded daily list.
        // This also covers legacy servers that only provide three forYou songs.
        val forYou = if (recommended.size >= 12) recommended else
            (recommended + daily).distinctBy { it.id }.take(12)
        Daily(daily, forYou, d.artists)
    }
    suspend fun recent(fresh: Boolean = false): List<Song> = backgroundRead("recent", fresh) { expected ->
        // Project play reports are already uploaded separately from NetEase scrobbles.
        // A project login reads cross-device history when reachable, and falls back to NetEase if the server is down.
        val native = api.netease
        val list = if (expected.token != null && !api.nativeMediaEnabled) {
            if (native != null) {
                try {
                    read<SongListDto>("plays/recent", expected, mapOf("limit" to "50"), retryConnection = false, callTimeoutMillis = 6_000L)
                } catch (error: ApiException) {
                    if (error.kind in setOf(ErrorKind.Unauthorized, ErrorKind.NeteaseSessionChanged) || expected != session()) throw error
                    api.decode<SongListDto>(native.recent(expectedRevision = expected.neteaseRevision))
                } catch (_: IOException) {
                    if (expected != session()) throw ApiException(ErrorKind.Unauthorized)
                    api.decode<SongListDto>(native.recent(expectedRevision = expected.neteaseRevision))
                }
            } else read<SongListDto>("plays/recent", expected, mapOf("limit" to "50"))
        } else native?.let { api.decode<SongListDto>(it.recent(expectedRevision = expected.neteaseRevision)) }
            ?: read<SongListDto>("plays/recent", expected, mapOf("limit" to "50"))
        list.songs.map(SongDto::toDomain)
    }
    suspend fun likedSongs(fresh: Boolean = false): List<Song> = backgroundRead("likes", fresh) { read<SongListDto>("likes/mine", it).songs.map(SongDto::toDomain) }
    suspend fun playlists(): List<Playlist> = backgroundRead("playlists") {
        read<PlaylistsDto>("playlists", it, retryConnection = api.netease == null,
            callTimeoutMillis = if (api.netease != null) 8_000L else null).playlists.map(PlaylistDto::domain)
    }
    suspend fun playlist(id: Long, fresh: Boolean = false): Playlist = backgroundRead("playlist/$id", fresh) { read<PlaylistDto>("playlists/$id", it).domain() }
    suspend fun refreshStatus(ids: List<Long>) {
        if (accountId() == 0L) return
        val expected = session()
        ids.filter { it > 0 }.distinct().chunked(100).forEach { chunk ->
            if (expected != session()) return
            val d = api.get<SongStatusDto>("songs/status", mapOf("ids" to chunk.joinToString(",")), true)
            if (expected == session()) statuses.update { old -> old + chunk.associateWith { id ->
                old[id]?.takeIf { it.pending } ?: SongStatus(id in d.liked, id in d.faved)
            } }
        }
    }
    suspend fun toggleLike(song: Song): AppResult<Unit> = changeLike(song, null)
    suspend fun setLiked(song: Song, liked: Boolean, expectedSession: RequestSession? = null): AppResult<Unit> =
        changeLike(song, liked, expectedSession)
    private suspend fun changeLike(song: Song, desired: Boolean?, expectedSession: RequestSession? = null): AppResult<Unit> = mutationMutex.withLock {
        if (song.musicSource == MusicSource.QQ_MUSIC) return@withLock AppResult.Failure(ErrorKind.NotFound,
            message = "请在 QQ 音乐的我喜欢中管理这首歌")
        if (song.musicSource == MusicSource.KUGOU) return@withLock AppResult.Failure(ErrorKind.NotFound,
            message = "请在酷狗音乐的我喜欢中管理这首歌")
        if (accountId() == 0L) return@withLock AppResult.Failure(ErrorKind.Unauthorized)
        val expected = session()
        if (expectedSession != null && expectedSession != expected) return@withLock AppResult.Failure(ErrorKind.Unauthorized)
        // Read before toggling: a default false must not invert an existing server true.
        val loaded = appResult { refreshStatus(listOf(song.id)) }
        if (loaded is AppResult.Failure) return@withLock loaded
        if (expected != session()) return@withLock AppResult.Failure(ErrorKind.Unauthorized)
        val before = statuses.value[song.id] ?: SongStatus()
        if (desired != null && before.liked == desired) return@withLock AppResult.Success(Unit)
        statuses.update { it + (song.id to before.copy(liked = !before.liked, pending = true)) }
        val result = try { appResult {
            api.request("POST", "likes/${song.id}", body = metadata(song), authenticated = true, expectedSession = expected)
        } } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (expected == session()) statuses.update { it + (song.id to before) }
            throw cancelled
        }
        if (expected == session()) {
            statuses.update { it + (song.id to if (result is AppResult.Success) (it[song.id] ?: before).copy(
                liked = (result.value as? JsonObject)?.get("on")?.jsonPrimitive?.booleanOrNull ?: !before.liked, pending = false) else before) }
            if (result is AppResult.Success) {
                revision.update { it + 1 }
                onLikeChanged()
            }
        }
        when (result) { is AppResult.Success -> AppResult.Success(Unit); is AppResult.Failure -> result }
    }
    suspend fun create(name: String, description: String) {
        require(name.trim().isNotEmpty())
        val expected = session()
        api.request("POST", "playlists", body = buildJsonObject { put("name", name.trim()); put("description", description) }, authenticated = true, expectedSession = expected)
        revision.update { it + 1 }
    }
    private suspend fun editable(id: Long, expected: RequestSession) {
        if (expected != session() || !playlist(id, fresh = true).editable(accountId()) || expected != session()) throw ApiException(ErrorKind.Forbidden)
    }
    suspend fun rename(id: Long, name: String) {
        require(name.trim().isNotEmpty()); val expected = session(); editable(id, expected)
        api.request("PUT", "playlists/$id", body = buildJsonObject { put("name", name.trim()) }, authenticated = true, expectedSession = expected)
        revision.update { it + 1 }
    }
    suspend fun delete(id: Long) {
        val expected = session(); editable(id, expected); api.request("DELETE", "playlists/$id", authenticated = true, expectedSession = expected); revision.update { it + 1 }
    }
    suspend fun add(id: Long, songs: List<Song>) {
        if (songs.isEmpty()) return
        require(songs.none { it.musicSource == MusicSource.QQ_MUSIC }) { "QQ 音乐歌曲只能加入 QQ 歌单" }
        require(songs.none { it.musicSource == MusicSource.KUGOU }) { "酷狗音乐歌曲只能加入酷狗歌单" }
        val expected = session(); editable(id, expected)
        try {
            songs.distinctBy { it.id to it.musicSource }.chunked(TRACK_BATCH_SIZE).forEach { chunk ->
                currentCoroutineContext().ensureActive()
                if (expected != session()) throw ApiException(ErrorKind.Unauthorized)
                api.request("POST", "playlists/$id/tracks", body = buildJsonObject { put("songs", JsonArray(chunk.map(::metadata))) }, authenticated = true, expectedSession = expected)
            }
        } finally {
            revision.update { it + 1 }
        }
    }
    suspend fun remove(id: Long, song: Song) = removeAll(id, listOf(song))
    suspend fun removeAll(id: Long, songs: List<Song>) {
        if (songs.isEmpty()) return
        val expected = session(); editable(id, expected)
        try {
            songs.distinctBy { it.id to it.musicSource }.chunked(TRACK_BATCH_SIZE).forEach { chunk ->
                currentCoroutineContext().ensureActive()
                if (expected != session()) throw ApiException(ErrorKind.Unauthorized)
                api.request("DELETE", "playlists/$id/tracks", body = buildJsonObject { put("songs", JsonArray(chunk.map(::metadata))) }, authenticated = true, expectedSession = expected)
            }
        } finally {
            revision.update { it + 1 }
        }
    }
    suspend fun recordPlay(song: Song, expected: RequestSession = session()) {
        // CurrentMusic statistics must also be updated when the music library uses native Netease.
        if (accountId() != 0L && !song.video && song.musicSource == MusicSource.NETEASE) {
            val body = JsonObject(metadata(song) + ("platform" to JsonPrimitive("x")))
            api.request("POST", "plays/${song.id}", body = body, authenticated = true, expectedSession = expected)
            revision.update { it + 1 }
        }
    }
    suspend fun listen(song: Song, milliseconds: Long, expected: RequestSession = session()) {
        if (accountId() != 0L && !song.video && song.musicSource == MusicSource.NETEASE && milliseconds > 0) api.request("POST", "plays/${song.id}",
            body = buildJsonObject { put("ms", milliseconds); put("platform", "x") },
            authenticated = true, expectedSession = expected)
    }
    suspend fun listeningStatus(expected: RequestSession = session()): ListeningStatusStateDto =
        api.decode(api.request("GET", "plays/listening", authenticated = true, expectedSession = expected, projectOnly = true))
    suspend fun updateListeningStatus(payload: ListeningStatusPayload,
        expected: RequestSession = session()): ListeningStatusUpdateDto =
        api.decode(api.request("PUT", "plays/listening", body = payload.toJson(), authenticated = true,
            expectedSession = expected, retryConnection = false, projectOnly = true))
    suspend fun clearListeningStatus(expected: RequestSession = session()) {
        api.request("DELETE", "plays/listening", authenticated = true, expectedSession = expected,
            retryConnection = false, projectOnly = true)
    }
    suspend fun artist(id: Long, offset: Int = 0): Artist {
        val d = api.get<ArtistDto>("ncm/artist", mapOf("id" to "$id", "offset" to "$offset", "limit" to "100"))
        return Artist(id, d.name, d.pic.replace("http:", "https:"), d.alias, d.songs.map(SongDto::toDomain), d.more,
            d.albums.map(AlbumDto::domain), d.albumTotal, d.total, d.briefDesc, d.mvTotal)
    }
    suspend fun artistMvs(id: Long, offset: Int = 0): ArtistMvsDto =
        api.get<ArtistMvsDto>("ncm/artist/mv", mapOf("id" to "$id", "offset" to "$offset", "limit" to "20"))
    suspend fun artistProfile(id: Long): ArtistProfile = api.get("ncm/artist/profile", mapOf("id" to "$id"))
    suspend fun artistFans(id: Long): ArtistFans = api.get("ncm/artist/fans", mapOf("id" to "$id"))
    suspend fun artistOverview(id: Long): ArtistOverview {
        val d = api.get<ArtistOverviewDto>("ncm/artist/overview", mapOf("id" to "$id"))
        return ArtistOverview(d.songs.map(SongDto::toDomain).filter { it.id > 0 }.distinctBy { it.id },
            d.albums.map(AlbumDto::domain).filter { it.id > 0 }.distinctBy { it.id },
            d.artists.filter { it.id > 0 && it.id != id }.distinctBy { it.id }
                .map { CatalogEntry(it.id, it.name, it.pic.replace("http:", "https:"), it.alias) },
            d.awardTitle, d.awardCount, d.awardImages)
    }
    suspend fun artistBiography(id: Long, fresh: Boolean = false): ArtistBiography = backgroundRead("artist-bio/$id", fresh) {
        api.get<ArtistBiography>("ncm/artist/desc", mapOf("id" to "$id")).also {
            if (it.code != 200) throw ApiException(if (it.code == 404) ErrorKind.NotFound else ErrorKind.Server, it.code)
        }
    }
    suspend fun artistAlbums(id: Long, offset: Int, order: String = "time"): Pair<List<Album>, Boolean> {
        require(order in setOf("time", "hot"))
        val d = api.get<ArtistAlbumsDto>("ncm/artist/albums", mapOf("id" to "$id", "offset" to "$offset", "limit" to "30", "order" to order))
        return d.albums.map(AlbumDto::domain) to d.more
    }
    suspend fun album(id: Long) = api.get<AlbumDto>("ncm/album", mapOf("id" to "$id")).domain().let { album ->
        album.copy(id = id, songs = album.songs.map { it.copy(albumId = id) })
    }
    suspend fun catalog(query: String, albums: Boolean, offset: Int = 0): CatalogPage {
        val d = api.get<CatalogSearchDto>("ncm/search", mapOf("keywords" to query, "type" to if (albums) "album" else "artist", "limit" to "30", "offset" to "$offset"))
        return if (albums) CatalogPage(d.albums.map { CatalogEntry(it.id, it.name, it.pic.replace("http:", "https:"), it.artist) }, d.hasMore.album, d.totals.album)
        else CatalogPage(d.artists.map { CatalogEntry(it.id, it.name, it.pic.replace("http:", "https:"), it.alias) }, d.hasMore.artist, d.totals.artist)
    }
    suspend fun searchPlaylists(query: String, offset: Int = 0): CatalogPage {
        val d = api.get<CatalogSearchDto>("ncm/search", mapOf("keywords" to query, "type" to "playlist", "limit" to "30", "offset" to "$offset"))
        return CatalogPage(d.playlists.map { playlist ->
            CatalogEntry(playlist.id, playlist.name, playlist.pic.replace("http:", "https:"),
                listOfNotNull(playlist.trackCount.takeIf { it > 0 }?.let { "$it 首" },
                    playlist.creator.takeIf(String::isNotBlank)?.let { "创建者：$it" }).joinToString(" · "))
        }, d.hasMore.playlist, d.totals.playlist)
    }
    suspend fun mv(id: Long) = api.get<MvDetailDto>("ncm/mv/detail", mapOf("mvid" to "$id")).data
    suspend fun mvSource(id: Long, resolution: Int = 1080): String {
        require(resolution in listOf(240, 480, 720, 1080))
        val expected = session()
        val requestSession = if (api.netease != null) RequestSession(expected.server, null, expected.neteaseRevision) else expected
        val url = api.decode<MvUrlDto>(api.request(
            "GET", "ncm/mv/url", mapOf("id" to "$id", "r" to "$resolution"),
            authenticated = api.netease == null, expectedSession = requestSession,
        )).data.url
        return url?.toHttpUrlOrNull()?.toString() ?: throw ApiException(ErrorKind.NotFound)
    }
    companion object {
        internal const val TRACK_BATCH_SIZE = 100
        fun metadata(song: Song) = buildJsonObject {
            put("ncm_id", song.id); put("name", song.name); put("artists", song.artists)
            put("album", song.album); put("pic", song.cover); put("duration", song.durationMs); put("mv", song.mv)
            put("artist_ids", JsonArray(song.artistIds.map(::JsonPrimitive)))
        }
    }
}
