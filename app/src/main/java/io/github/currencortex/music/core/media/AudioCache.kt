package io.github.currencortex.music.core.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.AudioSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

interface AudioCacheStore {
    fun validateLocalUri(uri: Uri)
    fun rememberedSourceKey(requestKey: String): String?
    fun completePreviewKey(requestKey: String): String?
    fun rememberSelection(requestKey: String, sourceKey: String)
    fun rememberSource(key: String, source: AudioSource)
    fun completeSource(key: String): AudioSource?
    fun completeSourcesForPrefix(songPrefix: String): List<Pair<String, AudioSource>>
}

/** One process owner, private disk storage, and no account headers on CDN requests. */
@androidx.annotation.OptIn(UnstableApi::class)
class AudioCache(context: Context, directory: File,
    client: OkHttpClient = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build(),
    initialMaxBytes: Long = DEFAULT_MAX_BYTES, initialCapacityReady: Boolean = true,
    requestHeaders: (okhttp3.HttpUrl) -> Map<String, String> = { emptyMap() },
    cencKeyProvider: (String) -> ByteArray? = { null }) : java.io.Closeable, AudioCacheStore {
    init { require(initialMaxBytes > 0) { "Audio cache capacity must be positive" } }
    // This is reclaimable playback cache, never the user's explicit downloads directory.
    // Defer accounting until outside SimpleCache's lock to avoid lock inversion on eviction.
    private val evicted = AtomicBoolean(false)
    private val evictor = DynamicLruCacheEvictor(initialMaxBytes, { evicted.set(true) }) {
        playlistRevision.update { it + 1 }
    }
    private val cacheDelegate = lazy { SimpleCache(directory, evictor, StandaloneDatabaseProvider(context.applicationContext)) }
    private val cache get() = cacheDelegate.value
    private val mediaClient = client.newBuilder().addNetworkInterceptor { chain ->
        val request = chain.request()
        val additions = requestHeaders(request.url)
        val prepared = if (additions.isEmpty()) request else request.newBuilder().apply {
            additions.forEach { (name, value) -> header(name, value) }
        }.build()
        chain.proceed(prepared)
    }.build()
    private val networkUpstream = OkHttpDataSource.Factory(mediaClient)
    private val upstream: DataSource.Factory = QishuiCencDataSource.Factory(networkUpstream, cencKeyProvider)
    private val appContext = context.applicationContext
    private val localAware = DefaultDataSource.Factory(context.applicationContext, upstream)
    private val writers = ConcurrentHashMap<CacheWriter, String>()
    private val writeGate = AudioCacheWriteGate()
    private val writeLock = Mutex()
    private val cacheTrackLock = Mutex()
    private val usageLock = Any()
    private var usageInitialized = false
    private val cachedKeys = mutableSetOf<String>()
    private val capacityReady = CompletableDeferred<Unit>().apply { if (initialCapacityReady) complete(Unit) }
    val bytes = MutableStateFlow(0L)
    /** Cached track count, for the storage page. */
    val entries = MutableStateFlow(0)
    val maxBytes = MutableStateFlow(initialMaxBytes)
    val clearing = MutableStateFlow(false)
    private fun recordingUpstream(
        streamGuard: AudioCacheWriteGate.StreamGuard? = null,
    ): DataSource.Factory = DataSource.Factory {
        val delegate = upstream.createDataSource()
        object : DataSource {
            override fun addTransferListener(transferListener: TransferListener) = delegate.addTransferListener(transferListener)
            override fun open(dataSpec: DataSpec): Long {
                val openedLength = delegate.open(dataSpec)
                val key = dataSpec.key?.takeIf { it.startsWith(PREFIX) }
                if (key != null && capacityReady.isCompleted &&
                    streamGuard?.isInvalidated != true && !clearing.value && !writeGate.isRemoving(key)) {
                    val totalLength = resolveTotalContentLength(dataSpec, openedLength, delegate.responseHeaders)
                    if (totalLength > 0L) {
                        runCatching { recordContentLengthIfMissing(key, totalLength, streamGuard) }
                    }
                }
                return openedLength
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int) = delegate.read(buffer, offset, length)
            override fun getUri(): Uri? = delegate.uri
            override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders
            override fun close() = delegate.close()
        }
    }
    private fun cachedFactory(
        block: Boolean = false,
        cacheOnly: Boolean = false,
        streamGuard: AudioCacheWriteGate.StreamGuard? = null,
    ): CacheDataSource.Factory {
        val gatedCache = if (cacheOnly) cache else writeGate.wrapCache(cache, streamGuard)
        val rawSinkFactory = if (cacheOnly) null
            else CacheDataSink.Factory().setCache(cache).setFragmentSize(CACHE_FRAGMENT_BYTES)
        val gatedSinkFactory = rawSinkFactory?.let { writeGate.wrapDataSinkFactory(it, streamGuard) }
        return CacheDataSource.Factory()
            .setCache(gatedCache)
            .setCacheWriteDataSinkFactory(gatedSinkFactory)
            .setUpstreamDataSourceFactory(if (cacheOnly) null else recordingUpstream(streamGuard))
            .setFlags(if (block) CacheDataSource.FLAG_BLOCK_ON_CACHE else CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** Called on the resolver's IO dispatcher; the provider enforces current URI read access. */
    override fun validateLocalUri(uri: Uri) {
        require(uri.scheme == "content" && !uri.authority.isNullOrBlank()) { "本地音频地址无效" }
        if (uri.authority == "media") return
        require(android.provider.DocumentsContract.isDocumentUri(appContext, uri)) { "本地音频地址无效" }
        appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { }
            ?: throw java.io.FileNotFoundException("无法读取本地音频，请重新选择文件夹")
    }

    // MV and room URLs have no custom key and bypass the audio cache entirely.
    val dataSourceFactory = DataSource.Factory { object : DataSource {
        private var delegate: DataSource? = null
        private var activeKey: String? = null
        private var activeStreamGuard: AudioCacheWriteGate.StreamGuard? = null
        private var invalidatedKey: String? = null
        private val listeners = mutableListOf<TransferListener>()
        override fun addTransferListener(listener: TransferListener) { listeners += listener; delegate?.addTransferListener(listener) }
        override fun open(dataSpec: DataSpec): Long {
            val key = dataSpec.key?.takeIf { it.startsWith(PREFIX) }
            activeKey = key
            if (key != invalidatedKey) invalidatedKey = null
            val cacheOnlyUri = dataSpec.uri.scheme == "cache"
            if (key != null && cacheOnlyUri && !capacityReady.isCompleted) awaitCapacityReady()
            val bypassCache = key != null && !cacheOnlyUri &&
                (clearing.value || invalidatedKey == key || writeGate.isRemoving(key))
            val guard = if (key != null && !cacheOnlyUri && !bypassCache && capacityReady.isCompleted) {
                writeGate.registerStream(key)
            } else null
            activeStreamGuard = guard
            val cacheBlocked = bypassCache || guard?.isInvalidated == true
            if (key != null && !cacheOnlyUri && !cacheBlocked && capacityReady.isCompleted &&
                dataSpec.length == C.LENGTH_UNSET.toLong() &&
                ContentMetadata.getContentLength(cache.getContentMetadata(key)) == C.LENGTH_UNSET.toLong()) {
                runCatching { ensureContentLengthKnown(key, dataSpec.uri, dataSpec.position, guard) }
            }
            val source = if (key != null && capacityReady.isCompleted) {
                if (cacheOnlyUri) cachedFactory(cacheOnly = true).createDataSource()
                else if (cacheBlocked || guard?.isInvalidated == true) {
                    guard?.release()
                    activeStreamGuard = null
                    if (guard?.isInvalidated == true) invalidatedKey = key
                    upstream.createDataSource()
                } else runCatching { cachedFactory(streamGuard = guard).createDataSource() }.getOrElse {
                    guard?.release()
                    activeStreamGuard = null
                    upstream.createDataSource()
                }
            } else localAware.createDataSource()
            delegate = source; listeners.forEach(source::addTransferListener)
            return try { source.open(dataSpec) } catch (e: IOException) {
                val invalidatedDuringOpen = guard?.isInvalidated == true || (key != null && writeGate.isRemoving(key))
                if (cacheOnlyUri || (e !is Cache.CacheException && !invalidatedDuringOpen)) {
                    throw e
                }
                runCatching { source.close() }
                if (guard != null) {
                    if (guard.isInvalidated && key != null) invalidatedKey = key
                    guard.release()
                    activeStreamGuard = null
                }
                val fallback = upstream.createDataSource()
                delegate = fallback; listeners.forEach(fallback::addTransferListener)
                fallback.open(dataSpec)
            }
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = checkNotNull(delegate).read(buffer, offset, length)
        override fun getUri(): Uri? = delegate?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()
        override fun close() {
            val key = activeKey
            val guard = activeStreamGuard
            try { delegate?.close() } finally {
                delegate = null
                activeStreamGuard = null
                if (guard != null) {
                    if (guard.isInvalidated && key != null) invalidatedKey = key
                    guard.release()
                }
                key?.takeIf { capacityReady.isCompleted }?.let { closedKey ->
                    runCatching { forgetRedirect(closedKey); updateUsage(closedKey) }
                }
                activeKey = null
            }
        }
    } }

    private val playIndex = CachePlayIndex(directory)
    internal val playlistRevision = MutableStateFlow(0L)

    // Mark actual playback before the last span arrives. A preload has no play marker.
    internal suspend fun recordCachedPlay(key: String, song: Song) = withContext(Dispatchers.IO) {
        capacityReady.await()
        if (!key.startsWith(PREFIX) || song.video) return@withContext
        val startSeq = writeGate.currentSequence()
        if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext
        val prefix = key.substringBefore(":${song.id}:") + ":${song.id}:"
        if (!key.startsWith(prefix)) return@withContext
        val time = System.currentTimeMillis()
        synchronized(playIndex) {
            if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext
            runCatching { playIndex.record(prefix, song, time) }
        }
        synchronized(cache) {
            if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext
            cache.applyContentMetadataMutations(key, ContentMetadataMutations()
                .set("cm.audio.song", ApiJson.encodeToString(song))
                .set("cm.audio.playedAt", time))
        }
        playlistRevision.update { it + 1 }
    }

    internal suspend fun playlist(history: List<Song> = emptyList(), queue: List<Song> = emptyList(),
        lookupListening: suspend (Set<String>) -> Map<String, ListeningHistorySong> = { emptyMap() },
        prefix: (Song) -> String): List<CachedPlay> = withContext(Dispatchers.IO) {
        capacityReady.await()
        val indexed = playIndex.snapshot()
        val recent = history.groupBy { it.id }
        val queued = queue.groupBy { it.id }
        val keys = cache.keys.toList()
        fun legacyId(key: String): Long? = key.takeIf { it.startsWith(PREFIX) }
            ?.removePrefix(PREFIX)?.substringAfter(':')?.substringBefore(':')?.toLongOrNull()
        val legacyKeys = keys.mapNotNull(::legacyId).filter { it > 0 }.distinct()
            .associateWith { listeningHistorySong(Song(it, "")).key }
        val listening = lookupListening(legacyKeys.values.toSet())
        recentCachedPlays(keys.asSequence().mapNotNull { key ->
            if (!key.startsWith(PREFIX)) return@mapNotNull null
            val spans = cache.getCachedSpans(key)
            if (spans.isEmpty()) return@mapNotNull null
            val id = legacyId(key) ?: return@mapNotNull null
            val metadata = cache.getContentMetadata(key)
            val source = cachedSource(key)
            val preview = source?.preview == true || ":preview:" in key
            val length = ContentMetadata.getContentLength(metadata)
            val complete = !preview && source != null && length > 0 && cache.isCached(key, 0, length)
            val encoded = metadata.get("cm.audio.song", "").orEmpty()
            val saved = if (encoded.isEmpty()) null else runCatching { ApiJson.decodeFromString<Song>(encoded) }.getOrNull()
            fun matches(song: Song) = song.id == id && !song.video &&
                runCatching { key.startsWith(prefix(song)) }.getOrDefault(false)
            // Recover old unlabelled cache entries without listing arbitrary queue preloads.
            val played = indexed[key.substringBefore(":$id:") + ":$id:"]
            val song = played?.song?.takeIf(::matches) ?: saved?.takeIf(::matches)
                ?: recent[id]?.firstOrNull(::matches)
                ?: queued[id]?.firstOrNull { (complete || spans.sumOf { span -> span.length } > PRELOAD_BYTES) && matches(it) }
                ?: legacyKeys[id]?.let { listening[it] }?.let { old ->
                    // Old history uses the same stable NetEase ID for normal and cloud songs.
                    // Recover the identity from the current, account-scoped cache prefix.
                    val candidate = Song(id, old.name, old.artists, old.album, old.cover)
                    sequenceOf(candidate, candidate.copy(neteaseCloud = true)).firstOrNull(::matches)
                }
            if (song == null) return@mapNotNull null
            val time = played?.time ?: metadata.get("cm.audio.playedAt", 0L).takeIf { it > 0L }
                ?: spans.maxOf { it.lastTouchTimestamp }
            CachedPlay(song, time, complete, preview)
        })
    }

    fun refreshUsage() {
        awaitCapacityReady()
        synchronized(usageLock) {
            cachedKeys.clear()
            cache.keys.filterTo(cachedKeys) { cache.getCachedSpans(it).any { span -> span.length > 0 } }
            usageInitialized = true
            bytes.value = cache.cacheSpace
            entries.value = cachedKeys.size
        }
    }

    suspend fun setMaxBytes(value: Long) = writeLock.withLock {
        withContext(Dispatchers.IO) {
            require(value > 0) { "Audio cache capacity must be positive" }
            maxBytes.value = value
            try {
                evictor.setMaxBytes(cache, value)
                capacityReady.complete(Unit)
                refreshUsage()
            } finally {
                capacityReady.complete(Unit)
            }
        }
    }
    private fun updateUsage(key: String) {
        synchronized(usageLock) {
            if (!capacityReady.isCompleted) return
            // An LRU write can remove another track, not only the key being written.
            if (!usageInitialized || evicted.getAndSet(false)) refreshUsage()
            if (cache.getCachedSpans(key).any { it.length > 0 }) cachedKeys.add(key) else cachedKeys.remove(key)
            bytes.value = cache.cacheSpace
            entries.value = cachedKeys.size
        }
    }
    fun cachedSource(key: String): AudioSource? {
        awaitCapacityReady()
        return runCatching {
            cache.getContentMetadata(key).get(SOURCE, "")?.takeIf { it.isNotBlank() }?.let { ApiJson.decodeFromString<AudioSource>(it) }
        }.getOrNull()
    }
    override fun rememberedSourceKey(requestKey: String): String? = runCatching {
        awaitCapacityReady()
        cache.getContentMetadata(requestKey).get("cm.audio.matchedKey", "")
            ?.takeIf { it.startsWith("$requestKey:match:") || it.startsWith("$requestKey:preview:") }
    }.getOrNull()
    override fun completePreviewKey(requestKey: String): String? = runCatching {
        awaitCapacityReady()
        cache.keys.asSequence().filter { it.startsWith("$requestKey:preview:") }
            .firstOrNull { completeSource(it)?.preview == true }
    }.getOrNull()

    override fun rememberSelection(requestKey: String, sourceKey: String) {
        awaitCapacityReady()
        synchronized(cache) {
            if (clearing.value || writeGate.isRemoving(requestKey) || writeGate.isRemoving(sourceKey)) return
            cache.applyContentMetadataMutations(requestKey, ContentMetadataMutations()
                .set("cm.audio.matchedKey", sourceKey.takeUnless { it == requestKey }.orEmpty()))
        }
    }
    override fun rememberSource(key: String, source: AudioSource) {
        awaitCapacityReady()
        synchronized(cache) {
            if (clearing.value || writeGate.isRemoving(key)) return
            val old = cachedSource(key)
            if (old != null && (old.level != source.level || old.sampleRate != source.sampleRate || old.channelCount != source.channelCount ||
                    !old.format.equals(source.format, ignoreCase = true) || !old.md5.equals(source.md5, ignoreCase = true))) cache.removeResource(key)
            val metadata = ContentMetadataMutations().set(SOURCE, ApiJson.encodeToString(source.copy(url = "cache://audio/${key.substringAfter(PREFIX)}")))
            ContentMetadataMutations.setRedirectedUri(metadata, null)
            if (source.size > 0L && ContentMetadata.getContentLength(cache.getContentMetadata(key)) <= 0L) {
                val maxCachedEnd = cache.getCachedSpans(key).maxOfOrNull { it.position + it.length } ?: 0L
                if (source.size >= maxCachedEnd) {
                    ContentMetadataMutations.setContentLength(metadata, source.size)
                }
            }
            cache.applyContentMetadataMutations(key, metadata)
        }
        updateUsage(key)
    }
    override fun completeSource(key: String): AudioSource? = runCatching {
        awaitCapacityReady()
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        if (length > 0 && cache.isCached(key, 0, length)) cachedSource(key) else null
    }.getOrNull()
    override fun completeSourcesForPrefix(songPrefix: String): List<Pair<String, AudioSource>> = runCatching {
        awaitCapacityReady()
        cache.keys.asSequence()
            .filter { it.startsWith(songPrefix) }
            .mapNotNull { candidateKey -> completeSource(candidateKey)?.let { candidateKey to it } }
            .toList()
    }.getOrDefault(emptyList())
    fun cachedBytes(key: String, length: Long): Long {
        awaitCapacityReady()
        return cache.getCachedBytes(key, 0, length)
    }
    private fun forgetRedirect(key: String) {
        synchronized(cache) {
            if (clearing.value || writeGate.isRemoving(key)) return
            if (ContentMetadata.getRedirectedUri(cache.getContentMetadata(key)) == null) return
            val metadata = ContentMetadataMutations()
            ContentMetadataMutations.setRedirectedUri(metadata, null)
            cache.applyContentMetadataMutations(key, metadata)
        }
    }

    private fun recordContentLengthIfMissing(
        key: String,
        totalLength: Long,
        streamGuard: AudioCacheWriteGate.StreamGuard? = null,
    ) {
        if (totalLength <= 0L) return
        synchronized(cache) {
            if (clearing.value || streamGuard?.isInvalidated == true || writeGate.isRemoving(key)) return
            if (ContentMetadata.getContentLength(cache.getContentMetadata(key)) > 0L) return
            val maxCachedEnd = cache.getCachedSpans(key).maxOfOrNull { it.position + it.length } ?: 0L
            if (totalLength < maxCachedEnd) return
            val metadata = ContentMetadataMutations()
            ContentMetadataMutations.setContentLength(metadata, totalLength)
            cache.applyContentMetadataMutations(key, metadata)
        }
    }

    private fun ensureContentLengthKnown(
        key: String,
        uri: Uri,
        position: Long = 0L,
        streamGuard: AudioCacheWriteGate.StreamGuard? = null,
    ) {
        if (clearing.value || streamGuard?.isInvalidated == true || writeGate.isRemoving(key)) return
        if (ContentMetadata.getContentLength(cache.getContentMetadata(key)) > 0L) return
        // Only needed when opening a partially cached resource whose opening bytes are already on
        // disk: CacheDataSource serves the cached prefix without opening upstream, so it would
        // return LENGTH_UNSET unless exo_len is present in SimpleCache metadata.
        if (cache.getCachedLength(key, position, 1L) <= 0L) return
        val knownSize = cachedSource(key)?.size?.takeIf { it > 0L }
        if (knownSize != null) {
            val maxCachedEnd = cache.getCachedSpans(key).maxOfOrNull { it.position + it.length } ?: 0L
            if (knownSize >= maxCachedEnd) {
                recordContentLengthIfMissing(key, knownSize, streamGuard)
                return
            }
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        val probe = networkUpstream.createDataSource()
        try {
            val probeSpec = DataSpec.Builder().setUri(uri).setPosition(0L).setLength(1L).build()
            val openedLength = probe.open(probeSpec)
            val totalLength = resolveTotalContentLength(probeSpec, openedLength, probe.responseHeaders)
            if (totalLength > 0L) {
                recordContentLengthIfMissing(key, totalLength, streamGuard)
            }
        } finally {
            runCatching { probe.close() }
        }
    }

    /** Read only the contiguous cached prefix, with no upstream even if a span is evicted. Call on IO. */
    internal suspend fun readPreloadedPrefix(audio: ResolvedAudio): ByteArray? {
        if (!capacityReady.isCompleted || clearing.value || !audio.key.startsWith(PREFIX)) return null
        val length = cache.getCachedLength(audio.key, 0, PRELOAD_BYTES)
        if (length <= 0) return null
        val bytes = ByteArray(length.toInt())
        val reader = CacheDataSource.Factory().setCache(cache).createDataSource()
        try {
            reader.open(DataSpec.Builder().setUri(audio.source.url).setKey(audio.key).setLength(length).build())
            var offset = 0
            while (offset < bytes.size) {
                currentCoroutineContext().ensureActive()
                val count = reader.read(bytes, offset, bytes.size - offset)
                if (count <= 0) return null
                offset += count
            }
            return bytes
        } finally {
            reader.close()
        }
    }

    private suspend fun runCacheWriter(
        key: String,
        url: String,
        position: Long = 0L,
        length: Long = C.LENGTH_UNSET.toLong(),
        startSeq: Long = writeGate.currentSequence(),
    ): Boolean {
        if (clearing.value || writeGate.isBlocked(key, startSeq)) return false
        val guard = writeGate.registerStream(key, sinceSequence = startSeq)
        if (guard.isInvalidated) {
            guard.release()
            return false
        }
        val spec = DataSpec.Builder().setUri(url).setKey(key).setPosition(position).setLength(length).build()
        val writer = CacheWriter(cachedFactory(block = true, streamGuard = guard).createDataSource(), spec, null, null)
        writers[writer] = key
        try {
            coroutineScope {
                val task = async(Dispatchers.IO) {
                    try { writer.cache() } catch (e: IOException) {
                        // A cancelled blocking writer may report InterruptedIOException.
                        currentCoroutineContext().ensureActive()
                        if (clearing.value || guard.isInvalidated || writeGate.isBlocked(key, startSeq)) return@async
                        throw e
                    }
                }
                try { task.await() } finally {
                    // await is cancellable even while the blocking CDN reader is still running.
                    writer.cancel()
                    withContext(NonCancellable) { task.join() }
                }
            }
            return !clearing.value && !guard.isInvalidated && !writeGate.isBlocked(key, startSeq)
        } finally {
            writers.remove(writer)
            guard.release()
            runCatching { forgetRedirect(key) }
            updateUsage(key)
        }
    }

    // Releasing the only hole can drop all metadata before the first span arrives.
    private fun releaseProbe(key: String, probe: CacheSpan, source: AudioSource, startSeq: Long) {
        synchronized(cache) {
            val before = cache.getContentMetadata(key)
            cache.releaseHoleSpan(probe)
            if (clearing.value || writeGate.isBlocked(key, startSeq) ||
                !cache.getContentMetadata(key).get(SOURCE, "").isNullOrEmpty()) return
            val restored = ContentMetadataMutations().set(SOURCE,
                ApiJson.encodeToString(source.copy(url = "cache://audio/${key.substringAfter(PREFIX)}")))
            val length = ContentMetadata.getContentLength(before)
            if (length > 0) ContentMetadataMutations.setContentLength(restored, length)
            cache.applyContentMetadataMutations(key, restored)
            before.get("cm.audio.song", "")?.takeIf { it.isNotEmpty() }?.let { song ->
                cache.applyContentMetadataMutations(key, ContentMetadataMutations()
                    .set("cm.audio.song", song).set("cm.audio.playedAt", before.get("cm.audio.playedAt", 0L)))
            }
        }
    }

    /** Fill uncached ranges of the actively playing track so offline/replay playback works seamlessly. */
    suspend fun cacheFullTrack(key: String, source: AudioSource): Boolean {
        capacityReady.await()
        val startSeq = writeGate.currentSequence()
        if (clearing.value || !key.startsWith(PREFIX) || writeGate.isBlocked(key, startSeq)) return false
        if (source.preview || source.url.startsWith("cache://") ||
            source.url.startsWith("content://") || source.url.startsWith("file://")) return false
        if (completeSource(key) != null) return true
        val initialLimit = maxBytes.value
        if (initialLimit != UNLIMITED_BYTES && source.size > 0L && source.size > initialLimit) return false
        return cacheTrackLock.withLock {
            withContext(Dispatchers.IO) {
                if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext false
                if (completeSource(key) != null) return@withContext true
                var contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(key))
                if (contentLength <= 0L) {
                    delay(500)
                    if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext false
                    contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(key))
                }
                if (contentLength <= 0L && source.size > 0L) contentLength = source.size
                if (contentLength > 0L && maxBytes.value != UNLIMITED_BYTES && contentLength > maxBytes.value) {
                    return@withContext false
                }
                if (contentLength <= 0L) {
                    val probe = runCatching { cache.startReadWriteNonBlocking(key, 0L, 1L) }.getOrNull()
                        ?: return@withContext false
                    if (!probe.isCached) releaseProbe(key, probe, source, startSeq)
                    if (!runCacheWriter(key, source.url, 0L, C.LENGTH_UNSET.toLong(), startSeq)) return@withContext false
                    return@withContext completeSource(key) != null
                }
                for (pass in 0 until 4) {
                    currentCoroutineContext().ensureActive()
                    if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext false
                    if (completeSource(key) != null) return@withContext true
                    var pos = 0L
                    var sawLockedSpan = false
                    while (pos < contentLength) {
                        currentCoroutineContext().ensureActive()
                        if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext false
                        val cached = cache.getCachedLength(key, pos, contentLength - pos)
                        if (cached > 0L) {
                            pos += cached
                            continue
                        }
                        val holeLen = (-cached).coerceAtLeast(1L).coerceAtMost(contentLength - pos)
                        val holeEnd = pos + holeLen
                        val probe = runCatching { cache.startReadWriteNonBlocking(key, pos, 1L) }.getOrNull()
                        if (probe == null) {
                            // Span is currently locked by foreground ExoPlayer; skip ahead and cache the rest.
                            sawLockedSpan = true
                            pos = minOf(holeEnd, pos + CACHE_FRAGMENT_BYTES)
                            continue
                        }
                        if (probe.isCached) {
                            pos += probe.length.coerceAtLeast(1L)
                            continue
                        }
                        releaseProbe(key, probe, source, startSeq)
                        val writeLen = if (holeEnd == contentLength) C.LENGTH_UNSET.toLong() else holeEnd - pos
                        if (!runCacheWriter(key, source.url, pos, writeLen, startSeq)) return@withContext false
                        val refreshedLen = ContentMetadata.getContentLength(cache.getContentMetadata(key))
                        if (refreshedLen > 0L) contentLength = refreshedLen
                        pos = holeEnd
                    }
                    if (completeSource(key) != null) return@withContext true
                    if (!sawLockedSpan) break
                    delay(2_500)
                }
                completeSource(key) != null
            }
        }
    }

    /** Only the next track's opening bytes, not a background whole-library download. */
    suspend fun preload(key: String, source: AudioSource, limit: Long = PRELOAD_BYTES) {
        capacityReady.await()
        val startSeq = writeGate.currentSequence()
        if (clearing.value || writeGate.isBlocked(key, startSeq)) return
        writeLock.withLock {
        withContext(Dispatchers.IO) {
            if (clearing.value || writeGate.isBlocked(key, startSeq)) return@withContext
            if (source.url.startsWith("cache://") || source.url.startsWith("content://") || source.url.startsWith("file://")) return@withContext
            runCacheWriter(key, source.url, 0L, limit, startSeq)
        }
        }
    }

    private fun removeResourceAndMetadata(key: String) {
        cache.removeResource(key)
        // SimpleCache.removeResource only deletes committed spans; acquiring and releasing a hole
        // span triggers CachedContentIndex.maybeRemove so unlocked metadata-only keys are purged too.
        if (cache.getCachedSpans(key).isEmpty()) {
            runCatching {
                cache.startReadWriteNonBlocking(key, 0L, 1L)?.let { span ->
                    if (!span.isCached) cache.releaseHoleSpan(span)
                }
            }
        }
    }

    /**
     * Removes all cached renditions and play-index records matching any prefix in [prefixes].
     * Coordinates with active playback [CacheDataSource] sinks and explicit [CacheWriter]s so
     * in-flight streams stop writing spans for removed tracks without interrupting playback.
     * Returns the number of distinct prefixes (tracks) that had cached data or index entries removed.
     */
    suspend fun removeTracks(prefixes: Set<String>): Int {
        val valid = prefixes.filter { it.isNotBlank() }.toSet()
        if (valid.isEmpty()) return 0
        capacityReady.await()
        return withContext(Dispatchers.IO) {
            val removal = writeGate.beginRemoval(valid)
            try {
                writers.forEach { (writer, writerKey) ->
                    if (matchesAnyPrefix(writerKey, valid)) writer.cancel()
                }
                cacheTrackLock.withLock {
                    writeLock.withLock {
                        if (clearing.value) return@withContext 0
                        writeGate.abortMatching(valid)
                        val matchingKeys = cache.keys.filter { key -> matchesAnyPrefix(key, valid) }
                        matchingKeys.forEach(::removeResourceAndMetadata)
                        val removedIndex = synchronized(playIndex) { playIndex.removeAll(valid) }
                        val matchedPrefixes = valid.count { prefix -> matchingKeys.any { it.startsWith(prefix) } }
                        val removedTracks = maxOf(matchedPrefixes, removedIndex)
                        if (matchingKeys.isNotEmpty() || removedIndex > 0) {
                            refreshUsage()
                            playlistRevision.update { it + 1 }
                        }
                        removedTracks
                    }
                }
            } finally {
                removal.close()
            }
        }
    }

    suspend fun clear() {
        capacityReady.await()
        withContext(Dispatchers.IO) {
            clearing.value = true
            var clearScope: AutoCloseable? = null
            try {
                clearScope = writeGate.beginClear()
                writers.keys.forEach(CacheWriter::cancel)
                cacheTrackLock.withLock {
                    writeLock.withLock {
                        writeGate.abortAll()
                        synchronized(playIndex) { playIndex.clear() }
                        cache.keys.toList().forEach(::removeResourceAndMetadata)
                        refreshUsage()
                        playlistRevision.update { it + 1 }
                    }
                }
            } finally {
                clearScope?.close()
                clearing.value = false
            }
        }
    }
    override fun close() {
        writers.keys.forEach(CacheWriter::cancel)
        if (cacheDelegate.isInitialized()) cache.release()
    }
    private fun awaitCapacityReady() {
        if (!capacityReady.isCompleted) runBlocking { capacityReady.await() }
    }
    companion object {
        const val DEFAULT_MAX_BYTES = 1024L * 1024 * 1024
        const val UNLIMITED_BYTES = Long.MAX_VALUE
        const val PRELOAD_BYTES = 2L * 1024 * 1024
        internal const val CACHE_FRAGMENT_BYTES = 1024L * 1024
        private const val PREFIX = "cm-audio-v1:"
        private const val SOURCE = "cm.audio.source"
        fun songKeyPrefix(server: String, accountId: Long, songId: Long, providerIdentity: String = "netease"): String {
            val provider = if (providerIdentity == "currentmusic") "" else "|$providerIdentity"
            val scope = MessageDigest.getInstance("SHA-256").digest("${server.trimEnd('/')}|$accountId$provider".toByteArray())
                .joinToString("") { "%02x".format(it) }
            return "$PREFIX$scope:$songId:"
        }
        fun songKeyPrefix(request: AudioRequest): String = request.songPrefix
        fun songKeyPrefix(song: Song, server: String, accountId: Long, providerIdentity: String = "netease"): String =
            songKeyPrefix(server, accountId, song.id, providerIdentity)
        internal fun matchesAnyPrefix(key: String, prefixes: Set<String>): Boolean =
            prefixes.any { prefix -> prefix.isNotBlank() && key.startsWith(prefix) }
        fun key(server: String, accountId: Long, songId: Long, quality: AudioQuality, providerIdentity: String = "netease",
            supportsDolby: Boolean = false): String {
            val preference = if (quality == AudioQuality.AUTO && supportsDolby) ":prefer-dolby" else ""
            return "${songKeyPrefix(server, accountId, songId, providerIdentity)}${quality.value}$preference"
        }

        internal fun parseDocumentSize(contentRange: String?): Long {
            val raw = contentRange?.trim()?.takeIf { it.isNotEmpty() } ?: return C.LENGTH_UNSET.toLong()
            val match = CONTENT_RANGE_WITH_SIZE.matchEntire(raw) ?: return C.LENGTH_UNSET.toLong()
            return match.groupValues[1].toLongOrNull()?.takeIf { it > 0L } ?: C.LENGTH_UNSET.toLong()
        }

        internal fun resolveTotalContentLength(
            dataSpec: DataSpec,
            openedLength: Long,
            responseHeaders: Map<String, List<String>>,
        ): Long = resolveTotalContentLength(dataSpec.position, dataSpec.length, openedLength, responseHeaders)

        internal fun resolveTotalContentLength(
            requestPosition: Long,
            requestLength: Long,
            openedLength: Long,
            responseHeaders: Map<String, List<String>>,
        ): Long {
            val contentRange = responseHeaders.entries
                .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                ?.value?.firstOrNull()
            val documentSize = parseDocumentSize(contentRange)
            if (documentSize > 0L) return documentSize
            if (requestLength == C.LENGTH_UNSET.toLong() && openedLength > 0L) {
                return requestPosition + openedLength
            }
            if (requestPosition == 0L && contentRange.isNullOrBlank()) {
                val contentLength = responseHeaders.entries
                    .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
                    ?.value?.firstOrNull()?.trim()?.toLongOrNull()
                if (contentLength != null && contentLength > 0L &&
                    (requestLength == C.LENGTH_UNSET.toLong() || contentLength > requestLength)) {
                    return contentLength
                }
            }
            return C.LENGTH_UNSET.toLong()
        }

        private val CONTENT_RANGE_WITH_SIZE = Regex("""bytes\s+(?:\d+-\d+|\*)/(\d+)""", RegexOption.IGNORE_CASE)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class DynamicLruCacheEvictor(initialMaxBytes: Long,
    private val onSpanRemoved: () -> Unit, private val changed: () -> Unit) : CacheEvictor {
    @Volatile private var maxBytes = initialMaxBytes
    private val leastRecentlyUsed = java.util.TreeSet<CacheSpan> { left, right ->
        val delta = left.lastTouchTimestamp.compareTo(right.lastTouchTimestamp)
        if (delta != 0) delta else left.compareTo(right)
    }
    private var currentSize = 0L

    fun setMaxBytes(cache: Cache, value: Long) {
        synchronized(cache) {
            maxBytes = value
            evictCache(cache, 0L)
        }
    }
    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() = Unit
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) evictCache(cache, length)
    }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.add(span)
        currentSize += span.length
        evictCache(cache, 0L)
        changed()
    }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        leastRecentlyUsed.remove(span)
        currentSize -= span.length
        onSpanRemoved()
        changed()
    }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        leastRecentlyUsed.remove(oldSpan)
        leastRecentlyUsed.add(newSpan)
    }
    private fun evictCache(cache: Cache, requiredSpace: Long) {
        while (exceedsLimit(requiredSpace) && leastRecentlyUsed.isNotEmpty()) {
            cache.removeSpan(leastRecentlyUsed.first())
        }
    }
    private fun exceedsLimit(requiredSpace: Long) = when {
        maxBytes == Long.MAX_VALUE -> false
        requiredSpace > maxBytes -> true
        else -> currentSize > maxBytes - requiredSpace
    }
}

/**
 * Coordinates [AudioCache.removeTracks] and [AudioCache.clear] with active playback
 * [CacheDataSource] streams and [CacheDataSink] writers so removing a track's cache
 * cannot race with in-flight or subsequent writes from an already-playing stream.
 *
 * Lock ordering (strict DAG, deadlock-free):
 *   cacheTrackLock -> writeLock -> sinkLock -> synchronized(cache) -> gateLock
 *   synchronized(playIndex) -> gateLock
 * [gateLock] is never held while invoking delegate I/O, [sinkLock], or [Cache] methods.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class AudioCacheWriteGate {
    private val gateLock = Any()
    private val removingCounts = mutableMapOf<String, Int>()
    private var clearingAllCount = 0
    private var sequence = 0L
    private var clearingSequence = 0L
    private var evictedSequenceFloor = 0L
    private val removedPrefixSequence = LinkedHashMap<String, Long>()
    private val activeGuards = LinkedHashSet<StreamGuard>()
    private val activeSinks = LinkedHashSet<GatedDataSink>()

    fun currentSequence(): Long = synchronized(gateLock) { sequence }

    fun isRemoving(key: String): Boolean = synchronized(gateLock) {
        isRemovingLocked(key)
    }

    fun isBlocked(key: String, sinceSequence: Long): Boolean = synchronized(gateLock) {
        isBlockedLocked(key, sinceSequence)
    }

    private fun isRemovingLocked(key: String): Boolean {
        if (clearingAllCount > 0) return true
        return removingCounts.keys.any { prefix -> key.startsWith(prefix) }
    }

    private fun isBlockedLocked(key: String, sinceSequence: Long): Boolean {
        if (isRemovingLocked(key)) return true
        if (clearingSequence > sinceSequence) return true
        if (sinceSequence < evictedSequenceFloor) return true
        return removedPrefixSequence.entries.any { (prefix, removedAt) ->
            removedAt > sinceSequence && key.startsWith(prefix)
        }
    }

    private fun recordRemovedPrefixLocked(prefix: String, seq: Long) {
        removedPrefixSequence.remove(prefix)
        removedPrefixSequence[prefix] = seq
        while (removedPrefixSequence.size > MAX_TRACKED_REMOVED_PREFIXES) {
            val iterator = removedPrefixSequence.entries.iterator()
            val oldest = iterator.next()
            if (oldest.value > evictedSequenceFloor) {
                evictedSequenceFloor = oldest.value
            }
            iterator.remove()
        }
    }

    fun registerStream(key: String, sinceSequence: Long? = null): StreamGuard {
        return synchronized(gateLock) {
            val blocked = if (sinceSequence != null) {
                isBlockedLocked(key, sinceSequence)
            } else {
                isRemovingLocked(key)
            }
            val guard = StreamGuard(key, initiallyInvalidated = blocked)
            if (!blocked) {
                activeGuards.add(guard)
            }
            guard
        }
    }

    fun wrapDataSinkFactory(
        delegateFactory: DataSink.Factory,
        streamGuard: StreamGuard? = null,
    ): DataSink.Factory = DataSink.Factory {
        wrapDataSink(delegateFactory.createDataSink(), streamGuard)
    }

    fun wrapDataSink(
        delegate: DataSink,
        streamGuard: StreamGuard? = null,
    ): GatedDataSink = GatedDataSink(delegate, streamGuard)

    fun wrapCache(
        delegate: Cache,
        streamGuard: StreamGuard? = null,
    ): Cache = GatedCache(delegate, streamGuard)

    fun beginRemoval(prefixes: Set<String>): AutoCloseable {
        val valid = prefixes.filter { it.isNotBlank() }.toSet()
        if (valid.isEmpty()) return AutoCloseable { }
        val matchingSinks = synchronized(gateLock) {
            sequence++
            val seq = sequence
            valid.forEach { prefix ->
                removingCounts[prefix] = (removingCounts[prefix] ?: 0) + 1
                recordRemovedPrefixLocked(prefix, seq)
            }
            activeGuards.forEach { guard ->
                if (AudioCache.matchesAnyPrefix(guard.key, valid)) {
                    guard.invalidate()
                }
            }
            activeSinks.filter { sink ->
                val key = sink.activeKey
                key != null && AudioCache.matchesAnyPrefix(key, valid)
            }.onEach(GatedDataSink::markAborted)
        }
        matchingSinks.forEach(GatedDataSink::abort)
        val closed = AtomicBoolean(false)
        return AutoCloseable {
            if (!closed.compareAndSet(false, true)) return@AutoCloseable
            synchronized(gateLock) {
                valid.forEach { prefix ->
                    val next = (removingCounts[prefix] ?: 0) - 1
                    if (next <= 0) removingCounts.remove(prefix) else removingCounts[prefix] = next
                }
            }
        }
    }

    fun abortMatching(prefixes: Set<String>) {
        val valid = prefixes.filter { it.isNotBlank() }.toSet()
        if (valid.isEmpty()) return
        val matchingSinks = synchronized(gateLock) {
            activeGuards.forEach { guard ->
                if (AudioCache.matchesAnyPrefix(guard.key, valid)) {
                    guard.invalidate()
                }
            }
            activeSinks.filter { sink ->
                val key = sink.activeKey
                key != null && AudioCache.matchesAnyPrefix(key, valid)
            }.onEach(GatedDataSink::markAborted)
        }
        matchingSinks.forEach(GatedDataSink::abort)
    }

    fun beginClear(): AutoCloseable {
        val allSinks = synchronized(gateLock) {
            sequence++
            clearingAllCount++
            clearingSequence = sequence
            evictedSequenceFloor = 0L
            removedPrefixSequence.clear()
            activeGuards.forEach(StreamGuard::invalidate)
            activeSinks.toList().onEach(GatedDataSink::markAborted)
        }
        allSinks.forEach(GatedDataSink::abort)
        val closed = AtomicBoolean(false)
        return AutoCloseable {
            if (!closed.compareAndSet(false, true)) return@AutoCloseable
            synchronized(gateLock) {
                clearingAllCount = (clearingAllCount - 1).coerceAtLeast(0)
            }
        }
    }

    fun abortAll() {
        val allSinks = synchronized(gateLock) {
            activeGuards.forEach(StreamGuard::invalidate)
            activeSinks.toList().onEach(GatedDataSink::markAborted)
        }
        allSinks.forEach(GatedDataSink::abort)
    }

    internal inner class StreamGuard internal constructor(
        val key: String,
        initiallyInvalidated: Boolean,
    ) {
        @Volatile
        private var invalidated: Boolean = initiallyInvalidated

        val isInvalidated: Boolean
            get() = invalidated

        internal fun invalidate() {
            invalidated = true
        }

        fun release() {
            synchronized(gateLock) {
                activeGuards.remove(this)
            }
        }
    }

    internal inner class GatedDataSink internal constructor(
        private val delegate: DataSink,
        private val streamGuard: StreamGuard? = null,
    ) : DataSink {
        private val sinkLock = Any()
        @Volatile private var aborted = streamGuard?.isInvalidated == true
        private var delegateOpen = false
        internal var activeKey: String? = streamGuard?.key

        val isAborted: Boolean
            get() = aborted || streamGuard?.isInvalidated == true

        override fun open(dataSpec: DataSpec) {
            openForKey(dataSpec.key) { delegate.open(dataSpec) }
        }

        internal fun openForKey(key: String?, openDelegate: () -> Unit) {
            synchronized(sinkLock) {
                if (aborted || streamGuard?.isInvalidated == true) {
                    aborted = true
                    return
                }
                val resolvedKey = key ?: streamGuard?.key
                val allowed = synchronized(gateLock) {
                    if (aborted || streamGuard?.isInvalidated == true) {
                        false
                    } else if (clearingAllCount > 0 || (resolvedKey != null && isRemovingLocked(resolvedKey))) {
                        false
                    } else {
                        activeKey = resolvedKey
                        activeSinks.add(this)
                        true
                    }
                }
                if (!allowed) {
                    aborted = true
                    return
                }
                try {
                    openDelegate()
                    delegateOpen = true
                } catch (t: Throwable) {
                    synchronized(gateLock) { activeSinks.remove(this) }
                    throw t
                }
            }
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            synchronized(sinkLock) {
                if (aborted || streamGuard?.isInvalidated == true || !delegateOpen) return
                delegate.write(buffer, offset, length)
            }
        }

        override fun close() {
            synchronized(sinkLock) {
                try {
                    if (delegateOpen) {
                        delegateOpen = false
                        delegate.close()
                    }
                } finally {
                    synchronized(gateLock) { activeSinks.remove(this) }
                }
            }
        }

        internal fun markAborted() {
            aborted = true
        }

        internal fun abort() {
            aborted = true
            synchronized(sinkLock) {
                try {
                    if (delegateOpen) {
                        delegateOpen = false
                        runCatching { delegate.close() }
                    }
                } finally {
                    synchronized(gateLock) { activeSinks.remove(this) }
                }
            }
        }
    }

    internal inner class GatedCache internal constructor(
        private val delegate: Cache,
        private val streamGuard: StreamGuard? = null,
    ) : Cache by delegate {
        private fun isWriteBlocked(key: String): Boolean =
            streamGuard?.isInvalidated == true || isRemoving(key)

        override fun startReadWriteNonBlocking(key: String, position: Long, length: Long): CacheSpan? {
            if (isWriteBlocked(key)) return null
            val span = delegate.startReadWriteNonBlocking(key, position, length) ?: return null
            if (isWriteBlocked(key)) {
                if (!span.isCached) delegate.releaseHoleSpan(span)
                return null
            }
            return span
        }

        @Throws(InterruptedException::class, Cache.CacheException::class)
        override fun startReadWrite(key: String, position: Long, length: Long): CacheSpan {
            if (isWriteBlocked(key)) {
                throw Cache.CacheException("Cache write blocked by removal")
            }
            val span = delegate.startReadWrite(key, position, length)
            if (isWriteBlocked(key)) {
                if (!span.isCached) delegate.releaseHoleSpan(span)
                throw Cache.CacheException("Cache write blocked by removal")
            }
            return span
        }

        @Throws(Cache.CacheException::class)
        override fun applyContentMetadataMutations(key: String, mutations: ContentMetadataMutations) {
            synchronized(delegate) {
                if (isWriteBlocked(key)) return
                delegate.applyContentMetadataMutations(key, mutations)
            }
        }
    }

    private companion object {
        private const val MAX_TRACKED_REMOVED_PREFIXES = 1024
    }
}
