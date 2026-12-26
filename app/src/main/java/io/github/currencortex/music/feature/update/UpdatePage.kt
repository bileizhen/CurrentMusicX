package io.github.currencortex.music.feature.update

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.theme.NestedMusicTheme
import io.github.currencortex.music.BuildConfig
import io.github.currencortex.music.core.config.AppMetadata
import io.github.currencortex.music.core.update.*
import io.github.currencortex.music.data.update.UpdateSettings
import io.github.currencortex.music.ui.component.ArtworkGlowPalette
import io.github.currencortex.music.ui.component.LocalHeroTextMotion
import io.github.currencortex.music.ui.component.heroTextMotionElement
import io.github.currencortex.music.ui.component.rememberArtworkGlowPalette
import kotlinx.coroutines.delay
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.ButtonMaterial
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Back
import io.github.suqi8.coui.kmp.icon.extended.More
import io.github.suqi8.coui.kmp.overlay.OverlayCascadingListPopup
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.DarkStyle
import io.github.suqi8.coui.kmp.theme.LocalContentColor
import io.github.suqi8.coui.kmp.theme.darkColorScheme
import io.github.suqi8.coui.kmp.blur.Backdrop
import io.github.suqi8.coui.kmp.blur.MaterialBlendMode
import io.github.suqi8.coui.kmp.blur.MaterialBlurDefaults
import io.github.suqi8.coui.kmp.blur.MaterialBlurStyle
import io.github.suqi8.coui.kmp.blur.TopBarMaterialTier
import io.github.suqi8.coui.kmp.blur.ViewBlurDefaults
import io.github.suqi8.coui.kmp.blur.ViewBlurStyle
import io.github.suqi8.coui.kmp.blur.couiMaterialBlur
import io.github.suqi8.coui.kmp.blur.couiViewBlur
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.effect.MaterialBackdropProvider
import io.github.suqi8.coui.kmp.effect.MaterialBlurBlendMode
import io.github.suqi8.coui.kmp.effect.MaterialBlurProvider
import io.github.currencortex.music.ui.component.liquid.rememberCombinedBackdrop

private val pageWhite = Color(0xFFF7F4FF)
private val pageMuted = Color(0xFFC6BDD9)
private val glassShape = RoundedCornerShape(26.dp)

@Composable
internal fun UpdatePageHost(visible: Boolean, state: UpdateState, onDismiss: () -> Unit,
    onRetry: () -> Unit, onIgnore: () -> Unit, onOpenRelease: (String) -> Unit,
    transferState: UpdateTransferState, onDownload: (UpdateSource) -> Unit,
    onInstall: () -> Unit, onCancel: () -> Unit, onChangeSource: (UpdateSource) -> Unit,
    downloadExperience: Boolean, settings: UpdateSettings, onAutoCheck: (Boolean) -> Unit,
    onChannel: (UpdateChannel) -> Unit, cover: String, origin: UpdatePageOrigin? = null,
    onPresentedChanged: (Boolean) -> Unit = {}, versionPreview: String = BuildConfig.UPDATE_ANIMATION_PREVIEW_VERSION,
    sourceCheck: UpdateSourceCheck = remember { UpdateSourceProbe() },
    installedNotesState: InstalledNotesState = InstalledNotesState.Idle, onRetryInstalledNotes: () -> Unit = {},
    onSourceSelected: (UpdateSource) -> Unit = {}) {
    var entryCheckFinished by remember(visible) { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) { delay(2000); entryCheckFinished = true }
    }
    var exitCheckFinished by remember { mutableStateOf(false) }
    SideEffect { if (visible) exitCheckFinished = entryCheckFinished }
    val showResult = if (visible) entryCheckFinished else exitCheckFinished
    UpdateContainerTransform(visible, origin, onPresentedChanged) {
        val notes = when (installedNotesState) {
            InstalledNotesState.Idle, InstalledNotesState.Loading -> "正在加载当前版本的更新说明…"
            InstalledNotesState.Failed -> "更新说明加载失败，请重试。"
            is InstalledNotesState.Loaded -> installedNotesState.release?.let {
                stripVersionHeadings(it.version, it.notes).ifBlank { "此版本未附带更新说明。" }
            } ?: "未找到当前版本的发布记录，可能尚未发布或已被清理。"
        }
        UpdatePageContent(if (showResult) state else UpdateState.Checking,
            if (showResult) transferState else UpdateTransferState(), notes, onDismiss, onRetry, onIgnore, onOpenRelease,
            onDownload, onInstall, onCancel, onChangeSource, downloadExperience, settings, onAutoCheck, onChannel,
            cover = cover, backgroundActive = visible,
            versionPreview = if (showResult) versionPreview else "", sourceCheck = sourceCheck,
            onSourceSelected = onSourceSelected,
            onRetryInstalledNotes = onRetryInstalledNotes.takeIf { installedNotesState == InstalledNotesState.Failed })
    }
}

/** One surface morphs between status and notes; the background and scroll owner stay mounted. */
@Composable
fun UpdatePageContent(state: UpdateState, transferState: UpdateTransferState = UpdateTransferState(),
    installedNotes: String = "", onDismiss: () -> Unit = {}, onRetry: () -> Unit = {},
    onIgnore: () -> Unit = {}, onOpenRelease: (String) -> Unit = {},
    onDownload: (UpdateSource) -> Unit = {}, onInstall: () -> Unit = {}, onCancel: () -> Unit = {},
    onChangeSource: (UpdateSource) -> Unit = {}, downloadExperience: Boolean = false,
    settings: UpdateSettings = UpdateSettings(), onAutoCheck: (Boolean) -> Unit = {},
    onChannel: (UpdateChannel) -> Unit = {}, cover: String = "", backgroundActive: Boolean = true,
    versionPreview: String = "", sourceCheck: UpdateSourceCheck = remember { UpdateSourceProbe() },
    installedVersionName: String = BuildConfig.VERSION_NAME, onRetryInstalledNotes: (() -> Unit)? = null,
    onSourceSelected: (UpdateSource) -> Unit = {}) {
    val release = (state as? UpdateState.Available)?.release
    val installedVersion = installedVersionName.substringBefore('-')
    val displayedVersion = release?.version ?: installedVersionName
    val versionLabel = when {
        Regex("[0-9]+\\.[0-9]+\\.[0-9]+-ci\\.[1-9][0-9]*").matches(displayedVersion) -> "CI 版"
        displayedVersion.contains('-') -> "预发布版"
        else -> "正式版"
    }
    var heroVersion by remember { mutableStateOf(installedVersion) }
    LaunchedEffect(state, versionPreview) {
        // Isolated visual preview only; release/download metadata continues to identify the real APK.
        if (versionPreview.isNotBlank()) {
            heroVersion = versionPreview
            return@LaunchedEffect
        }
        when (state) {
            is UpdateState.Available -> heroVersion = state.release.version
            UpdateState.UpToDate -> heroVersion = installedVersion
            else -> Unit // Rechecking must not first morph back to the installed version.
        }
    }
    val checking = state == UpdateState.Checking || state == UpdateState.Idle
    // When the About hero opened this page, its app name and version fly here on a parabola.
    val heroTextMotion = LocalHeroTextMotion.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val menuAutoCheck = remember { mutableStateOf(settings.autoCheckOnLaunch) }
    val menuChannel = remember { mutableStateOf(settings.channel) }
    LaunchedEffect(settings.autoCheckOnLaunch, settings.channel) {
        menuAutoCheck.value = settings.autoCheckOnLaunch
        menuChannel.value = settings.channel
    }
    val currentTransfer by rememberUpdatedState(transferState)
    val sourceHealth = rememberUpdateSourceHealth(release, settings.channel, menu, sourceCheck)
    // Frozen while the menu is open: rows that reorder under the finger would move the next tap.
    val orderedMenuSources = remember(menu, settings.channel) {
        UpdateSource.forChannel(settings.channel).sortedByHealth(sourceHealth)
    }
    var confirmCancel by remember { mutableStateOf(false) }
    var chosenSource by remember(settings.downloadSource, settings.channel) {
        mutableStateOf(settings.effectiveDownloadSource)
    }
    // Automatic fallback is task state, not a change to the user's saved preference.
    val source = if (transferState.download is UpdateDownloadState.Downloading)
        transferState.activeSource ?: chosenSource else chosenSource
    val settled by animateFloatAsState(if (checking) 0f else 1f, tween(680, easing = FastOutSlowInEasing), label = "update_check_result")
    val detail by animateFloatAsState(if (expanded) 1f else 0f, tween(600, easing = FastOutSlowInEasing), label = "update_details_morph")
    val notesScroll = rememberScrollState()
    val artworkPalette by rememberArtworkGlowPalette(cover)
    val accent = COUITheme.colorScheme.primary
    val palette = if (cover.isBlank()) ArtworkGlowPalette(accent.toArgb(),
        androidx.compose.ui.graphics.lerp(accent, Color(0xFFFF9FFC), .4f).toArgb()) else artworkPalette
    BackHandler {
        when {
            confirmCancel -> confirmCancel = false
            menu -> menu = false
            expanded -> expanded = false
            else -> onDismiss()
        }
    }
    val sceneBackdrop = rememberUpdateBackdrop()
    val heroBackdrop = rememberUpdateBackdrop()
    val glassBackdrop = if(sceneBackdrop!=null&&heroBackdrop!=null)
        rememberCombinedBackdrop(sceneBackdrop,heroBackdrop)else sceneBackdrop
    val blurBackdrop = glassBackdrop?.takeIf { LocalGlassBlurEnabled.current && isRuntimeShaderSupported() }
    val popupMaterialBlur = rememberCouiPopupMaterialBlur(blurBackdrop)
    val buttonMaterialBackdrop = rememberCouiMaterialBackdrop(blurBackdrop)
    val colors = remember { darkColorScheme(primary = Color(0xFF0A84FF), labelPrimary = pageWhite,
        background = Color(0xFF100D29), surface = Color(0xFF201C35), surfaceContainerHighest = Color(0xFF29253F)) }
    NestedMusicTheme(colors = colors, isDark = true, darkStyle = DarkStyle.Enhanced) {
    CompositionLocalProvider(
        LocalContentColor provides pageWhite,
        LocalGlassBackdrop provides glassBackdrop,
        LocalPopupMaterialBlur provides popupMaterialBlur,
        LocalMaterialBackdrop provides buttonMaterialBackdrop,
    ) {
    Box(Modifier.fillMaxSize().testTag("update_page").background(Color(0xFF0A0A0A))) {
        Box(Modifier.matchParentSize()) {
        // Controls read a sibling capture; including a control in its own backdrop creates
        // a cyclic RenderNode graph on Android's hardware renderer.
        NeonRevealBackground(palette, Modifier.matchParentSize()
            .then(if (sceneBackdrop != null) Modifier.layerBackdrop(sceneBackdrop) else Modifier)
            .background(Color(0xFF0A0A0A)), active = backgroundActive)
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Spacer(Modifier.fillMaxWidth().height(72.dp))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val width = maxWidth
                val height = maxHeight
                val busy = transferState.download !is UpdateDownloadState.Idle
                val fontScale = LocalDensity.current.fontScale
                val compact = height < 400.dp
                val targetHeight = when {
                    transferState.download is UpdateDownloadState.Ready -> 256.dp
                    busy -> 276.dp
                    release != null -> 228.dp
                    state is UpdateState.Failed -> 264.dp
                    else -> 228.dp
                } + (if (versionLabel == "CI 版") 42.dp else 0.dp) + (80 * (fontScale - 1).coerceAtLeast(0f)).dp
                val summaryHeight by animateDpAsState(targetHeight
                    .coerceAtMost((height - 24.dp).coerceAtLeast(120.dp)), tween(480), label = "update_transfer_card_height")
                val compactTop = (height - summaryHeight - 20.dp).coerceAtLeast(12.dp)
                val checkingTop = (height - 96.dp).coerceAtLeast(12.dp)
                val statusTop = checkingTop + (compactTop - checkingTop) * settled
                val top = statusTop + (12.dp - statusTop) * detail
                val heroY = height * (.30f - .15f * settled) - 100.dp * detail
                Column(Modifier.fillMaxWidth().offset(y = heroY)
                    .then(if(heroBackdrop!=null)Modifier.layerBackdrop(heroBackdrop)else Modifier).graphicsLayer {
                    alpha = 1f - detail; scaleX = 1f - .18f * detail; scaleY = scaleX
                }, horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // Animated display version brand mark; intentionally oversized for hero morph.
                    MorphingVersionNumber(heroVersion, installedVersion,
                        fontSize = if (width < 360.dp) 66.sp else 78.sp, color = pageWhite,
                        modifier = Modifier.testTag("update_hero_version")
                            .then(heroTextMotionElement(heroTextMotion, 1, destination = true)))
                    Text("CurrentMusic",
                        modifier = heroTextMotionElement(heroTextMotion, 0, destination = true),
                        color = pageWhite, style = MusicTheme.typography.pageTitle)
                    Text(versionLabel,
                        color = pageMuted, style = MusicTheme.typography.chipLabel,
                        modifier = Modifier.padding(top = 2.dp).testTag("update_version_type"))
                }
                val statusShape = RoundedCornerShape((36f - 10f * settled).dp)
                val bottomSpace = (32f - 12f * settled).dp
                val statusSurface = if (blurBackdrop != null) {
                    Modifier
                        .couiMaterialBlur(
                            backdrop = blurBackdrop,
                            style = MaterialBlurDefaults.dialog(isDark = true),
                            shape = statusShape,
                        )
                        .border(0.75.dp, Color.White.copy(alpha = 0.16f), statusShape)
                } else {
                    Modifier
                        .clip(statusShape)
                        .background(androidx.compose.ui.graphics.lerp(Color(0xE017151F), Color(0xD91E1B2A), settled))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), statusShape)
                }
                Box(Modifier.align(Alignment.TopCenter).padding(horizontal = (16f + 4f * settled).dp)
                    .offset(y = top).widthIn(max = 620.dp).fillMaxWidth()
                    .height((height - top - bottomSpace).coerceAtLeast(56.dp))
                    .then(statusSurface)
                    .testTag("update_status_card")) {
                    Column(Modifier.fillMaxSize().padding(horizontal = (22f - 4f * settled).dp,
                        vertical = (16f + 2f * settled).dp)
                        .then(if (compact && !expanded) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                        AnimatedContent(expanded, if (compact && !expanded) Modifier.fillMaxWidth().heightIn(min = 62.dp) else Modifier.weight(1f), label = "update_card_content",
                            transitionSpec = { fadeIn(tween(300, delayMillis = 90)) togetherWith fadeOut(tween(180)) },
                            contentAlignment = Alignment.TopStart) { showDetails ->
                        if (showDetails) {
                            Column(Modifier.fillMaxSize().updateNotesEdges(notesScroll)
                                .verticalScroll(notesScroll).testTag("update_message"),
                                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                    Text("软件版本", style = MusicTheme.typography.subsectionTitle, color = pageWhite)
                                    Text(MusicTextFormat.joinMetadata("CurrentMusic $displayedVersion",
                                        release?.let { updateSize(it.size) }), style = MusicTheme.typography.numericCounter, color = pageMuted)
                                }
                                HorizontalDivider(color = Color.White.copy(alpha = .12f))
                                Row(Modifier.fillMaxWidth().padding(top = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("更新说明", color = pageWhite, style = MusicTheme.typography.subsectionTitle,
                                        modifier = Modifier.weight(1f))
                                    UpdateGlassButton(glassBackdrop, "update_collapse_notes", "收起更新说明", onClick = { expanded = false }, buttonSize = 44.dp) {
                                        Canvas(Modifier.size(18.dp)) {
                                            val left = Offset(size.width * .12f, size.height * .34f)
                                            val tip = Offset(size.width * .5f, size.height * .72f)
                                            val right = Offset(size.width * .88f, size.height * .34f)
                                            drawLine(pageWhite, left, tip, 2.dp.toPx(), StrokeCap.Round)
                                            drawLine(pageWhite, tip, right, 2.dp.toPx(), StrokeCap.Round)
                                        }
                                    }
                                }
                                MarkdownText(release?.notes?.ifBlank {
                                    if (release.version == installedVersionName) installedNotes else ""
                                }?.let { stripVersionHeadings(release.version, it) }
                                    ?.ifBlank { "新版本已发布。" } ?: installedNotes.ifBlank { "此版本未附带更新说明。" }, compact = true)
                                if (release == null && onRetryInstalledNotes != null) {
                                    PageButton("重试加载说明", "update_notes_retry", primary = false, onClick = onRetryInstalledNotes)
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        } else {
                            Column(Modifier.fillMaxWidth().then(if (compact) Modifier else Modifier.fillMaxHeight().verticalScroll(rememberScrollState())),
                                verticalArrangement = if (checking) Arrangement.Center else Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(when {
                                        transferState.download is UpdateDownloadState.Ready -> "下载完成"
                                        transferState.download is UpdateDownloadState.Downloading -> "正在下载更新"
                                        transferState.download is UpdateDownloadState.Failed -> "下载未完成"
                                        checking -> "正在检查更新"
                                        state is UpdateState.Failed -> "暂时无法检查更新"
                                        release != null -> if (downloadExperience) "下载体验" else "发现新版本"
                                        settings.channel == UpdateChannel.CI -> "暂无更新的 CI 构建"
                                        else -> "已是最新版本"
                                    }, color = pageWhite,
                                        style = if (checking) MusicTheme.typography.subsectionTitle else MusicTheme.typography.sectionTitle,
                                        modifier = Modifier.weight(1f))
                                    if (checking) UpdateCheckingSpinner()
                                }
                                if (!checking) Text(release?.let { MusicTextFormat.joinMetadata("v${it.version}", updateSize(it.size)) }
                                    ?: "当前版本 $installedVersionName", color = pageMuted, style = MusicTheme.typography.numericCounter)
                                if (versionLabel == "CI 版") Text("主线自动构建，未经正式版验收；切回正式版需等待后续更高版本。",
                                    color = pageMuted, style = COUITheme.textStyles.description)
                                if (state is UpdateState.Failed) Text(state.reason, color = pageMuted,
                                    style = MusicTheme.typography.bodyCompact,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        }
                        if (!checking || busy) {
                            if (release != null) {
                                TransferSummary(transferState)
                                val downloading = transferState.download is UpdateDownloadState.Downloading
                                val ready = transferState.download is UpdateDownloadState.Ready
                                PageButton(when {
                                    transferState.installing -> "请求安装…"
                                    downloading -> "取消下载"
                                    ready -> "点击安装"
                                    !verifiedUpdate(release) -> "查看发布"
                                    transferState.download is UpdateDownloadState.Failed -> "重试下载"
                                    else -> "下载并安装"
                                }, "update_download", enabled = !transferState.installing) {
                                    when {
                                        downloading -> confirmCancel = true
                                        ready -> onInstall()
                                        verifiedUpdate(release) -> onDownload(source)
                                        else -> onOpenRelease(release.pageUrl)
                                    }
                                }
                            } else if (state is UpdateState.Failed || !expanded) {
                                PageButton(if (state is UpdateState.Failed) "重新检查" else "检查更新", "update_retry", onClick = onRetry)
                            }
                            if (!expanded) PageButton("查看更新说明", "update_details", primary = false) { expanded = true }
                        }
                    }
                }
            }
        }
        }
        // The COUI cascading menu only opens two levels, so the old
        // 更新设置 › 更新渠道 cascade is flattened into the channel row.
        val menuColors = DropdownDefaults.dropdownColors()
        val menuEntries = buildList {
            add(DropdownEntry(listOf(
                DropdownItem(
                    text = "更新渠道",
                    summary = if (menuChannel.value == UpdateChannel.STABLE) "正式版" else "CI 版",
                    icon = { iconModifier -> Icon(MusicIcons.Update, null, iconModifier, tint = pageWhite) },
                    children = listOf(
                        DropdownItem(
                            text = "正式版",
                            summary = "稳定发布版本，经过完整测试验收",
                            selected = menuChannel.value == UpdateChannel.STABLE,
                            onClick = {
                                if (menuChannel.value != UpdateChannel.STABLE) {
                                    menuChannel.value = UpdateChannel.STABLE
                                    onChannel(UpdateChannel.STABLE)
                                }
                            },
                        ),
                        DropdownItem(
                            text = "CI 版",
                            summary = "主线自动构建，抢先体验最新变更",
                            selected = menuChannel.value == UpdateChannel.CI,
                            onClick = {
                                if (menuChannel.value != UpdateChannel.CI) {
                                    menuChannel.value = UpdateChannel.CI
                                    onChannel(UpdateChannel.CI)
                                }
                            },
                        ),
                    ),
                ),
                DropdownItem(
                    text = "启动时自动检查",
                    selected = menuAutoCheck.value,
                    dismissOnClick = false,
                    onClick = {
                        val next = !menuAutoCheck.value
                        menuAutoCheck.value = next
                        onAutoCheck(next)
                    },
                ),
            )))
            add(DropdownEntry(listOf(
                DropdownItem(
                    text = "下载源",
                    summary = source.menuLabel,
                    icon = { iconModifier -> Icon(MusicIcons.Download, null, iconModifier, tint = pageWhite) },
                    children = orderedMenuSources.map { candidate ->
                        val health = sourceHealth[candidate] ?: UpdateSourceHealth(UpdateSourceStatus.CHECKING)
                        DropdownItem(
                            text = candidate.menuLabel,
                            summary = health.status.fullLabel,
                            selected = candidate == source,
                            // Place the 16dp CompleteState animation inside the standard 20dp icon
                            // cell with requiredSize(32dp) so its 8dp transparent padding overflows
                            // cleanly instead of adding a second leadingContent indent column.
                            icon = { iconModifier ->
                                Box(iconModifier, contentAlignment = Alignment.Center) {
                                    Box(Modifier.requiredSize(UpdateSourceGlyphSize), contentAlignment = Alignment.Center) {
                                        UpdateSourceStateGlyph(health.status)
                                    }
                                }
                            },
                            onClick = {
                                menu = false
                                chosenSource = candidate
                                onSourceSelected(candidate)
                                if (source != candidate && currentTransfer.download is UpdateDownloadState.Downloading) {
                                    onChangeSource(candidate)
                                }
                            },
                        )
                    },
                ),
            )))
            add(DropdownEntry(buildList {
                add(DropdownItem(
                    text = "发布记录",
                    icon = { iconModifier -> Icon(MusicIcons.File, null, iconModifier, tint = pageWhite) },
                    onClick = { menu = false; onOpenRelease(AppMetadata.RELEASES_URL) },
                ))
                if (!checking && !transferState.installing &&
                    transferState.download !is UpdateDownloadState.Downloading &&
                    transferState.download !is UpdateDownloadState.Ready) {
                    add(DropdownItem(
                        text = "重新检查更新",
                        icon = { iconModifier -> Icon(MusicIcons.Update, null, iconModifier, tint = pageWhite) },
                        onClick = { menu = false; onRetry() },
                    ))
                }
            }))
            if (release != null && transferState.download is UpdateDownloadState.Idle) {
                add(DropdownEntry(listOf(DropdownItem(
                    text = "忽略此版本",
                    alert = true,
                    icon = { iconModifier -> Icon(MusicIcons.Close, null, iconModifier, tint = menuColors.alertContentColor) },
                    onClick = { menu = false; onIgnore() },
                ))))
            }
        }
        val topBarButtonModifier = if (blurBackdrop != null) {
            Modifier.couiViewBlur(
                backdrop = blurBackdrop,
                style = ViewBlurDefaults.topBar(TopBarMaterialTier.Immersive, isDark = true),
                shape = CircleShape,
            )
        } else {
            Modifier
        }
        val topBarButtonBackground = if (blurBackdrop != null) Color.Transparent else Color(0x66201C35)
        SmallTopAppBar(
                title = if(expanded) "更新说明" else "软件更新",
                color = Color.Transparent,
                titleColor = pageWhite,
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (menu) menu = false else if (expanded) expanded = false else onDismiss()
                        },
                        modifier = topBarButtonModifier.testTag("update_back"),
                        backgroundColor = topBarButtonBackground,
                        minWidth = 44.dp,
                        minHeight = 44.dp,
                        cornerRadius = 22.dp,
                    ) {
                        Icon(COUIIcons.Back, contentDescription = "返回", tint = pageWhite)
                    }
                },
                actions = {
                    // A list popup anchors on the layout node that calls it, so it shares its Box
                    // with the trigger button.
                    Box {
                        IconButton(
                            onClick = { menu = !menu },
                            modifier = topBarButtonModifier.testTag("update_menu"),
                            backgroundColor = topBarButtonBackground,
                            minWidth = 44.dp,
                            minHeight = 44.dp,
                            cornerRadius = 22.dp,
                        ) {
                            Icon(COUIIcons.More, contentDescription = "更多", tint = pageWhite)
                        }
                        OverlayCascadingListPopup(
                            show = menu,
                            entries = menuEntries,
                            onDismissRequest = { menu = false },
                            popupModifier = Modifier.testTag("update_menu_popup"),
                            // No explicit minWidth: the panel sizes itself to its widest row, and
                            // the cascade forces the sub menu to that same width. A longer width
                            // only bought the long mirror host a single line, while the main menu
                            // inherited it and left a blank band right of every short row.
                            // The popup draws in the root Scaffold's host, outside this page's dark
                            // COUITheme, so its surface and row colors are handed over explicitly.
                            dropdownColors = menuColors,
                            backgroundColor = Color(0xFF201C35),
                        )
                    }
                },
            )
        if (confirmCancel) UpdateOptionsDialog("取消下载？",
            summary = "返回页面后仍会在后台下载。取消下载将停止当前任务。",
            onDismiss = { confirmCancel = false }, backdrop = glassBackdrop, actions = {
                UpdateDialogAction("取消下载", { confirmCancel = false; onCancel() },
                    Modifier.weight(1f).testTag("update_confirm_cancel"), destructive = true)
                UpdateDialogAction("继续下载", { confirmCancel = false }, Modifier.weight(1f).testTag("update_keep_download"))
            }) {
        }
    }
    }
    }
}

/** 16dp of animation plus CompleteState's 8dp padding on each side. */
private val UpdateSourceGlyphSize = 32.dp

/** The probe result as a shrunk CompleteState animation, sized for the menu row's 20dp icon cell. */
@Composable private fun UpdateSourceStateGlyph(status: UpdateSourceStatus) {
    val type = when (status) {
        UpdateSourceStatus.AVAILABLE, UpdateSourceStatus.LIMITED -> CompleteStateType.Success
        UpdateSourceStatus.CHECKING -> CompleteStateType.Waiting
        UpdateSourceStatus.TIMEOUT, UpdateSourceStatus.UNAVAILABLE -> CompleteStateType.Failed
        // None draws nothing, which would leave the row's icon cell blank; an idle clock keeps
        // every row aligned and reads as "not checked yet" beside the 未检测 label.
        UpdateSourceStatus.UNKNOWN -> CompleteStateType.Waiting
    }
    val colors = when (status) {
        UpdateSourceStatus.LIMITED ->
            CompleteStateDefaults.completeStateColors(successColor = Color(0xFFE8BA69))
        UpdateSourceStatus.TIMEOUT ->
            CompleteStateDefaults.completeStateColors(failedColor = Color(0xFFE8BA69))
        UpdateSourceStatus.CHECKING, UpdateSourceStatus.UNKNOWN ->
            CompleteStateDefaults.completeStateColors(waitingColor = Color(0xFF9A93AD))
        else -> CompleteStateDefaults.completeStateColors()
    }
    CompleteState(title = "", type = type, colors = colors, animationSize = 16.dp)
}

@Composable private fun UpdateCheckingSpinner() {
    val rotation by rememberInfiniteTransition(label = "update check rotation").animateFloat(0f, 360f,
        infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "update check angle")
    Canvas(Modifier.size(20.dp).graphicsLayer { rotationZ = rotation }
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }
        .testTag("update_check_spinner")) {
        val stroke = 1.3.dp.toPx()
        drawArc(pageWhite.copy(alpha = .9f), 35f, 285f, false,
            topLeft = Offset(stroke, stroke),
            size = androidx.compose.ui.geometry.Size(size.width - stroke * 2, size.height - stroke * 2),
            style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

@Composable private fun TransferSummary(state: UpdateTransferState) {
    when (val download = state.download) {
        is UpdateDownloadState.Downloading -> {
            val progress by animateFloatAsState((download.received.toDouble() / download.total.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f),
                tween(220), label = "update_page_progress")
            Text(MusicTextFormat.joinMetadata("${updateSize(download.received)} / ${updateSize(download.total)}", "${(progress * 100).toInt()}%"),
                style = MusicTheme.typography.numericCounter, color = pageMuted, modifier = Modifier.testTag("update_progress"))
            LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
        is UpdateDownloadState.Failed -> Text(download.message, style = MusicTheme.typography.bodyCompact, color = Color(0xFFFFBCB4),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        is UpdateDownloadState.Ready -> Text("已校验安装包，安装需经系统确认", style = MusicTheme.typography.bodyCompact, color = pageMuted)
        UpdateDownloadState.Idle -> Unit
    }
    state.message?.let { Text(it, style = MusicTheme.typography.bodyCompact, color = pageMuted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun rememberCouiPopupMaterialBlur(backdrop: Backdrop?): MaterialBlurProvider? =
    remember(backdrop) {
        backdrop?.let { target ->
            MaterialBlurProvider { spec, shape ->
                Modifier.couiMaterialBlur(
                    backdrop = target,
                    style = MaterialBlurStyle(
                        blurRadiusPx = spec.blurRadiusPx,
                        mixColor = spec.mixColor,
                        blendColor = spec.blendColor,
                        blendMode = when (spec.blendMode) {
                            MaterialBlurBlendMode.Overlay -> MaterialBlendMode.Overlay
                            MaterialBlurBlendMode.ColorDodge -> MaterialBlendMode.ColorDodge
                            MaterialBlurBlendMode.GlowOverlay -> MaterialBlendMode.GlowOverlay
                            MaterialBlurBlendMode.GlowColorDodge -> MaterialBlendMode.GlowColorDodge
                        },
                    ),
                    shape = shape,
                )
            }
        }
    }

@Composable
private fun rememberCouiMaterialBackdrop(backdrop: Backdrop?): MaterialBackdropProvider? =
    remember(backdrop) {
        backdrop?.let { target ->
            MaterialBackdropProvider { spec, shape ->
                Modifier.couiViewBlur(
                    backdrop = target,
                    style = ViewBlurStyle(
                        blurRadiusPx = spec.blurRadiusPx,
                        layer1 = spec.layer1,
                        mode1 = spec.mode1,
                        layer2 = spec.layer2,
                        mode2 = spec.mode2,
                    ),
                    shape = shape,
                )
            }
        }
    }

@Composable private fun PageButton(label: String, tag: String, primary: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp).testTag(tag),
        enabled = enabled,
        colors = if (primary) ButtonDefaults.buttonColorsPrimary(
            color = Color(0xFFE9E9E9),
            contentColor = Color(0xFF17171A),
        ) else ButtonDefaults.buttonColorsTransparent(
            contentColor = pageWhite,
        ),
        material = if (!enabled) ButtonMaterial.None else if (primary) ButtonMaterial.Primary else ButtonMaterial.Transparent,
        insideMargin = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Text(label, style = MusicTheme.typography.buttonPrimary)
    }
}

private fun verifiedUpdate(release: AppRelease) = release.apkUrl != null &&
    release.size in 1..UpdateDownloader.MAX_APK_BYTES && Regex("[a-f0-9]{64}").matches(release.sha256)

private fun updateSize(bytes: Long): String = if (bytes <= 0) MusicTextFormat.valueWithUnit(0, "MB") else
    MusicTextFormat.valueWithUnit(String.format(java.util.Locale.ROOT, "%.1f", bytes / (1024.0 * 1024)), "MB")
