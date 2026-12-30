// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.qishui.QishuiParsing.array
import io.github.currencortex.music.data.qishui.QishuiParsing.bool
import io.github.currencortex.music.data.qishui.QishuiParsing.int
import io.github.currencortex.music.data.qishui.QishuiParsing.long
import io.github.currencortex.music.data.qishui.QishuiParsing.obj
import io.github.currencortex.music.data.qishui.QishuiParsing.text
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToLong

/** Parsed stream candidate from mobile `player_info.video_model.video_list[]`. */
data class QishuiMobileStreamCandidate(
    val url: String,
    val backupUrl: String = "",
    val rawQuality: String,
    val normalizedQuality: String,
    val bitrate: Long = 0L,
    val codec: String = "",
    val sampleRate: Int = 0,
    val size: Long = 0L,
    val encrypted: Boolean = false,
    val encryptionMethod: String = "",
    val spadeKey: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean = other is QishuiMobileStreamCandidate &&
        url == other.url &&
        backupUrl == other.backupUrl &&
        rawQuality == other.rawQuality &&
        normalizedQuality == other.normalizedQuality &&
        bitrate == other.bitrate &&
        codec == other.codec &&
        sampleRate == other.sampleRate &&
        size == other.size &&
        encrypted == other.encrypted &&
        encryptionMethod == other.encryptionMethod &&
        (spadeKey?.contentEquals(other.spadeKey) ?: (other.spadeKey == null))

    override fun hashCode(): Int = url.hashCode() * 31 + normalizedQuality.hashCode()
}

data class QishuiMobileTrackMedia(
    val trackId: String,
    val candidates: List<QishuiMobileStreamCandidate>,
    val expireAtMs: Long,
    val durationMs: Long = 0L,
    val recognizedUserId: String = "",
    val recognizedVip: String = "",
    val preview: Boolean = false,
    val previewClipStartMs: Long = 0L,
)

data class QishuiMobileTrackMediaResult(
    val media: QishuiMobileTrackMedia?,
    val serverRecognizedAccount: Boolean,
    val updatedCookie: String,
)

data class QishuiMobileFeedResult(
    val songs: List<Song>,
    val mediaByTrackId: Map<String, QishuiMobileTrackMedia>,
    val serverRecognizedAccount: Boolean,
    val updatedCookie: String,
)

data class QishuiMobileProfile(
    val userId: String,
    val nickname: String,
    val avatar: String,
    val membership: QishuiMembership,
    val maxQuality: String,
    val updatedCookie: String,
) {
    /** A failed tier lookup keeps the last known tier, unless the account or membership changed. */
    fun maxQualityOr(known: QishuiMobileCredentials): String = maxQuality.ifBlank {
        known.maxQuality.takeIf { known.userId == userId && known.membership == membership }.orEmpty()
    }
}

data class QishuiMobileQrPollResult(
    val status: QishuiQrStatus,
    val message: String = "",
    val transient: Boolean = false,
    val credentials: QishuiMobileCredentials? = null,
)

data class QishuiMobilePlaylistsResult(
    val entries: List<QishuiCatalogEntry>,
    val updatedCookie: String,
)

data class QishuiMobilePlaylistPageResult(
    val playlist: QishuiCatalogEntry?,
    val songs: List<Song>,
    val total: Int,
    val hasMore: Boolean,
    val updatedCookie: String,
)

data class QishuiMobileSongPageResult(
    val songs: List<Song>,
    val total: Int,
    val hasMore: Boolean,
    val updatedCookie: String,
)

data class QishuiMobileCommentsResult(
    val page: QishuiCommentsPage,
    val updatedCookie: String,
)

/**
 * Mobile (`aid=8478`) Qishui feed, account check, and high-resolution audio source resolver.
 *
 * Parses `items[].entity.track_wrapper.track` responses where `player_info.video_model` is a
 * JSON string requiring secondary parsing, decodes CENC keys via [QishuiCencCrypto.decodeSpadeKey],
 * and caches short-lived (~24h) playback grants per session revision.
 */
class QishuiMobileRepository(
    private val client: QishuiMobileClient,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class CachedMedia(
        val media: QishuiMobileTrackMedia,
        val sessionRevision: Long,
    )
    private data class MobileCursorLineage(
        val cursor: String,
        val previous: MobileCursorLineage? = null,
    )
    private data class MobilePlaylistCursor(
        val sessionRevision: Long,
        val touchedAtMs: Long,
        val positions: MutableMap<Int, MobileCursorLineage> = mutableMapOf(),
        var detail: QishuiCatalogEntry? = null,
    )
    private data class PlaylistCursorSnapshot(
        val mark: MobilePlaylistCursor,
        val lineage: MobileCursorLineage,
        val consumed: Int,
        val detail: QishuiCatalogEntry?,
    )
    private data class PendingMobileQr(
        val token: String,
        val cookie: String,
        val expiresAtMs: Long,
    )

    private data class CommerceBenefits(
        val membership: QishuiMembership = QishuiMembership.NONE,
        val maxQuality: String = "",
        val updatedCookie: String = "",
    )

    private data class LikedFeedPage(
        val feed: QishuiMobileFeedResult,
        val hasMore: Boolean,
        val serverSessionId: String,
        val feedSessionId: JsonPrimitive?,
        val hasFullVipTrack: Boolean,
        val hasPreviewOnlyVipTrack: Boolean,
    )

    private val cacheLock = Any()
    private val pendingQr = ConcurrentHashMap<String, PendingMobileQr>()
    private val playlistCursors = linkedMapOf<String, MobilePlaylistCursor>()
    private val mediaCache = object : LinkedHashMap<String, CachedMedia>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedMedia>?): Boolean =
            size > MAX_CACHED_TRACKS
    }
    private val json = Json { ignoreUnknownKeys = true }

    /** Starts a Qishui Passport Web QR login (`aid=386088`) to be scanned in Douyin App. */
    suspend fun startQrLogin(): QishuiQrSession {
        pendingQr.clear()
        val response = client.getQrCode()
        val data = obj(response.root["data"]).takeIf { it.isNotEmpty() } ?: response.root
        val token = data.text("token")
        val qr = data.text("qrcode")
        if (token.isBlank() || qr.isBlank()) {
            val desc = data.text("description", "message")
            throw ApiException(ErrorKind.Parse, userMessage = desc.ifBlank { "汽水高音质通道没有返回登录二维码" })
        }
        val now = clockMs()
        val rawExpire = data.long("expire_time")
        val expiresAtMs = canonicalQrExpiryMs(rawExpire, now)
        val initialCookie = QishuiMobileSession.mergeSetCookies("", response.setCookies)
        val key = UUID.randomUUID().toString().replace("-", "")
        pendingQr[key] = PendingMobileQr(token = token, cookie = initialCookie, expiresAtMs = expiresAtMs)
        val imageUrl = if (qr.startsWith("data:", ignoreCase = true)) qr else "data:image/png;base64,$qr"
        return QishuiQrSession(key = key, imageUrl = imageUrl)
    }

    fun cancelQrLogin(key: String) {
        pendingQr.remove(key)
    }

    fun clearPendingQrLogins() {
        pendingQr.clear()
    }

    fun hasActiveQrLogin(): Boolean = pendingQr.values.any { it.expiresAtMs > clockMs() }

    /** Polls QR scan state; on confirmation extracts Cookie automatically and validates via `/luna/me`. */
    suspend fun pollQrLogin(key: String): QishuiMobileQrPollResult {
        val entry = pendingQr[key]
        if (entry == null || entry.expiresAtMs <= clockMs()) {
            pendingQr.remove(key)
            return QishuiMobileQrPollResult(QishuiQrStatus.EXPIRED, "二维码已过期")
        }
        val response = try {
            client.checkQrConnect(entry.token, entry.cookie)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return QishuiMobileQrPollResult(
                status = QishuiQrStatus.ERROR,
                message = error.message ?: "汽水扫码登录网络错误",
                transient = true,
            )
        }
        val data = obj(response.root["data"]).takeIf { it.isNotEmpty() } ?: response.root
        val status = data.text("status").trim().lowercase(Locale.ROOT)
        when (status) {
            "new", "1" -> return QishuiMobileQrPollResult(QishuiQrStatus.WAITING, "等待使用抖音扫码")
            "scanned", "2" -> return QishuiMobileQrPollResult(QishuiQrStatus.SCANNED, "已扫码，请在抖音中确认")
            "expired", "5" -> {
                pendingQr.remove(key, entry)
                return QishuiMobileQrPollResult(QishuiQrStatus.EXPIRED, "二维码已过期")
            }
            "refused", "canceled", "cancelled", "4" -> {
                pendingQr.remove(key, entry)
                return QishuiMobileQrPollResult(QishuiQrStatus.EXPIRED, "已取消授权")
            }
            "confirmed", "3" -> Unit
            else -> {
                val errorCode = data.int("error_code") ?: 0
                val desc = data.text("description", "message")
                if (errorCode != 0) {
                    pendingQr.remove(key, entry)
                    return QishuiMobileQrPollResult(
                        status = QishuiQrStatus.EXPIRED,
                        message = desc.ifBlank { "二维码已失效（$errorCode），请刷新重试" },
                    )
                }
                throw ApiException(ErrorKind.Parse, userMessage = "汽水扫码返回了无效状态")
            }
        }

        val allSetCookies = response.setCookies.toMutableList()
        var mergedCookie = QishuiMobileSession.mergeSetCookies(entry.cookie, response.setCookies)
        if (!QishuiMobileSession.hasAuthCookie(mergedCookie)) {
            val redirectUrl = data.text("redirect_url")
            if (redirectUrl.isNotBlank()) {
                val redirectCookies = client.followPassportRedirect(redirectUrl, mergedCookie)
                if (redirectCookies.isNotEmpty()) {
                    allSetCookies += redirectCookies
                    mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, redirectCookies)
                }
            }
        }
        if (!QishuiMobileSession.hasAuthCookie(mergedCookie)) {
            pendingQr.remove(key, entry)
            throw ApiException(ErrorKind.Parse, userMessage = "未获取到汽水登录凭据，请刷新二维码重试")
        }
        val normalizedCookie = QishuiMobileSession.normalizeCookie(mergedCookie)
        val expiresAt = QishuiMobileSession.extractSessionExpiryMs(allSetCookies, clockMs())
        val profile = fetchProfile(normalizedCookie)
        val accepted = pendingQr.remove(key, entry)
        if (!accepted) {
            return QishuiMobileQrPollResult(QishuiQrStatus.EXPIRED, "二维码已失效，请重新获取")
        }
        val credentials = QishuiMobileCredentials(
            cookie = profile.updatedCookie,
            userId = profile.userId,
            expiresAt = expiresAt,
            nickname = profile.nickname,
            avatar = profile.avatar,
            membership = profile.membership,
            maxQuality = profile.maxQuality,
        )
        return QishuiMobileQrPollResult(
            status = QishuiQrStatus.CONFIRMED,
            message = "登录成功",
            credentials = credentials,
        )
    }

    /** Validates a high-res Cookie via `GET /luna/pc/me` and fetches membership/quality capability. */
    suspend fun fetchProfile(cookie: String): QishuiMobileProfile {
        val me = client.get("/luna/pc/me", cookie)
        var mergedCookie = QishuiMobileSession.mergeSetCookies(cookie, me.setCookies)
        val myInfo = obj(me.root["my_info"])
        val userId = myInfo.text("id")
        if (!QishuiProtocol.ACCOUNT_ID.matches(userId)) {
            throw ApiException(ErrorKind.Unauthorized, userMessage = QishuiMobileSession.EXPIRED_MESSAGE)
        }
        val baseMembership = QishuiMembership.fromSignals(myInfo.text("vip_stage"), myInfo.bool("is_vip"))
            ?: QishuiMembership.NONE
        // Blank maxQuality when the lookup failed: the caller keeps the known tier, or the session shows the default.
        val commerce = fetchCommerceBenefits(mergedCookie)
        if (commerce.updatedCookie.isNotBlank()) {
            mergedCookie = commerce.updatedCookie
        }
        val effectiveMembership = maxMembership(baseMembership, commerce.membership)
        return QishuiMobileProfile(
            userId = userId,
            nickname = myInfo.text("nickname", "public_name"),
            avatar = QishuiParsing.accountAvatar(myInfo),
            membership = effectiveMembership,
            maxQuality = commerce.maxQuality,
            updatedCookie = mergedCookie,
        )
    }

    /** Calls `/passport/token/beat/v2/` to keep the mobile Cookie fresh and returns any updated Cookie. */
    suspend fun heartbeat(cookie: String): String {
        val response = client.beat(cookie)
        return QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
    }

    /**
     * Fetches songs with embedded `player_info` via `POST /luna/feed/song-tab` (`aid=8478`,
     * `full_media = true`), which honors both paid VIP and free-VIP (`incentive`) entitlements,
     * falling back cleanly to `/luna/pc/feed/song-tab` (`aid=386088`) when needed.
     */
    suspend fun fetchFeedSongTab(
        cookie: String,
        sessionRevision: Long,
        count: Int = 6,
        sceneModeId: Long? = null,
        sceneSelectedAtMs: Long? = null,
        preferenceMode: String? = null,
        totalRequestCount: Int = 1,
        modeRequestCount: Int = 1,
    ): QishuiMobileFeedResult {
        val clampedCount = count.coerceIn(1, MAX_FEED_COUNT)
        val body = buildFeedSongTabBody(
            count = clampedCount,
            sceneModeId = sceneModeId,
            sceneSelectedAtMs = sceneSelectedAtMs,
            preferenceMode = preferenceMode,
            totalRequestCount = totalRequestCount,
            modeRequestCount = modeRequestCount,
        )
        var mergedCookie = cookie
        val androidProfiles = listOf(
            QishuiMobileClient.ClientProfile.ANDROID,
            QishuiMobileClient.ClientProfile.ANDROID_WEB,
        )
        for (profile in androidProfiles) {
            val response = try {
                client.postJson("/luna/feed/song-tab", body, mergedCookie, profile = profile)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                if (failure.kind == ErrorKind.Forbidden) continue
                break
            }
            mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, response.setCookies)
            val parsed = parseFeedResponse(response.root, clockMs()).copy(updatedCookie = mergedCookie)
            if (parsed.serverRecognizedAccount) {
                cacheAll(parsed.mediaByTrackId, sessionRevision)
            }
            return parsed
        }
        val pcResponse = client.postJson(
            "/luna/pc/feed/song-tab",
            body,
            mergedCookie,
            profile = QishuiMobileClient.ClientProfile.PC,
        )
        mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, pcResponse.setCookies)
        val pcParsed = parseFeedResponse(pcResponse.root, clockMs()).copy(updatedCookie = mergedCookie)
        if (pcParsed.serverRecognizedAccount) {
            cacheAll(pcParsed.mediaByTrackId, sessionRevision)
        }
        return pcParsed
    }

    /**
     * Fetches fresh `player_info` for an arbitrary [trackId] via `POST /luna/check-update`.
     *
     * Omitting `check_context` instructs the server to return the current track entity with
     * playback streams matching the authenticated Cookie session, enabling VIP/high-res playback
     * for tracks discovered outside `/luna/pc/feed/song-tab` (search, playlists, likes, recent
     * plays, artist pages, and shared links).
     */
    suspend fun fetchTrackMedia(
        cookie: String,
        sessionRevision: Long,
        trackId: String,
    ): QishuiMobileTrackMediaResult {
        val body = buildCheckUpdateBody(listOf(trackId))
        val response = client.postJson("/luna/check-update", body, cookie)
        val mergedCookie = QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
        val parsed = parseCheckUpdateResponse(response.root, trackId, clockMs())
        if (parsed.serverRecognizedAccount && parsed.media != null) {
            cacheAll(mapOf(parsed.media.trackId to parsed.media), sessionRevision)
        }
        return parsed.copy(updatedCookie = mergedCookie)
    }

    /**
     * Fetches liked songs with full mobile `player_info` via `POST /luna/feed/playlist-media`
     * under `aid=8478` (which honors both paid VIP and free-VIP / `incentive` listening).
     */
    suspend fun fetchLikedFeed(
        cookie: String,
        sessionRevision: Long,
        count: Int = MAX_FEED_COUNT,
    ): QishuiMobileFeedResult {
        val (page, _) = fetchLikedFeedPageWithFallback(
            cookie = cookie,
            count = count.coerceIn(1, MAX_FEED_COUNT),
            playedTrackIds = emptyList(),
            serverSessionId = "",
            feedSessionId = null,
            preferredProfile = QishuiMobileClient.ClientProfile.ANDROID,
        )
        if (page.feed.serverRecognizedAccount) {
            cacheAll(page.feed.mediaByTrackId, sessionRevision)
        }
        return page.feed
    }

    /**
     * Paginates `POST /luna/feed/playlist-media` (`type = "liked"`, `full_media = true`) under
     * `aid=8478` to resolve full VIP streams for [targetTrackId] when PC (`aid=386088`)
     * `/luna/check-update` only returns a preview (e.g. accounts with active free-VIP listening).
     *
     * Every recognized track returned along the way is cached so subsequent liked tracks play
     * without extra network calls. Stops early once [targetTrackId] is resolved, when page 1
     * proves VIP tracks are still preview-only, or when pagination stops advancing.
     */
    suspend fun fetchLikedTrackMedia(
        cookie: String,
        sessionRevision: Long,
        targetTrackId: String,
        maxPages: Int = MAX_LIKED_FEED_PAGES,
    ): QishuiMobileTrackMediaResult {
        var mergedCookie = cookie
        var activeProfile = QishuiMobileClient.ClientProfile.ANDROID
        var serverSessionId = ""
        var feedSessionId: JsonPrimitive? = null
        val seenTrackIds = linkedSetOf<String>()
        var matchedMedia: QishuiMobileTrackMedia? = null
        val pageLimit = maxPages.coerceIn(1, MAX_LIKED_FEED_PAGES)

        for (pageIndex in 0 until pageLimit) {
            val (page, usedProfile) = fetchLikedFeedPageWithFallback(
                cookie = mergedCookie,
                count = MAX_FEED_COUNT,
                playedTrackIds = seenTrackIds,
                serverSessionId = serverSessionId,
                feedSessionId = feedSessionId,
                preferredProfile = activeProfile,
            )
            activeProfile = usedProfile
            mergedCookie = page.feed.updatedCookie.ifBlank { mergedCookie }
            if (!page.feed.serverRecognizedAccount) {
                return QishuiMobileTrackMediaResult(
                    media = matchedMedia,
                    serverRecognizedAccount = false,
                    updatedCookie = mergedCookie,
                )
            }
            cacheAll(page.feed.mediaByTrackId, sessionRevision)
            page.feed.mediaByTrackId[targetTrackId]?.let { candidate ->
                matchedMedia = candidate
                if (!candidate.preview) {
                    return QishuiMobileTrackMediaResult(
                        media = candidate,
                        serverRecognizedAccount = true,
                        updatedCookie = mergedCookie,
                    )
                }
            }
            if (pageIndex == 0 && page.hasPreviewOnlyVipTrack && !page.hasFullVipTrack) {
                break
            }
            var added = 0
            page.feed.songs.forEach { song ->
                val tid = song.qishui?.id.orEmpty()
                if (tid.isNotBlank() && seenTrackIds.add(tid)) added++
            }
            page.feed.mediaByTrackId.keys.forEach { tid ->
                if (seenTrackIds.add(tid)) added++
            }
            if (page.serverSessionId.isNotBlank()) serverSessionId = page.serverSessionId
            if (page.feedSessionId != null) feedSessionId = page.feedSessionId
            if (!page.hasMore || added == 0) break
        }
        return QishuiMobileTrackMediaResult(
            media = matchedMedia,
            serverRecognizedAccount = true,
            updatedCookie = mergedCookie,
        )
    }

    private suspend fun fetchLikedFeedPageWithFallback(
        cookie: String,
        count: Int,
        playedTrackIds: Collection<String>,
        serverSessionId: String,
        feedSessionId: JsonPrimitive?,
        preferredProfile: QishuiMobileClient.ClientProfile,
    ): Pair<LikedFeedPage, QishuiMobileClient.ClientProfile> {
        val body = buildLikedFeedBody(
            count = count,
            playedTrackIds = playedTrackIds,
            serverSessionId = serverSessionId,
            feedSessionId = feedSessionId,
        )
        val profiles = if (preferredProfile == QishuiMobileClient.ClientProfile.ANDROID) {
            listOf(QishuiMobileClient.ClientProfile.ANDROID, QishuiMobileClient.ClientProfile.ANDROID_WEB)
        } else {
            listOf(preferredProfile)
        }
        var mergedCookie = cookie
        var lastError: ApiException? = null
        for (profile in profiles) {
            val response = try {
                client.postJson("/luna/feed/playlist-media", body, mergedCookie, profile = profile)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                lastError = failure
                if (failure.kind == ErrorKind.Forbidden) continue
                throw failure
            }
            mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, response.setCookies)
            return parseLikedFeedPage(response.root, clockMs(), mergedCookie) to profile
        }
        throw lastError ?: ApiException(ErrorKind.Server, userMessage = "汽水手机版喜欢列表暂不可用")
    }

    /**
     * Fetches the user's created playlists (`GET /luna/pc/me/playlist`, including the `type=1`
     * "Liked" playlist) and collected playlists (`GET /luna/me/collection/mixed?item_types=playlist`).
     */
    suspend fun fetchMyPlaylists(
        cookie: String,
        currentUserId: String = "",
    ): QishuiMobilePlaylistsResult {
        var mergedCookie = cookie
        val entries = mutableListOf<QishuiCatalogEntry>()

        // 1. Created playlists (includes "我喜欢的音乐" with type=1)
        var cursor = ""
        val seenCreated = mutableSetOf<String>()
        for (page in 0 until MAX_CURSOR_PAGES) {
            if (!seenCreated.add(cursor)) break
            val response = client.get(
                path = "/luna/pc/me/playlist",
                cookie = mergedCookie,
                extraQuery = linkedMapOf("cursor" to cursor, "count" to LIBRARY_PAGE_SIZE.toString()),
            )
            mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, response.setCookies)
            val rows = (response.root["playlists"] as? JsonArray)
                ?: (response.root["playlist_list"] as? JsonArray)
                ?: JsonArray(emptyList())
            rows.forEach { raw ->
                parseMobilePlaylistEntry(raw, fallbackOwnerId = currentUserId, isOwned = true)?.let(entries::add)
            }
            val next = response.root.text("next_cursor").trim()
            val hasMore = response.root.bool("has_more") == true
            if (!hasMore || next.isBlank() || next in seenCreated || rows.isEmpty()) break
            cursor = next
        }

        // 2. Collected playlists (optional: empty list returns status_info without mixed_collections)
        var collectedCursor = ""
        val seenCollected = mutableSetOf<String>()
        for (page in 0 until MAX_CURSOR_PAGES) {
            if (!seenCollected.add(collectedCursor)) break
            val response = try {
                client.get(
                    path = "/luna/me/collection/mixed",
                    cookie = mergedCookie,
                    extraQuery = linkedMapOf(
                        "cursor" to collectedCursor,
                        "count" to LIBRARY_PAGE_SIZE.toString(),
                        "item_types" to "playlist",
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                if (failure.kind == ErrorKind.Unauthorized) throw failure
                break
            }
            mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, response.setCookies)
            val rows = (response.root["mixed_collections"] as? JsonArray) ?: break
            rows.forEach { raw ->
                parseMobilePlaylistEntry(raw, fallbackOwnerId = "", isOwned = false)?.let(entries::add)
            }
            val next = response.root.text("next_cursor").trim()
            val hasMore = response.root.bool("has_more") == true
            if (!hasMore || next.isBlank() || next in seenCollected || rows.isEmpty()) break
            collectedCursor = next
        }

        return QishuiMobilePlaylistsResult(
            entries = entries.associateBy(QishuiCatalogEntry::id).values.toList(),
            updatedCookie = mergedCookie,
        )
    }

    /**
     * Fetches paginated tracks of any playlist (including the `type=1` Liked playlist and private
     * playlists) via `GET /luna/pc/playlist/detail`, caching any embedded `player_info` for high-res playback.
     */
    suspend fun fetchPlaylistDetail(
        cookie: String,
        sessionRevision: Long,
        playlistId: String,
        offset: Int = 0,
        limit: Int = LIBRARY_PAGE_SIZE,
        fallbackOwnerId: String = "",
    ): QishuiMobilePlaylistPageResult {
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, LIBRARY_PAGE_SIZE)
        var mergedCookie = cookie
        val snapshot = acquirePlaylistCursor(playlistId, sessionRevision, safeOffset)
        val mark = snapshot.mark
        var lineage = snapshot.lineage
        var cursor = lineage.cursor
        val seenCursors = mutableSetOf<String>()
        // Seed only ancestors of the resumed cursor so the current cursor can be requested once
        // while still rejecting any next_cursor that loops back into prior pages.
        var ancestor = lineage.previous
        while (ancestor != null) {
            seenCursors += ancestor.cursor
            ancestor = ancestor.previous
        }
        val seenTrackIds = mutableSetOf<String>()
        val songs = mutableListOf<Song>()
        var detail: QishuiCatalogEntry? = snapshot.detail
        var consumed = snapshot.consumed
        var hasMore = false

        for (page in 0 until MAX_CURSOR_PAGES) {
            if (songs.size >= safeLimit) break
            if (!seenCursors.add(cursor)) break
            val response = try {
                client.get(
                    path = "/luna/pc/playlist/detail",
                    cookie = mergedCookie,
                    extraQuery = linkedMapOf(
                        "playlist_id" to playlistId,
                        "cursor" to cursor,
                        "count" to LIBRARY_PAGE_SIZE.toString(),
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                if (failure.kind == ErrorKind.Unauthorized || page > 0) throw failure
                // Web query fallback when PC default returns empty/rejected
                client.get(
                    path = "/luna/pc/playlist/detail",
                    cookie = mergedCookie,
                    extraQuery = linkedMapOf(
                        "playlist_id" to playlistId,
                        "cursor" to cursor.ifBlank { "0" },
                        "cnt" to LIBRARY_PAGE_SIZE.toString(),
                        "device_platform" to "web",
                        "channel" to "pc_web",
                    ),
                )
            }
            mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, response.setCookies)
            if (cursor.isEmpty() || detail == null) {
                parseMobilePlaylistEntry(
                    raw = response.root["playlist"],
                    fallbackOwnerId = fallbackOwnerId,
                    isOwned = false,
                )?.let { parsedDetail ->
                    detail = parsedDetail
                    if (cursor.isEmpty()) {
                        recordPlaylistDetail(playlistId, sessionRevision, mark, parsedDetail)
                    }
                }
            }
            val batch = (response.root["media_resources"] as? JsonArray)
                ?: (response.root["media_entities"] as? JsonArray)
                ?: (response.root["media_list"] as? JsonArray)
                ?: JsonArray(emptyList())
            val mediaByTrackId = linkedMapOf<String, QishuiMobileTrackMedia>()
            val parsedBatch = mutableListOf<Song>()
            val nowMs = clockMs()
            for (rawRow in batch) {
                val row = obj(rawRow)
                val rowType = row.text("type")
                if (rowType.isNotBlank() && rowType != "track") continue
                val track = extractMobileTrack(row) ?: continue
                val song = parseMobileTrackSong(track) ?: continue
                val tid = song.qishui?.id.orEmpty()
                if (tid.isNotBlank() && seenTrackIds.add(tid)) {
                    parsedBatch += song
                    parseTrackMedia(track, nowMs)?.let { mediaByTrackId[it.trackId] = it }
                }
            }
            if (mediaByTrackId.isNotEmpty()) cacheAll(mediaByTrackId, sessionRevision)
            val start = (safeOffset - consumed).coerceIn(0, parsedBatch.size)
            val takeCount = (safeLimit - songs.size).coerceAtLeast(0)
            val slice = parsedBatch.drop(start).take(takeCount)
            songs += slice
            val end = start + slice.size
            val upstreamMore = response.root.bool("has_more") == true
            val next = response.root.text("next_cursor").trim()
            val fullPageConsumed = consumed + parsedBatch.size
            val hasNextCursor = upstreamMore && next.isNotBlank() && next !in seenCursors && batch.isNotEmpty()
            if (hasNextCursor) {
                val nextLineage = MobileCursorLineage(next, lineage)
                if (parsedBatch.isNotEmpty()) {
                    recordPlaylistCursorPosition(playlistId, sessionRevision, mark, fullPageConsumed, nextLineage)
                }
                lineage = nextLineage
            }
            if (end < parsedBatch.size) {
                consumed += end
                hasMore = true
                break
            }
            consumed = fullPageConsumed
            hasMore = consumed > safeOffset + songs.size || hasNextCursor
            if (!hasNextCursor || songs.size >= safeLimit) break
            cursor = next
        }

        val resolvedDetail = detail?.let { entry ->
            if (entry.ownerId.isBlank() && fallbackOwnerId.isNotBlank()) {
                entry.copy(ownerId = fallbackOwnerId)
            } else {
                entry
            }
        }
        return QishuiMobilePlaylistPageResult(
            playlist = resolvedDetail,
            songs = songs.distinctBy(Song::id),
            total = consumed,
            hasMore = hasMore && consumed > safeOffset,
            updatedCookie = mergedCookie,
        )
    }

    /** Fetches recently played tracks via `GET /luna/pc/me/recently-played-media`. */
    suspend fun fetchRecentPlayed(
        cookie: String,
        sessionRevision: Long,
        offset: Int = 0,
        limit: Int = 30,
    ): QishuiMobileSongPageResult {
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, LIBRARY_PAGE_SIZE)
        var mergedCookie = cookie
        var cursor = ""
        val seenCursors = mutableSetOf<String>()
        val seenTrackIds = mutableSetOf<String>()
        val songs = mutableListOf<Song>()
        var consumed = 0
        var hasMore = false

        for (page in 0 until MAX_CURSOR_PAGES) {
            if (songs.size >= safeLimit) break
            if (!seenCursors.add(cursor)) break
            val response = client.get(
                path = "/luna/pc/me/recently-played-media",
                cookie = mergedCookie,
                extraQuery = linkedMapOf(
                    "cursor" to cursor,
                    "count" to LIBRARY_PAGE_SIZE.toString(),
                    "media_type" to "track",
                    "scene" to "me_tab",
                ),
            )
            mergedCookie = QishuiMobileSession.mergeSetCookies(mergedCookie, response.setCookies)
            val tabGroups = response.root["tab_media_resources"] as? JsonArray
            val tabFirst = tabGroups?.firstOrNull()?.let(::obj)
            val rows = (response.root["media"] as? JsonArray)
                ?: (response.root["media_resources"] as? JsonArray)
                ?: (tabFirst?.get("media_resources") as? JsonArray)
                ?: JsonArray(emptyList())
            val mediaByTrackId = linkedMapOf<String, QishuiMobileTrackMedia>()
            val nowMs = clockMs()
            for (rawRow in rows) {
                val row = obj(rawRow)
                val rowType = row.text("type")
                if (rowType.isNotBlank() && rowType != "track") continue
                val track = extractMobileTrack(row) ?: continue
                val song = parseMobileTrackSong(track) ?: continue
                val tid = song.qishui?.id.orEmpty()
                if (tid.isNotBlank() && seenTrackIds.add(tid)) {
                    parseTrackMedia(track, nowMs)?.let { mediaByTrackId[it.trackId] = it }
                    if (consumed++ >= safeOffset && songs.size < safeLimit) songs += song
                }
            }
            if (mediaByTrackId.isNotEmpty()) cacheAll(mediaByTrackId, sessionRevision)
            val upstreamMore = (response.root.bool("has_more") ?: response.root.bool("hasMore") ?: tabFirst?.bool("has_more")) == true
            val next = response.root.text("next_cursor", "nextCursor")
                .ifBlank { tabFirst?.text("next_cursor").orEmpty() }
                .trim()
            hasMore = consumed > safeOffset + songs.size || (upstreamMore && next.isNotBlank() && next !in seenCursors)
            if (!upstreamMore || songs.size >= safeLimit || next.isBlank() || next in seenCursors || rows.isEmpty()) break
            cursor = next
        }

        val unique = songs.distinctBy(Song::id)
        return QishuiMobileSongPageResult(
            songs = unique,
            total = unique.size,
            hasMore = hasMore && unique.isNotEmpty(),
            updatedCookie = mergedCookie,
        )
    }

    /** Fetches paginated song comments via `GET /luna/comments`. */
    suspend fun fetchComments(
        cookie: String,
        trackId: String,
        sort: String,
        cursor: String = "",
        limit: Int = 20,
    ): QishuiMobileCommentsResult {
        val response = client.get(
            path = "/luna/comments",
            cookie = cookie,
            extraQuery = linkedMapOf(
                "group_id" to trackId,
                "cursor" to cursor,
                "count" to limit.coerceIn(1, 50).toString(),
                "group_type" to "0",
                "image_strategy" to "1",
                "sort_type" to if (sort == "latest") "time" else "smart_hot",
                "ab_param" to "",
            ),
        )
        val mergedCookie = QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
        return QishuiMobileCommentsResult(
            page = QishuiParsing.commentsPage(response.root, cursor),
            updatedCookie = mergedCookie,
        )
    }

    /** Fetches paginated comment replies via `GET /luna/comments/{commentId}/replies`. */
    suspend fun fetchCommentReplies(
        cookie: String,
        trackId: String,
        commentId: String,
        cursor: String = "",
        limit: Int = 20,
    ): QishuiMobileCommentsResult {
        val response = client.get(
            path = "/luna/comments/$commentId/replies",
            cookie = cookie,
            extraQuery = linkedMapOf(
                "cursor" to cursor,
                "count" to limit.coerceIn(1, 50).toString(),
                "image_strategy" to "1",
                "ab_param" to "",
                "group_id" to trackId,
                "group_type" to "0",
            ),
        )
        val mergedCookie = QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
        return QishuiMobileCommentsResult(
            page = QishuiParsing.commentsPage(response.root, cursor),
            updatedCookie = mergedCookie,
        )
    }

    /** Attempts to like/unlike a track via `/luna/pc/me/collection/media[/delete]`. */
    suspend fun setTrackLiked(cookie: String, trackId: String, liked: Boolean): String {
        val path = if (liked) "/luna/pc/me/collection/media" else "/luna/pc/me/collection/media/delete"
        val body = buildJsonObject {
            put("media", JsonArray(listOf(buildJsonObject {
                put("id", trackId)
                put("type", "track")
            })))
            if (liked) put("scene", "")
        }
        val response = client.postJson(path, body, cookie)
        return QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
    }

    /** Attempts to append/delete tracks on an owned playlist via `/luna/pc/me/playlist/media/{append|delete}`. */
    suspend fun editPlaylistMedia(
        cookie: String,
        operation: String,
        playlistId: String,
        trackIds: List<String>,
    ): String {
        val path = when (operation) {
            "append" -> "/luna/pc/me/playlist/media/append"
            "delete" -> "/luna/pc/me/playlist/media/delete"
            else -> throw ApiException(ErrorKind.Parse, userMessage = "不支持的歌单操作")
        }
        val body = buildJsonObject {
            put("playlist_id", playlistId)
            put("media", JsonArray(trackIds.map { id ->
                buildJsonObject {
                    put("id", id)
                    put("type", "track")
                }
            }))
        }
        val response = client.postJson(path, body, cookie)
        return QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
    }

    /** Attempts to dislike/undislike a track via `/luna/dislike`. */
    suspend fun dislikeTrack(cookie: String, trackId: String, disliked: Boolean): String {
        val body = buildJsonObject {
            put("item_id", trackId)
            put("author_ids", JsonArray(emptyList()))
            put("dislike_item_type", "track")
            put("action_type", if (disliked) 0 else 1)
        }
        val response = client.postJson("/luna/dislike", body, cookie)
        return QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
    }

    /** Resolves a cached mobile playback [AudioSource] for [song] and registers its CENC key. */
    fun resolveCachedAudioSource(
        song: Song,
        quality: AudioQuality,
        expectedRevision: Long,
        cencKeys: QishuiCencKeyRegistry,
        validateMediaUrl: (String) -> String?,
        preferBackup: Boolean = false,
    ): AudioSource? {
        val trackId = song.qishui?.id.orEmpty()
        if (trackId.isBlank()) return null
        val media = cachedMedia(trackId, expectedRevision) ?: return null
        return resolveAudioSource(
            song = song,
            media = media,
            quality = quality,
            cencKeys = cencKeys,
            validateMediaUrl = validateMediaUrl,
            preferBackup = preferBackup,
        )
    }

    /** Resolves a playback [AudioSource] from parsed mobile [media] and registers its CENC key. */
    fun resolveAudioSource(
        song: Song,
        media: QishuiMobileTrackMedia,
        quality: AudioQuality,
        cencKeys: QishuiCencKeyRegistry,
        validateMediaUrl: (String) -> String?,
        preferBackup: Boolean = false,
    ): AudioSource? {
        val now = clockMs()
        val remainingMs = media.expireAtMs - now
        if (remainingMs <= 0L) return null

        val usable = media.candidates.mapNotNull { candidate ->
            val primary = if (preferBackup) candidate.backupUrl else candidate.url
            val secondary = if (preferBackup) candidate.url else candidate.backupUrl
            val trustedUrl = primary.takeIf(String::isNotBlank)?.let(validateMediaUrl)
                ?: secondary.takeIf(String::isNotBlank)?.let(validateMediaUrl)
                ?: return@mapNotNull null
            if (candidate.encrypted && candidate.spadeKey == null) return@mapNotNull null
            candidate.copy(url = trustedUrl)
        }
        if (usable.isEmpty()) return null

        val requestedRank = if (quality == AudioQuality.AUTO) {
            audioRank(AudioQuality.HIRES.value)
        } else {
            audioRank(quality.value)
        }
        fun preference(level: String): Int {
            val rank = audioRank(level)
            return if (rank <= requestedRank) rank else -rank
        }
        val requestedAvailable = usable.any { audioRank(it.normalizedQuality) == requestedRank }
        val selected = if (requestedAvailable) {
            usable.filter { audioRank(it.normalizedQuality) == requestedRank }
                .maxWith(compareBy<QishuiMobileStreamCandidate> { it.bitrate }.thenBy { if (it.spadeKey == null) 1 else 0 })
        } else {
            usable.maxWith(
                compareBy<QishuiMobileStreamCandidate> { preference(it.normalizedQuality) }
                    .thenBy(QishuiMobileStreamCandidate::bitrate)
                    .thenBy { if (it.spadeKey == null) 1 else 0 },
            )
        }

        selected.spadeKey?.let { cencKeys.register(selected.url, it) }
        val playbackDurationMs = media.durationMs.takeIf { it > 0L }
            ?: if (media.preview) 0L else song.durationMs
        return AudioSource(
            url = selected.url,
            level = selected.normalizedQuality,
            sampleRate = selected.sampleRate,
            channelCount = 0,
            format = selected.codec,
            validForSeconds = (remainingMs / 1000L).coerceAtLeast(1L),
            source = if (media.preview) SOURCE_MOBILE_PREVIEW else SOURCE_MOBILE,
            requestedLevel = quality.value,
            bitrate = selected.bitrate,
            size = selected.size,
            durationMs = playbackDurationMs,
            expectedDurationMs = playbackDurationMs,
            preview = media.preview,
            clipStartMs = media.previewClipStartMs.takeIf { media.preview } ?: 0L,
        )
    }

    fun cachedMedia(trackId: String, expectedRevision: Long): QishuiMobileTrackMedia? = synchronized(cacheLock) {
        val entry = mediaCache[trackId] ?: return@synchronized null
        if (entry.sessionRevision != expectedRevision || entry.media.expireAtMs <= clockMs()) {
            mediaCache.remove(trackId)
            null
        } else {
            entry.media
        }
    }

    internal fun cacheAll(entries: Map<String, QishuiMobileTrackMedia>, sessionRevision: Long) {
        if (entries.isEmpty()) return
        val now = clockMs()
        synchronized(cacheLock) {
            entries.forEach { (id, media) ->
                val existing = mediaCache[id]
                val keepExistingFull = media.preview &&
                    existing != null &&
                    existing.sessionRevision == sessionRevision &&
                    existing.media.expireAtMs > now &&
                    !existing.media.preview
                if (!keepExistingFull) {
                    mediaCache[id] = CachedMedia(media, sessionRevision)
                }
            }
        }
    }

    fun clearCache() = synchronized(cacheLock) {
        mediaCache.clear()
        playlistCursors.clear()
    }

    fun invalidatePlaylistCursor(playlistId: String, expectedRevision: Long? = null) = synchronized(cacheLock) {
        val current = playlistCursors[playlistId] ?: return@synchronized
        if (expectedRevision == null || current.sessionRevision == expectedRevision) {
            playlistCursors.remove(playlistId)
        }
    }

    fun clearPlaylistCursors(expectedRevision: Long? = null) = synchronized(cacheLock) {
        if (expectedRevision == null) {
            playlistCursors.clear()
        } else {
            playlistCursors.entries.removeAll { it.value.sessionRevision == expectedRevision }
        }
    }

    private fun acquirePlaylistCursor(
        playlistId: String,
        sessionRevision: Long,
        safeOffset: Int,
    ): PlaylistCursorSnapshot = synchronized(cacheLock) {
        val now = clockMs()
        val existing = playlistCursors[playlistId]
        val entry = if (
            existing == null ||
            existing.sessionRevision != sessionRevision ||
            now - existing.touchedAtMs > PLAYLIST_CURSOR_TTL_MS ||
            safeOffset == 0
        ) {
            MobilePlaylistCursor(sessionRevision = sessionRevision, touchedAtMs = now).also { fresh ->
                playlistCursors.remove(playlistId)
                playlistCursors[playlistId] = fresh
                while (playlistCursors.size > MAX_PLAYLIST_CURSORS) {
                    playlistCursors.remove(playlistCursors.keys.first())
                }
            }
        } else {
            existing.copy(touchedAtMs = now).also { refreshed ->
                playlistCursors.remove(playlistId)
                playlistCursors[playlistId] = refreshed
            }
        }
        val best = entry.positions.entries
            .filter { it.key in 1..safeOffset }
            .maxByOrNull { it.key }
        PlaylistCursorSnapshot(
            mark = entry,
            lineage = best?.value ?: MobileCursorLineage(""),
            consumed = best?.key ?: 0,
            detail = entry.detail,
        )
    }

    private fun recordPlaylistCursorPosition(
        playlistId: String,
        sessionRevision: Long,
        mark: MobilePlaylistCursor,
        position: Int,
        lineage: MobileCursorLineage,
    ) = synchronized(cacheLock) {
        val current = playlistCursors[playlistId] ?: return@synchronized
        if (current.sessionRevision == sessionRevision && current.positions === mark.positions) {
            current.positions[position] = lineage
        }
    }

    private fun recordPlaylistDetail(
        playlistId: String,
        sessionRevision: Long,
        mark: MobilePlaylistCursor,
        detail: QishuiCatalogEntry,
    ) = synchronized(cacheLock) {
        val current = playlistCursors[playlistId] ?: return@synchronized
        if (current.sessionRevision == sessionRevision && current.positions === mark.positions) {
            current.detail = detail
        }
    }

    private suspend fun fetchCommerceBenefits(cookie: String): CommerceBenefits = try {
        val body = buildJsonObject {
            put(
                "includes",
                JsonArray(
                    listOf(
                        JsonPrimitive("membership"),
                        JsonPrimitive("benefit_base"),
                        JsonPrimitive("incentive"),
                        JsonPrimitive("activity_free_vip"),
                    ),
                ),
            )
        }
        val response = client.postJson("/luna/commerce/v2/commerce_info", body, cookie)
        val updatedCookie = QishuiMobileSession.mergeSetCookies(cookie, response.setCookies)
        val nowMs = clockMs()
        val benefitBase = obj(response.root["benefit_base"])
        val quality = obj(benefitBase["quality"])
        val maxLevel = quality.int("max_level") ?: 0
        val maxQuality = QishuiMobileSession.qualityLabelFromBenefitLevel(maxLevel)
        val membership = parseCommerceMembership(response.root, nowMs)
        CommerceBenefits(
            membership = membership,
            maxQuality = maxQuality,
            updatedCookie = updatedCookie,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        CommerceBenefits()
    }

    internal fun parseCommerceMembership(root: JsonObject, nowMs: Long): QishuiMembership {
        var resolved = QishuiMembership.NONE
        val membershipObj = obj(root["membership"])
        if (membershipObj.isNotEmpty()) {
            val fromMembership = QishuiMembership.fromSignals(
                membershipObj.text("membership_type"),
                membershipObj.bool("is_membership"),
            ) ?: QishuiMembership.NONE
            resolved = maxMembership(resolved, fromMembership)
        }
        val playTrack = obj(obj(root["benefit_base"])["play_track"])
        val playTrackExpireMs = canonicalEpochMs(playTrack.long("expire_time"))
        if (playTrackExpireMs > nowMs) {
            resolved = maxMembership(resolved, QishuiMembership.MEMBER)
        }
        val incentive = obj(root["incentive"])
        if (incentive.bool("available") == true) {
            val expireMs = canonicalEpochMs(incentive.long("expire_time"))
            if (expireMs == 0L || expireMs > nowMs) {
                resolved = maxMembership(resolved, QishuiMembership.MEMBER)
            }
        }
        val activityFreeVip = obj(root["activity_free_vip"])
        if (activityFreeVip.bool("available") == true || activityFreeVip.bool("is_free_vip") == true) {
            val expireMs = canonicalEpochMs(activityFreeVip.long("expire_time"))
            if (expireMs == 0L || expireMs > nowMs) {
                resolved = maxMembership(resolved, QishuiMembership.MEMBER)
            }
        }
        return resolved
    }

    private fun parseLikedFeedPage(root: JsonObject, nowMs: Long, updatedCookie: String): LikedFeedPage {
        val parsed = parseFeedResponse(root, nowMs).copy(updatedCookie = updatedCookie)
        val rows = (root["items"] as? JsonArray) ?: (root["media_resources"] as? JsonArray) ?: JsonArray(emptyList())
        var hasFullVip = false
        var hasPreviewOnlyVip = false
        for (rawRow in rows) {
            val row = obj(rawRow)
            val rowType = row.text("type")
            if (rowType.isNotBlank() && rowType != "track") continue
            val track = extractMobileTrack(row) ?: continue
            val onlyVip = obj(track["label_info"]).bool("only_vip_playable") == true
            if (!onlyVip) continue
            val media = parsed.mediaByTrackId[track.text("id")] ?: continue
            if (media.preview) hasPreviewOnlyVip = true else hasFullVip = true
        }
        val feedSessionId = root["feed_session_id"] as? JsonPrimitive
        return LikedFeedPage(
            feed = parsed,
            hasMore = root.bool("has_more") == true,
            serverSessionId = root.text("server_session_id").trim(),
            feedSessionId = feedSessionId?.takeUnless { it.contentOrNull.isNullOrBlank() },
            hasFullVipTrack = hasFullVip,
            hasPreviewOnlyVipTrack = hasPreviewOnlyVip,
        )
    }

    /** Parses `items[]` (from `/luna/feed/song-tab`) or `media_resources[]` (from `/luna/feed/playlist-media`). */
    internal fun parseFeedResponse(root: JsonObject, nowMs: Long): QishuiMobileFeedResult {
        val rows = (root["items"] as? JsonArray)
            ?: (root["media_resources"] as? JsonArray)
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水手机版推荐响应缺少曲目列表")
        val songs = mutableListOf<Song>()
        val mediaByTrackId = linkedMapOf<String, QishuiMobileTrackMedia>()
        var checkContextSeen = 0
        var recognizedCount = 0

        for (rawRow in rows) {
            val row = obj(rawRow)
            val rowType = row.text("type")
            if (rowType.isNotBlank() && rowType != "track") continue
            val track = extractMobileTrack(row) ?: continue
            val song = parseMobileTrackSong(track) ?: continue
            songs += song

            val checkContext = parseCheckContext(track.text("check_context"))
            checkContextRecognized(checkContext)?.let { isRecognized ->
                checkContextSeen++
                if (isRecognized) recognizedCount++
            }
            val trackMedia = parseTrackMedia(track, nowMs, checkContext)
            if (trackMedia != null) {
                mediaByTrackId[trackMedia.trackId] = trackMedia
            }
        }
        val recognized = checkContextSeen == 0 || recognizedCount > 0
        return QishuiMobileFeedResult(
            songs = songs.distinctBy(Song::id),
            mediaByTrackId = mediaByTrackId,
            serverRecognizedAccount = recognized,
            updatedCookie = "",
        )
    }

    /** Parses `media_result[]` returned by `POST /luna/check-update`. */
    internal fun parseCheckUpdateResponse(
        root: JsonObject,
        requestedTrackId: String,
        nowMs: Long,
    ): QishuiMobileTrackMediaResult {
        val rows = root["media_result"] as? JsonArray
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水手机版曲目校验响应缺少结果列表")
        var checkContextSeen = 0
        var recognizedCount = 0
        var matchedMedia: QishuiMobileTrackMedia? = null

        for (rawRow in rows) {
            val row = obj(rawRow)
            val rowType = row.text("type")
            if (rowType.isNotBlank() && rowType != "track") continue
            val track = extractMobileTrack(row) ?: continue
            val trackId = track.text("id").ifBlank { row.text("id") }
            val checkContext = parseCheckContext(track.text("check_context"))
            checkContextRecognized(checkContext)?.let { isRecognized ->
                checkContextSeen++
                if (isRecognized) recognizedCount++
            }
            if (trackId == requestedTrackId) {
                matchedMedia = parseTrackMedia(track, nowMs, checkContext)
            }
        }
        val recognized = checkContextSeen == 0 || recognizedCount > 0
        return QishuiMobileTrackMediaResult(
            media = matchedMedia,
            serverRecognizedAccount = recognized,
            updatedCookie = "",
        )
    }

    private fun checkContextRecognized(checkContext: JsonObject): Boolean? {
        if (checkContext.isEmpty()) return null
        val hasIdentityOrMeta = checkContext.containsKey("user_id") ||
            checkContext.containsKey("vip") ||
            checkContext.containsKey("req_time") ||
            checkContext.containsKey("version")
        if (!hasIdentityOrMeta) return null
        val uid = checkContext.text("user_id")
        return uid.isNotBlank() && uid != "0"
    }

    internal fun parseTrackMedia(
        track: JsonObject,
        nowMs: Long,
        checkContext: JsonObject = parseCheckContext(track.text("check_context")),
    ): QishuiMobileTrackMedia? {
        val trackId = track.text("id")
        if (!QishuiProtocol.MEDIA_ID.matches(trackId)) return null
        val playerInfo = obj(track["player_info"])
        if (playerInfo.isEmpty()) return null
        val videoModel = parseVideoModel(playerInfo["video_model"]) ?: return null
        val videoList = videoModel["video_list"] as? JsonArray ?: return null
        val expireAtMs = canonicalExpiryMs(playerInfo.long("expire_at") ?: videoModel.long("url_expire"), nowMs)
        val candidates = mutableListOf<QishuiMobileStreamCandidate>()

        for (rawEntry in videoList) {
            val item = rawEntry as? JsonObject ?: continue
            val mainUrl = item.text("main_url")
            val backupUrl = item.text("backup_url")
            if (mainUrl.isBlank() && backupUrl.isBlank()) continue
            val encryptInfo = obj(item["encrypt_info"])
            val encrypted = encryptInfo["encrypt"].isTruthy() || encryptInfo["spade_a"].isTruthy()
            val method = encryptInfo.text("encryption_method").lowercase(Locale.ROOT)
            val spadeKey = if (encrypted) {
                if (method.isNotBlank() && method != "cenc-aes-ctr") continue
                QishuiCencCrypto.decodeSpadeKey(encryptInfo.text("spade_a")) ?: continue
            } else {
                null
            }
            val meta = obj(item["video_meta"])
            val rawQuality = meta.text("quality").ifBlank { item.text("quality") }
            val normalizedQuality = normalizeMobileQuality(rawQuality)
            candidates += QishuiMobileStreamCandidate(
                url = mainUrl,
                backupUrl = backupUrl,
                rawQuality = rawQuality,
                normalizedQuality = normalizedQuality,
                bitrate = meta.long("bitrate") ?: 0L,
                codec = meta.text("codec_type").ifBlank { meta.text("vtype") },
                sampleRate = meta.int("audio_sample_rate") ?: meta.text("audio_sample_rate").toIntOrNull() ?: 0,
                size = meta.long("size") ?: 0L,
                encrypted = encrypted,
                encryptionMethod = method,
                spadeKey = spadeKey,
            )
        }
        if (candidates.isEmpty()) return null
        val trackVid = track.text("vid")
        val previewObj = obj(track["preview"])
        val auditionObj = obj(track["audition_info"])
        val previewVid = previewObj.text("vid").ifBlank { auditionObj.text("vid") }
        val modelVid = videoModel.text("video_id")
        val trackDurationMs = (track.long("duration") ?: track.long("duration_ms") ?: 0L).coerceAtLeast(0L)
        val previewStartMs = (previewObj.long("start") ?: auditionObj.long("start_time_ms") ?: 0L).coerceAtLeast(0L)
        val previewDurationMs = (previewObj.long("duration") ?: auditionObj.long("duration_ms") ?: 0L).coerceAtLeast(0L)
        val modelDurationMs = (videoModel["video_duration"] as? JsonPrimitive)?.contentOrNull
            ?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { (it * 1000.0).roundToLong() }
            ?: 0L
        val isPreview = when {
            modelVid.isNotBlank() && previewVid.isNotBlank() ->
                modelVid == previewVid && (trackVid.isBlank() || trackVid != previewVid)
            previewDurationMs > 0L && trackDurationMs > 0L && modelDurationMs > 0L ->
                modelDurationMs + PREVIEW_DURATION_TOLERANCE_MS < trackDurationMs &&
                    abs(modelDurationMs - previewDurationMs) <= PREVIEW_DURATION_TOLERANCE_MS
            else -> false
        }
        val effectiveDurationMs = if (isPreview) {
            previewDurationMs.takeIf { it > 0L }
                ?: modelDurationMs.takeIf { it > 0L }
                ?: trackDurationMs
        } else {
            trackDurationMs.takeIf { it > 0L } ?: modelDurationMs
        }
        return QishuiMobileTrackMedia(
            trackId = trackId,
            candidates = candidates,
            expireAtMs = expireAtMs,
            durationMs = effectiveDurationMs,
            recognizedUserId = checkContext.text("user_id"),
            recognizedVip = checkContext.text("vip"),
            preview = isPreview,
            previewClipStartMs = previewStartMs.takeIf { isPreview } ?: 0L,
        )
    }

    private fun parseVideoModel(raw: JsonElement?): JsonObject? = when (raw) {
        is JsonObject -> raw
        is JsonPrimitive -> raw.contentOrNull?.takeIf(String::isNotBlank)?.let { encoded ->
            runCatching { json.parseToJsonElement(encoded) as? JsonObject }.getOrNull()
        }
        else -> null
    }

    private fun parseCheckContext(raw: String): JsonObject {
        if (raw.isBlank()) return JsonObject(emptyMap())
        return runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: JsonObject(emptyMap())
    }

    companion object {
        const val SOURCE_MOBILE = "qishui-mobile"
        const val SOURCE_MOBILE_PREVIEW = "qishui-mobile-preview"
        private const val MAX_CACHED_TRACKS = 256
        private const val MAX_FEED_COUNT = 30
        private const val MAX_LIKED_FEED_PAGES = 10
        private const val LIKED_PLAYED_MILLIS = 1_000
        private const val LIBRARY_PAGE_SIZE = 100
        private const val MAX_CURSOR_PAGES = 500
        private const val MAX_PLAYLIST_CURSORS = 32
        private const val PLAYLIST_CURSOR_TTL_MS = 5 * 60 * 1000L
        private const val DEFAULT_GRANT_TTL_MS = 300_000L
        private const val DEFAULT_QR_TTL_MS = 5 * 60_000L
        private const val PREVIEW_DURATION_TOLERANCE_MS = 5_000L
        private const val CHECK_UPDATE_SCENE_PLAY = 1

        private fun membershipRank(membership: QishuiMembership): Int = when (membership) {
            QishuiMembership.NONE -> 0
            QishuiMembership.MEMBER -> 1
            QishuiMembership.VIP -> 2
            QishuiMembership.SVIP -> 3
        }

        private fun maxMembership(a: QishuiMembership, b: QishuiMembership): QishuiMembership =
            if (membershipRank(b) > membershipRank(a)) b else a

        private fun canonicalEpochMs(value: Long?): Long = when {
            value == null || value <= 0L -> 0L
            value >= 1_000_000_000_000L -> value
            value >= 1_000_000_000L -> value * 1000L
            else -> 0L
        }

        internal fun buildLikedFeedBody(
            count: Int,
            playedTrackIds: Collection<String> = emptyList(),
            serverSessionId: String = "",
            feedSessionId: JsonPrimitive? = null,
        ): JsonObject = buildJsonObject {
            put("type", "liked")
            put("count", count.coerceIn(1, MAX_FEED_COUNT))
            if (serverSessionId.isNotBlank()) put("server_session_id", serverSessionId)
            if (feedSessionId != null) put("feed_session_id", feedSessionId)
            putJsonArray("played_media") {
                playedTrackIds.forEach { tid ->
                    add(
                        buildJsonObject {
                            put("media_id", tid)
                            put("type", "track")
                            put("played_mills", LIKED_PLAYED_MILLIS)
                        },
                    )
                }
            }
            put("full_media", true)
            putJsonObject("player_info_param") {
                put("is_login_support", true)
                put("is_logout_support", true)
                put("enable_dash", false)
            }
        }

        /**
         * Builds the official Qishui App scan URL for a Passport QR `token`.
         * The raw `qrcode_index_url` returned by `/passport/web/get_qrcode/` points to an internal
         * `sdk-next` path that 404s in Douyin; the Qishui desktop client encodes this URL instead
         * and scans it with the Qishui Music app.
         */
        fun officialScanUrl(token: String, computerName: String = "CurrentMusic"): String {
            val encodedToken = URLEncoder.encode(token.trim(), Charsets.UTF_8.name()).replace("+", "%20")
            val encodedName = URLEncoder.encode(
                computerName.trim().ifBlank { "CurrentMusic" },
                Charsets.UTF_8.name(),
            ).replace("+", "%20")
            return "https://bff-pc.qishui.com/light/invoke/scan_login?token=$encodedToken&os=Windows&computer_name=$encodedName"
        }

        private fun canonicalQrExpiryMs(raw: Long?, nowMs: Long): Long {
            val candidate = when {
                raw == null || raw <= 0L -> nowMs + DEFAULT_QR_TTL_MS
                raw >= 1_000_000_000_000L -> raw
                raw >= 1_000_000_000L -> raw * 1000L
                else -> nowMs + raw * 1000L
            }
            return candidate.coerceIn(nowMs + 30_000L, nowMs + 10 * 60_000L)
        }

        internal fun buildCheckUpdateBody(trackIds: List<String>): JsonObject = buildJsonObject {
            putJsonArray("media_list") {
                trackIds.forEach { trackId ->
                    add(
                        buildJsonObject {
                            put("id", trackId)
                            put("type", "track")
                            putJsonObject("track_param") {
                                putJsonObject("limited_free_param") {
                                    put("is_login_support", true)
                                    put("is_logout_support", true)
                                }
                            }
                        },
                    )
                }
            }
            put("scene", CHECK_UPDATE_SCENE_PLAY)
            put("scene_name", "track_reco")
            put("queue_type", "daily_mix")
        }

        internal fun buildFeedSongTabBody(
            count: Int,
            sceneModeId: Long? = null,
            sceneSelectedAtMs: Long? = null,
            preferenceMode: String? = null,
            totalRequestCount: Int = 1,
            modeRequestCount: Int = 1,
        ): JsonObject = buildJsonObject {
            put("count", count)
            putJsonObject("device_profile") {
                put("is_car_play", false)
            }
            putJsonObject("feed_counts") {
                put("mix_session_count", 1)
            }
            put("full_media", true)
            putJsonObject("player_info_param") {
                put("is_login_support", true)
                put("is_logout_support", true)
                put("enable_dash", false)
            }
            if (sceneModeId != null || preferenceMode != null) {
                putJsonObject("feed_preference") {
                    if (sceneModeId == null) put("scene_mode_id", JsonNull) else put("scene_mode_id", sceneModeId)
                    if (sceneModeId == null || sceneSelectedAtMs == null) {
                        put("scene_mode_select_time", JsonNull)
                    } else {
                        put("scene_mode_select_time", sceneSelectedAtMs)
                    }
                    if (preferenceMode == null) {
                        put("preference_mode", JsonNull)
                    } else {
                        put("preference_mode", preferenceMode)
                    }
                    put("total_request_count", totalRequestCount)
                    put("preference_mode_request_count", modeRequestCount)
                    put("current_mode_request_count", modeRequestCount)
                }
            }
        }

        internal fun extractMobileTrack(row: JsonObject): JsonObject? {
            val entity = obj(row["entity"])
            val wrapper = obj(entity["track_wrapper"])
            val media = obj(row["media"])
            val entityMedia = obj(entity["media"])
            return obj(wrapper["track"]).takeIf { it.isNotEmpty() }
                ?: obj(entity["track"]).takeIf { it.isNotEmpty() }
                ?: obj(row["track"]).takeIf { it.isNotEmpty() }
                ?: obj(media["track_entity"]).takeIf { it.isNotEmpty() }
                ?: obj(media["track"]).takeIf { it.isNotEmpty() }
                ?: obj(entityMedia["track_entity"]).takeIf { it.isNotEmpty() }
                ?: obj(row["track_entity"]).takeIf { it.isNotEmpty() }
                ?: media.takeIf { QishuiProtocol.MEDIA_ID.matches(it.text("id")) }
                ?: row.takeIf { QishuiProtocol.MEDIA_ID.matches(it.text("id")) }
        }

        internal fun parseMobileTrackSong(track: JsonObject): Song? {
            if (track["base_info"] is JsonObject) {
                return QishuiParsing.track(track)
            }
            val id = track.text("id")
            if (!QishuiProtocol.MEDIA_ID.matches(id)) return null
            val album = obj(track["album"])
            val artistEntities = array(track["artists"]).map(::obj).filter { it.text("name").isNotBlank() }
            val artists = artistEntities.joinToString(", ") { it.text("name") }
            val artistIds = artistEntities.map { it.text("id") }
                .filter { QishuiProtocol.MEDIA_ID.matches(it) }
                .distinct()
            val cover = QishuiParsing.image(album["url_cover"])
                .ifBlank { QishuiParsing.image(track["cover_url"]) }
            val title = track.text("name").takeIf(String::isNotBlank) ?: "汽水音乐"
            val durationMs = (track.long("duration") ?: track.long("duration_ms") ?: 0L).coerceAtLeast(0L)
            return Song(
                id = QishuiParsing.localId(id),
                name = title,
                artists = artists.ifBlank { "汽水音乐" },
                album = album.text("name"),
                cover = cover,
                durationMs = durationMs,
                musicSource = MusicSource.QISHUI,
                artistIds = artistIds.map(QishuiParsing::localId),
                externalIds = SongExternalIds(qishuiId = id),
                qishui = QishuiTrackRef(
                    id = id,
                    artistIds = artistIds,
                    albumId = album.text("id").takeIf(QishuiProtocol.MEDIA_ID::matches).orEmpty(),
                ),
            )
        }

        internal fun parseMobilePlaylistEntry(
            raw: JsonElement?,
            fallbackOwnerId: String = "",
            isOwned: Boolean = false,
        ): QishuiCatalogEntry? {
            val item = obj(raw)
            if (item.isEmpty()) return null
            val playlist = obj(item["playlist"]).takeIf { it.isNotEmpty() }
                ?: obj(obj(item["entity"])["playlist"]).takeIf { it.isNotEmpty() }
                ?: item
            val base = obj(playlist["base_info"]).takeIf { it.isNotEmpty() } ?: playlist
            val id = base.text("id")
            if (id.isBlank()) return null
            val owner = obj(playlist["owner"]).takeIf { it.isNotEmpty() }
                ?: obj(obj(playlist["relation_info"])["owner"])
            val ownerId = base.text("owner_id")
                .ifBlank { owner.text("id") }
                .ifBlank { fallbackOwnerId }
            val count = base.int("count_tracks")
                ?: obj(playlist["resource_cnt"]).int("track_cnt")
                ?: playlist.long("resource_cnt")?.toInt()
                ?: base.int("track_count")
                ?: 0
            val cover = QishuiParsing.image(base["url_cover"])
                .ifBlank { QishuiParsing.image(obj(playlist["display_info"])["url_cover"]) }
            val name = base.text("title", "public_title", "name").ifBlank { "汽水歌单" }
            val isLiked = base.int("type") == 1
            return QishuiCatalogEntry(
                id = id,
                name = name,
                cover = cover,
                subtitle = base.text("desc", "intro"),
                type = "playlist",
                count = count,
                ownerId = ownerId,
                isOwned = isOwned,
                isLiked = isLiked,
            )
        }

        internal fun normalizeMobileQuality(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
            "standard", "medium", "regular", "good" -> AudioQuality.STANDARD.value
            "high", "higher", "higherer", "highest", "excellent" -> AudioQuality.EXHIGH.value
            "lossless" -> AudioQuality.LOSSLESS.value
            "spatial", "immersive" -> AudioQuality.SKY.value
            "hires", "hi_res", "original" -> AudioQuality.HIRES.value
            else -> AudioQuality.STANDARD.value
        }

        internal fun audioRank(value: String): Int = when (value) {
            AudioQuality.HIRES.value -> 4
            AudioQuality.SKY.value -> 3
            AudioQuality.LOSSLESS.value -> 2
            AudioQuality.EXHIGH.value, "high", "higher", "higherer", "highest", "excellent" -> 1
            else -> 0
        }

        private fun canonicalExpiryMs(value: Long?, nowMs: Long): Long = when {
            value == null || value <= 0L -> nowMs + DEFAULT_GRANT_TTL_MS
            value >= 1_000_000_000_000L -> value
            value >= 1_000_000_000L -> value * 1000L
            else -> nowMs + value * 1000L
        }

        private fun JsonElement?.isTruthy(): Boolean {
            val value = (this as? JsonPrimitive)?.contentOrNull ?: return false
            return value.isNotBlank() && !value.equals("false", true) && value != "0" && value != "null"
        }
    }
}
