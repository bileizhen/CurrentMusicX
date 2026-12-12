package io.github.currencortex.music.feature.roaming

import io.github.currencortex.music.data.roaming.RoamingSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoamingNavigationTest {
    @Test
    fun qishuiExplorePromptsOnceThenDirectPlaysRememberedChoice() {
        val firstTime = RoamingState(settings = RoamingSettings(remembered = false, directPlay = true))
        val firstPlan = resolveRoamingRoute("qishui/explore", firstTime, canPlayDirectly = true)
        assertEquals(RoamingRouteAction.OPEN_DIALOG, firstPlan.action)
        assertEquals("EXPLORE", firstPlan.code)
        assertFalse(firstPlan.scene)

        val remembered = RoamingState(
            settings = RoamingSettings(selection = "scene:777", remembered = true, directPlay = true),
        )
        val repeatPlan = resolveRoamingRoute("qishui/explore", remembered, canPlayDirectly = true)
        assertEquals(RoamingRouteAction.DIRECT_PLAY, repeatPlan.action)
        assertNull(repeatPlan.code)
    }

    @Test
    fun qishuiExploreRespectsDirectPlayDisabledWithoutResettingRememberedChoice() {
        val state = RoamingState(
            settings = RoamingSettings(selection = "scene:777", remembered = true, directPlay = false),
        )
        val plan = resolveRoamingRoute("qishui/explore", state, canPlayDirectly = true)
        assertEquals(RoamingRouteAction.OPEN_DIALOG, plan.action)
        assertNull(plan.code)
    }

    @Test
    fun roamingEntriesRequireRememberedChoiceAndDirectPlayEnabled() {
        val firstTime = RoamingState(settings = RoamingSettings(remembered = false, directPlay = true))
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("qq/roaming", firstTime, true).action)
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("kugou/roaming", firstTime, true).action)
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("lib/roaming", firstTime, true).action)
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("qishui/roaming", firstTime, true).action)

        val remembered = RoamingState(settings = RoamingSettings(selection = "18", remembered = true, directPlay = true))
        assertEquals(RoamingRouteAction.DIRECT_PLAY, resolveRoamingRoute("qq/roaming", remembered, true).action)
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("qq/roaming", remembered, false).action)

        val promptEveryTime = RoamingState(settings = RoamingSettings(selection = "18", remembered = true, directPlay = false))
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("qq/roaming", promptEveryTime, true).action)
    }

    @Test
    fun qishuiSceneAndForyouDirectPlayWhenAllowed() {
        val state = RoamingState(settings = RoamingSettings(directPlay = true))
        val scenePlan = resolveRoamingRoute("qishui/scene/9527", state, canPlayDirectly = true)
        assertEquals(RoamingRouteAction.DIRECT_PLAY, scenePlan.action)
        assertEquals("9527", scenePlan.code)
        assertTrue(scenePlan.scene)

        val foryouPlan = resolveRoamingRoute("qishui/foryou", state, canPlayDirectly = true)
        assertEquals(RoamingRouteAction.DIRECT_PLAY, foryouPlan.action)
        assertEquals("FAMILIAR", foryouPlan.code)
        assertFalse(foryouPlan.scene)

        val dialogOnly = RoamingState(settings = RoamingSettings(directPlay = false))
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("qishui/scene/9527", dialogOnly, true).action)
        assertEquals(RoamingRouteAction.OPEN_DIALOG, resolveRoamingRoute("qishui/foryou", dialogOnly, true).action)
    }

    @Test
    fun recognizesAllRoamingEntryRoutes() {        assertTrue(isRoamingEntryRoute("lib/roaming"))
        assertTrue(isRoamingEntryRoute("qq/roaming"))
        assertTrue(isRoamingEntryRoute("kugou/roaming"))
        assertTrue(isRoamingEntryRoute("qishui/roaming"))
        assertTrue(isRoamingEntryRoute("qishui/explore"))
        assertTrue(isRoamingEntryRoute("qishui/foryou"))
        assertTrue(isRoamingEntryRoute("qishui/scene/123"))
        assertFalse(isRoamingEntryRoute("lib/daily"))
        assertFalse(isRoamingEntryRoute("qq/daily"))
        assertFalse(isRoamingEntryRoute("kugou/daily"))
    }

    @Test
    fun onlyTheNewestStartMayApply() {
        val tokens = RoamingStartToken()
        val first = tokens.begin()
        val second = tokens.begin()
        assertFalse(tokens.isCurrent(first))
        assertTrue(tokens.isCurrent(second))
    }

    @Test
    fun anotherEntryInvalidatesAnOutstandingFetch() {
        val tokens = RoamingStartToken()
        val pending = tokens.begin()
        tokens.invalidate()
        assertFalse(tokens.isCurrent(pending))
        val next = tokens.begin()
        assertTrue(tokens.isCurrent(next))
    }
}
