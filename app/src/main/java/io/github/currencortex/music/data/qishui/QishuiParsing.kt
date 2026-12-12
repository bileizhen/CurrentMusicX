// SPDX-License-Identifier: GPL-3.0-only
// Entity normalization adapted from Folia Major qishuiNormalize.ts, AGPL-3.0.
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

object QishuiParsing {
    fun obj(value: JsonElement?): JsonObject = value as? JsonObject ?: JsonObject(emptyMap())
    fun array(value: JsonElement?): JsonArray = value as? JsonArray ?: JsonArray(emptyList())
    fun JsonObject.text(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        (get(key) as? JsonPrimitive)?.contentOrNull
    }.orEmpty()
    fun JsonObject.long(vararg keys: String): Long? = keys.firstNotNullOfOrNull { key ->
        (get(key) as? JsonPrimitive)?.longOrNull
    }
    fun JsonObject.int(vararg keys: String): Int? = keys.firstNotNullOfOrNull { key ->
        (get(key) as? JsonPrimitive)?.intOrNull
    }
    fun JsonObject.bool(vararg keys: String): Boolean? = keys.firstNotNullOfOrNull { key ->
        (get(key) as? JsonPrimitive)?.booleanOrNull
    }

    fun image(raw: JsonElement?): String = qishuiArtwork(raw)

    fun accountAvatar(user: JsonObject): String =
        sequenceOf("medium_avatar_url", "larger_avatar_url", "avatar_url", "thumb_avatar_url")
            .map { image(user[it]) }.firstOrNull { it.isNotBlank() }.orEmpty()

    internal fun commentsPage(root: JsonObject, requestedCursor: String): QishuiCommentsPage {
        val data = root["data"] as? JsonObject ?: root
        val rows = sequenceOf("comments", "reply_infos").mapNotNull { data[it] as? JsonArray }.firstOrNull()
            ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水评论列表缺失")
        val comments = rows.mapNotNull(::comment).distinctBy(QishuiSocialComment::id)
        val nextCursor = sequenceOf("next_cursor", "cursor").map { data.text(it) }
            .firstOrNull { it.isNotBlank() && it != requestedCursor }.orEmpty()
        val hasMore = (data.bool("has_more") ?: data.int("has_more")?.let { it == 1 }) == true
        if (hasMore && nextCursor.isBlank() && requestedCursor.isNotBlank()) {
            throw ApiException(ErrorKind.Parse, userMessage = "汽水评论分页游标没有前进")
        }
        return QishuiCommentsPage(
            comments = comments,
            total = data.long("total_count", "count")?.coerceAtLeast(comments.size.toLong()),
            nextCursor = nextCursor,
            hasMore = hasMore && nextCursor.isNotBlank(),
        )
    }

    internal fun comment(raw: JsonElement): QishuiSocialComment? {
        val entry = raw as? JsonObject ?: return null
        val row = entry["comment"] as? JsonObject ?: entry
        val id = row.text("id", "comment_id")
        if (id.isBlank()) return null
        val content = row.text("content").trim().ifBlank {
            when {
                row["audio"]?.takeUnless { it == JsonNull } != null -> "[语音评论]"
                row["sticker"]?.takeUnless { it == JsonNull } != null -> "[贴纸评论]"
                array(row["image_list"]).isNotEmpty() -> "[图片评论]"
                else -> ""
            }
        }
        val user = obj(row["user"])
        val replyTo = obj(row["reply_to"])
        val replyUser = obj(replyTo["user"])
        val timestamp = row.long("time_created")?.takeIf { it > 0 }?.let {
            if (it < 1_000_000_000_000L) it * 1000 else it
        } ?: 0L
        return QishuiSocialComment(
            id = id,
            content = content.take(2000),
            nickname = user.text("nickname", "public_name").take(120),
            avatar = accountAvatar(user),
            userId = user.text("id"),
            createdAt = timestamp,
            likedCount = row.long("count_digged")?.coerceAtLeast(0) ?: 0,
            replyCount = row.int("count_reply")?.coerceAtLeast(0) ?: 0,
            likedByMe = row.bool("user_digged") == true,
            replyToContent = replyTo.text("content").trim().take(2000),
            replyToNickname = replyUser.text("nickname", "public_name").take(120),
        )
    }

    fun localId(value: String): Long {
        var hash = 0x811c9dc5L
        value.forEach { char ->
            hash = hash xor char.code.toLong()
            hash *= 0x100000001b3L
        }
        val positive = hash and Long.MAX_VALUE
        return positive.takeIf { it > 0 } ?: 1L
    }

    fun trackEntity(raw: JsonElement?): JsonObject {
        val entity = obj(raw)
        return when {
            entity["track_entity"] is JsonObject -> obj(entity["track_entity"])
            obj(entity["entity"])["media"] is JsonObject ->
                obj(obj(obj(entity["entity"])["media"])["track_entity"])
            obj(entity["entity"])["track"] is JsonObject -> obj(obj(entity["entity"])["track"])
            entity["track"] is JsonObject -> obj(entity["track"])
            else -> entity
        }
    }

    fun playerInfo(raw: JsonElement?): JsonObject {
        val entity = obj(raw)
        val media = obj(entity["entity"])["media"].let(::obj)
        val candidates = sequenceOf(
            obj(trackEntity(entity)["player_info"]),
            obj(media["player_info"]),
            obj(trackEntity(media)["player_info"]),
            obj(entity["player_info"]),
            obj(obj(entity["media_state"])["player_info"]),
        )
        return candidates.firstOrNull(JsonObject::isNotEmpty) ?: JsonObject(emptyMap())
    }

    /** The CDN playlist is wrapped by Result.Data in current responses and by data in legacy ones. */
    fun playbackEntries(root: JsonObject): JsonArray? {
        val outer = obj(root["Result"])
        val data = obj(root["data"])
        return (obj(outer["Data"])["PlayInfoList"]
            ?: obj(obj(data["Result"])["Data"])["PlayInfoList"]
            ?: obj(data["data"])["PlayInfoList"]
            ?: root["PlayInfoList"]) as? JsonArray
    }

    fun track(raw: JsonElement?): Song? {
        val track = trackEntity(raw)
        val base = obj(track["base_info"]).takeIf { it.isNotEmpty() } ?: track
        val id = base.text("id")
        if (!QishuiProtocol.MEDIA_ID.matches(id)) return null
        val related = obj(track["related_info"])
        val album = obj(related["album_link"])
        val artistRows = array(related["artist_links"]).takeIf { it.isNotEmpty() }
            ?: array(obj(base["song_maker_team"])["composers"])
        val artistEntities = artistRows.map(::obj).filter { it.text("name").isNotBlank() }
        val artists = artistEntities.joinToString(", ") { it.text("name") }
        val artistIds = artistEntities.map { it.text("id") }.filter { QishuiProtocol.MEDIA_ID.matches(it) }.distinct()
        val title = base.text("name").takeIf(String::isNotBlank) ?: "汽水音乐"
        return Song(
            id = localId(id), name = title, artists = artists.ifBlank { "汽水音乐" },
            album = album.text("name"), cover = image(obj(track["display_info"])["cover_url"]),
            durationMs = (base.long("duration_ms") ?: base.long("duration") ?: 0L).coerceAtLeast(0L),
            musicSource = MusicSource.QISHUI,
            artistIds = artistIds.map(::localId),
            externalIds = SongExternalIds(qishuiId = id), qishui = QishuiTrackRef(id, artistIds = artistIds,
                albumId = album.text("id").takeIf(QishuiProtocol.MEDIA_ID::matches).orEmpty()),
        )
    }

    fun tracks(rows: Iterable<JsonElement?>): List<Song> =
        rows.mapNotNull(::track).distinctBy(Song::id)

    fun requiredTrack(raw: JsonElement?): Song = track(raw) ?: throw ApiException(ErrorKind.Parse, userMessage = "汽水返回了无效歌曲")

    fun collection(raw: JsonElement?, type: String = "playlist", fallbackId: String = ""): QishuiCatalogEntry? {
        val item = obj(raw)
        val playlist = obj(item["playlist"].takeIf { it is JsonObject } ?: item)
        val base = obj(playlist["base_info"]).takeIf { it.isNotEmpty() } ?: playlist
        val id = base.text("id").ifBlank { fallbackId }
        if (id.isBlank()) return null
        val owner = obj(playlist["relation_info"])["owner"].let(::obj)
        val count = playlist.long("resource_cnt")?.toInt()
            ?: obj(playlist["resource_cnt"]).int("track_cnt")
            ?: base.int("track_count") ?: 0
        return QishuiCatalogEntry(
            id = id, name = base.text("title", "name").ifBlank { if (type == "artist") "汽水音乐人" else "汽水歌单" },
            cover = if (type == "artist") {
                image(base["url_avatar"]).ifBlank { image(playlist["url_avatar"]) }
            } else image(obj(playlist["display_info"])["url_cover"]),
            subtitle = base.text("desc", "intro"), type = type, count = count,
            ownerId = base.text("owner_id").ifBlank { owner.text("id") },
            isOwned = item.bool("isOwned") ?: false,
            isLiked = type == "playlist" && base.int("type") == 1,
        )
    }

    fun playlist(entry: QishuiCatalogEntry, songs: List<Song> = emptyList()) = Playlist(
        id = localId(entry.id), name = entry.name, description = entry.subtitle, cover = entry.cover,
        source = "qishui", ownerId = localId(entry.ownerId.ifBlank { "guest" }), count = maxOf(entry.count, songs.size),
        songs = songs, remoteId = entry.id,
    )

    fun scene(raw: JsonElement?): QishuiScene? {
        val mode = obj(raw)
        val id = obj(mode["scene_mode"]).text("scene_mode_id").ifBlank { mode.text("scene_mode_id") }
        if (!id.matches(Regex("[0-9]+"))) return null
        return QishuiScene(id, mode.text("text", "name"), cover = image(mode["cover_url"] ?: mode["url_info"]))
    }
}
