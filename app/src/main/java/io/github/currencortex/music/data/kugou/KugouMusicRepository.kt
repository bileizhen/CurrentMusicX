package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.kugou.KugouParsing.array
import io.github.currencortex.music.data.kugou.KugouParsing.long
import io.github.currencortex.music.data.kugou.KugouParsing.obj
import io.github.currencortex.music.data.kugou.KugouParsing.text
import io.github.currencortex.music.data.library.Album
import io.github.currencortex.music.data.library.ArtistBiography
import io.github.currencortex.music.data.library.ArtistProfile
import io.github.currencortex.music.data.library.CatalogEntry
import io.github.currencortex.music.data.library.Daily
import io.github.currencortex.music.data.library.MvDto
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.roaming.RoamingCatalog
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.UUID

/** One resolvable file of a song: its hash, the `quality` the tracker expects and the app-level quality label. */
internal data class KugouVariant(val hash: String, val quality: String, val level: String)

/** Best-first ladder limited by what the user asked for; lower tiers stay as fallbacks. */
internal fun kugouVariants(ref: KugouTrackRef, requested: AudioQuality): List<KugouVariant> {
    val viperMaster = KugouVariant(ref.viperMasterHash, "viper_tape", AudioQuality.KUGOU_VIPER_MASTER.value)
    val viperClear = KugouVariant(ref.viperClearHash, "viper_clear", AudioQuality.KUGOU_VIPER_CLEAR.value)
    val viperAtmos = KugouVariant(ref.viperAtmosHash, "viper_atmos", AudioQuality.KUGOU_VIPER_ATMOS.value)
    val dolby = KugouVariant(ref.dolbyHash, "dolby2_448k", AudioQuality.DOLBY.value)
    val superVar = KugouVariant(ref.superHash, "super", AudioQuality.HIRES.value)
    val res = KugouVariant(ref.resHash, "high", AudioQuality.HIRES.value)
    val flac = KugouVariant(ref.sqHash, "flac", AudioQuality.LOSSLESS.value)
    val hq = KugouVariant(ref.hqHash, "320", AudioQuality.EXHIGH.value)
    val std = KugouVariant(ref.hash, "128", AudioQuality.STANDARD.value)
    val candidates = when (requested) {
        AudioQuality.STANDARD -> listOf(std)
        AudioQuality.HIGHER, AudioQuality.EXHIGH -> listOf(hq, std)
        AudioQuality.LOSSLESS -> listOf(flac, hq, std)
        AudioQuality.HIRES -> listOf(superVar, res, flac, hq, std)
        AudioQuality.DOLBY -> listOf(dolby, superVar, res, flac, hq, std)
        AudioQuality.KUGOU_VIPER_ATMOS -> listOf(viperAtmos, dolby, superVar, res, flac, hq, std)
        AudioQuality.KUGOU_VIPER_CLEAR -> listOf(viperClear, superVar, res, flac, hq, std)
        AudioQuality.KUGOU_VIPER_MASTER -> listOf(viperMaster, viperClear, superVar, res, flac, hq, std)
        AudioQuality.AUTO -> listOf(viperClear, dolby, superVar, res, flac, hq, std)
        else -> listOf(superVar, res, flac, hq, std)
    }
    return candidates.filter { it.hash.isNotBlank() }.distinctBy { it.hash to it.quality }
}

/** A song that carries every tier, so [kugouVariants] yields the complete ladder of a quality. */
private val EVERY_KUGOU_TIER = KugouTrackRef(
    hash = "00000000000000000000000000000001", hqHash = "00000000000000000000000000000002",
    sqHash = "00000000000000000000000000000003", resHash = "00000000000000000000000000000004",
    superHash = "00000000000000000000000000000005", dolbyHash = "00000000000000000000000000000006",
    viperMasterHash = "00000000000000000000000000000007", viperClearHash = "00000000000000000000000000000008",
    viperAtmosHash = "00000000000000000000000000000009",
)

/**
 * Every tier a request for [quality] may end up serving, best first. The first entry is what one
 * tracker request names; the tracker answers with any entry at or below it.
 */
internal fun kugouLadder(quality: AudioQuality): List<KugouVariant> = kugouVariants(EVERY_KUGOU_TIER, quality)

/** App-level quality of a tracker tier name; null for a tier this client does not model. */
internal fun kugouLevel(quality: String): String? = when (quality.lowercase()) {
    "128" -> AudioQuality.STANDARD.value
    "320" -> AudioQuality.EXHIGH.value
    "flac" -> AudioQuality.LOSSLESS.value
    "high", "super" -> AudioQuality.HIRES.value
    "dolby", "dolby2_448k", "dolby2_1500k" -> AudioQuality.DOLBY.value
    "viper_tape" -> AudioQuality.KUGOU_VIPER_MASTER.value
    "viper_clear", "viper_clear2" -> AudioQuality.KUGOU_VIPER_CLEAR.value
    "viper_atmos" -> AudioQuality.KUGOU_VIPER_ATMOS.value
    else -> null
}

internal fun kugouMvPlaybackCandidates(detail: KugouMvDetail, cap: Int): List<Pair<Int, String>> {
    // A direct hash may itself be the highest known rendition. Deduplicate before applying the cap.
    val tiers = detail.qualityHashes.entries.sortedByDescending { it.key }
        .filter { it.key > 0 && it.value.isNotBlank() }
        .distinctBy { it.value.trim().lowercase() }
    if (tiers.isEmpty()) return listOfNotNull(detail.hash.takeIf(String::isNotBlank)?.let { cap to it })
    return tiers.filter { it.key <= cap }.map { it.key to it.value }
}

/**
 * KuGou direct client built from the 20.9.2 Android protocol (docs/KUGOU_PROTOCOL_ANALYSIS.md). Catalog,
 * search, rankings, comments, MV, lyrics and free-tier playback work anonymously; QR login adds the account's
 * rights, VIP info, cloud playlists and "我喜欢" sync.
 */
class KugouMusicRepository(
    private val tokenStore: TokenStore? = null,
    private val client: KugouClient = KugouClient(),
    private val newMid: () -> String = { KugouProtocol.md5(UUID.randomUUID().toString()) },
    private val gatewayBase: String = KugouProtocol.GATEWAY,
    private val mobileBase: String = KugouProtocol.MOBILE,
    private val kmrCdnBase: String = KugouProtocol.KMR_CDN,
    private val openApiCdnBase: String = KugouProtocol.OPENAPI_CDN,
    private val openApiBase: String = KugouProtocol.OPENAPI_HTTP,
) {
    private val mutableState = MutableStateFlow(KugouAccountState())
    val state: StateFlow<KugouAccountState> = mutableState
    private val mutableLiked = MutableStateFlow<Set<Long>>(emptySet())
    val likedState: StateFlow<Set<Long>> = mutableLiked.asStateFlow()
    private val mutableKnownLikes = MutableStateFlow<Set<Long>>(emptySet())
    val knownLikeState: StateFlow<Set<Long>> = mutableKnownLikes.asStateFlow()
    private val mutablePlaylistRevision = MutableStateFlow(0L)
    val playlistRevision: StateFlow<Long> = mutablePlaylistRevision.asStateFlow()

    private val likedLock = Mutex()
    private var device = KugouDevice(newMid())
    private var credentials: KugouCredentials? = null
    private var vipSyncedRevision: Long = -1L
    /** The cached `vipType` could not be refreshed this revision, so membership is unknown. */
    private var vipStatusUnverified = false
    private var homeSnapshot = KugouHomeSnapshot()
    private var likedCache: List<Song>? = null
    private val likedFileIds = mutableMapOf<Long, Int>()
    private val playlistGlobalIds = mutableMapOf<Int, String>()
    /** Source `global_collection_id` (`list_create_gid`) of a collected playlist copy. */
    private val playlistOriginGids = mutableMapOf<Int, String>()
    /** Collected copies whose own song list is empty; their tracks come from the source playlist. */
    private val originTracksLists = mutableSetOf<Int>()
    private val playlistVersions = mutableMapOf<Int, Int>()
    private val userPlaylistMeta = mutableMapOf<Int, Playlist>()
    private val collectedKeyToListId = mutableMapOf<String, Int>()
    private val listIdToCollectedKeys = mutableMapOf<Int, MutableSet<String>>()
    private val specialCollectMeta = mutableMapOf<String, SpecialCollectMeta>()
    private var playlistsSynced = false
    private val detailCache = mutableMapOf<String, Pair<Song, Set<AudioQuality>>>()
    private val mvDetailCache = mutableMapOf<String, KugouMvDetail>()
    private val artistCache = mutableMapOf<String, KugouArtistDetail>()
    private var personalFmMarkList = ""
    private var personalFmCurMark = ""
    private var personalFmLastHash = ""
    private var personalFmLastSongId = 0L
    private var personalFmLastPoolId = 0
    private var personalFmInitialized = false

    init {
        runCatching {
            val root = tokenStore?.read()?.let { Json.parseToJsonElement(it).jsonObject }
            root?.text("mid")?.takeIf { it.length == 32 }?.let { device = KugouDevice(it, root.text("dfid").ifBlank { "-" }) }
            val userId = root?.long("userId") ?: 0
            val token = root?.text("token").orEmpty()
            val savedAppId = root?.text("appId").orEmpty()
            if (userId > 0 && token.isNotBlank()) {
                if (savedAppId == KugouProtocol.APP_ID) {
                    credentials = KugouCredentials(
                        userId = userId,
                        token = token,
                        nickname = root?.text("nickname").orEmpty(),
                        avatar = root?.text("avatar").orEmpty(),
                        vipType = root?.long("vipType")?.toInt() ?: 0,
                        appId = savedAppId,
                    )
                } else {
                    client.logEvent("KuGou cleared legacy QR session (appId=${savedAppId.ifBlank { "1001" }}); re-login required for appId=${KugouProtocol.APP_ID}")
                }
            }
        }
        publish()
        persist()
    }

    /** Changes whenever the device or account does, so queued audio requests never cross accounts. */
    val audioIdentity: String get() = synchronized(this) {
        "kugou:" + KugouProtocol.md5("${device.mid}:${credentials?.userId ?: 0}:${credentials?.token.orEmpty()}").take(16)
    }
    fun session(): RequestSession = RequestSession("kugou://account", null, state.value.revision)
    fun accepts(song: Song) = song.musicSource == MusicSource.KUGOU && song.kugou != null
    fun cachedHome(): KugouHomeSnapshot = synchronized(this) { homeSnapshot }
    fun cacheHome(snapshot: KugouHomeSnapshot) = synchronized(this) { homeSnapshot = snapshot }

    private data class AccountSession(
        val device: KugouDevice,
        val creds: KugouCredentials,
        val identity: String,
        val revision: Long,
    )

    private fun snapshot() = synchronized(this) { device to credentials }
    private fun requireCredentials(): Pair<KugouDevice, KugouCredentials> {
        val (dev, creds) = snapshot()
        if (creds == null) throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录酷狗音乐账号")
        return dev to creds
    }

    private fun requireAccountSession(): AccountSession = synchronized(this) {
        val creds = credentials ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录酷狗音乐账号")
        AccountSession(device, creds, audioIdentity, state.value.revision)
    }

    private fun isSameAccountSessionLocked(expected: AccountSession): Boolean =
        credentials != null && audioIdentity == expected.identity && state.value.revision == expected.revision

    private fun isSameAccountSession(expected: AccountSession): Boolean =
        synchronized(this) { isSameAccountSessionLocked(expected) }

    private fun ensureAccountSessionLocked(expected: AccountSession) {
        if (!isSameAccountSessionLocked(expected)) {
            throw ApiException(ErrorKind.AudioSourceChanged, userMessage = "酷狗账号已切换，已中止批量操作")
        }
    }

    private fun ensureAccountSession(expected: AccountSession) {
        if (!isSameAccountSession(expected)) {
            throw ApiException(ErrorKind.AudioSourceChanged, userMessage = "酷狗账号已切换，已中止批量操作")
        }
    }

    private suspend fun gateway(
        path: String, params: Map<String, String> = emptyMap(), router: String? = null,
        check: Boolean = true, headers: Map<String, String> = emptyMap(), clientTimeSeconds: Long? = null,
        priority: Boolean = false,
        pinnedSession: Pair<KugouDevice, KugouCredentials>? = null,
    ): JsonObject {
        val (dev, creds) = pinnedSession ?: snapshot()
        return client.call(gatewayBase, path, params, dev, creds, router, check = check,
            headers = headers, clientTimeSeconds = clientTimeSeconds, priority = priority)
    }

    private suspend fun gatewayPostJson(
        path: String, body: JsonObject, params: Map<String, String> = emptyMap(), router: String? = null,
        check: Boolean = true, headers: Map<String, String> = emptyMap(), clientTimeSeconds: Long? = null,
        includeAuth: Boolean = true, maxSignatureBodyBytes: Int = Int.MAX_VALUE, priority: Boolean = false,
        pinnedSession: Pair<KugouDevice, KugouCredentials>? = null,
    ): JsonObject {
        val (dev, creds) = pinnedSession ?: snapshot()
        return client.postJson(gatewayBase, path, body.toString(), params, dev, creds, router,
            check = check, headers = headers, clientTimeSeconds = clientTimeSeconds,
            includeAuth = includeAuth, maxSignatureBodyBytes = maxSignatureBodyBytes, priority = priority)
    }

    private suspend fun signedAt(
        base: String,
        path: String,
        params: Map<String, String>,
        check: Boolean = true,
        headers: Map<String, String> = emptyMap(),
        clientTimeSeconds: Long? = null,
        includeAuth: Boolean = true,
    ): JsonObject {
        val (dev, creds) = snapshot()
        return client.call(base, path, params, dev, creds, check = check, headers = headers,
            clientTimeSeconds = clientTimeSeconds, includeAuth = includeAuth)
    }

    private suspend fun signedPostAt(
        base: String,
        path: String,
        body: JsonObject,
        params: Map<String, String> = emptyMap(),
        check: Boolean = true,
        headers: Map<String, String> = emptyMap(),
        clientTimeSeconds: Long? = null,
    ): JsonObject {
        val (dev, creds) = snapshot()
        return client.postJson(base, path, body.toString(), params, dev, creds, check = check,
            headers = headers, clientTimeSeconds = clientTimeSeconds)
    }

    private suspend fun mobile(path: String, params: Map<String, String>): JsonObject =
        client.call(mobileBase, path, params)

    internal suspend fun signedGatewayGet(
        path: String,
        params: Map<String, String> = emptyMap(),
        check: Boolean = false,
    ): JsonObject = gateway(path, params, check = check)

    internal suspend fun signedMobileGet(
        path: String,
        params: Map<String, String> = emptyMap(),
        check: Boolean = false,
    ): JsonObject = signedAt(mobileBase, path, params, check = check)

    internal suspend fun signedTrackerGet(
        path: String,
        params: Map<String, String> = emptyMap(),
        check: Boolean = false,
    ): JsonObject = signedAt("https://bsstrackercdngz.kugou.com/", path, params, check = check)

    // ---- account ----

    private fun clearAccountCaches() {
        synchronized(this) {
            homeSnapshot = KugouHomeSnapshot()
            likedCache = null
            likedFileIds.clear()
            playlistGlobalIds.clear()
            playlistOriginGids.clear()
            originTracksLists.clear()
            playlistVersions.clear()
            userPlaylistMeta.clear()
            collectedKeyToListId.clear()
            listIdToCollectedKeys.clear()
            specialCollectMeta.clear()
            playlistsSynced = false
            detailCache.clear()
            mvDetailCache.clear()
            artistCache.clear()
            personalFmMarkList = ""
            personalFmCurMark = ""
            personalFmLastHash = ""
            personalFmLastSongId = 0L
            personalFmLastPoolId = 0
            personalFmInitialized = false
        }
        mutableLiked.value = emptySet()
        mutableKnownLikes.value = emptySet()
        mutablePlaylistRevision.value++
    }

    private fun publish() {
        val creds = synchronized(this) { credentials }
        mutableState.value = KugouAccountState(creds != null, creds?.nickname.orEmpty(), creds?.avatar.orEmpty(),
            creds?.userId ?: 0, mutableState.value.revision + 1)
    }

    private fun persist() {
        val (dev, creds) = snapshot()
        tokenStore?.write(buildJsonObject {
            put("mid", dev.mid); put("dfid", dev.dfid)
            creds?.let {
                put("userId", it.userId); put("token", it.token)
                put("nickname", it.nickname); put("avatar", it.avatar)
                put("vipType", it.vipType); put("appId", it.appId)
            }
        }.toString())
    }

    private fun saveCredentials(creds: KugouCredentials) {
        synchronized(this) {
            credentials = creds
            vipSyncedRevision = -1L
            vipStatusUnverified = false
        }
        clearAccountCaches()
        persist()
        publish()
    }

    /** Native Android QR login (`KGQRCodeApi`): uses `appid=1005`, `plat=1`, Android `SIGN_KEY`. */
    suspend fun startQrLogin(): KugouQrSession {
        val (dev, _) = snapshot()
        val root = client.call(
            base = KugouProtocol.LOGIN,
            path = "v2/qrcode",
            params = mapOf("type" to "1", "plat" to "1"),
            device = dev,
            key = KugouProtocol.SIGN_KEY,
            appId = KugouProtocol.APP_ID,
            includeAuth = false,
        )
        val key = root.obj("data").text("qrcode").ifBlank { throw ApiException(ErrorKind.Parse) }
        return KugouQrSession(key, KugouProtocol.qrContent(key))
    }

    suspend fun pollQrLogin(key: String): KugouQrResult {
        val (dev, _) = snapshot()
        val data = client.call(
            base = KugouProtocol.LOGIN,
            path = "v2/get_userinfo_qrcode",
            params = mapOf("plat" to "1", "qrcode" to key),
            device = dev,
            key = KugouProtocol.SIGN_KEY,
            appId = KugouProtocol.APP_ID,
            includeAuth = false,
        ).obj("data")
        return when (data.text("status")) {
            "0" -> KugouQrResult(KugouQrStatus.EXPIRED)
            "2" -> KugouQrResult(KugouQrStatus.SCANNED)
            "4" -> {
                val userId = data.long("userid")
                val token = data.text("token")
                if (userId <= 0 || token.isBlank()) throw ApiException(ErrorKind.Parse)
                val creds = KugouCredentials(
                    userId = userId,
                    token = token,
                    nickname = data.text("nickname"),
                    avatar = data.text("pic").replace("http://", "https://"),
                    vipType = data.long("vip_type", "m_type").toInt(),
                    appId = KugouProtocol.APP_ID,
                )
                currentCoroutineContext().ensureActive()
                saveCredentials(creds)
                KugouQrResult(KugouQrStatus.CONFIRMED, creds)
            }
            else -> KugouQrResult(KugouQrStatus.WAITING)
        }
    }

    /** Sends an SMS login verification code via `SendMobileCodeProtocolV7` (`/v8/send_mobile_code`). */
    suspend fun sendSmsCode(mobile: String, countryCode: String = ""): Int {
        val cleanMobile = mobile.trim().filter { it.isDigit() }
        if (cleanMobile.length < 5) throw ApiException(ErrorKind.Server, userMessage = "请输入有效的手机号")
        val cleanCountry = countryCode.trim().filter { it.isDigit() }.takeIf { it.isNotBlank() && it != "86" }.orEmpty()
        val (dev, _) = snapshot()
        val tsSec = client.nowSeconds()
        val aesKey = KugouProtocol.generateLoginAesKey()
        val pkJson = buildJsonObject {
            put("clienttime_ms", tsSec)
            put("key", aesKey)
        }.toString()
        val innerJson = buildJsonObject {
            put("mobile", cleanMobile)
            if (cleanCountry.isNotBlank()) put("country_code", cleanCountry)
        }.toString()
        val body = buildJsonObject {
            put("plat", "1")
            put("businessid", KugouProtocol.SMS_LOGIN_BUSINESS_ID)
            put("clienttime_ms", tsSec)
            put("pk", KugouProtocol.rsaEncryptLogin(pkJson))
            put("mobile", KugouProtocol.maskMobile(cleanMobile))
            put("params", KugouProtocol.aesEncryptLogin(innerJson, aesKey))
        }.toString()
        val root = client.postJson(
            base = gatewayBase,
            path = "v8/send_mobile_code",
            body = body,
            device = dev,
            router = KugouProtocol.LOGIN_ROUTER,
            check = false,
            headers = mapOf("SUPPORT-CALM" to "1"),
            clientTimeSeconds = tsSec,
            includeAuth = false,
        )
        if (root.long("status") == 1L) {
            return root.obj("data").long("count").toInt()
        }
        val errCode = root.long("error_code", "err_code", "errcode").toInt()
        val message = root.text("data", "msg", "error", "errmsg", "info")
            .ifBlank { "发送验证码失败（错误码 $errCode）" }
        throw ApiException(ErrorKind.Server, errCode, message)
    }

    /** Logs in with a phone number and SMS verification code via `UserLogin` (`/v7/login_by_verifycode`). */
    suspend fun loginBySmsCode(
        mobile: String, code: String, countryCode: String = "", selectedUserId: Long? = null,
    ): KugouLoginOutcome {
        val cleanMobile = mobile.trim().filter { it.isDigit() }
        val cleanCode = code.trim()
        if (cleanMobile.length < 5) throw ApiException(ErrorKind.Server, userMessage = "请输入有效的手机号")
        if (cleanCode.isBlank()) throw ApiException(ErrorKind.Server, userMessage = "请输入短信验证码")
        val cleanCountry = countryCode.trim().filter { it.isDigit() }.takeIf { it.isNotBlank() && it != "86" }.orEmpty()
        val (dev, _) = snapshot()
        val nowMs = client.nowMillis()
        val tsSec = nowMs / 1000
        val aesKey = KugouProtocol.generateLoginAesKey()
        val pkJson = buildJsonObject {
            put("clienttime_ms", nowMs)
            put("key", aesKey)
        }.toString()
        val innerJson = buildJsonObject {
            put("mobile", cleanMobile)
            put("code", cleanCode)
            if (cleanCountry.isNotBlank()) put("country_code", cleanCountry)
        }.toString()
        val body = buildJsonObject {
            put("t1", 0)
            put("t2", 0)
            put("clienttime_ms", nowMs)
            put("dfid", dev.dfid.ifBlank { "-" })
            put("plat", 1)
            put("pk", KugouProtocol.rsaEncryptLogin(pkJson))
            put("mobile", KugouProtocol.maskMobile(cleanMobile))
            selectedUserId?.takeIf { it > 0 }?.let { put("userid", it.toString()) }
            put("support_multi", 1)
            put("key", KugouProtocol.loginKey(nowMs))
            put("params", KugouProtocol.aesEncryptLogin(innerJson, aesKey))
            put("need_toneinfo", 1)
        }.toString()
        val root = client.postJson(
            base = gatewayBase,
            path = "v7/login_by_verifycode",
            body = body,
            device = dev,
            router = KugouProtocol.LOGIN_ROUTER,
            check = false,
            headers = mapOf("SUPPORT-CALM" to "1"),
            clientTimeSeconds = tsSec,
            includeAuth = false,
        )
        return parseLoginResponse(root, aesKey)
    }

    /** Logs in with a KuGou account/phone and password via `UserLogin` (`/v9/login_by_pwd`). */
    suspend fun loginByPassword(account: String, password: String): KugouLoginOutcome {
        val cleanAccount = account.trim()
        if (cleanAccount.isBlank()) throw ApiException(ErrorKind.Server, userMessage = "请输入手机号或酷狗账号")
        if (password.isEmpty()) throw ApiException(ErrorKind.Server, userMessage = "请输入密码")
        val (dev, _) = snapshot()
        val nowMs = client.nowMillis()
        val tsSec = nowMs / 1000
        val aesKey = KugouProtocol.generateLoginAesKey()
        val isMobile = KugouProtocol.isChinaMobile(cleanAccount)
        val pkJson = buildJsonObject {
            put("clienttime_ms", nowMs)
            put("key", aesKey)
        }.toString()
        val innerJson = buildJsonObject {
            put("clienttime_ms", nowMs)
            put("pwd", password)
            if (isMobile) put("username", cleanAccount)
        }.toString()
        val body = buildJsonObject {
            put("t1", 0)
            put("t2", 0)
            put("clienttime_ms", nowMs)
            put("dfid", dev.dfid.ifBlank { "-" })
            put("plat", 1)
            put("pk", KugouProtocol.rsaEncryptLogin(pkJson))
            put("username", if (isMobile) KugouProtocol.maskMobile(cleanAccount) else cleanAccount)
            put("support_third", "3")
            put("support_multi", 1)
            put("support_verify", 1)
            put("key", KugouProtocol.loginKey(nowMs))
            put("params", KugouProtocol.aesEncryptLogin(innerJson, aesKey))
            put("need_toneinfo", 1)
        }.toString()
        val root = client.postJson(
            base = gatewayBase,
            path = "v9/login_by_pwd",
            body = body,
            device = dev,
            router = KugouProtocol.LOGIN_ROUTER,
            check = false,
            headers = mapOf("SUPPORT-CALM" to "1"),
            clientTimeSeconds = tsSec,
            includeAuth = false,
        )
        return parseLoginResponse(root, aesKey)
    }

    /** Verifies and saves a user-provided KuGou `userid` + `token` pair. */
    suspend fun loginByToken(userId: Long, token: String): KugouCredentials {
        val cleanToken = token.trim()
        if (userId <= 0 || cleanToken.isBlank()) throw ApiException(ErrorKind.Server, userMessage = "请输入有效的酷狗 UID 和 Token")
        val (dev, _) = snapshot()
        val candidate = KugouCredentials(userId = userId, token = cleanToken)
        // Verify credential validity against cloudlist before persisting.
        val verifyBody = buildJsonObject {
            put("userid", userId)
            put("token", cleanToken)
            put("total_ver", 0)
            put("type", 1)
            put("page", 1)
            put("pagesize", 1)
        }
        client.postJson(
            base = gatewayBase,
            path = "cloudlist.service/v8/get_all_list",
            body = verifyBody.toString(),
            params = mapOf("plat" to "0"),
            device = dev,
            credentials = candidate,
            headers = mapOf("KG-TID" to KugouProtocol.CLOUDLIST_TID),
        )
        val vipRoot = runCatching {
            client.call(
                gatewayBase, "vipos/v1/vip_info/detail/query", mapOf(
                    "clientappid" to KugouProtocol.APP_ID,
                    "clienttoken" to cleanToken,
                    "kugouid" to userId.toString(),
                    "infotype" to "1",
                    "level_flag" to "1",
                    "tone_flag" to "1",
                    "tone_packet" to "1",
                    "nameplate_flag" to "1",
                    "fancy_flag" to "1",
                ), dev, candidate, check = false,
                headers = mapOf("KG-TID" to KugouProtocol.VIP_INFO_TID),
            )
        }.getOrNull()
        val vipData = vipRoot.obj("data")
        val creds = candidate.copy(
            nickname = vipData.text("nickname", "username"),
            avatar = vipData.text("pic", "user_pic").replace("http://", "https://"),
            vipType = vipData.long("vip_type", "m_type").toInt(),
            appId = KugouProtocol.APP_ID,
        )
        saveCredentials(creds)
        return creds
    }

    private fun parseLoginResponse(root: JsonObject, aesKey: String): KugouLoginOutcome {
        if (root.long("status") == 1L) {
            val dataObj = when (val raw = root["data"]) {
                is JsonObject -> raw
                is JsonPrimitive -> runCatching {
                    raw.contentOrNull?.takeIf(String::isNotBlank)?.let { Json.parseToJsonElement(it) as? JsonObject }
                }.getOrNull()
                else -> null
            } ?: throw ApiException(ErrorKind.Parse)

            val tList = dataObj.array("t_list").mapNotNull { entry ->
                val item = entry as? JsonObject ?: return@mapNotNull null
                val uid = item.long("userid")
                if (uid <= 0) null
                else KugouMultiAccountOption(
                    userId = uid,
                    nickname = item.text("nickname", "username").ifBlank { "酷狗用户 $uid" },
                    avatar = item.text("pic").replace("http://", "https://"),
                )
            }
            val userId = dataObj.long("userid")
            val secuParams = dataObj.text("secu_params")
            val token = if (secuParams.isNotBlank()) {
                val decrypted = runCatching { KugouProtocol.aesDecryptLogin(secuParams, aesKey) }.getOrNull()
                    ?: throw ApiException(ErrorKind.Parse, userMessage = "登录凭据解密失败")
                val secuObj = runCatching { Json.parseToJsonElement(decrypted) as? JsonObject }.getOrNull()
                secuObj.text("token")
            } else {
                dataObj.text("token")
            }
            if (userId > 0 && token.isNotBlank()) {
                val creds = KugouCredentials(
                    userId = userId,
                    token = token,
                    nickname = dataObj.text("nickname", "username"),
                    avatar = dataObj.text("pic").replace("http://", "https://"),
                    vipType = dataObj.long("vip_type", "m_type").toInt(),
                    appId = KugouProtocol.APP_ID,
                )
                saveCredentials(creds)
                return KugouLoginOutcome.Success(creds)
            }
            if (tList.isNotEmpty()) return KugouLoginOutcome.MultiAccount(tList)
            throw ApiException(ErrorKind.Parse)
        }
        val errCode = root.long("error_code", "err_code", "errcode").toInt()
        val rawMsg = root.text("data", "error", "msg", "errmsg", "info")
        val message = when (errCode) {
            20028 -> "酷狗要求安全验证，请改用手机验证码或酷狗 App 扫码登录"
            else -> rawMsg.ifBlank { "登录失败（错误码 $errCode）" }
        }
        throw ApiException(ErrorKind.Server, errCode, message)
    }

    suspend fun logout() {
        synchronized(this) { credentials = null }
        clearAccountCaches()
        persist(); publish()
    }

    /** @param priority playback is waiting on the answer; see [KugouClient.call]. */
    suspend fun vipInfo(priority: Boolean = false): KugouVipInfo {
        val (_, creds) = requireCredentials()
        val data = gateway("vipos/v1/vip_info/detail/query", mapOf(
            "clientappid" to KugouProtocol.APP_ID,
            "clienttoken" to creds.token,
            "kugouid" to creds.userId.toString(),
            "infotype" to "1",
            "level_flag" to "1",
            "tone_flag" to "1",
            "tone_packet" to "1",
            "nameplate_flag" to "1",
            "fancy_flag" to "1",
        ), headers = mapOf("KG-TID" to KugouProtocol.VIP_INFO_TID), priority = priority).obj("data")
        val busiVips = data.array("busi_vip").mapNotNull { it as? JsonObject }
        val activeBusi = busiVips.filter { it.long("is_vip") == 1L }
        val hasSvipBusi = activeBusi.any {
            it.text("product_type").equals("svip", ignoreCase = true) ||
                it.text("busi_type").equals("svip", ignoreCase = true) ||
                it.long("vip_type") == 6L
        }
        val isVip = data.long("is_vip") == 1L || data.long("m_is_vip") == 1L || activeBusi.isNotEmpty()
        val rawVipType = data.long("vip_type", "m_type").toInt()
        // An end time can outlive its membership: only one still ahead says anything about the current status.
        val now = client.nowMillis()
        val effectiveVipType = when {
            hasSvipBusi || rawVipType == 6 ||
                listOf("su_vip_y_endtime", "su_vip_end_time").any { KugouParsing.isAhead(data.text(it), now) } -> 6
            rawVipType > 0 -> rawVipType
            isVip -> 1
            else -> 0
        }
        val endTimes = (listOf("su_vip_end_time", "vip_end_time", "m_end_time").map { data.text(it) } +
            activeBusi.map { it.text("vip_end_time", "end_time") }).filter(String::isNotBlank)
        val expire = endTimes.firstOrNull { KugouParsing.isAhead(it, now) } ?: endTimes.firstOrNull().orEmpty()
        val label = when {
            effectiveVipType == 6 -> "超级 VIP"
            isVip -> "酷狗 VIP"
            else -> "普通用户"
        }
        val changed = synchronized(this) {
            vipSyncedRevision = mutableState.value.revision
            vipStatusUnverified = false
            val cur = credentials
            if (cur != null && cur.userId == creds.userId && cur.vipType != effectiveVipType) {
                credentials = cur.copy(vipType = effectiveVipType)
                true
            } else false
        }
        if (changed) persist()
        return KugouVipInfo(isVip = isVip, vipType = effectiveVipType, label = label, expireTime = expire)
    }

    // ---- search ----

    suspend fun search(query: String, offset: Int = 0, type: String = "song"): KugouSearchPage {
        val page = (offset / PAGE_SIZE + 1).toString()
        val keyword = query.trim().take(60)
        if (type == "song") {
            val data = gateway("complexsearch/v3/search/song", mapOf("keyword" to keyword, "page" to page, "pagesize" to PAGE_SIZE.toString(),
                "bitrate" to "0", "isfuzzy" to "0", "inputtype" to "0", "platform" to "AndroidFilter", "iscorrection" to "1",
                "privilege_filter" to "0", "filter" to "10")).obj("data")
            val total = data.long("total").toInt()
            return KugouSearchPage(songs = KugouParsing.songs(data.array("lists")), total = total, hasMore = offset + PAGE_SIZE < total)
        }
        val route = when (type) { "playlist" -> "special"; "album" -> "album"; "artist" -> "author"; else -> throw ApiException(ErrorKind.NotFound) }
        val data = signedAt(KugouProtocol.COMPLEX_SEARCH, "v1/search/$route", mapOf("keyword" to keyword, "page" to page,
            "pagesize" to PAGE_SIZE.toString(), "platform" to "AndroidFilter")).obj("data")
        val entries = data.array("lists").mapNotNull { (it as? JsonObject)?.let { item ->
            when (route) { "special" -> KugouParsing.playlist(item); "album" -> KugouParsing.album(item); else -> KugouParsing.artist(item) }
        } }
        val total = data.long("total").toInt()
        return KugouSearchPage(entries = entries, total = total, hasMore = offset + PAGE_SIZE < total)
    }

    suspend fun suggestions(query: String): List<String> {
        val root = client.call(KugouProtocol.SEARCH_TIP, "getSearchTip", mapOf("MusicTipCount" to "8", "MVTipCount" to "0",
            "albumcount" to "0", "keyword" to query.trim().take(60)))
        return root.array("data").flatMap { (it as? JsonObject).array("RecordDatas") }
            .mapNotNull { (it as? JsonObject)?.text("HintInfo")?.takeIf(String::isNotBlank) }.distinct()
    }

    suspend fun hotSearch(): List<String> = mobile("api/v3/search/hot", mapOf("plat" to "0", "count" to "20", "format" to "json"))
        .obj("data").array("info").mapNotNull { (it as? JsonObject)?.text("keyword")?.takeIf(String::isNotBlank) }.distinct()

    // ---- song detail, qualities, playback, lyrics, MV ----

    suspend fun recentlyPlayed(limit: Int = 100): List<Song> {
        val expectedIdentity = audioIdentity
        val (dev, creds) = requireCredentials()
        val maxSongs = limit.coerceIn(1, 100)
        val rows = mutableListOf<JsonObject>()
        val cursors = mutableSetOf<String>()
        var cursor = ""
        while (cursors.size < 5 && cursors.add(cursor)) {
            val body = buildJsonObject {
                put("token", creds.token)
                put("userid", creds.userId)
                put("source_classify", "app")
                put("to_subdivide_sr", 1)
                if (cursor.isNotBlank()) put("bp", cursor)
            }
            val root = client.postJson(gatewayBase, "playhistory/v1/get_songs", body.toString(),
                device = dev, credentials = creds, includeAuth = false)
            if (audioIdentity != expectedIdentity) throw ApiException(ErrorKind.AudioSourceChanged)
            val data = root.obj("data") ?: root
            val page = data["songs"] as? JsonArray
                ?: throw ApiException(ErrorKind.Parse, userMessage = "酷狗最近播放列表缺失")
            rows += page.mapNotNull { it as? JsonObject }
            cursor = data.text("bp")
            if (rows.size >= maxSongs || cursor.isBlank() || data.text("has_more") in setOf("0", "false")) break
        }
        val history = rows.sortedByDescending { row ->
            val timestamp = row.long("ot", "last_play_time")
            if (timestamp in 1 until 10_000_000_000L) timestamp * 1000 else timestamp
        }.mapNotNull(::historyEntry)
            .distinctBy(Song::id)
            .take(maxSongs)
        val kmrItemByKey = mutableMapOf<String, JsonObject>()
        val missing = history.filter { it.name.isBlank() }
        missing.chunked(30).forEach { batch ->
            val refs = batch.mapNotNull { song ->
                val ref = song.kugou ?: return@mapNotNull null
                kmrLookupKey(ref)?.let { key -> Triple(key, song, ref) }
            }
            if (refs.isEmpty()) return@forEach
            val slots = try {
                kmrTrackSlots(refs.map { it.third }, dev, creds, client.nowSeconds())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (audioIdentity != expectedIdentity) throw ApiException(ErrorKind.AudioSourceChanged)
                emptyList()
            }
            if (audioIdentity != expectedIdentity) throw ApiException(ErrorKind.AudioSourceChanged)
            val byAlbumAudioId = refs.filter { it.third.albumAudioId > 0 }.associateBy { it.third.albumAudioId }
            val bySongId = refs.filter { it.second.id > 0 }.associateBy { it.second.id }
            val byHash = refs.filter { it.third.hash.isNotBlank() }.associateBy { it.third.hash.uppercase() }
            val matchedKeys = mutableSetOf<String>()
            val matchedSlots = mutableSetOf<Int>()
            slots.forEachIndexed { index, item ->
                if (item == null) return@forEachIndexed
                val target = item.long("album_audio_id").takeIf { it > 0 }?.let { byAlbumAudioId[it] ?: bySongId[it] }
                    ?: item.long("mixsongid", "mxid", "MixSongID").takeIf { it > 0 }?.let { byAlbumAudioId[it] ?: bySongId[it] }
                    ?: kmrItemHashes(item).firstNotNullOfOrNull { byHash[it] }
                if (target != null) {
                    kmrItemByKey[target.first] = item
                    matchedKeys += target.first
                    matchedSlots += index
                }
            }
            if (slots.size == refs.size) {
                slots.forEachIndexed { index, item ->
                    if (item == null || index in matchedSlots) return@forEachIndexed
                    val target = refs[index]
                    if (target.first !in matchedKeys) {
                        kmrItemByKey[target.first] = item
                        matchedKeys += target.first
                    }
                }
            }
        }
        if (audioIdentity != expectedIdentity) throw ApiException(ErrorKind.AudioSourceChanged)
        return history.map { song ->
            val item = kmrLookupKey(song.kugou)?.let { kmrItemByKey[it] }
            val hydrated = if (item != null) KugouParsing.kmrSongDetail(song, item).first else song
            if (hydrated.name.isNotBlank()) hydrated
            else hydrated.copy(
                name = "未知歌曲",
                artists = hydrated.artists.ifBlank { "酷狗音乐" },
            )
        }.distinctBy(Song::id)
    }

    private fun historyEntry(row: JsonObject): Song? {
        val mxid = row.long("mxid", "mixsongid")
        val explicitAlbumAudioId = row.long("album_audio_id")
        val albumAudioId = explicitAlbumAudioId.takeIf { it > 0 } ?: mxid
        val hash = row.text("FileHash", "hash", "hash_128", "origin_hash")
            .ifBlank { row.obj("audio_info").text("hash_128", "hash", "origin_hash") }
            .uppercase()
            .takeIf { it.matches(KUGOU_HASH) }.orEmpty()
        val normalized = if (mxid > 0 && "MixSongID" !in row && "mixsongid" !in row) {
            JsonObject(row + ("MixSongID" to JsonPrimitive(mxid)))
        } else row
        KugouParsing.song(normalized)?.let { parsed ->
            return if (explicitAlbumAudioId > 0 && parsed.kugou != null && parsed.kugou.albumAudioId != explicitAlbumAudioId) {
                parsed.copy(kugou = parsed.kugou.copy(albumAudioId = explicitAlbumAudioId))
            } else parsed
        }
        val songId = mxid.takeIf { it > 0 }
            ?: albumAudioId.takeIf { it > 0 }
            ?: hash.takeIf(String::isNotBlank)?.take(15)?.toLong(16)
            ?: return null
        val fallbackName = row.text("OriSongName", "songname", "ori_audio_name", "audio_name", "SongName", "name").trim()
        val fallbackArtists = row.text("SingerName", "author_name", "singername").trim()
        return Song(
            id = songId,
            name = fallbackName,
            artists = fallbackArtists,
            musicSource = MusicSource.KUGOU,
            externalIds = SongExternalIds(kugouId = hash.takeIf(String::isNotBlank)),
            kugou = KugouTrackRef(hash = hash, albumAudioId = albumAudioId),
        )
    }

    private fun kmrLookupKey(ref: KugouTrackRef?): String? = when {
        ref == null -> null
        ref.albumAudioId > 0 -> "id:${ref.albumAudioId}"
        ref.hash.isNotBlank() -> "hash:${ref.hash.uppercase()}"
        else -> null
    }

    private fun kmrItemHashes(item: JsonObject): Sequence<String> {
        val audioInfo = item.obj("audio_info")
        return sequenceOf(
            audioInfo.text("hash_128"),
            audioInfo.text("hash"),
            audioInfo.text("hash_320"),
            audioInfo.text("hash_flac"),
            audioInfo.text("hash_high"),
            item.text("hash"),
            item.text("hash_128"),
        ).map(String::uppercase).filter { it.matches(KUGOU_HASH) }
    }

    private suspend fun kmrTrackSlots(
        refs: List<KugouTrackRef>,
        device: KugouDevice,
        credentials: KugouCredentials?,
        time: Long,
        priority: Boolean = false,
    ): List<JsonObject?> {
        val body = buildJsonObject {
            put("appid", KugouProtocol.APP_ID)
            put("clientver", KugouProtocol.CLIENT_VERSION)
            put("mid", device.mid)
            put("clienttime", time)
            put("key", "")
            put("dfid", device.dfid.ifBlank { "-" })
            put("area_code", "1")
            put("show_privilege", "1")
            put("is_publish", "1")
            put("show_album_info", "1")
            put("data", buildJsonArray {
                refs.forEach { ref ->
                    add(buildJsonObject {
                        if (ref.albumAudioId > 0) put("album_audio_id", ref.albumAudioId.toString())
                        else put("hash", ref.hash.lowercase())
                    })
                }
            })
        }
        val root = client.postJson(gatewayBase, "v3/album_audio/audio", body.toString(),
            device = device, credentials = credentials, router = "kmr.service.kugou.com",
            clientTimeSeconds = time, priority = priority)
        return root.array("data").map { row ->
            when (row) {
                is JsonArray -> row.firstOrNull() as? JsonObject
                is JsonObject -> row
                else -> null
            }
        }
    }

    private suspend fun kmrTrackRows(
        refs: List<KugouTrackRef>,
        device: KugouDevice,
        credentials: KugouCredentials?,
        time: Long,
        priority: Boolean = false,
    ): List<JsonObject> = kmrTrackSlots(refs, device, credentials, time, priority).filterNotNull()

    /** @param priority playback is waiting on this lookup; see [KugouClient.call]. */
    private suspend fun fetchKmrDetail(
        song: Song, priority: Boolean = false, requireMetadata: Boolean = false,
    ): Pair<Song, Set<AudioQuality>> {
        val ref = song.kugou ?: return song to emptySet()
        val cacheKey = ref.albumAudioId.takeIf { it > 0 }?.toString() ?: ref.hash
        synchronized(this) { detailCache[cacheKey] }
            ?.takeIf { !requireMetadata || it.first.name.isNotBlank() }?.let { return it }
        if (ref.albumAudioId <= 0 && ref.hash.isBlank()) return song to emptySet()
        val (dev, creds) = snapshot()
        val ts = client.nowSeconds()
        suspend fun loadMetadata(): Song {
            val item = kmrTrackRows(listOf(ref), dev, creds, ts, priority).firstOrNull()
            return if (item != null) KugouParsing.kmrSongDetail(song, item).first else song
        }
        // A lookup that failed still answers with what the row carries, but only a finished one may be
        // cached: a dropped request must not hide the song's tiers for the rest of the session.
        var complete = true
        val kmrSong = if (requireMetadata) {
            loadMetadata().takeIf { it.name.isNotBlank() } ?: throw ApiException(ErrorKind.NotFound)
        } else try {
            loadMetadata()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            complete = false
            song
        }

        val kmrRef = kmrSong.kugou ?: ref
        val result = if (kmrRef.hash.isNotBlank() || kmrRef.albumAudioId > 0) {
            try {
                val privBody = buildJsonObject {
                    put("appid", KugouProtocol.APP_ID.toInt())
                    put("area_code", "1")
                    put("behavior", "play")
                    put("clientver", KugouProtocol.CLIENT_VERSION.toInt())
                    put("need_hash_offset", 1)
                    put("relate", 1)
                    put("qualities", buildJsonArray {
                        PRIVILEGE_QUALITIES.forEach { add(JsonPrimitive(it)) }
                    })
                    put("resource", buildJsonArray {
                        add(buildJsonObject {
                            put("album_audio_id", kmrRef.albumAudioId)
                            put("album_id", kmrRef.albumId.ifBlank { "0" })
                            put("hash", kmrRef.hash.lowercase())
                            put("id", 0)
                            put("name", listOf(kmrSong.artists, kmrSong.name).filter(String::isNotBlank).joinToString(" - "))
                            put("type", "audio")
                        })
                    })
                    put("token", creds?.token.orEmpty())
                    put("userid", creds?.userId ?: 0L)
                    put("vip", if ((creds?.vipType ?: 0) > 0) 1 else 0)
                }
                val privRoot = gatewayPostJson(
                    "v2/get_res_privilege/lite",
                    privBody,
                    router = KugouProtocol.MEDIASTORE_ROUTER,
                    check = false,
                    priority = priority,
                )
                KugouParsing.applyPrivilege(kmrSong, privRoot.array("data"))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                complete = false
                kmrSong to KugouParsing.availableQualities(kmrRef)
            }
        } else {
            kmrSong to KugouParsing.availableQualities(kmrRef)
        }

        if (complete) synchronized(this) {
            if (detailCache.size > 128) detailCache.clear()
            detailCache[cacheKey] = result
        }
        return result
    }

    private fun defaultQualities(ref: KugouTrackRef): Set<AudioQuality> = KugouParsing.availableQualities(ref)

    suspend fun detail(song: Song): Song = runCatching { fetchKmrDetail(song).first }.getOrDefault(song)

    suspend fun detailById(albumAudioId: Long, requireMetadata: Boolean = false): Song {
        val placeholder = Song(
            id = albumAudioId, name = "", musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "", albumAudioId = albumAudioId),
        )
        return fetchKmrDetail(placeholder, requireMetadata = requireMetadata).first
    }

    internal suspend fun detailByHash(hash: String): Song {
        val normalized = hash.uppercase()
        require(normalized.matches(KUGOU_HASH))
        val placeholder = Song(
            id = normalized.take(15).toLong(16), name = "", musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = normalized),
        )
        return fetchKmrDetail(placeholder, requireMetadata = true).first
    }

    suspend fun qualities(song: Song): Set<AudioQuality> {
        val ref = song.kugou ?: return emptySet()
        return runCatching { fetchKmrDetail(song).second }.getOrDefault(defaultQualities(ref))
    }

    /**
     * Resolves playback in one tracker round trip. Asked for the top tier of [quality] with
     * `quality_demotion=1`, `v5/url` answers for the whole ladder at once, the way the official
     * client's `PlayServerDegrade` works: it grants that tier, or serves the best one the account
     * may play and names it in `quality_demotion`, or refuses the song. The file is chosen by
     * `album_audio_id` and `quality`, so the per-tier hashes a list row happens to carry are not
     * needed and no detail lookup precedes the request.
     */
    suspend fun source(song: Song, quality: AudioQuality): AudioSource {
        var ref = song.kugou ?: throw ApiException(ErrorKind.NotFound)
        if (ref.albumAudioId <= 0 && ref.hash.isBlank()) throw ApiException(ErrorKind.NotFound)
        syncVip()
        var expectedDurationMs = song.durationMs
        // Without an id the tracker can only serve the hash it is given, which is the base tier.
        if (ref.albumAudioId <= 0) runCatching { fetchKmrDetail(song, priority = true).first }.getOrDefault(song).let { detailed ->
            expectedDurationMs = detailed.durationMs
            detailed.kugou?.let { ref = it }
        }
        val ladder = kugouLadder(quality)
        // Tiers the row, or the detail lookup, actually has a hash for, best first.
        val available = kugouVariants(ref, quality)
        // With an id the tracker picks the file by id and tier on its own, so any hash of that song
        // will do. Without one it serves the file the hash names: the hash has to match the tier.
        fun hashFor(tier: KugouVariant): String =
            if (ref.albumAudioId > 0) available.firstOrNull()?.hash ?: ref.hash else tier.hash
        var refusal: ApiException? = null
        // Null means the tracker refused the song for this account; anything else is rethrown.
        suspend fun ask(tier: KugouVariant, demotion: Boolean): Located? = try {
            locate(ref, tier, hashFor(tier), quality, expectedDurationMs, demotion)
        } catch (e: ApiException) {
            if (e.kind != ErrorKind.AudioUnavailable) throw e
            refusal = e
            null
        }
        // A row without an id whose detail lookup failed can only be asked for a tier it has a hash for.
        var asked = if (ref.albumAudioId > 0) ladder.first() else available.firstOrNull() ?: ladder.first()
        var located = ask(asked, demotion = true)
        if (located == null) {
            // One answer refused the whole ladder. `super` is the exception: the tracker refuses it
            // outright when a song has no such file instead of demoting, so the rung below it has
            // to be asked before anything is concluded.
            val below = ladder.getOrNull(1)?.takeIf { asked.quality == REFUSED_WITHOUT_DEMOTION }
            if (below != null) {
                asked = below
                located = ask(asked, demotion = true)
            }
            if (located == null) {
                // Only a tracker that ignores the flag could still grant a lower tier: ask for the
                // base tier once instead of walking every rung. A row without any hash has none.
                val base = available.lastOrNull()?.takeIf { it.quality != asked.quality }
                if (base != null) located = ask(base, demotion = false)
                located ?: throw refusal ?: ApiException(ErrorKind.AudioUnavailable, userMessage = UNAVAILABLE)
            }
        }
        if (!located.demoted) return located.source
        val (account, vipUnknown) = synchronized(this) { credentials to vipStatusUnverified }
        if (account != null && (account.vipType > 0 || vipUnknown)) {
            // A member keeps a tier only when a request that did not allow demotion grants it, so the
            // shortcut can never cost the account a tier. This only ever upgrades the answer: when it
            // fails for any reason the tier the tracker served stands. An unknown status is treated
            // the same way, at the cost of this one request; only a known non-member skips it.
            val full = try {
                locate(ref, asked, hashFor(asked), quality, expectedDurationMs, demotion = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (full != null) return full.source
        }
        if (located.level in ladder.map { it.level }) return located.source
        // The tracker served a tier outside the ladder this app authored for [quality], such as
        // 蝰蛇全景声 under 自动最高: keep the app's own order and walk what the row carries. The
        // served tier stays as the answer if a probe fails on a transient error.
        for (variant in available) {
            try {
                return locate(ref, variant, hashFor(variant), quality, expectedDurationMs, demotion = false).source
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                break
            }
        }
        // Nothing in the ladder is playable, but the tracker did serve this one.
        return located.source
    }

    /**
     * Members' tiers follow the account's status, which is read once per login before playback
     * depends on it. A failed lookup leaves the status unknown ([vipStatusUnverified]) rather than
     * reporting a member as a non-member. A cancelled one decided nothing, so the next playback asks again.
     */
    private suspend fun syncVip() {
        val currentRev = state.value.revision
        if (synchronized(this) { credentials == null || vipSyncedRevision == currentRev }) return
        synchronized(this) { vipStatusUnverified = true }
        try {
            vipInfo(priority = true)
            synchronized(this) { vipStatusUnverified = false }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            synchronized(this) { vipSyncedRevision = currentRev }
        }
    }

    /** One tracker answer; [level] is the tier actually served, which may be lower than the one named. */
    private data class Located(val level: String, val demoted: Boolean, val source: AudioSource)

    private suspend fun locate(
        ref: KugouTrackRef, target: KugouVariant, hash: String, requested: AudioQuality,
        expectedDurationMs: Long, demotion: Boolean,
    ): Located {
        val (dev, creds) = snapshot()
        val userId = (creds?.userId ?: 0).toString()
        val vipType = creds?.vipType ?: 0
        val params = mapOf(
            "album_id" to ref.albumId.ifBlank { "0" },
            "area_code" to "1",
            "hash" to hash.lowercase(),
            "ssa_flag" to "is_fromtrack",
            "version" to KugouProtocol.CLIENT_VERSION,
            "page_id" to "967177867",
            "quality" to target.quality,
            "album_audio_id" to ref.albumAudioId.toString(),
            "behavior" to "play",
            "pid" to "2",
            "cmd" to "26",
            "pidversion" to "3001",
            "vipType" to vipType.toString(),
            "ptype" to "0",
            "ppage_id" to "356753938,823673182,967485191",
            "cdnBackup" to "1",
            "kcard" to "0",
            "module" to "",
            "key" to KugouProtocol.songUrlKey(hash, dev.mid, userId),
            "token" to creds?.token.orEmpty(),
        ) + if (demotion) mapOf("quality_demotion" to "1") else emptyMap()
        val root = gateway("v5/url", params, router = "trackercdn.kugou.com", check = false, priority = true)
        val url = playableUrl(root["url"]) ?: playableUrl(root["backupUrl"]) ?: playableUrl(root["backup_url"])
        val status = root.text("status")
        if (status != "1" || url == null) {
            val privStatus = root.text("priv_status")
            val failProcess = root.text("fail_process")
            val errCode = root.long("error_code", "err_code", "errcode").toInt()
            val errMsg = root.text("error", "error_msg", "errmsg", "info")
            client.logEvent("KuGou v5/url denied quality=${target.quality} status=$status priv=$privStatus fail=$failProcess err=$errCode loggedIn=${creds != null} vipType=$vipType")
            if (creds != null && (errCode in setOf(20018, 20019, 10001) || errMsg.contains("token", ignoreCase = true) || errMsg.contains("登录"))) {
                throw ApiException(ErrorKind.Unauthorized, errCode, "酷狗登录已失效，请前往“我的 → 酷狗音乐账号”重新登录")
            }
            val msg = if (creds != null) "酷狗未授权当前账号播放此歌曲（可能需要酷狗 VIP 或该曲目暂无播放版权）" else UNAVAILABLE
            throw ApiException(ErrorKind.AudioUnavailable, userMessage = msg)
        }
        val demoted = root.text("is_quality_demotion") in setOf("1", "true")
        // An unnamed or unknown tier stays unlabelled rather than passing the requested one off as served.
        val level = if (demoted) kugouLevel(root.text("quality_demotion")).orEmpty() else target.level
        val channels = if (level == AudioQuality.KUGOU_VIPER_ATMOS.value) 6 else 2
        return Located(level, demoted, AudioSource(url, level, sampleRate = 0, channelCount = channels,
            format = root.text("extName").ifBlank { "mp3" }, validForSeconds = 3600, source = "kugou",
            requestedLevel = requested.value, bitrate = root.long("bitRate"), size = root.long("fileSize"),
            durationMs = root.long("timeLength") * 1000, expectedDurationMs = expectedDurationMs))
    }

    suspend fun lyrics(song: Song): LyricsDocument {
        val ref = song.kugou ?: throw ApiException(ErrorKind.NotFound)
        val search = signedAt(KugouProtocol.LYRICS, "v1/search", mapOf("hash" to ref.hash.lowercase(), "keyword" to "${song.artists} - ${song.name}".take(240),
            "duration" to song.durationMs.coerceAtLeast(0).toString(), "client" to "android", "ver" to "1", "man" to "yes",
            "album_audio_id" to ref.albumAudioId.toString(), "lrctxt" to "1"))
        val best = search.array("candidates").firstOrNull() as? JsonObject ?: throw ApiException(ErrorKind.NotFound)
        val id = best.text("id").takeIf { it.isNotBlank() } ?: throw ApiException(ErrorKind.NotFound)
        val access = best.text("accesskey").takeIf { it.isNotBlank() } ?: throw ApiException(ErrorKind.NotFound)
        val download = signedAt(KugouProtocol.LYRICS, "download", mapOf("accesskey" to access, "charset" to "utf8", "client" to "mobi",
            "fmt" to "krc", "id" to id, "ver" to "1"))
        val raw = download.text("content").takeIf { it.isNotBlank() } ?: throw ApiException(ErrorKind.NotFound)
        val bytes = try { Base64.getDecoder().decode(raw) } catch (_: IllegalArgumentException) { throw ApiException(ErrorKind.Parse) }
        if (bytes.size > LyricsFileCodec.MAX_BYTES) throw ApiException(ErrorKind.Parse)
        val name = if (download.long("contenttype") == 2L) "lyrics.lrc" else "lyrics.krc"
        return LyricsFileCodec.decode(bytes, name).document
    }

    /**
     * Resolve KuGou looping dynamic album/track video cover (`dycover`, H.264/MP4 preferred),
     * matching `AlbumInfoProtocol` (`kmrcdn/v2/album/audio`) and `AlbumDetailUnionProtocol`
     * (`/openapi/v1/union/album/audios`) + `/openapi/v2/union/author/audios` fallbacks.
     */
    suspend fun dynamicCover(song: Song): String? {
        if (song.musicSource != MusicSource.KUGOU) return null
        val baseRef = song.kugou ?: return null
        val ref = if (baseRef.albumAudioId <= 0 && baseRef.hash.isNotBlank()) {
            detail(song).kugou ?: baseRef
        } else {
            baseRef
        }
        val albumAudioId = ref.albumAudioId
        val albumIdLong = ref.albumId.toLongOrNull()?.takeIf { it > 0 } ?: song.albumId.takeIf { it > 0 } ?: 0L
        if (albumAudioId <= 0 && albumIdLong <= 0) return null

        if (albumAudioId > 0) {
            try {
                val dataArray = buildJsonArray {
                    add(buildJsonObject {
                        if (albumIdLong > 0) put("album_id", albumIdLong)
                        put("album_audio_id", albumAudioId)
                    })
                }
                val root = gateway(
                    path = "v2/album/audio",
                    params = mapOf(
                        "isCdn" to "0",
                        "query" to "audioPlay",
                        "fields" to "base,dycover,audio_info,album_info",
                        "data" to dataArray.toString(),
                    ),
                    router = "kmr.service.kugou.com",
                    check = false,
                    headers = mapOf("KG-TID" to KugouProtocol.ALBUM_INFO_TID),
                )
                KugouParsing.extractDyCover(root)?.let { return it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }

        if (albumIdLong > 0) {
            try {
                val root = gateway(
                    path = "openapi/v1/union/album/audios",
                    params = mapOf(
                        "area_code" to "1",
                        "album_id" to albumIdLong.toString(),
                        "show_dycover" to "1",
                        "show_album_info" to "1",
                        "page" to "1",
                        "pagesize" to "1",
                    ),
                    check = false,
                )
                KugouParsing.extractDyCover(root)?.let { return it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }

        if (albumAudioId > 0) {
            try {
                val root = gateway(
                    path = "openapi/v2/union/author/audios",
                    params = buildMap {
                        put("album_audio_id", albumAudioId.toString())
                        song.artistIds.firstOrNull { it > 0 }?.let { put("author_id", it.toString()) }
                        put("area_code", "1")
                        put("need_song_list", "0")
                        put("show_dycover", "1")
                    },
                    check = false,
                )
                KugouParsing.extractDyCover(root)?.let { return it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
        return null
    }

    /** Parse either a 32-char MV hash or a synthetic `vid_<id>` / numeric video ID route parameter. */
    private fun parseMvTarget(idOrHash: String): Pair<String, Long> {
        val clean = idOrHash.trim()
        if (KugouParsing.isValidHash(clean)) return clean.uppercase() to 0L
        val vid = clean.removePrefix("vid_").toLongOrNull()?.takeIf { it > 0L } ?: 0L
        return "" to vid
    }

    suspend fun mvDetail(idOrHash: String, songHint: Song? = null): KugouMvDetail {
        val clean = idOrHash.trim()
        if (clean.isBlank()) throw ApiException(ErrorKind.NotFound)
        val cacheKey = clean.lowercase()
        val cached = synchronized(this) { mvDetailCache[cacheKey] }
        val (hash, parsedVid) = parseMvTarget(clean)
        if (hash.isBlank() && parsedVid <= 0L) throw ApiException(ErrorKind.NotFound)

        var merged = cached
        if (merged == null) {
            // A failed lookup still lets the others answer, but only a finished set may be cached: a
            // dropped request must not hide the video's tiers or title for the rest of the session.
            var complete = true
            suspend fun lookup(load: suspend () -> KugouMvDetail?): KugouMvDetail? = try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                complete = false
                null
            }
            val unionPlayDetail = lookup {
                val entry = buildJsonObject {
                    put("video_id", parsedVid)
                    if (hash.isNotBlank()) put("video_hash", hash)
                    put("quality", 0)
                    put("formats", buildJsonArray {
                        add(JsonPrimitive("h264"))
                        add(JsonPrimitive("h265"))
                    })
                }
                val body = buildJsonObject {
                    put("data", buildJsonArray { add(entry) })
                }
                val root = gatewayPostJson(
                    path = "openapi/v1/unique/union_mv_play",
                    body = body,
                    headers = mapOf("KG-TID" to KugouProtocol.MV_UNION_TID),
                    check = false,
                )
                KugouParsing.mvDetail(root, fallbackHash = hash, fallbackId = parsedVid)
            }

            val effectiveVid = unionPlayDetail?.id?.takeIf { it > 0L } ?: parsedVid
            val kmrDetail = if (effectiveVid > 0L &&
                (unionPlayDetail == null || unionPlayDetail.name.isBlank() || 1080 !in unionPlayDetail.qualityHashes)
            ) {
                lookup {
                    val body = buildJsonObject {
                        put("fields", "base,extra,quality_infos,h264,h265")
                        put("data", buildJsonArray {
                            add(buildJsonObject { put("entity_id", effectiveVid.toString()) })
                        })
                    }
                    val root = gatewayPostJson(
                        path = "openapi/kmr/v1/mv",
                        body = body,
                        headers = mapOf("KG-TID" to KugouProtocol.MV_UNION_TID),
                        check = false,
                    )
                    KugouParsing.mvDetail(root, fallbackHash = hash, fallbackId = effectiveVid)
                }
            } else null

            val v2Detail = if (unionPlayDetail == null && kmrDetail == null) {
                lookup {
                    val (_, creds) = snapshot()
                    val ts = client.nowSeconds()
                    val root = signedAt(
                        base = openApiBase,
                        path = "v2/mv",
                        params = mapOf(
                            "plat" to "0",
                            "platform" to "android",
                            "mv_id" to parsedVid.toString(),
                            "mv_hash" to hash.lowercase(),
                            "key" to KugouProtocol.commentKey(ts),
                            "userid" to (creds?.userId ?: 0L).toString(),
                        ),
                        check = false,
                        clientTimeSeconds = ts,
                    )
                    KugouParsing.mvDetail(root, fallbackHash = hash, fallbackId = parsedVid)
                }
            } else null

            merged = mergeMvDetails(unionPlayDetail ?: v2Detail, kmrDetail, hash, parsedVid)
            if (merged != null && complete) {
                synchronized(this) {
                    if (mvDetailCache.size > 128) mvDetailCache.clear()
                    mvDetailCache[cacheKey] = merged
                    if (merged.hash.isNotBlank()) mvDetailCache[merged.hash.lowercase()] = merged
                }
            }
        }

        val resolved = merged ?: KugouMvDetail(id = parsedVid, hash = hash)
        val withHint = if (songHint == null) resolved else resolved.copy(
            name = resolved.name.ifBlank { songHint.name },
            artistName = resolved.artistName.ifBlank { songHint.artists },
            artistId = resolved.artistId.takeIf { it > 0L } ?: songHint.artistIds.firstOrNull { it > 0L } ?: 0L,
            cover = resolved.cover.ifBlank { songHint.cover },
            durationMs = resolved.durationMs.takeIf { it > 0L } ?: songHint.durationMs,
        )
        if (withHint.hash.isBlank() && withHint.id <= 0L) throw ApiException(ErrorKind.NotFound)
        return withHint
    }

    private fun mergeMvDetails(primary: KugouMvDetail?, secondary: KugouMvDetail?, fallbackHash: String, fallbackId: Long): KugouMvDetail? {
        if (primary == null && secondary == null) return null
        val a = primary ?: secondary!!
        val b = secondary ?: primary!!
        return KugouMvDetail(
            id = a.id.takeIf { it > 0L } ?: b.id.takeIf { it > 0L } ?: fallbackId,
            hash = a.hash.ifBlank { b.hash }.ifBlank { fallbackHash },
            name = a.name.ifBlank { b.name },
            cover = a.cover.ifBlank { b.cover },
            artistName = a.artistName.ifBlank { b.artistName },
            artistId = a.artistId.takeIf { it > 0L } ?: b.artistId,
            desc = a.desc.ifBlank { b.desc },
            durationMs = a.durationMs.takeIf { it > 0L } ?: b.durationMs,
            publishDate = a.publishDate.ifBlank { b.publishDate },
            qualityHashes = b.qualityHashes + a.qualityHashes,
        )
    }

    suspend fun songMvs(song: Song): List<KugouMvDetail> {
        val ref = song.kugou ?: return emptyList()
        val results = mutableListOf<KugouMvDetail>()
        if (ref.albumAudioId > 0L) {
            runCatching {
                val body = buildJsonObject {
                    put("data", buildJsonArray {
                        add(buildJsonObject {
                            put("album_audio_id", ref.albumAudioId)
                            put("quality", 0)
                            put("video_id", 0)
                        })
                    })
                }
                val root = gatewayPostJson("openapi/v1/batch/audio_mv_play", body, check = false)
                root.array("data").forEach { item ->
                    val obj = item as? JsonObject ?: return@forEach
                    val mvInfo = obj.obj("mv_info") ?: return@forEach
                    val parsed = KugouParsing.mvDetail(buildJsonObject { put("data", mvInfo) })
                    if (parsed != null) results += parsed
                }
            }
            if (results.isEmpty()) {
                runCatching {
                    val body = buildJsonObject {
                        put("mixsongids", buildJsonArray { add(JsonPrimitive(ref.albumAudioId.toString())) })
                    }
                    val root = gatewayPostJson("rec.pfm/v1/song2mv/detail", body, check = false)
                    val songMvArray = (root["data"] as? JsonObject)?.array("song_mv_array")
                        ?: root.array("data")
                    songMvArray.forEach { group ->
                        val groupObj = group as? JsonObject ?: return@forEach
                        val mvList = groupObj.array("mv_details").ifEmpty { groupObj.array("mvDetails") }
                        mvList.forEach { mv ->
                            val obj = mv as? JsonObject ?: return@forEach
                            KugouParsing.mvDetail(buildJsonObject { put("data", obj) })?.let(results::add)
                        }
                    }
                }
            }
        }
        if (results.isEmpty() && ref.hash.isNotBlank()) {
            runCatching {
                val body = buildJsonObject {
                    put("data", buildJsonArray {
                        add(buildJsonObject {
                            put("album_audio_id", ref.albumAudioId.toString())
                            put("hash", ref.hash.lowercase())
                        })
                    })
                }
                val root = signedPostAt(openApiBase, "kmr/v2/audio/mv", body, check = false)
                root.array("data").forEach { item ->
                    val obj = item as? JsonObject ?: return@forEach
                    KugouParsing.mvDetail(buildJsonObject { put("data", obj) })?.let(results::add)
                }
            }
        }
        return results
    }

    suspend fun artistMvs(id: String, name: String = "", offset: Int = 0, limit: Int = 20): KugouMvPage {
        val pageSize = limit.coerceIn(1, 50)
        val page = (offset / pageSize + 1).toString()
        val resolvedName = name.ifBlank { synchronized(this) { artistCache[id]?.name.orEmpty() } }
        val root = signedAt(
            base = openApiCdnBase,
            path = "kmr/v1/author/videos",
            params = mapOf(
                "tag_idx" to "",
                "author_name" to resolvedName,
                "author_id" to id,
                "page" to page,
                "pagesize" to pageSize.toString(),
            ),
            check = false,
        )
        val parsed = KugouParsing.artistMvs(root, id.toLongOrNull() ?: 0L)
        return parsed.copy(hasMore = parsed.mvs.isNotEmpty() && offset + parsed.mvs.size < parsed.total)
    }

    private suspend fun trackerMvUrls(hash: String, videoId: Long = 0L): List<String> {
        val clean = hash.trim().lowercase()
        if (clean.isBlank() && videoId <= 0L) return emptyList()
        val baseParams = buildMap {
            put("cmd", "123")
            put("pid", "2")
            put("ext", "mp4")
            put("backupdomain", "1")
            if (clean.isNotBlank()) put("hash", clean)
            if (videoId > 0L) put("video_id", videoId.toString())
            put("key", KugouProtocol.mvKey(clean))
        }
        fun extract(root: JsonObject): List<String> {
            val data = root.obj("data") ?: return emptyList()
            val entry = (if (clean.isNotBlank()) data.obj(clean) ?: data.obj(clean.uppercase()) else null)
                ?: data.values.firstNotNullOfOrNull { it as? JsonObject }
                ?: return emptyList()
            return KugouParsing.trackerUrls(entry)
        }
        val primary = runCatching {
            extract(gateway("interface/index", baseParams, router = "trackermv.kugou.com", check = false))
        }.getOrDefault(emptyList())
        if (primary.isNotEmpty()) return primary
        return runCatching {
            extract(gateway("trackermv/v2/interface/index", baseParams, check = false))
        }.getOrDefault(emptyList())
    }

    internal suspend fun playbackMv(target: String, cap: Int): Pair<Int, List<String>>? {
        val detail = mvDetail(target)
        val candidates = kugouMvPlaybackCandidates(detail, cap)
        for ((tier, hash) in candidates) {
            val urls = trackerMvUrls(hash, detail.id)
            if (urls.isNotEmpty()) return tier to urls
        }
        // A video-only tracker request cannot select a rendition.
        if (detail.id > 0L && detail.qualityHashes.none { (tier, hash) -> tier > cap && hash.isNotBlank() }) {
            val urls = trackerMvUrls("", detail.id)
            if (urls.isNotEmpty()) return cap to urls
        }
        return null
    }

    suspend fun mvSources(idOrHash: String, resolution: Int = 1080): List<String> {
        val clean = idOrHash.trim()
        if (clean.isBlank()) throw ApiException(ErrorKind.NotFound)
        val (baseHash, parsedVid) = parseMvTarget(clean)
        val detail = runCatching { mvDetail(clean) }.getOrNull()
        val videoId = detail?.id?.takeIf { it > 0L } ?: parsedVid
        val qualityOrder = when (resolution) {
            1080 -> listOf(1080, 720, 480, 240)
            720 -> listOf(720, 480, 240, 1080)
            480 -> listOf(480, 240, 720)
            else -> listOf(240, 480, 720)
        }
        val hashCandidates = buildList {
            qualityOrder.forEach { tier -> detail?.qualityHashes?.get(tier)?.takeIf(String::isNotBlank)?.let(::add) }
            baseHash.takeIf(String::isNotBlank)?.let(::add)
            detail?.hash?.takeIf(String::isNotBlank)?.let(::add)
        }.map { it.lowercase() }.distinct()
        for (candidate in hashCandidates) {
            val urls = trackerMvUrls(candidate, videoId)
            if (urls.isNotEmpty()) return urls
        }
        if (hashCandidates.isEmpty() && videoId > 0L) {
            val urls = trackerMvUrls("", videoId)
            if (urls.isNotEmpty()) return urls
        }
        throw ApiException(ErrorKind.NotFound, userMessage = "未获取到酷狗 MV 播放地址")
    }

    suspend fun mvUrl(mvHash: String, resolution: Int = 1080): String =
        mvSources(mvHash, resolution).first()

    suspend fun mvSourceForSong(song: Song, resolution: Int = 1080): List<String> {
        val directHash = song.kugou?.mvHash?.takeIf(String::isNotBlank)
        if (directHash != null) return mvSources(directHash, resolution)
        val resolvedDetail = runCatching { songMvs(song).firstOrNull() }.getOrNull()
        val target = resolvedDetail?.hash?.takeIf(String::isNotBlank)
            ?: resolvedDetail?.id?.takeIf { it > 0L }?.let { "vid_$it" }
            ?: runCatching { detail(song).kugou?.mvHash?.takeIf(String::isNotBlank) }.getOrNull()
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "未获取到酷狗 MV 播放地址")
        return mvSources(target, resolution)
    }

    suspend fun mvSourceForVideo(song: Song, resolution: Int = 1080): String {
        val target = song.kugou?.mvHash?.takeIf(String::isNotBlank)
            ?: song.mv.takeIf { it > 0L }?.let { "vid_$it" }
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "未获取到酷狗 MV 播放地址")
        return mvUrl(target, resolution)
    }

    // ---- comments & favorite count ----

    private suspend fun resolveCommentTarget(song: Song): KugouTrackRef {
        val ref = song.kugou ?: throw ApiException(ErrorKind.NotFound)
        if (ref.audioId > 0) return ref
        val enriched = detail(song).kugou ?: ref
        if (enriched.audioId <= 0) throw ApiException(ErrorKind.NotFound, userMessage = "该歌曲暂无评论信息")
        return enriched
    }

    suspend fun favoriteCount(song: Song): KugouFavoriteCount {
        val ref = song.kugou ?: return KugouFavoriteCount()
        val mixId = ref.albumAudioId.takeIf { it > 0 } ?: detail(song).kugou?.albumAudioId?.takeIf { it > 0 } ?: return KugouFavoriteCount()
        val root = gateway("count/v1/audio/mget_collect", mapOf("mixsongids" to mixId.toString()))
        val first = root.obj("data").array("list").firstOrNull() as? JsonObject ?: return KugouFavoriteCount()
        return KugouFavoriteCount(count = first.long("count"), display = first.text("count_text"))
    }

    suspend fun commentCount(song: Song): Long {
        val ref = resolveCommentTarget(song)
        val (_, creds) = snapshot()
        val ts = client.nowSeconds()
        val root = gateway("commentmain/v1/cmtlist", mapOf(
            "kugouid" to (creds?.userId ?: 0L).toString(),
            "clienttoken" to creds?.token.orEmpty(),
            "key" to KugouProtocol.commentKey(ts),
            "code" to KugouProtocol.COMMENT_SONG_CODE,
            "extdata" to ref.hash.lowercase(),
            "childrenid" to ref.audioId.toString(),
            "mixsongid" to ref.albumAudioId.toString(),
            "p" to "1",
            "pagesize" to "1",
        ), clientTimeSeconds = ts)
        return root.long("combine_count", "count").takeIf { it > 0 }
            ?: root.obj("data").long("combine_count", "count")
    }

    suspend fun comments(song: Song, sort: String = "hot", page: Int = 1, limit: Int = 20): KugouCommentsPage {
        val ref = resolveCommentTarget(song)
        val (_, creds) = snapshot()
        val ts = client.nowSeconds()
        val path = when (sort) {
            "latest", "newest", "time" -> "mcomment/r/v1/rank/newest"
            else -> "mcomment/r/v1/rank/topliked"
        }
        val params = mapOf(
            "kugouid" to (creds?.userId ?: 0L).toString(),
            "clienttoken" to creds?.token.orEmpty(),
            "key" to KugouProtocol.commentKey(ts),
            "code" to KugouProtocol.COMMENT_SONG_CODE,
            "extdata" to ref.hash.lowercase(),
            "childrenid" to ref.audioId.toString(),
            "mixsongid" to ref.albumAudioId.toString(),
            "p" to page.coerceAtLeast(1).toString(),
            "pagesize" to limit.coerceIn(1, 50).toString(),
        )
        val root = gateway(path, params, clientTimeSeconds = ts)
        val listNode = root.array("list").takeIf { it.isNotEmpty() } ?: root.obj("data").array("list")
        val items = listNode.mapNotNull { (it as? JsonObject)?.let(KugouParsing::comment) }
        val total = root.long("combine_count", "count").takeIf { it > 0 }
            ?: root.obj("data").long("combine_count", "count").takeIf { it > 0 }
            ?: items.size.toLong()
        return KugouCommentsPage(comments = items, total = total, hasMore = items.size >= limit)
    }

    suspend fun commentReplies(song: Song, parentId: String, page: Int = 1, limit: Int = 20): KugouCommentsPage {
        val ref = resolveCommentTarget(song)
        val (_, creds) = snapshot()
        val ts = client.nowSeconds()
        val root = gateway("mcomment/v1/hot_replylist", mapOf(
            "kugouid" to (creds?.userId ?: 0L).toString(),
            "clienttoken" to creds?.token.orEmpty(),
            "key" to KugouProtocol.commentKey(ts),
            "code" to KugouProtocol.COMMENT_SONG_CODE,
            "childrenid" to ref.audioId.toString(),
            "tid" to parentId,
            "ver" to "1",
            "p" to page.coerceAtLeast(1).toString(),
            "pagesize" to limit.coerceIn(1, 50).toString(),
        ), clientTimeSeconds = ts)
        val listNode = root.array("list").takeIf { it.isNotEmpty() } ?: root.obj("data").array("list")
        val items = listNode.mapNotNull { (it as? JsonObject)?.let(KugouParsing::comment) }
        val total = root.long("count").takeIf { it > 0 } ?: root.obj("data").long("count").takeIf { it > 0 } ?: items.size.toLong()
        return KugouCommentsPage(comments = items, total = total, hasMore = items.size >= limit)
    }

    // ---- cloud playlists & "我喜欢" (JSON cloudlist.service) ----

    private suspend fun cloudListPost(
        path: String,
        body: JsonObject,
        pinnedSession: Pair<KugouDevice, KugouCredentials>? = null,
    ): JsonObject =
        gatewayPostJson(
            "cloudlist.service/$path",
            body,
            params = mapOf("plat" to "0"),
            headers = mapOf("KG-TID" to KugouProtocol.CLOUDLIST_TID),
            pinnedSession = pinnedSession,
        )

    suspend fun playlists(): List<Playlist> {
        val (_, creds) = requireCredentials()
        val pageSize = 100
        val rawItems = mutableListOf<JsonObject>()
        val result = mutableListOf<Playlist>()
        val seenIds = mutableSetOf<Long>()
        var page = 1
        while (page <= 10) {
            val body = buildJsonObject {
                put("userid", creds.userId)
                put("token", creds.token)
                put("total_ver", 0)
                put("support_per", 1)
                put("support_theme", 1)
                put("type", 2)
                put("page", page)
                put("pagesize", pageSize)
                put("support_pub", 1)
                put("support_set", 1)
                put("support_player", 1)
            }
            val root = cloudListPost("v8/get_all_list", body)
            val data = root.obj("data")
            val items = data.array("info").mapNotNull { it as? JsonObject }
            val pagePlaylists = items.mapNotNull { item -> KugouParsing.cloudPlaylist(item, creds.userId) }
            val totalCount = data.long("list_count").toInt()
            client.logEvent("KuGou v8/get_all_list page=$page raw=${items.size} parsed=${pagePlaylists.size} total=$totalCount")
            rawItems += items
            pagePlaylists.forEach { playlist ->
                if (seenIds.add(playlist.id)) result += playlist
            }
            if (items.isEmpty() || page * pageSize >= totalCount) break
            page++
        }
        synchronized(this) {
            userPlaylistMeta.clear()
            playlistOriginGids.clear()
            originTracksLists.clear()
            collectedKeyToListId.clear()
            listIdToCollectedKeys.clear()
            rawItems.forEach { item ->
                val listId = item.long("listid").toInt()
                val gid = item.text("global_collection_id")
                val listVer = item.long("list_ver").toInt()
                if (listId > 0) {
                    if (gid.isNotBlank()) playlistGlobalIds[listId] = gid
                    if (listVer > 0) playlistVersions[listId] = listVer
                }
            }
            val parsedById = result.associateBy { it.id.toInt() }
            rawItems.forEach { item ->
                val listId = item.long("listid").toInt()
                val playlist = parsedById[listId] ?: return@forEach
                if (!playlist.nativeOwned && listId > 0) {
                    val ownGid = item.text("global_collection_id")
                    val sourceGid = item.text("list_create_gid")
                        .takeIf { it.isNotBlank() && it != ownGid }
                        ?: item.long("list_create_userid").takeIf { it > 0 }?.let { creator ->
                            item.long("list_create_listid").takeIf { it > 0 }?.let { sourceList ->
                                "collection_3_${creator}_${sourceList}_0"
                            }
                        }
                    if (sourceGid != null) {
                        // A collected copy is a pointer: its own song list may stay empty while the
                        // source playlist still owns the tracks.
                        playlistOriginGids[listId] = sourceGid
                    }
                    val keys = collectKeysFor(
                        specialId = "",
                        creatorUid = item.long("list_create_userid"),
                        createListId = item.long("list_create_listid"),
                        globalId = item.text("list_create_gid", "global_collection_id"),
                        extraGlobalId = item.text("global_collection_id"),
                    )
                    indexCollectedListLocked(listId, keys)
                }
            }
            result.forEach { userPlaylistMeta[it.id.toInt()] = it }
            playlistsSynced = true
        }
        return result
    }

    private fun collectKeysFor(
        specialId: String,
        creatorUid: Long = 0L,
        createListId: Long = 0L,
        globalId: String = "",
        extraGlobalId: String = "",
    ): List<String> = buildList {
        if (specialId.isNotBlank()) add("special:$specialId")
        if (globalId.isNotBlank()) add("gid:$globalId")
        if (extraGlobalId.isNotBlank()) add("gid:$extraGlobalId")
        if (creatorUid > 0L && createListId > 0L) add("src:$creatorUid:$createListId")
        if (createListId > 0L) add("list:$createListId")
    }

    private fun indexCollectedListLocked(listId: Int, keys: List<String>) {
        if (listId <= 0 || keys.isEmpty()) return
        val bucket = listIdToCollectedKeys.getOrPut(listId) { mutableSetOf() }
        keys.forEach { key ->
            collectedKeyToListId[key] = listId
            bucket += key
        }
    }

    private fun removeListIndexesLocked(listId: Int) {
        userPlaylistMeta.remove(listId)
        playlistGlobalIds.remove(listId)
        playlistOriginGids.remove(listId)
        originTracksLists.remove(listId)
        playlistVersions.remove(listId)
        listIdToCollectedKeys.remove(listId)?.forEach { collectedKeyToListId.remove(it, listId) }
        collectedKeyToListId.entries.removeAll { it.value == listId }
    }

    private suspend fun ensurePlaylistsSynced() {
        if (state.value.loggedIn && !synchronized(this) { playlistsSynced }) {
            runCatching { playlists() }
        }
    }

    private fun findCollectedListIdLocked(playlist: Playlist): Int? {
        val remote = playlist.remoteId.ifBlank { playlist.id.toString() }
        collectedKeyToListId["special:$remote"]?.let { return it }
        specialCollectMeta[remote]?.let { meta ->
            collectKeysFor(meta.specialId, meta.creatorUid, meta.createListId, meta.globalSpecialId)
                .firstNotNullOfOrNull { collectedKeyToListId[it] }
                ?.let { return it }
        }
        val numericId = remote.toIntOrNull() ?: playlist.id.toInt()
        if (numericId > 0) {
            val cached = userPlaylistMeta[numericId]
            if (cached != null && !cached.nativeOwned) return numericId
            if (playlist.nativeSubscribed && numericId in listIdToCollectedKeys) return numericId
        }
        return null
    }

    suspend fun userPlaylistPage(
        listId: Int,
        name: String = "酷狗歌单",
        page: Int = 1,
        pageSize: Int = 300,
    ): KugouUserPlaylistPage {
        val expected = requireAccountSession()
        return userPlaylistPageInternal(listId, name, page, pageSize, expected)
    }

    private suspend fun userPlaylistPageInternal(
        listId: Int,
        name: String = "酷狗歌单",
        page: Int = 1,
        pageSize: Int = 300,
        expected: AccountSession,
    ): KugouUserPlaylistPage {
        ensureAccountSession(expected)
        val creds = expected.creds
        var meta = synchronized(this) { userPlaylistMeta[listId] }
        if (meta == null && name == "酷狗歌单") {
            runCatching { playlists() }
            ensureAccountSession(expected)
            meta = synchronized(this) { userPlaylistMeta[listId] }
        }
        val safePage = page.coerceAtLeast(1)
        val cappedPageSize = pageSize.coerceIn(1, 300)
        val copyGid = synchronized(this) { playlistGlobalIds[listId] }
            ?: "collection_3_${creds.userId}_${listId}_0"
        val originGid = synchronized(this) { playlistOriginGids[listId] }
        val collected = originGid != null || meta?.let { it.nativeSubscribed && !it.nativeOwned } == true
        // A collected copy is only a pointer. When KuGou leaves the copy's own file list empty,
        // the tracks still live on the source playlist, so later pages keep reading the source.
        val useOrigin = collected && originGid != null && safePage > 1 &&
            synchronized(this) { listId in originTracksLists }
        val pinned = expected.device to expected.creds
        var data = playlistTrackRoot(if (useOrigin) originGid else copyGid, safePage, cappedPageSize, pinned).obj("data")
        ensureAccountSession(expected)
        var rawItems = data.array("songs").takeIf { it.isNotEmpty() } ?: data.array("info")
        var serverCount = data.long("count").toInt()
        if (!useOrigin && collected && originGid != null && safePage == 1 && rawItems.isEmpty() && serverCount == 0) {
            val originData = playlistTrackRoot(originGid, safePage, cappedPageSize, pinned).obj("data")
            ensureAccountSession(expected)
            val originItems = originData.array("songs").takeIf { it.isNotEmpty() } ?: originData.array("info")
            val originCount = originData.long("count").toInt()
            if (originItems.isNotEmpty() || originCount > 0) {
                data = originData
                rawItems = originItems
                serverCount = originCount
                synchronized(this) {
                    ensureAccountSessionLocked(expected)
                    originTracksLists += listId
                }
            }
        }
        val rawCount = rawItems.size
        val songs = KugouParsing.songs(rawItems)
        val total = serverCount.coerceAtLeast(songs.size)
        val fetchedEnd = (safePage - 1) * cappedPageSize + rawCount
        val hasMore = rawCount > 0 && ((serverCount > 0 && fetchedEnd < serverCount) || (serverCount <= 0 && rawCount >= cappedPageSize))
        val resolvedName = meta?.name?.takeIf(String::isNotBlank) ?: name
        val resolvedCover = meta?.cover?.takeIf(String::isNotBlank)
            ?: songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
        val playlist = Playlist(
            id = listId.toLong(),
            name = resolvedName,
            description = meta?.description.orEmpty(),
            cover = resolvedCover,
            source = "kugou",
            ownerId = meta?.ownerId ?: creds.userId,
            count = total,
            songs = songs,
            nativeOwned = meta?.nativeOwned ?: true,
            nativeLiked = meta?.nativeLiked ?: (listId == KugouProtocol.LIKED_LIST_ID),
            nativeSubscribed = meta?.nativeSubscribed ?: false,
            remoteId = listId.toString(),
        )
        return KugouUserPlaylistPage(playlist = playlist, hasMore = hasMore)
    }

    private suspend fun playlistTrackRoot(
        gid: String,
        page: Int,
        pageSize: Int,
        pinnedSession: Pair<KugouDevice, KugouCredentials>? = null,
    ): JsonObject = gateway(
        "pubsongs/v2/get_other_list_file_nofilt",
        mapOf(
            "global_collection_id" to gid,
            // The gateway pages by offset; `page` stays for endpoints that also read it.
            "begin_idx" to ((page - 1) * pageSize).toString(),
            "page" to page.toString(),
            "pagesize" to pageSize.toString(),
            "area_code" to "1",
        ),
        pinnedSession = pinnedSession,
    )

    suspend fun userPlaylist(listId: Int, name: String = "酷狗歌单", page: Int = 1, pageSize: Int = 300): Playlist =
        userPlaylistPage(listId, name, page, pageSize).playlist

    suspend fun likedSongs(fresh: Boolean = false): List<Song> {
        val expected = requireAccountSession()
        return likedSongsInternal(fresh, expected)
    }

    private suspend fun likedSongsInternal(fresh: Boolean, expected: AccountSession): List<Song> = likedLock.withLock {
        ensureAccountSession(expected)
        if (!fresh) synchronized(this) {
            ensureAccountSessionLocked(expected)
            likedCache
        }?.let { return@withLock it }
        val collected = mutableListOf<Song>()
        var page = 1
        while (page <= 50) {
            currentCoroutineContext().ensureActive()
            ensureAccountSession(expected)
            val pageResult = userPlaylistPageInternal(KugouProtocol.LIKED_LIST_ID, "我喜欢", page = page, pageSize = 300, expected = expected)
            ensureAccountSession(expected)
            collected += pageResult.playlist.songs
            if (!pageResult.hasMore) break
            page++
        }
        val songs = collected.distinctBy(Song::id)
        val ids = songs.map(Song::id).toSet()
        synchronized(this) {
            ensureAccountSessionLocked(expected)
            likedCache = songs
            likedFileIds.clear()
            songs.forEach { song -> song.kugou?.fileId?.takeIf { it > 0 }?.let { likedFileIds[song.id] = it } }
            mutableLiked.value = ids
            mutableKnownLikes.value = ids
        }
        songs
    }

    suspend fun likedSongCount(): Int {
        val (_, creds) = snapshot()
        if (creds == null) throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录酷狗音乐账号")
        return likedSongs().size
    }

    suspend fun refreshLiked(song: Song): Boolean {
        if (!state.value.loggedIn) return false
        val songs = likedSongs(fresh = false)
        val liked = songs.any { it.id == song.id || (song.kugou?.hash?.isNotBlank() == true && it.kugou?.hash.equals(song.kugou.hash, true)) }
        mutableKnownLikes.value = mutableKnownLikes.value + song.id
        if (liked) mutableLiked.value = mutableLiked.value + song.id
        return liked
    }

    suspend fun refreshLiked(songs: List<Song>) {
        if (!state.value.loggedIn || songs.isEmpty()) return
        val liked = likedSongs(fresh = false)
        val likedIds = liked.map(Song::id).toSet()
        val likedHashes = liked.mapNotNull { it.kugou?.hash?.uppercase()?.takeIf(String::isNotBlank) }.toSet()
        val matched = songs.filter { it.id in likedIds || it.kugou?.hash?.uppercase() in likedHashes }.map(Song::id).toSet()
        mutableKnownLikes.value = mutableKnownLikes.value + songs.map(Song::id)
        mutableLiked.value = (mutableLiked.value - songs.map(Song::id).toSet()) + matched
    }

    @Volatile
    var captureAggregateMirror: () -> ((Song, Boolean) -> Unit)? = { null }

    suspend fun setLiked(song: Song, liked: Boolean) {
        val mirror = captureAggregateMirror()
        if (liked) addToPlaylist(KugouProtocol.LIKED_LIST_ID, listOf(song))
        else {
            val fileId = synchronized(this) { likedFileIds[song.id] }
                ?: likedSongs(fresh = true).firstOrNull {
                    it.id == song.id || (song.kugou?.hash?.isNotBlank() == true && it.kugou?.hash.equals(song.kugou.hash, true))
                }?.kugou?.fileId
            if (fileId != null && fileId > 0) {
                removeFromPlaylist(KugouProtocol.LIKED_LIST_ID, listOf(fileId))
            }
            synchronized(this) {
                likedFileIds.remove(song.id)
                likedCache = likedCache?.filterNot {
                    it.id == song.id || (song.kugou?.hash?.isNotBlank() == true && it.kugou?.hash.equals(song.kugou.hash, true))
                }
            }
        }
        mutableKnownLikes.value = mutableKnownLikes.value + song.id
        mutableLiked.value = if (liked) mutableLiked.value + song.id else mutableLiked.value - song.id
        mutablePlaylistRevision.value++
        mirror?.invoke(song, liked)
    }

    suspend fun toggleLiked(song: Song, desiredLiked: Boolean? = null): Boolean {
        val current = desiredLiked?.not() ?: (song.id in mutableLiked.value || refreshLiked(song))
        val target = desiredLiked ?: !current
        setLiked(song, target)
        return target
    }

    suspend fun setLikedBatch(
        songs: List<Song>,
        liked: Boolean,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
    ): Int {
        val targets = songs.filter { it.musicSource == MusicSource.KUGOU && it.kugou != null }
            .distinctBy { it.kugou?.hash?.lowercase()?.takeIf(String::isNotBlank) ?: it.id.toString() }
        if (targets.isEmpty()) return 0
        val mirror = captureAggregateMirror()
        val expected = requireAccountSession()
        if (liked) {
            var completed = 0
            addToPlaylistInternal(
                KugouProtocol.LIKED_LIST_ID,
                targets,
                expected,
                onChunkAdded = { chunkSize ->
                    completed += chunkSize
                    onProgress?.invoke(completed.coerceAtMost(targets.size), targets.size)
                },
                onSongsAdded = { written -> written.forEach { mirror?.invoke(it, true) } },
            )
            if (completed < targets.size) onProgress?.invoke(targets.size, targets.size)
            return targets.size
        }
        val missing = mutableListOf<Song>()
        val directFileIds = mutableListOf<Int>()
        val fileIdToSong = mutableMapOf<Int, Song>()
        synchronized(this) {
            ensureAccountSessionLocked(expected)
            targets.forEach { song ->
                // `song.kugou.fileId` belongs to the playlist the song was picked from, which is
                // not necessarily "我喜欢", so only IDs read from the liked list are safe to delete.
                val fid = likedFileIds[song.id]?.takeIf { it > 0 }
                if (fid != null) {
                    directFileIds += fid
                    fileIdToSong[fid] = song
                } else {
                    missing += song
                }
            }
        }
        val resolvedFileIds = if (missing.isEmpty()) directFileIds else {
            val freshLiked = likedSongsInternal(fresh = true, expected = expected)
            ensureAccountSession(expected)
            val claimed = directFileIds.toMutableSet()
            val extra = mutableListOf<Int>()
            missing.forEach { song ->
                val matched = resolveKugouFileIds(freshLiked, listOf(song), claimed).firstOrNull()
                if (matched != null) {
                    claimed += matched
                    extra += matched
                    fileIdToSong[matched] = song
                }
            }
            directFileIds + extra
        }
        val uniqueFileIds = resolvedFileIds.filter { it > 0 }.distinct()
        var removedCount = 0
        val mirroredIds = mutableSetOf<Long>()
        if (uniqueFileIds.isNotEmpty()) {
            removeFromPlaylistInternal(
                KugouProtocol.LIKED_LIST_ID,
                uniqueFileIds,
                expected,
                onChunkRemoved = { chunkSize ->
                    removedCount += chunkSize
                    onProgress?.invoke(removedCount.coerceAtMost(targets.size), targets.size)
                },
                onChunkIdsRemoved = { ids ->
                    ids.forEach { fid ->
                        fileIdToSong[fid]?.let { song ->
                            if (mirroredIds.add(song.id)) mirror?.invoke(song, false)
                        }
                    }
                },
            )
        }
        val targetIds = targets.map(Song::id).toSet()
        val targetHashes = targets.mapNotNull { it.kugou?.hash?.lowercase()?.takeIf(String::isNotBlank) }.toSet()
        synchronized(this) {
            ensureAccountSessionLocked(expected)
            targetIds.forEach { likedFileIds.remove(it) }
            likedCache = likedCache?.filterNot {
                it.id in targetIds || it.kugou?.hash?.lowercase() in targetHashes
            }
            mutableKnownLikes.value = mutableKnownLikes.value + targetIds
            mutableLiked.value = mutableLiked.value - targetIds
        }
        if (isSameAccountSession(expected)) mutablePlaylistRevision.value++
        targets.forEach { song ->
            if (mirroredIds.add(song.id)) mirror?.invoke(song, false)
        }
        if (removedCount < targets.size) onProgress?.invoke(targets.size, targets.size)
        return targets.size
    }

    suspend fun createPlaylist(name: String): Int {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "歌单名称不能为空" }
        val (_, creds) = requireCredentials()
        val body = buildJsonObject {
            put("userid", creds.userId)
            put("token", creds.token)
            put("total_ver", 0)
            put("source", 1)
            put("name", clean)
            put("type", 0)
        }
        val root = cloudListPost("v5/add_list", body)
        mutablePlaylistRevision.value++
        return root.obj("data").long("listid").toInt()
    }

    suspend fun renamePlaylist(listId: Int, name: String) {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "歌单名称不能为空" }
        val (_, creds) = requireCredentials()
        val body = buildJsonObject {
            put("userid", creds.userId)
            put("token", creds.token)
            put("listid", listId)
            put("name", clean)
        }
        val root = cloudListPost("v4/modify_list", body)
        synchronized(this) {
            userPlaylistMeta[listId]?.let { userPlaylistMeta[listId] = it.copy(name = clean) }
        }
        mutablePlaylistRevision.value++
    }

    suspend fun isPlaylistSubscribed(playlist: Playlist): Boolean {
        if (playlist.nativeOwned || playlist.nativeLiked) return false
        ensurePlaylistsSynced()
        return playlist.nativeSubscribed || synchronized(this) { findCollectedListIdLocked(playlist) != null }
    }

    suspend fun subscribePlaylist(playlist: Playlist): Int {
        val (_, creds) = requireCredentials()
        if (playlist.nativeOwned || playlist.nativeLiked) throw ApiException(ErrorKind.Forbidden)
        val specialKey = playlist.remoteId.ifBlank { playlist.id.toString() }
        ensurePlaylistsSynced()
        synchronized(this) { findCollectedListIdLocked(playlist) }?.let { return it }
        var meta = synchronized(this) { specialCollectMeta[specialKey] }
        if (meta == null && specialKey.toLongOrNull() != null) {
            val info = mobile("api/v3/special/info", mapOf("specialid" to specialKey)).obj("data")
            meta = SpecialCollectMeta(
                specialId = specialKey,
                creatorUid = info.long("suid", "userid"),
                createListId = info.long("slid").takeIf { it > 0 } ?: (specialKey.toLongOrNull() ?: 0L),
                globalSpecialId = info.text("global_specialid", "global_collection_id", "gid"),
            )
            synchronized(this) { specialCollectMeta[specialKey] = meta }
        }
        val creatorUid = meta?.creatorUid ?: playlist.ownerId
        val createListId = meta?.createListId ?: specialKey.toLongOrNull() ?: playlist.id
        val globalId = meta?.globalSpecialId.orEmpty()
        val body = buildJsonObject {
            put("userid", creds.userId)
            put("token", creds.token)
            put("total_ver", 0)
            put("name", playlist.name)
            put("type", 1)
            put("source", 1)
            put("list_create_userid", creatorUid)
            if (globalId.isNotBlank()) {
                put("list_create_gid", globalId)
                put("list_create_listid", 0)
            } else {
                put("list_create_listid", createListId)
            }
        }
        val root = cloudListPost("v5/add_list", body)
        val data = root.obj("data")
        val newListId = data.long("listid").toInt()
        val newGlobalId = data.text("global_collection_id")
        // The source id lets the collected copy's page read tracks from the original playlist,
        // because KuGou keeps the copy itself empty.
        val sourceGid = globalId.ifBlank {
            if (creatorUid > 0 && createListId > 0) "collection_3_${creatorUid}_${createListId}_0" else ""
        }
        synchronized(this) {
            if (newListId > 0) {
                if (newGlobalId.isNotBlank()) playlistGlobalIds[newListId] = newGlobalId
                if (sourceGid.isNotBlank()) playlistOriginGids[newListId] = sourceGid
                indexCollectedListLocked(
                    newListId,
                    collectKeysFor(specialKey, creatorUid, createListId, globalId, newGlobalId),
                )
                userPlaylistMeta[newListId] = playlist.copy(
                    id = newListId.toLong(),
                    ownerId = creatorUid,
                    songs = emptyList(),
                    nativeOwned = false,
                    nativeLiked = false,
                    nativeSubscribed = true,
                    remoteId = newListId.toString(),
                )
            }
            playlistsSynced = false
        }
        mutablePlaylistRevision.value++
        return newListId
    }

    suspend fun unsubscribePlaylist(playlist: Playlist) {
        if (playlist.nativeLiked || playlist.nativeOwned) throw ApiException(ErrorKind.Forbidden)
        requireCredentials()
        ensurePlaylistsSynced()
        val listId = synchronized(this) { findCollectedListIdLocked(playlist) }
            ?: playlist.remoteId.toIntOrNull()?.takeIf { it > 0 && playlist.nativeSubscribed }
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "未找到已收藏的酷狗歌单")
        deletePlaylist(listId)
    }

    /**
     * Delete a created playlist or uncollect one. `cloudlist.service/v2/delete_list` expects the
     * legacy playlist AES envelope (`{listid,total_ver,type}` in a Base64 AES body) plus an RSA
     * `p` portrait; a plain signed JSON body is silently rejected, which used to leave the
     * collected playlist in place. `type` is always 1 for this endpoint, created lists included.
     */
    suspend fun deletePlaylist(listId: Int) {
        val (dev, creds) = requireCredentials()
        if (listId <= 0 || listId == KugouProtocol.LIKED_LIST_ID) throw ApiException(ErrorKind.Forbidden)
        val sessionKey = KugouProtocol.playlistAesKey()
        val payload = buildJsonObject {
            put("listid", listId)
            put("total_ver", 0)
            put("type", 1)
        }.toString()
        val portrait = buildJsonObject {
            put("aes", sessionKey)
            put("uid", creds.userId.toString())
            put("token", creds.token)
        }.toString()
        val ts = client.nowSeconds()
        val bytes = client.postRaw(
            gatewayBase, "v2/delete_list", KugouProtocol.playlistAesEncrypt(sessionKey, payload),
            params = mapOf(
                "key" to KugouProtocol.paramsKey(ts),
                "last_area" to "gztx",
                "last_time" to ts.toString(),
                "p" to KugouProtocol.rsaEncryptPkcs1(portrait),
            ),
            device = dev,
            credentials = creds,
            router = "cloudlist.service.kugou.com",
            headers = mapOf("KG-TID" to KugouProtocol.CLOUDLIST_TID, "Content-Type" to "application/x-www-form-urlencoded"),
            clientTimeSeconds = ts,
        )
        // Success is an encrypted JSON envelope; gateway errors can still come back as plain JSON.
        val text = KugouProtocol.playlistAesDecrypt(sessionKey, bytes)
            ?: String(bytes, Charsets.UTF_8).takeIf { it.trimStart().startsWith("{") }
            ?: throw ApiException(ErrorKind.Server, userMessage = "酷狗未确认取消收藏，请稍后重试")
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw ApiException(ErrorKind.Server, userMessage = "酷狗返回了无法识别的取消收藏结果")
        val status = root.long("status").toInt()
        val errorCode = root.long("error_code", "err_code", "errcode").toInt()
        client.logEvent("KuGou v2/delete_list listId=$listId status=$status err=$errorCode")
        if (status != 1 && status != 200 && errorCode != 0) {
            val message = root.text("error", "error_msg", "errmsg", "msg", "info")
            throw ApiException(
                ErrorKind.Server, status,
                message.ifBlank { "酷狗未确认取消收藏，请稍后重试" },
            )
        }
        synchronized(this) {
            removeListIndexesLocked(listId)
        }
        mutablePlaylistRevision.value++
    }

    suspend fun addToPlaylist(listId: Int, songs: List<Song>) {
        if (songs.isEmpty()) return
        val expected = requireAccountSession()
        addToPlaylistInternal(listId, songs, expected)
    }

    private suspend fun addToPlaylistInternal(
        listId: Int,
        songs: List<Song>,
        expected: AccountSession,
        onChunkAdded: ((chunkSize: Int) -> Unit)? = null,
        onSongsAdded: ((List<Song>) -> Unit)? = null,
    ) {
        if (songs.isEmpty()) return
        ensureAccountSession(expected)
        val entries = songs.mapNotNull { song ->
            val ref = song.kugou ?: return@mapNotNull null
            if (ref.hash.isBlank()) return@mapNotNull null
            song to ref
        }
        if (entries.isEmpty()) throw ApiException(ErrorKind.NotFound, userMessage = "缺少酷狗歌曲信息，无法添加到歌单")
        var anyAdded = false
        val pinned = expected.device to expected.creds
        try {
            // `sort=0` inserts each request at the head of the playlist. Dispatch chunks from
            // back to front so multi-chunk batches preserve the caller's selected order [1..N].
            entries.chunked(PLAYLIST_TRACK_CHUNK_SIZE).asReversed().forEach { chunk ->
                currentCoroutineContext().ensureActive()
                ensureAccountSession(expected)
                val listVer = synchronized(this) {
                    ensureAccountSessionLocked(expected)
                    playlistVersions[listId] ?: 0
                }
                val body = buildJsonObject {
                    put("userid", expected.creds.userId.toString())
                    put("token", expected.creds.token)
                    put("listid", listId)
                    put("list_ver", listVer)
                    put("type", 0)
                    put("slow_upload", 0)
                    put("scene", "false;")
                    put("data", buildJsonArray {
                        chunk.forEach { (song, ref) ->
                            val displayName = listOf(song.artists, song.name)
                                .filter(String::isNotBlank)
                                .joinToString(" - ")
                                .ifBlank { song.name }
                            add(buildJsonObject {
                                put("number", 1)
                                put("name", displayName)
                                put("hash", ref.hash.lowercase())
                                put("size", 0)
                                // Request insertion at the head, matching the local liked-song cache.
                                put("sort", 0)
                                put("timelen", song.durationMs.coerceAtLeast(0L))
                                put("bitrate", 128)
                                put("album_id", ref.albumId.ifBlank { "0" })
                                put("mixsongid", ref.albumAudioId)
                            })
                        }
                    })
                }
                val data = cloudListPost("v6/add_song", body, pinnedSession = pinned).obj("data")
                anyAdded = true
                val newListVer = data.long("list_ver").toInt()
                val infoItems = data.array("info").mapNotNull { it as? JsonObject }
                val firstInfo = infoItems.firstOrNull()
                val firstFileId = firstInfo?.long("fileid", "file_id")?.toInt() ?: 0
                val firstCode = firstInfo?.takeIf { "code" in it }?.long("code")
                val firstMsg = firstInfo?.text("error", "error_msg", "errmsg", "msg").orEmpty()
                client.logEvent(
                    "KuGou v6/add_song result listId=$listId ver=$newListVer info=${infoItems.size} fileId=$firstFileId code=${firstCode ?: 1}" +
                        if (firstMsg.isNotBlank()) " msg=$firstMsg" else "",
                )
                synchronized(this) {
                    ensureAccountSessionLocked(expected)
                    if (newListVer > 0) playlistVersions[listId] = newListVer
                    if (listId == KugouProtocol.LIKED_LIST_ID) {
                        infoItems.forEach { item ->
                            val fileId = item.long("fileid", "file_id").toInt()
                            if (fileId <= 0) return@forEach
                            val respHash = item.text("hash")
                            val respMixId = item.long("mixsongid")
                            val matched = chunk.firstOrNull { (_, ref) ->
                                (respMixId > 0 && ref.albumAudioId == respMixId) ||
                                    (respHash.isNotBlank() && ref.hash.equals(respHash, ignoreCase = true))
                            }?.first
                            if (matched != null) likedFileIds[matched.id] = fileId
                        }
                        val addedSongs = chunk.map { (song, ref) ->
                            val fid = likedFileIds[song.id] ?: 0
                            if (fid > 0) song.copy(kugou = ref.copy(fileId = fid)) else song
                        }
                        likedCache = likedCache?.let { existing ->
                            val addedIds = addedSongs.map(Song::id).toSet()
                            val addedHashes = addedSongs.mapNotNull { it.kugou?.hash?.lowercase()?.takeIf(String::isNotBlank) }.toSet()
                            addedSongs + existing.filterNot {
                                it.id in addedIds || it.kugou?.hash?.lowercase() in addedHashes
                            }
                        }
                        val addedIds = addedSongs.map(Song::id).toSet()
                        mutableLiked.value = mutableLiked.value + addedIds
                        mutableKnownLikes.value = mutableKnownLikes.value + addedIds
                    }
                }
                onChunkAdded?.invoke(chunk.size)
                onSongsAdded?.invoke(chunk.map { it.first })
            }
        } finally {
            if (anyAdded && isSameAccountSession(expected)) mutablePlaylistRevision.value++
        }
    }

    suspend fun removeSongFromPlaylist(listId: Int, song: Song) {
        removeSongsFromPlaylist(listId, listOf(song))
    }

    suspend fun removeSongsFromPlaylist(listId: Int, songs: List<Song>) {
        if (songs.isEmpty()) return
        val expected = requireAccountSession()
        val direct = mutableListOf<Int>()
        val missing = mutableListOf<Song>()
        songs.forEach { song ->
            val fid = song.kugou?.fileId?.takeIf { it > 0 }
            if (fid != null) direct += fid else missing += song
        }
        val resolved = if (missing.isEmpty()) direct else {
            val playlistSongs = mutableListOf<Song>()
            var page = 1
            while (page <= 50) {
                currentCoroutineContext().ensureActive()
                ensureAccountSession(expected)
                val pageResult = userPlaylistPageInternal(listId, page = page, pageSize = 300, expected = expected)
                ensureAccountSession(expected)
                playlistSongs += pageResult.playlist.songs
                if (!pageResult.hasMore) break
                page++
            }
            direct + resolveKugouFileIds(playlistSongs, missing, direct.toSet())
        }
        ensureAccountSession(expected)
        val valid = resolved.filter { it > 0 }.distinct()
        if (valid.isEmpty()) throw ApiException(ErrorKind.NotFound)
        removeFromPlaylistInternal(listId, valid, expected)
    }

    suspend fun removeFromPlaylist(listId: Int, fileIds: List<Int>) {
        val valid = fileIds.filter { it > 0 }.distinct()
        if (valid.isEmpty()) return
        val expected = requireAccountSession()
        removeFromPlaylistInternal(listId, valid, expected)
    }

    private suspend fun removeFromPlaylistInternal(
        listId: Int,
        fileIds: List<Int>,
        expected: AccountSession,
        onChunkRemoved: ((chunkSize: Int) -> Unit)? = null,
        onChunkIdsRemoved: ((List<Int>) -> Unit)? = null,
    ) {
        val valid = fileIds.filter { it > 0 }.distinct()
        if (valid.isEmpty()) return
        ensureAccountSession(expected)
        var anyRemoved = false
        val pinned = expected.device to expected.creds
        try {
            valid.chunked(PLAYLIST_TRACK_CHUNK_SIZE).forEach { chunk ->
                currentCoroutineContext().ensureActive()
                ensureAccountSession(expected)
                val listVer = synchronized(this) {
                    ensureAccountSessionLocked(expected)
                    playlistVersions[listId] ?: 0
                }
                val body = buildJsonObject {
                    put("userid", expected.creds.userId)
                    put("token", expected.creds.token)
                    put("listid", listId)
                    put("list_ver", listVer)
                    put("type", 0)
                    put("data", buildJsonArray {
                        chunk.forEach { id -> add(buildJsonObject { put("fileid", id) }) }
                    })
                }
                val data = cloudListPost("v4/delete_songs", body, pinnedSession = pinned).obj("data")
                anyRemoved = true
                val newListVer = data.long("list_ver").toInt()
                val chunkSet = chunk.toSet()
                synchronized(this) {
                    ensureAccountSessionLocked(expected)
                    if (newListVer > 0) playlistVersions[listId] = newListVer
                    if (listId == KugouProtocol.LIKED_LIST_ID) {
                        likedCache = likedCache?.filterNot { it.kugou?.fileId in chunkSet }
                        likedFileIds.entries.removeAll { it.value in chunkSet }
                    }
                }
                onChunkRemoved?.invoke(chunk.size)
                onChunkIdsRemoved?.invoke(chunk)
            }
        } finally {
            if (anyRemoved && isSameAccountSession(expected)) mutablePlaylistRevision.value++
        }
    }

    // ---- discovery & catalog ----

    suspend fun daily(): Daily {
        val data = gateway("everydayrec.service/v2/everyday_song_recommend", mapOf("platform" to "android")).obj("data")
        val songs = KugouParsing.songs(data.array("song_list"))
        return Daily(songs = songs, forYou = songs.drop(10), artists = songs.map { it.artists }.filter(String::isNotBlank).distinct().take(12))
    }

    /** Fetch KuGou "猜你喜欢" modes & scene pools (`SceneModeListProtocol`, with built-in defaults fallback). */
    suspend fun personalFmCatalog(): RoamingCatalog {
        val (dev, creds) = snapshot()
        val ts = client.nowSeconds()
        val body = buildJsonObject {
            put("userid", creds?.userId ?: 0L)
            put("area_code", "1")
            put("mid", dev.mid)
            put("platform", "android")
            put("clientver", KugouProtocol.CLIENT_VERSION.toInt())
            put("uuid", dev.mid)
            put("clienttime", ts.toString())
            put("recall_type", "scene_id")
            put("pagesize", 50)
            put("page", 1)
            put("appid", KugouProtocol.APP_ID.toLong())
            put("module_id", 15)
            put("ky_extra", buildJsonArray {
                add(buildJsonObject { put("key", "show_type"); put("val", "1") })
            })
        }
        val queryParams = mapOf(
            "area_code" to "1",
            "debug_mode" to "2",
            "module_id" to "15",
            "module_key" to "pfm_scene_list",
            "platform" to "android",
            "serverid" to "2006",
            "servertime" to ts.toString(),
        )
        val root = gatewayPostJson("kyproxyrec/v2/client/pfm_scene_list_new", body, queryParams,
            clientTimeSeconds = ts)
        return KugouParsing.parseRoamingCatalog(root)
    }

    /** Fetch recommended tracks for the given KuGou `song_pool_id` (`persnfm.service/personal_recommend`). */
    suspend fun personalFmSongs(
        songPoolId: Int = 0,
        excludedHashes: List<String> = emptyList(),
        excludedIds: List<Long> = emptyList(),
    ): List<Song> {
        val expectedIdentity = audioIdentity
        val (dev, creds) = snapshot()
        val hashList = excludedHashes.asSequence().filter(String::isNotBlank).distinct().toList().takeLast(30)
        val uInfo = creds?.token?.takeIf(String::isNotBlank)?.let(KugouProtocol::personalFmUserInfo).orEmpty()

        repeat(2) {
            val ts = client.nowSeconds()
            var action = "login"
            var markList = ""
            var curMark = ""
            var lastHash = ""
            var lastSongId = 0L
            synchronized(this) {
                action = when {
                    !personalFmInitialized -> "login"
                    songPoolId != personalFmLastPoolId -> "change_song_pool"
                    else -> "play"
                }
                markList = personalFmMarkList
                curMark = personalFmCurMark
                lastHash = personalFmLastHash
                lastSongId = personalFmLastSongId
            }
            val effectiveHash = lastHash.ifBlank { hashList.lastOrNull().orEmpty() }
            val body = buildJsonObject {
                put("appid", KugouProtocol.APP_ID)
                put("clientver", KugouProtocol.CLIENT_VERSION)
                put("platform", "android")
                put("mid", dev.mid)
                put("clienttime", ts.toString())
                put("key", KugouProtocol.commentKey(ts))
                put("userid", creds?.userId ?: 0L)
                if (creds != null) {
                    put("kguid", creds.userId)
                    if (creds.token.isNotBlank()) put("token", creds.token)
                    if (uInfo.isNotBlank()) put("u_info", uInfo)
                    if (creds.vipType > 0) put("vip_type", creds.vipType)
                }
                put("area_code", "1")
                put("action", action)
                put("module_id", 1)
                put("playlist_ver", 2)
                put("mark_list", markList)
                put("hash_like_list", hashList.joinToString("-"))
                put("callerid", "0")
                put("song_pool_id", songPoolId)
                put("peak_mode", "0")
                put("mode", "normal")
                put("active_swtich", "off")
                put("item_is_long_audio", 0)
                put("fresh_mode", 0)
                put("recommend_source_locked", "0")
                put("rec_song_version", 1)
                if (action == "play" || action == "change_song_pool") {
                    put("remain_songcnt", 0)
                    put("playtime", 0)
                    if (action == "play") put("is_overplay", 1)
                    if (effectiveHash.isNotBlank()) put("hash", effectiveHash)
                    if (lastSongId > 0L) put("songid", lastSongId)
                    if (curMark.isNotBlank()) put("cur_mark", curMark)
                }
            }
            val root = gatewayPostJson(
                path = "persnfm.service/personal_recommend",
                body = body,
                params = mapOf("fakem" to ""),
                clientTimeSeconds = ts,
                includeAuth = false,
                maxSignatureBodyBytes = 256,
            )
            val data = root.obj("data")
            val rawItems = data.array("song_list")
            val firstItem = rawItems.firstOrNull() as? JsonObject
            val nextMark = data.text("mark_list")
            val nextCurMark = data.text("cur_mark")
            val nextHash = firstItem.text("hash", "hash_128").uppercase()
            val nextSongId = firstItem.long("songid", "scid", "mixsongid")
            if (audioIdentity != expectedIdentity) return emptyList()
            synchronized(this) {
                personalFmInitialized = true
                personalFmLastPoolId = songPoolId
                if (nextMark.isNotBlank()) personalFmMarkList = nextMark
                if (nextCurMark.isNotBlank()) personalFmCurMark = nextCurMark
                if (nextHash.isNotBlank()) personalFmLastHash = nextHash
                if (nextSongId > 0L) personalFmLastSongId = nextSongId
            }
            val parsed = KugouParsing.songs(rawItems)
            val fresh = parsed.filterNot { it.id in excludedIds }
            if (fresh.isNotEmpty()) return fresh
            if (parsed.isEmpty()) return if (songPoolId == 0) fallbackRadio(excludedIds) else emptyList()
        }
        return if (songPoolId == 0) fallbackRadio(excludedIds) else emptyList()
    }

    suspend fun radio(excluded: List<Long> = emptyList()): List<Song> =
        runCatching { personalFmSongs(songPoolId = 0, excludedIds = excluded) }
            .getOrElse { fallbackRadio(excluded) }

    private suspend fun fallbackRadio(excluded: List<Long>): List<Song> {
        val dailySongs = runCatching { daily().songs }.getOrDefault(emptyList())
        val fresh = dailySongs.filterNot { it.id in excluded }
        if (fresh.isNotEmpty()) return fresh.shuffled()
        return newSongs().filterNot { it.id in excluded }.shuffled()
    }

    suspend fun categories(): List<KugouCategory> =
        mobile("api/v3/tag/recommend", mapOf("showtype" to "3", "apiver" to "2", "plat" to "0"))
            .obj("data").array("info").mapNotNull { (it as? JsonObject)?.let(KugouParsing::category) }

    suspend fun categoryPlaylists(tagId: String = "0", offset: Int = 0, limit: Int = PAGE_SIZE): KugouPlaylistPage {
        val page = (offset / limit.coerceAtLeast(1) + 1).toString()
        val data = mobile("api/v3/tag/specialList", mapOf(
            "tagid" to tagId.ifBlank { "0" },
            "page" to page,
            "pagesize" to limit.coerceIn(1, 50).toString(),
            "sort" to "5",
            "plat" to "0",
            "ugc" to "1",
        )).obj("data")
        val playlists = data.array("info").mapNotNull { (it as? JsonObject)?.let(KugouParsing::tagPlaylist) }
        val total = data.long("total").toInt().coerceAtLeast(playlists.size)
        return KugouPlaylistPage(playlists = playlists, total = total, hasMore = offset + playlists.size < total && playlists.isNotEmpty())
    }

    suspend fun recommendedPlaylists(limit: Int = 12): List<Playlist> =
        categoryPlaylists(tagId = "0", offset = 0, limit = limit).playlists

    suspend fun ranks(): List<KugouRank> = mobile("api/v3/rank/list", mapOf("withsong" to "0", "plat" to "2"))
        .obj("data").array("info").mapNotNull { (it as? JsonObject)?.let(KugouParsing::rank) }

    suspend fun rankSongs(id: String, offset: Int = 0): KugouSongPage {
        val data = mobile("api/v3/rank/song", mapOf("rankid" to id, "page" to (offset / PAGE_SIZE + 1).toString(),
            "pagesize" to PAGE_SIZE.toString(), "volid" to "", "json" to "true")).obj("data")
        val total = data.long("total").toInt()
        return KugouSongPage(KugouParsing.songs(data.array("info")), total, offset + PAGE_SIZE < total)
    }

    suspend fun newSongs(): List<Song> = KugouParsing.songs(mobile("api/v3/rank/newsong", mapOf("page" to "1", "pagesize" to "30"))
        .obj("data").array("info"))

    suspend fun playlist(id: String, offset: Int = 0): Playlist {
        val info = mobile("api/v3/special/info", mapOf("specialid" to id)).obj("data")
        val songs = mobile("api/v3/special/song", mapOf("specialid" to id, "page" to (offset / PAGE_SIZE + 1).toString(),
            "pagesize" to PAGE_SIZE.toString(), "plat" to "0", "version" to "8000")).obj("data")
        val suid = info.long("suid", "userid")
        val slid = info.long("slid").takeIf { it > 0 } ?: (id.toLongOrNull() ?: 0L)
        val globalSpecialId = info.text("global_specialid", "global_collection_id", "gid")
        synchronized(this) {
            specialCollectMeta[id] = SpecialCollectMeta(id, suid, slid, globalSpecialId)
        }
        val loggedIn = state.value.loggedIn
        if (loggedIn) ensurePlaylistsSynced()
        val matchedListId = if (loggedIn) synchronized(this) {
            collectKeysFor(id, suid, slid, globalSpecialId).firstNotNullOfOrNull { collectedKeyToListId[it] }
        } else null
        val owned = loggedIn && suid > 0L && suid == state.value.userId
        val entry = KugouCatalogEntry(id, info.text("specialname").ifBlank { "酷狗歌单" }, KugouParsing.cover(info.text("imgurl")),
            info.text("nickname"), "playlist", info.long("songcount").toInt())
        return KugouParsing.playlistModel(entry.copy(count = maxOf(entry.count, songs.long("total").toInt())),
            KugouParsing.songs(songs.array("info")), info.text("intro")).copy(
            ownerId = suid,
            nativeOwned = owned,
            nativeSubscribed = matchedListId != null,
            nativeSubscriptionKnown = loggedIn,
        )
    }

    suspend fun playlistSongs(id: String, offset: Int): KugouSongPage {
        val data = mobile("api/v3/special/song", mapOf("specialid" to id, "page" to (offset / PAGE_SIZE + 1).toString(),
            "pagesize" to PAGE_SIZE.toString(), "plat" to "0", "version" to "8000")).obj("data")
        val total = data.long("total").toInt()
        return KugouSongPage(KugouParsing.songs(data.array("info")), total, offset + PAGE_SIZE < total)
    }

    suspend fun album(id: String): KugouAlbumDetail {
        val info = mobile("api/v3/album/info", mapOf("albumid" to id)).obj("data")
        val name = info.text("albumname")
        val cleanId = id.takeIf { it.isNotBlank() && it != "0" }.orEmpty()
        val songs = KugouParsing.songs(mobile("api/v3/album/song", mapOf("albumid" to id, "page" to "1", "pagesize" to "200")).obj("data").array("info"))
            .map { song ->
                val withAlbum = if (song.album.isBlank()) song.copy(album = name) else song
                val withIds = withAlbum.copy(
                    albumId = id.toLongOrNull() ?: withAlbum.albumId,
                    kugou = withAlbum.kugou?.let { ref ->
                        if (ref.albumId.isBlank() && cleanId.isNotBlank()) ref.copy(albumId = cleanId) else ref
                    },
                )
                withIds
            }
        val entry = KugouCatalogEntry(id, name, KugouParsing.cover(info.text("imgurl")), info.text("singername"), "album", songs.size)
        return KugouAlbumDetail(entry, info.text("intro"), songs)
    }

    suspend fun artist(id: String, offset: Int = 0): KugouArtistDetail {
        val pageNumber = (offset / PAGE_SIZE + 1).toString()
        val union = runCatching {
            gateway(
                path = "openapi/v2/union/author/audios",
                params = mapOf(
                    "author_id" to id,
                    "area_code" to "1",
                    "need_song_list" to "1",
                    "sort" to "1",
                    "page" to pageNumber,
                    "pagesize" to PAGE_SIZE.toString(),
                    "replace_api_version" to "1",
                    "mvdata_need" to "1",
                    "show_audio_honor" to "1",
                    "show_audio_tag" to "1",
                    "show_medal" to "1",
                    "replace_need" to "1",
                    "show_dycover" to "1",
                    "show_ring_num" to "1",
                ),
                check = false,
            )
        }.getOrNull()?.let { KugouParsing.unionArtistDetail(id, it, PAGE_SIZE, offset) }
        if (union != null && (union.songs.isNotEmpty() || offset > 0)) {
            if (offset == 0) synchronized(this) { artistCache[id] = union }
            return union
        }

        val info = runCatching {
            val v6 = gateway(
                path = "ocean/v6/singer/info",
                params = mapOf(
                    "singerid" to id,
                    "with_listener_index" to "1",
                    "plat" to "0",
                    "version" to KugouProtocol.CLIENT_VERSION,
                ),
                check = false,
            ).obj("data")
            if (v6 != null && v6.text("singername").isNotBlank()) v6 else null
        }.getOrNull() ?: mobile("api/v3/singer/info", mapOf("singerid" to id)).obj("data")

        val songPage = mobile("api/v3/singer/song", mapOf(
            "singerid" to id,
            "page" to pageNumber,
            "pagesize" to PAGE_SIZE.toString(),
            "sorttype" to "0",
        )).obj("data")
        val total = songPage.long("total").toInt()
        val songs = KugouParsing.songs(songPage.array("info"))
        val detail = KugouArtistDetail(
            id = id,
            name = info.text("singername").ifBlank { union?.name.orEmpty() },
            cover = KugouParsing.cover(info.text("imgurl")).ifBlank { union?.cover.orEmpty() },
            intro = info.text("intro").ifBlank { union?.intro.orEmpty() },
            songCount = maxOf(info.long("songcount").toInt(), union?.songCount ?: 0),
            albumCount = maxOf(info.long("albumcount").toInt(), union?.albumCount ?: 0),
            songs = songs,
            hasMoreSongs = offset + PAGE_SIZE < total && songs.isNotEmpty(),
            mvCount = maxOf(info.long("mvcount").toInt(), union?.mvCount ?: 0),
            alias = info.text("alias").ifBlank { union?.alias.orEmpty() },
            briefDesc = info.text("profile").ifBlank { info.text("intro") }.ifBlank { union?.briefDesc.orEmpty() },
            fansCount = maxOf(info.long("fanscount"), union?.fansCount ?: 0L),
        )
        if (offset == 0 && detail.name.isNotBlank()) synchronized(this) { artistCache[id] = detail }
        return detail
    }

    suspend fun artistAlbumPage(id: String, offset: Int = 0, order: String = "time", limit: Int = PAGE_SIZE): KugouArtistAlbumsPage {
        val pageSize = limit.coerceIn(1, 50)
        val page = (offset / pageSize + 1).toString()
        val sort = if (order == "hot") "2" else "1"
        val v6Data = runCatching {
            gateway(
                path = "ocean/v6/singer/album",
                params = mapOf(
                    "singerid" to id,
                    "category" to "",
                    "show_album_tag" to "1",
                    "page" to page,
                    "pagesize" to pageSize.toString(),
                    "area_code" to "1",
                    "plat" to "0",
                    "version" to KugouProtocol.CLIENT_VERSION,
                    "sort" to sort,
                ),
                check = false,
            ).obj("data")
        }.getOrNull()
        val data = if (v6Data != null && v6Data.array("info").isNotEmpty()) v6Data
        else mobile(
            "api/v3/singer/album",
            mapOf("singerid" to id, "page" to page, "pagesize" to pageSize.toString(), "sort" to sort),
        ).obj("data")
        val albums = data.array("info").mapNotNull { (it as? JsonObject)?.let(KugouParsing::artistAlbum) }
        val total = data.long("total").toInt().coerceAtLeast(offset + albums.size)
        return KugouArtistAlbumsPage(
            albums = albums,
            total = total,
            hasMore = albums.isNotEmpty() && offset + albums.size < total,
        )
    }

    suspend fun artistAlbums(id: String, offset: Int = 0): List<KugouCatalogEntry> =
        mobile("api/v3/singer/album", mapOf("singerid" to id, "page" to (offset / PAGE_SIZE + 1).toString(), "pagesize" to PAGE_SIZE.toString()))
            .obj("data").array("info").mapNotNull { (it as? JsonObject)?.let(KugouParsing::album) }

    suspend fun artistProfileAndBio(id: String): KugouArtistProfilePage {
        val cached = synchronized(this) { artistCache[id] }
        val authorIdLong = id.toLongOrNull() ?: 0L
        val introRoot = runCatching {
            val body = buildJsonObject {
                put("data", buildJsonArray {
                    add(buildJsonObject { put("author_id", authorIdLong) })
                })
                put("query", "authorPage")
            }
            gatewayPostJson("kmrservicep2/v2/author", body, check = false)
        }.getOrNull() ?: JsonObject(emptyMap())
        val fallback = cached ?: runCatching { artist(id, 0) }.getOrNull()
        return KugouParsing.artistIntroProfile(introRoot, fallback)
            ?: KugouArtistProfilePage(ArtistProfile(), ArtistBiography())
    }

    suspend fun similarArtists(id: String): List<CatalogEntry> {
        val root = runCatching {
            gatewayPostJson(
                path = "singlecardrec.service/similar_singer_recommend",
                body = JsonObject(emptyMap()),
                params = mapOf(
                    "platform" to "android",
                    "area_code" to "1",
                    "card_id" to "2001",
                    "sg_tagid" to "",
                    "singer_id" to id,
                ),
                check = false,
            )
        }.getOrNull() ?: return emptyList()
        return KugouParsing.similarArtists(root, id)
    }

    private fun playableUrl(value: JsonElement?): String? = when (value) {
        is JsonArray -> value.firstNotNullOfOrNull { playableUrl(it) }
        is JsonPrimitive -> value.contentOrNull?.takeIf { it.startsWith("http") }
        else -> null
    }

    private data class SpecialCollectMeta(
        val specialId: String,
        val creatorUid: Long,
        val createListId: Long,
        val globalSpecialId: String,
    )

    private companion object {
        const val PAGE_SIZE = 30
        const val PLAYLIST_TRACK_CHUNK_SIZE = 100
        const val UNAVAILABLE = "酷狗未提供完整播放地址，VIP 歌曲请先在“我的”页面登录酷狗账号"
        /** The one tier the tracker refuses, rather than demotes, when a song has no such file. */
        const val REFUSED_WITHOUT_DEMOTION = "super"
        val KUGOU_HASH = Regex("[0-9A-F]{32}")
        val PRIVILEGE_QUALITIES = listOf(
            "128", "320", "flac", "high", "dolby", "dolby2_448k", "dolby2_1500k",
            "viper_atmos", "viper_tape", "viper_clear",
        )
    }
}

/**
 * Matches [targets] without direct `fileId`s against [playlistSongs], consuming each entry's
 * `fileId` at most once (and skipping any IDs in [alreadyClaimed]) so duplicate tracks resolve
 * to distinct playlist entries.
 */
internal fun resolveKugouFileIds(
    playlistSongs: List<Song>,
    targets: List<Song>,
    alreadyClaimed: Set<Int> = emptySet(),
): List<Int> {
    if (targets.isEmpty()) return emptyList()
    val claimed = alreadyClaimed.toMutableSet()
    val resolved = ArrayList<Int>(targets.size)
    targets.forEach { target ->
        val targetHash = target.kugou?.hash?.takeIf(String::isNotBlank)
        val match = playlistSongs.firstOrNull { candidate ->
            val fid = candidate.kugou?.fileId ?: 0
            fid > 0 && fid !in claimed && (
                candidate.id == target.id ||
                    (targetHash != null && candidate.kugou?.hash.equals(targetHash, ignoreCase = true))
                )
        }?.kugou?.fileId
        if (match != null && claimed.add(match)) {
            resolved += match
        }
    }
    return resolved
}
