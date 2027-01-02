package io.github.currencortex.music.data.settings

import io.github.currencortex.music.data.profile.BannerCrop
import io.github.currencortex.music.data.profile.BannerTrimSelection

// Launch settings store a fraction of the available overflow. BannerCrop uses image coordinates.
internal fun LaunchMedia.transformCrop(
    viewWidth: Float, viewHeight: Float, panX: Float, panY: Float, factor: Float, focusX: Float, focusY: Float,
): LaunchMedia {
    if (viewWidth <= 0 || viewHeight <= 0 || width <= 0 || height <= 0 || !factor.isFinite()) return this
    val aspect = viewWidth / viewHeight
    val ratio = width.toFloat() / height / aspect
    val sx = maxOf(1f, ratio)
    val sy = maxOf(1f, 1f / ratio)
    fun center(pos: Float, scale: Float) = .5f + (pos - .5f) * (1f - 1f / scale)
    val crop = BannerCrop(zoom, center(x, sx * zoom), center(y, sy * zoom)).transform(
        width, height, viewWidth, viewHeight, aspect, panX, panY,
        (zoom * factor).coerceIn(1f, 4f) / zoom, focusX, focusY)
    fun position(center: Float, scale: Float) = if (scale <= 1.00001f) .5f
        else (.5f + (center - .5f) / (1f - 1f / scale)).coerceIn(0f, 1f)
    return copy(zoom = crop.zoom, x = position(crop.centerX, sx * crop.zoom), y = position(crop.centerY, sy * crop.zoom))
}

internal fun LaunchMedia.detailWindow(): BannerTrimSelection {
    val span = minOf(duration, maxOf(3000L, length * 2))
    val left = (start - (span - length) / 2).coerceIn(0L, duration - span)
    return BannerTrimSelection(left, left + span)
}
