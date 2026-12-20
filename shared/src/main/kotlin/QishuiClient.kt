// SPDX-License-Identifier: GPL-3.0-only
// HTTP and public-token flow adapted from GSQZ/qishui-music-api@0.2.2, MIT.
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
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
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Strict car-protocol transport. Public reads use a client token; account operations use ticket-guard. */
class QishuiClient(
    client: OkHttpClient,
    private val deviceId: String,
    private val tokenBaseUrl: String = QishuiProtocol.TOKEN_BASE,
    private val platformBaseUrl: String = QishuiProtocol.PLATFORM_BASE,
    private val appBaseUrl: String = QishuiProtocol.APP_BASE,
    private val log: (String) -> Unit = {},
) {
    private val http = client.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .authenticator(okhttp3.Authenticator.NONE)
        .proxyAuthenticator(okhttp3.Authenticator.NONE)
        .cookieJar(CookieJar.NO_COOKIES)
        // The shared app client may contain CurrentMusic/media auth interceptors. Qishui must
        // receive only its own public-token or ticket-guard headers.
        .apply { interceptors().clear(); networkInterceptors().clear() }
        .build()
    private val tokenBase = tokenBaseUrl.toHttpUrl()
    private val platformBase = platformBaseUrl.toHttpUrl()
    private val appBase = appBaseUrl.toHttpUrl()
    private val json = Json { ignoreUnknownKeys = true }
    private val random = SecureRandom()
    private val tokenLock = Mutex()
    private var publicToken: String? = null

    init { require(deviceId.matches(Regex("[0-9]{19}"))) }

    data class ResponseData(val root: JsonObject, val headers: Headers)

    suspend fun platform(
        path: String,
        body: JsonObject = buildJsonObject {},
        account: QishuiCredentials? = null,
    ): JsonObject {
        val payload = payload(body, account)
        return withPublicToken { token ->
            val response = request(url(platformBase, path, account?.deviceId ?: deviceId), payload,
                mapOf("access-token" to token))
            response.root["data"] as? JsonObject ?: throw api(ErrorKind.Parse, "汽水返回了无效的数据对象")
        }
    }

    suspend fun account(
        path: String,
        body: JsonObject = buildJsonObject {},
        credentials: QishuiCredentials,
    ): JsonObject {
        val response = try {
            request(url(platformBase, path, credentials.deviceId), payload(body, credentials),
                QishuiProtocol.guardHeaders(credentials, path))
        } catch (error: QishuiRejected) {
            throw error.toApi()
        }
        return response.root["data"] as? JsonObject ?: buildJsonObject {}
    }

    suspend fun command(path: String, body: JsonObject, credentials: QishuiCredentials): JsonObject {
        val response = try {
            request(url(platformBase, path, credentials.deviceId), payload(body, credentials),
                QishuiProtocol.guardHeaders(credentials, path))
        } catch (error: QishuiRejected) {
            throw error.toApi()
        }
        return response.root["data"] as? JsonObject ?: buildJsonObject {}
    }

    /** Mobile comment routes sit outside the car OpenSDK prefix and sign their literal path. */
    suspend fun app(
        path: String,
        query: Map<String, String?>,
        credentials: QishuiCredentials,
    ): JsonObject {
        val normalized = path.trimStart('/')
        val signedTarget = "/$normalized"
        return try {
            request(
                appQuery(signedTarget, query, credentials.deviceId),
                null,
                QishuiProtocol.guardHeaders(credentials, normalized, signedTarget, mobileToken = true),
            ).root
        } catch (error: QishuiRejected) {
            throw error.toApi()
        }
    }

    private fun payload(body: JsonObject, account: QishuiCredentials?): JsonObject = JsonObject(
        body + ("common_params" to buildJsonObject {
            account?.userId?.takeIf(String::isNotBlank)?.let { put("user_id", it) }
        }),
    )

    suspend fun raw(url: HttpUrl, body: JsonObject? = null, headers: Map<String, String> = emptyMap()): ResponseData =
        try {
            request(url, body, headers)
        } catch (error: QishuiRejected) {
            throw error.toApi()
        }

    suspend fun form(url: HttpUrl, fields: Map<String, String>, headers: Map<String, String> = emptyMap()): ResponseData {
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", QishuiProtocol.USER_AGENT)
            .apply { headers.forEach(::header) }
            .post(FormBody.Builder().apply { fields.forEach(::add) }.build())
            .build()
        return try {
            enqueue(request)
        } catch (error: QishuiRejected) {
            throw error.toApi()
        }
    }

    suspend fun page(url: HttpUrl): String = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", QishuiProtocol.USER_AGENT)
            .get()
            .build()
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isActive) return
                continuation.resumeWithException(
                    if (call.isCanceled()) CancellationException()
                    else api(ErrorKind.Network, "汽水分享页暂时无法连接")
                )
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { res ->
                        if (!res.isSuccessful) throw api(
                            if (res.code in setOf(401, 403)) ErrorKind.Unauthorized else ErrorKind.Network,
                            "汽水分享页请求失败（HTTP ${res.code}）", res.code)
                        val body = res.body ?: throw api(ErrorKind.Parse, "汽水分享页为空")
                        if (body.contentLength() > MAX_BYTES) throw api(ErrorKind.Parse, "汽水分享页过大")
                        val source = body.source()
                        source.request(MAX_BYTES.toLong() + 1)
                        if (source.buffer.size > MAX_BYTES) throw api(ErrorKind.Parse, "汽水分享页过大")
                        if (continuation.isActive) continuation.resume(source.readUtf8())
                    }
                } catch (failure: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                }
            }
        })
    }

    fun query(base: HttpUrl, path: String, extra: Map<String, String?> = emptyMap(), device: String = deviceId): HttpUrl =
        base.newBuilder().addPathSegments(QishuiProtocol.PREFIX + path.trimStart('/')).apply {
            QishuiProtocol.common.forEach(::addQueryParameter)
            addQueryParameter("device_id", device)
            addQueryParameter("did", device)
            addQueryParameter("iid", device)
            addQueryParameter("vehicle_id", "qishui-$device")
            addQueryParameter("_timestamp", (System.currentTimeMillis() / 1000).toString())
            addQueryParameter("_nonce", random.nextInt(65_536).toString())
            extra.forEach { (key, value) -> value?.let { addQueryParameter(key, it) } }
        }.build()

    fun platformQuery(path: String, extra: Map<String, String?> = emptyMap(), device: String = deviceId): HttpUrl =
        query(platformBase, path, extra, device)

    fun appQuery(path: String, extra: Map<String, String?> = emptyMap(), device: String = deviceId): HttpUrl =
        appBase.newBuilder().addPathSegments(path.trimStart('/')).apply {
            QishuiProtocol.common.forEach(::addQueryParameter)
            addQueryParameter("device_id", device)
            addQueryParameter("did", device)
            addQueryParameter("iid", device)
            addQueryParameter("vehicle_id", "qishui-$device")
            addQueryParameter("_timestamp", (System.currentTimeMillis() / 1000).toString())
            addQueryParameter("_nonce", random.nextInt(65_536).toString())
            extra.forEach { (key, value) -> value?.let { addQueryParameter(key, it) } }
        }.build()

    fun tokenQuery(extra: Map<String, String?> = emptyMap()): HttpUrl =
        query(tokenBase, "client/token/get/", extra + ("trigger_type" to "cold_start"))

    private fun url(base: HttpUrl, path: String, device: String = deviceId): HttpUrl =
        query(base, path, emptyMap(), device)

    fun openUrl(base: String, path: String = "", extra: Map<String, String?> = emptyMap()): HttpUrl =
        base.toHttpUrl().newBuilder().apply {
            if (path.isNotBlank()) addPathSegments(path.trimStart('/'))
            extra.forEach { (key, value) -> value?.let { addQueryParameter(key, it) } }
        }.build()

    private suspend fun withPublicToken(block: suspend (String) -> JsonObject): JsonObject {
        suspend fun token(expired: String? = null): String = tokenLock.withLock {
            publicToken?.takeIf { it != expired }?.let { return@withLock it }
            var last: IOException? = null
            repeat(2) { attempt ->
                try {
                    val root = request(tokenQuery(), null, emptyMap()).root
                    val value = root["client_token"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.length in 1..4096 }
                        ?: throw api(ErrorKind.Parse, "汽水未返回公共读取令牌")
                    publicToken = value
                    return@withLock value
                } catch (error: ApiException) {
                    last = error
                    if (attempt != 0 || error.kind !in RETRYABLE_READ_ERRORS) throw error
                } catch (error: QishuiRejected) {
                    throw error
                } catch (error: IOException) {
                    last = error
                    if (attempt != 0) throw error
                }
            }
            throw last ?: api(ErrorKind.Network, "汽水读取令牌请求失败")
        }
        var current = token()
        repeat(2) { attempt ->
            try { return block(current) }
            catch (error: QishuiRejected) {
                if (attempt != 0 || error.code != EXPIRED_TOKEN) throw error.toApi()
                current = token(current)
            } catch (error: ApiException) {
                if (attempt != 0 || error.kind !in RETRYABLE_READ_ERRORS) throw error
            } catch (error: IOException) {
                if (attempt != 0) throw error
            }
        }
        throw api(ErrorKind.Unknown, "汽水读取请求失败")
    }

    private suspend fun request(url: HttpUrl, body: JsonObject?, headers: Map<String, String>): ResponseData {
        val builder = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", QishuiProtocol.USER_AGENT)
        headers.forEach(builder::header)
        if (body != null) builder.post(body.toString().toRequestBody(JSON))
        return enqueue(builder.build())
    }

    private suspend fun enqueue(request: Request): ResponseData =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    log("[Qishui] Network failure path=${request.url.encodedPath} ${e.javaClass.simpleName}")
                    continuation.resumeWithException(
                        if (call.isCanceled()) CancellationException() else e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { res ->
                            if (!res.isSuccessful) {
                                log("[Qishui] Rejected HTTP ${res.code} path=${request.url.encodedPath}")
                                throw api(
                                    when (res.code) {
                                        401, 403 -> ErrorKind.Unauthorized
                                        429 -> ErrorKind.RateLimited
                                        in 500..599 -> ErrorKind.Server
                                        else -> ErrorKind.Network
                                    }, "汽水请求失败（HTTP ${res.code}）", res.code)
                            }
                            val responseBody = res.body ?: throw api(ErrorKind.Parse, "汽水返回了空响应")
                            if (responseBody.contentLength() > MAX_BYTES) throw api(ErrorKind.Parse, "汽水响应过大")
                            val source = responseBody.source()
                            source.request(MAX_BYTES.toLong() + 1)
                            if (source.buffer.size > MAX_BYTES) throw api(ErrorKind.Parse, "汽水响应过大")
                            val payload = source.readUtf8()
                            val root = runCatching {
                                json.parseToJsonElement(payload) as? JsonObject
                            }.getOrNull() ?: throw api(ErrorKind.Parse, "汽水响应格式无效")
                            val nested = root["data"] as? JsonObject
                            val code = listOf(
                                root["err_no"], root["status_code"],
                                nested?.get("error_code"), nested?.get("status_code"),
                            ).mapNotNull {
                                (it as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull
                            }.firstOrNull { it != 0L }
                            if (code != null) {
                                log("[Qishui] Rejected path=${request.url.encodedPath} code=$code")
                                throw QishuiRejected(code.toString())
                            }
                            if (continuation.isActive) continuation.resume(ResponseData(root, res.headers))
                        }
                    } catch (failure: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(failure)
                    }
                }
            })
        }

    private fun api(kind: ErrorKind, message: String, status: Int = 0) = ApiException(kind, status, message)

    private class QishuiRejected(val code: String) : IOException() {
        fun toApi(): ApiException = if (code in AUTH_CODES)
            ApiException(ErrorKind.Unauthorized, 0, "汽水拒绝了账号凭据（$code）", providerCode = code)
        else ApiException(ErrorKind.Server, 0, "汽水拒绝了请求（$code）")
    }

    companion object {
        private const val MAX_BYTES = 8 * 1024 * 1024
        private const val EXPIRED_TOKEN = "28001008"
        private val AUTH_CODES = setOf("28001003", "28001007", "28001008", "10007")
        private val RETRYABLE_READ_ERRORS = setOf(ErrorKind.Network, ErrorKind.Server, ErrorKind.Timeout)
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
