package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.library.Daily
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.parser.LyricsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest

/**
 * QQ desktop/mobile uses the official Tencent HTTP CGI directly. The legacy ApiClient path is
 * retained only for focused repository tests and older injected fakes.
 */
class QqMusicRepository(private val api: ApiClient, private val owner: () -> RequestSession,
    private val tokenStore: TokenStore? = null, private val direct: QqDirectMusicClient? = null,
    private val clockMillis: () -> Long = System::currentTimeMillis) {
    private companion object {
        const val PROACTIVE_REFRESH_COOLDOWN_MS = 5 * 60 * 1_000L
        const val PLAYLIST_TRACK_CHUNK_SIZE = 100
    }
    private data class AudioSnapshot(val identity: String, val generation: Long)
    private val mutableState = MutableStateFlow(QqAccountState())
    val state: StateFlow<QqAccountState> = mutableState
    private val likes = MutableStateFlow<Set<Long>>(emptySet())
    val likedState: StateFlow<Set<Long>> = likes
    private val knownLikes = mutableSetOf<Long>()
    private val mutableKnownLikeState = MutableStateFlow<Set<Long>>(emptySet())
    /** IDs whose current liked/unliked state has been confirmed by QQ. */
    val knownLikeState: StateFlow<Set<Long>> = mutableKnownLikeState
    private var selectedOwner: RequestSession? = null
    private var credential: String? = null
    private var generation = 0L
    private var persisted = mutableMapOf<String, JsonObject>()
    private val playlistMetadata = mutableMapOf<String, Playlist>()
    private val playlistSubscriptions = mutableMapOf<String, Boolean?>()
    private val qrOwners = mutableMapOf<String, RequestSession>()
    private val writeMutex = Mutex()
    private val refreshMutex = Mutex()
    private val likesRefreshMutex = Mutex()
    private val likedReads = SessionReadCache(::session, { state.value.revision })
    private var radioPoolId: String = ""
    private var radioSceneId: String = ""
    private val persistenceMutex = Mutex()
    private var homeSnapshot = QqHomeSnapshot()
    @Volatile private var lastProactiveRefreshAttemptMs = Long.MIN_VALUE / 2

    fun cachedHome(): QqHomeSnapshot = synchronized(this) { homeSnapshot }
    fun cacheHome(snapshot: QqHomeSnapshot) = synchronized(this) { homeSnapshot = snapshot }

    init {
        runCatching { tokenStore?.read()?.let { raw -> ApiJson.parseToJsonElement(raw) as? JsonObject } }
            .getOrNull()?.forEach { (key, value) -> (value as? JsonObject)?.let { persisted[key] = it } }
        selectOwner()
    }

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    private fun legacyDirectOwnerKey(value: RequestSession) = digest("qq-direct\n" + value.server.trimEnd('/'))
    private fun ownerKey(value: RequestSession) = digest(
        if (direct != null) "qq-direct"
        else value.server.trimEnd('/') + "\n" + value.token.orEmpty(),
    )
    private fun resetKnownLikes() {
        likedReads.clear()
        knownLikes.clear()
        mutableKnownLikeState.value = emptySet()
    }
    private fun accountKeyLocked(): String {
        val current = credential ?: return "guest"
        return state.value.uin.takeIf(String::isNotBlank)
            ?: direct?.credentialUin(current).orEmpty().takeIf(String::isNotBlank)
            ?: digest(current)
    }
    private fun identityLocked() = "qqmusic:" + ownerKey(owner()) + ":" + accountKeyLocked()
    private fun currentSnapshotLocked(): AudioSnapshot {
        selectOwner()
        return AudioSnapshot(identityLocked(), generation)
    }
    private fun audioSnapshot() = synchronized(this) { currentSnapshotLocked() }
    private fun requireCurrentLocked(expected: AudioSnapshot) {
        if (currentSnapshotLocked() != expected)
            throw ApiException(ErrorKind.AudioSourceChanged, userMessage = "音乐账号已切换，请重试")
    }
    private fun publishResolvedLikes(expected: AudioSnapshot, resolved: List<Pair<Song, Boolean>>) =
        synchronized(this) {
            requireCurrentLocked(expected)
            val nextKnown = knownLikes.toMutableSet()
            val nextLiked = likes.value.toMutableSet()
            resolved.forEach { (song, liked) ->
                nextKnown += song.id
                if (liked) nextLiked += song.id else nextLiked -= song.id
            }
            knownLikes.clear(); knownLikes += nextKnown
            likes.value = nextLiked
            mutableKnownLikeState.value = nextKnown
        }
    private fun publishLikedSongs(expected: AudioSnapshot, songs: List<Song>) = synchronized(this) {
        requireCurrentLocked(expected)
        val liked = songs.map { it.id }.toSet()
        knownLikes.clear(); knownLikes += liked
        likes.value = liked
        mutableKnownLikeState.value = liked
    }
    private fun publishSingleLike(expected: AudioSnapshot, song: Song, liked: Boolean) = synchronized(this) {
        requireCurrentLocked(expected)
        likedReads.clear()
        knownLikes += song.id
        likes.value = if (liked) likes.value + song.id else likes.value - song.id
        mutableKnownLikeState.value = knownLikes.toSet()
    }
    private fun removeLegacyDirectEntriesLocked(activeKey: String, ownerSession: RequestSession?) {
        val directClient = direct ?: return
        val legacyKey = ownerSession?.let(::legacyDirectOwnerKey)
        persisted.entries.removeAll { (entryKey, entryValue) ->
            entryKey != activeKey && (entryKey == legacyKey || directClient.isCredential(entryValue.text("session")))
        }
    }
    @Synchronized fun selectOwner() {
        val next = owner()
        if (selectedOwner == next) return
        selectedOwner = next; generation++; qrOwners.clear(); playlistMetadata.clear(); playlistSubscriptions.clear()
        homeSnapshot = QqHomeSnapshot()
        resetKnownLikes(); likes.value = emptySet()
        val key = ownerKey(next)
        val saved = persisted[key] ?: if (direct != null) {
            val migrated = persisted[legacyDirectOwnerKey(next)]?.takeIf { direct.isCredential(it.text("session")) }
                ?: persisted.entries.firstOrNull { (entryKey, entryValue) ->
                    entryKey != key && direct.isCredential(entryValue.text("session"))
                }?.value
            migrated?.also { persisted[key] = it }
        } else null
        removeLegacyDirectEntriesLocked(key, next)
        val stored = saved?.text("session")?.takeIf(String::isNotBlank)
        credential = stored?.takeIf { direct == null || direct.isCredential(it) }
        val activeProfile = saved?.takeIf { credential != null }
        mutableState.value = QqAccountState(credential != null, activeProfile?.text("nickname").orEmpty(),
            activeProfile?.text("avatar").orEmpty(), activeProfile?.text("uin").orEmpty(), generation)
    }
    fun session(): RequestSession { selectOwner(); return owner() }
    val audioIdentity: String get() = audioSnapshot().identity
    val directMode: Boolean get() = direct != null
    fun isLiked(song: Song) = song.musicSource == MusicSource.QQ_MUSIC && song.id in likes.value

    private suspend fun persist() = persistenceMutex.withLock {
        val snapshot = synchronized(this) {
            val ownerSession = selectedOwner ?: return@withLock
            val key = ownerKey(ownerSession)
            if (credential == null) persisted.remove(key) else persisted[key] = buildJsonObject {
                put("session", credential); put("nickname", state.value.nickname); put("avatar", state.value.avatar); put("uin", state.value.uin)
            }
            removeLegacyDirectEntriesLocked(key, ownerSession)
            while (persisted.size > 8) persisted.remove(persisted.keys.first())
            JsonObject(persisted.toMap()).toString()
        }
        withContext(Dispatchers.IO) { tokenStore?.write(snapshot) }
    }

    private fun ensureOwner(expected: RequestSession, revision: Long) {
        selectOwner()
        if (owner() != expected || generation != revision)
            throw ApiException(ErrorKind.AudioSourceChanged, userMessage = "音乐账号已切换，请重试")
    }
    private suspend fun clearLocalQqSession(expected: RequestSession? = null, revision: Long? = null) {
        selectOwner()
        val changed = synchronized(this) {
            if (expected != null && (owner() != expected || generation != revision)) return@synchronized false
            val hadSession = credential != null || state.value.loggedIn || state.value.nickname.isNotBlank() ||
                state.value.avatar.isNotBlank() || state.value.uin.isNotBlank()
            credential = null
            generation++
            homeSnapshot = QqHomeSnapshot()
            resetKnownLikes(); likes.value = emptySet()
            mutableState.value = QqAccountState(revision = generation)
            qrOwners.clear()
            playlistMetadata.clear()
            playlistSubscriptions.clear()
            hadSession
        }
        // The session is already gone from memory; a cancelled caller must not leave it on disk.
        if (changed) withContext(NonCancellable) { persist() }
    }

    private suspend fun tryRefreshSession(
        expected: RequestSession,
        revision: Long,
        failedCredential: String,
        clearOnUnauthorized: Boolean,
    ): Boolean = refreshMutex.withLock {
        val current = synchronized(this) {
            selectOwner()
            if (owner() != expected || generation != revision) return@withLock false
            credential
        }
        if (current.isNullOrBlank()) return@withLock false
        if (current != failedCredential) return@withLock true
        val directClient = direct ?: return@withLock false
        if (!directClient.canRefresh(current)) {
            if (clearOnUnauthorized) clearLocalQqSession(expected, revision)
            return@withLock false
        }
        lastProactiveRefreshAttemptMs = clockMillis()
        val refreshed = try {
            val raw = directClient.call(
                path = "login/refresh",
                query = mapOf("credential" to current),
                body = buildJsonObject {},
                method = "POST",
                requiresSession = true,
                login = false,
                qr = false,
            )
            ensureOwner(expected, revision)
            val data = payload(raw)
            data.text("token", "session").takeIf { it.isNotBlank() && directClient.isCredential(it) }
                ?: throw ApiException(ErrorKind.Unauthorized, 401, "QQ 音乐登录态续期失败，请重新登录")
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: ApiException) {
            if (failure.kind == ErrorKind.Unauthorized && clearOnUnauthorized) {
                clearLocalQqSession(expected, revision)
            }
            return@withLock false
        }
        withContext(NonCancellable) {
            val updated = synchronized(this@QqMusicRepository) {
                if (owner() != expected || generation != revision) return@synchronized false
                credential = refreshed
                val uin = state.value.uin.ifBlank { directClient.credentialUin(refreshed) }
                if (uin != state.value.uin) {
                    mutableState.value = state.value.copy(uin = uin)
                }
                true
            }
            if (updated) persist()
            updated
        }
    }

    suspend fun ensureFreshSession() {
        val directClient = direct ?: return
        val snapshot = synchronized(this) {
            selectOwner()
            Triple(owner(), generation, credential)
        }
        val expected = snapshot.first
        val revision = snapshot.second
        val qq = snapshot.third ?: return
        if (!directClient.needsProactiveRefresh(qq)) return
        if (clockMillis() - lastProactiveRefreshAttemptMs < PROACTIVE_REFRESH_COOLDOWN_MS) return
        tryRefreshSession(expected, revision, qq, clearOnUnauthorized = false)
    }

    private suspend fun call(path: String, query: Map<String, String> = emptyMap(), requiresSession: Boolean = false,
        method: String = "GET", body: JsonObject? = null, login: Boolean = false, qr: Boolean = false,
        retryTransientRead: Boolean = false, timeoutMillis: Long? = null,
        expectedAudio: AudioSnapshot? = null): JsonObject {
        val requestOwner = synchronized(this) {
            selectOwner()
            if (expectedAudio != null && currentSnapshotLocked() != expectedAudio)
                throw ApiException(ErrorKind.AudioSourceChanged, userMessage = "音乐账号已切换，请重试")
            Triple(owner(), generation, credential)
        }
        val expected = requestOwner.first; val revision = requestOwner.second; val qq = requestOwner.third
        if (requiresSession && qq.isNullOrBlank())
            throw ApiException(ErrorKind.Forbidden, userMessage = "请先登录 QQ 音乐")
        if (direct != null) {
            val isLoginOrRefresh = login || path == "login/refresh" || path == "logout"
            var activeCredential = qq
            if (requiresSession && !isLoginOrRefresh && !activeCredential.isNullOrBlank() &&
                direct.needsProactiveRefresh(activeCredential) &&
                clockMillis() - lastProactiveRefreshAttemptMs >= PROACTIVE_REFRESH_COOLDOWN_MS
            ) {
                if (tryRefreshSession(expected, revision, activeCredential, clearOnUnauthorized = false)) {
                    activeCredential = synchronized(this) {
                        ensureOwner(expected, revision)
                        credential
                    }
                }
            }
            suspend fun invokeDirect(cred: String?): JsonObject {
                val directQuery = if (!cred.isNullOrBlank()) query + ("credential" to cred) else query
                val raw = direct.call(path, directQuery, body, method, requiresSession, login, qr)
                ensureOwner(expected, revision)
                val code = (raw["code"] as? JsonPrimitive)?.intOrNull
                if (code == 401 && requiresSession) {
                    throw ApiException(ErrorKind.Unauthorized, 401, "QQ 音乐登录已失效，请重新登录")
                }
                return raw
            }
            return try {
                invokeDirect(activeCredential)
            } catch (failure: ApiException) {
                if (failure.kind != ErrorKind.Unauthorized || !requiresSession || isLoginOrRefresh || activeCredential.isNullOrBlank()) {
                    throw failure
                }
                val refreshed = tryRefreshSession(expected, revision, activeCredential, clearOnUnauthorized = true)
                if (!refreshed) throw failure
                val nextCredential = synchronized(this) {
                    ensureOwner(expected, revision)
                    credential
                }
                try {
                    invokeDirect(nextCredential)
                } catch (retryFailure: ApiException) {
                    if (retryFailure.kind == ErrorKind.Unauthorized && !nextCredential.isNullOrBlank()) {
                        clearLocalQqSession(expected, revision)
                    }
                    throw retryFailure
                }
            }
        }
        if ((requiresSession || login) && expected.token.isNullOrBlank())
            throw ApiException(ErrorKind.Forbidden, userMessage = "请先登录 CurrentMusic 账号，再连接 QQ 音乐")
        val authenticated = requiresSession || login
        val raw = try {
            suspend fun requestOnce() = api.request(method, "qqmusic/$path", query, body, authenticated,
                expectedSession = if (authenticated) expected else RequestSession(expected.server, null),
                retryConnection = method == "GET",
                callTimeoutMillis = timeoutMillis ?: if (path == "login/qr/check") 45_000 else 30_000,
                projectOnly = true, extraHeaders = if (authenticated && !qq.isNullOrBlank() && !login) mapOf("X-QQ-Session" to qq) else emptyMap())
            if (!retryTransientRead || method != "GET") requestOnce() else {
                var response: JsonElement? = null
                var attempt = 0
                while (response == null) {
                    try {
                        response = requestOnce()
                    } catch (failure: ApiException) {
                        ensureOwner(expected, revision)
                        if (attempt >= 2 || failure.kind != ErrorKind.Server || failure.status !in 502..504) throw failure
                        delay(if (attempt == 0) 350 else 1_000)
                        ensureOwner(expected, revision)
                        attempt++
                    }
                }
                response
            }
        } catch (e: ApiException) {
            if (e.kind == ErrorKind.Unauthorized && !qq.isNullOrBlank() && !login)
                clearLocalQqSession(expected, revision)
            throw e
        }
        ensureOwner(expected, revision)
        val obj = raw as? JsonObject ?: throw ApiException(ErrorKind.Parse)
        val code = (obj["code"] as? JsonPrimitive)?.intOrNull
        if (code == 401 && requiresSession) {
            clearLocalQqSession(expected, revision)
            throw ApiException(ErrorKind.Unauthorized, 401, "QQ 音乐登录已失效，请重新扫码")
        }
        if (code != null && code !in setOf(0, 200) && !(qr && code in 800..804))
            throw ApiException(if (code == 429) ErrorKind.RateLimited else ErrorKind.Server, code,
                obj.text("failureHint", "message", "error").take(240).ifBlank { "QQ 音乐请求失败（$code）" })
        // Some legacy routes wrap a separate business response inside data.
        val nested = obj["data"] as? JsonObject
        val nestedCode = (nested?.get("code") as? JsonPrimitive)?.intOrNull
        if (nestedCode == 401 && requiresSession) {
            clearLocalQqSession(expected, revision)
            throw ApiException(ErrorKind.Unauthorized, 401, "QQ 音乐登录已失效，请重新扫码")
        }
        if (nestedCode != null && nestedCode !in setOf(0, 200) && !(qr && nestedCode in 800..804))
            throw ApiException(ErrorKind.Server, nestedCode, "QQ 音乐上游返回异常（$nestedCode）")
        return obj
    }
    private fun payload(raw: JsonObject): JsonObject = (raw["data"] as? JsonObject) ?: raw
    private suspend fun native(path: String, query: Map<String, String> = emptyMap(), requiresSession: Boolean = false,
        expectedAudio: AudioSnapshot? = null) =
        payload(call("native/$path", query, requiresSession, expectedAudio = expectedAudio))
    private suspend fun write(path: String, body: JsonObject, expectedAudio: AudioSnapshot? = null): JsonObject =
        payload(call("native/$path", requiresSession = true, method = "POST",
            body = JsonObject(body + ("confirm" to JsonPrimitive(1))), expectedAudio = expectedAudio))
    private suspend fun <T> withWriteOwner(expected: AudioSnapshot = audioSnapshot(), block: suspend () -> T): T {
        return writeMutex.withLock {
            if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
            block()
        }
    }
    private fun mid(song: Song): String = song.externalIds.qqMusicId?.takeIf { song.musicSource == MusicSource.QQ_MUSIC }
        ?: song.qqMusic?.mid?.takeIf { song.musicSource == MusicSource.QQ_MUSIC }
        ?: throw ApiException(ErrorKind.Parse, userMessage = "不是 QQ 音乐歌曲")
    private fun remoteId(id: String): String = id.takeIf { it.isNotBlank() && it.length <= 100 && it.matches(Regex("[a-zA-Z0-9_-]+")) }
        ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐资源标识无效")

    suspend fun channels(): QqLoginCapabilities =
        QqMusicParsing.loginCapabilities(payload(call("login/channels")))
    suspend fun qrKey(channel: String = "qqmusic"): String {
        require(channel in setOf("qq", "qqmusic", "wechat"))
        val expected = owner()
        val data = payload(call("login/qr/key", method = "POST", body = buildJsonObject { put("channel", channel) }, login = true))
        val key = data.text("unikey", "key").ifBlank { throw ApiException(ErrorKind.Parse) }
        if (expected != owner()) throw ApiException(ErrorKind.AudioSourceChanged)
        synchronized(this) { qrOwners[key] = expected }
        return key
    }
    @Synchronized private fun checkQr(key: String) {
        selectOwner()
        if (qrOwners[key] != selectedOwner) throw ApiException(ErrorKind.AudioSourceChanged, userMessage = "二维码已失效，请重新生成")
    }
    suspend fun qrImage(key: String): String {
        checkQr(key)
        return payload(call("login/qr/create", method = "POST", body = buildJsonObject { put("key", key) }, login = true)).text("qrimg")
            .takeIf { it.startsWith("data:image/") } ?: throw ApiException(ErrorKind.Parse)
    }
    suspend fun sendPhoneCode(phone: String, areaCode: String = "86"): QqPhoneCodeResult {
        val data = payload(call(
            "login/phone/code",
            method = "POST",
            body = buildJsonObject {
                put("phone", phone)
                put("areaCode", areaCode)
            },
            login = true,
        ))
        return QqPhoneCodeResult(
            sent = data.flag("sent"),
            securityUrl = data.text("securityUrl", "security_url"),
            message = data.text("message", "errMsg"),
        )
    }

    suspend fun loginWithPhone(phone: String, code: String, areaCode: String = "86"): QqAccountState {
        val expected = synchronized(this) { currentSnapshotLocked() }
        val raw = call(
            "login/phone/verify",
            method = "POST",
            body = buildJsonObject {
                put("phone", phone)
                put("code", code)
                put("areaCode", areaCode)
            },
            login = true,
            expectedAudio = expected,
        )
        val data = payload(raw)
        val token = data.text("session", "token").takeIf(String::isNotBlank)
            ?: throw ApiException(ErrorKind.Parse)
        if (direct != null && !direct.isCredential(token)) throw ApiException(ErrorKind.Parse)
        commitLoginSession(expected, token, data)
        val current = state.value
        if (current.nickname.isBlank() || current.avatar.isBlank()) {
            runCatching { profile() }
        }
        return state.value
    }

    private suspend fun commitLoginSession(
        expected: AudioSnapshot,
        token: String,
        data: JsonObject,
        beforeCommit: () -> Unit = {},
    ) {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            synchronized(this@QqMusicRepository) {
                requireCurrentLocked(expected)
                beforeCommit()
                credential = token
                generation++
                homeSnapshot = QqHomeSnapshot()
                resetKnownLikes()
                likes.value = emptySet()
                playlistMetadata.clear()
                playlistSubscriptions.clear()
                mutableState.value = profileState(data, true).copy(revision = generation)
            }
            persist()
        }
    }

    suspend fun qrCheck(key: String): Int {
        val expected = synchronized(this) {
            checkQr(key)
            currentSnapshotLocked()
        }
        val raw = call("login/qr/check", method = "POST", body = buildJsonObject { put("key", key) },
            login = true, qr = true, expectedAudio = expected)
        val data = payload(raw)
        val code = data.number("code").toInt().takeIf { it in 800..804 } ?: raw.number("code").toInt()
        if (code == 803) {
            val token = data.text("session", "token").takeIf(String::isNotBlank) ?: throw ApiException(ErrorKind.Parse)
            if (direct != null && !direct.isCredential(token)) throw ApiException(ErrorKind.Parse)
            commitLoginSession(expected, token, data) {
                checkQr(key)
                qrOwners.remove(key)
            }
        }
        return code
    }
    suspend fun qrCancel(key: String) {
        val previousOwner = synchronized(this) { qrOwners.remove(key) }
        val body = buildJsonObject { put("key", key) }
        if (direct != null) direct.call("login/qr/cancel", emptyMap(), body, "POST", false, true, false)
        else if (previousOwner != null && previousOwner == owner())
            call("login/qr/cancel", method = "POST", body = body, login = true)
    }
    private fun profileState(raw: JsonObject, loggedIn: Boolean): QqAccountState {
        val p = (raw["profile"] as? JsonObject) ?: raw
        return QqAccountState(loggedIn, p.text("nickname", "nick", "name").ifBlank { state.value.nickname },
            profileAvatar(p).ifBlank { state.value.avatar },
            p.text("uin", "uid", "musicid").ifBlank { state.value.uin }, generation)
    }
    private fun profileAvatar(raw: JsonObject): String {
        val keys = setOf("avatar", "avatarurl", "headpic", "headurl", "figureurl", "figure_url", "logo", "pic")
        fun find(value: kotlinx.serialization.json.JsonElement, depth: Int = 0): String {
            if (depth > 5) return ""
            return when (value) {
                is JsonObject -> value.entries.firstOrNull { (key, child) ->
                    key.lowercase() in keys && (child as? JsonPrimitive)?.contentOrNull?.startsWith("http") == true
                }?.let { (it.value as JsonPrimitive).content } ?: value.values.firstNotNullOfOrNull { find(it, depth + 1).takeIf(String::isNotBlank) }.orEmpty()
                is JsonArray -> value.firstNotNullOfOrNull { find(it, depth + 1).takeIf(String::isNotBlank) }.orEmpty()
                else -> ""
            }
        }
        return find(raw).https().replace("\\/", "/")
    }
    suspend fun status(): QqAccountState {
        val data = payload(call("login/status", requiresSession = true))
        val profile = data["profile"] as? JsonObject
        if (profile == null) {
            clearLocalQqSession()
            throw ApiException(ErrorKind.Forbidden, userMessage = "QQ 音乐登录已失效，请重新登录")
        }
        val resolved = if (profileAvatar(data).isBlank() && profileAvatar(profile).isBlank())
            appResult { native("user/detail", requiresSession = true) }.let { detail ->
                if (detail is AppResult.Success) profileState(detail.value, true)
                else profileState(data, true)
            }
        else profileState(data, true)
        mutableState.value = resolved.copy(revision = state.value.revision); persist(); return state.value
    }
    suspend fun profile(): QqAccountState {
        val data = native("user/detail", requiresSession = true)
        val current = profileState(data, true)
        if (current.avatar.isBlank() && current.nickname.isBlank() && current.uin.isBlank()) return state.value
        mutableState.value = current.copy(revision = state.value.revision); persist()
        return state.value
    }
    suspend fun refresh() {
        val requestOwner = synchronized(this) {
            selectOwner()
            Triple(owner(), generation, credential)
        }
        val expected = requestOwner.first
        val revision = requestOwner.second
        val qq = requestOwner.third
        if (qq.isNullOrBlank()) throw ApiException(ErrorKind.Forbidden, userMessage = "请先登录 QQ 音乐")
        val data = payload(call("login/refresh", requiresSession = true, method = "POST", body = buildJsonObject {}))
        val nextToken = data.text("token", "session").takeIf {
            it.isNotBlank() && (direct == null || direct.isCredential(it))
        } ?: throw ApiException(ErrorKind.Unauthorized, 401, "QQ 音乐登录态续期失败，请重新登录")
        withContext(NonCancellable) {
            synchronized(this@QqMusicRepository) {
                ensureOwner(expected, revision)
                credential = nextToken
            }
            persist()
        }
    }
    suspend fun logout() {
        try { call("logout", requiresSession = true, method = "POST", body = buildJsonObject { put("confirm", 1) }) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { }
        finally { clearLocalQqSession() }
    }

    suspend fun search(query: String, offset: Int = 0, type: String = "song"): QqSearchPage {
        val keywords = query.trim()
        require(keywords.isNotEmpty() && keywords.codePointCount(0, keywords.length) <= 60)
        require(type in setOf("song", "artist", "album", "playlist")); require(offset in 0..1000)
        val raw = payload(call("search", mapOf("keywords" to keywords, "type" to type, "offset" to "$offset", "limit" to "30"),
            retryTransientRead = true))
        val total = (raw["totals"] as? JsonObject)?.number(type)?.toInt() ?: 0
        val more = (raw["hasMore"] as? JsonObject)?.flag(type) ?: false
        val songs = if (type == "song") QqMusicParsing.songs(raw) else emptyList()
        val entries = if (type == "song") emptyList() else raw.array(type + "s", type).mapNotNull { QqMusicParsing.entry(it, type) }
        return QqSearchPage(songs, entries, total, more && offset + 30 <= 1000)
    }
    suspend fun suggestions(query: String): List<String> = native("search/suggest", mapOf("keyword" to query.trim().take(60)))
        .array("suggestions").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    suspend fun hotSearch(): List<String> = native("search/hot").array("hotkeys").mapNotNull { (it as? JsonObject)?.text("keyword", "title")?.takeIf(String::isNotBlank) }
    suspend fun detail(song: Song): Song = detail(mid(song))
    suspend fun detail(id: String): Song = QqMusicParsing.songs(payload(call("song/detail", mapOf("ids" to remoteId(id))))).firstOrNull()
        ?: throw ApiException(ErrorKind.NotFound)
    suspend fun source(song: Song, quality: AudioQuality): AudioSource {
        val requestedLevel = when (quality) {
            AudioQuality.STANDARD -> "standard"
            AudioQuality.HIGHER -> "higher"
            AudioQuality.EXHIGH -> "exhigh"
            AudioQuality.LOSSLESS -> "lossless"
            AudioQuality.HIRES -> "hires"
            AudioQuality.QQ_MASTER, AudioQuality.QQ_STUDIO, AudioQuality.QQ_SURROUND,
            AudioQuality.QQ_DTS_X, AudioQuality.QQ_NAC, AudioQuality.DOLBY -> quality.value
            else -> "auto"
        }
        val expectedAudio = audioSnapshot()
        // The legacy server has no O801 tier. The direct client handles all wire encodings.
        if (direct != null) return resolveSource(song, requestedLevel, requestedLevel, expectedAudio)
        val requestedLevels = QqMusicStreamQuality.fallbackLevels(requestedLevel)
        for (level in requestedLevels) {
            try {
                return resolveSource(song, level, requestedLevel, expectedAudio)
            } catch (failure: ApiException) {
                if (failure.kind != ErrorKind.AudioUnavailable || requestedLevels.last() == level) throw failure
            }
        }
        throw ApiException(ErrorKind.AudioUnavailable)
    }

    private suspend fun resolveSource(
        song: Song, level: String, requestedLevel: String, expectedAudio: AudioSnapshot? = null,
    ): AudioSource {
        val raw = payload(call("song/url", buildMap {
            put("id", mid(song))
            put("level", level)
            song.qqMusic?.mediaMid?.takeIf(String::isNotBlank)?.let { put("mediaMid", it) }
        }, requiresSession = true, expectedAudio = expectedAudio))
        val url = raw.text("url")
        if (url.toHttpUrlOrNull() == null)
            throw ApiException(ErrorKind.AudioUnavailable, userMessage = "QQ 音乐未提供可用播放地址，请检查歌曲和账号权限")
        return AudioSource(url, raw.text("level").ifBlank { level }, raw.number("sampleRate", "sr").toInt(), raw.number("channelCount", "ch").toInt(),
            format = raw.text("type", "format"), md5 = raw.text("md5"), validForSeconds = raw.number("expi").takeIf { it > 0 } ?: 30,
            source = "qqmusic", requestedLevel = requestedLevel, bitrate = raw.number("br", "bitrate"), bits = raw.number("bits").toInt(), size = raw.number("size"),
            durationMs = raw.number("durationMs"), expectedDurationMs = song.durationMs)
    }
    suspend fun lyrics(song: Song): LyricsDocument = LyricsParser.parse(call("lyric", mapOf("id" to mid(song))))

    suspend fun daily(): Daily {
        selectOwner()
        val songs = if (state.value.loggedIn) QqMusicParsing.songs(native("user/daily-songs", requiresSession = true))
            else QqMusicParsing.songs(native("recommend/new-songs", mapOf("area" to "1")))
        return Daily(songs, songs.take(12), emptyList())
    }
    suspend fun recommendedPlaylists(): List<Playlist> = native("recommend/playlists", mapOf("limit" to "20"))
        .array("playlists").mapNotNull { QqMusicParsing.playlist(it) }
    suspend fun guessYouLike(): List<Song> = QqMusicParsing.songs(
        native("user/guess-you-like", requiresSession = true))
    suspend fun recentlyPlayed(limit: Int = 100): List<Song> {
        val maxSongs = limit.coerceIn(1, 100)
        return QqMusicParsing.songs(
            native("user/recently-played", mapOf("limit" to "$maxSongs"), requiresSession = true)
        ).take(maxSongs)
    }

    suspend fun listeningRankPage(range: String = "week"): QqListeningRankPage {
        require(range in setOf("day", "week", "month", "year"))
        return QqMusicParsing.listeningRankPage(
            native("user/listening-rank", mapOf("range" to range), requiresSession = true))
    }
    suspend fun listeningRank(range: String = "week"): List<Song> =
        listeningRankPage(range).entries.map(QqListeningRankEntry::song)
    suspend fun categories(): List<QqMusicCategory> = QqMusicParsing.categories(
        payload(call("native/recommend/categories/all", retryTransientRead = true)))
    suspend fun categoryPlaylists(categoryId: String, offset: Int = 0, limit: Int = 30,
        sortId: Int = 3): QqCategoryPlaylistPage {
        val id = categoryId.trim().toIntOrNull()?.takeIf { it > 0 }?.toString()
            ?: throw IllegalArgumentException("QQ 音乐分类标识无效")
        require(offset in 0..10_000) { "QQ 音乐分类歌单偏移量无效" }
        require(limit in 1..100) { "QQ 音乐分类歌单数量无效" }
        require(sortId > 0) { "QQ 音乐分类排序标识无效" }
        val raw = payload(call("native/recommend/category-playlists/sorted",
            mapOf("id" to id, "offset" to "$offset", "limit" to "$limit", "sortId" to "$sortId"),
            retryTransientRead = true))
        return QqCategoryPlaylistPage(
            playlists = raw.array("playlists").mapNotNull { QqMusicParsing.playlist(it) },
            total = raw.number("total").coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            hasMore = raw.flag("more", "hasMore"),
        )
    }
    suspend fun chartGroups(): List<QqChartGroup> =
        QqMusicParsing.chartGroups(native("recommend/toplists"))
    suspend fun chartDetail(id: String): QqChartDetail {
        val rid = remoteId(id)
        val collected = LinkedHashMap<Long, QqChartEntry>()
        var base: QqChart? = null
        var total = 0
        var offset = 0
        var pages = 0
        while (pages++ < 20) {
            val raw = native("recommend/toplist", mapOf("id" to rid, "offset" to "$offset", "limit" to "100"))
            val page = QqMusicParsing.chartDetail(raw)
            if (base == null) base = page.chart
            if (page.total > total) total = page.total
            page.entries.forEach { collected.putIfAbsent(it.song.id, it) }
            val batch = raw.array("songs", "songlist", "songList", "list").size
            if (!raw.flag("more") || batch <= 0) break
            offset += batch
        }
        val chart = base ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐榜单数据无效")
        return QqChartDetail(chart.copy(total = maxOf(chart.total, total)),
            collected.values.sortedBy { it.rank }, maxOf(total, collected.size))
    }
    suspend fun radioScenes(): List<QqRadioScene> {
        val raw = native("user/radio-scenes", requiresSession = true)
        fun parse(key: String): List<QqRadioScene> = raw.array(key).mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            val id = row.text("Id", "id")
            val name = row.text("Name", "name")
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            val ext = row["Ext"] as? JsonObject
            QqRadioScene(id, name, ext?.text("pool_id").orEmpty(), row.text("Pic", "pic"),
                row.number("Sort", "sort").toInt(), row.number("Status", "status").toInt())
        }
        val modes = parse("TopConfigList")
        val scenes = parse("ConfigList")
        return modes + scenes
    }
    suspend fun radioPreferences(): List<QqPreferenceGroup> {
        val raw = native("user/radio-preference", requiresSession = true)
        return raw.array("vecTagGroup").mapNotNull { value ->
            val group = value as? JsonObject ?: return@mapNotNull null
            val options = group.array("vecTag").mapNotNull { item ->
                val row = item as? JsonObject ?: return@mapNotNull null
                val id = row.text("id")
                if (id.isBlank()) null else QqPreferenceOption(id, row.text("name"),
                    row.number("status").toInt(), row.number("type").toInt())
            }
            if (options.isEmpty()) null else QqPreferenceGroup(group.text("name"), group.number("type").toInt(), options)
        }
    }
    suspend fun saveRadioPreferences(groups: List<QqPreferenceGroup>) {
        val vecTag = buildJsonArray {
            groups.forEach { group ->
                group.options.forEach { option ->
                    add(buildJsonObject {
                        put("id", option.id); put("name", option.name)
                        put("status", option.status); put("type", option.type)
                    })
                }
            }
        }
        payload(call("native/user/radio-preference/save", requiresSession = true, method = "POST",
            body = buildJsonObject { put("vecTag", vecTag) }))
    }
    suspend fun radio(poolId: String = "", sceneId: String = ""): List<Song> {
        radioPoolId = poolId
        radioSceneId = sceneId
        return try { radioPage().songs } finally { radioPoolId = ""; radioSceneId = "" }
    }
    suspend fun radioPage(page: Int = 1): QqSongPage {
        require(page in 1..100)
        val raw = native("user/personal-fm", buildMap {
            put("page", "$page")
            radioPoolId.takeIf(String::isNotBlank)?.let { put("pool_id", it) }
            radioSceneId.takeIf(String::isNotBlank)?.let { put("scene_id", it) }
        }, requiresSession = true)
        val next = (raw["nextPage"] as? JsonPrimitive)?.intOrNull?.takeIf { it > page && it <= 100 }
        return QqSongPage(QqMusicParsing.songs(raw), raw.flag("more"), next)
    }
    suspend fun playlist(id: String): Playlist {
        selectOwner()
        val initialIdentity = audioIdentity; val initialGeneration = generation
        val known = playlistMetadata[id]
        if (known?.nativeOwned == true) {
            val songs = mutableListOf<Song>(); var offset = 0
            repeat(100) {
                val raw = native("user/playlist-detail", mapOf("tid" to remoteId(id), "offset" to "$offset", "limit" to "100"), requiresSession = true)
                if (initialIdentity != audioIdentity || initialGeneration != generation) throw ApiException(ErrorKind.AudioSourceChanged)
                val batch = QqMusicParsing.songs(raw); songs += batch
                if (!raw.flag("more") || batch.isEmpty()) return known.copy(songs = songs.distinctBy { it.id }, count = raw.number("total").toInt())
                offset += batch.size
            }
            return known.copy(songs = songs.distinctBy { it.id })
        }
        // The compatibility endpoint intentionally caps songs at 100. Prefer the
        // legacy detail response so large public playlists are complete on first load.
        val completed = try {
            fullPlaylist(id)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val value = payload(call("playlist", mapOf("id" to remoteId(id))))
            val fallback = QqMusicParsing.playlist(value) ?: throw ApiException(ErrorKind.Parse)
            // The compatibility route intentionally caps public playlists at 100
            // tracks. Treating a partial response as success silently drops songs
            // from "Play all" and the queue, so preserve the retryable detail error.
            if (fallback.songs.size < fallback.count) throw failure
            fallback
        }
        val subscription = when {
            playlistSubscriptions.containsKey(id) -> playlistSubscriptions[id]
            known?.nativeSubscriptionKnown == true -> known.nativeSubscribed
            state.value.loggedIn -> try {
                refreshPlaylistSubscription(id).also { playlistSubscriptions[id] = it }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            else -> null
        }
        if (initialIdentity != audioIdentity || initialGeneration != generation) throw ApiException(ErrorKind.AudioSourceChanged)
        return completed.copy(nativeSubscribed = subscription == true, nativeSubscriptionKnown = subscription != null)
    }
    private suspend fun fullPlaylist(id: String): Playlist {
        val raw = call("native/getSongListDetail/${remoteId(id)}", timeoutMillis = 75_000)
        val response = (raw["response"] as? JsonObject) ?: payload(raw)
        val code = (response["code"] as? JsonPrimitive)?.intOrNull
        if (code != null && code !in setOf(0, 200))
            throw ApiException(ErrorKind.Server, code, "QQ 音乐完整歌单读取失败（$code）")
        val value = response.array("cdlist").firstOrNull() as? JsonObject
            ?: throw ApiException(ErrorKind.Parse)
        val parsed = QqMusicParsing.playlist(value) ?: throw ApiException(ErrorKind.Parse)
        return parsed.copy(count = maxOf(parsed.count, parsed.songs.size))
    }
    suspend fun playlistPage(id: String, offset: Int = 0): List<Song> {
        require(offset in 0..10000)
        return QqMusicParsing.songs(native("user/playlist-detail", mapOf("tid" to remoteId(id), "offset" to "$offset", "limit" to "100"), requiresSession = true))
    }
    suspend fun playlists(): List<Playlist> {
        val initialIdentity = audioIdentity; val initialGeneration = generation
        val result = mutableListOf<Playlist>(); val seen = mutableSetOf<Int>(); var offset = 0
        repeat(20) {
            val raw = native("user/playlist", mapOf("favoriteOffset" to "$offset"), requiresSession = true)
            if (initialIdentity != audioIdentity || initialGeneration != generation) throw ApiException(ErrorKind.AudioSourceChanged)
            result += raw.array("playlist", "playlists").mapNotNull { value ->
                val item = value as? JsonObject ?: return@mapNotNull null
                // Created and favorite rows are heterogeneous. Only created rows expose dirName.
                val owned = item.text("dirName").isNotBlank() && item.number("dirId") in 1..199
                QqMusicParsing.playlist(item, owned)?.copy(nativeSubscribed = !owned && item.text("dirName").isBlank())
            }
            val next = (raw["nextFavoriteOffset"] as? JsonPrimitive)?.intOrNull
            result.forEach { playlistMetadata[it.remoteId] = it }
            if (!raw.flag("more") || next == null || next <= offset || !seen.add(next)) return result.distinctBy { it.remoteId }
            offset = next
        }
        return result.distinctBy { it.remoteId }
    }
    private suspend fun refreshPlaylistSubscription(id: String): Boolean? {
        val raw = native("user/subscription-status", mapOf("type" to "playlist", "ids" to remoteId(id)), requiresSession = true)
        return subscriptionStatus(raw, id)
    }
    suspend fun albumSubscription(id: String): Boolean? {
        val raw = native("user/subscription-status", mapOf("type" to "album", "ids" to remoteId(id)), requiresSession = true)
        return subscriptionStatus(raw, id)
    }
    private fun subscriptionStatus(raw: JsonObject, id: String): Boolean? {
        val status = raw.array("items").mapNotNull { it as? JsonObject }
            .firstOrNull { it.identifier("id", "mid", "albumMID", "albumMid") == id }
            ?.text("status")
        return when (status) {
            "subscribed" -> true
            "not-subscribed" -> false
            else -> null
        }
    }
    suspend fun likedSongs(fresh: Boolean = false): List<Song> = withContext(Dispatchers.Default) {
        val expected = audioSnapshot()
        likesRefreshMutex.withLock {
            synchronized(this@QqMusicRepository) { requireCurrentLocked(expected) }
            likedReads.read("likes", fresh) {
                val songs = mutableListOf<Song>(); var offset = 0
                repeat(100) {
                    val raw = native("user/liked-songs", mapOf("offset" to "$offset", "limit" to "100"),
                        requiresSession = true, expectedAudio = expected)
                    songs += QqMusicParsing.songs(raw)
                    if (!raw.flag("more")) {
                        val result = songs.distinctBy(Song::id)
                        publishLikedSongs(expected, result)
                        return@read result
                    }
                    val pageSize = raw.array("songs", "songlist", "songList", "tracks", "list").size
                    if (pageSize == 0) throw ApiException(ErrorKind.Parse)
                    offset += pageSize
                }
                throw ApiException(ErrorKind.Parse)
            }.also {
                synchronized(this@QqMusicRepository) { requireCurrentLocked(expected) }
            }
        }
    }
    suspend fun likedSongCount(): Int {
        val expected = audioSnapshot()
        val raw = native("user/liked-songs", mapOf("offset" to "0", "limit" to "1"), requiresSession = true)
        if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
        return raw.number("total").coerceAtLeast(0).toInt()
    }
    private suspend fun refreshLikedLocked(targets: List<Song>, expected: AudioSnapshot) {
        if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
        val unknown = synchronized(this) { targets.filter { it.id !in knownLikes } }
        if (unknown.isEmpty()) return
        unknown.chunked(50).forEach { batch ->
            val mids = batch.associate { it.id to mid(it) }
            val raw = native("user/subscription-status",
                mapOf("type" to "song", "ids" to mids.values.joinToString(",")), requiresSession = true)
            if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
            val statuses = raw.array("items").mapNotNull { item ->
                (item as? JsonObject)?.let { row -> row.text("id").takeIf(String::isNotBlank)?.let { it to row.text("status") } }
            }.toMap()
            val resolved = batch.mapNotNull { song ->
                val status = statuses[mids[song.id]] ?: return@mapNotNull null
                when (status) {
                    "subscribed" -> song to true
                    "not-subscribed" -> song to false
                    else -> null
                }
            }
            publishResolvedLikes(expected, resolved)
        }
    }
    suspend fun refreshLiked(songs: List<Song>) {
        val targets = songs.filter { it.musicSource == MusicSource.QQ_MUSIC }.distinctBy(Song::id)
        val expected = audioSnapshot()
        likesRefreshMutex.withLock { refreshLikedLocked(targets, expected) }
    }
    suspend fun refreshLiked(song: Song): Boolean {
        val expected = audioSnapshot()
        return likesRefreshMutex.withLock {
            refreshLikedLocked(listOf(song), expected)
            synchronized(this) {
                if (song.id !in knownLikes)
                    throw ApiException(ErrorKind.Server, userMessage = "无法确认 QQ 音乐收藏状态，请重试")
                song.id in likes.value
            }
        }
    }
    @Volatile
    var captureAggregateMirror: () -> ((Song, Boolean) -> Unit)? = { null }
    private suspend fun numericSong(song: Song): Song = song.takeIf { (it.qqMusic?.songId ?: 0) > 0 } ?: detail(song)
    private suspend fun setLikedLocked(
        song: Song,
        liked: Boolean,
        expected: AudioSnapshot,
        mirror: ((Song, Boolean) -> Unit)?,
    ) = withWriteOwner(expected) {
        val full = numericSong(song); val id = full.qqMusic?.songId?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.Parse)
        if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
        val raw = write("user/song/like", buildJsonObject {
            put("song", buildJsonObject { put("id", id); put("mid", mid(song)); put("type", 0) }); put("liked", liked)
        }, expectedAudio = expected)
        if ((raw["liked"] as? JsonPrimitive)?.booleanOrNull != liked)
            throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认收藏结果，请刷新后重试")
        publishSingleLike(expected, song, liked)
        mirror?.invoke(song, liked)
        liked
    }
    suspend fun toggleLiked(song: Song, desiredLiked: Boolean? = null): Boolean {
        val expected = audioSnapshot()
        val mirror = captureAggregateMirror()
        return likesRefreshMutex.withLock {
            if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
            val target = desiredLiked ?: synchronized(this) {
                if (song.id in knownLikes) song.id !in likes.value else true
            }
            setLikedLocked(song, target, expected, mirror)
        }
    }
    suspend fun setLiked(song: Song, liked: Boolean): Boolean {
        val expected = audioSnapshot()
        val mirror = captureAggregateMirror()
        return likesRefreshMutex.withLock {
            if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
            setLikedLocked(song, liked, expected, mirror)
        }
    }
    suspend fun setLikedBatch(
        songs: List<Song>,
        liked: Boolean,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
    ): Int {
        val targets = songs.filter { it.musicSource == MusicSource.QQ_MUSIC }.distinctBy(::mid)
        if (targets.isEmpty()) return 0
        val expected = audioSnapshot()
        val mirror = captureAggregateMirror()
        return likesRefreshMutex.withLock {
            targets.forEachIndexed { index, song ->
                currentCoroutineContext().ensureActive()
                if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
                setLikedLocked(song, liked, expected, mirror)
                onProgress?.invoke(index + 1, targets.size)
            }
            targets.size
        }
    }
    suspend fun favoriteCount(song: Song): QqFavoriteCount {
        val raw = native("song/favorite-count", mapOf("mid" to mid(song)))
        return QqFavoriteCount(raw.number("count").coerceAtLeast(0), raw.text("display"))
    }
    suspend fun qualities(song: Song): Set<AudioQuality> {
        val available = native("song/qualities", mapOf("mid" to mid(song)))["available"] as? JsonObject
            ?: return emptySet()
        return AudioQuality.entries.filter { quality ->
            quality == AudioQuality.AUTO || available.flag(quality.value)
        }.toSet()
    }
    private fun playlistName(name: String): String = name.trim().also { require(it.isNotEmpty() && it.codePointCount(0, it.length) <= 20) }
    suspend fun createPlaylist(name: String): String = withWriteOwner {
        val raw = write("user/playlist/create", buildJsonObject { put("name", playlistName(name)) })
        if (!raw.flag("verified")) throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认歌单创建结果，请刷新后重试")
        raw.identifier("tid", "id").takeIf(String::isNotBlank) ?: throw ApiException(ErrorKind.Parse)
    }
    suspend fun deletePlaylist(id: String) = withWriteOwner {
        val raw = write("user/playlist/delete", buildJsonObject { put("tid", remoteId(id)) })
        if (!raw.flag("verified")) throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认歌单删除结果，请刷新后重试")
        playlistMetadata.remove(id); playlistSubscriptions.remove(id); Unit
    }
    suspend fun renamePlaylist(id: String, name: String) = withWriteOwner {
        val raw = write("user/playlist/rename", buildJsonObject { put("tid", remoteId(id)); put("name", playlistName(name)) })
        if (!raw.flag("verified")) throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认歌单重命名结果，请刷新后重试")
        playlistSubscriptions.remove(id)
        playlistMetadata[id]?.let { playlistMetadata[id] = it.copy(name = name.trim()) }
        Unit
    }
    suspend fun subscribePlaylist(id: String, subscribe: Boolean) = withWriteOwner {
        val raw = write("user/playlist/subscribe", buildJsonObject { put("tid", remoteId(id)); put("subscribed", subscribe) })
        if ((raw["subscribed"] as? JsonPrimitive)?.booleanOrNull != subscribe)
            throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认歌单收藏结果，请刷新后重试")
        playlistSubscriptions[id] = subscribe
        playlistMetadata[id]?.let {
            playlistMetadata[id] = it.copy(nativeSubscribed = subscribe, nativeSubscriptionKnown = true)
        }
    }
    suspend fun addToPlaylist(id: String, songs: List<Song>) = editTracks(id, songs, "add")
    suspend fun add(id: String, songs: List<Song>) = addToPlaylist(id, songs)
    suspend fun removeFromPlaylist(id: String, songs: List<Song>) = editTracks(id, songs, "del")
    private suspend fun editTracks(id: String, songs: List<Song>, op: String) {
        if (songs.isEmpty()) return
        val expected = audioSnapshot()
        withWriteOwner(expected) {
            val unique = songs.distinctBy(::mid)
            val tid = remoteId(id)
            val expectedStatus = if (op == "add") "present" else "absent"
            unique.chunked(PLAYLIST_TRACK_CHUNK_SIZE).forEach { chunk ->
                currentCoroutineContext().ensureActive()
                if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
                val full = chunk.map { numericSong(it) }
                if (audioSnapshot() != expected) throw ApiException(ErrorKind.AudioSourceChanged)
                val raw = write("user/playlist/tracks", buildJsonObject {
                    put("tid", tid); put("op", op); put("songs", buildJsonArray { full.forEach { song ->
                        val numeric = song.qqMusic?.songId?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.Parse)
                        add(buildJsonObject { put("id", numeric); put("type", 0) })
                    } })
                }, expectedAudio = expected)
                val verifiedStatus = (raw["verification"] as? JsonObject)?.text("status")
                if (!raw.flag("changed") && verifiedStatus != expectedStatus)
                    throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认歌单变更，请刷新歌单查看")
            }
        }
    }
    suspend fun albumDetail(id: String): QqAlbumDetail {
        val raw = payload(call("album", mapOf("id" to remoteId(id))))
        return QqMusicParsing.albumDetail(raw)
    }
    suspend fun album(id: String): QqCatalogDetail {
        val detail = albumDetail(id)
        return QqCatalogDetail(
            QqCatalogEntry(detail.mid, detail.title, detail.cover,
                listOf(detail.singerNames, detail.publishDate).filter(String::isNotBlank).joinToString(" · "),
                "album"),
            detail.songs,
        )
    }
    suspend fun albumSongs(id: String, offset: Int = 0, limit: Int = 300): QqSongPage {
        require(offset in 0..10_000)
        require(limit in 1..300)
        val raw = payload(call("album/songs", mapOf(
            "id" to remoteId(id),
            "offset" to "$offset",
            "limit" to "$limit",
        )))
        return QqMusicParsing.albumSongPage(raw)
    }
    suspend fun artistDetail(id: String, offset: Int = 0, limit: Int = 30): QqArtistDetail {
        require(offset in 0..10_000)
        val raw = payload(call("artist", mapOf(
            "id" to remoteId(id),
            "offset" to "$offset",
            "limit" to "${limit.coerceIn(1, 100)}",
        )))
        return QqMusicParsing.artistDetail(raw)
    }
    suspend fun artist(id: String, offset: Int = 0): QqCatalogDetail {
        require(offset in 0..10000)
        val detail = artistDetail(id, offset, 30)
        val entry = QqCatalogEntry(detail.mid, detail.name, detail.cover, detail.alias, "artist")
        return QqCatalogDetail(entry, detail.songs, detail.albums, detail.hasMoreSongs)
    }
    suspend fun artistSongs(id: String, offset: Int = 0, limit: Int = 30): QqSongPage {
        require(offset in 0..10_000)
        val raw = payload(call("artist/songs", mapOf(
            "id" to remoteId(id),
            "offset" to "$offset",
            "limit" to "${limit.coerceIn(1, 100)}",
        )))
        return QqMusicParsing.artistSongPage(raw)
    }
    suspend fun artistAlbums(id: String, offset: Int = 0): QqCatalogPage {
        val raw = payload(call("artist/albums",
            mapOf("id" to remoteId(id), "offset" to "$offset", "limit" to "30")))
        val entries = raw.array("albums").mapNotNull { QqMusicParsing.entry(it, "album") }
        val total = raw.number("albumTotal", "total").takeIf { it > 0 }?.toInt()
            ?: (offset + entries.size)
        return QqCatalogPage(entries, total, raw.flag("more", "hasMore") || offset + entries.size < total)
    }
    suspend fun comments(song: Song, sort: String = "latest", page: Int = 1, seq: String = "", limit: Int = 20): QqCommentsPage {
        val id = numericSong(song).qqMusic?.songId?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.Parse)
        val raw = native("comment/list", mapOf("id" to "$id", "sort" to sort, "page" to "$page",
            "seq" to seq, "limit" to "${limit.coerceIn(1, 25)}"))
        return QqCommentsPage(raw.array("comments").mapNotNull { value -> (value as? JsonObject)?.let {
            QqComment(it.text("id"), it.text("content", "text"), it.text("nick", "nickname"), it.text("avatar"),
                it.number("praiseCount", "likes"), it.number("time") * 1000,
                it.flag("likedByMe"), it.flag("isMine"), it.number("replyCount").toInt(), it.text("seqNo"),
                it.text("quotedNickname"), it.text("quotedContent").takeIf(String::isNotBlank))
        } }, raw.number("total").toInt(), raw.flag("more"), raw.text("nextSeq"))
    }
    suspend fun commentReplies(song: Song, parentId: String, page: Int = 1, seq: String = "", limit: Int = 20): QqCommentsPage {
        val id = numericSong(song).qqMusic?.songId?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.Parse)
        val raw = native("comment/replies", mapOf("id" to "$id", "parent" to parentId, "page" to "$page",
            "seq" to seq, "limit" to "${limit.coerceIn(1, 25)}"))
        return QqCommentsPage(raw.array("comments").mapNotNull { value -> (value as? JsonObject)?.let {
            QqComment(it.text("id"), it.text("content", "text"), it.text("nick", "nickname"), it.text("avatar"),
                it.number("praiseCount", "likes"), it.number("time") * 1000,
                it.flag("likedByMe"), it.flag("isMine"), it.number("replyCount").toInt(), it.text("seqNo"),
                it.text("quotedNickname"), it.text("quotedContent").takeIf(String::isNotBlank))
        } }, raw.number("total").toInt(), raw.flag("more"), raw.text("nextSeq"))
    }
    suspend fun commentCount(song: Song): Int {
        return comments(song, page = 1, limit = 1).total
    }
    suspend fun sendComment(song: Song, content: String, replyTo: String? = null): String {
        val id = numericSong(song).qqMusic?.songId?.takeIf { it > 0 } ?: throw ApiException(ErrorKind.Parse)
        val raw = write("comment/send", buildJsonObject {
            put("songId", id)
            put("content", content.trim())
            replyTo?.takeIf(String::isNotBlank)?.let { put("replyTo", it) }
        }, audioSnapshot())
        if (!raw.flag("verified")) throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认评论发送结果")
        return raw.text("commentId")
    }
    suspend fun deleteComment(song: Song, commentId: String) {
        require(commentId.isNotBlank())
        write("comment/delete", buildJsonObject { put("commentId", commentId) }, audioSnapshot())
    }
    suspend fun setCommentLiked(song: Song, commentId: String, liked: Boolean): Boolean {
        require(commentId.isNotBlank())
        val raw = write("comment/like", buildJsonObject {
            put("commentId", commentId)
            put("liked", liked)
        }, audioSnapshot())
        return raw.flag("liked")
    }
    suspend fun songMvs(song: Song): List<QqCatalogEntry> {
        val hintVid = song.qqMusic?.mvVid?.trim().orEmpty()
        val id = song.qqMusic?.songId?.takeIf { it > 0 }
            ?: runCatching { numericSong(song).qqMusic?.songId ?: 0L }.getOrDefault(0L)
        val songMid = runCatching { mid(song) }.getOrDefault("")
        if (hintVid.isBlank() && id <= 0L && songMid.isBlank()) throw ApiException(ErrorKind.Parse)
        val raw = native("song/mvs", buildMap {
            if (id > 0L) put("id", "$id")
            if (songMid.isNotBlank()) put("mid", songMid)
            if (hintVid.isNotBlank()) put("vid", hintVid)
        })
        return raw.array("mvs", "videos", "list").mapNotNull { QqMusicParsing.entry(it, "mv") }
    }
    suspend fun mvDetail(id: String): QqMvDetail {
        val clean = remoteId(id).removePrefix("vid_")
        if (clean.isBlank()) throw ApiException(ErrorKind.Parse)
        val raw = native("mv/detail", mapOf("vid" to clean))
        return QqMusicParsing.mvDetail(raw) ?: QqMvDetail(vid = clean, name = "QQ 音乐 MV")
    }
    private fun isHlsPlaylistUrl(url: String): Boolean {
        val cleanPath = url.substringBefore('?').substringBefore('#')
        return cleanPath.endsWith(".m3u8", ignoreCase = true) ||
            url.contains(".m3u8", ignoreCase = true)
    }
    private fun requireVideoTarget(song: Song): String =
        song.qqMusic?.mvVid?.takeIf(String::isNotBlank)
            ?: song.externalIds.qqMusicId?.takeIf(String::isNotBlank)
            ?: song.mv.takeIf { it > 0L }?.toString()
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "找不到可播放的 QQ 音乐 MV")
    internal suspend fun playbackMv(id: String, cap: Int): Pair<Int, List<String>>? {
        val raw = native("mv/url", mapOf("vid" to remoteId(id).removePrefix("vid_"), "quality" to "$cap"))
        return qqMvPlaybackFiles(raw, cap)
    }

    suspend fun mvSources(id: String, resolution: Int = 1080, mp4Only: Boolean = false): List<String> {
        val clean = remoteId(id).removePrefix("vid_")
        if (clean.isBlank()) throw ApiException(ErrorKind.Parse)
        val raw = native("mv/url", buildMap {
            put("vid", clean)
            put("quality", "$resolution")
            if (mp4Only) put("mp4Only", "1")
        })
        val files = raw.array("files").mapNotNull { it as? JsonObject }
        val urls = if (mp4Only) {
            buildList {
                raw.array("mp4Urls").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.forEach(::add)
                files.filter { file ->
                    val kind = file.text("streamType", "format").lowercase()
                    kind == "mp4" || (kind.isBlank() && file.array("urls").none {
                        isHlsPlaylistUrl((it as? JsonPrimitive)?.contentOrNull.orEmpty())
                    })
                }.flatMap { it.array("urls") }
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                    .filterNot(::isHlsPlaylistUrl)
                    .forEach(::add)
                if (files.isEmpty()) {
                    raw.array("urls").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                        .filterNot(::isHlsPlaylistUrl).forEach(::add)
                    raw.text("url").takeIf { it.isNotBlank() && !isHlsPlaylistUrl(it) }?.let(::add)
                }
            }
        } else {
            buildList {
                raw.array("urls").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.forEach(::add)
                files.flatMap { it.array("urls") }
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.forEach(::add)
                raw.text("url").takeIf(String::isNotBlank)?.let(::add)
            }
        }.filter { it.startsWith("https://") || it.startsWith("http://") }.distinct()
        return urls.ifEmpty {
            throw ApiException(
                ErrorKind.NotFound,
                userMessage = if (mp4Only) "该 MV 暂不提供可下载的 MP4 视频格式" else "QQ 音乐未提供 MV 播放地址",
            )
        }
    }
    suspend fun mvUrl(id: String, resolution: Int = 1080): String = mvSources(id, resolution).first()
    suspend fun mvSourceForSong(song: Song, resolution: Int = 1080): List<String> {
        val directVid = song.qqMusic?.mvVid?.takeIf(String::isNotBlank)
        if (directVid != null) return mvSources(directVid, resolution)
        val resolvedVid = runCatching { songMvs(song).firstOrNull()?.id?.takeIf(String::isNotBlank) }.getOrNull()
            ?: runCatching { detail(song).qqMusic?.mvVid?.takeIf(String::isNotBlank) }.getOrNull()
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "这首歌暂时没有 MV")
        return mvSources(resolvedVid, resolution)
    }
    suspend fun mvSourceForVideo(song: Song, resolution: Int = 1080): String =
        mvSources(requireVideoTarget(song), resolution, mp4Only = false).first()
    suspend fun mvDownloadSource(song: Song, resolution: Int = 1080): String =
        mvSources(requireVideoTarget(song), resolution, mp4Only = true).first()
    suspend fun artistMvs(mid: String, offset: Int = 0, limit: Int = 20, artistName: String = ""): QqMvPage {
        val raw = native("artist/mvs", buildMap {
            put("id", remoteId(mid))
            put("offset", "$offset")
            put("limit", "$limit")
            if (artistName.isNotBlank()) put("artistName", artistName)
        })
        return QqMusicParsing.artistMvPage(raw)
    }
    /** Resolve a track's animated album cover video URLs (square + tall) when available, or null when absent. */
    suspend fun dynamicCoverUrls(song: Song): QqDynamicCoverUrls? {
        val songMid = song.qqMusic?.mid?.takeIf(String::isNotBlank) ?: runCatching { mid(song) }.getOrNull().orEmpty()
        val albumMid = song.qqMusic?.albumMid.orEmpty()
        if (songMid.isBlank() && albumMid.isBlank()) return null
        val raw = payload(call("song/dynamic/cover", buildMap {
            if (songMid.isNotBlank()) put("songMid", songMid)
            if (albumMid.isNotBlank()) put("albumMid", albumMid)
        }))
        return QqMusicParsing.dynamicCoverUrls(raw)
    }
    /** Resolve a track's animated album cover video URL when available, or null when absent. */
    suspend fun dynamicCover(song: Song): String? = dynamicCoverUrls(song)?.videoUrl
    suspend fun favoriteAlbums(offset: Int = 0): QqCatalogPage {
        require(offset in 0..10_000) { "QQ 音乐收藏专辑偏移量无效" }
        val raw = native("user/albums", mapOf("offset" to "$offset", "limit" to "30"), requiresSession = true)
        val entries = raw.array("albums").mapNotNull { QqMusicParsing.entry(it, "album") }
        val total = raw.number("total", "albumTotal", "count").takeIf { it > 0 } ?: (offset + entries.size).toLong()
        return QqCatalogPage(
            entries = entries,
            total = total.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            hasMore = raw.flag("more", "hasMore"),
        )
    }
    suspend fun subscribeAlbum(id: String, subscribe: Boolean) = withWriteOwner {
        val raw = write("user/album/subscribe", buildJsonObject { put("id", remoteId(id)); put("subscribed", subscribe) })
        if ((raw["subscribed"] as? JsonPrimitive)?.booleanOrNull != subscribe)
            throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认专辑收藏结果，请刷新后重试")
    }
    suspend fun vip(): JsonObject = native("user/vip", requiresSession = true)
    suspend fun vipLevel(): String {
        fun find(value: kotlinx.serialization.json.JsonElement): String = when (value) {
            is JsonObject -> value.entries.firstOrNull { it.key.equals("vipLevel", ignoreCase = true) }
                ?.value?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                .ifBlank { value.values.firstNotNullOfOrNull { find(it).takeIf(String::isNotBlank) }.orEmpty() }
            is JsonArray -> value.firstNotNullOfOrNull { find(it).takeIf(String::isNotBlank) }.orEmpty()
            else -> ""
        }
        return find(vip()).lowercase().ifBlank { "unknown" }
    }
    suspend fun musicGene(): JsonObject = native("user/music-gene", requiresSession = true)
}

internal fun qqMvPlaybackFiles(raw: JsonObject, cap: Int): Pair<Int, List<String>>? {
    val tiers = mapOf(60 to 2160, 40 to 1080, 30 to 720, 20 to 480, 10 to 360)
    val files = raw.array("files").filterIsInstance<JsonObject>().mapNotNull { file ->
        val tier = tiers[file.text("filetype").toIntOrNull()] ?: return@mapNotNull null
        val urls = file.array("urls").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .filter { it.startsWith("https://") || it.startsWith("http://") }
        if (tier <= cap && urls.isNotEmpty()) tier to urls else null
    }.sortedByDescending { it.first }
    val best = files.firstOrNull()?.first ?: return null
    return best to files.flatMap { it.second }.distinct()
}
