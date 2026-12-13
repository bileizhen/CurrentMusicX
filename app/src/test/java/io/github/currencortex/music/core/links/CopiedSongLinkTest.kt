package io.github.currencortex.music.core.links

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
            "https://163cn.tv/example",
        ).forEach { assertNull(it, MusicWebLink.findCopiedSong(it)) }
    }
}
