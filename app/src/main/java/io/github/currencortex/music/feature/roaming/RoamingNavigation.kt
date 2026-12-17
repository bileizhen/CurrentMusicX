package io.github.currencortex.music.feature.roaming

import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.PlayerMode

internal enum class RoamingRouteAction { OPEN_DIALOG, DIRECT_PLAY }

internal data class RoamingRoutePlan(
    val action: RoamingRouteAction,
    val code: String? = null,
    val scene: Boolean = false,
)

internal fun isRoamingEntryRoute(route: String): Boolean =
    route in setOf("lib/roaming", "qq/roaming", "kugou/roaming", "qishui/roaming", "bili/roaming") ||
        route in setOf("qishui/foryou", "qishui/explore") ||
        route.startsWith("qishui/scene/")

internal fun resolveRoamingRoute(
    route: String,
    state: RoamingState,
    canPlayDirectly: Boolean,
): RoamingRoutePlan = when {
    route.startsWith("qishui/scene/") -> {
        val sceneId = route.substringAfterLast('/')
        RoamingRoutePlan(
            action = if (state.settings.directPlay && canPlayDirectly) {
                RoamingRouteAction.DIRECT_PLAY
            } else {
                RoamingRouteAction.OPEN_DIALOG
            },
            code = sceneId,
            scene = true,
        )
    }
    route == "qishui/foryou" -> RoamingRoutePlan(
        action = if (state.settings.directPlay && canPlayDirectly) {
            RoamingRouteAction.DIRECT_PLAY
        } else {
            RoamingRouteAction.OPEN_DIALOG
        },
        code = "FAMILIAR",
    )
    route == "qishui/explore" -> when {
        state.settings.remembered && state.settings.directPlay && canPlayDirectly ->
            RoamingRoutePlan(RoamingRouteAction.DIRECT_PLAY)
        state.settings.remembered ->
            RoamingRoutePlan(RoamingRouteAction.OPEN_DIALOG)
        else ->
            RoamingRoutePlan(RoamingRouteAction.OPEN_DIALOG, code = "EXPLORE")
    }
    else -> RoamingRoutePlan(
        action = if (state.settings.remembered && state.settings.directPlay && canPlayDirectly) {
            RoamingRouteAction.DIRECT_PLAY
        } else {
            RoamingRouteAction.OPEN_DIALOG
        },
    )
}

internal suspend fun openRoamingEntry(
    container: AppContainer,
    route: String,
    openPlayer: () -> Unit,
    openDialog: (String) -> Unit,
) {
    // A route opened while another station is still fetching recommendations must win the player.
    container.cancelPendingRoamingStarts()
    val provider = route.substringBefore('/')
    val station = when (provider) {
        "qq" -> container.qqMusicPersonalRoaming
        "kugou" -> container.kugouPersonalRoaming
        "bili" -> container.biliPersonalRoaming
        "qishui" -> container.qishuiPersonalRoaming
        else -> container.personalRoaming
    }
    val readyState = station.awaitReady()
    val account = station.sessions.snapshot
    val guestPlayback = station === container.qishuiPersonalRoaming || station === container.biliPersonalRoaming
    val canPlayDirectly = (guestPlayback || (account.loggedIn && !account.stale)) &&
        container.playerController.state.value.mode == PlayerMode.LOCAL
    val plan = resolveRoamingRoute(route, readyState, canPlayDirectly)
    when (plan.action) {
        RoamingRouteAction.OPEN_DIALOG -> {
            if (plan.code != null) station.requestChoice(plan.code, plan.scene)
            else station.dismissShortcut(readyState.shortcut)
            openDialog(provider)
        }
        RoamingRouteAction.DIRECT_PLAY -> {
            if (plan.code == null) station.dismissShortcut(readyState.shortcut)
            openPlayer()
            station.startDirect(plan.code, plan.scene) { openDialog(provider) }
        }
    }
}
