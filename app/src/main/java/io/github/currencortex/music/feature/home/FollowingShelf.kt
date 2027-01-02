package io.github.currencortex.music.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.artist.*
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.time.LocalDate

@Composable
internal fun FollowingShelf(
    vm: LibraryViewModel, source: MusicSource, session: Any, recent: List<Song>,
    width: Dp, pad: Dp, navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit,
) {
    val container = vm.container
    val refreshGeneration by vm.artistFeed.refreshes.generation(source).collectAsStateWithLifecycle()
    val all by container.followedArtists.items.collectAsStateWithLifecycle(emptyList())
    val artists = remember(all, source) { all.filter { it.source == source } }
    if (artists.isEmpty()) return
    var day by remember { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { day = LocalDate.now().toEpochDay() }
    var batch by rememberSaveable(source) { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    val version = FeedVersion(session, day, refreshGeneration)
    val selected = remember(artists, day, batch) { artistBatch(artists, day, batch) }
    var works by remember(selected, version, retry) { mutableStateOf<List<ArtistWorks?>?>(null) }
    LaunchedEffect(selected, version, retry) {
        val loaded = vm.artistFeed.load(selected, version, retry > 0)
        if (source == MusicSource.KUGOU) {
            // The artist and liked-song APIs can assign different IDs to the same hash.
            appResult { container.kugou.refreshLiked(loaded.filterNotNull().flatMap { it.songs }) }
        }
        works = loaded
    }
    val liked = when (source) {
        MusicSource.QQ_MUSIC -> container.qqMusic.likedState.collectAsStateWithLifecycle().value
        MusicSource.KUGOU -> container.kugou.likedState.collectAsStateWithLifecycle().value
        MusicSource.QISHUI -> container.qishui.likedState.collectAsStateWithLifecycle().value
        MusicSource.NETEASE -> container.neteaseSongActions.likedState.collectAsStateWithLifecycle().value
        else -> emptySet()
    }
    val picks = remember(works, recent, liked) { artistPicks(works.orEmpty().filterNotNull().map { it.songs }, recent, liked) }
    val albums = remember(works) {
        mergeFeedAlbums(works.orEmpty().filterNotNull())
    }
    val tabs = remember(source) {
        buildList {
            add("songs" to if (source == MusicSource.BILIBILI) "近期投稿" else "精选歌曲")
            if (source != MusicSource.BILIBILI) add("albums" to if (source == MusicSource.QISHUI) "相关专辑" else "最新专辑")
            if (source != MusicSource.BILIBILI && source != MusicSource.QISHUI) add("new" to "新碟歌曲")
        }
    }
    var tab by rememberSaveable(source) { mutableStateOf("songs") }
    var releases by remember(albums, version, retry, selected) { mutableStateOf<List<Song>?>(null) }
    if (tab == "new" && albums.isNotEmpty() && releases == null) LaunchedEffect(albums, version, retry, selected) {
        releases = vm.artistFeed.releaseSongs(source, albums, selected)
    }
    Column(Modifier.fillMaxWidth().testTag("following_shelf"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HomeSectionHeader("关注动态", "全部") { navigate("lib/followed-artists") }
        ElasticLazyRow(edgeToEdgeInset = pad) {
            items(artists, key = { it.key }) { artist ->
                Column(Modifier.width(72.dp).clickable { navigate(artist.route) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MusicCover(artist.cover, Modifier.size(56.dp), cornerRadius = 28.dp, contentDescription = artist.name)
                    Text(artist.name, style = MusicTheme.typography.trackSubtitle, textAlign = TextAlign.Center,
                        color = COUITheme.colorScheme.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (tabs.size > 1) MusicCategoryTabs(tabs, tab, { tab = it }, "following_tab")
        val songs = if (tab == "new") releases.orEmpty() else picks
        when {
            works == null || (tab == "new" && albums.isNotEmpty() && releases == null) -> LoadingSongList(3)
            tab == "albums" && albums.isNotEmpty() -> ElasticLazyRow(edgeToEdgeInset = pad) {
                items(albums, key = { it.id }) { album ->
                    val local = album.tracks.isNotEmpty()
                    MusicArtworkCard(album.cover, album.name, if (local) "播放已收录的 " + album.tracks.size + " 首" else album.artist,
                        { if (local) play(album.tracks, 0) else navigate(album.route) },
                        Modifier.width(144.dp), playlistTransition = !local)
                }
            }
            tab != "albums" && songs.isNotEmpty() -> key(tab, selected) {
                RecommendationPager(songs, width, pad, vm, play, navigate, "following_")
            }
            else -> MusicTextAction("暂无作品，重新加载", { retry++ })
        }
        if (artists.size > 6) MusicTextAction("换一批音乐人", { batch++ })
    }
}
