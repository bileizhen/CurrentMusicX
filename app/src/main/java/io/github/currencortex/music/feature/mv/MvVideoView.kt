package io.github.currencortex.music.feature.mv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.AttributeSet
import android.view.TextureView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs

/** Inspects a few tiny copies of frames the existing decoder has already presented. */
@androidx.annotation.OptIn(UnstableApi::class)
class MvVideoView(context: Context, attrs: AttributeSet?) : PlayerView(context, attrs) {
    private var autoCrop = true
    private var consensus = MvBlackBarConsensus()
    private var crop: MvBlackBars? = null
    private var contentFrame: AspectRatioFrameLayout? = null
    private var videoAspect = 0f
    private var samples = 0
    private var lastSampleMs: Long? = null
    private var bitmap: Bitmap? = null
    private val pixels = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
    private val geometry = Matrix()
    private val surfaceLayoutListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyCrop() }
    internal var onCroppedAspectRatio: ((Float) -> Unit)? = null

    private val sample = Runnable { sampleFrame() }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) resetCrop()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) = resetCrop()
        override fun onRenderedFirstFrame() = scheduleSample()
        override fun onIsPlayingChanged(isPlaying: Boolean) = scheduleSample()
    }

    init { videoSurfaceView?.addOnLayoutChangeListener(surfaceLayoutListener) }

    override fun setPlayer(player: Player?) {
        if (player === this.player) return
        this.player?.removeListener(listener)
        videoAspect = 0f
        resetCrop(schedule = false)
        super.setPlayer(player)
        player?.addListener(listener)
        scheduleSample()
    }

    internal fun setAutoCrop(enabled: Boolean) {
        if (autoCrop == enabled) return
        autoCrop = enabled
        applyCrop()
        scheduleSample()
        if (!enabled) releaseBitmap()
    }

    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        this.contentFrame = contentFrame
        videoAspect = aspectRatio.takeIf { it.isFinite() && it > 0f } ?: 0f
        applyCrop()
    }

    private fun applyCrop() {
        val bars = crop.takeIf { autoCrop }
        val ratio = bars?.contentAspectRatio(videoAspect) ?: videoAspect
        super.onContentAspectRatioChanged(contentFrame, ratio)
        onCroppedAspectRatio?.invoke(if (bars == null) 0f else ratio)
        val texture = videoSurfaceView as? TextureView ?: return
        geometry.reset()
        if (bars != null) geometry.setScale(1f / bars.width, 1f / bars.height, texture.width / 2f, texture.height / 2f)
        texture.setTransform(geometry)
    }

    private fun resetCrop(schedule: Boolean = true) {
        removeCallbacks(sample)
        crop = null
        consensus = MvBlackBarConsensus()
        samples = 0
        lastSampleMs = null
        applyCrop()
        if (schedule) scheduleSample()
    }

    private fun scheduleSample() {
        removeCallbacks(sample)
        if (autoCrop && isAttachedToWindow && videoAspect > 0f &&
            player?.isPlaying == true && samples < MAX_SAMPLES && crop == null
        ) {
            postDelayed(sample, SAMPLE_INTERVAL_MS)
        }
    }

    private fun sampleFrame() {
        val current = player?.takeIf { it.isPlaying } ?: return
        val texture = videoSurfaceView as? TextureView ?: return
        val position = current.currentPosition
        if (lastSampleMs?.let { abs(position - it) < MIN_SAMPLE_DISTANCE_MS } == true) {
            scheduleSample()
            return
        }
        samples++
        if (texture.isAvailable && texture.width > 0 && texture.height > 0) {
            val buffer = bitmap ?: Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888).also { bitmap = it }
            val frame = try { texture.getBitmap(buffer) } catch (_: IllegalStateException) { null }
            if (frame != null) {
                lastSampleMs = position
                frame.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
                crop = consensus.add(detectMvBlackBars(pixels, SAMPLE_SIZE, SAMPLE_SIZE))
                if (crop != null) applyCrop()
            }
        }
        if (crop != null || samples >= MAX_SAMPLES) releaseBitmap() else scheduleSample()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scheduleSample()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(sample)
        releaseBitmap()
        super.onDetachedFromWindow()
    }

    private fun releaseBitmap() {
        bitmap?.recycle()
        bitmap = null
    }
}

private const val SAMPLE_SIZE = 96
private const val MAX_SAMPLES = 12
private const val SAMPLE_INTERVAL_MS = 650L
private const val MIN_SAMPLE_DISTANCE_MS = 250L
