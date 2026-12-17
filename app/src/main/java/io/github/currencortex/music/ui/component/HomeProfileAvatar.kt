package io.github.currencortex.music.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Fetch during home loading, then reveal only after both the image and launch have settled. */
@Composable fun HomeProfileAvatar(url: String?, ready: Boolean, onOpen: (String?, Rect?) -> Unit,
    decorationUrl: String? = null, decorationScale: Double = 1.0,
    avatarSize: androidx.compose.ui.unit.Dp = 42.dp, interactive: Boolean = true) {
    key(url) {
        var settled by remember { mutableStateOf(url == null) }
        var failed by remember { mutableStateOf(url == null) }
        var revealed by rememberSaveable { mutableStateOf(false) }
        val reveal = remember { Animatable(if (revealed) 1f else 0f) }
        var bounds by remember { mutableStateOf<Rect?>(null) }
        var launchBounds by remember { mutableStateOf<Rect?>(null) }
        var imageCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
        val launch = LocalLaunchBrand.current
        val launching = launch?.active == true
        val flight = LocalAvatarFlight.current
        val placement = LocalRootTabPlacement.current
        var frameLoaded by remember(decorationUrl) { mutableStateOf(false) }
        val landed = !launching && url != null && !failed && launch?.landedAvatarUrl == url
        SideEffect {
            if (launch?.active == true) {
                launch.avatarPending = !settled
                launch.avatar = launchBounds?.takeIf { settled && !failed && url != null }?.let {
                    AvatarFlightOrigin(url, it, decorationUrl.takeIf { frameLoaded }, decorationScale)
                }
            }
        }
        DisposableEffect(launch) {
            onDispose { if (launch?.active == true) { launch.avatar = null; launch.avatarPending = false } }
        }
        val originProvider by rememberUpdatedState<() -> AvatarFlightOrigin?>({
            val origin = if (settled && reveal.value > 0f && !launching)
                imageCoordinates?.takeIf { it.isAttached }?.boundsInRoot() else null
            origin?.takeIf { it.width > 0f && it.height > 0f && it.top >= 0f && (placement?.visible(it) != false) }?.let {
                AvatarFlightOrigin(if (failed) null else url, it, decorationUrl.takeIf { frameLoaded }, decorationScale)
            }
        })
        DisposableEffect(flight) {
            val provider = { originProvider() }
            flight?.homeOrigin = provider
            onDispose { if (flight != null && flight.homeOrigin === provider) flight.homeOrigin = null }
        }
        LaunchedEffect(settled && ready && !launching) {
            if (settled && ready && !launching && !revealed) {
                if (landed) reveal.snapTo(1f)
                else reveal.animateTo(1f, tween(380, easing = CubicBezierEasing(.2f, 0f, .2f, 1f)))
                revealed = true
            }
        }
        val outerSize = if (interactive) 48.dp else avatarSize + 6.dp
        Box(Modifier.size(outerSize).testTag("home_profile_avatar")
            .onGloballyPositioned {
                // Measure outside the reveal layer, whose initial scale is .84. Landing at
                // that transformed size would make the photo jump at the end of launch or tab return.
                val slot = placement?.landingBounds(it) ?: it.boundsInRoot()
                val insetRatio = ((outerSize - avatarSize) / 2f) / outerSize
                val inset = slot.width * insetRatio
                val resting = Rect(slot.left + inset, slot.top + inset, slot.right - inset, slot.bottom - inset)
                    .takeIf { rect -> rect.width > 0f && rect.height > 0f && rect.top >= 0f && placement?.visible(rect) != false }
                launchBounds = resting
                flight?.homeLanding = resting
            }
            .then(if (interactive) Modifier
                .semantics { contentDescription = "账号头像，打开我的" }
                .clickable(role = Role.Button, onClickLabel = "打开我的") {
                    val origin = if (settled && reveal.value > 0f) imageCoordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: bounds else null
                    onOpen(if (failed) null else url, origin)
                } else Modifier),
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(avatarSize).onGloballyPositioned { bounds = it.boundsInRoot() }
                .graphicsLayer {
                    val amount = if (landed) 1f else reveal.value
                    alpha = if (settled && !launching && flight?.active != true) amount else 0f
                    scaleX = .84f + .16f * amount; scaleY = scaleX
                    translationY = (1f - amount) * 3.dp.toPx()
                }.onGloballyPositioned {
                    imageCoordinates = it
                }) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(COUITheme.colorScheme.primary.copy(alpha = .08f)),
                    contentAlignment = Alignment.Center) {
                    if (failed) Icon(Icons.Default.Person, null, Modifier.size(avatarSize * .56f).testTag("home_avatar_fallback"),
                        tint = COUITheme.colorScheme.labelPrimary.copy(alpha = .55f))
                    if (url != null) AsyncImage(rememberAvatarRequest(url), contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                            .testTag(if (settled && !failed) "home_avatar_image" else "home_avatar_pending"),
                        onSuccess = { settled = true; failed = false }, onError = { settled = true; failed = true })
                }
                if (decorationUrl != null) DecorationImage(rememberDecorationRequest(decorationUrl), null,
                    Modifier.align(Alignment.Center).requiredSize(avatarSize * boundedDecorationScale(decorationScale))
                        .testTag("home_avatar_frame"),
                    contentScale = ContentScale.Fit, onSuccess = { frameLoaded = true }, onError = { frameLoaded = false })
            }
        }
    }
}

@Composable internal fun rememberAvatarRequest(url: String?): ImageRequest {
    val context = LocalContext.current
    return remember(context, url) { ImageRequest.Builder(context).data(url).size(256).build() }
}

internal fun boundedDecorationScale(scale: Double) = scale.takeIf { it.isFinite() }?.coerceIn(1.0, 2.5)?.toFloat() ?: 1f
@Composable internal fun rememberDecorationRequest(url: String): ImageRequest {
    val context = LocalContext.current
    return remember(context, url) { ImageRequest.Builder(context).data(url).size(512).allowHardware(false).build() }
}

@Composable internal fun SideRailMirrorAvatar(
    url: String?,
    avatarSize: androidx.compose.ui.unit.Dp = 36.dp,
    decorationUrl: String? = null,
    decorationScale: Double = 1.0,
) {
    Box(Modifier.size(avatarSize), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(COUITheme.colorScheme.primary.copy(alpha = .08f)),
            contentAlignment = Alignment.Center) {
            if (url == null) Icon(Icons.Default.Person, null, Modifier.size(avatarSize * .56f),
                tint = COUITheme.colorScheme.labelPrimary.copy(alpha = .55f))
            if (url != null) AsyncImage(rememberAvatarRequest(url), contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (decorationUrl != null) DecorationImage(rememberDecorationRequest(decorationUrl), null,
            Modifier.align(Alignment.Center).requiredSize(avatarSize * boundedDecorationScale(decorationScale)),
            contentScale = ContentScale.Fit)
    }
}

@Composable internal fun AvatarFlightPicture(url: String?, modifier: Modifier,
    decorationUrl: String? = null, decorationScale: Double = 1.0) {
    Box(modifier,
        contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(COUITheme.colorScheme.primary.copy(alpha = .08f)),
            contentAlignment = Alignment.Center) {
        if (url == null) Icon(Icons.Default.Person, null, Modifier.size(32.dp), tint = COUITheme.colorScheme.labelPrimary.copy(alpha = .55f))
        if (url != null) AsyncImage(rememberAvatarRequest(url), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (decorationUrl != null) DecorationImage(rememberDecorationRequest(decorationUrl), null,
            Modifier.requiredSize(64.dp * boundedDecorationScale(decorationScale)).testTag("flying_avatar_frame"),
            contentScale = ContentScale.Fit)
    }
}
