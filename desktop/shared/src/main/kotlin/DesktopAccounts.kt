import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.profile.*
import io.github.currencortex.music.feature.profile.*
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import io.github.suqi8.coui.kmp.basic.CardListGroup

private val ice = Color(0xff9ccaff)

@Composable private fun RecordBackdrop() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Offset(size.width * .765f, size.height * .36f)
        val r = size.width * .218f
        drawRect(Brush.linearGradient(listOf(Color(0xff172944),Color(0xff376692),Color(0xff50897e))))
        drawRect(Brush.radialGradient(listOf(Color(0xff93e7dd),Color.Transparent),c,r*1.68f))
        drawCircle(Brush.sweepGradient(listOf(Color(0xff142036),Color(0xff304470),Color(0xff10111e),
            Color(0xff547997),Color(0xff11192e),Color(0xff202540),Color(0xff7b9fad),Color(0xff142036)),c),r,c)
        repeat(52) { drawCircle(Color.White.copy(if(it%9==0).18f else .075f),r*(.39f+it*.0115f),c,style=Stroke(.65.dp.toPx())) }
        drawCircle(Color(0xff9ae7d6),r*.345f,c)
        drawCircle(Color(0xff31576a),r*.29f,c,style=Stroke(1.dp.toPx()))
        drawCircle(Color(0xff132438),r*.037f,c)
    }
}

@Composable internal fun AccountBanner(d:TabletModel,user:ProfileUser?,accountPage:Boolean,visitor:Boolean=false) {
    val c=d.community
    var preview by remember(user?.id){mutableStateOf(false)}
    Box(Modifier.fillMaxWidth().height(if(user==null)156.dp else 208.dp).clip(RoundedCornerShape(22.dp))) {
        RecordBackdrop()
        if(user!=null && !user.isVideoBanner) key(user.id,user.bannerUrl) {
            CommunityArt(c.profiles.bannerImageUrl(c.accounts.server,user),"个人横幅",Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.45f),Color.Transparent))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(.62f)))))
        if(accountPage) RoundIconButton({d.back()},Modifier.align(Alignment.TopStart).padding(10.dp)){
            Icon(MusicIcons.Back,"返回",Modifier.size(21.dp),tint=Color.White)
        }
        if(user!=null && accountPage && !visitor) Box(Modifier.align(Alignment.TopEnd).padding(16.dp)
            .clip(CircleShape).background(Color.Black.copy(.38f)).tap("更换横幅"){d.go("更换横幅")}.padding(horizontal=14.dp,vertical=8.dp)){
            Label("更换横幅",13,Color.White)
        }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal=28.dp,vertical=24.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(20.dp)) {
            if(user!=null) Box(Modifier.size(90.dp).background(Color.White.copy(.88f),CircleShape)
                .clip(CircleShape).tap("查看头像"){preview=true},contentAlignment=Alignment.Center){
                UserAvatar(user,c,84.dp)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Label(user?.nickname?.ifBlank{user.username}?:if(accountPage)"登录流声音乐" else "我的音乐",
                        29,Color.White,FontWeight.Bold,Modifier.weight(1f,fill=false))
                    user?.level?.let {
                        Box(Modifier.background(Color.White.copy(.17f),CircleShape).padding(horizontal=10.dp,vertical=4.dp)){
                            Label("Lv. $it",12,Color.White,FontWeight.SemiBold)
                        }
                    }
                }
                if(user!=null){
                    Label("@"+user.username+"   ·   UID "+user.id,13,Color.White.copy(.8f))
                    if(user.bio.isNotBlank())Label(user.bio,14,Color.White.copy(.9f))
                }else Label(if(accountPage)"管理个人资料、帖子和社区消息" else "登录流声账号，查看个人资料与社区动态",14,Color.White.copy(.8f))
            }
            if(user!=null || !accountPage) {
                val action=if(visitor)"查看帖子" else if(user==null)"登录流声" else if(accountPage)"编辑资料" else "账号管理"
                Box(Modifier.clip(CircleShape).background(Color.White).tap(action){if(visitor&&user!=null)d.route(Page("用户帖子","作者帖子",user.id)) else d.go(if(user!=null&&accountPage)"编辑资料" else "流声账号")}
                    .padding(horizontal=21.dp,vertical=11.dp)){Label(action,14,Color(0xff142032),FontWeight.SemiBold)}
            }
        }
    }
    if(preview && user!=null) androidx.compose.ui.window.Dialog(onDismissRequest={preview=false}){
        Box(Modifier.size(300.dp).tap("关闭预览"){preview=false},contentAlignment=Alignment.Center){UserAvatar(user,c,182.dp)}
    }
}

@Composable internal fun AccountDetails(d:TabletModel,user:ProfileUser,logout:()->Unit) {
    val stats=user.stat
    Row(Modifier.fillMaxWidth().padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
        listOf("听歌时长" to listeningDuration(stats.listenMs),"听歌天数" to stats.playDays.toString(),
            "点赞" to stats.likes.toString(),"收藏" to stats.favs.toString(),"歌单" to stats.playlists.toString()).forEachIndexed { i,(label,value) ->
            if(i>0)Spacer(Modifier.width(1.dp).height(28.dp).background(white.copy(.1f)))
            Column(Modifier.weight(if(i==0)1.5f else 1f),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)){
                Label(value,19,white,FontWeight.SemiBold)
                Label(label,12,secondary)
            }
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(20.dp)){
        Column(Modifier.weight(1f)){
            ProfileCardGroup("个人资料"){CardListGroup{
                item{ProfileDestination("更换头像",null,COUIIcons.Contacts,"avatar"){d.go("更换头像")}}
                item{ProfileDestination("头像挂件",null,COUIIcons.Theme,"decoration"){d.go("头像挂件")}}
            }}
            Row(Modifier.padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
                UserRoleBadge(user.role)
                UserIdentityDetails(user.title,user.ipRegion,centered=false)
            }
        }
        Column(Modifier.weight(1f)){
            ProfileCardGroup("社区与隐私"){CardListGroup{
                item{ProfileDestination("我的帖子",null,COUIIcons.Messages,"my_posts"){d.go("我的帖子")}}
                item{ProfileDestination("评论黑名单",null,COUIIcons.Contacts,"blocked"){d.go("评论黑名单")}}
            }}
            var confirm by remember(user.id){mutableStateOf(false)}
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End){
                if(confirm)TabletButton("取消"){confirm=false}
                val label=if(confirm)"确认退出" else "退出流声账号"
                Box(Modifier.clip(CircleShape).tap(label){if(confirm)logout() else confirm=true}.padding(12.dp)){
                    Label(label,14,Color(0xffff8886))
                }
            }
        }
    }
}

internal const val THIRD_PARTY = "第三方账号登录"

@Composable internal fun accountLabel(d:TabletModel,p:MusicPlatform):String? {
    val c=d.platforms
    return when(p){
        MusicPlatform.NETEASE -> d.profile?.name
        MusicPlatform.QQ_MUSIC -> c.qq.state.collectAsState().value.run{nickname.takeIf{loggedIn}}
        MusicPlatform.KUGOU -> c.kg.state.collectAsState().value.run{nickname.takeIf{loggedIn}}
        MusicPlatform.QISHUI -> c.qs.state.collectAsState().value.run{effectiveNickname.takeIf{hasAccountSession}}
        MusicPlatform.BILIBILI -> key(c.session.profileRevision.collectAsState().value){c.session.profile?.uname}
    }
}

@Composable internal fun ThirdPartyAccounts(d:TabletModel,netease:@Composable ()->Unit) {
    var selected by rememberSaveable { mutableStateOf(d.s.opt.platform.name) }
    val platform=MusicPlatform.valueOf(selected)
    val owner by d.community.accounts.state.collectAsState()
    val colors=COUITheme.colorScheme
    LaunchedEffect(owner.account?.id){d.platforms.qq.selectOwner()}
    Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(22.dp)){
        Column(Modifier.width(226.dp).fillMaxHeight().edgeScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                RoundIconButton({d.back()}){Icon(MusicIcons.Back,"返回",Modifier.size(20.dp),tint=white)}
                Label("音乐平台",14,secondary)
            }
            MusicPlatform.entries.forEach { p ->
                val name=accountLabel(d,p)
                val active=p==platform
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if(active)ice.copy(.135f) else Color.Transparent)
                    .tap(p.label){selected=p.name}.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)){
                    PlatformIcon(p,Modifier.size(33.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                        Label(p.label,15,if(active)ice else white,FontWeight.SemiBold)
                        Label(name?.ifBlank{"已登录"}?:"未登录",12,secondary)
                    }
                    if(active)Icon(MusicIcons.Check,"当前选择",Modifier.size(17.dp),tint=ice)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().padding(bottom=12.dp).clip(RoundedCornerShape(22.dp)).background(colors.cardBackground),
            contentAlignment=Alignment.Center){
            key(platform,owner.account?.id){
                Column(Modifier.fillMaxWidth().edgeScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                    if(platform!=MusicPlatform.NETEASE)PlatformAccount(d,platform)
                    else if(owner.account!=null && d.profile==null)netease()
                    else {
                        PlatformIcon(platform,Modifier.size(60.dp))
                        Label("网易云音乐",22,white,FontWeight.Bold)
                        if(owner.account==null){
                            Label("请先登录流声账号，再连接网易云音乐",14,secondary)
                            TabletButton("登录流声账号",true){d.go("流声账号")}
                        }else{
                            Label(d.profile?.name.orEmpty().ifBlank{"已登录"},15,secondary)
                            TabletButton("退出网易云音乐"){d.logoutMusic()}
                        }
                    }
                }
            }
        }
    }
}
