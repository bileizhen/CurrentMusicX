package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.settings.AppearanceSettings
import io.github.currencortex.music.data.settings.ThemeMode
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.ui.theme.LeiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LyricInlineSelectionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longPressPreselectsLineWithoutSeekingAndCancelRestoresLyrics() {
        val document = LyricsDocument(listOf(LyricLine(0L, 5000L, "风从海面吹来")))
        val position = androidx.compose.runtime.mutableStateOf(1000L)
        compose.setContent {
            LeiTheme(AppearanceSettings()) {
                LyricsScreen(document, position, { error("Long press must not seek") },
                    Modifier.fillMaxWidth().height(400.dp), playbackRunning = false)
            }
        }
        val line = compose.onNodeWithTag("lyric_line_0")
        line.performTouchInput { longClick() }
        compose.onNodeWithTag("select_lyric_0").assertIsOn()
        compose.onNodeWithTag("share_selected_lyrics").assertDoesNotExist()
        compose.onNodeWithTag("copy_selected_lyrics").assertIsEnabled()
        compose.onNodeWithText("取消").performClick()
        line.assertIsDisplayed()
    }

    @Test fun lightArtwork() = verifySelection(ThemeMode.LIGHT, Color.White)
    @Test fun darkArtwork() = verifySelection(ThemeMode.DARK, Color.Black)

    private fun verifySelection(mode: ThemeMode, background: Color) {
        val lines = listOf("风从海面吹来", "灯塔亮了起来", "远处的船慢慢靠岸", "夜色落在窗台")
        val document = LyricsDocument((lines + listOf("明天去看海", "等一场雨停", "云散之后")).mapIndexed { i, text ->
            LyricLine(i * 1000L, (i + 1) * 1000L, text, translation = "第 ${i + 1} 句译文")
        })
        var shared = emptyList<String>()
        var closed = false
        compose.setContent {
            LeiTheme(AppearanceSettings(themeMode = mode)) {
                LyricInlineSelection(document, 1, true, Modifier.fillMaxWidth().height(460.dp).background(background).padding(16.dp),
                    true, { shared = it }, { closed = true })
            }
        }
        fun row(i: Int) = compose.onNodeWithTag("select_lyric_$i").performScrollTo()
        val poster = compose.onNodeWithTag("share_selected_lyrics")
        val copy = compose.onNodeWithTag("copy_selected_lyrics")
        row(1).assertIsOn()
        assertTextContrast(poster.assertIsEnabled())
        assertTextContrast(copy.assertIsEnabled())
        row(1).performClick()
        assertTextContrast(poster.assertIsNotEnabled())
        assertTextContrast(copy.assertIsNotEnabled())
        listOf(2, 0, 1).forEach { row(it).performClick() }
        row(3).performClick().assertIsOff()
        compose.onNodeWithTag("lyric_selection_count").assertTextEquals("已选 3/3")
        poster.performClick()
        compose.runOnIdle { assertEquals(lines.take(3), shared) }
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    private fun assertTextContrast(action: SemanticsNodeInteraction) {
        // Sample the label half only, excluding the icon and rounded corners.
        val pixels = action.captureToImage().toPixelMap()
        var darkest = 1f
        var brightest = 0f
        for (y in pixels.height / 4 until pixels.height * 3 / 4) {
            for (x in pixels.width / 2 until pixels.width * 9 / 10) {
                val luminance = pixels[x, y].luminance()
                darkest = minOf(darkest, luminance)
                brightest = maxOf(brightest, luminance)
            }
        }
        val ratio = (brightest + .05f) / (darkest + .05f)
        assertTrue("Label contrast $ratio", ratio >= 4.5f)
    }
}
