package io.github.currencortex.music.feature.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.squircleDp
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import kotlin.math.roundToInt
import kotlin.math.sin

// A single clock drives the handoff. Only layout and graphics layers read intermediate frames.
@Stable
internal class PlayerOutputDock {
    var source by mutableStateOf<Rect?>(null)
    var target by mutableStateOf<Rect?>(null)
    var item by mutableStateOf<PlayerOutput?>(null)
    private val time = Animatable(1200f)
    val flight get() = (time.value / 740f).coerceIn(0f, 1f)
    val expansion get() = FastOutSlowInEasing.transform(((time.value - 740f) / 460f).coerceIn(0f, 1f))
    val tray get() = minOf((time.value - 220f) / 160f, (1090f - time.value) / 160f).coerceIn(0f, 1f)
    val impact get() = ((time.value - 720f) / 210f).coerceIn(0f, 1f)
    suspend fun show(output: PlayerOutput) {
        time.snapTo(0f)
        item = output
    }
    suspend fun collect() {
        time.animateTo(1200f, tween(1200, easing = LinearEasing))
        item = null
    }
}

@Composable internal fun OutputMoreButton(dock: PlayerOutputDock, enabled: Boolean = true, open: () -> Unit) {
    Box(Modifier.onGloballyPositioned { dock.target = it.boundsInWindow() }, contentAlignment = Alignment.Center) {
        PlayerIconButton(PlayerIcon.MORE, "播放与歌词设置", open,
            Modifier.testTag("lyrics_options").graphicsLayer { alpha = if (dock.item == null) 1f else 1f - dock.tray }, enabled = enabled)
        if (dock.item != null) {
            Image(MusicIcons.OutputTray, null, Modifier.size(32.dp).graphicsLayer {
                val hit = dock.impact
                val bounce = sin(hit * 2f * Math.PI).toFloat() * (1f - hit)
                alpha = dock.tray
                scaleX = .7f + .3f * alpha + .15f * bounce
                scaleY = .7f + .3f * alpha - .23f * bounce
                translationY = 4.dp.toPx() * bounce
            }, colorFilter = ColorFilter.tint(Color.White))
        }
    }
}

@Composable internal fun OutputFlight(dock: PlayerOutputDock, origin: androidx.compose.ui.geometry.Offset) {
    val output = dock.item ?: return
    val from = dock.source?.center ?: return
    val to = dock.target?.center ?: return
    val distance = to - from
    Box(Modifier.size(38.dp).testTag("player_output_flight").graphicsLayer {
        val t = dock.flight
        val rest = 1f - t
        val horizontal = 1f - rest * rest * rest
        translationX = from.x - origin.x - size.width / 2 + distance.x * horizontal
        translationY = from.y - origin.y - size.height / 2 + distance.y * t * t -
            12.dp.toPx() * sin(t * Math.PI).toFloat()
        rotationZ = 16f * sin(t * 2f * Math.PI).toFloat()
        scaleX = 1f - .78f * t * t * t * t * t * t
        scaleY = scaleX
        alpha = minOf(t * 14f, rest * 26f, 1f)
    }.background(Color.Black.copy(alpha = .46f), CircleShape), contentAlignment = Alignment.Center) {
        Image(output.icon, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(Color.White))
    }
}

@Composable internal fun OutputHeaderSlot(dock: PlayerOutputDock, enabled: Boolean, open: () -> Unit) {
    Box(Modifier.size(76.dp, 48.dp).onGloballyPositioned { dock.source = it.boundsInWindow() }) {
        val visible by remember(dock) { derivedStateOf { dock.flight < .0834f } }
        dock.item?.takeIf { visible }?.let { PlayerOutputButton(it, enabled, dock, open) }
    }
}

@Composable internal fun OutputRoamingButton(dock: PlayerOutputDock, prefix: String, choice: String,
    enabled: Boolean, tabs: Boolean, twoActions: Boolean, open: () -> Unit) {
    // Reserve equal end insets even when only the right side has a second action.
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
        val fullWidth = if (tabs) 156.dp else (maxWidth - (if (twoActions) 192.dp else 96.dp)).coerceAtLeast(48.dp)
        val compactWidth = (maxWidth / 2 - 94.dp).coerceIn(32.dp, 72.dp)
        val active = dock.item != null && !tabs
        val label = MusicTextFormat.joinMetadata(prefix, choice)
        Box(Modifier.layout { measurable, constraints ->
            val child = measurable.measure(constraints.copy(minWidth = 0, maxWidth = fullWidth.roundToPx().coerceAtMost(constraints.maxWidth)))
            layout(constraints.maxWidth, child.height) {
                val end = if (tabs) 56.dp.roundToPx() else (constraints.maxWidth - child.width) / 2
                val start = 52.dp.roundToPx()
                val fraction = if (active) dock.expansion else 1f
                child.placeRelative((start + (end - start) * fraction).roundToInt(), 0)
            }
        }.testTag("open_roaming_modes").clip(squircleDp(16.dp))
            .background(Color.White.copy(alpha = .08f))
            .clickable(enabled = enabled, role = Role.Button, onClick = open)
            .layout { measurable, constraints ->
                val child = measurable.measure(constraints)
                val start = minOf(child.width, compactWidth.roundToPx())
                val width = if (active) start + ((child.width - start) * dock.expansion).roundToInt() else child.width
                layout(width, child.height) { child.placeRelative((width - child.width) / 2, 0) }
            },
            contentAlignment = Alignment.Center) {
            Text(label, Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                .graphicsLayer { alpha = if (active) dock.expansion else 1f },
                color = MusicInk.MediaSecondary, style = MusicTheme.typography.chipLabel,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (active) Text(if (prefix == "私人漫游") "漫游" else "推荐",
                Modifier.graphicsLayer { alpha = 1f - dock.expansion },
                color = MusicInk.MediaSecondary, style = MusicTheme.typography.chipLabel, maxLines = 1)
        }
    }
}
