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
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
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
                failure?.let { Text(it) }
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
    val account = vm.container.biliSession
    val repository = vm.container.bilibili
    val revision by account.revision.collectAsStateWithLifecycle()
    val dismiss = { vm.selectedSong.value = null }
    val owner = remember(song.id) { revision }
    if (owner != revision) {
        LaunchedEffect(revision) { dismiss() }
        return
    }
    if (!account.loggedIn) {
        MusicDialog("选择收藏夹", dismiss) {
            Text("登录哔哩哔哩后收藏")
            MusicDialogButton("扫码登录", { dismiss(); navigate("bili/account") })
        }
        return
    }
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<BiliFolderSelection?>(null) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        error = null
        when (val result = appResult { repository.folders(song, owner) }) {
            is AppResult.Failure -> error = result.message
            is AppResult.Success -> {
                original = result.value
                selected = result.value.folders.filter { it.selected }.map { it.id }.toSet()
            }
        }
    }
    MusicDialog("选择收藏夹", { if (!busy) dismiss() }) {
        val snapshot = original
        error?.let { Text(it) }
        if (snapshot == null) {
            if (error == null) Text("正在读取收藏夹…") else MusicDialogButton("重试", { retry++ })
            return@MusicDialog
        }
        val name = newFolder
        BiliFavoriteForm(snapshot, selected, name, busy, onSelection = { selected = it },
            onName = { newFolder = it; error = null }, dismiss = dismiss,
            confirm = {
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
                        } else {
                            when (val result = appResult { repository.saveFolders(song, snapshot, selected, owner) }) {
                                is AppResult.Failure -> error = result.message
                                is AppResult.Success -> {
                                    vm.message.value = snapshot.confirmation(selected)
                                    dismiss()
                                }
                            }
                        }
                    } finally { busy = false }
                }
            })
    }
}

@Composable
internal fun ColumnScope.BiliFavoriteForm(snapshot: BiliFolderSelection, selected: Set<Long>, newFolder: String?,
    busy: Boolean, onSelection: (Set<Long>) -> Unit, onName: (String?) -> Unit,
    dismiss: () -> Unit, confirm: () -> Unit) {
    if (newFolder == null && snapshot.folders.isEmpty()) Text("还没有收藏夹，请先新建一个")
    if (newFolder == null) LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 320.dp)) {
        items(snapshot.folders, key = { it.id }) { folder ->
            val checked = folder.id in selected
            MusicDialogChoiceRow(folder.name, checked, {
                onSelection(if (checked) selected - folder.id else selected + folder.id)
            }, Modifier.testTag("collect_playlist_bilibili_${folder.id}"),
                summary = "哔哩哔哩 · ${folder.count} 首", enabled = !busy)
        }
    }
    val name = newFolder
    if (name == null) {
        MusicTextAction("新建收藏夹", { onName("") }, enabled = !busy)
    } else {
        Text("创建后将自动勾选，点「完成」保存收藏")
        TextField(name, { onName(it.take(20)) }, label = "私密收藏夹名称", singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    BiliFavoriteActions(name, busy, snapshot.folders.any { it.selected != (it.id in selected) },
        cancel = { if (name != null) onName(null) else dismiss() },
        confirm = confirm)
}

@Composable
private fun BiliFavoriteActions(name: String?, busy: Boolean, changed: Boolean,
    cancel: () -> Unit, confirm: () -> Unit) {
    MusicDialogActions {
        MusicDialogButton("取消", cancel, Modifier.weight(1f).testTag("bili_favorite_cancel"), enabled = !busy)
        MusicDialogButton(if (name == null) "完成" else "创建", confirm,
            Modifier.weight(1f).testTag("bili_favorite_confirm"),
            enabled = !busy && (name?.isNotBlank() ?: changed))
    }
}
