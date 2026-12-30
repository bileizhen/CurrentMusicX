package io.github.currencortex.music.feature.player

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.lx.LxPlatform
import io.github.currencortex.music.data.lx.LxSourceInfo
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioProviderState
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.ui.component.MusicTextAction
import io.github.currencortex.music.ui.component.qualityFileSummary
import io.github.currencortex.music.ui.component.squircleDp
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.canonicalAudioQualityLevel
import io.github.currencortex.music.ui.component.MusicBottomSheet
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Quality is a requested level, never a claim about the stream returned by the provider. */
@Composable internal fun AudioQualitySheet(selected: AudioQuality, onSelect: (AudioQuality) -> Unit,
    onDismiss: () -> Unit, enabled: Boolean = true, title: String = "当前歌曲音质", onNetwork: (() -> Unit)? = null,
    onAccount: (() -> Unit)? = null,
    song: Song? = null, insights: SongInsightsRepository? = null,
    audioInfo: io.github.currencortex.music.core.media.AudioStreamInfo? = null, onRefresh: (() -> Unit)? = null,
    container: AppContainer? = null, onEffects: (() -> Unit)? = null,
    isQq: Boolean = song?.musicSource == MusicSource.QQ_MUSIC,
    isKugou: Boolean = song?.musicSource == MusicSource.KUGOU,
    isQishui: Boolean = song?.musicSource == MusicSource.QISHUI,
    isBilibili: Boolean = song?.musicSource == MusicSource.BILIBILI,
    available: Collection<AudioQuality>? = null, sourceSummary: String? = null) {
    var visible by remember { mutableStateOf(true) }
    var afterDismiss by remember { mutableStateOf<(() -> Unit)?>(null) }
    val dismiss by rememberUpdatedState(onDismiss)
    var songQualities by remember(song?.id, song?.musicSource, song?.directPlaybackOnly) { mutableStateOf<Set<AudioQuality>?>(null) }
    val isNetease = !isQq && !isKugou && !isQishui && !isBilibili && song?.musicSource == MusicSource.NETEASE
    val directOnly = song?.directPlaybackOnly == true
    val neteaseSession = if (container != null && isNetease) {
        container.neteaseSessions.state.collectAsStateWithLifecycle().value
    } else null
    val neteaseDirectProvider = if (container != null && isNetease) {
        directOnly || container.audioSettings.state.collectAsStateWithLifecycle().value.provider == AudioProvider.NETEASE
    } else false
    val qishuiAccount = if (container != null && isQishui) {
        container.qishui.state.collectAsStateWithLifecycle().value
    } else null
    val qishuiLoggedIn = qishuiAccount?.hasPlaybackSession == true
    val biliRevision = if (container != null && isBilibili) {
        container.biliSession.profileRevision.collectAsStateWithLifecycle().value
    } else 0L
    val biliLoggedIn = remember(container, isBilibili, biliRevision) { container?.biliSession?.loggedIn == true }
    val biliIsVip = remember(container, isBilibili, biliRevision) { container?.biliSession?.profile?.isVip == true }
    val biliCapabilities = remember(container, isBilibili, song, biliRevision, audioInfo) {
        if (isBilibili && song != null) container?.bilibili?.cachedAudioCapabilities(song) else null
    }
    val qishuiLxQualities = if (container != null && isQishui && !directOnly) {
        val access by container.audioSettings.state.collectAsStateWithLifecycle()
        val sources by container.lxSources.state.collectAsStateWithLifecycle()
        if (access.provider == AudioProvider.LX) qishuiLxAudioQualities(access, sources) else null
    } else null
    val nativeQualitiesEnabled = directOnly || qqNativeQualitiesEnabled(container)
    LaunchedEffect(isQq, isKugou, song?.id, song?.musicSource, container, nativeQualitiesEnabled) {
        songQualities = when {
            isQq && song != null && container != null && nativeQualitiesEnabled ->
                (appResult { container.qqMusic.qualities(song) } as? AppResult.Success)?.value?.takeIf { it.isNotEmpty() }
            isKugou && song != null && container != null && nativeQualitiesEnabled ->
                (appResult { container.kugou.qualities(song) } as? AppResult.Success)?.value?.takeIf { it.isNotEmpty() }
            else -> null
        }
    }
    val effectiveAvailable = available ?: when {
        isQq -> songQualities ?: available ?: if (directOnly) qqNativeQualities else qqAudioQualities(container)
        isKugou -> songQualities ?: available ?: if (directOnly) kugouNativeQualities else kugouAudioQualities(container)
        isQishui -> qishuiLxQualities ?: if (qishuiLoggedIn) qishuiAudioQualities else setOf(AudioQuality.STANDARD)
        isBilibili -> biliAudioQualities
        else -> null
    }
    LaunchedEffect(effectiveAvailable, selected, isKugou, isQishui) {
        if ((isKugou || isQishui) && effectiveAvailable != null &&
            selected != AudioQuality.AUTO && selected !in effectiveAvailable)
            onSelect(AudioQuality.AUTO)
    }
    MusicBottomSheet(show = visible, title = title,
        modifier = Modifier.testTag("audio_quality_sheet"),
        onDismissRequest = { visible = false },
        onDismissFinished = { dismiss(); afterDismiss?.invoke() }) {
        AudioQualityChoices(selected, { quality ->
            if (visible) {
                if (quality != selected) onSelect(quality)
                visible = false
            }
        }, enabled, onNetwork?.let { action -> { afterDismiss = action; visible = false } },
            available = effectiveAvailable, isQq = isQq, isKugou = isKugou, isQishui = isQishui,
            isBilibili = isBilibili, sourceSummary = sourceSummary, extraContent = {
            if (isQq && onEffects != null) {
                Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MusicTextAction("搭配音效 ›", {
                        afterDismiss = onEffects
                        visible = false
                    }, Modifier.testTag("qq_audio_effects"))
                    container?.let { app ->
                        MusicTextAction("账号与会员 ›", {
                            afterDismiss = { app.errorNotices.showMessage("会员与可用音质以 QQ 音乐账号页的实际状态为准") }
                            visible = false
                        }, Modifier.testTag("qq_audio_membership"))
                    }
                }
            }
            audioInfo?.let { info ->
                Text("实际播放 · ${info.summary}", Modifier.padding(4.dp).testTag("actual_audio_source"),
                    style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = "tnum, lnum, kern"),
                    color = COUITheme.colorScheme.labelPrimary)
                qishuiAccount?.authorizationError?.let { error ->
                    Text(error, Modifier.padding(4.dp).testTag("qishui_authorization_error"),
                        style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.error)
                }
                if (isQishui && selected != AudioQuality.AUTO && info.level.isNotBlank() &&
                    info.level != selected.value) {
                    Text("本曲暂未提供所选音质，已自动播放当前最高可用档位。",
                        Modifier.padding(4.dp).testTag("qishui_quality_fallback"),
                        style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                }
                if (shouldShowQqQualityFallbackNotice(isQq, selected, info)) {
                    Text("本曲暂未提供所选音质，已自动切换到可用档位。",
                        Modifier.padding(4.dp).testTag("qq_quality_fallback"),
                        style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                }
                biliQualityFallbackNotice(isBilibili, selected, info, biliLoggedIn, biliIsVip, biliCapabilities)?.let { notice ->
                    Text(notice, Modifier.padding(4.dp).testTag("bili_quality_fallback"),
                        style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                }
                neteasePlaybackNotice(
                    isNetease = isNetease,
                    directProvider = neteaseDirectProvider,
                    selected = selected,
                    info = info,
                    localLoggedIn = neteaseSession?.loggedIn == true,
                    localStale = neteaseSession?.stale == true,
                )?.let { notice ->
                    Text(notice, Modifier.padding(4.dp).testTag("netease_quality_notice"),
                        style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                }
                if (info.matched) Text("官方音源暂不可用，正在播放匹配音源。音质与版本以实际文件为准。",
                    Modifier.padding(4.dp),
                    style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            if (isNetease && onAccount != null && neteaseDirectProvider &&
                (audioInfo?.preview == true || neteaseSession?.loggedIn != true || neteaseSession?.stale == true)) {
                MusicTextAction("网易云账号 ›", { afterDismiss = onAccount; visible = false },
                    Modifier.testTag("netease_audio_login"))
            }
            if (isQishui && onAccount != null) {
                MusicTextAction("汽水登录授权 ›", { afterDismiss = onAccount; visible = false },
                    Modifier.testTag("qishui_audio_login"))
            }
            if (isBilibili && onAccount != null) {
                MusicTextAction("哔哩哔哩账号 ›", { afterDismiss = onAccount; visible = false },
                    Modifier.testTag("bili_audio_login"))
            }
            onRefresh?.let { refresh -> MusicTextAction("重新获取音源", { afterDismiss = refresh; visible = false }, Modifier.testTag("refresh_audio_source")) }
            if (visible && song != null && insights != null && NeteaseSongActionsRepository.songId(song) != null)
                SongQualityFileDetails(song, insights)
        })
    }
}

internal fun biliQualityFallbackNotice(
    isBilibili: Boolean,
    selected: AudioQuality,
    info: io.github.currencortex.music.core.media.AudioStreamInfo,
    loggedIn: Boolean,
    isVip: Boolean,
    capabilities: io.github.currencortex.music.core.alt.BiliPlayback.AudioCapabilities?,
): String? {
    if (!isBilibili || selected == AudioQuality.AUTO || info.level.isBlank() || info.level == selected.value) return null
    return when {
        selected == AudioQuality.DOLBY && capabilities?.videoHasDolby == true && !loggedIn ->
            "该视频支持杜比音频，登录哔哩哔哩大会员即可解锁，当前已自动切换到可用档位。"
        selected == AudioQuality.DOLBY && capabilities?.videoHasDolby == true && !isVip ->
            "该视频支持杜比音频，需哔哩哔哩大会员权限，当前已自动切换到可用档位。"
        selected == AudioQuality.DOLBY && capabilities?.videoHasDolby == true ->
            "该视频支持杜比音频，但当前未能获取到杜比音轨，请检查哔哩哔哩账号状态后重试，已自动切换到可用档位。"
        selected == AudioQuality.HIRES && capabilities?.videoHasHiRes == true && !loggedIn ->
            "该视频支持 Hi-Res 无损，登录哔哩哔哩大会员即可解锁，当前已自动切换到可用档位。"
        selected == AudioQuality.HIRES && capabilities?.videoHasHiRes == true && !isVip ->
            "该视频支持 Hi-Res 无损，需哔哩哔哩大会员权限，当前已自动切换到可用档位。"
        selected == AudioQuality.HIRES && capabilities?.videoHasHiRes == true ->
            "该视频支持 Hi-Res 无损，但当前未能获取到无损音轨，请检查哔哩哔哩账号状态后重试，已自动切换到可用档位。"
        else -> "本视频暂未提供所选音质，已自动切换到当前最高可用档位。"
    }
}

internal fun shouldShowQqQualityFallbackNotice(
    isQq: Boolean,
    selected: AudioQuality,
    info: io.github.currencortex.music.core.media.AudioStreamInfo,
): Boolean {
    if (!isQq || info.matched || selected == AudioQuality.AUTO || info.level.isBlank()) return false
    // Server sources name the same tiers differently, such as "master" for qq_master.
    val actual = canonicalAudioQualityLevel(info.level)
    return canonicalAudioQualityLevel(info.requestedLevel) == selected.value && actual != selected.value &&
        !(selected == AudioQuality.HIGHER && actual == AudioQuality.EXHIGH.value)
}

internal fun neteasePlaybackNotice(
    isNetease: Boolean,
    directProvider: Boolean,
    selected: AudioQuality,
    info: io.github.currencortex.music.core.media.AudioStreamInfo,
    localLoggedIn: Boolean,
    localStale: Boolean,
): String? {
    if (!isNetease || info.matched) return null
    if (info.preview) {
        return if (directProvider && (!localLoggedIn || localStale)) {
            "当前为网易云试听片段。平台直连播放 VIP 完整歌曲需在本机登录网易云账号。"
        } else {
            "当前为网易云试听片段，完整版需网易云相应会员或歌曲版权权限。"
        }
    }
    if (directProvider && selected in setOf(AudioQuality.VIVID, AudioQuality.DOLBY, AudioQuality.SKY) &&
        info.level.isNotBlank() && info.level != selected.value) {
        return "当前设备或歌曲暂不支持${selected.label}，已自动切换到当前最高可用档位。"
    }
    return null
}

@Composable private fun qqNativeQualitiesEnabled(container: AppContainer?): Boolean {
    if (container == null) return false
    val access by container.audioSettings.state.collectAsStateWithLifecycle()
    return access.provider != AudioProvider.LX
}

@Composable private fun qqAudioQualities(container: AppContainer?): Set<AudioQuality> {
    if (container == null) return qqNativeQualities
    val access by container.audioSettings.state.collectAsStateWithLifecycle()
    if (access.provider != AudioProvider.LX) return qqNativeQualities
    val sources by container.lxSources.state.collectAsStateWithLifecycle()
    return qqAudioQualities(access, sources)
}

internal val qishuiAudioQualities = linkedSetOf(
    AudioQuality.HIRES, AudioQuality.SKY, AudioQuality.LOSSLESS, AudioQuality.EXHIGH, AudioQuality.STANDARD,
)

private val biliQualityOrder = listOf(
    AudioQuality.DOLBY,
    AudioQuality.HIRES,
    AudioQuality.EXHIGH,
    AudioQuality.HIGHER,
    AudioQuality.STANDARD,
)
internal val biliAudioQualities = biliQualityOrder.toCollection(linkedSetOf())

private val qishuiQualityOrder = listOf(
    AudioQuality.SKY, AudioQuality.HIRES, AudioQuality.LOSSLESS, AudioQuality.EXHIGH, AudioQuality.STANDARD,
)

/** Qishui has no native LX qualities; take them from the selected script's `qishui` source. */
internal fun qishuiLxAudioQualities(access: AudioProviderState, sources: List<LxSourceInfo>): Set<AudioQuality> {
    if (access.provider != AudioProvider.LX) return qishuiAudioQualities
    val supported = sources.asSequence().filter { access.lxSmartSwitch || it.id == access.lxSourceId }
        .flatMap { it.qualities(LxPlatform.QISHUI).asSequence() }
        .mapNotNull { quality -> when (quality) {
            "128k" -> AudioQuality.STANDARD
            "320k" -> AudioQuality.EXHIGH
            "flac" -> AudioQuality.LOSSLESS
            "flac24bit", "hires", "master" -> AudioQuality.HIRES
            "atmos", "atmos_plus", "dolby" -> AudioQuality.SKY
            else -> null
        } }.toSet()
    val available = linkedSetOf<AudioQuality>()
    qishuiQualityOrder.forEach { if (it in supported) available += it }
    return available
}

private val qqQualityOrder = listOf(
    AudioQuality.DOLBY, AudioQuality.LOSSLESS, AudioQuality.EXHIGH, AudioQuality.STANDARD,
    AudioQuality.QQ_NAC, AudioQuality.QQ_MASTER, AudioQuality.QQ_SURROUND, AudioQuality.QQ_STUDIO,
    AudioQuality.HIRES, AudioQuality.QQ_DTS_X,
)
private val qqNativeQualities = qqQualityOrder.toCollection(linkedSetOf())

internal fun qqAudioQualities(access: AudioProviderState, sources: List<LxSourceInfo>): Set<AudioQuality> {
    if (access.provider != AudioProvider.LX) return qqNativeQualities
    val supported = sources.asSequence().filter { access.lxSmartSwitch || it.id == access.lxSourceId }
        .flatMap { it.qualities(LxPlatform.QQ_MUSIC).asSequence() }
        .mapNotNull { quality -> when (quality) {
            "128k" -> AudioQuality.STANDARD
            "320k" -> AudioQuality.EXHIGH
            "flac" -> AudioQuality.LOSSLESS
            "flac24bit", "hires" -> AudioQuality.HIRES
            "atmos" -> AudioQuality.QQ_STUDIO
            "atmos_plus" -> AudioQuality.QQ_SURROUND
            "master" -> AudioQuality.QQ_MASTER
            "nac" -> AudioQuality.QQ_NAC
            "dtsx" -> AudioQuality.QQ_DTS_X
            "dolby" -> AudioQuality.DOLBY
            else -> null
        } }.toSet()
    val available = linkedSetOf<AudioQuality>()
    qqQualityOrder.forEach { if (it in supported) available += it }
    return available
}

private val kugouQualityOrder = listOf(
    AudioQuality.KUGOU_VIPER_MASTER,
    AudioQuality.KUGOU_VIPER_CLEAR,
    AudioQuality.KUGOU_VIPER_ATMOS,
    AudioQuality.DOLBY,
    AudioQuality.HIRES,
    AudioQuality.LOSSLESS,
    AudioQuality.EXHIGH,
    AudioQuality.STANDARD,
)
private val kugouNativeQualities = kugouQualityOrder.toCollection(linkedSetOf())

@Composable private fun kugouAudioQualities(container: AppContainer?): Set<AudioQuality> {
    if (container == null) return kugouNativeQualities
    val access by container.audioSettings.state.collectAsStateWithLifecycle()
    if (access.provider != AudioProvider.LX) return kugouNativeQualities
    val sources by container.lxSources.state.collectAsStateWithLifecycle()
    return kugouAudioQualities(access, sources)
}

internal fun kugouAudioQualities(access: AudioProviderState, sources: List<LxSourceInfo>): Set<AudioQuality> {
    if (access.provider != AudioProvider.LX) return kugouNativeQualities
    val supported = sources.asSequence().filter { access.lxSmartSwitch || it.id == access.lxSourceId }
        .flatMap { it.qualities(LxPlatform.KUGOU).asSequence() }
        .mapNotNull { quality -> when (quality) {
            "128k" -> AudioQuality.STANDARD
            "320k" -> AudioQuality.EXHIGH
            "flac" -> AudioQuality.LOSSLESS
            "flac24bit", "hires", "master", "atmos", "atmos_plus" -> AudioQuality.HIRES
            "dolby" -> AudioQuality.DOLBY
            else -> null
        } }.toSet()
    val available = linkedSetOf<AudioQuality>()
    kugouQualityOrder.forEach { if (it in supported) available += it }
    return available.ifEmpty { kugouNativeQualities }
}

@Composable internal fun AudioQualityChoices(selected: AudioQuality, onSelect: (AudioQuality) -> Unit,
    enabled: Boolean = true, onNetwork: (() -> Unit)? = null, modifier: Modifier = Modifier,
    available: Collection<AudioQuality>? = null, isQq: Boolean = false, isKugou: Boolean = false,
    isQishui: Boolean = false, isBilibili: Boolean = false, sourceSummary: String? = null,
    extraContent: @Composable () -> Unit = {}) {
    val colors = COUITheme.colorScheme
    val regularOptions = (available ?: listOf(AudioQuality.VIVID, AudioQuality.DOLBY, AudioQuality.JYEFFECT,
        AudioQuality.HIRES, AudioQuality.LOSSLESS, AudioQuality.EXHIGH, AudioQuality.HIGHER, AudioQuality.STANDARD))
        .filter { it != AudioQuality.AUTO }
    val qqOptions = qqQualityOrder.filter { it in regularOptions }
    val qqFeaturedOptions = listOf(AudioQuality.QQ_SURROUND, AudioQuality.QQ_MASTER)
        .filter { it in regularOptions }
    val kugouOptions = kugouQualityOrder.filter { it in regularOptions }
    val kugouFeaturedOptions = listOf(
        AudioQuality.KUGOU_VIPER_MASTER,
        AudioQuality.KUGOU_VIPER_CLEAR,
        AudioQuality.KUGOU_VIPER_ATMOS,
    ).filter { it in regularOptions }
    val biliOptions = biliQualityOrder.filter { it in regularOptions }
    val biliFeaturedOptions = listOf(AudioQuality.DOLBY, AudioQuality.HIRES)
        .filter { it in regularOptions }
    // This is a fixed, short list. Compose it before the native entrance starts instead of
    // subcomposing every text row during the first animated layout pass.
    // Let the native sheet supply the available screen height. Keep the safe-area spacing
    // inside the scroll content rather than reserving a fixed footer below its viewport.
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("quality_choices")
        .navigationBarsPadding().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        run {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("已选 · ${selected.qualityLabel(isQq, isKugou, isQishui, isBilibili)}", Modifier.weight(1f),
                    style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                onNetwork?.let { action -> Text("网络与播放 ›", Modifier.heightIn(min = 48.dp).testTag("quality_network_settings")
                    .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = action)
                    .padding(horizontal = 8.dp, vertical = 14.dp), style = MusicTheme.typography.actionLink, color = colors.primary) }
            }
        }
        sourceSummary?.let {
            Text("播放来源 · $it", Modifier.fillMaxWidth().padding(bottom = 4.dp)
                .testTag("current_playback_source"),
                style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = "tnum, lnum, kern"),
                color = colors.labelSecondaryVariant)
        }
        if (available == null) run {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FeaturedQuality(AudioQuality.SKY, selected, enabled, onSelect, false, false, Modifier.weight(1f).fillMaxHeight(), isQishui = isQishui)
                FeaturedQuality(AudioQuality.JYMASTER, selected, enabled, onSelect, false, false, Modifier.weight(1f).fillMaxHeight(), isQishui = isQishui)
            }
        } else if (isQq && qqFeaturedOptions.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                qqFeaturedOptions.forEach { quality ->
                    FeaturedQuality(quality, selected, enabled, onSelect, true, false, Modifier.weight(1f).fillMaxHeight(), isQishui = isQishui)
                }
            }
        } else if (isKugou && kugouFeaturedOptions.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(if (kugouFeaturedOptions.size >= 3) 8.dp else 12.dp)) {
                val compact = kugouFeaturedOptions.size >= 3
                kugouFeaturedOptions.forEach { quality ->
                    FeaturedQuality(quality, selected, enabled, onSelect, false, true, Modifier.weight(1f).fillMaxHeight(), compact = compact, isQishui = isQishui)
                }
            }
        } else if (isBilibili && biliFeaturedOptions.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                biliFeaturedOptions.forEach { quality ->
                    FeaturedQuality(quality, selected, enabled, onSelect, false, false, Modifier.weight(1f).fillMaxHeight(), isBilibili = true)
                }
            }
        }
        val rowOptions = when {
            isQq -> qqOptions.filter { it !in qqFeaturedOptions }
            isKugou -> kugouOptions.filter { it !in kugouFeaturedOptions }
            isBilibili -> biliOptions.filter { it !in biliFeaturedOptions }
            else -> regularOptions
        }
        if (isQishui) QualityRow(AudioQuality.AUTO, selected, enabled, onSelect, isQq, isKugou, isQishui = true)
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
                Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).padding(horizontal = 4.dp, vertical = 8.dp).testTag("quality_note"),
                style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
        }
        extraContent()
    }
}

@Composable private fun SongQualityFileDetails(song: Song, repository: SongInsightsRepository) {
    val owner = song to repository.session()
    var response by remember(owner) { mutableStateOf<AppResult<List<SongQualityInfo>>?>(null) }
    var retry by remember(owner) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(owner, retry, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            response = null
            response = appResult { repository.qualities(song) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = MusicTypographySpacing.InnerGapLoose, bottom = 4.dp).testTag("song_quality_files"),
        verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.SectionGapBelow)) {
        Text("歌曲文件资料", style = MusicTheme.typography.subsectionTitle, color = COUITheme.colorScheme.labelPrimary)
        when (val result = response) {
            null -> Text("正在加载…", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
            is AppResult.Failure -> MusicTextAction("${if (result.status == 404) "当前服务器暂不支持" else result.message} · 重试",
                { retry++ }, Modifier.testTag("song_quality_files_retry"))
            is AppResult.Success -> {
                if (result.value.isEmpty()) Text("暂无文件资料", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                result.value.forEach { file ->
                    Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                        Text(file.label.ifBlank { file.level }, style = MusicTheme.typography.trackTitleCompact, color = COUITheme.colorScheme.labelPrimary)
                        Text(qualityFileSummary(file.br, file.size, file.sr), style = MusicTheme.typography.numericCounter,
                            color = COUITheme.colorScheme.labelSecondaryVariant)
                        file.variants.forEach { variant ->
                            Text("${variant.immerseType.ifBlank { "音质变体" }} · ${qualityFileSummary(variant.br, variant.size, variant.sr)}",
                                style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun FeaturedQuality(quality: AudioQuality, selected: AudioQuality, enabled: Boolean,
    onSelect: (AudioQuality) -> Unit, isQq: Boolean, isKugou: Boolean, modifier: Modifier, compact: Boolean = false,
    isQishui: Boolean = false, isBilibili: Boolean = false) {
    val colors = COUITheme.colorScheme
    val active = selected == quality
    val shape = squircleDp(if (compact) 18.dp else 22.dp)
    val badge = when (quality) {
        AudioQuality.SKY, AudioQuality.QQ_SURROUND -> "SURROUND"
        AudioQuality.DOLBY -> "DOLBY"
        AudioQuality.HIRES -> "HI-RES"
        AudioQuality.KUGOU_VIPER_ATMOS -> "ATMOS"
        AudioQuality.KUGOU_VIPER_CLEAR -> MusicTextFormat.valueWithUnit(96, "kHz")
        AudioQuality.KUGOU_VIPER_MASTER -> MusicTextFormat.valueWithUnit(192, "kHz")
        else -> "MASTER"
    }
    Column(modifier.qualityClick(quality, active, enabled) { onSelect(quality) }
        .background(colors.primary.copy(alpha = if (active) .16f else .07f), shape)
        .border(1.dp, if (active) colors.primary.copy(alpha = .6f) else Color.Transparent, shape)
        .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 12.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) MusicTypographySpacing.InnerGapDefault else 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(badge,
                Modifier.weight(1f), style = MusicTheme.typography.badgeMicro, color = colors.primary)
            QualityCheck(active)
        }
        Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
        Text(quality.qualityLabel(isQq, isKugou, isQishui, isBilibili),
            style = if (compact) MusicTheme.typography.cardTitle else MusicTheme.typography.subsectionTitle,
            color = colors.labelPrimary, maxLines = 2)
        Text(quality.description(isQq, isKugou, isQishui, isBilibili),
            style = if (compact) MusicTheme.typography.wideHeaderMeta else MusicTheme.typography.trackSubtitle,
            color = colors.labelSecondaryVariant, maxLines = 2)
    }
}

@Composable private fun QualityRow(quality: AudioQuality, selected: AudioQuality, enabled: Boolean,
    onSelect: (AudioQuality) -> Unit, isQq: Boolean, isKugou: Boolean, isQishui: Boolean = false,
    isBilibili: Boolean = false) {
    val colors = COUITheme.colorScheme
    val active = quality == selected
    Row(Modifier.fillMaxWidth().qualityClick(quality, active, enabled) { onSelect(quality) }
        .background(if (active) colors.primary.copy(alpha = .08f) else Color.Transparent, squircleDp(18.dp))
        .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(colors.primary.copy(alpha = .08f), CircleShape),
            contentAlignment = Alignment.Center) {
            Text(quality.shortName(),
                style = if (quality == AudioQuality.QQ_DTS_X) MusicTheme.typography.badgeMicro else MusicTheme.typography.chipLabel,
                color = colors.primary, maxLines = 1)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(quality.qualityLabel(isQq, isKugou, isQishui, isBilibili),
                style = MusicTheme.typography.trackTitle, color = colors.labelPrimary)
            Text(quality.description(isQq, isKugou, isQishui, isBilibili),
                style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant)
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
    }.clickable(enabled = enabled, role = Role.RadioButton, interactionSource = interaction, indication = null, onClick = onClick)
        .semantics { selected = active }
}

@Composable private fun QualityCheck(active: Boolean) {
    val colors = COUITheme.colorScheme
    Box(Modifier.size(24.dp).background(if (active) colors.primary else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
        if (active) Image(io.github.currencortex.music.ui.component.MusicIcons.Check, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(colors.labelOnColor))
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
        AudioQuality.EXHIGH -> "${MusicTextFormat.valueWithUnit(192, "kbps")} 高码率 AAC 音轨"
        AudioQuality.HIGHER -> "${MusicTextFormat.valueWithUnit(132, "kbps")} 均衡音质，兼顾清晰度与流量"
        AudioQuality.STANDARD -> "${MusicTextFormat.valueWithUnit(64, "kbps")} 流畅音质，更省流量"
        else -> "哔哩哔哩音频档位"
    }
    if (qishui) return when (this) {
        AudioQuality.AUTO -> "按歌曲与账号可用范围选择最高音质"
        AudioQuality.HIRES -> "${MusicTextFormat.valueWithUnit(24, "位")}高解析音源，需歌曲与 SVIP 权限支持"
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
    AudioQuality.EXHIGH -> if (qqMusic || kugou) "${MusicTextFormat.valueWithUnit(320, "kbps")} 高品质音源" else "清晰细腻，兼顾音质与流量"
    AudioQuality.HIGHER -> "较高码率，兼顾清晰度与流量"
    AudioQuality.STANDARD -> "均衡音质，更省流量"
    else -> "优先请求可用的最高音质"
    }
}
