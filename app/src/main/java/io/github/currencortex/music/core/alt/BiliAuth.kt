// SPDX-License-Identifier: GPL-3.0-only
// 哔哩哔哩扫码登录：generate 拿二维码 URL + qrcode_key → 轮询 poll → 成功后 Set-Cookie 存会话。
// 登录后可读 nav（头像/昵称/等级）、收藏夹（当作歌单）、以及「我喜欢」收藏夹。
package io.github.currencortex.music.core.alt

import android.content.Context
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher

internal suspend fun loadBiliSubtitle(fetch: suspend (signed: Boolean) -> String?): String? {
    repeat(2) { attempt ->
        if (attempt == 1) kotlinx.coroutines.delay(700)
        try {
            fetch(attempt == 0)?.takeIf { it.isNotBlank() }?.let { return it }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The second endpoint is the only fallback.
        }
    }
    return null
}

internal data class BiliSubtitleTrack(val code: String, val label: String, val url: String)

internal fun parseBiliTracks(body: String): List<BiliSubtitleTrack> {
    val tracks = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]
        ?.jsonObject?.get("subtitle")?.jsonObject?.get("subtitles")?.jsonArray ?: return emptyList()
    return tracks.mapNotNull { entry ->
        val item = entry as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        val code = item["lan"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
        val raw = item["subtitle_url"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
        val url = if (raw.startsWith("//")) "https:$raw" else raw
        if (!url.startsWith("https://")) return@mapNotNull null
        val ai = code.startsWith("ai-") || item["ai_type"]?.jsonPrimitive?.intOrNull == 1
        val key = if (ai && !code.startsWith("ai-")) "ai-$code" else code
        val language = java.util.Locale.forLanguageTag(key.removePrefix("ai-").replace('_', '-'))
        val label = item["lan_doc"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifBlank { language.getDisplayName(java.util.Locale.SIMPLIFIED_CHINESE) }.ifBlank { code }
        BiliSubtitleTrack(key, label, url)
    }.distinctBy { it.code }
}

internal fun selectBiliTrack(tracks: List<BiliSubtitleTrack>, code: String, preferCjk: Boolean): BiliSubtitleTrack? {
    if (code.isNotEmpty()) return tracks.firstOrNull { it.code == code }
    return tracks.maxByOrNull {
        val preferred = it.code.removePrefix("ai-").substringBefore('-') == if (preferCjk) "zh" else "en"
        (if (preferred) 2 else 0) + (if (it.code.startsWith("ai-")) 0 else 1)
    }
}

object BiliAuth {
    private const val UA = BiliPlayback.DESKTOP_UA

    data class QrCode(val url: String, val key: String)
    enum class Poll { WAITING, SCANNED, EXPIRED, SUCCESS, UNKNOWN }
    data class PollResult(val state: Poll, val cookies: Map<String, String> = emptyMap(), val message: String = "")

    data class CaptchaChallenge(
        val token: String,
        val gt: String,
        val challenge: String,
        val cookies: Map<String, String> = emptyMap(),
    )

    data class CaptchaProof(
        val token: String,
        val challenge: String,
        val validate: String,
        val seccode: String,
    )

    data class PasswordKey(
        val hash: String,
        val publicKeyPem: String,
        val cookies: Map<String, String> = emptyMap(),
    )

    sealed interface SmsSendResult {
        data class Sent(val captchaKey: String, val cookies: Map<String, String> = emptyMap()) : SmsSendResult
        data class Error(val message: String, val code: Int? = null) : SmsSendResult
    }

    sealed interface CredentialLoginResult {
        data class Success(val cookies: Map<String, String>, val refreshToken: String = "") : CredentialLoginResult
        data class NeedsRiskVerify(
            val url: String,
            val message: String,
            val cookies: Map<String, String> = emptyMap(),
        ) : CredentialLoginResult
        data class Error(val message: String, val code: Int? = null) : CredentialLoginResult
    }

    data class Profile(
        val uname: String,
        val face: String,
        val level: Int,
        val mid: Long,
        val vipStatus: Int = 0,
        val vipType: Int = 0,
        val vipLabel: String = "",
        val vipDueDate: Long = 0L,
        val coins: Double = 0.0,
        val bcoinBalance: Double = 0.0,
        val currentExp: Int = 0,
        val nextExp: Int = 0,
        val synced: Boolean = false,
    ) {
        val isVip: Boolean get() = vipStatus == 1 && vipType > 0
    }

    sealed interface ProfileCheck {
        data class Valid(val profile: Profile) : ProfileCheck
        data object Expired : ProfileCheck
        data class Error(val message: String) : ProfileCheck
    }

    internal fun secureImageUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://") -> value.replaceFirst("http://", "https://")
        else -> value
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://www.bilibili.com/")
            connectTimeout = 12000; readTimeout = 15000
        }

    private fun readCookies(c: HttpURLConnection): Map<String, String> {
        val out = mutableMapOf<String, String>()
        c.headerFields.forEach { (k, v) ->
            if (k.equals("Set-Cookie", ignoreCase = true)) v.forEach { raw ->
                val pair = raw.substringBefore(';')
                val name = pair.substringBefore('=').trim()
                val value = pair.substringAfter('=', "").trim()
                if (name.isNotEmpty() && value.isNotEmpty()) out[name] = value
            }
        }
        return out
    }

    fun generate(): QrCode? = runCatching {
        val c = open("https://passport.bilibili.com/x/passport-login/web/qrcode/generate")
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject
        val data = obj["data"]?.jsonObject ?: return null
        val url = data["url"]?.jsonPrimitive?.content ?: return null
        val key = data["qrcode_key"]?.jsonPrimitive?.content ?: return null
        QrCode(url, key)
    }.getOrNull()

    fun poll(key: String): PollResult = runCatching {
        val c = open("https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=$key")
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val cookies = readCookies(c)
        val data = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
        val code = data?.get("code")?.jsonPrimitive?.content?.toIntOrNull() ?: -1
        when (code) {
            0 -> PollResult(Poll.SUCCESS, cookies, "登录成功")
            86101 -> PollResult(Poll.WAITING, message = "等待扫码")
            86090 -> PollResult(Poll.SCANNED, message = "已扫码，请在手机上确认")
            86038 -> PollResult(Poll.EXPIRED, message = "二维码已失效")
            else -> PollResult(Poll.UNKNOWN, message = data?.get("message")?.jsonPrimitive?.content ?: "")
        }
    }.getOrElse { PollResult(Poll.UNKNOWN, message = it.message ?: "网络错误") }

    /** 登录后补全 Cookie：bili_jct / DedeUserID 等由其它域下发，需要额外请求首页与 nav 收集 */
    fun completeCookies(cookies: Map<String, String>): Map<String, String> {
        val merged = cookies.toMutableMap()
        val header = cookieHeader(cookies)
        listOf("https://www.bilibili.com/", "https://api.bilibili.com/x/web-interface/nav").forEach { url ->
            runCatching {
                val c = open(url).apply {
                    setRequestProperty("Cookie", header)
                    instanceFollowRedirects = false
                }
                runCatching { c.inputStream?.close(); c.errorStream?.close() }
                c.headerFields.forEach { (k, v) ->
                    if (k.equals("Set-Cookie", ignoreCase = true)) v.forEach { raw ->
                        val pair = raw.substringBefore(';')
                        val name = pair.substringBefore('=').trim()
                        val value = pair.substringAfter('=', "").trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) merged[name] = value
                    }
                }
            }
        }
        if ("buvid3" !in merged) {
            fetchBuvidCookies().forEach { (name, value) -> merged.putIfAbsent(name, value) }
        }
        return merged
    }

    internal fun cookieHeader(cookies: Map<String, String>) = cookies.entries.joinToString("; ") { it.key + "=" + it.value }

    internal fun parseCookieHeader(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split(';').forEach { entry ->
            val pair = entry.trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) out[name] = value
            }
        }
        return out
    }

    internal fun isTrustedBiliVerifyUrl(url: String): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        return host == "bilibili.com" || host.endsWith(".bilibili.com") ||
            host == "biligame.com" || host.endsWith(".biligame.com")
    }

    private fun openWithCookies(url: String, cookies: Map<String, String> = emptyMap()): HttpURLConnection =
        open(url).apply {
            setRequestProperty("Origin", "https://www.bilibili.com")
            if (cookies.isNotEmpty()) setRequestProperty("Cookie", cookieHeader(cookies))
        }

    private fun readHttpBodyAndCookies(c: HttpURLConnection): Pair<String, Map<String, String>> {
        val status = c.responseCode
        val stream = if (status in 200..299) c.inputStream else c.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val cookies = readCookies(c)
        return body to cookies
    }

    private fun postForm(
        url: String,
        params: Map<String, String>,
        cookies: Map<String, String> = emptyMap(),
    ): Pair<String, Map<String, String>> {
        val encoded = params.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }.toByteArray(Charsets.UTF_8)
        val c = openWithCookies(url, cookies).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setFixedLengthStreamingMode(encoded.size)
        }
        return try {
            c.outputStream.use { it.write(encoded) }
            readHttpBodyAndCookies(c)
        } finally {
            c.disconnect()
        }
    }

    internal fun parseSpiCookies(body: String): Map<String, String> {
        val data = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"] as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        data["b_3"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { out["buvid3"] = it }
        data["b_4"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { out["buvid4"] = it }
        return out
    }

    /** 拉取匿名 buvid3 / buvid4，减少护照接口风控拦截 */
    fun fetchBuvidCookies(): Map<String, String> = runCatching {
        val c = openWithCookies("https://api.bilibili.com/x/frontend/finger/spi")
        try {
            val (body, cookies) = readHttpBodyAndCookies(c)
            cookies + parseSpiCookies(body)
        } finally {
            c.disconnect()
        }
    }.getOrDefault(emptyMap())

    internal fun parseCaptchaChallenge(
        body: String,
        cookies: Map<String, String> = emptyMap(),
    ): CaptchaChallenge? {
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject }
            .getOrNull() ?: return null
        if (root["code"]?.jsonPrimitive?.intOrNull != 0) return null
        val data = root["data"] as? kotlinx.serialization.json.JsonObject ?: return null
        val token = data["token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val geetest = data["geetest"] as? kotlinx.serialization.json.JsonObject ?: return null
        val gt = geetest["gt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val challenge = geetest["challenge"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (token.isBlank() || gt.isBlank() || challenge.isBlank()) return null
        return CaptchaChallenge(token, gt, challenge, cookies)
    }

    /** 申请极验人机验证参数（用于短信发码与密码登录） */
    fun requestCaptcha(existingCookies: Map<String, String> = emptyMap()): CaptchaChallenge? = runCatching {
        val baseCookies = if ("buvid3" in existingCookies) existingCookies else fetchBuvidCookies() + existingCookies
        val c = openWithCookies("https://passport.bilibili.com/x/passport-login/captcha?source=main_web", baseCookies)
        try {
            val (body, responseCookies) = readHttpBodyAndCookies(c)
            parseCaptchaChallenge(body, baseCookies + responseCookies)
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    internal fun parsePasswordKey(
        body: String,
        cookies: Map<String, String> = emptyMap(),
    ): PasswordKey? {
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject }
            .getOrNull() ?: return null
        if (root["code"]?.jsonPrimitive?.intOrNull != 0) return null
        val data = root["data"] as? kotlinx.serialization.json.JsonObject ?: return null
        val hash = data["hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val key = data["key"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (hash.isBlank() || key.isBlank()) return null
        return PasswordKey(hash, key, cookies)
    }

    /** 获取密码登录 RSA 公钥与盐值 */
    fun fetchPasswordKey(existingCookies: Map<String, String> = emptyMap()): PasswordKey? = runCatching {
        val baseCookies = if ("buvid3" in existingCookies) existingCookies else fetchBuvidCookies() + existingCookies
        val c = openWithCookies("https://passport.bilibili.com/x/passport-login/web/key", baseCookies)
        try {
            val (body, responseCookies) = readHttpBodyAndCookies(c)
            parsePasswordKey(body, baseCookies + responseCookies)
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    internal fun encryptPassword(password: String, hash: String, publicKeyPem: String): String {
        val cleaned = publicKeyPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace(Regex("\\s+"), "")
        val keyBytes = Base64.getDecoder().decode(cleaned)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val encrypted = cipher.doFinal((hash + password).toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    internal fun parseSmsSendResult(
        body: String,
        cookies: Map<String, String> = emptyMap(),
    ): SmsSendResult {
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject }
            .getOrNull() ?: return SmsSendResult.Error("发送验证码响应异常，请重试")
        val code = root["code"]?.jsonPrimitive?.intOrNull
        val serverMsg = root["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (code == 0) {
            val data = root["data"] as? kotlinx.serialization.json.JsonObject
            val captchaKey = data?.get("captcha_key")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            return if (captchaKey.isNotBlank()) SmsSendResult.Sent(captchaKey, cookies)
            else SmsSendResult.Error("未获取到短信验证凭证，请重试")
        }
        val friendly = when (code) {
            -400 -> "请求参数错误，请检查区号与手机号"
            1002 -> "手机号格式不正确"
            1003 -> "验证码发送过于频繁，请稍后再试"
            1025 -> "该手机号存在登录限制，请改用扫码登录"
            2400 -> "登录密钥已失效，请重新获取验证码"
            2406 -> "安全验证已失效，请重新完成验证"
            86203 -> "今日短信发送次数已达上限，请明天再试或改用扫码登录"
            else -> serverMsg.ifBlank { if (code != null) "发送验证码失败（错误码 $code）" else "发送验证码失败，请重试" }
        }
        return SmsSendResult.Error(friendly, code)
    }

    /** 通过极验后发送哔哩哔哩短信登录验证码 */
    fun sendSmsCode(
        countryCode: String,
        phone: String,
        proof: CaptchaProof,
        existingCookies: Map<String, String> = emptyMap(),
    ): SmsSendResult {
        val cid = countryCode.filter(Char::isDigit).ifBlank { "86" }
        val tel = phone.filter(Char::isDigit)
        if (tel.length < 5) return SmsSendResult.Error("请输入有效的手机号")
        return runCatching {
            val (body, responseCookies) = postForm(
                url = "https://passport.bilibili.com/x/passport-login/web/sms/send",
                params = linkedMapOf(
                    "cid" to cid,
                    "tel" to tel,
                    "source" to "main_web",
                    "token" to proof.token,
                    "challenge" to proof.challenge,
                    "validate" to proof.validate,
                    "seccode" to proof.seccode,
                ),
                cookies = existingCookies,
            )
            parseSmsSendResult(body, existingCookies + responseCookies)
        }.getOrElse { SmsSendResult.Error(it.message?.takeIf(String::isNotBlank) ?: "网络错误，请稍后重试") }
    }

    private fun extractSessionCookiesFromUrl(url: String): Map<String, String> {
        val query = runCatching { URI(url).rawQuery }.getOrNull() ?: return emptyMap()
        val allowed = setOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid")
        val out = LinkedHashMap<String, String>()
        query.split('&').forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) {
                val key = part.substring(0, eq)
                if (key in allowed) {
                    val value = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }
                        .getOrDefault(part.substring(eq + 1)).trim()
                    if (value.isNotEmpty()) out[key] = value
                }
            }
        }
        return out
    }

    internal fun parseCredentialLoginResult(
        body: String,
        cookies: Map<String, String> = emptyMap(),
        sms: Boolean = false,
    ): CredentialLoginResult {
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject }
            .getOrNull() ?: return CredentialLoginResult.Error("登录响应格式异常，请重试")
        val code = root["code"]?.jsonPrimitive?.intOrNull
        val serverMsg = root["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (code != 0) {
            val friendly = when (code) {
                -105 -> "人机验证未通过，请重试"
                -400 -> if (sms) "请求参数错误，请重新获取验证码后再试" else "请求参数错误，请检查账号和密码"
                -629 -> "账号或密码错误"
                -653 -> "账号或密码不能为空"
                -662 -> "加密密钥已过期，请重新登录"
                1006 -> "请输入正确的短信验证码"
                1007 -> "短信验证码已过期，请重新获取"
                2400 -> "登录密钥错误，请重试"
                2406 -> "安全验证已失效，请重试"
                86000 -> "密码加密校验失败，请重试"
                86203 -> "短信验证次数已达上限，请改用扫码登录"
                else -> serverMsg.ifBlank { if (code != null) "登录失败（错误码 $code）" else "登录失败，请重试" }
            }
            return CredentialLoginResult.Error(friendly, code)
        }
        val data = root["data"] as? kotlinx.serialization.json.JsonObject
            ?: return CredentialLoginResult.Error("登录响应缺少数据，请重试")
        val status = data["status"]?.jsonPrimitive?.intOrNull ?: 0
        val dataMsg = data["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val url = data["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val refreshToken = data["refresh_token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (status == 0) {
            val merged = extractSessionCookiesFromUrl(url) + cookies
            if (!merged["SESSDATA"].isNullOrBlank()) {
                return CredentialLoginResult.Success(merged, refreshToken)
            }
            if (isTrustedBiliVerifyUrl(url)) {
                return CredentialLoginResult.NeedsRiskVerify(
                    url = url,
                    message = dataMsg.ifBlank { "本次登录需要完成哔哩哔哩安全验证" },
                    cookies = merged,
                )
            }
            return CredentialLoginResult.Error(dataMsg.ifBlank { "登录未返回有效会话，请重试或改用扫码登录" })
        }
        if (status == 1 || status == 2) {
            val msg = dataMsg.ifBlank { "本次登录环境存在风险，需要完成哔哩哔哩安全验证" }
            return if (isTrustedBiliVerifyUrl(url)) {
                CredentialLoginResult.NeedsRiskVerify(url = url, message = msg, cookies = cookies)
            } else {
                CredentialLoginResult.Error("$msg，请改用手机验证码或扫码登录", status)
            }
        }
        return CredentialLoginResult.Error(dataMsg.ifBlank { "登录失败（状态码 $status）" }, status)
    }

    /** 使用手机号与短信验证码登录 */
    fun loginBySms(
        countryCode: String,
        phone: String,
        code: String,
        captchaKey: String,
        existingCookies: Map<String, String> = emptyMap(),
    ): CredentialLoginResult {
        val cid = countryCode.filter(Char::isDigit).ifBlank { "86" }
        val tel = phone.filter(Char::isDigit)
        val smsCode = code.filter(Char::isDigit)
        if (tel.length < 5) return CredentialLoginResult.Error("请输入有效的手机号")
        if (smsCode.length < 4) return CredentialLoginResult.Error("请输入短信验证码")
        if (captchaKey.isBlank()) return CredentialLoginResult.Error("请先获取短信验证码")
        return runCatching {
            val (body, responseCookies) = postForm(
                url = "https://passport.bilibili.com/x/passport-login/web/login/sms",
                params = linkedMapOf(
                    "cid" to cid,
                    "tel" to tel,
                    "code" to smsCode,
                    "source" to "main_web",
                    "captcha_key" to captchaKey,
                    "keep" to "true",
                    "go_url" to "https://www.bilibili.com",
                ),
                cookies = existingCookies,
            )
            parseCredentialLoginResult(body, existingCookies + responseCookies, sms = true)
        }.getOrElse { CredentialLoginResult.Error(it.message?.takeIf(String::isNotBlank) ?: "网络错误，请稍后重试") }
    }

    /** 使用账号（手机号/邮箱）与密码登录（RSA 加密 + 极验） */
    fun loginByPassword(
        username: String,
        password: String,
        key: PasswordKey,
        proof: CaptchaProof,
        existingCookies: Map<String, String> = emptyMap(),
    ): CredentialLoginResult {
        val account = username.trim()
        if (account.isBlank() || password.isEmpty()) return CredentialLoginResult.Error("请输入账号和密码")
        val encrypted = runCatching { encryptPassword(password, key.hash, key.publicKeyPem) }
            .getOrElse { return CredentialLoginResult.Error("密码加密失败，请重试") }
        val cookies = key.cookies + existingCookies
        return runCatching {
            val (body, responseCookies) = postForm(
                url = "https://passport.bilibili.com/x/passport-login/web/login",
                params = linkedMapOf(
                    "username" to account,
                    "password" to encrypted,
                    "keep" to "0",
                    "source" to "main_web",
                    "token" to proof.token,
                    "challenge" to proof.challenge,
                    "validate" to proof.validate,
                    "seccode" to proof.seccode,
                    "go_url" to "https://www.bilibili.com",
                ),
                cookies = cookies,
            )
            parseCredentialLoginResult(body, cookies + responseCookies, sms = false)
        }.getOrElse { CredentialLoginResult.Error(it.message?.takeIf(String::isNotBlank) ?: "网络错误，请稍后重试") }
    }

    internal fun parseProfileCheck(body: String): ProfileCheck {
        val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject }
            .getOrNull() ?: return ProfileCheck.Error("哔哩哔哩账号信息格式异常")
        val code = root["code"]?.jsonPrimitive?.intOrNull
        if (code == -101) return ProfileCheck.Expired
        if (code != null && code != 0) {
            return ProfileCheck.Error(
                root["message"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
                    ?: "哔哩哔哩账号状态检查失败",
            )
        }
        val data = root["data"] as? kotlinx.serialization.json.JsonObject
            ?: return ProfileCheck.Error("哔哩哔哩账号信息格式异常")
        val isLogin = data["isLogin"]?.jsonPrimitive?.booleanOrNull
            ?: data["isLogin"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
        if (isLogin != true) return ProfileCheck.Expired
        val levelInfo = data["level_info"] as? kotlinx.serialization.json.JsonObject
        val vipObj = data["vip"] as? kotlinx.serialization.json.JsonObject
        val vipLabelObj = (data["vip_label"] as? kotlinx.serialization.json.JsonObject)
            ?: (vipObj?.get("label") as? kotlinx.serialization.json.JsonObject)
        val walletObj = data["wallet"] as? kotlinx.serialization.json.JsonObject
        val vipStatus = data["vipStatus"]?.jsonPrimitive?.intOrNull
            ?: vipObj?.get("status")?.jsonPrimitive?.intOrNull ?: 0
        val vipType = data["vipType"]?.jsonPrimitive?.intOrNull
            ?: vipObj?.get("type")?.jsonPrimitive?.intOrNull ?: 0
        val vipDueDate = data["vipDueDate"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: vipObj?.get("due_date")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        val vipLabel = vipLabelObj?.get("text")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val coins = data["money"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            ?.takeIf(Double::isFinite) ?: 0.0
        val bcoinBalance = walletObj?.get("bcoin_balance")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            ?.takeIf(Double::isFinite) ?: 0.0
        val level = levelInfo?.get("current_level")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            ?: data["level"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        val currentExp = levelInfo?.get("current_exp")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        val nextExp = levelInfo?.get("next_exp")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        return ProfileCheck.Valid(
            Profile(
                uname = data["uname"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                face = secureImageUrl(data["face"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                level = level,
                mid = data["mid"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                vipStatus = vipStatus,
                vipType = vipType,
                vipLabel = vipLabel,
                vipDueDate = vipDueDate,
                coins = coins,
                bcoinBalance = bcoinBalance,
                currentExp = currentExp,
                nextExp = nextExp,
                synced = true,
            ),
        )
    }

    /** 检查当前登录凭据并读取完整账号信息（昵称/头像/等级/大会员/硬币） */
    fun checkProfile(cookieHeader: String): ProfileCheck = runCatching {
        val c = open("https://api.bilibili.com/x/web-interface/nav").apply {
            if (cookieHeader.isNotBlank()) setRequestProperty("Cookie", cookieHeader)
        }
        try {
            val status = c.responseCode
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (body.isNotBlank()) parseProfileCheck(body)
            else ProfileCheck.Error("网络请求失败（HTTP $status）")
        } finally {
            c.disconnect()
        }
    }.getOrElse { ProfileCheck.Error(it.message?.takeIf(String::isNotBlank) ?: "网络错误，请稍后重试") }

    /** 登录后读取账号信息（昵称/头像/等级/大会员） */
    fun profile(cookieHeader: String): Profile? = (checkProfile(cookieHeader) as? ProfileCheck.Valid)?.profile

    internal fun subtitleTracks(cookieHeader: String, bvid: String, cid: String, signed: Boolean): List<BiliSubtitleTrack> {
        val body = if (signed) {
            BiliWbi.get("/x/player/wbi/v2", mapOf("bvid" to bvid, "cid" to cid), cookieHeader)
        } else {
            val connection = open("https://api.bilibili.com/x/player/v2?bvid=$bvid&cid=$cid").apply {
                if (cookieHeader.isNotBlank()) setRequestProperty("Cookie", cookieHeader)
                setRequestProperty("Referer", "https://www.bilibili.com/video/$bvid")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } ?: return emptyList()
        return parseBiliTracks(body)
    }

    /** 两次尝试共用同一预算，空轨、正文为空和网络异常都算一次失败。 */
    internal suspend fun subtitleLrc(cookieHeader: String, bvid: String, cid: String, preferCjk: Boolean,
        code: String, onTracks: (List<BiliSubtitleTrack>) -> Unit): String? =
        loadBiliSubtitle { signed ->
            val tracks = subtitleTracks(cookieHeader, bvid, cid, signed)
            if (tracks.isNotEmpty()) onTracks(tracks)
            val track = selectBiliTrack(tracks, code, preferCjk) ?: return@loadBiliSubtitle null
            val json = open(track.url).inputStream.bufferedReader().use { it.readText() }
            val lines = kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject["body"]?.jsonArray
                ?: return@loadBiliSubtitle null
            subtitleRows(lines).also { BiliPlayback.lastSubtitleInfo = track.label }
        }

    internal fun subtitleRows(lines: kotlinx.serialization.json.JsonArray): String = buildString {
        for (line in lines) {
            val item = line.jsonObject
            val from = item["from"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: continue
            if (!from.isFinite() || from < 0) continue
            val content = item["content"]?.jsonPrimitive?.contentOrNull?.lineSequence()
                ?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString(" ").orEmpty()
            if (content.isEmpty()) continue
            val ticks = Math.round(from * 100)
            appendLine(String.format(java.util.Locale.ROOT, "[%02d:%02d.%02d]%s",
                ticks / 6000, ticks / 100 % 60, ticks % 100, content))
        }
    }

    /** 哔哩哔哩红心是视频点赞，不是收藏夹。读不到时返回 null，避免把网络失败当成取消喜欢。 */
    fun isLiked(cookieHeader: String, bvid: String): Boolean? = runCatching {
        if (!bvid.matches(Regex("[A-Za-z0-9]{8,32}"))) return null
        val c = open("https://api.bilibili.com/x/web-interface/archive/relation?bvid=$bvid").apply {
            setRequestProperty("Cookie", cookieHeader)
            setRequestProperty("Referer", "https://www.bilibili.com/video/$bvid")
        }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(
            c.inputStream.bufferedReader().use { it.readText() }).jsonObject
        if (root["code"]?.jsonPrimitive?.intOrNull != 0) return null
        val value = root["data"]?.jsonObject?.get("like") ?: return null
        value.jsonPrimitive.booleanOrNull ?: when (value.jsonPrimitive.content) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }
    }.getOrNull()

    /** 写一次视频点赞接口；平台已接收后用关系接口做短轮询确认。 */
    fun setLiked(cookieHeader: String, bvid: String, liked: Boolean, csrf: String): Boolean = runCatching {
        if (!bvid.matches(Regex("[A-Za-z0-9]{8,32}")) || csrf.isBlank()) return false
        if (isLiked(cookieHeader, bvid) == liked) return true
        val c = open("https://api.bilibili.com/x/web-interface/archive/like").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Cookie", cookieHeader)
            setRequestProperty("Referer", "https://www.bilibili.com/video/$bvid")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        val body = "bvid=" + URLEncoder.encode(bvid, "UTF-8") +
            "&like=" + (if (liked) "1" else "2") +
            "&csrf=" + URLEncoder.encode(csrf, "UTF-8")
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val text = c.inputStream.bufferedReader().use { it.readText() }
        val code = kotlinx.serialization.json.Json.parseToJsonElement(text).jsonObject["code"]
            ?.jsonPrimitive?.intOrNull
        if (code != 0) return false
        repeat(4) { attempt ->
            if (isLiked(cookieHeader, bvid) == liked) return true
            if (attempt < 3) Thread.sleep(250)
        }
        // API 已明确接收写入。短暂缓存未收敛时保留本地确认，稍后由关系接口纠正。
        true
    }.getOrDefault(false)

}

/** 哔哩哔哩的会话（Cookie + 账号信息） */
class BiliSessionStore internal constructor(private val tokenStore: io.github.currencortex.music.core.security.TokenStore) {
    constructor(context: Context, storageSuffix: String = "") : this(
        io.github.currencortex.music.core.security.SecureTokenStore(context.applicationContext, ".bilibili$storageSuffix")
    )
    @Volatile private var session = readSession()
    // Incremented only on credential transitions (login/clear) so metadata-only profile refreshes
    // never invalidate in-flight playback resolution, re-login flows, or background requests.
    private val mutableRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val revision: kotlinx.coroutines.flow.StateFlow<Long> = mutableRevision
    // Incremented on every persisted state change (login/clear/refreshProfile/markExpired)
    // for UI observers and audioIdentity (VIP tier) watchers.
    private val mutableProfileRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val profileRevision: kotlinx.coroutines.flow.StateFlow<Long> = mutableProfileRevision
    internal val authRevision: Long get() = revision.value
    internal fun isSameAuthSession(expectedRevision: Long): Boolean = expectedRevision == revision.value

    val cookies get() = session.cookies
    val profile get() = session.profile
    val expired get() = session.expired
    val loggedIn get() = profile != null && cookies.isNotEmpty()
    fun cookieHeader(): String = BiliAuth.cookieHeader(cookies)

    @Synchronized internal fun login(expectedRevision: Long, cookies: Map<String, String>, profile: BiliAuth.Profile): Boolean {
        if (revision.value != expectedRevision || cookies.isEmpty() || profile.mid <= 0) return false
        updateSession(Session(cookies.toMap(), profile, expired = false), authTransition = true)
        return true
    }

    @Synchronized internal fun refreshProfile(expectedRevision: Long, profile: BiliAuth.Profile): Boolean {
        if (revision.value != expectedRevision || !loggedIn || session.profile?.mid != profile.mid) return false
        updateSession(session.copy(profile = profile, expired = false), authTransition = false)
        return true
    }

    @Synchronized internal fun markExpired(expectedRevision: Long): Boolean {
        if (revision.value != expectedRevision || !loggedIn) return false
        if (session.expired) return true
        updateSession(session.copy(expired = true), authTransition = false)
        return true
    }

    val audioIdentity: String get() {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(cookieHeader().toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it.toInt() and 255) }
        val vipTag = if (profile?.isVip == true) ":vip" else ""
        return if (loggedIn) "account:${profile?.mid}:$digest$vipTag" else "guest"
    }

    fun mediaHeaders(url: okhttp3.HttpUrl): Map<String, String> =
        BiliPlayback.mediaHeaders(url.host, url.isHttps, ::cookieHeader)

    @Synchronized fun clear() {
        tokenStore.clear()
        session = Session()
        mutableRevision.value++
        mutableProfileRevision.value++
    }

    @Synchronized private fun updateSession(value: Session, authTransition: Boolean) {
        val payload = org.json.JSONObject().apply {
            put("cookies", org.json.JSONObject(value.cookies))
            put("expired", value.expired)
            value.profile?.let { profile ->
                put("profile", org.json.JSONObject().apply {
                    put("uname", profile.uname)
                    put("face", profile.face)
                    put("level", profile.level)
                    put("mid", profile.mid)
                    put("vipStatus", profile.vipStatus)
                    put("vipType", profile.vipType)
                    put("vipLabel", profile.vipLabel)
                    put("vipDueDate", profile.vipDueDate)
                    put("coins", profile.coins)
                    put("bcoinBalance", profile.bcoinBalance)
                    put("currentExp", profile.currentExp)
                    put("nextExp", profile.nextExp)
                    put("synced", profile.synced)
                })
            }
        }
        tokenStore.write(payload.toString())
        session = value
        if (authTransition) mutableRevision.value++
        mutableProfileRevision.value++
    }

    private fun readSession(): Session = runCatching {
        val payload = tokenStore.read()?.let { org.json.JSONObject(it) } ?: return Session()
        val cookies = payload.optJSONObject("cookies")?.let { objectValue ->
            objectValue.keys().asSequence().mapNotNull { key -> objectValue.optString(key).takeIf(String::isNotBlank)?.let { key to it } }.toMap()
        }.orEmpty()
        val profile = payload.optJSONObject("profile")?.let { value ->
            BiliAuth.Profile(
                uname = value.optString("uname"),
                face = BiliAuth.secureImageUrl(value.optString("face")),
                level = value.optInt("level"),
                mid = value.optLong("mid"),
                vipStatus = value.optInt("vipStatus", 0),
                vipType = value.optInt("vipType", 0),
                vipLabel = value.optString("vipLabel", ""),
                vipDueDate = value.optLong("vipDueDate", 0L),
                coins = value.optDouble("coins", 0.0).takeIf(Double::isFinite) ?: 0.0,
                bcoinBalance = value.optDouble("bcoinBalance", 0.0).takeIf(Double::isFinite) ?: 0.0,
                currentExp = value.optInt("currentExp", 0),
                nextExp = value.optInt("nextExp", 0),
                synced = value.optBoolean("synced", false),
            )
        }
        val expired = payload.optBoolean("expired", false)
        if (cookies.isEmpty() || profile == null) Session() else Session(cookies, profile, expired)
    }.getOrDefault(Session())

    private data class Session(
        val cookies: Map<String, String> = emptyMap(),
        val profile: BiliAuth.Profile? = null,
        val expired: Boolean = false,
    )
}
