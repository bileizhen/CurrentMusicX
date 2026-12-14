// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.qishui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.qishui.QishuiMobileClient
import io.github.currencortex.music.data.qishui.QishuiMobileRepository
import io.github.currencortex.music.data.qishui.QishuiMobileSession
import io.github.currencortex.music.data.qishui.QishuiParsing.int
import io.github.currencortex.music.data.qishui.QishuiParsing.long
import io.github.currencortex.music.data.qishui.QishuiParsing.obj
import io.github.currencortex.music.data.qishui.QishuiParsing.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

internal data class QishuiPassportIdentity(
    val deviceId: String,
    val installId: String,
    val verifyPortraitId: String,
    val msToken: String,
    val computerName: String,
    val bdmsVersion: String,
    val browserInfoEncrypted: String,
)

internal data class QishuiPassportQrSession(
    val token: String,
    val scanUrl: String,
    val expiresAtMs: Long,
    val identity: QishuiPassportIdentity,
)

internal sealed class QishuiPassportPollResult {
    data class Waiting(val message: String = "") : QishuiPassportPollResult()
    data class Scanned(val message: String = "") : QishuiPassportPollResult()
    data class Confirmed(val cookie: String) : QishuiPassportPollResult()
    data class Expired(val message: String) : QishuiPassportPollResult()
    data class Error(val message: String, val transient: Boolean = true) : QishuiPassportPollResult()
}

/**
 * Isolated Android [WebView] bridge for Qishui Passport Web QR login (`aid=386088`).
 *
 * Loads ByteDance's official public `sdk-glue.js` + `bdms.js` inside a same-origin
 * `https://api.qishui.com` WebView context so `/passport/web/get_qrcode/` and
 * `/passport/web/check_qrconnect/` carry authentic web anti-bot parameters (`a_bogus` / `msToken`),
 * avoiding rate-limit (`error_code=7`) failures on scan confirmation without implementing any
 * native signature algorithm or relying on third-party servers.
 *
 * Security notes:
 * - Only official Qishui/ByteDance domains are permitted inside this WebView.
 * - Cookies are cleared before each QR session and immediately after capturing the session cookie.
 * - Cookies, tokens, and `msToken` are NEVER written to logs.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class QishuiPassportBridge(
    context: Context,
    private val log: (String) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }
    private val pendingCalls = ConcurrentHashMap<String, CompletableDeferred<String>>()

    @Volatile private var destroyed = false
    @Volatile private var activeHtml: String = ""
    @Volatile private var pageLoadedDeferred: CompletableDeferred<Unit>? = null
    @Volatile private var currentIdentity: QishuiPassportIdentity? = null

    val webView: WebView = WebView(appContext).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            userAgentString = DESKTOP_UA
        }
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(this, true)
        addJavascriptInterface(JsBridge(), JS_BRIDGE_NAME)
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                // Never forward JS console payloads (may contain session parameters) to logcat.
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url?.toString().orEmpty()
                return !isTrustedHost(url)
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                val url = request.url?.toString().orEmpty()
                if (request.isForMainFrame && url == HOST_DOCUMENT_URL) {
                    return WebResourceResponse(
                        "text/html",
                        "UTF-8",
                        ByteArrayInputStream(activeHtml.toByteArray(Charsets.UTF_8)),
                    )
                }
                if (!isTrustedHost(url)) {
                    return WebResourceResponse(
                        "text/plain",
                        "UTF-8",
                        403,
                        "Forbidden",
                        emptyMap(),
                        ByteArrayInputStream(ByteArray(0)),
                    )
                }
                return null
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (url == HOST_DOCUMENT_URL) {
                    pageLoadedDeferred?.complete(Unit)
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    pageLoadedDeferred?.completeExceptionally(
                        ApiException(ErrorKind.Network, userMessage = "汽水扫码安全页加载失败，请重试"),
                    )
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                log("[QishuiMobile] Passport WebView renderer exited")
                failAllPending(ApiException(ErrorKind.Network, userMessage = "安全组件进程已退出，请刷新二维码"))
                return true
            }
        }
    }

    fun attachForHost(): WebView {
        (webView.parent as? ViewGroup)?.removeView(webView)
        return webView
    }

    suspend fun startQrSession(): QishuiPassportQrSession {
        ensureAlive()
        val identity = bootstrapFreshSession()
        val envelope = passportRequest(
            identity = identity,
            method = "GET",
            pathname = "/passport/web/get_qrcode/",
            extraQuery = linkedMapOf(
                "next" to API_BASE,
                "need_logo" to "false",
                "need_short_url" to "false",
            ),
            formBody = null,
        )
        val data = obj(envelope["data"]).takeIf { it.isNotEmpty() } ?: envelope
        val errorCode = data.int("error_code") ?: 0
        val message = envelope.text("message")
        val tokenFromData = data.text("token")
        val tokenFromIndex = data.text("qrcode_index_url").toHttpUrlOrNull()?.queryParameter("token").orEmpty()
        val token = tokenFromData.ifBlank { tokenFromIndex }
        if ((message.isNotBlank() && !message.equals("success", true)) || errorCode != 0 || token.isBlank()) {
            val desc = data.text("description", "message")
            throw ApiException(
                ErrorKind.Server,
                providerCode = errorCode.toString(),
                userMessage = desc.ifBlank { "汽水高音质通道获取二维码失败（$errorCode）" },
            )
        }
        val now = System.currentTimeMillis()
        val rawExpire = data.long("expire_time")
        val expiresAtMs = canonicalExpiryMs(rawExpire, now)
        val scanUrl = QishuiMobileRepository.officialScanUrl(token, identity.computerName)
        return QishuiPassportQrSession(
            token = token,
            scanUrl = scanUrl,
            expiresAtMs = expiresAtMs,
            identity = identity,
        )
    }

    suspend fun checkQrSession(
        session: QishuiPassportQrSession,
        onSecondVerifyChanged: (Boolean) -> Unit,
    ): QishuiPassportPollResult {
        ensureAlive()
        if (session.expiresAtMs <= System.currentTimeMillis()) {
            return QishuiPassportPollResult.Expired("二维码已过期，请刷新")
        }
        val formBody = linkedMapOf(
            "need_logo" to "false",
            "need_short_url" to "false",
            "is_frontier" to "true",
            "token" to session.token,
            "is_new_login" to "1",
            "next" to API_BASE,
        )
        var envelope = try {
            passportRequest(
                identity = session.identity,
                method = "POST",
                pathname = "/passport/web/check_qrconnect/",
                extraQuery = emptyMap(),
                formBody = formBody,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return QishuiPassportPollResult.Error(error.message ?: "汽水扫码网络异常，正在重试", transient = true)
        }

        var data = obj(envelope["data"]).takeIf { it.isNotEmpty() } ?: envelope
        var errorCode = data.int("error_code") ?: 0

        if (errorCode == 2046) {
            log("[QishuiMobile] Passport check_qrconnect requested 2046 second verification")
            val verified = try {
                onSecondVerifyChanged(true)
                runSecondVerify(envelope, session.identity)
            } finally {
                onSecondVerifyChanged(false)
            }
            if (!verified.first) {
                return QishuiPassportPollResult.Expired(verified.second.ifBlank { "二次验证未完成，请刷新二维码重试" })
            }
            val bizParams = extractBizParams(envelope, data)
            envelope = passportRequest(
                identity = session.identity,
                method = "POST",
                pathname = "/passport/web/check_qrconnect/",
                extraQuery = linkedMapOf("isResend" to "true"),
                formBody = LinkedHashMap<String, String>(formBody).apply { putAll(bizParams) },
            )
            data = obj(envelope["data"]).takeIf { it.isNotEmpty() } ?: envelope
            errorCode = data.int("error_code") ?: 0
            if (errorCode == 2046) {
                return QishuiPassportPollResult.Expired("安全验证已通过，但服务端未放行，请刷新二维码重试")
            }
        }

        val status = data.text("status").trim().lowercase(Locale.ROOT)
        val desc = data.text("description", "message")
        val capturedCookie = readCapturedCookie(data.text("session_cookie"))
        val hasAuth = QishuiMobileSession.hasAuthCookie(capturedCookie)
        log("[QishuiMobile] Passport poll qrStatus=${status.ifBlank { "-" }} err=$errorCode hasAuth=$hasAuth")
        if (hasAuth && (status in setOf("3", "confirmed") || (errorCode == 0 && status !in setOf("new", "1", "scanned", "2")))) {
            return QishuiPassportPollResult.Confirmed(capturedCookie)
        }

        return when {
            errorCode == 7 -> QishuiPassportPollResult.Waiting("汽水确认接口临时限流，正在重试…")
            status == "new" || status == "1" -> QishuiPassportPollResult.Waiting("等待使用汽水音乐 App 扫码")
            status == "scanned" || status == "2" -> QishuiPassportPollResult.Scanned("已扫码，请在汽水音乐中确认登录")
            status == "expired" || status == "5" || errorCode == 2 ->
                QishuiPassportPollResult.Expired("二维码已过期，请刷新")
            status == "refused" || status == "canceled" || status == "cancelled" || status == "4" ->
                QishuiPassportPollResult.Expired("已取消授权")
            status == "confirmed" || status == "3" -> {
                if (hasAuth) {
                    QishuiPassportPollResult.Confirmed(capturedCookie)
                } else {
                    QishuiPassportPollResult.Waiting("已确认授权，正在同步登录态…")
                }
            }
            errorCode != 0 -> QishuiPassportPollResult.Expired(desc.ifBlank { "扫码状态异常（$errorCode），请刷新重试" })
            else -> QishuiPassportPollResult.Waiting("等待使用汽水音乐 App 扫码")
        }
    }

    suspend fun clearCookies() {
        clearPassportCookies()
    }

    fun cancelSecondVerify() {
        if (destroyed) return
        mainHandler.post {
            if (!destroyed) {
                runCatching {
                    webView.evaluateJavascript(
                        "window.__qishuiCancelSecondVerify && window.__qishuiCancelSecondVerify()",
                        null,
                    )
                }
            }
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        failAllPending(CancellationException("Passport session closed"))
        mainHandler.post {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            runCatching { (webView.parent as? ViewGroup)?.removeView(webView) }
            runCatching { webView.stopLoading() }
            runCatching { webView.removeJavascriptInterface(JS_BRIDGE_NAME) }
            runCatching { webView.destroy() }
        }
    }

    private suspend fun bootstrapFreshSession(): QishuiPassportIdentity {
        clearPassportCookies()
        val deviceId = randomDigits(16, 8)
        val installId = randomDigits(15, 8)
        val verifyPortraitId = "${UUID.randomUUID()}.login"
        val msToken = generateMsToken()
        val computerName = (Build.MODEL?.takeIf(String::isNotBlank) ?: "CurrentMusic").take(24)

        val loaded = CompletableDeferred<Unit>()
        pageLoadedDeferred = loaded
        activeHtml = buildHostHtml(msToken)
        withContext(Dispatchers.Main.immediate) {
            ensureAlive()
            webView.stopLoading()
            webView.loadUrl(HOST_DOCUMENT_URL)
        }
        withTimeout(15_000L) { loaded.await() }

        val readyJson = callJsPromise("window.__qishuiWaitBdms(15000)", timeoutMs = 18_000L)
        val readyObj = runCatching { json.parseToJsonElement(readyJson).jsonObject }.getOrNull()
            ?: throw ApiException(ErrorKind.Network, userMessage = "汽水安全组件初始化失败")
        val bdmsVersion = readyObj.text("bdms").ifBlank { DEFAULT_BDMS_VERSION }

        val infoJson = callJsPromise("window.__qishuiBrowserInfo()", timeoutMs = 8_000L)
        val infoObj = runCatching { json.parseToJsonElement(infoJson).jsonObject }.getOrNull()
        val encryptedInfo = infoObj?.text("encrypted").orEmpty().ifBlank { "00" }
        log("[QishuiMobile] Passport WebView ready (bdms=$bdmsVersion)")

        return QishuiPassportIdentity(
            deviceId = deviceId,
            installId = installId,
            verifyPortraitId = verifyPortraitId,
            msToken = msToken,
            computerName = computerName,
            bdmsVersion = bdmsVersion,
            browserInfoEncrypted = encryptedInfo,
        ).also { currentIdentity = it }
    }

    private suspend fun passportRequest(
        identity: QishuiPassportIdentity,
        method: String,
        pathname: String,
        extraQuery: Map<String, String>,
        formBody: Map<String, String>?,
    ): JsonObject {
        val bizTraceId = randomHex(4)
        val traceId = randomHex(16)
        val queryParams = linkedMapOf(
            "passport_jssdk_version" to SDK_VERSION,
            "passport_jssdk_type" to "normal",
            "is_from_ttaccountsdk" to "1",
            "aid" to AID,
            "language" to "zh",
            "account_sdk_source" to "web",
            "p_js_v" to SDK_VERSION,
            "p_js_t" to "pro",
            "p_zt" to SECURE_SDK_VERSION,
            "p_ver" to VERIFY_SDK_VERSION,
            "request_host" to "app%3A%2F%2Fresources",
            "p_bd" to identity.bdmsVersion,
            "biz_trace_id" to bizTraceId,
            "is_new_login" to "1",
            "is_from_iesaccountsaas" to "1",
            "device_id" to identity.deviceId,
            "install_id" to identity.installId,
            "did" to identity.deviceId,
            "iid" to identity.installId,
            "device_platform" to "PC",
            "version_code" to APP_VERSION,
            "account_sdk_source_info" to identity.browserInfoEncrypted,
            "msToken" to identity.msToken,
        )
        queryParams.putAll(extraQuery)
        val urlBuilder = "$API_BASE$pathname".toHttpUrlOrNull()!!.newBuilder()
        queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        val url = urlBuilder.build().toString()

        val encodedBody = formBody?.entries?.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val headers = linkedMapOf(
            "Accept" to "application/json, text/javascript",
            "x-tt-passport-verify-portrait" to identity.verifyPortraitId,
            "x-tt-passport-trace-id" to bizTraceId,
            "x-tt-trace-id" to "00-$traceId-${traceId.take(16)}-01",
        )
        if (encodedBody != null) {
            headers["Content-Type"] = "application/x-www-form-urlencoded"
            headers["x-ss-stub"] = QishuiMobileClient.md5Stub(encodedBody.toByteArray(Charsets.UTF_8))
        }
        val payload = buildJsonObject {
            put("method", method)
            put("url", url)
            putJsonObject("headers") { headers.forEach { (k, v) -> put(k, v) } }
            if (encodedBody != null) put("body", encodedBody)
            put("timeout", 25_000)
        }

        val rawResult = callJsPromise("window.__qishuiRequest($payload)", timeoutMs = 28_000L)
        val responseObj = runCatching { json.parseToJsonElement(rawResult).jsonObject }.getOrNull()
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码返回格式异常")
        val status = responseObj.int("status") ?: 0
        val hasABogus = responseObj["hasABogus"]?.jsonPrimitive?.booleanOrNull == true
        val bodyText = responseObj.text("body")
        log("[QishuiMobile] PassportWebView $method $pathname -> HTTP $status aBogus=$hasABogus")
        if (status !in 200..399 || bodyText.isBlank()) {
            throw ApiException(ErrorKind.Network, status = status, userMessage = "汽水扫码请求失败（HTTP $status）")
        }
        return runCatching { json.parseToJsonElement(bodyText) as? JsonObject }.getOrNull()
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码返回非 JSON 数据")
    }

    private suspend fun runSecondVerify(
        envelope: JsonObject,
        identity: QishuiPassportIdentity,
    ): Pair<Boolean, String> {
        val data = obj(envelope["data"])
        val mergedDecision = buildJsonObject {
            envelope.forEach { (k, v) -> if (k != "data") put(k, v) }
            data.forEach { (k, v) -> put(k, v) }
            if (data.text("verify_portrait_id").isBlank()) {
                put("verify_portrait_id", identity.verifyPortraitId)
            }
        }
        val options = buildJsonObject {
            putJsonObject("generalParams") {
                put("device_id", identity.deviceId)
                put("install_id", identity.installId)
                put("did", identity.deviceId)
                put("iid", identity.installId)
                put("device_platform", "PC")
                put("version_code", APP_VERSION)
            }
        }
        val raw = callJsPromise(
            "window.__qishuiSecondVerify($mergedDecision, $options)",
            timeoutMs = 180_000L,
        )
        val resultObj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        val ok = resultObj?.get("status")?.jsonPrimitive?.booleanOrNull == true
        val msg = resultObj?.text("message").orEmpty()
        return ok to msg
    }

    private fun extractBizParams(envelope: JsonObject, data: JsonObject): Map<String, String> {
        val raw = data["biz_params"] ?: envelope["biz_params"] ?: return emptyMap()
        val objVal: JsonObject? = when (raw) {
            is JsonObject -> raw
            is JsonPrimitive -> raw.contentOrNull?.takeIf(String::isNotBlank)?.let { text ->
                runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            }
            else -> null
        }
        if (objVal != null) {
            return objVal.entries.mapNotNull { (k, v) ->
                val str = when (v) {
                    is JsonPrimitive -> v.contentOrNull
                    else -> v.toString()
                }
                if (str == null) null else k to str
            }.toMap()
        }
        val asQuery = (raw as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (asQuery.isBlank()) return emptyMap()
        return asQuery.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null else part.substring(0, eq) to part.substring(eq + 1)
        }.toMap()
    }

    private suspend fun readCapturedCookie(extraSessionCookie: String): String = withContext(Dispatchers.Main.immediate) {
        val manager = CookieManager.getInstance()
        runCatching { manager.flush() }
        val apiCookie = manager.getCookie(API_BASE).orEmpty()
        val rootCookie = manager.getCookie("https://qishui.com").orEmpty()
        val merged = linkedMapOf<String, String>()
        listOf(rootCookie, apiCookie, extraSessionCookie).forEach { source ->
            source.split(';').forEach { segment ->
                val eq = segment.indexOf('=')
                if (eq > 0) {
                    val name = segment.substring(0, eq).trim()
                    val value = segment.substring(eq + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) merged[name] = value
                }
            }
        }
        merged.entries.joinToString("; ") { (k, v) -> "$k=$v" }
    }

    private suspend fun clearPassportCookies() {
        withContext(Dispatchers.Main.immediate) {
            val manager = CookieManager.getInstance()
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
                manager.removeAllCookies {
                    runCatching { manager.flush() }
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    private suspend fun callJsPromise(jsExpression: String, timeoutMs: Long): String {
        ensureAlive()
        val callId = UUID.randomUUID().toString().replace("-", "")
        val deferred = CompletableDeferred<String>()
        pendingCalls[callId] = deferred
        val script = """
            (function() {
              var id = "$callId";
              try {
                Promise.resolve().then(function() { return $jsExpression; }).then(function(res) {
                  window.$JS_BRIDGE_NAME.onResult(id, typeof res === "string" ? res : JSON.stringify(res == null ? {} : res));
                }).catch(function(err) {
                  window.$JS_BRIDGE_NAME.onError(id, String(err && err.message ? err.message : err));
                });
              } catch (syncErr) {
                window.$JS_BRIDGE_NAME.onError(id, String(syncErr && syncErr.message ? syncErr.message : syncErr));
              }
            })();
        """.trimIndent()
        withContext(Dispatchers.Main.immediate) {
            ensureAlive()
            webView.evaluateJavascript(script, null)
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pendingCalls.remove(callId)
        }
    }

    private fun ensureAlive() {
        if (destroyed) throw CancellationException("Passport WebView destroyed")
    }

    private fun failAllPending(error: Throwable) {
        val entries = pendingCalls.values.toList()
        pendingCalls.clear()
        entries.forEach { it.completeExceptionally(error) }
        pageLoadedDeferred?.completeExceptionally(error)
    }

    private fun randomDigits(length: Int, firstMax: Int = 9): String {
        val sb = StringBuilder(length)
        sb.append(1 + random.nextInt(firstMax.coerceAtLeast(1)))
        while (sb.length < length) sb.append(random.nextInt(10))
        return sb.toString()
    }

    private fun randomHex(bytes: Int): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    private fun generateMsToken(): String {
        val buf = ByteArray(88)
        random.nextBytes(buf)
        return Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP) + "=="
    }

    @Keep
    private inner class JsBridge {
        @JavascriptInterface
        fun onResult(callId: String, payload: String) {
            pendingCalls.remove(callId)?.complete(payload)
        }

        @JavascriptInterface
        fun onError(callId: String, message: String) {
            pendingCalls.remove(callId)?.completeExceptionally(
                ApiException(ErrorKind.Network, userMessage = message.ifBlank { "汽水安全组件调用失败" }),
            )
        }
    }

    companion object {
        private const val API_BASE = "https://api.qishui.com"
        private const val HOST_DOCUMENT_URL = "https://api.qishui.com/__passport_host__"
        private const val JS_BRIDGE_NAME = "CurrentMusicQishuiPassport"
        private const val AID = "386088"
        private const val APP_VERSION = "3.5.2"
        private const val SDK_VERSION = "2.4.13"
        private const val VERIFY_SDK_VERSION = "1.0.29"
        private const val SECURE_SDK_VERSION = "3.3.5"
        private const val DEFAULT_BDMS_VERSION = "1.0.1.20"
        private const val DEFAULT_QR_TTL_MS = 5 * 60_000L

        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) SodaMusic/3.2.1 Chrome/136.0.7103.59 " +
                "Electron/36.4.0-rs.22.release.main.1 TTElectron/36.4.0-rs.22.release.main.1 Safari/537.36"

        private val TRUSTED_HOSTS = listOf(
            "qishui.com",
            "douyin.com",
            "zijieapi.com",
            "bytetos.com",
            "yhgfb-cn-static.com",
            "byted-static.com",
            "bytegoofy.com",
            "bytescm.com",
            "snssdk.com",
            "pstatp.com",
            "douyinpic.com",
            "ibytedtos.com",
            "bytedance.com",
            "volccdn.com",
            "volces.com",
        )

        internal fun isTrustedHost(rawUrl: String): Boolean {
            val url = rawUrl.toHttpUrlOrNull() ?: return false
            if (url.scheme != "https") return false
            val host = url.host.lowercase(Locale.ROOT)
            return TRUSTED_HOSTS.any { host == it || host.endsWith(".$it") }
        }

        private fun canonicalExpiryMs(raw: Long?, nowMs: Long): Long {
            val candidate = when {
                raw == null || raw <= 0L -> nowMs + DEFAULT_QR_TTL_MS
                raw >= 1_000_000_000_000L -> raw
                raw >= 1_000_000_000L -> raw * 1000L
                else -> nowMs + raw * 1000L
            }
            return candidate.coerceIn(nowMs + 30_000L, nowMs + 10 * 60_000L)
        }

        private fun buildHostHtml(msToken: String): String {
            val quotedToken = JsonPrimitive(msToken).toString()
            return """
<!doctype html>
<html>
  <head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1">
    <script>
      try {
        localStorage.clear();
        localStorage.setItem('xmst', $quotedToken);
        localStorage.setItem('xmsty', $quotedToken);
      } catch (_) {}
      window.__lastOpenedUrl = '';
      var __nativeOpen = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function(method, url) {
        this.__openedUrl = String(url || '');
        window.__lastOpenedUrl = this.__openedUrl;
        return __nativeOpen.apply(this, arguments);
      };
    </script>
    <script src="https://unpkg.byted-static.com/react/18.2.0/umd/react.production.min.js"></script>
    <script src="https://unpkg.byted-static.com/react-dom/18.2.0/umd/react-dom.production.min.js"></script>
    <script>
      window.ucSecondVerifyReact = window.React;
      window.ucSecondVerifyReactDom = window.ReactDOM;
    </script>
    <script src="https://lf-c-flwb.bytetos.com/obj/rc-client-security/web/glue/1.0.0.66/sdk-glue.js"></script>
    <script>
      if (typeof window._SdkGlueInit === 'function') {
        window._SdkGlueInit({
          self: { aid: 386088, pageId: 24554 },
          bdms: { aid: 386088, paths: ['/passport'] }
        });
      }

      window.__qishuiWaitBdms = function(timeoutMs) {
        return new Promise(function(resolve, reject) {
          var deadline = Date.now() + (timeoutMs || 15000);
          function poll() {
            var bdmsVer = (window._sdkGlueVersionMap && window._sdkGlueVersionMap.bdmsVersion) || '';
            if (window.bdms && bdmsVer) {
              resolve({ loaded: true, bdms: bdmsVer });
              return;
            }
            if (Date.now() >= deadline) {
              reject(new Error('汽水安全组件初始化超时，请刷新重试'));
              return;
            }
            setTimeout(poll, 100);
          }
          poll();
        });
      };

      function xor5Hex(value) {
        var bytes = new TextEncoder().encode(String(value));
        var result = '';
        for (var i = 0; i < bytes.length; i++) result += (bytes[i] ^ 5).toString(16);
        return result;
      }

      window.__qishuiBrowserInfo = async function() {
        var info = {
          hardwareConcurrency: navigator.hardwareConcurrency || 8,
          webdriver: false,
          chromedriver: false,
          shelldriver: false,
          plugins: navigator.plugins ? navigator.plugins.length : 0,
          permissions: [],
          innerHeight: window.innerHeight || 760,
          innerWidth: window.innerWidth || 980,
          outerHeight: window.outerHeight || 760,
          outerWidth: window.outerWidth || 980,
          stoargeStatus: {
            indexedDB: { idb: typeof indexedDB, hasFetch: typeof fetch === 'function', isSafari: false },
            localStorage: { isSupportLStorage: true, size: 240, write: true },
            storageQuotaStatus: { isPrivate: false }
          },
          webgl: {},
          notificationPermission: 'default',
          request_host: 'resources',
          request_pathname: '/main.asar/main.html',
          browser: {
            t: String(Date.now()).split('').reverse().join(''),
            bit_protocol: 'false',
            bit_helper: false
          }
        };
        return { encrypted: xor5Hex(JSON.stringify(info)) };
      };

      window.__qishuiRequest = function(req) {
        return new Promise(function(resolve, reject) {
          var xhr = new XMLHttpRequest();
          xhr.open(req.method || 'GET', req.url, true);
          xhr.withCredentials = true;
          var headers = req.headers || {};
          for (var name in headers) {
            if (Object.prototype.hasOwnProperty.call(headers, name)) {
              xhr.setRequestHeader(name, String(headers[name]));
            }
          }
          xhr.timeout = req.timeout || 25000;
          xhr.onload = function() {
            var finalUrl = String(xhr.responseURL || window.__lastOpenedUrl || '');
            resolve({
              status: xhr.status,
              body: xhr.responseText || '',
              hasABogus: finalUrl.indexOf('a_bogus=') >= 0
            });
          };
          xhr.onerror = function() { reject(new Error('汽水扫码网络请求失败')); };
          xhr.ontimeout = function() { reject(new Error('汽水扫码请求超时')); };
          xhr.send(req.body == null ? null : req.body);
        });
      };

      function normalizeObj(val) {
        if (!val) return {};
        if (typeof val === 'object') return val;
        try { return JSON.parse(String(val)); } catch (_) { return {}; }
      }

      function formEncode(values) {
        var params = new URLSearchParams();
        for (var k in values) {
          if (Object.prototype.hasOwnProperty.call(values, k) && values[k] != null) {
            var v = values[k];
            params.set(k, typeof v === 'object' ? JSON.stringify(v) : String(v));
          }
        }
        return params.toString();
      }

      function loadScript(url) {
        return new Promise(function(resolve, reject) {
          var s = document.createElement('script');
          s.type = 'text/javascript';
          s.crossOrigin = 'anonymous';
          s.src = url;
          s.onload = resolve;
          s.onerror = function() { reject(new Error('安全验证组件加载失败')); };
          document.head.appendChild(s);
        });
      }

      window.__qishuiCancelSecondVerify = function() {
        if (window.__qishuiMfaResolve) {
          window.__qishuiMfaResolve({ status: false, message: '已取消安全验证' });
        }
      };

      window.__qishuiSecondVerify = async function(originDecision, options) {
        var decision = Object.assign({}, originDecision || {});
        if (decision.verify_from === 'verify_center') {
          var payload = Object.assign({ aid: 386088 }, decision, (options && options.generalParams) || {});
          delete payload.is_login;
          var resp = await window.__qishuiRequest({
            method: 'POST',
            url: 'https://api.qishui.com/passport/safe/pack_verify_ways_data/?aid=386088',
            headers: {
              'Content-Type': 'application/x-www-form-urlencoded',
              'x-tt-passport-verify-portrait': decision.verify_portrait_id || ''
            },
            body: formEncode(payload),
            timeout: 25000
          });
          var env = JSON.parse(resp.body || '{}');
          decision = Object.assign({}, decision, env.data || env || {});
        }
        if (!decision.url) throw new Error('安全验证组件地址缺失');
        var eventParams = normalizeObj(decision.event_params);
        var resource = new URL(String(decision.url), 'https://api.qishui.com/');
        resource.searchParams.set('aid', '386088');
        resource.searchParams.set('verify_reason', String(eventParams.verify_reason || ''));
        resource.searchParams.set('verify_scene', String(eventParams.verify_scene || ''));
        window.${'$'}${'$'}account_verify_portrait_id = decision.verify_portrait_id || '';
        if (typeof window.ucWebSecondVerify !== 'function') {
          await loadScript(resource.toString());
        }
        if (typeof window.ucWebSecondVerify !== 'function') {
          throw new Error('官方二次验证组件初始化失败');
        }
        return await new Promise(function(resolve) {
          var done = false;
          var finish = function(result) {
            if (done) return;
            done = true;
            window.__qishuiMfaResolve = null;
            resolve(result && typeof result === 'object' ? result : { status: false, message: String(result || '验证未完成') });
          };
          window.__qishuiMfaResolve = finish;
          var data = Object.assign({
            verifyFinishCallback: finish,
            aid: 386088,
            isNewVerifyUI: true,
            generalParams: (options && options.generalParams) || {},
            newSecondVerifyWebOptions: { host: 'https://api.qishui.com', verifyAppName: '汽水音乐移动端' },
            newSecondVerificationCall: { reportAppLog: function() {} },
            fun: decision.verify_from === 'verify_center' ? 'verify_center' : 'verify',
            uc_account_verify_version: '1.0.29'
          }, decision, { event_params: eventParams });
          window.ucWebSecondVerify(data);
        });
      };
    </script>
    <style>
      html, body { width: 100%; height: 100%; margin: 0; background: #ffffff; font-family: sans-serif; }
    </style>
  </head>
  <body></body>
</html>
            """.trimIndent()
        }
    }
}
