// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.bilibili

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.feature.library.PlaylistCategory
import io.github.currencortex.music.feature.library.PlaylistIndexBody
import kotlinx.coroutines.async
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.bilibili.BiliFolder
import io.github.currencortex.music.data.bilibili.BiliFolderSelection
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.library.LibrarySongActions
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.launch

@Composable
internal fun BiliSongRow(vm: LibraryViewModel, songs: List<Song>, index: Int,
    play: (List<Song>, Int) -> Unit, navigate: (String) -> Unit) {
    val song = songs[index]
    val player = vm.container.playerController
    SongRow(SongRowUi(song), { play(songs, index) }, { player.add(song, true) }, { player.add(song) },
        extraActions = { LibrarySongActions(vm, song, navigate) })
}

@Composable
internal fun BiliPlaylistIndex(vm: LibraryViewModel, route: String, navigate: (String) -> Unit,
    onBack: () -> Unit, play: (List<Song>, Int) -> Unit) {
    val repository = vm.container.bilibili
    val account = vm.container.biliSession
    val revision by account.revision.collectAsStateWithLifecycle()
    val changes by repository.changes.collectAsStateWithLifecycle()
    key(revision, route) {
        var playlists by remember { mutableStateOf(emptyList<Playlist>()) }
        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        var pages by remember { mutableStateOf(emptyMap<Boolean, Int>()) }
        var request by remember { mutableIntStateOf(0) }
        var refresh by remember { mutableStateOf(true) }
        var create by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(changes) { refresh = true; request++ }
        LaunchedEffect(request) {
            if (request == 0) return@LaunchedEffect
            loading = true
            error = null
            if (account.loggedIn) {
                val pending = if (refresh) mapOf(true to 1, false to 1) else pages
                val next = mutableMapOf<Boolean, Int>()
                val rows = if (refresh) mutableListOf() else playlists.toMutableList()
                val tasks = pending.mapValues { (created, page) ->
                    async { appResult { repository.playlists(page, revision, created) } }
                }
                for ((created, task) in tasks) {
                    val number = pending.getValue(created)
                    when (val result = task.await()) {
                        is AppResult.Success -> {
                            rows.addAll(result.value.rows.map { it.playlist(created) })
                            if (result.value.more) next[created] = number + 1
                        }
                        is AppResult.Failure -> {
                            error = result.message
                            next[created] = number
                        }
                    }
                }
                playlists = rows.distinctBy(Playlist::remoteId)
                pages = next
            }
            loading = false
        }
        PlaylistIndexBody(vm, navigate, play, onBack, onCreate = { create = true },
            qqPlaylists = playlists, qqLoading = loading && refresh, qqError = error,
            onQqRefresh = { refresh = true; request++ },
            externalHasMore = pages.isNotEmpty(), externalLoadingMore = loading,
            onExternalLoadMore = { refresh = false; request++ }, externalPlatform = "bilibili",
            initialCategory = when (route) {
                "bili/collected" -> PlaylistCategory.COLLECTED
                "bili/folders" -> PlaylistCategory.CREATED
                else -> PlaylistCategory.ALL
            })
        if (create) SettingsUiScope {
            var name by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var failure by remember { mutableStateOf<String?>(null) }
            MusicDialog("新建歌单", onDismiss = { if (!busy) create = false }) {
                TextField(name, { name = it.take(20) }, label = "私密收藏夹名称", singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("playlist_name"))
                failure?.let { Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.error) }
                MusicDialogButton("创建", onClick = {
                    busy = true
                    scope.launch {
                        when (val result = appResult { repository.createFolder(name, revision) }) {
                            is AppResult.Success -> create = false
                            is AppResult.Failure -> failure = result.message
                        }
                        busy = false
                    }
                }, enabled = name.isNotBlank() && !busy, modifier = Modifier.testTag("confirm_create_playlist"))
            }
        }
    }
}

@Composable
internal fun BiliFavoriteDialog(vm: LibraryViewModel, song: Song, navigate: (String) -> Unit) {
    BiliFavoriteDialog(vm, listOf(song), navigate)
}

@Composable
internal fun BiliFavoriteDialog(vm: LibraryViewModel, songs: List<Song>, navigate: (String) -> Unit) {
    val distinctSongs = remember(songs) { distinctSelectedTracks(songs) }
    val singleSong = distinctSongs.firstOrNull() ?: return
    val isBatch = distinctSongs.size > 1
    val dialogTitle = if (isBatch) "添加到收藏夹（已选 ${distinctSongs.size} 首）" else "收藏到收藏夹"
    val selectionKey = remember(distinctSongs) { distinctSongs.map(::songTrackDedupeKey) }
    val account = vm.container.biliSession
    val repository = vm.container.bilibili
    val revision by account.revision.collectAsStateWithLifecycle()
    val authRevision = remember(revision) { account.authRevision }
    val dismiss = { vm.dismissPlaylistPicker() }
    val ownerAuth = remember(selectionKey) { authRevision }
    val owner = remember(selectionKey) { revision }
    if (ownerAuth != authRevision) {
        LaunchedEffect(authRevision) { dismiss() }
        return
    }
    if (!account.loggedIn) {
        MusicDialog(dialogTitle, dismiss) {
            Text("登录哔哩哔哩后即可选择收藏夹", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            MusicDialogButton("登录哔哩哔哩", { dismiss(); navigate("bili/account") })
        }
        return
    }
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<BiliFolderSelection?>(null) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry, selectionKey) {
        error = null
        progress = null
        when (val result = appResult { repository.folders(if (isBatch) null else singleSong, owner) }) {
            is AppResult.Failure -> error = result.message
            is AppResult.Success -> {
                original = result.value
                selected = if (isBatch) emptySet() else result.value.folders.filter { it.selected }.map { it.id }.toSet()
            }
        }
    }
    MusicDialog(dialogTitle, { if (!busy) dismiss() }) {
        val snapshot = original
        error?.let { Text(it, color = COUITheme.colorScheme.error, style = MusicTheme.typography.bodyCompact) }
        if (snapshot == null) {
            if (error == null) Text("正在读取收藏夹…", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            else MusicDialogButton("重试", { retry++ })
            return@MusicDialog
        }
        if (snapshot.folders.isEmpty() && newFolder == null) {
            Text(
                "暂无收藏夹，点击下方新建收藏夹",
                style = MusicTheme.typography.bodyCompact,
                color = COUITheme.colorScheme.labelSecondaryVariant,
            )
        } else {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(snapshot.folders, key = { it.id }) { folder ->
                    val checked = folder.id in selected
                    MusicDialogChoiceRow(
                        folder.name,
                        checked,
                        {
                            selected = if (checked) selected - folder.id else selected + folder.id
                        },
                        Modifier.testTag("collect_playlist_bilibili_${folder.id}"),
                        summary = "${folder.count}\u00A0个视频",
                        enabled = !busy,
                    )
                }
            }
        }
        val name = newFolder
        if (name == null) {
            val activeProgress = progress
            val selectionHint = when {
                busy && isBatch && activeProgress != null ->
                    "正在添加 ${activeProgress.first} / ${activeProgress.second}…"
                isBatch && selected.isNotEmpty() ->
                    "已选 ${selected.size}\u00A0个收藏夹，将添加 ${distinctSongs.size}\u00A0首"
                isBatch -> "请选择要添加到的收藏夹（支持多选）"
                selected.isNotEmpty() -> "已选 ${selected.size}\u00A0个收藏夹"
                snapshot.folders.any { it.selected } -> "未选择收藏夹，点击「完成」将取消收藏"
                else -> "请选择要收藏到的收藏夹（支持多选）"
            }
            Text(selectionHint,
                style = if (selected.isNotEmpty() || activeProgress != null) MusicTheme.typography.numericCounter else COUITheme.textStyles.description,
                color = COUITheme.colorScheme.labelSecondaryVariant)
            MusicTextAction("新建收藏夹", { newFolder = "" }, Modifier.testTag("bili_favorite_new_folder"), enabled = !busy)
        } else {
            TextField(name, { newFolder = it.take(20) }, label = "私密收藏夹名称", singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        val canConfirm = if (isBatch) selected.isNotEmpty()
            else snapshot.folders.any { it.selected != (it.id in selected) }
        MusicDialogActions {
            MusicDialogButton(
                "取消",
                { if (name != null) newFolder = null else dismiss() },
                Modifier.weight(1f).testTag("bili_favorite_cancel"),
                enabled = !busy,
            )
            MusicDialogButton(
                if (name == null) "完成" else "创建",
                {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            if (name != null) {
                                when (val result = appResult { repository.createFolder(name, owner) }) {
                                    is AppResult.Failure -> error = result.message
                                    is AppResult.Success -> {
                                        val folder = BiliFolder(result.value, name.trim(), 0, false)
                                        original = snapshot.copy(folders = listOf(folder) + snapshot.folders)
                                        selected = selected + folder.id
                                        newFolder = null
                                    }
                                }
                            } else if (isBatch) {
                                progress = 0 to distinctSongs.size
                                when (val result = appResult {
                                    repository.addToFolders(distinctSongs, selected.toList(), owner) { done, total ->
                                        progress = done to total
                                    }
                                }) {
                                    is AppResult.Failure -> error = result.message
                                    is AppResult.Success -> {
                                        vm.container.errorNotices.showMessage("已添加 ${distinctSongs.size} 首到所选收藏夹")
                                        vm.notifyPlaylistAdded()
                                    }
                                }
                            } else {
                                when (val result = appResult { repository.saveFolders(singleSong, snapshot, selected, owner) }) {
                                    is AppResult.Failure -> error = result.message
                                    is AppResult.Success -> {
                                        vm.container.errorNotices.showMessage(if (selected.isEmpty()) "已取消收藏" else "已收藏到所选收藏夹")
                                        vm.notifyPlaylistAdded()
                                    }
                                }
                            }
                        } finally {
                            busy = false
                            progress = null
                        }
                    }
                },
                Modifier.weight(1f).testTag("bili_favorite_confirm"),
                enabled = !busy && (name?.isNotBlank() ?: canConfirm),
            )
        }
    }
}
