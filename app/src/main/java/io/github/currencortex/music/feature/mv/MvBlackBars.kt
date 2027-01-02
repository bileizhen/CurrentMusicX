package io.github.currencortex.music.feature.mv

import kotlin.math.abs
import kotlin.math.min

/** A symmetric crop, expressed as the fraction to remove from each opposite edge. */
internal data class MvBlackBars(val horizontal: Float = 0f, val vertical: Float = 0f) {
    val width = 1f - 2f * horizontal
    val height = 1f - 2f * vertical
    fun contentAspectRatio(videoAspectRatio: Float): Float = videoAspectRatio * width / height
}

internal fun detectMvBlackBars(pixels: IntArray, width: Int, height: Int): MvBlackBars? {
    if (width < 24 || height < 24 || pixels.size.toLong() != width.toLong() * height) return null

    fun edge(axis: Int, cross: Int, pixel: (Int, Int) -> Int): Float {
        fun isBlack(rgb: Int): Boolean =
            (rgb and 0xFF) <= 24 && ((rgb shr 8) and 0xFF) <= 24 && ((rgb shr 16) and 0xFF) <= 24
        fun stripIsBlack(index: Int): Boolean {
            val dark = (0 until cross).count { isBlack(pixel(index, it)) }
            return dark * 100 >= cross * 97
        }

        // Scan nearly half the frame. Music videos often place 30–40% letterbox bars
        // inside a portrait player, so a quarter-frame cap silently misses them.
        val limit = (axis * .45f).toInt()
        val start = (0..limit).firstOrNull { !stripIsBlack(it) } ?: return 0f
        val end = (0..limit).firstOrNull { !stripIsBlack(axis - 1 - it) } ?: return 0f
        val depth = maxOf(start, end)
        if (min(start, end) < maxOf(3, axis / 25) || abs(start - end) > 2) return 0f

        // A dark scene or fade to black rarely has a clean, bright boundary at both edges.
        fun hasContent(index: Int): Boolean {
            val bright = (0 until cross).count {
                val rgb = pixel(index, it)
                maxOf(rgb and 0xFF, (rgb shr 8) and 0xFF, (rgb shr 16) and 0xFF) >= 55
            }
            return bright * 3 >= cross
        }
        if (hasContent(start + 1) && hasContent(axis - 2 - end)) {
            // Cover both edges after consensus, including sub-pixel rounding at the seam.
            return ((depth + .25f) / axis).coerceAtMost(.45f)
        }
        return 0f
    }

    val vertical = edge(height, width) { y, x -> pixels[y * width + x] }
    val horizontal = edge(width, height) { x, y -> pixels[y * width + x] }
    return if (horizontal > 0f || vertical > 0f) MvBlackBars(horizontal, vertical) else null
}

internal class MvBlackBarConsensus {
    private var candidate: MvBlackBars? = null
    private var samples = 0

    fun add(bars: MvBlackBars?): MvBlackBars? {
        val previous = candidate
        if (bars == null || previous == null ||
            abs(previous.horizontal - bars.horizontal) > 0.022f ||
            abs(previous.vertical - bars.vertical) > 0.022f ||
            (previous.horizontal == 0f) != (bars.horizontal == 0f) ||
            (previous.vertical == 0f) != (bars.vertical == 0f)
        ) {
            candidate = bars
            samples = if (bars == null) 0 else 1
            return null
        }
        val conservative = MvBlackBars(min(previous.horizontal, bars.horizontal), min(previous.vertical, bars.vertical))
        candidate = conservative
        return conservative.takeIf { ++samples >= 3 }
    }
}
