package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Dns
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class QishuiPlaybackFallbackTest {
    private fun repository(full: String, preview: String, fullExpiry: Long? = null): Pair<QishuiMusicRepository, io.github.currencortex.music.data.song.Song> {
        val tokens = object : TokenStore {
            private var value: String? = null
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        val repository = QishuiMusicRepository(tokens, OkHttpClient(), { "1234567890123456789" })
        val row = Json.parseToJsonElement("""
            {"media_id":"7000000000000000001","track_entity":{"base_info":{"id":"7000000000000000001","name":"Fixture"},
              "player_info":{
                "full":{"video_model_info":{${fullExpiry?.let { "\"expire_at\":$it," }.orEmpty()}"video_model":{"video_list":[{"main_url":"$full"}]}}},
                "preview":{"duration":{"start_ms":30000,"duration_ms":15000},
                  "video_model_info":{"video_model":{"video_list":[{"main_url":"$preview"}]}}}
              }}}
        """.trimIndent())
        repository.rememberPlayerInfo(row, repository.state.value.revision)
        return repository to QishuiParsing.requiredTrack(row)
    }

    @Test fun staleGrantCannotBeWrittenBackAfterLogout() = runBlocking {
        val (repository, song) = repository("https://audio.douyinvod.com/full.m4a", "https://audio.douyinvod.com/preview.m4a")
        val raw = Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"7000000000000000001"},"player_info":{"full":{"video_model_info":{"video_model":{"video_list":[{"main_url":"https://audio.douyinvod.com/full.m4a"}]}}}}}}""")
        val issuedRevision = repository.state.value.revision
        repository.logout()
        repository.rememberPlayerInfo(raw, issuedRevision)
        val cached = repository.cachedPlayerInfo(song.qishui!!.id, repository.state.value.revision)
        assertTrue("A response from a previous session must not restore a playback grant", cached.isEmpty())
    }

    @Test fun stalePlaylistOwnerCannotBeWrittenAfterLogout() = runBlocking {
        val tokens = object : TokenStore {
            override fun read(): String? = null
            override fun write(token: String) {}
            override fun clear() {}
        }
        val repository = QishuiMusicRepository(tokens, OkHttpClient(), { "1234567890123456789" })
        val issuedRevision = repository.state.value.revision
        repository.logout()
        try {
            repository.rememberPlaylistOwners(
                listOf(QishuiCatalogEntry(id = "123", name = "Old account", ownerId = "old-owner")),
                issuedRevision,
            )
            fail("A playlist response from a previous session must be rejected")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.AudioSourceChanged, error.kind)
        }
    }

    @Test fun fullMetadataLookupFailureStillAllowsAuthorizedPreview() = runBlocking<Unit> {
        val tokens = object : TokenStore {
            override fun read(): String? = null
            override fun write(token: String) {}
            override fun clear() {}
        }
        val host = "audio.douyinvod.com"
        val lookupCount = AtomicInteger()
        val logs = mutableListOf<String>()
        val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname == host) {
                    lookupCount.incrementAndGet()
                    throw UnknownHostException(hostname)
                }
                return Dns.SYSTEM.lookup(hostname)
            }
        }).build()
        val repository = QishuiMusicRepository(tokens, http, { "1234567890123456789" }, log = logs::add)
        val row = Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"7000000000000000001","name":"Fixture"},"player_info":{"full":{"video_model_info":{"url_player_info":"https://audio.douyinvod.com/expired"}},"preview":{"duration":{"start_ms":30000,"duration_ms":15000},"video_model_info":{"video_model":{"video_list":[{"main_url":"https://audio.douyinvod.com/preview.m4a"}]}}}}}}""")
        repository.rememberPlayerInfo(row, repository.state.value.revision)
        val source = repository.source(QishuiParsing.requiredTrack(row), AudioQuality.STANDARD)
        assertTrue(source.preview)
        assertEquals("https://audio.douyinvod.com/preview.m4a", source.url)
        assertTrue("Full metadata lookup should be attempted: $logs", lookupCount.get() > 0)
    }

    @Test fun rejectedFullAddressDoesNotHideTrustedPreview() = runBlocking {
        val (repository, song) = repository("https://untrusted.example/full.m4a", "https://audio.douyinvod.com/preview.m4a")
        val source = repository.source(song, AudioQuality.STANDARD)
        assertTrue(source.preview)
        assertEquals("https://audio.douyinvod.com/preview.m4a", source.url)
        assertEquals(30000L, source.clipStartMs)
        assertEquals(15000L, source.durationMs)
    }

    @Test fun expiredFullGrantDoesNotDisplaceValidPreview() = runBlocking {
        val (repository, song) = repository("https://audio.douyinvod.com/full.m4a",
            "https://audio.douyinvod.com/preview.m4a", fullExpiry = 1_700_000_000L)
        val source = repository.source(song, AudioQuality.STANDARD)
        assertTrue(source.preview)
        assertEquals("https://audio.douyinvod.com/preview.m4a", source.url)
    }

    @Test fun trustedFullAddressStillTakesPriority() = runBlocking {
        val (repository, song) = repository("https://audio.douyinvod.com/full.m4a", "https://audio.douyinvod.com/preview.m4a")
        val source = repository.source(song, AudioQuality.STANDARD)
        assertFalse(source.preview)
        assertEquals("https://audio.douyinvod.com/full.m4a", source.url)
    }

    @Test fun rejectsBothVariantsWhenNeitherAddressIsTrusted() = runBlocking {
        val (repository, song) = repository("https://untrusted.example/full.m4a", "https://untrusted.example/preview.m4a")
        try {
            repository.source(song, AudioQuality.STANDARD)
            fail("Untrusted addresses must not be playable")
        } catch (error: ApiException) {
            assertEquals(ErrorKind.AudioUnavailable, error.kind)
        }
    }
}
