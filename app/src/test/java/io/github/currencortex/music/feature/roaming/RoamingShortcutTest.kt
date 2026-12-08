package io.github.currencortex.music.feature.roaming

import io.github.currencortex.music.data.roaming.*
import org.junit.Assert.*
import org.junit.Test

class RoamingShortcutTest {
    private val catalog = RoamingCatalog.fallback
    private val current = catalog.modes.first()

    @Test fun activeStationKeepsItsChoiceWhileShortcutIsObservable() {
        val state = RoamingState(choice = current, active = true, shortcut = RoamingShortcut("EXPLORE"))
        val updated = state.withCatalog(catalog)
        assertEquals(current, updated.choice)
        assertEquals("EXPLORE", updated.pendingChoice?.code)
        assertTrue(updated.active)
        assertEquals(state.settings, updated.settings)
    }

    @Test fun sceneShortcutIsDistinctFromModeAndSurvivesCatalogReload() {
        val state = RoamingState(choice = current, active = true, shortcut = RoamingShortcut("scene:SLEEP_HELP"))
            .withCatalog(catalog.copy(scenes = emptyList()))
        assertNull(state.pendingChoice)
        assertEquals("scene:SLEEP_HELP", state.shortcut?.key)
        val reloaded = state.withCatalog(catalog)
        assertEquals("scene:SLEEP_HELP", reloaded.pendingChoice?.key)
        assertEquals(current, reloaded.choice)
    }
}
