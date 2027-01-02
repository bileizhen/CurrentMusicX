package io.github.currencortex.music.feature.artist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.data.library.FollowedArtist
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.ButtonMaterial
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ArtistFollowButton(container: AppContainer, artist: FollowedArtist, enabled: Boolean) {
    val artists by container.followedArtists.items.collectAsStateWithLifecycle(null)
    FollowControl(container, artist, artists?.any { it.key == artist.key } == true, enabled && artists != null, poster = true)
}

@Composable
private fun FollowControl(container: AppContainer, artist: FollowedArtist, followed: Boolean, enabled: Boolean, poster: Boolean = false) {
    val scope = rememberCoroutineScope()
    var busy by remember(artist.key) { mutableStateOf(false) }
    var confirm by remember(artist.key) { mutableStateOf(false) }
    fun update(value: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                container.followedArtists.set(artist, value)
                confirm = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                container.errorNotices.show("未能更新本机关注，请重试")
            } finally {
                busy = false
            }
        }
    }
    val label = if (followed) "已关注" else "＋ 关注"
    val click = { if (followed) confirm = true else update(true) }
    if (poster) {
        // Poster themes may use white as their accent. Keep the text and surface paired.
        val ink = if (followed) Color.White else Color.Black
        Button(onClick = click, modifier = Modifier.testTag("artist_follow"), enabled = enabled && !busy,
            minHeight = 42.dp, minWidth = 96.dp, material = ButtonMaterial.None,
            colors = ButtonDefaults.buttonColors(color = if (followed) Color.Black.copy(alpha = .62f) else Color.White,
                contentColor = ink), insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            Text(label, color = ink, style = MusicTheme.typography.buttonPrimary)
        }
    } else {
        GlassActionButton(label, click, Modifier.testTag("artist_follow"), enabled = enabled && !busy,
            minHeight = 40.dp, fillWidth = false)
    }
    if (confirm) MusicDialog("取消关注", { if (!busy) confirm = false }, footer = {
        MusicDialogActions {
            MusicDialogButton("保留", { confirm = false }, Modifier.weight(1f), enabled = !busy)
            MusicDialogButton("取消关注", { update(false) }, Modifier.weight(1f), enabled = !busy, destructive = true)
        }
    }) { Text("从本机的" + artist.source.aggregateLabel + "关注列表移除「" + artist.name + "」？") }
}

@Composable
internal fun FollowedArtistsScreen(container: AppContainer, onBack: () -> Unit, navigate: (String) -> Unit) {
    val artists by container.followedArtists.items.collectAsStateWithLifecycle(emptyList())
    var filter by rememberSaveable { mutableStateOf("") }
    val rows = remember(artists, filter) { artists.filter { filter.isEmpty() || it.source.name == filter } }
    MusicSubpage("关注的音乐人", "followed_artists", onBack) { inset ->
        SpringLazyColumn(Modifier.fillMaxSize().padding(top = inset), contentPadding = musicScrollPadding(PaddingValues(16.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ElasticLazyRow {
                    items(listOf("" to "全部") + MusicSource.entries.filter { it.aggregateProviderKey != null }
                        .map { it.name to it.aggregateLabel }) { (key, label) ->
                        GlassActionButton(label, { filter = key }, primary = key == filter, fillWidth = false, minHeight = 40.dp)
                    }
                }
            }
            item { ArtistEmpty("关注保存在本机，不会修改平台账号。") }
            if (rows.isEmpty()) item { ArtistEmpty("在音乐人主页点「＋ 关注」，就能在对应音源首页看到作品。") }
            items(rows, key = { it.key }) { artist ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable { navigate(artist.route) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        MusicCover(artist.cover, Modifier.size(52.dp), cornerRadius = 26.dp, contentDescription = artist.name)
                        Column(Modifier.padding(horizontal = 12.dp)) {
                            Text(artist.name, style = MusicTheme.typography.trackTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(artist.source.aggregateLabel, style = MusicTheme.typography.trackSubtitle,
                                color = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                    FollowControl(container, artist, true, true)
                }
            }
        }
    }
}
