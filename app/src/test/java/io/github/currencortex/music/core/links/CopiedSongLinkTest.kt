package io.github.currencortex.music.core.links

import kotlinx.coroutines.runBlocking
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
}
