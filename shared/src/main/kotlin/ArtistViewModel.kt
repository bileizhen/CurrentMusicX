import io.github.currencortex.music.data.song.SongDto
import kotlinx.serialization.*
import kotlinx.serialization.json.*
import io.github.currencortex.music.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
@Serializable data class AlbumDto(val id: Long = 0, val name: String = "", val pic: String = "", val artist: String = "",
    val description: String = "", val publishTime: Long = 0, val company: String = "", val size: Int = 0,
    val songs: List<SongDto> = emptyList(), val type: String = "") {
    fun domain() = Album(id, name, pic.replace("http:", "https:"), artist, description, songs.map(SongDto::toDomain), publishTime, size, type)
}
data class Album(val id: Long, val name: String, val cover: String, val artist: String, val description: String, val songs: List<CloudSong>,
    val publishTime: Long = 0, val size: Int = 0, val type: String = "")
@Serializable data class ArtistDto(val id: Long = 0, val name: String = "", val pic: String = "", val alias: String = "",
    val total: Int = 0, val more: Boolean = false, val songs: List<SongDto> = emptyList(),
    val albums: List<AlbumDto> = emptyList(), val albumTotal: Int = 0, val briefDesc: String = "", val mvTotal: Int = 0)
data class Artist(val id: Long, val name: String, val cover: String, val description: String, val songs: List<CloudSong>,
    val more: Boolean, val albums: List<Album>, val albumTotal: Int, val songTotal: Int = 0,
    val briefDesc: String = "", val mvTotal: Int = 0)
@Serializable data class ArtistIntroduction(@SerialName("ti") val title: String = "", @SerialName("txt") val text: String = "")
@Serializable data class ArtistBiography(val briefDesc: String = "", val introduction: List<ArtistIntroduction> = emptyList(), val code: Int = 200)
@Serializable data class ArtistAlbumsDto(val albums: List<AlbumDto> = emptyList(), val more: Boolean = false)
@Serializable data class ArtistMvsDto(val mvs: List<MvDto> = emptyList(), val more: Boolean = false)
@Serializable data class ArtistProfile(
    val name: String = "", val cover: String = "", val avatar: String = "", val alias: String = "",
    val identify: String = "", val briefDesc: String = "", val identities: List<String> = emptyList(),
    val gender: Int = 0, val birthday: Long = 0, val signature: String = "", val createTime: Long = 0,
    val songTotal: Int = 0, val albumTotal: Int = 0, val mvTotal: Int = 0)
@Serializable data class ArtistFans(val fans: Long = 0, val follows: Long = 0)
@Serializable data class ArtistOverviewDto(val songs: List<SongDto> = emptyList(), val albums: List<AlbumDto> = emptyList(),
    val artists: List<ArtistDto> = emptyList(), val awardTitle: String = "", val awardCount: Int = 0,
    val awardImages: List<String> = emptyList())
data class ArtistOverview(val songs: List<CloudSong>, val albums: List<Album>, val artists: List<CatalogEntry>,
    val awardTitle: String, val awardCount: Int, val awardImages: List<String>)
data class CatalogEntry(val id: Long, val name: String, val cover: String, val subtitle: String = "",
    val remoteId: String = "") {
    val stableId get() = remoteId.ifBlank { id.toString() }
}
data class CatalogPage(val entries: List<CatalogEntry>, val more: Boolean, val total: Int = 0)
@Serializable data class MvDto(
    val id: Long = 0,
    val name: String = "",
    val cover: String = "",
    val artistName: String = "",
    val artistId: Long = 0,
    val desc: String? = null,
    val duration: Long = 0,
    val mvHash: String = "",
    val kugou: Boolean = false,
    val artistMid: String = "",
    val mvVid: String = "",
    val qqMusic: Boolean = false,
) {
    fun videoKey(): String = when {
        kugou -> "kugou:${mvHash.ifBlank { id.toString() }}"
        qqMusic -> "qq:${mvVid.ifBlank { id.toString() }}"
        else -> "ncm:$id"
    }

}
internal class ArtistRepository(val api:NetEase){
 private suspend inline fun <reified T> NetEase.get(path:String,params:Map<String,String>):T=
  ApiJson.decodeFromJsonElement(call(path.removePrefix("ncm/"),*params.toList().toTypedArray()))
 private suspend fun <T> backgroundRead(key:String,fresh:Boolean,fn:suspend ()->T)=fn()
    suspend fun artist(id: Long, offset: Int = 0): Artist {
        val d = api.get<ArtistDto>("ncm/artist", mapOf("id" to "$id", "offset" to "$offset", "limit" to "100"))
        return Artist(id, d.name, d.pic.replace("http:", "https:"), d.alias, d.songs.map(SongDto::toDomain), d.more,
            d.albums.map(AlbumDto::domain), d.albumTotal, d.total, d.briefDesc, d.mvTotal)
    }
    suspend fun artistMvs(id: Long, offset: Int = 0): ArtistMvsDto =
        api.get<ArtistMvsDto>("ncm/artist/mv", mapOf("id" to "$id", "offset" to "$offset", "limit" to "20"))
    suspend fun artistProfile(id: Long): ArtistProfile = api.get("ncm/artist/profile", mapOf("id" to "$id"))
    suspend fun artistFans(id: Long): ArtistFans = api.get("ncm/artist/fans", mapOf("id" to "$id"))
    suspend fun artistOverview(id: Long): ArtistOverview {
        val d = api.get<ArtistOverviewDto>("ncm/artist/overview", mapOf("id" to "$id"))
        return ArtistOverview(d.songs.map(SongDto::toDomain).filter { it.id > 0 }.distinctBy { it.id },
            d.albums.map(AlbumDto::domain).filter { it.id > 0 }.distinctBy { it.id },
            d.artists.filter { it.id > 0 && it.id != id }.distinctBy { it.id }
                .map { CatalogEntry(it.id, it.name, it.pic.replace("http:", "https:"), it.alias) },
            d.awardTitle, d.awardCount, d.awardImages)
    }
    suspend fun artistBiography(id: Long, fresh: Boolean = false): ArtistBiography = backgroundRead("artist-bio/$id", fresh) {
        api.get<ArtistBiography>("ncm/artist/desc", mapOf("id" to "$id")).also {
            if (it.code != 200) throw ApiException(if (it.code == 404) ErrorKind.NotFound else ErrorKind.Server, it.code)
        }
    }
    suspend fun artistAlbums(id: Long, offset: Int, order: String = "time"): Pair<List<Album>, Boolean> {
        require(order in setOf("time", "hot"))
        val d = api.get<ArtistAlbumsDto>("ncm/artist/albums", mapOf("id" to "$id", "offset" to "$offset", "limit" to "30", "order" to order))
        return d.albums.map(AlbumDto::domain) to d.more
    }
}
data class ArtistUiState(val loading: Boolean = true, val artist: Artist? = null, val error: String? = null,
    val songs: List<CloudSong> = emptyList(), val songOffset: Int = 0, val moreSongs: Boolean = false,
    val songsLoading: Boolean = false, val songsError: String? = null,
    val albums: List<Album> = emptyList(), val albumOffset: Int = 0, val moreAlbums: Boolean = false,
    val albumsLoading: Boolean = false, val albumsError: String? = null,
    val albumOrder: String = "time",
    val profile: ArtistProfile? = null, val profileLoading: Boolean = false, val profileError: String? = null,
    val fans: ArtistFans? = null,
    val overview: ArtistOverview? = null,
    val mvs: List<MvDto> = emptyList(), val mvOffset: Int = 0, val moreMvs: Boolean = false,
    val mvsLoading: Boolean = false, val mvsError: String? = null,
    val similar: List<CatalogEntry> = emptyList(), val similarLoading: Boolean = false, val similarError: String? = null,
    val biography: ArtistBiography? = null, val biographyLoading: Boolean = true, val biographyError: String? = null) {
    val displayArtist: Artist? get() {
        val base = artist ?: profile?.let { Artist(0, it.name, it.cover, it.alias, emptyList(), false, emptyList(), it.albumTotal) }
        val details = profile ?: return base
        return base?.copy(name = details.name.ifBlank { base.name }, cover = details.cover.ifBlank { base.cover },
            description = details.alias.ifBlank { base.description }, briefDesc = details.briefDesc.ifBlank { base.briefDesc },
            songTotal = details.songTotal, albumTotal = details.albumTotal, mvTotal = details.mvTotal)
    }
}


internal class ArtistViewModel(val id:Long,val repo:ArtistRepository,val viewModelScope:CoroutineScope){
    val kugou=false
    val qishui=false
    val songsOnly=false
    val biliId:String?=null
    val qishuiId:String?=null
    private fun failureMessage(result:AppResult.Failure)="请求失败，请稍后重试"
    private fun songKey(song:CloudSong)=song.id
    val state = MutableStateFlow(ArtistUiState())
    private val tasks = mutableMapOf<String, Job>()
    private var generation = 0
    private var resetAlbums = true
    private var resetMvs = true
    fun reload() {
        tasks.values.forEach(Job::cancel); tasks.clear()
        val epoch = ++generation
        state.update { it.copy(loading = true, error = null, songsLoading = false, albumsLoading = false,
            songsError = null, albumsError = null) }
        tasks["main"] = viewModelScope.launch {
            when (val result = appResult {
                repo.artist(id)
            }) {
                is AppResult.Success -> if (epoch == generation) state.update { old ->
                    val artist=result.value
                    old.copy(
                        loading = false,
                        artist = artist,
                        songs = artist.songs.distinctBy(::songKey),
                        songOffset = artist.songs.size,
                        moreSongs = artist.more && artist.songs.isNotEmpty(),
                    )
                }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(loading = false, error = failureMessage(result)) }
            }
        }
            loadBiography(fresh = true)
            loadProfile()
        loadAlbums(reset = true)
        loadMvs(reset = true)
        loadSimilar()
        if (!kugou) tasks["fans"] = viewModelScope.launch {
            when (val result = appResult { repo.artistFans(id) }) {
                is AppResult.Success -> if (epoch == generation) state.update { it.copy(fans = result.value) }
                is AppResult.Failure -> Unit // Optional public counts; never replace unknown data with zero.
            }
        }
    }
    fun loadBiography(fresh: Boolean = true) {
        tasks["bio"]?.cancel()
        val epoch = generation
        state.update { it.copy(biographyLoading = true, biographyError = null) }
        tasks["bio"] = viewModelScope.launch {
            when (val result = appResult { repo.artistBiography(id, fresh) }) {
                is AppResult.Success -> if (epoch == generation) state.update { it.copy(biography = result.value, biographyLoading = false) }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(biographyLoading = false, biographyError = failureMessage(result)) }
            }
        }
    }
    fun moreSongs() {
        val before = state.value
        if (before.loading || before.songsLoading || !before.moreSongs) return
        val epoch = generation
        state.update { it.copy(songsLoading = true, songsError = null) }
        tasks["songs"] = viewModelScope.launch {
            when (val result = appResult {
                val artist=repo.artist(id,before.songOffset)
                artist.songs to artist.more
            }) {
                is AppResult.Success -> if (epoch == generation) state.update {
                    val (page, hasMore) = result.value
                    val songs = (before.songs + page).distinctBy(::songKey)
                    it.copy(songs = songs, songOffset = before.songOffset + if (biliId != null) 1 else page.size, songsLoading = false,
                        moreSongs = hasMore && page.isNotEmpty() && songs.size > before.songs.size)
                }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(songsLoading = false, songsError = failureMessage(result)) }
            }
        }
    }
    fun moreAlbums() = loadAlbums(reset = resetAlbums)
    fun setAlbumOrder(order: String) {
        require(order in setOf("time", "hot"))
        if (order == state.value.albumOrder) return
        tasks["albums"]?.cancel()
        state.update { it.copy(albumOrder = order, albums = emptyList(), albumOffset = 0, moreAlbums = false) }
        loadAlbums(reset = true)
    }
    private fun loadAlbums(reset: Boolean) {
        if (qishui) return
        val before = state.value
        if (!reset && (before.albumsLoading || (!before.moreAlbums && before.albumsError == null))) return
        tasks["albums"]?.cancel()
        resetAlbums = reset
        val offset = if (reset) 0 else before.albumOffset
        val epoch = generation
        state.update { it.copy(albumsLoading = true, albumsError = null) }
        tasks["albums"] = viewModelScope.launch {
            when (val result = appResult {
                repo.artistAlbums(id, offset, before.albumOrder)
            }) {
                is AppResult.Success -> if (epoch == generation && state.value.albumOrder == before.albumOrder) state.update {
                    resetAlbums = false
                    val albums = ((if (reset) emptyList() else before.albums) + result.value.first).filter { it.id > 0 }.distinctBy(Album::id)
                    it.copy(albums = albums, albumOffset = offset + result.value.first.size, albumsLoading = false,
                        moreAlbums = result.value.second && result.value.first.isNotEmpty())
                }
                is AppResult.Failure -> if (epoch == generation && state.value.albumOrder == before.albumOrder) state.update { it.copy(albumsLoading = false, albumsError = failureMessage(result)) }
            }
        }
    }
    fun moreMvs() = loadMvs(reset = resetMvs)
    private fun loadMvs(reset: Boolean) {
        if (qishui) return
        val before = state.value
        if (!reset && (before.mvsLoading || (!before.moreMvs && before.mvsError == null))) return
        tasks["mvs"]?.cancel()
        resetMvs = reset
        val epoch = generation
        val offset = if (reset) 0 else before.mvOffset
        state.update { it.copy(mvsLoading = true, mvsError = null) }
        tasks["mvs"] = viewModelScope.launch {
            when (val result = appResult {
                repo.artistMvs(id, offset).let { it.mvs to it.more }
            }) {
                is AppResult.Success -> if (epoch == generation) state.update {
                    resetMvs = false
                    it.copy(mvs = ((if (reset) emptyList() else before.mvs) + result.value.first)
                        .filter { mv -> mv.id > 0 || mv.mvHash.isNotBlank() }.distinctBy(MvDto::videoKey),
                        mvOffset = offset + result.value.first.size, mvsLoading = false,
                        moreMvs = result.value.second && result.value.first.isNotEmpty())
                }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(mvsLoading = false, mvsError = failureMessage(result)) }
            }
        }
    }
    fun loadSimilar() {
        if (qishui) return
        tasks["similar"]?.cancel()
        val epoch = generation
        state.update { it.copy(similarLoading = true, similarError = null) }
        tasks["similar"] = viewModelScope.launch {
            when (val result = appResult {
                repo.artistOverview(id)
            }) {
                is AppResult.Success -> if (epoch == generation) state.update {
                    if (kugou) it.copy(similar = result.value.artists, similarLoading = false)
                    else it.copy(overview = result.value, similar = result.value.artists, similarLoading = false)
                }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(similarLoading = false, similarError = failureMessage(result)) }
            }
        }
    }
    fun loadProfile() {
        tasks["profile"]?.cancel()
        val epoch = generation
        state.update { it.copy(profileLoading = true, profileError = null) }
        tasks["profile"] = viewModelScope.launch {
            when (val result = appResult { repo.artistProfile(id) }) {
                is AppResult.Success -> if (epoch == generation) state.update { it.copy(profile = result.value, profileLoading = false) }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(profileLoading = false, profileError = failureMessage(result)) }
            }
        }
    }
}
