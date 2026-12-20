// CurrentMusicX PlaylistPages.kt — wide layout, index, row and sorting. Mac navigation and media adapters.
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.feature.library.PlaylistCategory
import androidx.compose.material.DropdownMenu
import kotlinx.coroutines.*

@Composable internal fun SettingsActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    primary: Boolean = false, destructive: Boolean = false, enabled: Boolean = true, fillWidth: Boolean = true) {
    GlassActionButton(label,onClick,modifier,primary,destructive,enabled,fillWidth=fillWidth)
}
internal fun playlistDurationLabel(songs: List<Song>): String {
    val count = "${songs.size} 首"
    if (songs.isEmpty() || songs.any { it.durationMs <= 0 }) return count
    val minutes = songs.sumOf { it.durationMs } / 60_000
    return "$count · " + if (minutes >= 60) "${minutes / 60}小时${minutes % 60}分钟" else if (minutes > 0) "${minutes}分钟" else "不足1分钟"
}

private fun formatTrackDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSeconds = durationMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}

@Composable private fun WidePlaylistSecondaryPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = COUITheme.colorScheme
    val dark = !LocalDesktopLight.current
    val shape = remember { CircleShape }
    Row(
        modifier
            .height(40.dp)
            .clip(shape)
            .background(colors.labelPrimary.copy(alpha = if (dark) .08f else .06f))
            .pointerGlow(enabled).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = colors.labelPrimary.copy(alpha = if (enabled) .82f else .32f))
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = colors.labelPrimary.copy(alpha = if (enabled) .86f else .34f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}


@Composable fun PlaylistIndexBody(d:TabletModel,sourcePlaylists:List<Playlist>,loading:Boolean,error:Boolean,onRemote:((Playlist)->Unit)?=null,retry:()->Unit){
 var category by rememberSaveable{mutableStateOf(PlaylistCategory.ALL)}
 val playlists=sourcePlaylists.filter{category.includes(it,d.profile?.uid?:0)}
 val grid=rememberLazyGridState()
 val topInset=0.dp
 var preview by remember{mutableStateOf<Playlist?>(null)}
 fun openPlaylist(playlist:Playlist){
  if(onRemote!=null){onRemote(playlist);return}
  if(playlist.nativeLiked)d.go("网易云喜欢") else d.route(Page(playlist.name,"歌单详情",playlist.id))
 }
 preview?.let{pl->androidx.compose.material.AlertDialog(onDismissRequest={preview=null},title={Text(pl.name)},text={Text(pl.description.ifBlank{"${pl.count} 首"})},confirmButton={MusicTextAction("打开歌单",{preview=null;openPlaylist(pl)})})}
 Column{
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   RoundIconButton({d.back()}){Icon(MusicIcons.Back,"返回")}
   Label("我的歌单",21,white,bold,Modifier.weight(1f))
   if(onRemote!=null)MusicTextAction(d.s.opt.platform.label,{d.go(THIRD_PARTY)})
   else if(d.profile!=null)RoundIconButton({d.edit=CloudEdit("创建歌单",d.page)}){Icon(Icons.Default.Add,"新建歌单")}
   else MusicTextAction(if(d.community.accounts.state.collectAsState().value.account==null)"登录流声音乐" else "登录网易云音乐",{d.go("网易云登录")})
  }
            EdgeGrid(GridCells.Adaptive(148.dp), Modifier.fillMaxSize().testTag("playlist_index"), state = grid,
                contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 98.dp)),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                item(key = "categories", span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier) {
                        SettingsSegmentedControl(PlaylistCategory.entries.map { it.label }, category.ordinal,
                            { category = PlaylistCategory.entries[it] }, tag = "playlist_category")
                    }
                }

  item(span={GridItemSpan(maxLineSpan)}){Label("${playlists.size} 个歌单 · ${category.label}",13,secondary)}
  if(loading)item{LoadingTextList(2)}
  if(error)item{MusicTextAction("重试",retry)}
  if(!loading&&!error&&playlists.isEmpty())item(span={GridItemSpan(maxLineSpan)}){ArtistEmpty("暂无歌单")}
  items(playlists.size){index->
   val playlist=playlists[index]
   var coverBounds by remember{mutableStateOf(Rect.Zero)}
                        Column(Modifier.clip(RoundedCornerShape(18.dp)).testTag("playlist_card_${playlist.id}").pointerGlow().combinedClickable(role = Role.Button,
                            onClick = { openPlaylist(playlist) },
                            onLongClickLabel = "预览歌单与操作",
                            onLongClick = { if (!coverBounds.isEmpty) preview=playlist })) {
                            MusicCover(playlist.cover.ifBlank { playlist.songs.firstOrNull()?.cover.orEmpty() },
                                Modifier.fillMaxWidth().aspectRatio(1f).onGloballyPositioned { coordinates ->
                                    coverBounds = Rect(coordinates.localToWindow(Offset.Zero),
                                        coordinates.localToWindow(Offset(coordinates.size.width.toFloat(), coordinates.size.height.toFloat())))
                                }, 480, cornerRadius = 18.dp)
                            Text(playlist.name, Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp), color = COUITheme.colorScheme.labelPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${playlist.count.takeIf { it > 0 } ?: playlist.songs.size} 首 · ${when (playlist.source) { "ncm", "netease" -> "网易云音乐"; "qqmusic" -> "QQ 音乐"; "kugou" -> "酷狗音乐"; "qishui" -> "汽水音乐"; "bilibili" -> "哔哩哔哩"; else -> "CurrentMusic" }}",
                                Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 12.dp), fontSize = 12.sp, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .5f))
                        }

  }
  if(onRemote==null&&d.cards.isNotEmpty()&&category==PlaylistCategory.ALL){
   item(span={GridItemSpan(maxLineSpan)}){SettingsListHeader("推荐歌单")}
   items(d.cards.size){i->val c=d.cards[i];MusicArtworkCard(c.pic,c.name,c.count+" 首",{d.route(Page(c.name,"歌单详情",c.id))},Modifier.fillMaxWidth())}
  }
 }
 }
}
@Composable private fun PlaylistTrack(d:TabletModel,rows:List<Song>,index:Int,showAlbumColumn:Boolean,editable:Boolean){
 val song=rows[index]
 val local=d.localFor(song)
 val selected=if(local!=null)d.s.current==local else d.s.current?.song?.musicSource==song.musicSource && d.s.current?.song?.id== -song.id
 val liked=if(local!=null)local.file.stable() in d.s.liked else if(song.alternate)d.platformLikes[song.musicSource to song.id]==true else d.api.library.liked(song.id)
 val pending=local==null&&d.loading==song.id
 val inWideCard=true
 val trackNumber:Int?=index+1
 val colors=COUITheme.colorScheme
 val primary:()->Unit={d.play(rows,index)}
 var menu by remember(song){mutableStateOf(false)}
 val dark=!LocalDesktopLight.current
    val rowShape = remember { RoundedCornerShape(14.dp) }
    val rowHighlight = if (inWideCard && selected) {
        colors.primary.copy(alpha = if (dark) .14f else .09f)
    } else Color.Transparent
    Row(Modifier.fillMaxWidth()
        .clip(rowShape)
        .background(rowHighlight)
        .testTag("playlist_song_${song.id}")
        .pointerGlow(!pending).combinedClickable(
            enabled=!pending,role=Role.Button,onClick=primary,onLongClick={menu=true})
        .padding(horizontal = if (inWideCard) 8.dp else 4.dp, vertical = if (inWideCard) 8.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if(trackNumber!=null){
            Text(
                trackNumber.toString(),
                Modifier.width(30.dp),
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) colors.primary else colors.labelPrimary.copy(alpha = .42f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
        }
        if(local!=null)Cover(local,Modifier.size(44.dp),10) else MusicCover(song.cover,Modifier.size(44.dp),160,10.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(song.name, Modifier.weight(1f, fill = false),
                    fontSize = if (inWideCard) 15.sp else 16.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (selected) colors.primary else colors.labelPrimary)
                if (song.hasMv) {
                    Box(
                        Modifier.clip(RoundedCornerShape(4.dp))
                            .background(colors.primary.copy(alpha = .14f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text("MV", fontSize = 9.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if(liked)Icon(MusicIcons.Heart,"已喜欢",Modifier.size(12.dp),tint=colors.primary)
                val subtitle = if (pending) "正在加载…"
                else if (showAlbumColumn) song.artists.ifBlank { song.album }
                else listOf(song.artists, song.album).filter(String::isNotBlank).joinToString(" · ")
                Text(subtitle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelPrimary.copy(alpha = .5f))
            }
        }
        if (showAlbumColumn) {
            Text(
                song.album,
                Modifier.weight(0.45f).padding(horizontal = 10.dp),
                fontSize = 12.5.sp,
                color = colors.labelPrimary.copy(alpha = .46f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (inWideCard) {
            val durationText = remember(song.durationMs) { formatTrackDuration(song.durationMs) }
            if (durationText.isNotEmpty()) {
                Text(
                    durationText,
                    Modifier.width(44.dp),
                    fontSize = 12.sp,
                    color = colors.labelPrimary.copy(alpha = .44f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    maxLines = 1,
                )
            }
        }
        Box{
          RoundIconButton({menu=true},Modifier.size(36.dp)){Icon(Icons.Default.MoreVert,"歌曲操作",Modifier.size(19.dp),tint=colors.labelPrimary.copy(alpha=.46f))}
          DropdownMenu(menu,{menu=false}){
           if(local!=null)RoundedMenuItem({menu=false;d.s.heart(local)}){Label(if(liked)"取消本机收藏" else "收藏到本机")}
           else CloudActions(d,song,editable){menu=false}
          }
        }
    }
}
data class WideState(val title:String,val songs:List<Song>,val loading:Boolean)
@Composable fun PlaylistDetailBody(d:TabletModel,p:Page,state:WideState,heroCover:String,heroOrigin:String,heroDescription:String,playlists:List<Playlist>,error:Boolean,retry:()->Unit,frame:java.awt.Frame){
 val list=rememberLazyListState()
 var query by rememberSaveable{mutableStateOf("")}
 val sortKey=if(p.kind=="平台详情")"platform.${d.s.opt.platform.name}.${p.name}" else if(p.kind=="网易云喜欢")"playlist.likes.recent" else "playlist.${p.kind}.${p.id}"
 val order=d.s.opt.scores[sortKey]?.toInt()?:0
 var sortOpen by remember{mutableStateOf(false)}
 var infoOpen by remember{mutableStateOf(false)}
 val selecting=false
    val songs = remember(state.songs, query, order) {
        val filtered = if (query.isBlank()) state.songs else {
            val needle = MusicSearchQuery(query)
            state.songs.filter { needle.matches(*it.displayNames.toTypedArray(), it.artists, it.album) }
        }
        if (order == 1 || order == 2) {
            val collator = java.text.Collator.getInstance(java.util.Locale.SIMPLIFIED_CHINESE).apply {
                strength = java.text.Collator.PRIMARY
            }
            if (order == 1) filtered.sortedWith { left, right -> collator.compare(left.name, right.name) }
            else filtered.sortedWith { left, right -> collator.compare(left.artists, right.artists) }
        } else {
            filtered
        }
    }

 LaunchedEffect(query,order){list.scrollToItem(0)}
 val title=state.title
 val collectionKind=if(p.kind=="专辑")"专辑" else "歌单"
 val durationSummary=playlistDurationLabel(state.songs)
 val cover=heroCover.ifBlank{state.songs.firstOrNull()?.cover.orEmpty()}
 val tint=rememberStyleTint(cover)
 val canPlay=!d.s.busy
 val editable=p.kind=="歌单详情"&&playlists.any{it.id==p.id&&it.nativeOwned&&!it.nativeLiked}
 fun start(shuffle:Boolean){
  if(songs.isEmpty())return
  d.s.mode=if(shuffle)PlaybackMode.SHUFFLE else PlaybackMode.LIST;d.s.queue.setMode(d.s.mode)
  d.play(songs,if(shuffle)songs.indices.random() else 0)
 }
 fun share(){
  val link=when(p.kind){"专辑"->"https://music.163.com/album?id="+p.id;"歌单详情"->"https://music.163.com/playlist?id="+p.id;else->durationSummary}
  copyText("$title · $link");d.s.info("已复制")
 }
 if(infoOpen)androidx.compose.material.AlertDialog(onDismissRequest={infoOpen=false},title={Text(title)},text={
  Text(listOf(heroOrigin,durationSummary,heroDescription).filter(String::isNotBlank).joinToString("\n"),Modifier.edgeScroll(rememberScrollState()))
 },confirmButton={MusicTextAction("关闭",{infoOpen=false})})
 BoxWithConstraints(Modifier.fillMaxSize()){
  val contentWidth=maxWidth-LocalRailInset.current
  val topInset=52.dp
  val bottomClearance=0.dp
  val searchClearance=0.dp
  val localCover=state.songs.firstOrNull()?.let(d::localFor)
  SideEffect{if(d.page==p&&d.playlistArt!=(p to cover))d.playlistArt=p to cover}
  Row(Modifier.fillMaxWidth().height(topInset).padding(start=LocalRailInset.current).padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically){
   RoundIconButton({d.back()}){Icon(MusicIcons.Back,"返回",tint=white)}
   Label(title,19,white,bold,Modifier.weight(1f))
   if(p.kind=="本地音乐"){
    MusicTextAction("导入文件夹",{d.s.choose(frame,folder=true)})
    MusicTextAction("导入歌曲",{d.s.choose(frame)})
   }
   if(p.kind=="我喜欢")MusicTextAction("账号登录",{d.go(THIRD_PARTY)})
   if(p.kind=="网易云喜欢"||p.kind=="我喜欢")MusicTextAction("刷新",{retry()})
   if(p.kind=="私人漫游")MusicTextAction("换一批",retry)
   if(p.kind=="歌单详情"&&d.profile!=null&&!error&&!state.loading)PlaylistOptions(d,p,playlists)
   GlassDockedSearch(query,{query=it},Modifier.width(230.dp).height(42.dp),placeholder="搜索歌曲、歌手",onCancel={query=""})
  }
                val dark = !LocalDesktopLight.current
                val colors = COUITheme.colorScheme
                val cardShape = remember { RoundedCornerShape(24.dp) }
                val cardBg = colors.cardBackground.copy(alpha = if (dark) .86f else .94f)
                val cardBorder = colors.labelPrimary.copy(alpha = if (dark) .08f else .06f)
                val leftWidth = (contentWidth * 0.29f).coerceIn(292.dp, 344.dp)
                val rightWidth = contentWidth - leftWidth - 60.dp
                val showAlbumColumn = rightWidth >= 520.dp
                val paneBottom = 16.dp + maxOf(bottomClearance, searchClearance)
                Row(
                    Modifier.fillMaxSize()
                        .padding(start = LocalRailInset.current+20.dp, end = 20.dp, top = topInset + 8.dp, bottom = paneBottom),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Column(
                        Modifier.width(leftWidth).fillMaxHeight()
                            .edgeScroll(androidx.compose.foundation.rememberScrollState()).padding(bottom=94.dp),
                    ) {
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(cardShape)
                                .background(cardBg)
                                .border(1.dp, cardBorder, cardShape)
                                .padding(20.dp)
                                .testTag("playlist_hero"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val coverShape = remember { RoundedCornerShape(20.dp) }
                            if(localCover!=null)Cover(localCover,Modifier.size(196.dp),20) else
                            StyleArtwork(
                                cover,
                                Modifier.size(196.dp)
                                    .dropShadow(coverShape, Shadow(radius = 18.dp, color = Color.Black, alpha = if (dark) .32f else .14f))
                                    .clip(coverShape)
                                    .testTag("playlist_cover"),
                                tint,
                                pixels = 768,
                                pending = state.loading && cover.isBlank(),
                                contentDescription = "歌单封面",
                            )
                            Column(
                                Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    title,
                                    modifier = Modifier,
                                    fontSize = 21.sp,
                                    lineHeight = 27.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.labelPrimary,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (songs.isNotEmpty()) "$heroOrigin · $durationSummary" else heroOrigin,
                                    fontSize = 12.sp,
                                    color = colors.labelSecondaryVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    maxLines = 2,
                                )
                                if (heroDescription.isNotBlank()) {
                                    Text(
                                        heroDescription,
                                        Modifier.pointerGlow().clickable { infoOpen = true },
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        color = colors.labelSecondaryVariant.copy(alpha = .85f),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        SettingsActionButton("播放全部", { start(false) }, Modifier.weight(1f),
                                            primary = true, enabled = canPlay && songs.isNotEmpty())
                                        SettingsActionButton("随机播放", { start(true) }, Modifier.weight(1f).testTag("playlist_shuffle"),
                                            enabled = canPlay && songs.isNotEmpty())
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        WidePlaylistSecondaryPill("分享", MusicIcons.Share, ::share,
                                            Modifier.weight(1f).testTag("playlist_share"), enabled = state.title.isNotBlank())
                                        WidePlaylistSecondaryPill("${collectionKind}信息", MusicIcons.Info, { infoOpen = true },
                                            Modifier.weight(1f).testTag("playlist_info"))
                                }
                            }
                        }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight()
                            .clip(cardShape)
                            .background(cardBg)
                            .border(1.dp, cardBorder, cardShape),
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                                .testTag("playlist_playback_panel"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicTransportButton("播放全部", { start(false) }, Modifier.size(44.dp).testTag("play_library_all"),
                                prominent = true, enabled = songs.isNotEmpty() && canPlay)
                            Column(
                                Modifier.weight(1f)
                                    .pointerGlow(songs.isNotEmpty()).clickable(enabled = songs.isNotEmpty() && canPlay, role = Role.Button) { start(false) }
                                    .padding(horizontal = 14.dp),
                            ) {
                                Text("播放全部", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (query.isBlank()) durationSummary else "找到 ${songs.size} 首 / 共 ${state.songs.size} 首",
                                    Modifier.padding(top = 2.dp),
                                    fontSize = 12.sp,
                                    color = colors.labelPrimary.copy(alpha = .5f),
                                )
                            }
                            Box{
                            Row(
                                Modifier.clip(CircleShape)
                                    .background(colors.labelPrimary.copy(alpha = if (dark) .08f else .06f))
                                    .pointerGlow().clickable(role = Role.Button) { sortOpen = true }
                                    .testTag("playlist_sort")
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(MusicIcons.Sort, "歌曲排序", Modifier.size(16.dp), tint = colors.labelPrimary.copy(alpha = .82f))
                                Text("排序", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.labelPrimary.copy(alpha = .82f))
                            }
                             DropdownMenu(sortOpen,{sortOpen=false}){
                              listOf(if(p.kind=="网易云喜欢")"最近收藏优先" else "默认顺序","歌名 A–Z","歌手 A–Z").forEachIndexed{i,label->
                               RoundedMenuItem({sortOpen=false;d.s.opt.scores[sortKey]=i.toFloat();d.s.store()}){Label(if(i==order)"✓ $label" else label)}
                              }
                             }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.labelPrimary.copy(alpha = .06f)))
                        if (showAlbumColumn && songs.isNotEmpty() && !selecting) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 22.dp, top = 8.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("#", Modifier.width(30.dp), fontSize = 11.sp,
                                    color = colors.labelPrimary.copy(alpha = .38f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                Spacer(Modifier.width(56.dp))
                                Text("歌曲", Modifier.weight(1f), fontSize = 11.sp, color = colors.labelPrimary.copy(alpha = .38f))
                                Text("专辑", Modifier.weight(0.45f).padding(horizontal = 10.dp), fontSize = 11.sp, color = colors.labelPrimary.copy(alpha = .38f))
                                Text("时长", Modifier.width(44.dp), fontSize = 11.sp,
                                    color = colors.labelPrimary.copy(alpha = .38f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End)
                                Spacer(Modifier.width(40.dp))
                            }
                        }
                        EdgeColumn(
                            Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("playlist_tracks"),
                            state = list,
                            contentPadding = PaddingValues(6.dp,6.dp,6.dp,82.dp),
                        ) {

                            if(state.loading)item{LoadingSongList(3)}
                            if(error)item{MusicTextAction("加载失败，点击重试",retry)}
                            if(!state.loading&&!error&&songs.isEmpty())item{ArtistEmpty(if(query.isBlank())"暂无歌曲" else "没有匹配的歌曲")}
                            itemsIndexed(songs){i,_->PlaylistTrack(d,songs,i,showAlbumColumn,editable)}
                        }
                    }
                }
 }
}
@Composable internal fun PlaylistArtworkBackground(cover:String,local:Track?){
 val dark=!LocalDesktopLight.current
 val ambientOnly=true
 val surface=desktopColors().background
 Box(Modifier.fillMaxSize().clipToBounds().background(surface)){
   val backdrop=Modifier.matchParentSize()
                .graphicsLayer {
                    scaleX = if (ambientOnly) 1.55f else 1.4f
                    scaleY = if (ambientOnly) 1.55f else 1.4f
                    alpha = if (ambientOnly) (if (dark) .46f else .22f) else 1f
                }
                .layout { image, constraints ->
                    // Only the blurred 192px artwork uses a smaller surface. The gradient, text
                    // and controls still draw at the device's native resolution.
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    val child = image.measure(Constraints.fixed((width / 4).coerceAtLeast(1), (height / 4).coerceAtLeast(1)))
                    layout(width, height) {
                        child.placeWithLayer(0, 0) {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = width.toFloat() / child.width
                            scaleY = height.toFloat() / child.height
                        }
                    }
                }
                .blur(if (ambientOnly) 22.dp else 12.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)

   if(local?.pic!=null)Image(local.pic,null,backdrop,contentScale=ContentScale.Crop)
   else if(cover.startsWith("https://")||cover.startsWith("http://"))DeckArtwork(cover,backdrop)
        if (!ambientOnly) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = .30f), Color.Black.copy(alpha = .52f)))))
        }
        // Fade the artwork into the actual list color over the lower half. A flat
        // slope at both ends avoids a dark stripe followed by a short white ramp.
        val fade = remember(surface, ambientOnly) {
            val fadeStart = if (ambientOnly) .12f else .45f
            val fadeSpan = 1f - fadeStart
            Brush.verticalGradient(*buildList {
                add(0f to surface.copy(alpha = if (ambientOnly) .18f else 0f))
                for (step in 0..24) {
                    val t = step / 24f
                    val alpha = t * t * t * (t * (t * 6 - 15) + 10)
                    val blended = if (ambientOnly) .18f + .82f * alpha else alpha
                    add(fadeStart + fadeSpan * t to surface.copy(alpha = blended))
                }
            }.toTypedArray())
        }
        Box(Modifier.matchParentSize().background(fade))
    }
}
