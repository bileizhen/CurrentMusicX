// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Isolated OkHttp transport for Qishui phone-app (`aid=8478`) unsigned endpoints.
 *
 * Strictly sends only the verified minimal headers (`Cookie`, `X-SS-STUB`, `Content-Type`,
 * `x-luna-api-version`, `User-Agent`, `Accept`) with NO signature headers (`X-Argus`, `X-Gorgon`,
 * etc.) and NEVER logs Cookie or token values.
 */
class QishuiMobileClient(
    client: OkHttpClient,
    private val deviceId: String,
    private val installId: String = deviceId,
    private val apiBaseUrl: String = API_BASE,
    private val beatBaseUrl: String = BEAT_BASE,
    private val passportBaseUrl: String = apiBaseUrl,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val log: (String) -> Unit = {},
    private val sleepMs: suspend (Long) -> Unit = { delay(it) },
    callTimeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS,
) {
    private val http = client.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .authenticator(okhttp3.Authenticator.NONE)
        .proxyAuthenticator(okhttp3.Authenticator.NONE)
        .cookieJar(CookieJar.NO_COOKIES)
        .apply { interceptors().clear(); networkInterceptors().clear() }
        .build()

    private val apiBase = apiBaseUrl.toHttpUrl()
    private val beatBase = beatBaseUrl.toHttpUrl()
    private val passportBase = passportBaseUrl.toHttpUrl()
    private val json = Json { ignoreUnknownKeys = true }
    private val paceLock = Mutex()
    private var hasLastRequest = false
    private var lastRequestAtMs = 0L

    init {
        require(deviceId.matches(NUMERIC_ID_19)) { "deviceId must be 19 digits" }
        require(installId.matches(NUMERIC_ID_19)) { "installId must be 19 digits" }
        require(callTimeoutMs > 0L) { "callTimeoutMs must be positive" }
    }

    enum class ClientProfile(
        val aid: String,
        val appName: String,
        val versionCode: String,
        val versionName: String,
        val devicePlatform: String,
        val os: String,
        val channel: String?,
        val userAgent: String,
    ) {
        PC(
            aid = AID,
            appName = APP_NAME,
            versionCode = VERSION_CODE,
            versionName = VERSION_NAME,
            devicePlatform = DEVICE_PLATFORM,
            os = DEVICE_PLATFORM,
            channel = null,
            userAgent = USER_AGENT,
        ),
        PC_WEB(
            aid = AID,
            appName = APP_NAME,
            versionCode = VERSION_CODE,
            versionName = VERSION_NAME,
            devicePlatform = "web",
            os = "web",
            channel = null,
            userAgent = USER_AGENT,
        ),
        ANDROID(
            aid = ANDROID_AID,
            appName = ANDROID_APP_NAME,
            versionCode = ANDROID_VERSION_CODE,
            versionName = ANDROID_VERSION_NAME,
            devicePlatform = ANDROID_DEVICE_PLATFORM,
            os = ANDROID_DEVICE_PLATFORM,
            channel = ANDROID_CHANNEL,
            userAgent = ANDROID_USER_AGENT,
        ),
        ANDROID_WEB(
            aid = ANDROID_AID,
            appName = ANDROID_APP_NAME,
            versionCode = ANDROID_VERSION_CODE,
            versionName = ANDROID_VERSION_NAME,
            devicePlatform = "web",
            os = "web",
            channel = ANDROID_CHANNEL,
            userAgent = ANDROID_USER_AGENT,
        ),
    }

    data class ResponseData(
        val root: JsonObject,
        val headers: Headers,
        val setCookies: List<String>,
    )

    suspend fun get(
        path: String,
        cookie: String,
        extraQuery: Map<String, String> = emptyMap(),
        profile: ClientProfile = ClientProfile.PC,
    ): ResponseData {
        return try {
            executeGet(path, cookie, extraQuery, profile)
        } catch (error: ApiException) {
            if (shouldRetryPcAsWeb(error, profile, extraQuery)) {
                executeGet(path, cookie, extraQuery, ClientProfile.PC_WEB)
            } else {
                throw error
            }
        }
    }

    private suspend fun executeGet(
        path: String,
        cookie: String,
        extraQuery: Map<String, String>,
        profile: ClientProfile,
    ): ResponseData {
        val url = buildUrl(apiBase, path, extraQuery, profile)
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", profile.userAgent)
            .header("x-luna-api-version", LUNA_API_VERSION)
            .header("x-luna-background-type", "foreground")
            .header("x-luna-is-background-req", "0")
            .header("x-luna-is-local-user", "1")
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .get()
            .build()
        return execute(request, path)
    }

    suspend fun postJson(
        path: String,
        body: JsonObject,
        cookie: String,
        extraQuery: Map<String, String> = emptyMap(),
        profile: ClientProfile = ClientProfile.PC,
    ): ResponseData {
        return try {
            executePostJson(path, body, cookie, extraQuery, profile)
        } catch (error: ApiException) {
            if (shouldRetryPcAsWeb(error, profile, extraQuery)) {
                executePostJson(path, body, cookie, extraQuery, ClientProfile.PC_WEB)
            } else {
                throw error
            }
        }
    }

    private suspend fun executePostJson(
        path: String,
        body: JsonObject,
        cookie: String,
        extraQuery: Map<String, String>,
        profile: ClientProfile,
    ): ResponseData {
        val payloadBytes = body.toString().toByteArray(Charsets.UTF_8)
        val stub = md5Stub(payloadBytes)
        val url = buildUrl(apiBase, path, extraQuery, profile)
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", profile.userAgent)
            .header("x-luna-api-version", LUNA_API_VERSION)
            .header("X-SS-STUB", stub)
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .post(payloadBytes.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return execute(request, path)
    }

    private fun shouldRetryPcAsWeb(
        error: ApiException,
        profile: ClientProfile,
        extraQuery: Map<String, String>,
    ): Boolean = profile == ClientProfile.PC &&
        "device_platform" !in extraQuery &&
        error.kind == ErrorKind.Forbidden &&
        error.providerCode == STATUS_REQUEST_FORBIDDEN.toString()

    /** Optional session heartbeat to keep mobile Cookie fresh and observe rotated Set-Cookie headers. */
    suspend fun beat(cookie: String): ResponseData {
        val url = buildUrl(
            beatBase,
            "/passport/token/beat/v2/",
            linkedMapOf("scene" to "polling", "first_beat" to "false"),
        )
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .get()
            .build()
        return execute(request, "/passport/token/beat/v2/")
    }

    /** Requests a Qishui Passport QR code (`aid=386088`) scanned via Douyin App. */
    suspend fun getQrCode(): ResponseData {
        val url = passportBase.newBuilder()
            .addPathSegments("passport/web/get_qrcode/")
            .addQueryParameter("passport_jssdk_version", PASSPORT_JSSDK_VERSION)
            .addQueryParameter("passport_jssdk_type", PASSPORT_JSSDK_TYPE)
            .addQueryParameter("is_from_ttaccountsdk", "1")
            .addQueryParameter("aid", PASSPORT_AID)
            .addQueryParameter("next", PASSPORT_NEXT)
            .addQueryParameter("need_logo", "false")
            .addQueryParameter("need_short_url", "false")
            .addQueryParameter("is_new_login", "1")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", WEB_USER_AGENT)
            .get()
            .build()
        return executePassport(request, "/passport/web/get_qrcode/")
    }

    /** Polls a Qishui Passport QR code token and returns status JSON plus any issued `Set-Cookie` headers. */
    suspend fun checkQrConnect(token: String, qrCookie: String): ResponseData {
        val url = passportBase.newBuilder()
            .addPathSegments("passport/web/check_qrconnect/")
            .addQueryParameter("passport_jssdk_version", PASSPORT_JSSDK_VERSION)
            .addQueryParameter("passport_jssdk_type", PASSPORT_JSSDK_TYPE)
            .addQueryParameter("is_from_ttaccountsdk", "1")
            .addQueryParameter("aid", PASSPORT_AID)
            .addQueryParameter("iid", PASSPORT_IID)
            .build()
        val formBody = FormBody.Builder()
            .add("need_logo", "false")
            .add("need_short_url", "false")
            .add("is_frontier", "true")
            .add("token", token)
            .add("is_new_login", "1")
            .add("next", PASSPORT_NEXT)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", WEB_USER_AGENT)
            .apply { if (qrCookie.isNotBlank()) header("Cookie", qrCookie) }
            .post(formBody)
            .build()
        return executePassport(request, "/passport/web/check_qrconnect/")
    }

    /**
     * Follows an optional Passport `redirect_url` on trusted Qishui hosts (without automatic
     * cross-host redirects) to capture `Set-Cookie` headers if not emitted directly by `check_qrconnect`.
     */
    suspend fun followPassportRedirect(redirectUrl: String, initialCookie: String): List<String> {
        val collected = mutableListOf<String>()
        var currentCookie = initialCookie
        var nextUrl = runCatching { redirectUrl.toHttpUrl() }.getOrNull() ?: return emptyList()
        repeat(MAX_PASSPORT_REDIRECTS) {
            if (!isTrustedPassportHost(nextUrl)) return collected
            val request = Request.Builder()
                .url(nextUrl)
                .header("Accept", "application/json, text/plain, */*")
                .header("User-Agent", WEB_USER_AGENT)
                .apply { if (currentCookie.isNotBlank()) header("Cookie", currentCookie) }
                .get()
                .build()
            val (code, headers) = executeRawHeaders(request, nextUrl.encodedPath)
            val setCookies = headers.values("Set-Cookie")
            if (setCookies.isNotEmpty()) {
                collected += setCookies
                currentCookie = QishuiMobileSession.mergeSetCookies(currentCookie, setCookies)
            }
            if (code !in 300..399) return collected
            val location = headers["Location"]?.takeIf(String::isNotBlank) ?: return collected
            nextUrl = nextUrl.resolve(location) ?: return collected
        }
        return collected
    }

    private fun isTrustedPassportHost(url: HttpUrl): Boolean {
        val host = url.host.lowercase(Locale.ROOT)
        if (host == passportBase.host.lowercase(Locale.ROOT)) return true
        if (url.scheme != "https") return false
        return TRUSTED_PASSPORT_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    fun buildUrl(
        base: HttpUrl,
        path: String,
        extraQuery: Map<String, String> = emptyMap(),
        profile: ClientProfile = ClientProfile.PC,
    ): HttpUrl = base.newBuilder()
        .addPathSegments(path.trimStart('/'))
        .apply {
            val merged = LinkedHashMap(commonQueryParams(deviceId, installId, clockMs(), profile))
            extraQuery.forEach { (key, value) -> merged[key] = value }
            merged.forEach { (key, value) -> addQueryParameter(key, value) }
        }
        .build()

    private suspend fun execute(request: Request, path: String): ResponseData {
        pace()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    log("[QishuiMobile] ${request.method} $path -> network error")
                    // Still active, so nobody cancelled us: a cancelled call here is the call timeout.
                    continuation.resumeWithException(
                        ApiException(ErrorKind.Network, userMessage = "汽水手机版接口暂时无法连接"),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    try {
                        val parsed = parseResponse(response, request.method, path)
                        if (continuation.isActive) continuation.resume(parsed)
                    } catch (failure: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(failure)
                    }
                }
            })
        }
    }

    private suspend fun executePassport(request: Request, path: String): ResponseData {
        pace()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    log("[QishuiMobile] ${request.method} $path -> network error")
                    // Still active, so nobody cancelled us: a cancelled call here is the call timeout.
                    continuation.resumeWithException(
                        ApiException(ErrorKind.Network, userMessage = "汽水扫码服务暂时无法连接"),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    try {
                        val parsed = parsePassportResponse(response, request.method, path)
                        if (continuation.isActive) continuation.resume(parsed)
                    } catch (failure: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(failure)
                    }
                }
            })
        }
    }

    private suspend fun executeRawHeaders(request: Request, path: String): Pair<Int, Headers> {
        pace()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    log("[QishuiMobile] ${request.method} $path -> redirect network error")
                    // Still active, so nobody cancelled us: a cancelled call here is the call timeout.
                    continuation.resumeWithException(
                        ApiException(ErrorKind.Network, userMessage = "汽水登录回调连接失败"),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!continuation.isActive) return
                        log("[QishuiMobile] ${request.method} $path -> HTTP ${res.code}")
                        if (continuation.isActive) continuation.resume(res.code to res.headers)
                    }
                }
            })
        }
    }

    private fun parsePassportResponse(response: Response, method: String, path: String): ResponseData = response.use { res ->
        val code = res.code
        if (!res.isSuccessful) {
            log("[QishuiMobile] $method $path -> HTTP $code")
            val kind = when (code) {
                401, 403 -> ErrorKind.Unauthorized
                429 -> ErrorKind.RateLimited
                in 500..599 -> ErrorKind.Server
                else -> ErrorKind.Network
            }
            throw ApiException(kind, status = code, userMessage = "汽水扫码登录服务异常（HTTP $code）")
        }
        val body = res.body ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码响应为空")
        if (body.contentLength() > MAX_BODY_BYTES) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码响应过大")
        }
        val source = body.source()
        source.request(MAX_BODY_BYTES.toLong() + 1L)
        if (source.buffer.size > MAX_BODY_BYTES) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码响应过大")
        }
        val text = source.readUtf8()
        if (text.isBlank()) {
            log("[QishuiMobile] $method $path -> HTTP $code empty body")
            throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码未返回有效数据")
        }
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码响应格式异常")
        log("[QishuiMobile] $method $path -> HTTP $code")
        ResponseData(
            root = root,
            headers = res.headers,
            setCookies = res.headers.values("Set-Cookie"),
        )
    }

    private fun parseResponse(response: Response, method: String, path: String): ResponseData = response.use { res ->
        val code = res.code
        if (!res.isSuccessful) {
            log("[QishuiMobile] $method $path -> HTTP $code")
            val kind = when (code) {
                401, 403 -> ErrorKind.Unauthorized
                429 -> ErrorKind.RateLimited
                in 500..599 -> ErrorKind.Server
                else -> ErrorKind.Network
            }
            val message = when (kind) {
                ErrorKind.Unauthorized -> QishuiMobileSession.EXPIRED_MESSAGE
                ErrorKind.RateLimited -> "汽水手机版请求过于频繁，请稍后再试"
                ErrorKind.Server -> "汽水手机版服务暂时不可用（HTTP $code）"
                else -> "汽水手机版请求失败（HTTP $code）"
            }
            throw ApiException(kind, status = code, userMessage = message)
        }
        val body = res.body ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水手机版返回为空")
        if (body.contentLength() > MAX_BODY_BYTES) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水手机版响应过大")
        }
        val source = body.source()
        source.request(MAX_BODY_BYTES.toLong() + 1L)
        if (source.buffer.size > MAX_BODY_BYTES) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水手机版响应过大")
        }
        val text = source.readUtf8()
        if (text.isBlank()) {
            log("[QishuiMobile] $method $path -> HTTP $code empty body")
            throw ApiException(ErrorKind.Parse, userMessage = "汽水手机版未返回有效数据")
        }
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水手机版响应格式异常")
        val statusCode = root["status_code"]?.jsonPrimitive?.intOrNull
        val statusInfo = runCatching { root["status_info"]?.jsonObject }.getOrNull()
        val statusMsg = statusInfo?.get("status_msg")?.jsonPrimitive?.contentOrNull.orEmpty()
        log("[QishuiMobile] $method $path -> HTTP $code status=${statusCode ?: 0}")
        if (statusCode != null && statusCode != 0) {
            throw mapProviderError(statusCode, statusMsg)
        }
        val dataObj = runCatching { root["data"]?.jsonObject }.getOrNull()
        val errorName = dataObj?.get("error_name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val passportErrorCode = dataObj?.get("error_code")?.jsonPrimitive?.intOrNull
        if (errorName.equals("RELEASE_SESSION_EXPIRED", ignoreCase = true) ||
            errorName.equals("session_expired", ignoreCase = true) ||
            passportErrorCode == 13 ||
            passportErrorCode == 401
        ) {
            throw ApiException(
                ErrorKind.Unauthorized,
                providerCode = (passportErrorCode ?: errorName).toString(),
                userMessage = QishuiMobileSession.EXPIRED_MESSAGE,
            )
        }
        if (passportErrorCode != null && passportErrorCode != 0) {
            val desc = dataObj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            throw ApiException(
                if (passportErrorCode in setOf(7, 1101, 1102, 1103, 1104, 1105, 2156)) ErrorKind.RateLimited else ErrorKind.Server,
                providerCode = passportErrorCode.toString(),
                userMessage = desc.ifBlank { "汽水手机版接口异常（$passportErrorCode）" },
            )
        }
        ResponseData(
            root = root,
            headers = res.headers,
            setCookies = res.headers.values("Set-Cookie"),
        )
    }

    private fun mapProviderError(statusCode: Int, statusMsg: String): ApiException = when (statusCode) {
        STATUS_SESSION_EXPIRED -> ApiException(
            ErrorKind.Unauthorized,
            providerCode = statusCode.toString(),
            userMessage = QishuiMobileSession.EXPIRED_MESSAGE,
        )
        STATUS_RISK_CONTROL -> ApiException(
            ErrorKind.Forbidden,
            providerCode = statusCode.toString(),
            userMessage = "汽水触发风控校验，已自动回退其他通道（$statusCode）",
        )
        STATUS_REQUEST_FORBIDDEN -> ApiException(
            ErrorKind.Forbidden,
            providerCode = statusCode.toString(),
            userMessage = statusMsg.ifBlank { "汽水手机版接口拒绝当前设备参数（$statusCode）" },
        )
        else -> ApiException(
            ErrorKind.Server,
            providerCode = statusCode.toString(),
            userMessage = statusMsg.ifBlank { "汽水手机版接口返回错误（$statusCode）" },
        )
    }

    private suspend fun pace() {
        if (minIntervalMs <= 0L) return
        paceLock.withLock {
            val now = clockMs()
            val elapsed = now - lastRequestAtMs
            val wait = if (hasLastRequest && elapsed in 0 until minIntervalMs) minIntervalMs - elapsed else 0L
            if (wait > 0L) sleepMs(wait)
            hasLastRequest = true
            lastRequestAtMs = clockMs()
        }
    }

    companion object {
        const val API_BASE = "https://api.qishui.com"
        const val BEAT_BASE = "https://security.snssdk.com"
        const val AID = "386088"
        const val APP_NAME = "luna_pc"
        const val VERSION_CODE = "30020100"
        const val VERSION_NAME = "3.5.2"
        const val DEVICE_PLATFORM = "windows"
        const val ANDROID_AID = "8478"
        const val ANDROID_APP_NAME = "luna"
        const val ANDROID_VERSION_CODE = "100220030"
        const val ANDROID_VERSION_NAME = "22.0.0"
        const val ANDROID_DEVICE_PLATFORM = "android"
        const val ANDROID_CHANNEL = "oppo_8478_64"
        const val LUNA_API_VERSION = "2023-01-04"
        const val USER_AGENT = "LunaPC/3.3.0(359450208)"
        const val ANDROID_USER_AGENT = "okhttp/4.12.0"
        const val WEB_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        const val PASSPORT_AID = "386088"
        const val PASSPORT_JSSDK_VERSION = "2.4.13"
        const val PASSPORT_JSSDK_TYPE = "normal"
        const val PASSPORT_NEXT = "https://api.qishui.com"
        const val PASSPORT_IID = "27960026095955"

        const val STATUS_REQUEST_FORBIDDEN = 1000006
        const val STATUS_SESSION_EXPIRED = 1000016
        const val STATUS_RISK_CONTROL = 1000062
        const val DEFAULT_CALL_TIMEOUT_MS = 30_000L

        private const val DEFAULT_MIN_INTERVAL_MS = 250L
        private const val MAX_BODY_BYTES = 4 * 1024 * 1024
        private const val MAX_PASSPORT_REDIRECTS = 3
        private val TRUSTED_PASSPORT_HOSTS = listOf("qishui.com", "snssdk.com", "douyin.com")
        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
        private val NUMERIC_ID_19 = Regex("[0-9]{19}")

        fun commonQueryParams(
            deviceId: String,
            installId: String,
            nowMs: Long,
            profile: ClientProfile = ClientProfile.PC,
        ): Map<String, String> = linkedMapOf<String, String>().apply {
            put("aid", profile.aid)
            put("app_name", profile.appName)
            put("version_code", profile.versionCode)
            put("version_name", profile.versionName)
            put("device_platform", profile.devicePlatform)
            put("os", profile.os)
            profile.channel?.let { put("channel", it) }
            put("ssmix", "a")
            put("device_id", deviceId)
            put("iid", installId)
            put("_rticket", nowMs.toString())
            put("language", "zh")
        }

        fun md5Stub(bytes: ByteArray): String = MessageDigest.getInstance("MD5")
            .digest(bytes)
            .joinToString("") { "%02X".format(it) }
    }
}
