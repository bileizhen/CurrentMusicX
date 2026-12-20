import io.github.currencortex.music.core.media.*
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.download.MediaDownloadTransfer
import io.github.currencortex.music.data.song.AudioSource
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.alt.*
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.data.bilibili.*
import io.github.currencortex.music.data.qqmusic.*
import io.github.currencortex.music.data.kugou.*
import io.github.currencortex.music.data.qishui.*
import io.github.currencortex.music.data.song.MusicSource
import kotlinx.coroutines.*
import okhttp3.Request
import java.io.File
import io.github.currencortex.music.data.library.Playlist

enum class MusicPlatform(val label: String) {
    NETEASE("网易云音乐"), QQ_MUSIC("QQ 音乐"), KUGOU("酷狗音乐"), QISHUI("汽水音乐"), BILIBILI("哔哩哔哩");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: NETEASE }
}

internal suspend fun collectKugouTracks(load:suspend (Int)->KugouUserPlaylistPage):List<CloudSong> {
    val tracks=mutableListOf<CloudSong>()
    val seen=mutableSetOf<List<Pair<Long,Int?>>>()
    var page=1
    while(true){
        currentCoroutineContext().ensureActive()
        val result=load(page++)
        val songs=result.playlist.songs
        // Detect a gateway ignoring the offset without dropping individual repeated tracks.
        if(songs.isNotEmpty()) check(seen.add(songs.map { it.id to it.kugou?.fileId })) {
            "酷狗返回了重复分页，请重新加载歌单"
        }
        tracks.addAll(songs)
        if(!result.hasMore) return tracks
    }
}

class Platforms(private val community:Community) {
    private val http by lazy { ApiClient.defaultHttpClient() }
    private fun store(name:String) = community.logins.platform(name)
    val qq by lazy { QqMusicRepository(community.api, community::session, store("qq"),
        QqDirectMusicClient(deviceGuid=qqPlaybackGuid(support))) }
    val kg by lazy { KugouMusicRepository(store("kugou"),KugouClient(http)) }
    val qs by lazy { QishuiMusicRepository(store("qishui"),http) }
    val session by lazy { BiliSessionStore(store("bili")) }
    val bili by lazy { BilibiliRepository(support,session,subtitleCode={"desktop-ai"}) }

    suspend fun lists(platform:MusicPlatform):List<Playlist> = when(platform){
        MusicPlatform.QQ_MUSIC -> qq.playlists()
        MusicPlatform.KUGOU -> kg.playlists()
        MusicPlatform.QISHUI -> qs.playlists()
        MusicPlatform.BILIBILI -> bili.playlists(1,session.revision.value,true).rows.map { it.playlist(true) }
        else -> emptyList()
    }

    suspend fun addSong(song:CloudSong,target:Long) {
        val platform=MusicPlatform.valueOf(song.musicSource.name)
        val list=lists(platform).first { it.id==target && it.nativeOwned && !it.nativeLiked }
        val id=list.remoteId.ifBlank { list.id.toString() }
        when(platform) {
            MusicPlatform.QQ_MUSIC -> qq.addToPlaylist(id,listOf(song))
            MusicPlatform.KUGOU -> kg.addToPlaylist(target.toInt(),listOf(song))
            MusicPlatform.QISHUI -> qs.addToPlaylist(id,listOf(song))
            MusicPlatform.BILIBILI -> {
                val revision=session.revision.value
                val current=bili.folders(song,revision)
                require(current.folders.any { it.id==target })
                val selected=current.folders.filter { it.selected }.map { it.id }.toSet()
                if(target !in selected) bili.saveFolders(song,current,selected+target,revision)
            }
            else -> error("未知平台")
        }
    }

    suspend fun tracks(platform:MusicPlatform,list:Playlist):List<CloudSong> {
        val id=list.remoteId.ifBlank { list.id.toString() }
        return when(platform){
            MusicPlatform.QQ_MUSIC -> qq.playlist(id).songs
            MusicPlatform.KUGOU -> {
                val owner=kg.session()
                collectKugouTracks { page ->
                    val result=kg.userPlaylistPage(list.id.toInt(),list.name,page=page,pageSize=300)
                    check(owner==kg.session()) { "酷狗账号已更换，请重新打开歌单" }
                    result
                }
            }
            MusicPlatform.QISHUI -> qs.allPlaylistTracks(id)
            MusicPlatform.BILIBILI -> bili.allPlaylistTracks(id,session.revision.value)
            else -> emptyList()
        }
    }

    suspend fun songs(platform:MusicPlatform,page:Page):List<CloudSong> {
        val query = page.name.takeIf { page.kind=="搜索" && page.id!=0L }
        val liked = page.kind=="我喜欢"
        if(page.kind=="发现") when(platform) {
            MusicPlatform.KUGOU -> return kg.newSongs()
            MusicPlatform.QQ_MUSIC -> return qq.chartDetail(qq.chartGroups().flatMap { it.charts }.first().id).entries.map { it.song }
            MusicPlatform.BILIBILI -> return bili.homeSection("bili/chart",session.revision.value,false)
            else -> Unit
        }
        return when(platform) {
            MusicPlatform.QQ_MUSIC -> when {
                liked -> qq.likedSongs(true)
                query!=null -> qq.search(query).songs
                else -> qq.daily().let { it.songs + it.forYou }
            }
            MusicPlatform.KUGOU -> when {
                liked -> kg.likedSongs(true)
                query!=null -> kg.search(query).songs
                else -> kg.daily().let { it.songs + it.forYou }
            }
            MusicPlatform.QISHUI -> when {
                liked -> qs.likedSongs(true)
                query!=null -> qs.search(query).songs
                else -> qs.personalFm(first=true)
            }
            MusicPlatform.BILIBILI -> when {
                query!=null -> bili.search(query,0).songs
                liked -> bili.likedSongs(session.revision.value)
                else -> bili.home(session.revision.value,1).let { it.picks + it.chart + it.latest }
            }
            else -> emptyList()
        }.distinctBy { it.id }
    }

    suspend fun refreshLike(song:CloudSong):Boolean = when(song.musicSource) {
        MusicSource.QQ_MUSIC -> qq.refreshLiked(song)
        MusicSource.KUGOU -> kg.refreshLiked(song)
        MusicSource.QISHUI -> qs.refreshLiked(song)
        MusicSource.BILIBILI -> {
            val revision=session.revision.value
            check(session.loggedIn)
            bili.refreshVideo(song,revision)
            checkNotNull(bili.states.value[song.id]?.takeIf { it.revision==revision }?.liked)
        }
        else -> error("未知平台")
    }

    suspend fun setLike(song:CloudSong, desired:Boolean) = when(song.musicSource) {
        MusicSource.QQ_MUSIC -> qq.toggleLiked(song,desired)
        MusicSource.KUGOU -> kg.toggleLiked(song,desired)
        MusicSource.QISHUI -> qs.toggleLiked(song,desired)
        MusicSource.BILIBILI -> bili.toggleLike(song,session.revision.value,desired)
        else -> error("未知平台")
    }

    fun audioRequest(song: io.github.currencortex.music.data.song.Song, quality: AudioQuality,
        supportsDolby: Boolean = false, supportsVivid: Boolean = false): AudioRequest {
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC) {
            qq.selectOwner()
            return AudioRequest(song.id, quality, community.accounts.state.value.account?.id ?: 0L,
                qq.session(), qq.audioIdentity, song)
        }
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU)
            return AudioRequest(song.id, quality, 0L, kg.session(), kg.audioIdentity, song)
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI)
            return AudioRequest(song.id, quality, 0L, qs.session(), qs.audioIdentity, song)
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI) {
            val accountId = session.profile?.mid ?: 0L
            return AudioRequest(song.id, quality, accountId,
                RequestSession("https://api.bilibili.com/", null, session.revision.value),
                "bilibili:$accountId:${session.audioIdentity}", song,
                supportsDolby = supportsDolby && quality == AudioQuality.AUTO)
        }
        error("Unsupported source")
    }
    private val mediaClient = okhttp3.OkHttpClient.Builder().addNetworkInterceptor { chain ->
        val request = chain.request()
        val additions = session.mediaHeaders(request.url)
        val prepared = if (additions.isEmpty()) request else request.newBuilder().apply {
            additions.forEach { (name, value) -> header(name, value) }
        }.build()
        chain.proceed(prepared)
    }.build()
    // Desktop stores completed tracks in Library. Temporary streams are never offline hits.
    private object Streams : AudioCacheStore {
        override fun validateLocalUri(uri:java.net.URI)=error("Local files use Library")
        override fun rememberedSourceKey(requestKey:String):String?=null
        override fun completePreviewKey(requestKey:String):String?=null
        override fun rememberSelection(requestKey:String,sourceKey:String){}
        override fun rememberSource(key:String,source:AudioSource){}
        override fun completeSource(key:String):AudioSource?=null
        override fun completeSourcesForPrefix(songPrefix:String)=emptyList<Pair<String,AudioSource>>()
    }
    private val transfer=MediaDownloadTransfer(mediaClient)
    private fun valid(r:AudioRequest):Boolean {
        val active=audioRequest(requireNotNull(r.song),r.quality)
        return active.session==r.session && active.providerIdentity==r.providerIdentity && active.accountId==r.accountId
    }
    private val resolver=AudioSourceResolver(Streams,community::session,
        validateRequest=::valid,loadTrack={r ->
            val song=requireNotNull(r.song)
            when(song.musicSource){
                MusicSource.QQ_MUSIC -> qq.source(song,r.quality)
                MusicSource.KUGOU -> kg.source(song,r.quality)
                MusicSource.QISHUI -> qs.source(song,r.quality,r.refresh)
                MusicSource.BILIBILI -> bili.source(song,r.quality,r.supportsDolby)
                else -> throw Unavailable()
            }
        },load={_,_,_->throw Unavailable()})
    suspend fun audio(song:CloudSong,dir:File,quality:AudioQuality,early:((CloudAudio,Long)->Unit)?=null):CloudAudio {
        val request=audioRequest(song,quality)
        val initial=resolver.resolve(request).source
        val source=if(song.musicSource==MusicSource.QISHUI && initial.preview && qs.state.value.loggedIn)
            resolver.resolve(request,refresh=true).source else initial
        val ext=if(source.format.lowercase()=="aac") "m4a" else source.format.lowercase().takeIf { it in listOf("flac","mp3","m4a","ogg","wav","aac","mp4") } ?: "m4a"
        val file=File.createTempFile("stream-","."+ext,dir).apply { deleteOnExit() }
        try {
            val key=if(song.musicSource==MusicSource.QISHUI)qs.cencKeyFor(source.url) else null
            val progressive = early != null && key==null &&
                !source.preview && ext in setOf("mp3","flac","mp4","m4a")
            val offer: ((Long)->Unit)? = if (!progressive) null else { size ->
                check(valid(request))
                if(ext !in setOf("mp4","m4a") || file.hasInitialMovieBox())
                    early.invoke(CloudAudio(file,false,source.clipStartMs,source.level),size)
            }
            transfer.fetch(source.url,file,192L*1024*1024,emptyMap(),offer){_,_->}
            check(valid(request))
            key?.let {
                QishuiCencMp4Decryptor.decryptFileInPlace(file,it)
            }
            if(!Audio.decodable(file.absolutePath)) throw BadAudio()
            return CloudAudio(file,source.preview,source.clipStartMs,source.level)
        } catch(e:Exception) {
            file.delete()
            resolver.invalidate()
            throw e
        }
    }
}

fun TabletModel.switchPlatform(next:MusicPlatform) {
    if(s.opt.platform==next) return
    if(page.kind=="搜索"||page.kind=="音源与网络"){
        val current=page
        stack.clear()
        stack.add(Page("首页"))
        stack.add(current)
    }
    s.opt.platform=next
    s.store()
    if(page.kind !in setOf("搜索","音源与网络")) go("首页")
}

fun Platforms.accountName(p:MusicPlatform):String? = when(p) {
    MusicPlatform.QQ_MUSIC -> qq.state.value.run { nickname.takeIf { loggedIn } }
    MusicPlatform.KUGOU -> kg.state.value.run { nickname.takeIf { loggedIn } }
    MusicPlatform.QISHUI -> qs.state.value.run { effectiveNickname.takeIf { hasAccountSession } }
    MusicPlatform.BILIBILI -> session.profile?.uname
    else -> null
}

// A growing ISO media file needs the complete movie metadata before playback.
private fun File.hasInitialMovieBox()=java.io.RandomAccessFile(this,"r").use { input ->
    val end=input.length()
    var pos=0L
    while(pos+8<=end){
        input.seek(pos)
        val size=input.readInt().toLong() and 0xffffffffL
        val type=input.readInt()
        if(size<8 || size>end-pos)break
        if(type==0x6d6f6f76)return@use true // moov
        pos+=size
    }
    false
}
