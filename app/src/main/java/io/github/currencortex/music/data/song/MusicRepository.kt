package io.github.currencortex.music.data.song

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioSourceAccess
import io.github.currencortex.music.data.settings.LyricsSource
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

class MusicRepository(private val api: ApiClient,
    private val audioAccess: () -> AudioSourceAccess = { AudioSourceAccess(AudioProvider.NETEASE) },
    private val navidrome: io.github.currencortex.music.data.navidrome.NavidromeRepository? = null,
    private val lx: io.github.currencortex.music.data.lx.LxSourceStore? = null,
    private val emby: io.github.currencortex.music.data.emby.EmbyRepository? = null,
    private val qqMusic: io.github.currencortex.music.data.qqmusic.QqMusicRepository? = null,
    private val kugou: io.github.currencortex.music.data.kugou.KugouMusicRepository? = null,
    private val qishui: io.github.currencortex.music.data.qishui.QishuiMusicRepository? = null,
    private val bilibili: io.github.currencortex.music.data.bilibili.BilibiliRepository? = null,
    private val serverAudioSources: ServerAudioSources = ServerAudioSources(api),
    private val clock: () -> Long = System::nanoTime) {
    @Volatile private var projectSearchBlockedServer: String? = null
    @Volatile private var projectSearchRetryAtNanos: Long = 0L
    val insights = SongInsightsRepository(api)
    suspend fun previewClip(song: Song, source: AudioSource? = null): SongPreviewClip {
        if (source?.preview == true) return SongPreviewClip(0,
            source.durationMs.takeIf { it > 0 } ?: source.expectedDurationMs.takeIf { it > 0 } ?: Long.MAX_VALUE, false)
        val id = NeteaseSongActionsRepository.songId(song)
        val segments = if (song.navidrome == null && id != null) {
            when (val response = appResult { insights.chorus(song) }) {
                is AppResult.Success -> response.value
                is AppResult.Failure -> emptyList()
            }
        } else emptyList()
        return songPreviewClip(segments, song.durationMs)
    }
    suspend fun detail(song: Song): Song = when (song.musicSource) {
        MusicSource.QQ_MUSIC -> requireNotNull(qqMusic).detail(song)
        MusicSource.KUGOU -> requireNotNull(kugou).detail(song)
        MusicSource.QISHUI -> requireNotNull(qishui).detail(song)
        MusicSource.BILIBILI -> requireNotNull(bilibili).detail(song)
        MusicSource.EMBY -> requireNotNull(emby).detail(song)
        MusicSource.LOCAL -> song
        MusicSource.NAVIDROME -> requireNotNull(navidrome).detail(song)
        else -> if (song.neteaseCloud) song else detail(song.id)
    }
    suspend fun lyricsDocument(song: Song) = if (song.musicSource == MusicSource.KUGOU) appResult {
        requireNotNull(kugou).lyrics(song)
    } else if (song.musicSource == MusicSource.QQ_MUSIC) appResult {
        requireNotNull(qqMusic).lyrics(song)
    } else if (song.musicSource == MusicSource.QISHUI) appResult {
        requireNotNull(qishui).lyrics(song)
    } else if (song.musicSource == MusicSource.BILIBILI) appResult {
        val preferCjk = song.name.any { it in '\u3400'..'\u9fff' }
        val lrc = requireNotNull(bilibili).lyrics(song, preferCjk).orEmpty()
        if (lrc.isBlank()) io.github.currencortex.music.feature.lyrics.model.LyricsDocument()
        else io.github.currencortex.music.feature.lyrics.parser.LyricsParser.lrc(lrc)
    } else if (song.musicSource == MusicSource.EMBY) appResult {
        io.github.currencortex.music.feature.lyrics.model.LyricsDocument(metadata = io.github.currencortex.music.feature.lyrics.model.LyricsMetadata(source = "Emby"))
    } else if (song.musicSource == MusicSource.NAVIDROME) appResult { requireNotNull(navidrome).lyrics(song) } else lyricsDocument(song.id)
    suspend fun source(song: Song, quality: AudioQuality, session: RequestSession? = null, refresh: Boolean = false,
        supportsDolby: Boolean = false, supportsVivid: Boolean = false, forDownload: Boolean = false,
        supportsDtsX: Boolean = false, supports360ra: Boolean = false): AudioSource {
        if (song.musicSource == MusicSource.QQ_MUSIC) {
            val access = audioAccess()
            val serverSource = access.serverSource
            return when {
                access.provider == AudioProvider.LX -> lxSource(song, quality, access)
                access.provider == AudioProvider.SERVER && serverSource != null &&
                    (serverSource.supportsQqmusic() || serverSource.supportsYtmusic()) ->
                    serverQqSource(song, quality, session, access, refresh, forDownload, supportsDtsX, supportsDolby, supports360ra)
                else -> requireNotNull(qqMusic).source(song, quality,
                    supportsDolby = supportsDolby, supportsDtsX = supportsDtsX, supports360ra = supports360ra)
            }
        }
        if (song.musicSource == MusicSource.KUGOU) {
            val access = audioAccess()
            val serverSource = access.serverSource
            return when {
                access.provider == AudioProvider.LX -> lxSource(song, quality, access)
                access.provider == AudioProvider.SERVER && serverSource != null &&
                    (serverSource.supportsKugou() || serverSource.supportsQqmusic() || serverSource.supportsYtmusic()) ->
                    serverKugouSource(song, quality, session, access, refresh, forDownload, supportsDtsX)
                else -> requireNotNull(kugou).source(song, quality)
            }
        }
        if (song.musicSource == MusicSource.QISHUI) {
            val access = audioAccess()
            return if (access.provider == AudioProvider.LX) lxSource(song, quality, access)
                else requireNotNull(qishui).source(song, quality, refresh)
        }
        if (song.musicSource == MusicSource.BILIBILI) return requireNotNull(bilibili).source(song, quality, supportsDolby)
        if (song.musicSource == MusicSource.NAVIDROME) return requireNotNull(navidrome).source(song, quality)
        if (song.musicSource == MusicSource.EMBY) return requireNotNull(emby).source(song)
        if (song.neteaseCloud) return source(song.id, quality, session, refresh, supportsDolby,
            nativeCloud = true, supportsVivid = supportsVivid, forDownload = forDownload)
        val access = audioAccess()
        return if (access.provider == AudioProvider.LX) lxSource(song, quality, access)
        else source(song.id, quality, session, refresh, supportsDolby, supportsVivid = supportsVivid,
            fallbackSong = song, forDownload = forDownload, supportsDtsX = supportsDtsX, supports360ra = supports360ra)
    }
    private fun validateServerAudioDto(dto: SongUrlDto): SongUrlDto {
        if (dto.freeTrialInfo != null && dto.freeTrialInfo != JsonNull) {
            throw ApiException(ErrorKind.AudioUnavailable)
        }
        val url = dto.url?.toHttpUrlOrNull() ?: throw ApiException(ErrorKind.NotFound)
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw ApiException(ErrorKind.Parse)
        }
        return dto
    }
    private suspend fun serverQqSource(song: Song, quality: AudioQuality, session: RequestSession?,
        access: AudioSourceAccess, refresh: Boolean, forDownload: Boolean, supportsDtsX: Boolean = false,
        supportsDolby: Boolean = false, supports360ra: Boolean = false): AudioSource {
        val source = requireNotNull(access.serverSource)
        val owner = session ?: throw ApiException(ErrorKind.Unauthorized)
        if (owner.server != access.serverSourceOwner?.server) throw ApiException(ErrorKind.Unauthorized)
        val ytmusicFormat = if (forDownload) "m4a" else "auto"
        val dto = if (source.supportsQqmusic()) {
            val qqMid = serverQqTrackId(song)
            val level = serverQqPlaybackLevel(quality)
            try {
                if (qqMid != null) {
                    validateServerAudioDto(serverAudioSources.resolveQqmusic(source, qqMid, level, owner, refresh, supportsDtsX, supportsDolby, supports360ra))
                } else if (song.name.isNotBlank()) {
                    validateServerAudioDto(serverAudioSources.resolveQqmusicMatch(source, song.name, song.artists, song.durationMs, level, owner, supportsDtsX, supportsDolby, supports360ra, refresh = refresh))
                } else {
                    throw ApiException(ErrorKind.NotFound)
                }
            } catch (error: ApiException) {
                if (shouldFallbackToServerYtmusic(error, source, song)) {
                    tryServerYtmusicFallback(source, song, quality, owner, access, ytmusicFormat)?.let {
                        return buildServerAudioSource(it, quality, access, defaultSource = "currentmusic-engine:ytmusic")
                    }
                }
                throw error
            }
        } else if (source.supportsYtmusic()) {
            if (song.name.isBlank()) {
                throw ApiException(ErrorKind.AudioUnavailable, userMessage = "当前服务器音源需要歌曲信息才能匹配播放")
            }
            validateServerAudioDto(
                serverAudioSources.resolveYtmusicMatch(
                    source = source,
                    title = song.name,
                    artist = song.artists,
                    durationMs = song.durationMs,
                    level = serverYtmusicPlaybackLevel(quality),
                    session = owner,
                    format = ytmusicFormat,
                )
            )
        } else {
            throw ApiException(ErrorKind.AudioUnavailable, userMessage = "当前服务器音源暂不支持此平台")
        }
        val defaultSource = if (source.supportsQqmusic()) "currentmusic-engine:qqmusic" else "currentmusic-engine:ytmusic"
        return buildServerAudioSource(dto, quality, access, defaultSource = defaultSource)
    }
    private suspend fun serverKugouSource(song: Song, quality: AudioQuality, session: RequestSession?,
        access: AudioSourceAccess, refresh: Boolean, forDownload: Boolean, supportsDtsX: Boolean = false): AudioSource {
        val source = requireNotNull(access.serverSource)
        val owner = session ?: throw ApiException(ErrorKind.Unauthorized)
        if (owner.server != access.serverSourceOwner?.server) throw ApiException(ErrorKind.Unauthorized)
        val ytmusicFormat = if (forDownload) "m4a" else "auto"
        val dto = if (source.supportsKugou()) {
            val kugouId = serverKugouTrackId(song)
            val level = serverKugouPlaybackLevel(quality)
            try {
                val id = kugouId ?: throw ApiException(ErrorKind.NotFound)
                validateServerAudioDto(serverAudioSources.resolveKugou(source, id, level, owner, refresh))
            } catch (error: ApiException) {
                if (shouldFallbackToServerQq(error, source, song)) {
                    tryServerQqFallback(source, song, quality, owner, access, supportsDtsX)?.let {
                        return buildServerAudioSource(it, quality, access, defaultSource = "currentmusic-engine:qqmusic")
                    }
                }
                if (shouldFallbackToServerYtmusic(error, source, song)) {
                    tryServerYtmusicFallback(source, song, quality, owner, access, ytmusicFormat)?.let {
                        return buildServerAudioSource(it, quality, access, defaultSource = "currentmusic-engine:ytmusic")
                    }
                }
                var finalError = error
                val canEnrich = !serverKugouHasHash(song) &&
                    (song.kugou?.albumAudioId ?: 0L) > 0L &&
                    kugou != null &&
                    error.kind in setOf(ErrorKind.AudioUnavailable, ErrorKind.NeteaseAudioUnavailable, ErrorKind.NotFound, ErrorKind.Server)
                if (canEnrich) {
                    val detailed = try {
                        withTimeoutOrNull(SERVER_KUGOU_DETAIL_TIMEOUT_MS) { kugou?.detail(song) } ?: song
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        song
                    }
                    val enrichedId = serverKugouTrackId(detailed)
                    if (serverKugouHasHash(detailed) && enrichedId != null) {
                        val retried = try {
                            validateServerAudioDto(serverAudioSources.resolveKugou(source, enrichedId, level, owner, refresh))
                        } catch (retryError: ApiException) {
                            if (retryError.kind in setOf(ErrorKind.Unauthorized, ErrorKind.Forbidden, ErrorKind.AudioSourceChanged)) {
                                throw retryError
                            }
                            finalError = retryError
                            null
                        }
                        if (retried != null) return buildServerAudioSource(retried, quality, access, defaultSource = "currentmusic-engine:kugou")
                    }
                    if (song.name.isBlank() && detailed.name.isNotBlank() &&
                        shouldFallbackToServerYtmusic(finalError, source, detailed)) {
                        tryServerYtmusicFallback(source, detailed, quality, owner, access, ytmusicFormat)?.let {
                            return buildServerAudioSource(it, quality, access, defaultSource = "currentmusic-engine:ytmusic")
                        }
                    }
                }
                throw finalError
            }
        } else if (source.supportsQqmusic()) {
            if (song.name.isBlank()) {
                throw ApiException(ErrorKind.AudioUnavailable, userMessage = "当前服务器音源需要歌曲信息才能匹配播放")
            }
            try {
                validateServerAudioDto(
                    serverAudioSources.resolveQqmusicMatch(
                        source = source,
                        title = song.name,
                        artist = song.artists,
                        durationMs = song.durationMs,
                        level = serverQqPlaybackLevel(quality),
                        session = owner,
                        supportsDtsX = supportsDtsX,
                    )
                )
            } catch (error: ApiException) {
                if (shouldFallbackToServerYtmusic(error, source, song)) {
                    tryServerYtmusicFallback(source, song, quality, owner, access, ytmusicFormat)?.let {
                        return buildServerAudioSource(it, quality, access, defaultSource = "currentmusic-engine:ytmusic")
                    }
                }
                throw error
            }
        } else if (source.supportsYtmusic()) {
            if (song.name.isBlank()) {
                throw ApiException(ErrorKind.AudioUnavailable, userMessage = "当前服务器音源需要歌曲信息才能匹配播放")
            }
            validateServerAudioDto(
                serverAudioSources.resolveYtmusicMatch(
                    source = source,
                    title = song.name,
                    artist = song.artists,
                    durationMs = song.durationMs,
                    level = serverYtmusicPlaybackLevel(quality),
                    session = owner,
                    format = ytmusicFormat,
                )
            )
        } else {
            throw ApiException(ErrorKind.AudioUnavailable, userMessage = "当前服务器音源暂不支持此平台")
        }
        val defaultSource = when {
            source.supportsKugou() -> "currentmusic-engine:kugou"
            source.supportsQqmusic() -> "currentmusic-engine:qqmusic"
            else -> "currentmusic-engine:ytmusic"
        }
        return buildServerAudioSource(dto, quality, access, defaultSource = defaultSource)
    }
    private fun shouldFallbackToServerQq(error: ApiException, source: ServerAudioSource, song: Song?): Boolean =
        source.supportsQqmusic() &&
            song != null && song.name.isNotBlank() &&
            error.kind in setOf(ErrorKind.AudioUnavailable, ErrorKind.NeteaseAudioUnavailable, ErrorKind.NotFound, ErrorKind.Server)
    private suspend fun tryServerQqFallback(source: ServerAudioSource, song: Song, quality: AudioQuality,
        owner: RequestSession, access: AudioSourceAccess, supportsDtsX: Boolean = false,
        supportsDolby: Boolean = false, supports360ra: Boolean = false, refresh: Boolean = false): SongUrlDto? {
        return try {
            val dto = validateServerAudioDto(
                serverAudioSources.resolveQqmusicMatch(
                    source = source,
                    title = song.name,
                    artist = song.artists,
                    durationMs = song.durationMs,
                    level = serverQqPlaybackLevel(quality),
                    session = owner,
                    supportsDtsX = supportsDtsX,
                    supportsDolby = supportsDolby,
                    supports360ra = supports360ra,
                    refresh = refresh,
                )
            )
            if (audioAccess().identity != access.identity) throw ApiException(ErrorKind.AudioSourceChanged)
            dto
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: ApiException) {
            if (error.kind in setOf(ErrorKind.Unauthorized, ErrorKind.Forbidden, ErrorKind.AudioSourceChanged)) throw error
            null
        } catch (_: Exception) {
            null
        }
    }
    private fun shouldFallbackToServerYtmusic(error: ApiException, source: ServerAudioSource, song: Song?): Boolean =
        source.supportsYtmusic() &&
            song != null && song.name.isNotBlank() &&
            error.kind in setOf(ErrorKind.AudioUnavailable, ErrorKind.NeteaseAudioUnavailable, ErrorKind.NotFound, ErrorKind.Server)
    private suspend fun tryServerYtmusicFallback(source: ServerAudioSource, song: Song, quality: AudioQuality,
        owner: RequestSession, access: AudioSourceAccess, format: String = "auto"): SongUrlDto? {
        return try {
            val dto = validateServerAudioDto(
                serverAudioSources.resolveYtmusicMatch(
                    source = source,
                    title = song.name,
                    artist = song.artists,
                    durationMs = song.durationMs,
                    level = serverYtmusicPlaybackLevel(quality),
                    session = owner,
                    format = format,
                )
            )
            if (audioAccess().identity != access.identity) throw ApiException(ErrorKind.AudioSourceChanged)
            dto
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: ApiException) {
            if (error.kind in setOf(ErrorKind.Unauthorized, ErrorKind.Forbidden, ErrorKind.AudioSourceChanged)) throw error
            null
        } catch (_: Exception) {
            null
        }
    }
    private fun buildServerAudioSource(dto: SongUrlDto, quality: AudioQuality, access: AudioSourceAccess,
        defaultSource: String): AudioSource {
        val url = dto.url?.toHttpUrlOrNull() ?: throw ApiException(ErrorKind.NotFound)
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw ApiException(ErrorKind.Parse)
        if (audioAccess().identity != access.identity) throw ApiException(ErrorKind.AudioSourceChanged)
        val resolvedLevel = dto.effectiveLevel
        val resolvedType = dto.type.ifBlank { dto.format }
        val resolvedBitrate = dto.br.takeIf { it > 0 } ?: dto.bitrate
        val resolvedDurationMs = dto.durationMs.takeIf { it > 0 } ?: dto.time.takeIf { it > 0 } ?: 0L
        val resolvedExpi = dto.expi.takeIf { it > 0 } ?: dto.expiresIn.takeIf { it > 0 }
            ?: if (resolvedLevel == "matched") 120 else 300
        return AudioSource(
            url = url.toString(),
            level = resolvedLevel,
            sampleRate = maxOf(dto.sr, dto.sampleRate),
            channelCount = maxOf(dto.ch, dto.channelCount),
            format = resolvedType,
            md5 = dto.md5,
            validForSeconds = resolvedExpi,
            source = dto.source.ifBlank { defaultSource },
            requestedLevel = dto.requestedLevel.ifBlank { quality.value },
            matchSource = dto.matchSource,
            bitrate = resolvedBitrate,
            bits = dto.bits,
            size = dto.size,
            durationMs = resolvedDurationMs,
            expectedDurationMs = dto.expectedDurationMs,
            gainDb = dto.gain,
            peak = dto.peak,
            provider = AudioProvider.SERVER,
        )
    }
    private suspend fun lxSource(song: Song, quality: AudioQuality, access: AudioSourceAccess): AudioSource {
        val result = try { requireNotNull(lx) { "落雪音源尚未初始化" }.source(song, quality, access.lxSourceId, access.lxSmartSwitch) }
            catch (e: io.github.currencortex.music.data.lx.LxSourceException) { throw ApiException(ErrorKind.Server, userMessage = e.message) }
        if (audioAccess().identity != access.identity) throw ApiException(ErrorKind.AudioSourceChanged)
        return result
    }
    private fun parseDocument(raw: JsonObject): io.github.currencortex.music.feature.lyrics.model.LyricsDocument {
        val code = raw["code"]?.jsonPrimitive?.intOrNull
        if (code != null && code != 200) throw ApiException(ErrorKind.Server, code)
        return io.github.currencortex.music.feature.lyrics.parser.LyricsParser.parse(raw)
    }
    suspend fun search(keyword: String, offset: Int = 0, backend: SearchBackend? = null): AppResult<SearchPage> =
        searchPage(keyword, offset, "song", backend)

    private suspend fun searchPage(keyword: String, offset: Int, type: String, backend: SearchBackend?): AppResult<SearchPage> = appResult {
        val owner = api.publicSession()
        val revision = api.netease?.sessions?.state?.value?.revision
        val query = mapOf("keywords" to keyword, "offset" to "$offset", "limit" to "30", "type" to type)
        suspend fun read(source: SearchBackend, probeProject: Boolean = false): SearchPage {
            val raw = if (source == SearchBackend.NATIVE) requireNotNull(api.netease).request("GET", "ncm/search", query, null,
                expectedRevision = revision)
            else api.request("GET", "ncm/search", query, expectedSession = owner, projectOnly = true,
                retryConnection = !probeProject,
                callTimeoutMillis = when {
                    probeProject && type == "lyric" -> PROJECT_LYRIC_SEARCH_PROBE_TIMEOUT_MS
                    probeProject -> PROJECT_SONG_SEARCH_PROBE_TIMEOUT_MS
                    type == "lyric" -> 20_000L
                    else -> 8_000L
                })
            if (owner != api.publicSession()) throw ApiException(ErrorKind.Unauthorized)
            val code = (raw as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
            if (code != null && code != 200) throw ApiException(ErrorKind.Server, code)
            val dto = api.decode<SearchDto>(raw)
            val supplements = if (type == "song" && offset == 0) dto.catalogSongs else emptyList()
            val songs = (supplements + dto.songs).map(SongDto::toDomain).distinctBy(Song::id)
            return SearchPage(songs, dto.totals.song, dto.hasMore.song,
                if (type == "lyric") dto.songs.mapNotNull { song -> searchLyricContextOf(song)?.let { song.id to it } }.toMap() else emptyMap(),
                upstreamCount = dto.songs.size, backend = source)
        }
        // The project gateway currently drops translated and alternate titles. A native
        // search keeps the project's catalog fallback and pagination, but restores names.
        suspend fun readNativeNames(value: String): List<Song> {
            if (!api.hasLocalNeteaseLogin) return emptyList()
            val native = api.netease ?: return emptyList()
            val nativeQuery = mapOf("keywords" to value, "offset" to "0", "limit" to "100", "type" to "song")
            return withTimeoutOrNull(SEARCH_NAME_ENRICHMENT_TIMEOUT_MS) {
                when (val result = appResult {
                    val raw = native.request("GET", "ncm/search", nativeQuery, null, expectedRevision = revision)
                    if (owner != api.publicSession()) throw ApiException(ErrorKind.Unauthorized)
                    val code = (raw as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
                    if (code != null && code != 200) throw ApiException(ErrorKind.Server, code)
                    api.decode<SearchDto>(raw).songs.map(SongDto::toDomain)
                }) {
                    is AppResult.Success -> result.value
                    is AppResult.Failure -> emptyList()
                }
            } ?: emptyList()
        }
        // Pin the transport after the first page: offsets from two search indexes cannot be mixed.
        val canFallbackNative = offset == 0 && api.netease != null
        val page = when {
            backend != null -> read(backend)
            canFallbackNative && projectSearchBlockedServer == owner.server && clock() < projectSearchRetryAtNanos ->
                read(SearchBackend.NATIVE)
            else -> when (val result = appResult { read(SearchBackend.PROJECT, probeProject = canFallbackNative) }) {
                is AppResult.Success -> {
                    if (projectSearchBlockedServer == owner.server) {
                        projectSearchBlockedServer = null
                        projectSearchRetryAtNanos = 0L
                    }
                    result.value
                }
                is AppResult.Failure -> {
                    if (owner != api.publicSession()) throw ApiException(ErrorKind.Unauthorized)
                    if (canFallbackNative) {
                        projectSearchBlockedServer = owner.server
                        projectSearchRetryAtNanos = clock() + PROJECT_SEARCH_COOLDOWN_NANOS
                        read(SearchBackend.NATIVE)
                    } else throw ApiException(result.kind, result.status, result.message)
                }
            }
        }
        val enriched = if (page.backend == SearchBackend.PROJECT && type == "song" && api.hasLocalNeteaseLogin)
            page.copy(songs = mergeNativeSearchNames(page.songs, readNativeNames(keyword))) else page
        if (owner != api.publicSession()) throw ApiException(ErrorKind.Unauthorized)
        enriched
    }
    /** Matching sources are explicit: the media-source setting never reroutes this search. */
    suspend fun searchForLyricsMatching(keyword: String, source: LyricsSource): AppResult<SearchPage> = appResult {
        require(source != LyricsSource.AUTO) { "自动择优需要选择器处理，请指定具体歌词来源" }
        val query = keyword.trim().split(Regex("\\s+-\\s+"), limit = 3).take(2).joinToString(" ")
            .replace(Regex("\\s+"), " ").trim().take(200)
        if (query.isBlank()) throw ApiException(ErrorKind.Parse, userMessage = "请输入歌名或歌手")
        val gateway = if (source == LyricsSource.NETEASE) api.netease
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "网易云直连歌词接口未启用") else null
        val nativeRevision = gateway?.sessions?.state?.value?.revision
        withTimeoutOrNull(LYRICS_MATCH_SEARCH_TIMEOUT_MS) {
            val parameters = mapOf("keywords" to query, "offset" to "0", "limit" to "30", "type" to "song")
            val raw = if (gateway != null) gateway.request("GET", "ncm/search", parameters, null,
                expectedRevision = nativeRevision)
            else api.request("GET", "ncm/search", parameters, projectOnly = true,
                callTimeoutMillis = LYRICS_MATCH_SEARCH_TIMEOUT_MS)
            val code = (raw as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
            if (code != null && code != 200) throw ApiException(ErrorKind.Server, code)
            val result = api.decode<SearchDto>(raw)
            SearchPage(result.songs.map(SongDto::toDomain), result.totals.song, result.hasMore.song)
        } ?: throw ApiException(ErrorKind.Timeout)
    }

    /** Read the selected source directly, without allowing an implicit project/native fallback. */
    suspend fun lyricsForMatching(id: Long, source: LyricsSource): AppResult<LyricsDocument> = appResult {
        require(source != LyricsSource.AUTO) { "自动择优需要选择器处理，请指定具体歌词来源" }
        if (id <= 0) throw ApiException(ErrorKind.NotFound)
        val gateway = if (source == LyricsSource.NETEASE) api.netease
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "网易云直连歌词接口未启用") else null
        val nativeRevision = gateway?.sessions?.state?.value?.revision
        withTimeoutOrNull(LYRICS_MATCH_LOAD_TIMEOUT_MS) {
            suspend fun read(path: String): LyricsDocument {
                val parameters = mapOf("id" to "$id")
                val raw = if (gateway != null) gateway.request("GET", path, parameters, null,
                    expectedRevision = nativeRevision)
                else api.request("GET", path, parameters, projectOnly = true,
                    callTimeoutMillis = LYRICS_MATCH_LOAD_TIMEOUT_MS)
                return parseDocument(raw as? JsonObject ?: throw ApiException(ErrorKind.Parse))
            }
            // The project can provide normalized real LDDC timing. Native NetEase reads only
            // its official YRC/LRC endpoints and never asks the project for an estimated axis.
            if (source == LyricsSource.CURRENT_MUSIC) {
                val normalized = appResult { read("ncm/lyric") }
                if (normalized is AppResult.Success && normalized.value.lines.isNotEmpty())
                    return@withTimeoutOrNull normalized.value
            }
            val enhanced = appResult { read("ncm/lyric/new") }
            if (enhanced is AppResult.Success && enhanced.value.lines.isNotEmpty()) enhanced.value
            else if (source == LyricsSource.NETEASE) read("ncm/lyric")
            else when (enhanced) {
                is AppResult.Failure -> throw ApiException(enhanced.kind, enhanced.status, enhanced.message)
                is AppResult.Success -> throw ApiException(ErrorKind.NotFound, userMessage = "这个来源没有提供歌词")
            }
        } ?: throw ApiException(ErrorKind.Timeout)
    }
    suspend fun searchLyrics(keyword: String, offset: Int = 0, backend: SearchBackend? = null): AppResult<SearchPage> =
        searchPage(keyword, offset, "lyric", backend)
    suspend fun searchSuggestions(keyword: String): AppResult<List<String>> = appResult {
        val raw = api.request("GET", "ncm/search/suggest", mapOf("keywords" to keyword, "type" to "mobile"),
            callTimeoutMillis = 5000).jsonObject
        if (raw["code"]?.jsonPrimitive?.intOrNull?.let { it != 200 } == true) throw ApiException(ErrorKind.Server)
        val result = raw["result"] as? JsonObject ?: raw
        (result["allMatch"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonObject)?.get("keyword")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        }.distinct().take(8)
    }
    suspend fun detail(id: Long): Song = api.get<SongDetailDto>("ncm/song/detail", mapOf("ids" to "$id")).songs.first().toDomain()
    suspend fun details(ids: List<Long>): List<Song> = ids.distinct().chunked(200).flatMap { batch ->
        api.get<SongDetailDto>("ncm/song/detail", mapOf("ids" to batch.joinToString(","))).songs.map(SongDto::toDomain)
    }
    suspend fun lyrics(id: Long): AppResult<List<LyricLine>> = appResult {
        parseDocument(api.get<JsonObject>("ncm/lyric", mapOf("id" to "$id"))).lines.map {
            LyricLine(it.startTimeMs, it.text, it.translation)
        }
    }
    suspend fun lyricsDocument(id: Long, source: LyricsSource = LyricsSource.NETEASE, expectedServer: String? = null) = appResult {
        require(source != LyricsSource.AUTO) { "自动择优需要选择器处理，请指定具体歌词来源" }
        suspend fun read(path: String): io.github.currencortex.music.feature.lyrics.model.LyricsDocument =
            parseDocument(api.decode(api.request("GET", path, mapOf("id" to "$id"),
                expectedSession = expectedServer?.let { RequestSession(it, null) },
                projectOnly = source == LyricsSource.CURRENT_MUSIC)))
        // CurrentMusic's normalized endpoint adds LDDC real timing. The parser still
        // discards wSynth estimates. Native selection never calls this server route.
        if (source == LyricsSource.CURRENT_MUSIC) {
            val normalized = appResult { read("ncm/lyric") }
            if (normalized is AppResult.Success && normalized.value.lines.isNotEmpty()) return@appResult normalized.value
        }
        val enhanced = appResult {
            read("ncm/lyric/new")
        }
        // Native /song/lyric/v1 includes LRC for songs without YRC. Keep that
        // instead of requesting a server-generated approximation of word timing.
        if (enhanced is AppResult.Success && enhanced.value.lines.isNotEmpty()) enhanced.value
        else if (source == LyricsSource.CURRENT_MUSIC) throw ApiException(ErrorKind.Server)
        else read("ncm/lyric")
    }
    suspend fun source(id: Long, quality: AudioQuality, session: RequestSession? = null, refresh: Boolean = false,
        supportsDolby: Boolean = false, nativeCloud: Boolean = false, supportsVivid: Boolean = false,
        fallbackSong: Song? = null, forDownload: Boolean = false, supportsDtsX: Boolean = false,
        supports360ra: Boolean = false): AudioSource {
        val access = audioAccess()
        if (!nativeCloud && access.provider == AudioProvider.LX) return lxSource(Song(id, ""), quality, access)
        val query = buildMap {
            put("id", "$id"); put("level", quality.value)
            if (quality == AudioQuality.AUTO && supportsDolby) put("supportsDolby", "1")
            if (quality == AudioQuality.AUTO && supportsVivid) put("supportsVivid", "1")
            if (quality == AudioQuality.VIVID && !supportsVivid) put("supportsVivid", "0")
        }
        fun SongUrlDto.isDolby() = effectiveLevel == AudioQuality.DOLBY.value
        fun SongUrlDto.isUsableDolby() = url?.toHttpUrlOrNull() != null &&
            (freeTrialInfo == null || freeTrialInfo == JsonNull)

        val serverSource = access.serverSource
        val imported = !nativeCloud && access.provider == AudioProvider.SERVER &&
            serverSource != null && (serverSource.supportsNetease() || serverSource.supportsQqmusic() || serverSource.supportsYtmusic())
        val ytmusicFormat = if (forDownload) "m4a" else "auto"
        val dto = if (imported) {
            val source = requireNotNull(serverSource)
            val owner = session ?: throw ApiException(ErrorKind.Unauthorized)
            if (owner.server != access.serverSourceOwner?.server) throw ApiException(ErrorKind.Unauthorized)
            if (source.supportsNetease()) {
                try {
                    val primary = serverAudioSources.resolve(source, id, quality, owner, refresh, supportsDolby, supportsDtsX)
                    if (quality == AudioQuality.AUTO && primary.isDolby() && (!supportsDolby || !primary.isUsableDolby()))
                        throw ApiException(ErrorKind.NeteaseAudioUnavailable)
                    if (primary.freeTrialInfo != null && primary.freeTrialInfo != JsonNull)
                        throw ApiException(ErrorKind.NeteaseAudioUnavailable)
                    val primaryUrl = primary.url?.toHttpUrlOrNull() ?: throw ApiException(ErrorKind.NotFound)
                    if (primaryUrl.username.isNotEmpty() || primaryUrl.password.isNotEmpty())
                        throw ApiException(ErrorKind.Parse)
                    primary
                } catch (error: ApiException) {
                    val qqHit = if (shouldFallbackToServerQq(error, source, fallbackSong)) {
                        tryServerQqFallback(source, requireNotNull(fallbackSong), quality, owner, access, supportsDtsX, supportsDolby, supports360ra, refresh)
                    } else null
                    if (qqHit != null) {
                        qqHit
                    } else if (shouldFallbackToServerYtmusic(error, source, fallbackSong)) {
                        tryServerYtmusicFallback(source, requireNotNull(fallbackSong), quality, owner, access, ytmusicFormat)
                            ?: throw error
                    } else throw error
                }
            } else if (source.supportsQqmusic()) {
                val song = fallbackSong?.takeIf { it.name.isNotBlank() }
                    ?: throw ApiException(ErrorKind.AudioUnavailable, userMessage = "当前服务器音源需要歌曲信息才能匹配播放")
                try {
                    validateServerAudioDto(
                        serverAudioSources.resolveQqmusicMatch(
                            source = source,
                            title = song.name,
                            artist = song.artists,
                            durationMs = song.durationMs,
                            level = serverQqPlaybackLevel(quality),
                            session = owner,
                            supportsDtsX = supportsDtsX,
                            supportsDolby = supportsDolby,
                            supports360ra = supports360ra,
                            refresh = refresh,
                        )
                    )
                } catch (error: ApiException) {
                    if (shouldFallbackToServerYtmusic(error, source, song)) {
                        tryServerYtmusicFallback(source, song, quality, owner, access, ytmusicFormat)
                            ?: throw error
                    } else throw error
                }
            } else {
                val song = fallbackSong?.takeIf { it.name.isNotBlank() }
                    ?: throw ApiException(ErrorKind.AudioUnavailable, userMessage = "当前服务器音源需要歌曲信息才能匹配播放")
                serverAudioSources.resolveYtmusicMatch(
                    source = source,
                    title = song.name,
                    artist = song.artists,
                    durationMs = song.durationMs,
                    level = serverYtmusicPlaybackLevel(quality),
                    session = owner,
                    format = ytmusicFormat,
                )
            }
        } else {
            val gateway = api.netease ?: throw ApiException(ErrorKind.NotFound)
            ApiJson.decodeFromJsonElement<SongUrlDto>(gateway.request("GET", "ncm/song/url", query, null,
                expectedRevision = session?.neteaseRevision))
        }
        if (quality == AudioQuality.AUTO && dto.isDolby() && (!supportsDolby || !dto.isUsableDolby()))
            throw ApiException(ErrorKind.NeteaseAudioUnavailable)
        if (imported && dto.freeTrialInfo != null && dto.freeTrialInfo != JsonNull)
            throw ApiException(ErrorKind.NeteaseAudioUnavailable)
        val url = dto.url?.toHttpUrlOrNull() ?: throw ApiException(ErrorKind.NotFound)
        if (imported && (url.username.isNotEmpty() || url.password.isNotEmpty()))
            throw ApiException(ErrorKind.Parse)
        if (!nativeCloud && audioAccess().identity != access.identity) throw ApiException(ErrorKind.AudioSourceChanged)
        val (preview, clipStartMs) = parseNeteaseFreeTrial(dto.freeTrialInfo)
        val resolvedDurationMs = dto.durationMs.takeIf { it > 0 } ?: dto.time.takeIf { it > 0 } ?: 0L
        val resolvedType = dto.type.ifBlank { dto.format }
        val resolvedBitrate = dto.br.takeIf { it > 0 } ?: dto.bitrate
        val resolvedExpi = dto.expi.takeIf { it > 0 } ?: dto.expiresIn.takeIf { it > 0 }
            ?: if (dto.effectiveLevel == "matched" || dto.source == "netease-match") 120 else 300
        // Both sources report expi. Bound reuse to five minutes when a server omits it.
        return AudioSource(url.toString(), dto.effectiveLevel, maxOf(dto.sr, dto.sampleRate), maxOf(dto.ch, dto.channelCount), resolvedType, dto.md5,
            validForSeconds = resolvedExpi,
            source = dto.source, requestedLevel = dto.requestedLevel.ifBlank { quality.value }, matchSource = dto.matchSource,
            bitrate = resolvedBitrate, bits = dto.bits, size = dto.size, durationMs = resolvedDurationMs, expectedDurationMs = dto.expectedDurationMs,
            gainDb = dto.gain, peak = dto.peak, preview = preview, clipStartMs = clipStartMs,
            provider = AudioProvider.SERVER.takeIf { imported })
    }
}

private const val SEARCH_NAME_ENRICHMENT_TIMEOUT_MS = 1_000L
private const val PROJECT_SONG_SEARCH_PROBE_TIMEOUT_MS = 3_000L
private const val PROJECT_LYRIC_SEARCH_PROBE_TIMEOUT_MS = 4_000L
private val PROJECT_SEARCH_COOLDOWN_NANOS = TimeUnit.MINUTES.toNanos(3)
private const val LYRICS_MATCH_SEARCH_TIMEOUT_MS = 3_500L
private const val LYRICS_MATCH_LOAD_TIMEOUT_MS = 5_000L
private const val SERVER_KUGOU_DETAIL_TIMEOUT_MS = 3_000L

internal fun parseNeteaseFreeTrial(freeTrialInfo: JsonElement?): Pair<Boolean, Long> {
    if (freeTrialInfo == null || freeTrialInfo == JsonNull) return false to 0L
    val startSec = (freeTrialInfo as? JsonObject)?.get("start")?.jsonPrimitive?.longOrNull ?: 0L
    return true to (startSec.coerceAtLeast(0L) * 1000L)
}

/** Upstream highlights are display text, never rendered as markup. */
internal fun cleanSearchLyric(value: String): String = value.replace(Regex("<[^>]*>"), "")
    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
    .replace(Regex("\\s+"), " ").trim().take(240)

/** Gateway joins the hit with one neighbour line on each side; markers survive until this split. */
internal fun parseSearchLyricContext(value: String): SearchLyricContext? {
    val parts = value.split('\n').mapNotNull { raw ->
        val hit = raw.contains("<b>", true) || raw.contains("<em>", true)
        cleanSearchLyric(raw).takeIf(String::isNotBlank)?.let { it to hit }
    }
    if (parts.isEmpty()) return null
    val hitIndex = parts.indexOfLast { it.second }
    if (hitIndex < 0) return SearchLyricContext(null, parts.joinToString(" · ") { it.first }, null)
    return SearchLyricContext(parts.take(hitIndex).lastOrNull()?.first,
        parts.filter { it.second }.joinToString(" · ") { it.first },
        parts.drop(hitIndex + 1).firstOrNull()?.first)
}

/** CurrentMusic servers now ship structured context rows; older deployments only carry the joined string. */
internal fun searchLyricContextOf(dto: SongDto): SearchLyricContext? {
    val context = dto.lyricContext
    if (dto.lyricContextStatus != null && context.isEmpty()) return SearchLyricContext(null,
        cleanSearchLyric(dto.lyricMatch), null, dto.lyricContextStatus, dto.lyricContextRetryable)
    if (context.isEmpty()) return parseSearchLyricContext(dto.lyric)
    val firstHit = context.indexOfFirst { it.matched }
    val lastHit = context.indexOfLast { it.matched }
    val matched = (if (firstHit >= 0) context.filter { it.matched }.joinToString(" · ") { it.txt }
        else context.joinToString(" · ") { it.txt }).let(::cleanSearchLyric)
    if (matched.isBlank()) return null
    val before = if (firstHit > 0) cleanSearchLyric(context[firstHit - 1].txt).takeIf(String::isNotBlank) else null
    val after = if (lastHit >= 0 && lastHit < context.lastIndex) cleanSearchLyric(context[lastHit + 1].txt).takeIf(String::isNotBlank) else null
    return SearchLyricContext(before, matched, after, dto.lyricContextStatus, dto.lyricContextRetryable)
}
