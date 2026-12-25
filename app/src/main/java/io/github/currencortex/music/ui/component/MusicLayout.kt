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
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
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
    if(io.github.currencortex.music.ui.component.nativeui.LocalSettingsComponents.current) {
        // GlassActionButton renders a COUI capsule on settings pages and the app's glass pill
        // everywhere else, so product pages keep the action they were designed with.
        io.github.currencortex.music.ui.component.nativeui.GlassActionButton(label,onClick,modifier,
            destructive=destructive,enabled=enabled,fillWidth=false)
        return
    }
    Text(label, modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp)
        .padding(horizontal = if (LocalMusicDialogContent.current) 0.dp else 8.dp, vertical = 12.dp),
        style = MusicTheme.typography.actionLink,
        color = (if (destructive) COUITheme.colorScheme.error else COUITheme.colorScheme.primary).copy(alpha = if (enabled) 1f else .4f))
}

@Composable fun MusicSectionHeader(title: String, action: String? = null, onClick: () -> Unit = {}) {
    if(io.github.currencortex.music.ui.component.nativeui.LocalSettingsComponents.current) {
        io.github.currencortex.music.ui.component.nativeui.SettingsSectionHeader(title,action,onClick)
        return
    }
    Row(Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.InnerGapLoose), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
        action?.let { MusicTextAction(it, onClick) }
    }
}

@Composable fun MusicDestinationRow(title: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    summary: String? = null, enabled: Boolean = true, chevron: Boolean = true) {
    val dialog = LocalMusicDialogContent.current
    val press = rememberMusicDialogPress()
    val clicks = remember { MutableInteractionSource() }
    val ink = COUITheme.colorScheme.labelPrimary
    val source=rememberPageNavigationSource(title,summary.orEmpty())
    if(io.github.currencortex.music.ui.component.nativeui.LocalSettingsComponents.current&&!dialog) {
        // Settings pages get COUI's native chevron; product pages keep the app's own "›" glyph
        // (and suppress the row's built-in arrow when the caller asked for none).
        val settingsPage = io.github.currencortex.music.ui.component.nativeui.LocalCouiSettingsPage.current
        val trailing: (@Composable () -> Unit)? = when {
            settingsPage -> if (chevron) null else ({})
            else -> ({
                if (chevron) Text("›", style = COUITheme.textStyles.headlineM.copy(fontWeight = FontWeight.Normal),
                    color = COUITheme.colorScheme.labelTertiary)
            })
        }
        io.github.currencortex.music.ui.component.nativeui.SettingsPreference(title,summary,
            modifier.then(if(chevron)source.modifier else Modifier),enabled,
            onClick={if(chevron)source.open(onClick)else onClick()}, trailing = trailing)
        return
    }
    Row(modifier.then(if(!dialog&&chevron)source.modifier else Modifier).fillMaxWidth().then(if (dialog) Modifier.drawBehind {
        drawRect(ink.copy(alpha = .06f * press.amount.value))
    }.then(if (enabled) Modifier.musicDialogRowPress(press) else Modifier) else Modifier)
        .clickable(enabled = enabled, role = Role.Button, interactionSource = clicks,
            indication = if (dialog) null else androidx.compose.foundation.LocalIndication.current,
            onClick = {if(!dialog&&chevron)source.open(onClick)else onClick()})
        .heightIn(min = if (dialog) 48.dp else 52.dp)
        .padding(horizontal = if (!dialog) 16.dp else if (LocalMusicDialogEdgeToEdge.current) 24.dp else 0.dp,
            vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MusicTheme.typography.preferenceTitle,
                color = COUITheme.colorScheme.labelPrimary.copy(alpha = if (enabled) 1f else .4f))
            summary?.let { Text(it, style = MusicTheme.typography.preferenceSummary,
                color = COUITheme.colorScheme.labelSecondaryVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (chevron) Text("›", Modifier.padding(start = 12.dp),
            style = COUITheme.textStyles.headlineM.copy(fontWeight = FontWeight.Normal),
            color = COUITheme.colorScheme.labelTertiary)
    }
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
