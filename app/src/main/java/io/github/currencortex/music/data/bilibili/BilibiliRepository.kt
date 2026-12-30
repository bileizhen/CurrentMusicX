// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.bilibili

import android.content.Context
import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.core.alt.BiliPlayback
import io.github.currencortex.music.core.alt.BiliSessionStore
import io.github.currencortex.music.core.alt.BiliWbi
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.library.CatalogEntry
import io.github.currencortex.music.data.library.CatalogPage
import io.github.currencortex.music.data.qqmusic.decodeHtmlEntities
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.CommentSort
import io.github.currencortex.music.data.song.NeteaseComment
import io.github.currencortex.music.data.song.NeteaseCommentUser
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongCommentsPage
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.data.song.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class BilibiliSearchPage(val songs: List<Song>, val total: Int, val hasMore: Boolean,
    val title: String = "", val cover: String = "", val description: String = "",
    val owned: Boolean = false)

data class BiliHome(val picks: List<Song>, val chart: List<Song>, val latest: List<Song>)
data class BiliFolder(val id: Long, val name: String, val count: Int, val selected: Boolean,
    val cover: String = "", val season: Boolean = false) {
    fun playlist(created: Boolean) = io.github.currencortex.music.data.library.Playlist(
        if (season) -id else id, name, "", cover, "bilibili", 0L, count, emptyList(),
        nativeOwned = created, remoteId = route, nativeSubscribed = !created)
    val route get() = if (season) "bili/season/$id" else "bili/folder/$id"
}
data class BiliFolders(val rows: List<BiliFolder>, val more: Boolean)
data class BiliCreatorPage(val creator: BiliPlayback.Creator, val songs: List<Song>, val more: Boolean)
fun Song.biliCreatorRoute(): String = "bili/creator/" + (artistIds.firstOrNull { it > 0 }?.toString()
    ?: externalIds.bilibiliBvid.orEmpty())
data class BiliVideoState(val revision: Long, val liked: Boolean? = null, val favorite: Boolean? = null)
data class BiliFolderSelection(val aid: Long, val folders: List<BiliFolder>)

// Only an explicitly filled heart can request removal. A late refresh must not invert a tap.
internal fun biliLikeTarget(displayed: Boolean?, desired: Boolean? = null) = desired ?: (displayed != true)

/** Search endpoints return highlighted HTML text. Strip tags first so an escaped "<" survives. */
internal fun biliSearchText(value: String): String =
    value.replace(Regex("<[^>]*>"), "").decodeHtmlEntities().trim()

internal fun parseBiliFolders(data: JsonObject, requireFavState: Boolean): List<BiliFolder> =
    (data["list"] as? JsonArray).orEmpty().map { entry ->
        val row = entry.jsonObject
        val selected = row["fav_state"]?.jsonPrimitive?.intOrNull
        if (requireFavState && selected == null) throw ApiException(ErrorKind.Parse, userMessage = "无法确认收藏状态，请刷新")
        val rawCover = row["cover"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val cover = when {
            rawCover.startsWith("//") -> "https:$rawCover"
            rawCover.startsWith("http://") -> rawCover.replaceFirst("http://", "https://")
            else -> rawCover
        }
        BiliFolder(
            id = row.getValue("id").jsonPrimitive.long,
            name = row.getValue("title").jsonPrimitive.content,
            count = row["media_count"]?.jsonPrimitive?.intOrNull ?: 0,
            selected = selected == 1,
            cover = cover,
        )
    }

internal fun parseBiliFolderOwned(route: String, info: JsonObject?, currentMid: Long?): Boolean {
    if (!route.startsWith("bili/folder/") || currentMid == null || currentMid <= 0L) return false
    val ownerMid = (info?.get("upper") as? JsonObject)?.get("mid")?.jsonPrimitive?.longOrNull
        ?: info?.get("mid")?.jsonPrimitive?.longOrNull
    return ownerMid == currentMid
}

internal fun biliBatchDelResources(aids: List<Long>): String =
    aids.filter { it > 0L }.distinct().joinToString(",") { "$it:2" }

internal fun biliFolderDealParams(
    aid: Long,
    original: List<BiliFolder>,
    selected: Set<Long>,
    csrf: String,
): Map<String, String>? {
    val previous = original.filter { it.selected }.map { it.id }.toSet()
    if (previous == selected) return null
    return linkedMapOf(
        "rid" to aid.toString(),
        "type" to "2",
        "add_media_ids" to (selected - previous).joinToString(","),
        "del_media_ids" to (previous - selected).joinToString(","),
        "platform" to "web",
        "csrf" to csrf,
    )
}

internal suspend fun guardedBiliCommentWrite(
    revision: Long, currentRevision: () -> Long, lookupAid: () -> String, post: (String) -> Boolean,
): Boolean {
    suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        if (currentRevision() != revision) throw ApiException(ErrorKind.Unauthorized,
            userMessage = "哔哩哔哩账号已切换，请刷新后重试")
    }
    checkOwner()
    val aid = lookupAid()
    // A blocking metadata lookup can finish after the initiating job has been cancelled.
    checkOwner()
    val result = post(aid)
    checkOwner()
    return result
}

private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it.toInt() and 255) }

internal class BiliSubtitleCache(private val directory: File) {
    private fun index(bvid: String) = File(directory, digest(bvid) + ".cid")

    fun knownCid(bvid: String) = read(index(bvid))?.takeIf { (it.toLongOrNull() ?: 0L) > 0 }

    // Persist language labels only. Signed download URLs expire and must be requested afresh.
    private fun catalog(bvid: String, cid: String) = File(directory, digest("${bvid}_$cid") + ".tracks")
    fun rememberTracks(bvid: String, cid: String, tracks: Map<String, String>) {
        if (tracks.isNotEmpty()) write(catalog(bvid, cid), buildJsonObject {
            tracks.forEach { (code, label) -> put(code, label) }
        }.toString())
    }
    fun tracks(bvid: String, cid: String): Map<String, String> = runCatching {
        val text = read(catalog(bvid, cid)) ?: return emptyMap()
        Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }.getOrDefault(emptyMap())

    private fun lyrics(bvid: String, cid: String, preferCjk: Boolean, code: String): File {
        val key = if (code.isEmpty()) "${bvid}_${cid}_${if (preferCjk) "cjk" else "latin"}"
            else "${bvid}_${cid}_track_$code"
        return File(directory, digest(key) + ".lrc")
    }

    private fun read(file: File) = runCatching { file.readText().takeIf(String::isNotBlank) }.getOrNull()

    // Old cache files can contain untimed continuation lines after a timed caption.
    private val captionStart = Regex("""^\[\d+:\d{2}\.\d{2}]""")
    private fun readLyrics(file: File): String? {
        val raw = read(file) ?: return null
        if (raw.lineSequence().none { it.isNotBlank() && !captionStart.containsMatchIn(it) }) return raw
        return buildString {
            for (line in raw.lineSequence()) {
                if (line.isBlank()) continue
                if (isNotEmpty()) append(if (captionStart.containsMatchIn(line)) '\n' else ' ')
                append(line.trim())
            }
        }
    }

    private fun write(file: File, value: String) {
        runCatching {
            directory.mkdirs()
            val temp = File.createTempFile("lyrics-", ".tmp", directory)
            try {
                temp.writeText(value)
                temp.renameTo(file)
            } finally { temp.delete() }
        }
    }

    fun rememberDefault(bvid: String, cid: String) {
        if ((cid.toLongOrNull() ?: 0L) > 0 && read(index(bvid)) != cid) write(index(bvid), cid)
    }

    suspend fun load(bvid: String, explicitCid: String?, preferCjk: Boolean,
        lookupDefault: () -> String?, code: String = "", fetch: suspend (String) -> String?): String? {
        val part = explicitCid?.takeIf(String::isNotBlank)
        // An explicit part must never replace the default part of a multi-part video.
        val known = part ?: knownCid(bvid)
        if (known != null) readLyrics(lyrics(bvid, known, preferCjk, code))?.let { return it }
        val cid = part ?: lookupDefault()?.also { rememberDefault(bvid, it) } ?: return null
        val file = lyrics(bvid, cid, preferCjk, code)
        if (cid != known) readLyrics(file)?.let { return it }
        return fetch(cid)?.takeIf(String::isNotBlank)?.also { write(file, it) }
    }
}

class BilibiliRepository(context: Context, private val session: BiliSessionStore, storageSuffix: String = "",
    private val subtitleCode: (Song) -> String = { "" }) {
    private val lyricsCache = BiliSubtitleCache(File(context.applicationContext.cacheDir, "lyrics-bilibili$storageSuffix"))
    private val http = okhttp3.OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
    private val videoStates = MutableStateFlow<Map<Long, BiliVideoState>>(emptyMap())
    val states = videoStates.asStateFlow()
    private val libraryRevision = MutableStateFlow(0L)
    val changes = libraryRevision.asStateFlow()
    private val writes = Mutex()
    @Volatile
    var captureDefaultFolderMirror: () -> ((Song, Boolean) -> Unit)? = { null }
    private val defaultFolderLock = Any()
    private var cachedDefaultFolderKey: Pair<Long, Long>? = null
    private var cachedDefaultFolderId: Long? = null
    private val deferredMirrorLock = Any()

    private fun resolveDefaultFolderId(cookie: String, revision: Long): Long? {
        val mid = session.profile?.mid ?: return null
        val key = revision to mid
        synchronized(defaultFolderLock) {
            if (cachedDefaultFolderKey == key && cachedDefaultFolderId != null) {
                return cachedDefaultFolderId
            }
        }
        val firstId = runCatching {
            val data = api("/x/v3/fav/folder/created/list?up_mid=$mid&pn=1&ps=1&platform=web", cookie)
            (data["list"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.longOrNull
        }.getOrNull()
        if (firstId != null && firstId > 0L && session.isSameAuthSession(revision)) {
            synchronized(defaultFolderLock) {
                cachedDefaultFolderKey = key
                cachedDefaultFolderId = firstId
            }
        }
        return firstId
    }

    /**
     * A favorite change whose effect on the default folder could not be confirmed at write time,
     * because the default-folder lookup failed. [capture] pins the aggregate callback (and thus the
     * project session) from the moment of the original favorite operation, so a change captured
     * under one CurrentMusic account is never replayed into another account's favorites.
     * [touched] records which folders changed so the change can be judged once the default
     * folder is known: addToFolders/removeFromFolder store the target folder set with
     * [selected] = true/false and [wasSelectedIds] = null; saveFolders stores the folders whose
     * membership flipped with [wasSelectedIds] = the pre-write selected ids.
     */
    private data class DeferredBiliMirror(
        val song: Song,
        val revision: Long,
        val capture: (Song, Boolean) -> Unit,
        val touched: Set<Long>,
        val selected: Boolean?,
        val wasSelectedIds: Set<Long>?,
    )
    private val deferredMirrors = mutableListOf<DeferredBiliMirror>()

    private fun deferredMirrorRevision(): Long = synchronized(deferredMirrorLock) {
        deferredMirrors.firstOrNull()?.revision ?: -1L
    }

    /**
     * Drops deferred mirrors captured under a previous Bilibili session so a new account
     * never receives the old account's favorite changes.
     */
    private fun dropStaleDeferredMirrors() {
        val current = session.revision.value
        synchronized(deferredMirrorLock) {
            deferredMirrors.removeAll { it.revision != current }
        }
    }

    private fun queueDeferredMirror(
        song: Song,
        revision: Long,
        capture: (Song, Boolean) -> Unit,
        touched: Set<Long>,
        selected: Boolean?,
        wasSelectedIds: Set<Long>?,
    ) {
        synchronized(deferredMirrorLock) {
            val existingIndex = deferredMirrors.indexOfFirst { it.song.id == song.id }
            if (existingIndex >= 0) {
                val existing = deferredMirrors[existingIndex]
                val merged = mergeDeferredMirror(existing, touched, selected, wasSelectedIds)
                if (merged != null) {
                    deferredMirrors[existingIndex] = merged
                } else {
                    // A later write that no longer concerns the folders of the earlier deferred
                    // change must not discard it: keep the earlier intent untouched.
                    return@synchronized
                }
            } else {
                deferredMirrors += DeferredBiliMirror(song, revision, capture, touched, selected, wasSelectedIds)
            }
        }
        libraryRevision.update { it + 1 }
    }

    /**
     * Merges a later deferred change into an earlier one for the same track. Returns null when
     * the later change does not overlap the folders of the earlier deferred change, in which
     * case the earlier intent must survive untouched — only a change that actually concerns the
     * previously touched folders (or a saveFolders snapshot superseding it) may replace it.
     */
    private fun mergeDeferredMirror(
        existing: DeferredBiliMirror,
        touched: Set<Long>,
        selected: Boolean?,
        wasSelectedIds: Set<Long>?,
    ): DeferredBiliMirror? {
        // saveFolders form (explicit before-snapshot) supersedes / absorbs earlier entries.
        if (wasSelectedIds != null) {
            return DeferredBiliMirror(
                existing.song, existing.revision, existing.capture,
                touched, selected, wasSelectedIds,
            )
        }
        if (existing.wasSelectedIds != null) {
            // Earlier entry has a full snapshot; a later add/remove only overrides it when it
            // targets a folder the snapshot says changed, otherwise keep the snapshot.
            if (touched.none { it in existing.touched }) return null
            val base = existing.wasSelectedIds.toMutableSet()
            touched.forEach { folder ->
                if (selected == true) base += folder else base -= folder
            }
            return DeferredBiliMirror(
                existing.song, existing.revision, existing.capture,
                existing.touched + touched, selected, base.toSet(),
            )
        }
        // Both are add/remove forms: merge only on overlapping folders.
        if (touched.none { it in existing.touched }) return null
        return DeferredBiliMirror(
            existing.song, existing.revision, existing.capture,
            existing.touched + touched, selected, wasSelectedIds,
        )
    }

    /** A successful write for a track supersedes any deferred intent still queued for it. */
    private fun clearDeferredMirror(songId: Long) {
        synchronized(deferredMirrorLock) {
            deferredMirrors.removeAll { it.song.id == songId }
        }
    }

    /**
     * Caller must hold [writes]. Replays deferred mirrors only after the default folder has been
     * confirmed, and only for changes that actually concern that folder; entries whose default
     * relationship cannot be decided yet stay queued.
     */
    private fun flushDeferredMirrorsLocked(cookie: String) {
        dropStaleDeferredMirrors()
        val revision = deferredMirrorRevision()
        if (revision < 0L || !session.isSameAuthSession(revision)) return
        val defaultId = resolveDefaultFolderId(cookie, revision) ?: return
        val decisions = synchronized(deferredMirrorLock) {
            val items = deferredMirrors.filter { it.revision == revision }
            val replay = mutableListOf<Pair<DeferredBiliMirror, Boolean>>()
            val keep = mutableListOf<DeferredBiliMirror>()
            items.forEach { item ->
                val outcome = deferredOutcome(item, defaultId)
                if (outcome == null) {
                    keep += item
                } else {
                    replay += item to outcome
                }
            }
            deferredMirrors.clear()
            deferredMirrors += keep
            replay
        }
        decisions.forEach { (item, selected) -> item.capture(item.song, selected) }
    }

    private fun deferredOutcome(item: DeferredBiliMirror, defaultFolderId: Long): Boolean? {
        if (item.wasSelectedIds == null) {
            if (defaultFolderId !in item.touched) return null
            return item.selected
        }
        if (defaultFolderId !in item.touched) return null
        return !item.wasSelectedIds.contains(defaultFolderId)
    }

    /** Serialized with folder writes via [writes] so a background flush can never race a
     *  foreground write that supersedes a queued intent (e.g. reblocking clear-then-replay). */
    internal suspend fun flushDeferredMirror(cookie: String) {
        writes.withLock { flushDeferredMirrorsLocked(cookie) }
    }

    private val audioCapabilitiesLock = Any()
    private val audioCapabilitiesCache = object : LinkedHashMap<String, BiliPlayback.AudioCapabilities>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, BiliPlayback.AudioCapabilities>?,
        ): Boolean = size > 32
    }
    private val aidCacheLock = Any()
    private val aidCache = object : LinkedHashMap<String, Long>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 512
    }

    private fun rememberAid(bvid: String, aid: Long?) {
        if (aid != null && aid > 0L && bvid.matches(BVID)) {
            synchronized(aidCacheLock) { aidCache[bvid] = aid }
        }
    }

    private fun resolveAid(song: Song, cookie: String): Long {
        val bvid = requireBvid(song)
        synchronized(aidCacheLock) { aidCache[bvid] }?.let { return it }
        val resolved = BiliPlayback.videoInfo(bvid, cookie)?.aid?.toLongOrNull()
            ?: runCatching { api("/x/web-interface/view?bvid=$bvid", cookie)["aid"]?.jsonPrimitive?.longOrNull }.getOrNull()
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "无法获取视频信息，请重试")
        rememberAid(bvid, resolved)
        return resolved
    }

    private fun capabilityKey(bvid: String, cid: String?, identity: String): String =
        "$identity:$bvid:${cid.orEmpty()}"

    private fun rememberCapabilities(bvid: String, cid: String, identity: String, value: BiliPlayback.AudioCapabilities) {
        synchronized(audioCapabilitiesLock) {
            audioCapabilitiesCache[capabilityKey(bvid, cid, identity)] = value
            audioCapabilitiesCache[capabilityKey(bvid, null, identity)] = value
        }
    }

    fun cachedAudioCapabilities(song: Song): BiliPlayback.AudioCapabilities? {
        val bvid = song.externalIds.bilibiliBvid?.takeIf { it.matches(BVID) } ?: return null
        val identity = session.audioIdentity
        val cid = song.externalIds.bilibiliCid?.takeIf(String::isNotBlank)
        synchronized(audioCapabilitiesLock) {
            return audioCapabilitiesCache[capabilityKey(bvid, cid, identity)]
                ?: audioCapabilitiesCache[capabilityKey(bvid, null, identity)]
        }
    }

    private fun api(path: String, cookie: String, form: Map<String, String>? = null): JsonObject {
        val request = okhttp3.Request.Builder().url("https://api.bilibili.com$path")
            .header("Referer", "https://www.bilibili.com/")
            .header("User-Agent", USER_AGENT)
        if (cookie.isNotBlank()) request.header("Cookie", cookie)
        if (form != null) {
            request.header("Origin", "https://www.bilibili.com")
            val body = okhttp3.FormBody.Builder()
            form.forEach { (key, value) -> body.add(key, value) }
            request.post(body.build())
        }
        return http.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw ApiException(ErrorKind.Network)
            val root = Json.parseToJsonElement(response.body?.string() ?: throw ApiException(ErrorKind.Parse)).jsonObject
            val code = root["code"]?.jsonPrimitive?.intOrNull
            if (code == -101 || code == -111) throw ApiException(ErrorKind.Unauthorized, userMessage = "请重新登录哔哩哔哩")
            if (code != 0) {
                val message = when (code) {
                    11203 -> "收藏夹已满，无法继续添加"
                    10003 -> "该视频不存在或已被删除"
                    -403 -> "没有权限操作该收藏夹"
                    else -> root["message"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
                        ?: "哔哩哔哩请求失败，请稍后重试"
                }
                throw ApiException(ErrorKind.Server, code ?: 0, message)
            }
            root["data"] as? JsonObject ?: JsonObject(emptyMap())
        }
    }

    private fun videoSong(row: JsonObject): Song? {
        val history = row["history"] as? JsonObject
        val bvid = (history?.get("bvid") ?: row["bvid"])?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.matches(BVID) } ?: return null
        val aid = row["aid"]?.jsonPrimitive?.longOrNull
            ?: history?.get("oid")?.jsonPrimitive?.longOrNull
            ?: row["id"]?.jsonPrimitive?.longOrNull?.takeIf { row["type"]?.jsonPrimitive?.intOrNull == 2 }
        rememberAid(bvid, aid)
        val title = row["title"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
        val owner = (row["owner"] ?: row["upper"]) as? JsonObject
        val author = (owner?.get("name") ?: row["author_name"])?.jsonPrimitive?.contentOrNull.orEmpty()
        val cover = (row["pic"] ?: row["cover"])?.jsonPrimitive?.contentOrNull.orEmpty()
        val mid = (owner?.get("mid") ?: row["author_mid"] ?: row["mid"])?.jsonPrimitive?.longOrNull
        return song(bvid, clean(title), author, secureUrl(cover), (row["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L, mid)
    }

    @Volatile private var homeSnapshot: Pair<Long, BiliHome>? = null

    suspend fun homeSection(route: String, revision: Long, refresh: Boolean): List<Song> {
        val cached = homeSnapshot?.takeIf { !refresh && it.first == revision }?.second
        val feed = cached ?: home(revision, 1)
        return when (route) {
            "bili/chart" -> feed.chart
            "bili/new" -> feed.latest
            else -> feed.picks
        }
    }

    suspend fun home(revision: Long, page: Int, rememberFeed: Boolean = true): BiliHome = withContext(Dispatchers.IO) {
        val cookie = session.cookieHeader()
        requireRevision(revision)
        fun music(data: JsonObject, key: String) = BiliMusicFeed.candidates(data, key)
            .mapNotNull(::videoSong).distinctBy(Song::id)
        val chart = async {
            runCatching { music(api("/x/web-interface/ranking/v2?rid=3&type=all", cookie), "list") }
                .getOrDefault(emptyList())
        }
        val latest = async {
            runCatching { music(api("/x/web-interface/newlist?rid=3&pn=$page&ps=30", cookie), "archives") }
                .getOrDefault(emptyList())
        }
        val personal = if (session.loggedIn) runCatching {
            val body = BiliWbi.get("/x/web-interface/wbi/index/top/feed/rcmd",
                mapOf("ps" to "20", "fresh_type" to "4", "feed_version" to "V8", "homepage_ver" to "1"), cookie)
            val data = body?.let { Json.parseToJsonElement(it).jsonObject["data"] as? JsonObject }
            if (data == null) emptyList() else music(data, "item")
        }.getOrDefault(emptyList()) else emptyList()
        val ranked = chart.await()
        val fresh = latest.await()
        val ordered = if (ranked.isEmpty()) ranked else {
            val start = ((page - 1) * 5) % ranked.size
            ranked.drop(start) + ranked.take(start)
        }
        val authors = mutableMapOf<String, Int>()
        val picks = (personal.take(6) + ordered.take(5) + fresh + ordered.drop(5))
            .distinctBy(Song::id).filter { song ->
                val count = authors.getOrDefault(song.artists, 0)
                authors[song.artists] = count + 1
                count < 2
            }.take(10)
        requireRevision(revision)
        if (picks.isEmpty()) throw ApiException(ErrorKind.Server, userMessage = "音乐推荐暂时无法加载")
        BiliHome(picks, ranked, fresh).also { if (rememberFeed) homeSnapshot = revision to it }
    }

    private fun publish(song: Song, value: BiliVideoState) {
        requireRevision(value.revision)
        videoStates.update { (it - song.id).entries.toList().takeLast(199).associate { it.toPair() } + (song.id to value) }
    }

    suspend fun refreshVideo(song: Song, revision: Long) = withContext(Dispatchers.IO) {
        if (!session.loggedIn) return@withContext
        val before = videoStates.value[song.id]
        val cookie = session.cookieHeader()
        requireRevision(revision)
        val data = api("/x/web-interface/archive/relation?bvid=${requireBvid(song)}", cookie)
        fun flag(name: String) = when (data[name]?.jsonPrimitive?.contentOrNull) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }
        writes.withLock {
            if (before === videoStates.value[song.id]) publish(song, BiliVideoState(revision, flag("like"), flag("favorite")))
        }
    }

    suspend fun toggleLike(song: Song, revision: Long, desiredLiked: Boolean? = null): Boolean = withContext(Dispatchers.IO) {
        writes.withLock {
            requireLoggedIn()
            val cookie = session.cookieHeader()
            val csrf = session.cookies["bili_jct"].orEmpty()
            requireRevision(revision)
            val bvid = requireBvid(song)
            val before = videoStates.value[song.id]?.takeIf { session.isSameAuthSession(it.revision) }
                ?: BiliVideoState(revision)
            val target = biliLikeTarget(before.liked, desiredLiked)
            requireRevision(revision)
            if (!BiliAuth.setLiked(cookie, bvid, target, csrf))
                throw ApiException(ErrorKind.Server, userMessage = "视频点赞操作失败，请重试")
            publish(song, before.copy(revision = revision, liked = target))
            target
        }
    }

    suspend fun folders(song: Song?, revision: Long): BiliFolderSelection = withContext(Dispatchers.IO) {
        requireLoggedIn()
        val cookie = session.cookieHeader()
        val mid = session.profile?.mid ?: throw ApiException(ErrorKind.Unauthorized)
        requireRevision(revision)
        val aid = if (song == null) 0L else {
            val bvid = requireBvid(song)
            BiliPlayback.videoInfo(bvid, cookie)?.aid?.toLongOrNull()
                ?: runCatching { api("/x/web-interface/view?bvid=$bvid", cookie)["aid"]?.jsonPrimitive?.longOrNull }.getOrNull()
                ?: throw ApiException(ErrorKind.NotFound, userMessage = "无法获取视频信息，请重试")
        }
        val query = if (aid > 0) "&rid=$aid&type=2" else ""
        val data = api("/x/v3/fav/folder/created/list-all?up_mid=$mid$query", cookie)
        val rows = parseBiliFolders(data, requireFavState = song != null)
        requireRevision(revision)
        BiliFolderSelection(aid, rows)
    }

    suspend fun playlists(page: Int, revision: Long, created: Boolean): BiliFolders = withContext(Dispatchers.IO) {
        val cookie = session.cookieHeader()
        val mid = session.profile?.mid ?: throw ApiException(ErrorKind.Unauthorized)
        requireRevision(revision)
        val path = if (created) "created" else "collected"
        val data = api("/x/v3/fav/folder/$path/list?up_mid=$mid&pn=$page&ps=20&platform=web", cookie)
        val rows = (data["list"] as? JsonArray).orEmpty().mapNotNull { element ->
            val item = element.jsonObject
            val id = item["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            BiliFolder(id, item["title"]?.jsonPrimitive?.contentOrNull ?: "收藏夹",
                item["media_count"]?.jsonPrimitive?.intOrNull ?: 0, false,
                secureUrl(item["cover"]?.jsonPrimitive?.contentOrNull.orEmpty()), item["type"]?.jsonPrimitive?.intOrNull == 21)
        }
        requireRevision(revision)
        if (page == 1 && created) {
            val firstId = rows.firstOrNull()?.id?.takeIf { it > 0L }
            synchronized(defaultFolderLock) {
                cachedDefaultFolderKey = revision to mid
                cachedDefaultFolderId = firstId
            }
        }
        val more = data["has_more"]?.jsonPrimitive?.booleanOrNull
            ?: ((data["count"]?.jsonPrimitive?.intOrNull ?: 0) > page * 20)
        BiliFolders(rows, more && rows.isNotEmpty())
    }

    suspend fun folderCount(revision: Long): Int = withContext(Dispatchers.IO) {
        val cookie = session.cookieHeader()
        val mid = session.profile?.mid ?: throw ApiException(ErrorKind.Unauthorized)
        requireRevision(revision)
        val created = api("/x/v3/fav/folder/created/list-all?up_mid=$mid", cookie)
        val createdCount = created["count"]?.jsonPrimitive?.intOrNull
            ?: (created["list"] as? JsonArray)?.size ?: 0
        val collectedCount = runCatching {
            val collected = api("/x/v3/fav/folder/collected/list?up_mid=$mid&pn=1&ps=1&platform=web", cookie)
            collected["count"]?.jsonPrimitive?.intOrNull
                ?: (collected["list"] as? JsonArray)?.size ?: 0
        }.getOrDefault(0)
        requireRevision(revision)
        createdCount + collectedCount
    }

    suspend fun refreshLibrary(revision: Long): Int {
        val count = folderCount(revision)
        homeSnapshot = null
        libraryRevision.update { it + 1 }
        return count
    }

    suspend fun createFolder(name: String, revision: Long): Long = withContext(Dispatchers.IO) {
        requireLoggedIn()
        val cookie = session.cookieHeader()
        val csrf = session.cookies["bili_jct"].orEmpty()
        requireRevision(revision)
        val data = api("/x/v3/fav/folder/add", cookie, mapOf("title" to name.trim(), "privacy" to "1", "csrf" to csrf))
        requireRevision(revision)
        libraryRevision.update { it + 1 }
        data.getValue("id").jsonPrimitive.long
    }

    suspend fun setLikedBatch(
        songs: List<Song>,
        liked: Boolean,
        revision: Long,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
    ): Int = withContext(Dispatchers.IO) {
        val targets = songs.filter { it.musicSource == MusicSource.BILIBILI }.distinctBy(::requireBvid)
        if (targets.isEmpty()) return@withContext 0
        writes.withLock {
            val (cookie, csrf) = synchronized(session) {
                requireRevision(revision)
                requireLoggedIn()
                session.cookieHeader() to session.cookies["bili_jct"].orEmpty()
            }
            targets.forEachIndexed { index, song ->
                currentCoroutineContext().ensureActive()
                requireRevision(revision)
                val bvid = requireBvid(song)
                if (!BiliAuth.setLiked(cookie, bvid, liked, csrf))
                    throw ApiException(ErrorKind.Server, userMessage = "视频点赞操作失败，请重试")
                val before = videoStates.value[song.id]?.takeIf { session.isSameAuthSession(it.revision) }
                    ?: BiliVideoState(revision)
                publish(song, before.copy(revision = revision, liked = liked))
                onProgress?.invoke(index + 1, targets.size)
            }
            captureDefaultFolderMirror()?.let { session.cookieHeader().let { ck -> flushDeferredMirrorsLocked(ck) } }
            targets.size
        }
    }

    suspend fun addToFolders(
        songs: List<Song>,
        folderIds: List<Long>,
        revision: Long,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
    ): Int = withContext(Dispatchers.IO) {
        val targets = songs.filter { it.musicSource == MusicSource.BILIBILI }.distinctBy(::requireBvid)
        val folders = folderIds.filter { it > 0L }.distinct()
        if (targets.isEmpty() || folders.isEmpty()) return@withContext 0
        val mirror = captureDefaultFolderMirror()
        writes.withLock {
            val (cookie, csrf) = synchronized(session) {
                requireRevision(revision)
                requireLoggedIn()
                session.cookieHeader() to session.cookies["bili_jct"].orEmpty()
            }
            val addIds = folders.joinToString(",")
            val defaultId = mirror?.let { resolveDefaultFolderId(cookie, revision) }
            val touchesDefault = defaultId != null && defaultId in folders
            val deferDefault = mirror != null && defaultId == null && folders.isNotEmpty()
            var completed = 0
            try {
                targets.forEach { song ->
                    currentCoroutineContext().ensureActive()
                    requireRevision(revision)
                    val aid = resolveAid(song, cookie)
                    requireRevision(revision)
                    api(
                        "/x/v3/fav/resource/deal",
                        cookie,
                        linkedMapOf(
                            "rid" to aid.toString(),
                            "type" to "2",
                            "add_media_ids" to addIds,
                            "del_media_ids" to "",
                            "platform" to "web",
                            "csrf" to csrf,
                        ),
                    )
                    val before = videoStates.value[song.id]?.takeIf { session.isSameAuthSession(it.revision) }
                        ?: BiliVideoState(revision)
                    publish(song, before.copy(revision = revision, favorite = true))
                    completed++
                    if (touchesDefault) {
                        clearDeferredMirror(song.id)
                        mirror?.invoke(song, true)
                    } else if (deferDefault) {
                        queueDeferredMirror(song, revision, mirror!!, folders.toSet(), true, null)
                    }
                    onProgress?.invoke(completed, targets.size)
                }
            } finally {
                if (completed > 0 && session.isSameAuthSession(revision)) libraryRevision.update { it + 1 }
            }
            if (completed > 0 && mirror != null) flushDeferredMirrorsLocked(cookie)
            completed
        }
    }

    suspend fun removeFromFolder(
        mediaId: Long,
        songs: List<Song>,
        revision: Long,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
    ): Int = withContext(Dispatchers.IO) {
        require(mediaId > 0L)
        val targets = songs.filter { it.musicSource == MusicSource.BILIBILI }.distinctBy(::requireBvid)
        if (targets.isEmpty()) return@withContext 0
        val mirror = captureDefaultFolderMirror()
        writes.withLock {
            val (cookie, csrf) = synchronized(session) {
                requireRevision(revision)
                requireLoggedIn()
                session.cookieHeader() to session.cookies["bili_jct"].orEmpty()
            }
            val resolved = targets.map { song ->
                currentCoroutineContext().ensureActive()
                requireRevision(revision)
                song to resolveAid(song, cookie)
            }
            val defaultId = mirror?.let { resolveDefaultFolderId(cookie, revision) }
            val touchesDefault = defaultId != null && defaultId == mediaId
            val deferDefault = mirror != null && defaultId == null
            var completed = 0
            try {
                resolved.chunked(BATCH_DEL_CHUNK_SIZE).forEach { chunk ->
                    currentCoroutineContext().ensureActive()
                    requireRevision(revision)
                    val resources = biliBatchDelResources(chunk.map { it.second })
                    try {
                        api(
                            "/x/v3/fav/resource/batch-del",
                            cookie,
                            linkedMapOf(
                                "media_id" to mediaId.toString(),
                                "resources" to resources,
                                "platform" to "web",
                                "csrf" to csrf,
                            ),
                        )
                        completed += chunk.size
                        if (touchesDefault) {
                            chunk.forEach { (song, _) ->
                                clearDeferredMirror(song.id)
                                mirror?.invoke(song, false)
                            }
                        } else if (deferDefault) {
                            chunk.forEach { (song, _) ->
                                queueDeferredMirror(song, revision, mirror!!, setOf(mediaId), false, null)
                            }
                        }
                        onProgress?.invoke(completed, targets.size)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: ApiException) {
                        if (failure.kind in setOf(ErrorKind.Unauthorized, ErrorKind.Forbidden) ||
                            failure.status in setOf(-403, 10003)
                        ) throw failure
                        chunk.forEach { (song, aid) ->
                            currentCoroutineContext().ensureActive()
                            requireRevision(revision)
                            api(
                                "/x/v3/fav/resource/deal",
                                cookie,
                                linkedMapOf(
                                    "rid" to aid.toString(),
                                    "type" to "2",
                                    "add_media_ids" to "",
                                    "del_media_ids" to mediaId.toString(),
                                    "platform" to "web",
                                    "csrf" to csrf,
                                ),
                            )
                            completed++
                            if (touchesDefault) {
                                clearDeferredMirror(song.id)
                                mirror?.invoke(song, false)
                            } else if (deferDefault) {
                                queueDeferredMirror(song, revision, mirror!!, setOf(mediaId), false, null)
                            }
                            onProgress?.invoke(completed, targets.size)
                        }
                    }
                }
            } finally {
                if (completed > 0 && session.isSameAuthSession(revision)) libraryRevision.update { it + 1 }
            }
            if (completed > 0 && mirror != null) flushDeferredMirrorsLocked(cookie)
            completed
        }
    }

    suspend fun saveFolders(song: Song, original: BiliFolderSelection, selected: Set<Long>, revision: Long) =
        withContext(Dispatchers.IO) {
            val mirror = captureDefaultFolderMirror()
            writes.withLock {
                requireLoggedIn()
                val cookie = session.cookieHeader()
                val csrf = session.cookies["bili_jct"].orEmpty()
                requireRevision(revision)
                val params = biliFolderDealParams(original.aid, original.folders, selected, csrf)
                    ?: return@withLock
                api("/x/v3/fav/resource/deal", cookie, params)
                val before = videoStates.value[song.id]?.takeIf { session.isSameAuthSession(it.revision) }
                    ?: BiliVideoState(revision)
                publish(song, before.copy(revision = revision, favorite = selected.isNotEmpty()))
                libraryRevision.update { it + 1 }
                if (mirror != null) {
                    val defaultFolderId = resolveDefaultFolderId(cookie, revision)
                    if (defaultFolderId != null) {
                        val wasInDefault = original.folders.any { it.id == defaultFolderId && it.selected }
                        val nowInDefault = defaultFolderId in selected
                        if (wasInDefault != nowInDefault) {
                            // Only a write that actually decides the default-folder state for
                            // this track supersedes a queued deferred intent; a change confined
                            // to other folders leaves the earlier intent intact.
                            clearDeferredMirror(song.id)
                            mirror(song, nowInDefault)
                        }
                    } else {
                        // No default id available: record every folder whose membership changed
                        // plus the pre-write selection, so flush time can judge whether the
                        // (then known) default folder flipped.
                        val beforeIds = original.folders.filter { it.selected }.map { it.id }.toSet()
                        val changed = (beforeIds - selected) + (selected - beforeIds)
                        if (changed.isNotEmpty()) {
                            queueDeferredMirror(
                                song, revision, mirror, changed,
                                selected = null,
                                wasSelectedIds = beforeIds,
                            )
                        }
                    }
                }
                if (mirror != null) flushDeferredMirrorsLocked(cookie)
            }
        }

    suspend fun library(route: String, page: Int, revision: Long): BilibiliSearchPage = withContext(Dispatchers.IO) {
        requireLoggedIn()
        val cookie = session.cookieHeader()
        requireRevision(revision)
        val data = when (route) {
            "bili/history" -> api("/x/web-interface/history/cursor?ps=30&type=archive", cookie)
            "bili/later" -> api("/x/v2/history/toview", cookie)
            else -> {
                val id = route.substringAfterLast('/').toLong()
                if (route.startsWith("bili/season/"))
                    api("/x/space/fav/season/list?season_id=$id&pn=$page&ps=20", cookie)
                else api("/x/v3/fav/resource/list?media_id=$id&pn=$page&ps=20&platform=web", cookie)
            }
        }
        val entries = (data["medias"] ?: data["archives"] ?: data["list"]) as? JsonArray
        val songs = entries.orEmpty().mapNotNull { videoSong(it.jsonObject) }.distinctBy(Song::id)
        requireRevision(revision)
        val info = (data["info"] ?: data["meta"]) as? JsonObject
        val total = info?.get("media_count")?.jsonPrimitive?.intOrNull
            ?: info?.get("total")?.jsonPrimitive?.intOrNull ?: songs.size
        val more = route != "bili/later" && route != "bili/history" && !entries.isNullOrEmpty() &&
            (data["has_more"]?.jsonPrimitive?.booleanOrNull ?: (page * 20 < total))
        BilibiliSearchPage(songs, total, more,
            (info?.get("title") ?: info?.get("name"))?.jsonPrimitive?.contentOrNull.orEmpty(),
            secureUrl(info?.get("cover")?.jsonPrimitive?.contentOrNull.orEmpty()),
            info?.get("intro")?.jsonPrimitive?.contentOrNull.orEmpty(),
            owned = parseBiliFolderOwned(route, info, session.profile?.mid))
    }

    suspend fun allPlaylistTracks(route: String, revision: Long): List<Song> {
        val songs = linkedMapOf<Long, Song>()
        var page = 1
        while (true) {
            val result = library(route, page++, revision)
            val before = songs.size
            result.songs.forEach { songs.putIfAbsent(it.id, it) }
            if (!result.hasMore || songs.size == before) break
        }
        requireRevision(revision)
        return songs.values.toList()
    }

    suspend fun suggestions(keyword: String): List<String> = withContext(Dispatchers.IO) {
        val query = keyword.trim()
        if (query.isBlank()) return@withContext emptyList()
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val request = okhttp3.Request.Builder()
            .url("https://s.search.bilibili.com/main/suggest?term=$encoded&main_ver=v1&suggest_type=accurate&sub_type=tag&show_info=1")
            .header("Referer", "https://www.bilibili.com/").header("User-Agent", USER_AGENT).build()
        val words = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use emptyList()
            val root = Json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
            val tags = (root["result"] as? JsonObject)?.get("tag") as? JsonArray
            tags.orEmpty().mapNotNull { entry ->
                val row = entry as? JsonObject ?: return@mapNotNull null
                listOf("value", "term", "name").firstNotNullOfOrNull { key ->
                    row[key]?.jsonPrimitive?.contentOrNull?.let(::clean)?.takeIf(String::isNotBlank)
                }
            }
        }
        words.distinct().take(8)
    }

    private fun signedData(path: String, params: Map<String, String>, cookie: String): JsonObject {
        val body = BiliWbi.get(path, params, cookie) ?: throw ApiException(ErrorKind.Network)
        val root = Json.parseToJsonElement(body).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull
        if (code != 0) throw ApiException(if (code == -101) ErrorKind.Unauthorized else ErrorKind.Server, code ?: 0)
        return root["data"] as? JsonObject ?: throw ApiException(ErrorKind.Parse)
    }

    suspend fun searchCreators(keyword: String, offset: Int): CatalogPage = withContext(Dispatchers.IO) {
        val revision = session.revision.value
        val page = offset / 20 + 1
        val data = signedData("/x/web-interface/wbi/search/type", mapOf("search_type" to "bili_user",
            "keyword" to keyword.trim().take(200), "page" to page.toString(), "page_size" to "20"), session.cookieHeader())
        val results = (data["result"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val user = entry.jsonObject
            val mid = user["mid"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 } ?: return@mapNotNull null
            val name = biliSearchText(user["uname"]?.jsonPrimitive?.contentOrNull.orEmpty())
            val avatar = secureUrl(user["upic"]?.jsonPrimitive?.contentOrNull.orEmpty())
            CatalogEntry(mid, name, avatar, "${user["fans"]?.jsonPrimitive?.longOrNull ?: 0} 粉丝 · ${user["videos"]?.jsonPrimitive?.intOrNull ?: 0} 个投稿")
        }.distinctBy { it.id }
        requireRevision(revision)
        CatalogPage(results, page < (data["numPages"]?.jsonPrimitive?.intOrNull ?: 0),
            data["numResults"]?.jsonPrimitive?.intOrNull ?: results.size)
    }

    private fun creatorProfile(mid: Long, cookie: String): BiliPlayback.Creator? {
        BiliPlayback.creator(mid, cookie)?.let { return it }
        return runCatching {
            val data = api("/x/web-interface/card?mid=$mid", cookie)
            val card = data.getValue("card").jsonObject
            val name = card.getValue("name").jsonPrimitive.content.trim().ifBlank { return null }
            BiliPlayback.Creator(mid, name, secureUrl(card["face"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                card["sign"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                card["fans"]?.jsonPrimitive?.longOrNull ?: 0L,
                data["archive_count"]?.jsonPrimitive?.intOrNull ?: 0)
        }.getOrNull()
    }

    suspend fun creatorPage(key: String, page: Int, revision: Long, current: BiliPlayback.Creator?,
        onProfile: suspend (BiliPlayback.Creator) -> Unit = {}): BiliCreatorPage =
        withContext(Dispatchers.IO) {
            val cookie = session.cookieHeader()
            requireRevision(revision)
            val seed = if (key.matches(BVID)) BiliPlayback.videoInfo(key, cookie) else null
            val mid = (current?.mid ?: key.toLongOrNull() ?: seed?.ownerMid)?.takeIf { it > 0 }
                ?: throw ApiException(ErrorKind.NotFound, userMessage = "无法读取 UP 主信息")
            val archive = async {
                io.github.currencortex.music.core.network.appResult {
                    signedData("/x/space/wbi/arc/search", mapOf("mid" to mid.toString(), "ps" to "30",
                        "pn" to page.toString(), "order" to "pubdate", "tid" to "0"), cookie)
                }
            }
            val profile = current ?: creatorProfile(mid, cookie)
            requireRevision(revision)
            if (profile != null) onProfile(profile)
            val data = when (val result = archive.await()) {
                is io.github.currencortex.music.core.network.AppResult.Success -> result.value
                is io.github.currencortex.music.core.network.AppResult.Failure -> throw ApiException(
                    result.kind, result.status, "暂时无法加载 UP 主投稿，请稍后重试")
            }
            val list = (data["list"] as? JsonObject)?.get("vlist") as? JsonArray
            val songs = list.orEmpty().mapNotNull { entry ->
                val row = entry.jsonObject
                val bvid = row["bvid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.matches(BVID) } ?: return@mapNotNull null
                song(bvid, clean(row["title"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                    row["author"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    secureUrl(row["pic"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                    parseDuration(row["length"]?.jsonPrimitive?.contentOrNull.orEmpty()) * 1000L, mid)
            }
            val total = (data["page"] as? JsonObject)?.get("count")?.jsonPrimitive?.intOrNull ?: songs.size
            val creator = profile ?: BiliPlayback.Creator(mid,
                seed?.owner?.takeIf(String::isNotBlank) ?: songs.firstOrNull()?.artists ?: "UP 主",
                seed?.ownerFace.orEmpty(), "", 0, total)
            requireRevision(revision)
            BiliCreatorPage(creator.copy(videos = total), songs, page * 30 < total && songs.isNotEmpty())
        }

    suspend fun search(keyword: String, offset: Int): BilibiliSearchPage = withContext(Dispatchers.IO) {
        val query = keyword.trim().takeIf(String::isNotBlank) ?: return@withContext BilibiliSearchPage(emptyList(), 0, false)
        val revision = session.revision.value
        val cookie = session.cookieHeader()
        if (query.matches(BVID)) {
            if (offset > 0) return@withContext BilibiliSearchPage(emptyList(), 1, false)
            val info = BiliPlayback.videoInfo(query, cookie) ?: return@withContext BilibiliSearchPage(emptyList(), 0, false)
            requireRevision(revision)
            return@withContext BilibiliSearchPage(listOf(song(query, info.title, info.owner, info.cover, info.durationSec * 1000L, info.ownerMid)), 1, false)
        }
        val page = (offset / PAGE_SIZE + 1).coerceAtLeast(1)
        val body = BiliWbi.get("/x/web-interface/wbi/search/type", mapOf(
            "search_type" to "video",
            "keyword" to query.take(200),
            "page" to page.toString(),
            "page_size" to PAGE_SIZE.toString(),
            "order" to "totalrank",
        ), cookie) ?: throw ApiException(ErrorKind.Network)
        val root = Json.parseToJsonElement(body).jsonObject
        val code = root["code"]?.jsonPrimitive?.content?.toIntOrNull()
        if (code != 0) throw ApiException(if (code == -101) ErrorKind.Unauthorized else ErrorKind.Server, code ?: 0)
        val data = root["data"]?.jsonObject ?: throw ApiException(ErrorKind.Parse)
        val songs = data["result"]?.jsonArray.orEmpty().mapNotNull { element ->
            val row = element.jsonObject
            val bvid = row["bvid"]?.jsonPrimitive?.content?.takeIf { it.matches(BVID) } ?: return@mapNotNull null
            val title = biliSearchText(row["title"]?.jsonPrimitive?.content.orEmpty())
            val cover = secureUrl(row["pic"]?.jsonPrimitive?.content.orEmpty())
            val owner = biliSearchText(row["author"]?.jsonPrimitive?.content.orEmpty()).ifBlank { "哔哩哔哩" }
            val durationSec = parseDuration(row["duration"]?.jsonPrimitive?.content.orEmpty())
            song(bvid, title, owner, cover, durationSec * 1000L, row["mid"]?.jsonPrimitive?.longOrNull)
        }.distinctBy { it.externalIds.bilibiliBvid }
        val pageCount = data["numPages"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val total = data["numResults"]?.jsonPrimitive?.content?.toIntOrNull() ?: songs.size
        requireRevision(revision)
        BilibiliSearchPage(songs, total, page < pageCount && songs.isNotEmpty())
    }

    suspend fun detail(song: Song): Song = withContext(Dispatchers.IO) {
        val bvid = requireBvid(song)
        val revision = session.revision.value
        val info = BiliPlayback.videoInfo(bvid, session.cookieHeader()) ?: throw ApiException(ErrorKind.NotFound)
        requireRevision(revision)
        lyricsCache.rememberDefault(bvid, info.cid)
        song.copy(name = info.title.ifBlank { song.name },
            artistIds = if (info.ownerMid > 0) listOf(info.ownerMid) else song.artistIds,
            artists = info.owner.ifBlank { "哔哩哔哩" },
            cover = info.cover.ifBlank { song.cover }, durationMs = info.durationSec.coerceAtLeast(0) * 1000L,
            externalIds = song.externalIds.copy(bilibiliCid = song.externalIds.bilibiliCid ?: info.cid))
    }

    suspend fun source(
        song: Song,
        quality: AudioQuality = AudioQuality.AUTO,
        supportsDolby: Boolean = false,
    ): AudioSource = withContext(Dispatchers.IO) {
        val bvid = requireBvid(song)
        val audioIdentity = session.audioIdentity
        val cookie = session.cookieHeader()
        val cid = song.externalIds.bilibiliCid?.takeIf(String::isNotBlank)
            ?: BiliPlayback.playbackCid(bvid, cookie).also { lyricsCache.rememberDefault(bvid, it) }
        val resolved = BiliPlayback.resolve(bvid, cid, cookie, quality, supportsDolby)
        rememberCapabilities(bvid, cid, audioIdentity, resolved.capabilities)
        // A rejected CDN URL can expire independently of access to the underlying video.
        val url = resolved.url ?: throw ApiException(ErrorKind.Server,
            userMessage = if (resolved.needsLogin) "该视频需要登录哔哩哔哩后才能播放" else "哔哩哔哩暂时无法提供这条视频的音频")
        AudioSource(
            url = url,
            level = resolved.quality.value,
            sampleRate = 0,
            channelCount = 0,
            format = resolved.format,
            validForSeconds = 300,
            source = "bilibili",
            requestedLevel = quality.value,
            bitrate = resolved.bitrate,
            durationMs = song.durationMs,
            trackIdentity = digest(resolved.trackIdentity),
        )
    }

    suspend fun subtitleLanguages(song: Song, revision: Long, refresh: Boolean, playbackFailed: Boolean):
        Map<String, String> = withContext(Dispatchers.IO) {
        val bvid = requireBvid(song)
        val cookie = session.cookieHeader()
        requireRevision(revision)
        val known = song.externalIds.bilibiliCid?.takeIf(String::isNotBlank) ?: lyricsCache.knownCid(bvid)
        if (!refresh && playbackFailed && known == null) return@withContext emptyMap()
        val cid = known ?: BiliPlayback.videoInfo(bvid, cookie)?.cid?.also { lyricsCache.rememberDefault(bvid, it) }
            ?: return@withContext emptyMap()
        val cached = lyricsCache.tracks(bvid, cid)
        if (!refresh && (cached.isNotEmpty() || playbackFailed)) {
            requireRevision(revision)
            return@withContext cached
        }
        for (signed in listOf(true, false)) {
            currentCoroutineContext().ensureActive()
            requireRevision(revision)
            val tracks = try { BiliAuth.subtitleTracks(cookie, bvid, cid, signed) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { continue }
            if (tracks.isNotEmpty()) {
                requireRevision(revision)
                val languages = tracks.associate { it.code to it.label }
                lyricsCache.rememberTracks(bvid, cid, languages)
                return@withContext languages
            }
        }
        requireRevision(revision)
        cached
    }

    suspend fun lyrics(song: Song, preferCjk: Boolean): String? = withContext(Dispatchers.IO) {
        val revision = session.revision.value
        val bvid = requireBvid(song)
        val cookie = session.cookieHeader()
        val code = subtitleCode(song)
        val lrc = lyricsCache.load(bvid, song.externalIds.bilibiliCid, preferCjk, code = code,
            lookupDefault = { BiliPlayback.videoInfo(bvid, cookie)?.cid },
            fetch = { cid ->
                requireRevision(revision)
                BiliAuth.subtitleLrc(cookie, bvid, cid, preferCjk, code) { tracks ->
                    requireRevision(revision)
                    lyricsCache.rememberTracks(bvid, cid, tracks.associate { it.code to it.label })
                }.also { requireRevision(revision) }
            })
        requireRevision(revision)
        lrc
    }

    suspend fun comments(song: Song, sort: CommentSort, page: Int, cursor: String?): SongCommentsPage = withContext(Dispatchers.IO) {
        val revision = session.revision.value
        val info = videoInfo(song)
        val data = BiliPlayback.comments(info.aid, hot = sort != CommentSort.LATEST, page = page, cookie = session.cookieHeader(), cursor = cursor)
        requireRevision(revision)
        SongCommentsPage(data.comments.map(::comment), data.total, data.more, data.nextCursor, 0L)
    }

    suspend fun replies(song: Song, commentId: String, page: Int): SongCommentsPage = withContext(Dispatchers.IO) {
        val revision = session.revision.value
        val info = videoInfo(song)
        val data = BiliPlayback.replies(info.aid, commentId, page = page, cookie = session.cookieHeader())
        requireRevision(revision)
        SongCommentsPage(data.comments.map(::comment), data.total, data.more, data.nextCursor, 0L)
    }

    private suspend fun writeComment(song: Song, revision: Long, failure: String,
        send: (aid: String, cookie: String, csrf: String) -> Boolean) = withContext(Dispatchers.IO) {
        // Session updates and clear() use the same monitor. Never hold it during network I/O.
        val (cookie, csrf) = synchronized(session) {
            requireRevision(revision)
            requireLoggedIn()
            session.cookieHeader() to session.cookies.getValue("bili_jct")
        }
        val ok = guardedBiliCommentWrite(revision, { session.revision.value }, {
            BiliPlayback.videoInfo(requireBvid(song), cookie)?.aid ?: throw ApiException(ErrorKind.Server)
        }) { aid -> send(aid, cookie, csrf) }
        if (!ok) throw ApiException(ErrorKind.Server, userMessage = failure)
    }

    suspend fun likeComment(song: Song, comment: NeteaseComment, liked: Boolean, revision: Long) =
        writeComment(song, revision, "哔哩哔哩评论点赞失败") { aid, cookie, csrf ->
            BiliPlayback.likeComment(aid, comment.id, liked, cookie, csrf)
        }

    suspend fun sendComment(song: Song, content: String, replyTo: NeteaseComment?, revision: Long) {
        require(content.isNotBlank() && content.trim().length <= 1000)
        writeComment(song, revision, "哔哩哔哩评论发送失败") { aid, cookie, csrf ->
            val parentId = replyTo?.id
            BiliPlayback.sendComment(aid, content.trim(), replyTo?.threadRootId ?: parentId, parentId, cookie, csrf)
        }
    }

    private suspend fun videoInfo(song: Song): BiliPlayback.VideoInfo {
        val bvid = requireBvid(song)
        return BiliPlayback.videoInfo(bvid, session.cookieHeader()) ?: throw ApiException(ErrorKind.NotFound)
    }

    private fun requireBvid(song: Song): String = song.externalIds.bilibiliBvid?.takeIf { it.matches(BVID) }
        ?: throw ApiException(ErrorKind.NotFound, userMessage = "哔哩哔哩歌曲缺少视频标识")

    private fun requireLoggedIn() {
        if (!session.loggedIn || session.cookies["bili_jct"].isNullOrBlank())
            throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录哔哩哔哩")
    }

    private fun requireRevision(expected: Long) {
        if (!session.isSameAuthSession(expected)) throw ApiException(ErrorKind.Unauthorized,
            userMessage = "哔哩哔哩账号已切换，请刷新后重试")
    }

    private fun comment(value: BiliPlayback.Comment) = NeteaseComment(
        commentId = value.id.toLongOrNull() ?: 0L,
        content = value.content,
        time = value.timeSec * 1000L,
        likedCount = value.likes,
        user = NeteaseCommentUser(value.user, value.avatar),
        id = value.id,
        userId = value.userId,
        likedByMe = value.likedByMe,
        replyCount = value.replyCount,
        threadRootId = value.rootId ?: value.id,
    )

    private fun song(bvid: String, title: String, owner: String, cover: String, durationMs: Long, mid: Long? = null) = Song(
        artistIds = listOfNotNull(mid?.takeIf { it > 0 }),
        id = stableId(bvid), name = title, artists = owner, cover = cover,
        durationMs = durationMs, musicSource = MusicSource.BILIBILI,
        externalIds = SongExternalIds(bilibiliBvid = bvid),
    )

    private fun secureUrl(value: String) = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://") -> value.replaceFirst("http://", "https://")
        else -> value
    }

    private fun clean(value: String) = value.replace(Regex("<[^>]*>"), "").trim()

    private fun parseDuration(value: String): Int = value.split(':').fold(0) { total, part ->
        total * 60 + (part.substringBefore('.').toIntOrNull() ?: 0)
    }

    companion object {
        internal fun stableId(value: String): Long = java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray()).take(8).fold(0L) { result, byte -> (result shl 8) or (byte.toLong() and 0xff) }
            .and(Long.MAX_VALUE).coerceAtLeast(1L)

        private const val PAGE_SIZE = 30
        internal const val BATCH_DEL_CHUNK_SIZE = 20
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/126 Mobile Safari/537.36"
        private val BVID = Regex("BV[0-9A-Za-z]{10}")
    }
}
