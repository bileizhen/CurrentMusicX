package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class QishuiPlaybackFallbackTest {
    private fun repository(full: String, preview: String): Pair<QishuiMusicRepository, io.github.currencortex.music.data.song.Song> {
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
                "full":{"video_model_info":{"video_model":{"video_list":[{"main_url":"$full"}]}}},
                "preview":{"duration":{"start_ms":30000,"duration_ms":15000},
                  "video_model_info":{"video_model":{"video_list":[{"main_url":"$preview"}]}}}
              }}}
        """.trimIndent())
        repository.javaClass.getDeclaredMethod("rememberPlayerInfo", JsonElement::class.java).apply {
            isAccessible = true
        }.invoke(repository, row)
        return repository to QishuiParsing.requiredTrack(row)
    }

    @Test fun rejectedFullAddressDoesNotHideTrustedPreview() = runBlocking {
        val (repository, song) = repository("https://untrusted.example/full.m4a", "https://audio.douyinvod.com/preview.m4a")
        val source = repository.source(song, AudioQuality.STANDARD)
        assertTrue(source.preview)
        assertEquals("https://audio.douyinvod.com/preview.m4a", source.url)
        assertEquals(30000L, source.clipStartMs)
        assertEquals(15000L, source.durationMs)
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
