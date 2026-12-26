package io.github.currencortex.music.feature.library

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFolderPlaylistFileTest {
    private fun file(name: String, mime: String) = LocalDocument(name, name, mime)

    @Test fun playlistFilesAreNotAudio() {
        assertFalse(file("我的歌单.m3u", "audio/x-mpegurl").audio)
        assertFalse(file("list.M3U", "audio/mpegurl").audio)
        assertFalse(file("radio.pls", "audio/x-scpls").audio)
        assertFalse(file("list.m3u8", "audio/x-mpegurl").audio)
    }

    @Test fun playlistMimeWithoutExtensionIsNotAudio() = assertFalse(file("list", "audio/x-mpegurl").audio)

    @Test fun songsAreStillAudio() {
        assertTrue(file("a.mp3", "audio/mpeg").audio)
        assertTrue(file("a.FLAC", "application/octet-stream").audio)
        assertTrue(file("no extension", "audio/mp4").audio)
        assertTrue(file("m3u.mp3", "audio/mpeg").audio)
        assertFalse(file("cover.jpg", "image/jpeg").audio)
    }

    @Test fun walkSkipsPlaylistsBesideSongs() {
        val found = mutableListOf<String>()
        runBlocking {
            walkLocalAudio("root", { listOf(file("a.mp3", "audio/mpeg"), file("专辑.m3u", "audio/x-mpegurl"),
                file("b.flac", "audio/flac")) }, { found += it.name })
        }
        assertEquals(listOf("a.mp3", "b.flac"), found)
    }
}
