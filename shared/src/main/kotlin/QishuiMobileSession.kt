// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.qishui.QishuiParsing.long
import io.github.currencortex.music.data.qishui.QishuiParsing.text
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import java.util.Locale

/** Persisted Qishui phone-app (aid=8478) Cookie session, stored separately from car credentials. */
data class QishuiMobileCredentials(
    val cookie: String,
    val userId: String,
    val expiresAt: Long = 0L,
    val nickname: String = "",
    val avatar: String = "",
    val membership: QishuiMembership = QishuiMembership.NONE,
    val maxQuality: String = "",
    val installId: String = "",
)

/** Public account snapshot for the phone-app channel shown on the Qishui account screen. */
data class QishuiMobileAccountState(
    val loggedIn: Boolean = false,
    val userId: String = "",
    val nickname: String = "",
    val avatar: String = "",
    val membership: QishuiMembership = QishuiMembership.NONE,
    val maxQuality: String = "",
    val expiresAt: Long = 0L,
    val authorizationError: String? = null,
)

/**
 * Manages Cookie normalization, Set-Cookie merging, persistence encoding, and explicit
 * expiry tracking for the Qishui mobile protocol (`aid=8478`).
 *
 * Security note: Cookie strings are never logged or embedded in error messages.
 */
class QishuiMobileSession(
    initial: QishuiMobileCredentials? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var current: QishuiMobileCredentials? = initial
    private var authError: String? = null

    fun credentials(): QishuiMobileCredentials? = synchronized(lock) { current }

    fun activeCredentials(): QishuiMobileCredentials? = synchronized(lock) {
        val value = current ?: return@synchronized null
        if (value.expiresAt > 0L && value.expiresAt <= clockMs()) null else value
    }

    fun authorizationError(): String? = synchronized(lock) { authError }

    fun isLoggedIn(): Boolean = activeCredentials() != null

    fun snapshot(): QishuiMobileAccountState = synchronized(lock) {
        val value = current
        val expired = value != null && value.expiresAt > 0L && value.expiresAt <= clockMs()
        val effectiveError = authError ?: if (expired) EXPIRED_MESSAGE else null
        if (value == null || expired) {
            QishuiMobileAccountState(
                loggedIn = false,
                authorizationError = effectiveError,
            )
        } else {
            QishuiMobileAccountState(
                loggedIn = true,
                userId = value.userId,
                nickname = value.nickname,
                avatar = value.avatar,
                membership = value.membership,
                maxQuality = value.maxQuality.ifBlank { defaultMaxQualityLabel(value.membership) },
                expiresAt = value.expiresAt,
                authorizationError = authError,
            )
        }
    }

    fun store(next: QishuiMobileCredentials) = synchronized(lock) {
        current = next
        authError = null
    }

    fun updateCookie(mergedCookie: String): Boolean = synchronized(lock) {
        val value = current ?: return@synchronized false
        if (mergedCookie.isBlank() || mergedCookie == value.cookie) return@synchronized false
        current = value.copy(cookie = mergedCookie)
        true
    }

    fun invalidate(reason: String = EXPIRED_MESSAGE): Boolean = synchronized(lock) {
        val hadSession = current != null
        current = null
        authError = reason.ifBlank { EXPIRED_MESSAGE }
        hadSession
    }

    fun clear() = synchronized(lock) {
        current = null
        authError = null
    }

    fun clearError() = synchronized(lock) {
        authError = null
    }

    companion object {
        const val EXPIRED_MESSAGE = "汽水高音质通道登录已失效，请重新扫码登录"
        private val AUTH_COOKIE_NAMES = setOf(
            "sessionid",
            "sessionid_ss",
            "sid_tt",
            "sid_guard",
            "uid_tt",
            "uid_tt_ss",
        )
        private val COOKIE_NAME_PATTERN = Regex("[A-Za-z0-9._-]+")
        private val NUMERIC_ID = Regex("[0-9]{1,32}")

        fun hasAuthCookie(cookie: String): Boolean {
            if (cookie.isBlank()) return false
            return cookie.split(';').any { segment ->
                val eq = segment.indexOf('=')
                if (eq <= 0) false else {
                    val name = segment.substring(0, eq).trim().lowercase(Locale.ROOT)
                    val value = segment.substring(eq + 1).trim()
                    name in AUTH_COOKIE_NAMES && value.isNotEmpty()
                }
            }
        }

        /**
         * Extracts the earliest valid expiry timestamp (ms) from auth cookies (`sessionid` /
         * `sid_tt` / `sid_guard`) in HTTP `Set-Cookie` headers, or 0L if none is advertised.
         */
        fun extractSessionExpiryMs(setCookieHeaders: List<String>, nowMs: Long = System.currentTimeMillis()): Long {
            var resolved = 0L
            for (header in setCookieHeaders) {
                val parts = header.split(';')
                val first = parts.firstOrNull()?.trim().orEmpty()
                val eq = first.indexOf('=')
                if (eq <= 0) continue
                val name = first.substring(0, eq).trim().lowercase(Locale.ROOT)
                val value = first.substring(eq + 1).trim()
                if (name !in AUTH_COOKIE_NAMES || value.isEmpty() || value.equals("deleted", ignoreCase = true)) {
                    continue
                }
                for (attr in parts.drop(1)) {
                    val trimmed = attr.trim()
                    val attrEq = trimmed.indexOf('=')
                    if (attrEq <= 0) continue
                    val attrName = trimmed.substring(0, attrEq).trim().lowercase(Locale.ROOT)
                    val attrVal = trimmed.substring(attrEq + 1).trim()
                    if (attrName == "max-age") {
                        val seconds = attrVal.toLongOrNull()
                        if (seconds != null && seconds > 0L) {
                            val candidate = nowMs + seconds * 1000L
                            if (resolved == 0L || candidate < resolved) resolved = candidate
                        }
                    } else if (attrName == "expires" && resolved == 0L) {
                        val parsed = runCatching {
                            java.time.ZonedDateTime.parse(attrVal, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                                .toInstant().toEpochMilli()
                        }.getOrNull()
                        if (parsed != null && parsed > nowMs) resolved = parsed
                    }
                }
            }
            return resolved
        }

        /**
         * Normalizes a Cookie header string (e.g. `sessionid=...; sid_tt=...`).
         * Rejects control characters and empty/malformed values.
         */
        fun normalizeCookie(raw: String): String {
            var trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                throw ApiException(ErrorKind.Parse, userMessage = "未获取到汽水登录凭据")
            }
            if (trimmed.regionMatches(0, "cookie:", 0, 7, ignoreCase = true)) {
                trimmed = trimmed.substring(7).trim()
            }
            val pairs = linkedMapOf<String, String>()
            val segments = trimmed.split(';', '\n', '\r')
            for (segment in segments) {
                val entry = segment.trim()
                if (entry.isEmpty()) continue
                val eq = entry.indexOf('=')
                if (eq <= 0) continue
                val name = entry.substring(0, eq).trim()
                val value = entry.substring(eq + 1).trim()
                if (!COOKIE_NAME_PATTERN.matches(name) || value.isEmpty()) continue
                if (value.any { it.code < 0x20 || it.code == 0x7F }) {
                    throw ApiException(ErrorKind.Parse, userMessage = "Cookie 包含非法控制字符")
                }
                pairs[name] = value
            }
            if (pairs.isEmpty()) {
                throw ApiException(
                    ErrorKind.Parse,
                    userMessage = "未识别到有效的 Cookie 键值对（需包含 sessionid 或 sid_tt）",
                )
            }
            val hasAuthCookie = pairs.keys.any { it.lowercase(Locale.ROOT) in AUTH_COOKIE_NAMES }
            if (!hasAuthCookie) {
                throw ApiException(
                    ErrorKind.Parse,
                    userMessage = "Cookie 缺少登录凭据（至少需要 sessionid 或 sid_tt）",
                )
            }
            return pairs.entries.joinToString("; ") { (k, v) -> "$k=$v" }
        }

        /** Merges HTTP `Set-Cookie` response headers into an existing Cookie header string. */
        fun mergeSetCookies(existing: String, setCookieHeaders: List<String>): String {
            if (setCookieHeaders.isEmpty()) return existing
            val pairs = linkedMapOf<String, String>()
            existing.split(';').forEach { segment ->
                val entry = segment.trim()
                val eq = entry.indexOf('=')
                if (eq > 0) {
                    val name = entry.substring(0, eq).trim()
                    val value = entry.substring(eq + 1).trim()
                    if (COOKIE_NAME_PATTERN.matches(name) && value.isNotEmpty()) {
                        pairs[name] = value
                    }
                }
            }
            var changed = false
            for (header in setCookieHeaders) {
                val firstPart = header.substringBefore(';').trim()
                val eq = firstPart.indexOf('=')
                if (eq <= 0) continue
                val name = firstPart.substring(0, eq).trim()
                val value = firstPart.substring(eq + 1).trim()
                if (!COOKIE_NAME_PATTERN.matches(name)) continue
                if (value.any { it.code < 0x20 || it.code == 0x7F }) continue
                if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) {
                    if (pairs.remove(name) != null) changed = true
                } else if (pairs[name] != value) {
                    pairs[name] = value
                    changed = true
                }
            }
            return if (!changed) existing else pairs.entries.joinToString("; ") { (k, v) -> "$k=$v" }
        }

        fun defaultMaxQualityLabel(membership: QishuiMembership): String = when (membership) {
            QishuiMembership.SVIP -> "hi_res"
            QishuiMembership.VIP -> "lossless"
            QishuiMembership.MEMBER -> "lossless"
            QishuiMembership.NONE -> "highest"
        }

        fun qualityLabelFromBenefitLevel(maxLevel: Int): String = when {
            maxLevel >= 5 -> "hi_res"
            maxLevel == 4 -> "lossless"
            maxLevel == 3 -> "highest"
            maxLevel == 2 -> "higher"
            maxLevel == 1 -> "medium"
            else -> ""
        }

        fun restore(root: JsonObject?): QishuiMobileCredentials? {
            if (root == null) return null
            val cookie = root.text("mobileCookie").trim()
            val userId = root.text("mobileUserId").trim()
            if (cookie.isBlank() || !NUMERIC_ID.matches(userId)) return null
            val normalized = runCatching { normalizeCookie(cookie) }.getOrNull() ?: return null
            val membership = QishuiMembership.entries.firstOrNull {
                it.name == root.text("mobileMembership")
            } ?: QishuiMembership.NONE
            return QishuiMobileCredentials(
                cookie = normalized,
                userId = userId,
                expiresAt = root.long("mobileExpiresAt")?.coerceAtLeast(0L) ?: 0L,
                nickname = root.text("mobileNickname"),
                avatar = root.text("mobileAvatar"),
                membership = membership,
                maxQuality = root.text("mobileMaxQuality"),
                installId = root.text("mobileIid"),
            )
        }

        fun JsonObjectBuilder.writeMobileCredentials(credentials: QishuiMobileCredentials?) {
            if (credentials == null) return
            put("mobileCookie", credentials.cookie)
            put("mobileUserId", credentials.userId)
            put("mobileExpiresAt", credentials.expiresAt)
            put("mobileNickname", credentials.nickname)
            put("mobileAvatar", credentials.avatar)
            put("mobileMembership", credentials.membership.name)
            put("mobileMaxQuality", credentials.maxQuality)
            if (credentials.installId.isNotBlank()) put("mobileIid", credentials.installId)
        }
    }
}
