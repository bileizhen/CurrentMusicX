package io.github.currencortex.music.feature.player

import io.github.currencortex.music.ui.component.nativeui.pointerGlow
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import edgeScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.core.media.AudioQuality
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
@Composable internal fun AudioQualityChoices(selected: AudioQuality, onSelect: (AudioQuality) -> Unit,
    enabled: Boolean = true, onNetwork: (() -> Unit)? = null, modifier: Modifier = Modifier,
    available: Collection<AudioQuality>? = null, isQq: Boolean = false, isKugou: Boolean = false,
    isQishui: Boolean = false, isBilibili: Boolean = false, sourceSummary: String? = null,
    extraContent: @Composable () -> Unit = {}) {
    val colors = COUITheme.colorScheme
    val regularOptions = (available ?: listOf(AudioQuality.JYEFFECT,
        AudioQuality.HIRES, AudioQuality.LOSSLESS, AudioQuality.EXHIGH, AudioQuality.HIGHER, AudioQuality.STANDARD))
        .filter { it != AudioQuality.AUTO }
    Column(modifier.fillMaxWidth().edgeScroll(rememberScrollState()).testTag("quality_choices")
        .navigationBarsPadding().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        run {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("已选 · ${selected.qualityLabel(isQq, isKugou, isQishui, isBilibili)}", Modifier.weight(1f), fontSize = 13.sp, color = colors.labelSecondaryVariant)
                onNetwork?.let { action -> Text("网络与播放 ›", Modifier.heightIn(min = 48.dp).testTag("quality_network_settings")
                    .pointerGlow().clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = action)
                    .padding(horizontal = 8.dp, vertical = 14.dp), fontSize = 12.sp, color = colors.primary) }
            }
        }
        sourceSummary?.let {
            Text("播放来源 · $it", Modifier.fillMaxWidth().padding(bottom = 4.dp)
                .testTag("current_playback_source"), fontSize = 13.sp, color = colors.labelSecondaryVariant)
        }
        if (available == null) run {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FeaturedQuality(AudioQuality.SKY, selected, enabled, onSelect, false, false, Modifier.weight(1f).fillMaxHeight(), isQishui = isQishui)
                FeaturedQuality(AudioQuality.JYMASTER, selected, enabled, onSelect, false, false, Modifier.weight(1f).fillMaxHeight(), isQishui = isQishui)
            }
        }
        val rowOptions=regularOptions
        rowOptions.forEach { quality ->
            QualityRow(quality, selected, enabled, onSelect, isQq, isKugou, isQishui, isBilibili)
        }
        if (!isQishui) QualityRow(AudioQuality.AUTO, selected, enabled, onSelect, isQq, isKugou, isBilibili = isBilibili)
        run {
            Text(when {
                !enabled -> "请先退出一起听，再切换音质。"
                isQishui -> "按歌曲和账号可用的音源播放。所选音质不可用时会自动选择可播放的档位。"
                isQq -> "可用音质取决于歌曲、账号权限和设备解码能力。"
                isKugou -> "蝰蛇母带、蝰蛇超清与蝰蛇全景声需歌曲支持及酷狗相应会员权限，不支持时会自动回落到可用最高音质。"
                isBilibili -> "杜比全景声与 Hi-Res 无损需视频支持及哔哩哔哩大会员权限，不支持时会自动回落到可用最高音质。"
                else -> "按所选档位请求音源，实际音质取决于歌曲、音源及账号权限。自动最高会优先请求可用高音质。"
            },
                Modifier.padding(horizontal = 4.dp, vertical = 8.dp).testTag("quality_note"),
                fontSize = 12.sp, color = colors.labelSecondaryVariant)
        }
        extraContent()
    }
}
@Composable private fun FeaturedQuality(quality: AudioQuality, selected: AudioQuality, enabled: Boolean,
    onSelect: (AudioQuality) -> Unit, isQq: Boolean, isKugou: Boolean, modifier: Modifier, compact: Boolean = false,
    isQishui: Boolean = false, isBilibili: Boolean = false) {
    val colors = COUITheme.colorScheme
    val active = selected == quality
    val shape = RoundedCornerShape(if (compact) 18.dp else 22.dp)
    val badge = when (quality) {
        AudioQuality.SKY, AudioQuality.QQ_SURROUND -> "SURROUND"
        AudioQuality.DOLBY -> "DOLBY"
        AudioQuality.HIRES -> "HI-RES"
        AudioQuality.KUGOU_VIPER_ATMOS -> "ATMOS"
        AudioQuality.KUGOU_VIPER_CLEAR -> "96kHz"
        AudioQuality.KUGOU_VIPER_MASTER -> "192kHz"
        else -> "MASTER"
    }
    Column(modifier.qualityClick(quality, active, enabled) { onSelect(quality) }
        .background(colors.primary.copy(alpha = if (active) .16f else .07f), shape)
        .border(1.dp, if (active) colors.primary.copy(alpha = .6f) else Color.Transparent, shape)
        .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 12.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(badge,
                Modifier.weight(1f), fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold, color = colors.primary)
            QualityCheck(active)
        }
        Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
        Text(quality.qualityLabel(isQq, isKugou, isQishui, isBilibili), fontSize = if (compact) 12.sp else 17.sp, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary, maxLines = 2)
        Text(quality.description(isQq, isKugou, isQishui, isBilibili), fontSize = if (compact) 10.5.sp else 12.sp, color = colors.labelSecondaryVariant, maxLines = 2)
    }
}

@Composable private fun QualityRow(quality: AudioQuality, selected: AudioQuality, enabled: Boolean,
    onSelect: (AudioQuality) -> Unit, isQq: Boolean, isKugou: Boolean, isQishui: Boolean = false,
    isBilibili: Boolean = false) {
    val colors = COUITheme.colorScheme
    val active = quality == selected
    Row(Modifier.fillMaxWidth().qualityClick(quality, active, enabled) { onSelect(quality) }
        .background(if (active) colors.primary.copy(alpha = .08f) else Color.Transparent, RoundedCornerShape(18.dp))
        .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(colors.primary.copy(alpha = .08f), CircleShape),
            contentAlignment = Alignment.Center) {
            Text(quality.shortName(), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.primary)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(quality.qualityLabel(isQq, isKugou, isQishui, isBilibili), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = colors.labelPrimary)
            Text(quality.description(isQq, isKugou, isQishui, isBilibili), fontSize = 12.sp, color = colors.labelSecondaryVariant)
        }
        QualityCheck(active)
    }
}

@Composable private fun Modifier.qualityClick(quality: AudioQuality, active: Boolean, enabled: Boolean, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .98f else 1f, tween(120), label = "quality press")
    return this.testTag("quality_${quality.name}").graphicsLayer {
        scaleX = scale.value; scaleY = scaleX; alpha = if (enabled) 1f else .45f
    }.pointerGlow(enabled).clickable(enabled = enabled, role = Role.RadioButton, interactionSource = interaction, indication = null, onClick = onClick)
        .semantics { selected = active }
}

@Composable private fun QualityCheck(active: Boolean) {
    val colors = COUITheme.colorScheme
    Box(Modifier.size(24.dp).background(if (active) colors.primary else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
        if (active) Image(Icons.Default.Check, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(colors.labelOnColor))
    }
}

private fun AudioQuality.shortName() = when (this) {
    AudioQuality.QQ_MASTER, AudioQuality.KUGOU_VIPER_MASTER -> "母带"
    AudioQuality.QQ_SURROUND, AudioQuality.KUGOU_VIPER_ATMOS -> "全景"
    AudioQuality.KUGOU_VIPER_CLEAR -> "超清"
    AudioQuality.QQ_STUDIO -> "臻品"
    AudioQuality.QQ_DTS_X -> "DTS:X"
    AudioQuality.QQ_NAC -> "NAC"
    AudioQuality.SKY, AudioQuality.VIVID -> "全景"
    AudioQuality.DOLBY -> "杜比"
    AudioQuality.JYEFFECT -> "臻音"
    AudioQuality.HIRES -> "HR"
    AudioQuality.LOSSLESS -> "SQ"
    AudioQuality.EXHIGH -> "HQ"
    AudioQuality.HIGHER -> "高"
    AudioQuality.STANDARD -> "标"
    else -> "自动"
}
internal fun AudioQuality.qualityLabel(
    qqMusic: Boolean,
    kugou: Boolean = false,
    qishui: Boolean = false,
    bilibili: Boolean = false,
): String = when {
    bilibili -> when (this) {
        AudioQuality.AUTO -> "自动最高"
        AudioQuality.DOLBY -> "杜比全景声"
        AudioQuality.HIRES -> "Hi-Res 无损"
        AudioQuality.EXHIGH -> "高码率 192K"
        AudioQuality.HIGHER -> "中码率 132K"
        AudioQuality.STANDARD -> "标准 64K"
        else -> label
    }
    qishui -> when (this) {
        AudioQuality.AUTO -> "自动选择"
        AudioQuality.HIRES -> "录音室音质"
        AudioQuality.SKY -> "全景声"
        AudioQuality.LOSSLESS -> "无损音质"
        AudioQuality.EXHIGH -> "极高音质"
        AudioQuality.STANDARD -> "标准音质"
        else -> label
    }
    qqMusic -> when (this) {
        AudioQuality.LOSSLESS -> "SQ 无损品质"
        AudioQuality.EXHIGH -> "HQ 高品质"
        AudioQuality.STANDARD -> "标准品质"
        else -> label
    }
    kugou -> when (this) {
        AudioQuality.KUGOU_VIPER_MASTER -> "蝰蛇母带2.0"
        AudioQuality.KUGOU_VIPER_ATMOS -> "蝰蛇全景声2.0"
        AudioQuality.LOSSLESS -> "无损音质"
        AudioQuality.EXHIGH -> "高品音质"
        AudioQuality.STANDARD -> "标准音质"
        else -> label
    }
    else -> label
}

private fun AudioQuality.description(
    qqMusic: Boolean,
    kugou: Boolean = false,
    qishui: Boolean = false,
    bilibili: Boolean = false,
): String {
    if (bilibili) return when (this) {
        AudioQuality.AUTO -> "按视频与大会员权限自动选择最高可用音质"
        AudioQuality.DOLBY -> "B 站杜比全景声 / 杜比音效，需视频、大会员与设备支持"
        AudioQuality.HIRES -> "B 站 Hi-Res 无损 FLAC 音轨，需视频与大会员支持"
        AudioQuality.EXHIGH -> "192 kbps 高码率 AAC 音轨"
        AudioQuality.HIGHER -> "132 kbps 均衡音质，兼顾清晰度与流量"
        AudioQuality.STANDARD -> "64 kbps 流畅音质，更省流量"
        else -> "哔哩哔哩音频档位"
    }
    if (qishui) return when (this) {
        AudioQuality.AUTO -> "按歌曲与账号可用范围选择最高音质"
        AudioQuality.HIRES -> "24 位高解析音源，需歌曲与 SVIP 权限支持"
        AudioQuality.SKY -> "沉浸式空间环绕音源，需歌曲与 SVIP 权限支持"
        AudioQuality.LOSSLESS -> "无损音源，需汽水会员权益与歌曲支持"
        AudioQuality.EXHIGH -> "高码率音源，依照汽水账号与歌曲授权提供"
        AudioQuality.STANDARD -> "均衡音质，更省流量"
        else -> "汽水音乐音源档位"
    }
    return when (this) {
    AudioQuality.QQ_MASTER -> "QQ 音乐高解析母带音源"
    AudioQuality.QQ_SURROUND -> "QQ 音乐全景声音源"
    AudioQuality.QQ_STUDIO -> "QQ 音乐高品质音源"
    AudioQuality.QQ_DTS_X -> "需设备支持 DTS:X 解码与输出"
    AudioQuality.QQ_NAC -> "QQ 音乐 AI 编码音源"
    AudioQuality.KUGOU_VIPER_MASTER -> "还原录音棚细节"
    AudioQuality.KUGOU_VIPER_CLEAR -> "声音纯净通透"
    AudioQuality.KUGOU_VIPER_ATMOS -> "身临其境环绕感"
    AudioQuality.SKY -> "空间环绕音源，需歌曲与账号支持"
    AudioQuality.VIVID -> "臻音全景声档位，需歌曲与账号支持"
    AudioQuality.DOLBY -> if (qqMusic) "QQ 音乐杜比全景声，需歌曲、账号和设备支持" else "杜比全景声档位，需音源、账号与设备支持"
    AudioQuality.JYEFFECT -> "网易云高清臻音档位，与 Hi-Res 分开选择"
    AudioQuality.HIRES -> "请求高解析度音源，不代表设备已高解析输出"
    AudioQuality.LOSSLESS -> if (qqMusic || kugou) "FLAC 无损音源" else "无损音源，还原原始细节"
    AudioQuality.EXHIGH -> if (qqMusic || kugou) "320kbps 高品质音源" else "清晰细腻，兼顾音质与流量"
    AudioQuality.HIGHER -> "较高码率，兼顾清晰度与流量"
    AudioQuality.STANDARD -> "均衡音质，更省流量"
    else -> "优先请求可用的最高音质"
    }
}
