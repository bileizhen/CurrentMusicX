package io.github.currencortex.music.data.library

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.song.MusicSource
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.net.URLEncoder

@Serializable
internal data class FollowedArtist(val source: MusicSource, val id: String, val name: String, val cover: String = "") {
    val key get() = source.name + ":" + id
    val route get() = when (source) {
        MusicSource.QQ_MUSIC -> "qq/artist/" + URLEncoder.encode(id, "UTF-8")
        MusicSource.KUGOU -> "kugou/artist/$id"
        MusicSource.QISHUI -> "qishui/artist/$id"
        MusicSource.BILIBILI -> "bili/creator/$id"
        MusicSource.NETEASE -> "lib/artist/$id"
        else -> error("Unsupported artist source")
    }
}

internal class FollowedArtists(private val storage: DataStore<Preferences>) {
    private val key = stringPreferencesKey("library.followedArtists")
    private fun decode(raw: String?) = raw?.let { ApiJson.decodeFromString<List<FollowedArtist>>(it) }.orEmpty()
    val items = storage.data.map { it[key] }.distinctUntilChanged().map {
        try { decode(it) } catch (_: IllegalArgumentException) { emptyList() }
    }

    suspend fun set(artist: FollowedArtist, followed: Boolean) {
        require(artist.source.aggregateProviderKey != null && artist.name.isNotBlank())
        require(artist.id.isNotBlank() && artist.id != "0" && '/' !in artist.id)
        storage.edit { prefs ->
            val rest = decode(prefs[key]).filterNot { it.key == artist.key }
            prefs[key] = ApiJson.encodeToString(if (followed) listOf(artist) + rest else rest)
        }
    }
}
