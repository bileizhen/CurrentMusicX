package io.github.currencortex.music.core.netease

import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.binding.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Adapts official NetEase responses to the app's existing models, without a proxy server. */
class NeteaseGateway(val transport: NeteaseTransport) {
    private val listeningMutex = Mutex()
    private var listeningOwner: Pair<Long, Long>? = null
    private var listeningMs = 0L
    private var listeningReported = false
    private var deviceNameRevision: Long? = null
    private var deviceNameConfirmed = false
    private var deviceNameAttemptAt = 0L
    val sessions get() = transport.sessions
    // Preserve protected media's selected source. Public lyrics always use NetEase,
    // whose raw YRC/LRC responses never include the project's synthetic word axis.
    fun handles(path: String, nativeMedia: Boolean = false): Boolean {
        if (path == "ncmbind" || path.startsWith("ncmbind/")) return true
        if (!path.startsWith("ncm/")) return false
        return nativeMedia || (!path.startsWith("ncm/song/url") && path !in setOf(
            "ncm/mv/url", "ncm/video/url", "ncm/song/cloud/download", "ncm/voice/detail"))
    }
    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.long(key: String) = (get(key) as? JsonPrimitive)?.longOrNull ?: 0L
    private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: buildJsonObject {}
    private fun JsonObject.array(key: String) = get(key) as? JsonArray ?: JsonArray(emptyList())
    private fun song(raw: JsonObject): JsonObject = buildJsonObject {
        if (raw["ncm_id"] != null) { raw.forEach { (key, value) -> put(key, value) }; return@buildJsonObject }
        val artists = ((raw["ar"] ?: raw["artists"]) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val album = (raw["al"] ?: raw["album"]) as? JsonObject ?: buildJsonObject {}
        put("ncm_id", raw.long("id")); put("name", raw.text("name"))
        put("artists", artists.joinToString(" / ") { it.text("name") }); put("artist_ids", JsonArray(artists.mapNotNull { it["id"] }))
        put("album", album.text("name")); put("album_id", album.long("id"))
        put("pic", album.text("picUrl").ifBlank { raw.text("picUrl") }.replace("http:", "https:"))
        put("duration", raw["dt"] ?: raw["duration"] ?: JsonPrimitive(0)); put("mv", raw["mv"] ?: raw["mvid"] ?: JsonPrimitive(0))
        put("tns", names(raw, "tns", "transNames"))
        put("alia", names(raw, "alia", "alias"))
    }
    private fun names(raw: JsonObject, vararg keys: String) = JsonArray(keys.flatMap { key ->
        when (val value = raw[key]) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOfNotNull(value.contentOrNull)
            else -> emptyList()
        }
    }.map(String::trim).filter(String::isNotBlank).distinct().map(::JsonPrimitive))
    /** Keeps one line of context around the hits, newline-separated, markers preserved for the UI split. */
    private fun searchLyric(raw: JsonObject): String {
        val value = raw["lyrics"]
        val lines = when (value) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonObject -> value.text("txt").split('\n')
            is JsonPrimitive -> value.contentOrNull?.split('\n') ?: emptyList()
            else -> listOf(raw.text("lyric"))
        }.filter(String::isNotBlank)
        val hits = lines.filter { it.contains("<b>", true) || it.contains("<em>", true) }
        if (hits.isEmpty()) return lines.distinct().take(2).joinToString(" · ")
        val matched = hits.distinct().take(2).joinToString(" · ")
        val before = lines.getOrNull(lines.indexOf(hits.first()) - 1)
        val after = lines.getOrNull(lines.lastIndexOf(hits.last()) + 1)
        return listOfNotNull(before, matched, after).joinToString("\n")
    }
    private fun songs(raw: JsonArray) = JsonArray(raw.mapNotNull { (it as? JsonObject)?.let(::song) }.filter { it.long("ncm_id") > 0 })
    private fun artist(raw: JsonObject) = buildJsonObject {
        put("id", raw.long("id")); put("name", raw.text("name")); put("pic", raw.text("picUrl").ifBlank { raw.text("img1v1Url") })
        put("alias", raw.array("alias").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" / "))
        put("total", raw.long("musicSize")); put("albumTotal", raw.long("albumSize"))
        put("briefDesc", raw.text("briefDesc")); put("mvTotal", raw.long("mvSize"))
    }
    private fun album(raw: JsonObject, tracks: JsonArray = raw.array("songs")) = buildJsonObject {
        put("id", raw.long("id")); put("name", raw.text("name")); put("pic", raw.text("picUrl"))
        put("artist", raw.obj("artist").text("name")); put("description", raw.text("description"))
        put("publishTime", raw.long("publishTime")); put("company", raw.text("company")); put("size", raw.long("size"))
        put("type", raw.text("type"))
        put("songs", songs(tracks))
    }
    private fun params(vararg values: Pair<String, JsonElement>) = JsonObject(values.toMap())
    private fun data(vararg values: Pair<String, String>) = JsonObject(values.associate { it.first to JsonPrimitive(it.second) })
    private suspend fun official(path: String, body: JsonObject = buildJsonObject {}, web: Boolean = false,
        expected: NeteaseSession? = null, authenticated: Boolean = false, clientLog: Boolean = false,
        clientProfile: NeteaseClientProfile = NeteaseClientProfile.DESKTOP, saveCookies: Boolean = true): JsonObject {
        val owner = expected ?: sessions.snapshot()
        if (authenticated && (owner.credential.cookies["MUSIC_U"].isNullOrBlank() || owner.credential.stale))
            throw ApiException(ErrorKind.NeteaseBindingRequired)
        val raw = transport.request(path, body, when {
            clientLog -> NeteaseEncoding.LOG; web -> NeteaseEncoding.WEB; else -> NeteaseEncoding.DESKTOP
        }, session = owner, clientProfile = clientProfile, saveCookies = saveCookies).body
        val code = (raw["code"] as? JsonPrimitive)?.intOrNull ?: 200
        if (code == 502 && path == "/api/playlist/manipulate/tracks" && body.text("op") == "add")
            throw ApiException(ErrorKind.NeteaseSongAlreadyInPlaylist, 502)
        if (code != 200) {
            if (code in setOf(301, 401) && authenticated) sessions.markStale(owner)
            throw ApiException(when (code) { 301, 401 -> ErrorKind.NeteaseBindingRequired; 403 -> ErrorKind.Forbidden
                404 -> ErrorKind.NotFound; 405 -> ErrorKind.NeteaseRateLimited
                406, 429 -> ErrorKind.RateLimited; else -> ErrorKind.Server }, code)
        }
        return raw
    }
    private suspend fun likeSong(id: Long, liked: Boolean, expected: NeteaseSession): JsonObject {
        val uid = expected.credential.profile?.uid?.takeIf { it > 0 }
            ?: throw ApiException(ErrorKind.NeteaseBindingRequired)
        return official("/api/song/like", buildJsonObject {
            put("trackId", id); put("userid", uid); put("like", liked)
        }, expected = expected, authenticated = true)
    }
    private fun profile(raw: JsonObject): BoundProfile? {
        val info = (raw["profile"] ?: raw.obj("data")["profile"]) as? JsonObject ?: return null
        val background = info.text("backgroundUrl").let {
            if (it.startsWith("http://")) "https://${it.removePrefix("http://")}" else it
        }
        return BoundProfile(info.long("userId"), info.text("nickname"), info.text("avatarUrl"),
            background).takeIf { it.uid > 0 }
    }
    private suspend fun acceptLogin(response: NeteaseResponse, expected: NeteaseSession, loginGuard: () -> Unit): BoundProfile {
        loginGuard()
        if (response.cookies["MUSIC_U"].isNullOrBlank()) throw ApiException(ErrorKind.Parse)
        val parsed = profile(response.body)
        val user = when {
            parsed == null -> profile(transport.request("/api/w/nuser/account/get", encoding = NeteaseEncoding.WEB,
                session = expected, cookieOverride = response.cookies, saveCookies = false).body)
                ?: throw ApiException(ErrorKind.Parse)
            parsed.backgroundUrl.isNotBlank() -> parsed
            else -> (appResult {
                profile(transport.request("/api/w/nuser/account/get", encoding = NeteaseEncoding.WEB,
                    session = expected, cookieOverride = response.cookies, saveCookies = false).body)
            } as? AppResult.Success)?.value ?: parsed
        }
        currentCoroutineContext().ensureActive()
        sessions.login(response.cookies, user, expected, beforeCommit = loginGuard)
        return user
    }
    private suspend fun binding(method: String, path: String, query: Map<String, String>, body: JsonObject,
        expected: NeteaseSession, loginGuard: () -> Unit): JsonElement {
        val current = expected.credential
        when (path) {
            "ncmbind/medals" -> {
                val uid = current.profile?.uid?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.NeteaseBindingRequired)
                val raw = official("/api/medal/user/page", buildJsonObject { put("uid", uid) },
                    expected = expected, authenticated = true, clientProfile = NeteaseClientProfile.ANDROID)
                sessions.check(expected)
                val medals = raw["data"] as? JsonObject ?: throw ApiException(ErrorKind.Parse)
                return ApiJson.encodeToJsonElement(NeteaseMedals.serializer(), parseNeteaseMedals(medals, uid))
            }
            "ncmbind/membership" -> {
                val uid = current.profile?.uid?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.NeteaseBindingRequired)
                val raw = official("/api/music-vip-membership/client/vip/info", buildJsonObject { put("userId", uid) },
                    expected = expected, authenticated = true, clientProfile = NeteaseClientProfile.ANDROID)
                sessions.check(expected)
                val member = raw["data"] as? JsonObject ?: throw ApiException(ErrorKind.Parse)
                return ApiJson.encodeToJsonElement(NeteaseMembership.serializer(), parseNeteaseMembership(member, uid))
            }
            "ncmbind" -> {
                if (method == "DELETE") sessions.clear()
                val state = sessions.state.value
                return ApiJson.encodeToJsonElement(BindingState.serializer(), BindingState(state.loggedIn, state.stale, state.profile))
            }
            "ncmbind/live", "ncmbind/refresh" -> {
                if (current.cookies["MUSIC_U"].isNullOrBlank()) return ApiJson.encodeToJsonElement(LiveBinding.serializer(), LiveBinding())
                if (path.endsWith("refresh")) {
                    val refreshed = transport.request("/api/login/token/refresh", session = expected, saveCookies = false)
                    if (refreshed.body.long("code") != 200L) throw ApiException(ErrorKind.NeteaseBindingRequired)
                    val account = transport.request("/api/w/nuser/account/get", encoding = NeteaseEncoding.WEB,
                        session = expected, cookieOverride = refreshed.cookies, saveCookies = false)
                    val user = profile(account.body) ?: throw ApiException(ErrorKind.NeteaseBindingRequired)
                    sessions.login(account.cookies, user, expected)
                    return buildJsonObject { put("ok", true) }
                }
                val raw = transport.request("/api/w/nuser/account/get", encoding = NeteaseEncoding.WEB, session = expected).body
                val user = profile(raw)
                val code = raw.long("code").toInt()
                if (code in setOf(301, 401) ||
                    (code == 200 && raw["account"] == JsonNull && raw["profile"] == JsonNull)) {
                    sessions.markStale(expected)
                } else if (code != 200 || user == null) {
                    // A transient error or incomplete response is not proof that the saved login expired.
                    throw ApiException(when (code) {
                        403 -> ErrorKind.Forbidden
                        406, 429 -> ErrorKind.RateLimited
                        200 -> ErrorKind.Parse
                        else -> ErrorKind.Server
                    }, code)
                }
                return ApiJson.encodeToJsonElement(LiveBinding.serializer(), LiveBinding(true, user != null, user ?: current.profile))
            }
            "ncmbind/qr/key" -> {
                val raw = official("/api/login/qrcode/unikey", params("type" to JsonPrimitive(3)), expected = expected, saveCookies = false)
                val key = raw.text("unikey").ifBlank { raw.obj("data").text("unikey") }
                if (key.isBlank()) throw ApiException(ErrorKind.Parse)
                return buildJsonObject { put("key", key) }
            }
            "ncmbind/qr/check" -> {
                val result = transport.request("/api/login/qrcode/client/login", data("key" to query.getValue("key"), "type" to "3"),
                    session = expected, saveCookies = false)
                val code = result.body.long("code").toInt()
                val user = if (code == 803) acceptLogin(result, expected, loginGuard) else null
                return ApiJson.encodeToJsonElement(QrStatus.serializer(), QrStatus(code, user))
            }
            "ncmbind/phone/code" -> return official("/api/sms/captcha/sent", data("cellphone" to body.text("phone"),
                "ctcode" to body.text("ctcode").ifBlank { "86" }, "secrete" to "music_middleuser_pclogin"), web = true, expected = expected, saveCookies = false)
            "ncmbind/phone/login" -> {
                val result = transport.request("/api/w/login/cellphone", data("phone" to body.text("phone"), "captcha" to body.text("captcha"),
                    "countrycode" to body.text("ctcode").ifBlank { "86" }, "type" to "1", "https" to "true", "remember" to "true"),
                    NeteaseEncoding.WEB, session = expected, saveCookies = false)
                if (result.body.long("code") != 200L) throw ApiException(ErrorKind.Server, result.body.long("code").toInt())
                acceptLogin(result, expected, loginGuard)
                return buildJsonObject { put("code", 200); put("ok", true) }
            }
            "ncmbind/likelist" -> return official("/api/song/like/get", data("uid" to "${current.profile?.uid ?: 0}"), expected = expected, authenticated = true)
        }
        if (path.startsWith("ncmbind/comment/")) {
            val id = path.substringAfterLast('/').toLongOrNull()?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.NotFound)
            require(method == "POST" && body.text("content").isNotBlank())
            val reply = body.long("commentId").takeIf { it > 0 }
            return official("/api/resource/comments/${if (reply == null) "add" else "reply"}", buildJsonObject {
                put("threadId", "R_SO_4_$id"); put("content", body.text("content"))
                reply?.let { put("commentId", it) }
            }, expected = expected, authenticated = true, clientProfile = NeteaseClientProfile.ANDROID)
        }
        if (path.startsWith("ncmbind/like/")) {
            val id = path.substringAfterLast('/').toLongOrNull()?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.NotFound)
            val liked = body["like"]?.jsonPrimitive?.booleanOrNull ?: throw ApiException(ErrorKind.Parse)
            return likeSong(id, liked, expected)
        }
        throw ApiException(ErrorKind.NotFound)
    }
    suspend fun request(method: String, path: String, query: Map<String, String>, body: JsonElement?, expectedRevision: Long? = null,
        loginGuard: () -> Unit = {}): JsonElement {
        loginGuard()
        val expected = sessions.snapshot()
        if (expectedRevision != null && expectedRevision != expected.revision) throw ApiException(ErrorKind.NeteaseSessionChanged)
        if (path.startsWith("ncmbind")) return binding(method, path, query, body as? JsonObject ?: buildJsonObject {}, expected, loginGuard)
        if (path in setOf("ncm/comments/page", "ncm/comments/replies", "ncm/comment", "ncm/comment/like"))
            return NeteaseCommentsApi(transport).request(method, path, query, body as? JsonObject ?: buildJsonObject {}, expected)
        fun arg(name: String, fallback: String = "") = query[name] ?: fallback
        fun page(name: String, fallback: Int, min: Int = 0, max: Int = 1000) = arg(name).toIntOrNull()?.coerceIn(min, max) ?: fallback
        val id = arg("id")
        when (path.removePrefix("ncm/")) {
            "song/chorus" -> {
                require(id.toLongOrNull()?.let { it > 0 } == true)
                return official("/api/song/chorus", data("ids" to "[$id]"), expected = expected)
            }
            "song/dynamic/cover" -> {
                require(id.toLongOrNull()?.let { it > 0 } == true)
                if (expected.credential.cookies["MUSIC_U"].isNullOrBlank() || expected.credential.stale)
                    throw ApiException(ErrorKind.NeteaseBindingRequired)
                // Keep authenticated = false so a rejected optional cover endpoint never marks MUSIC_U stale.
                val raw = official("/api/songplay/dynamic-cover", data("songId" to id),
                    expected = expected, authenticated = false,
                    clientProfile = NeteaseClientProfile.ANDROID, saveCookies = false)
                val url = raw.obj("data").text("videoPlayUrl").replace("http:", "https:")
                    .takeIf { it.toHttpUrlOrNull()?.scheme in setOf("http", "https") }
                    .orEmpty()
                return buildJsonObject {
                    put("code", 200)
                    put("videoUrl", url)
                }
            }
            "song/url", "song/url/v1" -> {
                val hasLocalAuth = !expected.credential.cookies["MUSIC_U"].isNullOrBlank() && !expected.credential.stale
                fun isUnplayableVivid(track: JsonObject): Boolean {
                    val enc = track.text("encodeType").lowercase()
                    val fmt = track.text("type").lowercase()
                    return enc == "av3a" || fmt == "av3a" ||
                        (track.text("level") == "vivid" && (enc in setOf("mp4", "m4a", "vivid") || fmt in setOf("mp4", "m4a")))
                }
                fun annotate(track: JsonObject, requestedLevel: String): JsonObject =
                    if (track.text("requestedLevel").isNotBlank()) track
                    else JsonObject(track + ("requestedLevel" to JsonPrimitive(requestedLevel)))
                fun logResolved(requestedLevel: String, track: JsonObject, fallbackFrom: String? = null) {
                    val isTrial = track["freeTrialInfo"] != null && track["freeTrialInfo"] != JsonNull
                    val fallbackNote = fallbackFrom?.let { " fallbackFrom=$it" }.orEmpty()
                    transport.logMessage(
                        "NetEase playback req=$requestedLevel res=${track.text("level")} " +
                            "type=${track.text("type")} enc=${track.text("encodeType")} " +
                            "br=${track.long("br")} sr=${track.long("sr")} time=${track.long("time")} " +
                            "code=${track.long("code")} trial=$isTrial localAuth=$hasLocalAuth$fallbackNote"
                    )
                }
                suspend fun trackAt(level: String): JsonObject? {
                    val vivid = level == "vivid"
                    val raw = official("/api/song/enhance/player/url/v1", buildJsonObject {
                        put("ids", "[$id]"); put("level", level)
                        put("encodeType", if (vivid) "mp3" else "flac")
                        if (level == "sky") put("immerseType", "c51")
                    }, expected = expected,
                        clientProfile = if (vivid) NeteaseClientProfile.ANDROID_VIVID else NeteaseClientProfile.DESKTOP)
                    return raw.array("data").filterIsInstance<JsonObject>().firstOrNull { it.long("id").toString() == id }
                }
                val level = arg("level", "auto")
                if (level == "auto") {
                    val spatialLevels = buildList {
                        if (arg("supportsDolby") == "1") add("dolby")
                        if (arg("supportsVivid") == "1") add("vivid")
                    }
                    for (spatialLevel in spatialLevels) {
                        val track = try { withTimeoutOrNull(4_000) { trackAt(spatialLevel) } } catch (e: ApiException) {
                            if (e.kind !in setOf(ErrorKind.Forbidden, ErrorKind.NotFound, ErrorKind.Server,
                                    ErrorKind.Parse, ErrorKind.Unknown)) throw e
                            null
                        } catch (_: IOException) { null }
                        if (track != null && track.text("level") == spatialLevel &&
                            !(spatialLevel == "vivid" && isUnplayableVivid(track)) &&
                            track.text("url").toHttpUrlOrNull()?.let { it.username.isEmpty() && it.password.isEmpty() } == true &&
                            (track["code"] == null || track.long("code") == 200L) &&
                            (track["freeTrialInfo"] == null || track["freeTrialInfo"] == JsonNull)) {
                            logResolved(level, track)
                            return annotate(track, level)
                        }
                    }
                }
                val unsupportedExplicitVivid = level == "vivid" && arg("supportsVivid") == "0"
                val initialLevel = when {
                    level == "auto" -> "jymaster"
                    unsupportedExplicitVivid -> "jymaster"
                    else -> level
                }
                var track = trackAt(initialLevel) ?: throw ApiException(ErrorKind.Parse)
                var fallbackFrom = if (unsupportedExplicitVivid) "vivid" else null
                val needsSpatialFallback = !unsupportedExplicitVivid &&
                    level in setOf("vivid", "dolby", "sky") &&
                    (track.text("url").isBlank() || (level == "vivid" && isUnplayableVivid(track)))
                if (needsSpatialFallback) {
                    val fallback = trackAt("jymaster")
                    if (fallback != null && fallback.text("url").isNotBlank()) {
                        track = fallback
                        fallbackFrom = level
                    }
                }
                logResolved(level, track, fallbackFrom)
                if (track.text("url").isBlank()) throw ApiException(ErrorKind.NeteaseAudioUnavailable)
                return annotate(track, level)
            }
            "lyric", "lyric/new" -> return official(if (path.endsWith("/new")) "/api/song/lyric/v1" else "/api/song/lyric",
                buildJsonObject {
                    put("id", id); put("cp", false)
                    listOf("tv", "lv", "rv", "kv", "yv", "ytv", "yrv").forEach { put(it, 0) }
                }, expected = expected)
            "search/suggest" -> return official("/api/search/suggest/keyword",
                data("s" to arg("keywords")), web = true, expected = expected)
            "search" -> {
                val type = when (arg("type", "song")) { "song", "1" -> 1; "album", "10" -> 10; "artist", "100" -> 100; "playlist", "1000" -> 1000; "lyric", "1006" -> 1006; else -> throw ApiException(ErrorKind.NotFound) }
                val offset = page("offset", 0, max = Int.MAX_VALUE)
                val raw = official("/api/cloudsearch/pc", params("s" to JsonPrimitive(arg("keywords")), "type" to JsonPrimitive(type),
                    "limit" to JsonPrimitive(page("limit", 30, min = 1)), "offset" to JsonPrimitive(offset)), expected = expected).obj("result")
                val key = when (type) { 1, 1006 -> "song"; 10 -> "album"; 100 -> "artist"; else -> "playlist" }
                val field = key + "s"
                val records = raw.array(field)
                val count = raw.long(key + "Count").toInt()
                return buildJsonObject {
                    put(field, if (type == 1006) JsonArray(records.mapNotNull { it as? JsonObject }.filter { it.long("id") > 0 }.map { record ->
                        JsonObject(song(record) + ("lyric" to JsonPrimitive(searchLyric(record))))
                    }) else if (type == 1) songs(records) else JsonArray(records.mapNotNull { it as? JsonObject }.map { record -> when (type) {
                        10 -> album(record)
                        100 -> artist(record)
                        else -> buildJsonObject {
                            put("id", record.long("id")); put("name", record.text("name")); put("pic", record.text("coverImgUrl"))
                            put("creator", record.obj("creator").text("nickname"))
                            put("trackCount", record.long("trackCount"))
                        }
                    } }))
                    put("totals", buildJsonObject { put(key, count) }); put("hasMore", buildJsonObject { put(key, records.isNotEmpty() && offset + records.size < count) })
                }
            }
            "song/detail" -> {
                val ids = arg("ids").split(',').mapNotNull { it.trim().toLongOrNull()?.takeIf { it > 0 } }.take(1000)
                require(ids.isNotEmpty())
                val c = JsonArray(ids.map { buildJsonObject { put("id", it) } }).toString()
                val raw = official("/api/v3/song/detail", data("c" to c), web = true, expected = expected)
                return buildJsonObject { put("code", 200); put("songs", songs(raw.array("songs"))) }
            }
            "recommend/resource" -> return official("/api/v1/discovery/recommend/resource",
                web = true, expected = expected, authenticated = true)
            "user/playlist" -> return official("/api/user/playlist", data("uid" to arg("uid"), "limit" to arg("limit", "100"),
                "offset" to arg("offset", "0"), "includeVideo" to "true"), web = true, expected = expected, authenticated = true)
            "user/cloud" -> {
                val limit = page("limit", 100, min = 1, max = 1000)
                val offset = page("offset", 0, min = 0, max = 100_000)
                val raw = official("/api/v1/cloud/get", data("limit" to "$limit", "offset" to "$offset"),
                    web = true, expected = expected, authenticated = true)
                return mapCloudPage(raw, offset, limit)
            }
            "playlist/detail" -> return official("/api/v6/playlist/detail", data("id" to id, "n" to "100000", "s" to arg("s", "0")), expected = expected)
            "playlist/tracks" -> return official("/api/playlist/manipulate/tracks", data("op" to arg("op"), "pid" to arg("pid"),
                "trackIds" to JsonArray(arg("tracks").split(',').map(::JsonPrimitive)).toString(), "imme" to "true"), expected = expected, authenticated = true)
            "likelist" -> return official("/api/song/like/get", data("uid" to arg("uid")), expected = expected, authenticated = true)
            "like" -> return likeSong(id.toLongOrNull()?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.NotFound),
                arg("like") != "false", expected)
            "song/red/count" -> return official("/api/song/red/count", data("songId" to id), expected = expected)
            "comment/music" -> return official("/api/v1/resource/comments/R_SO_4_$id", params("rid" to JsonPrimitive("R_SO_4_$id"),
                "limit" to JsonPrimitive(page("limit", 20, min = 1)), "offset" to JsonPrimitive(page("offset", 0, max = Int.MAX_VALUE)), "beforeTime" to JsonPrimitive(0)), web = true, expected = expected)
            "playmode/intelligence/list" -> return official("/api/playmode/intelligence/list", data("songId" to id, "type" to "fromPlayOne",
                "playlistId" to arg("pid"), "startMusicId" to arg("sid", id), "count" to arg("count", "20")), expected = expected, authenticated = true)
            "search/chart/list" -> return official("/api/search/chart/list",
                data("channel" to arg("channel", "recommendpersonal"), "adextjson" to ""), expected = expected,
                clientProfile = NeteaseClientProfile.ANDROID)
            "search/chart/detail" -> return official("/api/search/chart/detail", data("id" to id, "adextjson" to ""),
                expected = expected, clientProfile = NeteaseClientProfile.ANDROID)
            "search/hot/detail" -> return official("/api/hotsearchlist/get", web = true, expected = expected)
            "style/list" -> return official("/api/tag/list/get", web = true, expected = expected)
            "style/detail" -> return official("/api/style-tag/home/head", data("tagId" to arg("tagId")), web = true, expected = expected)
            "style/song" -> return official("/api/style-tag/home/song", data("tagId" to arg("tagId"), "cursor" to arg("cursor", "0"),
                "size" to arg("size", "30"), "sort" to arg("sort", "0")), web = true, expected = expected)
            "artist" -> return coroutineScope {
                val info = async { official("/api/v1/artist/$id", web = true, expected = expected) }
                val tracks = async { official("/api/v1/artist/songs", data("id" to id, "private_cloud" to "true", "work_type" to "1", "order" to "hot",
                    "offset" to arg("offset", "0"), "limit" to arg("limit", "100")), expected = expected) }
                // Albums load independently: an optional section must not hide playable songs.
                val raw = info.await(); val page = tracks.await()
                buildJsonObject {
                    artist(raw.obj("artist")).forEach { (key, value) -> put(key, value) }
                    put("songs", songs(page.array("songs"))); put("more", page["more"] ?: JsonPrimitive(false)); put("total", page["total"] ?: raw.obj("artist")["musicSize"] ?: JsonPrimitive(0))
                }
            }
            "artist/desc" -> return official("/api/artist/introduction", data("id" to id), web = true, expected = expected)
            "artist/overview" -> {
                val raw = official("/api/personal/home/page/artist/v2", data("artistId" to id), expected = expected,
                    clientProfile = NeteaseClientProfile.ANDROID).obj("data")
                val modules = raw.array("modules").mapNotNull { it as? JsonObject }
                fun resource(code: String) = modules.firstOrNull { it.text("blockCode") == code }?.obj("resource") ?: buildJsonObject {}
                val wiki = resource("ARTIST_ENCYCLOPEDIA").obj("encyclopediaData")
                return buildJsonObject {
                    put("songs", songs(resource("ARTIST_SONGS").obj("songData").array("songs")))
                    put("albums", JsonArray(resource("ARTIST_ALBUMS").obj("albumData").array("albums")
                        .mapNotNull { it as? JsonObject }.map { album(it) }))
                    put("artists", JsonArray(resource("ARTIST_MORE_ARTISTS").array("moreArtistData")
                        .mapNotNull { it as? JsonObject }.map(::artist)))
                    put("awardTitle", wiki.text("awardTitle")); put("awardCount", wiki.long("totalAwardCount"))
                    put("awardImages", JsonArray(wiki.array("rewardPicUrls").mapNotNull {
                        (it as? JsonPrimitive)?.contentOrNull?.replace("http:", "https:")?.let(::JsonPrimitive)
                    }))
                }
            }
            "artist/profile" -> {
                val raw = official("/api/artist/head/info/get", data("id" to id), expected = expected,
                    clientProfile = NeteaseClientProfile.ANDROID).obj("data")
                val profile = raw.obj("artist"); val user = raw.obj("user")
                if (profile.text("name").isBlank()) throw ApiException(ErrorKind.Parse)
                return buildJsonObject {
                    put("name", profile.text("name")); put("cover", profile.text("cover").replace("http:", "https:"))
                    put("avatar", profile.text("avatar").replace("http:", "https:"))
                    put("alias", profile.array("alias").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" / "))
                    put("identify", raw.obj("identify").text("imageDesc")); put("briefDesc", profile.text("briefDesc"))
                    put("identities", JsonArray(raw.array("secondaryExpertIdentiy").mapNotNull {
                        (it as? JsonObject)?.text("expertIdentiyName")?.takeIf(String::isNotBlank)?.let(::JsonPrimitive)
                    }))
                    put("gender", user.long("gender")); put("birthday", user.long("birthday"))
                    put("signature", user.text("signature")); put("createTime", user.long("createTime"))
                    put("songTotal", profile.long("musicSize")); put("albumTotal", profile.long("albumSize")); put("mvTotal", profile.long("mvSize"))
                }
            }
            "artist/fans" -> {
                val raw = official("/api/artist/follow/count/get", data("id" to id), expected = expected,
                    clientProfile = NeteaseClientProfile.ANDROID).obj("data")
                if ((raw["fansCnt"] as? JsonPrimitive)?.longOrNull == null) throw ApiException(ErrorKind.Parse)
                return buildJsonObject { put("fans", raw.long("fansCnt")); put("follows", raw.long("followCnt")) }
            }
            "artist/mv" -> {
                val raw = official("/api/artist/mvs", data("artistId" to id, "limit" to arg("limit", "20"),
                    "offset" to arg("offset", "0"), "total" to "true"), web = true, expected = expected)
                return buildJsonObject {
                    put("more", raw["hasMore"] ?: raw["more"] ?: JsonPrimitive(false))
                    put("mvs", JsonArray(raw.array("mvs").mapNotNull { it as? JsonObject }.map { mv ->
                        buildJsonObject {
                            put("id", mv.long("id")); put("name", mv.text("name"))
                            put("cover", mv.text("imgurl16v9").ifBlank { mv.text("imgurl") }.ifBlank { mv.text("cover") }.replace("http:", "https:"))
                            put("artistName", mv.text("artistName")); put("duration", mv.long("duration"))
                        }
                    }))
                }
            }
            "artist/albums" -> {
                val body = buildJsonObject {
                    put("limit", arg("limit", "30")); put("offset", arg("offset", "0")); put("total", "true")
                    if (arg("order") == "hot") put("order", "score")
                }
                val raw = official("/api/artist/albums/$id", body, web = true, expected = expected)
                return buildJsonObject { put("albums", JsonArray(raw.array("hotAlbums").mapNotNull { it as? JsonObject }.map { album(it) })); put("more", raw["more"] ?: JsonPrimitive(false)) }
            }
            "album" -> { val raw = official("/api/v1/album/$id", web = true, expected = expected); return album(raw.obj("album"), raw.array("songs")) }
            "mv/detail" -> return official("/api/v1/mv/detail", data("id" to arg("mvid")), web = true, expected = expected)
            "mv/url" -> return official("/api/song/enhance/play/mv/url", data("id" to id, "r" to arg("r", "1080")), web = true, expected = expected)
            "captcha/sent/v1" -> return official("/api/middle/captcha/sent/v1", data("cellphone" to arg("phone"), "ctcode" to arg("ctcode", "86"),
                "secrete" to "music_middleuser_pclogin", "scene" to "0"), expected = expected, saveCookies = false)
            "user/detail" -> return official("/api/v1/user/detail/${arg("uid")}", web = true, expected = expected)
            "user/subcount" -> return official("/api/subcount", web = true, expected = expected, authenticated = true)
            "playlist/create" -> return official("/api/playlist/create", data("name" to arg("name"), "privacy" to arg("privacy", "0"), "type" to "NORMAL"), web = true, expected = expected, authenticated = true)
            "playlist/name/update" -> return official("/api/playlist/update/name", data("id" to id, "name" to arg("name")), expected = expected, authenticated = true)
            "playlist/delete" -> return official("/api/playlist/remove", data("ids" to "[$id]"), web = true, expected = expected, authenticated = true)
            "playlist/subscribe" -> {
                val action = when (arg("t")) {
                    "1" -> "subscribe"
                    "2" -> "unsubscribe"
                    else -> throw IllegalArgumentException("Invalid playlist subscription action")
                }
                return official("/api/playlist/$action", data("id" to id), expected = expected, authenticated = true)
            }
        }
        // Unmapped routes fail immediately; music requests never fall back to CurrentMusic.
        throw ApiException(ErrorKind.NotFound)
    }
    suspend fun daily(expectedRevision: Long? = null): JsonObject {
        val expected = sessions.snapshot()
        if (expectedRevision != null && expectedRevision != expected.revision) throw ApiException(ErrorKind.NeteaseSessionChanged)
        val raw = if (sessions.state.value.loggedIn && !sessions.state.value.stale) official("/api/v3/discovery/recommend/songs", web = true, expected = expected, authenticated = true)
            else official("/api/personalized/newsong", data("type" to "recommend", "limit" to "30"), web = true, expected = expected)
        val tracks = raw.obj("data").array("dailySongs").takeIf { it.isNotEmpty() }
            ?: raw.array("recommend").takeIf { it.isNotEmpty() }
            ?: JsonArray(raw.array("result").mapNotNull { (it as? JsonObject)?.get("song") })
        val forYou = if (expected.credential.profile != null && !expected.credential.stale)
            homeRadioRecommendations(expected).takeIf { it.isNotEmpty() } ?: tracks else tracks
        return buildJsonObject { put("daily", songs(tracks)); put("forYou", songs(forYou)); put("artists", JsonArray(emptyList())) }
    }

    /** FM returns small batches. Keep successful batches even if a later request times out;
     * exclusions, a request cap and a shared deadline prevent duplicate or endless loading. */
    private suspend fun homeRadioRecommendations(expected: NeteaseSession): JsonArray {
        val collected = linkedMapOf<Long, JsonObject>()
        withTimeoutOrNull(3_000) {
            for (batch in 0 until 4) {
                val result = appResult { official("/api/v1/radio/get", buildJsonObject {
                    put("mode", "DEFAULT"); put("subMode", ""); put("limit", 3)
                    put("unplaySongIds", collected.keys.joinToString(",")); put("entranceType", "")
                    put("openAidj", false); put("aidjReqTimes", 0)
                }, expected = expected, authenticated = true, clientProfile = NeteaseClientProfile.ANDROID) }
                if (result !is AppResult.Success) break
                val data = result.value["data"]
                val rows = data as? JsonArray ?: (data as? JsonObject)?.array("songs") ?: JsonArray(emptyList())
                val before = collected.size
                for (row in rows) {
                    val raw = row as? JsonObject ?: continue
                    val normalized = song(raw["songInfo"] as? JsonObject ?: raw)
                    val id = normalized.long("ncm_id")
                    if (id > 0 && normalized.text("name").isNotBlank()) collected.putIfAbsent(id, normalized)
                    if (collected.size >= 12) break
                }
                if (collected.size == before || collected.size >= 12) break
            }
        }
        // Switching accounts must discard all batches belonging to the old account.
        sessions.check(expected)
        return JsonArray(collected.values.toList())
    }
    suspend fun recent(limit: Int = 50, expectedRevision: Long? = null): JsonObject {
        val expected = sessions.snapshot()
        if (expectedRevision != null && expectedRevision != expected.revision) throw ApiException(ErrorKind.NeteaseSessionChanged)
        if (!sessions.state.value.loggedIn) return buildJsonObject { put("songs", JsonArray(emptyList())) }
        val raw = official("/api/play-record/song/list", params("limit" to JsonPrimitive(limit)), web = true, expected = expected, authenticated = true)
        return buildJsonObject { put("songs", songs(JsonArray(raw.obj("data").array("list").mapNotNull { (it as? JsonObject)?.get("data") }))) }
    }

    // Called under listeningMutex. Naming is best effort and existing sessions can register
    // on their next playback. A rejected name must not invalidate the user's login.
    private suspend fun namePlaybackDevice(expected: NeteaseSession) {
        val now = System.nanoTime()
        if (deviceNameRevision == expected.revision &&
            (deviceNameConfirmed || now - deviceNameAttemptAt < TimeUnit.MINUTES.toNanos(5))) return
        deviceNameRevision = expected.revision
        deviceNameAttemptAt = now
        deviceNameConfirmed = false
        try {
            val response = transport.request("/api/deviceinfo/center/upload",
                data("deviceName" to NETEASE_PLAYBACK_DEVICE_NAME), session = expected, saveCookies = false,
                clientProfile = NeteaseClientProfile.PLAYBACK, callTimeoutMs = 5_000)
            deviceNameConfirmed = response.body.long("code") == 200L
        } catch (_: ApiException) {
            // The listening report still carries the device name and checks the session.
        } catch (_: IOException) {
            // Retry naming on a later playback after the cooldown.
        }
    }

    suspend fun recordPlay(id: Long, milliseconds: Long? = null, expectedRevision: Long? = null) = listeningMutex.withLock {
        val expected = sessions.snapshot()
        if (expectedRevision != null && expectedRevision != expected.revision) throw ApiException(ErrorKind.NeteaseSessionChanged)
        if (!sessions.state.value.loggedIn || sessions.state.value.stale) return@withLock
        val owner = expected.revision to id
        if (milliseconds == null || listeningOwner != owner) {
            listeningOwner = owner; listeningMs = 0; listeningReported = false
        }
        if (milliseconds != null) {
            listeningMs += milliseconds.coerceAtLeast(0)
            // MusicService supplies 15-second deltas. Submit one qualified listen per
            // playback instead of treating every delta as a completed song.
            if (listeningReported || listeningMs < 60_000) return@withLock
        }
        val event = buildJsonObject {
            put("action", if (milliseconds == null) "startplay" else "play")
            put("json", buildJsonObject {
                put("id", id); put("type", "song"); put("mainsite", "1"); put("mainsiteWeb", "1"); put("source", "list"); put("sourceId", "0")
                put("content", "id=0")
                if (milliseconds != null) { put("time", listeningMs / 1000); put("end", "playend"); put("download", 0) }
            })
        }
        namePlaybackDevice(expected)
        official("/api/feedback/weblog", data("logs" to JsonArray(listOf(event)).toString()), clientLog = true,
            expected = expected, authenticated = true, clientProfile = NeteaseClientProfile.PLAYBACK)
        if (milliseconds != null) listeningReported = true
    }
}
