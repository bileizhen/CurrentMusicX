// SPDX-License-Identifier: GPL-3.0-only
// upstream TonalButton / LiquidGlassStyle, commit 7fd417fb9a9a277c6a9339a8ac87f907df7c25f7.
// Native Compose material backend; public components contain no update business logic.
package io.github.currencortex.music.ui.component.nativeui

import android.os.Build
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.ButtonMaterial
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.blur.*
import io.github.suqi8.coui.kmp.effect.COUIMaterialEffect.materialPanel
import io.github.suqi8.coui.kmp.theme.COUIRoundCorner
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable fun rememberGlassBackdrop(): LayerBackdrop? {
    if (Build.VERSION.SDK_INT < 33 || !LocalView.current.isHardwareAccelerated || !isRuntimeShaderSupported()) return null
    val source = rememberLayerBackdrop()
    val scene = LocalPageGlassScene.current
    if (scene != null) DisposableEffect(scene, source) {
        scene.sources.add(source)
        onDispose { scene.sources.remove(source) }
    }
    return source
}

/** CommonPopupBox for a setting's value. The row can call open too; only the
 * selected anchor owns the captured glyph and the carried opening pointer. */
@Composable internal fun GlassMenuAnchor(enabled:Boolean=true,onOpen:()->Unit,
    content:@Composable (open:()->Unit,target:Modifier)->Unit) {
    val trigger=LocalGlassMenuTrigger.current
    val source=rememberGraphicsLayer()
    var origin by remember {mutableStateOf(Offset.Zero)}
    val click by rememberUpdatedState(onOpen)
    val currentEnabled by rememberUpdatedState(enabled)
    val open=remember(trigger,source){{
        if(currentEnabled) {trigger?.layer=source;click()}
    }}
    val target=Modifier.onGloballyPositioned {origin=it.boundsInWindow().topLeft}
        .pointerInput(trigger) {
            awaitEachGesture {
                val down=awaitFirstDown(false,PointerEventPass.Initial)
                if(!currentEnabled||down.isConsumed)return@awaitEachGesture
                down.consume();open()
                var moved=false;var cancelled=false
                try {
                    do {
                        val event=awaitPointerEvent(PointerEventPass.Initial)
                        val change=event.changes.firstOrNull{it.id==down.id}
                        val released=change?.changedToUp()==true
                        if(change==null||event.changes.count{it.pressed}>1||change.isConsumed)cancelled=true
                        if(change!=null) {
                            moved=moved||(change.position-down.position).getDistance()>viewConfiguration.touchSlop
                            if(moved&&!cancelled)trigger?.move?.invoke(change.position+origin)
                            event.changes.forEach{it.consume()}
                            if(!change.pressed) {
                                if(moved&&!cancelled&&released)trigger?.release?.invoke(change.position+origin)
                                break
                            }
                        }else break
                    }while(!cancelled)
                }finally{trigger?.cancel?.invoke()}
            }
        }.drawWithContent {
            val hidden=trigger!=null&&trigger.layer===source&&trigger.hidden
            if(!hidden)source.record {this@drawWithContent.drawContent()}
            if(!hidden)drawLayer(source)
        }
    content(open,target)
}

/** Circular COUI 17 toolbar control. The opening press is carried into its popup without lifting a finger. */
@Composable fun GlassIconButton(onClick: () -> Unit, description: String, modifier: Modifier = Modifier,
    backdrop: Backdrop? = LocalGlassBackdrop.current, size: Dp = 44.dp, enabled: Boolean = true, opensMenu: Boolean = false,
    onBoundsChanged: ((Rect) -> Unit)? = null, surface: Boolean = true,
    onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null, content: @Composable () -> Unit) {
    if (!opensMenu && onLongClick == null) {
        val boundsMod = if (onBoundsChanged != null) {
            Modifier.onGloballyPositioned { onBoundsChanged(it.boundsInWindow()) }
        } else Modifier
        IconButton(
            onClick = onClick,
            modifier = modifier.size(size).then(boundsMod).semantics { contentDescription = description },
            enabled = enabled,
            material = surface,
            minWidth = size,
            minHeight = size,
            cornerRadius = size / 2,
        ) { content() }
        return
    }
    val interactionSource = remember { MutableInteractionSource() }
    val trigger = if (opensMenu) LocalGlassMenuTrigger.current else null
    val sourceLayer = if (trigger != null) rememberGraphicsLayer() else null
    val anchor = if (trigger == null) {
        if (onBoundsChanged == null) Modifier else Modifier.onGloballyPositioned { onBoundsChanged(it.boundsInWindow()) }
    } else {
        var windowOrigin by remember { mutableStateOf(Offset.Zero) }
        val click by rememberUpdatedState(onClick)
        val currentEnabled by rememberUpdatedState(enabled)
        Modifier.pointerInput(trigger) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!currentEnabled || down.isConsumed) return@awaitEachGesture
                down.consume()
                val startedOpen = trigger.open
                trigger.layer = sourceLayer
                click()
                var moved = false
                var cancelled = false
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        val released = change?.changedToUp() == true
                        if (change == null || event.changes.count { it.pressed } > 1 || change.isConsumed) cancelled = true
                        if (change != null) {
                            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                            if (moved && !startedOpen && !cancelled) trigger.move?.invoke(change.position + windowOrigin)
                            event.changes.forEach { it.consume() }
                            if (!change.pressed) {
                                if (!startedOpen && moved && !cancelled && released) trigger.release?.invoke(change.position + windowOrigin)
                                else trigger.cancel?.invoke()
                                break
                            }
                        } else break
                    } while (!cancelled)
                } finally { trigger.cancel?.invoke() }
            }
        }.onGloballyPositioned {
            val bounds = it.boundsInWindow()
            windowOrigin = bounds.topLeft
            onBoundsChanged?.invoke(bounds)
        }
    }
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            interactionSource = interactionSource,
            indication = if (surface) null else LocalIndication.current,
            onClick = {
                if (trigger != null) trigger.layer = sourceLayer
                onClick()
            },
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
        )
    } else {
        Modifier.clickable(
            enabled = enabled,
            role = Role.Button,
            interactionSource = interactionSource,
            indication = if (surface) null else LocalIndication.current,
            onClick = {
                if (trigger != null) trigger.layer = sourceLayer
                onClick()
            },
        )
    }
    val visibility = if (trigger == null) Modifier else Modifier.graphicsLayer {
        alpha = if (trigger.hidden && trigger.layer === sourceLayer) 0f else 1f
    }
    val panelMod = if (surface) {
        Modifier.materialPanel(interactionSource = interactionSource, cornerRadius = size / 2, motionEnabled = enabled)
    } else {
        Modifier.clip(CircleShape).couiPressScale(interactionSource, enabled = enabled)
    }
    Box(
        modifier
            .size(size)
            .then(visibility)
            .then(panelMod)
            .then(anchor)
            .semantics { contentDescription = description }
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        val capture = if (sourceLayer == null) Modifier else Modifier.drawWithContent {
            sourceLayer.record { this@drawWithContent.drawContent() }
            sourceLayer.alpha = 1f
            drawLayer(sourceLayer)
        }
        Box(capture) { content() }
    }
}

/** Shared COUI 17 filled/tonal capsule action button. */
@Composable fun GlassActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    primary: Boolean = false, destructive: Boolean = false, enabled: Boolean = true,
    minHeight: Dp = Dp.Unspecified, backdrop: Backdrop? = LocalGlassBackdrop.current, fillWidth: Boolean = true) {
    val colors = COUITheme.colorScheme
    val resolvedHeight = if (minHeight != Dp.Unspecified) minHeight else if (fillWidth) ButtonDefaults.MinHeight else 30.dp
    val compact = !fillWidth && resolvedHeight < 42.dp
    val buttonColors = when {
        destructive -> ButtonDefaults.buttonColors(color = colors.error, contentColor = colors.onError)
        primary -> ButtonDefaults.buttonColorsPrimary()
        else -> ButtonDefaults.buttonColors(
            color = if (compact) colors.container8 else colors.secondaryButton,
        )
    }
    Button(
        onClick = onClick,
        modifier = if (fillWidth) modifier.fillMaxWidth() else modifier,
        enabled = enabled,
        minWidth = if (fillWidth) ButtonDefaults.MinWidth else ButtonDefaults.MinWidthSmall,
        minHeight = resolvedHeight,
        colors = buttonColors,
        insideMargin = if (compact) PaddingValues(horizontal = 14.dp, vertical = 4.dp) else PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        material = ButtonMaterial.None,
    ) {
        Text(label, style = if (compact) COUITheme.textStyles.buttonS else MusicTheme.typography.buttonPrimary)
    }
}

/** One COUI 17 material capsule for related toolbar actions; children keep independent click targets. */
@Composable fun GlassButtonGroup(modifier: Modifier = Modifier,
    backdrop: Backdrop? = LocalGlassBackdrop.current, content: @Composable RowScope.() -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier.materialPanel(
            interactionSource = interactionSource,
            cornerRadius = COUIRoundCorner.Full,
        ),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** An action inside [GlassButtonGroup]: COUI press feedback and semantics without a second panel. */
@Composable fun GlassGroupIconButton(onClick: () -> Unit, description: String, modifier: Modifier = Modifier,
    size: Dp = 44.dp, enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null, content: @Composable () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onClick = onClick,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
        )
    } else {
        Modifier.clickable(
            enabled = enabled,
            role = Role.Button,
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onClick = onClick,
        )
    }
    Box(
        modifier
            .size(size)
            .couiPressScale(interactionSource, enabled = enabled)
            .clip(CircleShape)
            .semantics { contentDescription = description }
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) { content() }
}
