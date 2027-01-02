package io.github.currencortex.music.feature.mv

// Track bars left inside the transformed 40 × 40 texture, independently of source cropping.
internal class MvResidualEdges {
    var top = 0
        private set
    var bottom = 0
        private set
    private var initialized = false
    private var candidate = -1
    private var hits = 0

    fun update(colors: IntArray) {
        fun depth(first: Int, step: Int): Int {
            for (row in 0..15) {
                val start = (first + row * step) * 40
                var lit = 0
                for (i in start until start + 40) {
                    val rgb = colors[i]
                    if (maxOf(rgb and 255, (rgb ushr 8) and 255, (rgb ushr 16) and 255) > 28 &&
                        ++lit >= 6) return row
                }
            }
            return -1
        }
        val a = depth(0, 1)
        val b = depth(39, -1)
        // Ignore black fades. Require repeated evidence before moving an established edge.
        if (a >= 0 && b >= 0 && a + b <= 28) {
            val key = a * 40 + b
            hits = if (candidate == key) hits + 1 else 1
            candidate = key
            if (!initialized || hits >= (if (a + b > top + bottom) 2 else 4)) {
                top = a
                bottom = b
                initialized = true
            }
        }
        // Extend actual picture colors into the blur kernel instead of averaging in black.
        for (row in 0 until top) colors.copyInto(colors, row * 40, top * 40, (top + 1) * 40)
        val last = 39 - bottom
        for (row in last + 1..39) colors.copyInto(colors, row * 40, last * 40, (last + 1) * 40)
    }
}

/** The mask is already opaque before the texture ends, including the sampling margin. */
internal fun mvEdgeOpacity(x: Float, y: Float, videoFraction: Float, top: Int = 0, bottom: Int = 0): Int {
    val row = .5f + (y - .5f) / videoFraction.coerceIn(.01f, 1f)
    val depth = minOf(row - top / 40f, 1f - bottom / 40f - row) / (1f - (top + bottom) / 40f)
    val side = (x - .5f) * 2f
    val t = ((depth - .075f - .055f * side * side) / .29f).coerceIn(0f, 1f)
    return (255f * (1f - t * t * (3f - 2f * t))).toInt()
}

// Low-pass and limit individual scene cuts so a brief flash cannot recolor both edges.
internal fun mvTintTarget(old: Int, sample: Int): Int {
    fun channel(shift: Int): Int {
        val a = (old ushr shift) and 255
        val b = (sample ushr shift) and 255
        return a + ((b - a) * .38f).toInt().coerceIn(-29, 29)
    }
    return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

internal fun mvInterpolate(a: Int, b: Int, weight: Int): Int {
    val rb = (((a and 0xff00ff) * (256 - weight) + (b and 0xff00ff) * weight) ushr 8) and 0xff00ff
    val g = (((a and 0xff00) * (256 - weight) + (b and 0xff00) * weight) ushr 8) and 0xff00
    return rb or g
}
