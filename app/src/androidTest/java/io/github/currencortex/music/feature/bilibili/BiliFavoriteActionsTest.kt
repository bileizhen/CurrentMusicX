package io.github.currencortex.music.feature.bilibili

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.bilibili.BiliFolder
import io.github.currencortex.music.data.bilibili.BiliFolderSelection
import io.github.currencortex.music.data.settings.AppearanceSettings
import io.github.currencortex.music.ui.theme.LeiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BiliFavoriteActionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowFormKeepsBothActionsVisibleWithManyFolders() {
        val folders = BiliFolderSelection(1, (1L..30L).map { BiliFolder(it, "收藏夹$it", 0, false) })
        val results = mutableListOf<String>()
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<Long>()) }
            var name by remember { mutableStateOf<String?>(null) }
            LeiTheme(AppearanceSettings()) {
                Column(Modifier.width(280.dp).heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BiliFavoriteForm(folders, selected, name, false, { selected = it }, { name = it },
                        { results.add("cancel") }, { results.add(name ?: selected.joinToString()) })
                }
            }
        }
        val cancel = compose.onNodeWithTag("bili_favorite_cancel")
        val submit = compose.onNodeWithTag("bili_favorite_confirm")
        cancel.assertIsDisplayed()
        submit.assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithTag("collect_playlist_bilibili_1").assertIsDisplayed().performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(29)
        compose.onNodeWithTag("collect_playlist_bilibili_30").assertIsDisplayed().performClick()
        cancel.assertIsDisplayed()
        submit.assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("新建收藏夹").performClick()
        submit.assertIsDisplayed().assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("Live")
        submit.assertIsDisplayed().assertIsEnabled().performClick()
        cancel.assertIsDisplayed().performClick()
        cancel.performClick()
        compose.runOnIdle { assertEquals(listOf("1, 30", "Live", "cancel"), results) }
    }
}
