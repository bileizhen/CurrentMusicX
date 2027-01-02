package io.github.currencortex.music.feature.settings

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.profile.BannerTrimSelection
import io.github.currencortex.music.data.profile.loadBannerVideoThumbnails
import io.github.currencortex.music.data.settings.*
import io.github.currencortex.music.feature.profile.BannerVideoSurface
import io.github.currencortex.music.feature.profile.BannerVideoTrimBar
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.SettingsFadingReset
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.io.File
import java.util.Locale

@Composable
internal fun ColumnScope.LaunchCropPreview(
    media: LaunchMedia, file: File, light: Boolean, enabled: Boolean,
    change: (LaunchMedia) -> Unit, save: (LaunchMedia) -> Unit,
) {
    val colors = COUITheme.colorScheme
    val screen = LocalConfiguration.current
    val aspect = screen.screenWidthDp.toFloat() / screen.screenHeightDp.coerceAtLeast(1)
    val uri = remember { Uri.fromFile(file) }
    val current by rememberUpdatedState(media)
    val commit by rememberUpdatedState(save)
    val update by rememberUpdatedState(change)
    var failed by remember { mutableStateOf(false) }
    var retries by remember { mutableIntStateOf(0) }
    var cropping by remember { mutableStateOf(false) }
    var scrub by remember { mutableStateOf<Long?>(null) }
    val head = remember { mutableLongStateOf(media.start) }
    val range = BannerTrimSelection(media.start, media.start + media.length)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("拖动画面 · 双指缩放", Modifier.weight(1f), style = MusicTheme.typography.bodyCompact,
            color = colors.labelSecondaryVariant)
        Text("%.2f×".format(media.zoom), style = MusicTheme.typography.numericCounter, color = colors.labelPrimary)
        SettingsFadingReset(media.zoom != 1f || media.x != .5f || media.y != .5f,
            { save(media.copy(zoom = 1f, x = .5f, y = .5f)) }, "重置构图")
    }
    Box(Modifier.align(Alignment.CenterHorizontally)
        .heightIn(max = (screen.screenHeightDp * .38f).coerceIn(175f, 340f).dp).aspectRatio(aspect)
        .clip(squircleDp(14.dp)).testTag("launch_crop_preview")
        .semantics { contentDescription = "拖动调整位置，双指缩放，双击放大或还原" }
        .pointerInput(enabled) {
            if (enabled) detectTapGestures(onDoubleTap = { focus ->
                val m = current
                if (m.zoom > 1f) commit(m.copy(zoom = 1f, x = .5f, y = .5f))
                else commit(m.transformCrop(size.width.toFloat(), size.height.toFloat(), 0f, 0f, 2f, focus.x, focus.y))
            })
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                val initial = current
                var next = initial
                var distance = Offset.Zero
                var cancelled = false
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.any { it.isConsumed }) {
                        cancelled = true
                        break
                    }
                    val pan = event.calculatePan()
                    val zoom = event.calculateZoom()
                    distance += pan
                    if (distance.getDistance() > viewConfiguration.touchSlop || zoom != 1f) cropping = true
                    if (cropping && (pan != Offset.Zero || zoom != 1f)) {
                        val focus = event.calculateCentroid(useCurrent = false)
                        next = next.transformCrop(size.width.toFloat(), size.height.toFloat(),
                            pan.x, pan.y, zoom, focus.x, focus.y)
                        update(next)
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                if (cropping) {
                    if (cancelled) update(initial) else commit(next)
                    cropping = false
                }
            }
        }, contentAlignment = Alignment.Center) {
        if (LocalPreviewingLaunch.current) Spacer(Modifier.fillMaxSize())
        else if (failed) Text("点按重试", Modifier.clickable { retries = 0; failed = false }.padding(12.dp),
            color = colors.primary, style = MusicTheme.typography.bodyCompact)
        else {
            val preview = if (cropping || scrub != null) media.copy(effect = LaunchEffect.STILL) else media
            LaunchMediaBackground(LaunchSource(preview, file), light = light, onFailure = { failed = true },
                editorVideo = { frame, ready ->
                    key(retries) {
                        BannerVideoSurface(source = uri, httpClient = null, active = enabled, modifier = frame,
                            externalCrop = true, trimRange = range, scrubPositionMs = scrub,
                            onPositionUpdate = { head.longValue = it }, onFirstFrame = ready,
                            onError = { if (retries == 0) retries++ else failed = true })
                    }
                })
            if (cropping) Canvas(Modifier.matchParentSize()) {
                for (i in 1..2) {
                    val x = size.width * i / 3f
                    val y = size.height * i / 3f
                    drawLine(Color.White.copy(.65f), Offset(x, 0f), Offset(x, size.height))
                    drawLine(Color.White.copy(.65f), Offset(0f, y), Offset(size.width, y))
                }
            }
        }
    }
    if (!media.video) return
    var detail by remember { mutableStateOf<BannerTrimSelection?>(null) }
    val window = detail ?: BannerTrimSelection(0, media.duration)
    val context = LocalContext.current
    val frames by key(window) {
        produceState<List<Bitmap>>(emptyList(), uri, window) {
            value = loadBannerVideoThumbnails(context, uri, window.durationMs, count = 10,
                offsetMs = window.startMs, exact = true, onFrames = { value = it })
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(timeLabel(range.startMs) + " – " + timeLabel(range.endMs), Modifier.weight(1f),
            style = MusicTheme.typography.numericCounter, color = colors.labelPrimary)
        Text("已选 %.2f 秒".format(media.length / 1000.0), style = MusicTheme.typography.bodyCompact,
            color = colors.primary)
    }
    var before by remember { mutableStateOf(media) }
    var pending by remember { mutableStateOf<LaunchMedia?>(null) }
    key(window) {
        BannerVideoTrimBar(durationMs = window.durationMs, maxDurationMs = 10000, minDurationMs = 500,
            selection = BannerTrimSelection(range.startMs - window.startMs, range.endMs - window.startMs),
            playheadMs = (scrub ?: head.longValue) - window.startMs, thumbnails = frames, frameCount = 10,
            enabled = enabled, description = "开屏片段，拖动两端裁切，拖动中间移动选区",
            onSelectionChange = {
                val next = current.copy(start = it.startMs + window.startMs, length = it.durationMs)
                pending = next
                update(next)
            },
            onScrub = { position ->
                if (position != null) {
                    if (scrub == null) before = current
                    scrub = (window.startMs + position).coerceAtMost(media.duration - 1)
                } else {
                    scrub = null
                    pending?.let(commit)
                    pending = null
                }
            },
            onCancel = { scrub = null; pending = null; update(before) },
            modifier = Modifier.fillMaxWidth().testTag("launch_trim_bar"))
    }
    Text("拖动两端裁切，拖动中间移动整段 · 最长 10 秒", style = MusicTheme.typography.bodyCompact,
        color = colors.labelSecondaryVariant)
    if (media.duration > 10000) SettingsSegmentedControl(listOf("完整时间轴", "局部精剪"),
        if (detail == null) 0 else 1, { detail = if (it == 1) media.detailWindow() else null },
        tag = "launch_trim_zoom", enabled = scrub == null)
}

private fun timeLabel(ms: Long) = String.format(Locale.ROOT, "%02d:%02d.%02d", ms / 60000, ms / 1000 % 60, ms / 10 % 100)
