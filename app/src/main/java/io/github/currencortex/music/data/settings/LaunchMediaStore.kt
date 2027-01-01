package io.github.currencortex.music.data.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class LaunchMediaStore(context: Context, private val settings: SettingsRepository, suffix: String) {
    private val directory = File(context.noBackupFilesDir, "launch-media$suffix")
    private val resolver = context.applicationContext.contentResolver
    private val mutex = Mutex()

    fun file(media: LaunchMedia): File? = media.normalized().name.takeIf { it.isNotEmpty() }?.let { File(directory, it) }

    // Use a source- and time-specific poster so a slow decoder never shows a different clip.
    suspend fun refreshPoster(media: LaunchMedia) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = settings.snapshot().launchMedia
            if (current.name != media.name || current.start != media.start) return@withContext
            val source = file(current) ?: return@withContext
            writePoster(source, current)
        }
    }

    private fun writePoster(source: File, media: LaunchMedia) {
        val poster = source.launchPoster(media.start)
        val pending = File(directory, poster.name + ".part")
        try {
            val reader = MediaMetadataRetriever()
            val bitmap = try {
                reader.setDataSource(source.path)
                val time = media.start * 1000
                if (android.os.Build.VERSION.SDK_INT >= 27) {
                    reader.getScaledFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST, 1080, 1920)
                } else if (media.width.toLong() * media.height <= 8_400_000) {
                    reader.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST)
                } else null
            } finally {
                reader.release()
            } ?: return
            try {
                pending.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
                check(pending.renameTo(poster))
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            // Poster extraction is optional on older platform codecs.
        } finally {
            pending.delete()
            directory.listFiles()?.filter { it.name.startsWith(source.name + ".") && it != poster }
                ?.forEach { it.delete() }
        }
    }

    suspend fun replace(uri: Uri?) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val previous = settings.snapshot().launchMedia
            val target = uri?.let { File(directory, "${UUID.randomUUID()}.media") }
            var saved = false
            try {
                val next = if (target != null) {
                    require(uri.scheme == "content")
                    check(directory.isDirectory || directory.mkdirs())
                    requireNotNull(resolver.openInputStream(uri)).use { input ->
                        target.outputStream().buffered().use { output ->
                            val buffer = ByteArray(65536)
                            var bytes = 0L
                            while (true) {
                                ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                bytes += n
                                require(bytes <= 200L * 1024 * 1024) { "请选择 200 MB 以内的文件" }
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                    inspect(target).normalized().also { require(it.name.isNotEmpty()) }
                } else LaunchMedia()
                if (target != null && next.video) writePoster(target, next)
                ensureActive()
                withContext(NonCancellable) {
                    settings.edit { it.copy(launchMedia = next) }
                    saved = true
                    file(previous)?.let {
                        val prefix = it.name + "."
                        directory.listFiles()?.filter { f -> f.name.startsWith(prefix) }?.forEach { f -> f.delete() }
                        it.delete()
                    }
                }
            } finally {
                if (!saved && target != null) {
                    target.launchPoster(0).delete()
                    target.delete()
                }
            }
        }
    }

    private fun inspect(file: File): LaunchMedia {
        val path = file.absolutePath
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            require(bounds.outWidth.toLong() * bounds.outHeight <= 200_000_000)
            val swap = runCatching { ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) in 5..8 }
                .getOrDefault(false)
            return LaunchMedia(file.name, if (swap) bounds.outHeight else bounds.outWidth,
                if (swap) bounds.outWidth else bounds.outHeight)
        }
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(path)
            fun number(key: Int) = reader.extractMetadata(key)?.toIntOrNull() ?: 0
            val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val swap = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
            val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION).toLong()
            require(duration >= 500 && width > 0 && height > 0)
            return LaunchMedia(file.name, if (swap) height else width, if (swap) width else height, duration)
        } finally {
            reader.release()
        }
    }
}

internal fun File.launchPoster(start: Long) = File(parentFile, "$name.$start.jpg")
