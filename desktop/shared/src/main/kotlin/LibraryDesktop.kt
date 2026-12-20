import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.*
import io.github.currencortex.music.ui.component.nativeui.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import io.github.currencortex.music.core.network.*

data class CloudEdit(val action:String,val target:Page,val song:CloudSong?=null)
internal val CloudEdit.playlistPlatform: MusicPlatform?
 get() = if (action == "加入歌单") song?.let { track ->
  MusicPlatform.entries.firstOrNull { it != MusicPlatform.NETEASE && it.name == track.musicSource.name }
 } else null

internal val TabletModel.visibleEdit: CloudEdit?
 get() = edit?.takeIf { it.playlistPlatform != null || profile != null }

@Composable fun CloudDialog(d:TabletModel,edit:CloudEdit){
 val api=d.api
 val repo=api.library
 val scope=rememberCoroutineScope()
 val platform=edit.playlistPlatform
 val action=edit.action
 val page=edit.target
 val entry=action in listOf("创建歌单","重命名")
 var name by remember(edit){mutableStateOf(if(action=="重命名")page.name else "")}
 var busy by remember{mutableStateOf(false)}
 var error by remember{mutableStateOf("")}
 var attempt by remember{mutableIntStateOf(0)}
 var targets by remember{mutableStateOf<List<Playlist>?>(null)}
 var selected by remember{mutableStateOf<Playlist?>(null)}
 fun dismiss(){if(!busy)d.edit=null}
 LaunchedEffect(edit,attempt){
  if(action=="加入歌单")try{targets=if(platform!=null)withContext(Dispatchers.IO){
   d.platforms.lists(platform).filter{it.nativeOwned&&!it.nativeLiked}.map{
    Playlist(it.id,it.name,it.description,it.cover,it.source,it.ownerId,it.count,it.songs,true,remoteId=it.remoteId)
   }
  } else repo.playlists(true).filter{it.nativeOwned&&!it.nativeLiked}}
  catch(e:CancellationException){throw e}catch(_:Exception){error="无法读取歌单"}
 }
 fun confirm(){
  if(busy||d.api!==api||d.page!=page)return
  busy=true;error=""
  scope.launch{
   try{
    when(action){
     "创建歌单"->repo.create(name)
     "重命名"->repo.rename(page.id,name)
     "删除歌单"->repo.delete(page.id)
     "收藏歌单"->repo.subscribe(page.id)
     "取消收藏歌单"->repo.unsubscribe(page.id)
     "加入歌单"->if(platform!=null)withContext(Dispatchers.IO){d.platforms.addSong(edit.song!!,selected!!.id)} else repo.add(selected!!.id,edit.song!!)
     "移出歌单"->repo.remove(page.id,edit.song!!)

     else->error("unknown action")
    }
    if(api===d.api){
     d.edit=null
     if(action=="删除歌单")d.back()
     if(action=="重命名")d.stack[d.stack.lastIndex]=page.copy(name=name.trim())
     d.s.info((platform?.label?:"网易云音乐")+" · "+action+"成功")
    }
   }catch(e:CancellationException){throw e}
   catch(e:Exception){error=when((e as? ApiException)?.kind){
    ErrorKind.NeteaseSongAlreadyInPlaylist->"这首歌已在歌单中"
    ErrorKind.Forbidden->"没有编辑权限"
    ErrorKind.NeteaseBindingRequired->"请重新登录"
    else->"未确认操作结果，请刷新后查看"
   }}finally{busy=false}
  }
 }
 if(action=="加入歌单"){
  val song=edit.song?:return
  val close by rememberUpdatedState{dismiss()}
  DisposableEffect(d){d.dismissPicker={close()};onDispose{d.dismissPicker=null}}
  val focus=remember{FocusRequester()}
  LaunchedEffect(Unit){focus.requestFocus()}
  Box(Modifier.fillMaxSize().background(Color.Black.copy(.34f)).focusRequester(focus).focusable(),contentAlignment=Alignment.Center){
   Box(Modifier.matchParentSize().clickable(remember{MutableInteractionSource()},indication=null){dismiss()})
   Column(Modifier.width(414.dp).dockGlass(LocalGlassBackdrop.current,RoundedCornerShape(30.dp),modal=true)
    .background(Color.Black.copy(.38f)).padding(22.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
    Row(verticalAlignment=Alignment.CenterVertically){
     Label("加入歌单",21,white,bold,Modifier.weight(1f))
     Label(platform?.label?:d.profile?.name.orEmpty(),13,secondary,m=Modifier.widthIn(max=170.dp))
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(white.copy(.09f)).padding(10.dp),verticalAlignment=Alignment.CenterVertically){
     val playing=d.s.current?.takeIf{it.song.musicSource==song.musicSource&& -it.song.id==song.id}
     if(playing!=null)Cover(playing,Modifier.size(50.dp),10)
     else DeckArtwork(song.pic,Modifier.size(50.dp).clip(RoundedCornerShape(10.dp)))
     Column(Modifier.padding(start=12.dp)){Label(song.name,16,white,bold);Label(song.artists,13,secondary)}
    }
    if(targets==null&&error.isBlank())Label("正在读取歌单…")
    if(targets?.isEmpty()==true)Label("请先在「歌单」创建自己的歌单",14,secondary)
    EdgeColumn(Modifier.heightIn(max=262.dp)){
     items(targets.orEmpty(),key={it.id}){t->
      val on=selected?.id==t.id
      Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if(on)accent.copy(.24f)else Color.Transparent)
       .pointerGlow(!busy).clickable(enabled=!busy){selected=t;error=""}.padding(9.dp),verticalAlignment=Alignment.CenterVertically){
       DeckArtwork(t.cover,Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)))
       Column(Modifier.weight(1f).padding(horizontal=12.dp)){Label(t.name,15);Label("${t.count} 首",12,secondary)}
       RadioButton(on,null,enabled=!busy)
      }
     }
    }
    if(error.isNotBlank())Label(error,14,white)
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
     GlassActionButton("取消",::dismiss,Modifier.weight(1f),enabled=!busy)
     if(targets==null&&error.isNotBlank())GlassActionButton("重新加载",{error="";attempt++},Modifier.weight(1f),primary=true)
     else GlassActionButton(if(busy)"加入中…" else "加入歌单",::confirm,Modifier.weight(1f),primary=selected!=null,enabled=!busy&&selected!=null)
    }
   }
  }
  return
 }
 AlertDialog(onDismissRequest={dismiss()},title={Text(action)},text={
  Column(Modifier.widthIn(min=320.dp,max=450.dp)){
   Label("网易云音乐 · "+(d.profile?.name?:""),13,secondary)
   if(entry)OutlinedTextField(name,{name=it.take(80)},singleLine=true,enabled=!busy,label={Text("歌单名称")})
   else Label(edit.song?.name?:page.name,17)
   if(action=="删除歌单")Label("删除后无法在这里恢复。",14,secondary)
   if(error.isNotBlank())Label(error)
  }
 },confirmButton={TextButton({confirm()},enabled=!busy&&(!entry||name.isNotBlank())&&(action!="加入歌单"||selected!=null)){Text(if(busy)"处理中…" else "确认"+action)}},
 dismissButton={TextButton({dismiss()},enabled=!busy){Text("取消")}})
}
@Composable fun PlaylistOptions(d:TabletModel,p:Page,lists:List<Playlist>){
 var menu by remember{mutableStateOf(false)}
 val current=lists.find{it.id==p.id}
 if(current?.nativeLiked==true)return
 val actions=when{
  current?.nativeOwned==true->listOf("重命名","删除歌单")
  current!=null->listOf("取消收藏歌单")
  else->listOf("收藏歌单")
 }
 Box{
  MusicTextAction("管理歌单",{menu=true})
  DropdownMenu(menu,{menu=false}){
   actions.forEach{item->RoundedMenuItem({menu=false;d.edit=CloudEdit(item,p)}){Label(item)}}
  }
 }
}
