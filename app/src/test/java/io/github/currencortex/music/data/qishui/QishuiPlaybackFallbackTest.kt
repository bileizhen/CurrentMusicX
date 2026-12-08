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

    @Test fun higherTiersAreSelectedAndLowerFullTierBeatsHigherPreview() = runBlocking {
        val tokens = object : TokenStore {
            override fun read(): String? = null
            override fun write(token: String) {}
            override fun clear() {}
        }
        val repository = QishuiMusicRepository(tokens, OkHttpClient(), { "1234567890123456789" })
        val row = Json.parseToJsonElement("""
            {"track_entity":{"base_info":{"id":"7000000000000000001","name":"Fixture"},"player_info":{
              "full":{"video_model_info":{"video_model":{"video_list":[
                {"main_url":"https://audio.douyinvod.com/standard.m4a","video_meta":{"quality":"medium","bitrate":65000}},
                {"main_url":"https://audio.douyinvod.com/lossless.flac","video_meta":{"quality":"lossless","bitrate":800000}}
              ]}}},
              "preview":{"duration":{"start_ms":30000,"duration_ms":15000},"video_model_info":{"video_model":{"video_list":[
                {"main_url":"https://audio.douyinvod.com/preview.m4a","video_meta":{"quality":"hi_res","bitrate":2000000}}
              ]}}}
            }}}
        """.trimIndent())
        repository.rememberPlayerInfo(row, repository.state.value.revision)
        val song = QishuiParsing.requiredTrack(row)
        val lossless = repository.source(song, AudioQuality.LOSSLESS)
        assertEquals("lossless", lossless.level)
        assertFalse(lossless.preview)
        val hiresFallback = repository.source(song, AudioQuality.HIRES)
        assertEquals("lossless", hiresFallback.level)
        assertFalse("A higher-quality preview must not replace the available full-length track", hiresFallback.preview)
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

    @Test fun encryptedSpadeHighQualityStreamsAreSelectedAndRegisterKeys() = runBlocking {
        val tokens = object : TokenStore {
            override fun read(): String? = null
            override fun write(token: String) {}
            override fun clear() {}
        }
        val repository = QishuiMusicRepository(tokens, OkHttpClient(), { "1234567890123456789" })
        val spadeA = "oLwu9me8HPJQtCj6VrIv41CaKtZTnirPUbIty1KHG9ZkmSyEhA=="
        val losslessUrl = "https://v3-dy-o.zjcdn.com/lossless.mp4"
        val immersiveUrl = "https://v3-dy-o.zjcdn.com/immersive.mp4"
        val highUrl = "https://v3-dy-o.zjcdn.com/highest.m4a"
        val row = Json.parseToJsonElement("""
            {"track_entity":{"base_info":{"id":"7000000000000000002","name":"EncryptedTrack"},
              "player_info":{
                "full":{"video_model_info":{"video_model":{"video_list":[
                  {"main_url":"$highUrl","video_meta":{"quality":"highest","bitrate":260284,"codec_type":"aac","vtype":"m4a","audio_sample_rate":"44100","size":5626043,"file_hash":"abcdef0123456789abcdef0123456789"},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
                  {"main_url":"$losslessUrl","video_meta":{"quality":"lossless","bitrate":881092,"codec_type":"flac","vtype":"mp4","audio_sample_rate":"44100","size":19044927,"file_hash":"0123456789abcdef0123456789abcdef"},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
                  {"main_url":"$immersiveUrl","video_meta":{"quality":"immersive","bitrate":960000,"codec_type":"flac","vtype":"mp4","audio_sample_rate":"48000","size":21000000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}}
                ]}}}
              }}}
        """.trimIndent())
        repository.rememberPlayerInfo(row, repository.state.value.revision)
        val song = QishuiParsing.requiredTrack(row)

        val lossless = repository.source(song, AudioQuality.LOSSLESS)
        assertEquals("lossless", lossless.level)
        assertEquals(losslessUrl, lossless.url)
        assertEquals("flac", lossless.format)
        assertEquals(44100, lossless.sampleRate)
        assertEquals(881092L, lossless.bitrate)
        assertEquals(19044927L, lossless.size)
        assertEquals("", lossless.md5)
        assertEquals(
            "e424d740a7f1a9fcc5a1a9bfdaf408e9",
            repository.cencKeyFor(losslessUrl)?.joinToString("") { "%02x".format(it) },
        )

        val sky = repository.source(song, AudioQuality.SKY)
        assertEquals("sky", sky.level)
        assertEquals(immersiveUrl, sky.url)
        assertEquals(48000, sky.sampleRate)
        assertNotNull(repository.cencKeyFor(immersiveUrl))

        val exhigh = repository.source(song, AudioQuality.EXHIGH)
        assertEquals("exhigh", exhigh.level)
        assertEquals(highUrl, exhigh.url)
        assertEquals("aac", exhigh.format)
        assertNotNull(repository.cencKeyFor(highUrl))
    }

    @Test fun invalidSpadeCandidateIsSkippedAndFallsBackToPlaintext() = runBlocking {
        val tokens = object : TokenStore {
            override fun read(): String? = null
            override fun write(token: String) {}
            override fun clear() {}
        }
        val repository = QishuiMusicRepository(tokens, OkHttpClient(), { "1234567890123456789" })
        val row = Json.parseToJsonElement("""
            {"track_entity":{"base_info":{"id":"7000000000000000003","name":"FallbackTrack"},
              "player_info":{
                "full":{"video_model_info":{"video_model":{"video_list":[
                  {"main_url":"https://audio.douyinvod.com/bad-lossless.mp4","video_meta":{"quality":"lossless","bitrate":800000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"invalid"}},
                  {"main_url":"https://audio.douyinvod.com/plain-standard.m4a","video_meta":{"quality":"medium","bitrate":65000}}
                ]}}}
              }}}
        """.trimIndent())
        repository.rememberPlayerInfo(row, repository.state.value.revision)
        val source = repository.source(QishuiParsing.requiredTrack(row), AudioQuality.LOSSLESS)
        assertEquals("standard", source.level)
        assertEquals("https://audio.douyinvod.com/plain-standard.m4a", source.url)
        assertNull(repository.cencKeyFor(source.url))
    }

    @Test fun refreshRetainsCachedPlayerInfoAndPreservesLoggedInSessionWhenMgetUnavailable() = runBlocking {
        val savedAccount = """
            {"deviceId":"1234567890123456789","account":{
              "accessCode":"code123","openId":"open123","ticket":"ticket123",
              "guardKey":"key","guardCert":"cert","guardTsSign":"ts",
              "expiresAt":4102444800000,"userId":"999999","nickname":"VIPUser",
              "avatar":"","membership":"VIP","isVip":true
            }}
        """.trimIndent()
        val tokens = object : TokenStore {
            private var value: String? = savedAccount
            override fun read() = value
            override fun write(token: String) { value = token }
            override fun clear() { value = null }
        }
        val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                throw UnknownHostException(hostname)
            }
        }).build()
        val repository = QishuiMusicRepository(tokens, http, { "1234567890123456789" })
        assertTrue(repository.state.value.loggedIn)

        val spadeA = "oLwu9me8HPJQtCj6VrIv41CaKtZTnirPUbIty1KHG9ZkmSyEhA=="
        val row = Json.parseToJsonElement("""
            {"track_entity":{"base_info":{"id":"7000000000000000004","name":"CachedTrack"},
              "player_info":{
                "full":{"video_model_info":{"video_model":{"video_list":[
                  {"main_url":"https://v3-dy-o.zjcdn.com/cached-lossless.mp4","video_meta":{"quality":"lossless","bitrate":900000,"codec_type":"flac"},"encrypt_info":{"encrypt":true,"spade_a":"$spadeA"}}
                ]}}}
              }}}
        """.trimIndent())
        repository.rememberPlayerInfo(row, repository.state.value.revision)

        val source = repository.source(QishuiParsing.requiredTrack(row), AudioQuality.LOSSLESS, refresh = true)
        assertEquals("lossless", source.level)
        assertEquals("https://v3-dy-o.zjcdn.com/cached-lossless.mp4", source.url)
        assertTrue("Playback source refresh must never clear logged-in Qishui credentials", repository.state.value.loggedIn)
        assertNull(repository.state.value.authorizationError)
    }
}
