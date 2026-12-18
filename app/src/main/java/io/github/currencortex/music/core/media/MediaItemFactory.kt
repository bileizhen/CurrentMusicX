package io.github.currencortex.music.core.media

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import io.github.currencortex.music.data.song.Song

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object MediaItemFactory {
    fun create(song: Song, url: String, cacheKey: String? = null, source: io.github.currencortex.music.data.song.AudioSource? = null,
        autoDolby: Boolean = false, autoVivid: Boolean = false, startupLufs: Float? = null) =
        MediaItem.Builder().setMediaId(song.id.toString()).setUri(url)
        .setCustomCacheKey(cacheKey)
        .setMediaMetadata(MediaMetadata.Builder().setExtras(android.os.Bundle().apply {
            val loudnessKey = trackLoudnessKey(song, source)
            if (loudnessKey.isNotBlank()) {
                val spec = TrackLoudnessSpec(
                    trackKey = loudnessKey,
                    metadata = LoudnessMetadataMapper.fromSongAndSource(song, source),
                    startupLufs = startupLufs,
                )
                putString("cm.loudness.track", io.github.currencortex.music.core.network.ApiJson.encodeToString(
                    TrackLoudnessSpec.serializer(), spec))
            }
            source?.let {
                putString("cm.audio.info", io.github.currencortex.music.core.network.ApiJson.encodeToString(
                    AudioStreamInfo.serializer(), AudioStreamInfo.from(it)))
                it.lxSourceId?.let { id -> putString("cm.lx.source", id) }
                if (autoDolby) putBoolean("cm.audio.autoDolby", true)
                if (autoVivid) putBoolean("cm.audio.autoVivid", true)
                if (it.preview) {
                    putBoolean("cm.audio.preview", true)
                    putLong("cm.audio.preview.clipStartMs", it.clipStartMs)
                }
            }
        }).setTitle(song.name).setArtist(song.artists).setAlbumTitle(song.album)
            .setDurationMs(source?.durationMs?.takeIf { it > 0 }
                ?: if (source?.preview == true) null else song.durationMs.takeIf { it > 0 })
            .setArtworkUri(song.cover.takeIf { it.isNotBlank() }?.let(Uri::parse)).build()).build()
}

internal val MediaItem.autoDolby: Boolean get() = mediaMetadata.extras?.getBoolean("cm.audio.autoDolby") == true
internal val MediaItem.autoVivid: Boolean get() = mediaMetadata.extras?.getBoolean("cm.audio.autoVivid") == true
internal val MediaItem.previewAudio: Boolean get() = mediaMetadata.extras?.getBoolean("cm.audio.preview") == true
internal val MediaItem.previewClipStartMs: Long
    get() = mediaMetadata.extras?.getLong("cm.audio.preview.clipStartMs", 0L)?.coerceAtLeast(0L) ?: 0L
internal val MediaItem.lxSourceId: String? get() = mediaMetadata.extras?.getString("cm.lx.source")
internal val MediaItem.loudnessSpec: TrackLoudnessSpec?
    get() = mediaMetadata.extras?.getString("cm.loudness.track")?.let {
        runCatching { io.github.currencortex.music.core.network.ApiJson.decodeFromString(TrackLoudnessSpec.serializer(), it) }.getOrNull()
    }
