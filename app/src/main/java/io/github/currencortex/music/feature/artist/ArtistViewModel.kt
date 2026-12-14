package io.github.currencortex.music.feature.artist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.library.*
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class ArtistUiState(val loading: Boolean = true, val artist: Artist? = null, val error: String? = null,
    val songs: List<Song> = emptyList(), val songOffset: Int = 0, val moreSongs: Boolean = false,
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

/** Public artist data: separate biography and pagination failures never hide playable songs. */
class ArtistViewModel(
    val container: AppContainer,
    val id: Long,
    val kugou: Boolean = false,
    val qishuiId: String? = null,
    val biliId: String? = null,
) : ViewModel() {
    val state = MutableStateFlow(ArtistUiState())
    private val tasks = mutableMapOf<String, Job>()
    private var generation = 0
    private var resetAlbums = true
    private var resetMvs = true
    val qishui: Boolean get() = !qishuiId.isNullOrBlank()
    val songsOnly get() = qishui || biliId != null
    private var biliCreator: io.github.currencortex.music.core.alt.BiliPlayback.Creator? = null
    private val artistKey get() = qishuiId ?: id.toString()

    init { viewModelScope.launch {
        container.ready.await()
        if (biliId != null) {
            container.biliSession.revision.collect {
                biliCreator = null
                state.value = ArtistUiState()
                reload()
            }
            return@launch
        }
        combine(
            container.musicSettings.state.map { it.server },
            container.kugou.state.map { if (kugou) it.revision else 0L },
            container.qishui.state.map { if (qishui) it.revision else 0L },
        ) { server, kugouRevision, qishuiRevision -> Triple(server, kugouRevision, qishuiRevision) }
            .distinctUntilChanged().collect {
            state.value = ArtistUiState(); reload()
        }
    } }

    private fun songKey(song: Song): String = when {
        qishui -> song.externalIds.qishuiId?.ifBlank { song.id.toString() } ?: song.id.toString()
        kugou -> song.kugou?.hash?.ifBlank { song.id.toString() } ?: song.id.toString()
        else -> song.id.toString()
    }

    private fun failureMessage(result: AppResult.Failure): String =
        if (kugou || songsOnly) result.message else result.kind.message

    private fun mapQishuiArtist(detail: io.github.currencortex.music.data.qishui.QishuiArtistDetail): Artist = Artist(
        id = id,
        name = detail.name,
        cover = detail.cover,
        description = detail.intro,
        songs = detail.songs,
        more = detail.hasMoreSongs,
        albums = emptyList(),
        briefDesc = detail.intro,
        albumTotal = 0,
        mvTotal = 0,
        songTotal = detail.songCount,
    )

    private fun mapKugouArtist(detail: io.github.currencortex.music.data.kugou.KugouArtistDetail): Artist = Artist(
        id = id,
        name = detail.name,
        cover = detail.cover,
        description = detail.alias,
        songs = detail.songs,
        more = detail.hasMoreSongs,
        albums = emptyList(),
        briefDesc = detail.briefDesc.ifBlank { detail.intro },
        albumTotal = detail.albumCount,
        mvTotal = detail.mvCount,
        songTotal = detail.songCount,
    )

    fun reload() {
        tasks.values.forEach(Job::cancel); tasks.clear()
        val epoch = ++generation
        state.update { it.copy(loading = true, error = null, songsLoading = false, albumsLoading = false,
            songsError = null, albumsError = null) }
        if (biliId != null) {
            state.update { it.copy(profileLoading = true) }
            tasks["main"] = viewModelScope.launch {
                val revision = container.biliSession.revision.value
                val result = appResult {
                    container.bilibili.creatorPage(biliId, 1, revision, null) { profile ->
                        withContext(Dispatchers.Main.immediate) {
                            if (epoch == generation && revision == container.biliSession.revision.value) state.update { previous ->
                                previous.copy(artist = Artist(profile.mid, profile.name, profile.avatar, profile.sign,
                                    emptyList(), false, emptyList(), 0, songTotal = profile.videos),
                                    fans = ArtistFans(profile.fans), profileLoading = false)
                            }
                        }
                    }
                }
                if (epoch != generation || revision != container.biliSession.revision.value) return@launch
                when (result) {
                    is AppResult.Success -> {
                        val page = result.value
                        val profile = page.creator
                        biliCreator = profile
                        val artist = Artist(profile.mid, profile.name, profile.avatar, profile.sign,
                            page.songs, page.more, emptyList(), 0, songTotal = profile.videos)
                        state.value = ArtistUiState(loading = false, artist = artist, fans = ArtistFans(profile.fans),
                            songs = page.songs, songOffset = 1, moreSongs = page.more, biographyLoading = false)
                    }
                    is AppResult.Failure -> {
                        // Retain playable items only when the uploader ID matches, even for duplicate names.
                        val artist = state.value.artist
                        val mid = artist?.id ?: biliId.toLongOrNull()
                        val known = state.value.songs + container.playbackQueue.state.value.songs
                        val matches = if (artist == null || artist.name.isBlank() || known.any {
                                it.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI && mid in it.artistIds
                            }) emptyList() else {
                            val search = appResult { container.bilibili.search(artist.name, 0) }
                            (search as? AppResult.Success)?.value?.songs.orEmpty()
                        }
                        if (epoch != generation || revision != container.biliSession.revision.value) return@launch
                        val songs = (known + matches).filter {
                            it.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI && mid in it.artistIds
                        }.distinctBy(Song::id)
                        state.update { it.copy(loading = false, profileLoading = false, songs = songs, moreSongs = false,
                            error = if (songs.isEmpty()) result.message else "投稿列表暂时不可用，仅显示已找到的作品") }
                    }
                }
            }
            return
        }
        if (qishui) {
            loadQishuiPage(epoch)
            return
        }
        tasks["main"] = viewModelScope.launch {
            when (val result = appResult {
                when {
                    kugou -> container.kugou.artist(artistKey).let { it to mapKugouArtist(it) }
                    else -> null to container.libraryRepository.artist(id)
                }
            }) {
                is AppResult.Success -> if (epoch == generation) state.update { old ->
                    val (kugouDetail, artist) = result.value
                    old.copy(
                        loading = false,
                        artist = artist,
                        songs = artist.songs.distinctBy(::songKey),
                        songOffset = artist.songs.size,
                        moreSongs = artist.more && artist.songs.isNotEmpty(),
                        fans = kugouDetail?.fansCount?.takeIf { it > 0L }?.let { ArtistFans(fans = it, follows = 0L) } ?: old.fans,
                    )
                }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(loading = false, error = failureMessage(result)) }
            }
        }
        if (kugou) loadKugouBioAndProfile()
        else {
            loadBiography(fresh = true)
            loadProfile()
        }
        loadAlbums(reset = true)
        loadMvs(reset = true)
        loadSimilar()
        if (!kugou) tasks["fans"] = viewModelScope.launch {
            when (val result = appResult { container.libraryRepository.artistFans(id) }) {
                is AppResult.Success -> if (epoch == generation) state.update { it.copy(fans = result.value) }
                is AppResult.Failure -> Unit // Optional public counts; never replace unknown data with zero.
            }
        }
    }

    private fun loadQishuiPage(epoch: Int) {
        state.update { it.copy(profileLoading = true, profileError = null) }
        tasks["profile"] = viewModelScope.launch {
            val result = appResult { container.qishui.artistProfile(artistKey) }
            if (epoch != generation) return@launch
            when (result) {
                is AppResult.Success -> state.update { old ->
                    val artist = mapQishuiArtist(result.value)
                    old.copy(artist = artist.copy(cover = artist.cover.ifBlank { old.artist?.cover.orEmpty() }),
                        profileLoading = false)
                }
                is AppResult.Failure -> state.update { it.copy(profileLoading = false, profileError = failureMessage(result)) }
            }
        }
        tasks["main"] = viewModelScope.launch {
            val result = appResult { container.qishui.artistSongs(artistKey) }
            if (epoch != generation) return@launch
            when (result) {
                is AppResult.Success -> state.update {
                    val first = result.value
                    it.copy(loading = false, songs = first.songs, songOffset = first.songs.size, moreSongs = first.hasMore)
                }
                is AppResult.Failure -> state.update { it.copy(loading = false, error = failureMessage(result)) }
            }
        }
    }

    private fun loadKugouBioAndProfile() {
        tasks["bio"]?.cancel()
        tasks["profile"]?.cancel()
        val epoch = generation
        state.update { it.copy(biographyLoading = true, biographyError = null, profileLoading = true, profileError = null) }
        val job = viewModelScope.launch {
            when (val result = appResult { container.kugou.artistProfileAndBio(artistKey) }) {
                is AppResult.Success -> if (epoch == generation) state.update {
                    it.copy(
                        profile = result.value.profile,
                        biography = result.value.biography,
                        profileLoading = false,
                        biographyLoading = false,
                    )
                }
                is AppResult.Failure -> if (epoch == generation) {
                    val message = failureMessage(result)
                    state.update {
                        it.copy(profileLoading = false, profileError = message, biographyLoading = false, biographyError = message)
                    }
                }
            }
        }
        tasks["bio"] = job
        tasks["profile"] = job
    }

    fun loadBiography(fresh: Boolean = true) {
        if (qishui) {
            state.update { it.copy(biographyLoading = false, biographyError = null) }
            return
        }
        if (kugou) {
            loadKugouBioAndProfile()
            return
        }
        tasks["bio"]?.cancel()
        val epoch = generation
        state.update { it.copy(biographyLoading = true, biographyError = null) }
        tasks["bio"] = viewModelScope.launch {
            when (val result = appResult { container.libraryRepository.artistBiography(id, fresh) }) {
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
                if (biliId != null) container.bilibili.creatorPage(biliId, before.songOffset + 1,
                    container.biliSession.revision.value, biliCreator).let { it.songs to it.more }
                else if (qishui) container.qishui.artistSongs(artistKey, before.songOffset).let { it.songs to it.hasMore }
                else {
                    val artist = if (kugou) mapKugouArtist(container.kugou.artist(artistKey, before.songOffset))
                        else container.libraryRepository.artist(id, before.songOffset)
                    artist.songs to artist.more
                }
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
                if (kugou) container.kugou.artistAlbumPage(artistKey, offset, before.albumOrder).let { it.albums to it.hasMore }
                else container.libraryRepository.artistAlbums(id, offset, before.albumOrder)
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
                if (kugou) container.kugou.artistMvs(artistKey, before.displayArtist?.name.orEmpty(), offset).let { it.mvs to it.hasMore }
                else container.libraryRepository.artistMvs(id, offset).let { it.mvs to it.more }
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
                if (kugou) ArtistOverview(
                    songs = emptyList(),
                    albums = emptyList(),
                    artists = container.kugou.similarArtists(artistKey),
                    awardTitle = "",
                    awardCount = 0,
                    awardImages = emptyList(),
                )
                else container.libraryRepository.artistOverview(id)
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
        if (qishui) {
            state.update { it.copy(profileLoading = false, profileError = null) }
            return
        }
        if (kugou) {
            loadKugouBioAndProfile()
            return
        }
        tasks["profile"]?.cancel()
        val epoch = generation
        state.update { it.copy(profileLoading = true, profileError = null) }
        tasks["profile"] = viewModelScope.launch {
            when (val result = appResult { container.libraryRepository.artistProfile(id) }) {
                is AppResult.Success -> if (epoch == generation) state.update { it.copy(profile = result.value, profileLoading = false) }
                is AppResult.Failure -> if (epoch == generation) state.update { it.copy(profileLoading = false, profileError = failureMessage(result)) }
            }
        }
    }
}
