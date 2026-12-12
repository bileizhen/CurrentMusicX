package io.github.currencortex.music.data.roaming

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RoamingPreferencesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun freshStoreDefaultsNotRememberedAndDirectPlayEnabled() = runTest {
        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempFolder.root, "fresh.preferences_pb") },
        )
        val prefs = RoamingPreferences(store)
        val loaded = prefs.load(42L)
        assertEquals("DEFAULT", loaded.selection)
        assertFalse(loaded.remembered)
        assertTrue(loaded.directPlay)
    }

    @Test
    fun savesAndRestoresRememberedChoiceIncludingGuestUidZero() = runTest {
        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempFolder.root, "guest.preferences_pb") },
        )
        val prefs = RoamingPreferences(store)
        val saved = RoamingSettings(
            selection = "scene:112806",
            preload = false,
            restoreQueue = false,
            remembered = true,
            directPlay = false,
        )
        prefs.save(0L, saved)
        assertEquals(saved, prefs.load(0L))
    }

    @Test
    fun legacyNonDefaultChoiceIsTreatedAsRemembered() = runTest {
        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempFolder.root, "legacy.preferences_pb") },
        )
        store.edit { it[stringPreferencesKey("roaming.99.choice")] = "EXPLORE" }
        val loaded = RoamingPreferences(store).load(99L)
        assertEquals("EXPLORE", loaded.selection)
        assertTrue(loaded.remembered)
        assertTrue(loaded.directPlay)
    }

    @Test
    fun legacyDefaultChoiceAloneIsNotEvidenceOfAChoice() = runTest {
        val store = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempFolder.root, "legacy-default.preferences_pb") },
        )
        // updateSettings persists the current selection, so an untouched user may have DEFAULT saved.
        store.edit { it[stringPreferencesKey("roaming.99.choice")] = "DEFAULT" }
        val loaded = RoamingPreferences(store).load(99L)
        assertEquals("DEFAULT", loaded.selection)
        assertFalse(loaded.remembered)
    }
}
