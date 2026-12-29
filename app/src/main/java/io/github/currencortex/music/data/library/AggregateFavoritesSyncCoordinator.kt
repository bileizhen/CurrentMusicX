package io.github.currencortex.music.data.library

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

/**
 * Automatically backfills each logged-in platform's "My Likes" into the user's built-in
 * 流声聚合歌单 (once per server + CurrentMusic account + platform identity, and on explicit refresh).
 */
class AggregateFavoritesSyncCoordinator(
    private val container: AppContainer,
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope,
) {
    private val syncMutex = Mutex()
    private val mirrorIntentLock = Any()
    private var mirrorEpoch = 0L
    private val mirrorIntents = mutableMapOf<String, Pair<Long, Boolean>>()

    private fun intentKey(song: Song): String? {
        val json = toAggregateTrackJson(normalizeAggregateFavoriteSong(song)) ?: return null
        val provider = json["provider"]?.toString()?.trim('"') ?: return null
        val id = json["id"]?.toString()?.trim('"') ?: return null
        return "$provider:$id"
    }

    fun start() {
        scope.launch(Dispatchers.IO) {
            container.sessionRestored.await()
            val accountFlow = container.accountRepository.state
                .map { it.account?.id ?: 0L }
                .distinctUntilChanged()
            val serverFlow = container.musicSettings.state
                .map { it.server }
                .distinctUntilChanged()
            val neteaseFlow = container.neteaseSessions.state
                .map { if (it.loggedIn && !it.stale) it.profile?.uid ?: 0L else 0L }
                .distinctUntilChanged()
            val bindingFlow = container.bindingRepository.state
                .map { if (it != null && it.bound && !it.stale) it.profile?.uid ?: 0L else 0L }
                .distinctUntilChanged()
            val kugouFlow = container.kugou.state
                .map { if (it.loggedIn) it.userId else 0L }
                .distinctUntilChanged()
            val qqFlow = container.qqMusic.state
                .map { if (it.loggedIn) it.uin else "" }
                .distinctUntilChanged()
            val qishuiFlow = container.qishui.state
                .map { if (it.hasAccountSession) it.effectiveUserId else "" }
                .distinctUntilChanged()
            val biliFlow = container.biliSession.revision

            combine(
                combine(accountFlow, serverFlow) { a, s -> a to s },
                combine(neteaseFlow, bindingFlow, kugouFlow, qqFlow) { n, b, k, q -> listOf(n, b, k, q) },
                combine(qishuiFlow, biliFlow) { qs, b -> qs to b },
            ) { (accountId, server), _, _ ->
                if (accountId > 0L) "$server|$accountId" else ""
            }.collectLatest { ownerKey ->
                if (ownerKey.isNotEmpty()) {
                    runCatching { syncAllLoggedInPlatforms(force = false) }
                }
            }
        }
    }

    fun mirrorFavoriteAsync(song: Song, selected: Boolean, origin: String = "direct") {
        val expectedSession = container.aggregateLibrary.captureProjectSession() ?: return
        val normalized = normalizeAggregateFavoriteSong(song)
        if (normalized.musicSource.aggregateProviderKey == null) return
        val key = intentKey(normalized)
        val enqueuedEpoch = if (key != null) {
            synchronized(mirrorIntentLock) {
                mirrorEpoch += 1L
                val epoch = mirrorEpoch
                mirrorIntents[key] = epoch to selected
                epoch
            }
        } else null
        scope.launch(Dispatchers.IO) {
            syncMutex.withLock {
                if (container.aggregateLibrary.captureProjectSession() != expectedSession) return@withLock
                if (key != null && enqueuedEpoch != null) {
                    val superseded = synchronized(mirrorIntentLock) {
                        val latest = mirrorIntents[key]
                        latest != null && latest.first > enqueuedEpoch
                    }
                    if (superseded) return@withLock
                }
                try {
                    container.aggregateLibrary.setFavorite(
                        normalized,
                        selected,
                        origin = origin,
                        expectedSession = expectedSession,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    container.logger.warn("Aggregate", "Mirror favorite failed (${normalized.musicSource}): ${error.message}")
                }
            }
        }
    }

    suspend fun syncAllLoggedInPlatforms(force: Boolean = false): Int {
        if (!container.libraryRepository.hasCurrentMusicAccount) return 0
        val accountId = container.accountRepository.state.value.account?.id ?: return 0
        val server = container.musicSettings.state.value.server
        return syncMutex.withLock {
            var totalAdded = 0
            // NetEase (via bound liked playlist so full song metadata is preserved)
            val neteaseUid = container.bindingRepository.state.value?.takeIf { it.bound && !it.stale }?.profile?.uid ?: 0L
            if (neteaseUid > 0L) {
                totalAdded += syncOne(server, accountId, "netease", "uid:$neteaseUid", force, origin = "server") {
                    container.neteaseLibrary.likedPlaylist(fresh = force).songs
                }
            }
            // KuGou Concept
            val kugouState = container.kugou.state.value
            if (kugouState.loggedIn && kugouState.userId > 0L) {
                totalAdded += syncOne(server, accountId, "kugou", "uid:${kugouState.userId}", force, origin = "direct") {
                    container.kugou.likedSongs(fresh = force)
                }
            }
            // QQ Music
            val qqState = container.qqMusic.state.value
            if (qqState.loggedIn && qqState.uin.isNotBlank()) {
                totalAdded += syncOne(server, accountId, "qqmusic", "uin:${qqState.uin}", force, origin = "direct") {
                    container.qqMusic.likedSongs(fresh = force)
                }
            }
            // Qishui Music
            val qishuiState = container.qishui.state.value
            if (qishuiState.hasAccountSession && qishuiState.effectiveUserId.isNotBlank()) {
                totalAdded += syncOne(server, accountId, "qishui", "uid:${qishuiState.effectiveUserId}", force, origin = "direct") {
                    container.qishui.likedSongs(fresh = force)
                }
            }
            // Bilibili (default created favorite folder)
            if (container.biliSession.loggedIn) {
                val biliMid = container.biliSession.profile?.mid ?: 0L
                val revision = container.biliSession.revision.value
                if (biliMid > 0L) {
                    totalAdded += syncOne(server, accountId, "bilibili", "mid:$biliMid", force, origin = "direct") {
                        val folders = container.bilibili.playlists(1, revision, created = true)
                        val first = folders.rows.firstOrNull() ?: return@syncOne emptyList()
                        val songs = mutableListOf<Song>()
                        val seenIds = mutableSetOf<Long>()
                        var page = 1
                        while (true) {
                            val result = container.bilibili.library("bili/folder/${first.id}", page, revision)
                            if (result.songs.isEmpty()) break
                            val fresh = result.songs.filter { seenIds.add(it.id) }
                            if (fresh.isEmpty()) break
                            songs += fresh
                            if (!result.hasMore) break
                            page++
                        }
                        songs
                    }
                }
            }
            totalAdded
        }
    }

    private suspend fun syncOne(
        server: String,
        accountId: Long,
        provider: String,
        platformIdentity: String,
        force: Boolean,
        origin: String,
        loadSongs: suspend () -> List<Song>,
    ): Int {
        val key = markerKey(server, accountId, provider, platformIdentity)
        if (!force && store.data.first()[key] == true) return 0
        val startEpoch = synchronized(mirrorIntentLock) { mirrorEpoch }
        return when (val loaded = appResult { loadSongs() }) {
            is AppResult.Success -> {
                val filtered = synchronized(mirrorIntentLock) {
                    loaded.value.filter { song ->
                        val trackKey = intentKey(song) ?: return@filter false
                        val latest = mirrorIntents[trackKey]
                        // Skip tracks explicitly unliked after this backfill snapshot started.
                        latest == null || latest.first <= startEpoch || latest.second
                    }
                }
                val synced = appResult {
                    container.aggregateLibrary.syncPlatformFavorites(provider, filtered, origin = origin)
                }
                if (synced is AppResult.Success) {
                    store.edit { prefs -> prefs[key] = true }
                    synced.value.added
                } else {
                    0
                }
            }
            is AppResult.Failure -> 0
        }
    }

    private fun markerKey(server: String, accountId: Long, provider: String, identity: String): Preferences.Key<Boolean> {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$server|$accountId|$provider|$identity".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return booleanPreferencesKey("aggregate.fav_synced.$provider.$digest")
    }
}
