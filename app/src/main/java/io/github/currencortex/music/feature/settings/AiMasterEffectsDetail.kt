package io.github.currencortex.music.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.OriginalAiMasterState
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.currencortex.music.ui.component.LocalMusicPageActive
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

private val MasterGold = Color(0xFFE4CC9F)
private data class MasterDiyOption(val key: String, val title: String, val subtitle: String, val icon: String)
private val masterDiyOptions = listOf(
    MasterDiyOption("en_bass", "低频增强", "深沉有力，营造沉浸感", "bass"),
    MasterDiyOption("en_treble", "高频增强", "透亮不刺耳，提升穿透力", "treble"),
    MasterDiyOption("en_vocal", "人声增强", "人声清晰，增强细节", "vocal"),
    MasterDiyOption("en_vibe", "提升氛围感", "柔化边界，烘托情绪", "vibe"),
    MasterDiyOption("en_live", "提升现场感", "立体定位，如临舞台", "live"),
)

/** Native reconstruction of the original black/gold master page and its transactional DIY sheet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun AiMasterEffectsDetail(
    state: OriginalAiMasterState,
    song: Song?,
    playing: Boolean,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onPlayback: () -> Unit,
    onSaveDiy: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    onPreview: (Boolean) -> Unit = {},
    previewing: Boolean = false,
    previewProcessed: Boolean = false,
    onPreviewStop: () -> Unit = {},
) {
    var information by rememberSaveable { mutableStateOf(false) }
    var preferences by rememberSaveable { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val animated = LocalMusicPageActive.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED) && !information && !preferences
    val using = state.enabled || state.requestedEnabled
    BackHandler(enabled = LocalMusicPageActive.current) { when { preferences -> preferences = false; information -> information = false; else -> onBack() } }
    BoxWithConstraints(modifier.fillMaxSize().background(Brush.verticalGradient(
        0f to Color(0xFF2D2000), .535f to Color(0xFF0E0900), 1f to Color(0xFF0E0900)))
        .testTag("sound_ai_master_detail")) {
        val pageWidth = maxWidth.coerceAtMost(600.dp)
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 600.dp).fillMaxSize()
            .statusBarsPadding().navigationBarsPadding().padding(bottom = LocalMusicBottomInset.current)) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                MasterDetailIcon("返回音效", "sound_ai_master_back", onBack) {
                    Icon(Icons.Default.ArrowBack, null, tint = Color.White, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.weight(1f))
                MasterDetailIcon("AI调音大师说明", "sound_ai_master_info", { information = true }) {
                    Icon(Icons.Default.Info, null, tint = Color.White.copy(alpha = .6f), modifier = Modifier.size(21.dp))
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .testTag("sound_ai_master_detail_scroll"), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(pageWidth * .44f), contentAlignment = Alignment.TopCenter) {
                    // Original streams carry a left alpha plane and right colour plane. Local frames are
                    // composited once during packaging, preserving one transparent native animated sphere.
                    EffectsArtwork(NativeEffectsAssets.local(if (animated) "ai_master_detail_ball.webp" else "ai_master_detail_ball.png"),
                        Modifier.size(pageWidth * .667f).offset(y = -pageWidth * .08f), scale = ContentScale.Fit,
                        animated = animated)
                }
                EffectsArtwork(NativeEffectsAssets.local("ai_master_detail_title.png"), Modifier.width(159.dp).height(26.dp),
                    "AI调音大师 master", ContentScale.Fit)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 20.dp, start = 8.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Text("大模型分析歌曲内容，定制专属音效", color = MusicInk.MediaTertiary, style = MusicTheme.typography.wideHeaderMeta)
                    Text("偏好设置 ›", Modifier.padding(start = 6.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = .12f)).clickable(role = Role.Button) { preferences = true }
                        .padding(horizontal = 8.dp, vertical = 5.dp).testTag("sound_ai_master_diy_open"),
                        color = MusicInk.PosterSubtitle, style = MusicTheme.typography.navLabel)
                }
                Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = pageWidth * 1.47f)
                    .clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = .06f))
                    .border(1.dp, Color.White.copy(alpha = .06f), RoundedCornerShape(20.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(174.dp), contentAlignment = Alignment.BottomCenter) {
                        EffectsArtwork(NativeEffectsAssets.local(if (animated) "ai_master_detail_waves.webp" else "ai_master_detail_waves.png"),
                            Modifier.fillMaxWidth().height(174.dp).graphicsLayer { alpha = .30f }, animated = animated)
                        Box(Modifier.padding(bottom = 12.dp).size(100.dp).clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF5C513A)).clickable(enabled = song != null, role = Role.Button,
                                onClick = if (previewing) onPreviewStop else onPlayback).testTag("sound_ai_master_song_playback")) {
                            if (song != null && song.cover.isNotBlank()) EffectsArtwork(song.cover, Modifier.fillMaxSize(), "当前歌曲封面")
                            if (song != null && (using || previewing)) Icon(
                                if ((using && playing) || previewing) MusicIcons.Pause else Icons.Default.PlayArrow,
                                null, tint = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).size(20.dp))
                        }
                    }
                    Text(song?.name?.let { "《$it》" } ?: "暂无正在播放的歌曲", Modifier.padding(horizontal = 16.dp),
                        color = MusicInk.MediaPrimary, style = MusicTheme.typography.trackSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(25.dp))
                    Text("大师调音关键词", color = MusicInk.MediaTertiary, style = MusicTheme.typography.overline)
                    Text(state.baseName?.takeIf { it.isNotBlank() } ?: if (state.loading) "匹配中" else "",
                        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(top = 6.dp).testTag("sound_ai_master_keyword"),
                        color = MasterGold, style = COUITheme.textStyles.display,
                        textAlign = TextAlign.Center)
                    Text(state.longText?.takeIf { it.isNotBlank() } ?: state.description?.takeIf { it.isNotBlank() }
                        ?: if (song == null) "播放网易云歌曲后，查看当前歌曲的专属调音方案" else state.message,
                        Modifier.fillMaxWidth().widthIn(max = MusicTypographySpacing.ProseMaxWidth)
                            .padding(horizontal = 30.dp, vertical = 10.dp).testTag("sound_ai_master_description"),
                        color = MusicInk.MediaSecondary, style = MusicTheme.typography.bodyCompact, textAlign = TextAlign.Center)
                    if (state.usedDiy.isNotEmpty() && (using || previewProcessed && previewing)) {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
                            Text("● DIY 标签应用中", color = MasterGold.copy(alpha = .85f), style = MusicTheme.typography.navLabel)
                        }
                        FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(5.dp,
                            Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            masterDiyOptions.filter { it.key in state.usedDiy }.forEach {
                                Text(it.title, Modifier.clip(CircleShape).background(Color.White.copy(alpha = .06f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp), color = MusicInk.PosterSubtitle, style = MusicTheme.typography.chipLabel)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (!using && song != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MasterPreviewAction("播放原声", previewing && !previewProcessed, Modifier.weight(1f),
                            "sound_ai_master_preview_original") { if (previewing && !previewProcessed) onPreviewStop() else onPreview(false) }
                        MasterPreviewAction("试听音效", previewing && previewProcessed, Modifier.weight(1f),
                            "sound_ai_master_preview_processed") { if (previewing && previewProcessed) onPreviewStop() else onPreview(true) }
                    }
                    Spacer(Modifier.height(110.dp))
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = LocalMusicBottomInset.current).background(Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xF20E0900)))).navigationBarsPadding().padding(top = 28.dp, bottom = 22.dp),
            contentAlignment = Alignment.Center) {
            Row(Modifier.width((pageWidth * .64f).coerceAtMost(320.dp)).height(49.dp).clip(CircleShape)
                .background(if (using) Color.Black.copy(alpha = .3f) else MasterGold)
                .border(if (using) 1.dp else 0.dp, if (using) Color.White.copy(alpha = .25f) else Color.Transparent, CircleShape)
                .clickable(role = Role.Button, onClick = onToggle).testTag("sound_ai_master_toggle"),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text(if (using) "取消使用" else "立即使用", color = if (using) MusicInk.MediaPrimary else Color(0xFF211A0C),
                    style = MusicTheme.typography.buttonPrimary)
                if (!using) { Spacer(Modifier.width(5.dp)); EffectsMembership(4) }
            }
        }
    }
    MasterPreferencesSheet(preferences, state.selectedDiy, state.diySaving,
        onDismiss = { preferences = false }, onSave = { onSaveDiy(it); preferences = false })
    MasterInformationSheet(information) { information = false }
}

@Composable private fun MasterPreviewAction(label: String, active: Boolean, modifier: Modifier, tag: String, onClick: () -> Unit) {
    Row(modifier.height(38.dp).clip(CircleShape).background(Color.White.copy(alpha = .06f))
        .clickable(role = Role.Button, onClick = onClick).testTag(tag),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(if (active) MusicIcons.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(17.dp))
        Text(label, color = MusicInk.MediaPrimary, style = MusicTheme.typography.chipLabel)
    }
}

@Composable private fun MasterDetailIcon(label: String, tag: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
        .semantics { contentDescription = label }.testTag(tag), contentAlignment = Alignment.Center) { content() }
}

@Composable private fun MasterPreferencesSheet(show: Boolean, selected: Set<String>, saving: Boolean,
    onDismiss: () -> Unit, onSave: (Set<String>) -> Unit) {
    var draft by remember { mutableStateOf(selected) }
    // The sheet stays composed while hidden, so `selected` alone does not rerun when it is
    // reopened after Cancel; key on `show` as well so a dismissed edit is discarded.
    LaunchedEffect(show, selected) { if (show) draft = selected }
    io.github.currencortex.music.ui.component.nativeui.SettingsDialog(
        show = show,
        title = "DIY偏好设置",
        onDismissRequest = onDismiss,
        positiveText = if (saving) "保存中" else "保存设置",
        onPositive = { onSave(draft) },
        positiveEnabled = !saving,
        negativeText = "取消",
        onNegative = onDismiss,
    ) {
        val colors = COUITheme.colorScheme
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
        Text("选择偏好后，AI调音大师会在保障好的听歌体验基础上结合偏好为你定制最佳调音效果哟！（PS：偏好标签会基于歌曲生效）",
            Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).padding(bottom = 18.dp),
            color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
        for (row in 0..2) {
            Row(Modifier.fillMaxWidth().padding(bottom = 9.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                for (column in 0..1) {
                    val option = masterDiyOptions.getOrNull(row * 2 + column)
                    val chosen = option != null && option.key in draft
                    Box(Modifier.weight(1f).heightIn(min = 110.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (chosen) colors.primary.copy(alpha = .10f) else colors.labelPrimary.copy(alpha = .06f))
                        .border(if (chosen) 1.dp else 0.dp, if (chosen) colors.primary else Color.Transparent, RoundedCornerShape(8.dp))
                        .then(if (option != null) Modifier.toggleable(value = chosen, role = Role.Checkbox) { checked ->
                            draft = if (checked) draft + option.key else draft - option.key
                        }.testTag("sound_ai_master_diy_${option.icon}") else Modifier),
                        contentAlignment = if (option == null) Alignment.Center else Alignment.TopStart) {
                        if (option == null) Text("敬请期待", color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodySecondary)
                        else Column(Modifier.padding(11.dp)) {
                            EffectsArtwork(NativeEffectsAssets.local("ai_master_detail_diy_${option.icon}${if (chosen) "_selected" else ""}.png"),
                                Modifier.size(28.dp), scale = ContentScale.Fit)
                            Text(option.title, Modifier.padding(top = 8.dp), color = colors.labelPrimary, style = MusicTheme.typography.cardTitle)
                            Text(option.subtitle, Modifier.padding(top = MusicTypographySpacing.InnerGapDefault),
                                color = colors.labelSecondaryVariant, style = MusicTheme.typography.wideHeaderMeta,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (chosen) Text("✓", Modifier.align(Alignment.BottomEnd).padding(9.dp), color = colors.primary, style = MusicTheme.typography.subsectionTitle)
                    }
                }
            }
        }
        }
    }
}

@Composable private fun MasterInformationSheet(show: Boolean, onDismiss: () -> Unit) {
    io.github.currencortex.music.ui.component.nativeui.SettingsDialog(
        show = show,
        title = "AI调音大师说明",
        onDismissRequest = onDismiss,
        positiveText = "知道了",
        onPositive = onDismiss,
    ) {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
        listOf(
            "1.功能说明" to "通过深度学习的 AI 引擎动态分析歌曲特征（如节奏、乐器、人声频率等），自动生成适配当前歌曲的专业级音效参数，无需手动调节即可获得歌曲的最佳听感",
            "2.歌曲覆盖范围" to "系统优先深度分析热度高的歌曲内容，其他内容排队生成定制参数中，等待期间将自动应用通用音效优化方案。",
            "3.DIY偏好" to "偏好标签会结合当前歌曲生效，并非所有歌曲都会应用全部偏好。展示「DIY 标签应用中」时，表示部分或全部偏好已生效。使用空间音频音质时，DIY 偏好不生效。",
            "4.版权限制" to "部分版权方限制的特殊歌曲（如付费数字专辑）禁用音效调节功能",
            "5.偏好设置" to "偏好保存在当前网易云账号的本机设置中，用于重新计算当前歌曲的音效参数。",
        ).forEach { (title, description) ->
            Text(title, color = COUITheme.colorScheme.labelPrimary, style = MusicTheme.typography.cardTitle)
            Text(
                description,
                Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth)
                    .padding(top = MusicTypographySpacing.InnerGapDefault, bottom = MusicTypographySpacing.GroupGap),
                color = COUITheme.colorScheme.labelSecondaryVariant,
                style = MusicTheme.typography.bodyCompact,
            )
        }
        }
    }
}
