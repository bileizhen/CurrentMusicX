package io.github.currencortex.music.feature.mv

import android.content.Context
import android.graphics.*
import io.github.currencortex.music.ui.component.blurBackgroundPixels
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
    internal var backdropFill = false
    private var autoCrop = true
    private var framing: MvFraming? = null
    private var contentFrame: AspectRatioFrameLayout? = null
    private var videoAspect = 0f
    private val geometry = Matrix()

    // Sample only the already rendered texture, never open a second decoder.
    private val wash = Paint(Paint.FILTER_BITMAP_FLAG)
    private val target = Rect()
    private val sample by lazy { Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888) }
    private val colors = IntArray(40 * 40)
    private val veil by lazy { Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888) }
    private val from = IntArray(1600)
    private val to = IntArray(1600)
    private val pixels = IntArray(1600)
    private val mask = IntArray(1600)
    private var maskFraction = 0f
    private var edges = MvResidualEdges()
    private var ready = false
    private var lastWeight = -1
    private var transitionMs = 1L
    private var sampledAt = 0L
    private var rendered = false
    private var checks = 0
    private var consensus = MvBlackBarConsensus()
    private var fallback: MvFraming? = null
    private fun canProbe() = backdropFill && rendered && framing == null && fallback == null &&
        videoAspect > 0f && checks < 6 && isShown && windowVisibility == VISIBLE
    private val refresh = object : Runnable {
        override fun run() {
            val texture = videoSurfaceView as? TextureView ?: return
            if ((!needsFill() && !canProbe()) || !texture.isAvailable) return
            val frame = try { texture.getBitmap(sample) } catch (_: IllegalStateException) { null }
            if (frame != null) {
                frame.getPixels(colors, 0, 40, 0, 0, 40, 40)
                if (canProbe()) {
                    checks++
                    val bars = consensus.add(detectMvBlackBars(colors, 40, 40))
                    if (bars != null) {
                        fallback = MvFraming(bars, videoAspect)
                        applyCrop()
                        return
                    }
                }
                if (!needsFill()) {
                    if (canProbe() && player?.isPlaying == true) postDelayed(this, 350)
                    return
                }
                val oldTop = edges.top
                val oldBottom = edges.bottom
                edges.update(colors)
                if (edges.top != oldTop || edges.bottom != oldBottom) maskFraction = 0f
                val next = blurBackgroundPixels(colors, 40, 40, 7)
                val now = android.os.SystemClock.uptimeMillis()
                val weight = blendWeight(now)
                for (i in next.indices) {
                    from[i] = if (ready) mvInterpolate(from[i], to[i], weight) else next[i]
                    to[i] = if (ready) mvTintTarget(from[i], next[i]) else next[i]
                }
                transitionMs = if (canProbe()) 300L else 600L
                sampledAt = now
                lastWeight = -1
                ready = true
                invalidate()
            }
            if (player?.isPlaying == true) postDelayed(this, if (canProbe()) 300 else 600)
        }
    }

    private fun blendWeight(now: Long): Int {
        val t = ((now - sampledAt).toFloat() / transitionMs).coerceIn(0f, 1f)
        return (256f * t * t * (3f - 2f * t)).toInt()
    }

    private fun needsFill(): Boolean {
        val texture = videoSurfaceView ?: return false
        return backdropFill && autoCrop && rendered && isShown && windowVisibility == VISIBLE &&
            texture.width > 0 && texture.height > 0 &&
            (texture.width + 2 < width || texture.height + 2 < height)
    }

    private fun updateFill(clear: Boolean = false) {
        removeCallbacks(refresh)
        if (clear) {
            rendered = false
            ready = false
            edges = MvResidualEdges()
            maskFraction = 0f
            fallback = null
            checks = 0
            consensus = MvBlackBarConsensus()
            invalidate()
        }
        if ((needsFill() || canProbe()) && (!ready || player?.isPlaying == true)) post(refresh)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!ready || !needsFill()) return
        val fraction = (videoSurfaceView?.height ?: return).toFloat() / height.coerceAtLeast(1)
        if (maskFraction != fraction) {
            maskFraction = fraction
            for (i in mask.indices) {
                mask[i] = mvEdgeOpacity((i % 40 + .5f) / 40, (i / 40 + .5f) / 40, fraction, edges.top, edges.bottom) shl 24
            }
            lastWeight = -1
        }
        val weight = blendWeight(android.os.SystemClock.uptimeMillis())
        if (weight != lastWeight) {
            for (i in pixels.indices) pixels[i] = mask[i] or mvInterpolate(from[i], to[i], weight)
            veil.setPixels(pixels, 0, 40, 0, 0, 40, 40)
            lastWeight = weight
        }
        target.set(0, 0, width, height)
        canvas.drawBitmap(veil, null, target, wash)
        if (weight < 256 && player?.isPlaying == true) postInvalidateDelayed(33)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(refresh)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (rendered) updateFill()
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() { rendered = true; updateFill() }
        override fun onIsPlayingChanged(isPlaying: Boolean) { updateFill() }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) updateFill(true)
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
        updateFill(true)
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
        val crop = (framing ?: fallback)?.takeIf { autoCrop }
        val bars = crop?.bars
        val aspect = crop?.croppedAspectRatio ?: videoAspect
        // Keep the original zoom for normal videos. Bound the crop for letterboxed ultrawide footage.
        val display = width.toFloat() / height.coerceAtLeast(1)
        // Once bars are measured, crop them decisively. The FIT fallback is only for
        // unmeasured ultra-wide streams, otherwise it can reintroduce the bars.
        val soften = backdropFill && bars == null && aspect > display * 1.26f && display > 0f
        if (backdropFill) {
            val mode = if (soften) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            if (resizeMode != mode) resizeMode = mode
        }
        // Zoom inside a viewport-sized texture instead of allocating an ultrawide surface.
        val frameAspect = when {
            soften -> minOf(aspect, display / .61f)
            backdropFill && bars != null && aspect > display && display > 0f -> display
            else -> aspect
        }
        super.onContentAspectRatioChanged(contentFrame, frameAspect)
        val texture = videoSurfaceView as? TextureView ?: return
        geometry.reset()
        if (bars != null || soften) {
            val sx = (if (frameAspect > 0f) aspect / frameAspect else 1f) / (bars?.width ?: 1f)
            geometry.setScale(sx, 1f / (bars?.height ?: 1f), texture.width / 2f, texture.height / 2f)
        }
        texture.setTransform(geometry)
        updateFill()
        invalidate()
    }
}
