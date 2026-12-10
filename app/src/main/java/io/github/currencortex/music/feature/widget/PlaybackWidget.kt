package io.github.currencortex.music.feature.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.widget.RemoteViews
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.CurrentMusicApplication
import io.github.currencortex.music.MainActivity
import io.github.currencortex.music.R
import io.github.currencortex.music.core.media.NotificationFavoriteState
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.media.QueueSnapshot
import io.github.currencortex.music.core.media.notificationSongKey
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.coverRequestUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal data class PlaybackWidgetState(
    val title: String? = null,
    val artist: String? = null,
    val cover: String? = null,
    val source: MusicSource? = null,
    val canControl: Boolean = false,
    val showPause: Boolean = false,
    val favoriteSupported: Boolean = false,
    val favoriteLiked: Boolean = false,
) {
    companion object {
        fun from(
            song: Song?,
            player: PlayerState,
            favorite: NotificationFavoriteState = NotificationFavoriteState(),
        ): PlaybackWidgetState {
            if (song == null) return PlaybackWidgetState()
            // The widget may outlive a service restart; never show another track's favorite state.
            val favoriteForSong = favorite.songKey == notificationSongKey(song)
            return PlaybackWidgetState(
                title = song.name.takeIf { it.isNotBlank() },
                artist = song.artists.takeIf { it.isNotBlank() },
                cover = song.cover.takeIf { it.isNotBlank() },
                source = song.musicSource,
                canControl = player.canControlPlayback,
                showPause = player.showPause,
                favoriteSupported = favoriteForSong && favorite.supported,
                favoriteLiked = favoriteForSong && favorite.liked,
            )
        }
    }
}

internal fun sourceMark(source: MusicSource?): Int = when (source) {
    MusicSource.NETEASE -> R.drawable.widget_mark_netease
    MusicSource.QQ_MUSIC -> R.drawable.widget_mark_qq_music
    MusicSource.KUGOU -> R.drawable.widget_mark_kugou
    MusicSource.QISHUI -> R.drawable.widget_mark_qishui
    MusicSource.SPOTIFY -> R.drawable.widget_mark_spotify
    else -> R.drawable.ic_lucide_audio_lines
}

internal fun sourceLabelRes(source: MusicSource?): Int? = when (source) {
    MusicSource.NETEASE -> R.string.widget_source_netease
    MusicSource.QQ_MUSIC -> R.string.widget_source_qq
    MusicSource.KUGOU -> R.string.widget_source_kugou
    MusicSource.QISHUI -> R.string.widget_source_qishui
    MusicSource.NAVIDROME -> R.string.widget_source_navidrome
    MusicSource.EMBY -> R.string.widget_source_emby
    MusicSource.LOCAL -> R.string.widget_source_local
    MusicSource.APPLE_MUSIC -> R.string.widget_source_apple
    MusicSource.SPOTIFY -> R.string.widget_source_spotify
    MusicSource.SERVICE, null -> null
}

internal data class PlaybackWidgetProgress(val elapsedSeconds: Long = 0, val durationSeconds: Long = 0) {
    companion object {
        fun from(queue: QueueSnapshot, player: PlayerState): PlaybackWidgetProgress {
            val song = queue.current ?: return PlaybackWidgetProgress()
            val matches = player.song == song
            val duration = if (matches && player.durationMs > 0) player.durationMs else song.durationMs
            if (duration <= 0) return PlaybackWidgetProgress()
            val position = if (matches) player.positionMs else queue.positionMs
            val seconds = position.coerceIn(0, duration) / 1_000
            return PlaybackWidgetProgress(seconds, (duration / 1_000).coerceAtLeast(1))
        }
    }
}

/**
 * Draws the launcher card from the track itself: the cover carries the colour, the system card
 * contributes the layout. Publishing is split so position ticks never resend the bitmaps.
 */
internal class PlaybackWidget(
    private val app: CurrentMusicApplication,
    private val container: AppContainer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager = AppWidgetManager.getInstance(app)
    private val component = ComponentName(app, PlaybackWidgetProvider::class.java)
    private val density = app.resources.displayMetrics.density
    private var observer: Job? = null
    private var state = PlaybackWidgetState()
    private var progress = PlaybackWidgetProgress()
    private data class Artwork(val cover: Bitmap, val palette: GlassPalette?)
    private var cover: Artwork? = null
    private var glassKey: GlassPalette? = null
    private var glass: Bitmap? = null
    private var artKey: String? = null

    fun refresh() {
        if (manager.getAppWidgetIds(component).isEmpty()) {
            observer?.cancel()
            observer = null
            state = PlaybackWidgetState()
            progress = PlaybackWidgetProgress()
            glassKey = null
            glass = null
            artKey = null
            cover = null
        } else if (observer?.isActive == true) {
            publish()
        } else {
            observer = scope.launch {
                var firstUpdate = true
                var artJob: Job? = null
                combine(
                    container.playbackQueue.state,
                    container.playerController.state,
                    container.notificationFavorite.state,
                ) { queue, player, favorite ->
                    PlaybackWidgetState.from(queue.current, player, favorite) to
                        PlaybackWidgetProgress.from(queue, player)
                }.distinctUntilChanged().collect { (next, nextProgress) ->
                    val needsFullUpdate = firstUpdate || state != next
                    val artChanged = artKey != next.cover
                    state = next
                    progress = nextProgress
                    firstUpdate = false
                    if (artChanged) {
                        artJob?.cancel()
                        cover = null
                        artKey = next.cover
                        artJob = launch {
                            val art = withContext(Dispatchers.Default) { loadArt(next) }
                            if (artKey == next.cover) {
                                cover = art
                                publish()
                            }
                        }
                    }
                    if (needsFullUpdate) publish() else publishProgress()
                }
            }
        }
    }

    private suspend fun loadArt(snapshot: PlaybackWidgetState): Artwork? {
        val art = snapshot.cover?.let { loadCover(it) } ?: return null
        val cropped = rounded(art, dp(COVER_DP), dp(COVER_DP), dp(COVER_RADIUS_DP).toFloat())
        return Artwork(cropped, coverPalette { x, y -> cropped.getPixel(
            (2 * x + 1) * cropped.width / 32, (2 * y + 1) * cropped.height / 32,
        ) })
    }

    private suspend fun loadCover(url: String): Bitmap? {
        val request = ImageRequest.Builder(app)
            .data(coverRequestUrl(url, COVER_PIXELS))
            .size(COVER_PIXELS)
            .allowHardware(false)
            .build()
        val result = SingletonImageLoader.get(app).execute(request) as? SuccessResult ?: return null
        return result.image.toBitmap(
            width = result.image.width.coerceIn(1, COVER_PIXELS),
            height = result.image.height.coerceIn(1, COVER_PIXELS),
        )
    }

    private fun rounded(source: Bitmap, width: Int, height: Int, radius: Float): Bitmap {
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.clipPath(Path().apply {
            addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radius, radius, Path.Direction.CW)
        })
        // Center-crop so the cover keeps its aspect ratio inside the square.
        val scale = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
        val drawnWidth = source.width * scale
        val drawnHeight = source.height * scale
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
            source,
            null,
            RectF((width - drawnWidth) / 2f, (height - drawnHeight) / 2f,
                (width + drawnWidth) / 2f, (height + drawnHeight) / 2f),
            paint,
        )
        return output
    }

    private fun dp(value: Int) = (value * density).toInt().coerceAtLeast(1)

    private fun widgetViews() = RemoteViews(app.packageName, R.layout.playback_widget)

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        app, 0,
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun broadcast(action: String): PendingIntent = PendingIntent.getBroadcast(
        app, action.hashCode(), Intent(app, PlaybackWidgetProvider::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun publishProgress() {
        val ids = manager.getAppWidgetIds(component)
        if (ids.isNotEmpty()) manager.partiallyUpdateAppWidget(ids, widgetViews().apply { bindProgress() })
    }

    private fun RemoteViews.bindProgress() {
        val duration = progress.durationSeconds
        val visible = duration > 0
        setViewVisibility(R.id.widget_timeline, if (visible) View.VISIBLE else View.GONE)
        if (!visible) return
        val elapsed = progress.elapsedSeconds
        setTextViewText(R.id.widget_elapsed, clockText(elapsed))
        setTextViewText(R.id.widget_duration, clockText(duration))
        setProgressBar(R.id.widget_progress, 1_000, (elapsed.toDouble() / duration * 1_000).toInt(), false)
    }

    private fun clockText(seconds: Long): String {
        val locale = Locale.getDefault()
        return if (seconds >= 3_600) String.format(locale, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
        else String.format(locale, "%02d:%02d", seconds / 60, seconds % 60)
    }

    private fun updateGlass(): Boolean {
        val palette = cover?.palette ?: GlassPalette.Neutral
        if (glassKey == palette) return false
        glassKey = palette
        glass = palette.bitmap()
        return true
    }

    private fun publish() {
        val views = widgetViews().apply {
            bindProgress()
            updateGlass()
            glass?.let { setImageViewBitmap(R.id.widget_glass, it) }
            setTextViewText(R.id.widget_title, state.title ?: app.getString(R.string.widget_no_track))
            setTextViewText(R.id.widget_artist, state.artist ?: app.getString(R.string.app_name))
            val art = cover
            if (art == null) {
                setImageViewResource(R.id.widget_cover, R.drawable.ic_notification_cover_fallback)
            } else {
                setImageViewBitmap(R.id.widget_cover, art.cover)
            }
            setOnClickPendingIntent(R.id.widget_metadata, openApp())

            val sourceLabel = sourceLabelRes(state.source)
            setViewVisibility(R.id.widget_source, if (state.source == null) View.GONE else View.VISIBLE)
            if (state.source != null) {
                setImageViewResource(R.id.widget_source_mark, sourceMark(state.source))
                setContentDescription(R.id.widget_source, sourceLabel?.let {
                    app.getString(R.string.widget_source_action, app.getString(it))
                } ?: app.getString(R.string.widget_choose_platform))
                setOnClickPendingIntent(R.id.widget_source, PendingIntent.getActivity(
                    app, 0, Intent(app, WidgetPlatformActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ))
            }

            setImageViewResource(
                R.id.widget_toggle,
                if (state.showPause) R.drawable.widget_pause else R.drawable.widget_play,
            )
            setContentDescription(
                R.id.widget_toggle,
                app.getString(if (state.showPause) R.string.widget_pause else R.string.widget_play),
            )

            bindControl(R.id.widget_queue, openQueue())
            bindControl(R.id.widget_previous, if (state.canControl) broadcast(PlaybackWidgetProvider.PREVIOUS) else null)
            bindControl(R.id.widget_toggle, if (state.canControl) broadcast(PlaybackWidgetProvider.TOGGLE) else null)
            bindControl(R.id.widget_next, if (state.canControl) broadcast(PlaybackWidgetProvider.NEXT) else null)

            val favoriteEnabled = state.canControl && state.favoriteSupported
            setImageViewResource(
                R.id.widget_favorite,
                if (state.favoriteLiked) R.drawable.player_symbol_favorite_fill1 else R.drawable.player_symbol_favorite,
            )
            setContentDescription(
                R.id.widget_favorite,
                app.getString(if (state.favoriteLiked) R.string.widget_unfavorite else R.string.widget_favorite),
            )
            bindControl(R.id.widget_favorite, if (favoriteEnabled) broadcast(PlaybackWidgetProvider.FAVORITE) else null)
        }
        manager.updateAppWidget(component, views)
    }

    private fun openQueue(): PendingIntent = PendingIntent.getActivity(
        app, 1,
        Intent(app, WidgetPlatformActivity::class.java).setAction(WidgetPlatformActivity.PLAYLIST),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun RemoteViews.bindControl(id: Int, command: PendingIntent?) {
        setInt(id, "setImageAlpha", if (command == null) 100 else 255)
        // A null intent drops the previous click target, so a stale view cannot fire it.
        setOnClickPendingIntent(id, command)
    }

    private companion object {
        const val COVER_PIXELS = 256
        const val COVER_DP = 58
        const val COVER_RADIUS_DP = 12
    }
}
