// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.core.alt.BiliMediaApi
import io.github.currencortex.music.core.alt.BiliPlayback
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.AudioStreamInfo
import io.github.currencortex.music.core.media.sourceCacheKey
import io.github.currencortex.music.data.song.AudioSource
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.bilibili.playBiliRecommendation
import io.github.currencortex.music.feature.lyrics.parser.LrcParser
import io.github.currencortex.music.feature.player.biliQualityFallbackNotice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BiliMediaTest {
    @Test fun recommendationTogglesOnlyTheCurrentSongWithoutReplacingQueue() {
        val song = Song(1, "current", musicSource = MusicSource.BILIBILI)
        val picks = listOf(song, song.copy(id = 2))
        var toggles = 0
        val starts = mutableListOf<Int>()
        fun tap(index: Int, current: Song?) {
            playBiliRecommendation(picks, index, current, { toggles++ }) { songs, start ->
                assertSame(picks, songs)
                starts.add(start)
            }
        }
        tap(0, song.copy(name = "updated"))
        tap(0, song)
        assertEquals(2, toggles)
        assertTrue(starts.isEmpty())
        tap(1, song)
        tap(0, null)
        tap(0, song.copy(musicSource = MusicSource.QISHUI))
        tap(9, song)
        assertEquals(listOf(1, 0, 0), starts)
        assertEquals(2, toggles)
    }

    @Test fun multilineCaptionsKeepTextAndTimingThroughLrcParser() {
        val rows = Json.parseToJsonElement("""[
            {"from":1.25,"content":"first caption\r\n 第二行 \n\nthird"},
            {"from":2,"content":" \r\n "},
            {"from":3,"content":"下一句\rnext"}
        ]""").jsonArray
        val lines = LrcParser.parse(BiliAuth.subtitleRows(rows)).lines
        assertEquals(listOf("first caption 第二行 third", "下一句 next"), lines.map { it.text })
        assertEquals(listOf(1250L, 3000L), lines.map { it.startTimeMs })
    }

    @Test fun oldMultilineCacheWorksOfflineWithoutLosingNextCue() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("bili-old-subtitles").toFile()
        try {
            BiliSubtitleCache(dir).load("BV1", null, true, { "11" }) {
                "[00:01.25]first caption\r\nsecond caption\n[00:03.00]next\n"
            }
            val cached = BiliSubtitleCache(dir).load("BV1", null, true, { error("offline") }) { error("offline") }
            val lines = LrcParser.parse(requireNotNull(cached)).lines
            assertEquals(listOf("first caption second caption", "next"), lines.map { it.text })
            assertEquals(listOf(1250L, 3000L), lines.map { it.startTimeMs })
        } finally { dir.deleteRecursively() }
    }

    @Test fun subtitlesSurviveRestartWithoutMetadataOrNetwork() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("bili-subtitles").toFile()
        try {
            val cache = BiliSubtitleCache(dir)
            assertEquals("中文", cache.load("BV1", null, true, { "11" }) { "中文" })
            assertEquals("part2", cache.load("BV1", "22", true, { error("explicit part") }) { "part2" })
            val offline = BiliSubtitleCache(dir)
            assertEquals("中文", offline.load("BV1", null, true, { error("offline") }) { error("offline") })
            assertEquals("part2", offline.load("BV1", "22", true, { error("offline") }) { error("offline") })
            assertNull(offline.load("BV1", null, false, { null }) { error("offline") })
            assertNull(offline.load("BV2", null, true, { null }) { error("offline") })
            assertNull(offline.load("BV1", "33", true, { error("explicit part") }) { null })
        } finally { dir.deleteRecursively() }
    }

    @Test fun viewUsesSignedMetadataEndpoint() {
        val media = BiliMediaApi { path, params, cookie ->
            assertEquals("/x/web-interface/wbi/view", path)
            assertEquals(mapOf("bvid" to "BVexample"), params)
            assertEquals("account", cookie)
            """{"code":0,"data":{"aid":1,"cid":2,"stat":{"reply":3}}}"""
        }
        val view = requireNotNull(media.view("BVexample", "account"))
        assertTrue(view.keys.containsAll(listOf("aid", "cid", "stat")))
        assertKind(ErrorKind.Unauthorized) {
            BiliMediaApi { _, _, _ -> """{"code":-101,"data":{}}""" }.view("BVexample", "")
        }
    }

    @Test fun dashBackupPreventsRedundantFallbackRequests() {
        val calls = mutableListOf<String>()
        val media = BiliMediaApi { path, params, _ ->
            calls.add(path + ":" + params["fnval"])
            """{"code":0,"data":{"dash":{"audio":[{"base_url":"a","backup_url":["b"]}]}}}"""
        }
        val result = BiliPlayback.resolveAudio("BVexample", "2", "", media) { url, _ ->
            if (url == "b") 206 else 403
        }
        assertEquals("b", result.url)
        assertEquals(listOf("/x/player/wbi/playurl:4048"), calls)
    }

    @Test fun dashAudioSelectsDolbyHiResAndAacTiersByQualityAndCapability() {
        val fullDash = """{"code":0,"data":{"dash":{
            "dolby":{"type":2,"audio":[{"id":30250,"baseUrl":"https://cdn.bilivideo.com/dolby.m4s","codecs":"ec-3","mimeType":"audio/mp4","bandwidth":384000}]},
            "flac":{"display":true,"audio":{"id":30251,"baseUrl":"https://cdn.bilivideo.com/hires.m4s","codecs":"fLaC","mimeType":"audio/mp4","bandwidth":1520000}},
            "audio":[
                {"id":30216,"baseUrl":"https://cdn.bilivideo.com/64k.m4s","codecs":"mp4a.40.2","mimeType":"audio/mp4","bandwidth":64000},
                {"id":30232,"baseUrl":"https://cdn.bilivideo.com/132k.m4s","codecs":"mp4a.40.2","mimeType":"audio/mp4","bandwidth":132000},
                {"id":30280,"baseUrl":"https://cdn.bilivideo.com/192k.m4s","codecs":"mp4a.40.2","mimeType":"audio/mp4","bandwidth":192000}
            ]
        }}}"""
        val media = BiliMediaApi { _, params, _ ->
            assertEquals("4048", params["fnval"])
            assertEquals("127", params["qn"])
            fullDash
        }

        val autoDolby = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.AUTO, supportsDolby = true) { _, _ -> 206 }
        assertEquals("https://cdn.bilivideo.com/dolby.m4s", autoDolby.url)
        assertEquals(AudioQuality.DOLBY, autoDolby.quality)
        assertEquals("atmos", autoDolby.format)
        assertEquals(384000L, autoDolby.bitrate)
        assertTrue(autoDolby.capabilities.videoHasDolby)
        assertTrue(autoDolby.capabilities.videoHasHiRes)

        val autoNoDolby = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.AUTO, supportsDolby = false) { _, _ -> 206 }
        assertEquals("https://cdn.bilivideo.com/hires.m4s", autoNoDolby.url)
        assertEquals(AudioQuality.HIRES, autoNoDolby.quality)
        assertEquals("flac", autoNoDolby.format)
        assertEquals(1520000L, autoNoDolby.bitrate)

        val explicitDolby = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.DOLBY, supportsDolby = false) { _, _ -> 206 }
        assertEquals("https://cdn.bilivideo.com/dolby.m4s", explicitDolby.url)
        assertEquals(AudioQuality.DOLBY, explicitDolby.quality)

        val explicitHiRes = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.HIRES, supportsDolby = true) { _, _ -> 206 }
        assertEquals("https://cdn.bilivideo.com/hires.m4s", explicitHiRes.url)
        assertEquals(AudioQuality.HIRES, explicitHiRes.quality)

        val exhigh = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.EXHIGH, supportsDolby = true) { _, _ -> 206 }
        assertEquals("https://cdn.bilivideo.com/192k.m4s", exhigh.url)
        assertEquals(AudioQuality.EXHIGH, exhigh.quality)
        assertEquals("aac", exhigh.format)

        val higher = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.HIGHER, supportsDolby = true) { _, _ -> 206 }
        assertEquals("https://cdn.bilivideo.com/132k.m4s", higher.url)
        assertEquals(AudioQuality.HIGHER, higher.quality)

        val standard = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.STANDARD, supportsDolby = true) { _, _ -> 206 }
        assertEquals("https://cdn.bilivideo.com/64k.m4s", standard.url)
        assertEquals(AudioQuality.STANDARD, standard.quality)
    }

    @Test fun dashFallbackReachesLowerTiersEvenWhenMultipleHigherUrlsReturn403() {
        val media = BiliMediaApi { _, _, _ ->
            """{"code":0,"data":{"dash":{
                "dolby":{"type":1,"audio":[{"id":30255,"baseUrl":"https://a/dolby1","backupUrl":["https://b/dolby2","https://c/dolby3"],"codecs":"ec-3","bandwidth":256000}]},
                "flac":{"display":true,"audio":{"id":30251,"baseUrl":"https://a/flac1","backupUrl":["https://b/flac2"],"codecs":"fLaC","bandwidth":1400000}},
                "audio":[{"id":30280,"baseUrl":"https://a/192k","codecs":"mp4a.40.2","bandwidth":192000}]
            }}}"""
        }
        val result = BiliPlayback.resolveAudio("BV1", "2", "vip", media,
            requested = AudioQuality.DOLBY, supportsDolby = true) { url, _ ->
            if (url == "https://a/192k") 206 else 403
        }
        assertEquals("https://a/192k", result.url)
        assertEquals(AudioQuality.EXHIGH, result.quality)
        assertEquals("aac", result.format)
    }

    @Test fun nonVipCapabilitiesRecordVideoDolbyAndHiResWhilePlaying192kAac() {
        val media = BiliMediaApi { _, _, _ ->
            """{"code":0,"data":{"dash":{
                "dolby":{"type":2,"audio":null},
                "flac":{"display":true,"audio":null},
                "audio":[
                    {"id":30216,"baseUrl":"https://a/64k","codecs":"mp4a.40.2","bandwidth":64000},
                    {"id":30280,"baseUrl":"https://a/192k","codecs":"mp4a.40.2","bandwidth":192000}
                ]
            }}}"""
        }
        val resolved = BiliPlayback.resolveAudio("BV1", "2", "normal", media,
            requested = AudioQuality.DOLBY, supportsDolby = true) { _, _ -> 206 }
        assertEquals("https://a/192k", resolved.url)
        assertEquals(AudioQuality.EXHIGH, resolved.quality)
        assertTrue(resolved.capabilities.videoHasDolby)
        assertTrue(resolved.capabilities.videoHasHiRes)
        assertEquals(setOf(AudioQuality.EXHIGH, AudioQuality.STANDARD), resolved.capabilities.playable)

        val info = AudioStreamInfo("极高", level = "exhigh", requestedLevel = "dolby")
        assertTrue(biliQualityFallbackNotice(true, AudioQuality.DOLBY, info, loggedIn = false, isVip = false,
            capabilities = resolved.capabilities).orEmpty().contains("登录哔哩哔哩大会员"))
        assertTrue(biliQualityFallbackNotice(true, AudioQuality.DOLBY, info, loggedIn = true, isVip = false,
            capabilities = resolved.capabilities).orEmpty().contains("需哔哩哔哩大会员权限"))
        assertTrue(biliQualityFallbackNotice(true, AudioQuality.HIRES, info, loggedIn = true, isVip = false,
            capabilities = resolved.capabilities).orEmpty().contains("Hi-Res 无损"))
        assertTrue(biliQualityFallbackNotice(true, AudioQuality.HIRES, info, loggedIn = true, isVip = true,
            capabilities = resolved.capabilities).orEmpty().contains("未能获取到无损音轨"))
        assertTrue(biliQualityFallbackNotice(true, AudioQuality.DOLBY, info, loggedIn = true, isVip = true,
            capabilities = resolved.capabilities).orEmpty().contains("未能获取到杜比音轨"))
        assertNull(biliQualityFallbackNotice(true, AudioQuality.AUTO, info, loggedIn = false, isVip = false,
            capabilities = resolved.capabilities))
        assertNull(biliQualityFallbackNotice(true, AudioQuality.EXHIGH, info, loggedIn = false, isVip = false,
            capabilities = resolved.capabilities))
    }

    @Test fun dashAudioPrioritizesOfficialUposOverPcdnAndRemembersResolvedPcdnHost() {
        BiliPlayback.clearRememberedMediaHostsForTest()
        try {
            val probed = mutableListOf<String>()
            val media = BiliMediaApi { _, _, _ ->
                """{"code":0,"data":{"dash":{
                    "flac":{"display":true,"audio":{
                        "id":30251,
                        "baseUrl":"https://b-abc.edge.mountaintoys.cn/v1/resource/hires.m4s",
                        "backupUrl":[
                            "https://xy1x2x3x4xy.mcdn.bilivideo.cn/upgcxcode/hires.m4s",
                            "https://upos-sz-mirrorcoso1.bilivideo.com/upgcxcode/hires.m4s"
                        ],
                        "codecs":"fLaC","mimeType":"audio/mp4","bandwidth":1520000
                    }}
                }}}"""
            }
            val resolved = BiliPlayback.resolveAudio("BV1", "2", "SESSDATA=vip", media,
                requested = AudioQuality.HIRES, supportsDolby = false) { url, _ ->
                probed.add(url)
                206
            }
            assertEquals("https://upos-sz-mirrorcoso1.bilivideo.com/upgcxcode/hires.m4s", resolved.url)
            assertEquals(AudioQuality.HIRES, resolved.quality)
            assertEquals(listOf("https://upos-sz-mirrorcoso1.bilivideo.com/upgcxcode/hires.m4s"), probed)

            // When only a dynamic third-party PCDN host works, probe remembers it so ExoPlayer sends
            // desktop UA + Referer without leaking Bilibili account cookies.
            val dynamicHost = "edge-node.dynamic-pcdn.example"
            val pcdnMedia = BiliMediaApi { _, _, _ ->
                """{"code":0,"data":{"dash":{
                    "flac":{"display":true,"audio":{
                        "id":30251,
                        "baseUrl":"https://$dynamicHost/hires.m4s",
                        "codecs":"fLaC","mimeType":"audio/mp4","bandwidth":1520000
                    }}
                }}}"""
            }
            assertTrue(BiliPlayback.mediaHeaders(dynamicHost, https = true, cookie = { "SESSDATA=vip" }).isEmpty())
            val pcdnResolved = BiliPlayback.resolveAudio("BV1", "2", "SESSDATA=vip", pcdnMedia,
                requested = AudioQuality.HIRES) { _, _ -> 206 }
            assertEquals("https://$dynamicHost/hires.m4s", pcdnResolved.url)
            val headers = BiliPlayback.mediaHeaders(dynamicHost, https = true, cookie = { "SESSDATA=vip" })
            assertEquals("https://www.bilibili.com/", headers["Referer"])
            assertEquals(BiliPlayback.DESKTOP_UA, headers["User-Agent"])
            assertFalse(headers.containsKey("Cookie"))
        } finally {
            BiliPlayback.clearRememberedMediaHostsForTest()
        }
    }

    @Test fun mediaHeadersUsesDesktopUaAndSupportsKnownPcdnWithoutCookies() {
        BiliPlayback.clearRememberedMediaHostsForTest()
        assertFalse(BiliPlayback.DESKTOP_UA.contains("Android", ignoreCase = true))
        assertFalse(BiliPlayback.DESKTOP_UA.contains("Mobile", ignoreCase = true))

        val upos = BiliPlayback.mediaHeaders("upos-sz-mirrorcoso1.bilivideo.com", https = true, cookie = { "SESSDATA=vip" })
        assertEquals(BiliPlayback.DESKTOP_UA, upos["User-Agent"])
        assertEquals("https://www.bilibili.com/", upos["Referer"])
        assertEquals("SESSDATA=vip", upos["Cookie"])

        for (pcdnHost in listOf("b-abc.edge.mountaintoys.cn", "node1.szbdyd.com", "cdn.akamaized.net")) {
            val headers = BiliPlayback.mediaHeaders(pcdnHost, https = true, cookie = { "SESSDATA=vip" })
            assertEquals(pcdnHost, BiliPlayback.DESKTOP_UA, headers["User-Agent"])
            assertEquals(pcdnHost, "https://www.bilibili.com/", headers["Referer"])
            assertFalse(pcdnHost, headers.containsKey("Cookie"))
        }

        val probeUnknown = BiliPlayback.mediaHeaders(
            "edge.unlisted-pcdn.example",
            https = true,
            cookie = { "SESSDATA=vip" },
            allowUnknownMediaCdn = true,
        )
        assertEquals(BiliPlayback.DESKTOP_UA, probeUnknown["User-Agent"])
        assertEquals("https://www.bilibili.com/", probeUnknown["Referer"])
        assertFalse(probeUnknown.containsKey("Cookie"))
        assertTrue(BiliPlayback.mediaHeaders("edge.unlisted-pcdn.example", https = true, cookie = { "SESSDATA=vip" }).isEmpty())
    }

    @Test fun dashCacheSeparatesTracksButReusesMirrorsAndRenewedUrls() {
        fun key(readable: String, ticket: String): String {
            val media = BiliMediaApi { _, _, _ ->
                """{"code":0,"data":{"dash":{"audio":[
                    {"id":30280,"baseUrl":"https://a/high?t=$ticket","backupUrl":["https://b/high"]},
                    {"id":30216,"baseUrl":"https://a/low"}
                ]}}}"""
            }
            val result = BiliPlayback.resolveAudio("BVexample", "2", "", media) { url, _ ->
                if (url.startsWith(readable)) 206 else 403
            }
            return sourceCacheKey("request", AudioSource(result.url!!, "standard", 44100, 2,
                format = "aac", source = "bilibili", trackIdentity = result.trackIdentity))
        }
        val high = key("https://a/high", "first")
        assertEquals(high, key("https://b/high", "second"))
        assertNotEquals(high, key("https://a/low", "first"))
        assertFalse(high.contains("first"))
    }

    @Test fun unknownHeartNeverRemovesAnExistingLike() {
        val tap = biliLikeTarget(null)
        assertTrue(tap)
        assertTrue(biliLikeTarget(true, tap))
        assertTrue(biliLikeTarget(false))
        assertFalse(biliLikeTarget(true))
        assertFalse(biliLikeTarget(null, false))
    }

    @Test fun splitDurlSkipsEverySegmentAndUsesCompleteHtml5Mirror() {
        val probes = mutableListOf<String>()
        val media = BiliMediaApi { _, params, _ ->
            when (params["fnval"]) {
                "4048" -> """{"code":0,"data":{"dash":{"audio":[]}}}"""
                "1" -> """{"code":0,"data":{"durl":[{"order":1,"url":"part1","backup_url":["mirror1"]},{"order":2,"url":"part2"}]}}"""
                else -> """{"code":0,"data":{"durl":[{"url":"full","backup_url":["fullMirror"]}]}}"""
            }
        }
        val audio = BiliPlayback.resolveAudio("BV", "2", "", media) { url, _ ->
            probes.add(url)
            if (url == "full") 403 else 206
        }
        assertEquals("fullMirror", audio.url)
        assertEquals(listOf("full", "fullMirror"), probes)
    }

    @Test fun splitHdCanFallBackToCompleteLowQualityFile() {
        val media = BiliMediaApi { _, params, _ ->
            if (params["qn"] == "16" && params["platform"] == "html5")
                """{"code":0,"data":{"durl":[{"url":"complete"}]}}"""
            else """{"code":0,"data":{"durl":[{"url":"part1"},{"url":"part2"}]}}"""
        }
        assertEquals("complete", BiliPlayback.resolveAudio("BV", "2", "", media) { _, _ -> 200 }.url)
    }

    @Test fun segmentedOnlyResponseNeverExposesPartialAudio() {
        val media = BiliMediaApi { _, _, _ ->
            """{"code":0,"data":{"durl":[{"url":"part1"},{"url":"part2"}]}}"""
        }
        assertKind(ErrorKind.Server) {
            BiliPlayback.resolveAudio("BV", "2", "", media) { _, _ -> error("partial file probed") }
        }
    }

    @Test fun everyFallbackKeepsIdentityAndSignedEndpoint() {
        val calls = mutableListOf<String>()
        val media = BiliMediaApi { path, params, cookie ->
            assertEquals("/x/player/wbi/playurl", path)
            assertEquals("BVexample", params["bvid"])
            assertEquals("2", params["cid"])
            assertEquals("account", cookie)
            calls.add(params.getValue("fnval") + ":" + params.getValue("platform"))
            when (params["fnval"]) {
                "4048" -> """{"code":0,"data":{"dash":{"audio":null}}}"""
                "1" -> """{"code":0,"data":{"durl":[{"url":"first"}]}}"""
                else -> """{"code":0,"data":{"durl":[{"url":"second"}]}}"""
            }
        }
        val result = BiliPlayback.resolveAudio("BVexample", "2", "account", media) { url, _ ->
            if (url == "second") 200 else 403
        }
        assertEquals("second", result.url)
        assertEquals(listOf("4048:pc", "1:pc", "0:html5"), calls)
    }

    private fun assertKind(expected: ErrorKind, block: () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: ApiException) {
            assertEquals(expected, e.kind)
        }
    }

    @Test fun cidFailurePreservesRetryability() {
        assertKind(ErrorKind.Timeout) { BiliMediaApi { _, _, _ -> throw java.net.SocketTimeoutException() }.cid("BV", "") }
        assertKind(ErrorKind.Network) { BiliMediaApi { _, _, _ -> throw java.io.IOException() }.cid("BV", "") }
        assertKind(ErrorKind.Server) { BiliMediaApi { _, _, _ -> null }.cid("BV", "") }
        assertKind(ErrorKind.Server) { BiliMediaApi { _, _, _ -> """{"code":0,"data":{}}""" }.cid("BV", "") }
        assertKind(ErrorKind.NotFound) { BiliMediaApi { _, _, _ -> """{"code":-404}""" }.cid("BV", "") }
    }

    @Test fun transientProbeFailureWinsOverFallbackDenial() {
        val media = BiliMediaApi { _, params, _ ->
            if (params["fnval"] == "4048") """{"code":0,"data":{"dash":{"audio":[{"baseUrl":"url"}]}}}"""
            else """{"code":-403}"""
        }
        assertKind(ErrorKind.Server) { BiliPlayback.resolveAudio("BV", "2", "", media) { _, _ -> 503 } }
        assertKind(ErrorKind.Timeout) {
            BiliPlayback.resolveAudio("BV", "2", "", media) { _, _ -> throw java.net.SocketTimeoutException() }
        }
    }

    @Test fun accountSwitchDuringLookupPreventsPost() = runBlocking {
        var revision = 1L
        try {
            guardedBiliCommentWrite(1, { revision }, { revision++; "aid" }) { throw AssertionError("unexpected POST") }
            fail("Stale session was accepted")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.Unauthorized, error.kind)
        }
    }

    @Test fun cancelledLookupPreventsPost() = runBlocking {
        var sent = false
        val job = launch {
            guardedBiliCommentWrite(1, { 1 }, { cancel(); "aid" }) { sent = true; true }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(sent)
    }

    @Test fun unchangedOwnerPostsOnce() = runBlocking {
        val sent = mutableListOf<String>()
        assertTrue(guardedBiliCommentWrite(1, { 1 }, { "aid" }) { sent.add(it) })
        assertEquals(listOf("aid"), sent)
    }

    @Test fun favoriteFolderParsingAndDealParamsHandleAddRemoveAndNoOp() {
        val data = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"list":[
                {"id":101,"title":"默认收藏夹","media_count":12,"fav_state":1,"cover":"http://i0.hdslb.com/a.jpg"},
                {"id":202,"title":"音乐精选","media_count":5,"fav_state":0,"cover":"//i0.hdslb.com/b.jpg"}
            ]}""",
        ) as kotlinx.serialization.json.JsonObject
        val folders = parseBiliFolders(data, requireFavState = true)
        assertEquals(2, folders.size)
        assertTrue(folders[0].selected)
        assertEquals("https://i0.hdslb.com/a.jpg", folders[0].cover)
        assertFalse(folders[1].selected)
        assertEquals("https://i0.hdslb.com/b.jpg", folders[1].cover)

        assertNull(biliFolderDealParams(999L, folders, setOf(101L), "csrf-token"))

        val addAndRemove = biliFolderDealParams(999L, folders, setOf(202L), "csrf-token")
        assertNotNull(addAndRemove)
        assertEquals("999", addAndRemove!!["rid"])
        assertEquals("2", addAndRemove["type"])
        assertEquals("202", addAndRemove["add_media_ids"])
        assertEquals("101", addAndRemove["del_media_ids"])
        assertEquals("web", addAndRemove["platform"])
        assertEquals("csrf-token", addAndRemove["csrf"])

        val multiSelect = biliFolderDealParams(999L, folders, setOf(101L, 202L), "csrf-token")
        assertEquals("202", multiSelect!!["add_media_ids"])
        assertEquals("", multiSelect["del_media_ids"])

        val missingState = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"list":[{"id":101,"title":"默认收藏夹","media_count":12}]}""",
        ) as kotlinx.serialization.json.JsonObject
        assertKind(ErrorKind.Parse) { parseBiliFolders(missingState, requireFavState = true) }
        assertEquals(1, parseBiliFolders(missingState, requireFavState = false).size)
    }
}
