// SPDX-License-Identifier: GPL-3.0-only
// ThemeView section order, PreviewChoiceGroup, palette, font and text-scale layouts ported
// from chen08209's upstream project lib/views/theme.dart @ 7fd417fb9a9a277c6a9339a8ac87f907df7c25f7.
package io.github.currencortex.music.feature.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.data.settings.*
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.theme.rememberAppearanceColors
import io.github.currencortex.music.ui.component.squircleDp
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.roundToInt
import kotlinx.coroutines.*

@Composable internal fun AppearanceSettingsPage(viewModel: SettingsViewModel, onBack: () -> Unit,
    onOpenScale: () -> Unit, onPreviewLaunch: () -> Unit, onOpenFont: () -> Unit) {
    val config by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fontLabel by produceState("默认", config.customFont) {
        value = withContext(Dispatchers.IO) {
            io.github.currencortex.music.ui.theme.appearanceFontLabel(context, config.customFont)
        }
    }
    val launchEditor = rememberLaunchEditor(viewModel)
    val light = rememberAppearanceColors(config, false)
    val dark = rememberAppearanceColors(config, true)
    val standardDark = rememberAppearanceColors(config.copy(pureBlack = false), true)
    val black = rememberAppearanceColors(config.copy(pureBlack = true), true)
    val previewRenderer = rememberCurrentMusicPreviewRenderer()
    val colors = COUITheme.colorScheme
    val glass = config.liquidGlass && Build.VERSION.SDK_INT >= 33
    SettingsUiScope {
        SettingsPage("外观", "appearance_screen", onBack, padding = PaddingValues(bottom = 32.dp)) {
            item("live_preview") { AppearanceLivePreview(config, renderer = previewRenderer) }
            item("theme_mode") {
                SettingsPreviewChoiceGroup("主题模式", MusicIcons.Sun, listOf("自动", "浅色", "深色"),
                    config.themeMode.ordinal, { index -> viewModel.edit { it.copy(themeMode = ThemeMode.entries[index]) } }, "appearance_theme") { index ->
                    AppearanceMiniThumb(if (index == 2) dark else light, config.floatingBar, glass, split = if (index == 0) dark else null, renderer = previewRenderer)
                }
            }
            item("pure_black") {
                SettingsPreviewChoiceGroup("纯黑模式", MusicIcons.PureBlack, listOf("标准", "纯黑"),
                    if (config.pureBlack) 1 else 0, { index -> viewModel.edit { it.copy(pureBlack = index == 1) } }, "appearance_black") { index ->
                    AppearanceMiniThumb(if (index == 0) standardDark else black, config.floatingBar, glass, renderer = previewRenderer)
                }
            }
            item("primary_color") { AppearancePalette(config, viewModel) }
            item("root_background") { AppearanceRootBackground(config, viewModel) }
            item("liquid_glass") {
                SettingsPreviewChoiceGroup("液态玻璃", MusicIcons.Drop, listOf("标准", "液态"),
                    if (config.liquidGlass) 1 else 0, { index -> viewModel.edit { it.copy(liquidGlass = index == 1) } },
                    "setting_liquid", enabled = { index -> index == 0 || Build.VERSION.SDK_INT >= 33 }) { index ->
                    AppearanceMiniThumb(colors, true, index == 1, selected = 1, renderer = previewRenderer)
                }
                if (Build.VERSION.SDK_INT < 33) SettingsHint("液态效果需要 Android 13 或更高版本")
            }
            item("launch_animation") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsPreviewChoiceGroup("开屏动画", MusicIcons.Play, LaunchStyle.entries.map { it.label },
                        config.launchStyle.ordinal, { index -> viewModel.edit { it.copy(launchStyle = LaunchStyle.entries[index]) } }, "setting_launch_style") { index ->
                        AppearanceLaunchThumb(LaunchStyle.entries[index], config, renderer = previewRenderer)
                    }
                    SettingsGroup(Modifier.padding(horizontal = 16.dp)) {
                        LaunchMediaPreference(config, viewModel, launchEditor)
                        SettingsPreference("预览开屏动画", "查看当前样式与用户名效果", Modifier.testTag("setting_launch_preview"),
                            enabled = config.launchStyle != LaunchStyle.NONE, onClick = onPreviewLaunch)
                    }
                }
            }
            item("player_cover") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsPreviewChoiceGroup("播放封面", MusicIcons.Image, PlayerCoverStyle.entries.map { it.label },
                        config.playerCoverStyle.ordinal, { index -> viewModel.edit {
                            it.copy(playerCoverStyle = PlayerCoverStyle.entries[index])
                        } }, "appearance_player_cover") { index -> AppearancePlayerCoverThumb(PlayerCoverStyle.entries[index]) }
                    SettingsGroup(Modifier.padding(horizontal = 16.dp)) {
                        SettingsSwitch("动态封面", config.playerDynamicCover,
                            { value -> viewModel.edit { it.copy(playerDynamicCover = value) } },
                            summary = "支持时展示动态封面视频，不可用时自动回退静态封面",
                            modifier = Modifier.testTag("setting_player_dynamic_cover"))
                        SettingsSwitch("播放界面隐藏状态栏", config.playerHideStatusBar,
                            { value -> viewModel.edit { it.copy(playerHideStatusBar = value) } },
                            summary = "进入听歌界面时隐藏顶部状态栏，退出播放页后恢复",
                            modifier = Modifier.testTag("setting_player_hide_status_bar"))
                        SettingsSwitch("封面页自动隐藏控制面板", config.playerCoverHideControls,
                            { value -> viewModel.edit { it.copy(playerCoverHideControls = value) } },
                            summary = "${MusicTextFormat.valueWithUnit(3, "秒")}无操作后自动隐藏顶栏与控制栏，点击画面或底部按钮恢复",
                            modifier = Modifier.testTag("setting_player_cover_hide_controls"))
                    }
                }
            }
            item("font_family") {
                AppearanceSection("字体", MusicIcons.Font) {
                    val source = rememberPageNavigationSource("字体", fontLabel, MusicIcons.Font)
                    SettingsPreference(fontLabel, modifier = Modifier.testTag("setting_custom_font").then(source.modifier),
                        onClick = { source.open(onOpenFont) }, leading = {
                            Text("Aa", style = MusicTheme.typography.subsectionTitle)
                        })
                }
            }
            item("text_scale") { AppearanceTextScale(config, viewModel) }
            item("interface_effects") {
                AppearanceSection("界面效果", MusicIcons.Blur) {
                    SettingsSwitch("模糊", config.blur, { value -> viewModel.edit { it.copy(blur = value) } },
                        enabled = Build.VERSION.SDK_INT >= 31, summary = when {
                            Build.VERSION.SDK_INT >= 33 -> "模糊悬浮底栏背景和转场中被盖住的页面"
                            Build.VERSION.SDK_INT >= 31 -> "模糊转场中被盖住的页面"
                            else -> "需要 Android 12 或更高版本"
                        },
                        modifier = Modifier.testTag("setting_blur"))
                    SettingsSwitch("底栏律动光效", config.navigationGlow, { value -> viewModel.edit { it.copy(navigationGlow = value) } },
                        summary = "封面色雾随音乐缓缓起伏", modifier = Modifier.testTag("setting_navigation_glow"))
                    SettingsSwitch("预测性返回手势", config.predictiveBack, { value -> viewModel.edit { it.copy(predictiveBack = value) } },
                        enabled = Build.VERSION.SDK_INT >= 34, modifier = Modifier.testTag("setting_predictive"))
                }
            }
            item("display_scale") {
                AppearanceSection("显示缩放", MusicIcons.Scale) {
                    var draft by remember(config.uiScale) { mutableFloatStateOf(config.uiScale) }
                    SettingsPreference("显示缩放", "调整界面整体缩放", onClick = onOpenScale,
                        trailing = {
                            Text(
                                "${(config.uiScale * 100).roundToInt()}%",
                                style = MusicTheme.typography.numericCounter,
                                color = colors.labelSecondaryVariant,
                            )
                        })
                    // Keep the slider outside the header's button semantics and tap target.
                    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                            Slider(draft, { draft = it }, onValueChangeFinished = { viewModel.edit { it.copy(uiScale = draft) } },
                                valueRange = AppearanceSettings.MIN_SCALE..AppearanceSettings.MAX_SCALE, showKeyPoints = true,
                                keyPoints = listOf(.8f, .9f, 1f, 1.1f, 1.2f), magnetThreshold = .01f,
                                modifier = Modifier.testTag("setting_scale").semantics { setProgress { value ->
                                    draft = value.coerceIn(AppearanceSettings.MIN_SCALE, AppearanceSettings.MAX_SCALE)
                                    viewModel.edit { it.copy(uiScale = draft) }; true
                                } })
                    }
                }
            }
            item("refresh_rate") {
                val display by rememberDisplayRefreshStatus()
                AppearanceSection("刷新率", MusicIcons.Update) {
                    SettingsPreference("应用刷新率", "持续请求所选刷新率；系统省电、温控仍可能限制，高刷会增加耗电。",
                        Modifier.testTag("setting_refresh_rate"), footer = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                RefreshRateSlider(config.refreshRate, display.supported) { option -> viewModel.edit { it.copy(refreshRate = option) } }
                                Text(
                                    text = MusicTextFormat.joinMetadata(
                                        "当前刷新率：${MusicTextFormat.valueWithUnit(display.current.roundToInt(), "Hz")}",
                                        "屏幕支持：${MusicTextFormat.valueWithUnit(display.supported.joinToString(" / "), "Hz")}",
                                    ),
                                    modifier = Modifier.testTag("refresh_rate_actual"),
                                    style = MusicTheme.typography.numericCounter,
                                    color = colors.labelSecondaryVariant,
                                )
                            }
                        })
                }
            }
        }
    }
}

@Composable private fun AppearanceSection(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsListHeader(title)
        SettingsGroup(Modifier.padding(horizontal = 16.dp), content)
    }
}

@Composable private fun AppearancePalette(config: AppearanceSettings, vm: SettingsViewModel) {
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Long?>(null) }
    var showReset by remember { mutableStateOf(false) }
    val colors = COUITheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsListHeader("主题色彩", actions = {
            SettingsFadingReset(config.monet || config.primaryColors != DefaultThemeColors || config.primaryColor != DefaultThemeColors.first() || config.colorStyle != ThemeColorStyle.VIVID,
                { showReset = true }, "重置主题色", Modifier.testTag("appearance_color_reset"))
        })
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppearanceColorSwatches(config,
                onSelect = { color -> vm.edit { it.copy(monet = color == null, primaryColor = color ?: it.primaryColor) } },
                onEdit = { color -> editing = color; showEditor = true },
                onAdd = { editing = null; showEditor = true })
            SettingsGroup {
                SettingsOptionsRow("配色风格", config.colorStyle.label, ThemeColorStyle.entries.map { style ->
                    SettingsOption("appearance_color_style_${style.name}", style.label, style == config.colorStyle,
                        onSelect = { vm.edit { it.copy(colorStyle = style) } })
                }, Modifier.testTag("appearance_color_style"))
            }
        }
    }
    if (showEditor) {
        AppearanceColorSheet(config, editing ?: config.primaryColor, onClosed = { showEditor = false },
            onConfirmed = { value ->
                vm.edit { it.copy(monet = false, primaryColor = value,
                    primaryColors = (if (editing == null) it.primaryColors + value else it.primaryColors.map { old -> if (old == editing) value else old }).distinct()) }
            }, onDeleted = if (editing == null) null else { {
                vm.edit { val palette = it.primaryColors.filterNot { color -> color == editing }.ifEmpty { DefaultThemeColors }
                    it.copy(primaryColors = palette, primaryColor = if (it.primaryColor == editing) palette.first() else it.primaryColor) }
            } })
    }
    SettingsDialog(
        show = showReset,
        title = "重置主题色？",
        onDismissRequest = { showReset = false },
        summary = "恢复默认颜色和色彩风格。",
        positiveText = "重置",
        onPositive = {
            vm.edit {
                it.copy(monet = false, primaryColor = DefaultThemeColors.first(),
                    primaryColors = DefaultThemeColors, colorStyle = ThemeColorStyle.VIVID)
            }
            showReset = false
        },
        negativeText = "取消",
        onNegative = { showReset = false },
    )
}

@Composable private fun AppearanceTextScale(config: AppearanceSettings, vm: SettingsViewModel) {
    var draft by remember(config.textScale, config.customTextScale) { mutableFloatStateOf(config.textScale) }
    val systemScale = LocalConfiguration.current.fontScale.coerceIn(.8f, 1.4f)
    val value = if (config.customTextScale) draft else systemScale
    val colors = COUITheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsListHeader("文字缩放", actions = {
            SettingsFadingReset(config.customTextScale && config.textScale != 1f, { vm.edit { it.copy(textScale = 1f) } }, "重置文字缩放",
                Modifier.testTag("appearance_text_scale_reset"))
        })
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSegmentedControl(listOf("跟随系统", "自定义"), if (config.customTextScale) 1 else 0,
                { index -> vm.edit { it.copy(customTextScale = index == 1) } }, tag = "appearance_text_scale_mode")
            SettingsGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().animateContentSize(tween(200, easing = CubicBezierEasing(.215f, .61f, .355f, 1f))), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, value)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                Text("Aa", style = COUITheme.textStyles.headlineM, color = colors.labelPrimary)
                                Text(
                                    text = "应用内的文字将以这个大小显示",
                                    modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                                    style = MusicTheme.typography.bodyPrimary,
                                    color = colors.labelSecondaryVariant,
                                )
                            }
                        }
                        Text(
                            text = "${(value * 100).roundToInt()}%",
                            modifier = Modifier.clip(CircleShape).background(colors.cardPressed).padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MusicTheme.typography.numericRank,
                            color = colors.labelSecondaryVariant,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("A", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                        Slider(value, { draft = it }, enabled = config.customTextScale, valueRange = .8f..1.4f, steps = 11, showKeyPoints = true,
                            keyPoints = (0..12).map { .8f + it * .05f }, magnetThreshold = .015f,
                            onValueChangeFinished = { vm.edit { it.copy(textScale = draft) } },
                            modifier = Modifier.weight(1f).testTag("appearance_text_scale_slider").semantics { setProgress { target ->
                                if (config.customTextScale) { draft = target.coerceIn(.8f, 1.4f); vm.edit { it.copy(textScale = draft) }; true } else false
                            } })
                        Text("A", style = MusicTheme.typography.pageTitle, color = colors.labelSecondaryVariant)
                    }
                }
            }
        }
    }
}

@Composable private fun AppearanceRootBackground(config: AppearanceSettings, vm: SettingsViewModel) {
    val colors = COUITheme.colorScheme
    val dark = io.github.currencortex.music.ui.theme.isInDarkTheme()
    val scope = rememberCoroutineScope()
    var blur by remember { mutableFloatStateOf(config.rootBackgroundBlur) }
    LaunchedEffect(config.rootBackgroundBlur) { blur = config.rootBackgroundBlur }
    val file = remember(config.rootBackground) { vm.rootBackgroundFile(config.rootBackground) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        errorMessage = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                errorMessage = if (failure is IllegalArgumentException || failure is IllegalStateException) {
                    failure.message ?: "背景图片保存失败，请重试"
                } else {
                    "无法读取背景图片，请重新选择"
                }
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) runAction { vm.importRootBackground(uri) }
    }

    fun persistBlur(value: Float) {
        val clamped = if (value.isFinite()) value.coerceIn(0f, 100f) else 35f
        scope.launch { vm.edit { it.copy(rootBackgroundBlur = clamped) } }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsListHeader("一级页面背景", actions = {
            SettingsFadingReset(
                visible = config.rootBackground.isNotBlank() && !busy,
                onClick = { runAction { vm.clearRootBackground() } },
                description = "恢复默认背景",
                modifier = Modifier.testTag("appearance_root_background_reset"),
            )
        })
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsGroup {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(148.dp)
                            .clip(squircleDp(18.dp))
                            .background(colors.background)
                            .testTag("root_background_preview"),
                    ) {
                        if (file != null) {
                            RootPageBackground(
                                file = file,
                                blurPercent = blur,
                                dark = dark,
                                surfaceColor = colors.background,
                                modifier = Modifier.matchParentSize(),
                            )
                        }
                        Column(
                            modifier = Modifier.matchParentSize().padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "首页 · 发现 · 我的 · 设置",
                                    style = MusicTheme.typography.actionLink,
                                    color = colors.labelPrimary,
                                )
                                Text(
                                    text = if (file != null) "模糊 ${blur.roundToInt()}%" else "默认背景",
                                    style = MusicTheme.typography.numericCounter,
                                    color = colors.labelSecondaryVariant,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(34.dp)
                                        .clip(squircleDp(12.dp))
                                        .background(colors.cardBackground)
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text("页面卡片效果预览", style = MusicTheme.typography.trackSubtitle, color = colors.labelPrimary)
                                }
                                Box(
                                    Modifier
                                        .fillMaxWidth(.65f)
                                        .height(22.dp)
                                        .clip(squircleDp(10.dp))
                                        .background(colors.cardBackground),
                                )
                            }
                        }
                    }

                    Text(
                        text = when {
                            busy -> "正在保存背景图片…"
                            errorMessage != null -> errorMessage.orEmpty()
                            file != null -> "已应用于首页、发现、我的、设置（图片仅保存在本机）"
                            config.rootBackground.isNotBlank() -> "背景图片不可用，请重新选择"
                            else -> "为首页、发现、我的、设置统一设置背景图，并自由调节模糊度"
                        },
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                        style = MusicTheme.typography.bodyCompact,
                        color = if (errorMessage != null) colors.error else colors.labelSecondaryVariant,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            material = io.github.suqi8.coui.kmp.basic.ButtonMaterial.None,
                            modifier = Modifier.weight(1f).testTag("root_background_choose"),
                        ) {
                            Text(if (file == null) "选择背景图" else "更换背景图", style = COUITheme.textStyles.buttonM)
                        }
                        Button(
                            onClick = { runAction { vm.clearRootBackground() } },
                            enabled = config.rootBackground.isNotBlank() && !busy,
                            colors = ButtonDefaults.buttonColors(),
                            material = io.github.suqi8.coui.kmp.basic.ButtonMaterial.None,
                            modifier = Modifier.weight(1f).testTag("root_background_clear"),
                        ) {
                            Text("恢复默认", style = COUITheme.textStyles.buttonM)
                        }
                    }

                    val canAdjustBlur = !busy && file != null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("背景模糊度", style = MusicTheme.typography.preferenceTitle, color = colors.labelPrimary)
                        Text(
                            text = "${blur.roundToInt()}%",
                            style = MusicTheme.typography.numericCounter,
                            color = colors.labelSecondaryVariant,
                        )
                    }
                    Slider(
                        value = blur,
                        onValueChange = { blur = it },
                        onValueChangeFinished = { persistBlur(blur) },
                        valueRange = 0f..100f,
                        enabled = canAdjustBlur,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("root_background_blur")
                            .semantics {
                                if (!canAdjustBlur) disabled()
                                setProgress { target ->
                                    if (!canAdjustBlur || !target.isFinite()) {
                                        false
                                    } else {
                                        val clamped = target.coerceIn(0f, 100f)
                                        blur = clamped
                                        persistBlur(clamped)
                                        true
                                    }
                                }
                            },
                    )
                }
            }
        }
    }
}
