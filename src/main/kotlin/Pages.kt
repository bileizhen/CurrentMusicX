// CurrentMusicX ProfilePageComponents, NativeMeScreen, DiscoverMusicPage, SettingsScreen
import io.github.currencortex.music.ui.component.nativeui.pointerGlow
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.currencortex.music.ui.component.MusicIcons
@Composable internal fun ProfileDestination(title: String, summary: String?, icon: ImageVector,
    tag: String, iconColor: androidx.compose.ui.graphics.Color = COUITheme.colorScheme.primary, onClick: () -> Unit) {
    ArrowPreference(
        title = title,
        summary = summary,
        startAction = { Icon(icon, null, Modifier.size(24.dp), tint = iconColor) },
        onClick = { onClick() },
        modifier = Modifier.testTag(tag),
    )
}

/** Category title plus one COUI card group; the group draws the rows' corners and dividers. */
@Composable internal fun ProfileCardGroup(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        PreferenceCategory(title = title, marginStartType = PreferenceCategoryMarginStartType.Small)
        SettingsGroup(Modifier.fillMaxWidth().padding(bottom = 16.dp)) { content() }
    }
}
@Composable
internal fun SettingIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color? = null) {
    val modifier = Modifier.size(24.dp)
    if (tint != null) Icon(icon, contentDescription = null, modifier = modifier, tint = tint)
    else Icon(icon, contentDescription = null, modifier = modifier)
}
@Composable
private fun SettingsCategoryCard(
    title: String?,
    content: CardListGroupScope.() -> Unit,
) {
    Column {
        if (title != null) PreferenceCategory(title = title)
        SettingsGroup(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            CardListGroup(content = content)
        }
    }
}
@Composable fun NativeMeScreen(d:TabletModel){
 val colors=COUITheme.colorScheme
 val native=d.profile
 BoxWithConstraints(Modifier.fillMaxSize()){
  val isDualPane=maxWidth>=820.dp
  val leftWidth=(maxWidth*.36f).coerceIn(320.dp,400.dp)
  val identityCard:@Composable ()->Unit={
   val c=d.community
   val state by c.accounts.state.collectAsState()
   val me=c.identity()
   if(state.account!=null&&me!=null){
    ProfileIdentity(d,me,true)
    ProfileCardGroup("音乐服务"){CardListGroup{
     item{ProfileDestination("网易云音乐",native?.name?:"登录网易云音乐",MusicIcons.Headphones,"netease",colors.red){
      if(native==null)d.go("网易云登录") else d.go("歌单")
     }}
     if(native!=null)item{ProfileDestination("退出网易云音乐",null,COUIIcons.Contacts,"logout"){d.logoutMusic()}}
    }}
   }else{
    SettingsGroup{CardListGroup{item{ProfileDestination(if(c.restoring)"正在恢复登录…" else "登录流声音乐","登录状态保存在这台 Mac 上",COUIIcons.Contacts,"current_account",colors.blue){d.go("流声账号")}}}}
   }
   val selected=d.s.opt.platform
   if(selected!=MusicPlatform.NETEASE)ProfileCardGroup("当前音源"){CardListGroup{
    item{ProfileDestination(selected.label,d.platforms.accountName(selected)?:"扫码登录",MusicIcons.Headphones,"platform_account",colors.blue){d.go("音源与网络")}}
   }}
  }
  val library:@Composable ()->Unit={
   ProfileCardGroup("我的音乐"){CardListGroup{
    item{ProfileDestination("我喜欢","网易云音乐",COUIIcons.Favorites,"open_likes",colors.red){d.go("我喜欢")}}
    item{ProfileDestination("歌单","创建与收藏的歌单",COUIIcons.Playlist,"open_playlists",colors.blue){d.go("歌单")}}
    item{ProfileDestination("最近播放","回顾听过的歌曲",COUIIcons.Recent,"open_recent",colors.green){d.go("最近播放")}}
    if(native!=null){
     item{ProfileDestination("音乐云盘","网易云音乐",COUIIcons.CloudFill,"cloud",colors.blue){d.go("音乐云盘")}}
     item{ProfileDestination("云端最近播放","网易云听歌记录",COUIIcons.Recent,"cloud_recent",colors.green){d.go("云端最近播放")}}

    }
    item{ProfileDestination("本机收藏","仅保存在这台 Mac",COUIIcons.Favorites,"local_liked",colors.red){d.go("本机收藏")}}
    item{ProfileDestination("本地音乐","Mac 上的歌曲",COUIIcons.Phone,"open_local_music",colors.azure){d.go("本地音乐")}}
   }}
   val state by d.community.accounts.state.collectAsState()
   ProfileCardGroup("社区"){CardListGroup{
    if(state.account!=null)item{ProfileDestination("我的帖子",null,COUIIcons.Messages,"mine"){d.go("我的帖子")}}
    item{ProfileDestination("用户广场",null,COUIIcons.Contacts,"square"){d.go("用户广场")}}
    item{ProfileDestination("Chat",null,COUIIcons.Messages,"chat"){d.go("Chat")}}
    if(state.account!=null)item{ProfileDestination("账号与安全",null,COUIIcons.Contacts,"account"){d.go("流声账号")}}
   }}
  }
  if(isDualPane)Row(Modifier.fillMaxSize().padding(horizontal=20.dp),horizontalArrangement=Arrangement.spacedBy(20.dp)){
   EdgeColumn(Modifier.width(leftWidth).fillMaxHeight()){item{identityCard()}}
   EdgeColumn(Modifier.weight(1f).fillMaxHeight()){item{library()}}
  }else EdgeColumn(Modifier.fillMaxSize().padding(horizontal=16.dp)){item{identityCard()};item{library()}}
 }
}
@Composable fun DiscoverMusicPage(d:TabletModel){
 Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
 CommunityTabs(d,0)
 fun navigate(path:String){d.go(if(path=="lib/daily")"每日推荐" else "猜你喜欢")}
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    SettingsGroup(Modifier.weight(1f)) {
                        ProfileDestination("每日推荐", "今天的专属歌单", MusicIcons.Play, "discover_daily") { navigate("lib/daily") }
                    }
                    SettingsGroup(Modifier.weight(1f)) {
                        ProfileDestination("猜你喜欢", "沿着喜欢的旋律继续探索", MusicIcons.Heart, "discover_foryou") { navigate("lib/foryou") }
                    }
                }
}
 }
private data class SettingsDestination(
    val key: String,
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val tint: Color? = null,
    val onClick: () -> Unit,
)
@Composable fun SettingsScreen(d:TabletModel){
 val colors=COUITheme.colorScheme
 val account by d.community.accounts.state.collectAsState()
 var query by remember{mutableStateOf("")}
 fun panel(n:String){d.player();d.s.panel=n}
 val allSettings=listOf(
  SettingsDestination("account",account.account?.nickname?:"流声账号","登录与社区资料",COUIIcons.Contacts,colors.blue){d.go("流声账号")},
  SettingsDestination("account","网易云音乐",d.profile?.name?:"音乐账号",COUIIcons.Contacts,colors.red){d.go("我的")},
  SettingsDestination("style","外观","字体、背景和液态玻璃",COUIIcons.Theme,colors.orange){d.go("外观")},
  SettingsDestination("style","桌面悬浮歌词","置顶窗口、字号与翻译",COUIIcons.Messages){d.go("桌面悬浮歌词")},
  SettingsDestination("player","播放","播放模式、倍速、系统媒体控制与 MV 背景",COUIIcons.Play,colors.green){panel("播放设置")},
  SettingsDestination("player","歌词显示","逐字动画、辉光、模糊与行距",COUIIcons.Messages){panel("歌词显示")},
  SettingsDestination("player","音源与网络","音质、预加载与自动匹配歌词",COUIIcons.CloudFill,colors.blue){d.go("音源与网络")},
  SettingsDestination("player","音效","均衡器和预设",COUIIcons.Tune,colors.mint){panel("音效")},
  SettingsDestination("player","音频输出","输出设备、采样率与 MIDI 设置",COUIIcons.VolumeUp){d.go("音频输出")},
  SettingsDestination("community","评论黑名单","管理屏蔽的帖子评论用户",COUIIcons.Contacts){d.go("评论黑名单")},
  SettingsDestination("community","流声服务器","主站与 CDN 延迟",COUIIcons.CloudFill){d.go("流声服务器")},
  SettingsDestination("community","打开音乐链接","网易云音乐或流声帖子分享链接",COUIIcons.CloudFill){d.go("打开音乐链接")},
  SettingsDestination("info","空间管理","存储明细、清理缓存与已导入资源",COUIIcons.File){d.go("空间管理")},
  SettingsDestination("info","导出日志","保存脱敏诊断摘要",COUIIcons.File){d.exportLog()},
  SettingsDestination("info","意见反馈","GitHub Issues",COUIIcons.Messages){d.openExternal("https://github.com/bileizhen/CurrentMusicX/issues")},
  SettingsDestination("info","关于","版本、上游更新和开源许可",COUIIcons.Info){d.go("关于")},
  SettingsDestination("info","开发者选项","本机运行状态与诊断",COUIIcons.Tune){d.go("开发者选项")}
 )
 val destinations=allSettings.filter{account.account!=null||it.title!="网易云音乐"}
 Field("搜索设置",query){query=it}
 Spacer(Modifier.height(12.dp))
 val normalized=query.trim()
    val results = if (normalized.isBlank()) destinations else destinations.filter {
        it.title.contains(normalized, ignoreCase = true) || it.summary.contains(normalized, ignoreCase = true)
    }
 if(results.isEmpty())Label("没有匹配的设置")
 results.groupBy{it.key}.values.forEach{group->SettingsCategoryCard(null){
  group.forEach{row->item{ProfileDestination(row.title,row.summary,row.icon,row.title,row.tint?:colors.blue,row.onClick)}}
 }}
}
@Composable fun SongRow(title:String,subtitle:String,pending:Boolean,onPlay:()->Unit,cover:@Composable ()->Unit,menu:@Composable (()->Unit)->Unit){
 var open by remember{mutableStateOf(false)}
 val colors=COUITheme.colorScheme
 Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).pointerGlow(!pending).combinedClickable(enabled=!pending,onClick=onPlay,onLongClickLabel="预览歌曲与操作",onLongClick={open=true}).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
  cover()
  Column(Modifier.weight(1f).padding(horizontal=12.dp)){
   Text(title,color=colors.labelPrimary,fontSize=16.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
   Text(if(pending)"正在加载…" else subtitle,fontSize=12.sp,color=colors.labelPrimary.copy(alpha=.6f),maxLines=1,overflow=TextOverflow.Ellipsis)
  }
  Box{
   MusicTextAction("⋯",{open=true},enabled=!pending)
   androidx.compose.material.DropdownMenu(open,{open=false}){menu{open=false}}
  }
 }
}
