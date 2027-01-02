package io.github.currencortex.music.feature.mv

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.player.PlayerMvSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MvRaceTest {
    private val sources = listOf(MusicSource.NETEASE, MusicSource.QQ_MUSIC)
    private fun stream(source: MusicSource, tier: Int) =
        PlayerMvSource("https://example.test/$source", "").copy(rendition = MvRendition(source, "1", tier))

    @Test fun playsBeforeSlowProviderFinishes() = runTest {
        val times = mutableListOf<Long>()
        raceMvSources(sources, 720, null, {
            times.add(testScheduler.currentTime)
            assertEquals(sources.first(), it.first().rendition?.source)
        }) {
            delay(if (it == sources.first()) 100 else 3000)
            stream(it, 720)
        }
        assertEquals(listOf(100L, 3000L), times)
    }

    @Test fun higherTierWithinGracePeriodWins() = runTest {
        raceMvSources(sources, 1080, null, {
            assertEquals(1080, it.first().rendition?.quality)
        }) {
            if (it == sources.first()) stream(it, 480) else { delay(120); stream(it, 1080) }
        }
    }

    @Test fun graceBoundaryNeverDropsTheLastResult() = runTest {
        for (arrival in listOf(179L, 180L, 181L)) {
            val batches = mutableListOf<List<PlayerMvSource>>()
            kotlinx.coroutines.withTimeout(1000) {
                raceMvSources(sources, 1080, null, { batches.add(it) }) {
                    if (it == sources.first()) stream(it, 480)
                    else { delay(arrival); stream(it, 1080) }
                }
            }
            assertEquals(sources.toSet(), batches.last().map { it.rendition?.source }.toSet())
            assertEquals(2, batches.last().size)
            if (arrival != 180L) {
                assertEquals(if (arrival < 180) 1080 else 480, batches.first().first().rendition?.quality)
            }
        }
    }

    @Test fun preferredSourceWinsEvenIfSlower() = runTest {
        raceMvSources(sources, 1080, sources.last(), {
            assertEquals(sources.last(), it.first().rendition?.source)
        }) {
            if (it == sources.last()) delay(450)
            stream(it, 1080)
        }
    }

    @Test fun stalledDirectQqRequestCannotBlockFallback() = kotlinx.coroutines.runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setSocketPolicy(
                okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val client = io.github.currencortex.music.data.qqmusic.QqDirectMusicClient(
                okhttp3.OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                    .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build(),
                cgiUrl = server.url("/cgi").toString())
            val start = System.nanoTime()
            var winner: MusicSource? = null
            raceMvSources(sources, 720, MusicSource.QQ_MUSIC, { winner = it.first().rendition?.source }) {
                if (it == MusicSource.QQ_MUSIC) {
                    client.call("native/mv/url", mapOf("vid" to "test"), null, "GET", false, false, false)
                    null
                } else stream(it, 720)
            }
            assertEquals(MusicSource.NETEASE, winner)
            assertEquals(true, server.requestCount > 0)
            assertEquals(true, (System.nanoTime() - start) / 1_000_000 < 8000)
        }
    }

    @Test fun qqRetriesLowerTiersAfterAllSameTierMirrors() {
        val raw = kotlinx.serialization.json.Json.parseToJsonElement("""{"files":[
            {"filetype":30,"urls":["https://test/720"]},
            {"filetype":60,"urls":["https://test/2160"]},
            {"filetype":40,"urls":["https://test/a","https://test/b","https://test/a"]}
        ]}""") as kotlinx.serialization.json.JsonObject
        assertEquals(1080 to listOf("https://test/a", "https://test/b", "https://test/720"),
            io.github.currencortex.music.data.qqmusic.qqMvPlaybackFiles(raw, 1080))
    }

    @Test fun trackDetailRecoversEmptyAndFailedCatalogButNotCancellation() = runTest {
        assertEquals("direct", resolveTrackMvId("direct", { error("unused") }, { error("unused") }))
        assertEquals("detail", resolveTrackMvId(null, { "" }, { "detail" }))
        assertEquals("detail", resolveTrackMvId(null, { throw java.io.IOException() }, { "detail" }))
        try {
            resolveTrackMvId(null, { throw kotlinx.coroutines.CancellationException() }, { error("unused") })
            org.junit.Assert.fail("Expected cancellation")
        } catch (_: kotlinx.coroutines.CancellationException) {
            // A cancelled lookup must not start a fallback request.
        }
    }

    @Test fun kugouFallbackTargetKeepsDirectHashAndVideoId() {
        assertEquals("abcd" to 0L, kugouMvTarget("abcd"))
        assertEquals("" to 778899L, kugouMvTarget("vid_778899"))
    }

    @Test fun qqQueryCountsSupplementaryCharactersOnce() {
        val title = "歌".repeat(59) + "🎵"
        assertEquals(title, qqMvQuery(" $title 歌手"))
        assertEquals(title, qqMvQuery(title))
        assertEquals("歌名 歌手", qqMvQuery("歌名 歌手"))
    }

    @Test fun catalogIdTakesPriorityOverTrackDetail() = runTest {
        assertEquals("vid_778899", resolveTrackMvId(" ", { "vid_778899" }, { error("unused") }))
        assertEquals(null, resolveTrackMvId(null, { null }, { " " }))
    }
}
