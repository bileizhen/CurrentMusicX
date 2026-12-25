package io.github.currencortex.music.feature.qishui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.library.LibrarySongActions
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.feature.library.PlaylistIndexBody
import io.github.currencortex.music.ui.component.LoadingSongList
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.currencortex.music.ui.component.MusicCover
import io.github.currencortex.music.ui.component.MusicTextAction
import io.github.currencortex.music.ui.component.SongRow
import io.github.currencortex.music.ui.component.SongRowUi
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsHint
import io.github.currencortex.music.ui.component.nativeui.SettingsScrollLayout
import io.github.currencortex.music.ui.component.nativeui.SettingsTopBar
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.launch
import java.net.URLDecoder

private data class QishuiListEntry(
    val id: String,
    val name: String,
    val cover: String,
    val subtitle: String,
    val route: String,
)

private data class QishuiListPage(
    val title: String = "汽水音乐",
    val subtitle: String = "",
    val intro: String = "",
    val songs: List<Song> = emptyList(),
    val entries: List<QishuiListEntry> = emptyList(),
    val hasMore: Boolean = false,
    val needsLogin: Boolean = false,
    val playlistId: String? = null,
    val canRemoveSongs: Boolean = false,
)

private fun decodeRouteId(route: String): String = runCatching {
    URLDecoder.decode(route.substringAfterLast('/'), Charsets.UTF_8.name())
}.getOrDefault(route.substringAfterLast('/'))

private suspend fun loadQishuiPage(container: AppContainer, route: String, offset: Int): QishuiListPage {
    val repository = container.qishui
    return when {
        route == "qishui/explore" -> {
            val songs = repository.personalFm(queue = "explore", first = offset == 0, limit = 30)
            QishuiListPage("每日推荐", "逐步发现符合口味的新歌", songs = songs,
                hasMore = songs.isNotEmpty())
        }
        route == "qishui/foryou" -> {
            val songs = repository.personalFm(preference = "familiar", first = offset == 0, limit = 30)
            QishuiListPage("猜你喜欢", "沿着喜欢的旋律继续探索", songs = songs,
                hasMore = songs.isNotEmpty())
        }
        route == "qishui/scenes" -> {
            val scenes = repository.feedModes()
            QishuiListPage("场景电台", "按心情与驾驶场景选择", entries = scenes.map { scene ->
                QishuiListEntry(
                    id = scene.id,
                    name = scene.name,
                    cover = scene.cover,
                    subtitle = scene.group.ifBlank { "汽水场景" },
                    route = "qishui/scene/${scene.id}",
                )
            })
        }
        route == "qishui/likes" -> if (!repository.state.value.hasAccountSession) {
            QishuiListPage("我喜欢", "登录汽水音乐后同步喜欢歌曲", needsLogin = true)
        } else {
            val songs = repository.likedSongs(fresh = offset == 0)
            QishuiListPage("我喜欢", "${songs.size}\u00A0首歌曲", songs = songs)
        }
        route == "qishui/recent" -> if (!repository.state.value.hasAccountSession) {
            QishuiListPage("最近播放", "登录汽水音乐后查看最近播放", needsLogin = true)
        } else {
            val page = repository.recent(offset = offset, limit = 50)
            QishuiListPage("最近播放", "汽水音乐", songs = page.songs, hasMore = page.hasMore)
        }
        route == "qishui/playlists" -> if (!repository.state.value.hasAccountSession) {
            QishuiListPage("我的汽水歌单", "登录汽水音乐后查看个人歌单", needsLogin = true)
        } else {
            val lists = repository.playlists(offset = offset, limit = 100).filterNot { it.nativeLiked }
            QishuiListPage("我的汽水歌单", "${lists.size}\u00A0个歌单", entries = lists.map { playlist ->
                QishuiListEntry(
                    id = playlist.remoteId.ifBlank { playlist.id.toString() },
                    name = playlist.name,
                    cover = playlist.cover,
                    subtitle = if (playlist.count > 0) MusicTextFormat.valueWithUnit(playlist.count, "首") else playlist.description.ifBlank { "汽水歌单" },
                    route = qishuiPlaylistRoute(playlist.remoteId),
                )
            }, hasMore = lists.size >= 100)
        }
        route.startsWith("qishui/playlist/") -> {
            val id = decodeRouteId(route)
            if (id.isBlank()) QishuiListPage("汽水歌单")
            else {
                val page = repository.playlistTracks(id, offset = offset, limit = 100)
                val playlist = page.playlist
                QishuiListPage(
                    title = playlist?.name ?: "汽水歌单",
                    subtitle = playlist?.let { "${it.count}\u00A0首歌曲" } ?: "汽水音乐",
                    intro = playlist?.description.orEmpty(),
                    songs = page.songs,
                    hasMore = page.hasMore,
                    playlistId = id,
                    canRemoveSongs = playlist?.nativeOwned == true && !playlist.nativeLiked,
                )
            }
        }
        route.startsWith("qishui/artist/") -> {
            val id = decodeRouteId(route)
            if (id.isBlank()) QishuiListPage("汽水音乐人")
            else {
                val artist = repository.artist(id, offset = offset, limit = 100)
                QishuiListPage(
                    title = artist.name.ifBlank { "汽水音乐人" },
                    subtitle = "${artist.songCount}\u00A0首热门歌曲",
                    intro = artist.intro,
                    songs = artist.songs,
                    hasMore = artist.hasMoreSongs,
                )
            }
        }
        route.startsWith("qishui/scene/") -> {
            val id = decodeRouteId(route)
            if (!id.matches(Regex("[0-9]{1,18}"))) QishuiListPage("场景电台")
            else {
                val songs = repository.personalFm(scene = id, first = offset == 0, limit = 30)
                QishuiListPage("场景电台", "逐步换一批", songs = songs,
                    hasMore = songs.isNotEmpty())
            }
        }
        route.startsWith("qishui/search/artist/") -> {
            val name = decodeRouteId(route)
            val songs = repository.search(name, type = "song").songs
            QishuiListPage(name.ifBlank { "汽水音乐人" }, "汽水歌曲搜索", songs = songs)
        }
        else -> QishuiListPage()
    }
}

@Composable
fun QishuiScreen(
    container: AppContainer,
    route: String,
    onBack: (() -> Unit)?,
    navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit,
    libraryVm: LibraryViewModel? = null,
) {
    if (route == "qishui/playlists" && libraryVm != null) {
        QishuiPlaylistIndexScreen(container, libraryVm, route, onBack, navigate, play)
        return
    }
    if (route == "qishui/roaming") {
        QishuiRoamingFallback(onBack, navigate)
        return
    }

    val account by container.qishui.state.collectAsStateWithLifecycle()
    val playlistRevision by container.qishui.playlistRevision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val bottom = LocalMusicBottomInset.current
    var page by remember(route, account.revision) { mutableStateOf(QishuiListPage()) }
    var loading by remember(route) { mutableStateOf(true) }
    var loadingMore by remember(route) { mutableStateOf(false) }
    var error by remember(route) { mutableStateOf<String?>(null) }
    var reload by remember(route) { mutableIntStateOf(0) }

    LaunchedEffect(route, account.revision, playlistRevision, reload) {
        loading = true
        error = null
        when (val result = appResult { loadQishuiPage(container, route, 0) }) {
            is AppResult.Success -> page = result.value
            is AppResult.Failure -> {
                if (result.kind == ErrorKind.Unauthorized) page = page.copy(needsLogin = true)
                else error = result.message
            }
        }
        loading = false
    }

    fun loadMore() {
        if (loading || loadingMore || !page.hasMore) return
        loadingMore = true
        scope.launch {
            val offset = if (page.songs.isNotEmpty()) page.songs.size else page.entries.size
            when (val result = appResult { loadQishuiPage(container, route, offset) }) {
                is AppResult.Success -> page = page.copy(
                    songs = (page.songs + result.value.songs).distinctBy(Song::id),
                    entries = (page.entries + result.value.entries).distinctBy(QishuiListEntry::route),
                    hasMore = result.value.hasMore &&
                        (result.value.songs.isNotEmpty() || result.value.entries.isNotEmpty()),
                )
                is AppResult.Failure -> error = result.message
            }
            loadingMore = false
        }
    }

    fun remove(song: Song) {
        val playlistId = page.playlistId ?: return
        scope.launch {
            when (val result = appResult { container.qishui.removeFromPlaylist(playlistId, listOf(song)); Unit }) {
                is AppResult.Success -> reload++
                is AppResult.Failure -> container.errorNotices.show(result.message)
            }
        }
    }

    SettingsUiScope {
        SettingsScrollLayout(
            Modifier.fillMaxSize(),
            glassOverContent = false,
            topBar = { SettingsTopBar(page.title.ifBlank { "汽水音乐" }, onBack) },
        ) { topInset ->
            SpringLazyColumn(
                Modifier.fillMaxSize().testTag("qishui_page"),
                contentPadding = PaddingValues(start = 16.dp, top = topInset + 8.dp, end = 16.dp, bottom = 24.dp + bottom),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (page.subtitle.isNotBlank() || page.intro.isNotBlank()) item(key = "intro") {
                    Text(listOf(page.subtitle, page.intro).filter(String::isNotBlank).joinToString("\n").take(320),
                        style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = "tnum, lnum, kern"),
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                }
                if (page.needsLogin) item(key = "login") {
                    SettingsGroup {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SettingsHint("此内容需要登录汽水音乐")
                            MusicTextAction("前往登录汽水音乐 ›", { navigate("qishui/account") },
                                Modifier.testTag("qishui_go_login"))
                        }
                    }
                }
                error?.let { message -> item(key = "error") {
                    MusicTextAction("$message，点击重试", { reload++ }, Modifier.testTag("qishui_retry"))
                } }
                if (loading && page.songs.isEmpty() && page.entries.isEmpty()) item(key = "loading") { LoadingSongList(6) }
                if (page.songs.isNotEmpty()) item(key = "play-all") {
                    MusicTextAction("播放全部（${page.songs.size}）", { play(page.songs, 0) },
                        Modifier.testTag("qishui_play_all"))
                }
                itemsIndexed(page.songs, key = { index, song -> "${song.id}-$index" }) { index, song ->
                    Column {
                        SongRow(
                            SongRowUi(song),
                            { play(page.songs, index) },
                            { container.playerController.add(song, true) },
                            { container.playerController.add(song) },
                            extraActions = libraryVm?.let { vm -> { LibrarySongActions(vm, song, navigate) } },
                        )
                        if (page.canRemoveSongs) MusicTextAction("从当前汽水歌单移除", { remove(song) },
                            Modifier.testTag("qishui_remove_${song.id}"))
                    }
                }
                itemsIndexed(page.entries, key = { _, entry -> "${entry.id}-${entry.route}" }) { _, entry ->
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { navigate(entry.route) }
                        .padding(vertical = 8.dp).testTag("qishui_entry_${entry.id}"),
                        verticalAlignment = Alignment.CenterVertically) {
                        MusicCover(entry.cover, Modifier.size(52.dp), 160, cornerRadius = 14.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                            Text(entry.name, style = MusicTheme.typography.trackTitle,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(entry.subtitle, style = MusicTheme.typography.numericCounter,
                                color = COUITheme.colorScheme.labelSecondaryVariant, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Text("›", style = MusicTheme.typography.pageTitle, color = COUITheme.colorScheme.labelTertiary)
                    }
                }
                if (page.hasMore) item(key = "more") {
                    MusicTextAction(if (loadingMore) "正在加载…" else "加载更多", ::loadMore,
                        Modifier.fillMaxWidth().testTag("qishui_load_more"), enabled = !loadingMore)
                }
                if (!loading && error == null && !page.needsLogin && page.songs.isEmpty() && page.entries.isEmpty()) {
                    item(key = "empty") { SettingsHint("暂无内容") }
                }
            }
        }
    }
}

@Composable
private fun QishuiPlaylistIndexScreen(
    container: AppContainer,
    libraryVm: LibraryViewModel,
    route: String,
    onBack: (() -> Unit)?,
    navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit,
) {
    val account by container.qishui.state.collectAsStateWithLifecycle()
    val playlistRevision by container.qishui.playlistRevision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var playlists by remember(route, account.effectiveUserId) { mutableStateOf(emptyList<io.github.currencortex.music.data.library.Playlist>()) }
    var loading by remember(route) { mutableStateOf(true) }
    var loadingMore by remember(route) { mutableStateOf(false) }
    var hasMore by remember(route) { mutableStateOf(false) }
    var offset by remember(route) { mutableIntStateOf(0) }
    var error by remember(route) { mutableStateOf<String?>(null) }
    var reload by remember(route) { mutableIntStateOf(0) }
    var pageRequestGeneration by remember(route) { mutableIntStateOf(0) }

    suspend fun loadPage(reset: Boolean, fresh: Boolean = false) {
        if (reset) {
            pageRequestGeneration++
            loading = true
            loadingMore = false
        }
        val requestGeneration = pageRequestGeneration
        if (!account.hasAccountSession) {
            playlists = emptyList()
            loading = false
            loadingMore = false
            hasMore = false
            offset = 0
            error = null
            return
        }
        val requestedOffset = if (reset) 0 else offset
        if (!reset) loadingMore = true
        error = null
        val result = appResult { container.qishui.playlists(requestedOffset, QISHUI_PLAYLIST_PAGE, fresh) }
        if (requestGeneration != pageRequestGeneration) return
        when (result) {
            is AppResult.Success -> {
                val next = result.value.filterNot { it.nativeLiked }
                playlists = if (reset) next else (playlists + next).distinctBy {
                    it.source to it.remoteId.ifBlank { it.id.toString() }
                }
                offset = requestedOffset + result.value.size
                hasMore = result.value.size >= QISHUI_PLAYLIST_PAGE
            }
            is AppResult.Failure -> {
                error = result.message
                if (reset) hasMore = false
            }
        }
        loading = false
        loadingMore = false
    }

    LaunchedEffect(account.revision, playlistRevision, reload) {
        loadPage(reset = true, fresh = reload > 0)
    }

    androidx.compose.runtime.key(account.effectiveUserId) {
        PlaylistIndexBody(
            vm = libraryVm,
            navigate = navigate,
            play = play,
            onBack = onBack,
            onCreate = {},
            qqPlaylists = playlists,
            qqLoading = loading && playlists.isEmpty(),
            qqError = error,
            onQqRefresh = { reload++ },
            externalHasMore = hasMore,
            externalLoadingMore = loadingMore,
            onExternalLoadMore = {
                if (hasMore && !loading && !loadingMore) scope.launch { loadPage(reset = false) }
            },
            externalPlatform = "qishui",
        )
    }
}

private const val QISHUI_PLAYLIST_PAGE = 100

@Composable
private fun QishuiRoamingFallback(onBack: (() -> Unit)?, navigate: (String) -> Unit) {
    SettingsUiScope {
        SettingsScrollLayout(Modifier.fillMaxSize(), glassOverContent = false,
            topBar = { SettingsTopBar("汽水私人漫游", onBack) }) { inset ->
            SpringLazyColumn(Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = inset + 8.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { SettingsGroup { SettingsHint("请在播放器或首页推荐入口启动汽水私人漫游") } }
                item { MusicTextAction("返回汽水首页", { onBack?.invoke() }) }
            }
        }
    }
}
