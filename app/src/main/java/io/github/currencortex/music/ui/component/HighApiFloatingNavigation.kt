package io.github.currencortex.music.ui.component

import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop

/** API 33 material host: the dock owns geometry and the backdrop owns page sampling. */
@RequiresApi(33)
@Composable
fun HighApiFloatingNavigation(selectedIndex: Int, labels: List<String>, icons: List<ImageVector>,
    onSelect: (Int) -> Unit, blur: Boolean, glass: Boolean, content: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit = {}, selectedIcons: List<ImageVector> = icons) {
    if (!isRuntimeShaderSupported()) {
        Box(Modifier.fillMaxSize()) { content(); overlay() }
        return
    }
    val surface = COUITheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop(backgroundColor = surface)
    val dockBackdrop = rememberLayerBackdrop()
    val highlight = if (blur && glass) rememberGravityRotatedHighlight(iosIndicatorSpecular, -45f) else iosIndicatorSpecular
    Box(Modifier.fillMaxSize()) {
        // Keep the page at the same composition location when blur is toggled.
        Box(Modifier.fillMaxSize().then(if (blur) Modifier.layerBackdrop(backdrop) else Modifier)) { content() }
        CompositionLocalProvider(
            LocalMusicGlassSurface provides { modifier, body -> MusicGlassCapsule(backdrop, modifier, blur, glass, body) },
            // Side-rail capsules reuse this glass material concurrently (top nav, platform
            // switcher, mini player). Do not attach a shared LayerBackdrop here: COUI 2.3+
            // single-pass layerBackdrop draws its recorded GraphicsLayer directly, so sibling
            // writers would overwrite the same RenderNode and render identical capsules.
            LocalMusicDockSurface provides { modifier, shape, body ->
                Box(modifier.musicGlassMaterial(backdrop, blur, glass, highlight, shape)) { body() }
            },
            // Only the single-instance UnifiedMusicDock records into dockBackdrop so
            // FloatingBottomBar's sliding pill can sample the dock's glass and glow layer.
            LocalMusicUnifiedDockSurface provides { modifier, shape, body ->
                Box(modifier.then(if (blur) Modifier.layerBackdrop(dockBackdrop) else Modifier)
                    .musicGlassMaterial(backdrop, blur, glass, highlight, shape)) { body() }
            },
            LocalMusicSideWaterDrop provides if (blur) { modifier, motion, mirror ->
                HighApiSideWaterDrop(backdrop, modifier, motion, glass, mirror)
            } else null,
            LocalMusicNeutralSideWaterDrop provides if (blur) { modifier, motion, mirror ->
                HighApiSideWaterDrop(backdrop, modifier, motion, glass, mirror, neutralTint = true)
            } else null,
            LocalMusicDockNavigation provides { modifier ->
                if (!blur) PlainFloatingBar(selectedIndex, labels, icons, onSelect, modifier, embedded = true, selectedIcons = selectedIcons)
                else
                FloatingBottomBar(modifier.testTag(if (glass && blur) "glass_floating_bar" else if (blur) "blur_floating_bar" else "solid_floating_bar"),
                    selectedIndex = { selectedIndex }, onSelected = onSelect, backdrop = backdrop,
                    tabsCount = labels.size, isBlurEnabled = blur, isGlassEnabled = glass && blur, embedded = true,
                    dockBackdrop = dockBackdrop) {
                    val selectedLayer = LocalFloatingBottomBarSelectedLayer.current
                    labels.forEachIndexed { index, label ->
                        FloatingBottomBarItem({ onSelect(index) }, Modifier.testTag("tab_$index").semantics { selected = selectedIndex == index }) {
                            Icon(if (selectedLayer) selectedIcons[index] else icons[index], null)
                            Text(label, style = MusicTheme.typography.navLabel)
                        }
                    }
                }
            }) { overlay() }
    }
}
