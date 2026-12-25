package io.github.currencortex.music.feature.admin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

@Composable internal fun AdminCard(title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
    SettingsGroup { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
        Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(title, style = MusicTheme.typography.subsectionTitle)
            subtitle?.let {
                Text(it, style = MusicTheme.typography.trackSubtitle.copy(fontFeatureSettings = tabularFeatures),
                    color = COUITheme.colorScheme.labelSecondaryVariant)
            }
        }
        content()
    } }
}
@Composable internal fun AdminMetric(label: String, value: String, mono: Boolean = false) {
    val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
        Text(label, Modifier.weight(1f), style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
        Text(
            value.ifBlank { "—" },
            style = if (mono) MusicTheme.typography.codeInline else MusicTheme.typography.trackTitleCompact.copy(fontFeatureSettings = tabularFeatures),
            modifier = Modifier.widthIn(max = 180.dp),
        )
    }
}
internal data class AdminStat(val label: String, val value: String, val hint: String = "")
@Composable internal fun AdminStats(stats: List<AdminStat>) {
    val statFeatures = MusicTheme.typography.numericStat.fontFeatureSettings
    val counterFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
    BoxWithConstraints {
        val columns = if (maxWidth >= 520.dp) 4 else 2
        val stacked = LocalDensity.current.fontScale > 1.15f || maxWidth / columns < 140.dp
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            stats.chunked(columns).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Max)) {
                row.forEach { stat -> Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp))
                    .background(COUITheme.colorScheme.cardBackground).padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                    if (stacked) {
                        Text(stat.label, style = COUITheme.textStyles.caption, color = COUITheme.colorScheme.labelSecondaryVariant)
                        Text(stat.value, style = COUITheme.textStyles.headlineM.copy(fontFeatureSettings = statFeatures),
                            color = COUITheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stat.label, Modifier.weight(1f), style = COUITheme.textStyles.caption,
                            color = COUITheme.colorScheme.labelSecondaryVariant)
                        Text(stat.value, style = MusicTheme.typography.sectionTitle.copy(fontFeatureSettings = statFeatures),
                            color = COUITheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (stat.hint.isNotBlank()) Text(stat.hint,
                        style = COUITheme.textStyles.caption.copy(fontFeatureSettings = counterFeatures),
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            } }
        }
    }
}
@Composable internal fun AdminBadge(label: String, warning: Boolean = false) {
    val color = if (warning) COUITheme.colorScheme.error else COUITheme.colorScheme.primary
    val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
    Text(label, Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = .1f)).padding(horizontal = 7.dp, vertical = 3.dp),
        color = color, style = MusicTheme.typography.navLabel.copy(fontFeatureSettings = tabularFeatures))
}
@Composable internal fun AdminSectionHeading(title: String, subtitle: String, action: String? = null, enabled: Boolean = true, click: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = MusicTypographySpacing.SectionGapBelow), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(title, style = MusicTheme.typography.sectionTitle)
            Text(subtitle, style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
        action?.let { MusicTextAction(it, click, enabled = enabled) }
    }
}
@Composable internal fun AdminNotice(message: String, error: Boolean = false, retry: (() -> Unit)? = null, onDismiss: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
        .background((if (error) COUITheme.colorScheme.error else COUITheme.colorScheme.primary).copy(alpha = .09f))
        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth).padding(vertical = 8.dp),
            style = MusicTheme.typography.bodyCompact,
            color = if (error) COUITheme.colorScheme.error else COUITheme.colorScheme.labelPrimary)
        retry?.let { MusicTextAction("重试", it) }
        onDismiss?.let { GlassIconButton(it, "关闭提示") { Icon(MusicIcons.Close, null, Modifier.size(16.dp)) } }
    }
}
@Composable internal fun AdminEmpty(title: String, summary: String, action: String? = null, click: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
        Icon(MusicIcons.Info, null, Modifier.size(32.dp), tint = COUITheme.colorScheme.labelSecondaryVariant)
        Text(MusicTextFormat.stripTrailingTitlePeriod(title), style = MusicTheme.typography.subsectionTitle, textAlign = TextAlign.Center)
        Text(summary, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant,
            textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
        action?.let { MusicTextAction(it, click) }
    }
}
@Composable internal fun AdminLoading() {
    Column(Modifier.fillMaxWidth().padding(12.dp).semantics { contentDescription = "正在加载管理数据" }, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(3) { SettingsGroup { Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LoadingTextLine(.4f, MusicTheme.typography.sectionTitle.lineHeight); LoadingTextLine(.8f); LoadingTextLine(.6f)
        } } }
    }
}
@Composable internal fun AdminExpandable(title: String, subtitle: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable(tag) { mutableStateOf(false) }
    SettingsGroup {
        MusicDestinationRow(title, { expanded = !expanded }, Modifier.testTag(tag).semantics {
            stateDescription = if (expanded) "已展开" else "已收起"
        }, summary = subtitle, chevron = true)
        AnimatedVisibility(expanded) { Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
    }
}
@Composable internal fun AdminActionRow(title: String, summary: String, icon: ImageVector, tag: String, enabled: Boolean = true,
    dangerous: Boolean = false, onClick: () -> Unit) {
    SettingsPreference(title, summary, Modifier.testTag(tag), enabled = enabled, onClick = onClick,
        leading = { Icon(icon, null, Modifier.size(22.dp), tint = if (dangerous) COUITheme.colorScheme.error else COUITheme.colorScheme.primary) },
        trailing = { Icon(MusicIcons.Forward, null, Modifier.size(16.dp)) })
}
internal fun adminCount(value: Long?) = value?.let { NumberFormat.getIntegerInstance().format(it) } ?: "—"
internal fun adminTime(value: Long): String = if (value <= 0) "—" else
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(if (value < 100_000_000_000L) value * 1000 else value))
internal fun adminBytes(value: Long?): String {
    if (value == null) return "—"
    var size = value.toDouble(); var unit = 0
    while (size >= 1024 && unit < 4) { size /= 1024; unit++ }
    return String.format(Locale.getDefault(), "%.1f${MusicTextFormat.NBSP}%s", size, listOf("B", "KB", "MB", "GB", "TB")[unit])
}
