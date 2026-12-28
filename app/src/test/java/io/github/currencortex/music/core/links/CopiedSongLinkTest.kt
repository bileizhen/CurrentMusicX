package io.github.currencortex.music.core.links

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CopiedSongLinkTest {
    private val song = "https://music.20110208.xyz/app/#/song/449818741"

    @Test
    fun acceptsTheFirstSongInAPrivateMessageOrReport() {
        assertEquals(song, MusicWebLink.findCopiedSong(song))
        assertEquals(song, MusicWebLink.findCopiedSong(
            "《光年之外》 · G.E.M.邓紫棋\n（$song）。\nhttps://music.20110208.xyz/app/#/song/30612793"
        ))
        val netease = "https://music.163.com/song?id=449818741"
        assertEquals(netease, MusicWebLink.findCopiedSong("歌曲 [$netease]"))
        assertEquals(netease, MusicWebLink.findCopiedSong("点开听$netease"))
        assertNull(MusicWebLink.findCopiedSong("x$netease"))
    }

    @Test
    fun ignoresNonSongTargetsAndLookalikeHosts() {
        listOf(
            "普通文本",
            "https://music.20110208.xyz/app/#/post/449818741",
            "https://music.20110208.xyz/app/#/pl/449818741",
            "https://music.20110208.xyz.example.org/app/#/song/449818741",
            "https://music.20110208.xyz@evil.example/app/#/song/449818741",
            "https://music.20110208.xyz/app/#/song/0",
            "https://music.163.com/song?id=449818741&id=1",
            "https://y.qq.com/n/ryqq/albumDetail/001",
            "https://y.qq.com/n/ryqq_v2/albumDetail/001",
            "https://music.douyin.com/qishui/share/playlist?track_id=123",
            "https://www.kugou.com/mixsong/-1.html",
            "https://www.kugou.com/song/#hash=ABC",
            "https://v.douyin.com/abcdef/",
        ).forEach { assertNull(it, MusicWebLink.findCopiedSong(it)) }
    }

    @Test
    fun resolvesDirectOfficialSongRoutesToTheCorrectSource() {
        val mid = "002TlJS53pvjNF"
        val qishuiId = "7377770647384786976"
        val hash = "ABCDEF1234567890ABCDEF1234567890"
        val examples = listOf(
            "https://music.163.com/#/song?id=449818741" to MusicWebLink.Song(449818741),
            "https://y.qq.com/n/ryqq/songDetail/$mid" to MusicWebLink.QqSong(mid),
            "https://y.qq.com/n/ryqq_v2/songDetail/$mid" to MusicWebLink.QqSong(mid),
            "https://i.y.qq.com/v8/playsong.html?songmid=$mid" to MusicWebLink.QqSong(mid),
            "https://music.douyin.com/qishui/share/track?track_id=$qishuiId" to MusicWebLink.QishuiSong(qishuiId),
            "https://www.kugou.com/mixsong/10935836.html" to MusicWebLink.KugouSong(10935836),
            "https://www.kugou.com/song/#hash=$hash&album_id=42" to MusicWebLink.KugouHashSong(hash),
        )
        examples.forEach { (url, target) ->
            assertEquals(url, MusicWebLink.findCopiedSong("分享单曲\n$url"))
            assertEquals(target, MusicWebLink.parse(url))
        }
    }

    @Test
    fun recognizesOfficialShortLinkRoutesForResolution() {
        listOf(
            "https://163cn.tv/example",
            "https://c6.y.qq.com/base/fcgi-bin/u?__=example",
            "https://qishui.douyin.com/s/example/",
            "https://t1.kugou.com/example",
        ).forEach { url ->
            assertEquals(url, MusicWebLink.findCopiedSong(url))
            assertTrue(MusicWebLink.parse(url) is MusicWebLink.ShortLink)
        }
    }

    @Test
    fun checksKugouPageMetadataAgainstTheCopiedSongCode() {
        val url = "https://www.kugou.com/mixsong/gknlr512.html"
        val page = MusicWebLink.parse(url) as MusicWebLink.KugouSongPage
        val html = """
            <script>
                var dataFromSmarty = [{"hash":"911AEBEEF1A716C732C694BB9FE2AB1A","mixsongid":1002152417,"encode_album_audio_id":"gknlr512"}],// song
                    playType = 1;
            </script>
        """.trimIndent()
        assertEquals(url, MusicWebLink.findCopiedSong(url))
        assertEquals(MusicWebLink.KugouSong(1002152417), MusicWebLinkResolver.parseKugouSongPage(html, page.code))
        assertNull(MusicWebLinkResolver.parseKugouSongPage(html, "different"))
    }

    @Test
    fun clipboardReadsEachTimestampOnceAndRetriesAnUnavailableSnapshot() {
        val reader = CopiedSongLinkReader()
        fun read(timestamp: Long, saved: Long = -1, inspectable: Boolean = true) =
            reader.read(timestamp, saved, inspectable) { song }

        assertEquals(song, read(1))
        assertNull(reader.read(1, -1, true) { error("Duplicate clipboard read") })
        assertNull(reader.read(2, 2, true) { error("Previously opened clipboard read") })
        assertNull(reader.read(3, -1, false) { error("In-app share clipboard read") })
        assertNull(read(3))
        assertNull(reader.read(4, -1, true) { null })
        assertEquals(song, read(4))
    }

    @Test
    fun resolvesKugouPageAndDistinguishesMissingMetadataFromAMissingPage() = runBlocking {
        val html = """var dataFromSmarty = [{"mixsongid":1002152417,"encode_album_audio_id":"gknlr512"}];"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("www.kugou.com", request.url.host)
            val code = when {
                request.url.encodedPath.endsWith("/missing.html") -> 404
                request.url.encodedPath.endsWith("/offline.html") -> 503
                request.url.encodedPath.endsWith("/limited.html") -> 429
                else -> 200
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Test").body(html.toResponseBody()).build()
        }.build()
        val resolver = MusicWebLinkResolver(client)
        fun copied(code: String) = WebLinkRequest("test", "https://m.kugou.com/mixsong/$code.html", songsOnly = true)
        assertEquals(MusicWebLink.KugouSong(1002152417), resolver.resolve(copied("gknlr512")))
        val badPage = runCatching { resolver.resolve(copied("changed")) }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.Parse, badPage.kind)
        val missing = runCatching { resolver.resolve(copied("missing")) }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.NotFound, missing.kind)
        val unavailable = runCatching { resolver.resolve(copied("offline")) }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.Server, unavailable.kind)
        val limited = runCatching { resolver.resolve(copied("limited")) }.exceptionOrNull() as ApiException
        assertEquals(ErrorKind.RateLimited, limited.kind)
    }

    @Test
    fun copiedShortLinksOpenOnlySongsAndStopAtTheRedirectLimit() = runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += path
            val location = when (path) {
                "/album" -> "https://music.163.com/album?id=1"
                "/port" -> "https://163cn.tv:8443/again"
                else -> "https://163cn.tv/" + (path.removePrefix("/").toInt() + 1)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(302).message("Found").header("Location", location)
                .body("".toResponseBody()).build()
        }.build()
        val resolver = MusicWebLinkResolver(client)
        val album = "https://163cn.tv/album"
        assertEquals(MusicWebLink.Page("lib/album/1"), resolver.resolve(WebLinkRequest("1", album)))
        val unsupported = runCatching {
            resolver.resolve(WebLinkRequest("2", album, songsOnly = true))
        }.exceptionOrNull() as ApiException
        assertEquals("只支持打开单曲链接", unsupported.userMessage)
        assertNull(resolver.resolve("https://163cn.tv/port"))
        assertNull(resolver.resolve("https://163cn.tv/0"))
        assertEquals(listOf("/album", "/album", "/port", "/0", "/1", "/2", "/3", "/4"), requests)
    }

    @Test
    fun followsOfficialRedirectsWithoutFetchingUnrecognizedDestinations() = runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.host
            val location = if (request.url.queryParameter("__") == "official")
                "https://i.y.qq.com/v8/playsong.html?songmid=002TlJS53pvjNF"
            else "https://unrecognized.example/song/123"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(302).message("Found").header("Location", location)
                .body("".toResponseBody()).build()
        }.build()
        val resolver = MusicWebLinkResolver(client)
        val base = "https://c6.y.qq.com/base/fcgi-bin/u?__="
        assertEquals(MusicWebLink.QqSong("002TlJS53pvjNF"), resolver.resolve(base + "official"))
        assertNull(resolver.resolve(base + "unrecognized"))
        assertEquals(listOf("c6.y.qq.com", "c6.y.qq.com"), requests)
    }

    @Test
    fun parsesCustomSchemePublicContentRoutes() {
        val mid = "002TlJS53pvjNF"
        val qishuiId = "7377770647384786976"
        val hash = "ABCDEF1234567890ABCDEF1234567890"
        assertEquals(MusicWebLink.Song(2111993053), MusicWebLink.parse("currentmusicx://song/2111993053"))
        assertEquals(
            MusicWebLink.Song(2111993053),
            MusicWebLink.parse("CURRENTMUSICX://SONG/2111993053/?from=web#top"),
        )
        assertEquals(MusicWebLink.Home, MusicWebLink.parse("currentmusicx://home"))
        assertEquals(MusicWebLink.Home, MusicWebLink.parse("currentmusicx://home/"))
        assertEquals(MusicWebLink.Page("lib/album/12"), MusicWebLink.parse("currentmusicx://album/12"))
        assertEquals(MusicWebLink.Page("lib/artist/34"), MusicWebLink.parse("currentmusicx://artist/34"))
        assertEquals(MusicWebLink.Page("lib/mv/56"), MusicWebLink.parse("currentmusicx://mv/56"))
        assertEquals(MusicWebLink.Page("lib/ncmplaylist/78"), MusicWebLink.parse("currentmusicx://ncmpl/78"))
        assertEquals(MusicWebLink.Page("lib/playlist/90"), MusicWebLink.parse("currentmusicx://pl/90"))
        assertEquals(
            MusicWebLink.Post(99, "https://music.20110208.xyz/app/#/post/99".toHttpUrl()),
            MusicWebLink.parse("currentmusicx://post/99"),
        )
        assertEquals(MusicWebLink.QqSong(mid), MusicWebLink.parse("currentmusicx://qq/song/$mid"))
        assertEquals(MusicWebLink.QishuiSong(qishuiId), MusicWebLink.parse("currentmusicx://qishui/song/$qishuiId"))
        assertEquals(MusicWebLink.KugouSong(10935836), MusicWebLink.parse("currentmusicx://kugou/song/10935836"))
        assertEquals(MusicWebLink.KugouHashSong(hash), MusicWebLink.parse("currentmusicx://kugou/hash/$hash"))
    }

    @Test
    fun rejectsMalformedOrUnsupportedCustomSchemeRoutes() {
        listOf(
            "currentmusicx://song/0",
            "currentmusicx://song/-1",
            "currentmusicx://song/abc",
            "currentmusicx://song/2111993053/extra",
            "currentmusicx://song//2111993053",
            "currentmusicx://song/",
            "currentmusicx://user@song/2111993053",
            "currentmusicx://song:8080/2111993053",
            "currentmusicx://song\\2111993053",
            "currentmusicx://song/2111993053\nfoo",
            "currentmusicx://song/2111993053 evil",
            "currentmusicx://home/extra",
            "currentmusicx://settings",
            "currentmusicx://server/evil.example",
            "currentmusicx://qq/album/001",
            "currentmusicx://qishui/song/abc",
            "currentmusicx://kugou/hash/short",
        ).forEach { assertNull(it, MusicWebLink.parse(it)) }
        assertNull(MusicWebLink.findCopiedSong("currentmusicx://song/2111993053"))
    }

    @Test
    fun resolvesCustomSchemeWithoutNetworkRequests() = runBlocking {
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(500).message("Unexpected").body("".toResponseBody()).build()
        }.build()
        val resolver = MusicWebLinkResolver(client)
        assertEquals(
            MusicWebLink.Song(2111993053),
            resolver.resolve(WebLinkRequest("1", "currentmusicx://song/2111993053")),
        )
        assertEquals(0, requests)
    }
}
