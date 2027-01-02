package io.github.currencortex.music.feature.style

import android.graphics.Bitmap
import android.graphics.Color
import coil3.asImage
import org.junit.Assert.assertEquals
import org.junit.Test

class StyleArtworkTest {
    @Test fun samplesIncludeBothHalvesOfLargeArtwork() {
        val bitmap = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        for (y in 0 until 64) for (x in 0 until 64) bitmap.setPixel(x, y, Color.RED)
        val samples = requireNotNull(bitmap.asImage().artworkSamples(32))
        assertEquals(32 * 32, samples.size)
        assertEquals(Color.RED, samples.first())
        assertEquals(Color.BLUE, samples.last())
    }
}
