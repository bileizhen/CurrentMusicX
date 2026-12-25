package io.github.currencortex.music.feature.library

import android.content.Intent
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import androidx.compose.ui.geometry.Rect
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.currencortex.music.ui.component.nativeui.GlassMenuItem
import io.github.currencortex.music.ui.component.nativeui.MusicArtworkPreview
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun PlaylistArtworkPreview(
    vm: LibraryViewModel, playlist: Playlist, anchor: Rect, canPlay: Boolean, onPlay: (shuffle: Boolean) -> Unit,
    onOpen: () -> Unit, onDismiss: () -> Unit,
) {
    val binding by vm.container.bindingRepository.state.collectAsStateWithLifecycle()
    val session by vm.container.neteaseSessions.state.collectAsStateWithLifecycle()
    val qqAccount by vm.container.qqMusic.state.collectAsStateWithLifecycle()
    val kugouAccount by vm.container.kugou.state.collectAsStateWithLifecycle()
    val qishuiAccount by vm.container.qishui.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var info by remember(playlist.id, playlist.source, session.revision, kugouAccount.revision,
        qishuiAccount.revision) { mutableStateOf<Playlist?>(null) }
    var kugouSubscribed by remember(playlist.id, playlist.source, kugouAccount.revision) {
        mutableStateOf(playlist.nativeSubscribed)
    }
    val native = playlist.source == "netease"
    val kugou = playlist.source == "kugou"
    val qq = playlist.source == "qqmusic"
    val qishui = playlist.source == "qishui"
    LaunchedEffect(playlist.id, playlist.source, session.revision, kugouAccount.revision,
        qishuiAccount.revision) {
        if (native) when (val result = appResult { vm.container.neteaseLibrary.playlistInfo(playlist.id) }) {
            is AppResult.Success -> info = result.value
            is AppResult.Failure -> vm.container.errorNotices.show(result.message)
        } else if (kugou && kugouAccount.loggedIn && !playlist.nativeOwned && !playlist.nativeLiked) {
            kugouSubscribed = vm.container.kugou.isPlaylistSubscribed(playlist)
        } else if (qishui) {
            when (val result = appResult {
                vm.container.qishui.playlist(playlist.remoteId.ifBlank { playlist.id.toString() })
            }) {
                is AppResult.Success -> info = result.value
                is AppResult.Failure -> Unit
            }
        }
    }
    val target = info
    val canSubscribe = (native || kugou || qq) && !playlist.nativeOwned && !playlist.nativeLiked &&
        target?.nativeOwned != true && target?.nativeLiked != true
    val subscribed = when {
        native -> target?.nativeSubscribed ?: playlist.nativeSubscribed
        kugou -> kugouSubscribed
        else -> playlist.nativeSubscribed
    }
    val subscribeEnabled = when {
        native -> target != null && !busy && binding?.bound == true && binding?.stale == false
        kugou -> !busy && kugouAccount.loggedIn
        qq -> !busy && qqAccount.loggedIn
        else -> false
    }
    val display = target ?: playlist
    val context = LocalContext.current
    var infoOpen by remember(playlist.id, playlist.source) { mutableStateOf(false) }
    fun share() {
        val text = buildString {
            appendLine("《${display.name}》 · ${MusicTextFormat.valueWithUnit(display.count, "首歌曲")}")
            if (display.description.isNotBlank()) appendLine(display.description)
            if (native) appendLine("https://music.163.com/#/playlist?id=${playlist.id}")
            append("来自 CurrentMusic")
        }
        runCatching {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text), "分享歌单"))
        }.onFailure { vm.container.errorNotices.show("暂时无法打开分享") }
    }
    if (infoOpen) SettingsUiScope {
        MusicDialog("歌单信息", onDismiss = onDismiss) {
            val colors = COUITheme.colorScheme
            Text(display.name, Modifier.testTag("playlist_preview_info_name"), style = MusicTheme.typography.dialogTitle, color = colors.labelPrimary)
            Text(when (display.source) {
                "netease", "ncm" -> "网易云音乐"
                "qqmusic" -> "QQ 音乐"
                "kugou" -> "酷狗音乐"
                "bilibili" -> "哔哩哔哩"
                "qishui" -> "汽水音乐"
                else -> "CurrentMusic"
            }, style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
            Text(MusicTextFormat.valueWithUnit(display.count, "首歌曲"), style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant)
            Text(display.description.ifBlank { "暂无歌单介绍" },
                Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                style = MusicTheme.typography.bodyReading, color = colors.labelSecondaryVariant)
            MusicDialogButton("关闭", onClick = onDismiss)
        }
    } else MusicArtworkPreview(
        cover = playlist.cover.ifBlank { playlist.songs.firstOrNull()?.cover.orEmpty() },
        title = playlist.name, anchor = anchor,
        actions = buildList {
            add(GlassMenuItem("play", "播放全部", MusicIcons.Play, enabled = canPlay, onClick = { onPlay(false) }))
            if (canSubscribe) add(GlassMenuItem("subscribe", if (subscribed) "已收藏" else "收藏",
                if (subscribed) Icons.Default.Star else MusicIcons.Star,
                enabled = subscribeEnabled,
                keepOpen = true, onClick = {
                    vm.action(if (subscribed) "已取消收藏歌单" else "已收藏歌单") {
                        when {
                            native -> {
                                if (subscribed) vm.container.neteaseLibrary.unsubscribe(playlist.id)
                                else vm.container.neteaseLibrary.subscribe(playlist.id)
                                info = target?.copy(nativeSubscribed = !subscribed)
                            }
                            kugou -> {
                                if (subscribed) vm.container.kugou.unsubscribePlaylist(playlist)
                                else vm.container.kugou.subscribePlaylist(playlist)
                                kugouSubscribed = !subscribed
                            }
                            qq -> {
                                vm.container.qqMusic.subscribePlaylist(playlist.remoteId, !subscribed)
                            }
                        }
                    }
                }))
            add(GlassMenuItem("shuffle", "随机播放", MusicIcons.Shuffle, enabled = canPlay, onClick = { onPlay(true) }))
        },
        destinations = listOf(
            GlassMenuItem("open_playlist", "打开歌单", onClick = onOpen),
            GlassMenuItem("playlist_info", "歌单信息", keepOpen = true, onClick = { infoOpen = true }),
            GlassMenuItem("share_playlist", "分享", onClick = ::share),
        ),
        onDismiss = onDismiss, previewKind = "歌单",
    )
}
