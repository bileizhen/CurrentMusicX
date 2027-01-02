package io.github.currencortex.music.feature.mv

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.inspector.frame.FrameExtractor
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

internal data class MvRendition(val source: MusicSource, val videoId: String, val quality: Int)

internal fun Song.mvRendition(quality: Int = videoQuality): MvRendition? {
    val videoId = when (musicSource) {
        MusicSource.KUGOU -> kugou?.mvHash
        MusicSource.QQ_MUSIC -> qqMusic?.mvVid
        else -> null
    }?.takeIf(String::isNotBlank) ?: mv.takeIf { it > 0 }?.toString() ?: return null
    return MvRendition(musicSource, videoId, quality)
}

internal suspend fun AppContainer.resolveMvVideo(song: Song): String = withContext(Dispatchers.IO) {
    when (song.musicSource) {
        MusicSource.KUGOU -> kugou.mvSourceForVideo(song, song.videoQuality)
        MusicSource.QQ_MUSIC -> qqMusic.mvSourceForVideo(song, song.videoQuality)
        MusicSource.QISHUI -> throw ApiException(ErrorKind.AudioUnavailable, userMessage = "汽水音乐不提供 MV")
        else -> libraryRepository.mvSource(song.mv, song.videoQuality)
    }
}

internal data class MvFraming(val bars: MvBlackBars, val originalAspectRatio: Float) {
    val croppedAspectRatio get() = bars.contentAspectRatio(originalAspectRatio)
}

/** Decides framing before the item is handed to a visible player. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class MvCropPreloader(private val context: Context) {
    private data class ScanKey(val rendition: MvRendition, val url: String)
    internal data class Scan(val framing: MvFraming?, val height: Int, val mark: Boolean)

    private val scans = LruCache<ScanKey, Scan>(128)
    private val scanLock = Mutex()
    private val loadPolicy = object : DefaultLoadErrorHandlingPolicy(0) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo) = C.TIME_UNSET

        override fun getFallbackSelectionFor(
            fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
            loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
        ): LoadErrorHandlingPolicy.FallbackSelection? = null
    }

    suspend fun framing(key: MvRendition?, item: MediaItem, headers: Map<String, String> = emptyMap()): MvFraming? =
        analyze(key, item, headers)?.framing

    suspend fun analyze(key: MvRendition?, item: MediaItem, headers: Map<String, String>): Scan? {
        val url = item.localConfiguration?.uri?.toString() ?: return null
        val scanKey = ScanKey(key ?: return null, url)
        // Some platforms silently choose a different encoding for the requested quality.
        scans.get(scanKey)?.let { return it }
        return withTimeoutOrNull(2_200) {
            withContext(Dispatchers.Default) {
                scanLock.withLock {
                    val scan = scans.get(scanKey) ?: inspect(item, headers)?.also { scans.put(scanKey, it) }
                    scan
                }
            }
        }
    }

    private suspend fun inspect(item: MediaItem, headers: Map<String, String>): Scan? {
        return try {
            val http = DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(headers)
                .setConnectTimeoutMs(1_800)
                .setReadTimeoutMs(1_800)
            val source = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http))
                .setLoadErrorHandlingPolicy(loadPolicy)
            var height = 0
            val measure = object : androidx.media3.effect.MatrixTransformation {
                private val identity = android.graphics.Matrix()
                override fun getMatrix(presentationTimeUs: Long) = identity
                override fun configure(inputWidth: Int, inputHeight: Int): androidx.media3.common.util.Size {
                    height = minOf(inputWidth, inputHeight)
                    return androidx.media3.common.util.Size(inputWidth, inputHeight)
                }
            }
            FrameExtractor.Builder(context, item)
                .setMediaSourceFactory(source)
                .setEffects(listOf(measure, Presentation.createForHeight(SAMPLE_SIZE)))
                .setSeekParameters(SeekParameters.EXACT)
                .build().use { extractor ->
                    val pixels = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
                    val samples = mutableListOf<IntArray>()
                    val consensus = MvBlackBarConsensus()
                    var firstAspect = 0f
                    var previousTime = Long.MIN_VALUE
                    var bars: MvBlackBars? = null
                    for (timeMs in SAMPLE_TIMES_MS) {
                        val frame = extractor.getFrame(timeMs).await()
                        val bitmap = frame.bitmap
                        if (frame.presentationTimeMs <= previousTime) return null
                        previousTime = frame.presentationTimeMs
                        val aspect = bitmap.width.toFloat() / bitmap.height
                        if (firstAspect == 0f) firstAspect = aspect
                        if (abs(firstAspect - aspect) > 0.02f) return null
                        val square = Bitmap.createScaledBitmap(bitmap, SAMPLE_SIZE, SAMPLE_SIZE, true)
                        try {
                            square.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
                            samples.add(pixels.copyOf())
                            bars = consensus.add(detectMvBlackBars(pixels, SAMPLE_SIZE, SAMPLE_SIZE))
                        } finally {
                            if (square !== bitmap) square.recycle()
                        }
                    }
                    Scan(bars?.let { MvFraming(it, firstAspect) }, height, persistentCorner(samples, SAMPLE_SIZE))
                }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }
}

internal fun MediaItem.withMvFraming(framing: MvFraming?): MediaItem {
    framing ?: return this
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        putFloat(MV_CROP_X, framing.bars.horizontal)
        putFloat(MV_CROP_Y, framing.bars.vertical)
        putFloat(MV_SOURCE_ASPECT, framing.originalAspectRatio)
    }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

internal fun MediaItem.mvFraming(): MvFraming? {
    val extras = mediaMetadata.extras ?: return null
    val aspect = extras.getFloat(MV_SOURCE_ASPECT).takeIf { it.isFinite() && it > 0f } ?: return null
    val x = extras.getFloat(MV_CROP_X)
    val y = extras.getFloat(MV_CROP_Y)
    // Keep enough room for heavily letterboxed MV sources. The detector caps at .45
    // and the guard must not discard that result before the player applies it.
    if (x !in 0f..0.45f || y !in 0f..0.45f || (x == 0f && y == 0f)) return null
    return MvFraming(MvBlackBars(x, y), aspect)
}

private const val MV_CROP_X = "cm.mv.cropX"
private const val MV_CROP_Y = "cm.mv.cropY"
private const val MV_SOURCE_ASPECT = "cm.mv.sourceAspect"
private const val SAMPLE_SIZE = 96
private val SAMPLE_TIMES_MS = longArrayOf(500, 1_150, 1_800)
