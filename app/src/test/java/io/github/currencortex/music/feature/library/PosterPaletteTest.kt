package io.github.currencortex.music.feature.library

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class PosterPaletteTest {
    @Test fun whiteTextHasContrastEvenOnBrightAndNeutralCovers() {
        for (rgb in listOf(0xffffffff,0xff000000,0xfffff000,0xff00ff00,0xff80ffff,0xff7a7a7a)) {
            val color = posterInk(posterSeed(IntArray(1024) { rgb.toInt() }))
            assertTrue(1.05f / (.05f + color.luminance()) >= 5f)
        }
    }

    @Test fun dominantHueSurvivesMixedAndMonochromeAreas() {
        val seed = posterSeed(IntArray(1024) { if (it < 250) 0xffff2211.toInt() else 0xffcccccc.toInt() })
        assertTrue(seed.red > seed.blue * 2)
        val blue = posterSeed(IntArray(1024) { 0xff1045fa.toInt() })
        assertTrue(blue.blue > blue.red * 2)
    }
}
