package io.github.currencortex.music.feature.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import kotlin.math.round
import kotlin.math.roundToInt

internal enum class PlayerPagerArtworkRole { COVER, LYRICS, QUEUE }
internal val PlayerPagerArtworkGeometry = SemanticsPropertyKey<PlayerArtworkFrame>("PlayerPagerArtworkGeometry")
internal val PlayerSharedTitleGeometry = SemanticsPropertyKey<Rect>("PlayerSharedTitleGeometry")
internal val PlayerSharedSubtitleGeometry = SemanticsPropertyKey<Rect>("PlayerSharedSubtitleGeometry")
internal val PlayerSharedTextLayouts = SemanticsPropertyKey<List<TextLayoutResult>>("PlayerSharedTextLayouts")
internal val PlayerSharedTextWeights = SemanticsPropertyKey<List<Float>>("PlayerSharedTextWeights")

internal class PlayerSharedTextSnapshot(text: String) {
    var text by mutableStateOf(text)
    var layout by mutableStateOf<TextLayoutResult?>(null)
    val ready get() = layout?.layoutInput?.text?.text == text
}

/** The same quadratic arc is used for all three elements and both page transitions. */
internal fun playerElementArc(start: Rect, end: Rect, progress: Float, bend: Float): Rect {
    val p = progress.coerceIn(0f, 1f)
    val arc = 4 * p * (1 - p) * bend
    val center = start.center * (1 - p) + end.center * p + Offset(arc * .5f, -arc)
    val size = Size(start.width * (1 - p) + end.width * p, start.height * (1 - p) + end.height * p)
    return Rect(center - Offset(size.width / 2, size.height / 2), size)
}

internal class PlayerPagerArtworkTransition(val progress: () -> Float, val queueProgress: () -> Float = { 0f }) {
    var immersive by mutableStateOf(false)
    var square by mutableStateOf(false)
    var root by mutableStateOf<LayoutCoordinates?>(null)
    var mainPage by mutableStateOf<LayoutCoordinates?>(null)
    var queuePage by mutableStateOf<LayoutCoordinates?>(null)
    var container by mutableStateOf<LayoutCoordinates?>(null)
    var coverPage by mutableStateOf<LayoutCoordinates?>(null)
    var lyricsPage by mutableStateOf<LayoutCoordinates?>(null)
    var cover by mutableStateOf<LayoutCoordinates?>(null)
    var lyrics by mutableStateOf<LayoutCoordinates?>(null)
    var queue by mutableStateOf<LayoutCoordinates?>(null)
    val titles = mutableStateMapOf<PlayerPagerArtworkRole, LayoutCoordinates>()
    val subtitles = mutableStateMapOf<PlayerPagerArtworkRole, LayoutCoordinates>()
    val titleLayouts = mutableStateMapOf<PlayerPagerArtworkRole, PlayerSharedTextSnapshot>()
    val subtitleLayouts = mutableStateMapOf<PlayerPagerArtworkRole, PlayerSharedTextSnapshot>()
    private var endpoints by mutableStateOf<Pair<Rect, Rect>?>(null)
    private var coverTitleBounds by mutableStateOf<Rect?>(null)
    private var titleEndpoints by mutableStateOf<Pair<Rect, Rect>?>(null)
    private var subtitleEndpoints by mutableStateOf<Pair<Rect, Rect>?>(null)
    private var queueBounds by mutableStateOf<Rect?>(null)
    private var queueTitle by mutableStateOf<Rect?>(null)
    private var queueSubtitle by mutableStateOf<Rect?>(null)
    var paneOffset by mutableStateOf(Offset.Zero)
        private set
    val ready get() = root?.isAttached == true && mainPage?.isAttached == true && container?.isAttached == true &&
        coverPage?.isAttached == true && lyricsPage?.isAttached == true && cover?.isAttached == true && lyrics?.isAttached == true
    val queueReady get() = ready && queuePage?.isAttached == true && queue?.isAttached == true && queueBounds != null
    /** The pager is between pages (or on the way to the queue); the canvas owns the glyphs. */
    fun textFlying(): Boolean = progress() > 0.001f || queueProgress() > 0.001f
    fun textReady(subtitle: Boolean): Boolean {
        val layouts = if (subtitle) subtitleLayouts else titleLayouts
        return ready && (if (subtitle) subtitleEndpoints else titleEndpoints) != null &&
            layouts[PlayerPagerArtworkRole.COVER]?.ready == true && layouts[PlayerPagerArtworkRole.LYRICS]?.ready == true &&
            (queueProgress() <= 0f || queueReady && (if (subtitle) queueSubtitle else queueTitle) != null &&
                layouts[PlayerPagerArtworkRole.QUEUE]?.ready == true)
    }

    /** Measure within unscrolled pages so layer updates cannot feed motion back into its endpoints. */
    fun updateBounds() {
        if (!ready) { endpoints = null; coverTitleBounds = null; titleEndpoints = null; subtitleEndpoints = null; return }
        paneOffset = mainPage!!.localPositionOf(container!!, Offset.Zero)
        fun bounds(page: LayoutCoordinates?, child: LayoutCoordinates?): Rect? {
            if (page?.isAttached != true || child?.isAttached != true) return null
            return Rect(page.localPositionOf(child, Offset.Zero), Size(child.size.width.toFloat(), child.size.height.toFloat()))
        }
        fun pair(nodes: Map<PlayerPagerArtworkRole, LayoutCoordinates>): Pair<Rect, Rect>? {
            val start = bounds(coverPage, nodes[PlayerPagerArtworkRole.COVER]) ?: return null
            val end = bounds(lyricsPage, nodes[PlayerPagerArtworkRole.LYRICS]) ?: return null
            return start to end
        }
        val coverBounds = if (immersive) Rect(-paneOffset, Size(root!!.size.width.toFloat(), root!!.size.height.toFloat()))
            else bounds(coverPage, cover)!!
        endpoints = coverBounds to bounds(lyricsPage, lyrics)!!
        coverTitleBounds = bounds(coverPage, titles[PlayerPagerArtworkRole.COVER])
        titleEndpoints = pair(titles)
        subtitleEndpoints = pair(subtitles)
        // Queue coordinates are relative to its full-size translating layer, not the window.
        queueBounds = bounds(queuePage, queue)?.translate(-paneOffset)
        queueTitle = bounds(queuePage, titles[PlayerPagerArtworkRole.QUEUE])?.translate(-paneOffset)
        queueSubtitle = bounds(queuePage, subtitles[PlayerPagerArtworkRole.QUEUE])?.translate(-paneOffset)
    }

    private fun element(pair: Pair<Rect, Rect>?, destination: Rect?, bend: Float): Rect? {
        val (start, end) = pair ?: return null
        if (!ready) return null
        val pager = playerElementArc(start, end, progress(), bend)
        val q = queueProgress().coerceIn(0f, 1f)
        return if (queueReady && destination != null) playerElementArc(pager, destination, q, bend)
            // An empty or different queue has no matching destination; leave with the source page.
            else pager.translate(Offset(0f, -(mainPage?.size?.height ?: 0) * q))
    }
    fun frame(bend: Float, rotation: Float): PlayerArtworkFrame? {
        val bounds = element(endpoints, queueBounds, bend) ?: return null
        return PlayerArtworkFrame(progress().coerceIn(0f, 1f), bounds, rotation)
    }
    fun textFrame(subtitle: Boolean, bend: Float): Rect? = if (subtitle)
        element(subtitleEndpoints, queueSubtitle, bend) else element(titleEndpoints, queueTitle, bend)
    fun immersion(): Float = if (immersive) (1 - progress().coerceIn(0f, 1f)) *
        (1 - queueProgress().coerceIn(0f, 1f)) else 0f
    /** Use the stationary cover page, so dragging never shifts the fade's measured endpoint. */
    fun coverFadeEndFraction(gap: Float): Float? {
        val coverBounds = endpoints?.first ?: return null
        val title = coverTitleBounds ?: return null
        if (!immersive || coverBounds.height <= 0f) return null
        return ((title.top - coverBounds.top - gap) / coverBounds.height).coerceIn(0f, 1f)
    }
    fun cornerRadius(bounds: Rect, queueRadius: Float): Float {
        val q = if (queueReady) queueProgress().coerceIn(0f, 1f) else 0f
        return bounds.size.minDimension * (if (square) .05f else .5f) * (1 - immersion()) * (1 - q) + queueRadius * q
    }
    fun settledCoverBounds(): Rect? = if (ready && !immersive) endpoints?.first?.translate(paneOffset) else null
}
internal val LocalPlayerPagerArtwork = staticCompositionLocalOf<PlayerPagerArtworkTransition?> { null }

/** Native text supplies layout and accessibility; only the moving visual is shared. */
internal fun Modifier.playerSharedText(role: PlayerPagerArtworkRole?, subtitle: Boolean = false): Modifier = composed {
    val transfer = LocalPlayerPagerArtwork.current
    if (transfer == null || role == null) return@composed this
    val nodes = if (subtitle) transfer.subtitles else transfer.titles
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    DisposableEffect(transfer, role, subtitle) { onDispose {
        if (nodes[role] === coordinates) { nodes.remove(role); transfer.updateBounds() }
    } }
    val sheetText = LocalPlayerSheetText.current
    onGloballyPositioned { coordinates = it; nodes[role] = it; transfer.updateBounds() }
        .graphicsLayer {
            // At rest the real Text is visible, so a marquee scrolls; during a page or sheet
            // flight the canvas draws cached glyphs instead and this copy steps aside.
            val canvasDraws = transfer.textReady(subtitle) &&
                (transfer.textFlying() || sheetText?.moving(subtitle) == true)
            alpha = if (canvasDraws) 0f else 1f
        }
}

/** Capture each endpoint's real font, line breaks and ellipsis once during normal measurement. */
@Composable internal fun PlayerSongText(text: String, modifier: Modifier = Modifier,
    role: PlayerPagerArtworkRole? = null, subtitle: Boolean = false, color: Color,
    style: TextStyle = if (subtitle) MusicTheme.typography.playerHeaderArtist else MusicTheme.typography.playerHeaderTitle,
    maxLines: Int = 1, overflow: TextOverflow = TextOverflow.Ellipsis) {
    val transfer = LocalPlayerPagerArtwork.current
    val snapshots = if (subtitle) transfer?.subtitleLayouts else transfer?.titleLayouts
    val snapshot = remember(transfer, role, subtitle) { PlayerSharedTextSnapshot(text) }
    SideEffect {
        snapshot.text = text
        if (role != null) snapshots?.set(role, snapshot)
    }
    DisposableEffect(snapshots, role, snapshot) { onDispose {
        if (role != null && snapshots?.get(role) === snapshot) snapshots.remove(role)
    } }
    Text(text, modifier.playerSharedText(role, subtitle), color = color, style = style,
        maxLines = maxLines, overflow = overflow, onTextLayout = { snapshot.layout = it })
}

/**
 * One line that scrolls when it does not fit, like the ColorOS player title. Compose's
 * `basicMarquee` stayed still in this player's composition, so the scroll is driven here: the
 * text is measured unbounded, clipped by its box, and translated by an infinite transition.
 * The line scrolls only until its last glyph reaches the right edge, then returns, so no frame
 * is left blank. A [rememberInfiniteTransition] owns the motion so a re-measure or a page swipe
 * cannot cancel the loop mid-scroll.
 */
@Composable internal fun PlayerMarqueeText(text: String, modifier: Modifier = Modifier,
    role: PlayerPagerArtworkRole? = null, subtitle: Boolean = false, color: Color,
    style: TextStyle = if (subtitle) MusicTheme.typography.playerArtist else MusicTheme.typography.playerTitle) {
    val transfer = LocalPlayerPagerArtwork.current
    val snapshots = if (subtitle) transfer?.subtitleLayouts else transfer?.titleLayouts
    val snapshot = remember(transfer, role, subtitle) { PlayerSharedTextSnapshot(text) }
    SideEffect {
        snapshot.text = text
        if (role != null) snapshots?.set(role, snapshot)
    }
    DisposableEffect(snapshots, role, snapshot) { onDispose {
        if (role != null && snapshots?.get(role) === snapshot) snapshots.remove(role)
    } }
    val shared = modifier.playerSharedText(role, subtitle)
    val density = LocalDensity.current
    val fadePx = with(density) { 24.dp.toPx() }
    BoxWithConstraints(shared.fillMaxWidth()) {
        val availablePx = constraints.maxWidth
        var textWidthPx by remember(text) { mutableIntStateOf(0) }
        val speedPx = with(density) { 40.dp.toPx() } // 40dp per second
        val overflows = textWidthPx > availablePx && availablePx != Int.MAX_VALUE
        // Travel exactly the hidden part, so the line stops with its last glyph at the right
        // edge and never leaves a blank frame; the return leg then springs back to the start.
        val distance = (textWidthPx - availablePx).coerceAtLeast(0)
        // Only a scrolling line requests frames; a title that fits stays perfectly still.
        val scrollProgress = if (overflows) {
            val scrollMs = (distance / speedPx * 1000f).toInt().coerceAtLeast(600)
            val returnMs = (distance / speedPx * 800f).toInt().coerceAtLeast(500)
            val holdMs = 1200
            val endHoldMs = 900
            rememberInfiniteTransition(label = "player_marquee").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = holdMs + scrollMs + endHoldMs + returnMs
                        0f at holdMs using LinearEasing
                        1f at holdMs + scrollMs using LinearEasing
                        1f at holdMs + scrollMs + endHoldMs
                        0f at holdMs + scrollMs + endHoldMs + returnMs using FastOutSlowInEasing
                    },
                    repeatMode = RepeatMode.Restart,
                ),
                label = "player_marquee_progress",
            )
        } else null
        // Soft edges, like ColorOS: a side fades only while it actually hides glyphs, so the
        // first character is not dimmed at rest and the last one is not dimmed at the end.
        Box(
            Modifier.fillMaxWidth().clipToBounds().drawWithContent {
                if (!overflows) { drawContent(); return@drawWithContent }
                val canvas = drawContext.canvas
                canvas.saveLayer(Rect(0f, 0f, size.width, size.height), Paint())
                drawContent()
                val progress = scrollProgress?.value ?: 0f
                val left = if (progress > 0.002f) fadePx else 0f
                val right = if (progress < 0.998f) fadePx else 0f
                val width = size.width.coerceAtLeast(1f)
                val stops: List<Pair<Float, Color>> = buildList {
                    if (left > 0f) { add(0f to Color.Transparent); add((left / width).coerceAtMost(1f) to Color.Black) }
                    else add(0f to Color.Black)
                    if (right > 0f) { add(((width - right) / width).coerceAtLeast(0f) to Color.Black); add(1f to Color.Transparent) }
                    else add(1f to Color.Black)
                }
                drawRect(
                    brush = Brush.horizontalGradient(colorStops = *stops.toTypedArray()),
                    blendMode = BlendMode.DstIn,
                )
                canvas.restore()
            },
        ) {
        Text(text,
            Modifier.wrapContentWidth(align = Alignment.Start, unbounded = true)
                // Read the animation in the placement phase: reading it here in composition
                // would recompose the player title every frame.
                .offset {
                    val progress = scrollProgress?.value ?: 0f
                    val dx = if (overflows) -(progress * distance).roundToInt() else 0
                    IntOffset(dx, 0)
                },
            color = color, style = style,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
            onTextLayout = { snapshot.layout = it; textWidthPx = it.size.width })
        }
    }
}

/** One artwork and one pair of text layers bridge cover, lyrics and queue, including reversed drags. */
@Composable internal fun PlayerPagerArtwork(transfer: PlayerPagerArtworkTransition, song: Song?, drawText: Boolean = true,
    concept: Boolean = false, videoAlpha: () -> Float = { 0f }) {
    val sheet = LocalPlayerArtworkTransition.current
    val sheetText = LocalPlayerSheetText.current
    SideEffect { sheetText?.target = transfer }
    DisposableEffect(sheetText, transfer) { onDispose { if (sheetText?.target === transfer) sheetText.target = null } }
    val sheetProgress = LocalPlayerSheetProgress.current
    val rotation = LocalPlayerArtworkRotation.current
    val density = LocalDensity.current
    val bend = with(density) { 20.dp.toPx() }
    val geometry = remember(transfer, bend) { derivedStateOf { transfer.frame(bend, 0f) } }
    val ready by remember(geometry) { derivedStateOf { geometry.value != null } }
    val destination = remember(transfer, sheet, bend) {
        {
            val root = sheet?.sheet?.takeIf { it.isAttached }
            val pane = transfer.root?.takeIf { it.isAttached }
            if (root == null || pane == null || root.findRootCoordinates() !== pane.findRootCoordinates()) null
            else transfer.frame(bend, 0f)?.bounds?.translate(transfer.paneOffset + root.localPositionOf(pane, Offset.Zero))
        }
    }
    SideEffect {
        if (transfer.ready) { sheet?.target = transfer.root; sheet?.destination = destination }
        sheet?.immersiveArtwork = transfer.takeIf { it.immersive }
    }
    DisposableEffect(transfer, sheet) { onDispose {
        if (sheet?.destination === destination) { sheet?.destination = null; sheet?.target = null; sheet?.immersiveArtwork = null }
    } }
    if (!ready) return
    if (transfer.immersive) {
        val queueRadius = with(density) { 8.dp.toPx() }
        val contentGap = with(density) { 12.dp.toPx() }
        val sheetOffset = LocalPlayerSheetOffset.current
        val moving by remember(sheet) { derivedStateOf { sheet?.moving == true } }
        val visual = remember(transfer, sheet, sheetOffset, geometry) { derivedStateOf {
            val destinationBounds = geometry.value?.bounds?.translate(transfer.paneOffset) ?: return@derivedStateOf null
            val p = sheetProgress().coerceIn(0f, 1f)
            val source = sheet?.origin
            val viewport = sheet?.viewport
            if (sheet?.moving == true && source != null && viewport != null) {
                val start = source.bounds.translate(-viewport.topLeft)
                PlayerArtworkFrame(p, playerSheetElementArc(start, destinationBounds, p).translate(-sheetOffset()), 0f)
            } else PlayerArtworkFrame(1f, destinationBounds, 0f)
        } }
        PlayerImmersiveCover(song?.cover.orEmpty(), Modifier.fillMaxSize().testTag(if (moving) "player_artwork_flight" else "player_pager_artwork")
            .semantics { contentDescription = "歌曲封面" }.playerMotionDiagnostics {
                geometry.value?.let { this[PlayerPagerArtworkGeometry] = it }
                visual.value?.let { this[PlayerArtworkGeometry] = it }
                this[CoverRotation] = 0f
            }, bounds = { visual.value?.bounds },
            radius = { visual.value?.let { f -> f.bounds.size.minDimension / 2 * (1 - f.progress) +
                transfer.cornerRadius(f.bounds, queueRadius) * f.progress } ?: 0f },
            immersion = { transfer.immersion() * (visual.value?.progress ?: 1f) },
            concept = concept, alpha = { if (concept) 1f - videoAlpha() * transfer.immersion() else 1f },
            contentBoundary = { transfer.coverFadeEndFraction(contentGap) ?: .52f })
        if (drawText) PlayerPagerSongText(transfer)
        return
    }
    val width = transfer.cover!!.size.width
    if (width <= 0) return
    PlayerSongCover(song?.cover.orEmpty(), Modifier.requiredSize(with(density) { width.toDp() }).testTag("player_pager_artwork")
        .playerMotionDiagnostics {
            geometry.value?.let { this[PlayerPagerArtworkGeometry] = it.copy(rotation = if (transfer.square) 0f else rotation?.value ?: 0f) }
            this[CoverRotation] = if (transfer.square) 0f else rotation?.value ?: 0f
        }
        .graphicsLayer {
            alpha = if (sheet?.moving == true) 0f else playerSheetContentAlpha(sheetProgress())
            transformOrigin = TransformOrigin(0f, 0f)
            val frame = geometry.value
            translationX = (frame?.bounds?.left ?: 0f) + transfer.paneOffset.x
            translationY = (frame?.bounds?.top ?: 0f) + transfer.paneOffset.y
            scaleX = (frame?.bounds?.width ?: 0f) / width; scaleY = scaleX
        }, artworkModifier = Modifier.playerCoverShadow(square = transfer.square) {
            1f - if (transfer.queueReady) transfer.queueProgress().coerceIn(0f, 1f) else 0f
        }.graphicsLayer {
            val frame = geometry.value
            val scale = (frame?.bounds?.width ?: 0f) / width
            val q = if (transfer.queueReady) transfer.queueProgress().coerceIn(0f, 1f) else 0f
            val angle = if (transfer.square) 0f else rotation?.value ?: 0f
            rotationZ = if (q == 0f) angle else (angle - round(angle / 360f) * 360f) * (1 - q)
            val radius = frame?.bounds?.let { transfer.cornerRadius(it, with(density) { 8.dp.toPx() }) } ?: 0f
            shape = RoundedCornerShape(with(density) { (radius / scale.coerceAtLeast(.001f)).toDp() })
            clip = true
        }, motion = LocalPlayerCoverMotion.current, pixels = 800, cornerRadius = 0.dp)
    if (drawText) PlayerPagerSongText(transfer)
}

@Composable internal fun PlayerPagerSongText(transfer: PlayerPagerArtworkTransition) {
    val bend = with(LocalDensity.current) { 20.dp.toPx() }
    PlayerSharedSongText(transfer, false, bend)
    PlayerSharedSongText(transfer, true, bend)
}

internal data class PlayerTextDrawMetrics(val layouts: List<TextLayoutResult?>, val advances: List<Float>?)

/** Native fonts round glyph advances at each size; normalize their shared prefix before blending. */
internal fun playerTextDrawMetrics(layouts: List<TextLayoutResult?>): PlayerTextDrawMetrics {
    val present = layouts.filterNotNull()
    var end = present.minOfOrNull { it.getLineEnd(0, visibleEnd = true) } ?: 0
    val reference = present.firstOrNull()?.layoutInput?.text?.text.orEmpty()
    for (index in 0 until end) {
        if (present.any { it.layoutInput.text.text[index] != reference[index] }) { end = index; break }
    }
    // Preserve native direction/indent handling for RTL and explicitly aligned paragraphs.
    if (end < 2 || present.any { it.getHorizontalPosition(0, true) != 0f }) return PlayerTextDrawMetrics(layouts, null)
    val advances = layouts.map { layout ->
        if (layout == null) 0f else layout.getBoundingBox(end - 1).right - layout.getBoundingBox(0).left
    }
    return PlayerTextDrawMetrics(layouts, advances.takeIf { widths -> layouts.indices.all { layouts[it] == null || widths[it] > 0f } })
}

/** Keep one renderer at rest and in motion. Progress changes drawing transforms, never text layout. */
@Composable private fun PlayerSharedSongText(transfer: PlayerPagerArtworkTransition, subtitle: Boolean, bend: Float) {
    val sheetProgress = LocalPlayerSheetProgress.current
    val sheetText = LocalPlayerSheetText.current
    val snapshots = if (subtitle) transfer.subtitleLayouts else transfer.titleLayouts
    val paint = remember { Paint() }
    val metrics = remember(snapshots) { derivedStateOf {
        playerTextDrawMetrics(PlayerPagerArtworkRole.entries.map { snapshots[it]?.layout })
    } }
    fun weights(): List<Float> {
        val p = transfer.progress().coerceIn(0f, 1f)
        val q = if (transfer.queueReady) transfer.queueProgress().coerceIn(0f, 1f) else 0f
        return listOf((1 - p) * (1 - q), p * (1 - q), q)
    }
    Canvas(Modifier.fillMaxSize().testTag(if (subtitle) "player_shared_subtitle" else "player_shared_title")
        .semantics { hideFromAccessibility() }.playerMotionDiagnostics {
            transfer.textFrame(subtitle, bend)?.let {
                if (subtitle) this[PlayerSharedSubtitleGeometry] = it else this[PlayerSharedTitleGeometry] = it
            }
            this[PlayerSharedTextLayouts] = PlayerPagerArtworkRole.entries.mapNotNull { snapshots[it]?.layout }
            this[PlayerSharedTextWeights] = weights()
        }) {
        if (!transfer.textReady(subtitle) || !transfer.textFlying() ||
            sheetText?.moving(subtitle) == true) return@Canvas
        val rect = transfer.textFrame(subtitle, bend)?.translate(transfer.paneOffset) ?: return@Canvas
        drawPlayerSharedText(rect, metrics.value, weights(), paint, playerSheetContentAlpha(sheetProgress()))
    }
}

/** Both sheet and pager flights blend cached endpoint glyphs, without laying out every frame. */
internal fun DrawScope.drawPlayerSharedText(rect: Rect, metrics: PlayerTextDrawMetrics,
    opacity: List<Float>, paint: Paint, alpha: Float = 1f, color: Color = Color.Unspecified) {
        val (layouts, advances) = metrics
        val font = layouts.indices.sumOf { index ->
            ((layouts[index]?.layoutInput?.style?.fontSize?.value ?: 0f) * opacity[index]).toDouble()
        }.toFloat()
        val advance = advances?.let { widths -> layouts.indices.sumOf { index ->
            (widths[index] * font / (layouts[index]?.layoutInput?.style?.fontSize?.value ?: 1f) * opacity[index]).toDouble()
        }.toFloat() }
        val baseline = layouts.indices.sumOf { index ->
            ((layouts[index]?.firstBaseline ?: 0f) * opacity[index]).toDouble()
        }.toFloat()
        // Add weighted glyph coverage in a bounded layer. SrcOver would dim identical letters
        // halfway through a crossfade, creating another visible pulse at the handoff.
        drawContext.canvas.saveLayer(rect, paint)
        clipRect(rect.left, rect.top, rect.right, rect.bottom) {
            layouts.forEachIndexed { index, layout ->
                if (layout != null && opacity[index] > 0f) {
                    val scale = font / layout.layoutInput.style.fontSize.value
                    // Endpoint styles can retain different line-height leading at each font size.
                    // Align baselines before blending, otherwise the same glyph is drawn twice apart.
                    val top = rect.top + baseline - layout.firstBaseline * scale
                    val horizontalScale = if (advance != null && advances != null) advance / advances[index] else scale
                    withTransform({ translate(rect.left, top); scale(horizontalScale, scale, Offset.Zero) }) {
                        drawText(layout, color = color, alpha = opacity[index] * alpha, blendMode = BlendMode.Plus)
                    }
                }
            }
        }
        drawContext.canvas.restore()
}
