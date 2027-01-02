package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.SERVER_AUDIO_SOURCE_IDENTITY_PREFIX
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.Locale

/** The foreground resolver may already be waiting on this job's track lock. Let the
 * provider enforce its normal network timeout instead of restarting a slow lookup. */
internal class PressWarmup(private val scope: CoroutineScope) {
    private val jobs = java.util.concurrent.ConcurrentHashMap<Long, Job>()

    @androidx.annotation.MainThread
    fun start(songId: Long, resolve: suspend () -> Unit): Job {
        // Cancelling a repeated gesture must only cancel its own wait.
        jobs[songId]?.takeIf { it.isActive }?.let { active -> return scope.launch { active.join() } }
        return scope.launch {
            try { resolve() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Playback retries independently. */ }
        }.also { job ->
            jobs[songId] = job
            job.invokeOnCompletion { jobs.remove(songId, job) }
        }
    }

    @androidx.annotation.MainThread
    fun cancelExcept(songId: Long) {
        jobs.forEach { (id, job) -> if (id != songId) job.cancel() }
    }
}

data class AudioRequest(val songId: Long, val quality: AudioQuality, val accountId: Long, val session: RequestSession,
    val providerIdentity: String = "netease", val song: io.github.currencortex.music.data.song.Song? = null,
    val refresh: Boolean = false, val supportsDolby: Boolean = false, val supportsVivid: Boolean = false,
    val supportsDtsX: Boolean = false, val canDecodeDtsX: Boolean = supportsDtsX) {
    val songPrefix get() = AudioCache.songKeyPrefix(session.server, accountId, songId, providerIdentity)

    private val dtsxAuto get() = quality == AudioQuality.AUTO &&
        (providerIdentity.startsWith("qqmusic:$SERVER_AUDIO_SOURCE_IDENTITY_PREFIX") ||
            providerIdentity.startsWith("kugou:$SERVER_AUDIO_SOURCE_IDENTITY_PREFIX") ||
            providerIdentity.startsWith(SERVER_AUDIO_SOURCE_IDENTITY_PREFIX))

    internal val canPlayDtsX get() = canDecodeDtsX || supportsDtsX

    val key get() = AudioCache.key(session.server, accountId, songId, quality, providerIdentity, supportsDolby) +
        (if (supportsVivid) ":prefer-vivid" else "") +
        (if (dtsxAuto && supportsDtsX) ":prefer-dtsx" else "")

    internal val neteaseAuto get() = quality == AudioQuality.AUTO &&
        (providerIdentity == "netease" || providerIdentity == "netease-cloud")

    private val dolbyAuto get() = quality == AudioQuality.AUTO &&
        (providerIdentity == "netease" ||
            providerIdentity.startsWith("bilibili:") ||
            providerIdentity.startsWith(SERVER_AUDIO_SOURCE_IDENTITY_PREFIX))

    internal fun accepts(source: AudioSource): Boolean =
        (!dolbyAuto || supportsDolby || source.level != AudioQuality.DOLBY.value) &&
            (!neteaseAuto || supportsVivid || source.level != AudioQuality.VIVID.value) &&
            (!dtsxAuto || supportsDtsX || canonicalAudioQualityLevel(source.level) != AudioQuality.QQ_DTS_X.value) &&
            (canPlayDtsX || quality == AudioQuality.QQ_DTS_X ||
                canonicalAudioQualityLevel(source.level) != AudioQuality.QQ_DTS_X.value)

    internal fun acceptsOffline(source: AudioSource): Boolean =
        (!dolbyAuto || supportsDolby || source.level != AudioQuality.DOLBY.value) &&
            (!neteaseAuto || supportsVivid || source.level != AudioQuality.VIVID.value) &&
            (canPlayDtsX || quality == AudioQuality.QQ_DTS_X ||
                canonicalAudioQualityLevel(source.level) != AudioQuality.QQ_DTS_X.value)

    private fun dolbyCandidates(): List<AudioRequest> =
        if (dolbyAuto) listOf(this, copy(supportsDolby = !supportsDolby)) else listOf(this)

    internal fun offlineAudio(cached: (AudioRequest) -> ResolvedAudio?): Pair<AudioRequest, ResolvedAudio>? {
        val candidates = if (neteaseAuto) {
            dolbyCandidates() + copy(supportsVivid = !supportsVivid).dolbyCandidates()
        } else {
            dolbyCandidates()
        }
        return candidates.firstNotNullOfOrNull { candidate ->
            cached(candidate)?.takeIf { accepts(it.source) }?.let { candidate to it }
        }
    }

    internal fun selectedVivid(source: AudioSource): Boolean =
        neteaseAuto && supportsVivid && source.level == AudioQuality.VIVID.value

    internal fun selectedDolby(source: AudioSource): Boolean =
        quality in setOf(AudioQuality.AUTO, AudioQuality.DOLBY) && supportsDolby &&
            source.level == AudioQuality.DOLBY.value
}
data class ResolvedAudio(val source: AudioSource, val key: String, val refreshAfterMs: Long = 25_000)

/** Short-lived URL reuse for prefetched tracks; persisted bytes have a separate lifetime. */
class AudioSourceResolver(private val cache: AudioCacheStore, private val currentSession: () -> RequestSession,
    private val now: () -> Long = System::nanoTime,
    private val currentProvider: () -> String = { "netease" },
    private val validateRequest: (AudioRequest) -> Boolean? = { null },
    private val loadTrack: (suspend (AudioRequest) -> AudioSource)? = null,
    private val lookupDownload: suspend (AudioRequest) -> AudioSource? = { null },
    private val isMeteredNetwork: () -> Boolean = { false },
    private val load: suspend (Long, AudioQuality, RequestSession) -> AudioSource) {
    private data class Entry(val request: AudioRequest, val source: AudioSource, val until: Long,
        val cacheKey: String = sourceCacheKey(request.key, source, request.selectedVivid(source)))
    private data class Denial(val request: AudioRequest, val error: ApiException)
    private val memo = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private val denied = java.util.concurrent.ConcurrentHashMap<String, Denial>()
    // Unrelated tracks must never queue behind a slow preload, even on a hash collision.
    private class Gate(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val gates = mutableMapOf<String, Gate>()
    private suspend fun <T> withTrackLock(key: String, block: suspend () -> T): T {
        val gate = synchronized(gates) { gates.getOrPut(key) { Gate() }.also { it.users++ } }
        try {
            return gate.mutex.withLock { block() }
        } finally {
            synchronized(gates) { if (--gate.users == 0) gates.remove(key) }
        }
    }
    fun invalidate() { memo.clear(); denied.clear() }
    private fun checkRequest(request: AudioRequest) {
        when (validateRequest(request)) { true -> return; false -> throw ApiException(ErrorKind.Unauthorized); null -> Unit }
        if (request.session != currentSession()) throw ApiException(ErrorKind.Unauthorized)
        if (request.providerIdentity != currentProvider()) throw ApiException(ErrorKind.AudioSourceChanged)
    }
    private fun saved(request: AudioRequest): ResolvedAudio? {
        checkRequest(request)
        val entry = memo[request.key]?.takeIf { it.request == request && it.until > now() } ?: return null
        // A network failure can memoize a fully cached source. LRU may reclaim its spans
        // before the memo expires; metadata and a cache:// URI alone are not playable audio.
        if (entry.source.url.startsWith("cache://audio/") && cache.completeSource(entry.cacheKey) == null) {
            memo.remove(request.key, entry)
            return null
        }
        return result(entry)
    }
    private fun completeAudio(candidate: AudioRequest, accepts: (AudioSource) -> Boolean = candidate::accepts): ResolvedAudio? {
        val key = candidate.key
        if (denied[key]?.request == candidate) return null
        val selected = cache.rememberedSourceKey(key)
        // Alternate matches still need the online selection check. Vivid entries and user-selected
        // LX entries identify the exact audio they belong to. Preview entries must also be checked
        // online because account entitlement can change while the ticket and cache owner stay the same.
        val reusable = selected?.takeIf { it.startsWith("$key:match:") }
        if (selected != null && reusable == null) return null
        if (reusable != null) {
            cache.completeSource(reusable)?.takeIf(accepts)?.takeUnless { it.matched || it.preview }?.let { audio ->
                if (reusable.startsWith("$key:match:vivid:") || audio.lxSourceId != null ||
                    (audio.source == "bilibili" && reusable == sourceCacheKey(key, audio) &&
                        biliCacheSatisfiesOnlineRequest(candidate, audio))) {
                    return ResolvedAudio(audio, reusable, refreshAfterMs = Long.MAX_VALUE)
                }
            }
            if (!reusable.startsWith("$key:match:vivid:")) return null
        }
        val audio = cache.completeSource(key)?.takeIf(accepts)?.takeUnless { it.matched || it.preview } ?: return null
        return ResolvedAudio(audio, key, refreshAfterMs = Long.MAX_VALUE)
    }
    private fun completeCrossQualityOnline(request: AudioRequest): ResolvedAudio? {
        if (denied[request.key]?.request == request) return null
        val metered = isMeteredNetwork()
        val privateLibrary = request.song?.privateLibrary == true
        val candidates = cache.completeSourcesForPrefix(request.songPrefix)
            .filter { (_, source) ->
                request.accepts(source) && cachedSatisfiesOnlineRequest(source, request.quality, metered, privateLibrary)
            }
        val best = candidates.maxWithOrNull(
            compareBy<Pair<String, AudioSource>> { canonicalAudioQualityLevel(it.second.level) == request.quality.value }
                .thenBy { audioQualityRank(it.second.level) }
        ) ?: return null
        return ResolvedAudio(best.second, best.first, refreshAfterMs = Long.MAX_VALUE)
    }
    private fun findOfflineCached(request: AudioRequest): Pair<AudioRequest, ResolvedAudio>? {
        val key = request.key
        val qishuiRequest = request.song?.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI
        val exact = request.offlineAudio { candidate ->
            val candidateKey = if (candidate == request) key else candidate.key
            if (denied[candidateKey]?.request == candidate) return@offlineAudio null
            val remembered = cache.rememberedSourceKey(candidateKey)
            fun complete(k: String) = cache.completeSource(k)?.takeIf(request::accepts)
                ?.let { ResolvedAudio(it, k) }
            remembered?.let(::complete)?.takeUnless { it.source.preview && !qishuiRequest }
                ?: complete(candidateKey)?.takeUnless { it.source.matched || (it.source.preview && !qishuiRequest) }
                ?: if (qishuiRequest) cache.completePreviewKey(candidateKey)?.let(::complete) else null
        }
        if (exact != null) return exact

        // Offline across qualities (e.g. cached on Wi-Fi lossless, restarted offline on mobile quality).
        // Still enforce playback capability filters so unsupported spatial streams are never selected.
        val allCached = cache.completeSourcesForPrefix(request.songPrefix)
        val best = allCached
            .filter { (_, source) ->
                (!source.preview || qishuiRequest) &&
                    request.acceptsOffline(source) &&
                    (request.supportsDolby || request.quality == AudioQuality.DOLBY ||
                        source.level != AudioQuality.DOLBY.value) &&
                    (request.supportsVivid || request.quality == AudioQuality.VIVID ||
                        source.level != AudioQuality.VIVID.value) &&
                    (request.canPlayDtsX || request.quality == AudioQuality.QQ_DTS_X ||
                        canonicalAudioQualityLevel(source.level) != AudioQuality.QQ_DTS_X.value)
            }
            .maxWithOrNull(
                compareBy<Pair<String, AudioSource>> { !it.second.preview }
                    .thenBy { !it.second.matched }
                    .thenBy { canonicalAudioQualityLevel(it.second.level) == request.quality.value }
                    .thenBy { audioQualityRank(it.second.level) }
            ) ?: return null
        return request.copy(quality = AudioQuality.from(best.second.level)) to
            ResolvedAudio(best.second, best.first, refreshAfterMs = Long.MAX_VALUE)
    }

    /** Explicit complete-cache playback never resolves a fresh URL or falls back to a preview. */
    suspend fun resolveCompleteCache(request: AudioRequest, preferredQuality: AudioQuality,
        excludeSpatial: Boolean = false): ResolvedAudio =
        withContext(Dispatchers.IO) {
            val best = cache.completeSourcesForPrefix(request.songPrefix)
                .filter { (key, source) ->
                    key.startsWith(request.songPrefix) && ":preview:" !in key &&
                        !source.preview && source.url.startsWith("cache://audio/") &&
                        (!excludeSpatial || !isSpatialAudioLevel(source.level)) &&
                        request.acceptsOffline(source) &&
                        (request.supportsDolby || source.level != AudioQuality.DOLBY.value) &&
                        (request.supportsVivid || source.level != AudioQuality.VIVID.value) &&
                        (request.canPlayDtsX || canonicalAudioQualityLevel(source.level) != AudioQuality.QQ_DTS_X.value)
                }
                .sortedWith(compareByDescending<Pair<String, AudioSource>> { !it.second.matched }
                    .thenByDescending { canonicalAudioQualityLevel(it.second.level) == preferredQuality.value }
                    .thenByDescending { audioQualityRank(it.second.level) })
                .firstOrNull { (_, source) ->
                    val rendition = request.copy(quality = AudioQuality.from(source.level))
                    // Validate the chosen quality (e.g. public standard Qishui vs a login-only rendition).
                    try {
                        checkRequest(rendition)
                        denied[rendition.key]?.request != rendition
                    } catch (error: ApiException) {
                        if (error.kind != ErrorKind.Unauthorized) throw error
                        false
                    }
                } ?: throw ApiException(ErrorKind.NotFound, userMessage = "完整缓存已失效或当前不可播放，请刷新缓存歌单")
            val source = cache.completeSource(best.first)
                ?.takeIf { it == best.second && !it.preview }
                ?: throw ApiException(ErrorKind.NotFound, userMessage = "完整缓存已被清理，请刷新缓存歌单")
            checkRequest(request.copy(quality = AudioQuality.from(source.level)))
            ResolvedAudio(source, best.first, Long.MAX_VALUE)
        }

    /** Resolve an immediately playable local download or complete cache entry without hitting the network. */
    suspend fun resolveOfflineFallback(request: AudioRequest): ResolvedAudio? = withContext(Dispatchers.IO) {
        request.song?.takeIf { it.musicSource == io.github.currencortex.music.data.song.MusicSource.LOCAL }?.let { song ->
            val uri = android.net.Uri.parse(song.localUri)
            cache.validateLocalUri(uri)
            return@withContext ResolvedAudio(AudioSource(uri.toString(), "local", 0, 0), "", Long.MAX_VALUE)
        }
        checkRequest(request)
        runCatching { lookupDownload(request) }.getOrNull()?.let { downloaded ->
            checkRequest(request)
            return@withContext ResolvedAudio(downloaded, "", Long.MAX_VALUE)
        }
        if (denied[request.key]?.request == request) return@withContext null
        val (_, cachedAudio) = findOfflineCached(request) ?: return@withContext null
        checkRequest(request)
        cachedAudio.copy(refreshAfterMs = Long.MAX_VALUE)
    }
    private fun result(entry: Entry): ResolvedAudio {
        val remainingMs = (entry.until - now()) / 1_000_000
        val advanceMs = minOf(30_000, entry.source.validForSeconds.coerceIn(1, 600) * 200)
        return ResolvedAudio(entry.source, entry.cacheKey, (remainingMs - advanceMs).coerceAtLeast(250))
    }
    /** Keep a source selected outside [resolve], such as an LX fallback, on the normal cache path. */
    suspend fun register(request: AudioRequest, source: AudioSource): ResolvedAudio = withContext(Dispatchers.IO) {
        checkRequest(request)
        val started = now()
        val sourceKey = sourceCacheKey(request.key, source, request.selectedVivid(source))
        runCatching {
            cache.rememberSource(sourceKey, source)
            cache.rememberSelection(request.key, sourceKey)
        }
        store(request, source, sourceKey, started)
    }
    private fun store(request: AudioRequest, source: AudioSource, sourceKey: String, started: Long): ResolvedAudio {
        // Bound reuse, reserve expiry headroom, and include the time spent resolving.
        // A memo hit never extends the original URL's lifetime.
        val seconds = source.validForSeconds.coerceIn(1, 600)
        val lifetime = seconds * 1_000_000_000L
        val entry = Entry(request, source, started + lifetime - minOf(lifetime / 10, 30_000_000_000L), sourceKey)
        memo[request.key] = entry
        if (memo.size > 24) memo.entries.minByOrNull { it.value.until }?.let { memo.remove(it.key, it.value) }
        return result(entry)
    }
    suspend fun resolve(request: AudioRequest, refresh: Boolean = false): ResolvedAudio =
        resolveInternal(request, refresh, speculative = false)

    // A forced renewal still belongs to the preload and must not cache a playback denial.
    internal suspend fun warm(request: AudioRequest, refresh: Boolean = false) =
        resolveInternal(request, refresh = refresh, speculative = true)

    private suspend fun resolveInternal(request: AudioRequest, refresh: Boolean, speculative: Boolean): ResolvedAudio = withContext(Dispatchers.IO) {
        request.song?.takeIf { it.musicSource == io.github.currencortex.music.data.song.MusicSource.LOCAL }?.let { song ->
            val uri = android.net.Uri.parse(song.localUri)
            cache.validateLocalUri(uri)
            return@withContext ResolvedAudio(AudioSource(uri.toString(), "local", 0, 0), "", Long.MAX_VALUE)
        }
        checkRequest(request)
        val key = request.key
        if (!refresh) {
            runCatching { lookupDownload(request) }.getOrNull()
                ?.takeIf { downloadSatisfiesRequest(it, request.quality, request.song?.privateLibrary == true) }
                ?.let { downloaded ->
                    checkRequest(request)
                    return@withContext ResolvedAudio(downloaded, "", Long.MAX_VALUE)
                }
            denied[key]?.takeIf { it.request == request }?.let { throw it.error }
            // Complete, account/provider/quality-scoped audio does not need a CDN URL.
            // Partial cache must still resolve a live URL to read the missing bytes.
            val complete = completeAudio(request)
                ?: request.takeIf { it.neteaseAuto }?.let {
                    completeAudio(it.copy(supportsVivid = !it.supportsVivid), accepts = request::accepts)
                }
                ?: completeCrossQualityOnline(request)
            if (complete != null) {
                checkRequest(request)
                return@withContext complete
            }
        }
        // A background renewal must not block a switch that already has a valid URL.
        if (!refresh) saved(request)?.let { return@withContext it }
        withTrackLock(key) {
            if (!refresh) saved(request)?.let { return@withTrackLock it }
            checkRequest(request)
            currentCoroutineContext().ensureActive()
            val started = now()
            var fallbackKey: String? = null
            val source = try { loadTrack?.invoke(request.copy(refresh = refresh)) ?: load(request.songId, request.quality, request.session) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                // Never turn a denied or expired account response into an offline success.
                val qishuiRequest = request.song?.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI
                val unavailable = if (e is ApiException) {
                    e.kind in setOf(ErrorKind.Server, ErrorKind.Network, ErrorKind.Timeout)
                } else {
                    e is IOException
                }
                if (!unavailable) {
                    if (!speculative && e is ApiException && e.kind != ErrorKind.RateLimited) {
                        memo.remove(key)
                        if (!qishuiRequest || e.kind in setOf(ErrorKind.Unauthorized, ErrorKind.Forbidden))
                            denied[key] = Denial(request, e)
                    }
                    throw e
                }
                // Offline fallback: prefer any readable local download first, then complete audio cache.
                runCatching { lookupDownload(request) }.getOrNull()?.let { downloaded ->
                    checkRequest(request)
                    return@withTrackLock ResolvedAudio(downloaded, "", Long.MAX_VALUE)
                }
                denied[key]?.takeIf { it.request == request }?.let { throw it.error }
                val (cachedRequest, cachedAudio) = findOfflineCached(request) ?: throw e
                if (cachedRequest != request || cachedAudio.key != key) {
                    checkRequest(request)
                    // A later online lookup should still be able to select the requested preference.
                    return@withTrackLock cachedAudio.copy(refreshAfterMs = Long.MAX_VALUE)
                }
                fallbackKey = cachedAudio.key
                cachedAudio.source
            }
            checkRequest(request)
            denied.remove(key)
            // Disk cache failure must not turn a valid network source into playback failure.
            val sourceKey = fallbackKey ?: sourceCacheKey(key, source, request.selectedVivid(source))
            if (fallbackKey == null) runCatching {
                cache.rememberSource(sourceKey, source)
                cache.rememberSelection(key, sourceKey)
            }
            store(request, source, sourceKey, started)
        }
    }
}

internal fun canonicalAudioQualityLevel(level: String): String = when (val normalized = level.lowercase(Locale.ROOT)) {
    "dtsx" -> AudioQuality.QQ_DTS_X.value
    "master" -> AudioQuality.QQ_MASTER.value
    "atmos2" -> AudioQuality.QQ_STUDIO.value
    "atmos" -> AudioQuality.QQ_SURROUND.value
    "ogg320" -> AudioQuality.EXHIGH.value
    "ogg192" -> AudioQuality.HIGHER.value
    "m4a" -> AudioQuality.STANDARD.value
    else -> normalized
}

internal fun audioQualityRank(level: String): Int = when (canonicalAudioQualityLevel(level)) {
    "standard" -> 10
    "higher" -> 20
    "exhigh" -> 30
    "lossless" -> 40
    "hires", "flac24bit" -> 50
    "jyeffect", "qq_studio", "kugou_viper_clear" -> 55
    "sky", "vivid", "dolby", "qq_surround", "qq_dts_x", "kugou_viper_atmos" -> 60
    "jymaster", "qq_master", "qq_nac", "kugou_viper_master" -> 70
    else -> 0
}

internal fun isSpatialAudioLevel(level: String): Boolean =
    canonicalAudioQualityLevel(level) in setOf(
        "sky", "vivid", "dolby", "qq_surround", "qq_dts_x", "kugou_viper_atmos",
    )

internal fun isOriginalLibraryLevel(level: String): Boolean =
    level == "Navidrome 原音质" || level == "Emby 原音质"

internal fun downloadSatisfiesRequest(source: AudioSource, requested: AudioQuality,
    privateLibrary: Boolean = false): Boolean {
    if (requested == AudioQuality.AUTO || privateLibrary || isOriginalLibraryLevel(source.level)) return true
    if (canonicalAudioQualityLevel(source.level) == requested.value) return true
    if (source.level == "local" || source.level.isBlank()) return false
    if (isSpatialAudioLevel(requested.value) || isSpatialAudioLevel(source.level)) return false
    val actualRank = audioQualityRank(source.level)
    val requestedRank = audioQualityRank(requested.value)
    return actualRank > 0 && requestedRank > 0 && actualRank >= requestedRank
}

internal fun biliCacheSatisfiesOnlineRequest(candidate: AudioRequest, audio: AudioSource): Boolean {
    val actual = canonicalAudioQualityLevel(audio.level)
    if (candidate.quality != AudioQuality.AUTO) {
        return actual == candidate.quality.value
    }
    return if (candidate.supportsDolby) {
        actual == AudioQuality.DOLBY.value
    } else {
        actual == AudioQuality.HIRES.value
    }
}

internal fun cachedSatisfiesOnlineRequest(source: AudioSource, requested: AudioQuality, metered: Boolean = false,
    privateLibrary: Boolean = false): Boolean {
    if (source.preview || source.matched) return false
    if (privateLibrary || isOriginalLibraryLevel(source.level)) return true
    if (canonicalAudioQualityLevel(source.level) == requested.value) return true
    if (requested == AudioQuality.AUTO) {
        return metered && !isSpatialAudioLevel(source.level) &&
            audioQualityRank(source.level) >= audioQualityRank(AudioQuality.LOSSLESS.value)
    }
    if (isSpatialAudioLevel(requested.value) || isSpatialAudioLevel(source.level)) return false
    val actualRank = audioQualityRank(source.level)
    val requestedRank = audioQualityRank(requested.value)
    return actualRank > 0 && requestedRank > 0 && actualRank >= requestedRank
}

/** Keep alternate recordings and automatic Vivid bytes separate from the regular request. */
internal fun sourceCacheKey(requestKey: String, source: AudioSource, autoVivid: Boolean = false): String = when {
    source.preview -> "$requestKey:preview:${source.clipStartMs}"
    autoVivid -> "$requestKey:match:vivid:${source.md5.takeIf { it.matches(Regex("[a-fA-F0-9]{32}")) }.orEmpty()}"
    source.source == "bilibili" && source.trackIdentity.isNotBlank() -> "$requestKey:match:bili:${source.trackIdentity}"
    source.matched -> "$requestKey:match:${source.cacheIdentity}"
    source.source.startsWith("lx:") -> {
        val pluginId = source.lxSourceId.orEmpty()
        val level = source.level.lowercase(Locale.ROOT).ifBlank { "default" }
        "$requestKey:match:lx:$pluginId:$level"
    }
    else -> requestKey
}
