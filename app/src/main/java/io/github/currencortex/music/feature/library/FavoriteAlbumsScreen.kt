package io.github.currencortex.music.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.data.library.FavoriteAlbum
import io.github.currencortex.music.data.library.matchingEntries
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.MusicCover
import io.github.currencortex.music.ui.component.MusicDestinationRow
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.SongRow
import io.github.currencortex.music.ui.component.SongRowUi
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.component.nativeui.GlassIconButton
import io.github.currencortex.music.ui.component.nativeui.MusicSubpage
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun FavoriteAlbumAction(
    container: AppContainer,
    album: FavoriteAlbum?,
    onSuccess: () -> Unit = {},
) {
    if (album == null) return
    val albums by container.favoriteAlbums.items.collectAsStateWithLifecycle(emptyList())
    val matches = albums.matchingEntries(album)
    val saved = matches.firstOrNull { it.key == album.key } ?: matches.firstOrNull()
    val addTrack = saved != null && album.tracks.any { song ->
        matches.none { entry -> entry.tracks.any { it.qishui?.id == song.qishui?.id } }
    }
    FavoriteAlbumControl(
        container, album, remove = saved?.takeUnless { addTrack },
        addLabel = if (addTrack) "把这首歌加入本机专辑" else "收藏专辑到本机",
        onSuccess = onSuccess,
    )
}

@Composable
private fun FavoriteAlbumControl(
    container: AppContainer,
    album: FavoriteAlbum,
    remove: FavoriteAlbum?,
    addLabel: String = "收藏专辑到本机",
    compact: Boolean = false,
    onSuccess: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var busy by remember(album.key) { mutableStateOf(false) }
    var pendingRemoval by remember(album.key) { mutableStateOf<FavoriteAlbum?>(null) }
    fun update(removal: FavoriteAlbum?) {
        busy = true
        scope.launch {
            try {
                if (removal == null) container.favoriteAlbums.save(album) else container.favoriteAlbums.remove(removal)
                pendingRemoval = null
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                container.errorNotices.show("更新专辑收藏失败，请重试")
            } finally {
                busy = false
            }
        }
    }
    val onClick = { if (remove == null) update(null) else pendingRemoval = remove }
    if (compact) {
        GlassIconButton(onClick, "移出本机收藏：${album.title}",
            Modifier.testTag("favorite_album_remove"), enabled = !busy) {
            Icon(Icons.Default.Delete, null, Modifier.size(20.dp))
        }
    } else {
        MusicDestinationRow(if (remove == null) addLabel else "移出本机收藏", onClick,
            enabled = !busy, chevron = false, modifier = Modifier.testTag("favorite_album_action"))
    }
    pendingRemoval?.let { target ->
        MusicDialog("移出本机收藏", onDismiss = { if (!busy) pendingRemoval = null },
            footer = {
                MusicDialogActions {
                    MusicDialogButton("取消", { pendingRemoval = null }, Modifier.weight(1f), enabled = !busy)
                    MusicDialogButton("移出", { update(target) }, Modifier.weight(1f), enabled = !busy,
                        destructive = true)
                }
            }) {
            Text("将《${target.title}》移出本机收藏？", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}

@Composable
internal fun FavoriteAlbumsScreen(
    container: AppContainer,
    savedId: String,
    onBack: () -> Unit,
    navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit,
) {
    val albums by container.favoriteAlbums.items.collectAsStateWithLifecycle(emptyList())
    val qqAccount by container.qqMusic.state.collectAsStateWithLifecycle()
    val savedAlbum = albums.firstOrNull { it.source == MusicSource.QISHUI && it.id == savedId }
    MusicSubpage(savedAlbum?.title ?: "收藏专辑", "favorite_albums_page", onBack) { top ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = musicScrollPadding(PaddingValues(16.dp, top + 8.dp, 16.dp, 24.dp)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (savedId.isNotEmpty()) {
                val tracks = savedAlbum?.tracks.orEmpty()
                item {
                    Text(
                        if (savedAlbum == null) "此专辑已移出收藏" else "汽水音乐 · 本机收藏的曲目",
                        style = MusicTheme.typography.bodyCompact,
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                }
                if (tracks.isNotEmpty()) item { MusicDestinationRow("播放全部", { play(tracks, 0) }) }
                itemsIndexed(tracks, key = { _, song -> song.qishui?.id ?: song.id.toString() }) { index, song ->
                    SongRow(SongRowUi(song), { play(tracks, index) },
                        { container.playerController.add(song, true) }, { container.playerController.add(song) })
                }
                if (savedAlbum != null) item { FavoriteAlbumControl(container, savedAlbum, remove = savedAlbum) }
            } else {
                if (qqAccount.loggedIn) item {
                    MusicDestinationRow("QQ 音乐账号收藏", { navigate("qq/favorite-albums") })
                }
                item {
                    Text(
                        if (albums.isEmpty()) "还没有本机收藏。可在专辑操作或播放页的歌曲详情中添加。" else "本机收藏",
                        Modifier.padding(top = MusicTypographySpacing.InnerGapLoose, bottom = MusicTypographySpacing.InnerGapDefault),
                        style = if (albums.isEmpty()) MusicTheme.typography.bodySecondary else MusicTheme.typography.sectionTitle,
                        color = if (albums.isEmpty()) COUITheme.colorScheme.labelSecondaryVariant else COUITheme.colorScheme.labelPrimary,
                    )
                }
                items(albums, key = { it.key }) { album ->
                    val platform = when (album.source) {
                        MusicSource.NETEASE -> "网易云音乐"
                        MusicSource.QQ_MUSIC -> "QQ 音乐"
                        MusicSource.KUGOU -> "酷狗音乐"
                        else -> "汽水音乐"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        MusicCover(album.cover, Modifier.size(52.dp), cornerRadius = 10.dp)
                        MusicDestinationRow(album.title, { navigate(album.route) }, Modifier.weight(1f),
                            summary = MusicTextFormat.joinMetadata(platform, album.artist))
                        FavoriteAlbumControl(container, album, remove = album, compact = true)
                    }
                }
            }
        }
    }
}
