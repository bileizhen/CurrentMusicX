package io.github.currencortex.music.feature.mv

import android.content.Context
import android.graphics.Matrix
import android.util.AttributeSet
import android.view.TextureView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** Applies the crop already assigned to the media item before playback. */
@androidx.annotation.OptIn(UnstableApi::class)
class MvVideoView(context: Context, attrs: AttributeSet?) : PlayerView(context, attrs) {
    private var autoCrop = true
    private var framing: MvFraming? = null
    private var contentFrame: AspectRatioFrameLayout? = null
    private var videoAspect = 0f
    private val geometry = Matrix()

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            framing = mediaItem?.mvFraming()
            applyCrop()
        }
    }

    init {
        contentFrame = findViewById(androidx.media3.ui.R.id.exo_content_frame)
        videoSurfaceView?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyCrop() }
    }

    override fun setPlayer(player: Player?) {
        if (player === this.player) return
        this.player?.removeListener(listener)
        videoAspect = 0f
        framing = player?.currentMediaItem?.mvFraming()
        super.setPlayer(player)
        player?.addListener(listener)
        applyCrop()
    }

    internal fun setAutoCrop(enabled: Boolean) {
        if (autoCrop == enabled) return
        autoCrop = enabled
        applyCrop()
    }

    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        this.contentFrame = contentFrame
        videoAspect = aspectRatio
        framing = player?.currentMediaItem?.mvFraming()
        applyCrop()
    }

    private fun applyCrop() {
        val crop = framing?.takeIf { autoCrop }
        val bars = crop?.bars
        super.onContentAspectRatioChanged(contentFrame, crop?.croppedAspectRatio ?: videoAspect)
        val texture = videoSurfaceView as? TextureView ?: return
        geometry.reset()
        if (bars != null) {
            geometry.setScale(1f / bars.width, 1f / bars.height, texture.width / 2f, texture.height / 2f)
        }
        texture.setTransform(geometry)
    }
}
