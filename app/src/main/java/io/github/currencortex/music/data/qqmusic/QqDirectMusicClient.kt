package io.github.currencortex.music.data.qqmusic

import android.content.Context
import android.os.Build
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.feature.lyrics.data.QqLyricsDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Direct client for the same TME CGI endpoints used by the QQ Music Android application.
 *
 * No CurrentMusic account token or proxy response format is involved here. Public metadata uses
 * musicu.fcg; QR authorization and playback rights use the credentials returned by Tencent.
 */
class QqDirectMusicClient(
    baseClient: OkHttpClient = ApiClient.defaultHttpClient(),
    private val log: (String) -> Unit = {},
    deviceGuid: String? = null,
    private val cgiUrl: String = CGI,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val defaultStreamOrigins: List<String> = DEFAULT_STREAM_ORIGINS,
    private val playbackTimeoutMillis: Long = 12_000,
    private val playbackCandidateTimeoutMillis: Long = 4_000,
    private val legacyLyricUrl: String = LEGACY_LYRIC_URL,
    private val lyricPrimaryTimeoutMillis: Long = 4_000,
) {
    private companion object {
        const val CGI = "https://u.y.qq.com/cgi-bin/musicu.fcg"
        const val LEGACY_LYRIC_URL = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg"
        const val APP_VERSION = 7658
        const val ANDROID_APP_VERSION = 14_090_008
        const val RECENTLY_PLAYED_LIMIT = 100
        const val PROACTIVE_REFRESH_INTERVAL_SECONDS = 6 * 60 * 60L
        const val FALLBACK_QIMEI36 = "6c9d3cd110abca9b16311cee10001e717614"
        const val DEFAULT_GUID = "abcdef1234567890abcdef1234567890"
        const val STREAM_ORIGIN = "https://isure.stream.qqmusic.qq.com/"
        const val DL_STREAM_ORIGIN = "https://dl.stream.qqmusic.qq.com/"
        val FALLBACK_STREAM_ORIGINS = listOf(
            DL_STREAM_ORIGIN,
            "https://aqqmusic.tc.qq.com/",
            "https://ws.stream.qqmusic.qq.com/",
        )
        val DEFAULT_STREAM_ORIGINS = listOf(STREAM_ORIGIN) + FALLBACK_STREAM_ORIGINS
        const val CDN_DISPATCH_TTL_MS = 30 * 60 * 1000L
        const val MAX_CDN_DISPATCH_ORIGINS = 2
        const val MAX_STREAM_ORIGINS_PER_CANDIDATE = 8
        const val VKEY_NO_RIGHTS = 104003
        /** QQ refuses vkey batches with `msg` "<ip>;invalidq;" when the playback ticket is rejected. */
        const val VKEY_SESSION_REJECTED = 104009
        const val VKEY_REJECTED_MESSAGE = "QQ 音乐拒绝了当前网络或登录会话（104009），请重新扫码登录 QQ 音乐或切换网络后重试"
        const val USER_AGENT = "QQMusic 2005000982(android 15) (Phone)"
        const val ANDROID_USER_AGENT = "QQMusic 14090008(android 10)"
        val JSON = "application/json; charset=utf-8".toMediaType()
        val PLAIN_TEXT = "text/plain; charset=utf-8".toMediaType()
        val REQUEST_KEY = byteArrayOf(
            -67, 48, 95, 16, -48, -1, 116, -74, -17, 84, -38, -72, 53, -75, -31, -49,
        )
        val RESPONSE_XOR = byteArrayOf(
            122, 63, -116, 29, 94, -101, 47, 10, 108, 77, 126, -117, 31, 58, 92, -99, 14, 43, 111, 74, -127,
        )
        val SIGN_SCRAMBLE = intArrayOf(
            89, 39, 179, 150, 218, 82, 58, 252, 177, 52, 186, 123, 120, 64, 242, 133, 143, 161, 121, 179,
        )
        val PTUI = Regex("""ptuiCB\((.*)\)\s*;?\s*$""", RegexOption.DOT_MATCHES_ALL)
        val QUOTED = Regex("""'((?:\\.|[^'])*)'""")
        const val QQ_OAUTH_URL = "https://graph.qq.com/oauth2.0/authorize"
        const val QQ_OAUTH_REDIRECT = "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/"
        val WX_UUID = Regex("""uuid=(.+?)\"""")
        val WX_STATUS = Regex("""window\.wx_errcode=(\d+);window\.wx_code='([^']*)'""")
    }

    private data class DirectCredential(
        val musicId: Long,
        val stringMusicId: String,
        val musicKey: String,
        val encryptUin: String,
        val loginType: Int,
        val openId: String = "",
        val refreshToken: String = "",
        val accessToken: String = "",
        val expiredAt: Long = 0,
        val unionId: String = "",
        val refreshKey: String = "",
        val loginMethod: Int = 0,
        val musickeyCreateTime: Long = 0,
        val refreshedAt: Long = 0,
    ) {
        val valid get() = musicId > 0 && musicKey.isNotBlank()
        val canRefresh get() = valid && (refreshKey.isNotBlank() || refreshToken.isNotBlank())

        fun effectiveLoginMethod(): Int = when {
            loginMethod > 0 -> loginMethod
            loginType == 1 -> 1
            else -> 2
        }

        fun needsProactiveRefresh(nowSeconds: Long): Boolean {
            if (!canRefresh) return false
            val referenceTime = maxOf(refreshedAt, musickeyCreateTime)
            return nowSeconds - referenceTime >= PROACTIVE_REFRESH_INTERVAL_SECONDS
        }

        fun mergeWith(previous: DirectCredential, nowSeconds: Long): DirectCredential = copy(
            musicId = if (musicId > 0) musicId else previous.musicId,
            stringMusicId = stringMusicId.ifBlank { previous.stringMusicId },
            encryptUin = encryptUin.ifBlank { previous.encryptUin },
            loginType = if (loginType > 0) loginType else previous.loginType,
            openId = openId.ifBlank { previous.openId },
            refreshToken = refreshToken.ifBlank { previous.refreshToken },
            accessToken = accessToken.ifBlank { previous.accessToken },
            expiredAt = if (expiredAt > 0) expiredAt else previous.expiredAt,
            unionId = unionId.ifBlank { previous.unionId },
            refreshKey = refreshKey.ifBlank { previous.refreshKey },
            loginMethod = if (loginMethod > 0) loginMethod else previous.loginMethod,
            musickeyCreateTime = if (musickeyCreateTime > 0) musickeyCreateTime else nowSeconds,
            refreshedAt = nowSeconds,
        )

        fun encode(): String = buildJsonObject {
            put("musicid", musicId)
            put("str_musicid", stringMusicId.ifBlank { musicId.toString() })
            put("musickey", musicKey)
            put("encryptUin", encryptUin)
            put("loginType", loginType)
            put("openid", openId)
            put("refresh_token", refreshToken)
            put("access_token", accessToken)
            put("expired_at", expiredAt)
            put("unionid", unionId)
            put("refresh_key", refreshKey)
            put("loginMethod", loginMethod)
            put("musickeyCreateTime", musickeyCreateTime)
            put("refreshedAt", refreshedAt)
        }.toString()

        fun profile(): JsonObject = buildJsonObject {
            put("musicid", musicId)
            put("uin", stringMusicId.ifBlank { musicId.toString() })
            put("encryptUin", encryptUin)
        }

        fun cookieHeader(): String? = qqAuthCookieHeader(
            stringMusicId.ifBlank { musicId.toString() },
            musicKey,
            loginType,
            openId,
            refreshToken,
            unionId,
            refreshKey,
            accessToken,
            musickeyCreateTime,
        )

        companion object {
            fun parse(raw: String?): DirectCredential? {
                if (raw.isNullOrBlank()) return null
                val json = runCatching { ApiJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
                return fromJson(json)
            }

            fun fromJson(
                value: JsonObject,
                defaultLoginType: Int = 2,
                defaultLoginMethod: Int = 0,
                nowSeconds: Long = 0,
            ): DirectCredential? {
                val data = (value["data"] as? JsonObject) ?: value
                val id = data.firstLong("musicid", "musicId", "uin", "qq")
                val key = data.firstText("musickey", "musicKey", "qqmusic_key", "authst")
                if (id <= 0 || key.isBlank()) return null
                val login = data.firstLong("loginType", "tmeLoginType").toInt().takeIf { it > 0 } ?: defaultLoginType
                val method = data.firstLong("loginMethod", "tmeLoginMethod").toInt().takeIf { it > 0 }
                    ?: defaultLoginMethod
                val createTime = data.firstLong("musickeyCreateTime", "musickey_create_time")
                    .takeIf { it > 0 } ?: nowSeconds
                val refreshed = data.firstLong("refreshedAt", "refreshed_at")
                    .takeIf { it > 0 } ?: createTime
                return DirectCredential(
                    musicId = id,
                    stringMusicId = data.firstText("str_musicid", "strMusicId", "uin", "qq")
                        .ifBlank { id.toString() },
                    musicKey = key,
                    encryptUin = data.firstText("encryptUin", "encrypt_uin"),
                    loginType = login,
                    openId = data.firstText("openid", "openId"),
                    refreshToken = data.firstText("refresh_token", "refreshToken"),
                    accessToken = data.firstText("access_token", "accessToken"),
                    expiredAt = data.firstLong("expired_at", "expiredAt", "expired_in"),
                    unionId = data.firstText("unionid", "unionId"),
                    refreshKey = data.firstText("refresh_key", "refreshKey"),
                    loginMethod = method,
                    musickeyCreateTime = createTime,
                    refreshedAt = refreshed,
                )
            }
        }
    }

    private class QrSession(
        val channel: String,
        val secret: String,
        val image: ByteArray,
        val mime: String,
        val cookieJar: MemoryCookieJar,
        val client: OkHttpClient,
        val createdAt: Long = System.currentTimeMillis(),
    ) {
        @Volatile var subscription: QqMusicQrSubscription? = null
    }

    private data class PlaylistAttempt(
        val query: Map<String, String>,
        val aiDissInfo: Boolean,
        val mobileAi: Boolean,
        val compactAuthComm: Boolean,
        val useCredential: Boolean,
    )

    private val sessions = ConcurrentHashMap<String, QrSession>()
    private val ownedPlaylistDirectories = ConcurrentHashMap<String, String>()
    /**
     * Playback guid sent with vkey requests. QQ rejects the well-known placeholder values
     * (`abcdef…`, `1234567890`) as `invalidq`, and a guid that changes on every launch makes the
     * account look like a new device, so callers persist one per install.
     */
    private val playbackGuid: String = deviceGuid?.trim()?.lowercase()
        ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: DEFAULT_GUID
    private val http = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()
    /** Follows CDN redirects; used only for the short playback URL availability probe. */
    private val streamProbe = http.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val cgiCookieJar = MemoryCookieJar()
    private val cgiHttp = http.newBuilder().cookieJar(cgiCookieJar).build()
    /** Short-timeout cookie-free client for preferred PlayLyricInfo so stalls fall back promptly. */
    private val lyricCgiHttp = run {
        val timeoutMs = lyricPrimaryTimeoutMillis.coerceAtLeast(100L)
        baseClient.newBuilder()
            .connectTimeout(minOf(3_000L, timeoutMs), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
    private data class AndroidDevice(
        val openUdid: String,
        val androidId: String,
        val osRelease: String,
        val model: String,
        val sdk: Int,
        val fingerprint: String,
    )
    private data class AndroidSession(val uid: String, val sid: String)
    private val androidDevice by lazy {
        AndroidDevice(
            openUdid = playbackGuid,
            androidId = runCatching {
                Build.FINGERPRINT.orEmpty().hashCode().toUInt().toString(16).padStart(16, '0')
            }.getOrDefault("0000000000000000"),
            osRelease = runCatching { Build.VERSION.RELEASE.orEmpty() }.getOrDefault(""),
            model = runCatching { Build.MODEL.orEmpty() }.getOrDefault(""),
            sdk = runCatching { Build.VERSION.SDK_INT }.getOrDefault(0),
            fingerprint = runCatching { Build.FINGERPRINT.orEmpty() }.getOrDefault(""),
        )
    }
    @Volatile private var androidSession: AndroidSession? = null
    @Volatile private var androidSessionAt = 0L
    @Volatile private var preferredStreamOrigin: String? = null
    @Volatile private var dispatchedStreamOrigins: List<String> = emptyList()
    @Volatile private var dispatchedStreamOriginsAt = 0L

    fun isCredential(raw: String?): Boolean = DirectCredential.parse(raw)?.valid == true
    fun credentialUin(raw: String?): String = DirectCredential.parse(raw)?.let {
        it.stringMusicId.ifBlank { it.musicId.toString() }
    }.orEmpty()
    fun needsProactiveRefresh(raw: String?): Boolean =
        DirectCredential.parse(raw)?.needsProactiveRefresh(clockMillis() / 1_000) == true
    fun canRefresh(raw: String?): Boolean = DirectCredential.parse(raw)?.canRefresh == true

    suspend fun call(path: String, query: Map<String, String>, body: JsonObject?,
        method: String, requiresSession: Boolean, login: Boolean, qr: Boolean): JsonObject =
        withContext(Dispatchers.IO) {
            val credential = DirectCredential.parse(query["credential"])
            if (requiresSession && credential?.valid != true)
                throw ApiException(ErrorKind.Forbidden, userMessage = "请先登录 QQ 音乐")
            val rawRoute = path.trim('/')
            val route = rawRoute.removePrefix("native/")
            when {
                route == "login/channels" -> channels()
                route == "login/phone/code" -> sendPhoneAuthCode(body ?: buildJsonObject {})
                route == "login/phone/verify" -> loginWithPhone(body ?: buildJsonObject {})
                route == "login/qr/key" -> qrKey(body?.firstText("channel").orEmpty())
                route == "login/qr/create" -> qrImage(body?.firstText("key").orEmpty())
                route == "login/qr/check" -> qrCheck(body?.firstText("key").orEmpty())
                route == "login/qr/cancel" -> {
                    sessions.remove(body?.firstText("key").orEmpty())?.subscription?.close()
                    wrapped(buildJsonObject { put("cancelled", true) })
                }
                route == "login/status" -> loginStatus(requireNotNull(credential))
                route == "login/refresh" -> refresh(requireNotNull(credential))
                route == "logout" -> {
                    runCatching {
                        cgi("music.login.LoginServer", "Logout", buildJsonObject {}, requireNotNull(credential),
                            extraComm = buildJsonObject { put("tmeLoginType", credential.loginType) })
                    }
                    wrapped(buildJsonObject { put("loggedOut", true) })
                }
                route == "search" -> search(query)
                route == "search/suggest" -> suggestions(query)
                route == "search/hot" -> hotSearch()
                route == "song/detail" -> songDetail(query)
                route == "song/dynamic/cover" -> songDynamicCover(query, credential)
                route == "song/qualities" -> songQualities(query)
                route == "song/favorite-count" -> songFavoriteCount(query)
                route == "song/url" -> songUrl(query, credential)
                route == "lyric" -> lyric(query)
                route == "playlist" -> playlist(query)
                rawRoute.startsWith("native/getSongListDetail/") -> playlist(
                    mapOf("id" to rawRoute.substringAfterLast('/')), rawFull = true)
                route == "user/playlist-detail" -> {
                    val id = query["tid"].orEmpty()
                    val directory = ownedPlaylistDirectories[id]
                    playlist(buildMap {
                        put("id", id)
                        directory?.let { put("dirid", it) }
                        val userCredential = requireNotNull(credential)
                        put("encryptUin", userCredential.encryptUin)
                    }, rawFull = false, credential)
                }
                route == "user/playlist" -> userPlaylists(requireNotNull(credential))
                route == "user/liked-songs" -> likedSongs(requireNotNull(credential), query)
                route == "user/subscription-status" -> subscriptionStatus(
                    requireNotNull(credential), query)
                route == "user/song/like" -> changeSongLike(
                    requireNotNull(credential), body ?: buildJsonObject {})
                route == "user/playlist/create" -> createPlaylist(
                    requireNotNull(credential), body ?: buildJsonObject {})
                route == "user/playlist/delete" -> deletePlaylist(
                    requireNotNull(credential), body ?: buildJsonObject {})
                route == "user/playlist/rename" -> renamePlaylist(
                    requireNotNull(credential), body ?: buildJsonObject {})
                route == "user/playlist/tracks" -> editPlaylistTracks(
                    requireNotNull(credential), body ?: buildJsonObject {})
                route == "user/playlist/subscribe" -> subscribePlaylist(
                    requireNotNull(credential), body ?: buildJsonObject {})
                route == "user/album/subscribe" -> subscribeAlbum(
                    requireNotNull(credential), body ?: buildJsonObject {})
                route == "user/detail" -> userDetail(requireNotNull(credential))
                route == "user/music-gene" -> musicGene(requireNotNull(credential))
                route == "recommend/new-songs" -> newSongs()
                route == "recommend/playlists" -> recommendedPlaylists(query)
                route == "recommend/categories/all" -> musicCategories()
                route == "recommend/category-playlists/sorted" -> categoryPlaylists(query, credential)
                route == "user/guess-you-like" -> guessYouLike(requireNotNull(credential))
                route == "user/personal-fm" -> personalFm(query, requireNotNull(credential))
                route == "user/radio-scenes" -> radioScenes(requireNotNull(credential))
                route == "user/radio-preference" -> radioPreference(requireNotNull(credential))
                route == "user/radio-preference/save" -> saveRadioPreference(requireNotNull(credential), body ?: JsonObject(emptyMap()))
                route == "user/daily-songs" -> dailySongs(requireNotNull(credential))
                route == "user/listening-rank" -> recentListening(requireNotNull(credential), weeklyOnly = true)
                route == "user/recently-played" -> recentListening(requireNotNull(credential), weeklyOnly = false,
                    limit = query["limit"]?.toIntOrNull())
                route == "recommend/toplists" -> topLists()
                route == "recommend/toplist" -> topList(query)
                route == "comment/new" -> comments(query, credential)
                route == "comment/list" -> comments(query, credential)
                route == "comment/replies" -> commentReplies(query, credential)
                route == "comment/send" -> addComment(body ?: buildJsonObject {}, requireNotNull(credential))
                route == "comment/delete" -> deleteComment(body ?: buildJsonObject {}, requireNotNull(credential))
                route == "comment/like" -> likeComment(body ?: buildJsonObject {}, requireNotNull(credential))
                route == "album" -> album(query)
                route == "album/songs" -> albumSongs(query)
                route == "artist" -> artist(query)
                route == "artist/songs" -> artistSongs(query)
                route == "artist/albums" -> artistAlbums(query)
                route == "artist/mvs" -> artistMvs(query, credential)
                route == "song/mvs" -> songMvs(query, credential)
                route == "mv/detail" -> mvDetail(query, credential)
                route == "mv/url" -> mvUrl(query, credential)
                route == "user/vip" -> vip(requireNotNull(credential))
                route == "user/albums" -> favoriteAlbums(requireNotNull(credential), query)
                else -> throw ApiException(
                    ErrorKind.NotFound,
                    userMessage = "QQ 音乐直连接口尚未覆盖：$route",
                )
            }
        }

    private fun channels(): JsonObject = wrapped(buildJsonObject {
        put("configured", true)
        put("sessionMode", "qq-oauth-direct")
        put("channels", buildJsonArray { add("phone"); add("qq"); add("qqmusic") })
        put("features", buildJsonObject {
            put("auth.getQrKey", true)
            put("auth.createQr", true)
            put("auth.checkQr", true)
            put("auth.phoneLogin", true)
        })
    })

    private fun sendPhoneAuthCode(body: JsonObject): JsonObject {
        val phone = body.firstText("phone", "phoneNo").trim().replace(Regex("[\\s-]+"), "")
        if (!phone.matches(Regex("\\d{6,15}"))) {
            throw ApiException(ErrorKind.Parse, userMessage = "请输入有效的手机号")
        }
        val areaCode = body.firstText("areaCode").trim().removePrefix("+").ifBlank { "86" }
        val (nodeCode, data) = cgiRawNode(
            "music.login.LoginServer",
            "SendPhoneAuthCode",
            buildJsonObject {
                put("tmeAppid", "qqmusic")
                put("phoneNo", phone)
                put("areaCode", areaCode)
            },
            null,
            extraComm = androidLoginComm(loginType = 0, loginMethod = "3"),
            client = http,
            userAgent = ANDROID_USER_AGENT,
        )
        if (nodeCode == 0) return wrapped(buildJsonObject { put("sent", true) })
        val securityUrl = extractSecurityUrl(data)
        val securityHost = runCatching {
            securityUrl.takeIf(String::isNotBlank)?.toHttpUrlOrNull()?.host.orEmpty()
        }.getOrDefault("")
        log("QQ direct SendPhoneAuthCode code=$nodeCode keys=${data.keys.joinToString(",")} securityHost=$securityHost")
        val errMsg = data.firstText("errMsg", "errtip", "msg", "message")
        if (securityUrl.isNotBlank()) {
            return wrapped(buildJsonObject {
                put("sent", false)
                put("code", nodeCode)
                put("securityUrl", securityUrl)
                put("message", "需要完成人机安全验证，完成后请重新获取验证码")
            })
        }
        val lowerErr = errMsg.lowercase()
        if (listOf("robot", "defense", "captcha", "verify").any { it in lowerErr }) {
            throw ApiException(
                ErrorKind.Forbidden,
                nodeCode,
                "触发 QQ 音乐人机验证（${errMsg.take(80)}），服务端未返回网页验证入口，请改用「QQ 扫码」或「QQ 音乐扫码」登录",
            )
        }
        when (nodeCode) {
            10017 -> throw ApiException(ErrorKind.RateLimited, nodeCode, "验证码获取过于频繁，请稍后重试")
            30003 -> throw ApiException(ErrorKind.Forbidden, nodeCode, "该手机号已绑定其他账号")
            else -> throw ApiException(
                cgiErrorKind(nodeCode),
                nodeCode,
                errMsg.take(180).ifBlank { "获取验证码失败（$nodeCode）" },
            )
        }
    }

    private fun extractSecurityUrl(element: JsonElement, depth: Int = 0): String {
        if (depth > 3) return ""
        val keys = setOf(
            "securityurl", "security_url", "verifyurl", "verify_url",
            "captchaurl", "captcha_url", "jumpurl", "h5url", "url",
        )
        return when (element) {
            is JsonObject -> {
                element.entries.firstNotNullOfOrNull { (key, value) ->
                    if (key.lowercase() in keys) {
                        (value as? JsonPrimitive)?.contentOrNull?.let(::normalizeSecurityUrl)?.takeIf(String::isNotBlank)
                    } else null
                } ?: element.values.firstNotNullOfOrNull { child ->
                    extractSecurityUrl(child, depth + 1).takeIf(String::isNotBlank)
                }.orEmpty()
            }
            is JsonArray -> element.firstNotNullOfOrNull { child ->
                extractSecurityUrl(child, depth + 1).takeIf(String::isNotBlank)
            }.orEmpty()
            else -> ""
        }
    }

    private fun normalizeSecurityUrl(raw: String): String {
        val cleaned = raw.trim().replace("\\/", "/")
        if (cleaned.isBlank()) return ""
        if (cleaned.startsWith("//")) return "https:$cleaned"
        if (cleaned.startsWith("https://", ignoreCase = true) || cleaned.startsWith("http://", ignoreCase = true)) {
            return cleaned
        }
        if (cleaned.startsWith("qqmusic://", ignoreCase = true)) {
            val query = runCatching { URI(cleaned).rawQuery }.getOrNull().orEmpty()
            val params = query.split('&').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else {
                    val k = URLDecoder.decode(part.substring(0, idx), Charsets.UTF_8.name())
                    val v = URLDecoder.decode(part.substring(idx + 1), Charsets.UTF_8.name())
                    k to v
                }
            }.toMap()
            params["url"]?.let(::normalizeSecurityUrl)?.takeIf(String::isNotBlank)?.let { return it }
            params["p"]?.let { payload ->
                val json = runCatching { ApiJson.parseToJsonElement(payload) as? JsonObject }.getOrNull()
                if (json != null) {
                    val nested = extractSecurityUrl(json, depth = 0)
                    if (nested.isNotBlank()) return nested
                }
            }
        }
        return ""
    }

    private fun loginWithPhone(body: JsonObject): JsonObject {
        val phone = body.firstText("phone", "phoneNo").trim().replace(Regex("[\\s-]+"), "")
        val code = body.firstText("code").trim()
        if (!phone.matches(Regex("\\d{6,15}")) || code.isBlank()) {
            throw ApiException(ErrorKind.Parse, userMessage = "请输入手机号和验证码")
        }
        val (nodeCode, data) = cgiRawNode(
            "music.login.LoginServer",
            "Login",
            buildJsonObject {
                put("code", code)
                put("phoneNo", phone)
                put("loginMode", 1)
            },
            null,
            extraComm = androidLoginComm(loginType = 0, loginMethod = "3"),
            client = http,
            userAgent = ANDROID_USER_AGENT,
        )
        if (nodeCode != 0) {
            val errMsg = data.firstText("errMsg", "errtip", "tips", "msg", "message")
            when (nodeCode) {
                20261 -> throw ApiException(ErrorKind.Unauthorized, nodeCode, "验证码已过期，请重新获取")
                20271 -> throw ApiException(ErrorKind.Unauthorized, nodeCode, "验证码不正确，请重新输入")
                20274 -> throw ApiException(
                    ErrorKind.Forbidden,
                    nodeCode,
                    "该手机号尚未绑定 QQ 或微信账号，请先在 QQ 音乐 App 绑定后再登录",
                )
                20279 -> throw ApiException(
                    ErrorKind.Forbidden,
                    nodeCode,
                    "账号登录设备数已达上限，请在 QQ 音乐 App 管理设备后重试",
                )
                20450 -> throw ApiException(
                    ErrorKind.Forbidden,
                    nodeCode,
                    "账号登录受限，请在 QQ 音乐 App 查看安全提示",
                )
                104604 -> throw ApiException(ErrorKind.RateLimited, nodeCode, "验证码错误次数过多，请 1 小时后重试")
                else -> throw ApiException(
                    cgiErrorKind(nodeCode),
                    nodeCode,
                    errMsg.take(180).ifBlank { "手机号登录失败（$nodeCode）" },
                )
            }
        }
        return finishLogin(data, defaultLoginType = 2, defaultLoginMethod = 3, resultCode = 0)
    }

    private fun qrKey(channel: String): JsonObject {
        val selected = channel.ifBlank { "qq" }
        val key = "q" + UUID.randomUUID().toString().replace("-", "")
        sessions.forEach { (expiredKey, session) ->
            if (System.currentTimeMillis() - session.createdAt > 180_000 && sessions.remove(expiredKey, session)) {
                session.subscription?.close()
            }
        }
        sessions[key] = when (selected) {
            "qq" -> createQqQr()
            "qqmusic" -> createMusicAppQr()
            "wechat" -> createWeChatQr()
            else -> throw ApiException(ErrorKind.Parse, userMessage = "未知的 QQ 音乐登录方式")
        }
        return wrapped(buildJsonObject { put("key", key); put("unikey", key) })
    }

    private fun qrImage(key: String): JsonObject {
        val session = sessions[key] ?: throw ApiException(ErrorKind.NotFound, userMessage = "二维码已过期，请重新生成")
        if (session.channel == "qqmusic" && session.subscription == null) {
            val subscription = QqMusicQrSubscription(session.secret)
            session.subscription = subscription
            try {
                subscription.connect()
            } catch (failure: Exception) {
                sessions.remove(key, session)
                subscription.close()
                throw failure
            }
        }
        val encoded = Base64.getEncoder().encodeToString(session.image)
        return wrapped(buildJsonObject { put("qrimg", "data:${session.mime};base64,$encoded") })
    }

    private fun qrCheck(key: String): JsonObject {
        val session = sessions[key] ?: return qrStatus(800)
        return when (session.channel) {
            "qqmusic" -> checkMusicAppQr(key, session)
            "wechat" -> checkWeChatQr(key, session)
            else -> checkQqQr(key, session)
        }
    }

    private fun createMusicAppQr(): QrSession {
        val data = cgi("music.login.LoginServer", "CreateQRCode", buildJsonObject {
            put("tmeAppID", "qqmusic")
            put("ct", 11)
            put("cv", APP_VERSION)
            put("v", APP_VERSION)
        }, null, extraComm = buildJsonObject {
            put("ct", 23)
            put("cv", 0)
        }, client = http)
        val qrId = data.firstText("qrcodeID")
        if (qrId.isBlank() || qrId.any { it in "/+#" }) {
            throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐扫码响应缺少有效二维码标识")
        }
        val image = runCatching {
            Base64.getDecoder().decode(data.firstText("qrcode").substringAfter(','))
        }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐扫码响应缺少二维码图片")
        return QrSession("qqmusic", qrId, image, "image/png", MemoryCookieJar(), http)
    }

    private fun checkMusicAppQr(key: String, session: QrSession): JsonObject {
        val subscription = session.subscription ?: return qrStatus(801)
        val event = subscription.event
        if (event == QqMusicQrSubscription.Event.Waiting) return qrStatus(801)
        if (event == QqMusicQrSubscription.Event.Scanned) return qrStatus(802)
        if (!sessions.remove(key, session)) return qrStatus(800)
        subscription.close()
        return when (event) {
            QqMusicQrSubscription.Event.Expired -> qrStatus(800)
            QqMusicQrSubscription.Event.Cancelled -> qrStatus(804)
            is QqMusicQrSubscription.Event.Failed -> throw ApiException(event.kind, userMessage = event.message)
            is QqMusicQrSubscription.Event.Authorized -> finishLogin(
                cgi("music.login.LoginServer", "Login", buildJsonObject {
                    put("tmeAppID", "qqmusic")
                    put("str_musicid", event.musicId.toString())
                    put("musicid", event.musicId)
                    put("qrCodeID", event.qrCodeId.ifBlank { session.secret })
                    put("token", event.token)
                }, null, extraComm = androidLoginComm(loginType = 6, loginMethod = "6"),
                    client = http, userAgent = ANDROID_USER_AGENT),
                defaultLoginType = 2,
                defaultLoginMethod = 3,
            )
            else -> error("Expected a terminal QR event")
        }
    }

    private fun createQqQr(): QrSession {
        val jar = MemoryCookieJar()
        val client = http.newBuilder().cookieJar(jar).build()
        val url = "https://ssl.ptlogin2.qq.com/ptqrshow".toHttpUrl().newBuilder()
            .addQueryParameter("appid", "716027609")
            .addQueryParameter("e", "2")
            .addQueryParameter("l", "M")
            .addQueryParameter("s", "3")
            .addQueryParameter("d", "72")
            .addQueryParameter("v", "4")
            .addQueryParameter("t", Random.nextDouble().toString())
            .addQueryParameter("daid", "383")
            .addQueryParameter("pt_3rd_aid", "100497308")
            .build()
        val response = execute(client, Request.Builder().url(url)
            .header("Referer", "https://xui.ptlogin2.qq.com/")
            .header("User-Agent", USER_AGENT)
            .get().build())
        if (response.code !in 200..299) throw ApiException(ErrorKind.Server, response.code, "获取 QQ 登录二维码失败")
        val secret = jar.valueFor("qrsig")
            ?: response.headers("Set-Cookie").joinToString(";").let { cookieHeader ->
                Regex("""(?:^|;\s*)qrsig=([^;]+)""").find(cookieHeader)?.groupValues?.get(1).orEmpty()
            }
        if (secret.isBlank()) throw ApiException(ErrorKind.Parse, userMessage = "QQ 登录二维码缺少 qrsig")
        val bytes = response.body?.bytes() ?: throw ApiException(ErrorKind.Parse)
        return QrSession("qq", secret, bytes, "image/png", jar, client)
    }

    private fun createWeChatQr(): QrSession {
        val jar = MemoryCookieJar()
        val client = http.newBuilder().cookieJar(jar).build()
        val connect = "https://open.weixin.qq.com/connect/qrconnect".toHttpUrl().newBuilder()
            .addQueryParameter("appid", "wx48db31d50e334801")
            .addQueryParameter("redirect_uri",
                "https://y.qq.com/portal/wx_redirect.html?login_type=2&surl=https://y.qq.com/")
            .addQueryParameter("response_type", "code")
            .addQueryParameter("scope", "snsapi_login")
            .addQueryParameter("state", "STATE")
            .addQueryParameter("href",
                "https://y.qq.com/mediastyle/music_v17/src/css/popup_wechat.css#wechat_redirect")
            .build()
        val page = execute(client, Request.Builder().url(connect)
            .header("Referer", "https://y.qq.com/")
            .header("User-Agent", USER_AGENT)
            .get().build())
        val text = page.body?.string().orEmpty()
        val uuid = WX_UUID.find(text)?.groupValues?.get(1)
            ?: throw ApiException(ErrorKind.Parse, userMessage = "微信登录二维码缺少 uuid")
        val image = execute(client, Request.Builder()
            .url("https://open.weixin.qq.com/connect/qrcode/$uuid")
            .header("Referer", "https://open.weixin.qq.com/connect/qrconnect")
            .header("User-Agent", USER_AGENT)
            .get().build())
        val bytes = image.body?.bytes() ?: throw ApiException(ErrorKind.Parse)
        return QrSession("wechat", uuid, bytes, "image/jpeg", jar, client)
    }

    private fun checkQqQr(key: String, session: QrSession): JsonObject {
        val url = "https://ssl.ptlogin2.qq.com/ptqrlogin".toHttpUrl().newBuilder()
            .addQueryParameter("u1", "https://graph.qq.com/oauth2.0/login_jump")
            .addQueryParameter("ptqrtoken", hash33(session.secret).toString())
            .addQueryParameter("ptredirect", "0")
            .addQueryParameter("h", "1")
            .addQueryParameter("t", "1")
            .addQueryParameter("g", "1")
            .addQueryParameter("from_ui", "1")
            .addQueryParameter("ptlang", "2052")
            .addQueryParameter("action", "0-0-${System.currentTimeMillis()}")
            .addQueryParameter("js_ver", "20102616")
            .addQueryParameter("js_type", "1")
            .addQueryParameter("pt_uistyle", "40")
            .addQueryParameter("aid", "716027609")
            .addQueryParameter("daid", "383")
            .addQueryParameter("pt_3rd_aid", "100497308")
            .addQueryParameter("has_onekey", "1")
            .build()
        val response = execute(http, Request.Builder().url(url)
            .header("Referer", "https://xui.ptlogin2.qq.com/")
            .header("User-Agent", USER_AGENT)
            .header("Cookie", "qrsig=${session.secret}")
            .get().build())
        val text = response.use {
            if (!it.isSuccessful) throw ApiException(ErrorKind.Server, it.code, "查询 QQ 扫码状态失败")
            it.body?.string().orEmpty()
        }
        val match = PTUI.find(text) ?: throw ApiException(ErrorKind.Parse, userMessage = "无法解析 QQ 扫码状态")
        val args = QUOTED.findAll(match.groupValues[1]).map { it.groupValues[1] }.toList()
        val qqCode = args.firstOrNull()?.toIntOrNull() ?: throw ApiException(ErrorKind.Parse)
        when (qqCode) {
            66 -> return qrStatus(801)
            67 -> return qrStatus(802)
            65, 68 -> {
                sessions.remove(key, session)
                return qrStatus(if (qqCode == 65) 800 else 804)
            }
            0 -> if (!sessions.remove(key, session)) return qrStatus(800)
            else -> throw ApiException(ErrorKind.Unauthorized, qqCode, "QQ 扫码授权失败（$qqCode）")
        }
        val callback = args.getOrNull(2)?.toHttpUrlOrNull()
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 扫码结果缺少授权回调")
        val uin = callback.queryParameter("uin")?.takeIf { it.isNotBlank() }
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 扫码结果缺少 uin")
        val sigx = callback.queryParameter("ptsigx")?.takeIf { it.isNotBlank() }
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 扫码结果缺少 ptsigx")
        return authorizeQq(session, uin, sigx)
    }

    private fun authorizeQq(session: QrSession, uin: String, sigx: String): JsonObject {
        val check = "https://ssl.ptlogin2.graph.qq.com/check_sig".toHttpUrl().newBuilder()
            .addQueryParameter("uin", uin)
            .addQueryParameter("pttype", "1")
            .addQueryParameter("service", "ptqrlogin")
            .addQueryParameter("nodirect", "0")
            .addQueryParameter("ptsigx", sigx)
            .addQueryParameter("s_url", "https://graph.qq.com/oauth2.0/login_jump")
            .addQueryParameter("ptlang", "2052")
            .addQueryParameter("ptredirect", "100")
            .addQueryParameter("aid", "716027609")
            .addQueryParameter("daid", "383")
            .addQueryParameter("j_later", "0")
            .addQueryParameter("low_login_hour", "0")
            .addQueryParameter("regmaster", "0")
            .addQueryParameter("pt_login_type", "3")
            .addQueryParameter("pt_aid", "0")
            .addQueryParameter("pt_aaid", "16")
            .addQueryParameter("pt_light", "0")
            .addQueryParameter("pt_3rd_aid", "100497308")
            .build()
        execute(session.client, Request.Builder().url(check)
            .header("Referer", "https://xui.ptlogin2.qq.com/")
            .header("User-Agent", USER_AGENT)
            .get().build()).use {
                if (!it.isSuccessful && !it.isRedirect)
                    throw ApiException(ErrorKind.Unauthorized, it.code, "QQ 登录授权校验失败")
            }
        val authorizeUrl = QQ_OAUTH_URL.toHttpUrl()
        val pSkey = session.cookieJar.loadForRequest(authorizeUrl).firstOrNull { it.name == "p_skey" }?.value
            ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "QQ 授权缺少 p_skey")
        val state = UUID.randomUUID().toString()
        val form = FormBody.Builder()
            .add("response_type", "code")
            .add("client_id", "100497308")
            .add("redirect_uri", QQ_OAUTH_REDIRECT)
            .add("scope", "get_user_info,get_app_friends")
            .add("state", state)
            .add("switch", "")
            .add("from_ptlogin", "1")
            .add("src", "1")
            .add("update_auth", "1")
            .add("openapi", "1010_1030")
            .add("g_tk", hash33(pSkey, 5381).toString())
            .add("auth_time", System.currentTimeMillis().toString())
            .add("ui", UUID.randomUUID().toString())
            .build()
        val redirect = execute(session.client, Request.Builder().url(authorizeUrl)
            .header("Origin", "https://graph.qq.com")
            .header("Referer", "https://graph.qq.com/")
            .header("User-Agent", USER_AGENT)
            .post(form)
            .build()).use { response ->
                response.header("Location")?.takeIf { response.isRedirect }?.let(authorizeUrl::resolve)
            }
        val code = redirect?.takeIf {
            it.isHttps && it.host == "y.qq.com" && it.encodedPath == "/portal/wx_redirect.html" &&
                it.queryParameter("state") == state
        }?.queryParameter("code")?.takeIf { it.isNotBlank() }
            ?: throw ApiException(ErrorKind.Unauthorized, userMessage = "QQ OAuth 未返回授权码")
        val data = cgi(
            "QQConnectLogin.LoginServer",
            "QQLogin",
            buildJsonObject { put("code", code) },
            null,
            extraComm = androidLoginComm(loginType = 2, loginMethod = "2"),
            client = http,
        )
        return finishLogin(data, defaultLoginType = 2, defaultLoginMethod = 2)
    }

    private fun checkWeChatQr(key: String, session: QrSession): JsonObject {
        val url = "https://lp.open.weixin.qq.com/connect/l/qrconnect".toHttpUrl().newBuilder()
            .addQueryParameter("uuid", session.secret)
            .addQueryParameter("_", System.currentTimeMillis().toString())
            .build()
        val response = execute(session.client, Request.Builder().url(url)
            .header("Referer", "https://open.weixin.qq.com/")
            .header("User-Agent", USER_AGENT)
            .get().build())
        val text = response.body?.string().orEmpty()
        val match = WX_STATUS.find(text) ?: return qrStatus(801)
        val wxCode = match.groupValues[1].toIntOrNull() ?: 0
        if (wxCode != 405) return qrStatus(when (wxCode) {
            408 -> 800
            404 -> 802
            else -> 801
        })
        val code = match.groupValues[2]
        sessions.remove(key)
        val data = cgi(
            "music.login.LoginServer",
            "Login",
            buildJsonObject {
                put("code", code)
                put("strAppid", "wx48db31d50e334801")
            },
            null,
            extraComm = androidLoginComm(loginType = 1, loginMethod = "1"),
        )
        return finishLogin(data, defaultLoginType = 1, defaultLoginMethod = 1)
    }

    private fun finishLogin(
        data: JsonObject,
        defaultLoginType: Int = 2,
        defaultLoginMethod: Int = 0,
        resultCode: Int = 803,
    ): JsonObject {
        val nowSeconds = clockMillis() / 1_000
        val credential = DirectCredential.fromJson(
            data,
            defaultLoginType = defaultLoginType,
            defaultLoginMethod = defaultLoginMethod,
            nowSeconds = nowSeconds,
        ) ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐登录结果缺少账号凭证")
        val profile = (data["profile"] as? JsonObject)?.let(::normalizeProfile)
            ?: credential.profile()
        return buildJsonObject {
            put("code", resultCode)
            put("data", buildJsonObject {
                put("code", resultCode)
                put("session", credential.encode())
                put("profile", profile)
            })
        }
    }

    private fun loginStatus(credential: DirectCredential): JsonObject {
        val data = runCatching {
            cgi("music.UserInfo.userInfoServer", "GetLoginUserInfo", buildJsonObject {}, credential)
        }.getOrElse {
            if (it is ApiException && it.kind == ErrorKind.Unauthorized) throw it
            JsonObject(emptyMap())
        }
        val profile = normalizeProfile((data["profile"] as? JsonObject) ?: data)
        return wrapped(buildJsonObject { put("profile", normalizeProfile(profile + credential.profile())) })
    }

    private fun userDetail(credential: DirectCredential): JsonObject {
        val data = cgi("music.UserInfo.userInfoServer", "GetLoginUserInfo", buildJsonObject {}, credential)
        return wrapped(normalizeProfile((data["profile"] as? JsonObject) ?: data) + credential.profile())
    }

    private fun refresh(credential: DirectCredential): JsonObject {
        val loginMethod = credential.effectiveLoginMethod()
        val param = buildJsonObject {
            put("musicid", credential.musicId)
            put("musickey", credential.musicKey)
            put("refresh_key", credential.refreshKey)
            put("loginMode", 2)
            credential.stringMusicId.takeIf(String::isNotBlank)?.let { put("str_musicid", it) }
            when (credential.loginType) {
                1 -> {
                    credential.openId.takeIf(String::isNotBlank)?.let { put("openid", it) }
                    credential.refreshToken.takeIf(String::isNotBlank)?.let { put("refresh_token", it) }
                    credential.unionId.takeIf(String::isNotBlank)?.let { put("unionid", it) }
                }
                2 -> {
                    put("openid", credential.openId)
                    put("access_token", credential.accessToken)
                    put("refresh_token", credential.refreshToken)
                    put("expired_in", credential.expiredAt)
                }
                else -> {
                    credential.openId.takeIf(String::isNotBlank)?.let { put("openid", it) }
                    credential.accessToken.takeIf(String::isNotBlank)?.let { put("access_token", it) }
                    credential.refreshToken.takeIf(String::isNotBlank)?.let { put("refresh_token", it) }
                    credential.unionId.takeIf(String::isNotBlank)?.let { put("unionid", it) }
                    if (credential.expiredAt > 0) put("expired_in", credential.expiredAt)
                }
            }
        }
        val data = cgi(
            "music.login.LoginServer",
            "Login",
            param,
            credential,
            extraComm = androidLoginComm(credential.loginType, loginMethod.toString()),
            client = http,
            userAgent = ANDROID_USER_AGENT,
        )
        val nowSeconds = clockMillis() / 1_000
        val parsed = DirectCredential.fromJson(
            data,
            defaultLoginType = credential.loginType,
            defaultLoginMethod = loginMethod,
            nowSeconds = nowSeconds,
        ) ?: throw ApiException(ErrorKind.Unauthorized, 401, "QQ 音乐登录态续期失败，请重新登录")
        val merged = parsed.mergeWith(credential, nowSeconds)
        return wrapped(buildJsonObject {
            put("token", merged.encode())
            put("session", merged.encode())
        })
    }

    private suspend fun search(query: Map<String, String>): JsonObject {
        val keyword = query["keywords"].orEmpty().trim()
        if (keyword.isBlank()) throw IllegalArgumentException("QQ 音乐搜索词不能为空")
        val type = query["type"] ?: "song"
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 60) ?: 30
        val param = buildJsonObject {
            put("searchid", searchId())
            put("search_type", 100)
            put("page_num", limit)
            put("query", keyword)
            put("page_id", offset / limit + 1)
            put("highlight", true)
            put("grp", true)
        }
        var data: JsonObject? = null
        var attempt = 0
        while (data == null) {
            try {
                data = cgi("music.adaptor.SearchAdaptor", "do_search_v2", param, null)
            } catch (failure: ApiException) {
                if (failure.status == 1) {
                    data = liteSearch(keyword, type, offset, limit)
                    break
                }
                if (attempt >= 4 || failure.status !in setOf(2001, 500001, 502, 503, 504)) throw failure
                delay(if (attempt == 0) 300 else 600)
                attempt++
            }
        }
        val responseData = requireNotNull(data)
        val body = responseData["body"] as? JsonObject ?: JsonObject(emptyMap())
        val songs = body["item_song"].groupItems("items")
        val artists = body["singer"].groupItems("items")
        val albums = body["item_album"].groupItems("items")
        val playlists = body["item_songlist"].groupItems("items")
        val totalSources = mapOf(
            "song" to body["item_song"],
            "artist" to body["singer"],
            "album" to body["item_album"],
            "playlist" to body["item_songlist"],
        )
        fun total(key: String): Long = (totalSources[key] as? JsonObject)
            ?.firstLong("total_num", "estimate_sum") ?: 0
        val selected = when (type) { "song" -> songs; "artist" -> artists; "album" -> albums; else -> playlists }
        return wrapped(buildJsonObject {
            put("songs", JsonArray(if (type == "song") selected else emptyList()))
            put("artists", JsonArray(if (type == "artist") selected else emptyList()))
            put("albums", JsonArray(if (type == "album") selected else emptyList()))
            put("playlists", JsonArray(if (type == "playlist") selected else emptyList()))
            put("totals", buildJsonObject {
                put("song", total("song")); put("artist", total("artist"))
                put("album", total("album")); put("playlist", total("playlist"))
            })
            put("hasMore", buildJsonObject {
                put("song", offset + songs.size < total("song"))
                put("artist", offset + artists.size < total("artist"))
                put("album", offset + albums.size < total("album"))
                put("playlist", offset + playlists.size < total("playlist"))
            })
        })
    }

    private fun liteSearch(keyword: String, type: String, offset: Int, limit: Int): JsonObject {
        val searchType = when (type) {
            "artist" -> 1
            "album" -> 2
            "playlist" -> 3
            else -> 7
        }
        val response = cgiLite("music.search.SearchCgiService", "DoSearchForQQMusicLite", buildJsonObject {
            put("search_id", searchId())
            put("remoteplace", "search.android.keyboard")
            put("query", keyword)
            put("search_type", searchType)
            put("num_per_page", limit)
            put("page_num", offset / limit + 1)
            put("highlight", 0)
            put("nqc_flag", 0)
            put("page_id", offset / limit + 1)
            put("grp", 1)
        })
        val responseBody = response["body"] as? JsonObject ?: JsonObject(emptyMap())
        val sourceKey = when (type) { "song" -> "item_song"; "artist" -> "singer"; "album" -> "item_album"; else -> "item_songlist" }
        val rows = responseBody.array(sourceKey)
        val total = (response["meta"] as? JsonObject)?.firstLong("sum") ?: rows.size.toLong()
        val group = buildJsonObject {
            put("items", JsonArray(rows))
            put("total_num", total)
        }
        return buildJsonObject {
            put("body", buildJsonObject {
                put("item_song", if (type == "song") group else JsonObject(emptyMap()))
                put("singer", if (type == "artist") group else JsonObject(emptyMap()))
                put("item_album", if (type == "album") group else JsonObject(emptyMap()))
                put("item_songlist", if (type == "playlist") group else JsonObject(emptyMap()))
            })
            put("meta", response["meta"] ?: JsonObject(emptyMap()))
        }
    }

    private fun suggestions(query: Map<String, String>): JsonObject {
        val keyword = query["keyword"].orEmpty().trim()
        val data = cgi("music.smartboxCgi.SmartBoxCgi", "GetSmartBoxResult", buildJsonObject {
            put("search_id", searchId())
            put("query", keyword)
            put("num_per_page", 0)
            put("page_idx", 0)
        }, null)
        val items = data.array("items").mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            if (row.firstLong("type") != 0L) return@mapNotNull null
            row.firstText("hint", "query", "title").takeIf { it.isNotBlank() }
        }.distinct()
        return wrapped(buildJsonObject { put("suggestions", JsonArray(items.map(::JsonPrimitive))) })
    }

    private fun hotSearch(): JsonObject {
        val data = cgi("music.musicsearch.HotkeyService", "GetHotkeyForQQMusicMobile",
            buildJsonObject { put("search_id", searchId()) }, null)
        val rows = data.array("vec_hotkey").mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            val keyword = row.firstText("query", "title")
            keyword.takeIf(String::isNotBlank)?.let { buildJsonObject { put("keyword", it) } }
        }
        return wrapped(buildJsonObject { put("hotkeys", JsonArray(rows)) })
    }

    private fun songDetail(query: Map<String, String>): JsonObject {
        val ids = query["ids"].orEmpty().split(',').map(String::trim).filter { it.matches(Regex("[A-Za-z0-9]{1,64}")) }
        if (ids.isEmpty()) throw ApiException(ErrorKind.NotFound)
        val data = cgi("music.trackInfo.UniformRuleCtrl", "CgiGetTrackInfo", buildJsonObject {
            put("ctx", 0)
            put("client", 1)
            put("mids", JsonArray(ids.map(::JsonPrimitive)))
            put("types", JsonArray(ids.map { JsonPrimitive(0) }))
            put("modify_stamp", JsonArray(ids.map { JsonPrimitive(0) }))
        }, null)
        val tracks = data.array("tracks", "track_info", "songs", "songlist", "list")
        return wrapped(buildJsonObject { put("songs", JsonArray(tracks)) })
    }

    private fun desktopMvComm(credential: DirectCredential? = null): JsonObject = buildJsonObject {
        put("ct", 24)
        put("cv", 0)
        put("format", "json")
        if (credential?.valid == true) {
            put("uid", credential.stringMusicId.ifBlank { "0" })
            put("qq", credential.stringMusicId.ifBlank { credential.musicId.toString() })
            put("authst", credential.musicKey)
            put("tmeLoginType", credential.loginType)
        }
    }

    private fun normalizeMediaCandidates(urls: List<String>): List<String> {
        val result = linkedSetOf<String>()
        urls.map(String::trim).filter { it.startsWith("https://") }.forEach(result::add)
        urls.map(String::trim).filter { it.startsWith("http://") }.forEach { httpUrl ->
            result += httpUrl.replaceFirst("http://", "https://")
            result += httpUrl
        }
        return result.toList()
    }

    private data class MvStreamCandidate(
        val filetype: Int,
        val urls: List<String>,
        val streamType: String,
    )

    private fun fetchMvStreamEntries(
        vids: List<String>,
        requestType: Int,
        credential: DirectCredential?,
        format: Int = 264,
    ): Map<String, List<MvStreamCandidate>> {
        if (vids.isEmpty()) return emptyMap()
        val streamData = cgi(
            "music.stream.MvUrlProxy",
            "GetMvUrls",
            buildJsonObject {
                put("vids", buildJsonArray { vids.forEach { add(JsonPrimitive(it)) } })
                put("request_type", requestType)
                put("guid", playbackGuid)
                put("videoformat", 0)
                put("format", format)
                put("maxFiletype", 90)
                put("dolby", 0)
                put("caps", 1)
                put("testCdn", 0)
            },
            credential,
            commOverride = desktopMvComm(credential),
        )
        return buildMap {
            for (vid in vids) {
                val vidObj = (streamData[vid] as? JsonObject)
                    ?: (streamData.values.firstOrNull { it is JsonObject } as? JsonObject)
                        ?.takeIf { vids.size == 1 }
                    ?: continue
                fun playable(key: String, streamType: String): List<MvStreamCandidate> =
                    vidObj.array(key)
                        .mapNotNull { it as? JsonObject }
                        .filter { entry -> entry.firstLong("code") == 0L }
                        .mapNotNull { entry ->
                            val urls = normalizeMediaCandidates(
                                entry.array("freeflow_url").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                            )
                            if (urls.isEmpty()) null else MvStreamCandidate(entry.firstLong("filetype").toInt(), urls, streamType)
                        }
                val candidates = playable("mp4", "mp4") + playable("hls", "hls")
                if (candidates.isNotEmpty()) put(vid, candidates)
            }
        }
    }

    private fun resolveMvStreamEntries(
        vids: List<String>,
        requestType: Int,
        credential: DirectCredential?,
        mp4Only: Boolean = false,
    ): Map<String, List<MvStreamCandidate>> {
        val merged = linkedMapOf<String, List<MvStreamCandidate>>()
        fun accept(batch: Map<String, List<MvStreamCandidate>>) {
            batch.forEach { (vid, incoming) ->
                val filtered = if (mp4Only) incoming.filter { it.streamType == "mp4" } else incoming
                if (filtered.isNotEmpty()) {
                    merged[vid] = (merged[vid].orEmpty() + filtered).distinct()
                }
            }
        }
        accept(fetchMvStreamEntries(vids, requestType, credential, format = 264))
        val needMore = { vid: String ->
            if (mp4Only) merged[vid].isNullOrEmpty()
            else merged[vid].orEmpty().none { it.streamType == "mp4" }
        }
        val missing = vids.filter(needMore)
        if (missing.isNotEmpty()) {
            accept(runCatching { fetchMvStreamEntries(missing, requestType, credential, format = 0) }.getOrDefault(emptyMap()))
        }
        val stillMissing = vids.filter(needMore)
        if (stillMissing.isNotEmpty()) {
            accept(runCatching { fetchMvStreamEntries(stillMissing, requestType, credential, format = 265) }.getOrDefault(emptyMap()))
        }
        return merged
    }

    private fun fetchVideoInfoBatch(vids: List<String>, credential: DirectCredential?): Map<String, JsonObject> {
        val clean = vids.map(String::trim).filter { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }.distinct().take(20)
        if (clean.isEmpty()) return emptyMap()
        val data = cgi(
            "music.video.VideoData",
            "get_video_info_batch",
            buildJsonObject {
                put("vidlist", buildJsonArray { clean.forEach { add(JsonPrimitive(it)) } })
                put("required", buildJsonArray {
                    listOf(
                        "vid", "type", "sid", "cover_pic", "first_frame_pic", "duration",
                        "name", "desc", "playcnt", "pubdate", "singers",
                        "uploader_nick", "uploader_headurl", "uploader_uin",
                        "gmid", "width", "height", "related_songs", "aspect_state",
                    ).forEach { add(JsonPrimitive(it)) }
                })
                put("caps", 1)
            },
            credential,
            commOverride = desktopMvComm(credential),
        )
        return buildMap {
            for (vid in clean) {
                val obj = (data[vid] as? JsonObject)
                    ?: (data.values.firstOrNull { it is JsonObject } as? JsonObject)
                        ?.takeIf { clean.size == 1 }
                    ?: continue
                put(vid, enrichVideoObject(obj, fallbackVid = vid))
            }
        }
    }

    private fun enrichVideoObject(obj: JsonObject, fallbackVid: String = "", fallbackArtistName: String = "", fallbackArtistMid: String = ""): JsonObject = buildJsonObject {
        obj.forEach { (key, value) -> put(key, value) }
        val resolvedVid = obj.firstText("vid", "mvVid", "mv_vid", "vvid").ifBlank {
            obj.firstText("gmid").ifBlank { fallbackVid }
        }
        if (resolvedVid.isNotBlank()) put("vid", resolvedVid)
        val sec = obj.firstLong("duration")
        if (sec in 1L..19_999L && obj.firstLong("durationMs", "duration_ms") <= 0L) {
            put("durationMs", sec * 1000L)
        }
        if (fallbackArtistMid.isNotBlank() && obj.firstText("artistMid", "singerMid", "singermid").isBlank()) {
            put("artistMid", fallbackArtistMid)
        }
        if (fallbackArtistName.isNotBlank() &&
            obj.firstText("artistName", "singerName", "singer_name").isBlank() &&
            obj.array("singers", "singer").isEmpty()
        ) {
            put("artistName", fallbackArtistName)
        }
    }

    private fun songDynamicCover(query: Map<String, String>, credential: DirectCredential? = null): JsonObject {
        val songMid = query["songMid"].orEmpty().trim()
        val rawAlbumMid = query["albumMid"].orEmpty().trim()
        val albumMid = rawAlbumMid.takeIf { it.matches(Regex("[A-Za-z0-9]{1,64}")) } ?: run {
            if (!songMid.matches(Regex("[A-Za-z0-9]{1,64}"))) throw ApiException(ErrorKind.NotFound)
            val detail = cgi("music.trackInfo.UniformRuleCtrl", "CgiGetTrackInfo", buildJsonObject {
                put("ctx", 0)
                put("client", 1)
                put("mids", buildJsonArray { add(JsonPrimitive(songMid)) })
                put("types", buildJsonArray { add(JsonPrimitive(0)) })
                put("modify_stamp", buildJsonArray { add(JsonPrimitive(0)) })
            }, credential)
            val track = detail.array("tracks", "track_info", "songs", "songlist", "list")
                .firstOrNull() as? JsonObject
            (track?.get("album") as? JsonObject)?.firstText("mid", "albumMid", "albumMID")
                ?: track?.firstText("albumMid", "albummid", "albumMID")
                ?: ""
        }.takeIf { it.matches(Regex("[A-Za-z0-9]{1,64}")) }
            ?: return wrapped(buildJsonObject { put("videoUrl", ""); put("squareUrl", ""); put("tallUrl", "") })

        // ct=24 is required so GetAlbumDetail returns headVideoVid / headMediaList alongside dynamicCoverVid.
        val albumData = cgi("music.musichallAlbum.AlbumInfoServer", "GetAlbumDetail",
            buildJsonObject { put("albumMid", albumMid) }, credential, commOverride = desktopMvComm(credential))
        val basic = (albumData["basicInfo"] as? JsonObject) ?: (albumData["album"] as? JsonObject) ?: albumData
        val dynamicVid = basic.firstText("dynamicCoverVid", "dynamic_cover_vid")
            .ifBlank { albumData.firstText("dynamicCoverVid", "dynamic_cover_vid") }
        val headVid = basic.firstText("headVideoVid", "head_video_vid")
            .ifBlank { albumData.firstText("headVideoVid", "head_video_vid") }
        val mediaListVid = albumData.array("headMediaList", "head_media_list")
            .ifEmpty { basic.array("headMediaList", "head_media_list") }
            .mapNotNull { (it as? JsonObject)?.firstText("vid") }
            .firstOrNull(String::isNotBlank)
            .orEmpty()
        val vidRegex = Regex("[A-Za-z0-9_-]{1,64}")
        val vids = listOf(dynamicVid, headVid, mediaListVid).filter { it.matches(vidRegex) }.distinct()
        if (vids.isEmpty()) {
            return wrapped(buildJsonObject { put("videoUrl", ""); put("squareUrl", ""); put("tallUrl", "") })
        }

        val infoMap = runCatching { fetchVideoInfoBatch(vids, credential) }.getOrDefault(emptyMap())
        val streamMap = resolveMvStreamEntries(vids, requestType = 10003, credential = credential)
        val urlByVid = streamMap.mapValues { (_, entries) ->
            entries.sortedWith(
                compareBy<MvStreamCandidate> { if (it.streamType == "mp4") 0 else 1 }
                    .thenByDescending { it.filetype },
            ).firstOrNull()?.urls?.firstOrNull().orEmpty()
        }.filterValues(String::isNotBlank)

        var squareUrl = ""
        var tallUrl = ""
        for (vid in vids) {
            val url = urlByVid[vid] ?: continue
            val meta = infoMap[vid]
            val width = meta?.firstLong("width") ?: 0L
            val height = meta?.firstLong("height") ?: 0L
            val aspect = meta?.firstLong("aspect_state", "aspectState") ?: 0L
            val isPortrait = when {
                aspect == 2L -> true
                aspect == 1L -> false
                width > 0L && height > 0L -> height > width
                vid == dynamicVid && (vid == headVid || vid == mediaListVid || (headVid.isBlank() && mediaListVid.isBlank())) -> false
                vid == dynamicVid -> true
                else -> false
            }
            if (isPortrait) {
                if (tallUrl.isBlank()) tallUrl = url
            } else {
                if (squareUrl.isBlank()) squareUrl = url
            }
        }
        val videoUrl = squareUrl.ifBlank { tallUrl }.ifBlank { vids.firstNotNullOfOrNull { urlByVid[it] }.orEmpty() }
        return wrapped(buildJsonObject {
            put("vid", dynamicVid.ifBlank { vids.first() })
            put("videoUrl", videoUrl)
            put("squareUrl", squareUrl)
            put("tallUrl", tallUrl)
        })
    }

    private fun songMvs(query: Map<String, String>, credential: DirectCredential?): JsonObject {
        val rawId = query["id"]?.trim()?.toLongOrNull() ?: 0L
        val mid = query["mid"].orEmpty().trim()
        val hintVid = query["vid"].orEmpty().trim()
        var songId = rawId
        val collected = linkedSetOf<String>()
        if (hintVid.matches(Regex("[A-Za-z0-9_-]{1,64}"))) collected += hintVid

        var trackFallbackVid = ""
        if (songId <= 0L && mid.matches(Regex("[A-Za-z0-9]{1,64}"))) {
            val trackData = runCatching {
                cgi("music.trackInfo.UniformRuleCtrl", "CgiGetTrackInfo", buildJsonObject {
                    put("ctx", 0); put("client", 1)
                    put("mids", buildJsonArray { add(JsonPrimitive(mid)) })
                    put("types", buildJsonArray { add(JsonPrimitive(0)) })
                    put("modify_stamp", buildJsonArray { add(JsonPrimitive(0)) })
                }, credential)
            }.getOrNull()
            val track = trackData?.array("tracks", "track_info", "songs", "songlist", "list")
                ?.firstOrNull() as? JsonObject
            songId = track?.firstLong("id", "songid")?.takeIf { it > 0L } ?: 0L
            trackFallbackVid = (track?.get("mv") as? JsonObject)?.firstText("vid", "gmid").orEmpty()
            if (trackFallbackVid.isNotBlank()) collected += trackFallbackVid
        }

        val fallbackEntries = mutableMapOf<String, JsonObject>()
        if (songId > 0L) {
            runCatching {
                cgi(
                    "music.video.VideoLogic",
                    "get_videolist_by_songid",
                    buildJsonObject { put("song_id", songId); put("song_type", 0) },
                    credential,
                    commOverride = desktopMvComm(credential),
                )
            }.getOrNull()?.array("vidlist", "vid_list", "list")?.forEach { element ->
                val vid = (element as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (vid.matches(Regex("[A-Za-z0-9_-]{1,64}"))) collected += vid
            }
            if (collected.isEmpty()) {
                runCatching {
                    cgi(
                        "music.video.VideoSong",
                        "getVideoListBySongidForPlayPage",
                        buildJsonObject { put("song_id", songId); put("song_type", 0); put("fetchAll", 1) },
                        credential,
                        commOverride = desktopMvComm(credential),
                    )
                }.getOrNull()?.array("list", "videos")?.forEach { element ->
                    val obj = element as? JsonObject ?: return@forEach
                    val vid = obj.firstText("vid", "gmid")
                    if (vid.matches(Regex("[A-Za-z0-9_-]{1,64}"))) {
                        collected += vid
                        fallbackEntries[vid] = enrichVideoObject(obj, fallbackVid = vid)
                    }
                }
            }
        }
        val infoMap = runCatching { fetchVideoInfoBatch(collected.toList(), credential) }.getOrDefault(emptyMap())
        val mvs = collected.map { vid ->
            infoMap[vid] ?: fallbackEntries[vid] ?: buildJsonObject { put("vid", vid) }
        }
        return wrapped(buildJsonObject { put("mvs", JsonArray(mvs)) })
    }

    private fun mvDetail(query: Map<String, String>, credential: DirectCredential?): JsonObject {
        val raw = query["vid"]?.trim()?.takeIf(String::isNotBlank) ?: query["id"].orEmpty().trim()
        val vid = raw.removePrefix("vid_")
        if (!vid.matches(Regex("[A-Za-z0-9_-]{1,64}"))) throw ApiException(ErrorKind.NotFound)
        val info = runCatching { fetchVideoInfoBatch(listOf(vid), credential)[vid] }.getOrNull()
        if (info != null) return wrapped(info)
        val hasStream = runCatching {
            resolveMvStreamEntries(listOf(vid), requestType = 0, credential = credential)[vid]?.isNotEmpty() == true
        }.getOrDefault(false)
        if (hasStream) {
            return wrapped(buildJsonObject { put("vid", vid); put("name", "QQ 音乐 MV") })
        }
        throw ApiException(ErrorKind.NotFound, userMessage = "未找到 QQ 音乐 MV：$vid")
    }

    private fun mvUrl(query: Map<String, String>, credential: DirectCredential?): JsonObject {
        val vid = (query["vid"]?.trim()?.takeIf(String::isNotBlank) ?: query["id"].orEmpty().trim()).removePrefix("vid_")
        if (!vid.matches(Regex("[A-Za-z0-9_-]{1,64}"))) throw ApiException(ErrorKind.NotFound)
        val quality = query["quality"]?.toIntOrNull() ?: 1080
        val mp4Only = query["mp4Only"] == "1" || query["mp4Only"].equals("true", ignoreCase = true)
        val targetFiletype = when {
            quality >= 2160 -> 60
            quality >= 1080 -> 40
            quality >= 720 -> 30
            quality >= 480 -> 20
            quality > 90 -> 10
            else -> quality.coerceIn(10, 90)
        }
        val candidates = resolveMvStreamEntries(listOf(vid), requestType = 0, credential = credential, mp4Only = mp4Only)[vid].orEmpty()
        if (candidates.isEmpty()) {
            throw ApiException(
                ErrorKind.NotFound,
                userMessage = if (mp4Only) "该 MV 暂不提供可下载的 MP4 视频格式" else "QQ 音乐未提供 MV 播放地址",
            )
        }
        val sorted = candidates.sortedWith(
            compareBy<MvStreamCandidate> { if (it.streamType == "mp4") 0 else 1 }
                .thenBy { if (it.filetype <= targetFiletype) 0 else 1 }
                .thenBy { kotlin.math.abs(it.filetype - targetFiletype) }
                .thenByDescending { it.filetype },
        )
        val allUrls = sorted.flatMap(MvStreamCandidate::urls).distinct()
        val mp4Urls = sorted.filter { it.streamType == "mp4" }.flatMap(MvStreamCandidate::urls).distinct()
        return wrapped(buildJsonObject {
            put("vid", vid)
            put("url", allUrls.firstOrNull().orEmpty())
            put("urls", buildJsonArray { allUrls.forEach(::add) })
            put("mp4Urls", buildJsonArray { mp4Urls.forEach(::add) })
            put("files", buildJsonArray {
                sorted.forEach { candidate ->
                    add(buildJsonObject {
                        put("filetype", candidate.filetype)
                        put("streamType", candidate.streamType)
                        put("format", candidate.streamType)
                        put("urls", buildJsonArray { candidate.urls.forEach(::add) })
                    })
                }
            })
        })
    }

    private fun fetchSingerMvList(
        singerMid: String,
        offset: Int,
        limit: Int,
        credential: DirectCredential?,
        artistName: String = "",
    ): JsonObject {
        val data = cgi(
            "MvService.MvInfoProServer",
            "GetSingerMvList",
            buildJsonObject {
                put("singermid", singerMid)
                put("order", 1)
                put("start", offset)
                put("count", limit)
                put("tagid", 0)
            },
            credential,
            commOverride = desktopMvComm(credential),
        )
        val rawList = data.array("list", "mvList", "mvs")
        val total = data.firstLong("total", "total_mv", "totalMv")
            .takeIf { it > 0 } ?: (offset + rawList.size).toLong()
        val mvs = rawList.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            enrichVideoObject(obj, fallbackArtistName = artistName, fallbackArtistMid = singerMid)
        }
        return buildJsonObject {
            put("mvs", JsonArray(mvs))
            put("total", total)
            put("more", data.flag("hasmore", "has_more") || (total > 0 && offset + mvs.size < total && mvs.isNotEmpty()))
        }
    }

    private fun artistMvs(query: Map<String, String>, credential: DirectCredential?): JsonObject {
        val id = query["id"].orEmpty().trim()
        if (id.isBlank()) throw ApiException(ErrorKind.NotFound)
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
        val artistName = query["artistName"].orEmpty().trim()
        return wrapped(fetchSingerMvList(id, offset, limit, credential, artistName))
    }

    private fun songQualities(query: Map<String, String>): JsonObject {
        val mid = query["mid"].orEmpty()
        if (!mid.matches(Regex("[A-Za-z0-9]{1,64}"))) throw ApiException(ErrorKind.NotFound)
        // ct=24 is the client identity that returns the full quality size table; the
        // default ct=11 shape zeroes out 320k/FLAC even when the files exist.
        val data = cgi("music.pf_song_detail_svr", "get_song_detail_yqq",
            buildJsonObject { put("song_mid", mid) }, null,
            commOverride = buildJsonObject {
                put("ct", 24)
                put("cv", 0)
                put("format", "json")
            })
        val track = data["track_info"] as? JsonObject
        val file = track?.get("file") as? JsonObject ?: JsonObject(emptyMap())
        fun size(key: String): Long = file.firstLong(key)
        val newSizes = file.array("size_new").mapNotNull { (it as? JsonPrimitive)?.longOrNull }
        fun new(index: Int): Boolean = newSizes.getOrNull(index)?.let { it > 0 } == true
        val available = buildJsonObject {
            put("standard", size("size_128mp3") > 0 || size("size_96aac") > 0 || size("size_48aac") > 0)
            put("exhigh", size("size_320mp3") > 0 || size("size_192aac") > 0 ||
                size("size_192ogg") > 0 || new(3))
            put("lossless", size("size_flac") > 0 || new(5))
            put("hires", size("size_hires") > 0)
            put("dolby", size("size_dolby") > 0)
            put("qq_dts_x", size("size_dts") > 0 || new(9))
            put("qq_master", new(0) || size("size_ape") > 0)
            put("qq_surround", new(1))
            put("qq_studio", new(2))
            put("qq_nac", new(7))
        }
        return wrapped(buildJsonObject { put("available", available) })
    }

    private fun songFavoriteCount(query: Map<String, String>): JsonObject {
        val mid = query["mid"].orEmpty()
        if (!mid.matches(Regex("[A-Za-z0-9]{1,64}"))) throw ApiException(ErrorKind.NotFound)
        val data = cgi("music.musicasset.SongFavRead", "GetSongFansNumberByMid", buildJsonObject {
            put("v_songMid", buildJsonArray { add(JsonPrimitive(mid)) })
        }, null)
        val count = ((data["m_numbers"] as? JsonObject)?.get(mid) as? JsonPrimitive)?.longOrNull ?: 0L
        val display = ((data["m_show"] as? JsonObject)?.get(mid) as? JsonPrimitive)?.contentOrNull.orEmpty()
        return wrapped(buildJsonObject {
            put("count", count)
            put("display", display)
        })
    }

    private class PlaybackTimeout : RuntimeException()

    private suspend fun songUrl(query: Map<String, String>, credential: DirectCredential?): JsonObject {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(playbackTimeoutMillis)
        val mid = query["id"].orEmpty()
        if (!mid.matches(Regex("[A-Za-z0-9]{1,64}"))) throw ApiException(ErrorKind.NotFound)
        val mediaMid = query["mediaMid"].orEmpty().takeIf { it.matches(Regex("[A-Za-z0-9]{1,64}")) } ?: mid
        val requested = query["level"].orEmpty().ifBlank { "standard" }
        val candidates = QqMusicStreamQuality.candidates(requested, supportsDolby = true, supportsDtsX = true)
        var lastResult = 0L
        var rejected = false
        var hadAddress = false
        var timedOut = false
        val candidateLimit = TimeUnit.MILLISECONDS.toNanos(playbackCandidateTimeoutMillis)
        for ((index, candidate) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            val now = System.nanoTime()
            val remaining = deadline - now
            if (remaining <= 0) break
            // Preserve a chance for each lower encoding without compressing the top candidate
            // when the total budget is roomy; small total budgets split proportionally.
            val candidateDeadline = now + qqPlaybackCandidateBudgetNanos(
                remaining, candidateLimit, candidates.size - index,
            )
            try {
                val filename = candidate.filename(mid, mediaMid)
                val resolved = playbackFile(filename, mid, credential, candidateDeadline)
                if (resolved.result != 0L || lastResult == 0L) lastResult = resolved.result
                if (resolved.url.isBlank()) {
                    log(
                        "QQ direct vkey ${candidate.prefix} empty " +
                            "(result=${resolved.result} retcode=${resolved.retcode} " +
                            "subcode=${resolved.subcode} errtype=${resolved.errtype.ifBlank { "none" }} " +
                            "sip=${resolved.sipCount})",
                    )
                    if (resolved.rejected) { rejected = true; break }
                    continue
                }
                hadAddress = true
                resolvePlayableStreamUrl(candidate, resolved.url, resolved.data, credential, candidateDeadline)?.let { playable ->
                    return streamUrlResponse(candidate, requested, playable.url, resolved.data, playable.sizeBytes)
                }
                if (!resolved.usedEvkey) {
                    val evkeyResolved = evkeyPlaybackFile(filename, mid, credential, candidateDeadline)
                    if (evkeyResolved.result != 0L && lastResult == 0L) lastResult = evkeyResolved.result
                    if (evkeyResolved.url.isNotBlank()) {
                        hadAddress = true
                        resolvePlayableStreamUrl(candidate, evkeyResolved.url, evkeyResolved.data, credential, candidateDeadline)?.let { playable ->
                            return streamUrlResponse(candidate, requested, playable.url, evkeyResolved.data, playable.sizeBytes)
                        }
                    } else {
                        // Standard UrlGetVkey already accepted the session for this candidate, so an
                        // EVkey-only 104009 refusal must not abort remaining standard-route encodings.
                        log(
                            "QQ direct evkey ${candidate.prefix} empty " +
                                "(result=${evkeyResolved.result} retcode=${evkeyResolved.retcode} " +
                                "subcode=${evkeyResolved.subcode} errtype=${evkeyResolved.errtype.ifBlank { "none" }} " +
                                "sip=${evkeyResolved.sipCount})",
                        )
                    }
                }
                log("QQ direct stream ${candidate.prefix} unavailable")
            } catch (_: PlaybackTimeout) {
                timedOut = true
                log("QQ direct stream ${candidate.prefix} reached its time limit")
            }
        }
        // A rejected ticket fails for every quality, so it is reported as a session problem rather
        // than as "this song has no playable source". Server keeps the cached-audio fallback that a
        // forbidden-looking kind would suppress.
        if (rejected) throw ApiException(ErrorKind.Server, VKEY_SESSION_REJECTED, VKEY_REJECTED_MESSAGE)
        val totalExpired = deadline - System.nanoTime() <= 0
        if (timedOut || totalExpired) {
            log("QQ direct playback time limit (totalExpired=$totalExpired result=$lastResult hadAddress=$hadAddress)")
            if (lastResult == 0L) {
                throw ApiException(
                    ErrorKind.AudioUnavailable,
                    userMessage = if (totalExpired) "QQ 音乐取址超时，请稍后重试"
                    else "QQ 音乐部分音质取址超时，未找到可播放音源",
                )
            }
        }
        throw ApiException(
            ErrorKind.AudioUnavailable,
            lastResult.toInt(),
            if (hadAddress) "腾讯已返回播放地址，但音频节点拒绝访问或文件不存在；请导出日志排查节点连接"
            else "腾讯未返回播放地址（返回码 $lastResult），请检查登录授权；该结果不能单独确定为地区限制",
        )
    }

    private fun streamUrlResponse(
        candidate: QqMusicStreamQuality,
        requested: String,
        url: String,
        data: JsonObject,
        probedSizeBytes: Long = 0L,
    ): JsonObject = wrapped(buildJsonObject {
        put("url", url)
        put("level", candidate.level)
        put("requestedLevel", requested)
        put("type", candidate.format)
        put("expi", (data.firstLong("expiration").takeIf { it > 0 } ?: 120) / 2)
        put("size", probedSizeBytes.takeIf { it > 0L } ?: payloadSize(candidate.prefix))
        put("br", candidate.nominalBitrate.takeIf { it > 0 } ?: payloadBitrate(candidate.prefix))
    })

    private data class PlaybackFile(
        val url: String,
        val result: Long,
        val data: JsonObject,
        val rejected: Boolean = false,
        val retcode: Long = 0L,
        val subcode: Long = 0L,
        val errtype: String = "",
        val sipCount: Int = 0,
        val usedEvkey: Boolean = false,
    )

    private enum class StreamProbeResult { Available, Rejected, Inconclusive }

    private data class StreamProbeOutcome(
        val result: StreamProbeResult,
        val status: Int = 0,
        val sizeBytes: Long = 0L,
    )

    private data class PlayableStream(
        val url: String,
        val sizeBytes: Long = 0L,
    )

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') || host.matches(Regex("""\d+(?:\.\d+){3}"""))

    private fun safeLogHost(url: String): String {
        val host = url.toHttpUrlOrNull()?.host.orEmpty()
        return when {
            host.isBlank() -> "unknown"
            isIpLiteral(host) -> "ip-node"
            else -> host
        }
    }

    private fun normalizeOriginUrl(raw: String): HttpUrl? {
        val parsed = raw.trim().toHttpUrlOrNull() ?: return null
        if (parsed.scheme !in setOf("http", "https") || parsed.host.isBlank()) return null
        return parsed
    }

    private fun originString(url: HttpUrl): String =
        url.newBuilder()
            .encodedPath(url.encodedPath.trimEnd('/') + "/")
            .query(null)
            .fragment(null)
            .build()
            .toString()

    private fun buildStreamUrl(origin: String, relativePurl: String): String? {
        val parsed = normalizeOriginUrl(origin) ?: return null
        return parsed.newBuilder()
            .encodedPath(parsed.encodedPath.trimEnd('/') + "/")
            .build()
            .resolve(relativePurl.trimStart('/'))
            ?.toString()
    }

    private fun extractSipOrigins(data: JsonObject): List<String> =
        data.array("sip").mapNotNull { item ->
            val raw = (item as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            normalizeOriginUrl(raw)?.let(::originString)
        }.distinct()

    private fun cdnDispatchOrigins(credential: DirectCredential?, deadline: Long): List<String> {
        val cached = dispatchedStreamOrigins
        if (cached.isNotEmpty() && clockMillis() - dispatchedStreamOriginsAt < CDN_DISPATCH_TTL_MS) {
            return cached
        }
        val data = try {
            cgi(
                "CDN.SrfCdnDispatchServer",
                "GetCdnDispatch",
                buildJsonObject {
                    put("guid", playbackGuid)
                    put("calltype", 0)
                    put("userip", "")
                },
                credential,
                extraComm = playbackComm(),
                userAgent = "QQMusic 14090008(android 15)",
                deadline = deadline,
            )
        } catch (failure: ApiException) {
            log("QQ direct CDN dispatch skipped: ${failure.javaClass.simpleName}")
            return emptyList()
        }
        val origins = extractSipOrigins(data)
        if (origins.isNotEmpty()) {
            dispatchedStreamOrigins = origins
            dispatchedStreamOriginsAt = clockMillis()
        }
        return origins
    }

    /**
     * Ask the CDN for the first bytes of a resolved stream. The vkey API only proves that QQ
     * issued a URL, not that the encoding exists; a missing file answers 404 with a JSON body,
     * while a playable one answers 206 (or 200 when the CDN ignores `Range`).
     *
     * Only a 2xx response confirms the node is healthy and eligible for [preferredStreamOrigin].
     * Any 4xx (including 403 and 404) is treated as [StreamProbeResult.Rejected] so alternate CDN
     * origins can still be tried, while 5xx and transport errors are treated as
     * [StreamProbeResult.Inconclusive] so a failing node can still be used as a best-effort last
     * resort without polluting [preferredStreamOrigin].
     */
    private fun probeStream(url: String, deadline: Long): StreamProbeOutcome {
        val call = streamProbe.newCall(Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Range", "bytes=0-1")
            .get().build())
        return try {
            call.timeout().timeout(6, TimeUnit.SECONDS)
            call.applyPlaybackDeadline(deadline)
            call.execute().use { response ->
                checkPlaybackDeadline(deadline)
                log("QQ direct CDN host=${safeLogHost(url)} HTTP ${response.code}")
                when {
                    response.isSuccessful -> {
                        val sizeBytes = parseProbeTotalSize(response.code, response.header("Content-Range"), response.header("Content-Length"))
                        StreamProbeOutcome(StreamProbeResult.Available, response.code, sizeBytes)
                    }
                    response.code in 400..499 ->
                        StreamProbeOutcome(StreamProbeResult.Rejected, response.code)
                    else ->
                        StreamProbeOutcome(StreamProbeResult.Inconclusive, response.code)
                }
            }
        } catch (failure: IOException) {
            checkPlaybackDeadline(deadline)
            // Do not log the exception text: it may contain the signed URL or ticket.
            log("QQ direct CDN host=${safeLogHost(url)} network failure=${failure.javaClass.simpleName}")
            StreamProbeOutcome(StreamProbeResult.Inconclusive, 0)
        }
    }

    private fun parseProbeTotalSize(code: Int, contentRange: String?, contentLength: String?): Long {
        if (!contentRange.isNullOrBlank()) {
            val slash = contentRange.lastIndexOf('/')
            if (slash >= 0) {
                val total = contentRange.substring(slash + 1).trim().toLongOrNull()
                if (total != null && total > 0L) return total
            }
        }
        if (code == 200) {
            val total = contentLength?.trim()?.toLongOrNull()
            if (total != null && total > 0L) return total
        }
        return 0L
    }

    private fun resolvePlayableStreamUrl(
        candidate: QqMusicStreamQuality,
        rawPurl: String,
        data: JsonObject,
        credential: DirectCredential?,
        deadline: Long,
    ): PlayableStream? {
        val triedOrigins = mutableSetOf<String>()
        var firstInconclusiveFallback: String? = null
        var recoveredAfterFailure = false
        val relativePurl = if (rawPurl.startsWith("http://") || rawPurl.startsWith("https://")) {
            val parsed = rawPurl.toHttpUrlOrNull() ?: return null
            val outcome = probeStream(rawPurl, deadline)
            when (outcome.result) {
                StreamProbeResult.Available -> return PlayableStream(rawPurl, outcome.sizeBytes)
                StreamProbeResult.Rejected -> {
                    recoveredAfterFailure = true
                    log("QQ direct stream ${candidate.prefix} rejected (status=${outcome.status} host=${safeLogHost(rawPurl)})")
                }
                StreamProbeResult.Inconclusive -> {
                    recoveredAfterFailure = true
                    firstInconclusiveFallback = rawPurl
                }
            }
            if (!parsed.host.endsWith(".qq.com", ignoreCase = true)) {
                return firstInconclusiveFallback?.let { PlayableStream(it) }
            }
            triedOrigins += "${parsed.scheme}://${parsed.host}/"
            parsed.encodedPath.trimStart('/') + parsed.encodedQuery?.let { "?$it" }.orEmpty()
        } else {
            rawPurl.trimStart('/')
        }

        val responseSipOrigins = extractSipOrigins(data)
        val normalizedDefaults = defaultStreamOrigins.mapNotNull { normalizeOriginUrl(it)?.let(::originString) }
        val primaryOrigins = linkedSetOf<String>().apply {
            preferredStreamOrigin?.takeIf { it !in triedOrigins }?.let(::add)
            responseSipOrigins.filter { it !in triedOrigins }.forEach(::add)
            if (responseSipOrigins.isEmpty()) {
                cdnDispatchOrigins(credential, deadline)
                    .filter { it !in triedOrigins }
                    .take(MAX_CDN_DISPATCH_ORIGINS)
                    .forEach(::add)
            }
            normalizedDefaults.filter { it !in triedOrigins }.forEach(::add)
        }

        val primaryLimit = if (responseSipOrigins.isNotEmpty()) {
            (MAX_STREAM_ORIGINS_PER_CANDIDATE - MAX_CDN_DISPATCH_ORIGINS).coerceAtLeast(1)
        } else {
            MAX_STREAM_ORIGINS_PER_CANDIDATE
        }

        var probesUsed = 0
        fun probeOriginList(origins: Iterable<String>, limit: Int = MAX_STREAM_ORIGINS_PER_CANDIDATE): PlayableStream? {
            for (origin in origins) {
                if (probesUsed >= limit) break
                if (!triedOrigins.add(origin)) continue
                val url = buildStreamUrl(origin, relativePurl) ?: continue
                probesUsed++
                val outcome = probeStream(url, deadline)
                when (outcome.result) {
                    StreamProbeResult.Available -> {
                        preferredStreamOrigin = origin
                        if (recoveredAfterFailure) {
                            log("QQ direct stream ${candidate.prefix} recovered (host=${safeLogHost(url)})")
                        }
                        return PlayableStream(url, outcome.sizeBytes)
                    }
                    StreamProbeResult.Rejected -> {
                        recoveredAfterFailure = true
                        if (preferredStreamOrigin == origin) preferredStreamOrigin = null
                        log("QQ direct stream ${candidate.prefix} rejected (status=${outcome.status} host=${safeLogHost(url)})")
                    }
                    StreamProbeResult.Inconclusive -> {
                        recoveredAfterFailure = true
                        if (preferredStreamOrigin == origin) preferredStreamOrigin = null
                        if (firstInconclusiveFallback == null) firstInconclusiveFallback = url
                    }
                }
            }
            return null
        }

        probeOriginList(primaryOrigins, limit = primaryLimit)?.let { return it }

        if (responseSipOrigins.isNotEmpty() && probesUsed < MAX_STREAM_ORIGINS_PER_CANDIDATE) {
            val dispatchOrigins = cdnDispatchOrigins(credential, deadline)
                .filter { it !in triedOrigins }
                .take(MAX_CDN_DISPATCH_ORIGINS)
            probeOriginList(dispatchOrigins)?.let { return it }
            if (probesUsed < MAX_STREAM_ORIGINS_PER_CANDIDATE) {
                probeOriginList(primaryOrigins)?.let { return it }
            }
        }

        firstInconclusiveFallback?.let { fallback ->
            log("QQ direct stream ${candidate.prefix} probe fallback (host=${safeLogHost(fallback)})")
            return PlayableStream(fallback)
        }
        return null
    }

    /**
     * One file's playback address. QQ answers `104009` (`msg` "<ip>;invalidq;") when it rejects the
     * playback ticket, or `104003` when the standard VKey route denies the track or quality. Each
     * non-playable attempt falls through to the EVkey web route (trying a fresh guid first only
     * when `104009` rejected the ticket) so the same account's web authorization can resolve it.
     */
    private fun playbackFile(filename: String, mid: String, credential: DirectCredential?, deadline: Long): PlaybackFile {
        var last = PlaybackFile("", 0L, JsonObject(emptyMap()), rejected = false)
        var lastNonzeroResult = 0L
        var standardRejected = false
        for (route in 0..2) {
            if (route == 1 && !standardRejected) continue
            val data = try {
                when (route) {
                    0 -> vkeyBatch(filename, mid, credential, playbackGuid, deadline)
                    1 -> vkeyBatch(filename, mid, credential, randomGuid(), deadline)
                    else -> evkeyBatch(filename, mid, credential, deadline)
                }
            } catch (failure: ApiException) {
                val isKnownRefusal = failure.status in setOf(VKEY_NO_RIGHTS, VKEY_SESSION_REJECTED)
                if (route == 2) {
                    if (failure.kind == ErrorKind.Unauthorized) throw failure
                    if (isKnownRefusal) {
                        if (lastNonzeroResult == 0L || standardRejected) {
                            lastNonzeroResult = failure.status.toLong()
                        }
                        last = PlaybackFile(
                            url = "",
                            result = lastNonzeroResult,
                            data = JsonObject(emptyMap()),
                            rejected = standardRejected && failure.status == VKEY_SESSION_REJECTED,
                            retcode = failure.status.toLong(),
                            usedEvkey = true,
                        )
                        log("QQ direct playback route=2 refusal=${failure.status}")
                    } else {
                        if (lastNonzeroResult == 0L && failure.status != 0) {
                            lastNonzeroResult = failure.status.toLong()
                        }
                        log("QQ direct playback route=2 failed (kind=${failure.kind} status=${failure.status})")
                    }
                    continue
                }
                if (!isKnownRefusal) throw failure
                standardRejected = failure.status == VKEY_SESSION_REJECTED
                lastNonzeroResult = failure.status.toLong()
                last = PlaybackFile(
                    url = "",
                    result = lastNonzeroResult,
                    data = JsonObject(emptyMap()),
                    rejected = standardRejected,
                    retcode = lastNonzeroResult,
                    usedEvkey = false,
                )
                log("QQ direct playback route=$route refusal=${failure.status}")
                continue
            }
            val parsed = parsePlaybackFile(route, data, usedEvkey = route == 2)
            if (parsed.url.isNotBlank()) return parsed
            if (route < 2) {
                standardRejected = parsed.rejected
                last = parsed
                if (parsed.result != 0L) lastNonzeroResult = parsed.result
            } else {
                last = parsed.copy(rejected = standardRejected && parsed.rejected)
                if (parsed.result != 0L && (lastNonzeroResult == 0L || standardRejected)) {
                    lastNonzeroResult = parsed.result
                }
            }
        }
        return if (last.result == 0L && lastNonzeroResult != 0L) last.copy(result = lastNonzeroResult) else last
    }

    private fun evkeyPlaybackFile(filename: String, mid: String, credential: DirectCredential?, deadline: Long): PlaybackFile {
        val data = try {
            evkeyBatch(filename, mid, credential, deadline)
        } catch (failure: ApiException) {
            if (failure.kind == ErrorKind.Unauthorized) throw failure
            val status = failure.status.toLong()
            if (failure.status in setOf(VKEY_NO_RIGHTS, VKEY_SESSION_REJECTED)) {
                log("QQ direct playback route=2 refusal=${failure.status}")
            } else {
                log("QQ direct playback route=2 failed (kind=${failure.kind} status=${failure.status})")
            }
            return PlaybackFile(
                url = "",
                result = status,
                data = JsonObject(emptyMap()),
                rejected = failure.status == VKEY_SESSION_REJECTED,
                retcode = status,
                usedEvkey = true,
            )
        }
        return parsePlaybackFile(route = 2, data = data, usedEvkey = true)
    }

    private fun parsePlaybackFile(route: Int, data: JsonObject, usedEvkey: Boolean): PlaybackFile {
        val row = data.array("midurlinfo").firstOrNull() as? JsonObject
        val retcode = data.firstLong("retcode")
        val result = row?.firstLong("result") ?: retcode
        val subcode = row?.firstLong("subcode") ?: 0L
        val errtype = row?.firstText("errtype").orEmpty()
        val sipCount = data.array("sip").size
        val purl = row?.firstText("purl", "wifiurl", "flowurl").orEmpty()
        log("QQ direct playback route=$route result=$result retcode=$retcode address=${purl.isNotBlank()} nodes=$sipCount")
        val rejected = result.toInt() == VKEY_SESSION_REJECTED ||
            retcode.toInt() == VKEY_SESSION_REJECTED
        return PlaybackFile(
            url = purl,
            result = result,
            data = data,
            rejected = rejected,
            retcode = retcode,
            subcode = subcode,
            errtype = errtype,
            sipCount = sipCount,
            usedEvkey = usedEvkey,
        )
    }

    private fun vkeyBatch(
        filename: String, mid: String, credential: DirectCredential?, guid: String, deadline: Long,
    ): JsonObject =
        cgi("music.vkey.GetVkey", "UrlGetVkey", buildJsonObject {
            put("uin", credential?.stringMusicId ?: "0")
            put("filename", buildJsonArray { add(JsonPrimitive(filename)) })
            put("guid", guid)
            put("songmid", buildJsonArray { add(JsonPrimitive(mid)) })
            put("songtype", buildJsonArray { add(JsonPrimitive(0)) })
            put("ctx", 0)
        }, credential, extraComm = playbackComm(), userAgent = "QQMusic 14090008(android 15)", deadline = deadline)

    /**
     * The `music.vkey.GetEVkey` route the web player uses. It accepts the same credential where
     * `UrlGetVkey` answers 104009, and is keyed by the `ct:24` / `cv:0` comm shape rather than the
     * Android client identity, so it builds its own comm instead of [playbackComm].
     */
    private fun evkeyBatch(
        filename: String, mid: String, credential: DirectCredential?, deadline: Long,
    ): JsonObject =
        cgi("music.vkey.GetEVkey", "CgiGetEVkey", buildJsonObject {
            put("filename", buildJsonArray { add(JsonPrimitive(filename)) })
            put("guid", playbackGuid)
            put("songmid", buildJsonArray { add(JsonPrimitive(mid)) })
            put("songtype", buildJsonArray { add(JsonPrimitive(0)) })
            put("uin", credential?.stringMusicId ?: "0")
            put("loginflag", 1)
            put("platform", "20")
            put("xcdn", 1)
        }, credential, commOverride = evkeyComm(credential), deadline = deadline)

    private fun evkeyComm(credential: DirectCredential?): JsonObject = buildJsonObject {
        put("ct", 24)
        put("cv", 0)
        put("format", "json")
        put("inCharset", "utf-8")
        put("outCharset", "utf-8")
        put("notice", 0)
        put("platform", "yqq.json")
        put("needNewCode", 1)
        put("uin", credential?.stringMusicId?.ifBlank { "0" } ?: "0")
        put("OpenUDID", playbackGuid)
        put("udid", playbackGuid)
        if (credential?.valid == true) {
            put("qq", credential.stringMusicId.ifBlank { credential.musicId.toString() })
            put("authst", credential.musicKey)
            put("tmeLoginType", credential.loginType)
        }
    }

    private fun playbackComm(): JsonObject = buildJsonObject {
        put("cv", 14_090_008)
        put("v", 14_090_008)
        put("chid", "10003505")
        put("QIMEI", "")
        put("OpenUDID", playbackGuid)
        put("udid", playbackGuid)
        put("OpenUDID2", playbackGuid)
        put("aid", playbackGuid.substring(0, 16))
        put("os_ver", "15")
        put("phonetype", "MI 6")
        put("devicelevel", "29")
        put("newdevicelevel", "29")
        put("rom", "xiaomi/iarim/sagit:10/eomam.200122.001/7654321:user/release-keys")
    }

    private fun lyric(query: Map<String, String>): JsonObject {
        val mid = query["id"].orEmpty().trim()
        if (mid.isNotBlank()) {
            try {
                val numericId = mid.takeIf { it.isNotEmpty() && it[0] != '0' }?.toLongOrNull()?.takeIf { it > 0 }
                val param = buildJsonObject {
                    if (numericId != null) put("songID", numericId) else put("songMID", mid)
                    put("crypt", 0)
                    put("qrc", 1)
                    put("trans", 1)
                    put("roma", 1)
                }
                val data = cgi(
                    "music.musichallSong.PlayLyricInfo",
                    "GetPlayLyricInfo",
                    param,
                    credential = null,
                    client = lyricCgiHttp,
                    commOverride = desktopMvComm(null),
                )
                val rawLyric = data.firstText("lyric")
                if (rawLyric.isNotBlank()) {
                    val isQrc = data.firstLong("qrc") == 1L || QqLyricsDecoder.isEncryptedQrcHex(rawLyric)
                    val rawTrans = data.firstText("trans")
                    val rawRoma = data.firstText("roma")
                    return buildJsonObject {
                        if (isQrc) {
                            put("qrc", rawLyric)
                            put("lrc", "")
                        } else {
                            put("lrc", QqLyricsDecoder.decodeBase64Strict(rawLyric))
                        }
                        put("tlyric", QqLyricsDecoder.decodeBase64Strict(rawTrans))
                        put("romalrc", QqLyricsDecoder.decodeBase64Strict(rawRoma))
                        put("source", "QQ 音乐直连")
                    }
                }
            } catch (e: Exception) {
                log("QQ direct PlayLyricInfo failed, falling back to legacy lyric: ${e.message}")
            }
        }
        val url = legacyLyricUrl.toHttpUrl().newBuilder()
            .addQueryParameter("songmid", mid)
            .addQueryParameter("g_tk", "5381")
            .addQueryParameter("loginUin", "0")
            .addQueryParameter("hostUin", "0")
            .addQueryParameter("format", "json")
            .addQueryParameter("inCharset", "utf8")
            .addQueryParameter("outCharset", "utf-8")
            .addQueryParameter("platform", "yqq")
            .build()
        val response = execute(http, Request.Builder().url(url)
            .header("Referer", "https://y.qq.com/portal/player.html")
            .header("User-Agent", USER_AGENT)
            .get().build())
        val root = parseJson(response.use { it.body.string() })
        fun decoded(key: String): String = QqLyricsDecoder.decodeBase64Strict(root.firstText(key))
        return buildJsonObject {
            put("lrc", decoded("lyric"))
            put("tlyric", decoded("trans"))
            put("romalrc", decoded("roma"))
            put("source", "QQ 音乐直连")
        }
    }

    private fun playlist(query: Map<String, String>, rawFull: Boolean = false,
        credential: DirectCredential? = null, aiDissInfo: Boolean = false,
        mobileAi: Boolean = false, optType: Int = 1,
        compactAuthComm: Boolean = true): JsonObject {
        val id = query["id"].orEmpty()
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,100}"))) throw ApiException(ErrorKind.NotFound)
        val numeric = id.toLongOrNull()
        val requestedDirectory = ownedPlaylistDirectories[id]?.toLongOrNull()
        val authComm = credential?.takeIf { compactAuthComm }?.let {
            buildJsonObject {
                put("uin", it.stringMusicId.ifBlank { it.musicId.toString() })
                put("ct", 19)
                put("cv", 0)
                put("format", "json")
                put("authst", it.musicKey)
            }
        } ?: JsonObject(emptyMap())
        val dailyRequest = query["daily"] == "1"
        val playlistNumeric = query["dirid"]?.toLongOrNull() ?: requestedDirectory ?: numeric
        val rows = mutableListOf<JsonElement>()
        var info: JsonObject? = null
        var total = 0L
        for (currentPage in 1..100) {
            val data = cgi(
                if (aiDissInfo || mobileAi) "music.srfDissInfo.aiDissInfo" else "music.srfDissInfo.DissInfo",
                if (mobileAi) "mobile_get_aiDissinfo" else if (aiDissInfo) "get_aiDissinfo" else "CgiGetDiss",
                buildJsonObject {
                    if (credential != null || aiDissInfo || mobileAi || dailyRequest) put("new_format", 1)
                    if (playlistNumeric != null) put("disstid", JsonPrimitive(playlistNumeric))
                    else put("disstid", id)
                    put("dirid", JsonPrimitive(query["dirid"]?.toLongOrNull() ?: requestedDirectory ?: 0L))
                    put("tag", true)
                    put("song_begin", (currentPage - 1) * 100)
                    put("song_num", 100)
                    put("userinfo", true)
                    put("orderlist", true)
                    put("onlysonglist", false)
                    (query["encryptUin"] ?: credential?.encryptUin?.takeIf(String::isNotBlank)
                        ?: credential?.stringMusicId)?.takeIf(String::isNotBlank)
                        ?.let { put("enc_host_uin", it) }
                    if (credential != null || aiDissInfo || mobileAi || dailyRequest) {
                        put("optype", optType)
                        put("need_game_ad", if (playlistNumeric == 201L) 0 else 1)
                        put("guid", randomGuid())
                        put("update_rtime", 0)
                        put("is_mobile", 1)
                        put("censor_status", 1)
                        put("local_time", System.currentTimeMillis() / 1_000)
                        put("rec_flag", 1)
                        put("dsb", 1)
                    }
                },
                credential,
                commOverride = authComm.takeIf { credential != null },
            )
            info = info ?: (data["dirinfo"] as? JsonObject)
            val batch = data.array("songlist")
            rows.addAll(batch)
            total = data.firstLong("total_song_num", "songlist_size").takeIf { it > 0 } ?: rows.size.toLong()
            if (!data.flag("hasmore") || batch.isEmpty() || rows.size >= total) break
        }
        val dirinfo = info ?: buildJsonObject { put("id", id) }
        val playlist = buildJsonObject {
            dirinfo.forEach { (key, value) -> put(key, value) }
            put("id", dirinfo.firstText("id").ifBlank { id })
            put("tid", dirinfo.firstText("id").ifBlank { id })
            put("dissid", dirinfo.firstText("id").ifBlank { id })
            put("name", dirinfo.firstText("title", "name"))
            put("cover", dirinfo.firstText("picurl"))
            put("count", total)
            put("songnum", total)
            put("songs", JsonArray(rows))
            put("songlist", JsonArray(rows))
            put("more", rows.size < total)
            put("hasmore", rows.size < total)
        }
        return if (rawFull) wrapped(buildJsonObject {
            put("response", buildJsonObject {
                put("code", 0)
                put("cdlist", buildJsonArray { add(playlist) })
            })
        }) else wrapped(playlist)
    }

    private fun userPlaylists(credential: DirectCredential): JsonObject {
        if (credential.encryptUin.isBlank())
            throw ApiException(ErrorKind.Unauthorized, userMessage = "QQ 音乐凭证缺少加密账号标识，请重新登录")
        val created = cgi("music.musicasset.PlaylistBaseRead", "GetPlaylistByUin",
            buildJsonObject { put("uin", credential.stringMusicId) }, credential)
        val favorites = cgi("music.musicasset.PlaylistFavRead", "CgiGetPlaylistFavInfo",
            buildJsonObject { put("uin", credential.encryptUin); put("offset", 0); put("size", 200) }, credential)
        val rows = mutableListOf<JsonElement>()
        created.array("v_playlist", "playlist", "playlists").forEach { value ->
            val row = value as? JsonObject ?: return@forEach
            val tid = row.identifier("tid", "dirId", "id")
            val directory = row.identifier("dirId", "dirid")
            if (tid.isNotBlank() && directory.isNotBlank()) ownedPlaylistDirectories[tid] = directory
            rows += buildJsonObject {
                row.forEach { (key, child) -> put(key, child) }
                put("id", tid)
                put("tid", tid)
                put("dirId", directory)
                put("name", row.firstText("dirName", "title", "name"))
                put("cover", row.firstText("picUrl", "cover", "logo"))
                put("songnum", row.firstLong("songNum", "songnum", "count"))
                put("owned", true)
            }
        }
        favorites.array("playlists", "playlist", "v_playlist").forEach { value ->
            val row = value as? JsonObject ?: return@forEach
            rows += buildJsonObject {
                row.forEach { (key, child) -> put(key, child) }
                put("id", row.identifier("dissid", "tid", "id"))
                put("tid", row.identifier("dissid", "tid", "id"))
                put("name", row.firstText("dissname", "title", "name"))
                put("cover", row.firstText("logo", "picurl", "cover"))
                put("songnum", row.firstLong("songnum", "songNum", "count"))
                put("owned", false)
            }
        }
        return wrapped(buildJsonObject {
            put("playlist", JsonArray(rows.distinctBy { (it as JsonObject).firstText("id") }))
            put("more", false)
        })
    }

    private fun likedSongs(credential: DirectCredential, query: Map<String, String>): JsonObject {
        if (credential.encryptUin.isBlank())
            throw ApiException(ErrorKind.Unauthorized, userMessage = "QQ 音乐凭证缺少加密账号标识，请重新登录")
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 100
        val data = cgi("music.srfDissInfo.DissInfo", "CgiGetDiss", buildJsonObject {
            put("disstid", 0)
            put("dirid", 201)
            put("tag", true)
            put("song_begin", offset)
            put("song_num", limit)
            put("userinfo", true)
            put("orderlist", true)
            put("onlysonglist", true)
            put("enc_host_uin", credential.encryptUin)
        }, credential)
        val songs = data.array("songlist")
        val total = data.firstLong("total_song_num", "songlist_size")
        return wrapped(buildJsonObject {
            put("songs", JsonArray(songs))
            put("total", total)
            put("more", data.flag("hasmore") || offset + songs.size < total)
        })
    }

    private fun subscriptionStatus(credential: DirectCredential, query: Map<String, String>): JsonObject {
        val type = query["type"].orEmpty()
        val ids = query["ids"].orEmpty().split(',').filter(String::isNotBlank)
        if (type == "song") {
            val liked = songFavoriteStatuses(credential, ids)
            val items = ids.map { id ->
                buildJsonObject {
                    put("id", id)
                    val state = liked[id]
                    put("status", when (state) {
                        true -> "subscribed"
                        false -> "not-subscribed"
                        null -> "unknown"
                    })
                }
            }
            return wrapped(buildJsonObject { put("items", JsonArray(items)) })
        }
        if (type == "album") {
            val subscribed = mutableSetOf<String>()
            var offset = 0
            var total = 0L
            var complete = false
            for (page in 0 until 20) {
                val favorites = favoriteAlbums(credential, mapOf("offset" to "$offset", "limit" to "100"))
                val data = favorites["data"] as? JsonObject ?: JsonObject(emptyMap())
                val ids = data.array("albums", "albumList", "albumlist", "list").mapNotNull { value ->
                    (value as? JsonObject)?.identifier("albummid", "albumMid", "mid", "id")
                        ?.takeIf(String::isNotBlank)
                }
                subscribed += ids
                total = maxOf(total, data.firstLong("total"))
                // A full page without explicit paging metadata is not proof that the
                // favorite list has ended. Preserve an unknown result rather than
                // reporting an album beyond the first page as not subscribed.
                val more = data.flag("hasmore") ||
                    (total > 0 && offset + ids.size < total) ||
                    (total == 0L && ids.size >= 100)
                if (!more || ids.isEmpty()) {
                    complete = true
                    break
                }
                offset += ids.size
            }
            return wrapped(buildJsonObject {
                put("items", buildJsonArray {
                    ids.forEach { id ->
                        add(buildJsonObject {
                            put("id", id)
                            put("status", when {
                                id in subscribed -> "subscribed"
                                complete -> "not-subscribed"
                                else -> "unknown"
                            })
                        })
                    }
                })
            })
        }
        if (type == "playlist") {
            val owned = userPlaylists(credential)
            val data = owned["data"] as? JsonObject ?: JsonObject(emptyMap())
            val subscribed = data.array("playlist").mapNotNull { value ->
                (value as? JsonObject)?.identifier("tid", "dissid", "id")
            }.toSet()
            return wrapped(buildJsonObject {
                put("items", buildJsonArray {
                    ids.forEach { id ->
                        add(buildJsonObject {
                            put("id", id)
                            put("status", if (id in subscribed) "subscribed" else "not-subscribed")
                        })
                    }
                })
            })
        }
        val items = ids.map { id ->
            buildJsonObject {
                put("id", id)
                put("status", "unknown")
            }
        }
        return wrapped(buildJsonObject { put("items", JsonArray(items)) })
    }

    private fun songFavoriteStatuses(credential: DirectCredential, mids: List<String>): Map<String, Boolean?> {
        val unique = mids.filter { it.matches(Regex("[A-Za-z0-9]{1,64}")) }.distinct()
        if (unique.isEmpty()) return emptyMap()
        val data = cgi("music.musicasset.SongFavRead", "IsSongFanByMid", buildJsonObject {
            put("v_songMid", JsonArray(unique.map(::JsonPrimitive)))
        }, credential)
        val fans = data["m_fan"] as? JsonObject ?: return emptyMap()
        return unique.associateWith { mid ->
            val raw = fans[mid]
            log("QQ favorite state $mid type=${raw?.let { it::class.simpleName }} value=${raw?.toString()?.take(80)}")
            fun JsonPrimitive.flag(): Boolean? =
                booleanOrNull ?: when (contentOrNull?.lowercase()) {
                    "1", "true" -> true
                    "0", "false" -> false
                    else -> null
                }
            when (val value = raw) {
                is JsonPrimitive -> value.flag()
                is JsonObject -> (value["v_fan"] as? JsonPrimitive)?.flag()
                else -> null
            }
        }
    }

    private fun allLikedMids(credential: DirectCredential): Set<String> {
        val rows = mutableListOf<JsonElement>()
        var offset = 0
        while (offset < 100_000) {
            val data = cgi("music.srfDissInfo.DissInfo", "CgiGetDiss", buildJsonObject {
                put("disstid", 0); put("dirid", 201); put("tag", true)
                put("song_begin", offset); put("song_num", 100)
                put("userinfo", true); put("orderlist", true); put("onlysonglist", true)
                put("enc_host_uin", credential.encryptUin)
            }, credential)
            val batch = data.array("songlist")
            rows.addAll(batch)
            val total = data.firstLong("total_song_num", "songlist_size")
            if (!data.flag("hasmore") || batch.isEmpty() || rows.size >= total) break
            offset += batch.size
        }
        return rows.mapNotNull { (it as? JsonObject)?.firstText("mid")?.takeIf(String::isNotBlank) }.toSet()
    }

    private fun changeSongLike(credential: DirectCredential, body: JsonObject): JsonObject {
        val song = body["song"] as? JsonObject ?: throw ApiException(ErrorKind.Parse)
        val id = song.firstLong("id")
        val type = song.firstLong("type").toInt()
        val liked = body.flag("liked")
        val mid = song.firstText("mid")
        val current = songFavoriteStatuses(credential, listOf(mid))[mid]
        if (current == null)
            throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未返回完整收藏状态，请重试")
        if (current == liked) return wrapped(buildJsonObject { put("liked", liked) })
        val method = if (liked) "AddSonglist" else "DelSonglist"
        val acknowledgement = cgiAndroidWrite("music.musicasset.PlaylistDetailWrite", method, buildJsonObject {
            put("dirId", 201)
            put("v_songInfo", buildJsonArray {
                add(buildJsonObject { put("songId", id); put("songType", type) })
            })
        }, credential)
        val retCode = acknowledgement.firstLong("retCode", "code").toInt()
        log("QQ direct $method retCode=$retCode")
        if (retCode != 0 && retCode != 80092)
            throw ApiException(ErrorKind.Server, retCode, "QQ 音乐未确认收藏变更")
        val stillLiked = songFavoriteStatuses(credential, listOf(mid))[mid]
            ?: throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未返回收藏变更结果")
        if (stillLiked != liked) throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐收藏状态未同步，请刷新后重试")
        return wrapped(buildJsonObject { put("liked", liked) })
    }

    private fun createPlaylist(credential: DirectCredential, body: JsonObject): JsonObject {
        val name = body.firstText("name").trim()
        if (name.isBlank()) throw IllegalArgumentException("歌单名称不能为空")
        val data = cgi("music.musicasset.PlaylistBaseWrite", "AddPlaylist",
            buildJsonObject { put("dirName", name) }, credential)
        val id = data.identifier("tid", "dirId", "dirid", "id")
        return wrapped(buildJsonObject { put("tid", id); put("verified", id.isNotBlank()) })
    }

    private fun deletePlaylist(credential: DirectCredential, body: JsonObject): JsonObject {
        val tid = body.firstLong("tid").takeIf { it > 0 } ?: throw ApiException(ErrorKind.NotFound)
        val dirId = resolveOwnedPlaylistDirId(credential, tid)
        val data = cgi("music.musicasset.PlaylistBaseWrite", "DelPlaylist",
            buildJsonObject { put("dirId", dirId) }, credential)
        return wrapped(buildJsonObject { put("verified", data.firstLong("code", "retCode") == 0L) })
    }

    private fun resolveOwnedPlaylistDirId(credential: DirectCredential, tid: Long): Long {
        var directory = ownedPlaylistDirectories[tid.toString()]
        if (directory.isNullOrBlank()) {
            userPlaylists(credential)
            directory = ownedPlaylistDirectories[tid.toString()]
        }
        return directory?.toLongOrNull()?.takeIf { it > 0 }
            ?: ownedPlaylistDirectories.values.firstOrNull { it == tid.toString() }?.toLongOrNull()?.takeIf { it > 0 }
            ?: throw ApiException(ErrorKind.NotFound,
                userMessage = "找不到 QQ 音乐歌单目录，请刷新后重试")
    }

    private fun renamePlaylist(credential: DirectCredential, body: JsonObject): JsonObject {
        val tid = body.firstLong("tid").takeIf { it > 0 } ?: throw ApiException(ErrorKind.NotFound)
        val name = body.firstText("name").trim()
        if (name.isBlank() || name.codePointCount(0, name.length) > 20) throw IllegalArgumentException("歌单名称无效")
        val dirId = resolveOwnedPlaylistDirId(credential, tid)
        fun read(): JsonObject {
            val data = cgi("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo", buildJsonObject {
                put("dirid", dirId)
                put("optype", 3)
                put("tag", 1)
                put("userinfo", 0)
                put("pic_dpi", 300)
            }, credential)
            return (data["dirinfo"] as? JsonObject) ?: data
        }
        val before = read()
        val tagIds = before.array("tag").mapNotNull {
            (it as? JsonObject)?.identifier("id")?.takeIf(String::isNotBlank)
        }
        val dirShow = before.firstLong("dir_show").toInt().takeIf { it in 1..2 } ?: 1
        cgi("music.musicasset.PlaylistBaseWrite", "EditPlaylist", buildJsonObject {
            put("dirId", dirId)
            put("mask", 95)
            put("dirNewName", name)
            put("dirNewDesc", before.firstText("desc"))
            put("dirNewPicUrl", before.firstText("picurl"))
            put("dirNewPicUrl2", before.firstText("picurl2"))
            put("dirNewtaglist", tagIds.joinToString(","))
            put("dirShow", dirShow)
        }, credential)
        val after = read()
        val afterTagIds = after.array("tag").mapNotNull {
            (it as? JsonObject)?.identifier("id")?.takeIf(String::isNotBlank)
        }
        val verified = after.firstText("title", "name") == name &&
            after.firstText("desc") == before.firstText("desc") &&
            after.firstText("picurl") == before.firstText("picurl") &&
            after.firstText("picurl2") == before.firstText("picurl2") &&
            afterTagIds == tagIds &&
            after.firstLong("dir_show").toInt() == dirShow
        if (!verified) throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认歌单重命名结果，请刷新后重试")
        return wrapped(buildJsonObject { put("tid", tid); put("name", name); put("verified", true) })
    }

    private fun editPlaylistTracks(credential: DirectCredential, body: JsonObject): JsonObject {
        val tid = body.firstLong("tid").takeIf { it > 0 } ?: throw ApiException(ErrorKind.NotFound)
        val operation = body.firstText("op")
        val method = if (operation == "add") "AddSonglist" else "DelSonglist"
        val songs = body.array("songs").mapNotNull { it as? JsonObject }
        val dirId = resolveOwnedPlaylistDirId(credential, tid)
        val data = cgiAndroidWrite("music.musicasset.PlaylistDetailWrite", method, buildJsonObject {
            put("dirId", dirId)
            put("v_songInfo", buildJsonArray {
                songs.forEach { song ->
                    add(buildJsonObject {
                        put("songId", song.firstLong("id"))
                        put("songType", song.firstLong("type").toInt())
                    })
                }
            })
        }, credential)
        val result = data.firstLong("retCode", "code").toInt()
        log("QQ direct $method dirId=$dirId retCode=$result")
        return wrapped(buildJsonObject {
            put("changed", result == 0 || result == 80092)
            put("verification", buildJsonObject {
                put("status", if (result == 0 || result == 80092) {
                    if (operation == "add") "present" else "absent"
                } else "unknown")
            })
        })
    }

    private fun subscribePlaylist(credential: DirectCredential, body: JsonObject): JsonObject {
        val id = body.firstLong("tid")
        val subscribed = body.flag("subscribed")
        val method = if (subscribed) "FavPlaylist" else "CancelFavPlaylist"
        val data = cgiAndroidWrite("music.musicasset.PlaylistFavWrite", method, buildJsonObject {
            put("uin", credential.stringMusicId.ifBlank { credential.musicId.toString() })
            put("v_playlistId", buildJsonArray { add(JsonPrimitive(id)) })
        }, credential)
        val failed = data.array("v_failedPlaylistId").any {
            (it as? JsonPrimitive)?.longOrNull == id
        }
        val success = data.firstLong("result").toInt() == 0 && !failed
        if (!success) throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认歌单收藏变更")
        return wrapped(buildJsonObject { put("subscribed", subscribed) })
    }

    private fun subscribeAlbum(credential: DirectCredential, body: JsonObject): JsonObject {
        val id = body.firstText("id")
        if (!id.matches(Regex("[A-Za-z0-9]{1,64}"))) throw ApiException(ErrorKind.NotFound)
        val subscribed = body.flag("subscribed")
        val data = cgiAndroidWrite("music.musicasset.AlbumFavWrite", if (subscribed) "FavAlbum" else "CancelFavAlbum",
            buildJsonObject {
                put("uin", credential.stringMusicId.ifBlank { credential.musicId.toString() })
                put("v_albumMid", buildJsonArray { add(JsonPrimitive(id)) })
            }, credential)
        val failed = data.array("v_failedAlbumId").isNotEmpty() || data.array("v_failedAlbumMid").isNotEmpty()
        val result = data.firstLong("result")
        log("QQ album subscribe result=$result failed=$failed")
        if (result != 0L || failed)
            throw ApiException(ErrorKind.Server, userMessage = "QQ 音乐未确认专辑收藏变更")
        return wrapped(buildJsonObject { put("subscribed", subscribed) })
    }

    private fun musicGene(credential: DirectCredential): JsonObject {
        if (credential.encryptUin.isBlank())
            throw ApiException(ErrorKind.Unauthorized, userMessage = "QQ 音乐凭证缺少加密账号标识，请重新登录")
        val data = cgi("music.recommend.UserProfileSettingSvr", "GetProfileReport",
            buildJsonObject { put("VisitAccount", credential.encryptUin) }, credential)
        return wrapped(data)
    }

    private fun newSongs(): JsonObject {
        val data = cgi("newsong.NewSongServer", "get_new_song_info",
            buildJsonObject { put("type", 5) }, null)
        val rows = data.array("songlist", "song_list", "songs", "list")
        return wrapped(buildJsonObject { put("songs", JsonArray(rows)) })
    }

    private fun recommendedPlaylists(query: Map<String, String>): JsonObject {
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 20
        val data = cgi("music.playlist.PlaylistSquare", "GetRecommendFeed",
            buildJsonObject { put("From", 0); put("Size", limit) }, null)
        val playlists = data.array("List", "songlists", "v_playlist", "playlists").map { value ->
            normalizeFeedPlaylist(value)
        }
        return wrapped(buildJsonObject { put("playlists", JsonArray(playlists)) })
    }

    private fun musicCategories(): JsonObject {
        val data = webCgi("/splcloud/fcgi-bin/fcg_get_diss_tag_conf.fcg", emptyMap())
        val rawGroups = data.array("categories")
        val groups = rawGroups.mapIndexedNotNull { index, groupValue ->
            val group = groupValue as? JsonObject ?: return@mapIndexedNotNull null
            val items = group.array("items").mapNotNull { itemValue ->
                val item = itemValue as? JsonObject ?: return@mapNotNull null
                val id = item.identifier("categoryId", "id")
                val name = item.text("categoryName", "name").decodeHtmlEntities()
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                val sorts = item.array("allsorts").mapNotNull { sortValue ->
                    val sort = sortValue as? JsonObject ?: return@mapNotNull null
                    val sortId = sort.identifier("sortId", "id").toIntOrNull()?.takeIf { it > 0 }
                        ?: return@mapNotNull null
                    val sortName = sort.text("sortName", "name").decodeHtmlEntities()
                        .takeIf(String::isNotBlank) ?: return@mapNotNull null
                    buildJsonObject {
                        put("id", sortId)
                        put("name", sortName)
                    }
                }.distinctBy { (it["id"] as? JsonPrimitive)?.content }
                buildJsonObject {
                    put("id", id)
                    put("name", name)
                    put("sorts", JsonArray(sorts))
                }
            }
            if (items.isEmpty()) return@mapIndexedNotNull null
            buildJsonObject {
                put("id", index + 1)
                put("name", group.text("categoryGroupName", "name").decodeHtmlEntities())
                put("categories", JsonArray(items))
            }
        }
        if (groups.isEmpty()) {
            throw if (rawGroups.isEmpty()) ApiException(ErrorKind.NotFound,
                userMessage = "QQ 音乐暂未提供曲风分类")
            else ApiException(ErrorKind.Parse, userMessage = "QQ 音乐曲风分类响应异常")
        }
        return wrapped(buildJsonObject { put("groups", JsonArray(groups)) })
    }

    private fun categoryPlaylists(query: Map<String, String>, _credential: DirectCredential?): JsonObject {
        val categoryId = query["id"].orEmpty()
        if (!categoryId.matches(Regex("[1-9][0-9]{0,15}"))) throw ApiException(ErrorKind.NotFound)
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 60) ?: 30
        val sortId = query["sortId"]?.toIntOrNull()?.takeIf { it > 0 } ?: 3
        val end = offset + limit - 1
        val data = webCgi("/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg", mapOf(
            "categoryId" to categoryId,
            "sortId" to sortId,
            "sin" to offset,
            "ein" to end,
            "picmid" to 1,
        ))
        val rows = data.array("list")
        val playlists = rows.mapNotNull { rowValue ->
            val row = rowValue as? JsonObject ?: return@mapNotNull null
            val id = row.identifier("dissid", "id")
            val name = row.text("dissname", "name").decodeHtmlEntities()
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            buildJsonObject {
                put("id", id)
                put("name", name)
                put("description", row.text("introduction", "description"))
                put("cover", row.text("imgurl", "cover"))
                put("listennum", row.number("listennum", "play_cnt"))
            }
        }
        if (playlists.isEmpty() && rows.isNotEmpty()) {
            throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐分类歌单响应异常")
        }
        val total = data.firstLong("sum").takeIf { it > 0 } ?: (offset + playlists.size).toLong()
        if (rows.isEmpty() && offset == 0) {
            throw ApiException(ErrorKind.NotFound, userMessage = "这个曲风暂时没有歌单")
        }
        return wrapped(buildJsonObject {
            put("playlists", JsonArray(playlists))
            put("total", total)
            put("more", playlists.isNotEmpty() && offset + rows.size < total)
        })
    }

    private fun guessYouLike(credential: DirectCredential): JsonObject {
        val data = cgi("music.radioProxy.MbTrackRadioSvr", "get_radio_track", buildJsonObject {
            put("id", 99); put("num", 20); put("from", 0); put("scene", 0)
            put("song_ids", JsonArray(emptyList()))
        }, credential)
        val rows = data.array("tracks", "songlist", "songs", "list")
        return wrapped(buildJsonObject { put("songs", JsonArray(rows)) })
    }

    private fun personalFm(query: Map<String, String>, credential: DirectCredential): JsonObject {
        val page = query["page"]?.toIntOrNull()?.coerceIn(1, 100) ?: 1
        val limit = 30
        val data = cgi("music.radioProxy.MbTrackRadioSvr", "get_radio_track", buildJsonObject {
            put("id", 99)
            put("num", limit)
            put("from", (page - 1) * limit)
            put("scene", 0)
            query["pool_id"]?.takeIf { it.isNotBlank() }?.let { put("pool_id", it) }
            query["scene_id"]?.takeIf { it.isNotBlank() }?.let { put("scene_id", it) }
            put("song_ids", JsonArray(emptyList()))
        }, credential)
        val rows = data.array("tracks", "songlist", "songs", "list")
        val more = rows.size >= limit && page < 100
        return wrapped(buildJsonObject {
            put("songs", JsonArray(rows))
            put("more", more)
            if (more) put("nextPage", page + 1)
        })
    }

    private fun radioScenes(credential: DirectCredential): JsonObject {
        val data = cgi("music.startup.RadioConfig", "GetRadioSceneConfigs", buildJsonObject {
            put("Ext", buildJsonObject { put("client_time", (System.currentTimeMillis() / 1000).toString()) })
        }, credential)
        return wrapped(data)
    }

    private fun radioPreference(credential: DirectCredential): JsonObject {
        val data = cgi("recommend.RecPreferenceSettingServer", "GetPreference", buildJsonObject {
            put("id", 1)
        }, credential)
        return wrapped(data)
    }

    private fun saveRadioPreference(credential: DirectCredential, body: JsonObject): JsonObject {
        val tags = body["vecTag"] as? JsonArray ?: JsonArray(emptyList())
        val data = cgi("recommend.RecPreferenceSettingServer", "ReportPreference", buildJsonObject {
            put("id", 1)
            put("vecTag", tags)
        }, credential)
        return wrapped(data)
    }

    private fun dailySongs(credential: DirectCredential): JsonObject {
        val feed = cgi("music.recommend.RecommendFeed", "get_recommend_feed", buildJsonObject {
            put("direction", 0)
            put("page", 1)
            put("v_cache", JsonArray(emptyList()))
            put("v_uniq", JsonArray(emptyList()))
            put("s_num", 0)
        }, credential)
        val daily = findDailyCard(feed)
        val playlistId = daily?.identifier("id", "tid", "dissid")
            ?.takeIf { it.matches(Regex("[1-9][0-9]{0,19}")) }
            ?: throw ApiException(ErrorKind.NotFound, userMessage = "QQ 音乐今日推荐尚未生成或已过期")
        val query = mapOf(
            "id" to playlistId,
            "encryptUin" to credential.encryptUin,
        )
        val publicQuery = mapOf("id" to playlistId, "daily" to "1")
        val attempts = listOf(
            PlaylistAttempt(publicQuery + ("dirid" to playlistId), false, false, compactAuthComm = true, useCredential = false),
            PlaylistAttempt(query + ("dirid" to playlistId), false, false, compactAuthComm = true, useCredential = true),
            PlaylistAttempt(query + ("dirid" to playlistId), true, false, compactAuthComm = false, useCredential = true),
            PlaylistAttempt(query + ("dirid" to playlistId), true, true, compactAuthComm = false, useCredential = true),
        )
        var songs: JsonArray? = null
        var lastFailure: ApiException? = null
        for (attempt in attempts) {
            try {
                val candidate = playlist(
                    attempt.query,
                    credential = credential.takeIf { attempt.useCredential },
                    aiDissInfo = attempt.aiDissInfo,
                    mobileAi = attempt.mobileAi,
                    compactAuthComm = attempt.compactAuthComm,
                )
                val data = candidate["data"] as? JsonObject ?: throw ApiException(ErrorKind.Parse)
                val candidateSongs = data.array("songs", "songlist")
                if (candidateSongs.isNotEmpty()) {
                    songs = candidateSongs
                    break
                }
            } catch (failure: ApiException) {
                if (failure.kind !in setOf(ErrorKind.Unauthorized, ErrorKind.Server, ErrorKind.NotFound)) throw failure
                lastFailure = failure
            }
        }
        val resolvedSongs = songs ?: throw lastFailure
            ?: ApiException(ErrorKind.NotFound, userMessage = "QQ 音乐今日推荐暂时为空")
        return wrapped(buildJsonObject {
            put("songs", resolvedSongs)
            put("playlistId", playlistId)
        })
    }

    private fun recentListening(credential: DirectCredential, weeklyOnly: Boolean, limit: Int? = null): JsonObject {
        val data = cgi("music.musicasset.PlayRecentlyRead", "GetPlayRecentlyInfo", buildJsonObject {
            put("requestCnt", 500)
            put("type", 2)
            put("updateTime", 0)
            put("lastTime", 0)
        }, credential)
        val nested = (data["data"] as? JsonObject) ?: data
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val allRows = nested.array("songList").mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            val track = row["track"] as? JsonObject ?: return@mapNotNull null
            val raw = row.firstLong("lastTime")
            val millis = if (raw > 10_000_000_000L) raw else raw * 1000L
            Triple(track, millis, row.firstLong("listenCnt", "playCount"))
        }
        if (!weeklyOnly) {
            val maxSongs = (limit ?: RECENTLY_PLAYED_LIMIT).coerceIn(1, RECENTLY_PLAYED_LIMIT)
            val recent = allRows
                .sortedByDescending { it.second }
                .distinctBy { row ->
                    row.first.firstText("mid", "songmid", "id", "songid").ifBlank { row.first.toString() }
                }
                .take(maxSongs)
                .map { it.first }
            return wrapped(buildJsonObject {
                put("songs", JsonArray(recent))
            })
        }
        val weekly = allRows.filter { it.second >= cutoff }
        val selected = (weekly.ifEmpty { allRows }).take(100)
        val items = selected.map { (track, _, count) ->
            buildJsonObject {
                put("track", track)
                put("listenCount", count.coerceAtLeast(1))
            }
        }
        return wrapped(buildJsonObject {
            put("items", JsonArray(items))
            put("from", "")
            put("token", "")
        })
    }

    private fun comments(query: Map<String, String>, credential: DirectCredential?): JsonObject {
        val id = query["id"].orEmpty().takeIf { it.matches(Regex("[1-9][0-9]{0,14}")) }
            ?: throw ApiException(ErrorKind.NotFound)
        val page = query["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 25) ?: 20
        val seq = query["seq"].orEmpty()
        val sort = query["sort"].orEmpty().ifBlank { "latest" }
        val parameters = buildJsonObject {
            put("BizType", 1)
            put("BizSubType", 2)
            put("BizId", id)
            put("LastCommentSeqNo", seq)
            put("PageSize", limit)
            put("PageNum", page - 1)
            put("PicEnable", 1)
            when (sort) {
                "recommended" -> {
                    put("Flag", 1)
                    put("CmListUIVer", 1)
                    put("AudioEnable", 1)
                }
                "hot" -> {
                    put("HotType", 1)
                    put("WithAirborne", 0)
                }
                else -> {
                    put("HashTagID", "")
                    put("SelfSeeEnable", 1)
                    put("AudioEnable", 1)
                }
            }
        }
        val method = when (sort) {
            "recommended" -> "GetRecCommentList"
            "hot" -> "GetHotCommentList"
            else -> "GetNewCommentList"
        }
        return try {
            commentPage(cgi("music.globalComment.CommentRead", method, parameters, credential))
        } catch (failure: ApiException) {
            if (sort != "latest" || failure.status != 10000 && failure.kind != ErrorKind.Server) throw failure
            legacyComments(id, (page - 1) * limit, limit)
        }
    }

    private fun commentReplies(query: Map<String, String>, credential: DirectCredential?): JsonObject {
        val id = query["id"].orEmpty().takeIf { it.matches(Regex("[1-9][0-9]{0,14}")) }
            ?: throw ApiException(ErrorKind.NotFound)
        val parent = query["parent"].orEmpty().takeIf(String::isNotBlank)
            ?: throw ApiException(ErrorKind.NotFound)
        val page = query["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 25) ?: 20
        val data = cgi("music.globalComment.CommentReadServer", "GetReplyCommentList", buildJsonObject {
            put("BizType", 1)
            put("BizSubType", 2)
            put("BizId", id)
            put("RootCmId", parent)
            put("CmId", parent)
            put("LastCommentSeqNo", query["seq"].orEmpty())
            put("PageSize", limit)
            put("PageNum", page - 1)
            put("PicEnable", 1)
        }, credential)
        return commentPage(data)
    }

    private fun commentPage(data: JsonObject): JsonObject {
        val list = (data["CommentList"] as? JsonObject) ?: JsonObject(emptyMap())
        var lastSeq = ""
        val comments = list.array("Comments").mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            lastSeq = row.firstText("SeqNo")
            val quoted = row.array("RepliedComments").firstOrNull() as? JsonObject
            fun body(value: JsonObject, vararg keys: String): String =
                value.firstText(*keys).replace("\\r\\n", "\n").replace("\\n", "\n")
            buildJsonObject {
                put("id", row.firstText("CmId"))
                put("seqNo", row.firstText("SeqNo"))
                put("content", body(row, "Content"))
                put("nick", row.firstText("Nick"))
                put("avatar", row.firstText("Avatar"))
                put("praiseCount", row.firstLong("PraiseNum"))
                put("time", row.firstLong("PubTime"))
                put("likedByMe", row.firstLong("IsPraised") == 1L)
                put("isMine", row.firstLong("IsSelf") == 1L)
                put("replyCount", row.firstLong("ReplyCnt"))
                put("quotedNickname", quoted?.firstText("Nick").orEmpty())
                quoted?.let { body(it, "Content") }?.takeIf(String::isNotBlank)?.let { put("quotedContent", it) }
            }
        }
        val total = list.firstLong("Total").takeIf { it > 0 }
            ?: data.firstLong("TotalCmNum").takeIf { it > 0 }
            ?: comments.size.toLong()
        return wrapped(buildJsonObject {
            put("comments", JsonArray(comments))
            put("total", total)
            put("more", list.flag("HasMore") || list.firstLong("NextOffset") > 0)
            put("nextSeq", lastSeq)
        })
    }

    private fun addComment(body: JsonObject, credential: DirectCredential): JsonObject {
        val id = body.firstLong("songId")
        val content = body.firstText("content").trim()
        require(content.isNotEmpty() && content.length <= 1000)
        val data = cgi("music.globalComment.CommentWriteServer", "AddComment", buildJsonObject {
            put("Content", content)
            put("BizType", 1)
            put("BizSubType", 2)
            put("BizId", id.toString())
            body.firstText("replyTo").takeIf(String::isNotBlank)?.let { put("RepliedCmId", it) }
        }, credential)
        val subCode = data.firstLong("SubCode", "subCode").toInt()
        if (subCode != 0) throw ApiException(ErrorKind.Server, subCode, data.firstText("Msg", "msg"))
        val commentId = data.firstText("CommentId", "AddedCmId", "CmId")
        return wrapped(buildJsonObject {
            put("commentId", commentId)
            put("verified", commentId.isNotBlank())
        })
    }

    private fun deleteComment(body: JsonObject, credential: DirectCredential): JsonObject {
        val id = body.firstText("commentId").takeIf(String::isNotBlank)
            ?: throw ApiException(ErrorKind.NotFound)
        val data = cgi("music.globalComment.CommentWriteServer", "DelComment",
            buildJsonObject { put("CommentId", id) }, credential)
        val subCode = data.firstLong("SubCode", "subCode").toInt()
        if (subCode != 0) throw ApiException(ErrorKind.Server, subCode, data.firstText("Msg", "msg"))
        return wrapped(buildJsonObject { put("deleted", true) })
    }

    private fun likeComment(body: JsonObject, credential: DirectCredential): JsonObject {
        val id = body.firstText("commentId").takeIf(String::isNotBlank)
            ?: throw ApiException(ErrorKind.NotFound)
        val liked = body.flag("liked")
        webCgi("/base/fcgi-bin/fcg_global_comment_praise_h5.fcg", mapOf(
            "g_tk" to hash33(credential.musicKey),
            "loginUin" to credential.stringMusicId,
            "hostUin" to 0,
            "cmd" to if (liked) 1 else 2,
            "reqtype" to 2,
            "commentid" to id,
        ), credential)
        return wrapped(buildJsonObject { put("liked", liked) })
    }

    private fun legacyComments(id: String, offset: Int, limit: Int): JsonObject {
        val data = webCgi("/base/fcgi-bin/fcg_global_comment_h5.fcg", mapOf(
            "cid" to 205360772,
            "reqtype" to 2,
            "biztype" to 1,
            "topid" to id,
            "cmd" to 8,
            "needmusiccrit" to 0,
            "pagenum" to offset / limit,
            "pagesize" to limit,
        ))
        val list = (data["comment"] as? JsonObject) ?: data
        val comments = list.array("commentlist", "comments").mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            buildJsonObject {
                put("id", row.firstText("commentid", "commentId", "CmId"))
                put("content", row.firstText("rootcommentcontent", "content", "Content"))
                put("nick", row.firstText("nick", "Nick", "nickname"))
                put("avatar", row.firstText("avatarurl", "Avatar", "avatar"))
                put("praiseCount", row.firstLong("praisenum", "PraiseNum", "praiseCount"))
                put("time", row.firstLong("time", "PubTime"))
            }
        }
        val total = list.firstLong("total", "commenttotal", "Total").takeIf { it > 0 } ?: (offset + comments.size).toLong()
        return wrapped(buildJsonObject {
            put("comments", JsonArray(comments))
            put("total", total)
            put("more", offset + comments.size < total)
        })
    }

    private fun topLists(): JsonObject {
        val data = cgi("music.musicToplist.Toplist", "GetAll", buildJsonObject {}, null)
        val groups = data.array("group", "groups", "v_group").mapNotNull { value ->
            val group = value as? JsonObject ?: return@mapNotNull null
            val groupId = group.firstLong("groupId", "id").toInt()
            buildJsonObject {
                put("id", groupId)
                put("name", group.firstText("groupName", "name", "title"))
                put("type", group.firstLong("type", "groupType").toInt())
                put("toplists", JsonArray(
                    group.array("toplist", "toplists", "list").mapNotNull { item ->
                        (item as? JsonObject)?.let { normalizeToplist(it, groupId) }
                    }
                ))
            }
        }
        return wrapped(buildJsonObject { put("groups", JsonArray(groups)) })
    }

    private fun topList(query: Map<String, String>): JsonObject {
        val id = query["id"].orEmpty()
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 300) ?: 100
        val data = cgi("music.musicToplist.Toplist", "GetDetail", buildJsonObject {
            val numericId = id.toIntOrNull()
            if (numericId != null) put("topId", numericId) else put("topId", id)
            put("offset", offset)
            put("num", limit)
            put("withTags", true)
        }, null)
        // GetDetail nests the chart metadata under data.data and returns playable tracks in
        // songInfoList; the rank rows (with rankType/rankValue) live in data.data.song.
        val detail = (data["data"] as? JsonObject) ?: data
        val info = (data["toplist"] as? JsonObject) ?: normalizeToplist(detail, -1)
        val rankById = detail.array("song", "songs", "songlist").mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            row.identifier("songId", "id").takeIf(String::isNotBlank)?.let { it to row }
        }.toMap()
        val songs = data.array("songInfoList", "songlist", "songs", "list")
            .ifEmpty { detail.array("songInfoList", "songlist", "songs", "list") }
            .mapNotNull { value ->
                val row = value as? JsonObject ?: return@mapNotNull null
                val rank = rankById[row.identifier("id", "songId")] ?: return@mapNotNull row
                buildJsonObject {
                    row.forEach { (key, child) -> put(key, child) }
                    put("rank", rank.firstLong("rank"))
                    put("rankType", rank.firstLong("rankType"))
                    put("rankValue", rank.firstText("rankValue"))
                }
            }
        val total = info.firstLong("totalNum", "songnum", "song_num", "total").takeIf { it > 0 }
            ?: data.firstLong("total", "totalNum").takeIf { it > 0 }
            ?: (offset + songs.size).toLong()
        return wrapped(buildJsonObject {
            put("toplist", info)
            put("songs", JsonArray(songs))
            put("total", total)
            put("more", data.flag("hasmore", "more") || (offset + songs.size).toLong() < total)
        })
    }

    private fun normalizeToplist(value: JsonObject, groupId: Int): JsonObject {
        val nested = (value["Toplist"] as? JsonObject)
            ?: (value["basic"] as? JsonObject)
            ?: (value["data"] as? JsonObject)?.let { it["data"] as? JsonObject ?: it }
            ?: value
        // 巅峰榜 (group 0) cards preview the current No.1 album art; the other groups show
        // the chart's branded square logo, matching RankHallDataSource in the official app.
        val hallCover = if (groupId == 0) nested.firstText("mbFrontPicUrl", "itemPicUrl")
        else nested.firstText("mbFrontLogoUrl", "frontLogoUrl")
        val cover = hallCover.ifBlank {
            nested.firstText("mbFrontLogoUrl", "mbFrontPicUrl", "frontPicUrl", "headPicUrl", "pic", "cover")
        }
        val headerPic = nested.firstText("mbHeadPicUrl", "headPicUrl", "frontPicUrl", "mbFrontPicUrl", "cover", "pic")
        return buildJsonObject {
            nested.forEach { (key, child) -> put(key, child) }
            put("id", nested.identifier("topId", "id", "tid", "topID"))
            put("title", nested.firstText("title", "name", "topName"))
            put("pic", cover)
            put("cover", cover)
            put("logo", nested.firstText("logoImgURL", "logo"))
            put("headerPic", headerPic.ifBlank { cover })
            put("intro", nested.firstText("intro", "description"))
            put("updateTips", nested.firstText("updateTips"))
            put("updateTime", nested.firstText("updateTime", "period"))
            put("period", nested.firstText("period", "updateTime"))
            put("listenNum", nested.firstLong("listenNum"))
            put("songnum", nested.firstLong("song_num", "songNum", "totalNum", "total"))
            put("cornerMark", nested.firstLong("cornerMark"))
            put("toplistCardStyle", nested.firstLong("toplistCardStyle"))
        }
    }

    private fun normalizeFeedPlaylist(value: JsonElement): JsonObject {
        val outer = value as? JsonObject ?: return JsonObject(emptyMap())
        val playlist = (outer["Playlist"] as? JsonObject) ?: outer
        val basic = (playlist["basic"] as? JsonObject) ?: playlist
        val cover = basic["cover"]
        val coverUrl = when (cover) {
            is JsonObject -> cover.firstText("medium_url", "large_url", "small_url", "url")
            is JsonPrimitive -> cover.contentOrNull.orEmpty()
            else -> ""
        }
        val creator = basic["creator"] as? JsonObject
        return buildJsonObject {
            put("id", basic.identifier("tid", "id", "dissid"))
            put("tid", basic.identifier("tid", "id", "dissid"))
            put("name", basic.firstText("title", "name"))
            put("cover", coverUrl)
            put("description", basic.firstText("subtitle", "description"))
            put("nickname", creator?.firstText("nick", "name").orEmpty())
            put("songnum", basic.firstLong("song_cnt", "songNum", "songnum"))
            put("listennum", basic.firstLong("play_cnt", "listenNum", "listennum"))
        }
    }

    private fun findDailyCard(feed: JsonObject): JsonObject? {
        val cards = feed.array("v_shelf").flatMap { shelf ->
            (shelf as? JsonObject)?.array("v_niche").orEmpty().flatMap { niche ->
                (niche as? JsonObject)?.array("v_card").orEmpty()
            }
        }
        return cards.mapNotNull { it as? JsonObject }
            .filter { it.firstLong("subtype") == 510L }
            .singleOrNull()
    }

    private fun album(query: Map<String, String>): JsonObject {
        val id = query["id"].orEmpty()
        val data = cgi("music.musichallAlbum.AlbumInfoServer", "GetAlbumDetail",
            buildJsonObject { put("albumMid", id) }, null)
        val basic = (data["basicInfo"] as? JsonObject) ?: (data["album"] as? JsonObject) ?: data
        val songData = cgi("music.musichallAlbum.AlbumSongList", "GetAlbumSongList", buildJsonObject {
            put("albumMid", id)
            put("begin", 0)
            put("num", 300)
        }, null)
        val songs = songData.array("songList", "songlist", "songs", "list")
            .ifEmpty { data.array("songList", "songlist", "songs", "list") }
        val total = songData.firstLong("totalNum", "total_song_num", "total_num", "total", "song_num")
            .takeIf { it > 0 } ?: songs.size.toLong()
        val albumMid = basic.firstText("albumMid", "albumMID", "mid").ifBlank { id }
        val singerList = (data["singer"] as? JsonObject)?.array("singerList", "singers", "list")
            ?.takeIf { it.isNotEmpty() } ?: data.array("singerList", "singers")
        val company = data["company"] as? JsonObject
        val album = buildJsonObject {
            basic.forEach { (key, value) -> put(key, value) }
            put("mid", albumMid)
            put("albumMid", albumMid)
            put("name", basic.firstText("albumName", "name", "title"))
            put("albumName", basic.firstText("albumName", "name", "title"))
            put("tranName", basic.firstText("tranName", "transName"))
            put("desc", basic.firstText("desc", "description", "intro"))
            put("publishDate", basic.firstText("publishDate", "time_public", "releaseDate"))
            put("language", basic.firstText("language"))
            put("albumType", basic.firstText("albumType", "typeName"))
            put("cover", basic.firstText("cover", "pic", "picurl", "picUrl", "albumPic")
                .ifBlank { "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg" })
            put("singerList", JsonArray(singerList))
            company?.let { value ->
                put("company", value)
                put("companyName", value.firstText("name"))
            }
        }
        return wrapped(buildJsonObject {
            put("album", album)
            put("songs", JsonArray(songs))
            put("totalSongs", total)
            put("hasMoreSongs", songs.size < total)
        })
    }

    private fun albumSongs(query: Map<String, String>): JsonObject {
        val id = query["id"].orEmpty()
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 300) ?: 300
        val data = cgi("music.musichallAlbum.AlbumSongList", "GetAlbumSongList", buildJsonObject {
            put("albumMid", id)
            put("begin", offset)
            put("num", limit)
        }, null)
        val songs = data.array("songList", "songlist", "songs", "list")
        val total = data.firstLong("totalNum", "total_song_num", "total_num", "total", "song_num")
            .takeIf { it > 0 } ?: (offset + songs.size).toLong()
        return wrapped(buildJsonObject {
            put("songs", JsonArray(songs))
            put("total", total)
            put("more", data.flag("hasmore") || offset + songs.size < total)
        })
    }

    private fun singerPage(id: String, offset: Int, limit: Int): JsonObject =
        cgi("music.web_singer_info_svr", "get_singer_detail_info", buildJsonObject {
            put("sort", 5)
            put("singermid", id)
            put("sin", offset)
            put("num", limit)
        }, null)

    private fun artist(query: Map<String, String>): JsonObject {
        val id = query["id"].orEmpty()
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 30
        val data = singerPage(id, offset, limit)
        val songs = data.array("songlist", "songs", "list")
        val info = (data["singer_info"] as? JsonObject)
            ?: (data["singer"] as? JsonObject)
            ?: (data["artist"] as? JsonObject)
            ?: JsonObject(emptyMap())
        // Album failures must not hide the singer's playable songs or biography.
        val albumPage = runCatching {
            cgi("music.musichallAlbum.AlbumListServer", "GetAlbumList", buildJsonObject {
                put("singerMid", id)
                put("begin", 0)
                put("num", 20)
            }, null)
        }.getOrNull()
        val albums = albumPage?.array("albumList", "albumlist", "albums", "list").orEmpty()
        val mid = info.firstText("mid", "singermid").ifBlank { id }
        val artistName = info.firstText("name", "title", "singerName")
        val mvPage = runCatching { fetchSingerMvList(mid, offset = 0, limit = 12, credential = null, artistName = artistName) }.getOrNull()
        val mvs = mvPage?.array("mvs").orEmpty()
        val totalSong = data.firstLong("total_song", "totalSong", "total").takeIf { it > 0 }
            ?: info.firstLong("song_total", "songNum", "songnum").takeIf { it > 0 } ?: 0L
        val totalAlbum = data.firstLong("total_album", "totalAlbum").takeIf { it > 0 }
            ?: info.firstLong("album_total", "albumNum", "albumnum").takeIf { it > 0 } ?: 0L
        val totalMv = maxOf(
            data.firstLong("total_mv", "totalMv").takeIf { it > 0 }
                ?: info.firstLong("mv_total", "mvNum", "mvnum").takeIf { it > 0 } ?: 0L,
            mvPage?.firstLong("total") ?: 0L,
        )
        return wrapped(buildJsonObject {
            put("artist", buildJsonObject {
                info.forEach { (key, value) -> put(key, value) }
                put("mid", mid)
                put("name", artistName)
                put("alias", info.firstText("other_name", "otherName", "alias"))
                put("fans", info.firstLong("fans", "fansNum", "fans_num"))
                put("cover", info.firstText("cover", "pic", "avatar", "avatarUrl")
                    .ifBlank { "https://y.gtimg.cn/music/photo_new/T001R500x500M000$mid.jpg" })
            })
            put("songs", JsonArray(songs))
            put("albums", JsonArray(albums))
            put("mvs", JsonArray(mvs))
            put("brief", data.firstText("singer_brief", "brief", "desc"))
            put("fans", info.firstLong("fans", "fansNum", "fans_num"))
            put("totalSong", totalSong)
            put("totalAlbum", totalAlbum)
            put("totalMv", totalMv)
            put("moreSongs", data.flag("hasmore") ||
                (totalSong > 0 && offset + songs.size < totalSong))
            put("moreAlbums", totalAlbum > 0 && albums.size < totalAlbum)
            put("albumsFailed", albumPage == null)
            put("moreMvs", mvPage?.flag("more") == true || (totalMv > 0 && mvs.size < totalMv))
            put("mvsFailed", mvPage == null)
        })
    }

    private fun artistSongs(query: Map<String, String>): JsonObject {
        val id = query["id"].orEmpty()
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 30
        val data = singerPage(id, offset, limit)
        val songs = data.array("songlist", "songs", "list")
        val total = data.firstLong("total_song", "totalSong", "total").takeIf { it > 0 } ?: 0L
        return wrapped(buildJsonObject {
            put("songs", JsonArray(songs))
            put("total", total)
            put("more", data.flag("hasmore") ||
                (total > 0 && offset + songs.size < total) ||
                (total == 0L && songs.size >= limit))
        })
    }

    private fun artistAlbums(query: Map<String, String>): JsonObject {
        val id = query["id"].orEmpty()
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 30
        val data = cgi("music.musichallAlbum.AlbumListServer", "GetAlbumList", buildJsonObject {
            put("singerMid", id); put("begin", offset); put("num", limit)
        }, null)
        val albums = data.array("albumList", "albumlist", "albums", "list")
        val total = data.firstLong("total", "total_num", "total_album")
            .takeIf { it > 0 } ?: (offset + albums.size).toLong()
        return wrapped(buildJsonObject {
            put("albums", JsonArray(albums))
            put("total", total)
            put("more", data.flag("hasmore") || offset + albums.size < total)
        })
    }

    private fun vip(credential: DirectCredential): JsonObject {
        val data = cgi("VipLogin.VipLoginInter", "vip_login_base", buildJsonObject {}, credential)
        val normalized = buildJsonObject {
            data.forEach { (key, value) -> put(key, value) }
            val level = data.firstText("vipLevel", "level")
            put("vipLevel", level.ifBlank {
                if (data.firstLong("superVip", "svip") > 0) "super"
                else if (data.firstLong("greenVip", "vip") > 0) "green"
                else "free"
            })
        }
        return wrapped(normalized)
    }

    private fun favoriteAlbums(credential: DirectCredential, query: Map<String, String>): JsonObject {
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 30
        // musicu AlbumFavRead returns a zero-filled struct; the legacy profile
        // asset CGI is the endpoint that actually lists favourited albums.
        val data = webCgi("/fav/fcgi-bin/fcg_get_profile_order_asset.fcg", mapOf(
            "ct" to 20,
            "cid" to 205360956,
            "userid" to credential.stringMusicId.ifBlank { credential.musicId.toString() },
            "reqtype" to 2,
            "sin" to offset,
            "ein" to (offset + limit - 1).coerceAtLeast(offset),
        ), credential)
        val albums = data.array("albumlist", "albums", "albumList", "list")
        val total = data.firstLong("totalalbum", "total").takeIf { it > 0 }
            ?: (offset + albums.size).toLong()
        return wrapped(buildJsonObject {
            put("albums", JsonArray(albums))
            put("total", total)
            put("more", data.flag("has_more", "hasmore") || offset + albums.size < total)
        })
    }

    private fun androidLoginComm(loginType: Int, loginMethod: String): JsonObject = buildJsonObject {
        put("ct", 11)
        put("cv", ANDROID_APP_VERSION)
        put("v", ANDROID_APP_VERSION)
        put("chid", "10003505")
        put("tmeAppID", "qqmusic")
        put("QIMEI", "")
        put("QIMEI36", FALLBACK_QIMEI36)
        put("tmeLoginType", loginType)
        if (loginMethod.isNotBlank()) put("tmeLoginMethod", loginMethod)
    }

    private fun JsonObjectBuilder.putCredentialComm(credential: DirectCredential) {
        put("qq", credential.stringMusicId.ifBlank { credential.musicId.toString() })
        put("authst", credential.musicKey)
        put("tmeLoginType", credential.loginType)
        put("tmeLoginMethod", credential.effectiveLoginMethod().toString())
        if (credential.loginType == 1) {
            credential.openId.takeIf(String::isNotBlank)?.let { put("wxopenid", it) }
            credential.refreshToken.takeIf(String::isNotBlank)?.let { put("wxrefresh_token", it) }
        } else if (credential.loginType == 2) {
            credential.accessToken.takeIf(String::isNotBlank)?.let { put("psrf_qqaccess_token", it) }
            credential.openId.takeIf(String::isNotBlank)?.let { put("psrf_qqopenid", it) }
            if (credential.expiredAt > 0) put("psrf_access_token_expiresAt", credential.expiredAt.toString())
        }
    }

    private fun androidComm(credential: DirectCredential?, session: AndroidSession?,
        includeAuth: Boolean = credential?.valid == true): JsonObject = buildJsonObject {
        put("ct", 11)
        put("cv", ANDROID_APP_VERSION)
        put("v", ANDROID_APP_VERSION)
        put("chid", "10003505")
        put("tmeAppID", "qqmusic")
        put("QIMEI", "")
        put("QIMEI36", FALLBACK_QIMEI36)
        put("OpenUDID", androidDevice.openUdid)
        put("udid", androidDevice.openUdid)
        put("OpenUDID2", androidDevice.openUdid)
        put("aid", androidDevice.androidId)
        put("os_ver", androidDevice.osRelease)
        put("phonetype", androidDevice.model)
        put("devicelevel", androidDevice.sdk.toString())
        put("newdevicelevel", androidDevice.sdk.toString())
        put("rom", androidDevice.fingerprint)
        session?.uid?.takeIf(String::isNotBlank)?.let { put("uid", it) }
        session?.sid?.takeIf(String::isNotBlank)?.let { put("sid", it) }
        if (includeAuth && credential?.valid == true) {
            putCredentialComm(credential)
        }
    }

    private fun musicuAndroid(module: String, method: String, param: JsonObject,
        comm: JsonObject, cookie: String?, gTk: Int = 5381, userAgent: String = ANDROID_USER_AGENT): JsonObject {
        val root = buildJsonObject {
            put("comm", comm)
            put("req_0", buildJsonObject {
                put("module", module)
                put("method", method)
                put("param", param)
            })
        }
        val url = cgiUrl.toHttpUrl().newBuilder()
            .addQueryParameter("format", "json")
            .addQueryParameter("g_tk", gTk.toString())
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", userAgent)
            .header("Referer", "https://y.qq.com/")
            .apply { cookie?.takeIf(String::isNotBlank)?.let { header("Cookie", it) } }
            .post(root.toString().toRequestBody(JSON))
            .build()
        val response = execute(cgiHttp, request)
        val text = response.body?.string().orEmpty()
        log("QQ direct android POST $module/$method HTTP ${response.code}")
        if (response.code !in 200..299)
            throw ApiException(ErrorKind.Server, response.code, "QQ 音乐客户端请求失败（HTTP ${response.code}）")
        val json = parseJson(text)
        val rootCode = json.firstLong("code", "ret").toInt()
        if (rootCode != 0) {
            log("QQ direct android $module/$method business code $rootCode")
            throw cgiError(rootCode, json)
        }
        val node = json["req_0"] as? JsonObject
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐响应缺少 req_0")
        val nodeCode = node.firstLong("code", "ret").toInt()
        if (nodeCode != 0) {
            log("QQ direct android $module/$method node code $nodeCode")
            throw cgiError(nodeCode, node)
        }
        return (node["data"] as? JsonObject) ?: node
    }

    private fun androidSession(): AndroidSession? {
        val cached = androidSession
        if (cached != null && System.currentTimeMillis() - androidSessionAt < 6 * 60 * 60 * 1000L) return cached
        val comm = buildJsonObject {
            androidComm(null, null, includeAuth = false).forEach { (key, value) -> put(key, value) }
            put("uin", "0")
            put("format", "json")
            put("platform", "yqq.json")
        }
        val data = runCatching {
            musicuAndroid("music.getSession.session", "GetSession", buildJsonObject {
                put("uid", "")
                put("vkey", 0)
                put("caller", 0)
            }, comm, null)
        }.getOrElse {
            log("QQ direct android session unavailable: ${it.message}")
            return null
        }
        val session = data["session"] as? JsonObject ?: return null
        val uid = session.firstText("uid")
        val sid = session.firstText("sid")
        if (uid.isBlank() || sid.isBlank()) return null
        return AndroidSession(uid, sid).also {
            androidSession = it
            androidSessionAt = System.currentTimeMillis()
        }
    }

    private fun cgiAndroidWrite(module: String, method: String, param: JsonObject,
        credential: DirectCredential): JsonObject {
        val session = androidSession()
        val comm = androidComm(credential, session)
        val cookie = buildString {
            append("uin=").append(credential.stringMusicId.ifBlank { credential.musicId.toString() })
            append("; qqmusic_uin=").append(credential.stringMusicId.ifBlank { credential.musicId.toString() })
            append("; qm_keyst=").append(credential.musicKey)
            append("; qqmusic_key=").append(credential.musicKey)
        }
        return musicuAndroid(module, method, param, comm, cookie)
    }

    private fun cgiSigned(module: String, method: String, param: JsonObject,
        credential: DirectCredential): JsonObject {
        val token = hash33(credential.musicKey, 5381)
        val payload = buildJsonObject {
            put("comm", buildJsonObject {
                put("ct", 24)
                put("cv", 4_747_474)
                put("platform", "yqq.json")
                put("g_tk", token)
                put("g_tk_new_20200303", token)
                put("uci", credential.stringMusicId)
                put("uin", credential.stringMusicId)
                put("qq", credential.stringMusicId)
                put("authst", credential.musicKey)
                put("tmeLoginType", credential.loginType)
                put("tmeAppID", "qqmusic")
                put("QIMEI36", FALLBACK_QIMEI36)
                put("nettype", "NETWORK_WIFI")
                put("format", "json")
                put("inCharset", "utf-8")
                put("outCharset", "utf-8")
                put("notice", 0)
                put("needNewCode", 1)
            })
            put("playlist", buildJsonObject {
                put("module", module)
                put("method", method)
                put("param", param)
            })
        }
        val json = payload.toString()
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(REQUEST_KEY, "AES"), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        val encodedBody = Base64.getEncoder().encodeToString(iv + encrypted)
        val url = "https://u6.y.qq.com/cgi-bin/musics.fcg".toHttpUrl().newBuilder()
            .addQueryParameter("_", System.currentTimeMillis().toString())
            .addQueryParameter("encoding", "ag-1")
            .addQueryParameter("sign", webSign(json))
            .build()
        val response = execute(cgiHttp, Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://y.qq.com/")
            .header("Accept", "application/octet-stream")
            .apply { credential.cookieHeader()?.let { header("Cookie", it) } }
            .post(encodedBody.toRequestBody(PLAIN_TEXT))
            .build())
        log("QQ direct signed POST $module/$method HTTP ${response.code}")
        if (response.code !in 200..299)
            throw ApiException(ErrorKind.Server, response.code, "QQ 音乐签名请求失败（HTTP ${response.code}）")
        val bytes = response.body?.bytes() ?: throw ApiException(ErrorKind.Parse)
        val decoded = ByteArray(bytes.size) { index ->
            (bytes[index].toInt() xor RESPONSE_XOR[index % RESPONSE_XOR.size].toInt()).toByte()
        }
        val decodedText = String(decoded, Charsets.UTF_8)
        val root = parseJson(decodedText)
        val rootCode = root.firstLong("code", "ret").toInt()
        if (rootCode != 0) {
            log("QQ direct signed $module/$method root code $rootCode")
            throw cgiError(rootCode, root)
        }
        val node = root["playlist"] as? JsonObject
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐签名响应缺少 playlist")
        val nodeCode = node.firstLong("code", "ret").toInt()
        if (nodeCode != 0) {
            log("QQ direct signed $module/$method node code $nodeCode")
            throw cgiError(nodeCode, node)
        }
        return (node["data"] as? JsonObject) ?: node
    }

    private fun cgiLite(module: String, method: String, param: JsonObject): JsonObject {
        val key = "$module.$method"
        val root = buildJsonObject {
            put("comm", buildJsonObject {
                put("ct", 11)
                put("cv", "1003006")
                put("v", "1003006")
                put("tmeAppID", "qqmusiclight")
                put("nettype", "NETWORK_WIFI")
                put("udid", "0")
                put("uid", "0")
            })
            put(key, buildJsonObject {
                put("module", module)
                put("method", method)
                put("param", param)
            })
        }
        val response = execute(cgiHttp, Request.Builder().url(cgiUrl)
            .header("User-Agent", "okhttp/3.14.9")
            .header("Cookie", "tmeLoginType=-1")
            .post(root.toString().toRequestBody(JSON))
            .build())
        val text = response.body?.string().orEmpty()
        log("QQ direct lite POST $module/$method HTTP ${response.code}")
        if (response.code !in 200..299)
            throw ApiException(ErrorKind.Server, response.code, "QQ 音乐轻量搜索失败（HTTP ${response.code}）")
        val json = parseJson(text)
        val rootCode = json.firstLong("code", "ret").toInt()
        if (rootCode != 0) {
            log("QQ direct lite $module/$method business code $rootCode")
            throw cgiError(rootCode, json)
        }
        val node = json[key] as? JsonObject
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐轻量搜索响应不完整")
        val nodeCode = node.firstLong("code", "ret").toInt()
        if (nodeCode != 0) {
            log("QQ direct lite $module/$method node code $nodeCode")
            throw cgiError(nodeCode, node)
        }
        return (node["data"] as? JsonObject) ?: node
    }

    private fun webCgi(path: String, params: Map<String, Any>, credential: DirectCredential? = null): JsonObject {
        val url = ("https://c.y.qq.com" + path).toHttpUrl().newBuilder()
            .addQueryParameter("format", "json")
            .addQueryParameter("outCharset", "utf-8")
            .apply { params.forEach { (key, value) -> addQueryParameter(key, value.toString()) } }
            .build()
        val response = execute(cgiHttp, Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://y.qq.com/")
            .header("Accept", "application/json")
            .apply { credential?.cookieHeader()?.let { header("Cookie", it) } }
            .get()
            .build())
        log("QQ direct GET ${url.encodedPath} HTTP ${response.code}")
        if (response.code !in 200..299) {
            val code = response.code
            response.close()
            throw ApiException(if (code == 401) ErrorKind.Unauthorized else ErrorKind.Server,
                code, "QQ 音乐直连 HTTP $code")
        }
        val bytes = response.body?.bytes() ?: throw ApiException(ErrorKind.Parse)
        val root = runCatching { parseWebJson(bytes, "UTF-8") }
            .recoverCatching { parseWebJson(bytes, "GB18030") }
            .getOrElse {
                throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐响应格式异常")
            }
        val rootCode = root.webCode("code", "ret")
        if (rootCode != 0) throw cgiError(rootCode, root)
        val subcode = if (root.containsKey("subcode")) root.webCode("subcode") else 0
        if (subcode != 0) throw cgiError(subcode, root)
        return (root["data"] as? JsonObject) ?: root
    }

    private fun parseWebJson(bytes: ByteArray, charsetName: String): JsonObject {
        val decoder = Charset.forName(charsetName).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        var text = decoder.decode(ByteBuffer.wrap(bytes)).toString().trim().removePrefix("\uFEFF")
        Regex("""^[\w.$]+\((.*)\);?\s*$""", RegexOption.DOT_MATCHES_ALL)
            .find(text)?.let { text = it.groupValues[1] }
        return ApiJson.parseToJsonElement(text) as? JsonObject ?: throw ApiException(ErrorKind.Parse)
    }

    private fun JsonObject.webCode(vararg keys: String): Int = keys.firstNotNullOfOrNull { key ->
        (get(key) as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
    }?.toInt() ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐响应缺少业务状态码")

    private fun cgi(module: String, method: String, param: JsonObject,
        credential: DirectCredential?, extraComm: JsonObject = JsonObject(emptyMap()),
        client: OkHttpClient = cgiHttp, commOverride: JsonObject? = null,
        userAgent: String = USER_AGENT, deadline: Long? = null): JsonObject {
        val (nodeCode, data) = cgiRawNode(
            module = module,
            method = method,
            param = param,
            credential = credential,
            extraComm = extraComm,
            client = client,
            commOverride = commOverride,
            userAgent = userAgent,
            deadline = deadline,
        )
        if (nodeCode != 0) {
            log("QQ direct $module/$method node code $nodeCode")
            throw cgiError(nodeCode, data)
        }
        return data
    }

    private fun cgiRawNode(
        module: String,
        method: String,
        param: JsonObject,
        credential: DirectCredential?,
        extraComm: JsonObject = JsonObject(emptyMap()),
        client: OkHttpClient = cgiHttp,
        commOverride: JsonObject? = null,
        userAgent: String = USER_AGENT,
        deadline: Long? = null,
    ): Pair<Int, JsonObject> {
        val key = "$module.$method"
        val root = buildJsonObject {
            put("comm", commOverride ?: common(credential, extraComm))
            put(key, buildJsonObject {
                put("module", module)
                put("method", method)
                put("param", param)
            })
        }
        val request = Request.Builder().url(cgiUrl)
            .header("User-Agent", userAgent)
            .header("Referer", "https://y.qq.com/")
            .post(root.toString().toRequestBody(JSON))
            .apply { credential?.cookieHeader()?.let { header("Cookie", it) } }
            .build()
        val (status, text) = execute(client, request, deadline).use { response ->
            val text = try {
                response.body?.string().orEmpty()
            } catch (failure: IOException) {
                deadline?.let(::checkPlaybackDeadline)
                throw failure
            }
            response.code to text
        }
        deadline?.let(::checkPlaybackDeadline)
        log("QQ direct POST $module/$method HTTP $status")
        if (status !in 200..299)
            throw ApiException(if (status == 401) ErrorKind.Unauthorized else ErrorKind.Server,
                status, "QQ 音乐直连 HTTP $status")
        val json = parseJson(text)
        val rootCode = json.firstLong("code", "ret").toInt()
        if (rootCode != 0) {
            log("QQ direct $module/$method business code $rootCode")
            throw cgiError(rootCode, json)
        }
        val node = json[key] as? JsonObject
            ?: throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐响应缺少 $key")
        val nodeCode = node.firstLong("code", "ret").toInt()
        val data = (node["data"] as? JsonObject) ?: node
        return nodeCode to data
    }

    private fun common(credential: DirectCredential?, extra: JsonObject): JsonObject = buildJsonObject {
        put("ct", 11)
        put("cv", APP_VERSION)
        put("v", APP_VERSION)
        put("QIMEI36", FALLBACK_QIMEI36)
        put("tmeAppID", "qqmusic")
        put("format", "json")
        put("inCharset", "utf-8")
        put("outCharset", "utf-8")
        put("uid", credential?.stringMusicId?.ifBlank { "0" } ?: "0")
        if (credential?.valid == true) {
            putCredentialComm(credential)
        }
        extra.forEach { (key, value) -> put(key, value) }
    }

    private fun checkPlaybackDeadline(deadline: Long) {
        if (deadline - System.nanoTime() <= 0) throw PlaybackTimeout()
    }

    // Each candidate shares a deadline across VKey, EVKey, dispatch, and probes.
    private fun okhttp3.Call.applyPlaybackDeadline(deadline: Long) {
        checkPlaybackDeadline(deadline)
        timeout().deadlineNanoTime(deadline)
    }

    private fun execute(client: OkHttpClient, request: Request, deadline: Long? = null): okhttp3.Response {
        val response = try {
            val call = client.newCall(request)
            if (deadline != null) call.applyPlaybackDeadline(deadline)
            call.execute()
        } catch (failure: IOException) {
            deadline?.let(::checkPlaybackDeadline)
            throw ApiException(ErrorKind.Network, userMessage = "QQ 音乐直连网络异常：${failure.message.orEmpty()}")
        }
        if (response.code in 500..599) {
            response.close()
            throw ApiException(ErrorKind.Server, response.code, "QQ 音乐服务器暂时不可用")
        }
        return response
    }

    private fun parseJson(text: String): JsonObject = try {
        ApiJson.parseToJsonElement(text) as? JsonObject
            ?: throw ApiException(ErrorKind.Parse)
    } catch (failure: ApiException) {
        throw failure
    } catch (failure: Exception) {
        throw ApiException(ErrorKind.Parse, userMessage = "QQ 音乐响应格式异常")
    }

    private fun cgiErrorKind(code: Int): ErrorKind = when (code) {
        401, 1000, 104400, 104401 -> ErrorKind.Unauthorized
        // QQ rejects the playback ticket with "<ip>;invalidq;" here; that diagnostic is not a
        // user-facing message, so the callers above get the actionable text instead.
        VKEY_SESSION_REJECTED -> ErrorKind.Forbidden
        403, 20277, 20278, 20450 -> ErrorKind.Forbidden
        429, 104604 -> ErrorKind.RateLimited
        404, 10007, 104003 -> ErrorKind.NotFound
        else -> ErrorKind.Server
    }

    private fun cgiError(code: Int, data: JsonObject): ApiException = ApiException(
        cgiErrorKind(code),
        code,
        if (code == VKEY_SESSION_REJECTED) VKEY_REJECTED_MESSAGE
        else data.firstText("msg", "message", "failureHint", "errMsg", "errtip").take(180).ifBlank { "QQ 音乐请求失败（$code）" },
    )

    private fun wrapped(data: JsonObject): JsonObject = buildJsonObject {
        put("code", 0)
        put("data", data)
    }

    private fun qrStatus(code: Int): JsonObject = buildJsonObject {
        put("code", code)
        put("data", buildJsonObject { put("code", code) })
    }

    private fun normalizeProfile(raw: JsonObject): JsonObject {
        val nested = (raw["profile"] as? JsonObject)
            ?: (raw["user"] as? JsonObject)
            ?: (raw["creator"] as? JsonObject)
            ?: raw
        val result = buildJsonObject { nested.forEach { (key, value) -> put(key, value) } }
        fun value(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
            (nested[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        }.orEmpty()
        fun firstUrl(depth: Int = 0, value: JsonElement = nested): String {
            if (depth > 5) return ""
            return when (value) {
                is JsonObject -> value.entries.firstNotNullOfOrNull { (key, child) ->
                    val text = (child as? JsonPrimitive)?.contentOrNull.orEmpty()
                    text.takeIf {
                        key.lowercase() in setOf("avatar", "avatarurl", "headurl", "headpic",
                            "figureurl", "logo", "pic") && it.startsWith("http")
                    }
                } ?: value.values.firstNotNullOfOrNull { child ->
                    firstUrl(depth + 1, child).takeIf(String::isNotBlank)
                }.orEmpty()
                is JsonArray -> value.firstNotNullOfOrNull { child ->
                    firstUrl(depth + 1, child).takeIf(String::isNotBlank)
                }.orEmpty()
                else -> ""
            }
        }
        return buildJsonObject {
            result.forEach { (key, child) -> put(key, child) }
            put("nickname", value("nickname", "nick", "name", "title"))
            put("uin", value("uin", "musicid", "musicId", "str_musicid"))
            put("avatar", value("avatar", "avatarurl", "headurl", "headpic", "figureurl")
                .ifBlank { firstUrl() }.replace("http://", "https://"))
        }
    }

    private fun hash33(value: String, seed: Int = 0): Int {
        var hash = seed
        value.forEach { character -> hash = (hash shl 5) + hash + character.code }
        return hash and Int.MAX_VALUE
    }

    private fun searchId(): String {
        val high = Random.nextLong(1, 21) * 18_014_398_509_481_984L
        val middle = Random.nextLong(0, 4_194_305) * 4_294_967_296L
        val tail = System.currentTimeMillis() % 86_400_000L
        return (high + middle + tail).toString()
    }

    private fun randomGuid(): String = buildString(32) {
        repeat(32) { append("abcdef0123456789"[Random.nextInt(16)]) }
    }

    private fun webSign(body: String): String {
        val hash = MessageDigest.getInstance("SHA-1").digest(body.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02X".format(it) }
        val first = listOf(23, 14, 6, 36, 16, 7, 19).joinToString("") { hash[it].toString() }
        val second = listOf(16, 1, 32, 12, 19, 27, 8, 5).joinToString("") { hash[it].toString() }
        val middleBytes = ByteArray(SIGN_SCRAMBLE.size) { index ->
            (SIGN_SCRAMBLE[index] xor hash.substring(index * 2, index * 2 + 2).toInt(16)).toByte()
        }
        val middle = Base64.getEncoder().encodeToString(middleBytes)
            .replace(Regex("""[\\/+=]"""), "")
        return "zzc$first$middle$second".lowercase()
    }

    private fun payloadSize(prefix: String): Long = when (prefix) {
        "F000", "O801" -> 0
        "O800", "M800" -> 0
        else -> 0
    }

    private fun payloadBitrate(prefix: String): Long = when (prefix) {
        "AI00", "Q000", "Q001", "Q003", "Q005", "D004", "D008", "DT03", "TL01", "RS01" -> 0
        "F000" -> 1_411_200
        "O600", "C600" -> 192_000
        "O801" -> 640_000
        "O800" -> 320_000
        "M800" -> 320_000
        "C400" -> 96_000
        else -> 128_000
    }

    private class MemoryCookieJar : CookieJar {
        private val cookies = ConcurrentHashMap<String, Cookie>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { cookie ->
                this.cookies["${cookie.name.lowercase()}|${cookie.domain}|${cookie.path}"] = cookie
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.values.filter {
            it.matches(url)
        }

        fun valueFor(name: String): String? = cookies.values.firstOrNull {
            it.name.equals(name, ignoreCase = true) && it.expiresAt > System.currentTimeMillis()
        }?.value
    }
}

internal fun qqAuthCookieHeader(
    uin: String,
    musicKey: String,
    loginType: Int = 2,
    openId: String = "",
    refreshToken: String = "",
    unionId: String = "",
    refreshKey: String = "",
    accessToken: String = "",
    musickeyCreateTime: Long = 0,
): String? {
    val safeUin = uin.trim().takeIf { value ->
        value.isNotBlank() && value.none { it <= ' ' || it == ';' }
    } ?: return null
    val safeKey = musicKey.trim().takeIf { value ->
        value.isNotBlank() && value.none { it <= ' ' || it == ';' }
    } ?: return null
    fun safe(value: String) = value.trim().takeIf { text ->
        text.isNotBlank() && text.none { it <= ' ' || it == ';' }
    }
    val cookies = linkedMapOf(
        "uin" to safeUin,
        "qqmusic_uin" to safeUin,
        "qm_keyst" to safeKey,
        "qqmusic_key" to safeKey,
        "tmeLoginType" to loginType.toString(),
    )
    if (loginType == 1) {
        cookies["login_type"] = "2"
        cookies["wxuin"] = "o" + safeUin.padStart(10, '0')
        safe(openId)?.let { cookies["wxopenid"] = it }
        safe(unionId)?.let { cookies["wxunionid"] = it }
        safe(refreshToken)?.let { cookies["wxrefresh_token"] = it }
    } else {
        cookies["login_type"] = "1"
        safe(openId)?.let { cookies["psrf_qqopenid"] = it }
        safe(accessToken)?.let { cookies["psrf_qqaccess_token"] = it }
        safe(refreshToken)?.let { cookies["psrf_qqrefresh_token"] = it }
    }
    val createTime = musickeyCreateTime.takeIf { it > 0 }
        ?: if (refreshKey.isNotBlank()) System.currentTimeMillis() / 1_000 else 0L
    if (createTime > 0) cookies["psrf_musickey_createtime"] = createTime.toString()
    return cookies.entries.joinToString("; ") { (name, value) -> "$name=$value" }
}

private fun JsonObject.firstText(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
    (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
}.orEmpty()

private fun JsonObject.firstLong(vararg keys: String): Long = keys.firstNotNullOfOrNull { key ->
    (get(key) as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
} ?: 0L

private fun JsonElement?.groupItems(key: String): List<JsonElement> =
    ((this as? JsonObject)?.get(key) as? JsonArray).orEmpty()

private operator fun JsonObject.plus(other: JsonObject): JsonObject =
    JsonObject(toMutableMap().apply { putAll(other) })

internal val QQ_PLAYBACK_PREFERRED_RESERVE_NANOS: Long = TimeUnit.MILLISECONDS.toNanos(700)

internal fun qqPlaybackCandidateBudgetNanos(
    remainingNanos: Long,
    candidateLimitNanos: Long,
    remainingCandidates: Int,
    preferredReserveNanos: Long = QQ_PLAYBACK_PREFERRED_RESERVE_NANOS,
): Long {
    if (remainingNanos <= 0L) return 0L
    if (remainingCandidates <= 1) return minOf(candidateLimitNanos, remainingNanos)
    val reservePerCandidate = minOf(preferredReserveNanos, remainingNanos / remainingCandidates)
    return minOf(candidateLimitNanos, remainingNanos - reservePerCandidate * (remainingCandidates - 1))
}

/**
 * Stable per-install playback guid for QQ Music vkey requests.
 *
 * QQ answers `104009` (`msg` "<ip>;invalidq;") to the well-known placeholder guids, and a guid
 * that changes on every launch makes the account look like a new device, so one is generated
 * once and kept outside backups.
 */
internal fun qqPlaybackGuid(context: Context): String {
    val file = File(context.noBackupFilesDir, "qq-playback-guid")
    runCatching { file.readText().trim() }.getOrNull()
        ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
        ?.let { return it }
    val generated = buildString(32) { repeat(32) { append("0123456789abcdef"[Random.nextInt(16)]) } }
    runCatching {
        file.parentFile?.mkdirs()
        val staged = File(file.parentFile, file.name + ".tmp")
        staged.writeText(generated)
        if (!staged.renameTo(file)) {
            file.writeText(generated)
            staged.delete()
        }
    }
    return generated
}
