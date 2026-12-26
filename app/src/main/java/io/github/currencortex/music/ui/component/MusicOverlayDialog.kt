package io.github.currencortex.music.ui.component

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import io.github.currencortex.music.ui.component.nativeui.rememberCouiPanelBlur
import io.github.currencortex.music.ui.theme.LocalAppearanceFontProfile
import io.github.currencortex.music.ui.theme.LocalCustomFont
import io.github.currencortex.music.ui.theme.LocalCustomTypeface
import io.github.currencortex.music.ui.theme.LocalDarkTheme
import io.github.currencortex.music.ui.theme.LocalMusicTypography
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.blur.MaterialBlurDefaults
import io.github.suqi8.coui.kmp.layout.DialogDefaults
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.DarkStyle
import io.github.suqi8.coui.kmp.theme.LocalContentColor
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.utils.COUIPopupUtils.Companion.DialogLayout

/** The root host owns removal, so conditional callers may disappear without cancelling exit. */
@Composable
fun MusicOverlayDialog(
    show: Boolean,
    modifier: Modifier = Modifier,
    title: String? = null,
    summary: String? = null,
    onDismissRequest: (() -> Unit)? = null,
    onDismissFinished: (() -> Unit)? = null,
    insideMargin: DpSize = DpSize(24.dp, 24.dp),
    outsideMargin: DpSize = DpSize(16.dp, 12.dp),
    alignContent: Boolean = true,
    backgroundColor: Color? = null,
    matchPanelMotion: Boolean = true,
    edgeToEdgeContent: Boolean = false,
    // A platform Dialog window sits above the root Scaffold; overlays inside one must render
    // into a Scaffold within that window or they land behind it.
    renderInRootScaffold: Boolean = true,
    content: @Composable () -> Unit,
) {
    val visible = remember { mutableStateOf(show) }
    SideEffect { visible.value = show }
    val dismiss = rememberUpdatedState(onDismissRequest)
    val styled = backgroundColor == null
    val colors = rememberUpdatedState(COUITheme.colorScheme)
    val backdrop = rememberUpdatedState(LocalMusicDialogBackdrop.current)
    val liquidGlass = rememberUpdatedState(io.github.currencortex.music.ui.component.nativeui.LocalLiquidGlassEnabled.current)
    val blur = rememberUpdatedState(io.github.currencortex.music.ui.component.nativeui.LocalGlassBlurEnabled.current)
    val commonStyle = rememberUpdatedState(styled)
    val inRootScaffold = rememberUpdatedState(renderInRootScaffold)
    val edgeContent = rememberUpdatedState(edgeToEdgeContent)
    val styles = rememberUpdatedState(COUITheme.textStyles)
    val musicTypography = rememberUpdatedState(LocalMusicTypography.current)
    val customFont = rememberUpdatedState(LocalCustomFont.current)
    val customTypeface = rememberUpdatedState(LocalCustomTypeface.current)
    val fontProfile = rememberUpdatedState(LocalAppearanceFontProfile.current)
    val darkTheme = rememberUpdatedState(LocalDarkTheme.current)
    val currentModifier = rememberUpdatedState(modifier)
    val currentTitle = rememberUpdatedState(title)
    val currentSummary = rememberUpdatedState(summary)
    val currentInsideMargin = rememberUpdatedState(insideMargin)
    val currentOutsideMargin = rememberUpdatedState(outsideMargin)
    val currentBackground = rememberUpdatedState(backgroundColor)
    val panelMotion = rememberUpdatedState(matchPanelMotion)
    val panelHeight = remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val bottomGap = WindowInsets.navigationBars.getBottom(density) + with(density) { outsideMargin.height.roundToPx() }
    val body = rememberUpdatedState(content)
    // DialogLayout retains its root entry through exit even when this caller is disposed.
    // Native OverlayDialog keeps entrance/layout/predictive back; the root owns exit + dim.
    // The root host stores this lambda in snapshot state. Keep its identity stable so
    // updating caller content cannot feed back into registering the same root overlay.
    val retainedContent: @Composable () -> Unit = remember {
        {
            CompositionLocalProvider(
                io.github.currencortex.music.ui.component.nativeui.LocalLiquidGlassEnabled provides liquidGlass.value,
                io.github.currencortex.music.ui.component.nativeui.LocalGlassBlurEnabled provides blur.value,
                LocalMusicTypography provides musicTypography.value,
                LocalCustomFont provides customFont.value,
                LocalCustomTypeface provides customTypeface.value,
                LocalAppearanceFontProfile provides fontProfile.value,
                LocalDarkTheme provides darkTheme.value,
            ) {
                COUITheme(colors = colors.value, textStyles = styles.value, darkStyle = DarkStyle.Enhanced) {
                    val panelBlur = if (commonStyle.value && inRootScaffold.value) {
                        rememberCouiPanelBlur(backdrop.value, MaterialBlurDefaults::dialog)
                    } else null
                    // A local host keeps native presentation inside the root's animated layer.
                    Scaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0, 0, 0, 0)) {
                        OverlayDialog(
                            show = true,
                            modifier = currentModifier.value.then(
                                if (panelMotion.value) Modifier.onSizeChanged { panelHeight.intValue = it.height } else Modifier,
                            ),
                            backgroundModifier = panelBlur?.backgroundModifier ?: Modifier,
                            insideMargin = DpSize(0.dp, 0.dp),
                            outsideMargin = currentOutsideMargin.value,
                            backgroundColor = currentBackground.value ?: panelBlur?.backgroundColor ?: DialogDefaults.backgroundColor(),
                            materialStroke = commonStyle.value && panelBlur != null,
                            enableWindowDim = false,
                            renderInRootScaffold = false,
                            onDismissRequest = { if (visible.value) dismiss.value?.invoke() },
                        ) {
                            Box(Modifier.fillMaxWidth().testTag("music_dialog_surface")) {
                                val inset = currentInsideMargin.value
                                CompositionLocalProvider(LocalMusicDialogContent provides true,
                                    LocalMusicDialogEdgeToEdge provides edgeContent.value,
                                    LocalContentColor provides colors.value.labelPrimary) {
                                    Column(Modifier.fillMaxWidth().padding(top = inset.height, bottom = if (edgeContent.value) 16.dp else inset.height)) {
                                        currentTitle.value?.let { Text(MusicTextFormat.stripTrailingTitlePeriod(it),
                                            Modifier.fillMaxWidth().padding(horizontal = inset.width)
                                                .testTag("music_dialog_title"),
                                            style = MusicTheme.typography.dialogTitle,
                                            textAlign = TextAlign.Center,
                                            color = colors.value.labelPrimary) }
                                        currentSummary.value?.let { Text(it,
                                            Modifier.fillMaxWidth().padding(horizontal = inset.width)
                                                .padding(top = MusicTypographySpacing.InnerGapLoose),
                                            style = MusicTheme.typography.bodySecondary,
                                            color = colors.value.labelSecondaryVariant) }
                                        Box(Modifier.fillMaxWidth().padding(top = if (currentTitle.value != null || currentSummary.value != null) (if (edgeContent.value) 8.dp else 16.dp) else 0.dp)
                                            .padding(horizontal = if (edgeContent.value) 0.dp else inset.width)) { body.value() }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    DialogLayout(visible = visible, enterTransition = EnterTransition.None,
        renderInRootScaffold = renderInRootScaffold,
        exitTransition = if (matchPanelMotion) slideOutVertically(tween(260,
            easing = CubicBezierEasing(.32f, 0f, .67f, .2f))) { fullHeight ->
                (panelHeight.intValue + bottomGap).takeIf { panelHeight.intValue > 0 }?.coerceAtMost(fullHeight) ?: fullHeight
            } else null,
        dimEnterTransition = if (matchPanelMotion) fadeIn(tween(260)) else null,
        dimExitTransition = if (matchPanelMotion) fadeOut(tween(260)) else null,
        onDismissFinished = onDismissFinished, content = retainedContent)
}
