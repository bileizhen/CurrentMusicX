package io.github.currencortex.music.core.media

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioCacheContentLengthTest {
    @Test fun boundedPreloadRequestExtractsTotalSizeFromContentRange() {
        val total = AudioCache.resolveTotalContentLength(
            requestPosition = 0L,
            requestLength = AudioCache.PRELOAD_BYTES,
            openedLength = AudioCache.PRELOAD_BYTES,
            responseHeaders = mapOf(
                "Content-Range" to listOf("bytes 0-2097151/10485760"),
                "Content-Length" to listOf("2097152"),
            ),
        )
        assertEquals(10_485_760L, total)
    }

    @Test fun contentRangeHeaderLookupIsCaseInsensitiveAndHandlesUnsatisfiedTotal() {
        val total = AudioCache.resolveTotalContentLength(
            requestPosition = 0L,
            requestLength = 1L,
            openedLength = 1L,
            responseHeaders = mapOf("content-range" to listOf("bytes 0-0/8388608")),
        )
        assertEquals(8_388_608L, total)

        assertEquals(8_388_608L, AudioCache.parseDocumentSize("bytes */8388608"))
        assertEquals(C.LENGTH_UNSET.toLong(), AudioCache.parseDocumentSize("bytes 0-1/*"))
        assertEquals(C.LENGTH_UNSET.toLong(), AudioCache.parseDocumentSize(null))
    }

    @Test fun unboundedRequestDerivesTotalFromPositionAndOpenedLength() {
        val total = AudioCache.resolveTotalContentLength(
            requestPosition = 2_097_152L,
            requestLength = C.LENGTH_UNSET.toLong(),
            openedLength = 3_000_000L,
            responseHeaders = emptyMap(),
        )
        assertEquals(5_097_152L, total)
    }

    @Test fun boundedRequestWithoutContentRangeIgnoresRangeShapedContentLength() {
        // When a server returns 206 with only Content-Length matching the requested slice (and no
        // Content-Range), we must not mistake the 2 MiB slice size for the whole track size.
        val unknown = AudioCache.resolveTotalContentLength(
            requestPosition = 0L,
            requestLength = AudioCache.PRELOAD_BYTES,
            openedLength = AudioCache.PRELOAD_BYTES,
            responseHeaders = mapOf("Content-Length" to listOf(AudioCache.PRELOAD_BYTES.toString())),
        )
        assertEquals(C.LENGTH_UNSET.toLong(), unknown)
    }

    @Test fun boundedRequestWithFull200ResponseUsesFullContentLength() {
        // When a server ignores Range on a 0..limit request and sends HTTP 200 with the full file
        // Content-Length (> requested slice), we can record the total document length.
        val total = AudioCache.resolveTotalContentLength(
            requestPosition = 0L,
            requestLength = AudioCache.PRELOAD_BYTES,
            openedLength = AudioCache.PRELOAD_BYTES,
            responseHeaders = mapOf("Content-Length" to listOf("7654321")),
        )
        assertEquals(7_654_321L, total)
    }
}
