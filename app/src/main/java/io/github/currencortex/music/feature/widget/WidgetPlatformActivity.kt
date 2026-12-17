package io.github.currencortex.music.feature.widget

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.CurrentMusicApplication
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.data.qishui.mergeQishuiRecent
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.*

class WidgetPlatformActivity : ComponentActivity() {
    companion object { const val PLAYLIST = "currentmusic.widget.PLAYLIST" }
    private lateinit var app: AppContainer
    private lateinit var panel: LinearLayout
    private lateinit var platform: MusicPlatform
    private var tab = 0
    private var job: Job? = null
    private val blue = Color.rgb(30,108,245)
    private val platforms = listOf(MusicPlatform.QQ_MUSIC, MusicPlatform.NETEASE, MusicPlatform.KUGOU, MusicPlatform.QISHUI, MusicPlatform.BILIBILI)
    private val icons = platforms.map { io.github.currencortex.music.ui.component.platformIcon(it) }
    private fun dp(n: Int) = (resources.displayMetrics.density*n+.5f).toInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
    private fun label(value: String, size: Int, color: Int = Color.BLACK) = TextView(this).apply {
        text=value; textSize=size.toFloat(); setTextColor(color); gravity=Gravity.CENTER_VERTICAL
        maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.END
    }
    private val current get() = app.playbackQueue.state.value.current
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 30) setTranslucent(true)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setGravity(Gravity.BOTTOM); window.setDimAmount(.32f); setFinishOnTouchOutside(true)
        panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; background=rounded(Color.WHITE,24)
            setPadding(dp(16),dp(12),dp(16),dp(20))
        }
        setContentView(panel)
        lifecycleScope.launch {
            app=(application as CurrentMusicApplication).awaitContainer(); app.ready.await()
            platform=platforms.firstOrNull { it.name==current?.musicSource?.name } ?: app.musicSettings.state.value.musicPlatform
            if(intent.action==PLAYLIST) playlist() else sources()
        }
    }
    private fun header(name: String, tall: Boolean) {
        job?.cancel(); panel.removeAllViews()
        window.setLayout(-1,if(tall) (resources.displayMetrics.heightPixels*.58).toInt() else -2)
        panel.addView(label(name,21).apply { gravity=Gravity.CENTER; setTypeface(null,android.graphics.Typeface.BOLD) },-1,dp(48))
    }
    private fun sources() {
        header("切换音源",false)
        platforms.forEachIndexed { i,p ->
            val active=p.name==current?.musicSource?.name
            val row=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
            row.addView(ImageView(this).apply { setImageResource(icons[i]) },dp(38),dp(38))
            val titles=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(12),0,0,0) }
            titles.addView(label(p.label,17))
            titles.addView(label(if(active) current?.name.orEmpty() else "选择此平台的歌曲",13,Color.DKGRAY))
            row.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
            row.addView(RadioButton(this).apply { isChecked=active; isClickable=false; isFocusable=false })
            row.setOnClickListener { platform=p; tab=0; playlist() }
            panel.addView(row,-1,dp(62))
        }
    }
    private fun chips(options: List<String>, index: Int, choose: (Int)->Unit) {
        val bar=LinearLayout(this)
        options.forEachIndexed { i,name ->
            bar.addView(label(name,13,if(i==index) blue else Color.DKGRAY).apply {
                gravity=Gravity.CENTER
                if(i==index) background=rounded(0xffeaf1ff.toInt(),16)
                setOnClickListener { choose(i) }
            },LinearLayout.LayoutParams(0,dp(36),1f))
        }
        panel.addView(bar,-1,dp(42))
    }
    private fun playlist() {
        header("歌单",true)
        chips(platforms.map { it.label },platforms.indexOf(platform)) { platform=platforms[it]; tab=0; playlist() }
        val first=when(platform) { MusicPlatform.QQ_MUSIC->"本周常听"; MusicPlatform.KUGOU->"当前队列"; else->"最近播放" }
        if (platform == MusicPlatform.BILIBILI) chips(listOf("当前队列"), 0) {}
        else chips(listOf(first,if(platform==MusicPlatform.QISHUI) "为你推荐" else "今日推荐","我的收藏"),tab) { tab=it; playlist() }
        val play=label("▶   播放全部",16).apply { isEnabled=false; alpha=.45f }
        panel.addView(play,-1,dp(44))
        val message=label("正在加载…",14,Color.GRAY); panel.addView(message)
        val list=ListView(this).apply { divider=null }; panel.addView(list,-1,-1)
        val p=platform; val section=tab
        job=lifecycleScope.launch {
            val tracks=try { withContext(Dispatchers.IO) { songs(p,section).filter { it.musicSource.name==p.name } } }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { message.text="未能读取歌单，请检查登录或网络 · 点此重试"; message.setOnClickListener { playlist() }; return@launch }
            if(tracks.isEmpty()) { message.text="此列表暂无歌曲"; return@launch }
            message.visibility=View.GONE
            fun start(index: Int) {
                val player=app.playerController
                if(player.state.value.mode!=PlayerMode.LOCAL || !player.state.value.canControlPlayback) {
                    Toast.makeText(this@WidgetPlatformActivity,"当前播放模式不允许替换队列",Toast.LENGTH_SHORT).show(); return
                }
                player.playList(tracks,index); finish()
            }
            play.isEnabled=true; play.alpha=1f; play.setOnClickListener { start(0) }
            list.adapter=object: BaseAdapter() {
                override fun getCount()=tracks.size
                override fun getItem(position: Int)=tracks[position]
                override fun getItemId(position: Int)=position.toLong()
                override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                    val row=recycled as? LinearLayout ?: LinearLayout(parent.context).apply {
                        orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_VERTICAL; minimumHeight=dp(56)
                        addView(label("",16)); addView(label("",13,Color.GRAY))
                    }
                    val song=tracks[position]
                    (row.getChildAt(0) as TextView).apply { text=song.name; setTextColor(if(song.id==current?.id && song.musicSource==current?.musicSource) blue else Color.BLACK) }
                    (row.getChildAt(1) as TextView).text=song.artists
                    return row
                }
            }
            list.setOnItemClickListener { _,_,index,_-> start(index) }
        }
    }
    private suspend fun songs(p: MusicPlatform, t: Int): List<Song> = when(p) {
        MusicPlatform.NETEASE -> when(t) {
            0->app.libraryRepository.recent(); 1->app.libraryRepository.daily().songs
            else->app.primaryLibrary.likedPlaylist(false)?.songs ?: app.libraryRepository.likedSongs()
        }
        MusicPlatform.QQ_MUSIC -> when(t) {
            0->app.qqMusic.listeningRankPage().entries.map { it.song }; 1->app.qqMusic.daily().songs; else->app.qqMusic.likedSongs()
        }
        MusicPlatform.KUGOU -> when(t) {
            0->app.playbackQueue.state.value.songs; 1->app.kugou.daily().songs; else->app.kugou.likedSongs()
        }
        MusicPlatform.BILIBILI -> app.playbackQueue.state.value.songs
        MusicPlatform.QISHUI -> when(t) {
            0->{
                val a=app.qishui.state.value
                val local=app.qishuiRecent.loadSongs(a.effectiveUserId, limit = 200)
                val remote=if(!a.hasAccountSession) emptyList() else try { app.qishui.recent(limit=100).songs }
                    catch(e: CancellationException) { throw e } catch(e: Exception) { if(local.isEmpty()) throw e else emptyList() }
                mergeQishuiRecent(local,remote)
            }
            1->app.qishui.personalFm(preference="familiar",first=true,limit=100)
            else->app.qishui.likedSongs()
        }
    }
}
