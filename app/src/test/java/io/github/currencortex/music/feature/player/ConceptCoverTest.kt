package io.github.currencortex.music.feature.player

import io.github.currencortex.music.data.settings.PlayerCoverStyle
import io.github.currencortex.music.data.song.DynamicCoverRepository
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.DynamicCoverMedia
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ConceptCoverTest {
    @Test fun persistentModes() {
        assertEquals(2, PlayerCoverStyle.SQUARE.ordinal)
        assertEquals("概念模式", PlayerCoverStyle.valueOf("CONCEPT").label)
    }

    @Test fun cropAndColor() {
        assertEquals(1440f, conceptHeight(1080f, 2200f, .45f, true), 1f)
        assertEquals(1000f, conceptHeight(940f, 1000f, .62f, true), .1f)
        assertEquals(1300f, conceptHeight(1000f, 3200f, .7f, false), .1f)
        assertNull(DynamicCoverRepository.parsePreviewColor("ffff"))
        assertEquals(0xff0123ab.toInt(), DynamicCoverRepository.parsePreviewColor("#0123ab"))
    }

    @Test fun portraitVideoClearsBeforeRaisedTitleWithoutChangingTheCrop() {
        val video = conceptHeight(450f, 600f, .35f, tall = true)
        assertEquals(600f, video, .001f)
        val boundary = 600f * .35f
        val mask = portraitVideoMaskHeight(video, boundary)
        assertEquals(boundary, mask * PortraitVideoClearStop, .001f)
    }

    @Test fun portraitVideoMaskHandlesLargeTextAndPreservesUnconstrainedFade() {
        assertEquals(0f, portraitVideoMaskHeight(600f, 0f), .001f)
        assertEquals(60f, portraitVideoMaskHeight(600f, 60f) * PortraitVideoClearStop, .001f)
        assertEquals(600f, portraitVideoMaskHeight(600f, 600f), .001f)
    }

    @Test fun motionUsesSquarePreviewEvenWhenTallIsPlaying() {
        fun color(nodes: String) = DynamicCoverRepository.motionPreviewColor(
            kotlinx.serialization.json.Json.parseToJsonElement(nodes) as kotlinx.serialization.json.JsonObject)
        val tall = """"motionDetailTall":{"previewFrame":{"bgColor":"19181a"}}"""
        val square = """"motionDetailSquare":{"previewFrame":{"bgColor":"151213"}}"""
        assertEquals(0xff151213.toInt(), color("{$tall,$square}"))
        assertEquals(0xff19181a.toInt(), color("{$tall}"))
        val legacySquare = square.replace("motionDetailSquare", "motionSquareVideo1x1")
        val legacyTall = tall.replace("motionDetailTall", "motionTallVideo3x4")
        assertEquals(0xff151213.toInt(), color("{$legacySquare}"))
        assertEquals(0xff19181a.toInt(), color("{$legacyTall}"))
        assertEquals(0xff151213.toInt(), color("{$tall,$legacySquare}"))
        assertEquals(0xff19181a.toInt(), color("""{"motionDetailSquare":{},$legacyTall}"""))
        assertNull(color("{}"))
        assertNull(color("""{"motionDetailSquare":{"previewFrame":{"bgColor":"invalid"}}}"""))
    }

    @Test fun onlyAppleGetsFullScreen() = runBlocking {
        val apple = DynamicCoverMedia("tall", "applemusic", "square", "tall")
        val native = DynamicCoverMedia("native", "qqmusic", "compact", "vertical")
        val first = DynamicCoverRepository.resolveConceptMotion({ apple }, { error("unnecessary fallback") })
        assertTrue(first!!.isAppleMotion)
        val second = DynamicCoverRepository.resolveConceptMotion({ null }, { native })
        assertFalse(second!!.isAppleMotion)
        assertEquals("compact", second.urlFor(second.isAppleMotion))
        assertNull(DynamicCoverRepository.resolveConceptMotion({ null }, { null }))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun appleTimeoutDoesNotConsumeNativeFallbackBudget() = runTest {
        val compact = DynamicCoverMedia("native", "qqmusic")
        val result = withTimeoutOrNull(15_000L) {
            DynamicCoverRepository.resolveConceptMotion(
                apple = { withTimeoutOrNull(9_500L) { delay(10_000L); DynamicCoverMedia("late", "applemusic") } },
                native = { delay(6_000L); compact },
            )
        }
        assertSame(compact, result)
        assertEquals(9_500L, testScheduler.currentTime)
    }

    @Test fun appleWinsEvenWhenNativeIsReadyFirst() = runTest {
        val apple = DynamicCoverMedia("tall", "applemusic")
        val result = DynamicCoverRepository.resolveConceptMotion(
            apple = { delay(2_000L); apple },
            native = { delay(100L); DynamicCoverMedia("native", "qqmusic") },
        )
        assertSame(apple, result)
    }

    @Test fun appleSuccessCancelsPendingNativeRequest() = runTest {
        var cancelled = false
        val apple = DynamicCoverMedia("tall", "applemusic")
        val result = withTimeoutOrNull(15_000L) {
            DynamicCoverRepository.resolveConceptMotion(
                apple = { delay(100L); apple },
                native = {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                },
            )
        }
        assertSame(apple, result)
        assertTrue(cancelled)
    }

    @Test fun albumCatalogAndMatchedColor() {
        MockWebServer().use { api ->
            api.enqueue(MockResponse().setBody("""<script src="/assets/index~test.js"></script>"""))
            api.enqueue(MockResponse().setBody("eyJ" + "a".repeat(30) + "." + "b".repeat(30) + "." + "c".repeat(15)))
            api.enqueue(MockResponse().setBody("""{"results":{"albums":{"data":[{"attributes":{
                "name":"After Hours","artistName":"The Weeknd","editorialVideo":{
                    "motionDetailSquare":{"video":"https://example.org/s.mp4","previewFrame":{"bgColor":"303030"}},
                    "motionTallVideo3x4":{"video":"https://example.org/t.m3u8","previewFrame":{"bgColor":"241010"}}
                }}}]}}}"""))
            val root = api.url("/").toString()
            val repo = DynamicCoverRepository(appleBrowseBaseUrl = root, appleAmpApiBaseUrl = root)
            val song = Song(99, "After Hours", "The Weeknd", "After Hours (Deluxe)")
            val media = runBlocking { repo.resolve(song, concept = true) }
            assertEquals("https://example.org/t.m3u8", media?.urlFor(true))
            assertEquals(0xff303030.toInt(), media?.previewColor)
            assertEquals("https://example.org/s.mp4", media?.urlFor(false))
            runBlocking { repo.resolve(song, concept = true) }
            assertEquals(3, api.requestCount)
            api.takeRequest()
            api.takeRequest()
            val url = api.takeRequest().requestUrl!!
            assertEquals("/v1/catalog/us/search", url.encodedPath)
            assertEquals("editorialVideo", url.queryParameter("extend"))
            assertEquals("8", url.queryParameter("limit"))
            assertEquals("The Weeknd After Hours", url.queryParameter("term"))
        }
    }
}
