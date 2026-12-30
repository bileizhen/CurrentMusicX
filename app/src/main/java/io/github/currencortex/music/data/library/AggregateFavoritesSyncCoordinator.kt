package io.github.currencortex.music.data.library

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.Song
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
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/**
 * Automatically backfills each logged-in platform's "My Likes" into the user's built-in
 * 流声聚合歌单 (once per server + CurrentMusic account + platform identity, and on explicit refresh),
 * and mirrors live favorite changes via [AggregateFavoriteMirrorQueue].
 */
class AggregateFavoritesSyncCoordinator(
    private val container: AppContainer,
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope,
) {
    private val syncMutex = Mutex()
    private val mirrorQueue = AggregateFavoriteMirrorQueue(
        scope = scope,
        mutex = syncMutex,
        currentSession = { container.aggregateLibrary.captureProjectSession() },
        push = { song, selected, origin, expected ->
            container.aggregateLibrary.setFavorite(song, selected, origin, expectedSession = expected)
        },
        onFailure = { provider, kind, retry ->
            val label = if (retry) "Mirror favorite retry failed" else "Mirror favorite failed"
            container.logger.warn("Aggregate", "$label ($provider): $kind")
        },
    )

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
                combine(accountFlow, serverFlow, container.accountRepository.sessionRevision) { accountId, _, _ -> accountId },
                combine(neteaseFlow, bindingFlow, kugouFlow, qqFlow) { _, _, _, _ -> Unit },
                combine(qishuiFlow, biliFlow) { _, _ -> Unit },
            ) { accountId, _, _ -> accountId }.collectLatest { accountId ->
                if (accountId > 0L) {
                    appResult { syncAllLoggedInPlatforms() }
                } else {
                    mirrorQueue.dropStale(null)
                }
            }
        }
    }

    fun captureMirror(): ((Song, Boolean) -> Unit)? {
        val expected = container.aggregateLibrary.captureProjectSession() ?: return null
        val directNetease = container.neteaseLibrary.directAvailable
        return { song, selected -> mirrorQueue.enqueue(expected, song, selected, directNetease) }
    }

    suspend fun syncAllLoggedInPlatforms(force: Boolean = false): Int {
        val expected = container.aggregateLibrary.captureProjectSession() ?: run {
            mirrorQueue.dropStale(null)
            return 0
        }
        mirrorQueue.dropStale(expected)
        val accountId = container.accountRepository.state.value.account?.id?.takeIf { it > 0L } ?: return 0
        return withContext(Dispatchers.IO) {
            syncMutex.withLock {
                container.bilibili.flushDeferredMirrors()
                val flushedRemovals = mutableSetOf<Pair<String, String>>()
                mirrorQueue.flushPendingLocked(expected, flushedRemovals)
                var totalAdded = 0
                for (provider in AGGREGATE_PROVIDER_ORDER) {
                    if (expected != container.aggregateLibrary.captureProjectSession() ||
                        accountId != container.accountRepository.state.value.account?.id) break
                    val identity = platformIdentity(provider) ?: continue
                    totalAdded += syncOne(expected, accountId, provider, identity, force, flushedRemovals)
                }
                totalAdded
            }
        }
    }

    private fun platformIdentity(provider: String): String? = when (provider) {
        "netease" -> {
            val directUid = container.neteaseSessions.state.value
                .takeIf { it.loggedIn && !it.stale }?.profile?.uid?.takeIf { it > 0L }
            val boundUid = container.bindingRepository.state.value
                ?.takeIf { it.bound && !it.stale }?.profile?.uid?.takeIf { it > 0L }
            val uid = directUid ?: boundUid
            uid?.let { "uid:$it:${aggregateFavoriteOrigin("netease", container.neteaseLibrary.directAvailable)}" }
        }
        "kugou" -> container.kugou.state.value.takeIf { it.loggedIn && it.userId > 0L }?.let { "uid:${it.userId}" }
        "qqmusic" -> container.qqMusic.state.value.takeIf { it.loggedIn && it.uin.isNotBlank() }?.let { "uin:${it.uin}" }
        "qishui" -> container.qishui.state.value.takeIf { it.hasAccountSession && it.effectiveUserId.isNotBlank() }
            ?.let { "uid:${it.effectiveUserId}" }
        "bilibili" -> container.biliSession.profile?.mid?.takeIf { it > 0L && container.biliSession.loggedIn }?.let { "mid:$it" }
        else -> null
    }

    private suspend fun loadSongs(provider: String, force: Boolean): List<Song> = when (provider) {
        "netease" -> container.neteaseLibrary.likedPlaylist(fresh = force).songs
        "kugou" -> container.kugou.likedSongs(fresh = force)
        "qqmusic" -> container.qqMusic.likedSongs(fresh = force)
        "qishui" -> container.qishui.likedSongs(fresh = force)
        "bilibili" -> {
            val revision = container.biliSession.revision.value
            val first = container.bilibili.playlists(1, revision, created = true).rows.firstOrNull()
            if (first == null) emptyList() else container.bilibili.allPlaylistTracks(first.route, revision)
        }
        else -> error("Unsupported aggregate provider")
    }

    private suspend fun syncOne(
        expected: RequestSession,
        accountId: Long,
        provider: String,
        identity: String,
        force: Boolean,
        flushedRemovals: MutableSet<Pair<String, String>>,
    ): Int {
        fun current() = expected == container.aggregateLibrary.captureProjectSession() &&
            accountId == container.accountRepository.state.value.account?.id && identity == platformIdentity(provider)
        val key = markerKey(expected.server, accountId, provider, identity)
        if (!force && store.data.first()[key] == true) return 0
        val origin = aggregateFavoriteOrigin(provider, container.neteaseLibrary.directAvailable)
        val synced = appResult {
            val songs = loadSongs(provider, force)
            if (provider == "bilibili") {
                // Move any newly-resolved Bilibili default-folder removals into mirrorQueue without
                // consuming them before filtering, so mode="merge" cannot re-add removed videos.
                container.bilibili.flushDeferredMirrors()
            }
            if (!current()) return@appResult 0
            val filtered = songs.filterNot { song ->
                val trackId = aggregateTrackId(normalizeAggregateFavoriteSong(song))
                mirrorQueue.hasPendingRemoval(expected, provider, song) ||
                    (trackId != null && (provider to trackId) in flushedRemovals)
            }
            try {
                container.aggregateLibrary.syncPlatformFavorites(provider, filtered, expected, origin).added
            } finally {
                if (expected == container.aggregateLibrary.captureProjectSession()) {
                    mirrorQueue.flushPendingLocked(expected, flushedRemovals)
                }
            }
        }
        if (synced !is AppResult.Success || !current()) return 0
        store.edit { prefs -> if (current()) prefs[key] = true }
        return synced.value
    }

    private fun markerKey(server: String, accountId: Long, provider: String, identity: String): Preferences.Key<Boolean> {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$server|$accountId|$provider|$identity".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return booleanPreferencesKey("aggregate.fav_synced.$provider.$digest")
    }
}
