// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.core.alt.BiliPlayback
import io.github.currencortex.music.core.alt.BiliSessionStore
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.core.storage.isLyrics
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class BiliSessionTest {
    private val storage = object : TokenStore {
        var value: String? = null
        override fun read() = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }
    private val store = BiliSessionStore(storage)
    private val account = BiliAuth.Profile("A", "", 2, 1)
    private val cookies = mapOf("test" to "first")

    @Test fun httpAudioUsesProbeHeadersWithoutAccountCookies() {
        assertTrue(store.login(0, cookies, account))
        val http = store.mediaHeaders("http://cdn.bilivideo.com/audio".toHttpUrl())
        assertEquals("https://www.bilibili.com/", http["Referer"])
        assertTrue(http["User-Agent"].orEmpty().isNotBlank())
        assertFalse(http.containsKey("Cookie"))
        val https = store.mediaHeaders("https://cdn.bilivideo.com/audio".toHttpUrl())
        assertEquals("test=first", https["Cookie"])
        assertEquals(http, https - "Cookie")
        assertEquals(http, store.mediaHeaders("https://cdn.akamaized.net/audio".toHttpUrl()))
        assertTrue(store.mediaHeaders("https://cdn.bilivideo.com.example.org/audio".toHttpUrl()).isEmpty())
    }

    @Test fun lyricsCleanupIncludesExistingBiliDirectoriesAndNamespaces() {
        for (name in listOf("lyrics", "lyrics.alpha", "lyrics-bilibili", "lyrics-bilibili.alpha")) {
            assertTrue(name, isLyrics(name))
        }
        for (name in listOf("lyrics-bilibili-other", "lyrics-old", "audio.alpha", "image_cache")) {
            assertFalse(name, isLyrics(name))
        }
    }

    @Test fun logoutInvalidatesPendingLoginAndRefresh() {
        assertTrue(store.login(0, cookies, account))
        val pending = store.revision.value
        store.clear()
        assertFalse(store.refreshProfile(pending, account))
        assertFalse(store.login(pending, cookies, account))
        assertNull(store.profile)
        assertNull(storage.read())
    }

    @Test fun refreshRequiresSameSessionAndAccount() {
        assertTrue(store.login(0, cookies, account))
        val pending = store.revision.value
        store.clear()
        assertTrue(store.login(store.revision.value, mapOf("test" to "second"), account))
        val current = store.revision.value
        assertFalse(store.refreshProfile(pending, account.copy(level = 3)))
        assertFalse(store.refreshProfile(current, account.copy(mid = 2)))
        assertEquals(account, store.profile)
        assertTrue(store.refreshProfile(current, account.copy(level = 4)))
        val restored = BiliSessionStore(storage)
        assertEquals("test=second", restored.cookieHeader())
        assertEquals(4, restored.profile?.level)
    }

    @Test fun previousAccountCannotOverwriteNewLogin() {
        assertTrue(store.login(0, cookies, account))
        val pending = store.revision.value
        store.clear()
        val other = account.copy(mid = 2, uname = "B")
        assertTrue(store.login(store.revision.value, mapOf("test" to "other"), other))
        assertFalse(store.refreshProfile(pending, account))
        assertEquals(other, BiliSessionStore(storage).profile)
    }

    @Test fun downloadAvailabilityFollowsSongTypeAndSource() {
        val song = Song(1, "test")
        assertTrue(song.canDownload)
        assertTrue(song.copy(musicSource = MusicSource.QISHUI).canDownload)
        assertFalse(song.copy(musicSource = MusicSource.BILIBILI).canDownload)
        assertFalse(song.copy(musicSource = MusicSource.LOCAL).canDownload)
        assertFalse(song.copy(video = true).canDownload)
    }

    @Test fun commentLikeRequiresLoginAndCsrf() {
        assertFalse(BiliPlayback.likeComment("1", "2", true, "", "test"))
        assertFalse(BiliPlayback.likeComment("1", "2", false, "test", ""))
    }
}
