package io.github.currencortex.music.data.song

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal interface RecentPlaybackPersistence {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
}

private class SharedPreferencesRecentPersistence(
    private val preferences: SharedPreferences,
) : RecentPlaybackPersistence {
    override fun read(key: String): String? = preferences.getString(key, null)

    override fun write(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }
}

/** Most recent audio playback on this device, partitioned by source and account. */
class RecentPlaybackStore internal constructor(
    private val persistence: RecentPlaybackPersistence,
    private val source: MusicSource,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(
        context: Context,
        source: MusicSource,
        preferenceName: String = preferenceName(source),
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ) : this(
        persistence = SharedPreferencesRecentPersistence(
            context.applicationContext.getSharedPreferences(preferenceName, Context.MODE_PRIVATE),
        ),
        source = source,
        scope = scope,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val ioMutex = Mutex()
    private val cache = mutableMapOf<String, List<Song>>()
    private val pending = mutableMapOf<String, List<Song>>()
    private val loaded = mutableSetOf<String>()
    private val dirtyVersions = mutableMapOf<String, Long>()
    private val persistedVersions = mutableMapOf<String, Long>()
    private var nextVersion = 0L
    private val mutableRevision = MutableStateFlow(0L)
    val revision = mutableRevision.asStateFlow()

    /** Appends in memory immediately and persists JSON asynchronously off the caller thread. */
    fun add(song: Song, ownerId: String = "") {
        if (song.musicSource != source || song.video) return
        val key = preferenceKey(ownerId)
        synchronized(lock) {
            if (key in loaded) {
                cache[key] = prepend(song, cache[key].orEmpty())
            } else {
                pending[key] = prepend(song, pending[key].orEmpty())
            }
            dirtyVersions[key] = ++nextVersion
        }
        mutableRevision.update { it + 1 }
        scope.launch(ioDispatcher) { persistKey(key) }
    }

    /** Returns the currently cached list in memory without touching disk or decoding JSON. */
    fun cachedSongs(ownerId: String, limit: Int = MAX_ENTRIES): List<Song> {
        val key = preferenceKey(ownerId)
        val clamped = limit.coerceIn(1, MAX_ENTRIES)
        return synchronized(lock) {
            if (key in loaded) cache[key].orEmpty() else pending[key].orEmpty()
        }.take(clamped)
    }

    /** Hydrates from disk on [ioDispatcher] if needed, then returns the latest list. */
    suspend fun loadSongs(ownerId: String, limit: Int = MAX_ENTRIES): List<Song> {
        val key = preferenceKey(ownerId)
        val clamped = limit.coerceIn(1, MAX_ENTRIES)
        synchronized(lock) {
            if (key in loaded) return cache[key].orEmpty().take(clamped)
        }
        return withContext(ioDispatcher) {
            ioMutex.withLock {
                hydrateLocked(key)
                synchronized(lock) { cache[key].orEmpty() }
            }
        }.take(clamped)
    }

    /** Synchronous accessor backed by the in-memory cache; hydrates once on first access if needed. */
    fun songs(ownerId: String, limit: Int = MAX_ENTRIES): List<Song> {
        val key = preferenceKey(ownerId)
        val clamped = limit.coerceIn(1, MAX_ENTRIES)
        synchronized(lock) {
            if (key in loaded) return cache[key].orEmpty().take(clamped)
        }
        val disk = decode(persistence.read(key))
        return synchronized(lock) {
            if (key !in loaded) {
                cache[key] = mergeLists(pending.remove(key).orEmpty(), disk)
                loaded += key
            }
            cache[key].orEmpty()
        }.take(clamped)
    }

    /**
     * Moves any songs played while logged out (`guest` bucket) into [ownerId] once, placing them
     * ahead of older account records and clearing the guest bucket so they are not re-merged into
     * another account later.
     */
    suspend fun mergeGuestInto(ownerId: String) {
        if (ownerId.isBlank()) return
        val targetKey = preferenceKey(ownerId)
        val guestKey = preferenceKey("")
        if (targetKey == guestKey) return
        val changed = withContext(ioDispatcher) {
            ioMutex.withLock {
                hydrateLocked(guestKey)
                hydrateLocked(targetKey)
                val snapshot = synchronized(lock) {
                    val guestSongs = cache[guestKey].orEmpty()
                    if (guestSongs.isEmpty()) return@synchronized null
                    val merged = mergeLists(guestSongs, cache[targetKey].orEmpty())
                    cache[targetKey] = merged
                    cache[guestKey] = emptyList()
                    val targetVer = ++nextVersion
                    val guestVer = ++nextVersion
                    dirtyVersions[targetKey] = targetVer
                    dirtyVersions[guestKey] = guestVer
                    Triple(merged, targetVer, guestVer)
                } ?: return@withLock false
                val (merged, targetVer, guestVer) = snapshot
                persistence.write(targetKey, json.encodeToString(merged))
                persistence.remove(guestKey)
                synchronized(lock) {
                    persistedVersions[targetKey] = targetVer
                    persistedVersions[guestKey] = guestVer
                }
                true
            }
        }
        if (changed) mutableRevision.update { it + 1 }
    }

    /** Waits until all queued persistence work up to this point has completed. */
    internal suspend fun flush() = withContext(ioDispatcher) {
        ioMutex.withLock {
            val dirty = synchronized(lock) {
                dirtyVersions.filter { (key, ver) -> persistedVersions[key] != ver }.keys.toList()
            }
            dirty.forEach { key ->
                hydrateLocked(key)
                persistLocked(key)
            }
        }
    }

    private fun hydrateLocked(key: String): Boolean {
        if (synchronized(lock) { key in loaded }) return false
        val disk = decode(persistence.read(key))
        var changed = false
        synchronized(lock) {
            if (key !in loaded) {
                val before = pending.remove(key).orEmpty()
                val merged = mergeLists(before, disk)
                cache[key] = merged
                loaded += key
                changed = merged != before
            }
        }
        return changed
    }

    private suspend fun persistKey(key: String) {
        val hydratedDiff = ioMutex.withLock {
            val changed = hydrateLocked(key)
            persistLocked(key)
            changed
        }
        if (hydratedDiff) mutableRevision.update { it + 1 }
    }

    private fun persistLocked(key: String) {
        val snapshot = synchronized(lock) {
            val dirty = dirtyVersions[key] ?: return
            if (persistedVersions[key] == dirty) return
            cache[key].orEmpty() to dirty
        }
        val (songs, version) = snapshot
        if (songs.isEmpty()) persistence.remove(key)
        else persistence.write(key, json.encodeToString(songs))
        synchronized(lock) { persistedVersions[key] = version }
    }

    private fun trackKey(song: Song): Pair<Long, String?> =
        song.id to song.externalIds.bilibiliCid?.takeIf(String::isNotBlank)

    private fun prepend(song: Song, existing: List<Song>): List<Song> {
        val key = trackKey(song)
        return (listOf(song) + existing.filterNot { trackKey(it) == key }).take(MAX_ENTRIES)
    }

    private fun mergeLists(primary: List<Song>, secondary: List<Song>): List<Song> =
        (primary + secondary).distinctBy(::trackKey).take(MAX_ENTRIES)

    private fun decode(raw: String?): List<Song> = runCatching {
        raw?.let { json.decodeFromString<List<Song>>(it) }
    }.getOrNull().orEmpty().filter { it.musicSource == source && !it.video }.distinctBy(::trackKey).take(MAX_ENTRIES)

    private fun preferenceKey(ownerId: String) = "songs:${ownerId.ifBlank { "guest" }}"

    companion object {
        const val MAX_ENTRIES = 200

        fun preferenceName(source: MusicSource, storageSuffix: String = ""): String = when (source) {
            MusicSource.QISHUI -> "qishui-recent$storageSuffix"
            MusicSource.QQ_MUSIC -> "qqmusic-recent$storageSuffix"
            MusicSource.KUGOU -> "kugou-recent$storageSuffix"
            else -> "${source.name.lowercase()}-recent$storageSuffix"
        }
    }
}
