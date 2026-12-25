package io.github.currencortex.music.feature.room


import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.media.ListenTogetherPair
import io.github.currencortex.music.data.netease.listen.ListenTogetherFateReport
import io.github.currencortex.music.ui.component.ListeningPairArtwork
import io.github.currencortex.music.ui.component.MusicTextAction
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Native relationship statistics are read-only here. Deletion only requests the caller's confirmation. */
@Composable internal fun ListenTogetherFateContent(
    report: ListenTogetherFateReport?,
    loading: Boolean,
    permissionRequired: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onHistory: (Long) -> Unit,
    onShare: (ListenTogetherFateReport) -> Unit,
    onDeleteRequest: () -> Unit,
    onOfficial: (ListenTogetherFateReport) -> Unit,
    busy: Boolean = false,
    sharing: Boolean = false,
    error: Boolean = false,
    onInvite: ((ListenTogetherFateReport) -> Unit)? = null,
    activeRoom: Boolean = false,
) {
    val colors = COUITheme.colorScheme
    MusicSubpage("缘分报告", "listen_fate_screen", onBack, backTag = "listen_fate_back") { topInset ->
        SpringLazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("listen_fate_list"),
            contentPadding = musicScrollPadding(PaddingValues(top = topInset + 8.dp, bottom = 24.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (loading) item {
                if (report == null) ListenTogetherSkeleton("正在读取缘分报告…", "listen_fate_loading")
                else ListenLoadingLabel("正在更新缘分报告…", Modifier.testTag("listen_fate_loading"))
            }
            if (permissionRequired) item {
                FateStatus("需要网易云会员权限", "listen_fate_permission", "请使用具备报告访问权限的账号后重试。", onRetry)
            } else if (error) item {
                // The detailed failure is delivered by the application's top notice channel.
                FateStatus("暂时无法读取报告", "listen_fate_error", "请稍后重试。", onRetry)
            }
            if (report != null && !permissionRequired) {
                val statFeatures = MusicTheme.typography.numericStat.fontFeatureSettings
                item { SettingsGroup(Modifier.fillMaxWidth().animateItem().testTag("listen_fate_summary")) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val people = listOfNotNull(report.self, report.peer)
                            ListeningPairArtwork(ListenTogetherPair(people.map {
                                io.github.currencortex.music.core.media.ListenTogetherParticipant(it.userId, it.nickname, it.avatarUrl)
                            }), Modifier.size(88.dp, 55.dp))
                            Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                Text(MusicTextFormat.joinMetadata(people.map { it.nickname.ifBlank { "网易云用户" } }).ifBlank { "一起听的你们" },
                                    style = MusicTheme.typography.subsectionTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                FateMuted("属于你们的音乐时光")
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                            FateMuted("累计陪伴彼此")
                            Text(fateDuration(report.totalDurationMs), Modifier.testTag("listen_fate_total_duration"),
                                style = MusicTheme.typography.numericStat, color = colors.primary)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            FateMetric("一起听过", report.totalSongCount?.let { MusicTextFormat.valueWithUnit(it, "首歌曲") } ?: "—",
                                Modifier.weight(1f).testTag("listen_fate_total_songs"))
                            FateMetric("共同红心", report.commonRedSongCount?.let { MusicTextFormat.valueWithUnit(it, "首歌曲") } ?: "—",
                                Modifier.weight(1f).testTag("listen_fate_common_red"))
                        }
                        onInvite?.let { invite -> MusicTextAction(if (activeRoom) "正在一起听中" else "再次邀请", { invite(report) },
                            Modifier.testTag("listen_fate_invite"), enabled = report.canInvite && !report.peer.masked && !activeRoom && !busy) }
                        report.failMessage.takeIf(String::isNotBlank)?.let { FateMuted(it) }
                        if (listOf(report.totalDurationMs, report.totalSongCount, report.commonRedSongCount).any { it == null }) {
                            FateMuted("— 表示网易云未提供这项数据。")
                        }
                    }
                } }
                item { SettingsGroup(Modifier.fillMaxWidth().animateItem().testTag("listen_fate_first")) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("从第一次一起听开始", style = MusicTheme.typography.subsectionTitle)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            FateMetric("首次一起听", fateDate(report.firstListenTimeMs, "yyyy.MM.dd HH:mm"), Modifier.weight(1f))
                            FateMetric("相识天数", report.daysSinceFirstListen?.let { MusicTextFormat.valueWithUnit(it, "天") } ?: "—", Modifier.weight(1f))
                        }
                    }
                } }
                if (report.latestLateNightTimeMs != null || report.mostPlayedSongName.isNotBlank()) item {
                    SettingsGroup(Modifier.fillMaxWidth().animateItem().testTag("listen_fate_memories")) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("难忘的音乐时刻", style = MusicTheme.typography.subsectionTitle)
                            if (report.latestLateNightTimeMs != null) {
                                Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                    FateMuted("一起听到最晚的那天")
                                    Text(fateDate(report.latestLateNightTimeMs, "yyyy.MM.dd HH:mm"),
                                        style = MusicTheme.typography.sectionTitle.copy(fontFeatureSettings = statFeatures))
                                }
                            }
                            if (report.mostPlayedSongName.isNotBlank()) {
                                Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                    FateMuted("一起听得最多的歌")
                                    Text(report.mostPlayedSongName, style = MusicTheme.typography.sectionTitle,
                                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                item { SettingsGroup(Modifier.fillMaxWidth().animateItem().testTag("listen_fate_longest")) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                        Text("一次最长的陪伴", style = MusicTheme.typography.subsectionTitle)
                        Text(fateDuration(report.longestDurationMs),
                            style = MusicTheme.typography.pageTitle.copy(fontFeatureSettings = statFeatures),
                            color = colors.primary)
                    }
                } }
                item { SettingsGroup(Modifier.fillMaxWidth().animateItem().testTag("listen_fate_actions")) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SettingsActionButton(if (sharing) "正在生成报告…" else "分享缘分报告", { onShare(report) },
                            Modifier.fillMaxWidth().testTag("listen_fate_share"), primary = true, enabled = !busy && !sharing && !loading)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MusicTextAction("一起听记录", { onHistory(report.partnerUid) }, Modifier.weight(1f).testTag("listen_fate_history"),
                                enabled = report.partnerUid > 0 && !busy)
                            MusicTextAction("网易云报告", { onOfficial(report) }, Modifier.weight(1f).testTag("listen_fate_official"), enabled = !busy)
                        }
                        MusicTextAction("删除缘分报告", onDeleteRequest, Modifier.testTag("listen_fate_delete"),
                            enabled = !busy && !sharing && !loading && report.partnerUid > 0, destructive = true)
                        if (report.openActivity) FateMuted("删除报告会回收关联的一起听徽章与进度。")
                    }
                } }
            } else if (!loading && !permissionRequired && !error) item {
                FateStatus("暂无缘分报告", "listen_fate_empty", "网易云暂未提供你们的缘分数据。")
            }
        }
    }
}

@Composable private fun FateMetric(label: String, value: String, modifier: Modifier = Modifier) {
    val statFeatures = MusicTheme.typography.numericStat.fontFeatureSettings
    Column(modifier, verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
        FateMuted(label)
        Text(value, style = MusicTheme.typography.sectionTitle.copy(fontFeatureSettings = statFeatures))
    }
}

@Composable private fun FateMuted(text: String) {
    Text(text, style = MusicTheme.typography.trackSubtitle, color = COUITheme.colorScheme.labelSecondaryVariant,
        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
}

@Composable private fun FateStatus(title: String, tag: String, message: String? = null, retry: (() -> Unit)? = null) {
    SettingsGroup(Modifier.fillMaxWidth().testTag(tag)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
            Text(title, style = MusicTheme.typography.subsectionTitle)
            message?.let { FateMuted(it) }
            retry?.let { MusicTextAction("重试", it, Modifier.testTag("listen_fate_retry")) }
        }
    }
}

private fun fateDuration(ms: Long?): String {
    if (ms == null) return "—"
    val minutes = ms / 60_000
    return when {
        ms > 0 && minutes == 0L -> "小于 ${MusicTextFormat.valueWithUnit(1, "分钟")}"
        minutes < 60 -> MusicTextFormat.valueWithUnit(minutes, "分钟")
        else -> "${MusicTextFormat.valueWithUnit(minutes / 60, "小时")} ${MusicTextFormat.valueWithUnit(minutes % 60, "分钟")}"
    }
}
private fun fateDate(ms: Long?, pattern: String): String = ms?.takeIf { it > 0 }
    ?.let { SimpleDateFormat(pattern, Locale.CHINA).format(Date(it)) } ?: "—"
