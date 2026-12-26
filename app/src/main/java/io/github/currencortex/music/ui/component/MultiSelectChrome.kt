// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.FloatingEditToolbarDefaults
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic

/**
 * Root-owned registry coordinating global MiniPlayer / bottom-dock suppression, snackbar
 * clearance, and LIFO system-back interception for any active multi-select session.
 */
@Stable
class MultiSelectChromeRegistry {
    @Immutable
    private data class Entry(
        val token: Any,
        val hideMiniPlayer: Boolean,
        val bottomBarHeight: Dp,
        val onBack: () -> Unit,
    )

    private val entries = mutableStateListOf<Entry>()

    val hasActiveSuppression: Boolean
        get() = entries.any { it.hideMiniPlayer }

    val activeBottomBarHeight: Dp
        get() = entries.lastOrNull { it.hideMiniPlayer }?.bottomBarHeight ?: 0.dp

    val hasBackHandler: Boolean
        get() = entries.isNotEmpty()

    fun register(
        token: Any,
        hideMiniPlayer: Boolean = true,
        bottomBarHeight: Dp = FloatingEditToolbarDefaults.MinHeight,
        onBack: () -> Unit,
    ) {
        val index = entries.indexOfFirst { it.token === token }
        val entry = Entry(token, hideMiniPlayer, bottomBarHeight, onBack)
        if (index >= 0) {
            entries[index] = entry
        } else {
            entries.add(entry)
        }
    }

    fun unregister(token: Any) {
        val index = entries.indexOfFirst { it.token === token }
        if (index >= 0) entries.removeAt(index)
    }

    /** Invokes the most recently registered multi-select back handler. */
    fun dispatchBack(): Boolean {
        val top = entries.lastOrNull() ?: return false
        top.onBack()
        return true
    }
}

val LocalMultiSelectChrome = staticCompositionLocalOf { MultiSelectChromeRegistry() }

/**
 * Suppresses the global MiniPlayer (and intercepts system Back) while [active] is true on the
 * currently visible page, restoring cleanly on exit or composition disposal.
 */
@Composable
fun MultiSelectChromeEffect(
    active: Boolean,
    bottomBarHeight: Dp = FloatingEditToolbarDefaults.MinHeight,
    onBack: () -> Unit,
) {
    val registry = LocalMultiSelectChrome.current
    val pageActive = LocalMusicPageActive.current
    val haptic = rememberCouiHaptic()
    val token = remember { Any() }
    val latestOnBack by rememberUpdatedState(onBack)
    var wasActive by remember { mutableStateOf(active) }
    LaunchedEffect(active) {
        if (active && !wasActive) {
            haptic(CouiHapticEffect.Strength)
        }
        wasActive = active
    }
    val effectiveActive = active && pageActive
    DisposableEffect(registry, effectiveActive, bottomBarHeight) {
        if (effectiveActive) {
            registry.register(
                token = token,
                hideMiniPlayer = true,
                bottomBarHeight = bottomBarHeight,
                onBack = { latestOnBack() },
            )
        } else {
            registry.unregister(token)
        }
        onDispose {
            registry.unregister(token)
        }
    }
}
