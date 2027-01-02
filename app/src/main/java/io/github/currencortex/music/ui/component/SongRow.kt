package io.github.currencortex.music.ui.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.theme.COUITheme
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.qishui.qishuiCoverAtSize
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.squircle.squircleClip
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class SongRowUi(val song: Song, val title: String = song.name, val subtitle: String = MusicTextFormat.joinMetadata(song.artists, song.album), val compact: Boolean = false, val badges: List<String> = emptyList())
fun coverRequestUrl(url: String, pixels: Int): String {
    val parsed = url.toHttpUrlOrNull() ?: return url
    qishuiCoverAtSize(parsed, pixels)?.let { return it }
    if (parsed.host != "music.126.net" && !parsed.host.endsWith(".music.126.net")) return url
    val size = pixels.coerceIn(32, 1200)
    return parsed.newBuilder().scheme("https").setQueryParameter("param", "${size}y$size").build().toString()
}
@Composable fun MusicCover(url: String, modifier: Modifier = Modifier, pixels: Int = 160,
    cornerRadius: androidx.compose.ui.unit.Dp = 22.dp, contentDescription: String = "歌曲封面") {
    val context = LocalContext.current
    val qishuiVariant = remember(url, pixels) { url.toHttpUrlOrNull()?.let { qishuiCoverAtSize(it, pixels) } }
    var useOriginal by remember(url, pixels) { mutableStateOf(false) }
    var loading by remember(url, pixels) { mutableStateOf(url.isNotBlank()) }
    var failed by remember(url, pixels) { mutableStateOf(url.isBlank()) }
    val request = remember(context, url, pixels, useOriginal) {
        val requestUrl = if (useOriginal) url else qishuiVariant ?: coverRequestUrl(url, pixels)
        ImageRequest.Builder(context).data(requestUrl).size(pixels).build()
    }
    Box(modifier.squircleClip(cornerRadius)) {
        if (loading) MusicPlaceholder(Modifier.matchParentSize(), shape = squircleDp(cornerRadius))
        if (failed) Box(Modifier.matchParentSize().background(COUITheme.colorScheme.labelPrimary.copy(alpha = .06f)),
            contentAlignment = androidx.compose.ui.Alignment.Center) {
            Text("♪", style = COUITheme.textStyles.headlineM, color = COUITheme.colorScheme.labelTertiary)
        }
        AsyncImage(request, contentDescription = contentDescription, contentScale = ContentScale.Crop,
            onLoading = { loading = true; failed = false },
            onSuccess = { loading = false; failed = false },
            onError = {
                if (!useOriginal && qishuiVariant != null && qishuiVariant != url) {
                    useOriginal = true
                } else {
                    loading = false; failed = true
                }
            },
            modifier = Modifier.matchParentSize())
    }
}

/**
 * [leading] reserves a fixed slot before the cover, used by ranked chart lists. It and the
 * optional multi-select parameters stay before [extraActions] so existing trailing-lambda call
 * sites keep binding to extraActions.
 */
@Composable fun SongRow(
    row: SongRowUi,
    onPlay: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
    selectionMode: Boolean = false,
    selectionChecked: Boolean = false,
    selectionPrevChecked: Boolean = false,
    selectionNextChecked: Boolean = false,
    selectionInnerCorner: Dp = 0.dp,
    selectionEnabled: Boolean = true,
    onSelect: (() -> Unit)? = null,
    onMultiSelect: (() -> Unit)? = null,
    extraActions: (@Composable () -> Unit)? = null,
) {
    var menu by remember { mutableStateOf<SongMenu?>(null) }
    var coverBounds by remember { mutableStateOf(Rect.Zero) }
    val host = LocalSongMenu.current
    val haptic = rememberCouiHaptic()
    val request = LocalRoomSongRequest.current.takeUnless {
        row.song.musicSource in setOf(
            io.github.currencortex.music.data.song.MusicSource.NAVIDROME,
            io.github.currencortex.music.data.song.MusicSource.EMBY,
            io.github.currencortex.music.data.song.MusicSource.LOCAL,
            io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC,
            io.github.currencortex.music.data.song.MusicSource.KUGOU,
            io.github.currencortex.music.data.song.MusicSource.QISHUI,
            io.github.currencortex.music.data.song.MusicSource.BILIBILI,
        )
    }
    val playAction = { if (request != null) request.request(row.song) else onPlay() }
    val primary = {
        if (selectionMode) {
            haptic(CouiHapticEffect.Switch)
            onSelect?.invoke()
            Unit
        } else {
            playAction()
        }
    }
    fun openMenu(previewAnchor: Rect?) {
        val value = SongMenu(
            song = row.song,
            play = playAction,
            next = onNext,
            queue = onQueue,
            roomRequest = request != null,
            extra = extraActions,
            previewAnchor = previewAnchor,
            onMultiSelect = onMultiSelect,
        )
        if (host == null) menu = value else host(value)
    }
    val pending = request?.pending?.invoke(row.song.id) == true
    val rowShape = rememberMultiSelectRowShape(
        checked = selectionMode && selectionChecked,
        prevChecked = selectionMode && selectionPrevChecked,
        nextChecked = selectionMode && selectionNextChecked,
        outerCorner = if (selectionMode) 16.dp else 14.dp,
        innerCorner = selectionInnerCorner,
    )
    val rowHighlight = multiSelectRowHighlightColor(selectionMode && selectionChecked)
    val horizontalPadding by animateDpAsState(
        targetValue = if (selectionMode) 12.dp else 0.dp,
        animationSpec = tween(180),
        label = "song_row_horizontal_padding",
    )
    val showConnectedDivider = selectionMode && selectionChecked && selectionNextChecked && selectionInnerCorner == 0.dp
    Row(
        Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(rowHighlight)
            .multiSelectConnectedDivider(
                visible = showConnectedDivider,
                color = COUITheme.colorScheme.labelPrimary.copy(alpha = 0.07f),
            )
            .testTag("song_row_${row.song.id}")
            .combinedClickable(
                enabled = if (selectionMode) selectionEnabled else !pending,
                role = if (selectionMode) Role.Checkbox else Role.Button,
                onClick = primary,
                onLongClickLabel = "预览歌曲与操作",
                onLongClick = if (selectionMode) null else ({ if (!coverBounds.isEmpty) openMenu(coverBounds) }),
            )
            .preloadOnPress(row.song, !selectionMode && request == null && !pending)
            .semantics { if (selectionMode) toggleableState = ToggleableState(selectionChecked) }
            .padding(horizontal = horizontalPadding, vertical = if (row.compact) 6.dp else 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        MultiSelectCheckbox(
            visible = selectionMode,
            checked = selectionChecked,
            enabled = selectionEnabled,
        )
        if (!selectionMode) leading?.invoke()
        MusicCover(row.song.cover, Modifier.size(if (row.compact) 48.dp else 52.dp).onGloballyPositioned { coordinates ->
            coverBounds = Rect(coordinates.localToWindow(Offset.Zero),
                coordinates.localToWindow(Offset(coordinates.size.width.toFloat(), coordinates.size.height.toFloat())))
        }, cornerRadius = if (row.compact) 8.dp else 22.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = if (selectionMode) 4.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(row.title,
                style = if (row.compact) MusicTheme.typography.trackTitleCompact else MusicTheme.typography.trackTitle,
                color = COUITheme.colorScheme.labelPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (pending) "正在提交点歌…" else row.subtitle,
                style = MusicTheme.typography.trackSubtitle,
                color = COUITheme.colorScheme.labelSecondaryVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!row.compact && (row.song.hasMv || row.badges.isNotEmpty())) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    if (row.song.hasMv) Text("MV",
                        style = MusicTheme.typography.badgeMicro,
                        color = COUITheme.colorScheme.primary)
                    row.badges.forEach { badge ->
                        val isDirect = badge == "平台直连"
                        Box(
                            Modifier
                                .clip(squircleDp(4.dp))
                                .background(
                                    if (isDirect) COUITheme.colorScheme.primary.copy(alpha = .16f)
                                    else COUITheme.colorScheme.labelPrimary.copy(alpha = .08f)
                                )
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                badge,
                                style = MusicTheme.typography.badgeMicro,
                                color = if (isDirect) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelSecondaryVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        if (!selectionMode) {
            Box(
                Modifier
                    .size(if (row.compact) 48.dp else 40.dp)
                    .clip(CircleShape)
                    .testTag("song_menu_${row.song.id}")
                    .clickable(
                        enabled = !pending,
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                    ) { openMenu(null) },
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                Icon(
                    MusicIcons.More,
                    "歌曲操作",
                    Modifier.size(if (row.compact) 21.dp else 20.dp).rotate(90f),
                    tint = if (row.compact) COUITheme.colorScheme.labelPrimary else COUITheme.colorScheme.labelSecondary,
                )
            }
        }
    }
    menu?.let { SongActionsSheet(it) { menu = null } }
}
