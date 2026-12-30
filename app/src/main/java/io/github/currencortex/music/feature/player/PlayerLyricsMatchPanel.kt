package io.github.currencortex.music.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.lyrics.data.LyricsCandidate
import io.github.currencortex.music.feature.lyrics.data.LyricsMatchSource
import io.github.currencortex.music.feature.lyrics.data.OnlineLyricsMatcher
import io.github.currencortex.music.feature.lyrics.data.SavedLyrics
import io.github.currencortex.music.feature.lyrics.data.SongLyricsStore
import io.github.currencortex.music.feature.lyrics.data.LyricsMatchAssessment
import io.github.currencortex.music.feature.lyrics.model.LyricsTimingAlignment
import io.github.currencortex.music.ui.component.MusicCover
import io.github.currencortex.music.ui.component.squircleBottom
import io.github.currencortex.music.ui.component.squircleDp
import io.github.currencortex.music.ui.component.squircleTop
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.util.Locale

/** A bounded, state-only matching workspace. Network requests and persistence belong to its owner. */
@Composable internal fun PlayerLyricsMatchPanel(
    song: Song,
    source: LyricsMatchSource?,
    query: String,
    results: List<ManualLyricsHit>,
    selectedCandidate: LyricsCandidate?,
    preview: SavedLyrics?,
    assessment: LyricsMatchAssessment?,
    assessmentNote: String?,
    searching: Boolean,
    previewing: Boolean,
    busy: Boolean,
    message: String?,
    messageError: Boolean,
    hasSearched: Boolean,
    onSource: (LyricsMatchSource?) -> Unit,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onAutomatic: () -> Unit,
    onCandidate: (LyricsCandidate) -> Unit,
    onCancelLoading: () -> Unit,
    onBack: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val songKey = remember(song) { SongLyricsStore.identity(song) }
    var showingPreview by rememberSaveable(songKey) { mutableStateOf(preview != null || selectedCandidate != null) }
    LaunchedEffect(selectedCandidate) {
        if (selectedCandidate != null || preview != null) showingPreview = true
    }
    val loading = searching || previewing
    fun submit() {
        if (busy || searching || query.isBlank()) return
        focus.clearFocus(); keyboard?.hide(); showingPreview = false; onSearch()
    }
    BoxWithConstraints(modifier.fillMaxSize().testTag("lyrics_match_panel")) {
        val wide = maxWidth >= 600.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (wide || !showingPreview) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("lyrics_match_sources"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(null) + LyricsMatchSource.entries).forEach { choice ->
                    val chosen = source == choice
                    Box(Modifier.height(44.dp)
                            .drawBehind {
                                if (chosen) drawLine(colors.primary,
                                    Offset(12.dp.toPx(), size.height - 2.dp.toPx()),
                                    Offset(size.width - 12.dp.toPx(), size.height - 2.dp.toPx()),
                                    strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                            }
                            .selectable(chosen, enabled = !busy, role = Role.Tab, onClick = {
                                if (!chosen) { showingPreview = false; onSource(choice) }
                                focus.clearFocus(); keyboard?.hide()
                            }).testTag("lyrics_match_source_${choice?.name?.lowercase(Locale.ROOT) ?: "all"}")
                            .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text(choice?.shortLabel ?: "全部", style = MusicTheme.typography.actionLink,
                            color = if (chosen) colors.primary else colors.labelSecondaryVariant)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextField(query, {
                    showingPreview = false; onQuery(it.take(OnlineLyricsMatcher.MAX_QUERY_LENGTH))
                }, Modifier.weight(1f).testTag("lyrics_match_query"),
                    label = "歌名 / 歌手", useLabelAsPlaceholder = true, singleLine = true,
                    insideMargin = DpSize(12.dp, 10.dp), cornerRadius = 12.dp,
                    textStyle = MusicTheme.typography.bodySecondary, enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }))
                LyricsActionButton("搜索", ::submit, Modifier.testTag("lyrics_match_search"),
                    enabled = !busy && !searching && query.isNotBlank(), primary = true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (searching && results.isNotEmpty()) "已找到 ${results.size} 个，搜索中…" else if (searching) "正在搜索…" else if (previewing) "正在读取歌词…"
                    else if (hasSearched) "${MusicTextFormat.valueWithUnit(results.size, "个候选")} · 信息匹配度" else "信息匹配 ≥75% · 逐字优先 · 逐行兜底",
                    Modifier.weight(1f), style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                LyricsActionButton("自动择优", {
                    focus.clearFocus(); keyboard?.hide(); showingPreview = true; onAutomatic()
                }, Modifier.testTag("lyrics_match_auto"), enabled = !busy && !previewing)
                if (loading) LyricsActionButton("停止", onCancelLoading,
                    Modifier.testTag("lyrics_match_cancel_loading"), enabled = !busy)
            }
            } else if (loading) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("正在读取歌词…", Modifier.weight(1f),
                    style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                LyricsActionButton("停止", onCancelLoading, Modifier.testTag("lyrics_match_cancel_loading"), enabled = !busy)
            }
            if (message != null) Text(message,
                Modifier.fillMaxWidth().testTag("lyrics_match_message").semantics { liveRegion = LiveRegionMode.Polite },
                style = MusicTheme.typography.bodyCompact, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (messageError) colors.error else colors.labelSecondaryVariant)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val choose: (LyricsCandidate) -> Unit = {
                    focus.clearFocus(); keyboard?.hide(); showingPreview = true; onCandidate(it)
                }
                if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LyricsMatchResults(source, results, selectedCandidate, searching, busy, hasSearched,
                        choose, Modifier.weight(.60f).fillMaxHeight())
                    Box(Modifier.width(1.dp).fillMaxHeight().background(colors.labelPrimary.copy(alpha = .08f)))
                    LyricsMatchPreview(selectedCandidate, preview, assessment, assessmentNote, previewing,
                        onBackToResults = null, wide = true, modifier = Modifier.weight(.40f).fillMaxHeight())
                } else if (showingPreview) {
                    LyricsMatchPreview(selectedCandidate, preview, assessment, assessmentNote, previewing,
                        onBackToResults = { showingPreview = false }, wide = false, modifier = Modifier.fillMaxSize())
                } else LyricsMatchResults(source, results, selectedCandidate, searching, busy, hasSearched,
                    choose, Modifier.fillMaxSize())
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.labelPrimary.copy(alpha = .08f)))
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LyricsActionButton("取消", {
                    focus.clearFocus(); keyboard?.hide(); onBack()
                }, Modifier.weight(1f).testTag("lyrics_match_back"), enabled = !busy)
                LyricsActionButton(if (busy) "保存中…" else "保存歌词", onApply,
                    Modifier.weight(1f).testTag("lyrics_match_apply"), enabled = preview != null && !loading && !busy,
                    primary = true)
            }
        }
    }
}

/** Local compact action style, also used by the management view without changing global dialogs. */
@Composable internal fun LyricsActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false) {
    val colors = COUITheme.colorScheme
    val numeric = text.any(Char::isDigit)
    Box(modifier.heightIn(min = 44.dp).clip(squircleDp(12.dp))
        .background(if (primary && enabled) colors.primary else colors.cardBackground)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(text,
            style = if (numeric) MusicTheme.typography.actionLink.copy(fontFeatureSettings = "tnum, lnum, kern") else MusicTheme.typography.actionLink,
            color = (if (primary && enabled) colors.labelOnColor else colors.labelPrimary).copy(alpha = if (enabled) 1f else .38f))
    }
}

@Composable private fun LyricsMatchResults(source: LyricsMatchSource?, results: List<ManualLyricsHit>,
    selected: LyricsCandidate?, searching: Boolean, busy: Boolean, hasSearched: Boolean,
    onCandidate: (LyricsCandidate) -> Unit, modifier: Modifier) {
    val colors = COUITheme.colorScheme
    val scroll = rememberLazyListState()
    LaunchedEffect(source, results.isEmpty()) { if (results.isEmpty()) scroll.scrollToItem(0) }
    LazyColumn(modifier.testTag("lyrics_match_results"), state = scroll,
        verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
        if (results.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (searching) "正在搜索 ${source?.shortLabel ?: "各来源"}…" else if (hasSearched) "没有找到候选" else "搜索这首歌的歌词",
                    style = MusicTheme.typography.trackTitle, color = colors.labelPrimary, textAlign = TextAlign.Center)
                Text(if (searching) "可随时停止" else if (hasSearched) "修改关键词或切换来源重试" else "也可以自动比较各来源的歌词",
                    style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant, textAlign = TextAlign.Center)
            }
        }
        itemsIndexed(results, key = { _, hit -> "${hit.key.first}:${hit.key.second}" }) { index, hit ->
            val candidate = hit.candidate
            val chosen = candidate == selected
            val scoreLabel = hit.score?.let { "$it%" } ?: "同 ID"
            Row(Modifier.fillMaxWidth().clip(squircleDp(12.dp))
                .background(if (chosen) colors.primary.copy(alpha = .10f) else colors.cardBackground.copy(alpha = .35f))
                .then(if (chosen) Modifier.border(1.dp, colors.primary.copy(alpha = .45f), squircleDp(12.dp)) else Modifier)
                .selectable(chosen, enabled = !busy, role = Role.RadioButton, onClick = { onCandidate(candidate) })
                .testTag("lyrics_match_candidate_$index").padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicCover(candidate.cover, Modifier.size(42.dp).testTag("lyrics_match_candidate_cover_$index"), cornerRadius = 10.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(candidate.title, Modifier.weight(1f, fill = false), style = MusicTheme.typography.trackTitleCompact,
                            color = colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(scoreLabel, Modifier.testTag("lyrics_match_metadata_$index")
                            .clearAndSetSemantics { text = AnnotatedString("信息匹配 $scoreLabel") }
                            .clip(squircleDp(6.dp)).background(colors.primary.copy(alpha = .12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp), style = MusicTheme.typography.numericBadge,
                            color = colors.primary)
                    }
                    Text(MusicTextFormat.joinMetadata(candidate.source.shortLabel, candidate.artists.ifBlank { "歌手信息缺失" }, candidate.album),
                        style = MusicTheme.typography.trackSubtitle,
                        color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    if (chosen) Text("✓", Modifier.semantics { contentDescription = "已选中" },
                        style = MusicTheme.typography.sectionTitle, color = colors.primary)
                }
            }
        }
    }
}

@Composable private fun LyricsMatchPreview(candidate: LyricsCandidate?, preview: SavedLyrics?,
    assessment: LyricsMatchAssessment?, assessmentNote: String?, previewing: Boolean,
    onBackToResults: (() -> Unit)?, wide: Boolean, modifier: Modifier) {
    val colors = COUITheme.colorScheme
    val scroll = rememberLazyListState()
    val previewDocument = remember(preview) {
        preview?.timingAlignment?.applyTo(preview.document) ?: preview?.document
    }
    LaunchedEffect(candidate) { scroll.scrollToItem(0) }
    Column(modifier.testTag("lyrics_match_preview"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBackToResults != null) LyricsActionButton("‹ 返回结果", onBackToResults,
            Modifier.testTag("lyrics_match_back_results"))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll,
            contentPadding = PaddingValues(bottom = 12.dp)) {
            if (candidate != null || preview != null) item {
                if (wide) Column(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MusicCover(candidate?.cover.orEmpty(), Modifier.size(128.dp).testTag("lyrics_match_preview_cover"), cornerRadius = 16.dp)
                    LyricsMatchPreviewIdentity(candidate, preview, centered = true)
                } else Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MusicCover(candidate?.cover.orEmpty(), Modifier.size(80.dp).testTag("lyrics_match_preview_cover"), cornerRadius = 12.dp)
                    LyricsMatchPreviewIdentity(candidate, preview, centered = false, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(16.dp))
            }
            if (previewing) item {
                Text("正在读取歌词…", Modifier.testTag("lyrics_match_preview_loading").semantics { liveRegion = LiveRegionMode.Polite },
                    style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                Spacer(Modifier.height(12.dp))
            }
            if (preview != null) {
                item {
                    val realWords = preview.document.withoutEstimatedTiming().hasWordTiming
                    Column(Modifier.fillMaxWidth().clip(squircleDp(12.dp))
                        .background(colors.cardBackground.copy(alpha = .65f)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(preview.origin.label, Modifier.weight(1f), style = MusicTheme.typography.trackSubtitle,
                                color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (realWords) "逐字歌词" else "逐行歌词", Modifier.testTag("lyrics_match_timing_kind"),
                                style = MusicTheme.typography.chipLabel, color = colors.primary)
                        }
                        Text("歌曲信息 ${assessment?.matchPercent?.let { "$it%" } ?: "未校验"}",
                            Modifier.testTag("lyrics_match_content_score"),
                            style = MusicTheme.typography.sectionTitle.copy(fontFeatureSettings = "tnum, lnum, kern"),
                            color = colors.labelPrimary)
                        Text("信息匹配 ≥75% · 按来源顺序选择 · 逐字优先", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                        preview.timingAlignment?.let {
                            Text(lyricsAlignmentLabel(it), Modifier.testTag("lyrics_match_alignment"),
                                style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = "tnum, lnum, kern"), color = colors.primary)
                        }
                        Text(if (previewing) "正在读取候选…" else when {
                            assessment == null -> "未校验 · 可手动保存"
                            !assessment.accepted -> "未达到自动匹配条件 · 可手动保存"
                            assessment.preferredWord -> "符合自动条件 · 逐字歌词优先"
                            else -> "符合自动条件 · 逐行歌词兜底"
                        }, Modifier.testTag("lyrics_match_policy"), style = MusicTheme.typography.bodyCompact,
                            color = if (!previewing && assessment?.accepted == false) colors.error else colors.labelSecondaryVariant)
                        assessmentNote?.takeIf { !previewing && it.isNotBlank() }?.let {
                            Text(it, style = MusicTheme.typography.bodyCompact,
                                color = colors.labelSecondaryVariant, modifier = Modifier.testTag("lyrics_match_assessment_note"))
                        }
                    }
                    Text("歌词预览", Modifier.padding(top = MusicTypographySpacing.SectionGapAbove, bottom = MusicTypographySpacing.SectionGapBelow),
                        style = MusicTheme.typography.actionLink, color = colors.labelSecondaryVariant)
                }
                if (previewDocument!!.lines.isEmpty()) item {
                    Text("这份歌词为空", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
                }
                itemsIndexed(previewDocument!!.lines, key = { index, _ -> index }) { index, line ->
                    val top = index == 0; val bottom = index == previewDocument.lines.lastIndex
                    val shape = when { top && bottom -> squircleDp(12.dp); top -> squircleTop(12.dp); bottom -> squircleBottom(12.dp); else -> squircleDp(0.dp) }
                    Column(Modifier.fillMaxWidth().clip(shape).background(colors.cardBackground.copy(alpha = .65f))
                        .padding(horizontal = 16.dp, vertical = 12.dp).testTag("lyrics_match_preview_line_$index"),
                        verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                        Text(lyricsMatchTime(line.startTimeMs), style = MusicTheme.typography.numericTimer, color = colors.labelSecondaryVariant)
                        if (line.text.isNotBlank()) Text(line.text, style = MusicTheme.typography.bodyPrimary, color = colors.labelPrimary)
                        (listOf(line.translation) + line.translations.map { it.text }).filter(String::isNotBlank).distinct().take(2).forEach {
                            Text(it, style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                        }
                        if (line.romanization.isNotBlank()) Text(line.romanization, style = MusicTheme.typography.wideHeaderMeta, color = colors.labelSecondaryVariant)
                        line.backgroundVocals.filter { it.text.isNotBlank() }.forEach {
                            Text("和声 · ${it.text}", style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant)
                        }
                    }
                }
            } else if (!previewing) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                    Text("选择候选预览", style = MusicTheme.typography.trackTitle, color = colors.labelPrimary)
                    Text("查看原文、翻译与匹配度后保存", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                }
            }
        }
    }
}

@Composable private fun LyricsMatchPreviewIdentity(candidate: LyricsCandidate?, preview: SavedLyrics?,
    centered: Boolean, modifier: Modifier = Modifier) {
    val colors = COUITheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
        Text(candidate?.title ?: "已匹配歌词", Modifier.fillMaxWidth(), style = MusicTheme.typography.subsectionTitle,
            color = colors.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start)
        Text(candidate?.artists?.ifBlank { null } ?: preview?.origin?.label.orEmpty(), Modifier.fillMaxWidth(),
            style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start)
        candidate?.album?.takeIf(String::isNotBlank)?.let {
            Text(it, Modifier.fillMaxWidth(), style = MusicTheme.typography.wideHeaderMeta, color = colors.labelSecondaryVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start)
        }
    }
}

private fun lyricsMatchTime(value: Long): String {
    val seconds = value.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

internal fun lyricsAlignmentLabel(alignment: LyricsTimingAlignment): String {
    val amount = MusicTextFormat.valueWithUnit(
        String.format(Locale.ROOT, "%.2f", kotlin.math.abs(alignment.initialOffsetMs) / 1000.0),
        "秒",
    )
    val direction = if (alignment.initialOffsetMs < 0) "提前" else "延后"
    return if (alignment.varying) "自适应对齐 · $direction ${amount}起 · 渐变校正"
    else "自动偏移 · $direction $amount"
}
