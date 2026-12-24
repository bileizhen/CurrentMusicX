package io.github.currencortex.music.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** End-of-list clearance for controls drawn over scrolling page content. */
val LocalMusicBottomInset = staticCompositionLocalOf { 0.dp }
/** Fixed composers avoid the dock without the extra clearance used by scrolling content. */
val LocalMusicComposerBottomInset = staticCompositionLocalOf { 0.dp }
/** Retained navigation pages yield input and animation while a sheet covers them. */
// This changes on each page transition. Invalidate only readers, not every row of retained pages.
val LocalMusicPageActive = androidx.compose.runtime.compositionLocalOf { true }

@Composable fun musicScrollPadding(padding: PaddingValues = PaddingValues(20.dp)): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(start = padding.calculateStartPadding(direction), top = padding.calculateTopPadding(),
        end = padding.calculateEndPadding(direction), bottom = padding.calculateBottomPadding() + LocalMusicBottomInset.current)
}

@Composable fun MusicTextAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    destructive: Boolean = false) {
    if (io.github.currencortex.music.ui.component.nativeui.LocalInTopAppBarActions.current) {
        io.github.suqi8.coui.kmp.basic.ToolbarTextButton(
            text = label,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            colors = if (destructive) {
                io.github.suqi8.coui.kmp.basic.IconButtonDefaults.toolbarTextButtonColors(
                    contentColor = COUITheme.colorScheme.error,
                )
            } else {
                io.github.suqi8.coui.kmp.basic.IconButtonDefaults.toolbarTextButtonColors()
            },
        )
        return
    }
    io.github.currencortex.music.ui.component.nativeui.SettingsActionButton(
        label = label,
        onClick = onClick,
        modifier = modifier,
        destructive = destructive,
        enabled = enabled,
        fillWidth = false,
    )
}

@Composable fun MusicSectionHeader(title: String, action: String? = null, onClick: () -> Unit = {}) {
    if(io.github.currencortex.music.ui.component.nativeui.LocalSettingsComponents.current) {
        io.github.currencortex.music.ui.component.nativeui.SettingsSectionHeader(title,action,onClick)
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        action?.let { MusicTextAction(it, onClick) }
    }
}

@Composable fun MusicDestinationRow(title: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    summary: String? = null, enabled: Boolean = true, chevron: Boolean = true) {
    val dialog = LocalMusicDialogContent.current
    val source = rememberPageNavigationSource(title, summary.orEmpty())
    val trailing: (@Composable () -> Unit)? = if (chevron) null else ({})
    io.github.currencortex.music.ui.component.nativeui.SettingsPreference(
        title = title,
        summary = summary,
        modifier = modifier.then(if (!dialog && chevron) source.modifier else Modifier),
        enabled = enabled,
        onClick = { if (!dialog && chevron) source.open(onClick) else onClick() },
        trailing = trailing,
    )
}

@Composable fun MusicTransportButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, playing: Boolean = false, direction: Int = 0, prominent: Boolean = false) {
    val color = if (prominent) COUITheme.colorScheme.labelOnColor else COUITheme.colorScheme.labelPrimary
    val ink = color.copy(alpha = if (enabled) 1f else .3f)
    Box(modifier.size(if (prominent) 64.dp else 48.dp)
        .background(if (prominent) COUITheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label; if (!enabled) disabled() },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(if (prominent) 28.dp else 22.dp)) {
            if (playing && direction == 0) {
                drawRect(ink, Offset(size.width * .22f, size.height * .16f), Size(size.width * .18f, size.height * .68f))
                drawRect(ink, Offset(size.width * .60f, size.height * .16f), Size(size.width * .18f, size.height * .68f))
            } else {
                val path = Path().apply {
                    if (direction < 0) { moveTo(size.width * .78f, size.height * .14f); lineTo(size.width * .25f, size.height * .5f); lineTo(size.width * .78f, size.height * .86f) }
                    else { moveTo(size.width * .22f, size.height * .14f); lineTo(size.width * .78f, size.height * .5f); lineTo(size.width * .22f, size.height * .86f) }
                    close()
                }
                drawPath(path, ink)
                if (direction != 0) drawRect(ink, Offset(size.width * if (direction > 0) .8f else .12f, size.height * .14f), Size(size.width * .08f, size.height * .72f))
            }
        }
    }
}
