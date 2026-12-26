package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.qishui.QishuiParsing.bool
import io.github.currencortex.music.data.qishui.QishuiParsing.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Looks through the account's own playlists first, then the collected ones. */
internal suspend fun findQishuiPlaylistOwner(
    id: String,
    maxPages: Int,
    load: suspend (path: String, cursor: String) -> JsonObject,
): String {
    for ((path, field) in listOf("/me/playlist/" to "playlists", "/me/collection/mixed/" to "mixed_collections")) {
        var cursor = ""
        val seen = mutableSetOf<String>()
        // A real loop, not repeat {}: break must end this list only, so the next one is still searched.
        for (page in 0 until maxPages) {
            if (!seen.add(cursor)) {
                throw ApiException(ErrorKind.Parse, userMessage = "汽水歌单游标发生循环")
            }
            val data = load(path, cursor)
            val rows = (data[field] ?: if (path == "/me/playlist/") data["playlist_list"] else null) as? JsonArray
                ?: break
            for (raw in rows) {
                val entry = QishuiParsing.collection(raw) ?: continue
                if (entry.id == id && entry.ownerId.isNotBlank()) return entry.ownerId
            }
            if (data.bool("has_more") != true) break
            val next = data.text("next_cursor")
            if (next.isBlank() || next in seen) throw ApiException(ErrorKind.Parse,
                userMessage = "汽水歌单游标没有前进")
            cursor = next
        }
    }
    return ""
}
