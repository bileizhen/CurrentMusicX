package io.github.currencortex.music.feature.mv

import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.data.kugou.KugouProtocol
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.data.qqmusic.withQqMvDeadline
import io.github.currencortex.music.feature.player.PlayerMvSource
import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

private suspend fun <T> attempt(block: suspend () -> T): T? = try {
    block()
} catch (cancel: CancellationException) { throw cancel }
catch (_: Exception) { null }

internal fun qqMvQuery(query: String): String {
    val text = query.trim()
    return if (text.codePointCount(0, text.length) <= 60) text
        else text.substring(0, text.offsetByCodePoints(0, 60)).trimEnd()
}

internal fun kugouMvTarget(target: String): Pair<String, Long> {
    val clean = target.trim().removePrefix("vid_")
    return if (clean.all { it.isDigit() }) "" to (clean.toLongOrNull() ?: 0L) else clean to 0L
}

internal suspend fun resolveTrackMvId(
    cached: String?,
    catalog: suspend () -> String?,
    detail: suspend () -> String?,
): String? = cached?.takeIf(String::isNotBlank)
    ?: attempt { catalog() }.also { currentCoroutineContext().ensureActive() }?.takeIf(String::isNotBlank)
    ?: detail().also { currentCoroutineContext().ensureActive() }?.takeIf(String::isNotBlank)

private suspend fun AppContainer.match(original: Song, source: MusicSource): Song? {
    if (source == original.musicSource) return original
    val query = "${original.name} ${original.artists}"
    val songs = when (source) {
        MusicSource.QQ_MUSIC -> qqMusic.search(qqMvQuery(query)).songs
        MusicSource.KUGOU -> kugou.search(query).songs
        MusicSource.NETEASE -> (musicRepository.search(query, backend = SearchBackend.NATIVE) as? AppResult.Success)?.value?.songs.orEmpty()
        else -> return null
    }
    return songs.filter { it.musicSource == source && original.matchesMvTrack(it) }
        .maxByOrNull { it.hasMv }
}

internal suspend fun AppContainer.mvStream(song: Song, limit: Int): PlayerMvSource? {
    val source = song.musicSource
    val cap = mvQualityLadder(source, limit).firstOrNull() ?: return null
    return when (source) {
        MusicSource.QQ_MUSIC -> {
            val id = resolveTrackMvId(song.qqMusic?.mvVid,
                catalog = { qqMusic.songMvs(song).firstOrNull()?.id },
                detail = { qqMusic.detail(song).qqMusic?.mvVid })
            val (tier, urls) = qqMusic.playbackMv(id ?: return null, cap) ?: return null
            PlayerMvSource(urls, "https://y.qq.com/", rendition = MvRendition(source, id, tier))
        }
        MusicSource.KUGOU -> {
            val id = resolveTrackMvId(
                cached = song.kugou?.mvHash?.takeIf(String::isNotBlank) ?: song.mv.takeIf { it > 0 }?.let { "vid_$it" },
                catalog = {
                    val mv = kugou.songMvs(song).firstOrNull()
                    mv?.hash?.takeIf(String::isNotBlank) ?: mv?.id?.takeIf { it > 0 }?.let { "vid_$it" }
                },
                detail = { kugou.detail(song).kugou?.mvHash },
            ) ?: return null
            val (tier, urls) = kugou.playbackMv(id, cap) ?: run {
                val (hash, videoId) = kugouMvTarget(id)
                val fallback = listOf(hash, if (videoId > 0) "vid_$videoId" else "").firstOrNull { it.isNotBlank() }
                fallback?.let { kugou.playbackMv(it, cap) } ?: return null
            }
            PlayerMvSource(urls, KugouProtocol.KUGOU_REFERER, userAgent = KugouProtocol.USER_AGENT,
                rendition = MvRendition(source, id, tier))
        }
        MusicSource.NETEASE -> {
            if (song.mv <= 0) return null
            for (tier in mvQualityLadder(source, cap)) {
                val url = attempt { libraryRepository.mvSource(song.mv, tier) } ?: continue
                return PlayerMvSource(url, "https://music.163.com/").copy(rendition = song.mvRendition(tier))
            }
            null
        }
        else -> null
    }
}

// Start the selected stream without waiting for every search or opening extra decoders.
internal suspend fun AppContainer.matchMv(song: Song, cap: Int, preferred: MusicSource?,
    publish: (List<PlayerMvSource>) -> Unit) = coroutineScope {
    if (song.musicSource !in mvProviders || song.neteaseCloud || song.video) return@coroutineScope
    val providers = mvProviders.keys.sortedByDescending { it == (preferred ?: song.musicSource) }
    raceMvSources(providers, cap, preferred, publish) { source ->
        withContext(Dispatchers.IO) {
            attempt { match(song, source)?.let { mvStream(it, cap) } }
        }
    }
}

internal suspend fun raceMvSources(providers: List<MusicSource>, cap: Int, preferred: MusicSource?,
    publish: (List<PlayerMvSource>) -> Unit, resolve: suspend (MusicSource) -> PlayerMvSource?) = coroutineScope {
    val results = kotlinx.coroutines.channels.Channel<Pair<MusicSource, PlayerMvSource?>>(providers.size)
    providers.forEach { source ->
        launch {
            val stream = try {
                withTimeoutOrNull(4200) {
                    if (source == MusicSource.QQ_MUSIC) withQqMvDeadline(4200) { resolve(source) }
                    else resolve(source)
                }
            }
            catch (cancel: CancellationException) { currentCoroutineContext().ensureActive(); null }
            catch (_: Exception) { null }
            results.send(source to stream)
        }
    }
    val ready = mutableListOf<PlayerMvSource>()
    var pending = providers.size
    var waitingForChoice = preferred in providers
    fun accept(result: Pair<MusicSource, PlayerMvSource?>) {
        val (source, stream) = result
        pending--
        if (source == preferred) waitingForChoice = false
        if (stream != null) ready.add(stream)
    }
    while (pending > 0 && (ready.isEmpty() || waitingForChoice)) accept(results.receive())
    if (ready.isEmpty()) return@coroutineScope
    fun score(stream: PlayerMvSource): MvSourceCandidate {
        val tier = requireNotNull(stream.rendition)
        return MvSourceCandidate(tier.source, tier.quality, stream.urls.first())
    }
    fun topAvailable() = ready.any {
        val candidate = score(it)
        candidate.source == preferred || (candidate.quality >= cap && !candidate.likelyMarked)
    }
    if (pending > 0 && !topAvailable()) {
        // One deadline for the whole grace window. A winning receive must always be counted.
        val deadline = async(start = CoroutineStart.UNDISPATCHED) { delay(180) }
        try {
            while (pending > 0 && !topAvailable()) {
                val result = select<Pair<MusicSource, PlayerMvSource?>?> {
                    deadline.onAwait { null }
                    results.onReceive { it }
                } ?: break
                accept(result)
            }
        } finally {
            deadline.cancel()
        }
    }
    val winner = ready.firstOrNull { it.rendition?.source == preferred }
        ?: chooseBestMvSource(ready.map(::score))?.let { best -> ready.first { score(it) == best } }
        ?: ready.first()
    ready.remove(winner)
    ready.add(0, winner)
    publish(ready.toList())
    // Later results are failovers only. Do not restart a playing video.
    while (pending > 0) {
        val size = ready.size
        accept(results.receive())
        if (ready.size != size) publish(ready.toList())
    }
}
