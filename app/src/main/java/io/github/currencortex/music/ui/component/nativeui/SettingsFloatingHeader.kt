// SPDX-License-Identifier: GPL-3.0-only
// FloatingHeader scrim adapted from upstream lib/ui/sheet_header.dart and scaffold.dart
// @ 7fd417fb9a9a277c6a9339a8ac87f907df7c25f7. The original is a scrim, not a blur filter.
package io.github.currencortex.music.ui.component.nativeui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.currencortex.music.ui.component.LocalRootBackgroundActive
import io.github.currencortex.music.ui.component.LocalRootBackgroundBackdrop
import io.github.currencortex.music.ui.component.LocalRootTabSwipe
import io.github.currencortex.music.ui.component.RootMotionItem
import io.github.currencortex.music.ui.component.liquid.rememberCombinedBackdrop
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.blur.TopAppBarGlow
import io.github.suqi8.coui.kmp.blur.TopAppBarGlowDefaults
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.theme.COUITheme

internal val SettingsToolbarHeight=72.dp

/** CommonScaffold's unpushed pageTitle bar: 24/30sp, 600 weight, 72dp tall. */
@Composable internal fun SettingsRootTopBar(title:String,modifier:Modifier=Modifier,
    titleContent:(@Composable ()->Unit)?=null,
    centerContent:(@Composable RowScope.()->Unit)?=null,
    actions:@Composable RowScope.()->Unit={}) {
    Box(modifier.fillMaxWidth().statusBarsPadding()) {
        RootMotionItem {
        Row(Modifier.fillMaxWidth().height(SettingsToolbarHeight).padding(horizontal=16.dp)
            .then(LocalRootTabSwipe.current),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if(centerContent!=null) {
                if(titleContent!=null)Box{titleContent()}
                else Text(title,Modifier.semantics {heading()},style=MusicTheme.typography.pageTitle,
                    maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=COUITheme.colorScheme.labelPrimary)
                centerContent()
            } else {
                if(titleContent!=null)Box(Modifier.weight(1f)){titleContent()}
                else Text(title,Modifier.weight(1f).semantics {heading()},style=MusicTheme.typography.pageTitle,
                    maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=COUITheme.colorScheme.labelPrimary)
            }
            CompositionLocalProvider(LocalInTopAppBarActions provides true) { actions() }
        }
        }
    }
}

/** A sibling of the captured body, never part of its own backdrop. Its visual overhang is
 * pointer-transparent; the status/toolbar area blocks taps through to scrolled preferences. */
@Composable internal fun SettingsFloatingHeader(modifier:Modifier=Modifier,
    background:Color=COUITheme.colorScheme.background,
    toolbarHeight:Dp=SettingsToolbarHeight,
    opacity:()->Float={ .9f },
    content:@Composable ()->Unit) {
    val status=WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier.fillMaxWidth().testTag("settings_floating_header")
        .pointerInput(Unit) {
            // This node supplies the header's hit region. Child buttons still own their taps.
            awaitEachGesture {
                awaitFirstDown(false,PointerEventPass.Final)
                do {val event=awaitPointerEvent(PointerEventPass.Final)}while(event.changes.any {it.pressed})
            }
        }) {
        Box(Modifier.matchParentSize().layout {measurable,constraints->
            val height=constraints.maxHeight+16.dp.roundToPx()
            val child=measurable.measure(constraints.copy(minHeight=height,maxHeight=height))
            layout(constraints.maxWidth,constraints.maxHeight){child.place(0,0)}
        }.headerScrim(background,status,toolbarHeight,opacity))
        content()
    }
}

/** COUI 17 page host with [TopAppBarGlow] condensed-light blur and popup material blur. */
@Composable internal fun SettingsScrollLayout(modifier:Modifier=Modifier,
    background:Color=COUITheme.colorScheme.background,topBar:@Composable ()->Unit,
    toolbarHeight:Dp=SettingsToolbarHeight,
    footer:@Composable androidx.compose.foundation.layout.BoxScope.()->Unit={},
    glassOverContent:Boolean=true,
    drawBackground:Boolean=true,
    enableGlowBackdrop:Boolean=true,
    headerScrimAlpha:()->Float={ 1f },
    content:@Composable (topInset:Dp)->Unit) {
    val rootBgActive=LocalRootBackgroundActive.current && background==COUITheme.colorScheme.background
    val rootBackdrop=if(rootBgActive) LocalRootBackgroundBackdrop.current else null
    val base=if(!enableGlowBackdrop) null else if(rootBgActive) rootBackdrop else rememberGlassBackdrop()
    val glowBackdrop=if(!enableGlowBackdrop) null else rememberCouiGlowBackdrop(background, enabled = !rootBgActive)
    val popupMaterialBlur=if(!enableGlowBackdrop) null else rememberCouiPopupMaterialBlur(glowBackdrop)
    val combined=if(base!=null&&glowBackdrop!=null&&glassOverContent)rememberCombinedBackdrop(base,glowBackdrop)else base
    val status=WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density=LocalDensity.current
    var measuredHeaderPx by remember { mutableIntStateOf(0) }
    val inset=if(measuredHeaderPx>0) with(density) { measuredHeaderPx.toDp() } else status+toolbarHeight
    var contentScrolledPx by remember { mutableFloatStateOf(0f) }
    val scrollTracker=remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0f && consumed.y == 0f) {
                    contentScrolledPx = 0f
                } else if (consumed.y != 0f) {
                    contentScrolledPx = (contentScrolledPx - consumed.y).coerceAtLeast(0f)
                }
                return Offset.Zero
            }
        }
    }
    CompositionLocalProvider(LocalPopupMaterialBlur provides popupMaterialBlur) {
    Box(modifier) {
        if(drawBackground && !rootBgActive) {
            Box(Modifier.matchParentSize().then(if(base!=null)Modifier.layerBackdrop(base)else Modifier).background(background))
        }
        // Rows only sample the flat fill (or shared root wallpaper when active). The top bar glow
        // and popups sit outside this recording so there is never self-sampling.
        val rowBackdrop=if(!enableGlowBackdrop) null else if(rootBgActive) rootBackdrop else rememberSolidGlassBackdrop(base, background)
        CompositionLocalProvider(LocalGlassBackdrop provides rowBackdrop) {
            Box(Modifier.fillMaxSize().nestedScroll(scrollTracker)
                .then(if(glowBackdrop!=null)Modifier.layerBackdrop(glowBackdrop)else Modifier)) {
                content(inset)
            }
        }
        CompositionLocalProvider(LocalGlassBackdrop provides combined) {
            val extraHeightPx=with(density) { TopAppBarGlowDefaults.ExtraHeight.roundToPx() }
            val glowThresholdPx=with(density) { TopAppBarGlowDefaults.AlphaScrollThreshold.toPx() }
            Box(Modifier.fillMaxWidth().testTag("settings_floating_header")
                .onSizeChanged { if (it.height > 0 && it.height != measuredHeaderPx) measuredHeaderPx = it.height }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(false,PointerEventPass.Final)
                        do {val event=awaitPointerEvent(PointerEventPass.Final)}while(event.changes.any {it.pressed})
                    }
                }) {
                Box(Modifier.matchParentSize().layout { measurable, constraints ->
                    val height=constraints.maxHeight+extraHeightPx
                    val child=measurable.measure(constraints.copy(minHeight=height,maxHeight=height))
                    layout(constraints.maxWidth,constraints.maxHeight){child.place(0,0)}
                }) {
                    if (!enableGlowBackdrop) {
                        Box(Modifier.fillMaxSize().drawBehind {
                            val sheetAlpha = headerScrimAlpha().coerceIn(0f, 1f)
                            val scrollProgress = if (glowThresholdPx > 0f) (contentScrolledPx / glowThresholdPx).coerceIn(0f, 1f) else 0f
                            val scrimAlpha = sheetAlpha * scrollProgress
                            if (scrimAlpha > 0.001f) {
                                drawRect(
                                    brush = Brush.verticalGradient(listOf(
                                        background.copy(alpha = 0.96f * scrimAlpha),
                                        background.copy(alpha = 0.88f * scrimAlpha),
                                        Color.Transparent,
                                    )),
                                )
                            }
                        })
                    } else if (rootBgActive) {
                        Box(Modifier.fillMaxSize().drawBehind {
                            val progress = if (glowThresholdPx > 0f) (contentScrolledPx / glowThresholdPx).coerceIn(0f, 1f) else 0f
                            drawRect(
                                Brush.verticalGradient(listOf(
                                    background.copy(alpha = 0.22f + 0.56f * progress),
                                    background.copy(alpha = 0.08f + 0.36f * progress),
                                    Color.Transparent,
                                )),
                            )
                        })
                    } else if (glowBackdrop != null) {
                        TopAppBarGlow(
                            backdrop = glowBackdrop,
                            scrollOffsetPx = { contentScrolledPx },
                            isDark = COUITheme.isDark,
                            baseColor = background,
                            enabled = true,
                        )
                    } else {
                        Box(Modifier.fillMaxSize().padding(bottom = TopAppBarGlowDefaults.ExtraHeight).background(background))
                    }
                }
                topBar()
            }
            footer()
        }
    }
    }
}
