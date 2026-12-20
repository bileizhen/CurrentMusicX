import io.github.currencortex.music.core.network.RequestSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

private fun TabletModel.detachMusic(){
 api.gateway.sessions.clear()
 reset()
}
fun TabletModel.logoutMusic(){
 val c=community
 val id=c.accounts.state.value.account?.id?:return
 c.logins.forget(id)
 detachMusic()
 if(c.logins.error)s.info("请检查本机登录数据的文件权限")
}
suspend fun TabletModel.observeAccounts(){
 val c=community
 // Refresh the two independent Qishui grants without delaying startup or requiring a community login.
 s.scope.launch(Dispatchers.IO){
  try{
   val qs=platforms.qs
   if(qs.state.value.loggedIn)io.github.currencortex.music.core.network.appResult{qs.loginStatus()}
   if(qs.state.value.mobileLoggedIn)io.github.currencortex.music.core.network.appResult{qs.renewMobileSession()}
  }finally{
   // Both grants can change the session revision used by the direct resolver.
   qishuiReady.complete(Unit)
  }
 }
 try{c.auth.restore(c.accounts.server)}finally{c.restoring=false}
 c.accounts.sessionRevision.collectLatest{
  c.user=null
  if(profile!=null)detachMusic()
  val id=c.accounts.state.value.account?.id?:run{musicReady.complete(Unit);return@collectLatest}
  val owner=c.session()
  val previous=api
  coroutineScope{
   launch{runCatching{c.profiles.me()}.getOrNull()?.takeIf{it.id==id&&c.session()==owner}?.let{c.user=it}}
   val saved=withContext(Dispatchers.IO){c.logins.music(id)}
   if(owner!=c.session())return@coroutineScope
   if(saved==null||api!==previous){musicReady.complete(Unit);return@coroutineScope}
   api=saved;profile=saved.account()
   // Playback needs the restored client, not the result of the network validation.
   musicReady.complete(Unit)
   // Validate only this Mac's session directly with NetEase. No project binding.
   try{withTimeoutOrNull(10000){saved.call("ncmbind/live")}}
   catch(e:CancellationException){throw e}catch(_:Exception){return@coroutineScope}
   if(owner!=c.session()||api!==saved)return@coroutineScope
   val state=saved.gateway.sessions.snapshot().credential
   if(state.stale){
    c.logins.forget(id)
    detachMusic()
    s.info("网易云登录已过期，请重新登录")
   }else if(state.loggedIn&&state.profile?.uid==profile?.uid){
    profile=state.profile
    c.logins.remember(id,saved)
   }
  }
 }
}

fun TabletModel.acceptMusic(user:CloudAccount,client:NetEase,owner:RequestSession){
 val id=community.accounts.state.value.account?.id?:return
 if(owner.token==null||owner!=community.session())return
 if(profile!=null&&api!==client)detachMusic()
 community.logins.remember(id,client)
 profile=user
 api=client
 if(page.kind!=THIRD_PARTY)go("我的")
 s.info(if(community.logins.error)"本机保存失败，请检查文件权限" else "网易云音乐已登录")
}
