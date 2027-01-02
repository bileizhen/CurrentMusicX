package io.github.currencortex.music.feature.player

import android.content.Intent
import android.media.MediaRouter2
import android.os.Build
import io.github.currencortex.music.core.media.outputKey
import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import io.github.currencortex.music.ui.theme.MusicTheme
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.util.showMusicMessage
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.blur.Backdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

internal val PlayerOutput.icon get() = when (kind) {
    OutputKind.HEADPHONES -> if (detail.startsWith("蓝牙")) MusicIcons.OutputBuds else MusicIcons.Headphones
    OutputKind.SPEAKER -> MusicIcons.OutputSpeaker
    OutputKind.BOX -> MusicIcons.OutputBox
    OutputKind.BLUETOOTH -> MusicIcons.OutputBluetooth
    OutputKind.OTHER -> MusicIcons.Device
}

@Composable internal fun PlayerOutputButton(output: PlayerOutput, enabled: Boolean,
    dock: PlayerOutputDock, open: () -> Unit) {
    Column(Modifier.size(76.dp, 48.dp).testTag("player_output")
        .graphicsLayer { alpha = (1f - dock.flight * 12f).coerceIn(0f, 1f) }
        .clickable(enabled = enabled, role = Role.Button, onClick = open)
        .semantics { contentDescription = "切换播放设备，${output.name}" },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Crossfade(output.icon, animationSpec = tween(200), label = "audio route") {
            Image(it, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(Color.White.copy(.84f)))
        }
        Text(output.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(.72f),
            style = MusicTheme.typography.badgeMicro.copy(fontSize = 9.sp, lineHeight = 12.sp))
    }
}

internal fun connectedNotice(previous: Set<Int>?, outputs: PlayerOutputs): PlayerOutput? {
    if (previous == null) return outputs.current
    return outputs.devices.firstOrNull { it.external && it.id !in previous }
}

private val PlayerOutputs.confirmedRoute: Int?
    get() = current.id.takeIf { measured || (current.key.isNotBlank() && current.key == preferred) }

internal fun routeNotice(previous: Set<Int>?, lastId: Int?, outputs: PlayerOutputs): PlayerOutput? {
    val route = outputs.confirmedRoute
    if (lastId != null && route != null && lastId != route) return outputs.current
    return connectedNotice(previous, outputs)
}

// Port IDs are transient. Keep the first-open and route history only for this player session.
internal class OutputNoticeHistory {
    private var ports: Set<Int>? = null
    private var route: Int? = null

    fun update(ids: Set<Int>, outputs: PlayerOutputs): PlayerOutput? {
        val next = routeNotice(ports, route, outputs)
        ports = ids
        route = outputs.confirmedRoute ?: route ?: outputs.current.id
        return next
    }
}

@Composable internal fun BoxScope.PlayerOutputPicker(container: AppContainer, outputs: PlayerOutputs,
    dock: PlayerOutputDock, history: OutputNoticeHistory, active: Boolean, open: Boolean, dismiss: () -> Unit, backdrop: Backdrop?) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val scope = rememberCoroutineScope()
    var notice by remember(dock) { mutableStateOf<PlayerOutput?>(null) }
    val ids = remember(outputs.devices) { outputs.devices.filter { it.external }.map { it.id }.toSet() }
    val visible = active && lifecycle == Lifecycle.State.RESUMED && dock.source != null && dock.target != null
    val current = outputs.current
    val routeId = outputs.confirmedRoute
    var pending by remember(dock) { mutableStateOf<PlayerOutput?>(null) }
    LaunchedEffect(dock, visible, open, ids, routeId, outputs.devices.isEmpty()) {
        if (!visible || open || outputs.devices.isEmpty()) {
            pending = null
            return@LaunchedEffect
        }
        val candidate = history.update(ids, outputs)
        if (candidate != null) pending = candidate
        else if (pending?.external == true && pending?.id !in ids && pending?.id != current.id) pending = null
    }
    LaunchedEffect(dock, pending, visible) {
        val output = pending
        if (output == null || !visible) {
            notice = null
            dock.item = null
            return@LaunchedEffect
        }
        dock.show(output)
        notice = output
        delay(1950)
        notice = null
        delay(220)
        dock.collect()
        pending = null
    }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    // Flight translations use physical window coordinates in both layout directions.
    Box(
        Modifier.matchParentSize().onGloballyPositioned { origin = it.boundsInWindow().topLeft },
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        val bounds = dock.source?.translate(-origin)
        OutputFlight(dock, origin)
        var retained by remember { mutableStateOf<PlayerOutput?>(null) }
        SideEffect { if (notice != null) retained = notice }
        androidx.compose.animation.AnimatedVisibility(visible = visible && !open && notice != null,
            modifier = Modifier.align(Alignment.TopCenter).offset { IntOffset(0, (bounds?.bottom?.toInt() ?: 0) + 6.dp.roundToPx()) },
            enter = fadeIn(tween(145)) + scaleIn(spring(.73f, 420f), .48f, TransformOrigin(.5f, 0f)) +
                slideInVertically(spring(.78f, 440f)) { -it / 2 },
            exit = fadeOut(tween(160)) + scaleOut(tween(220), .55f, TransformOrigin(.5f, 0f)) +
                slideOutVertically(tween(220)) { -it / 2 }) {
            (notice ?: retained)?.let { output ->
                key(output.id) { OutputNotice(output, outputs.current.id == output.id && outputs.measured, backdrop) }
            }
        }
    }
    fun select(key: String) {
        if (key.isNotEmpty() && container.audioDevices.devices.value.none { it.outputKey() == key }) {
            context.showMusicMessage("设备已断开")
            return
        }
        scope.launch {
            try { container.audioOutput.setDevice(key) }
            catch (_: IOException) { context.showMusicMessage("切换失败，请重试") }
        }
    }
    val items = buildList {
        if (outputs.restriction != null) {
            add(GlassMenuItem("locked", outputs.current.name, outputs.current.icon,
                subtitle = outputs.restriction, enabled = false))
        } else {
            add(GlassMenuItem("auto", "跟随系统", MusicIcons.Device, checked = outputs.preferred.isEmpty(),
                onClick = { select("") }))
            for (device in outputs.devices) {
                val selected = outputs.preferred == device.key
                val detail = when {
                    outputs.measured && outputs.current.id == device.id -> "正在使用"
                    selected -> "首选设备"
                    else -> device.detail
                }
                add(GlassMenuItem("port_${device.id}", device.name, device.icon, subtitle = detail,
                    checked = selected, onClick = { select(device.key) }))
            }
        }
        if (Build.VERSION.SDK_INT >= 34 && outputs.preferred.isEmpty() && outputs.restriction == null) {
            add(GlassMenuItem("system_routes", "更多播放设备", MusicIcons.Music, separated = true, onClick = {
                val shown = runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }.getOrDefault(false)
                if (!shown) context.showMusicMessage("请在系统媒体面板中选择播放设备")
            }))
        }
        add(GlassMenuItem("bluetooth", "蓝牙设置", MusicIcons.OutputBluetooth, separated = true, onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                .onFailure { context.showMusicMessage("无法打开蓝牙设置") }
        }))
    }
    GlassMenu(open, { if (!it) dismiss() }, items, dock.target, backdrop,
        tags = GlassMenuTags("player_output_panel", "player_output_dismiss", "player_output_item"),
        menuWidth = 274.dp, showDividers = false, toolbar = {})
}

@Composable private fun OutputNotice(output: PlayerOutput, current: Boolean, backdrop: Backdrop?) {
    val phase = remember(output.id) { Animatable(0f) }
    LaunchedEffect(phase) { phase.animateTo(1f, tween(850, easing = LinearEasing)) }
    Row(Modifier.padding(horizontal = 24.dp).widthIn(max = 290.dp)
        .glassSurface(backdrop, CircleShape, menu = true)
        .padding(horizontal = 19.dp, vertical = 11.dp).testTag("player_output_notice"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(output.icon, null, Modifier.size(32.dp).graphicsLayer {
            val t = phase.value
            val wave = kotlin.math.sin(t * 4f * Math.PI).toFloat() * (1f - t)
            when (output.kind) {
                OutputKind.HEADPHONES -> { rotationZ = wave * 14f; translationY = -size.height * .21f * kotlin.math.abs(wave) }
                OutputKind.BOX -> { scaleX = 1f + wave * .16f; scaleY = 1f - wave * .16f }
                OutputKind.SPEAKER -> { translationX = wave * size.width * .12f; scaleY = 1f + wave * .15f }
                else -> rotationY = wave * 32f
            }
        }, colorFilter = ColorFilter.tint(Color.White))
        Column(Modifier.weight(1f, fill = false)) {
            Text(output.name, color = Color.White, style = MusicTheme.typography.preferenceTitle.copy(fontSize = 15.sp, lineHeight = 19.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (current) "正在播放" else if (output.external) "已连接" else "本机播放",
                color = Color.White.copy(.68f), style = MusicTheme.typography.preferenceSummary.copy(fontSize = 11.sp, lineHeight = 15.sp), maxLines = 1)
        }
    }
}
