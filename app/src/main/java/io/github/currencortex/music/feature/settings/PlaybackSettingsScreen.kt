package io.github.currencortex.music.feature.settings

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.R
import io.github.currencortex.music.core.media.PlaybackNetworkKind
import io.github.currencortex.music.data.settings.ListeningSource
import io.github.currencortex.music.data.settings.LyricsStyle
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.data.settings.MusicTransitionMode
import io.github.currencortex.music.data.settings.NotificationFavoriteMode
import io.github.currencortex.music.data.settings.NotificationPlayerStyle
import io.github.currencortex.music.data.settings.VolumeNormalizationTarget
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.player.AudioQualitySheet
import io.github.currencortex.music.feature.player.biliAudioQualities
import io.github.currencortex.music.feature.player.kugouAudioQualities
import io.github.currencortex.music.feature.player.qishuiLxAudioQualities
import io.github.currencortex.music.feature.player.qqAudioQualities
import io.github.currencortex.music.feature.player.qualityLabel
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.ui.component.AppleMusicLyricsControls
import io.github.currencortex.music.ui.component.LyricsSizeSlider
import io.github.currencortex.music.ui.component.LyricsStyleSelector
import io.github.currencortex.music.ui.component.MusicDestinationRow
import io.github.currencortex.music.ui.component.SettingsSwitch
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.component.nativeui.SettingsDialog
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.suqi8.coui.kmp.basic.Slider
import kotlin.math.roundToInt

@Composable fun PlaybackSettingsScreen(vm: MusicSettingsViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val audioOutput by vm.audioOutput.collectAsStateWithLifecycle()
    val normalizationRuntime by vm.volumeNormalizationRuntime.collectAsStateWithLifecycle()
    val isQq = settings.musicPlatform == MusicPlatform.QQ_MUSIC
    val isKugou = settings.musicPlatform == MusicPlatform.KUGOU
    val isQishui = settings.musicPlatform == MusicPlatform.QISHUI
    val isBilibili = settings.musicPlatform == MusicPlatform.BILIBILI
    val qualitySource = when (settings.musicPlatform) {
        MusicPlatform.QQ_MUSIC -> MusicSource.QQ_MUSIC
        MusicPlatform.KUGOU -> MusicSource.KUGOU
        MusicPlatform.QISHUI -> MusicSource.QISHUI
        MusicPlatform.BILIBILI -> MusicSource.BILIBILI
        MusicPlatform.NETEASE -> null
    }
    var mobileQualityOpen by rememberSaveable { mutableStateOf(false) }
    var wirelessQualityOpen by rememberSaveable { mutableStateOf(false) }
    var downloadQualityOpen by rememberSaveable { mutableStateOf(false) }
    var appleLyricsOpen by rememberSaveable { mutableStateOf(false) }
    var seconds by remember(settings.crossfadeSeconds) { mutableFloatStateOf(settings.crossfadeSeconds.toFloat()) }
    val modes = mapOf(MusicTransitionMode.OFF to "关闭", MusicTransitionMode.SMART to "智能过渡", MusicTransitionMode.CROSSFADE to "淡入淡出")
    SettingsPage("播放", "playback_settings") {
        item("quality") { SettingsSection("音质") {
            Column {
                MusicDestinationRow("移动网络播放", { mobileQualityOpen = true },
                    Modifier.testTag("mobile_playback_quality"),
                    summary = settings.qualityFor(qualitySource).qualityLabel(isQq, isKugou, isQishui, isBilibili))
                SettingsDivider()
                MusicDestinationRow("无线网络播放", { wirelessQualityOpen = true },
                    Modifier.testTag("wireless_playback_quality"),
                    summary = settings.qualityFor(qualitySource, PlaybackNetworkKind.WIRELESS).qualityLabel(isQq, isKugou, isQishui, isBilibili))
                if (!isBilibili) {
                    SettingsDivider()
                    MusicDestinationRow("下载", { downloadQualityOpen = true },
                        Modifier.testTag("download_quality"),
                        summary = settings.downloadQualityFor(qualitySource).qualityLabel(isQq, isKugou, isQishui))
                }
            }
        } }
        item("mv_quality") { SettingsSection("播放器 MV 背景画质", footer = "切换网络时自动调整画质。若所选档位不可用，会尝试更低画质。") {
            val qualities = io.github.currencortex.music.data.settings.mvLevels
            SettingsOptionsRow("移动数据", "${settings.mvMobileQuality}P", qualities.map { value ->
                SettingsOption("mv_mobile_$value", "${value}P", settings.mvMobileQuality == value,
                    onSelect = { vm.mvMobileQuality(value) })
            }, Modifier.testTag("mv_mobile_quality"))
            SettingsDivider()
            SettingsOptionsRow("Wi‑Fi / 有线网络", "${settings.mvWirelessQuality}P", qualities.map { value ->
                SettingsOption("mv_wireless_$value", "${value}P", settings.mvWirelessQuality == value,
                    onSelect = { vm.mvWirelessQuality(value) })
            }, Modifier.testTag("mv_wireless_quality"))
        } }
        item("copied_song_links") { SettingsSection("歌曲链接") {
            SettingsSwitch("从剪贴板打开歌曲链接", settings.openCopiedSongLinks, vm::openCopiedSongLinks,
                summary = "开启时会尝试打开已复制的单曲链接，仅在应用前台读取。Android 12 及以上可能显示剪贴板提示",
                modifier = Modifier.testTag("open_copied_song_links"))
        } }
        item("volume_normalization") { SettingsSection("音量均衡",
            footer = "平衡不同歌曲间的响度差异；支持内嵌响度标签、网易云/自建曲库元数据以及无标签歌曲实时自适应均衡。") {
            SettingsSwitch("开启音量均衡", settings.volumeNormalizationEnabled, vm::volumeNormalizationEnabled,
                summary = "平衡不同歌曲响度，避免切歌时声音忽大忽小",
                modifier = Modifier.testTag("volume_normalization_enabled"))
            AnimatedVisibility(settings.volumeNormalizationEnabled,
                enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Column {
                    if (audioOutput.mode.bypassProcessing) {
                        SettingsHint("当前音频输出模式（${audioOutput.mode.label}）已跳过音频处理，音量均衡暂不生效",
                            modifier = Modifier.testTag("volume_normalization_bypass"))
                    }
                    SettingsDivider()
                    SettingsOptionsRow("目标响度", settings.volumeNormalizationTarget.label,
                        VolumeNormalizationTarget.entries.map { target ->
                            SettingsOption("volume_norm_target_${target.name.lowercase()}", target.label,
                                settings.volumeNormalizationTarget == target, summary = target.summary,
                                onSelect = { vm.volumeNormalizationTarget(target) })
                        }, Modifier.testTag("volume_normalization_target"))
                    SettingsDivider()
                    SettingsSwitch("无标签歌曲自适应均衡", settings.volumeNormalizationAdaptive,
                        vm::volumeNormalizationAdaptive,
                        summary = "缺少响度标签时实时测算并缓存，覆盖全部音源",
                        modifier = Modifier.testTag("volume_normalization_adaptive"))
                    SettingsDivider()
                    SettingsSwitch("优先使用专辑响度", settings.volumeNormalizationAlbumGain,
                        vm::volumeNormalizationAlbumGain,
                        summary = "支持的内嵌标签或 Navidrome 曲库保留整张专辑的原始强弱对比",
                        modifier = Modifier.testTag("volume_normalization_album_gain"))
                    if (!audioOutput.mode.bypassProcessing &&
                        (normalizationRuntime.active || normalizationRuntime.message != "未开启")) {
                        SettingsDivider()
                        SettingsPreference("当前状态", normalizationRuntime.message,
                            modifier = Modifier.testTag("volume_normalization_status"))
                    }
                }
            }
        } }
        item("download_files") { SettingsSection("下载文件",
            footer = "歌词与封面始终写入歌曲文件；关闭后不再生成同名的独立文件，下载时也可临时调整。") {
            SettingsSwitch("保存歌词文件", settings.downloadLyricsFile, vm::downloadLyricsFile,
                summary = "另存同名 LRC 文件", modifier = Modifier.testTag("download_lyrics_file"))
            SettingsDivider()
            SettingsSwitch("保存封面文件", settings.downloadCoverFile, vm::downloadCoverFile,
                summary = "另存同名封面图片", modifier = Modifier.testTag("download_cover_file"))
        } }
        item("listening") { SettingsSection("听歌足迹") {
            Column(Modifier.testTag("listening_source_setting").semantics { selectableGroup() }) {
                ListeningSource.entries.forEachIndexed { index, source ->
                    if(index > 0) SettingsDivider()
                    SettingsChoiceRow(source.label, settings.listeningSource == source,
                        { vm.listeningSource(source) }, Modifier.testTag("listening_source_${source.name.lowercase()}"),
                        summary = if(source == ListeningSource.LOCAL) "统计这台设备在 CurrentMusicX 中的播放记录"
                            else "查看已绑定网易云账号的云端听歌足迹")
                }
            }
        } }
        item("lyrics") { SettingsSection("歌词样式") {
            LyricsStyleSelector(settings.lyricsDisplay.style, vm::lyricsStyle)
            SettingsDivider()
            io.github.currencortex.music.data.settings.LyricsRenderQuality.entries.forEach { quality ->
                SettingsChoiceRow(quality.label, settings.lyricsDisplay.renderQuality == quality,
                    { vm.lyricsDisplay { options -> options.copy(renderQuality = quality) } },
                    Modifier.testTag("lyrics_quality_${quality.name.lowercase()}"),
                    summary = when (quality) {
                        io.github.currencortex.music.data.settings.LyricsRenderQuality.AUTO ->
                            "低内存或 Android 12 以下自动降到省电"
                        io.github.currencortex.music.data.settings.LyricsRenderQuality.FULL -> "模糊、光效、逐字动画全开"
                        io.github.currencortex.music.data.settings.LyricsRenderQuality.BALANCED -> "保留模糊与光效，关闭烟雾与粒子"
                        io.github.currencortex.music.data.settings.LyricsRenderQuality.POWER_SAVER -> "关闭模糊与动画，只保留逐行高亮"
                    })
            }
            if (settings.lyricsDisplay.style == LyricsStyle.APPLE_MUSIC) {
                SettingsDivider()
                MusicDestinationRow("Apple Music 自定义", { appleLyricsOpen = true },
                    Modifier.testTag("open_apple_lyrics_settings"), summary = "字号、间距、动画速度与光效")
            }
        } }
        item("bluetooth_lyrics") { SettingsSection("蓝牙歌词") {
            SettingsSwitch("显示蓝牙歌词", settings.bluetoothLyrics, vm::bluetoothLyrics,
                summary = "在系统媒体卡片、锁屏和蓝牙车机显示当前歌词，歌名与歌手显示在同一行",
                modifier = Modifier.testTag("bluetooth_lyrics"))
        } }
        item("lyricon_lyrics") { SettingsSection("词幕状态栏歌词") {
            SettingsSwitch("向词幕推送歌词", settings.lyriconStatusBar, vm::lyriconStatusBar,
                summary = "配合词幕（Lyricon）在状态栏显示逐字歌词；需安装词幕并启用模块",
                modifier = Modifier.testTag("lyricon_status_bar_lyrics"))
        } }
        item("transition") { SettingsSection("歌曲衔接") {
            Column(Modifier.testTag("playback_transition").semantics { selectableGroup() }) {
                modes.entries.forEachIndexed { index, (mode, title) ->
                    if (index > 0) SettingsDivider()
                    SettingsChoiceRow(title, settings.transitionMode == mode, { vm.transition(mode) },
                        Modifier.testTag(when (mode) {
                            MusicTransitionMode.OFF -> "transition_off"
                            MusicTransitionMode.SMART -> "smart_transition"
                            MusicTransitionMode.CROSSFADE -> "crossfade"
                        }))
                }
            }
            AnimatedVisibility(settings.transitionMode == MusicTransitionMode.CROSSFADE,
                enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                SettingsPreference("过渡时长", MusicTextFormat.valueWithUnit(seconds.roundToInt(), "秒"), footer = {
                    Slider(seconds, { seconds = it.roundToInt().toFloat() }, valueRange = 1f..12f,
                        onValueChangeFinished = { vm.crossfadeSeconds(seconds.roundToInt()) },
                        modifier = Modifier.fillMaxWidth().testTag("crossfade_duration").semantics {
                            setProgress { value ->
                                if (!value.isFinite()) false else {
                                    seconds = value.roundToInt().coerceIn(1, 12).toFloat()
                                    vm.crossfadeSeconds(seconds.roundToInt()); true
                                }
                            }
                        })
                })
            }
        } }
        item("background") { SettingsSection("播放行为") {
            SettingsSwitch("允许与其他应用同时播放", settings.allowConcurrentPlayback, vm::concurrentPlayback,
                summary = "允许音乐与其他应用的声音同时播放", modifier = Modifier.testTag("allow_concurrent_playback"))
            SettingsDivider()
            SettingsSwitch("恢复播放队列", settings.restoreQueue, vm::restore,
                summary = "重新打开应用时回到上次的播放位置", modifier = Modifier.testTag("restore_queue"))
            SettingsDivider()
            SettingsSwitch(
                title = stringResource(R.string.playback_autoplay_on_launch),
                checked = settings.autoplayOnLaunch,
                onCheckedChange = vm::autoplayOnLaunch,
                modifier = Modifier.testTag("autoplay_on_launch"),
                summary = stringResource(if (settings.restoreQueue) R.string.playback_autoplay_on_launch_summary
                    else R.string.playback_autoplay_requires_restore),
                enabled = settings.restoreQueue,
            )
            SettingsDivider()
            SettingsSwitch(
                title = stringResource(R.string.playback_auto_skip),
                checked = settings.autoSkipShortOrFailed,
                onCheckedChange = vm::autoSkipShortOrFailed,
                modifier = Modifier.testTag("auto_skip_short_or_failed"),
                summary = stringResource(R.string.playback_auto_skip_summary),
            )
            SettingsDivider()
            SettingsSwitch("播放页屏幕常亮", settings.playerKeepScreenOn, vm::playerKeepScreenOn,
                summary = "播放页播放时不自动息屏", modifier = Modifier.testTag("player_keep_screen_on"))
        } }
        item("notification_style") { SettingsSection("通知栏播放器") {
            Column(Modifier.testTag("notification_style_setting").semantics { selectableGroup() }) {
                NotificationPlayerStyle.entries.forEachIndexed { index, style ->
                    if (index > 0) SettingsDivider()
                    SettingsChoiceRow(
                        title = style.label,
                        selected = settings.notificationPlayerStyle == style,
                        onClick = { vm.notificationPlayerStyle(style) },
                        modifier = Modifier.testTag("notification_style_${style.name.lowercase()}"),
                        summary = if (style == NotificationPlayerStyle.CUSTOM) {
                            "折叠状态直接显示切歌与收藏按钮，展开后居中均分布局"
                        } else {
                            "使用系统原生媒体通知样式，适配控制中心与锁屏媒体控件"
                        },
                    )
                }
            }
        } }
        item("notification_favorite") { SettingsSection("通知栏收藏") {
            Column(Modifier.testTag("notification_favorite_mode_setting").semantics { selectableGroup() }) {
                NotificationFavoriteMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) SettingsDivider()
                    SettingsChoiceRow(
                        title = mode.label,
                        selected = settings.notificationFavoriteMode == mode,
                        onClick = { vm.notificationFavoriteMode(mode) },
                        modifier = Modifier.testTag("notification_favorite_mode_${mode.name.lowercase()}"),
                        summary = if (mode == NotificationFavoriteMode.SYNC_PLATFORM) {
                            "同步到网易云音乐、QQ 音乐、酷狗音乐、Navidrome 或 Emby，未绑定平台时回退到软件内收藏"
                        } else {
                            "仅保存在 CurrentMusicX 账号收藏中，不同步到第三方音乐平台"
                        },
                    )
                }
            }
        } }
        item("preload") { SettingsSection("预加载") {
            SettingsSwitch("预加载下一首", settings.preloadAudio, vm::preload, modifier = Modifier.testTag("preload_audio"))
            SettingsDivider()
            SettingsSwitch("允许计费网络预加载", settings.preloadMetered, vm::preloadMetered,
                summary = "包括移动网络，会额外消耗流量", enabled = settings.preloadAudio, modifier = Modifier.testTag("preload_metered"))
        } }
    }
    val available = when {
        isQq -> {
            val provider by vm.audioProvider.collectAsStateWithLifecycle()
            val sources by vm.lxSources.collectAsStateWithLifecycle()
            qqAudioQualities(provider, sources)
        }
        isKugou -> {
            val provider by vm.audioProvider.collectAsStateWithLifecycle()
            val sources by vm.lxSources.collectAsStateWithLifecycle()
            kugouAudioQualities(provider, sources)
        }
        isQishui -> {
            val provider by vm.audioProvider.collectAsStateWithLifecycle()
            val sources by vm.lxSources.collectAsStateWithLifecycle()
            qishuiLxAudioQualities(provider, sources)
        }
        isBilibili -> biliAudioQualities
        else -> null
    }
    if (mobileQualityOpen) AudioQualitySheet(settings.qualityFor(qualitySource), vm::mobileQuality,
        { mobileQualityOpen = false }, title = "移动网络播放音质", isQq = isQq, isKugou = isKugou,
        isQishui = isQishui, isBilibili = isBilibili, available = available)
    if (wirelessQualityOpen) AudioQualitySheet(settings.qualityFor(qualitySource, PlaybackNetworkKind.WIRELESS),
        vm::wirelessQuality, { wirelessQualityOpen = false }, title = "无线网络播放音质", isQq = isQq,
        isKugou = isKugou, isQishui = isQishui, isBilibili = isBilibili, available = available)
    if (downloadQualityOpen && !isBilibili) AudioQualitySheet(settings.downloadQualityFor(qualitySource), vm::downloadQuality,
        { downloadQualityOpen = false }, title = "下载音质", isQq = isQq, isKugou = isKugou,
        isQishui = isQishui, available = available)
    SettingsDialog(
        show = appleLyricsOpen,
        title = "Apple Music 歌词",
        onDismissRequest = { appleLyricsOpen = false },
        positiveText = "完成",
        onPositive = { appleLyricsOpen = false },
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
            .testTag("apple_lyrics_settings")) {
            LyricsSizeSlider(settings.lyricsFontSize, vm::lyricsFontSize)
            AppleMusicLyricsControls(settings.lyricsDisplay, vm::lyricsDisplay)
        }
    }
}
