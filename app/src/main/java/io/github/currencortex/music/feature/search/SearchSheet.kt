package io.github.currencortex.music.feature.search

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.hideFromAccessibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.theme.COUITheme

internal class SearchSheetState(initiallyOpen: Boolean = false) {
    val animation = Animatable(if (initiallyOpen) 1f else 0f)
    var isOpen by mutableStateOf(initiallyOpen)
    var source by mutableStateOf<Rect?>(null)
    val progress get() = animation.value
}
internal val SearchSheetProgress = SemanticsPropertyKey<Float>("SearchSheetProgress")
// COUI 17 TopAppBarSearch spring: response ~0.36s open / ~0.34s close, bounce 0. Higher
// visibilityThreshold + final snap keeps motion fluid while avoiding an invisible sub-pixel tail.
private val SearchOpenSpring = spring(dampingRatio = 1f, stiffness = 305f, visibilityThreshold = 0.006f)
private val SearchCloseSpring = spring(dampingRatio = 1f, stiffness = 342f, visibilityThreshold = 0.008f)
internal const val SearchSheetSettleThreshold = 0.008f

/** The home page remains mounted; keyboard insets resize only the search content. */
@Composable internal fun SearchSheetHost(open: Boolean, state: SearchSheetState, predictiveBack: Boolean,
    backEnabled: Boolean, onBack: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val currentOpen by rememberUpdatedState(open)
    SideEffect { state.isOpen = open }
    LaunchedEffect(open) {
        if (open && state.animation.value <= SearchSheetSettleThreshold) {
            // Let the freshly mounted search bar finish its first layout before starting the spring clock
            // so frame 2 does not skip past the beginning of the search bar flight.
            withFrameNanos { }
        }
        state.animation.animateTo(
            targetValue = if (open) 1f else 0f,
            animationSpec = if (open) SearchOpenSpring else SearchCloseSpring,
        )
        state.animation.snapTo(if (open) 1f else 0f)
    }
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeOpen by remember(imeInsets, density) { derivedStateOf { imeInsets.getBottom(density) > 0 } }
    PredictiveBackHandler(enabled = open && backEnabled && !imeOpen && predictiveBack) { events ->
        try {
            state.animation.stop()
            events.collect { state.animation.snapTo(1f - it.progress.coerceIn(0f, 1f)) }
            onBack()
        } catch (cancelled: CancellationException) {
            if (currentOpen) scope.launch { state.animation.animateTo(1f, SearchOpenSpring) }
            throw cancelled
        }
    }
    BackHandler(enabled = open && backEnabled && !imeOpen && !predictiveBack, onBack = onBack)
    val visible by remember(state) { derivedStateOf { state.isOpen || state.progress > SearchSheetSettleThreshold } }
    if (!visible) return
    Box(Modifier.fillMaxSize().testTag("search_sheet")
        .semantics { this[SearchSheetProgress] = state.progress; if (!open) hideFromAccessibility() else dismiss { onBack(); true } }
        .pointerInput(open) { awaitPointerEventScope { while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!open) event.changes.forEach { it.consume() }
        } } }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = state.progress
                    // Cover Home before Search content fades in (opening), and keep Home covered
                    // until Search content has faded out (closing) to prevent double-exposure.
                    alpha = if (state.isOpen) (p / 0.38f).coerceIn(0f, 1f) else (p / 0.55f).coerceIn(0f, 1f)
                }
                .background(COUITheme.colorScheme.background),
        )
        content()
    }
}
