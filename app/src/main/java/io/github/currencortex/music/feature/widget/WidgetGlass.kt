package io.github.currencortex.music.feature.widget

import android.graphics.Bitmap

// An opaque color field sampled from the current cover.
internal data class GlassPalette(val primary: Int, val secondary: Int, val tertiary: Int) {
    fun pixel(x: Double, y: Double): Int {
        val warm = (1 - x) * (1 - y * .35)
        val cool = x * (.5 + .5 * y)
        fun channel(shift: Int): Double =
            (secondary ushr shift and 255) * warm + (tertiary ushr shift and 255) * cool +
                (primary ushr shift and 255) * (1 - warm - cool)
        val r = channel(16); val g = channel(8); val b = channel(0)
        val luma = .213 * r + .715 * g + .072 * b
        val light = 76 + .13 * luma + 21 * y * (1 - x) + 6 * x
        fun frost(v: Double) = (light + .42 * (v - luma)).toInt().coerceIn(40, 126)
        return (255 shl 24) or (frost(r) shl 16) or (frost(g) shl 8) or frost(b)
    }

    fun bitmap(): Bitmap {
        val w = 64; val h = 32
        val colors = IntArray(w * h) { i -> pixel((i % w) / (w - 1.0), (i / w) / (h - 1.0)) }
        return Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
    }

    companion object { val Neutral = GlassPalette(0x666666, 0x666666, 0x666666) }
}

// Sample the displayed crop once per artwork, preserving broad left/right color differences.
// Weight chromatic regions above neutral lettering; ignore transparent rounded corners.
internal fun coverPalette(sample: (Int, Int) -> Int): GlassPalette? {
    fun region(first: Int, end: Int): Int? {
        var total = 0.0
        var red = 0.0; var green = 0.0; var blue = 0.0
        for (y in 0 until 16) for (x in first until end) {
            val c = sample(x, y)
            val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
            val weight = (c ushr 24) / 255.0 * (0.25 + (maxOf(r, g, b) - minOf(r, g, b)) / 96.0)
            total += weight
            red += weight * r; green += weight * g; blue += weight * b
        }
        if (total == 0.0) return null
        return ((red / total).toInt() shl 16) or ((green / total).toInt() shl 8) or (blue / total).toInt()
    }
    val all = region(0, 16) ?: return null
    return GlassPalette(all, region(0, 8) ?: all, region(8, 16) ?: all)
}
