package io.github.currencortex.music.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.data.lx.LxPlatform
import io.github.currencortex.music.data.song.QualityProbePlatform
import io.github.currencortex.music.data.song.QualityProbePlatformResult
import io.github.currencortex.music.data.song.QualityProbeReason
import io.github.currencortex.music.data.song.QualityProbeStatus
import io.github.currencortex.music.data.song.QualityProbeTargetMode
import io.github.currencortex.music.data.song.QualityProbeTierResult
import io.github.currencortex.music.ui.component.nativeui.SettingsDialog
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.HorizontalDivider
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
internal fun AudioQualityProbeDialog(
    show: Boolean,
    vm: MusicSettingsViewModel,
    onDismiss: () -> Unit,
) {
    val ui by vm.qualityProbe.collectAsStateWithLifecycle()
    val currentSong by vm.currentProbeSong.collectAsStateWithLifecycle()
    val report = ui.report
    val quota = ui.quota
    val cooldownSec = ((quota.cooldownRemainingMs + 999L) / 1000L).coerceAtLeast(0L)
    val resetMin = ((quota.quotaResetMs + 59_999L) / 60_000L).coerceAtLeast(1L)
    val effectiveMode = if (ui.targetMode == QualityProbeTargetMode.CURRENT_SONG && currentSong == null && !report.running) {
        QualityProbeTargetMode.FIXED
    } else {
        ui.targetMode
    }
    val positiveLabel = when {
        report.running -> "检测中…"
        quota.cooldownRemainingMs > 0L -> "冷却中 (${cooldownSec}s)"
        quota.remainingRuns <= 0 -> "次数已满"
        report.platforms.isNotEmpty() -> "重新检测"
        else -> "开始检测"
    }
    val canStart = !report.running && quota.canStart &&
        (effectiveMode == QualityProbeTargetMode.FIXED || currentSong != null)
    val sourceTitle = ui.sourceLabel.ifBlank { "当前音源" }

    SettingsDialog(
        show = show,
        title = "音质检测",
        summary = "音源：$sourceTitle\n手动预检标准至母带的取链情况，不改变播放与降级逻辑。",
        onDismissRequest = onDismiss,
        negativeText = if (report.running) "停止" else "关闭",
        onNegative = { if (report.running) vm.stopQualityProbe() else onDismiss() },
        positiveText = positiveLabel,
        onPositive = { vm.startQualityProbe() },
        positiveEnabled = canStart,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsSegmentedControl(
                labels = listOf(QualityProbeTargetMode.FIXED.label, QualityProbeTargetMode.CURRENT_SONG.label),
                selected = if (effectiveMode == QualityProbeTargetMode.CURRENT_SONG) 1 else 0,
                onSelect = { index ->
                    val mode = if (index == 1) QualityProbeTargetMode.CURRENT_SONG else QualityProbeTargetMode.FIXED
                    vm.selectQualityProbeMode(mode)
                },
                tag = "quality_probe_mode",
                enabled = !report.running,
            )

            val modeCaption = when {
                effectiveMode == QualityProbeTargetMode.CURRENT_SONG && currentSong != null -> {
                    val song = currentSong!!
                    val artist = song.artists.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
                    "当前歌曲：${song.name}$artist（${LxPlatform.from(song).label}）"
                }
                currentSong == null -> "当前无在线播放歌曲，「当前歌曲」模式暂不可用"
                else -> "将使用各平台固定测试歌曲逐档检测，不依赖当前播放队列"
            }
            Text(
                text = modeCaption,
                style = COUITheme.textStyles.bodyXS,
                color = COUITheme.colorScheme.labelSecondaryVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            val quotaCaption = when {
                quota.cooldownRemainingMs > 0L ->
                    MusicTextFormat.joinMetadata(
                        "冷却中：${MusicTextFormat.valueWithUnit(cooldownSec, "秒")}后可再次检测",
                        "${MusicTextFormat.valueWithUnit(10, "分钟")}内剩余 ${MusicTextFormat.valueWithUnit("${quota.remainingRuns}/${quota.maxRunsPerWindow}", "次")}",
                    )
                quota.remainingRuns <= 0 ->
                    "${MusicTextFormat.valueWithUnit(10, "分钟")}内检测次数已达上限，约 ${MusicTextFormat.valueWithUnit(resetMin, "分钟")}后恢复"
                else ->
                    MusicTextFormat.joinMetadata(
                        "${MusicTextFormat.valueWithUnit(10, "分钟")}内剩余 ${MusicTextFormat.valueWithUnit("${quota.remainingRuns}/${quota.maxRunsPerWindow}", "次")}",
                        "已启用并发与间隔限流",
                    )
            }
            Text(
                text = quotaCaption,
                style = MusicTheme.typography.numericCounter,
                color = COUITheme.colorScheme.labelTertiary,
            )

            report.notice?.takeIf(String::isNotBlank)?.let { notice ->
                val isError = notice != "已停止检测"
                Text(
                    text = notice,
                    style = COUITheme.textStyles.bodyS,
                    color = if (isError) COUITheme.colorScheme.error else COUITheme.colorScheme.labelSecondaryVariant,
                    modifier = Modifier.testTag("quality_probe_notice"),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("quality_probe_results"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (report.platforms.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(COUITheme.colorScheme.surface, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                    ) {
                        Text(
                            text = if (report.running) {
                                "正在初始化音源并准备检测…"
                            } else {
                                "点击「开始检测」后，将逐档检查标准、高品、无损、24bit 无损、Hi-Res、母带的链接获取情况与耗时。"
                            },
                            style = COUITheme.textStyles.bodyS,
                            color = COUITheme.colorScheme.labelSecondaryVariant,
                        )
                    }
                } else {
                    report.platforms.forEach { platformResult ->
                        PlatformProbeCard(platformResult, report.running)
                    }
                    if (report.undeclaredPlatforms.isNotEmpty()) {
                        Text(
                            text = "未声明接口：${report.undeclaredPlatforms.joinToString("、") { it.label }}",
                            style = COUITheme.textStyles.bodyXS,
                            color = COUITheme.colorScheme.labelTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlatformProbeCard(
    platformResult: QualityProbePlatformResult,
    running: Boolean,
) {
    val hasPending = running && platformResult.tiers.any {
        it.status == QualityProbeStatus.PENDING || it.status == QualityProbeStatus.CHECKING
    }
    val summaryText = when {
        hasPending -> "检测中"
        platformResult.highestAvailableTier != null -> "最高 ${platformResult.highestAvailableTier!!.label}"
        else -> "暂不可用"
    }
    val dark = COUITheme.colorScheme.labelPrimary.luminance() > 0.5f
    val summaryColor = when {
        hasPending -> COUITheme.colorScheme.primary
        platformResult.highestAvailableTier != null -> if (dark) Color(0xFF73D4A4) else Color(0xFF24865B)
        else -> if (dark) Color(0xFFF28F99) else Color(0xFFCD5058)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(COUITheme.colorScheme.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("quality_probe_platform_${platformResult.platform.key}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                Text(
                    text = platformResult.platform.label,
                    style = MusicTheme.typography.cardTitle,
                    color = COUITheme.colorScheme.labelPrimary,
                )
                val subtitle = MusicTextFormat.joinMetadata(platformResult.trackTitle, platformResult.trackSubtitle)
                Text(
                    text = subtitle,
                    style = COUITheme.textStyles.bodyXS,
                    color = COUITheme.colorScheme.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = summaryText,
                style = MusicTheme.typography.navLabel,
                color = summaryColor,
            )
        }
        HorizontalDivider()
        platformResult.tiers.forEach { tierResult ->
            TierProbeRow(platformResult.platform, tierResult)
        }
    }
}

@Composable
private fun TierProbeRow(
    platform: QualityProbePlatform,
    result: QualityProbeTierResult,
) {
    val dark = COUITheme.colorScheme.labelPrimary.luminance() > 0.5f
    val isPassiveUnavailable = result.status == QualityProbeStatus.UNAVAILABLE &&
        result.reason in setOf(QualityProbeReason.NOT_DECLARED, QualityProbeReason.NOT_SUPPORTED)
    val isWarningReason = result.status == QualityProbeStatus.UNAVAILABLE &&
        result.reason in setOf(
            QualityProbeReason.TIMEOUT,
            QualityProbeReason.RATE_LIMITED,
            QualityProbeReason.RATE_LIMITED_SKIPPED,
            QualityProbeReason.DOWNGRADED,
            QualityProbeReason.UNCONFIRMED,
        )
    // Status pill colors mirror SourceAvailabilityBadge / ServerHealthBadge for visual consistency.
    val statusColor = when {
        result.status == QualityProbeStatus.AVAILABLE -> if (dark) Color(0xFF73D4A4) else Color(0xFF24865B)
        result.status == QualityProbeStatus.CHECKING -> COUITheme.colorScheme.primary
        isPassiveUnavailable -> COUITheme.colorScheme.labelTertiary
        isWarningReason -> if (dark) Color(0xFFE8BA69) else Color(0xFFAD731B)
        result.status == QualityProbeStatus.UNAVAILABLE -> if (dark) Color(0xFFF28F99) else Color(0xFFCD5058)
        else -> COUITheme.colorScheme.labelSecondaryVariant
    }
    val reasonLabel = if (result.status == QualityProbeStatus.UNAVAILABLE) result.reasonText else ""
    val latencyLabel = result.elapsedMs?.let { MusicTextFormat.valueWithUnit(it, "ms") }.orEmpty()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .testTag("quality_probe_tier_${platform.key}_${result.tier.lxKey}")
            .semantics {
                contentDescription = buildString {
                    append("${platform.label} ${result.tier.label}：${result.status.label}")
                    if (reasonLabel.isNotBlank()) append("，$reasonLabel")
                    if (latencyLabel.isNotBlank()) append("，$latencyLabel")
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(
                text = result.tier.label,
                style = MusicTheme.typography.bodyCompact,
                color = COUITheme.colorScheme.labelPrimary,
            )
            if (reasonLabel.isNotBlank()) {
                Text(
                    text = reasonLabel,
                    style = MusicTheme.typography.wideHeaderMeta,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (latencyLabel.isNotBlank()) {
            Text(
                text = latencyLabel,
                style = MusicTheme.typography.numericTimer,
                color = COUITheme.colorScheme.labelTertiary,
            )
        }
        Box(
            modifier = Modifier
                .widthIn(min = 48.dp)
                .background(statusColor.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = result.status.label,
                color = statusColor,
                style = MusicTheme.typography.navLabel,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}
