package io.github.currencortex.music.feature.style
import io.github.currencortex.music.ui.component.squircleDp

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.style.MusicStyle
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Quiet actions use text and a press response, without another filled button surface. */
@Composable private fun StyleAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, active: Boolean = false, prominent: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else 1f, tween(180), label = "style action")
    val colors = COUITheme.colorScheme
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .semantics { selected = active }.clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(label, style = MusicTheme.typography.actionLink,
            color = when {
                !enabled -> colors.labelPrimary.copy(alpha = .35f)
                active -> colors.primary
                prominent -> colors.labelPrimary.copy(alpha = .82f)
                else -> colors.labelSecondaryVariant
            })
        Spacer(Modifier.height(5.dp))
        Box(Modifier.width(14.dp).height(2.dp).background(if (active) colors.primary else androidx.compose.ui.graphics.Color.Transparent, squircleDp(1.dp)))
    }
}

@Composable private fun StyleCard(style: MusicStyle, cover: String?, modifier: Modifier, onClick: () -> Unit) {
    val tint = rememberStyleTint(cover.orEmpty())
    val surface = styleSurface(tint.value)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .97f else 1f, tween(180), label = "style card")
    Box(modifier.height(112.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(squircleDp(24.dp))
        .background(surface).clickable(source, indication = null, role = Role.Button, onClick = onClick)
        .testTag("style_category_${style.tagId}")) {
        StyleArtwork(cover.orEmpty(), Modifier.align(Alignment.CenterEnd).offset(x = 20.dp, y = 8.dp).size(94.dp)
            .graphicsLayer { rotationZ = 12f }.shadow(6.dp, squircleDp(18.dp)).clip(squircleDp(18.dp)), tint, 280, pending = cover == null)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(surface, surface.copy(alpha = .94f), surface.copy(alpha = 0f)))))
        Column(Modifier.align(Alignment.CenterStart).padding(start = 16.dp, end = 54.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(style.tagName, style = MusicTheme.typography.cardPosterTitle, color = COUITheme.colorScheme.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (style.enName.isNotBlank()) Text(style.enName, style = MusicTheme.typography.overline,
                color = COUITheme.colorScheme.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable fun MusicStyleCategories(state: StyleCatalogState, retry: () -> Unit, navigate: (String) -> Unit,
    loadCover: (Long) -> Unit, listHeader: Boolean = false,
    routeFor: (MusicStyle) -> String = { "lib/style/${it.tagId}" },
    title: String = "曲风分类", emptyText: String = "暂无曲风分类") {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("style_categories")) {
        val columns = when {
            maxWidth >= 1020.dp -> 4
            maxWidth >= 660.dp -> 3
            else -> 2
        }
        val previewLimit = columns * 3
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (listHeader) io.github.currencortex.music.ui.component.nativeui.SettingsListHeader(title) {
                if (state.styles.size > previewLimit) StyleAction(if (expanded) "收起" else "全部 ${state.styles.size}",
                    { expanded = !expanded }, Modifier.testTag("style_catalog_expand"))
            }
            else Row(Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.InnerGapLoose), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
                if (state.styles.size > previewLimit) StyleAction(if (expanded) "收起" else "全部 ${state.styles.size}",
                    { expanded = !expanded }, Modifier.testTag("style_catalog_expand"))
            }
            if (state.loading && state.styles.isEmpty()) repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(columns) { MusicPlaceholder(Modifier.weight(1f).height(112.dp)) }
                }
            }
            (if (expanded) state.styles else state.styles.take(previewLimit)).chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEachIndexed { index, style -> key(style.tagId) {
                        val cover = state.covers[style.tagId]
                        LaunchedEffect(style.tagId, cover == null, state.loading) {
                            if (cover == null && !state.loading) loadCover(style.tagId)
                        }
                        StyleCard(style, cover, Modifier.weight(1f).elasticRootComponent(index)) { navigate(routeFor(style)) }
                    } }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            state.error?.let {
                Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                StyleAction("重试曲风分类", retry, Modifier.testTag("style_catalog_retry"), enabled = !state.loading)
            }
            if (!state.loading && state.styles.isEmpty() && state.error == null) Text(emptyText, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun StyleFilters(style: StylePlaylist, navigate: (String) -> Unit,
    sort: (Int) -> Unit, retry: () -> Unit, enabled: Boolean, modifier: Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val children = style.children
            if (children.size > 3) {
                StyleAction(if (expanded) "收起分类" else "细分曲风 · 全部 ${children.size}",
                    { expanded = !expanded }, enabled = enabled, prominent = true)
            } else if (children.isNotEmpty()) {
                Text("细分曲风", style = MusicTheme.typography.subsectionTitle)
            }
            Spacer(Modifier.weight(1f))
            StyleAction("热门", { sort(0) }, Modifier.testTag("style_sort_hot"), enabled, style.sort == 0, prominent = true)
            StyleAction("最新", { sort(1) }, Modifier.testTag("style_sort_new"), enabled, style.sort == 1, prominent = true)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (expanded) style.children else style.children.take(3)).forEach { child ->
                key(child.tagId) {
                    StyleAction("${child.tagName} ›", { navigate("lib/style/${child.tagId}") },
                        Modifier.testTag("style_category_${child.tagId}"), enabled, prominent = true)
                }
            }
        }
        style.detailError?.let { StyleAction("曲风介绍加载失败，点击重试", retry, enabled = enabled, prominent = true) }
    }
}
