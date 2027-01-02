package io.github.currencortex.music.data.settings

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerCoverPreferenceTest {
    private val style = stringPreferencesKey("player_cover_style")

    @Test
    fun newInstallUsesConceptBeforeAndAfterLoadingPreferences() {
        assertEquals(PlayerCoverStyle.CONCEPT, AppearanceSettings().playerCoverStyle)
        assertEquals(PlayerCoverStyle.CONCEPT, SettingsPreferences.read(mutablePreferencesOf()).playerCoverStyle)
    }

    @Test
    fun upgradeUsesConceptAndPersistsItOnNextAppearanceEdit() {
        for (previous in PlayerCoverStyle.entries) {
            val prefs = mutablePreferencesOf(style to previous.name)
            val migrated = SettingsPreferences.read(prefs)
            assertEquals(PlayerCoverStyle.CONCEPT, migrated.playerCoverStyle)
            SettingsPreferences.write(prefs, migrated.copy(pureBlack = true))
            assertEquals(PlayerCoverStyle.CONCEPT.name, prefs[style])
        }
    }

    @Test
    fun manualSelectionSurvivesReloadAndFurtherEdits() {
        val prefs = mutablePreferencesOf(style to PlayerCoverStyle.CIRCLE.name)
        val migrated = SettingsPreferences.read(prefs)
        SettingsPreferences.write(prefs, migrated.copy(playerCoverStyle = PlayerCoverStyle.SQUARE))
        val restored = SettingsPreferences.read(prefs)
        assertEquals(PlayerCoverStyle.SQUARE, restored.playerCoverStyle)
        SettingsPreferences.write(prefs, restored.copy(pureBlack = true))
        assertEquals(PlayerCoverStyle.SQUARE, SettingsPreferences.read(prefs).playerCoverStyle)
    }
}
