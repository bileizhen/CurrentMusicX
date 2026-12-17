package io.github.currencortex.music.feature.player

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.currencortex.music.data.settings.AppearanceSettings
import io.github.currencortex.music.feature.lyrics.data.LyricsSongSettings
import io.github.currencortex.music.ui.theme.LeiTheme
import org.junit.Rule
import org.junit.Test

class BiliSubtitlePanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun switchesAiLanguagesAndShowsEmptyStateWithoutMatching() {
        val languages = mutableStateOf(mapOf("ai-zh" to "中文", "ai-en" to "英语", "ai-ja" to "日语"))
        compose.setContent {
            var selected by remember { mutableStateOf("") }
            LeiTheme(AppearanceSettings()) {
                PlayerLyricsManagementPanel(
                    currentSource = "哔哩哔哩字幕", defaultSource = "哔哩哔哩字幕", automatic = false,
                    options = LyricsSongSettings(biliSubtitle = selected), blocked = false, offsetInput = "0",
                    loading = false, loadError = null, recoveryMessage = null, message = null,
                    messageError = false, canExport = false, onOffsetInput = {}, onOffsetStep = {},
                    onOffsetApply = {}, onOffsetReset = {}, onDefault = {}, onMatched = {}, onImported = {},
                    onReset = {}, onMatch = { error("unexpected matching") }, onImport = {},
                    onExportFia = {}, onExportLrc = {}, onClose = {},
                    biliLanguages = languages.value, onBiliLanguage = { selected = it })
            }
        }
        compose.onNodeWithTag("lyrics_match_open").assertDoesNotExist()
        compose.onNodeWithTag("bili_subtitle_auto").assertIsSelected()
        compose.onNodeWithTag("bili_subtitle_ai-en").performClick().assertIsSelected()
        compose.onNodeWithTag("bili_subtitle_ai-ja").performClick().assertIsSelected()
        compose.onNodeWithTag("bili_subtitle_ai-en").assertIsNotSelected()
        compose.onNodeWithTag("bili_subtitle_auto").performClick()
        compose.runOnIdle { languages.value = emptyMap() }
        compose.onNodeWithText("暂无字幕").assertIsDisplayed()
        compose.onNodeWithTag("lyrics_match_open").assertDoesNotExist()
    }
}
