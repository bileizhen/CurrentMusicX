// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui

import androidx.compose.ui.unit.dp
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import io.github.currencortex.music.ui.component.MultiSelectChromeRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiSelectBackNavigationTest {

    private class RecordingBackHandler(
        initiallyEnabled: Boolean,
        private val onCompletedAction: () -> Unit = {},
    ) : NavigationEventHandler<NavigationEventInfo>(
        initialInfo = NavigationEventInfo.None,
        isBackEnabled = initiallyEnabled,
    ) {
        var startedCount = 0
        var progressedCount = 0
        var completedCount = 0
        var cancelledCount = 0

        override fun onBackStarted(event: NavigationEvent) {
            startedCount++
        }

        override fun onBackProgressed(event: NavigationEvent) {
            progressedCount++
        }

        override fun onBackCompleted() {
            completedCount++
            onCompletedAction()
        }

        override fun onBackCancelled() {
            cancelledCount++
        }
    }

    @Test
    fun pageBackDispatcherDisablesDuringMultiSelectOrPlayerOrLegacyMode() {
        assertTrue(
            shouldEnablePageBackDispatcher(
                predictiveBack = true,
                playerPresented = false,
                multiSelectActive = false,
            ),
        )
        assertFalse(
            shouldEnablePageBackDispatcher(
                predictiveBack = true,
                playerPresented = false,
                multiSelectActive = true,
            ),
        )
        assertFalse(
            shouldEnablePageBackDispatcher(
                predictiveBack = true,
                playerPresented = true,
                multiSelectActive = false,
            ),
        )
        assertFalse(
            shouldEnablePageBackDispatcher(
                predictiveBack = false,
                playerPresented = false,
                multiSelectActive = false,
            ),
        )
    }

    @Test
    fun searchSheetBackDisablesDuringMultiSelectOrBlockingOverlay() {
        assertTrue(
            shouldEnableSearchSheetBack(
                topRouteIsSearch = true,
                playerPresented = false,
                overlayBlocking = false,
                multiSelectActive = false,
            ),
        )
        assertFalse(
            shouldEnableSearchSheetBack(
                topRouteIsSearch = true,
                playerPresented = false,
                overlayBlocking = false,
                multiSelectActive = true,
            ),
        )
        assertFalse(
            shouldEnableSearchSheetBack(
                topRouteIsSearch = true,
                playerPresented = false,
                overlayBlocking = true,
                multiSelectActive = false,
            ),
        )
        assertFalse(
            shouldEnableSearchSheetBack(
                topRouteIsSearch = false,
                playerPresented = false,
                overlayBlocking = false,
                multiSelectActive = false,
            ),
        )
    }

    @Test
    fun multiSelectAndLegacyRouteBackHandlersCoverPredictiveAndLegacyModes() {
        // Multi-select handler works regardless of predictiveBack or searchCoversScene,
        // and yields whenever Player or a root blocking overlay is presented.
        assertTrue(
            shouldEnableMultiSelectBackHandler(
                playerPresented = false,
                overlayBlocking = false,
                multiSelectActive = true,
            ),
        )
        assertFalse(
            shouldEnableMultiSelectBackHandler(
                playerPresented = true,
                overlayBlocking = false,
                multiSelectActive = true,
            ),
        )
        assertFalse(
            shouldEnableMultiSelectBackHandler(
                playerPresented = false,
                overlayBlocking = true,
                multiSelectActive = true,
            ),
        )
        assertFalse(
            shouldEnableMultiSelectBackHandler(
                playerPresented = false,
                overlayBlocking = false,
                multiSelectActive = false,
            ),
        )

        // Legacy route pop handler is active only when predictive back is off, stack > 1,
        // search is not covering root, no root overlay blocks, and multi-select is inactive.
        assertTrue(
            shouldEnableLegacyRouteBackHandler(
                backStackSize = 2,
                predictiveBack = false,
                playerPresented = false,
                searchCoversScene = false,
                overlayBlocking = false,
                multiSelectActive = false,
            ),
        )
        assertFalse(
            shouldEnableLegacyRouteBackHandler(
                backStackSize = 2,
                predictiveBack = false,
                playerPresented = false,
                searchCoversScene = false,
                overlayBlocking = false,
                multiSelectActive = true,
            ),
        )
        assertFalse(
            shouldEnableLegacyRouteBackHandler(
                backStackSize = 2,
                predictiveBack = true,
                playerPresented = false,
                searchCoversScene = false,
                overlayBlocking = false,
                multiSelectActive = false,
            ),
        )
        assertFalse(
            shouldEnableLegacyRouteBackHandler(
                backStackSize = 1,
                predictiveBack = false,
                playerPresented = false,
                searchCoversScene = false,
                overlayBlocking = false,
                multiSelectActive = false,
            ),
        )
    }

    @Test
    fun disablingPageDispatcherPreventsNavDisplaySeekDuringMultiSelectAndRestoresAfterExit() {
        val overlayDispatcher = NavigationEventDispatcher()
        val pageDispatcher = NavigationEventDispatcher(parent = overlayDispatcher)
        val input = DirectNavigationEventInput()
        overlayDispatcher.addInput(input)

        val registry = MultiSelectChromeRegistry()
        val sessionToken = Any()
        val events = mutableListOf<String>()

        lateinit var multiSelectHandler: RecordingBackHandler
        lateinit var navDisplayHandler: RecordingBackHandler

        fun syncState(predictiveBack: Boolean = true, playerPresented: Boolean = false) {
            val active = registry.hasBackHandler
            pageDispatcher.isEnabled = shouldEnablePageBackDispatcher(
                predictiveBack = predictiveBack,
                playerPresented = playerPresented,
                multiSelectActive = active,
            )
            multiSelectHandler.isBackEnabled = shouldEnableMultiSelectBackHandler(
                playerPresented = playerPresented,
                overlayBlocking = false,
                multiSelectActive = active,
            )
        }

        // Exact CurrentMusicApp registration order: BoxWithConstraints is a SubcomposeLayout,
        // so CurrentMusicApp's root multi-select handler registers BEFORE NavDisplay's handler
        // inside BoxWithConstraints!
        multiSelectHandler = RecordingBackHandler(initiallyEnabled = false) {
            registry.dispatchBack()
        }
        overlayDispatcher.addHandler(multiSelectHandler)

        navDisplayHandler = RecordingBackHandler(initiallyEnabled = true) {
            events += "nav_pop"
        }
        pageDispatcher.addHandler(navDisplayHandler)

        // Enter multi-select on a pushed playlist page.
        registry.register(sessionToken) {
            events += "exit_multi_select"
            registry.unregister(sessionToken)
            syncState()
        }
        syncState()

        // 1. Open a root-hosted dialog/popup (e.g. remove confirm, QueueDownloadDialog, or "更多"
        // OverlayListPopup in Scaffold's COUIPopupHost) on top of multi-select: Back must dismiss
        // ONLY the dialog/popup without exiting multi-select or touching NavDisplay.
        var dialogDismissed = false
        val dialogHandler = RecordingBackHandler(initiallyEnabled = true) {
            dialogDismissed = true
            events += "dismiss_dialog"
        }
        overlayDispatcher.addHandler(dialogHandler)

        input.backStarted(NavigationEvent(progress = 0.0f))
        input.backProgressed(NavigationEvent(progress = 0.4f))
        input.backCompleted()

        assertTrue(dialogDismissed)
        assertEquals(listOf("dismiss_dialog"), events)
        assertTrue(registry.hasBackHandler)
        assertEquals(0, navDisplayHandler.startedCount)
        assertEquals(0, navDisplayHandler.progressedCount)
        assertEquals(0, navDisplayHandler.completedCount)
        assertEquals(0, multiSelectHandler.completedCount)

        dialogHandler.remove()

        // 2. Cancelled back gesture while in multi-select: must not touch NavDisplay or exit.
        input.backStarted(NavigationEvent(progress = 0.0f))
        input.backProgressed(NavigationEvent(progress = 0.3f))
        input.backCancelled()

        assertTrue(registry.hasBackHandler)
        assertEquals(0, navDisplayHandler.startedCount)
        assertEquals(0, navDisplayHandler.progressedCount)
        assertEquals(1, multiSelectHandler.cancelledCount)

        // 3. Completed back gesture while in multi-select: must exit multi-select cleanly
        // without NavDisplay ever starting a predictive-back seek!
        input.backStarted(NavigationEvent(progress = 0.0f))
        input.backProgressed(NavigationEvent(progress = 0.5f))
        input.backCompleted()

        assertFalse(registry.hasBackHandler)
        assertEquals(listOf("dismiss_dialog", "exit_multi_select"), events)
        assertEquals(0, navDisplayHandler.startedCount)
        assertEquals(0, navDisplayHandler.progressedCount)
        assertEquals(0, navDisplayHandler.completedCount)
        assertEquals(1, multiSelectHandler.completedCount)

        // 4. After exiting multi-select, pageDispatcher re-enables and the next back gesture
        // drives NavDisplay's full predictive-back seek + pop cleanly.
        assertTrue(pageDispatcher.isEnabled)
        input.backStarted(NavigationEvent(progress = 0.0f))
        input.backProgressed(NavigationEvent(progress = 0.5f))
        input.backCompleted()

        assertEquals(1, navDisplayHandler.startedCount)
        assertEquals(1, navDisplayHandler.progressedCount)
        assertEquals(1, navDisplayHandler.completedCount)
        assertEquals(listOf("dismiss_dialog", "exit_multi_select", "nav_pop"), events)
    }

    @Test
    fun searchSheetBottomInsetClearsMiniPlayerSpaceWhileMultiSelectHidesDock() {
        val miniHeight = 72.dp
        val navBarBottom = 24.dp

        // Phone with a retained player song and multi-select inactive reserves mini + nav bar.
        assertEquals(
            miniHeight,
            resolveMiniBottomInset(
                miniAvailable = true,
                hideMiniForMultiSelect = false,
                miniDockedInSideRail = false,
                miniHeight = miniHeight,
            ),
        )
        assertEquals(
            miniHeight + navBarBottom,
            resolveSearchSheetBottomInset(
                miniAvailable = true,
                hideMiniForMultiSelect = false,
                miniDockedInSideRail = false,
                miniHeight = miniHeight,
                navigationBarBottom = navBarBottom,
            ),
        )

        // Phone with a retained player song while multi-select is active hides the mini-player,
        // so SearchSheetHost must clear the mini-player inset and keep only nav bar bottom.
        assertEquals(
            0.dp,
            resolveMiniBottomInset(
                miniAvailable = true,
                hideMiniForMultiSelect = true,
                miniDockedInSideRail = false,
                miniHeight = miniHeight,
            ),
        )
        assertEquals(
            navBarBottom,
            resolveSearchSheetBottomInset(
                miniAvailable = true,
                hideMiniForMultiSelect = true,
                miniDockedInSideRail = false,
                miniHeight = miniHeight,
                navigationBarBottom = navBarBottom,
            ),
        )

        // Wide layout with side-rail mini or no retained player song never adds bottom mini space.
        assertEquals(
            navBarBottom,
            resolveSearchSheetBottomInset(
                miniAvailable = true,
                hideMiniForMultiSelect = false,
                miniDockedInSideRail = true,
                miniHeight = miniHeight,
                navigationBarBottom = navBarBottom,
            ),
        )
        assertEquals(
            navBarBottom,
            resolveSearchSheetBottomInset(
                miniAvailable = false,
                hideMiniForMultiSelect = false,
                miniDockedInSideRail = false,
                miniHeight = miniHeight,
                navigationBarBottom = navBarBottom,
            ),
        )
    }
}
