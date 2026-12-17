package io.github.currencortex.music.feature.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.R
import io.github.currencortex.music.feature.update.UpdatePageOrigin
import io.github.currencortex.music.ui.component.DecoratedAvatar
import io.github.currencortex.music.ui.component.LocalPageContainerSource
import io.github.currencortex.music.ui.component.LocalRootTabSwipe
import io.github.currencortex.music.ui.component.PageContainerOrigin
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.component.rootMotionItems
import io.github.currencortex.music.ui.component.springChainSettingsItems
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.blur.Backdrop
import io.github.suqi8.coui.kmp.blur.TopAppBarGlow
import io.github.suqi8.coui.kmp.blur.TopAppBarGlowDefaults
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.effect.rememberSpringChainState
import io.github.suqi8.coui.kmp.effect.springChain
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.overScrollVertical
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val SettingsHeaderTitleHeight = TopAppBarDefaults.ExpandedHeight
internal val SettingsHeaderContentTopGap = 12.dp
private const val SETTINGS_TITLE_SPACER_KEY = "settings_title_spacer"
private const val SETTINGS_TITLE_FADE_END_FRACTION = 0.50f
private const val SETTINGS_TITLE_END_SCALE = 0.70f

internal data class SettingsHeaderMotion(
    val scrollCollapseFraction: Float,
    val effectiveCollapseFraction: Float,
    val effectiveCollapsePx: Float,
    val visibleTitleHeightPx: Int,
    val titleAlpha: Float,
    val titleScale: Float,
    val glowScrollOffsetPx: Float,
)

internal fun computeSettingsScrollCollapsePx(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    titleHeightPx: Float,
): Float {
    if (titleHeightPx <= 0f) return 0f
    return if (firstVisibleItemIndex == 0) {
        firstVisibleItemScrollOffset.toFloat().coerceIn(0f, titleHeightPx)
    } else {
        titleHeightPx
    }
}

internal fun computeSettingsMainGlowOffsetPx(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    titleHeightPx: Float,
    contentTopGapPx: Float,
    glowThresholdPx: Float,
): Float {
    if (glowThresholdPx <= 0f) return 0f
    val raw = when {
        firstVisibleItemIndex == 0 -> (firstVisibleItemScrollOffset - titleHeightPx).coerceAtLeast(0f)
        firstVisibleItemIndex == 1 -> contentTopGapPx + firstVisibleItemScrollOffset.coerceAtLeast(0)
        else -> glowThresholdPx
    }
    return raw.coerceIn(0f, glowThresholdPx)
}

internal fun computeSettingsResultsGlowOffsetPx(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    glowThresholdPx: Float,
): Float {
    if (glowThresholdPx <= 0f) return 0f
    val raw = if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else glowThresholdPx
    return raw.coerceIn(0f, glowThresholdPx)
}

internal fun computeSettingsHeaderMotion(
    scrollCollapsePx: Float,
    titleHeightPx: Float,
    searchProgress: Float,
    searchContentAlpha: Float,
    mainGlowOffsetPx: Float,
    resultsGlowOffsetPx: Float,
    glowThresholdPx: Float,
): SettingsHeaderMotion {
    val safeTitlePx = titleHeightPx.coerceAtLeast(0f)
    val clampedSearchProgress = searchProgress.coerceIn(0f, 1f)
    val scrollFraction = if (safeTitlePx > 0f) (scrollCollapsePx / safeTitlePx).coerceIn(0f, 1f) else 0f
    val effectiveFraction = maxOf(scrollFraction, clampedSearchProgress)
    val effectiveCollapsePx = effectiveFraction * safeTitlePx
    val visibleTitleHeightPx = (safeTitlePx - effectiveCollapsePx).roundToInt().coerceAtLeast(0)
    val titleFade = (effectiveFraction / SETTINGS_TITLE_FADE_END_FRACTION).coerceIn(0f, 1f)
    val titleAlpha = ((1f - titleFade) * searchContentAlpha.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    val titleScale = 1f - (1f - SETTINGS_TITLE_END_SCALE) * titleFade
    val blendedGlow = mainGlowOffsetPx + (resultsGlowOffsetPx - mainGlowOffsetPx) * clampedSearchProgress
    val glowOffsetPx = if (glowThresholdPx > 0f) blendedGlow.coerceIn(0f, glowThresholdPx) else 0f
    return SettingsHeaderMotion(
        scrollCollapseFraction = scrollFraction,
        effectiveCollapseFraction = effectiveFraction,
        effectiveCollapsePx = effectiveCollapsePx,
        visibleTitleHeightPx = visibleTitleHeightPx,
        titleAlpha = titleAlpha,
        titleScale = titleScale,
        glowScrollOffsetPx = glowOffsetPx,
    )
}

internal fun computeSettingsHeaderSnapTargetPx(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    collapseLimitPx: Int,
    canScrollForward: Boolean,
    remainingForwardScrollPx: Int?,
): Int? {
    if (firstVisibleItemIndex != 0 || collapseLimitPx <= 0) return null
    if (firstVisibleItemScrollOffset <= 0 || firstVisibleItemScrollOffset >= collapseLimitPx) return null
    val wantCollapse = firstVisibleItemScrollOffset >= collapseLimitPx / 2
    if (!wantCollapse) return 0
    val neededPx = collapseLimitPx - firstVisibleItemScrollOffset
    val canReachCollapse = canScrollForward && (remainingForwardScrollPx == null || remainingForwardScrollPx >= neededPx)
    return if (canReachCollapse) collapseLimitPx else 0
}

private fun LazyListState.remainingForwardScrollPx(): Int? {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return 0
    val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return null
    if (lastVisible.index < info.totalItemsCount - 1) return null
    return (lastVisible.offset + lastVisible.size + info.afterContentPadding - info.viewportEndOffset)
        .coerceAtLeast(0)
}

private data class SettingsDestination(
    val key: String,
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val tint: Color? = null,
    val onClick: () -> Unit,
)

@Composable
fun SettingsScreen(
    onAppearance: () -> Unit,
    onNetwork: () -> Unit,
    onLogs: () -> Unit,
    onAbout: () -> Unit,
    onUpdates: (UpdatePageOrigin?) -> Unit,
    onDesktopLyrics: () -> Unit = {},
    onAudioOutput: () -> Unit = {},
    onPlayback: () -> Unit = {},
    onEffects: () -> Unit = {},
    updateTransfer: io.github.currencortex.music.core.update.UpdateTransferState =
        io.github.currencortex.music.core.update.UpdateTransferState(),
    onNavigateFrom: ((PageContainerOrigin, () -> Unit) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onSupport: () -> Unit = {},
    onFeedback: () -> Unit = {},
    accountName: String? = null,
    accountAvatarUrl: String? = null,
    onAccount: () -> Unit = {},
    developerMode: Boolean = false,
    onDeveloperOptions: () -> Unit = {},
    onCommentBlocks: () -> Unit = {},
    selectedKey: String? = null,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val searchState = rememberTopAppBarSearchState(active = searching)
    val settingsListState = rememberLazyListState()
    val resultsListState = rememberLazyListState()
    val springChainState = rememberSpringChainState(settingsListState)
    val density = LocalDensity.current
    val titleHeight = SettingsHeaderTitleHeight
    val contentTopGap = SettingsHeaderContentTopGap
    val titleHeightPx = with(density) { titleHeight.toPx() }
    val contentTopGapPx = with(density) { contentTopGap.toPx() }
    val glowThresholdPx = with(density) { TopAppBarGlowDefaults.AlphaScrollThreshold.toPx() }
    val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var searchBarHeightPx by remember { mutableIntStateOf(0) }
    val searchBarHeight = if (searchBarHeightPx > 0) {
        with(density) { searchBarHeightPx.toDp() }
    } else {
        TopAppBarDefaults.SearchSlotHeight
    }
    val collapsedHeaderHeight = statusBarInset + searchBarHeight

    // Drive header collapse, title dissolve and glow directly from the list scroll position
    // and COUI's search transition progress. Avoiding a competing NestedScrollConnection keeps
    // COUI's springChain overscroll from deadlocking downward expansion when collapsed.
    val headerMotionState = remember(
        settingsListState,
        resultsListState,
        searchState,
        titleHeightPx,
        contentTopGapPx,
        glowThresholdPx,
    ) {
        derivedStateOf {
            val scrollCollapsePx = computeSettingsScrollCollapsePx(
                firstVisibleItemIndex = settingsListState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = settingsListState.firstVisibleItemScrollOffset,
                titleHeightPx = titleHeightPx,
            )
            val mainGlow = computeSettingsMainGlowOffsetPx(
                firstVisibleItemIndex = settingsListState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = settingsListState.firstVisibleItemScrollOffset,
                titleHeightPx = titleHeightPx,
                contentTopGapPx = contentTopGapPx,
                glowThresholdPx = glowThresholdPx,
            )
            val resultsGlow = computeSettingsResultsGlowOffsetPx(
                firstVisibleItemIndex = resultsListState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = resultsListState.firstVisibleItemScrollOffset,
                glowThresholdPx = glowThresholdPx,
            )
            computeSettingsHeaderMotion(
                scrollCollapsePx = scrollCollapsePx,
                titleHeightPx = titleHeightPx,
                searchProgress = searchState.progress,
                searchContentAlpha = searchState.contentAlpha,
                mainGlowOffsetPx = mainGlow,
                resultsGlowOffsetPx = resultsGlow,
                glowThresholdPx = glowThresholdPx,
            )
        }
    }

    // Snap cleanly to either expanded or pinned-search state when a drag stops mid-collapse.
    val collapseLimitPx = titleHeightPx.roundToInt()
    LaunchedEffect(settingsListState, collapseLimitPx) {
        var isSnapping = false
        var settledOffset = -1
        var settleJob: Job? = null
        snapshotFlow { settingsListState.isScrollInProgress to searching }
            .distinctUntilChanged()
            .collect { (scrolling, isSearching) ->
                if (isSearching) {
                    settleJob?.cancel()
                    return@collect
                }
                if (scrolling) {
                    if (!isSnapping) settledOffset = -1
                    return@collect
                }
                if (isSnapping) return@collect
                val offset = settingsListState.firstVisibleItemScrollOffset
                if (offset == settledOffset) return@collect
                val target = computeSettingsHeaderSnapTargetPx(
                    firstVisibleItemIndex = settingsListState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = offset,
                    collapseLimitPx = collapseLimitPx,
                    canScrollForward = settingsListState.canScrollForward,
                    remainingForwardScrollPx = settingsListState.remainingForwardScrollPx(),
                ) ?: return@collect
                settleJob?.cancel()
                settleJob = launch {
                    isSnapping = true
                    try {
                        settingsListState.animateScrollBy(
                            value = (target - offset).toFloat(),
                            animationSpec = TopAppBarDefaults.SnapAnimationSpec,
                        )
                        settledOffset = settingsListState.firstVisibleItemScrollOffset
                    } finally {
                        isSnapping = false
                    }
                }
            }
    }

    LaunchedEffect(searching) {
        if (!searching) {
            resultsListState.scrollToItem(0)
        }
    }

    val colors = COUITheme.colorScheme
    val backgroundColor = colors.background
    val rootBackgroundActive = onBack == null && io.github.currencortex.music.ui.component.LocalRootBackgroundActive.current
    val isDark = COUITheme.isDark
    val backdrop = if (!rootBackgroundActive && Build.VERSION.SDK_INT >= 33 && LocalView.current.isHardwareAccelerated && isRuntimeShaderSupported()) {
        rememberLayerBackdrop {
            drawRect(backgroundColor)
            drawContent()
        }
    } else null
    val updateProgress = updateTransfer.download
    val updateTitle = when (updateProgress) {
        is io.github.currencortex.music.core.update.UpdateDownloadState.Downloading ->
            "更新下载中 · ${(updateProgress.received.toDouble() / updateProgress.total.coerceAtLeast(1) * 100).toInt()}%"
        is io.github.currencortex.music.core.update.UpdateDownloadState.Ready -> "更新已下载"
        is io.github.currencortex.music.core.update.UpdateDownloadState.Failed -> "更新下载失败"
        else -> "检查更新"
    }
    val updateSummary = if (updateProgress is io.github.currencortex.music.core.update.UpdateDownloadState.Idle)
        "查看版本和更新说明" else "查看下载进度、切换来源或安装"
    val displayAccountName = accountName?.takeIf { it.isNotBlank() } ?: "登录账号"
    val destinations = listOf(
        SettingsDestination("account", displayAccountName, stringResource(R.string.music_account_settings), COUIIcons.Contacts,
            colors.blue, onAccount),
        SettingsDestination("comment_blocks", "评论黑名单", "管理已拉黑的帖子评论用户", COUIIcons.Contacts,
            colors.blue, onCommentBlocks),
        SettingsDestination("updates", updateTitle, updateSummary, COUIIcons.Update,
            colors.blue) { onUpdates(null) },
        SettingsDestination("appearance", "外观", "主题、颜色、背景与界面效果", COUIIcons.Theme,
            colors.orange, onAppearance),
        SettingsDestination("desktop_lyrics", "桌面悬浮歌词", "实时预览、字幕样式与窗口控制",
            COUIIcons.ScreenMirroring, colors.azure, onDesktopLyrics),
        SettingsDestination("playback", "播放", "音质、通知栏播放器与收藏、音量均衡、响度平衡、下载文件、歌曲衔接、预加载与播放行为", COUIIcons.Play,
            colors.green, onPlayback),
        SettingsDestination("network", "音源与网络", "音乐音源、歌词来源与服务器", COUIIcons.CloudFill,
            colors.blue, onNetwork),
        SettingsDestination("effects", "音效", "智能调音、音效与均衡器", COUIIcons.Tune,
            colors.mint, onEffects),
        SettingsDestination("audio_output", "音频输出", "输出采样率、设备与能力信息", COUIIcons.VolumeUp,
            colors.violet, onAudioOutput),
        SettingsDestination("app_links", "默认打开链接", "在系统中允许打开网易云和 CurrentMusic 网站链接",
            COUIIcons.Link, colors.blue) { io.github.currencortex.music.ui.util.openAppLinkSettings(context) },
        SettingsDestination("logs", "导出日志", "保存或分享脱敏诊断文件", COUIIcons.File,
            colors.azure, onLogs),
        SettingsDestination("feedback", "意见反馈", "报告问题或提出改进建议", COUIIcons.Messages,
            colors.blue, onFeedback),
        SettingsDestination("support", "支持开发者", "自愿赞助项目开发与维护", COUIIcons.Favorites,
            colors.red, onSupport),
        SettingsDestination("about", "关于", "版本、开源许可与隐私", COUIIcons.Info,
            colors.labelSecondaryVariant, onAbout),
    )

    CompositionLocalProvider(LocalPageContainerSource provides (onNavigateFrom ?: LocalPageContainerSource.current)) {
        SettingsUiScope {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                containerColor = if (rootBackgroundActive) Color.Transparent else backgroundColor,
            ) { _ ->
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
                        if (searchState.isContentVisible) {
                            LazyColumn(
                                state = settingsListState,
                                modifier = Modifier.fillMaxSize()
                                    .testTag("settings_screen")
                                    .topAppBarSearchContent(searchState)
                                    .overScrollVertical()
                                    .springChain(springChainState),
                                contentPadding = musicScrollPadding(
                                    PaddingValues(16.dp, collapsedHeaderHeight, 16.dp, 20.dp)
                                ),
                            ) {
                                springChainSettingsItems(springChainState) {
                                    rootMotionItems(skipKeys = setOf(SETTINGS_TITLE_SPACER_KEY)) {
                                        item(key = SETTINGS_TITLE_SPACER_KEY) {
                                            Spacer(Modifier.fillMaxWidth().height(titleHeight + contentTopGap))
                                        }
                                        item {
                                            UpdateSettingsCard(
                                                updateTitle = updateTitle,
                                                updateSummary = updateSummary,
                                                onUpdates = onUpdates,
                                            )
                                        }
                                        item {
                                            SettingsAccountCard(
                                                name = displayAccountName,
                                                avatarUrl = accountAvatarUrl,
                                                selected = selectedKey == "account",
                                                onAccount = onAccount,
                                            )
                                        }
                                        item {
                                            SettingsCategoryCard(null) {
                                                item {
                                                    ArrowPreference(
                                                        title = "外观",
                                                        startAction = { SettingIcon(COUIIcons.Theme, colors.orange) },
                                                        onClick = onAppearance,
                                                        modifier = Modifier.testTag("open_appearance").settingsSelectedHighlight(selectedKey == "appearance", colors.primary),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "桌面悬浮歌词",
                                                        startAction = { SettingIcon(COUIIcons.ScreenMirroring, colors.azure) },
                                                        onClick = onDesktopLyrics,
                                                        modifier = Modifier.testTag("open_desktop_lyrics").settingsSelectedHighlight(selectedKey == "desktop_lyrics", colors.primary),
                                                    )
                                                }
                                            }
                                        }
                                        item {
                                            SettingsCategoryCard(null) {
                                                item {
                                                    ArrowPreference(
                                                        title = "播放",
                                                        startAction = { SettingIcon(COUIIcons.Play, colors.green) },
                                                        onClick = onPlayback,
                                                        modifier = Modifier.testTag("open_playback").settingsSelectedHighlight(selectedKey == "playback", colors.primary),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "音源与网络",
                                                        startAction = { SettingIcon(COUIIcons.CloudFill, colors.blue) },
                                                        onClick = onNetwork,
                                                        modifier = Modifier.testTag("open_network").settingsSelectedHighlight(selectedKey == "network", colors.primary),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "音效",
                                                        startAction = { SettingIcon(COUIIcons.Tune, colors.mint) },
                                                        onClick = onEffects,
                                                        modifier = Modifier.testTag("open_equalizer").settingsSelectedHighlight(selectedKey == "effects", colors.primary),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "音频输出",
                                                        startAction = { SettingIcon(COUIIcons.VolumeUp, colors.violet) },
                                                        onClick = onAudioOutput,
                                                        modifier = Modifier.testTag("open_audio_output").settingsSelectedHighlight(selectedKey == "audio_output", colors.primary),
                                                    )
                                                }
                                            }
                                        }
                                        item {
                                            SettingsCategoryCard(null) {
                                                item {
                                                    ArrowPreference(
                                                        title = "评论黑名单",
                                                        startAction = { SettingIcon(COUIIcons.Contacts, colors.blue) },
                                                        onClick = onCommentBlocks,
                                                        modifier = Modifier.testTag("open_comment_blocks").settingsSelectedHighlight(selectedKey == "comment_blocks", colors.primary),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "默认打开链接",
                                                        startAction = { SettingIcon(COUIIcons.Link, colors.blue) },
                                                        onClick = {
                                                            io.github.currencortex.music.ui.util.openAppLinkSettings(context)
                                                        },
                                                        modifier = Modifier.testTag("open_app_links"),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "导出日志",
                                                        startAction = { SettingIcon(COUIIcons.File, colors.azure) },
                                                        onClick = onLogs,
                                                        modifier = Modifier.testTag("open_logs"),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "意见反馈",
                                                        startAction = { SettingIcon(COUIIcons.Messages, colors.blue) },
                                                        onClick = onFeedback,
                                                        modifier = Modifier.testTag("open_feedback").settingsSelectedHighlight(selectedKey == "feedback", colors.primary),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "支持开发者",
                                                        startAction = { SettingIcon(COUIIcons.Favorites, colors.red) },
                                                        onClick = onSupport,
                                                        modifier = Modifier.testTag("open_support").settingsSelectedHighlight(selectedKey == "support", colors.primary),
                                                    )
                                                }
                                                item {
                                                    ArrowPreference(
                                                        title = "关于",
                                                        startAction = { SettingIcon(COUIIcons.Info, colors.labelSecondaryVariant) },
                                                        onClick = onAbout,
                                                        modifier = Modifier.testTag("open_about").settingsSelectedHighlight(selectedKey == "about", colors.primary),
                                                    )
                                                }
                                            }
                                        }
                                        if (developerMode) item {
                                            SettingsCategoryCard(null) {
                                                item {
                                                    ArrowPreference(
                                                        title = "开发者选项",
                                                        startAction = { SettingIcon(COUIIcons.Tune, colors.labelSecondaryVariant) },
                                                        onClick = onDeveloperOptions,
                                                        modifier = Modifier.testTag("open_developer_options").settingsSelectedHighlight(selectedKey == "developer_options", colors.primary),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (searchState.isResultsVisible) {
                            SettingsSearchResults(
                                query = query,
                                searchState = searchState,
                                listState = resultsListState,
                                topPadding = collapsedHeaderHeight + contentTopGap,
                                destinations = destinations,
                                onBeforeNavigate = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    searching = false
                                    query = ""
                                },
                            )
                        }
                    }

                    SettingsHomeHeader(
                        title = "设置",
                        statusBarInset = statusBarInset,
                        titleHeight = titleHeight,
                        motionState = headerMotionState,
                        glowThresholdPx = glowThresholdPx,
                        listState = settingsListState,
                        backdrop = backdrop,
                        isDark = isDark,
                        baseColor = backgroundColor,
                        rootBackgroundActive = rootBackgroundActive,
                        query = query,
                        onQueryChange = { query = it },
                        searching = searching,
                        onExpandedChange = { expanded ->
                            searching = expanded
                            if (!expanded) {
                                query = ""
                                focusManager.clearFocus()
                                keyboardController?.hide()
                            }
                        },
                        onSearchSubmit = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        },
                        onSearchBarHeightChanged = { heightPx ->
                            if (heightPx > 0 && heightPx != searchBarHeightPx) {
                                searchBarHeightPx = heightPx
                            }
                        },
                        onBack = onBack,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsHomeHeader(
    title: String,
    statusBarInset: Dp,
    titleHeight: Dp,
    motionState: State<SettingsHeaderMotion>,
    glowThresholdPx: Float,
    listState: LazyListState,
    backdrop: Backdrop?,
    isDark: Boolean,
    baseColor: Color,
    rootBackgroundActive: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    searching: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSearchSubmit: () -> Unit,
    onSearchBarHeightChanged: (Int) -> Unit,
    onBack: (() -> Unit)?,
) {
    val layoutDirection = LocalLayoutDirection.current
    val reverseScrollDirection = ScrollableDefaults.reverseDirection(
        layoutDirection = layoutDirection,
        orientation = Orientation.Vertical,
        reverseScrolling = false,
    )

    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_root_toolbar")
            .scrollable(
                state = listState,
                orientation = Orientation.Vertical,
                reverseDirection = reverseScrollDirection,
                enabled = !searching,
            )
            .pointerInput(Unit) {
                // Establish the visible header strip as the hit region so taps on empty space
                // around the search capsule never fall through to cards scrolled behind it.
                // Child controls (search bar, back icon) and vertical scroll still handle Main.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                }
            },
        content = {
            SettingsHeaderBackdrop(
                motionState = motionState,
                glowThresholdPx = glowThresholdPx,
                backdrop = backdrop,
                isDark = isDark,
                baseColor = baseColor,
                rootBackgroundActive = rootBackgroundActive,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .then(if (onBack == null && !searching) LocalRootTabSwipe.current else Modifier),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .layout { measurable, constraints ->
                            val fixedHeight = titleHeight.roundToPx()
                            val placeable = measurable.measure(
                                constraints.copy(minHeight = fixedHeight, maxHeight = fixedHeight)
                            )
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(0, 0)
                            }
                        }
                        .graphicsLayer {
                            val motion = motionState.value
                            translationY = -motion.effectiveCollapsePx
                            alpha = motion.titleAlpha
                        },
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 16.dp, bottom = 14.dp)
                                .testTag("navigate_back"),
                        ) {
                            Icon(COUIIcons.Back, contentDescription = "返回")
                        }
                    }
                    Text(
                        text = title,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = if (onBack != null) 72.dp else 24.dp, bottom = 10.dp)
                            .graphicsLayer {
                                val scale = motionState.value.titleScale
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = TransformOrigin(0f, 0f)
                            },
                        fontSize = 40.sp,
                        lineHeight = 52.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            TopAppBarSearchBar(
                query = query,
                onQueryChange = onQueryChange,
                expanded = searching,
                onExpandedChange = onExpandedChange,
                cancelText = "取消",
                onSearch = { onSearchSubmit() },
                label = "搜索设置项",
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size -> onSearchBarHeightChanged(size.height) }
                    .testTag("settings_search"),
            )
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val statusBarPx = statusBarInset.roundToPx()
        val glowExtraPx = TopAppBarGlowDefaults.ExtraHeight.roundToPx()
        val visibleTitleHeightPx = motionState.value.visibleTitleHeightPx

        val searchBarPlaceable = measurables[2].measure(
            Constraints(
                minWidth = width,
                maxWidth = width,
                minHeight = 0,
                maxHeight = Constraints.Infinity,
            )
        )
        val visibleHeaderHeightPx = statusBarPx + visibleTitleHeightPx + searchBarPlaceable.height
        val glowPlaceable = measurables[0].measure(
            Constraints.fixed(width, visibleHeaderHeightPx + glowExtraPx)
        )
        val titlePlaceable = measurables[1].measure(
            Constraints.fixed(width, visibleTitleHeightPx)
        )

        // Report only visibleHeaderHeightPx so the 24dp glow overhang stays pointer-transparent.
        layout(width, visibleHeaderHeightPx) {
            glowPlaceable.placeRelative(0, 0)
            if (visibleTitleHeightPx > 0) {
                titlePlaceable.placeRelative(0, statusBarPx)
            }
            searchBarPlaceable.placeRelative(0, statusBarPx + visibleTitleHeightPx)
        }
    }
}

@Composable
private fun SettingsHeaderBackdrop(
    motionState: State<SettingsHeaderMotion>,
    glowThresholdPx: Float,
    backdrop: Backdrop?,
    isDark: Boolean,
    baseColor: Color,
    rootBackgroundActive: Boolean,
) {
    Box(Modifier.fillMaxSize()) {
        if (rootBackgroundActive) {
            val scrimProgress by remember(motionState, glowThresholdPx) {
                derivedStateOf {
                    val motion = motionState.value
                    val glowFraction = if (glowThresholdPx > 0f) {
                        (motion.glowScrollOffsetPx / glowThresholdPx).coerceIn(0f, 1f)
                    } else 0f
                    maxOf(motion.effectiveCollapseFraction, glowFraction)
                }
            }
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                baseColor.copy(alpha = 0.22f + 0.56f * scrimProgress),
                                baseColor.copy(alpha = 0.08f + 0.36f * scrimProgress),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        } else if (backdrop != null) {
            val glowScrollOffsetPx by remember(motionState) {
                derivedStateOf { motionState.value.glowScrollOffsetPx }
            }
            TopAppBarGlow(
                backdrop = backdrop,
                scrollOffsetPx = glowScrollOffsetPx,
                isDark = isDark,
                baseColor = baseColor,
                enabled = true,
            )
        } else {
            Box(
                Modifier
                    .matchParentSize()
                    .padding(bottom = TopAppBarGlowDefaults.ExtraHeight)
                    .background(baseColor),
            )
        }
    }
}

@Composable
private fun UpdateSettingsCard(
    updateTitle: String,
    updateSummary: String,
    onUpdates: (UpdatePageOrigin?) -> Unit,
) {
    var origin by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val sourceLayer = rememberGraphicsLayer()
    val color = COUITheme.colorScheme.cardBackground
    SettingsCard(
        Modifier.fillMaxWidth()
            .padding(bottom = 16.dp)
            .onGloballyPositioned { origin = it }
            .drawWithContent {
                sourceLayer.record { this@drawWithContent.drawContent() }
                drawLayer(sourceLayer)
            }
    ) {
        item {
            ArrowPreference(
                title = updateTitle,
                startAction = { SettingIcon(COUIIcons.Update, COUITheme.colorScheme.blue) },
                onClick = {
                    onUpdates(
                        origin?.takeIf { it.isAttached }?.let {
                            UpdatePageOrigin(it, color, updateTitle, updateSummary, sourceLayer = sourceLayer)
                        }
                    )
                },
                modifier = Modifier.testTag("open_updates"),
            )
        }
    }
}

private fun Modifier.settingsSelectedHighlight(selected: Boolean, tint: Color): Modifier =
    if (selected) background(tint.copy(alpha = 0.12f)) else this

@Composable
private fun SettingsAccountCard(
    name: String,
    avatarUrl: String?,
    selected: Boolean = false,
    onAccount: () -> Unit,
) {
    SettingsCard(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        item {
            ArrowPreference(
                title = name,
                summary = stringResource(R.string.music_account_settings),
                startAction = {
                    DecoratedAvatar(
                        avatarUrl = avatarUrl,
                        decorationUrl = null,
                        size = 48.dp,
                        reserveOverlay = false,
                    )
                },
                onClick = onAccount,
                modifier = Modifier.testTag("open_account").settingsSelectedHighlight(selected, COUITheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun SettingsSearchResults(
    query: String,
    searchState: TopAppBarSearchState,
    listState: LazyListState,
    topPadding: Dp,
    destinations: List<SettingsDestination>,
    onBeforeNavigate: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                }
            }
    }
    val normalized = query.trim()
    val results = if (normalized.isBlank()) destinations else destinations.filter {
        it.title.contains(normalized, ignoreCase = true) || it.summary.contains(normalized, ignoreCase = true)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize()
            .testTag("settings_search_results")
            .topAppBarSearchResults(searchState)
            .overScrollVertical(),
        contentPadding = musicScrollPadding(
            PaddingValues(16.dp, topPadding, 16.dp, 20.dp)
        ),
    ) {
        if (results.isEmpty()) {
            item {
                PreferenceCategory(title = "搜索结果")
                Card(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    insideMargin = PaddingValues(24.dp),
                ) {
                    Text(
                        text = "未找到“$normalized”相关的设置",
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                }
            }
        } else {
            item {
                SettingsCategoryCard(if (normalized.isBlank()) "全部设置" else "搜索结果") {
                    results.forEach { destination ->
                        item(key = destination.key) {
                            ArrowPreference(
                                title = destination.title,
                                startAction = { SettingIcon(destination.icon, destination.tint) },
                                onClick = {
                                    onBeforeNavigate()
                                    destination.onClick()
                                },
                                modifier = Modifier.testTag("settings_search_${destination.key}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryCard(
    title: String?,
    content: CardListGroupScope.() -> Unit,
) {
    Column {
        if (title != null) PreferenceCategory(title = title)
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            CardListGroup(content = content)
        }
    }
}

@Composable
private fun SettingsCard(
    modifier: Modifier = Modifier,
    content: CardListGroupScope.() -> Unit,
) {
    Card(modifier = modifier) {
        CardListGroup(content = content)
    }
}
