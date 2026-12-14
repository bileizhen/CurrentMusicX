// SPDX-License-Identifier: GPL-3.0-only
// Qishui car protocol adapted from GSQZ/qishui-music-api@0.2.2, MIT.
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.song.Song

enum class QishuiMembership {
    NONE, MEMBER, VIP, SVIP;

    companion object {
        // NetMyInfo.vip_stage uses the official VipStatus values.
        fun fromSignals(stage: String, isVip: Boolean?): QishuiMembership? = when (stage.trim().lowercase()) {
            "svip" -> SVIP
            "vip" -> VIP
            "free_vip", "incentive_vip" -> MEMBER
            "free", "unknown_vip" -> NONE
            else -> if (isVip == true) MEMBER else NONE
        }
    }
}

data class QishuiAccountState(
    val loggedIn: Boolean = false,
    val nickname: String = "",
    val avatar: String = "",
    val userId: String = "",
    val membership: QishuiMembership = QishuiMembership.NONE,
    val revision: Long = 0,
    val authorizationError: String? = null,
    val mobileLoggedIn: Boolean = false,
    val mobileUserId: String = "",
    val mobileNickname: String = "",
    val mobileAvatar: String = "",
    val mobileMembership: QishuiMembership = QishuiMembership.NONE,
    val mobileMaxQuality: String = "",
    val mobileExpiresAt: Long = 0L,
    val mobileAuthorizationError: String? = null,
) {
    /** True when either the standard (car) or high-res (mobile) session can serve authenticated playback. */
    val hasPlaybackSession: Boolean get() = loggedIn || mobileLoggedIn

    /** True when any Qishui account session is active across car or high-res PC/mobile channels. */
    val hasAccountSession: Boolean get() = loggedIn || mobileLoggedIn

    /** Active Qishui account ID across channels (prefers car ID if bound, otherwise mobile ID). */
    val effectiveUserId: String get() = userId.ifBlank { mobileUserId }

    /** Active Qishui account nickname across channels. */
    val effectiveNickname: String get() = nickname.ifBlank { mobileNickname }

    /** Active Qishui account avatar URL across channels. */
    val effectiveAvatar: String get() = avatar.ifBlank { mobileAvatar }
}

data class QishuiCredentials(
    val deviceId: String,
    val guardKey: String,
    val ticket: String,
    val guardCert: String,
    val guardTsSign: String,
    val accessCode: String,
    val openId: String,
    val expiresAt: Long,
    val userId: String,
    val nickname: String = "",
    val avatar: String = "",
    val membership: QishuiMembership = QishuiMembership.NONE,
)

enum class QishuiQrStatus { WAITING, SCANNED, CONFIRMED, EXPIRED, ERROR }

data class QishuiQrSession(val key: String, val imageUrl: String)

data class QishuiQrResult(
    val status: QishuiQrStatus,
    val message: String = "",
    val transient: Boolean = false,
)

data class QishuiPage<T>(
    val items: List<T> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val nextOffset: Int = 0,
)

data class QishuiCatalogEntry(
    val id: String,
    val name: String,
    val cover: String = "",
    val subtitle: String = "",
    val type: String = "playlist",
    val count: Int = 0,
    val ownerId: String = "",
    val isOwned: Boolean = false,
    val isLiked: Boolean = false,
)

fun QishuiCatalogEntry.isOwnedByAccount(accountId: String): Boolean =
    isOwned || (accountId.isNotBlank() && ownerId == accountId)

data class QishuiSearchPage(
    val songs: List<Song> = emptyList(),
    val entries: List<QishuiCatalogEntry> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val nextOffset: Int? = null,
    val searchId: String? = null,
)

data class QishuiSongPage(
    val songs: List<Song> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
)

data class QishuiScene(
    val id: String,
    val name: String,
    val group: String = "",
    val cover: String = "",
)

data class QishuiArtistDetail(
    val id: String,
    val name: String,
    val cover: String = "",
    val intro: String = "",
    val songCount: Int = 0,
    val songs: List<Song> = emptyList(),
    val hasMoreSongs: Boolean = false,
)

data class QishuiHomeSnapshot(
    val recommended: List<Song> = emptyList(),
    val scenes: List<QishuiScene> = emptyList(),
    val recent: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val complete: Boolean = false,
)

data class QishuiPlaylistPage(
    val playlist: Playlist? = null,
    val songs: List<Song> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
)

data class QishuiLikeResult(val liked: Boolean, val songId: String)

data class QishuiSocialComment(
    val id: String,
    val content: String,
    val nickname: String = "",
    val avatar: String = "",
    val userId: String = "",
    val createdAt: Long = 0,
    val likedCount: Long = 0,
    val replyCount: Int = 0,
    val likedByMe: Boolean = false,
    val replyToContent: String = "",
    val replyToNickname: String = "",
)

data class QishuiSocialPage(
    val likeCount: Long = 0,
    val commentCount: Long = 0,
    val sharedCount: Long = 0,
    val comments: List<QishuiSocialComment> = emptyList(),
)

data class QishuiCommentsPage(
    val comments: List<QishuiSocialComment> = emptyList(),
    val total: Long? = null,
    val nextCursor: String = "",
    val hasMore: Boolean = false,
)
