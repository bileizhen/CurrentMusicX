package io.github.currencortex.music.core.media

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.session.SessionCommand
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import io.github.currencortex.music.MainActivity
import io.github.currencortex.music.R
import io.github.currencortex.music.data.settings.NotificationPlayerStyle
import io.github.currencortex.music.ui.theme.MusicTextFormat
import kotlin.math.min

/**
 * Renders CurrentMusicX playback notifications in either:
 * - [NotificationPlayerStyle.SYSTEM]: native Android MediaStyle with compact actions and Favorite button.
 * - [NotificationPlayerStyle.CUSTOM]: DecoratedCustomViewStyle with direct collapsed skip/favorite buttons
 *   and evenly spaced expanded controls (avoiding OEM bottom-left MediaStyle crowding).
 */
@OptIn(UnstableApi::class)
internal class MusicNotificationProvider(
    private val context: Context,
    private val styleProvider: () -> NotificationPlayerStyle,
    private val favoriteStateProvider: () -> NotificationFavoriteState,
    private val desktopLyricsEnabledProvider: () -> Boolean,
    private val canDrawOverlaysProvider: () -> Boolean = { Settings.canDrawOverlays(context) },
    private val overlayPermissionIntentProvider: () -> PendingIntent = {
        buildOverlayPermissionPendingIntent(context)
    },
) : MediaNotification.Provider {

    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private var pendingArtwork: PendingArtworkCallback? = null
    private var cachedArtworkKey: ArtworkKey? = null
    private var cachedSquareArtwork: Bitmap? = null
    private var cachedRoundedArtwork: Bitmap? = null

    private data class ArtworkKey(val uri: Uri?, val hash: Int)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
        MediaNotification.Provider.NotificationChannelInfo(CHANNEL_ID, CHANNEL_NAME)

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = false

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        ensureChannel()
        val player = mediaSession.player
        val metadata = if (player.isCommandAvailable(Player.COMMAND_GET_METADATA)) {
            player.mediaMetadata
        } else {
            MediaMetadata.EMPTY
        }
        val artworkKey = metadata.toArtworkKey()
        var squareArtwork = cachedSquareArtwork.takeIf { artworkKey != null && artworkKey == cachedArtworkKey }
        var roundedArtwork = cachedRoundedArtwork.takeIf { artworkKey != null && artworkKey == cachedArtworkKey }

        pendingArtwork?.discard()
        pendingArtwork = null

        if (artworkKey != null && squareArtwork == null) {
            val future = mediaSession.bitmapLoader.loadBitmapFromMetadata(metadata)
            if (future != null) {
                if (future.isDone) {
                    val loaded = runCatching { Futures.getDone(future) }.getOrNull()
                    if (loaded != null) {
                        val prepared = prepareArtwork(artworkKey, loaded)
                        squareArtwork = prepared.first
                        roundedArtwork = prepared.second
                    }
                } else {
                    val callback = PendingArtworkCallback(
                        artworkKey = artworkKey,
                        onLoaded = { bitmap ->
                            val prepared = prepareArtwork(artworkKey, bitmap)
                            val updated = buildNotification(
                                mediaSession = mediaSession,
                                actionFactory = actionFactory,
                                squareArtwork = prepared.first,
                                roundedArtwork = prepared.second,
                            )
                            onNotificationChangedCallback.onNotificationChanged(
                                MediaNotification(NOTIFICATION_ID, updated)
                            )
                        },
                    )
                    pendingArtwork = callback
                    Futures.addCallback(future, callback, ContextCompat.getMainExecutor(context))
                }
            }
        }

        val notification = buildNotification(
            mediaSession = mediaSession,
            actionFactory = actionFactory,
            squareArtwork = squareArtwork,
            roundedArtwork = roundedArtwork,
        )
        return MediaNotification(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory,
        squareArtwork: Bitmap?,
        roundedArtwork: Bitmap?,
    ): android.app.Notification {
        val player = mediaSession.player
        val commands = player.availableCommands
        val metadata = if (commands.contains(Player.COMMAND_GET_METADATA)) {
            player.mediaMetadata
        } else {
            MediaMetadata.EMPTY
        }
        val title = (metadata.title?.takeIf { it.isNotBlank() }
            ?: metadata.displayTitle?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.app_name)).toString().trim()
        val subtitle = (metadata.artist?.takeIf { it.isNotBlank() }
            ?: metadata.subtitle?.takeIf { it.isNotBlank() }
            ?: "").toString().trim()
        val album = metadata.albumTitle?.takeIf { it.isNotBlank() }?.toString()?.trim().orEmpty()
        val compactSubtitle = MusicTextFormat.joinMetadata(subtitle, album.takeIf { subtitle.isBlank() })
        val showPause = !Util.shouldShowPlayButton(player, mediaSession.showPlayButtonIfPlaybackIsSuppressed)
        val favorite = favoriteStateProvider()
        val desktopLyricsEnabled = desktopLyricsEnabledProvider()
        val canPrev = commands.containsAny(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        val canPlayPause = commands.contains(Player.COMMAND_PLAY_PAUSE)
        val canNext = commands.containsAny(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText(album.takeIf { it.isNotBlank() })
            .setContentIntent(mediaSession.sessionActivity)
            .setDeleteIntent(actionFactory.createNotificationDismissalIntent(mediaSession))
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(showPause)

        if (squareArtwork != null) {
            builder.setLargeIcon(squareArtwork)
        }

        return when (styleProvider()) {
            NotificationPlayerStyle.SYSTEM -> buildSystemNotification(
                builder = builder,
                mediaSession = mediaSession,
                actionFactory = actionFactory,
                showPause = showPause,
                canPrev = canPrev,
                canPlayPause = canPlayPause,
                canNext = canNext,
                favorite = favorite,
                desktopLyricsEnabled = desktopLyricsEnabled,
            )
            NotificationPlayerStyle.CUSTOM -> buildCustomNotification(
                builder = builder,
                mediaSession = mediaSession,
                actionFactory = actionFactory,
                title = title,
                subtitle = subtitle,
                compactSubtitle = compactSubtitle,
                album = album,
                showPause = showPause,
                canPrev = canPrev,
                canPlayPause = canPlayPause,
                canNext = canNext,
                favorite = favorite,
                desktopLyricsEnabled = desktopLyricsEnabled,
                roundedArtwork = roundedArtwork,
            )
        }
    }

    private fun buildSystemNotification(
        builder: NotificationCompat.Builder,
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory,
        showPause: Boolean,
        canPrev: Boolean,
        canPlayPause: Boolean,
        canNext: Boolean,
        favorite: NotificationFavoriteState,
        desktopLyricsEnabled: Boolean,
    ): android.app.Notification {
        val compactIndices = ArrayList<Int>(3)
        var actionIndex = 0

        if (canPrev) {
            builder.addAction(
                actionFactory.createMediaAction(
                    mediaSession,
                    IconCompat.createWithResource(context, R.drawable.player_symbol_skip_previous_fill1),
                    "上一首",
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                )
            )
            compactIndices += actionIndex++
        }

        if (canPlayPause) {
            builder.addAction(
                actionFactory.createMediaAction(
                    mediaSession,
                    IconCompat.createWithResource(
                        context,
                        if (showPause) R.drawable.player_symbol_pause_fill1 else R.drawable.player_symbol_play_arrow_fill1,
                    ),
                    if (showPause) "暂停" else "播放",
                    Player.COMMAND_PLAY_PAUSE,
                )
            )
            compactIndices += actionIndex++
        }

        if (canNext) {
            builder.addAction(
                actionFactory.createMediaAction(
                    mediaSession,
                    IconCompat.createWithResource(context, R.drawable.player_symbol_skip_next_fill1),
                    "下一首",
                    Player.COMMAND_SEEK_TO_NEXT,
                )
            )
            compactIndices += actionIndex++
        }

        if (favorite.supported) {
            builder.addAction(
                actionFactory.createCustomActionFromCustomCommandButton(
                    mediaSession,
                    buildFavoriteCommandButton(favorite),
                )
            )
            actionIndex++
        }

        builder.addAction(
            buildDesktopLyricsSystemAction(
                mediaSession = mediaSession,
                actionFactory = actionFactory,
                desktopLyricsEnabled = desktopLyricsEnabled,
            )
        )
        actionIndex++

        val mediaStyle = MediaStyleNotificationHelper.MediaStyle(mediaSession)
        if (compactIndices.isNotEmpty()) {
            mediaStyle.setShowActionsInCompactView(*compactIndices.take(3).toIntArray())
        }
        builder.setStyle(mediaStyle)
        return builder.build()
    }

    private fun buildDesktopLyricsSystemAction(
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory,
        desktopLyricsEnabled: Boolean,
    ): NotificationCompat.Action =
        if (needsDesktopLyricsOverlayPermission(desktopLyricsEnabled, canDrawOverlaysProvider())) {
            NotificationCompat.Action.Builder(
                IconCompat.createWithResource(context, R.drawable.ic_notification_lyrics_off),
                "开启桌面歌词",
                overlayPermissionIntentProvider(),
            ).build()
        } else {
            actionFactory.createCustomActionFromCustomCommandButton(
                mediaSession,
                buildDesktopLyricsCommandButton(desktopLyricsEnabled),
            )
        }

    private fun buildDesktopLyricsPendingIntent(
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory,
        desktopLyricsEnabled: Boolean,
    ): PendingIntent? =
        if (needsDesktopLyricsOverlayPermission(desktopLyricsEnabled, canDrawOverlaysProvider())) {
            overlayPermissionIntentProvider()
        } else {
            actionFactory.createCustomActionFromCustomCommandButton(
                mediaSession,
                buildDesktopLyricsCommandButton(desktopLyricsEnabled),
            ).actionIntent
        }

    private fun buildCustomNotification(
        builder: NotificationCompat.Builder,
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory,
        title: CharSequence,
        subtitle: CharSequence,
        compactSubtitle: CharSequence,
        album: String,
        showPause: Boolean,
        canPrev: Boolean,
        canPlayPause: Boolean,
        canNext: Boolean,
        favorite: NotificationFavoriteState,
        desktopLyricsEnabled: Boolean,
        roundedArtwork: Bitmap?,
    ): android.app.Notification {
        val prevIntent = if (canPrev) {
            actionFactory.createMediaActionPendingIntent(mediaSession, Player.COMMAND_SEEK_TO_PREVIOUS)
        } else null
        val playPauseIntent = if (canPlayPause) {
            actionFactory.createMediaActionPendingIntent(mediaSession, Player.COMMAND_PLAY_PAUSE)
        } else null
        val nextIntent = if (canNext) {
            actionFactory.createMediaActionPendingIntent(mediaSession, Player.COMMAND_SEEK_TO_NEXT)
        } else null
        val favoriteIntent = if (favorite.supported) {
            actionFactory.createCustomActionFromCustomCommandButton(
                mediaSession,
                buildFavoriteCommandButton(favorite),
            ).actionIntent
        } else null
        val lyricsIntent = buildDesktopLyricsPendingIntent(
            mediaSession = mediaSession,
            actionFactory = actionFactory,
            desktopLyricsEnabled = desktopLyricsEnabled,
        )

        val iconColor = ContextCompat.getColor(context, R.color.notification_player_icon)
        val favoriteColor = if (favorite.liked) {
            ContextCompat.getColor(context, R.color.notification_player_favorite_active)
        } else {
            iconColor
        }
        val playPauseIconRes = if (showPause) {
            R.drawable.player_symbol_pause_fill1
        } else {
            R.drawable.player_symbol_play_arrow_fill1
        }
        val favoriteIconRes = if (favorite.liked) {
            R.drawable.player_symbol_favorite_fill1
        } else {
            R.drawable.player_symbol_favorite
        }
        val lyricsIconRes = if (desktopLyricsEnabled) {
            R.drawable.ic_notification_lyrics_on
        } else {
            R.drawable.ic_notification_lyrics_off
        }

        fun populate(views: RemoteViews, expanded: Boolean) {
            val rowSubtitle = if (expanded) subtitle else compactSubtitle
            views.setTextViewText(R.id.notification_title, title)
            views.setTextViewText(R.id.notification_subtitle, rowSubtitle)
            views.setViewVisibility(
                R.id.notification_subtitle,
                if (rowSubtitle.isBlank()) View.GONE else View.VISIBLE,
            )
            if (expanded) {
                views.setTextViewText(R.id.notification_album, album)
                views.setViewVisibility(
                    R.id.notification_album,
                    if (album.isBlank()) View.GONE else View.VISIBLE,
                )
            }
            if (roundedArtwork != null) {
                views.setImageViewBitmap(R.id.notification_cover, roundedArtwork)
            } else {
                views.setImageViewResource(R.id.notification_cover, R.drawable.ic_notification_cover_fallback)
            }

            if (favorite.supported && favoriteIntent != null) {
                if (expanded) views.setViewVisibility(R.id.notification_favorite_slot, View.VISIBLE)
                views.setViewVisibility(R.id.notification_favorite, View.VISIBLE)
                views.setImageViewResource(R.id.notification_favorite, favoriteIconRes)
                views.setInt(R.id.notification_favorite, "setColorFilter", favoriteColor)
                views.setContentDescription(R.id.notification_favorite, if (favorite.liked) "取消收藏" else "收藏")
                views.setOnClickPendingIntent(R.id.notification_favorite, favoriteIntent)
            } else {
                if (expanded) views.setViewVisibility(R.id.notification_favorite_slot, View.GONE)
                views.setViewVisibility(R.id.notification_favorite, View.GONE)
            }

            if (prevIntent != null) {
                if (expanded) views.setViewVisibility(R.id.notification_prev_slot, View.VISIBLE)
                views.setViewVisibility(R.id.notification_prev, View.VISIBLE)
                views.setInt(R.id.notification_prev, "setColorFilter", iconColor)
                views.setOnClickPendingIntent(R.id.notification_prev, prevIntent)
            } else {
                if (expanded) views.setViewVisibility(R.id.notification_prev_slot, View.GONE)
                views.setViewVisibility(R.id.notification_prev, View.GONE)
            }

            if (playPauseIntent != null) {
                if (expanded) views.setViewVisibility(R.id.notification_play_pause_slot, View.VISIBLE)
                views.setViewVisibility(R.id.notification_play_pause, View.VISIBLE)
                views.setImageViewResource(R.id.notification_play_pause, playPauseIconRes)
                views.setInt(R.id.notification_play_pause, "setColorFilter", iconColor)
                views.setContentDescription(R.id.notification_play_pause, if (showPause) "暂停" else "播放")
                views.setOnClickPendingIntent(R.id.notification_play_pause, playPauseIntent)
            } else {
                if (expanded) views.setViewVisibility(R.id.notification_play_pause_slot, View.GONE)
                views.setViewVisibility(R.id.notification_play_pause, View.GONE)
            }

            if (nextIntent != null) {
                if (expanded) views.setViewVisibility(R.id.notification_next_slot, View.VISIBLE)
                views.setViewVisibility(R.id.notification_next, View.VISIBLE)
                views.setInt(R.id.notification_next, "setColorFilter", iconColor)
                views.setOnClickPendingIntent(R.id.notification_next, nextIntent)
            } else {
                if (expanded) views.setViewVisibility(R.id.notification_next_slot, View.GONE)
                views.setViewVisibility(R.id.notification_next, View.GONE)
            }

            if (expanded) {
                views.setViewVisibility(R.id.notification_lyrics_slot, View.VISIBLE)
                views.setViewVisibility(R.id.notification_lyrics, View.VISIBLE)
                views.setImageViewResource(R.id.notification_lyrics, lyricsIconRes)
                views.setInt(R.id.notification_lyrics, "setColorFilter", iconColor)
                views.setContentDescription(
                    R.id.notification_lyrics,
                    if (desktopLyricsEnabled) "关闭桌面歌词" else "开启桌面歌词",
                )
                views.setOnClickPendingIntent(R.id.notification_lyrics, lyricsIntent)
            }
        }

        val compactViews = RemoteViews(context.packageName, R.layout.notification_player_compact).also {
            populate(it, expanded = false)
        }
        val expandedViews = RemoteViews(context.packageName, R.layout.notification_player_expanded).also {
            populate(it, expanded = true)
        }

        builder
            .setStyle(MediaStyleNotificationHelper.DecoratedMediaCustomViewStyle(mediaSession))
            .addExtras(
                Bundle().apply {
                    // Media3's DecoratedMediaCustomViewStyle helper omits the platform MediaSession token;
                    // attach it explicitly so SystemUI media carousel and lockscreen controls stay linked.
                    putParcelable(android.app.Notification.EXTRA_MEDIA_SESSION, mediaSession.platformToken)
                }
            )
            .setCustomContentView(compactViews)
            .setCustomBigContentView(expandedViews)
        return builder.build()
    }

    private fun ensureChannel() {
        val existing = notificationManager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun prepareArtwork(key: ArtworkKey, raw: Bitmap): Pair<Bitmap, Bitmap> {
        val square = centerCropSquare(raw, MAX_ARTWORK_PX)
        val rounded = roundCorners(square, square.width * 0.16f)
        cachedArtworkKey = key
        cachedSquareArtwork = square
        cachedRoundedArtwork = rounded
        return square to rounded
    }

    private fun MediaMetadata.toArtworkKey(): ArtworkKey? {
        val uri = artworkUri
        val bytes = artworkData
        if (uri == null && bytes == null) return null
        return ArtworkKey(uri, bytes?.contentHashCode() ?: 0)
    }

    private class PendingArtworkCallback(
        private val artworkKey: ArtworkKey,
        private val onLoaded: (Bitmap) -> Unit,
    ) : FutureCallback<Bitmap?> {
        private var discarded = false
        fun discard() { discarded = true }
        override fun onSuccess(result: Bitmap?) {
            if (!discarded && result != null) onLoaded(result)
        }
        override fun onFailure(t: Throwable) = Unit
    }

    companion object {
        const val CHANNEL_ID = "currentmusic_playback"
        const val CHANNEL_NAME = "音乐播放"
        const val NOTIFICATION_ID = 1001
        private const val REQUEST_CODE_OVERLAY_PERMISSION = 1002
        private const val MAX_ARTWORK_PX = 256

        fun buildFavoriteCommandButton(state: NotificationFavoriteState): CommandButton =
            CommandButton.Builder(
                if (state.liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
            )
                .setSessionCommand(SessionCommand(MusicService.TOGGLE_FAVORITE, Bundle.EMPTY))
                .setDisplayName(if (state.liked) "取消收藏" else "收藏")
                .setCustomIconResId(
                    if (state.liked) R.drawable.player_symbol_favorite_fill1 else R.drawable.player_symbol_favorite
                )
                .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .setEnabled(!state.busy)
                .build()

        fun buildDesktopLyricsCommandButton(enabled: Boolean): CommandButton =
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setSessionCommand(SessionCommand(MusicService.TOGGLE_DESKTOP_LYRICS, Bundle.EMPTY))
                .setDisplayName(if (enabled) "关闭桌面歌词" else "开启桌面歌词")
                .setCustomIconResId(
                    if (enabled) R.drawable.ic_notification_lyrics_on else R.drawable.ic_notification_lyrics_off
                )
                .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()

        internal fun buildOverlayPermissionPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_REQUEST_DESKTOP_LYRICS_OVERLAY
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            return PendingIntent.getActivity(
                context,
                REQUEST_CODE_OVERLAY_PERMISSION,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        internal fun centerCropSquare(source: Bitmap, maxSize: Int): Bitmap {
            val side = min(source.width, source.height).coerceAtLeast(1)
            val left = (source.width - side) / 2
            val top = (source.height - side) / 2
            val target = min(side, maxSize).coerceAtLeast(1)
            val output = createBitmap(target, target)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, Rect(left, top, left + side, top + side), Rect(0, 0, target, target), paint)
            return output
        }

        internal fun roundCorners(source: Bitmap, radiusPx: Float): Bitmap {
            val output = createBitmap(source.width, source.height)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val rect = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
            canvas.drawRoundRect(rect, radiusPx, radiusPx, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(source, 0f, 0f, paint)
            return output
        }
    }
}

internal fun needsDesktopLyricsOverlayPermission(
    desktopLyricsEnabled: Boolean,
    canDrawOverlays: Boolean,
): Boolean = !desktopLyricsEnabled && !canDrawOverlays
