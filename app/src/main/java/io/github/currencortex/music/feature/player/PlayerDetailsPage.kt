package io.github.currencortex.music.feature.player

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.AudioStreamInfo
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.engine.AudioDiagnosticsSnapshot
import io.github.currencortex.music.core.media.engine.BitPerfectEvidence
import io.github.currencortex.music.data.library.favoriteAlbum
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.library.FavoriteAlbumAction
import io.github.currencortex.music.feature.lyrics.data.LyricsLoadChannel
import io.github.currencortex.music.feature.lyrics.model.displayFormatLabel
import io.github.currencortex.music.ui.component.MusicCover
import io.github.currencortex.music.ui.component.MusicDestinationRow
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.musicSourceLabelRes
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerDetailsPage(
    vm: PlayerViewModel,
    song: Song?,
    displayedQuality: String,
    navigation: PlayerSongNavigation,
    aiEnabled: Boolean,
    onAi: () -> Unit,
    onOpenQuality: (() -> Unit)?,
    onOpenLyricsManagement: (() -> Unit)?,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
) {
    val container = vm.container
    val colors = COUITheme.colorScheme
    val state by vm.state.collectAsStateWithLifecycle()
    val lyrics by vm.lyrics.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val diagnostics by container.audioDiagnostics.state.collectAsStateWithLifecycle()
    val lxSources by container.lxSources.state.collectAsStateWithLifecycle()
    val audioSettings by container.audioSettings.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val activeTrack = song != null && state.song == song
    val audioInfo = state.audioInfo?.takeIf { activeTrack && !song.video }
    val activeDiagnostics = diagnostics.takeIf { activeTrack && !song.video } ?: AudioDiagnosticsSnapshot()
    val platformLabel = musicSourceLabelRes(song?.musicSource)?.let { stringResource(it) }
    val effectiveDurationMs = when {
        activeTrack && state.durationMs > 0L -> state.durationMs
        song != null && song.durationMs > 0L -> song.durationMs
        else -> 0L
    }
    val durationLabel = formatTrackDuration(effectiveDurationMs)
    val canChangeQuality = song != null && !song.video && !song.privateLibrary && state.mode == PlayerMode.LOCAL && onOpenQuality != null

    val codecBadge = formatAudioCodecBadge(
        mimeType = activeDiagnostics.inputMimeType,
        rawFormat = audioInfo?.format?.ifBlank { song?.navidrome?.format ?: song?.emby?.format },
    )
    val streamStatus = formatStreamStatusLabel(
        song = song,
        audioInfo = audioInfo,
        resolving = activeTrack && state.resolving,
        audioFullyCached = activeTrack && state.audioFullyCached,
    )
    val channels = activeDiagnostics.source.channels
        ?: activeDiagnostics.decoded.channels
        ?: audioInfo?.channels?.takeIf { it > 0 }
        ?: song?.navidrome?.channels?.takeIf { it > 0 }
        ?: song?.emby?.channels?.takeIf { it > 0 }
    val channelLabel = formatChannelLabel(channels)
    val sampleRateHz = activeDiagnostics.source.sampleRate
        ?: activeDiagnostics.decoded.sampleRate
        ?: audioInfo?.sampleRate?.takeIf { it > 0 }
        ?: song?.navidrome?.sampleRate?.takeIf { it > 0 }
        ?: song?.emby?.sampleRate?.takeIf { it > 0 }
    val sampleRateText = formatSampleRateKhz(sampleRateHz)
    val bitDepth = audioInfo?.bits?.takeIf { it > 0 } ?: activeDiagnostics.source.bitDepth
    val bitrateText = formatBitrateKbps(
        rawBitrate = audioInfo?.bitrate?.takeIf { it > 0L } ?: activeDiagnostics.inputBitrate,
        fileSizeBytes = audioInfo?.size ?: 0L,
        durationMs = effectiveDurationMs,
    )
    val decoderOutput = formatDecoderOutput(activeDiagnostics.decoderName, activeDiagnostics.hardwareDecoder)
        ?: if (activeTrack && (state.resolving || state.loading)) "等待解码…" else null
    val audioOutputSummary = formatAudioOutputSummary(activeDiagnostics)

    val songId = song?.let(::songPlatformId)
    var copiedId by remember(songId) { mutableStateOf(false) }
    LaunchedEffect(copiedId) {
        if (copiedId) {
            delay(1_500)
            copiedId = false
        }
    }
    val copySongId: () -> Unit = {
        songId?.let { id ->
            val manager = context.getSystemService(ClipboardManager::class.java)
            manager?.setPrimaryClip(ClipData.newPlainText("歌曲 ID", id))
            copiedId = true
            container.errorNotices.showMessage("已复制歌曲 ID")
        }
    }

    val resolveChannel = song?.let { formatResolveChannel(it, audioInfo, activeTrack && state.resolving) }
    val sourcePlugin = when {
        audioInfo?.lxSourceId != null -> lxSources.firstOrNull { it.id == audioInfo.lxSourceId }?.name?.ifBlank { "落雪音源" } ?: "落雪音源"
        audioInfo?.provider == AudioProvider.SERVER -> audioSettings.serverSource?.name?.takeIf(String::isNotBlank)
        else -> null
    }
    val sourcePluginLabel = if (audioInfo?.provider == AudioProvider.SERVER) "音源服务" else "来源插件"
    val matchPlatform = audioInfo?.matchSource?.takeIf(String::isNotBlank)?.let(::formatMatchPlatform)
    val cacheTag = if (audioInfo?.fromCache == true && !audioInfo.fromDownload) "已缓存" else null
    val resolveTimeLabel = audioInfo?.resolveTimeMs?.let { MusicTextFormat.valueWithUnit(it, "ms") }
    val fileSizeLabel = audioInfo?.size?.let(::formatFileSizeMb)

    val lyricsMatch = lyrics.matches(song)
    val lyricsLoading = lyricsMatch && lyrics.loading
    val lyricsDoc = lyrics.document.takeIf { lyricsMatch }
    val lyricsLinesCount = lyricsDoc?.lines?.size ?: 0
    val lyricsTimingBadge = when {
        lyricsDoc == null || lyricsLinesCount == 0 -> null
        lyricsDoc.metadata.instrumental == true -> "纯音乐"
        lyricsDoc.hasWordTiming -> "逐字"
        else -> "逐行"
    }
    val lyricsFormatBadge = lyricsDoc?.takeIf { lyricsLinesCount > 0 }?.displayFormatLabel()
    val lyricsChannelText = when {
        song == null || song.video -> null
        lyricsLoading -> "加载中…"
        lyricsMatch && lyricsLinesCount > 0 -> lyrics.channel?.label ?: LyricsLoadChannel.ONLINE.label
        else -> null
    }
    val lyricsOriginText = when {
        song == null || song.video -> "暂无歌词"
        lyricsLoading -> "正在读取歌词…"
        lyricsMatch && lyricsLinesCount > 0 -> lyrics.origin?.label?.takeIf(String::isNotBlank)
            ?: lyricsDoc?.metadata?.source?.takeIf(String::isNotBlank)
            ?: platformLabel
            ?: "默认来源"
        else -> lyrics.error?.takeIf { lyricsMatch } ?: "暂无歌词"
    }
    val lyricsCountText = when {
        song == null || song.video || lyricsLoading -> null
        lyricsLinesCount > 0 -> MusicTextFormat.valueWithUnit(lyricsLinesCount, "行")
        else -> null
    }
    val lyricsTotalOffsetMs = if (lyricsMatch) settings.lyricsOffsetMs - lyrics.songOffsetMs else 0L

    BoxWithConstraints(modifier.fillMaxSize()) {
        SpringLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (embedded) Modifier
                    else Modifier
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(start = maxWidth * (1f - SIDE_TRAVEL))
                )
                .testTag("player_side_scroll"),
            contentPadding = if (embedded) {
                PaddingValues(top = 4.dp, bottom = 20.dp)
            } else {
                PaddingValues(start = 12.dp, end = 20.dp, top = 24.dp, bottom = 28.dp)
            },
            verticalArrangement = Arrangement.spacedBy(if (embedded) 16.dp else MusicTypographySpacing.GroupGap),
        ) {
            if (!embedded) {
                item(key = "title") {
                    Text("歌曲详情", style = MusicTheme.typography.pageTitle, color = colors.labelPrimary)
                }
            }

            item(key = "track_card") {
                val favoriteAlbum = remember(song) { song?.favoriteAlbum() }
                Card {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            MusicCover(song?.cover.orEmpty(), Modifier.size(64.dp), pixels = 200)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault),
                            ) {
                                Text(
                                    text = song?.name ?: "还没有选择歌曲",
                                    style = MusicTheme.typography.sectionTitle,
                                    color = colors.labelPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = MusicTextFormat.joinMetadata(
                                    platformLabel,
                                    durationLabel?.let { "时长 $it" },
                                )
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        color = colors.labelSecondaryVariant,
                                        style = MusicTheme.typography.numericCounter,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (song != null && !song.video) {
                                    val tags = listOfNotNull(
                                        displayedQuality.takeIf(String::isNotBlank),
                                        codecBadge,
                                        channelLabel,
                                    )
                                    if (tags.isNotEmpty()) {
                                        FlowRow(
                                            modifier = Modifier.padding(top = 2.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            tags.forEachIndexed { index, tag ->
                                                DetailsTagPill(
                                                    text = tag,
                                                    emphasized = index == 0,
                                                    onClick = if (index == 0 && canChangeQuality) onOpenQuality else null,
                                                    modifier = if (index == 0) Modifier.testTag("player_details_quality_badge") else Modifier,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (song != null) {
                            DetailsHairline()
                            MusicDestinationRow(
                                title = "歌手",
                                onClick = { navigation.openArtists(false) },
                                summary = song.artists.ifBlank { "暂无歌手信息" },
                                enabled = navigation.artistsEnabled,
                                modifier = Modifier.testTag("side_open_artist"),
                            )
                            DetailsHairline(Modifier.padding(horizontal = 16.dp))
                            MusicDestinationRow(
                                title = "专辑",
                                onClick = navigation.openAlbum,
                                summary = if (navigation.albumLoading) "正在查找专辑…" else song.album.ifBlank { "暂无专辑信息" },
                                enabled = navigation.albumEnabled && !navigation.albumLoading,
                                modifier = Modifier.testTag("side_open_album"),
                            )
                            if (favoriteAlbum != null) {
                                DetailsHairline(Modifier.padding(horizontal = 16.dp))
                                FavoriteAlbumAction(container, favoriteAlbum)
                            }
                        }
                    }
                }
            }

            if (song != null && !song.video) {
                item(key = "audio_pipeline") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailsSectionTitle(
                            title = "音频链路",
                            action = if (canChangeQuality) "切换音质 ›" else null,
                            onAction = onOpenQuality,
                        )
                        Card(Modifier.testTag("player_details_audio_card")) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = streamStatus,
                                        modifier = Modifier.weight(1f),
                                        style = MusicTheme.typography.trackTitle,
                                        color = colors.labelPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (fileSizeLabel != null) {
                                        Text(
                                            text = fileSizeLabel,
                                            style = MusicTheme.typography.numericCounter,
                                            color = colors.labelSecondaryVariant,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    DetailsMetricTile(
                                        label = "采样率",
                                        value = sampleRateText ?: "—",
                                        unit = if (sampleRateText != null) "kHz" else null,
                                        modifier = Modifier.weight(1f),
                                    )
                                    DetailsMetricTile(
                                        label = "位深",
                                        value = bitDepth?.toString() ?: "—",
                                        unit = if (bitDepth != null) "bit" else null,
                                        modifier = Modifier.weight(1f),
                                    )
                                    DetailsMetricTile(
                                        label = "比特率",
                                        value = bitrateText ?: "—",
                                        unit = if (bitrateText != null) "kbps" else null,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                DetailsHairline()
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    DetailsInfoRow(
                                        label = "解码输出",
                                        value = decoderOutput ?: "—",
                                        modifier = Modifier.testTag("player_details_decoder"),
                                    )
                                    if (audioOutputSummary != null) {
                                        DetailsInfoRow(
                                            label = "音频输出",
                                            value = audioOutputSummary,
                                            modifier = Modifier.testTag("player_details_output"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "source_section") {
                    val rows = buildList<Pair<String, String>> {
                        platformLabel?.let { add("平台" to it) }
                        resolveChannel?.let { add("取链渠道" to it) }
                        sourcePlugin?.let { add(sourcePluginLabel to it) }
                        matchPlatform?.let { add("换源平台" to it) }
                        cacheTag?.let { add("缓存状态" to it) }
                        resolveTimeLabel?.let { add("取链耗时" to it) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailsSectionTitle("来源与取链")
                        Card(Modifier.testTag("player_details_source_card")) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
                                var hasPrevious = false
                                rows.forEach { (label, value) ->
                                    if (hasPrevious) DetailsHairline()
                                    DetailsInfoRow(label, value, Modifier.padding(vertical = 11.dp))
                                    hasPrevious = true
                                    if (label == "平台" && songId != null) {
                                        DetailsHairline()
                                        DetailsCopyableInfoRow(
                                            label = "歌曲 ID",
                                            value = songId,
                                            copied = copiedId,
                                            onCopy = copySongId,
                                            modifier = Modifier.testTag("player_details_song_id"),
                                        )
                                    }
                                }
                                if (platformLabel == null && songId != null) {
                                    if (hasPrevious) DetailsHairline()
                                    DetailsCopyableInfoRow(
                                        label = "歌曲 ID",
                                        value = songId,
                                        copied = copiedId,
                                        onCopy = copySongId,
                                        modifier = Modifier.testTag("player_details_song_id"),
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "lyrics_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailsSectionTitle(
                            title = "歌词",
                            action = if (onOpenLyricsManagement != null) "管理 ›" else null,
                            onAction = onOpenLyricsManagement,
                        )
                        Card(Modifier.testTag("player_details_lyrics_card")) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (onOpenLyricsManagement != null) {
                                            Modifier.clickable(role = Role.Button, onClick = onOpenLyricsManagement)
                                        } else Modifier
                                    )
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight),
                                    ) {
                                        Text(
                                            text = lyricsOriginText,
                                            style = MusicTheme.typography.trackTitle,
                                            color = colors.labelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val sub = MusicTextFormat.joinMetadata(lyricsChannelText, lyricsCountText)
                                        if (sub.isNotBlank()) {
                                            Text(
                                                text = sub,
                                                style = MusicTheme.typography.numericCounter,
                                                color = colors.labelSecondaryVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (lyricsTimingBadge != null || lyricsFormatBadge != null) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            lyricsTimingBadge?.let { DetailsTagPill(it, emphasized = true) }
                                            lyricsFormatBadge?.let { DetailsTagPill(it) }
                                        }
                                    }
                                }
                                if (lyricsTotalOffsetMs != 0L) {
                                    DetailsHairline()
                                    val sign = if (lyricsTotalOffsetMs > 0L) "+" else "${MusicTextFormat.MINUS_SIGN}"
                                    DetailsInfoRow("时间偏移", MusicTextFormat.valueWithUnit("$sign${kotlin.math.abs(lyricsTotalOffsetMs)}", "ms"))
                                }
                            }
                        }
                    }
                }
            }

            if (song != null) {
                item(key = "more_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailsSectionTitle("更多")
                        Card(Modifier.testTag("player_details_actions_card")) {
                            Column {
                                MusicDestinationRow(
                                    title = "歌曲 AI 解读",
                                    onClick = onAi,
                                    enabled = aiEnabled,
                                    summary = if (aiEnabled) "创作背景 · 歌词含义" else "当前歌曲暂不支持 AI 解读",
                                    modifier = Modifier.testTag("side_open_ai"),
                                )
                                DetailsHairline(Modifier.padding(horizontal = 16.dp))
                                MusicDestinationRow(
                                    title = "艺人百科",
                                    onClick = { navigation.openArtists(true) },
                                    enabled = navigation.artistsEnabled,
                                    summary = if (playerArtistLinks(song).isNotEmpty()) "艺人简介 · 音乐经历" else "搜索歌手后查看资料",
                                    modifier = Modifier.testTag("side_open_biography"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsSectionTitle(
    title: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = COUITheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MusicTheme.typography.actionLink,
            color = colors.labelSecondaryVariant,
        )
        if (action != null && onAction != null) {
            Text(
                text = action,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                style = MusicTheme.typography.chipLabel,
                color = colors.labelSecondaryVariant,
            )
        }
    }
}

@Composable
private fun DetailsTagPill(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = COUITheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.labelPrimary.copy(alpha = if (emphasized) .11f else .065f))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (emphasized) colors.labelPrimary else colors.labelSecondaryVariant,
            style = MusicTheme.typography.navLabel,
            maxLines = 1,
        )
    }
}

@Composable
private fun DetailsMetricTile(
    label: String,
    value: String,
    unit: String?,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.labelPrimary.copy(alpha = .045f))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight),
    ) {
        Text(
            text = label,
            style = MusicTheme.typography.wideHeaderMeta,
            color = colors.labelSecondaryVariant,
            maxLines = 1,
        )
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                modifier = Modifier.weight(1f, fill = false),
                style = MusicTheme.typography.numericRank,
                color = colors.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (unit != null) {
                Text(
                    text = unit,
                    modifier = Modifier.padding(bottom = 1.dp),
                    style = MusicTheme.typography.wideHeaderMeta,
                    color = colors.labelSecondaryVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DetailsHairline(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(0.7.dp)
            .background(COUITheme.colorScheme.labelPrimary.copy(alpha = .07f)),
    )
}

@Composable
private fun DetailsInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            color = colors.labelSecondaryVariant,
            style = MusicTheme.typography.bodyCompact,
            maxLines = 1,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            style = MusicTheme.typography.bodyCompact.copy(
                textAlign = TextAlign.End,
                fontFeatureSettings = "tnum, lnum, kern",
            ),
            color = colors.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailsCopyableInfoRow(
    label: String,
    value: String,
    copied: Boolean,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onCopy)
            .semantics { contentDescription = "复制$label：$value" }
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            color = colors.labelSecondaryVariant,
            style = MusicTheme.typography.bodyCompact,
            maxLines = 1,
        )
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        ) {
            Text(
                text = value,
                modifier = Modifier.weight(1f, fill = false),
                style = MusicTheme.typography.codeInline.copy(textAlign = TextAlign.End),
                color = colors.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = if (copied) MusicIcons.Check else MusicIcons.Copy,
                contentDescription = "复制",
                modifier = Modifier.size(14.dp),
                tint = if (copied) colors.labelPrimary else colors.labelSecondaryVariant,
            )
        }
    }
}

internal fun formatAudioCodecBadge(mimeType: String?, rawFormat: String?): String? {
    val mime = mimeType?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val raw = rawFormat?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val fromMime = when {
        mime.isBlank() -> null
        mime == "audio/mpeg" || mime == "audio/mp3" -> "MP3"
        mime == "audio/flac" -> "FLAC"
        mime == "audio/alac" -> "ALAC"
        mime == "audio/mp4a-latm" || mime == "audio/aac" -> "AAC"
        mime == "audio/mp4" -> if (raw == "alac") "ALAC" else "M4A"
        mime == "audio/vorbis" -> "OGG"
        mime == "audio/opus" -> "OPUS"
        mime == "audio/eac3-joc" -> "ATMOS"
        mime == "audio/eac3" -> "DD+"
        mime == "audio/ac3" -> "AC-3"
        mime == "audio/ac4" -> "AC-4"
        mime.startsWith("audio/vnd.dts.uhd") || mime.startsWith("audio/vnd.dts.hd") -> "DTS:X"
        mime.startsWith("audio/vnd.dts") -> "DTS"
        mime == "audio/wav" || mime == "audio/x-wav" -> "WAV"
        mime == "audio/raw" -> if (raw == "wav") "WAV" else "PCM"
        mime == "audio/x-ape" -> "APE"
        mime == "audio/x-ms-wma" -> "WMA"
        else -> null
    }
    if (fromMime != null) return fromMime
    if (raw.isBlank()) return null
    return when (raw) {
        "eac3", "ec3" -> "DD+"
        "eac3_joc", "atmos" -> "ATMOS"
        "ac3" -> "AC-3"
        "ac4" -> "AC-4"
        "aac_lc", "he_aac", "mp4a" -> "AAC"
        "vorbis" -> "OGG"
        else -> raw.uppercase(Locale.ROOT).take(8)
    }
}

internal fun formatSampleRateKhz(sampleRateHz: Int?): String? {
    if (sampleRateHz == null || sampleRateHz <= 0) return null
    if (sampleRateHz % 1000 == 0) return (sampleRateHz / 1000).toString()
    val formatted = String.format(Locale.ROOT, "%.1f", sampleRateHz / 1000.0)
    return formatted.removeSuffix(".0")
}

internal fun formatBitrateKbps(rawBitrate: Long?, fileSizeBytes: Long = 0L, durationMs: Long = 0L): String? {
    if (rawBitrate != null && rawBitrate > 0L) {
        val kbps = if (rawBitrate >= 10_000L) (rawBitrate + 500L) / 1000L else rawBitrate
        if (kbps > 0L) return kbps.toString()
    }
    if (fileSizeBytes > 0L && durationMs >= 1_000L) {
        val estimated = (fileSizeBytes * 8L) / durationMs
        if (estimated in 16L..30_000L) return estimated.toString()
    }
    return null
}

internal fun formatChannelLabel(channels: Int?): String? = when (channels) {
    null -> null
    1 -> "单声道"
    2 -> "立体声"
    4 -> "四声道"
    6 -> "5.1 声道"
    8 -> "7.1 声道"
    12 -> "7.1.4 声道"
    16 -> "9.1.6 声道"
    in 3..32 -> "$channels 声道"
    else -> null
}

internal fun formatDecoderOutput(decoderName: String?, hardware: Boolean?): String? {
    val clean = decoderName?.trim()?.takeIf(String::isNotBlank) ?: return null
    val prefix = when (hardware) {
        true -> "硬解 · "
        false -> "软解 · "
        null -> ""
    }
    return "$prefix$clean"
}

internal fun formatAudioOutputSummary(diagnostics: AudioDiagnosticsSnapshot): String? {
    val backend = when (diagnostics.bitPerfect) {
        BitPerfectEvidence.USB_HOST_BIT_EXACT -> "USB 逐位直出"
        BitPerfectEvidence.BUILTIN_DAC_DIRECT -> "内置 DAC 直出"
        BitPerfectEvidence.ANDROID_CONFIGURATION_VERIFIED -> "Bit-Perfect"
        else -> diagnostics.backend?.takeIf(String::isNotBlank)
    }
    val device = diagnostics.device?.trim()?.takeIf(String::isNotBlank)
    val outputRate = diagnostics.output.sampleRate?.let(::formatSampleRateKhz)?.let { "$it kHz" }
    val outputBits = diagnostics.output.bitDepth?.let { "$it bit" }
    val highSpecOut = if (diagnostics.bitPerfect in setOf(
            BitPerfectEvidence.USB_HOST_BIT_EXACT,
            BitPerfectEvidence.BUILTIN_DAC_DIRECT,
            BitPerfectEvidence.ANDROID_CONFIGURATION_VERIFIED,
        ) || (diagnostics.output.sampleRate ?: 0) > 48_000
    ) listOfNotNull(outputRate, outputBits).joinToString(" / ").takeIf(String::isNotBlank) else null
    return listOfNotNull(backend, highSpecOut, device).joinToString(" · ").takeIf(String::isNotBlank)
}

internal fun formatTrackDuration(durationMs: Long): String? {
    if (durationMs <= 0L) return null
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

internal fun songPlatformId(song: Song): String? = when (song.musicSource) {
    MusicSource.NETEASE -> song.externalIds.neteaseId?.takeIf(String::isNotBlank) ?: song.id.takeIf { it > 0L }?.toString()
    MusicSource.QQ_MUSIC -> song.qqMusic?.mid?.takeIf(String::isNotBlank)
        ?: song.externalIds.qqMusicId?.takeIf(String::isNotBlank)
        ?: song.id.takeIf { it > 0L }?.toString()
    MusicSource.KUGOU -> song.kugou?.hash?.takeIf(String::isNotBlank)
        ?: song.externalIds.kugouId?.takeIf(String::isNotBlank)
        ?: song.id.takeIf { it > 0L }?.toString()
    MusicSource.QISHUI -> song.qishui?.id?.takeIf(String::isNotBlank)
        ?: song.externalIds.qishuiId?.takeIf(String::isNotBlank)
        ?: song.id.takeIf { it > 0L }?.toString()
    MusicSource.BILIBILI -> song.externalIds.bilibiliBvid?.takeIf(String::isNotBlank)
    MusicSource.NAVIDROME -> song.navidrome?.id?.takeIf(String::isNotBlank) ?: song.id.toString()
    MusicSource.EMBY -> song.emby?.id?.takeIf(String::isNotBlank) ?: song.id.toString()
    MusicSource.APPLE_MUSIC -> song.externalIds.appleMusicId?.takeIf(String::isNotBlank) ?: song.id.takeIf { it > 0L }?.toString()
    MusicSource.SPOTIFY -> song.externalIds.spotifyId?.takeIf(String::isNotBlank) ?: song.id.takeIf { it > 0L }?.toString()
    MusicSource.LOCAL, MusicSource.SERVICE -> null
}

internal fun formatMatchPlatform(raw: String): String? {
    val clean = raw.trim()
    if (clean.isBlank()) return null
    return when (clean.lowercase(Locale.ROOT)) {
        "kugou", "kg" -> "酷狗音乐"
        "qq", "tx", "qqmusic", "qq_music" -> "QQ 音乐"
        "kuwo", "kw" -> "酷我音乐"
        "migu", "mg" -> "咪咕音乐"
        "netease", "wy", "ncm" -> "网易云音乐"
        "qishui", "qs" -> "汽水音乐"
        "bilibili", "bili" -> "哔哩哔哩"
        "youtube", "ytdlp", "yt" -> "YouTube"
        "ytmusic", "youtube_music", "youtube-music" -> "YouTube Music"
        "pyncmd" -> "PyNCM"
        else -> clean
    }
}

internal fun formatFileSizeMb(bytes: Long): String? {
    if (bytes <= 0L) return null
    return if (bytes >= 1024L * 1024L) {
        MusicTextFormat.valueWithUnit(String.format(Locale.ROOT, "%.1f", bytes / (1024.0 * 1024.0)), "MB")
    } else {
        MusicTextFormat.valueWithUnit((bytes / 1024L).coerceAtLeast(1L), "KB")
    }
}

internal fun formatStreamStatusLabel(
    song: Song?,
    audioInfo: AudioStreamInfo?,
    resolving: Boolean,
    audioFullyCached: Boolean,
): String = when {
    song?.musicSource == MusicSource.LOCAL -> "本地音频文件"
    resolving -> "正在解析音频流"
    audioInfo?.fromDownload == true -> "本地已下载"
    audioInfo?.preview == true -> "试听音频流"
    audioInfo?.fromCache == true || audioFullyCached -> "本地缓存流"
    else -> "实时音频流"
}

internal fun formatResolveChannel(song: Song, audioInfo: AudioStreamInfo?, resolving: Boolean): String = when {
    song.musicSource == MusicSource.LOCAL -> "本地存储"
    song.musicSource == MusicSource.EMBY -> "Emby 媒体库"
    song.musicSource == MusicSource.NAVIDROME -> "Navidrome 媒体库"
    resolving && audioInfo == null -> "正在取链…"
    audioInfo?.fromDownload == true -> "本地已下载"
    audioInfo?.matched == true -> "跨平台换源"
    audioInfo?.lxSourceId != null -> "落雪音源"
    audioInfo?.provider != null -> audioInfo.provider.label
    audioInfo != null -> "平台直连"
    else -> "—"
}
