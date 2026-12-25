package io.github.currencortex.music.feature.search

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.local.SearchHistoryEntity
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SearchLandingContent(history: List<SearchHistoryEntity>, landing: SearchLandingState,
    charts: SearchChartsState, recommendations: List<Song>, recent: List<Song>, onSearch: (String) -> Unit,
    onClearHistory: () -> Unit, onDeleteHistory: (String) -> Unit, onRetryHot: () -> Unit, onRetryCharts: () -> Unit,
    onLoadChart: (String, Boolean) -> Unit, roomSearch: Boolean) {
    val colors = COUITheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    var recommendationOffset by rememberSaveable { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val isExpanded = maxWidth >= 780.dp
    val initialHistoryCount = if (isExpanded) 8 else 3
    val unique = remember(recommendations) { recommendations.distinctBy { it.name } }
    val historySection: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("搜索历史", Modifier.weight(1f))
                if (history.isNotEmpty()) Box(Modifier.size(36.dp).clickable(role = Role.Button, onClick = onClearHistory)
                    .testTag("search_clear_history"), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Delete, "清空搜索历史", Modifier.size(18.dp), tint = colors.labelPrimary.copy(alpha = .38f))
                }
            }
            if (history.isEmpty()) Text("搜索过的音乐会留在这里", Modifier.padding(top = MusicTypographySpacing.SectionGapBelow),
                style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
            else FlowRow(Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.SectionGapBelow), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (if (expanded) history else history.take(initialHistoryCount)).forEach { h ->
                    Box(Modifier.widthIn(max = 180.dp).clip(RoundedCornerShape(18.dp))
                        .background(colors.cardBackground).combinedClickable(role = Role.Button,
                            onClick = { onSearch(h.keyword) }, onLongClick = { onDeleteHistory(h.keyword) }, onLongClickLabel = "删除这条搜索记录")
                        .padding(horizontal = 13.dp, vertical = 8.dp)) {
                        Text(h.keyword, style = MusicTheme.typography.chipLabel, color = colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (history.size > initialHistoryCount) Box(Modifier.size(36.dp).clip(RoundedCornerShape(18.dp)).background(colors.cardBackground)
                    .clickable(role = Role.Button) { expanded = !expanded }.testTag("search_history_expand"), contentAlignment = Alignment.Center) {
                    SearchChevron(if (expanded) "收起搜索历史" else "展开搜索历史", Modifier.size(18.dp).graphicsLayer { rotationZ = if (expanded) -90f else 90f })
                }
            }
        }
    }
    val forYouSection: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("猜你喜欢", Modifier.weight(1f))
                Box(Modifier.size(36.dp).clickable(role = Role.Button) { recommendationOffset = (recommendationOffset + 6) % unique.size },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Refresh, "换一批", Modifier.size(18.dp), tint = colors.labelPrimary.copy(alpha = .38f))
                }
            }
            val offset = recommendationOffset % unique.size
            val words = (unique.drop(offset) + unique.take(offset)).take(6)
            words.chunked(2).forEach { pair -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                pair.forEach { song -> Text(song.name, Modifier.weight(1f).clickable(role = Role.Button) { onSearch(song.name) }
                    .padding(vertical = 9.dp), style = MusicTheme.typography.bodySecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (song == words.first()) colors.primary else colors.labelPrimary) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            } }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.SectionGapAbove)) {
        if (isExpanded && !roomSearch && unique.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
                historySection(Modifier.weight(1f))
                forYouSection(Modifier.weight(1f))
            }
        } else {
            historySection(Modifier.fillMaxWidth())
            if (!roomSearch && unique.isNotEmpty()) forYouSection(Modifier.fillMaxWidth())
        }
        if (!roomSearch) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardWidth = if (maxWidth >= 780.dp) ((maxWidth - 24.dp) / 3f).coerceIn(280.dp, 340.dp)
                else (maxWidth * .82f).coerceAtMost(340.dp)
            val carousel = rememberLazyListState()
            LazyRow(Modifier.fillMaxWidth().testTag("search_rankings"), state = carousel,
                flingBehavior = rememberSnapFlingBehavior(carousel), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (charts.charts.isEmpty()) item(key = "hot") {
                    SearchRankingCard("热搜榜", "大家正在搜", Modifier.width(cardWidth)) {
                        if (landing.loading) LoadingTextList(3)
                        else if (landing.error != null) { Text("热搜暂时不可用", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant); MusicTextAction("重新加载", onRetryHot, Modifier.testTag("search_hot_retry")) }
                        else if (landing.words.isEmpty()) Text("暂无热搜", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                        landing.words.take(8).forEachIndexed { index, word ->
                            RankingRow(index, word.displayText, word.description, Modifier.testTag("search_hot_$index")) { onSearch(word.text) }
                        }
                    }
                }
                items(charts.charts, key = { it.id }) { chart ->
                    LaunchedEffect(chart.id) { onLoadChart(chart.id, false) }
                    val page = charts.pages[chart.id] ?: SearchChartPage(loading = true)
                    SearchRankingCard(chart.name, "", Modifier.width(cardWidth).testTag("search_chart_${chart.id}")) {
                        if (page.loading) LoadingTextList(3)
                        else if (page.error != null) {
                            Text("榜单暂时不可用", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                            MusicTextAction("重新加载", { onLoadChart(chart.id, true) }, Modifier.testTag("search_chart_retry_${chart.id}"))
                        } else if (page.words.isEmpty()) Text("暂无热搜词", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                        page.words.take(10).forEachIndexed { index, word ->
                            RankingRow(index, word.displayText, word.description, Modifier.testTag("search_chart_word_${chart.id}_$index")) { onSearch(word.text) }
                        }
                    }
                }
                if (charts.error != null) item(key = "charts_status") {
                    SearchRankingCard("音乐榜单", "", Modifier.width(cardWidth)) {
                        if (charts.loading) LoadingTextList(3)
                        else { Text("榜单暂时不可用", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant); MusicTextAction("重新加载", onRetryCharts) }
                    }
                }
                if (recent.isNotEmpty()) item(key = "recent") {
                    SearchRankingCard("最近播放", "接着发现喜欢的音乐", Modifier.width(cardWidth)) {
                        recent.take(8).forEachIndexed { index, song -> RankingRow(index, song.name, song.artists) { onSearch(song.name) } }
                    }
                }
            }
        }
    }
    }
}

@Composable private fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier, style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
}

@Composable private fun SearchRankingCard(title: String, subtitle: String, modifier: Modifier, onOpen: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    val colors = COUITheme.colorScheme
    SettingsGroup(modifier.heightIn(min = 476.dp)) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (onOpen != null) SearchChevron("查看完整$title", Modifier.size(18.dp))
        }
        if (subtitle.isNotBlank()) Text(subtitle, Modifier.padding(top = MusicTypographySpacing.InnerGapTight, bottom = 10.dp),
            style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
        content()
    }
    }
}

@Composable private fun RankingRow(index: Int, title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = COUITheme.colorScheme
    SettingsPreference(title, subtitle, modifier, onClick = onClick, leading = {
        Text("${index + 1}", Modifier.width(26.dp), style = MusicTheme.typography.numericRank,
            color = if (index < 3) colors.primary else colors.labelSecondaryVariant)
    })
}

@Composable internal fun SearchSuggestionsContent(query: String, suggestions: SearchSuggestions, onSearch: (String) -> Unit, modifier: Modifier, header: @Composable () -> Unit = {}) {
    val colors = COUITheme.colorScheme
    SpringLazyColumn(modifier.testTag("search_suggestions"), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item { header() }
        item { Text("搜索建议", Modifier.padding(bottom = MusicTypographySpacing.SectionGapBelow), style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant) }
        itemsIndexed(suggestions.words, key = { _, word -> word }) { index, word ->
            SettingsPreference(word, modifier = Modifier.testTag("search_suggestion_$index"), onClick = { onSearch(word) },
                leading = { Icon(MusicIcons.Search, null, Modifier.size(20.dp), tint = colors.labelSecondaryVariant) })
        }
        if (suggestions.words.isEmpty()) item {
            if (suggestions.loading) LoadingTextList(3, leading = true)
            else MusicTextAction("搜索“$query”", { onSearch(query) }, Modifier.fillMaxWidth().testTag("search_suggestion_direct"))
        }
    }
}

@Composable private fun SearchChevron(description: String, modifier: Modifier) {
    val ink = COUITheme.colorScheme.labelPrimary.copy(alpha = .38f)
    Canvas(modifier.semantics { contentDescription = description }) {
        drawLine(ink, Offset(size.width * .35f, size.height * .2f), Offset(size.width * .65f, size.height * .5f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(ink, Offset(size.width * .65f, size.height * .5f), Offset(size.width * .35f, size.height * .8f), 1.7.dp.toPx(), StrokeCap.Round)
    }
}
