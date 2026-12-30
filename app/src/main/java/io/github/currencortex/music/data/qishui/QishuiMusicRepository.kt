// SPDX-License-Identifier: GPL-3.0-only
// Car protocol behaviour follows GSQZ/qishui-music-api@0.2.2, MIT, and Folia Major, AGPL-3.0.
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.qishui.QishuiParsing.bool
import io.github.currencortex.music.data.qishui.QishuiParsing.int
import io.github.currencortex.music.data.qishui.QishuiParsing.long
import io.github.currencortex.music.data.qishui.QishuiParsing.text
import io.github.currencortex.music.feature.lyrics.data.LyricsFileCodec
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class QishuiMusicRepository(
    private val tokenStore: TokenStore,
    httpClient: OkHttpClient,
    private val newDeviceId: () -> String = { QishuiProtocol.createDeviceId() },
    private val log: (String) -> Unit = {},
    mobileApiBaseUrl: String = QishuiMobileClient.API_BASE,
    mobileBeatBaseUrl: String = QishuiMobileClient.BEAT_BASE,
    mobilePassportBaseUrl: String = mobileApiBaseUrl,
    mobileMinIntervalMs: Long = 250L,
    private val clockMs: () -> Long = System::currentTimeMillis,
    mobileCallTimeoutMs: Long = QishuiMobileClient.DEFAULT_CALL_TIMEOUT_MS,
) {
    private data class PendingQr(val token: String, val expiresAt: Long)
    private data class AccountSnapshot(
        val credentials: QishuiCredentials?,
        val mobileCredentials: QishuiMobileCredentials?,
        val hasStoredMobileCredentials: Boolean,
        val revision: Long,
    )
    private data class FeedState(val count: Int, val selectedAt: Long)
    private data class CursorLineage(val cursor: String, val previous: CursorLineage? = null)
    private data class PlaylistCursor(
        val touchedAt: Long,
        val positions: MutableMap<Int, CursorLineage> = mutableMapOf(),
        var collection: JsonObject? = null,
    )
    private data class ArtistCursor(
        val touchedAt: Long,
        val positions: MutableMap<Int, CursorLineage> = mutableMapOf(0 to CursorLineage("0")),
    )
    private data class AudioCandidate(
        val url: String,
        val quality: String,
        val bitrate: Long,
        val format: String = "",
        val sampleRate: Int = 0,
        val size: Long = 0L,
        val spadeKey: ByteArray? = null,
    )
    private data class CachedPlayerInfo(val value: JsonObject, val sessionRevision: Long, val usableUntilMs: Long)
    private data class CachedSocial(val value: QishuiSocialPage, val fetchedAtMs: Long)

    private val loginLock = Mutex()
    private val likedLock = Mutex()
    private val likedFeedLock = Mutex()
    private val persistLock = Any()
    @Volatile private var likedFeedScannedRevision = -1L
    @Volatile private var likedFeedScannedAtMs = 0L
    private val playlistIndex = QishuiPlaylistIndexCache()
    private val cencKeys = QishuiCencKeyRegistry()
    private val pending = ConcurrentHashMap<String, PendingQr>()
    private val mutableState = MutableStateFlow(QishuiAccountState())
    val state: StateFlow<QishuiAccountState> = mutableState.asStateFlow()
    private val mutableLiked = MutableStateFlow<Set<Long>>(emptySet())
    val likedState: StateFlow<Set<Long>> = mutableLiked.asStateFlow()
    private val mutableKnownLikes = MutableStateFlow<Set<Long>>(emptySet())
    val knownLikeState: StateFlow<Set<Long>> = mutableKnownLikes.asStateFlow()
    private val mutablePlaylistRevision = MutableStateFlow(0L)
    val playlistRevision: StateFlow<Long> = mutablePlaylistRevision.asStateFlow()
    private val mutableLikedPlaylistRevision = MutableStateFlow(0L)
    internal val likedPlaylistRevision = mutableLikedPlaylistRevision.asStateFlow()
    @Volatile private var revision = 0L
    private val initialPersistedRoot = persistedRoot()
    private var deviceId = initialPersistedRoot?.text("deviceId")
        ?.takeIf { it.matches(Regex("[0-9]{19}")) } ?: newDeviceId()
    private val mobileInstallId = initialPersistedRoot?.text("mobileIid")
        ?.takeIf { it.matches(Regex("[0-9]{19}")) } ?: deviceId
    private var credentials: QishuiCredentials? = restoredCredentials(initialPersistedRoot)
    private val mobileSession = QishuiMobileSession(QishuiMobileSession.restore(initialPersistedRoot), clockMs)
    private var homeSnapshot = QishuiHomeSnapshot()
    private var likedCache: List<Song>? = null
    private var likedRemoteGeneration = 0L
    // Feed rows carry the short-lived plaintext player grant while /media/mget/ often
    // returns catalogue data only. Keep the grant with the row that exposed it so
    // playback does not re-fetch the same track through a response that omits it.
    private val playerInfoCache = object : LinkedHashMap<String, CachedPlayerInfo>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPlayerInfo>?): Boolean = size > 128
    }
    private val playlistOwners = mutableMapOf<String, String>()
    private val playlistCursors = linkedMapOf<String, PlaylistCursor>()
    private val artistCursors = linkedMapOf<String, ArtistCursor>()
    private val socialCache = ConcurrentHashMap<String, CachedSocial>()
    private val pageJson = Json { ignoreUnknownKeys = true }
    private val feedQueues = mutableMapOf<String, FeedState>()
    private val activeFeedKeys = mutableMapOf<String, String>()
    private var feedRequests = 0
    private val random = SecureRandom()
    private val client = QishuiClient(httpClient, deviceId, log = log)
    private val mobileClient = QishuiMobileClient(
        client = httpClient,
        deviceId = deviceId,
        installId = mobileInstallId,
        apiBaseUrl = mobileApiBaseUrl,
        beatBaseUrl = mobileBeatBaseUrl,
        passportBaseUrl = mobilePassportBaseUrl,
        clockMs = clockMs,
        minIntervalMs = mobileMinIntervalMs,
        log = log,
        callTimeoutMs = mobileCallTimeoutMs,
    )
    private val mobileRepository = QishuiMobileRepository(mobileClient, clockMs)

    init {
        publish()
        save()
    }

    val audioIdentity: String get() = synchronized(this) {
        val base = "qishui:$deviceId:${credentials?.userId.orEmpty()}:${credentials?.ticket?.hashCode() ?: 0}"
        val mobile = mobileSession.activeCredentials() ?: return@synchronized base
        "$base:m:${mobile.userId}:${mobile.cookie.hashCode()}"
    }

    fun cencKeyFor(url: String): ByteArray? = cencKeys.keyFor(url)

    fun accepts(song: Song) = song.musicSource == MusicSource.QISHUI && song.qishui?.id?.matches(QishuiProtocol.MEDIA_ID) == true
    fun session() = RequestSession("qishui://account", null, revision)
    fun cachedHome() = synchronized(this) { homeSnapshot }
    fun cacheHome(value: QishuiHomeSnapshot, expectedRevision: Long) = synchronized(this) {
        if (revision == expectedRevision) homeSnapshot = value
    }
    private fun currentCredentials(): QishuiCredentials? = synchronized(this) { credentials }
    private fun accountSnapshot(): AccountSnapshot = synchronized(this) {
        AccountSnapshot(
            credentials = credentials,
            mobileCredentials = mobileSession.activeCredentials(),
            hasStoredMobileCredentials = mobileSession.credentials() != null,
            revision = revision,
        )
    }
    private fun requireAccountSnapshot(): Pair<QishuiCredentials, Long> = synchronized(this) {
        val current = credentials ?: throw ApiException(ErrorKind.Unauthorized,
            userMessage = "请先登录汽水音乐账号")
        current to revision
    }

    suspend fun startLogin(): QishuiQrSession = loginLock.withLock {
        pending.clear()
        val url = client.openUrl("https://open.douyin.com/", "oauth/get_qrcode/", qrParams())
        val data = nestedData(client.raw(url).root)
        val token = data.text("token")
        val qr = data.text("qrcode")
        if (token.isBlank() || qr.isBlank()) throw ApiException(ErrorKind.Parse, userMessage = "汽水没有返回登录二维码")
        val key = UUID.randomUUID().toString().replace("-", "")
        currentCoroutineContext().ensureActive()
        pending[key] = PendingQr(token, System.currentTimeMillis() + 5 * 60_000)
        QishuiQrSession(key, "data:image/png;base64,$qr")
    }

    internal fun cancelLogin(key: String) { pending.remove(key) }

    suspend fun pollLogin(key: String): QishuiQrResult {
        val value = pending[key]
        val expectedRevision = revision
        if (value == null || value.expiresAt <= System.currentTimeMillis()) {
            pending.remove(key)
            return QishuiQrResult(QishuiQrStatus.EXPIRED, "二维码已过期")
        }
        val url = client.openUrl("https://open.douyin.com/", "oauth/check_qrcode/",
            qrParams() + ("token" to value.token) + ("timestamp" to System.currentTimeMillis().toString()))
        val data = try { nestedData(client.raw(url).root) } catch (error: CancellationException) { throw error }
        catch (error: Exception) { return QishuiQrResult(QishuiQrStatus.ERROR, error.message ?: "汽水登录网络错误", transient = true) }
        when (data.text("status")) {
            "new" -> return QishuiQrResult(QishuiQrStatus.WAITING, "等待扫码")
            "scanned" -> return QishuiQrResult(QishuiQrStatus.SCANNED, "已扫码，请在抖音中确认")
            "expired", "refused" -> {
                pending.remove(key)
                return QishuiQrResult(QishuiQrStatus.EXPIRED, if (data.text("status") == "refused") "已拒绝授权" else "二维码已过期")
            }
            "confirmed" -> Unit
            else -> throw ApiException(ErrorKind.Parse, userMessage = "汽水返回了无效扫码状态")
        }
        val authCode = data.text("code", "auth_code")
        if (authCode.isBlank()) throw ApiException(ErrorKind.Parse, userMessage = "汽水授权码缺失")
        val access = nestedData(client.raw(client.query(QishuiProtocol.TOKEN_BASE.toHttpUrl(),
            "access/code/get/", mapOf("auth_code" to authCode))).root)
        val issued = ticket(access, QishuiProtocol.createGuard())
        val user = user(issued)
        val next = issued.withProfile(user)
        val accepted = loginLock.withLock {
            currentCoroutineContext().ensureActive()
            if (revision != expectedRevision || pending[key] !== value) false
            else {
                pending.remove(key, value)
                store(next)
                true
            }
        }
        if (!accepted) return QishuiQrResult(QishuiQrStatus.EXPIRED, "二维码已失效，请重新获取")
        return QishuiQrResult(QishuiQrStatus.CONFIRMED, "登录成功")
    }

    suspend fun loginStatus(): QishuiAccountState = loginLock.withLock {
        // Returning from Douyin can trigger a foreground refresh of the old account.
        // Do not rotate its revision while the new authorization is being confirmed.
        if (pending.values.any { it.expiresAt > System.currentTimeMillis() }) return@withLock state.value
        val (old, expectedRevision) = synchronized(this) { credentials to revision }
        if (old == null) return@withLock state.value
        try {
            var candidate = old
            if (old.expiresAt < System.currentTimeMillis() + 60 * 60 * 1000) {
                val url = client.query(QishuiProtocol.TOKEN_BASE.toHttpUrl(), "access/code/refresh/",
                    mapOf("access_code" to old.accessCode), old.deviceId)
                val refreshed = nestedData(client.raw(url).root)
                val openId = refreshed.text("open_id", "open_uid").ifBlank { old.openId }
                val access = if (refreshed.text("open_id", "open_uid").isBlank()) {
                    JsonObject(refreshed + ("open_id" to JsonPrimitive(openId)))
                } else refreshed
                candidate = ticket(access, QishuiProtocol.createGuard())
            }
            val currentUser = user(candidate)
            val userId = currentUser.text("id")
            if (userId != old.userId) {
                clearSession()
                throw ApiException(ErrorKind.Unauthorized, userMessage = "汽水账号身份已变化，请重新登录")
            }
            val next = candidate.withProfile(currentUser, old)
            val sessionChanged = old.ticket != next.ticket || old.expiresAt != next.expiresAt ||
                old.guardKey != next.guardKey || old.guardCert != next.guardCert ||
                old.guardTsSign != next.guardTsSign || old.accessCode != next.accessCode
            if (sessionChanged) {
                store(next)
            } else {
                synchronized(this) { credentials = next }
                save()
                publish()
            }
            state.value
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ApiException) {
            if (failure.kind == ErrorKind.Unauthorized && failure.providerCode != null) {
                invalidateAuthorization(expectedRevision, failure.providerCode)
            }
            throw failure
        }
    }

    suspend fun logout() {
        loginLock.withLock {
            pending.clear()
            clearSession()
        }
    }

    fun clearAuthorizationError() = publish()

    suspend fun startMobileQrLogin(): QishuiQrSession = loginLock.withLock {
        mobileRepository.startQrLogin()
    }

    internal fun cancelMobileQrLogin(key: String) {
        mobileRepository.cancelQrLogin(key)
    }

    suspend fun pollMobileQrLogin(key: String): QishuiQrResult {
        val expectedRevision = revision
        val result = mobileRepository.pollQrLogin(key)
        if (result.status != QishuiQrStatus.CONFIRMED) {
            return QishuiQrResult(result.status, result.message, result.transient)
        }
        val next = result.credentials
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水高音质通道账号信息缺失")
        val accepted = loginLock.withLock {
            currentCoroutineContext().ensureActive()
            if (revision != expectedRevision) {
                false
            } else {
                storeMobile(next.copy(installId = mobileInstallId))
                true
            }
        }
        if (!accepted) return QishuiQrResult(QishuiQrStatus.EXPIRED, "二维码已失效，请重新获取")
        return QishuiQrResult(QishuiQrStatus.CONFIRMED, "登录成功")
    }

    /**
     * Completes a mobile-channel login using the Cookie captured automatically from the isolated
     * official Passport WebView session, verifying it live against `/luna/me` and `/commerce_info`.
     */
    suspend fun completeMobileCookieLogin(rawCookie: String, expiresAtMs: Long = 0L): QishuiAccountState {
        val normalized = QishuiMobileSession.normalizeCookie(rawCookie)
        val profile = mobileRepository.fetchProfile(normalized)
        val credentials = QishuiMobileCredentials(
            cookie = profile.updatedCookie,
            userId = profile.userId,
            expiresAt = expiresAtMs.coerceAtLeast(0L),
            nickname = profile.nickname,
            avatar = profile.avatar,
            membership = profile.membership,
            maxQuality = profile.maxQuality,
            installId = mobileInstallId,
        )
        loginLock.withLock {
            currentCoroutineContext().ensureActive()
            storeMobile(credentials)
        }
        return state.value
    }

    suspend fun verifyMobileSession(): QishuiAccountState = loginLock.withLock {
        if (mobileRepository.hasActiveQrLogin()) return@withLock state.value
        val (active, hasStored, expectedRevision) = synchronized(this) {
            Triple(mobileSession.activeCredentials(), mobileSession.credentials() != null, revision)
        }
        if (active == null) {
            if (hasStored) {
                invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
                throw ApiException(ErrorKind.Unauthorized, userMessage = QishuiMobileSession.EXPIRED_MESSAGE)
            }
            throw ApiException(ErrorKind.Unauthorized, userMessage = "未登录汽水高音质通道")
        }
        try {
            val profile = mobileRepository.fetchProfile(active.cookie)
            val updated = active.copy(
                cookie = profile.updatedCookie,
                userId = profile.userId,
                nickname = profile.nickname.ifBlank { active.nickname },
                avatar = profile.avatar.ifBlank { active.avatar },
                membership = profile.membership,
                maxQuality = profile.maxQualityOr(active),
                installId = mobileInstallId,
            )
            val identityChanged = updated.userId != active.userId || updated.cookie != active.cookie
            val entitlementChanged = updated.membership != active.membership || updated.maxQuality != active.maxQuality
            if (identityChanged) {
                storeMobile(updated)
            } else {
                mobileSession.store(updated)
                if (entitlementChanged) {
                    resetLikedFeedScan()
                    mobileRepository.clearCache()
                }
                save()
                publish(mutableState.value.authorizationError)
            }
            state.value
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ApiException) {
            if (failure.kind == ErrorKind.Unauthorized) {
                invalidateMobileSession(failure.message ?: QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
            }
            throw failure
        }
    }

    suspend fun renewMobileSession(): QishuiAccountState = loginLock.withLock {
        if (mobileRepository.hasActiveQrLogin()) return@withLock state.value
        val (active, hasStored, expectedRevision) = synchronized(this) {
            Triple(mobileSession.activeCredentials(), mobileSession.credentials() != null, revision)
        }
        if (active == null) {
            if (hasStored) {
                invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
                throw ApiException(ErrorKind.Unauthorized, userMessage = QishuiMobileSession.EXPIRED_MESSAGE)
            }
            throw ApiException(ErrorKind.Unauthorized, userMessage = "未登录汽水高音质通道")
        }
        try {
            val beatenCookie = mobileRepository.heartbeat(active.cookie)
            val profile = mobileRepository.fetchProfile(beatenCookie)
            val updated = active.copy(
                cookie = profile.updatedCookie,
                userId = profile.userId,
                nickname = profile.nickname.ifBlank { active.nickname },
                avatar = profile.avatar.ifBlank { active.avatar },
                membership = profile.membership,
                maxQuality = profile.maxQualityOr(active),
                installId = mobileInstallId,
            )
            val entitlementChanged = updated.membership != active.membership || updated.maxQuality != active.maxQuality
            mobileSession.store(updated)
            if (entitlementChanged) {
                resetLikedFeedScan()
                mobileRepository.clearCache()
            }
            save()
            publish(mutableState.value.authorizationError)
            state.value
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ApiException) {
            if (failure.kind == ErrorKind.Unauthorized) {
                invalidateMobileSession(failure.message ?: QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
            }
            throw failure
        }
    }

    suspend fun logoutMobile() {
        loginLock.withLock {
            mobileRepository.clearPendingQrLogins()
            val withoutCar = synchronized(this) {
                mobileSession.clear()
                resetStateAfterMobileChangeLocked()
            }
            if (withoutCar) playlistIndex.invalidate()
            mobileRepository.clearCache()
            cencKeys.clear()
            save()
            publish(mutableState.value.authorizationError)
        }
    }

    fun clearMobileAuthorizationError() {
        mobileSession.clearError()
        publish(mutableState.value.authorizationError)
    }

    private fun storeMobile(next: QishuiMobileCredentials) {
        val withoutCar = synchronized(this) {
            mobileSession.store(next)
            resetStateAfterMobileChangeLocked()
        }
        if (withoutCar) playlistIndex.invalidate()
        mobileRepository.clearCache()
        cencKeys.clear()
        save()
        publish(mutableState.value.authorizationError)
    }

    private fun resetLikedFeedScan() {
        likedFeedScannedRevision = -1L
        likedFeedScannedAtMs = 0L
    }

    private fun resetStateAfterMobileChangeLocked(): Boolean {
        revision++
        resetLikedFeedScan()
        homeSnapshot = QishuiHomeSnapshot()
        val withoutCar = credentials == null
        if (withoutCar) {
            likedCache = null
            playlistCursors.clear()
            playlistOwners.clear()
            mutableLiked.value = emptySet()
            mutableKnownLikes.value = emptySet()
            mutableLikedPlaylistRevision.value++
            mutablePlaylistRevision.value++
        }
        return withoutCar
    }

    private fun invalidateMobileSession(
        reason: String = QishuiMobileSession.EXPIRED_MESSAGE,
        expectedRevision: Long? = null,
    ): Long? {
        val (hadSession, withoutCar, nextRevision) = synchronized(this) {
            if (expectedRevision != null && revision != expectedRevision) return null
            val cleared = mobileSession.invalidate(reason)
            val noCar = if (cleared) resetStateAfterMobileChangeLocked() else credentials == null
            Triple(cleared, noCar, revision)
        }
        if (hadSession) {
            if (withoutCar) playlistIndex.invalidate()
            mobileRepository.clearCache()
            cencKeys.clear()
            save()
        } else {
            mobileRepository.clearCache()
        }
        publish(mutableState.value.authorizationError)
        return nextRevision
    }

    private fun persistRotatedMobileCookie(updatedCookie: String, expectedRevision: Long) {
        if (updatedCookie.isBlank()) return
        val updated = synchronized(this) {
            if (revision != expectedRevision) return
            mobileSession.updateCookie(updatedCookie)
        }
        if (updated) save()
    }

    private fun requireActiveMobileOrNull(account: AccountSnapshot): QishuiMobileCredentials? {
        val active = account.mobileCredentials
        if (active == null && account.hasStoredMobileCredentials) {
            invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, account.revision)
        }
        return active
    }

    private fun handleMobileApiFailure(
        failure: ApiException,
        expectedRevision: Long,
        writeOp: Boolean = false,
    ): Nothing {
        if (failure.kind == ErrorKind.Unauthorized) {
            invalidateMobileSession(failure.message ?: QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
            throw failure
        }
        if (writeOp && (failure.kind == ErrorKind.Parse || failure.kind == ErrorKind.Forbidden)) {
            throw ApiException(
                ErrorKind.Forbidden,
                userMessage = "当前通道暂不支持同步修改，可在汽水账号页按需补充抖音授权",
            )
        }
        throw failure
    }

    private fun invalidateAuthorization(expectedRevision: Long, code: String) {
        synchronized(this) {
            if (revision != expectedRevision || credentials == null) return
            credentials = null
            revision++
            homeSnapshot = QishuiHomeSnapshot()
            likedCache = null
            playlistCursors.clear()
            artistCursors.clear()
            playlistOwners.clear()
            playerInfoCache.clear()
            feedQueues.clear()
            activeFeedKeys.clear()
            pending.clear()
            mutableLiked.value = emptySet()
            mutableKnownLikes.value = emptySet()
            mutablePlaylistRevision.value++
        }
        playlistIndex.invalidate()
        mobileRepository.clearCache()
        cencKeys.clear()
        save()
        val message = "汽水登录授权已失效（$code），请重新扫码登录"
        publish(message)
    }

    fun isLiked(song: Song): Boolean = song.id in mutableLiked.value

    suspend fun search(query: String, offset: Int = 0, type: String = "song", searchId: String? = null): QishuiSearchPage {
        val keyword = query.trim()
        require(keyword.length <= 500) { "搜索关键词过长" }
        if (keyword.isBlank()) return QishuiSearchPage()
        val apiType = when (type.trim().lowercase(Locale.ROOT)) {
            "track", "song", "songs" -> "track"
            "playlist", "playlists" -> "playlist"
            else -> throw ApiException(ErrorKind.Parse, userMessage = "汽水暂不支持该搜索类型")
        }
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val requestId = searchId ?: UUID.randomUUID().toString()
        val (rows, nextOffset) = searchInternal(keyword, apiType, offset.coerceAtLeast(0), account, requestId)
        requireRevision(expectedRevision)
        return when (apiType) {
            "track" -> {
                val songs = rows.mapNotNull(QishuiParsing::track).distinctBy(Song::id)
                QishuiSearchPage(songs = songs, total = songs.size, hasMore = nextOffset != null, nextOffset = nextOffset, searchId = requestId)
            }
            else -> {
                val entries = rows.mapNotNull { QishuiParsing.collection(it, "playlist") }
                    .distinctBy(QishuiCatalogEntry::id)
                rememberPlaylistOwners(entries, expectedRevision)
                QishuiSearchPage(entries = entries, total = entries.size, hasMore = nextOffset != null, nextOffset = nextOffset, searchId = requestId)
            }
        }
    }

    private suspend fun searchInternal(
        query: String, type: String, offset: Int, account: AccountSnapshot, searchId: String,
    ): Pair<List<JsonObject>, Int?> {
        val rows = mutableListOf<JsonObject>()
        var cursor = offset.toLong()
        repeat(MAX_SEARCH_REQUESTS) {
            val data = client.platform("/search/", buildJsonObject {
                put("q", query)
                put("cursor", cursor.toString())
                put("search_id", searchId)
                put("from_search_id", searchId)
                put("search_method", "input")
                put("search_type", type)
                put("search_scene", "normal")
                put("scene_name", "search")
                put("ab_param", "")
                putJsonObject("last_viewed_media") {}
            }, account.credentials)
            val groups = data["result_groups"] as? JsonArray
                ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水搜索响应缺少候选分组")
            val group = groups.mapNotNull { it as? JsonObject }
                .firstOrNull { it.text("id") == "${type}s" }
                ?: groups.firstOrNull() as? JsonObject
                ?: return rows to null
            val batch = (group["data"] as? JsonArray)?.mapNotNull { value ->
                val entity = ((value as? JsonObject)?.get("entity") as? JsonObject)?.get(type) as? JsonObject
                entity
            }.orEmpty()
            if (type == "track") batch.forEach { rememberPlayerInfo(it, account.revision) }
            rows += batch
            if (group.bool("has_more") != true) return rows to null
            val next = group.long("next_cursor")
                ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水搜索游标无效")
            if (next <= cursor || next > Int.MAX_VALUE) throw ApiException(ErrorKind.Parse, userMessage = "汽水搜索游标没有前进")
            cursor = next
            if (rows.isNotEmpty()) return rows to cursor.toInt()
        }
        return rows to null
    }

    suspend fun songDetail(song: Song): Song = detailById(mediaId(song))

    internal suspend fun detailById(id: String): Song {
        val expectedRevision = revision
        val raw = trackRaw(id)
        rememberPlayerInfo(raw, expectedRevision)
        val track = QishuiParsing.trackEntity(raw)
        val parsed = QishuiParsing.requiredTrack(track)
        val previewStart = QishuiParsing.obj(QishuiParsing.obj(QishuiParsing.playerInfo(raw)["preview"])["duration"])
            .long("start_ms")?.coerceAtLeast(0L) ?: 0L
        return if (previewStart > 0) parsed.copy(qishui = parsed.qishui?.copy(previewClipStartMs = previewStart)) else parsed
    }

    suspend fun detail(song: Song): Song = songDetail(song)

    suspend fun source(song: Song, quality: AudioQuality, refresh: Boolean = false): AudioSource {
        var account = accountSnapshot()
        var expectedRevision = account.revision
        val id = mediaId(song)
        var mobileExpiredNotice: String? = null
        var mobilePreviewFallback: AudioSource? = null
        var mobileFailure: IOException? = null
        val activeMobile = account.mobileCredentials
        if (activeMobile != null) {
            // Keep serving non-expired full mobile tiers even when `refresh == true` (e.g.
            // PlayerController.qualityChanged() switching between Hi-Res / Spatial / Lossless,
            // or AudioQualityProbe), preferring backup_url on explicit refresh when available.
            val cachedMobile = mobileRepository.resolveCachedAudioSource(
                song = song,
                quality = quality,
                expectedRevision = expectedRevision,
                cencKeys = cencKeys,
                validateMediaUrl = ::validateMediaUrl,
                preferBackup = refresh,
            )
            if (cachedMobile != null && (!cachedMobile.preview || !refresh)) {
                requireRevision(expectedRevision)
                log("[QishuiMobile] Source hit level=${cachedMobile.level} bitrate=${cachedMobile.bitrate} format=${cachedMobile.format} preview=${cachedMobile.preview}")
                if (!cachedMobile.preview) {
                    return cachedMobile
                }
                val upgradedFromLiked = tryUpgradeMobileSourceFromLikedFeed(
                    song = song,
                    trackId = id,
                    expectedRevision = expectedRevision,
                    quality = quality,
                    refresh = false,
                )
                if (upgradedFromLiked != null) {
                    requireRevision(expectedRevision)
                    log("[QishuiMobile] Cached preview upgraded via liked feed level=${upgradedFromLiked.level} bitrate=${upgradedFromLiked.bitrate} format=${upgradedFromLiked.format}")
                    return upgradedFromLiked
                }
                if (account.credentials == null) {
                    return cachedMobile
                }
                mobilePreviewFallback = cachedMobile
            } else {
                if (cachedMobile?.preview == true) {
                    mobilePreviewFallback = cachedMobile
                }
                val fetchedMobile = try {
                    val result = mobileRepository.fetchTrackMedia(
                        cookie = activeMobile.cookie,
                        sessionRevision = expectedRevision,
                        trackId = id,
                    )
                    persistRotatedMobileCookie(result.updatedCookie, expectedRevision)
                    requireRevision(expectedRevision)
                    if (!result.serverRecognizedAccount) {
                        log("[QishuiMobile] Track lookup omitted user_id; marking mobile session expired")
                        invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)?.let { nextRev ->
                            expectedRevision = nextRev
                            account = account.copy(
                                mobileCredentials = null,
                                hasStoredMobileCredentials = false,
                                revision = nextRev,
                            )
                        }
                        mobilePreviewFallback = null
                        mobileExpiredNotice = QishuiMobileSession.EXPIRED_MESSAGE
                        null
                    } else {
                        result.media?.let { media ->
                            mobileRepository.resolveAudioSource(
                                song = song,
                                media = media,
                                quality = quality,
                                cencKeys = cencKeys,
                                validateMediaUrl = ::validateMediaUrl,
                                preferBackup = refresh,
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: ApiException) {
                    requireRevision(expectedRevision)
                    if (error.kind == ErrorKind.Unauthorized) {
                        log("[QishuiMobile] Track lookup returned unauthorized; falling back to car channel")
                        invalidateMobileSession(error.message ?: QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
                            ?.let { nextRev ->
                                expectedRevision = nextRev
                                account = account.copy(
                                    mobileCredentials = null,
                                    hasStoredMobileCredentials = false,
                                    revision = nextRev,
                                )
                            }
                        mobilePreviewFallback = null
                        mobileExpiredNotice = error.message ?: QishuiMobileSession.EXPIRED_MESSAGE
                    } else {
                        log("[QishuiMobile] Track lookup failed (${error.kind}); falling back to car channel")
                        mobileFailure = error
                    }
                    null
                } catch (error: IOException) {
                    requireRevision(expectedRevision)
                    log("[QishuiMobile] Track lookup network error; falling back to car channel")
                    mobileFailure = error
                    null
                }
                if (fetchedMobile != null && !fetchedMobile.preview) {
                    requireRevision(expectedRevision)
                    log("[QishuiMobile] Source fetched level=${fetchedMobile.level} bitrate=${fetchedMobile.bitrate} format=${fetchedMobile.format} preview=false")
                    return fetchedMobile
                }
                if (fetchedMobile != null) {
                    mobilePreviewFallback = fetchedMobile
                }
                // Free-VIP ("免费会员畅听") accounts are served preview-only streams by aid=386088
                // /luna/check-update, while aid=8478 /luna/feed/playlist-media returns full streams
                // for liked tracks. Attempt a bounded liked-feed lookup before accepting a preview.
                if (mobileExpiredNotice == null && account.mobileCredentials != null) {
                    val upgradedFromLiked = tryUpgradeMobileSourceFromLikedFeed(
                        song = song,
                        trackId = id,
                        expectedRevision = expectedRevision,
                        quality = quality,
                        refresh = refresh,
                    )
                    if (upgradedFromLiked != null) {
                        requireRevision(expectedRevision)
                        log("[QishuiMobile] Source upgraded via liked feed level=${upgradedFromLiked.level} bitrate=${upgradedFromLiked.bitrate} format=${upgradedFromLiked.format}")
                        return upgradedFromLiked
                    }
                }
                if (fetchedMobile != null) {
                    requireRevision(expectedRevision)
                    log("[QishuiMobile] Source fetched level=${fetchedMobile.level} bitrate=${fetchedMobile.bitrate} format=${fetchedMobile.format} preview=${fetchedMobile.preview}")
                    if (account.credentials == null) {
                        return fetchedMobile
                    }
                } else if (mobilePreviewFallback != null && account.credentials == null) {
                    requireRevision(expectedRevision)
                    log("[QishuiMobile] Refresh lookup unavailable; reusing cached preview level=${mobilePreviewFallback.level}")
                    return mobilePreviewFallback
                }
            }
        } else if (account.hasStoredMobileCredentials) {
            invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)?.let { nextRev ->
                expectedRevision = nextRev
                account = account.copy(
                    mobileCredentials = null,
                    hasStoredMobileCredentials = false,
                    revision = nextRev,
                )
            }
            mobileExpiredNotice = QishuiMobileSession.EXPIRED_MESSAGE
        }
        if (mobileExpiredNotice != null && account.credentials == null) {
            requireRevision(expectedRevision)
            throw ApiException(ErrorKind.Unauthorized, userMessage = mobileExpiredNotice)
        }
        var failure: IOException? = null
        suspend fun lookupMget(): JsonObject = try {
            requireRevision(expectedRevision)
            val row = trackRaw(id)
            rememberPlayerInfo(row, expectedRevision)
            QishuiParsing.playerInfo(row)
        } catch (error: IOException) {
            requireRevision(expectedRevision)
            if (failure == null || error !is ApiException || error.kind == ErrorKind.Server) failure = error
            JsonObject(emptyMap())
        }
        suspend fun lookupByExactSearch(): JsonObject {
            val queries = listOfNotNull(
                listOfNotNull(song.name.trim(), song.artists.trim().takeUnless { it == "汽水音乐" })
                    .filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotBlank() },
                song.name.trim().takeIf { it.isNotBlank() },
            ).distinct()
            for (query in queries) {
                try {
                    requireRevision(expectedRevision)
                    val (rows, _) = searchInternal(query, "track", 0, account, UUID.randomUUID().toString())
                    val match = rows.firstOrNull { row ->
                        QishuiParsing.obj(QishuiParsing.trackEntity(row)["base_info"]).text("id") == id
                    }
                    if (match != null) {
                        rememberPlayerInfo(match, expectedRevision)
                        val info = QishuiParsing.playerInfo(match)
                        if (info.isNotEmpty()) return info
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: IOException) {
                    requireRevision(expectedRevision)
                    if (failure == null || error !is ApiException || error.kind == ErrorKind.Server) failure = error
                }
            }
            return JsonObject(emptyMap())
        }
        val cached = cachedPlayerInfo(id, expectedRevision)
        val initial = if (!refresh && cached.isNotEmpty()) cached else lookupMget()
        // Keep a non-expired grant from feed/search when /media/mget/ returns catalogue-only rows.
        val player = when {
            initial.isNotEmpty() -> initial
            cached.isNotEmpty() -> cached
            else -> lookupByExactSearch()
        }
        var rejectedAudioAddress = false
        val requestedRank = if (quality == AudioQuality.AUTO) audioRank(AudioQuality.HIRES.value) else audioRank(quality.value)
        // Prefer a matching tier, then the best lower tier, then the nearest higher one.
        fun preference(level: String): Int {
            val rank = audioRank(level)
            return if (rank <= requestedRank) rank else -rank
        }
        var fallback: AudioSource? = null
        var fallbackExpiry = 0L
        var fallbackKey: ByteArray? = null
        fun currentFallback(): AudioSource? {
            requireRevision(expectedRevision)
            val remaining = fallbackExpiry - System.currentTimeMillis()
            return if (remaining > 0) fallback?.copy(validForSeconds = (remaining / 1000).coerceAtLeast(1)) else null
        }
        fun emitFallback(): AudioSource? {
            val resolved = currentFallback() ?: return null
            fallbackKey?.let { cencKeys.register(resolved.url, it) }
            return resolved
        }
        for (variant in listOf("full", "preview")) {
            // Even a lower-quality full track takes precedence over a preview.
            if (variant == "preview") {
                if (fallback?.preview == false) emitFallback()?.let { return it }
                mobilePreviewFallback?.let {
                    requireRevision(expectedRevision)
                    return it
                }
            }
            val variantData = QishuiParsing.obj(player[variant])
            var refusedHost = false
            fun trusted(raw: String): String? = validateMediaUrl(raw).also { if (it == null) refusedHost = true }
            val info = QishuiParsing.obj(variantData["video_model_info"])
            if (info.isEmpty()) continue
            val checkedAt = System.currentTimeMillis()
            val expiresAt = grantExpiryMs(info.long("expire_at"), checkedAt)
            if (expiresAt <= checkedAt) continue
            var skipped = false
            val candidates = mutableListOf<AudioCandidate>()
            val modelRaw = info["video_model"]
            val model = when (modelRaw) {
                is JsonObject -> modelRaw
                is JsonPrimitive -> modelRaw.contentOrNull?.takeIf(String::isNotBlank)?.let { encoded ->
                    runCatching { Json.parseToJsonElement(encoded) as? JsonObject }.getOrElse {
                        null
                    }
                }
                else -> null
            }
            (model?.get("video_list") as? JsonArray)?.forEach { value ->
                val item = value as? JsonObject ?: return@forEach
                val encrypt = QishuiParsing.obj(item["encrypt_info"])
                val spadeKey = if (audioEncrypted(item)) {
                    val method = encrypt.text("encryption_method").lowercase(Locale.ROOT)
                    if (method.isNotBlank() && method != "cenc-aes-ctr") return@forEach
                    QishuiCencCrypto.decodeSpadeKey(encrypt.text("spade_a")) ?: return@forEach
                } else null
                val url = item.text("main_url")
                if (url.isBlank()) return@forEach
                val checked = trusted(url)
                if (checked == null) {
                    skipped = true
                    return@forEach
                }
                val meta = QishuiParsing.obj(item["video_meta"])
                candidates += AudioCandidate(
                    url = checked,
                    quality = normalizeAudioQuality(meta.text("quality").ifBlank { item.text("quality") }),
                    bitrate = meta.long("bitrate") ?: 0L,
                    format = meta.text("codec_type").ifBlank { meta.text("vtype") },
                    sampleRate = meta.int("audio_sample_rate") ?: meta.text("audio_sample_rate").toIntOrNull() ?: 0,
                    size = meta.long("size") ?: 0L,
                    spadeKey = spadeKey,
                )
            }
            val requestedAvailable = candidates.any { audioRank(it.quality) == requestedRank }
            if (!requestedAvailable) {
                val rawInfoUrl = info.text("url_player_info")
                if (rawInfoUrl.isNotBlank()) {
                    val playInfoUrl = trusted(rawInfoUrl)
                    if (playInfoUrl == null) skipped = true else {
                        val root = try {
                            client.raw(playInfoUrl.toHttpUrl()).root
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: IOException) {
                            if (failure == null || error !is ApiException || error.kind == ErrorKind.Server) failure = error
                            null
                        }
                        root?.let(QishuiParsing::playbackEntries)?.forEach { value ->
                            val item = value as? JsonObject ?: return@forEach
                            if (audioEncrypted(item)) return@forEach
                            val url = item.text("MainPlayUrl")
                            val checked = url.takeIf(String::isNotBlank)?.let(::trusted)
                            if (checked == null) return@forEach
                            candidates += AudioCandidate(
                                url = checked,
                                quality = normalizeAudioQuality(item.text("Quality")),
                                bitrate = item.long("Bitrate") ?: 0L,
                                format = item.text("Codec").ifBlank { item.text("Format") },
                                size = item.long("Size") ?: 0L,
                            )
                        }
                    }
                }
            }
            if (candidates.isEmpty()) {
                if (skipped || refusedHost) rejectedAudioAddress = true
                continue
            }
            val selected = if (requestedAvailable) {
                candidates.filter { audioRank(it.quality) == requestedRank }
                    .maxWith(compareBy<AudioCandidate> { it.bitrate }.thenBy { if (it.spadeKey == null) 1 else 0 })
            } else {
                candidates.maxWith(compareBy<AudioCandidate> { preference(it.quality) }
                    .thenBy(AudioCandidate::bitrate)
                    .thenBy { if (it.spadeKey == null) 1 else 0 })
            }
            requireRevision(expectedRevision)
            val remainingMs = expiresAt - System.currentTimeMillis()
            if (remainingMs <= 0) continue
            val preview = variant == "preview"
            val duration = QishuiParsing.obj(variantData["duration"])
            val previewStartMs = duration.long("start_ms")?.coerceAtLeast(0L) ?: 0L
            val playbackDurationMs = duration.long("duration_ms")?.takeIf { it > 0 }
                ?: if (preview) 0L else song.durationMs
            val validFor = (remainingMs / 1000).coerceAtLeast(1L)
            val source = AudioSource(
                url = selected.url,
                level = selected.quality,
                sampleRate = selected.sampleRate,
                channelCount = 0,
                format = selected.format,
                validForSeconds = validFor,
                source = if (variant == "preview") "qishui-preview" else "qishui",
                requestedLevel = quality.value,
                bitrate = selected.bitrate,
                size = selected.size,
                durationMs = playbackDurationMs,
                expectedDurationMs = playbackDurationMs,
                preview = variant == "preview",
                clipStartMs = previewStartMs.takeIf { preview } ?: 0L,
            )
            if (audioRank(source.level) == requestedRank) {
                selected.spadeKey?.let { cencKeys.register(selected.url, it) }
                return source
            }
            val best = currentFallback()
            if (best == null || preference(source.level) > preference(best.level) ||
                (source.level == best.level && source.bitrate > best.bitrate)) {
                fallback = source
                fallbackExpiry = expiresAt
                fallbackKey = selected.spadeKey
            }
        }
        emitFallback()?.let { return it }
        mobilePreviewFallback?.let {
            requireRevision(expectedRevision)
            return it
        }
        requireRevision(expectedRevision)
        (failure ?: mobileFailure)?.let { throw it }
        if (mobileExpiredNotice != null && player.isEmpty() && account.credentials == null) {
            throw ApiException(ErrorKind.Unauthorized, userMessage = mobileExpiredNotice)
        }
        if (player.isEmpty() && account.credentials == null) throw ApiException(ErrorKind.AudioUnavailable,
            userMessage = "登录汽水音乐后可播放歌曲，未登录仍可浏览和搜索")
        if (rejectedAudioAddress) throw ApiException(ErrorKind.AudioUnavailable,
            userMessage = "汽水只返回了受保护或不可信的音频地址")
        throw ApiException(ErrorKind.AudioUnavailable, userMessage = "汽水没有提供可播放的音频")
    }

    suspend fun lyrics(song: Song): LyricsDocument {
        val expectedRevision = revision
        val rawTrack = trackRaw(mediaId(song))
        rememberPlayerInfo(rawTrack, expectedRevision)
        val track = QishuiParsing.trackEntity(rawTrack)
        requireRevision(expectedRevision)
        val lyricInfo = QishuiParsing.obj(QishuiParsing.obj(track["display_info"])["lyric_info"])
        val entity = QishuiParsing.obj(lyricInfo["lyric_entity"])
        val raw = entity.text("content").replace("\u0000", "")
        if (raw.isBlank()) return LyricsDocument()
        val type = entity.text("type").lowercase(Locale.ROOT)
        if (type !in setOf("", "lrc", "krc")) throw ApiException(ErrorKind.Parse, userMessage = "暂不支持汽水返回的歌词格式")
        fun decode(value: JsonObject): LyricsDocument = runCatching {
            LyricsFileCodec.decode(value.text("content").replace("\u0000", "").toByteArray(Charsets.UTF_8),
                if (value.text("type").equals("krc", true)) "lyrics.krc" else "lyrics.lrc").document
        }.getOrElse { throw ApiException(ErrorKind.Parse, userMessage = "汽水歌词时间轴无法解析") }
        var document = decode(entity)
        val translations = QishuiParsing.obj(lyricInfo["lang_translations"])
        val translated = (translations.entries.firstOrNull {
            it.key.equals("zh-CN", true) || it.key.equals("ZH-HANS-CN", true)
        }?.value ?: translations.values.firstOrNull()) as? JsonObject
        if (translated != null && translated.text("content").isNotBlank()) {
            val byTime = decode(translated).lines.associateBy { it.startTimeMs }
            document = document.copy(lines = document.lines.map { line ->
                line.copy(translation = byTime[line.startTimeMs]?.text.orEmpty().ifBlank { line.translation })
            })
        }
        return document.copy(metadata = document.metadata.copy(source = "qishui",
            wordLevel = document.hasWordTiming || type == "krc"))
    }

    suspend fun recent(offset: Int = 0, limit: Int = 30): QishuiSongPage {
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val creds = account.credentials
        if (creds == null) {
            val activeMobile = requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
            val page = try {
                mobileRepository.fetchRecentPlayed(
                    cookie = activeMobile.cookie,
                    sessionRevision = expectedRevision,
                    offset = offset,
                    limit = limit,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                handleMobileApiFailure(failure, expectedRevision)
            }
            persistRotatedMobileCookie(page.updatedCookie, expectedRevision)
            requireRevision(expectedRevision)
            return QishuiSongPage(page.songs, page.total, page.hasMore)
        }
        val pageLimit = limit.coerceIn(1, PAGE_LIMIT)
        val songs = mutableListOf<Song>()
        var cursor = ""
        var consumed = 0
        var hasMore = false
        val seen = mutableSetOf<String>()
        for (page in 0 until MAX_CURSOR_PAGES) {
            if (songs.size >= pageLimit) break
            if (!seen.add(cursor)) throw ApiException(ErrorKind.Parse, userMessage = "汽水最近播放游标发生循环")
            val data = client.account("/me/recent-played/", buildJsonObject {
                put("count", PAGE_SIZE)
                put("cursor", cursor)
                put("media_type", "track")
                put("scene", "me_tab")
            }, creds)
            val media = data["media"] as? JsonArray
            if (media == null && data.bool("has_more") == true) {
                throw ApiException(ErrorKind.Parse, userMessage = "汽水最近播放列表缺失")
            }
            media.orEmpty().forEach { value ->
                val mediaRow = (value as? JsonObject)?.get("media")
                rememberPlayerInfo(mediaRow, expectedRevision)
                val track = QishuiParsing.track(mediaRow) ?: return@forEach
                if (consumed++ >= offset && songs.size < pageLimit) songs += track
            }
            val upstreamMore = data.bool("has_more") == true
            hasMore = consumed > offset + songs.size || upstreamMore
            if (!upstreamMore || songs.size >= pageLimit) break
            val next = data.text("next_cursor")
            if (next.isBlank() || next == cursor) throw ApiException(ErrorKind.Parse, userMessage = "汽水最近播放游标没有前进")
            cursor = next
        }
        requireRevision(expectedRevision)
        return QishuiSongPage(songs.distinctBy(Song::id), songs.distinctBy(Song::id).size,
            hasMore && songs.isNotEmpty())
    }

    /** Public share SSR supplies track counters and a small hot-comment set without account APIs. */
    suspend fun social(song: Song, fresh: Boolean = false): QishuiSocialPage {
        val id = mediaId(song)
        val now = System.currentTimeMillis()
        if (!fresh) socialCache[id]?.takeIf { now - it.fetchedAtMs in 0 until SOCIAL_TTL_MS }?.let { return it.value }
        val html = client.page("https://music.douyin.com/qishui/share/track?track_id=$id".toHttpUrl())
        val page = parseSocial(html, id)
        socialCache[id] = CachedSocial(page, now)
        return page
    }

    private fun parseSocial(html: String, trackId: String): QishuiSocialPage {
        val commentsStruct = jsonObjectAfter(html, "\"commentsStruct\":")
        val stats = jsonObjectAfter(html, "\"stats\":", html.indexOf("\"id\":\"$trackId\"").coerceAtLeast(0))
        val rows = commentsStruct?.get("comments") as? JsonArray
        val comments = rows.orEmpty().mapNotNull(QishuiParsing::comment)
        val commentCount = commentsStruct?.long("count")?.coerceAtLeast(0)
            ?: stats?.long("count_comment")?.coerceAtLeast(0) ?: comments.size.toLong()
        return QishuiSocialPage(
            likeCount = stats?.long("count_collected")?.coerceAtLeast(0) ?: 0,
            commentCount = commentCount,
            sharedCount = stats?.long("count_shared")?.coerceAtLeast(0) ?: 0,
            comments = comments,
        )
    }

    /**
     * Uses the same paginated endpoint as the official Qishui comment screen. The public share
     * payload remains the guest fallback because OpenSDK authorization does not expose this route.
     */
    suspend fun comments(
        song: Song,
        sort: String,
        cursor: String = "",
        limit: Int = 20,
    ): QishuiCommentsPage {
        val id = mediaId(song)
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val credentials = account.credentials
        if (credentials == null) {
            val activeMobile = requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
            val result = try {
                mobileRepository.fetchComments(activeMobile.cookie, id, sort, cursor, limit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                handleMobileApiFailure(failure, expectedRevision)
            }
            persistRotatedMobileCookie(result.updatedCookie, expectedRevision)
            requireRevision(expectedRevision)
            return result.page
        }
        val root = client.app(
            "/luna/comments",
            linkedMapOf(
                "group_id" to id,
                "cursor" to cursor,
                "count" to limit.coerceIn(1, 50).toString(),
                "group_type" to "0",
                "image_strategy" to "1",
                "sort_type" to if (sort == "latest") "time" else "smart_hot",
                "ab_param" to "",
            ),
            credentials,
        )
        val page = QishuiParsing.commentsPage(root, cursor)
        requireRevision(expectedRevision)
        return page
    }

    suspend fun commentReplies(
        song: Song,
        commentId: String,
        cursor: String = "",
        limit: Int = 20,
    ): QishuiCommentsPage {
        requireMediaId(commentId)
        val id = mediaId(song)
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val credentials = account.credentials
        if (credentials == null) {
            val activeMobile = requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
            val result = try {
                mobileRepository.fetchCommentReplies(activeMobile.cookie, id, commentId, cursor, limit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                handleMobileApiFailure(failure, expectedRevision)
            }
            persistRotatedMobileCookie(result.updatedCookie, expectedRevision)
            requireRevision(expectedRevision)
            return result.page
        }
        val root = client.app(
            "/luna/comments/$commentId/replies",
            linkedMapOf(
                "cursor" to cursor,
                "count" to limit.coerceIn(1, 50).toString(),
                "image_strategy" to "1",
                "ab_param" to "",
                "group_id" to id,
                "group_type" to "0",
            ),
            credentials,
        )
        val page = QishuiParsing.commentsPage(root, cursor)
        requireRevision(expectedRevision)
        return page
    }

    private fun jsonObjectAfter(textValue: String, marker: String, fromIndex: Int = 0): JsonObject? {
        val markerAt = textValue.indexOf(marker, fromIndex)
        if (markerAt < 0) return null
        val start = textValue.indexOf('{', markerAt + marker.length)
        if (start < 0) return null
        var depth = 0
        var quoted = false
        var escaped = false
        for (index in start until textValue.length) {
            val char = textValue[index]
            if (quoted) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') quoted = false
                continue
            }
            when (char) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return runCatching {
                        pageJson.parseToJsonElement(textValue.substring(start, index + 1)) as JsonObject
                    }.getOrNull()
                }
            }
        }
        return null
    }

    suspend fun feedModes(): List<QishuiScene> {
        val expectedRevision = revision
        val data = client.platform("/feed/mode/", account = currentCredentials())
        val blocks = data["feed_mode_block"] as? JsonArray
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水推荐场景缺失")
        requireRevision(expectedRevision)
        return blocks.flatMap { rawBlock ->
            val block = QishuiParsing.obj(rawBlock)
            val group = block.text("title")
            (block["feed_mode"] as? JsonArray).orEmpty().mapNotNull { value ->
                val item = QishuiParsing.obj(value)
                QishuiParsing.scene(QishuiParsing.obj(item["entity"])["feed_mode"])?.copy(group = group)
            }
        }.distinctBy(QishuiScene::id)
    }

    suspend fun personalFm(
        scene: String? = null, preference: String? = null, queue: String = "fm",
        first: Boolean = false, limit: Int = 20,
    ): List<Song> {
        val cleanScene = scene?.trim()?.takeIf(String::isNotBlank)
        val cleanPreference = preference?.trim()?.takeIf(String::isNotBlank)
        if (cleanScene != null && cleanPreference != null) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水场景和推荐偏好不能同时使用")
        }
        if (cleanScene != null && !cleanScene.matches(Regex("[0-9]{1,18}"))) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水场景编号无效")
        }
        if (cleanPreference != null && !cleanPreference.matches(Regex("[a-z][a-z_]{0,31}"))) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水推荐偏好无效")
        }
        val cleanQueue = when (queue) { "explore", "home" -> queue; else -> "fm" }
        val count = limit.coerceIn(1, PAGE_LIMIT)
        val key = "$cleanQueue:${cleanScene ?: cleanPreference ?: "default"}"
        val account = accountSnapshot()
        var expectedRevision = account.revision
        val (previous, activeKey, requestTotal) = synchronized(this) {
            requireRevision(expectedRevision)
            if (feedQueues.size > 100) {
                feedQueues.clear(); activeFeedKeys.clear()
            }
            Triple(feedQueues[key], activeFeedKeys[cleanQueue], ++feedRequests)
        }
        val state = if (first || previous == null || activeKey != key) {
            FeedState(0, System.currentTimeMillis())
        } else previous
        val activeMobile = account.mobileCredentials
        if (activeMobile != null) {
            val mobileSongs = try {
                val feed = mobileRepository.fetchFeedSongTab(
                    cookie = activeMobile.cookie,
                    sessionRevision = expectedRevision,
                    count = count,
                    sceneModeId = cleanScene?.toLong(),
                    sceneSelectedAtMs = if (cleanScene != null) state.selectedAt else null,
                    preferenceMode = cleanPreference,
                    totalRequestCount = requestTotal,
                    modeRequestCount = state.count + 1,
                )
                persistRotatedMobileCookie(feed.updatedCookie, expectedRevision)
                if (!feed.serverRecognizedAccount) {
                    log("[QishuiMobile] Feed response omitted user_id; marking mobile session expired")
                    invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
                        ?.let { expectedRevision = it }
                    null
                } else {
                    val levels = feed.mediaByTrackId.values
                        .flatMap { it.candidates }
                        .map { it.rawQuality }
                        .distinct()
                        .sorted()
                        .joinToString(",")
                    log("[QishuiMobile] Feed resolved tracks=${feed.songs.size} cached=${feed.mediaByTrackId.size} tiers=[$levels]")
                    feed.songs.takeIf { it.isNotEmpty() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                if (failure.kind == ErrorKind.Unauthorized) {
                    log("[QishuiMobile] Feed returned unauthorized; falling back to car channel")
                    invalidateMobileSession(failure.message ?: QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
                        ?.let { expectedRevision = it }
                } else {
                    log("[QishuiMobile] Feed failed (${failure.kind}); falling back to car channel")
                }
                null
            } catch (_: Exception) {
                log("[QishuiMobile] Feed failed; falling back to car channel")
                null
            }
            if (mobileSongs != null) {
                requireRevision(expectedRevision)
                synchronized(this) {
                    requireRevision(expectedRevision)
                    activeFeedKeys[cleanQueue] = key
                    feedQueues[key] = state.copy(count = state.count + 1)
                }
                return mobileSongs
            }
        } else if (account.hasStoredMobileCredentials) {
            invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
                ?.let { expectedRevision = it }
        }
        val data = client.platform("/feed/song-tab/", buildJsonObject {
            putJsonArray("played_media") {}
            put("is_first_request", state.count == 0)
            put("with_client_cache", state.count != 0)
            put("is_did_first_request", false)
            put("count", count)
            putJsonObject("feed_preference") {
                if (cleanScene == null) put("scene_mode_id", JsonNull) else put("scene_mode_id", cleanScene.toLong())
                if (cleanScene == null) put("scene_mode_select_time", JsonNull) else put("scene_mode_select_time", state.selectedAt)
                if (cleanPreference == null) put("preference_mode", JsonNull) else put("preference_mode", cleanPreference)
                put("total_request_count", requestTotal)
                put("preference_mode_request_count", state.count + 1)
                put("current_mode_request_count", state.count + 1)
            }
        }, account.credentials)
        val items = data["items"] as? JsonArray
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水推荐歌曲缺失")
        requireRevision(expectedRevision)
        val songs = items.mapNotNull { value ->
            val row = QishuiParsing.obj(value)
            if (row.text("type").isNotBlank() && row.text("type") != "track") null else {
                rememberPlayerInfo(row, expectedRevision)
                QishuiParsing.track(row)
            }
        }.distinctBy(Song::id)
        synchronized(this) {
            requireRevision(expectedRevision)
            activeFeedKeys[cleanQueue] = key
            feedQueues[key] = state.copy(count = state.count + 1)
        }
        return songs
    }

    private suspend fun loadPlaylistEntries(
        creds: QishuiCredentials,
        expectedRevision: Long,
        fresh: Boolean = false,
    ): List<QishuiCatalogEntry> = playlistIndex.get(expectedRevision, {
        loadPlaylistEntriesFromNetwork(creds, expectedRevision)
    }, fresh)

    private suspend fun loadPlaylistEntriesFromNetwork(
        creds: QishuiCredentials,
        expectedRevision: Long,
    ): List<QishuiCatalogEntry> {
        val entries = mutableListOf<QishuiCatalogEntry>()
        for ((path, field, owned) in listOf(
            Triple("/me/playlist/", "playlists", true),
            Triple("/me/collection/mixed/", "mixed_collections", false),
        )) {
            var cursor = ""
            val seen = mutableSetOf<String>()
            for (page in 0 until MAX_CURSOR_PAGES) {
                if (!seen.add(cursor)) throw ApiException(ErrorKind.Parse, userMessage = "汽水账号歌单游标发生循环")
                val data = client.account(path, buildJsonObject {
                    put("count", PAGE_SIZE)
                    put("cursor", cursor)
                    putJsonArray("item_types") { add(JsonPrimitive("playlist")) }
                }, creds)
                val rows = data[field] as? JsonArray
                    ?: (if (path == "/me/playlist/") data["playlist_list"] as? JsonArray else null)
                    ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水账号歌单列表缺失")
                rows.forEach { row ->
                    QishuiParsing.collection(row)?.let {
                        entries += it.copy(isOwned = owned)
                    }
                }
                if (data.bool("has_more") != true) break
                val next = data.text("next_cursor")
                if (next.isBlank() || next in seen || rows.isEmpty()) {
                    throw ApiException(ErrorKind.Parse, userMessage = "汽水账号歌单游标没有前进")
                }
                cursor = next
            }
        }
        val unique = entries.associateBy(QishuiCatalogEntry::id).values.toList()
        rememberPlaylistOwners(unique, expectedRevision)
        return unique
    }

    private suspend fun loadMobilePlaylistEntries(
        activeMobile: QishuiMobileCredentials,
        expectedRevision: Long,
        fresh: Boolean = false,
    ): List<QishuiCatalogEntry> = playlistIndex.get(expectedRevision, {
        val result = try {
            mobileRepository.fetchMyPlaylists(activeMobile.cookie, activeMobile.userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ApiException) {
            handleMobileApiFailure(failure, expectedRevision)
        }
        persistRotatedMobileCookie(result.updatedCookie, expectedRevision)
        rememberPlaylistOwners(result.entries, expectedRevision)
        result.entries
    }, fresh)

    suspend fun playlists(offset: Int = 0, limit: Int = PAGE_SIZE, fresh: Boolean = false): List<Playlist> {
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val unique = account.credentials?.let { creds ->
            loadPlaylistEntries(creds, expectedRevision, fresh)
        } ?: run {
            val activeMobile = requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
            loadMobilePlaylistEntries(activeMobile, expectedRevision, fresh)
        }
        requireRevision(expectedRevision)
        return unique.drop(offset.coerceAtLeast(0)).take(limit.coerceIn(1, PAGE_LIMIT)).map { entry ->
            QishuiParsing.playlist(entry).copy(nativeOwned = entry.isOwned, nativeLiked = entry.isLiked)
        }
    }

    suspend fun ownedPlaylists(): List<Playlist> {
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val rows = (account.credentials?.let { creds ->
            loadPlaylistEntries(creds, expectedRevision)
        } ?: run {
            val activeMobile = requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
            loadMobilePlaylistEntries(activeMobile, expectedRevision)
        }).filter { it.isOwned }
        requireRevision(expectedRevision)
        return rows.map { entry ->
            QishuiParsing.playlist(entry).copy(nativeOwned = true, nativeLiked = entry.isLiked)
        }
    }

    suspend fun playlistTracks(
        id: String, ownerId: String = "", offset: Int = 0, limit: Int = PAGE_SIZE,
    ): QishuiPlaylistPage {
        requireMediaId(id)
        val account = accountSnapshot()
        var expectedRevision = account.revision
        val cachedOwner = ownerId.ifBlank { synchronized(this) { playlistOwners[id].orEmpty() } }
        if (account.credentials == null) {
            val activeMobile = account.mobileCredentials
            if (activeMobile == null && account.hasStoredMobileCredentials) {
                invalidateMobileSession(QishuiMobileSession.EXPIRED_MESSAGE, expectedRevision)
                    ?.let { expectedRevision = it }
            }
            if (activeMobile != null) {
                val mobileResult = try {
                    mobileRepository.fetchPlaylistDetail(
                        cookie = activeMobile.cookie,
                        sessionRevision = expectedRevision,
                        playlistId = id,
                        offset = offset,
                        limit = limit,
                        fallbackOwnerId = cachedOwner,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: ApiException) {
                    if (failure.kind == ErrorKind.Unauthorized) {
                        handleMobileApiFailure(failure, expectedRevision)
                    }
                    log("[QishuiMobile] Playlist detail failed (${failure.kind}); falling back to guest car channel")
                    null
                }
                if (mobileResult != null) {
                    persistRotatedMobileCookie(mobileResult.updatedCookie, expectedRevision)
                    requireRevision(expectedRevision)
                    val detail = mobileResult.playlist?.let { entry ->
                        val resolvedOwner = entry.ownerId.ifBlank { cachedOwner }
                        val resolvedEntry = entry.copy(ownerId = resolvedOwner)
                        QishuiParsing.playlist(resolvedEntry, mobileResult.songs).copy(
                            nativeOwned = resolvedEntry.isOwnedByAccount(activeMobile.userId),
                            nativeLiked = entry.isLiked,
                        )
                    }
                    return QishuiPlaylistPage(detail, mobileResult.songs, mobileResult.total, mobileResult.hasMore)
                }
            }
        }
        val resolvedOwnerId = cachedOwner.ifBlank {
            account.credentials?.let { findPlaylistOwner(id, it) }.orEmpty()
        }
        synchronized(this) {
            if (revision != expectedRevision) throw ApiException(ErrorKind.AudioSourceChanged,
                userMessage = "汽水账号已切换，请重试")
            if (resolvedOwnerId.isNotBlank()) playlistOwners[id] = resolvedOwnerId
        }
        val key = "$id:$resolvedOwnerId"
        val mark = synchronized(this) { playlistCursor(key, expectedRevision) }
        var lineage = mark.positions
            .filter { it.key <= offset && it.key > 0 }
            .maxByOrNull { it.key }?.value ?: CursorLineage("0")
        var consumed = mark.positions.filter { it.key <= offset }.maxOfOrNull { it.key } ?: 0
        var cursor = lineage.cursor
        val seen = mutableSetOf<String>()
        // The current cursor has not been requested in this walk yet. Seed only its
        // ancestors so a resumed page can make the first request while still rejecting
        // a next cursor that points back into the retained lineage.
        var ancestor: CursorLineage? = lineage.previous
        while (ancestor != null) {
            seen += ancestor.cursor
            ancestor = ancestor.previous
        }
        val songs = mutableListOf<Song>()
        var collection: QishuiCatalogEntry? = mark.collection?.let { QishuiParsing.collection(it) }
        var hasMore = false
        for (page in 0 until MAX_CURSOR_PAGES) {
            if (songs.size >= limit) break
            // A cached lineage starts at a cursor whose ancestors are already in `seen`.
            // Allow that current cursor once, then reject only a repeated next cursor.
            seen += cursor
            val data = client.platform("/playlist/detail/", buildJsonObject {
                put("playlist_id", id)
                put("owner_id", resolvedOwnerId)
                put("count", PAGE_SIZE)
                put("cursor", cursor)
                put("type", JsonNull)
            }, account.credentials)
            if (cursor == "0" || collection == null) QishuiParsing.collection(data["playlist"])?.let {
                collection = it
                if (cursor == "0") synchronized(this) {
                    requireRevision(expectedRevision)
                    playlistCursors[key]?.takeIf { current -> current.positions === mark.positions }
                        ?.collection = QishuiParsing.obj(data["playlist"])
                }
            }
            val batch = data["media_entities"] as? JsonArray
                ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水歌单歌曲缺失")
            batch.forEach { rememberPlayerInfo(it, expectedRevision) }
            val start = (offset - consumed).coerceIn(0, batch.size)
            var end = start
            while (end < batch.size && songs.size < limit) {
                QishuiParsing.track(batch[end++])?.let(songs::add)
            }
            if (end < batch.size) {
                consumed += end
                hasMore = true
                break
            }
            consumed += batch.size
            val upstreamMore = data.bool("has_more") == true
            hasMore = consumed > offset + songs.size || upstreamMore
            val next = data.text("next_cursor")
            if (upstreamMore && (next.isBlank() || next in seen)) {
                throw ApiException(ErrorKind.Parse, userMessage = "汽水歌单游标没有前进")
            }
            if (upstreamMore && batch.isNotEmpty() && next.isNotBlank()) {
                val nextLineage = CursorLineage(next, lineage)
                synchronized(this) {
                    requireRevision(expectedRevision)
                    playlistCursors[key]?.takeIf { it.positions === mark.positions }?.positions?.put(consumed, nextLineage)
                }
                lineage = nextLineage
            }
            if (!upstreamMore || songs.size >= limit) break
            if (batch.isEmpty()) {
                throw ApiException(ErrorKind.Parse, userMessage = "汽水歌单游标没有前进")
            }
            cursor = next
        }
        requireRevision(expectedRevision)
        val currentUserId = account.credentials?.userId.orEmpty()
        val detail = collection?.let { entry ->
            val ownerId = entry.ownerId.ifBlank { resolvedOwnerId }
            val resolvedEntry = entry.copy(ownerId = ownerId)
            QishuiParsing.playlist(resolvedEntry, songs).copy(
                nativeOwned = resolvedEntry.isOwnedByAccount(currentUserId),
                nativeLiked = entry.isLiked,
            )
        }
        return QishuiPlaylistPage(detail, songs.distinctBy(Song::id), consumed, hasMore && consumed > offset)
    }

    suspend fun playlist(id: String, ownerId: String = "", limit: Int = PAGE_SIZE): Playlist =
        playlistTracks(id, ownerId, 0, limit).playlist ?: QishuiParsing.playlist(
            QishuiCatalogEntry(id = id, name = "汽水歌单"), emptyList())

    suspend fun allPlaylistTracks(id: String): List<Song> {
        val expectedRevision = revision
        val songs = linkedMapOf<Long, Song>()
        var offset = 0
        repeat(MAX_CURSOR_PAGES) {
            requireRevision(expectedRevision)
            val page = playlistTracks(id, offset = offset)
            requireRevision(expectedRevision)
            page.songs.forEach { songs.putIfAbsent(it.id, it) }
            if (!page.hasMore) return songs.values.toList()
            offset = page.total
        }
        throw ApiException(ErrorKind.Parse, userMessage = "汽水歌单分页超过上限")
    }

    private suspend fun loadLikedSongs(fresh: Boolean): List<Song> {
        if (!fresh) {
            synchronized(this) {
                likedCache.takeIf { credentials != null || mobileSession.activeCredentials() != null }
            }?.let { return it }
        }
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val creds = account.credentials
        if (creds == null) {
            val activeMobile = requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
            val entries = loadMobilePlaylistEntries(activeMobile, expectedRevision, fresh)
            val liked = entries.firstOrNull { it.isLiked }
                ?: throw ApiException(ErrorKind.Parse, userMessage = "未找到汽水“喜欢”歌单")
            val songs = mutableListOf<Song>()
            val seenIds = mutableSetOf<String>()
            var offset = 0
            var currentCookie = activeMobile.cookie
            for (page in 1..MAX_CURSOR_PAGES) {
                val batch = try {
                    mobileRepository.fetchPlaylistDetail(
                        cookie = currentCookie,
                        sessionRevision = expectedRevision,
                        playlistId = liked.id,
                        offset = offset,
                        limit = PAGE_LIMIT,
                        fallbackOwnerId = liked.ownerId,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: ApiException) {
                    handleMobileApiFailure(failure, expectedRevision)
                }
                currentCookie = batch.updatedCookie
                persistRotatedMobileCookie(batch.updatedCookie, expectedRevision)
                batch.songs.forEach { song ->
                    val tid = song.qishui?.id ?: return@forEach
                    if (seenIds.add(tid)) songs += song
                }
                if (!batch.hasMore || batch.songs.isEmpty()) break
                offset = batch.total
            }
            val ids = songs.map(Song::id).toSet()
            synchronized(this) {
                requireRevision(expectedRevision)
                likedCache = songs
                likedRemoteGeneration++
                mutableLiked.value = ids
                mutableKnownLikes.value = mutableKnownLikes.value + ids
            }
            return songs
        }
        val liked = findLikedPlaylist(creds)
            ?: throw ApiException(ErrorKind.Parse, userMessage = "未找到汽水“喜欢”歌单")
        val songs = mutableListOf<Song>()
        val seenIds = mutableSetOf<String>()
        var cursor = ""
        val seenCursors = mutableSetOf<String>()
        for (page in 1..MAX_CURSOR_PAGES) {
            if (!seenCursors.add(cursor)) throw ApiException(ErrorKind.Parse, userMessage = "汽水喜欢游标发生循环")
            val data = client.platform("/playlist/detail/", buildJsonObject {
                put("playlist_id", liked.first)
                put("owner_id", liked.second)
                put("count", PAGE_SIZE)
                put("cursor", cursor)
                put("type", 1)
            }, creds)
            val rows = (data["media_entities"] ?: data["media_list"]) as? JsonArray
                ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水喜欢歌曲缺失")
            rows.forEach { raw ->
                rememberPlayerInfo(raw, expectedRevision)
                val track = QishuiParsing.track(raw) ?: return@forEach
                val id = track.qishui?.id ?: return@forEach
                if (seenIds.add(id)) songs += track
            }
            if (data.bool("has_more") != true) break
            if (page == MAX_CURSOR_PAGES) throw ApiException(ErrorKind.Parse, userMessage = "汽水喜欢歌单分页超过上限")
            val next = data.text("next_cursor")
            if (next.isBlank() || next in seenCursors) throw ApiException(ErrorKind.Parse,
                userMessage = "汽水喜欢游标没有前进")
            cursor = next
        }
        val ids = songs.map(Song::id).toSet()
        synchronized(this) {
            requireRevision(expectedRevision)
            likedCache = songs
            likedRemoteGeneration++
            mutableLiked.value = ids
            mutableKnownLikes.value = mutableKnownLikes.value + ids
        }
        return songs
    }

    suspend fun likedSongs(fresh: Boolean = false): List<Song> {
        val generation = synchronized(this) { likedRemoteGeneration }
        return likedLock.withLock {
            // A refresh that completed while this caller was waiting already supplied fresh rows.
            val needsRefresh = fresh && synchronized(this) { likedRemoteGeneration == generation }
            loadLikedSongs(needsRefresh)
        }
    }

    suspend fun refreshLiked(song: Song): Boolean = likedLock.withLock {
        val account = accountSnapshot()
        if (account.credentials == null && mobileSession.activeCredentials() == null) return@withLock false
        val liked = loadLikedSongs(false).any { it.qishui?.id == song.qishui?.id }
        synchronized(this) {
            requireRevision(account.revision)
            mutableKnownLikes.value += song.id
            if (liked) mutableLiked.value += song.id else mutableLiked.value -= song.id
        }
        liked
    }

    suspend fun refreshLiked(songs: List<Song>) = likedLock.withLock {
        val account = accountSnapshot()
        if ((account.credentials == null && mobileSession.activeCredentials() == null) || songs.isEmpty()) return@withLock
        val liked = loadLikedSongs(false).mapNotNull { it.qishui?.id }.toSet()
        val wanted = songs.map(Song::id).toSet()
        synchronized(this) {
            requireRevision(account.revision)
            mutableKnownLikes.value += wanted
            mutableLiked.value = (mutableLiked.value - wanted) + songs.filter { it.qishui?.id in liked }.map(Song::id)
        }
    }

    @Volatile
    var captureAggregateMirror: () -> ((Song, Boolean) -> Unit)? = { null }

    suspend fun setLiked(song: Song, liked: Boolean): Boolean {
        val mirror = captureAggregateMirror()
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val creds = account.credentials
        if (creds != null) {
            return likedLock.withLock { setLikedLocked(song, liked, creds, expectedRevision, mirror) }
        }
        val activeMobile = requireActiveMobileOrNull(account)
            ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
        return likedLock.withLock { setMobileLikedLocked(song, liked, activeMobile, expectedRevision, mirror) }
    }

    private suspend fun setMobileLikedLocked(
        song: Song,
        liked: Boolean,
        activeMobile: QishuiMobileCredentials,
        expectedRevision: Long,
        mirror: ((Song, Boolean) -> Unit)?,
    ): Boolean {
        requireRevision(expectedRevision)
        val id = mediaId(song)
        val updatedCookie = try {
            mobileRepository.setTrackLiked(activeMobile.cookie, id, liked)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ApiException) {
            handleMobileApiFailure(failure, expectedRevision, writeOp = true)
        }
        persistRotatedMobileCookie(updatedCookie, expectedRevision)
        synchronized(this) {
            requireRevision(expectedRevision)
            likedCache = likedCache?.let { cache ->
                if (liked) {
                    if (cache.any { it.qishui?.id == id }) cache else listOf(song) + cache
                } else cache.filterNot { it.qishui?.id == id }
            }
            mutableKnownLikes.value += song.id
            if (liked) mutableLiked.value += song.id else mutableLiked.value -= song.id
            mutableLikedPlaylistRevision.value++
            mutablePlaylistRevision.value++
        }
        if (liked) resetLikedFeedScan()
        mobileRepository.clearPlaylistCursors(expectedRevision)
        mirror?.invoke(song, liked)
        return liked
    }

    private suspend fun setLikedLocked(
        song: Song,
        liked: Boolean,
        creds: QishuiCredentials,
        expectedRevision: Long,
        mirror: ((Song, Boolean) -> Unit)?,
    ): Boolean {
        requireRevision(expectedRevision)
        val id = mediaId(song)
        if (liked) {
            client.command("/media/collect/", buildJsonObject {
                putJsonArray("media") { add(buildJsonObject { put("id", id); put("type", "track") }) }
                put("scene", "")
                put("collect_action", 1)
            }, creds)
        } else {
            client.command("/media/cancel/collect/", buildJsonObject {
                putJsonArray("media") { add(buildJsonObject { put("id", id); put("type", "track") }) }
            }, creds)
        }
        synchronized(this) {
            requireRevision(expectedRevision)
            likedCache = likedCache?.let { cache ->
                if (liked) {
                    if (cache.any { it.qishui?.id == id }) cache else listOf(song) + cache
                } else cache.filterNot { it.qishui?.id == id }
            }
            mutableKnownLikes.value += song.id
            if (liked) mutableLiked.value += song.id else mutableLiked.value -= song.id
            mutableLikedPlaylistRevision.value++
            mutablePlaylistRevision.value++
        }
        if (liked) resetLikedFeedScan()
        mirror?.invoke(song, liked)
        return liked
    }

    suspend fun toggleLiked(song: Song, desiredLiked: Boolean? = null): Boolean {
        val mirror = captureAggregateMirror()
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val creds = account.credentials
        if (creds != null) {
            return likedLock.withLock {
                requireRevision(expectedRevision)
                val target = desiredLiked ?: !loadLikedSongs(false).any { it.qishui?.id == song.qishui?.id }
                setLikedLocked(song, target, creds, expectedRevision, mirror)
            }
        }
        val activeMobile = requireActiveMobileOrNull(account)
            ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
        return likedLock.withLock {
            requireRevision(expectedRevision)
            val target = desiredLiked ?: !loadLikedSongs(false).any { it.qishui?.id == song.qishui?.id }
            setMobileLikedLocked(song, target, activeMobile, expectedRevision, mirror)
        }
    }

    suspend fun setLikedBatch(
        songs: List<Song>,
        liked: Boolean,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
    ): Int {
        val targets = songs.filter(::accepts).distinctBy(::mediaId)
        if (targets.isEmpty()) return 0
        val mirror = captureAggregateMirror()
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val creds = account.credentials
        if (creds != null) {
            return likedLock.withLock {
                targets.forEachIndexed { index, song ->
                    currentCoroutineContext().ensureActive()
                    requireRevision(expectedRevision)
                    setLikedLocked(song, liked, creds, expectedRevision, mirror)
                    onProgress?.invoke(index + 1, targets.size)
                }
                targets.size
            }
        }
        requireActiveMobileOrNull(account)
            ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
        return likedLock.withLock {
            targets.forEachIndexed { index, song ->
                currentCoroutineContext().ensureActive()
                val latest = accountSnapshot()
                requireRevision(expectedRevision)
                val activeMobile = requireActiveMobileOrNull(latest)
                    ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
                setMobileLikedLocked(song, liked, activeMobile, expectedRevision, mirror)
                onProgress?.invoke(index + 1, targets.size)
            }
            targets.size
        }
    }

    suspend fun addToPlaylist(id: String, songs: List<Song>) = editPlaylist("append", id, songs)

    suspend fun removeFromPlaylist(id: String, songs: List<Song>) = editPlaylist("delete", id, songs)

    private suspend fun editPlaylist(operation: String, id: String, songs: List<Song>) {
        requireMediaId(id)
        if (songs.isEmpty()) return
        val ids = songs.map(::mediaId).distinct()
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val creds = account.credentials
        var currentMobileCookie = if (creds == null) {
            (requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")).cookie
        } else ""
        var anyCommitted = false
        try {
            ids.chunked(PLAYLIST_TRACK_CHUNK_SIZE).forEach { chunk ->
                currentCoroutineContext().ensureActive()
                requireRevision(expectedRevision)
                if (creds != null) {
                    client.command("/playlist/$operation/", buildJsonObject {
                        put("playlist_id", id)
                        putJsonArray("media") { chunk.forEach { trackId -> add(buildJsonObject {
                            put("id", trackId); put("type", "track")
                        }) } }
                    }, creds)
                } else {
                    val updatedCookie = try {
                        mobileRepository.editPlaylistMedia(currentMobileCookie, operation, id, chunk)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: ApiException) {
                        handleMobileApiFailure(failure, expectedRevision, writeOp = true)
                    }
                    currentMobileCookie = updatedCookie
                    persistRotatedMobileCookie(updatedCookie, expectedRevision)
                }
                anyCommitted = true
                requireRevision(expectedRevision)
            }
        } finally {
            synchronized(this) { if (revision == expectedRevision) playlistCursors.keys.removeAll { it.startsWith("$id:") } }
            mobileRepository.invalidatePlaylistCursor(id, expectedRevision)
            if (anyCommitted) {
                synchronized(this) {
                    if (revision == expectedRevision) {
                        playlistIndex.invalidate()
                        mutablePlaylistRevision.value++
                    }
                }
            }
        }
    }

    suspend fun artist(id: String, offset: Int = 0, limit: Int = PAGE_SIZE): QishuiArtistDetail {
        val expectedRevision = revision
        val profile = artistProfile(id)
        val songs = artistSongs(id, offset, limit)
        requireRevision(expectedRevision)
        return profile.copy(songCount = maxOf(profile.songCount, songs.total),
            songs = songs.songs, hasMoreSongs = songs.hasMore)
    }

    internal suspend fun artistProfile(id: String): QishuiArtistDetail {
        requireMediaId(id)
        val account = accountSnapshot()
        val data = client.platform("/artist/detail/", buildJsonObject { put("artist_id", id) }, account.credentials)
        requireRevision(account.revision)
        val info = QishuiParsing.obj(data["artist_info"])
        if (info.isEmpty()) throw ApiException(ErrorKind.NotFound, userMessage = "汽水没有返回该音乐人")
        val entry = QishuiParsing.collection(info, "artist", fallbackId = id)
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水音乐人资料缺失")
        return QishuiArtistDetail(id, entry.name, entry.cover, entry.subtitle, entry.count)
    }

    suspend fun artistSongs(id: String, offset: Int = 0, limit: Int = PAGE_SIZE): QishuiSongPage {
        requireMediaId(id)
        val expectedRevision = revision
        val start = offset.coerceAtLeast(0)
        val requested = limit.coerceIn(1, PAGE_LIMIT)
        val mark = synchronized(this) { artistCursor(id, expectedRevision) }
        val consumedAt = mark.positions.keys.filter { it <= start }.maxOrNull() ?: 0
        var lineage = mark.positions[consumedAt] ?: CursorLineage("0")
        var consumed = consumedAt
        var cursor = lineage.cursor
        val seenCursors = mutableSetOf<String>()
        var ancestor = lineage.previous
        while (ancestor != null) {
            seenCursors += ancestor.cursor
            ancestor = ancestor.previous
        }
        val collected = mutableListOf<Song>()
        val seenSongs = mutableSetOf<Long>()
        var upstreamMore = false
        var hasMore = false
        for (pageIndex in 0 until MAX_SEARCH_REQUESTS) {
            if (collected.size >= requested) break
            seenCursors += cursor
            val data = client.platform("/artist/tracks/", buildJsonObject {
                put("artist_id", id)
                put("count", 50)
                put("cursor", cursor)
            }, currentCredentials())
            val tracks = data["tracks"] as? JsonArray
                ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水音乐人歌曲缺失")
            tracks.forEach { rememberPlayerInfo(it, expectedRevision) }
            val normalized = QishuiParsing.tracks(tracks)
            val skip = (start - consumed).coerceAtLeast(0)
            normalized.asSequence().drop(skip).take(requested - collected.size)
                .filter { seenSongs.add(it.id) }.forEach { collected += it }
            consumed += normalized.size
            upstreamMore = data.bool("has_more") == true
            hasMore = consumed > start + collected.size || upstreamMore
            val next = data.text("next_cursor")
            if (upstreamMore && (next.isBlank() || next in seenCursors)) {
                throw ApiException(ErrorKind.Parse, userMessage = "汽水音乐人歌曲游标没有前进")
            }
            if (upstreamMore && normalized.isNotEmpty() && next.isNotBlank()) {
                val nextLineage = CursorLineage(next, lineage)
                synchronized(this) { mark.positions[consumed] = nextLineage }
                lineage = nextLineage
            }
            if (!upstreamMore || collected.size >= requested) break
            if (normalized.isEmpty()) {
                throw ApiException(ErrorKind.Parse, userMessage = "汽水音乐人歌曲游标没有前进")
            }
            cursor = next
        }
        requireRevision(expectedRevision)
        return QishuiSongPage(collected.distinctBy(Song::id), consumed, hasMore && collected.isNotEmpty())
    }

    suspend fun dislike(song: Song, disliked: Boolean = true) {
        val account = accountSnapshot()
        val expectedRevision = account.revision
        val creds = account.credentials
        val id = mediaId(song)
        if (creds != null) {
            client.command("/dislike/", buildJsonObject {
                put("item_id", id)
                putJsonArray("author_ids") {}
                put("dislike_item_type", "track")
                put("action_type", if (disliked) 0 else 1)
            }, creds)
        } else {
            val activeMobile = requireActiveMobileOrNull(account)
                ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
            val updatedCookie = try {
                mobileRepository.dislikeTrack(activeMobile.cookie, id, disliked)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                handleMobileApiFailure(failure, expectedRevision, writeOp = true)
            }
            persistRotatedMobileCookie(updatedCookie, expectedRevision)
        }
        requireRevision(expectedRevision)
    }

    private suspend fun findLikedPlaylist(creds: QishuiCredentials): Pair<String, String>? {
        var cursor = ""
        val seen = mutableSetOf<String>()
        repeat(20) {
            if (!seen.add(cursor)) throw ApiException(ErrorKind.Parse, userMessage = "汽水喜欢歌单游标发生循环")
            val data = client.account("/me/playlist/", buildJsonObject {
                put("count", PAGE_SIZE)
                put("cursor", cursor)
            }, creds)
            val rows = (data["playlists"] ?: data["playlist_list"]) as? JsonArray
                ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水账号歌单列表缺失")
            rows.forEach { raw ->
                val playlist = QishuiParsing.obj((raw as? JsonObject)?.get("playlist") ?: raw)
                val base = QishuiParsing.obj(playlist["base_info"]).takeIf { it.isNotEmpty() } ?: playlist
                if (base.int("type") == 1 && base.text("id").isNotBlank()) {
                    return base.text("id") to base.text("owner_id")
                }
            }
            if (data.bool("has_more") != true) return null
            val next = data.text("next_cursor")
            if (next.isBlank() || next in seen) throw ApiException(ErrorKind.Parse,
                userMessage = "汽水喜欢歌单游标没有前进")
            cursor = next
        }
        throw ApiException(ErrorKind.Parse, userMessage = "汽水喜欢歌单翻页过多")
    }

    private suspend fun findPlaylistOwner(id: String, creds: QishuiCredentials): String =
        findQishuiPlaylistOwner(id, MAX_CURSOR_PAGES) { path, cursor ->
            client.account(path, buildJsonObject {
                put("count", PAGE_SIZE)
                put("cursor", cursor)
                putJsonArray("item_types") { add(JsonPrimitive("playlist")) }
            }, creds)
        }

    private suspend fun trackRaw(id: String): JsonObject {
        requireMediaId(id)
        val expectedRevision = revision
        val body = buildJsonObject {
            putJsonArray("media_list") { add(buildJsonObject { put("id", id); put("type", "track") }) }
            putJsonObject("card_context") {}
        }
        val data = client.platform("/media/mget/", body, currentCredentials())
        val media = data["media_list"] as? JsonArray
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水歌曲详情缺失")
        val item = media.mapNotNull { it as? JsonObject }.firstOrNull { row ->
            row.text("media_id") == id ||
                QishuiParsing.obj(QishuiParsing.obj(row["track_entity"])["base_info"]).text("id") == id
        } ?: throw ApiException(ErrorKind.AudioUnavailable, userMessage = "汽水没有返回这首歌")
        requireRevision(expectedRevision)
        return item
    }

    private suspend fun ticket(access: JsonObject, guard: QishuiProtocol.Guard): QishuiCredentials {
        val accessCode = access.text("access_code")
        if (!accessCode.matches(QishuiProtocol.ACCOUNT_ID)) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水授权码缺失")
        }
        val url = client.openUrl("https://open-client.douyin.com/", "passport/open/get_access_ticket/", mapOf(
            "aid" to "1128", "client_key" to QishuiProtocol.CLIENT_KEY, "device_platform" to "android"))
        val response = client.form(url, mapOf(
            "access_code" to accessCode,
            "open_id" to access.text("open_id", "open_uid"),
        ), mapOf(
            "bd-ticket-guard-version" to "1",
            "bd-ticket-guard-client-csr" to guard.csr,
        ))
        val server = QishuiProtocol.readServerGuard(response.headers["bd-ticket-guard-server-data"])
        return QishuiCredentials(
            deviceId = deviceId, guardKey = guard.privateKey, ticket = server.ticket,
            guardCert = server.cert, guardTsSign = server.tsSign, accessCode = accessCode,
            openId = access.text("open_id", "open_uid"),
            expiresAt = QishuiProtocol.expiry(access.long("expires_time")),
            userId = "",
        )
    }

    private fun QishuiCredentials.withProfile(user: JsonObject, previous: QishuiCredentials = this) = copy(
        userId = user.text("id"),
        nickname = user.text("nickname").ifBlank { previous.nickname },
        avatar = QishuiParsing.accountAvatar(user).ifBlank { previous.avatar },
        membership = QishuiMembership.fromSignals(user.text("vip_stage"), user.bool("is_vip"))
            ?: previous.membership,
    )

    private suspend fun user(credentials: QishuiCredentials): JsonObject {
        val data = client.account("/me/info/", credentials = credentials)
        val current = QishuiParsing.obj(data["my_info"])
        if (!current.text("id").matches(QishuiProtocol.ACCOUNT_ID)) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水没有识别当前账号")
        }
        return current
    }

    private fun qrParams(): Map<String, String> {
        val appIdentity = MessageDigest.getInstance("MD5")
            .digest("com.luna.music.car".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return linkedMapOf(
            "aid" to "1128", "client_key" to QishuiProtocol.CLIENT_KEY,
            "scope" to "user_info,luna.openapi.platform.interaction,luna.openapi.platform.me_tab,luna.commerce.openapi_platform.vip_info",
            "state" to "", "next" to "", "jump_type" to "native",
            "optional_scope_check" to "", "optional_scope_uncheck" to "",
            "customize_params" to "{\"source\":\"pc_auth\",\"not_skip_confirm\":\"true\"}",
            "source_from" to "native", "device_platform" to "android",
            "app_identity" to appIdentity, "signature" to "cf9024ea72d9c71813238b13ea107a3d",
        )
    }

    private fun nestedData(root: JsonObject): JsonObject {
        val outer = root["data"] as? JsonObject ?: root
        return outer["data"] as? JsonObject ?: outer
    }

    private fun mediaId(song: Song): String {
        if (song.musicSource != MusicSource.QISHUI) throw ApiException(ErrorKind.AudioSourceChanged,
            userMessage = "歌曲不是汽水音源")
        val id = song.qishui?.id.orEmpty()
        requireMediaId(id)
        return id
    }

    internal fun rememberPlayerInfo(raw: JsonElement?, expectedRevision: Long) {
        val player = QishuiParsing.playerInfo(raw)
        if (player.isEmpty()) return
        val track = QishuiParsing.trackEntity(raw)
        val base = QishuiParsing.obj(track["base_info"])
        val id = base.text("id").ifBlank { track.text("id") }
        if (!id.matches(QishuiProtocol.MEDIA_ID)) return
        val now = System.currentTimeMillis()
        val variants = player.toMutableMap()
        val expires = listOf("full", "preview").mapNotNull { variant ->
            val data = QishuiParsing.obj(player[variant])
            val info = QishuiParsing.obj(data["video_model_info"])
            if (info.isEmpty()) return@mapNotNull null
            val until = grantExpiryMs(info.long("expire_at"), now)
            variants[variant] = JsonObject(data + ("video_model_info" to
                JsonObject(info + ("expire_at" to JsonPrimitive(until)))))
            until
        }
        val usableUntil = expires.maxOrNull() ?: return
        synchronized(this) {
            if (revision == expectedRevision) {
                playerInfoCache[id] = CachedPlayerInfo(JsonObject(variants), expectedRevision, usableUntil)
            }
        }
    }

    private fun grantExpiryMs(value: Long?, now: Long): Long = when {
        value == null || value <= 0L -> now + 300_000L
        value >= 1_000_000_000_000L -> value
        value >= 1_000_000_000L -> value * 1000
        else -> now + value * 1000
    }

    internal fun cachedPlayerInfo(id: String, expectedRevision: Long): JsonObject = synchronized(this) {
        if (revision != expectedRevision) return@synchronized null
        val entry = playerInfoCache[id]
        if (entry == null || entry.sessionRevision != expectedRevision ||
            entry.usableUntilMs <= System.currentTimeMillis()) {
            playerInfoCache.remove(id)
            null
        } else entry.value
    } ?: JsonObject(emptyMap())

    private fun requireMediaId(id: String) {
        if (!id.matches(QishuiProtocol.MEDIA_ID)) throw ApiException(ErrorKind.Parse,
            userMessage = "汽水歌曲编号无效")
    }

    private fun requireRevision(expected: Long) {
        if (revision != expected) throw ApiException(ErrorKind.AudioSourceChanged,
            userMessage = "汽水账号已切换，请重试")
    }

    internal fun rememberPlaylistOwners(entries: List<QishuiCatalogEntry>, expectedRevision: Long) = synchronized(this) {
        requireRevision(expectedRevision)
        entries.forEach { playlistOwners[it.id] = it.ownerId }
    }

    private fun playlistCursor(key: String, expectedRevision: Long): PlaylistCursor {
        if (revision != expectedRevision) throw ApiException(ErrorKind.AudioSourceChanged,
            userMessage = "汽水账号已切换，请重试")
        var entry = playlistCursors[key]
        if (entry != null && System.currentTimeMillis() - entry.touchedAt > PLAYLIST_CURSOR_TTL_MS) {
            playlistCursors.remove(key); entry = null
        }
        entry?.let { playlistCursors.remove(key); entry = it.copy(touchedAt = System.currentTimeMillis()) }
        entry = entry ?: PlaylistCursor(System.currentTimeMillis())
        playlistCursors[key] = entry
        while (playlistCursors.size > MAX_PLAYLIST_CURSORS) playlistCursors.remove(playlistCursors.keys.first())
        return entry
    }

    private fun artistCursor(key: String, expectedRevision: Long): ArtistCursor {
        if (revision != expectedRevision) throw ApiException(ErrorKind.AudioSourceChanged,
            userMessage = "汽水账号已切换，请重试")
        var entry = artistCursors[key]
        if (entry != null && System.currentTimeMillis() - entry.touchedAt > PLAYLIST_CURSOR_TTL_MS) {
            artistCursors.remove(key); entry = null
        }
        entry?.let { artistCursors.remove(key); entry = it.copy(touchedAt = System.currentTimeMillis()) }
        entry = entry ?: ArtistCursor(System.currentTimeMillis())
        artistCursors[key] = entry
        while (artistCursors.size > MAX_PLAYLIST_CURSORS) artistCursors.remove(artistCursors.keys.first())
        return entry
    }

    private fun validateMediaUrl(raw: String): String? {
        val url = runCatching { raw.toHttpUrl() }.getOrNull() ?: return null
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != 443) return null
        if (TRUSTED_MEDIA_HOSTS.none { url.host == it || url.host.endsWith(".$it") }) return null
        return url.toString()
    }

    private fun audioEncrypted(item: JsonObject): Boolean {
        val encrypt = QishuiParsing.obj(item["encrypt_info"])
        return encrypt["encrypt"].qishuiTruthy() || encrypt["spade_a"].qishuiTruthy() ||
            item["PlayAuth"].qishuiTruthy() || item["Encrypt"].qishuiTruthy()
    }

    private fun kotlinx.serialization.json.JsonElement?.qishuiTruthy(): Boolean {
        val value = (this as? JsonPrimitive)?.contentOrNull ?: return false
        return value.isNotBlank() && !value.equals("false", true) && value != "0" && value != "null"
    }

    private fun normalizeAudioQuality(raw: String): String = raw.lowercase(Locale.ROOT).let { value ->
        when (value) {
            "standard", "medium", "regular", "good" -> AudioQuality.STANDARD.value
            "high", "higher", "higherer", "highest", "excellent" -> AudioQuality.EXHIGH.value
            "lossless" -> AudioQuality.LOSSLESS.value
            "spatial", "immersive" -> AudioQuality.SKY.value
            "hires", "hi_res", "original" -> AudioQuality.HIRES.value
            else -> AudioQuality.STANDARD.value
        }
    }

    private fun audioRank(value: String): Int = when (value) {
        AudioQuality.HIRES.value -> 4
        AudioQuality.SKY.value -> 3
        AudioQuality.LOSSLESS.value -> 2
        AudioQuality.EXHIGH.value, "high", "higher", "higherer", "highest", "excellent" -> 1
        else -> 0
    }

    private fun persistedRoot(): JsonObject? =
        runCatching { tokenStore.read()?.let { Json.parseToJsonElement(it) as? JsonObject } }.getOrNull()

    private fun restoredCredentials(root: JsonObject?): QishuiCredentials? {
        if (root == null) return null
        val user = QishuiParsing.obj(root["account"])
        val accessCode = user.text("accessCode")
        val ticket = user.text("ticket")
        if (accessCode.isBlank() || ticket.isBlank() || user.text("guardKey").isBlank() ||
            user.text("guardCert").isBlank() || user.text("guardTsSign").isBlank() ||
            !user.text("userId").matches(QishuiProtocol.ACCOUNT_ID)) return null
        return QishuiCredentials(
            deviceId = deviceId, guardKey = user.text("guardKey"), ticket = ticket,
            guardCert = user.text("guardCert"), guardTsSign = user.text("guardTsSign"),
            accessCode = accessCode, openId = user.text("openId"),
            expiresAt = canonicalExpiry(user.long("expiresAt")),
            userId = user.text("userId"), nickname = user.text("nickname"), avatar = user.text("avatar"),
            membership = QishuiMembership.entries.firstOrNull { it.name == user.text("membership") }
                ?: QishuiMembership.fromSignals("", user.bool("isVip")) ?: QishuiMembership.NONE,
        )
    }

    private fun canonicalExpiry(value: Long?): Long {
        val expiry = value ?: return 0L
        return when {
            expiry >= 1_000_000_000_000L -> expiry
            expiry >= 1_000_000_000L -> expiry * 1000
            expiry > 0L -> System.currentTimeMillis() + expiry * 1000
            else -> 0L
        }
    }

    private fun save() = synchronized(persistLock) {
        val (carCreds, mobileCreds) = synchronized(this@QishuiMusicRepository) {
            credentials to mobileSession.credentials()
        }
        val root = buildJsonObject {
            put("deviceId", deviceId)
            carCreds?.let { value ->
                putJsonObject("account") {
                    put("accessCode", value.accessCode); put("openId", value.openId)
                    put("ticket", value.ticket); put("guardKey", value.guardKey)
                    put("guardCert", value.guardCert); put("guardTsSign", value.guardTsSign)
                    put("expiresAt", value.expiresAt); put("userId", value.userId)
                    put("nickname", value.nickname); put("avatar", value.avatar)
                    put("membership", value.membership.name)
                    put("isVip", value.membership != QishuiMembership.NONE)
                }
            }
            QishuiMobileSession.run { writeMobileCredentials(mobileCreds) }
        }
        runCatching { tokenStore.write(root.toString()) }.onFailure { log("[Qishui] Session persistence failed") }
    }

    private fun publish(authorizationError: String? = null) = synchronized(this) {
        val current = credentials
        val mobile = mobileSession.snapshot()
        mutableState.value = QishuiAccountState(
            loggedIn = current != null, nickname = current?.nickname.orEmpty(), avatar = current?.avatar.orEmpty(),
            userId = current?.userId.orEmpty(), membership = current?.membership ?: QishuiMembership.NONE,
            revision = revision,
            authorizationError = authorizationError,
            mobileLoggedIn = mobile.loggedIn,
            mobileUserId = mobile.userId,
            mobileNickname = mobile.nickname,
            mobileAvatar = mobile.avatar,
            mobileMembership = mobile.membership,
            mobileMaxQuality = mobile.maxQuality,
            mobileExpiresAt = mobile.expiresAt,
            mobileAuthorizationError = mobile.authorizationError,
        )
    }

    private fun store(next: QishuiCredentials) {
        synchronized(this) {
            credentials = next
            revision++
            homeSnapshot = QishuiHomeSnapshot()
            likedCache = null
            playlistCursors.clear()
            artistCursors.clear()
            playlistOwners.clear()
            playerInfoCache.clear()
            feedQueues.clear()
            activeFeedKeys.clear()
            mutableLiked.value = emptySet()
            mutableKnownLikes.value = emptySet()
            mutablePlaylistRevision.value++
        }
        playlistIndex.invalidate()
        mobileRepository.clearCache()
        cencKeys.clear()
        save()
        publish()
    }

    private suspend fun tryUpgradeMobileSourceFromLikedFeed(
        song: Song,
        trackId: String,
        expectedRevision: Long,
        quality: AudioQuality,
        refresh: Boolean,
    ): AudioSource? {
        val knownNotLiked = synchronized(this) {
            val car = credentials
            val mobile = mobileSession.activeCredentials()
            val likesMatchMobileAccount = mobile != null && (car == null || car.userId == mobile.userId)
            likesMatchMobileAccount && song.id in mutableKnownLikes.value && song.id !in mutableLiked.value
        }
        if (knownNotLiked) return null
        return likedFeedLock.withLock {
            requireRevision(expectedRevision)
            mobileRepository.resolveCachedAudioSource(
                song = song,
                quality = quality,
                expectedRevision = expectedRevision,
                cencKeys = cencKeys,
                validateMediaUrl = ::validateMediaUrl,
                preferBackup = refresh,
            )?.takeUnless { it.preview }?.let { return@withLock it }

            val now = clockMs()
            if (!refresh &&
                likedFeedScannedRevision == expectedRevision &&
                now - likedFeedScannedAtMs in 0 until LIKED_FEED_SCAN_COOLDOWN_MS
            ) {
                return@withLock null
            }

            val currentMobile = synchronized(this) {
                if (revision != expectedRevision) null else mobileSession.activeCredentials()
            } ?: return@withLock null

            val result = try {
                mobileRepository.fetchLikedTrackMedia(
                    cookie = currentMobile.cookie,
                    sessionRevision = expectedRevision,
                    targetTrackId = trackId,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiException) {
                requireRevision(expectedRevision)
                log("[QishuiMobile] Liked feed upgrade skipped (${error.kind})")
                likedFeedScannedRevision = expectedRevision
                likedFeedScannedAtMs = clockMs()
                return@withLock null
            } catch (_: IOException) {
                requireRevision(expectedRevision)
                log("[QishuiMobile] Liked feed upgrade network error")
                return@withLock null
            }

            persistRotatedMobileCookie(result.updatedCookie, expectedRevision)
            requireRevision(expectedRevision)
            if (!result.serverRecognizedAccount) {
                log("[QishuiMobile] Liked feed did not recognize account; keeping fallback source")
                likedFeedScannedRevision = expectedRevision
                likedFeedScannedAtMs = clockMs()
                return@withLock null
            }

            val resolved = result.media?.takeUnless { it.preview }?.let { media ->
                mobileRepository.resolveAudioSource(
                    song = song,
                    media = media,
                    quality = quality,
                    cencKeys = cencKeys,
                    validateMediaUrl = ::validateMediaUrl,
                    preferBackup = refresh,
                )
            }
            if (resolved == null) {
                likedFeedScannedRevision = expectedRevision
                likedFeedScannedAtMs = clockMs()
            }
            resolved
        }
    }

    private fun clearSession() {
        synchronized(this) {
            credentials = null
            revision++
            resetLikedFeedScan()
            homeSnapshot = QishuiHomeSnapshot()
            likedCache = null
            playlistCursors.clear()
            artistCursors.clear()
            playlistOwners.clear()
            playerInfoCache.clear()
            feedQueues.clear()
            activeFeedKeys.clear()
            pending.clear()
            mutableLiked.value = emptySet()
            mutableKnownLikes.value = emptySet()
            mutablePlaylistRevision.value++
        }
        playlistIndex.invalidate()
        mobileRepository.clearCache()
        cencKeys.clear()
        save()
        publish()
    }

    companion object {
        private const val PAGE_SIZE = 100
        private const val PAGE_LIMIT = 100
        internal const val PLAYLIST_TRACK_CHUNK_SIZE = 100
        private const val MAX_SEARCH_REQUESTS = 10
        private const val MAX_CURSOR_PAGES = 500
        private const val MAX_PLAYLIST_CURSORS = 32
        private const val PLAYLIST_CURSOR_TTL_MS = 5 * 60 * 1000L
        private const val LIKED_FEED_SCAN_COOLDOWN_MS = 2 * 60 * 1000L
        private const val SOCIAL_TTL_MS = 5 * 60 * 1000L
        private val TRUSTED_MEDIA_HOSTS = listOf(
            "365yg.com", "douyinvod.com", "douyinscdn.com", "bytefcdn.com", "bytecdn.cn", "byteicdn.com",
            "douyinpic.com", "luna.douyinpic.com", "ibytedtos.com", "pstatp.com", "snssdk.com",
            "bytedance.com", "bytetos.com", "volcvideo.com",
            "volccdn.com", "volces.com", "volcengineapi.com", "douyin.com", "qishui.com", "zijieapi.com", "zjcdn.com",
        )
    }
}
