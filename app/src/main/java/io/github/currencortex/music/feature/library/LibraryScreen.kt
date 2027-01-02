package io.github.currencortex.music.feature.library

import io.github.currencortex.music.data.bilibili.biliCreatorRoute
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.collectAsPageState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import io.github.currencortex.music.data.library.*
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.suqi8.coui.kmp.basic.*
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

fun catalogRoute(album: Boolean, query: String = "") = "lib/browse/${if (album) "album" else "artist"}/${URLEncoder.encode(query, StandardCharsets.UTF_8.name())}"

@Composable fun LibraryLinks(navigate: (String) -> Unit) {
    val colors = COUITheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple("我喜欢", "lib/likes", "open_likes"), Triple("歌单", "lib/playlists", "open_playlists"),
                Triple("最近播放", "lib/recent", "open_recent")).forEach { (title, route, tag) ->
                Card(Modifier.weight(1f).fillMaxHeight().testTag(tag), onClick = { navigate(route) }, showIndication = true) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                        Text(title, style = MusicTheme.typography.trackTitle, color = colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("打开音乐库", style = COUITheme.textStyles.caption, color = colors.labelSecondaryVariant)
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth().testTag("open_local_music"), onClick = { navigate("lib/local") }, showIndication = true) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                Text("本地音乐", style = MusicTheme.typography.trackTitle, color = colors.labelPrimary)
                Text("扫描手机里的音乐", style = COUITheme.textStyles.caption, color = colors.labelSecondaryVariant)
            }
        }
    }
}

@Composable fun LibrarySongActions(vm: LibraryViewModel, song: Song, navigate: (String) -> Unit) {
    val dismiss = LocalDismissSongMenu.current
    librarySongMenuItems(vm, song, navigate).forEach { item ->
        MusicDestinationRow(item.label, { dismiss(); item.onClick() }, enabled = item.enabled,
            modifier = Modifier.testTag(item.id), chevron = item.id !in setOf("song_like_${song.id}", "song_playlist_${song.id}"))
    }
}

/** Shared actions for the song sheet and artwork's nested glass menu. */
@Composable internal fun librarySongMenuItems(vm: LibraryViewModel, song: Song, navigate: (String) -> Unit): List<GlassMenuItem> {
    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.LOCAL) return emptyList()
    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI) {
        val states by vm.container.bilibili.states.collectAsStateWithLifecycle()
        val revision by vm.container.biliSession.revision.collectAsStateWithLifecycle()
        val state = states[song.id]?.takeIf { vm.container.biliSession.isSameAuthSession(it.revision) }
        LaunchedEffect(song.id, revision) {
            io.github.currencortex.music.core.network.appResult { vm.container.bilibili.refreshVideo(song, revision) }
        }
        return listOf(
            GlassMenuItem("song_like_${song.id}", if (state?.liked == true) "取消点赞" else "点赞",
                onClick = { if (vm.container.biliSession.loggedIn) vm.togglePrimaryLike(song) else navigate("bili/account") }),
            GlassMenuItem("bili_creator_${song.id}", "查看 UP 主", onClick = { navigate(song.biliCreatorRoute()) }),
            GlassMenuItem("song_playlist_${song.id}", if (state?.favorite == true) "管理收藏夹" else "收藏到收藏夹",
                onClick = { vm.choosePlaylist(song) }),
        )
    }
    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU) return buildList {
        add(GlassMenuItem("song_like_${song.id}", "喜欢 / 取消喜欢", onClick = { vm.togglePrimaryLike(song) }))
        add(GlassMenuItem("song_playlist_${song.id}", "加入酷狗歌单", onClick = { vm.choosePlaylist(song) }))
        song.artistIds.forEachIndexed { index, id ->
            val label = song.artists.split("、", " / ").getOrNull(index).orEmpty()
            add(GlassMenuItem("kugou_artist_$id", if (label.isNotBlank()) "歌手 · $label" else "查看歌手",
                onClick = { navigate("kugou/artist/$id") }))
        }
        song.kugou?.albumId?.takeIf { it.isNotBlank() && it != "0" }?.let { albumId ->
            add(GlassMenuItem("kugou_album_$albumId", "查看专辑", onClick = { navigate("kugou/album/$albumId") }))
        }
        song.kugou?.albumAudioId?.takeIf { it > 0 }?.let { mixId ->
            add(GlassMenuItem("kugou_comments_$mixId", "酷狗评论", onClick = { navigate("kugou/comments/$mixId") }))
        }
        val mvTarget = song.kugou?.mvHash?.takeIf { it.isNotBlank() } ?: song.mv.takeIf { it > 0L }?.let { "vid_$it" }
        mvTarget?.let { target ->
            add(GlassMenuItem("kugou_mv_$target", "播放 MV", onClick = { navigate("kugou/mv/$target") }))
        }
    }
    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC) return buildList {
        add(GlassMenuItem("song_like_${song.id}", "喜欢 / 取消喜欢", onClick = { vm.togglePrimaryLike(song) }))
        add(GlassMenuItem("song_playlist_${song.id}", "加入 QQ 歌单", onClick = { vm.choosePlaylist(song) }))
        song.qqMusic?.singerMids?.forEachIndexed { index, mid ->
            add(GlassMenuItem("qq_artist_$mid", "歌手 · ${song.artists.split(" / ").getOrNull(index).orEmpty()}",
                onClick = { navigate("qq/artist/$mid") }))
        }
        song.qqMusic?.albumMid?.takeIf { it.isNotBlank() }?.let { mid ->
            add(GlassMenuItem("qq_album_$mid", "查看专辑", onClick = { navigate("qq/album/$mid") }))
        }
        song.externalIds.qqMusicId?.let { mid ->
            add(GlassMenuItem("qq_comments_$mid", "QQ 音乐评论", onClick = { navigate("qq/comments/$mid") }))
        }
        song.qqMusic?.mvVid?.takeIf { it.isNotBlank() }?.let { mvVid ->
            add(GlassMenuItem("qq_mv_$mvVid", "播放 MV", onClick = { navigate("qq/mv/$mvVid") }))
        }
    }
    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.EMBY) {
        return listOf(GlassMenuItem("song_like_${song.id}", "喜欢 / 取消喜欢", onClick = { vm.togglePrimaryLike(song) }),
            GlassMenuItem("song_emby", "打开 Emby 曲库", onClick = { navigate("emby") }))
    }
    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI) {
        return buildList {
            add(GlassMenuItem("song_like_${song.id}", "喜欢 / 取消喜欢", enabled = !song.video,
                onClick = { vm.togglePrimaryLike(song) }))
            add(GlassMenuItem("song_playlist_${song.id}", "加入汽水歌单", onClick = { vm.choosePlaylist(song) }))
            song.qishui?.artistIds.orEmpty().forEachIndexed { index, id ->
                val name = song.artists.split(",", "、", " / ").getOrNull(index).orEmpty()
                add(GlassMenuItem("qishui_artist_$id", "歌手 · $name",
                    onClick = { navigate("qishui/artist/${java.net.URLEncoder.encode(id, "UTF-8")}") }))
            }
            if (song.qishui?.artistIds.orEmpty().isEmpty() && song.artists.isNotBlank()) {
                add(GlassMenuItem("qishui_artist_search", "搜索歌手",
                    onClick = { navigate("qishui/search/artist/${java.net.URLEncoder.encode(song.artists, "UTF-8")}") }))
            }
        }
    }
    val statuses by vm.statuses.collectAsStateWithLifecycle()
    val status = statuses[song.id] ?: SongStatus()
    LaunchedEffect(song.id) { vm.refreshStatuses(listOf(song)) }
    return buildList {
        add(GlassMenuItem("song_like_${song.id}", "喜欢 / 取消喜欢", enabled = !status.pending && !song.video,
            onClick = { vm.togglePrimaryLike(song) }))
        add(GlassMenuItem("song_playlist_${song.id}", "加入歌单", onClick = { vm.choosePlaylist(song) }))
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.NAVIDROME) {
            add(GlassMenuItem("song_navidrome", "打开 Navidrome 曲库", onClick = { navigate("navidrome") }))
            return@buildList
        }
        if (song.artistIds.isNotEmpty()) song.artistIds.forEachIndexed { index, id ->
            add(GlassMenuItem("song_artist_$id", "歌手 · ${song.artists.split(" / ").getOrNull(index).orEmpty()}",
                onClick = { navigate("lib/artist/$id") }))
        } else if (song.artists.isNotBlank()) add(GlassMenuItem("song_artist", "查看歌手", onClick = { navigate(catalogRoute(false, song.artists)) }))
        if (song.album.isNotBlank()) add(GlassMenuItem("song_album", "查看专辑", onClick = { navigate(catalogRoute(true, song.album)) }))
        if (song.mv > 0) add(GlassMenuItem("song_mv_${song.id}", "播放 MV", onClick = { navigate("lib/mv/${song.mv}") }))
    }
}

@Composable fun LibraryDialogs(vm: LibraryViewModel, navigate: (String) -> Unit) {
    val song by vm.selectedSong.collectAsStateWithLifecycle()
    val selectedSongs by vm.selectedSongs.collectAsStateWithLifecycle()
    val lists by vm.availablePlaylists.collectAsStateWithLifecycle()
    val playlistError by vm.playlistError.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val songs = remember(song, selectedSongs) {
        when {
            selectedSongs.isNotEmpty() -> selectedSongs
            song != null -> listOf(song!!)
            else -> emptyList()
        }
    }
    val chosen = songs.firstOrNull() ?: return
    if (chosen.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI) {
        key(songs.map(::songTrackDedupeKey)) {
            io.github.currencortex.music.feature.bilibili.BiliFavoriteDialog(vm, songs, navigate)
        }
        return
    }
    val dialogTitle = if (songs.size > 1) "添加到歌单（已选 ${songs.size} 首）" else "收藏到歌单"
    MusicDialog(dialogTitle, onDismiss = { vm.dismissPlaylistPicker() }) {
        val colors = COUITheme.colorScheme
        if (busy && lists.isEmpty()) Text("正在读取歌单…", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
        if (!busy && lists.isEmpty() && playlistError == null) Text(
            if (chosen.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI)
                "没有可编辑的汽水歌单，请先在汽水音乐 App 中创建"
            else "没有可编辑的歌单，请先创建歌单",
            style = MusicTheme.typography.bodySecondary,
            color = colors.labelSecondaryVariant,
        )
        playlistError?.let { error -> Text(error, style = MusicTheme.typography.bodySecondary, color = colors.error); MusicDialogButton("重试", onClick = { vm.choosePlaylist(songs) }, enabled = !busy) }
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(lists, key = { "${it.source}-${it.id}" }) { playlist ->
                MusicDestinationRow(playlist.name, { vm.addToPlaylist(playlist) },
                    Modifier.testTag("collect_playlist_${playlist.source}_${playlist.id}"),
                    summary = when (playlist.source) {
                        "kugou" -> "酷狗音乐"
                        "qqmusic" -> "QQ 音乐"
                        "qishui" -> "汽水音乐"
                        "netease" -> "网易云音乐"
                        "navidrome" -> "Navidrome"
                        else -> "CurrentMusic"
                    }, enabled = !busy, chevron = false)
            }
        }
    }
}

@Composable fun PlaylistIndexScreen(vm: LibraryViewModel, navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit, onBack: (() -> Unit)? = null) {
    val busy by vm.busy.collectAsStateWithLifecycle()
    val neteaseMain by vm.container.primaryLibrary.usesNetease.collectAsStateWithLifecycle()
    var create by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    PlaylistIndexBody(vm, navigate, play, onBack, onCreate = { create = true })
    SettingsUiScope {
    if (create) MusicDialog("新建歌单", onDismiss = { if (!busy) create = false }) {
        TextField(name, { name = it }, label = "歌单名称", modifier = Modifier.fillMaxWidth().then(Modifier.testTag("playlist_name")))
        if (!neteaseMain || vm.container.nativeNetease == null) TextField(description, { description = it }, label = "介绍", modifier = Modifier.fillMaxWidth())
        MusicDialogButton("创建", onClick = { vm.create(name, description) { create = false; name = ""; description = "" } },
            enabled = name.isNotBlank() && !busy, modifier = Modifier.testTag("confirm_create_playlist"))
    }
    }
}

@Composable fun PlaylistCard(playlist: Playlist, open: () -> Unit) {
    val colors = COUITheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        MusicCover(playlist.cover, Modifier.size(64.dp))
        Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(playlist.name, style = MusicTheme.typography.trackTitle, color = colors.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                MusicTextFormat.joinMetadata(
                    MusicTextFormat.valueWithUnit(playlist.count, "首"),
                    if (playlist.source == "ncm") "网易云音乐" else null,
                    if (playlist.source == "ncm") "只读" else null,
                ),
                style = MusicTheme.typography.numericCounter,
                color = colors.labelSecondaryVariant,
            )
        }
    }
}

@Composable fun LibraryDetailScreen(vm: LibraryDetailViewModel, library: LibraryViewModel, onBack: () -> Unit,
    navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit, playMv: (MvDto) -> Unit, deleted: () -> Unit,
    onDialogActive: (Boolean) -> Unit = {}) {
    // Render results that arrive during push instead of waiting for RESUMED.
    val state by vm.state.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.STARTED)
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val busy by library.busy.collectAsStateWithLifecycle()
    val playbackMode by vm.playbackMode.collectAsStateWithLifecycle()
    val roomRequest = LocalRoomSongRequest.current
    var rename by rememberSaveable { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    val editable = vm.editable(state.playlist, account.account?.id ?: 0)
    LaunchedEffect(state.songs) { library.refreshSearchLikes(state.songs) }
    LaunchedEffect(state.refreshError) { state.refreshError?.let { library.container.errorNotices.show("刷新失败，已保留原列表：$it") } }
    io.github.currencortex.music.ui.component.MusicSnackbarLoadError(state.error,
        active = io.github.currencortex.music.ui.component.LocalMusicPageActive.current,
        loading = state.loading, onAction = { vm.reload() })
    // NavDisplay resumes the destination after the transition. Visible rows request their own art.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (LocalMusicPageActive.current && LocalPageContainerSettled.current && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
        PreloadMusicCovers(remember(state.songs) { state.songs.take(12).map { it.cover } })
    }
    if (vm.route.startsWith("lib/mv/") || vm.route.startsWith("kugou/mv/") || vm.route.startsWith("qq/mv/")) {
        io.github.currencortex.music.feature.mv.MvDetailScreen(state, vm.container, onBack, playMv,
            onArtist = { artistId ->
                navigate(if (state.mv?.kugou == true || vm.route.startsWith("kugou/")) "kugou/artist/$artistId" else "lib/artist/$artistId")
            },
            onQqArtist = { mid -> navigate("qq/artist/$mid") },
            onRefresh = { vm.reload(force = true) }, onDialogActive = onDialogActive)
    } else if (vm.route.startsWith("bili/") || vm.route.startsWith("qishui/") || vm.route.split('/').getOrNull(1) in setOf(
        "playlist", "ncmplaylist", "user-playlist", "rank", "chart", "new",
        "album", "likes", "daily", "foryou", "recent", "recently-played", "cloud",
        "aggregate-favorites", "aggregate", "style",
    )) {
        PlaylistDetailBody(state, vm, library, onBack, navigate, play,
            onRename = { name = state.title; rename = true }, onDelete = { delete = true })
    } else {
    val bottomNavInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val colors = COUITheme.colorScheme
    MusicPullToRefresh(state.loading || state.refreshing, { vm.reload(force = true) },
        Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))) {
        SpringLazyColumn(Modifier.fillMaxSize().testTag("library_detail"),
            contentPadding = musicScrollPadding(PaddingValues(20.dp, 20.dp, 20.dp, 20.dp + bottomNavInset)),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { TextButton("返回", onClick = onBack, material = ButtonMaterial.None); Text(state.title, style = MusicTheme.typography.heroDisplay, color = colors.labelPrimary) }
            if (state.loading && state.songs.isEmpty() && state.mv == null) item { LoadingSongList(4) }
            if (state.cover.isNotBlank()) item { MusicCover(state.cover, Modifier.size(180.dp), 500) }
            if (state.description.isNotBlank()) item {
                Text(state.description, Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                    style = MusicTheme.typography.bodyReading, color = colors.labelSecondaryVariant)
            }
            if (state.playlist?.source == "ncm") item { Text("网易云音乐 · 同步歌单只读", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant) }
            state.mv?.let { mv -> item { TextButton("播放 MV", onClick = { playMv(mv) }, modifier = Modifier.testTag("play_mv"), material = ButtonMaterial.None) } }
            if (state.songs.isNotEmpty()) item {
                LazyRow {
                    item { TextButton("播放全部", enabled = roomRequest == null && playbackMode == io.github.currencortex.music.core.media.PlayerMode.LOCAL,
                        onClick = { vm.container.playerController.setMode(io.github.currencortex.music.core.media.PlaybackMode.LIST); play(state.songs, 0) }, modifier = Modifier.testTag("play_library_all"), material = ButtonMaterial.None) }
                    item { MusicTextAction("随机播放", enabled = roomRequest == null && playbackMode == io.github.currencortex.music.core.media.PlayerMode.LOCAL,
                        onClick = { vm.container.playerController.setMode(io.github.currencortex.music.core.media.PlaybackMode.SHUFFLE); play(state.songs, state.songs.indices.random()) }) }
                }
            }
            if (roomRequest != null) item { Text("点击歌曲，为当前房间点歌", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant) }
            if (editable) item { Row {
                TextButton("重命名", onClick = { name = state.title; rename = true }, modifier = Modifier.testTag("rename_playlist"), material = ButtonMaterial.None)
                TextButton("删除歌单", onClick = { delete = true }, modifier = Modifier.testTag("delete_playlist"), material = ButtonMaterial.None)
            } }
            if (!state.loading && state.songs.isEmpty() && state.mv == null && state.error == null) item {
                Text("这里还没有歌曲，可在搜索结果中加入歌单", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
            }
            if (state.albums.isNotEmpty()) item {
                Text("专辑", Modifier.padding(top = MusicTypographySpacing.InnerGapLoose), style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary)
            }
            if (state.albums.isNotEmpty()) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(state.albums, key = Album::id) { album ->
                        Column(Modifier.width(160.dp).testTag("catalog_entry_${album.id}").clickable { navigate("lib/album/${album.id}") },
                            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                            MusicCover(album.cover, Modifier.size(160.dp), 400)
                            Text(album.name, style = MusicTheme.typography.cardTitle, color = colors.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (state.moreAlbums) item { TextButton("更多专辑", onClick = vm::moreAlbums, enabled = !state.loading, material = ButtonMaterial.None) }
            itemsIndexed(state.songs, key = { index, song -> "${song.id}-$index" }) { index, song ->
                SongRow(SongRowUi(song), { play(state.songs, index) }, { vm.container.playerController.add(song, true) }, { vm.container.playerController.add(song) }) {
                    LibrarySongActions(library, song, navigate)
                    val dismiss = LocalDismissSongMenu.current
                    if (editable) MusicDestinationRow("移出歌单", onClick = { dismiss(); library.action("已移出歌单") { vm.remove(song) } }, enabled = !busy, chevron = false)
                }
            }
            if (state.more) item { TextButton("加载更多歌曲", onClick = { vm.reload(true) }, enabled = !state.loading, material = ButtonMaterial.None) }
        }
    }
    }
    SettingsUiScope {
    if (rename) MusicDialog("重命名歌单", onDismiss = { if (!busy) rename = false }) {
        TextField(name, { name = it }, label = "歌单名称", modifier = Modifier.fillMaxWidth().then(Modifier.testTag("rename_input")))
        MusicDialogButton("保存", onClick = { library.action("名称已更新") { vm.rename(name); rename = false } }, enabled = name.isNotBlank() && !busy)
    }
    val unsubscribe = state.playlist?.let { it.source in setOf("netease", "qqmusic", "kugou") && !it.nativeOwned } == true
    if (delete) MusicDialog(if (unsubscribe) "取消收藏歌单？" else "删除歌单？", onDismiss = { if (!busy) delete = false }) {
        Text(
            if (unsubscribe) "歌单将从你的${when (state.playlist?.source) { "qqmusic" -> "QQ 音乐"; "kugou" -> "酷狗音乐"; else -> "网易云" }}收藏中移除。" else "删除后无法恢复。",
            style = MusicTheme.typography.bodySecondary,
            color = COUITheme.colorScheme.labelSecondaryVariant,
        )
        MusicDialogButton(if (unsubscribe) "确认取消收藏" else "确认删除", onClick = {
            library.action(if (unsubscribe) "已取消收藏歌单" else "歌单已删除") { vm.delete(); delete = false; deleted() }
        }, enabled = !busy)
    }
    }
}

@Composable fun CatalogScreen(vm: CatalogViewModel, onBack: () -> Unit, navigate: (String) -> Unit) {
    val state by vm.state.collectAsPageState()
    io.github.currencortex.music.ui.component.MusicSnackbarLoadError(state.error,
        active = io.github.currencortex.music.ui.component.LocalMusicPageActive.current,
        loading = state.loading, onAction = { vm.search() })
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun submit() { keyboard?.hide(); focus.clearFocus(); vm.search() }
    MusicSubpage(if (state.albums) "专辑" else "歌手", "catalog_page", onBack) { topInset ->
    SpringLazyColumn(Modifier.fillMaxSize().testTag("catalog_screen"),
        contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 32.dp)), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            MusicSearchBar(state.query, ::submit, onInput = vm::input, placeholder = "搜索${if (state.albums) "专辑" else "歌手"}",
                inputTag = "catalog_query", submitTag = "catalog_submit")
        }
        if (state.loading) item { LoadingSongList(3) }
        if (state.submitted.isNotBlank() && !state.loading && state.entries.isEmpty() && state.error == null) item {
            Text("没有找到结果", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
        itemsIndexed(state.entries, key = { index, entry -> "${entry.id}-$index" }) { _, entry -> CatalogCard(entry) { navigate("lib/${if (state.albums) "album" else "artist"}/${entry.id}") } }
        if (state.more) item { MusicTextAction("加载更多", onClick = { vm.search(true) }, enabled = !state.loading) }
    }
    }
}

@Composable private fun CatalogCard(entry: CatalogEntry, open: () -> Unit) {
    SettingsGroup {
        SettingsPreference(entry.name, entry.subtitle, Modifier.testTag("catalog_entry_${entry.id}"), onClick = open,
            leading = { MusicCover(entry.cover, Modifier.size(56.dp), cornerRadius = 12.dp) },
            trailing = { Text("›", style = COUITheme.textStyles.headlineM.copy(fontWeight = FontWeight.Normal), color = COUITheme.colorScheme.labelTertiary) })
    }
}
