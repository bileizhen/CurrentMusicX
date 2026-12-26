package io.github.currencortex.music.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.currencortex.music.ui.component.LocalMusicPageActive
import io.github.currencortex.music.ui.component.LocalPageContainerSettled
import io.github.currencortex.music.ui.component.coverRequestUrl
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.component.liquid.rememberCombinedBackdrop
import io.github.currencortex.music.ui.theme.LocalDarkTheme
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.theme.LocalContentColor
import io.github.suqi8.coui.kmp.theme.COUITheme

internal data class DetailBarStyle(val darkStatus: Boolean, val darkNavigation: Boolean, val widePosterBackground: Color?)
internal val LocalDetailBarStyle = compositionLocalOf<((DetailBarStyle?) -> Unit)?> { null }

/** The cover spans the system bars and hero, then fades into the actual list background. */
@Composable internal fun PlaylistPageLayout(cover: String, list: LazyListState,
    heroHeightPx: Int, tag: String, toolbar: @Composable (Float) -> Unit,
    pinnedBackdrop: Boolean = false, poster: Boolean = false, initialHeroHeight: Dp = 240.dp,
    portrait: Boolean = false, posterPull: PlaylistPullMotion? = null, posterTint: MutableState<Color?>? = null,
    recordPlaceholder: Boolean = false, content: @Composable (Dp) -> Unit) {
    PosterTheme(poster, posterTint) {
    val colors = COUITheme.colorScheme
    val density = LocalDensity.current
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + SettingsToolbarHeight
    val bottomNavInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val heroHeight = with(density) { heroHeightPx.takeIf { it > 0 }?.toDp() ?: initialHeroHeight }
    val progress = remember(list, heroHeightPx, pinnedBackdrop) { derivedStateOf {
        if (pinnedBackdrop) 1f
        else if (list.firstVisibleItemIndex > 0) 1f
        else (list.firstVisibleItemScrollOffset / (heroHeightPx * (if (poster) .88f else .4f)).coerceAtLeast(1f)).coerceIn(0f, 1f)
    } }
    val darkNavigation = LocalDarkTheme.current
    val darkStatusBackground = darkNavigation || remember(progress, pinnedBackdrop) {
        derivedStateOf { !pinnedBackdrop && progress.value < .8f }
    }.value
    // Artist subpages can replace the poster without changing the navigation route.
    val windowLayout = io.github.currencortex.music.ui.component.LocalMusicWindowLayout.current
    // Use the target color so the outer scene does not recompose on each tint animation frame.
    val widePosterBackground = if (poster && windowLayout.isWide) posterInk(posterTint?.value) else null
    val publishStyle = LocalDetailBarStyle.current
    if (LocalMusicPageActive.current && publishStyle != null) {
        DisposableEffect(publishStyle, darkStatusBackground, darkNavigation, widePosterBackground) {
            publishStyle(DetailBarStyle(darkStatusBackground, darkNavigation, widePosterBackground))
            onDispose { publishStyle(null) }
        }
    }
    val base = rememberGlassBackdrop()
    val body = rememberGlassBackdrop()
    val artworkVisible by remember(list, pinnedBackdrop) { derivedStateOf { pinnedBackdrop || list.firstVisibleItemIndex == 0 } }
    val rowBackdrop = if (artworkVisible) base else rememberSolidGlassBackdrop(base, colors.background)
    // At rest at the top, the list's content padding puts all rows below the
    // toolbar. Its buttons only see the artwork; don't replay every song into them.
    val rowsUnderToolbar = !pinnedBackdrop && list.canScrollBackward
    val headerBackdrop = if (rowsUnderToolbar && base != null && body != null) rememberCombinedBackdrop(base, body) else base
    val scene = LocalPageGlassScene.current
    // Keep text and controls inside a readable, cutout-safe column while the cover fills the window.
    val contentColumn = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .widthIn(max = windowLayout.contentMaxWidth).fillMaxWidth()
    SettingsUiScope {
    CompositionLocalProvider(LocalContentColor provides colors.labelPrimary) {
    Box(Modifier.fillMaxSize().graphicsLayer {
        // Reuse the composited page while it slides in. When it leaves, the remaining
        // visible area shrinks; drawing that directly avoids a full-page offscreen pass.
        compositingStrategy = if (scene?.entering() == true) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.testTag(tag), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.matchParentSize().then(if (base != null) Modifier.layerBackdrop(base) else Modifier)
            .background(colors.background)) {
            if (pinnedBackdrop) {
                PlaylistArtworkBackground(
                    cover = cover,
                    surface = colors.background,
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(0.62f),
                    ambientOnly = true,
                )
            } else if (poster) {
                PlaylistPoster(cover, colors.background, Modifier.fillMaxWidth()
                    .height(topInset + heroHeight + 8.dp).graphicsLayer {
                        translationY = if (list.firstVisibleItemIndex == 0) -list.firstVisibleItemScrollOffset.toFloat() else -size.height
                    }, artworkVisible, list, posterPull, posterTint, portrait, recordPlaceholder)
            } else {
                PlaylistArtworkBackground(cover, colors.background, Modifier.fillMaxWidth()
                    .height(topInset + heroHeight + 8.dp).graphicsLayer {
                        translationY = if (list.firstVisibleItemIndex == 0) -list.firstVisibleItemScrollOffset.toFloat() else -size.height
                    })
            }
        }
        CompositionLocalProvider(
            LocalGlassBackdrop provides rowBackdrop,
            LocalMusicBottomInset provides (LocalMusicBottomInset.current + bottomNavInset),
        ) {
            Box(contentColumn.fillMaxHeight()
                .then(if (rowsUnderToolbar && body != null) Modifier.layerBackdrop(body) else Modifier)) { content(topInset) }
        }
        CompositionLocalProvider(LocalGlassBackdrop provides headerBackdrop) {
            SettingsFloatingHeader(background = colors.background, opacity = { if (pinnedBackdrop) 0f else .9f * progress.value }) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Box(contentColumn.statusBarsPadding()) { toolbar(progress.value) }
                }
            }
        }
    }
    }
    }
    }
}

@Composable private fun PlaylistArtworkBackground(
    cover: String,
    surface: Color,
    modifier: Modifier,
    ambientOnly: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val containerSettled = LocalPageContainerSettled.current
    val dark = LocalDarkTheme.current
    Box(modifier.clipToBounds().background(if (ambientOnly) surface else Color(0xFF252931)).testTag("playlist_artwork_background")) {
        if (cover.isNotBlank()) AsyncImage(
            model = remember(context, cover, lifecycle) {
                // A pane already moving into view does not need a second animation under its blur.
                val fadeMs = if (containerSettled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) 220 else 0
                ImageRequest.Builder(context).data(coverRequestUrl(cover, 192)).size(192).crossfade(fadeMs).build()
            }, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
                .graphicsLayer {
                    scaleX = if (ambientOnly) 1.55f else 1.4f
                    scaleY = if (ambientOnly) 1.55f else 1.4f
                    alpha = if (ambientOnly) (if (dark) .46f else .22f) else 1f
                }
                .layout { image, constraints ->
                    // Only the blurred 192px artwork uses a smaller surface. The gradient, text
                    // and controls still draw at the device's native resolution.
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    val child = image.measure(Constraints.fixed((width / 4).coerceAtLeast(1), (height / 4).coerceAtLeast(1)))
                    layout(width, height) {
                        child.placeWithLayer(0, 0) {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = width.toFloat() / child.width
                            scaleY = height.toFloat() / child.height
                        }
                    }
                }
                .blur(if (ambientOnly) 22.dp else 12.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded))
        if (!ambientOnly) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = .30f), Color.Black.copy(alpha = .52f)))))
        }
        // Fade the artwork into the actual list color over the lower half. A flat
        // slope at both ends avoids a dark stripe followed by a short white ramp.
        val fade = remember(surface, ambientOnly) {
            val fadeStart = if (ambientOnly) .12f else .45f
            val fadeSpan = 1f - fadeStart
            Brush.verticalGradient(*buildList {
                add(0f to surface.copy(alpha = if (ambientOnly) .18f else 0f))
                for (step in 0..24) {
                    val t = step / 24f
                    val alpha = t * t * t * (t * (t * 6 - 15) + 10)
                    val blended = if (ambientOnly) .18f + .82f * alpha else alpha
                    add(fadeStart + fadeSpan * t to surface.copy(alpha = blended))
                }
            }.toTypedArray())
        }
        Box(Modifier.matchParentSize().background(fade))
    }
}
