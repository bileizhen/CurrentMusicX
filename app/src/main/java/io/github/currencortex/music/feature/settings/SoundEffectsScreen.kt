package io.github.currencortex.music.feature.settings


import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.github.currencortex.music.core.media.KugouNativeEngine
import io.github.currencortex.music.data.effects.KugouSoundEffect
import io.github.currencortex.music.data.effects.NativeEffectTile
import io.github.currencortex.music.data.effects.NeteaseSoundEffect
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup as Card
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.squircle.SquircleDefaults
import io.github.suqi8.coui.kmp.squircle.squircleBorder
import io.github.suqi8.coui.kmp.squircle.squircleSurface
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/** Original presets and local EQ share one visible selection, with independent verified apply paths. */
@Composable internal fun SoundEffectsMainScreen(vm: SoundEffectsViewModel, onBack: () -> Unit, onEqualizer: () -> Unit, onDetails: (SoundEffectKind) -> Unit,
    onAdaptive: () -> Unit, onPackage: () -> Unit, onKugouPackage: () -> Unit) {
    val adaptive by vm.adaptive.collectAsStateWithLifecycle()
    val options by vm.preferences.collectAsStateWithLifecycle()
    val tuning by vm.tuning.collectAsStateWithLifecycle()
    val manual by vm.manual.collectAsStateWithLifecycle()
    val runtime by vm.runtime.collectAsStateWithLifecycle()
    val playback by vm.presentation.collectAsStateWithLifecycle()
    val queueSong by vm.queueSong.collectAsStateWithLifecycle()
    val currentSong = playback.song ?: queueSong
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    val page by vm.page.collectAsStateWithLifecycle()
    val more by vm.more.collectAsStateWithLifecycle()
    val tileLoading by vm.tileLoading.collectAsStateWithLifecycle()
    val actionError by vm.actionError.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val animationsActive = LocalMusicPageActive.current && LocalPageContainerSettled.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val original by vm.original.collectAsStateWithLifecycle()
    val originalSmart by vm.originalSmart.collectAsStateWithLifecycle()
    val originalMood by vm.originalMood.collectAsStateWithLifecycle()
    val originalMaster by vm.originalAiMaster.collectAsStateWithLifecycle()
    val originalSpeaker by vm.originalSpeaker.collectAsStateWithLifecycle()
    val installed by vm.originalEffectsReady.collectAsStateWithLifecycle()
    val transfer by vm.originalImport.collectAsStateWithLifecycle()
    val kugou by vm.kugou.collectAsStateWithLifecycle()
    val kugouInstalled by vm.kugouEffectsReady.collectAsStateWithLifecycle()
    val kugouTransfer by vm.kugouImport.collectAsStateWithLifecycle()
    val colors = COUITheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val background = colors.background
    val listState = rememberLazyListState()
    val catalogListState = rememberLazyListState()
    val kugouCatalogListState = rememberLazyListState()
    val context = LocalContext.current
    var selectedEffect by remember { mutableStateOf<NeteaseSoundEffect?>(null) }
    var selectedKugouEffect by remember { mutableStateOf<KugouSoundEffect?>(null) }
    var selectedKugouOnline by remember { mutableStateOf<io.github.currencortex.music.data.effects.KugouOnlineSoundEffect?>(null) }
    val kugouVip by vm.kugouVip.collectAsStateWithLifecycle()
    val kugouIcons by vm.kugouIcons.collectAsStateWithLifecycle()
    val musicPlatform by vm.musicPlatform.collectAsStateWithLifecycle()
    val showNetease = musicPlatform == MusicPlatform.NETEASE
    val showKugou = musicPlatform == MusicPlatform.KUGOU
    var launchError by remember { mutableStateOf<String?>(null) }
    var catalogOpen by rememberSaveable { mutableStateOf(false) }
    var kugouCatalogOpen by rememberSaveable { mutableStateOf(false) }
    val expandedCatalog = showNetease && installed && catalogOpen
    val expandedKugouCatalog = showKugou && kugouInstalled && !expandedCatalog && kugouCatalogOpen
    LaunchedEffect(expandedKugouCatalog) {
        if (expandedKugouCatalog && !vm.kugouVip.value.loaded && !vm.kugouVip.value.loading) vm.refreshKugouVip()
    }
    var tileDetails by remember { mutableStateOf<NativeEffectTile?>(null) }
    LaunchedEffect(expandedCatalog) { if (expandedCatalog) vm.refreshMore() }
    LaunchedEffect(showNetease, installed) {
        if (!showNetease || !installed) {
            catalogOpen = false
            selectedEffect = null
            tileDetails = null
        }
    }
    LaunchedEffect(showKugou, kugouInstalled) {
        if (!showKugou || !kugouInstalled) {
            kugouCatalogOpen = false
            selectedKugouEffect = null
            selectedKugouOnline = null
        }
    }
    BackHandler(enabled = LocalMusicPageActive.current && expandedCatalog) { catalogOpen = false }
    BackHandler(enabled = LocalMusicPageActive.current && expandedKugouCatalog) { kugouCatalogOpen = false }
    val canApply = runtime.supported
    val status = when {
        !runtime.supported -> "此设备暂不支持本机均衡器"
        runtime.error != null -> runtime.error!!
        options.smartEnabled -> tuning.message
        else -> "按歌曲特征自动调整均衡器"
    }
    val masterChosen = originalMaster.requestedEnabled
    val speakerChosen = originalSpeaker.requestedEnabled
    val moodChosen = originalMood.requestedEnabled
    val smartChosen = originalSmart.requestedEnabled
    val moodFailed = !moodChosen && originalMood.message != io.github.currencortex.music.core.media.OriginalMoodState().message
    val smartFailed = !smartChosen && originalSmart.message != io.github.currencortex.music.core.media.OriginalSmartState().message
    val singleChosen = original.requestedId != null || original.selectedId != null
    val kugouChosen = kugou.selectedId != null
    val anyEnabled = masterChosen || speakerChosen || moodChosen || smartChosen || singleChosen || kugouChosen || options.smartEnabled || manual.enabled
    val activeStatus = when {
        !anyEnabled -> "保留你的调节，下次随时开启"
        masterChosen -> originalMaster.message
        speakerChosen -> originalSpeaker.message
        moodChosen -> if (originalMood.enabled && !originalMood.loading && !playback.playing)
            "已开启，播放网易云歌曲后自动匹配" else originalMood.message
        smartChosen -> if (originalSmart.enabled && !originalSmart.loading && !playback.playing)
            "已开启，播放网易云歌曲后自动匹配" else originalSmart.message
        singleChosen -> when {
            original.loading -> "正在加载，可随时取消"
            original.error != null -> original.error!!
            !playback.playing -> "已就绪，播放后生效"
            original.processing -> "正在处理音频"
            else -> "等待音频处理"
        }
        kugouChosen -> when {
            kugou.error != null -> kugou.error!!
            !playback.playing -> "已就绪，播放后生效"
            kugou.processing -> "正在使用酷狗音效处理音频"
            else -> "等待音频处理"
        }
        options.smartEnabled -> status
        runtime.error != null -> runtime.error!!
        !runtime.supported -> "此设备暂不支持本机均衡器"
        !playback.playing -> "已就绪，播放后生效"
        runtime.active -> "正在使用本机均衡器"
        else -> "等待连接播放器"
    }
    Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.TopCenter) {
        SettingsNativePage(
            title = when {
                expandedCatalog -> "官方精选音效"
                expandedKugouCatalog -> "酷狗官方音效"
                else -> "音效"
            },
            tag = "sound_effects_screen",
            onBack = {
                when {
                    expandedCatalog -> catalogOpen = false
                    expandedKugouCatalog -> kugouCatalogOpen = false
                    else -> onBack()
                }
            },
            backTag = "sound_effects_back",
            padding = PaddingValues(top = 8.dp, bottom = 20.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            verticalSpacing = 8.dp,
            modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
            showBackInSplit = expandedCatalog || expandedKugouCatalog,
            state = when {
                expandedCatalog -> catalogListState
                expandedKugouCatalog -> kugouCatalogListState
                else -> listState
            },
        ) {
            if (!expandedCatalog && !expandedKugouCatalog) {
            item {
                Card(Modifier.padding(horizontal = 16.dp)) {
                    SettingsPreference("流声音频系统", if (adaptive.enabled) "已开启 · 动态 EQ / 虚拟低频 / 马达驱动" else "动态 EQ · 虚拟低频 · 马达驱动",
                        Modifier.testTag("open_adaptive_audio"), onClick = onAdaptive)
                }
            }
            if (showNetease) item {
                Card(Modifier.padding(horizontal = 16.dp)) {
                    SettingsPreference("网易云音效", when {
                        transfer.removing -> "正在移除"
                        transfer.loading -> transfer.progress?.let { "下载中 · $it%" } ?: "正在准备"
                        installed -> "已安装"
                        else -> "可选下载"
                    }, Modifier.testTag("open_netease_engine"), onClick = onPackage)
                }
            }
            if (showKugou) item {
                Card(Modifier.padding(horizontal = 16.dp)) {
                    SettingsPreference("酷狗音效", when {
                        kugouTransfer.removing -> "正在移除"
                        kugouTransfer.loading -> kugouTransfer.progress?.let { "下载中 · $it%" } ?: "正在准备"
                        kugouInstalled -> "已安装"
                        else -> "可选下载"
                    }, Modifier.testTag("open_kugou_engine"), onClick = onKugouPackage,
                        trailing = { Icon(MusicIcons.Forward, null, Modifier.size(16.dp)) })
                }
            }
            }
            if (showNetease && installed && !expandedKugouCatalog) {
            if (!expandedCatalog) {
            item { SettingsListHeader("大师音效") }
            item(key = "masters") {
                val visible by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.key == "masters" } } }
                NativeMasterPager(dark, moodChosen, originalMood.loading,
                    if (moodChosen) ((originalMood.visualExtra?.get("copywriting") as? JsonObject)
                        ?.get("description") as? JsonPrimitive)?.contentOrNull ?: activeStatus else "按歌曲情绪智能调音，读懂每首歌背后的情感温度",
                    currentSong?.name, visible && animationsActive && selectedEffect == null && tileDetails == null,
                    true,
                    onMood = { if (moodChosen) vm.turnOff() else vm.originalMoodEnabled(true) },
                    masterChosen = masterChosen, masterReady = originalMaster.enabled && !originalMaster.loading, masterLoading = originalMaster.loading, masterStatus = if (masterChosen) originalMaster.description ?: originalMaster.message
                        else "AI 大模型分析歌曲内容，为每一首歌定制专属音效",
                    onMaster = { if (masterChosen) vm.turnOff() else vm.originalAiMasterEnabled(true) },
                    speakerChosen = speakerChosen, speakerReady = originalSpeaker.enabled && !originalSpeaker.loading, speakerLoading = originalSpeaker.loading, speakerStatus = if (speakerChosen) originalSpeaker.message
                        else "开启外放沉浸式体验，多场景自由调节",
                    onSpeaker = { if (speakerChosen) vm.turnOff() else vm.originalSpeakerEnabled(true) },
                    moodEmotion = originalMood.emotion, songCover = currentSong?.cover, playing = playback.playing,
                    speakerScene = originalSpeaker.scene, onDetails = onDetails)
            }
            // Normal progress/success already lives in the master card and island.
            // Inserting a retry row on every successful use used to jump the list.
            if (!originalMaster.loading && !originalMaster.enabled &&
                originalMaster.message != io.github.currencortex.music.core.media.OriginalAiMasterState().message) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(originalMaster.message, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("sound_master_status"),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    if (!originalMaster.loading) MusicTextAction("重试", { vm.originalAiMasterEnabled(true) })
                }
            }
            if (!originalSpeaker.loading && !originalSpeaker.enabled &&
                originalSpeaker.message != io.github.currencortex.music.core.media.OriginalSpeakerState().message) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(originalSpeaker.message, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("sound_speaker_status"),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    if (!originalSpeaker.loading) MusicTextAction("重试", { vm.originalSpeakerEnabled(true) })
                }
            }
            if (moodFailed || moodChosen && !originalMood.loading && !originalMood.enabled) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(originalMood.message, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("sound_original_mood_status"),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    MusicTextAction("重试", vm::retryOriginalMood, Modifier.testTag("sound_original_mood_retry"))
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = MusicTypographySpacing.SectionGapAbove - 8.dp).heightIn(min = 28.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("官方精选音效", Modifier.weight(1f), style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary)
                    Text(if (expandedCatalog) "收起" else "更多 ›",
                        Modifier.testTag("sound_catalog_expand").clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button) { catalogOpen = true }
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                        style = MusicTheme.typography.actionLink, color = colors.labelSecondaryVariant)
                }
            }
            if (smartFailed) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(originalSmart.message, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    MusicTextAction("重试", vm::retryOriginalSmart, Modifier.testTag("sound_original_smart_retry"))
                }
            }
            item(key = "smart") {
                val banner = page.banner.firstOrNull()
                val smartBanner = banner == null || banner.smart
                val bannerChosen = if (smartBanner) smartChosen else tileLoading == banner?.id ||
                    (original.requestedId ?: original.selectedId)?.let { it == banner?.id } == true
                val bannerLoading = if (smartBanner) originalSmart.loading else tileLoading == banner?.id || original.loading && bannerChosen
                val visible by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.key == "smart" } } }
                NativeSmartBanner(banner, dark, bannerChosen, bannerLoading,
                    if (bannerChosen) activeStatus else if (smartBanner && smartFailed) originalSmart.message else null,
                    visible && animationsActive,
                    true,
                    onApply = {
                        if (bannerChosen) vm.turnOff()
                        else if (banner != null) vm.useTile(banner)
                        else vm.originalSmartEnabled(true)
                    })
            }
            }
            if (page.error != null && !expandedCatalog) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(page.error!!, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    MusicTextAction("重试", vm::refreshPage, Modifier.testTag("sound_page_retry"))
                }
            }
            if (actionError != null) item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(actionError!!, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("sound_tile_error"),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    MusicTextAction("关闭", { vm.actionError.value = null })
                }
            }
            if (!expandedCatalog && catalog.loading) item { Text("正在获取网易云音效…", Modifier.padding(horizontal = 16.dp)
                .testTag("sound_catalog_loading"), style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant) }
            if (!expandedCatalog && catalog.error != null) item { Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(catalog.error!!, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                    style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                MusicTextAction("重试", vm::refreshCatalog, Modifier.testTag("sound_catalog_retry"))
            } }
            if (!expandedCatalog && !catalog.loading && catalog.error == null && catalog.items.isEmpty()) item {
                Text("网易云暂未返回可用音效", Modifier.padding(horizontal = 16.dp),
                    style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
            }
            if (!expandedCatalog) item {
                BoxWithConstraints(Modifier.fillMaxWidth().testTag("sound_official_effects")) {
                    val cardWidth = ((maxWidth - 48.dp) / 3f).coerceIn(104.dp, 196.dp)
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(if (page.featured.isEmpty()) catalog.items else page.featured.map { tile ->
                            catalog.items.firstOrNull { it.id == tile.id } ?: NeteaseSoundEffect(tile.id, tile.name, tile.description)
                        }, key = { it.id }) { effect ->
                            val chosen = tileLoading == effect.id || (original.requestedId ?: original.selectedId) == effect.id
                            OfficialSoundCard(effect, Modifier.width(cardWidth), chosen,
                                when {
                                    tileLoading == effect.id || original.loading && chosen -> "加载中…"
                                    original.error != null && chosen -> "加载失败"
                                    chosen -> if (original.processing && playback.playing) "使用中" else "已选择"
                                    effect.legacyMemberOriginal -> if (effect.memberType == 4) "SVIP" else "VIP"
                                    else -> "免费"
                                }, enabled = true,
                                tile = page.featured.firstOrNull { it.id == effect.id }, dark = dark,
                                onDetails = {
                                    launchError = null
                                    if (catalog.items.none { it.id == effect.id }) tileDetails = page.featured.firstOrNull { it.id == effect.id }
                                    else selectedEffect = effect
                                }, onApply = {
                                    when {
                                        chosen -> vm.turnOff()
                                        catalog.items.none { it.id == effect.id } -> page.featured.firstOrNull { it.id == effect.id }?.let(vm::useTile)
                                        else -> vm.useOriginal(effect)
                                    }
                                })
                        }
                    }
                }
            } else {
                if (more.loading) item { Text("正在获取官方精选音效…", Modifier.padding(16.dp),
                    style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant) }
                if (more.error != null) item { Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(more.error!!, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    MusicTextAction("重试", vm::refreshMore, Modifier.testTag("sound_more_retry"))
                } }
                if (!more.loading && more.error == null && more.featured.isEmpty()) item {
                    Text("暂无官方精选音效", Modifier.padding(16.dp),
                        style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                }
                items(more.featured, key = { "more_${it.id}" }) { tile ->
                    val chosen = tileLoading == tile.id || (if (tile.smart) smartChosen else (original.requestedId ?: original.selectedId) == tile.id)
                    NativeMoreEffectRow(tile, chosen, tileLoading == tile.id || original.loading && chosen,
                        true,
                        onDetails = { tileDetails = tile }, onApply = { if (chosen) vm.turnOff() else vm.useTile(tile) })
                }
            }
            if (!expandedCatalog && original.error != null) item {
                Card(Modifier.padding(horizontal = 16.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("原版音效 · ${original.requestedName ?: original.selectedName.orEmpty()}",
                        Modifier.testTag("sound_original_selected"), style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary)
                    if (original.loading) {
                        Text(when {
                        original.permissionPending -> "正在向网易云核验黑胶会员权益…"
                        original.restoring -> "正在重新校验并恢复 ${original.requestedName.orEmpty()}…"
                        else -> "正在下载并校验 ${original.requestedName.orEmpty()}…"
                        }, Modifier.testTag("sound_original_loading").widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                            style = MusicTheme.typography.bodyCompact, color = colors.labelPrimary)
                    }
                    original.error?.let {
                        Text(it, Modifier.testTag("sound_original_error").widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                            color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
                    }
                    if (original.selectedId != null) {
                        Text(when {
                            original.requestedId != null && original.requestedId != original.selectedId ->
                                "当前仍使用 ${original.selectedName.orEmpty()}，新音效就绪后切换"
                            !playback.playing -> "预设已就绪，开始本机播放后处理"
                            original.processing -> "正在使用原版引擎处理音频"
                            else -> "等待原版引擎处理音频…"
                        }, Modifier.testTag("sound_original_processing").widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                            color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
                        Text("均衡器参数已保留，可随时切回", color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
                    }
                    if (original.error != null && original.available && original.requestedId != null &&
                        original.requestedId !in original.unsupported && !original.loading)
                        MusicTextAction("重试加载", vm::retryOriginal, Modifier.testTag("sound_original_retry"))
                    if (original.selectedId != null || original.requestedId != null)
                        MusicTextAction("关闭音效", vm::turnOff, Modifier.testTag("sound_original_clear"))
                } }
            }

            }
            if (showKugou && kugouInstalled && !expandedCatalog) {
                if (!expandedKugouCatalog) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = MusicTypographySpacing.SectionGapAbove - 8.dp).heightIn(min = 28.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("酷狗官方音效", Modifier.weight(1f), style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary)
                            Text("更多 ›",
                                Modifier.testTag("kugou_catalog_expand").clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { kugouCatalogOpen = true }
                                    .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                                style = MusicTheme.typography.actionLink, color = colors.labelSecondaryVariant)
                        }
                    }
                    item {
                        BoxWithConstraints(Modifier.fillMaxWidth().testTag("kugou_official_effects")) {
                            val cardWidth = ((maxWidth - 48.dp) / 3f).coerceIn(104.dp, 196.dp)
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(KugouSoundEffect.flagship, key = { "kugou_card_${it.id}" }) { effect ->
                                    val chosen = kugou.selectedId == effect.id || kugou.requestedId == effect.id
                                    KugouOfficialSoundCard(
                                        effect = effect,
                                        iconUrl = effect.officialCode?.let { kugouIcons[it] },
                                        modifier = Modifier.width(cardWidth),
                                        chosen = chosen,
                                        loading = kugou.loading && kugou.requestedId == effect.id,
                                        onDetails = { selectedKugouEffect = effect },
                                        onApply = { if (chosen) vm.turnOff() else vm.useKugou(effect) },
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = MusicTypographySpacing.SectionGapAbove - 8.dp),
                            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault),
                        ) {
                            Text("会员专区 · 3D 丽音 Plus / 黑钻蝰蛇 / Livehouse / DTS",
                                style = MusicTheme.typography.cardTitle, color = colors.labelPrimary)
                            Text(
                                if (kugou.loggedIn) "使用前会向酷狗核验当前账号的 VIP / SVIP 权益，到期或切换账号后自动关闭"
                                else "会员音效需先在“设置 → 账号”登录拥有对应权益的酷狗账号",
                                Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("kugou_member_hint"),
                                style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                        }
                    }
                    item {
                        BoxWithConstraints(Modifier.fillMaxWidth().testTag("kugou_member_effects")) {
                            val cardWidth = ((maxWidth - 48.dp) / 3f).coerceIn(104.dp, 196.dp)
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(KugouSoundEffect.vipFlagship + KugouSoundEffect.dtsEffects, key = { "kugou_vip_card_${it.id}" }) { effect ->
                                    val chosen = kugou.selectedId == effect.id || kugou.requestedId == effect.id
                                    KugouOfficialSoundCard(
                                        effect = effect,
                                        iconUrl = effect.officialCode?.let { kugouIcons[it] },
                                        modifier = Modifier.width(cardWidth),
                                        chosen = chosen,
                                        loading = kugou.loading && kugou.requestedId == effect.id,
                                        onDetails = { selectedKugouEffect = effect },
                                        onApply = { if (chosen) vm.turnOff() else vm.useKugou(effect) },
                                    )
                                }
                            }
                        }
                    }
                    if (kugou.loading && kugou.requestedName != null) item {
                        Text(
                            if (kugou.permissionPending) "正在向酷狗核验 ${kugou.requestedName} 的会员权益…"
                            else "正在准备 ${kugou.requestedName}…",
                            Modifier.padding(horizontal = 16.dp).widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("sound_kugou_loading"),
                            style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    }
                    if (kugou.error != null) item {
                        Card(Modifier.padding(horizontal = 16.dp)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("酷狗音效 · ${kugou.selectedName ?: kugou.requestedName.orEmpty()}",
                                    Modifier.testTag("sound_kugou_selected"), style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary)
                                kugou.error?.let {
                                    Text(it, Modifier.testTag("sound_kugou_error").widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                                        color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
                                }
                                if (kugou.selectedId != null) {
                                    MusicTextAction("关闭音效", vm::turnOff, Modifier.testTag("sound_kugou_clear"))
                                }
                            }
                        }
                    }
                } else {
                    item { SettingsListHeader("特色音效") }
                    items(KugouSoundEffect.flagship, key = { "kugou_more_${it.id}" }) { effect ->
                        val chosen = kugou.selectedId == effect.id || kugou.requestedId == effect.id
                        KugouCatalogRow(
                            effect = effect,
                            iconUrl = effect.officialCode?.let { kugouIcons[it] },
                            chosen = chosen,
                            onDetails = { selectedKugouEffect = effect },
                            onApply = { if (chosen) vm.turnOff() else vm.useKugou(effect) },
                        )
                    }
                    item { SettingsListHeader("会员专区") }
                    items(KugouSoundEffect.vipFlagship, key = { "kugou_more_vip_${it.id}" }) { effect ->
                        val chosen = kugou.selectedId == effect.id || kugou.requestedId == effect.id
                        KugouCatalogRow(
                            effect = effect,
                            iconUrl = effect.officialCode?.let { kugouIcons[it] },
                            chosen = chosen,
                            onDetails = { selectedKugouEffect = effect },
                            onApply = { if (chosen) vm.turnOff() else vm.useKugou(effect) },
                        )
                    }
                    item { SettingsListHeader("DTS 音效") }
                    items(KugouSoundEffect.dtsEffects, key = { "kugou_more_dts_${it.id}" }) { effect ->
                        val chosen = kugou.selectedId == effect.id || kugou.requestedId == effect.id
                        KugouCatalogRow(
                            effect = effect,
                            iconUrl = effect.officialCode?.let { kugouIcons[it] },
                            chosen = chosen,
                            onDetails = { selectedKugouEffect = effect },
                            onApply = { if (chosen) vm.turnOff() else vm.useKugou(effect) },
                        )
                    }
                    item { SettingsListHeader("云端会员音效") }
                    if (kugouVip.loading) item {
                        Text("正在获取酷狗云端音效…", Modifier.padding(horizontal = 16.dp),
                            style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    }
                    kugouVip.error?.let { message -> item {
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(message, Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                                style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                            MusicTextAction("重试", vm::refreshKugouVip, Modifier.testTag("kugou_vip_retry"))
                        }
                    } }
                    if (!kugouVip.loading && kugouVip.error == null && kugouVip.loaded && kugouVip.items.isEmpty()) item {
                        Text("酷狗暂未返回可用的云端音效", Modifier.padding(horizontal = 16.dp),
                            style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    }
                    items(kugouVip.items, key = { "kugou_online_${it.id}" }) { online ->
                        val chosen = kugou.selectedId == online.choiceId || kugou.requestedId == online.choiceId
                        KugouOnlineRow(online, chosen,
                            onDetails = { selectedKugouOnline = online },
                            onApply = { if (chosen) vm.turnOff() else vm.useKugouOnline(online) })
                    }
                    item {
                        Text("多音轨与环境音混音依赖酷狗播放器内的独立音频流，无法作为立体声 PCM 音效应用，暂不提供。",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("kugou_unsupported_note"),
                            style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                    }
                    item { SettingsListHeader("均衡器预设") }
                    items(KugouSoundEffect.equalizers, key = { "kugou_eq_${it.id}" }) { effect ->
                        val chosen = kugou.selectedId == effect.id
                        KugouCatalogRow(
                            effect = effect,
                            iconUrl = effect.officialCode?.let { kugouIcons[it] },
                            chosen = chosen,
                            onDetails = { selectedKugouEffect = effect },
                            onApply = { if (chosen) vm.turnOff() else vm.useKugou(effect) },
                        )
                    }
                }
            }
            if (!expandedCatalog && !expandedKugouCatalog && options.smartEnabled) item {
                Card(Modifier.padding(horizontal = 16.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(playback.song?.name ?: "等待播放", style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val analysis = tuning.analysis
                    when {
                        tuning.loading -> Text("正在读取歌曲的声音特征…", color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
                        analysis != null -> {
                            val metadata = MusicTextFormat.joinMetadata(
                                analysis.bpm?.let { MusicTextFormat.valueWithUnit(it.roundToInt(), "BPM") },
                                analysis.loudnessLufs?.let { MusicTextFormat.valueWithUnit(String.format(Locale.ROOT, "%.1f", it), "LUFS") },
                            )
                            if (metadata.isNotBlank()) Text(metadata, Modifier.testTag("sound_song_analysis"),
                                style = MusicTheme.typography.numericCounter, color = colors.primary)
                            if (analysis.emotions.isNotEmpty()) Text(MusicTextFormat.joinMetadata(analysis.emotions.take(4)),
                                maxLines = 2, color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
                        }
                        else -> Text(tuning.message, color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodyCompact)
                    }
                    tuning.gains?.let { gains ->
                        Text(if (canApply && runtime.active && tuning.active) "当前歌曲调音已生效" else "开始本机播放后生效",
                            Modifier.testTag("sound_tuning_applied"), style = MusicTheme.typography.actionLink, color = colors.primary)
                        TuningCurve(gains)
                    }
                } }
            }

        }
    }
    // Both dialogs stay composed so their exit animation plays; `show` drives visibility.
    val tile = tileDetails?.takeIf { showNetease && installed }
    SettingsDialog(
        show = tile != null,
        title = tile?.name.orEmpty(),
        onDismissRequest = { tileDetails = null },
        summary = tile?.description,
        positiveText = "使用",
        onPositive = { tile?.let(vm::useTile); tileDetails = null },
        negativeText = "返回音效页",
        onNegative = { tileDetails = null },
    )
    val effect = selectedEffect?.takeIf { showNetease && installed }
    val unavailable = effect?.let(vm::originalUnavailableReason)
    SettingsDialog(
        show = effect != null,
        title = effect?.name.orEmpty(),
        onDismissRequest = { selectedEffect = null },
        summary = effect?.let { current ->
            buildString {
                append(current.description)
                append("\n\n")
                append(unavailable ?: if (current.legacyMemberOriginal)
                    "此音效需要有效的网易云${if (current.memberType == 4) "SVIP" else "黑胶会员"}。使用前会向网易云核验当前账号权益，到期自动关闭；可在“设置 → 账号”登录。选择会保存，重启后重新核验。"
                    else "使用网易云公开的原版预设与原生音效引擎。选择会保存，重启后重新下载并校验；启用后暂时替代本机智能调音和均衡器。")
                launchError?.let { append("\n\n$it") }
            }
        },
        positiveText = when {
            unavailable != null -> "重新检查并使用"
            effect?.legacyMemberOriginal == true -> "核验权益并使用"
            effect != null && original.selectedId == effect.id -> "重新载入原版音效"
            else -> "使用原版音效"
        },
        onPositive = {
            effect?.let(vm::useOriginal)
            selectedEffect = null
        },
        negativeText = "前往网易云音效",
        onNegative = {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("orpheus://effect")).setPackage("com.netease.cloudmusic"))
                launchError = null
            } catch (_: ActivityNotFoundException) { launchError = "请先安装网易云音乐客户端" }
            catch (_: SecurityException) { launchError = "暂时无法打开网易云音乐" }
        },
    )
    val kugouEffect = selectedKugouEffect?.takeIf { showKugou && kugouInstalled }
    val kugouEffectChosen = kugouEffect != null && kugou.selectedId == kugouEffect.id
    SettingsDialog(
        show = kugouEffect != null,
        title = kugouEffect?.displayName.orEmpty(),
        onDismissRequest = { selectedKugouEffect = null },
        summary = kugouEffect?.let { current ->
            "${current.description}\n\n" + when (current.privilege) {
                0 -> "使用酷狗音乐公开的免费原版音效引擎。选择会保存，重启后自动恢复；启用后暂时替代本机智能调音和均衡器。"
                else -> "此音效需要有效的酷狗${if (current.privilege >= 2) "超级 VIP (SVIP)" else "VIP 会员"}。使用前会向酷狗核验当前登录账号的权益，到期、退出或切换账号后自动关闭；可在“设置 → 账号”登录酷狗。"
            }
        },
        positiveText = when {
            kugouEffectChosen -> "关闭音效"
            (kugouEffect?.privilege ?: 0) > 0 -> "核验权益并使用"
            else -> "使用原版音效"
        },
        onPositive = {
            kugouEffect?.let { current ->
                if (kugou.selectedId == current.id) vm.turnOff() else vm.useKugou(current)
            }
            selectedKugouEffect = null
        },
        negativeText = "返回音效页",
        onNegative = { selectedKugouEffect = null },
    )
    val kugouOnline = selectedKugouOnline?.takeIf { showKugou && kugouInstalled }
    val kugouOnlineChosen = kugouOnline != null && kugou.selectedId == kugouOnline.choiceId
    SettingsDialog(
        show = kugouOnline != null,
        title = kugouOnline?.name.orEmpty(),
        onDismissRequest = { selectedKugouOnline = null },
        summary = kugouOnline?.let { current ->
            buildString {
                append(current.description)
                current.authorName?.let { append("\n\n作者：$it") }
                append("\n\n")
                append(when (current.privilege) {
                    0 -> "酷狗官方云端音效，下载后由酷狗原生引擎处理。"
                    1 -> "需要有效的酷狗 VIP 会员，使用前会核验当前账号权益。"
                    else -> "需要有效的酷狗超级 VIP (SVIP)，使用前会核验当前账号权益。"
                })
            }
        },
        positiveText = when {
            kugouOnlineChosen -> "关闭音效"
            (kugouOnline?.privilege ?: 0) > 0 -> "核验权益并使用"
            else -> "使用原版音效"
        },
        onPositive = {
            kugouOnline?.let { current ->
                if (kugou.selectedId == current.choiceId) vm.turnOff() else vm.useKugouOnline(current)
            }
            selectedKugouOnline = null
        },
        negativeText = "返回音效页",
        onNegative = { selectedKugouOnline = null },
    )
}

@Composable private fun KugouAssetImage(
    model: Any?,
    description: String?,
    modifier: Modifier = Modifier,
    scale: ContentScale = ContentScale.Fit,
) {
    if (model == null) return
    val context = LocalContext.current
    val request = remember(context, model) { ImageRequest.Builder(context).data(model).build() }
    AsyncImage(request, description, modifier, contentScale = scale)
}

@Composable private fun KugouOfficialPrivilegeIcon(privilege: Int, modifier: Modifier = Modifier) {
    if (privilege <= 0) return
    val file = KugouNativeEngine.uiAssetFile(
        if (privilege >= 2) KugouNativeEngine.UI_SVIP_BADGE else KugouNativeEngine.UI_VIP_BADGE,
    ) ?: return
    KugouAssetImage(file, if (privilege >= 2) "SVIP" else "VIP", modifier.size(20.dp))
}

@Composable private fun KugouEffectIcon(iconUrl: String?, modifier: Modifier = Modifier) {
    var failed by remember(iconUrl) { mutableStateOf(false) }
    val model: Any? = if (!iconUrl.isNullOrBlank() && !failed) {
        iconUrl
    } else {
        KugouNativeEngine.uiAssetFile(KugouNativeEngine.UI_DEFAULT_ICON)
    }
    if (model == null) return
    val context = LocalContext.current
    val request = remember(context, model) { ImageRequest.Builder(context).data(model).build() }
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit,
        onError = { failed = true },
    )
}

@Composable private fun KugouOnlineRow(
    effect: io.github.currencortex.music.data.effects.KugouOnlineSoundEffect,
    chosen: Boolean,
    onDetails: () -> Unit,
    onApply: () -> Unit,
) {
    val colors = COUITheme.colorScheme
    Card(Modifier.padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onDetails).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1D1A18)),
                contentAlignment = Alignment.Center,
            ) {
                KugouEffectIcon(effect.activeImageUrl, Modifier.size(30.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(effect.name, Modifier.weight(1f, fill = false), style = MusicTheme.typography.trackTitle, color = colors.labelPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    KugouOfficialPrivilegeIcon(effect.privilege)
                }
                Text(effect.subtitle.ifBlank { effect.description }, style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            SoundAction(
                if (chosen) "取消" else "使用",
                onApply,
                Modifier.width(64.dp).testTag("kugou_online_apply_${effect.id}"),
                enabled = true,
            )
        }
    }
}

@Composable private fun KugouOfficialSoundCard(
    effect: KugouSoundEffect,
    iconUrl: String?,
    modifier: Modifier,
    chosen: Boolean,
    loading: Boolean = false,
    onDetails: () -> Unit,
    onApply: () -> Unit,
) {
    val viperGold = Color(0xFFFFCC92)
    val panelBg = KugouNativeEngine.uiAssetFile(KugouNativeEngine.UI_PANEL_BG)
    val dotsBg = if (effect.privilege >= 2) KugouNativeEngine.uiAssetFile(KugouNativeEngine.UI_CARD_DOTS_BG) else null
    val dtsBadge = if (effect.dtsCode != null) KugouNativeEngine.uiAssetFile(KugouNativeEngine.UI_DTS_BADGE) else null
    Box(modifier.squircleSurface(
        color = Color(0xFF1D1A18),
        cornerRadius = 12.dp,
        weight = SquircleDefaults.Weight,
    ).then(if (chosen) Modifier.squircleBorder(
        width = 1.5.dp,
        color = viperGold,
        cornerRadius = 12.dp,
        weight = SquircleDefaults.Weight,
    ) else Modifier)) {
        if (panelBg != null) {
            KugouAssetImage(panelBg, null, Modifier.matchParentSize().alpha(0.55f), ContentScale.Crop)
        }
        if (dotsBg != null) {
            KugouAssetImage(dotsBg, null, Modifier.matchParentSize().alpha(0.32f), ContentScale.Crop)
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(64.dp)) {
                KugouOfficialPrivilegeIcon(effect.privilege, Modifier.align(Alignment.TopStart).padding(8.dp))
                if (dtsBadge != null) {
                    KugouAssetImage(dtsBadge, "DTS", Modifier.align(Alignment.TopEnd).padding(8.dp).height(12.dp))
                }
                KugouEffectIcon(iconUrl, Modifier.align(Alignment.Center).padding(top = 6.dp).size(40.dp))
            }
            Column(
                Modifier.fillMaxWidth().testTag("kugou_official_${effect.id}").semantics { selected = chosen }
                    .clickable(role = Role.Button, onClick = onDetails).padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(effect.displayName, color = Color(0xFFF6EFE6), style = MusicTheme.typography.cardTitle,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(effect.subtitle, Modifier.padding(top = MusicTypographySpacing.InnerGapTight),
                    color = Color(0xFF9E9489), style = MusicTheme.typography.wideHeaderMeta,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.padding(top = 10.dp, bottom = 12.dp).width(60.dp).heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(if (chosen) viperGold else Color(0xFF2E2A26))
                    .testTag("kugou_apply_${effect.id}")
                    .clickable(role = Role.Button, onClick = onApply)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (loading) "加载中…" else if (chosen) "取消" else "使用",
                    color = if (chosen) Color(0xFF2A1800) else viperGold,
                    style = MusicTheme.typography.actionLink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable private fun KugouCatalogRow(
    effect: KugouSoundEffect,
    iconUrl: String?,
    chosen: Boolean,
    onDetails: () -> Unit,
    onApply: () -> Unit,
) {
    val colors = COUITheme.colorScheme
    Card(Modifier.padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onDetails).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1D1A18)),
                contentAlignment = Alignment.Center,
            ) {
                KugouEffectIcon(iconUrl, Modifier.size(30.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(effect.displayName, Modifier.weight(1f, fill = false), style = MusicTheme.typography.trackTitle, color = colors.labelPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    KugouOfficialPrivilegeIcon(effect.privilege)
                }
                Text(effect.description, style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            SoundAction(
                if (chosen) "取消" else "使用",
                onApply,
                Modifier.width(64.dp).testTag("kugou_row_apply_${effect.id}"),
                enabled = true,
            )
        }
    }
}

@Composable private fun OfficialSoundCard(effect: NeteaseSoundEffect, modifier: Modifier, chosen: Boolean,
    status: String, enabled: Boolean, tile: NativeEffectTile? = null, dark: Boolean = false,
    onDetails: () -> Unit, onApply: () -> Unit) {
    val background = if (dark) Color(0xFF1C2028) else Color(0xFFE4EAF2)
    Box(modifier.squircleSurface(
        color = background,
        cornerRadius = 12.dp,
        weight = SquircleDefaults.Weight,
    ).then(if (chosen) Modifier.squircleBorder(
        width = 1.5.dp,
        color = COUITheme.colorScheme.primary,
        cornerRadius = 12.dp,
        weight = SquircleDefaults.Weight,
    ) else Modifier)) {
        if (tile != null && tile.image(dark).isNotBlank()) EffectsArtwork(tile.image(dark), Modifier.matchParentSize())
        else if (effect.artwork.isNotBlank()) EffectsArtwork(effect.artwork, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(62.dp)) {
                EffectsMembership(tile?.membership ?: effect.memberType, Modifier.align(Alignment.TopEnd).padding(8.dp))
                if (tile == null && effect.artwork.isBlank()) Icon(MusicIcons.Headphones, null,
                    Modifier.align(Alignment.Center).size(28.dp), tint = COUITheme.colorScheme.labelPrimary.copy(alpha = .4f))
            }
            Column(Modifier.fillMaxWidth().testTag("sound_official_${effect.id}").semantics { selected = chosen }
                .clickable(role = Role.Button, onClick = onDetails).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(effect.name, style = MusicTheme.typography.cardTitle, color = COUITheme.colorScheme.labelPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tile?.description ?: effect.description, Modifier.padding(top = MusicTypographySpacing.InnerGapTight),
                    color = COUITheme.colorScheme.labelSecondaryVariant, style = MusicTheme.typography.wideHeaderMeta,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SoundAction(if (chosen) (if (status == "加载中…") "加载中…" else "取消") else "使用", onApply,
                Modifier.padding(top = 10.dp, bottom = 12.dp).width(60.dp).testTag("sound_apply_${effect.id}"), enabled)
        }
    }
}

@Composable private fun EffectButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    selected: Boolean = false, enabled: Boolean = true) {
    val colors = COUITheme.colorScheme
    Box(modifier.heightIn(min = 44.dp).squircleSurface(
        color = if (selected) colors.primary.copy(alpha = if (enabled) 1f else .35f)
            else colors.labelPrimary.copy(alpha = if (enabled) .06f else .025f),
        cornerRadius = 14.dp,
        weight = SquircleDefaults.Weight,
    )
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) colors.labelOnColor else colors.labelPrimary, style = MusicTheme.typography.actionLink)
    }
}

@Composable private fun SoundAction(label: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean) {
    NativeEffectsAction(label, onClick, modifier, enabled)
}

@Composable private fun TuningCurve(gains: List<Int>) {
    val accent = COUITheme.colorScheme.primary
    val grid = COUITheme.colorScheme.labelSecondaryVariant.copy(alpha = .18f)
    Canvas(Modifier.fillMaxWidth().height(60.dp).testTag("sound_tuning_curve")) {
        drawLine(grid, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
        val path = Path()
        gains.forEachIndexed { index, value ->
            val x = 5.dp.toPx() + (size.width - 10.dp.toPx()) * index / 4f
            val y = size.height / 2 - value.coerceIn(-300, 300) / 300f * size.height * .4f
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            drawCircle(accent, 2.5.dp.toPx(), Offset(x, y))
        }
        drawPath(path, accent, style = Stroke(2.dp.toPx()))
    }
}
