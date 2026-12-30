package io.github.currencortex.music.core.download

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.work.*
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.security.MessageDigest
import java.util.Locale

@Serializable
data class DownloadedSongRecord(
    val uri: String,
    val name: String,
    val qualityLabel: String = "",
    val level: String = "",
    val format: String = "",
    val sampleRate: Int = 0,
    val channelCount: Int = 0,
    val bitrate: Long = 0,
    val bits: Int = 0,
    val size: Long = 0,
    val durationMs: Long = 0,
    val workId: String = "",
) {
    fun inferredFormat(): String = format.ifBlank {
        name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    }

    fun inferredLevel(): String {
        if (level.isNotBlank()) return level
        AudioQuality.entries.firstOrNull { it.label == qualityLabel }?.value?.let { return it }
        if (qualityLabel == "24bit") return "flac24bit"
        return when (inferredFormat()) {
            "flac", "wav" -> AudioQuality.LOSSLESS.value
            else -> ""
        }
    }

    fun toAudioSource(requestedLevel: String = ""): AudioSource = AudioSource(
        url = uri,
        level = inferredLevel().ifBlank { "local" },
        sampleRate = sampleRate,
        channelCount = channelCount,
        format = inferredFormat(),
        validForSeconds = 3600,
        source = DOWNLOAD_SOURCE_TAG,
        requestedLevel = requestedLevel,
        bitrate = bitrate,
        bits = bits,
        size = size,
        durationMs = durationMs,
    )

    companion object {
        const val DOWNLOAD_SOURCE_TAG = "download"
    }
}

internal fun songDownloadKey(song: Song, owner: String): String = buildString {
    append("song-download-${song.musicSource.name}-${song.id}")
    if (owner.isNotBlank()) append("-$owner")
    if (song.directPlaybackOnly) append("-direct")
}

internal fun canDiscoverSongDownload(song: Song, owner: String): Boolean =
    !song.directPlaybackOnly && owner.isEmpty() &&
        (song.musicSource == MusicSource.NETEASE && !song.neteaseCloud || song.privateLibrary)

class SongDownloadManager(context: Context, namespace: String = "") {
    private val context = context.applicationContext
    private val preferences = this.context.getSharedPreferences("song-downloads$namespace", Context.MODE_PRIVATE)
    private val work get() = WorkManager.getInstance(context)
    val directory = MutableStateFlow(preferences.getString("directory", null)?.let(Uri::parse))
    private val hidden = MutableStateFlow(preferences.getStringSet("hidden", emptySet()).orEmpty().toSet())
    private val recordsLock = Any()
    private var completedRecords: MutableMap<String, DownloadedSongRecord> = loadRecords()

    private fun loadRecords(): MutableMap<String, DownloadedSongRecord> = runCatching {
        preferences.getString(RECORDS_KEY, null)?.takeIf { it.isNotBlank() }?.let { raw ->
            ApiJson.decodeFromString<Map<String, DownloadedSongRecord>>(raw).toMutableMap()
        }
    }.getOrNull() ?: mutableMapOf()

    private fun persistRecordsLocked() {
        runCatching {
            preferences.edit().putString(RECORDS_KEY, ApiJson.encodeToString(completedRecords.toMap())).apply()
        }
    }

    fun setDirectory(uri: Uri?) {
        if (uri != null) context.contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        check(preferences.edit().putString("directory", uri?.toString()).commit()) { "文件夹设置保存失败" }
        directory.value = uri
    }
    fun ownerKey(song: Song, accountId: Long, server: String, provider: String, revision: String = ""): String {
        if (song.musicSource !in setOf(MusicSource.QQ_MUSIC,
                MusicSource.KUGOU,
                MusicSource.QISHUI)) return ""
        // Keep showing the account's current download when the selected LX plugin changes.
        // Strip any LX suffix before the Qishui account normalization so direct playback and
        // LX playback share one download row.
        val baseIdentity = provider.substringBefore(":lx:")
        val accountIdentity = if (song.musicSource == MusicSource.QISHUI &&
            baseIdentity.startsWith("qishui:")) baseIdentity.substringBeforeLast(':') else baseIdentity
        val stableRevision = if (song.musicSource == MusicSource.QISHUI) {
            ""
        } else {
            revision
        }
        val raw = "$accountId\n${server.trimEnd('/')}\n$accountIdentity\n$stableRevision"
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
    fun observe(song: Song, owner: String = "") = combine(work.getWorkInfosForUniqueWorkFlow(songDownloadKey(song, owner)), hidden) { items, removed ->
        items.lastOrNull { it.id.toString() !in removed }
    }
    fun start(song: Song, quality: AudioQuality, accountId: Long, server: String, provider: String, neteaseUid: Long = -1,
        navidromeRevision: String = "", lyricsFile: Boolean = false, coverFile: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<SongDownloadWorker>()
            .setInputData(workDataOf("song" to ApiJson.encodeToString(song), "quality" to quality.value,
                "directory" to directory.value?.toString(), "account" to accountId, "server" to server, "provider" to provider,
                "netease_uid" to neteaseUid, "navidrome_revision" to navidromeRevision,
                "lyrics_file" to lyricsFile, "cover_file" to coverFile))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("song-download").build()
        val owner = ownerKey(song, accountId, server, provider, navidromeRevision)
        work.enqueueUniqueWork(songDownloadKey(song, owner), ExistingWorkPolicy.KEEP, request)
    }
    fun cancel(song: Song, owner: String = "") { work.cancelUniqueWork(songDownloadKey(song, owner)) }

    fun recordCompleted(song: Song, owner: String, record: DownloadedSongRecord) {
        synchronized(recordsLock) {
            completedRecords[songDownloadKey(song, owner)] = record
            persistRecordsLocked()
        }
    }

    fun removeCompleted(song: Song, owner: String, workId: java.util.UUID? = null) {
        if (workId != null) hideCompleted(workId)
        synchronized(recordsLock) {
            if (completedRecords.remove(songDownloadKey(song, owner)) != null) persistRecordsLocked()
        }
    }

    /** Hide only the deleted download. Pruning WorkManager would erase every completed song. */
    @Synchronized fun hideCompleted(id: java.util.UUID) {
        val next = hidden.value + id.toString()
        check(preferences.edit().putStringSet("hidden", next).commit()) { "下载记录更新失败" }
        hidden.value = next
    }

    /**
     * Find a readable local download for [song], checking persisted records, WorkManager history,
     * and the standard Downloads/SAF folder so previously downloaded tracks play directly offline
     * and without consuming mobile data. Call on IO.
     */
    fun findPlayable(song: Song, owner: String = ""): DownloadedSongRecord? {
        if (song.video || song.musicSource == MusicSource.LOCAL) return null
        val lookupKey = songDownloadKey(song, owner)
        val hiddenIds = hidden.value

        val indexed = synchronized(recordsLock) { completedRecords[lookupKey] }
        if (indexed != null && indexed.workId !in hiddenIds) {
            if (isReadableAudioUri(indexed.uri)) return indexed
            synchronized(recordsLock) {
                if (completedRecords[lookupKey] == indexed) {
                    completedRecords.remove(lookupKey)
                    persistRecordsLocked()
                }
            }
        }

        val fromWork = runCatching { work.getWorkInfosForUniqueWork(lookupKey).get() }.getOrNull()
            ?.lastOrNull { it.state == WorkInfo.State.SUCCEEDED && it.id.toString() !in hiddenIds }
            ?.let { info ->
                val uri = info.outputData.getString("uri")?.takeIf { it.isNotBlank() } ?: return@let null
                if (!isReadableAudioUri(uri)) return@let null
                DownloadedSongRecord(
                    uri = uri,
                    name = info.outputData.getString("name").orEmpty(),
                    qualityLabel = info.outputData.getString("quality").orEmpty(),
                    level = info.outputData.getString("level").orEmpty(),
                    format = info.outputData.getString("format").orEmpty(),
                    sampleRate = info.outputData.getInt("sample_rate", 0),
                    channelCount = info.outputData.getInt("channels", 0),
                    bitrate = info.outputData.getLong("bitrate", 0L),
                    bits = info.outputData.getInt("bits", 0),
                    size = info.outputData.getLong("size", 0L),
                    durationMs = info.outputData.getLong("duration_ms", 0L),
                    workId = info.id.toString(),
                )
            }
        if (fromWork != null) {
            recordCompleted(song, owner, fromWork)
            return fromWork
        }

        if (canDiscoverSongDownload(song, owner)) {
            val discovered = findInDownloadFolder(song)
            if (discovered != null) {
                recordCompleted(song, owner, discovered)
                return discovered
            }
        }
        return null
    }

    private fun findInDownloadFolder(song: Song): DownloadedSongRecord? {
        val base = SongDownloadNames.base(song)
        val idPattern = Regex(""" \[${Regex.escape(song.id.toString())}](?: \(\d+\))?$""")
        fun matchesAudioFile(displayName: String): Boolean {
            val dot = displayName.lastIndexOf('.')
            if (dot <= 0 || dot == displayName.lastIndex) return false
            val ext = displayName.substring(dot + 1).lowercase(Locale.ROOT)
            if (ext !in AUDIO_EXTENSIONS) return false
            val stem = displayName.substring(0, dot)
            return stem == base || idPattern.containsMatchIn(stem)
        }
        fun rankCandidate(name: String, size: Long): Pair<Int, Long> {
            val extRank = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                "flac", "wav" -> 3
                "m4a", "ogg", "opus" -> 2
                else -> 1
            }
            return extRank to size
        }

        val candidates = mutableListOf<DownloadedSongRecord>()
        val tree = directory.value
        if (tree != null) {
            runCatching {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree),
                )
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_SIZE,
                    ),
                    null, null, null,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    while (cursor.moveToNext()) {
                        val docId = if (idCol >= 0) cursor.getString(idCol) else null
                        val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                        val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L
                        if (docId != null && name != null && matchesAudioFile(name)) {
                            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString()
                            if (isReadableAudioUri(uri)) {
                                candidates += DownloadedSongRecord(
                                    uri = uri,
                                    name = name,
                                    format = name.substringAfterLast('.', "").lowercase(Locale.ROOT),
                                    size = size,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (candidates.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(
                        MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        MediaStore.MediaColumns.SIZE,
                    ),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                    arrayOf("${Environment.DIRECTORY_DOWNLOADS}/CurrentMusic%", "%[${song.id}]%"),
                    null,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    while (cursor.moveToNext()) {
                        val rowId = if (idCol >= 0) cursor.getLong(idCol) else -1L
                        val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                        val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L
                        if (rowId >= 0 && name != null && matchesAudioFile(name)) {
                            val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, rowId).toString()
                            if (isReadableAudioUri(uri)) {
                                candidates += DownloadedSongRecord(
                                    uri = uri,
                                    name = name,
                                    format = name.substringAfterLast('.', "").lowercase(Locale.ROOT),
                                    size = size,
                                )
                            }
                        }
                    }
                }
            }
        }
        return candidates.maxWithOrNull(compareBy<DownloadedSongRecord> { rankCandidate(it.name, it.size).first }
            .thenBy { rankCandidate(it.name, it.size).second })
    }

    private fun isReadableAudioUri(rawUri: String): Boolean {
        val uri = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return false
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
                fd.length != 0L
            } == true
        }.getOrDefault(false)
    }

    companion object {
        private const val RECORDS_KEY = "completed_records"
        private val AUDIO_EXTENSIONS = setOf("flac", "wav", "m4a", "mp3", "ogg", "opus")
    }
}
