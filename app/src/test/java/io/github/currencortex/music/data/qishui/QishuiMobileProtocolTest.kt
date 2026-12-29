// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Proxy
import java.util.Base64

class QishuiMobileProtocolTest {
    private class MemoryTokenStore(initial: String? = null) : TokenStore {
        var value: String? = initial
        override fun read(): String? = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }

    private fun noProxyClient(): OkHttpClient = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()

    private fun encodeTestSpadeKey(keyHex32: String): String {
        require(keyHex32.length == 32)
        val out = ("1${keyHex32}x").toByteArray(Charsets.US_ASCII)
        val raw = ByteArray(out.size)
        val buff = ByteArray(out.size + 2)
        buff[0] = 0xfa.toByte()
        buff[1] = 0x55.toByte()
        for (i in out.indices) {
            val added = ((out[i].toInt() and 0xFF) + Integer.bitCount(i) + 0x15) % 0xFF
            val r = added xor (buff[i].toInt() and 0xFF)
            raw[i] = (r and 0xFF).toByte()
            buff[i + 2] = raw[i]
        }
        val d0 = 48 xor (raw[0].toInt() and 0xFF) xor (raw[1].toInt() and 0xFF)
        val data = ByteArray(1 + raw.size)
        data[0] = (d0 and 0xFF).toByte()
        System.arraycopy(raw, 0, data, 1, raw.size)
        return Base64.getEncoder().encodeToString(data)
    }

    private fun sampleFeedResponse(
        trackId: String = "7000000000000000042",
        spadeA: String,
        checkContextUserId: String = "987654321",
        hiresUrl: String = "https://v26-luna.douyinvod.com/hires.m4a",
        hiresBackupUrl: String = "",
        spatialUrl: String = "https://v26-luna.douyinvod.com/spatial.m4a",
        losslessUrl: String = "https://v26-luna.douyinvod.com/lossless.mp4",
        highestUrl: String = "https://v26-luna.douyinvod.com/highest.m4a",
        expireAtSec: Long = 1_900_000_000L,
    ): String {
        val videoModel = """
            {"video_list":[
              {"main_url":"$highestUrl","video_meta":{"quality":"highest","bitrate":192000,"codec_type":"aac","audio_sample_rate":44100,"size":4200000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
              {"main_url":"$losslessUrl","video_meta":{"quality":"lossless","bitrate":1411000,"codec_type":"flac","audio_sample_rate":44100,"size":32000000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
              {"main_url":"$spatialUrl","video_meta":{"quality":"spatial","bitrate":384000,"codec_type":"aac","audio_sample_rate":48000,"size":9800000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
              {"main_url":"$hiresUrl","backup_url":"$hiresBackupUrl","video_meta":{"quality":"hi_res","bitrate":2100000,"codec_type":"flac","audio_sample_rate":96000,"size":54000000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}}
            ]}
        """.trimIndent().replace("\n", "")
        val checkContext = if (checkContextUserId.isNotBlank()) {
            """{"user_id":"$checkContextUserId","vip":"svip"}"""
        } else {
            """{"vip":"free"}"""
        }
        val escapedModel = videoModel.replace("\\", "\\\\").replace("\"", "\\\"")
        val escapedContext = checkContext.replace("\"", "\\\"")
        return """
            {
              "status_code": 0,
              "items": [
                {
                  "type": "track",
                  "entity": {
                    "track_wrapper": {
                      "track": {
                        "id": "$trackId",
                        "name": "Hi-Res Test Track",
                        "duration": 240000,
                        "artists": [{"id": "7100000000000000001", "name": "Test Artist"}],
                        "album": {"id": "7200000000000000001", "name": "Test Album", "url_cover": {"uri": "cover-uri", "urls": ["https://p3.douyinpic.com/"]}},
                        "check_context": "$escapedContext",
                        "player_info": {
                          "expire_at": $expireAtSec,
                          "video_model": "$escapedModel"
                        }
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()
    }

    @Test
    fun requestConstructionMatchesMobileProtocolWithoutSignatureHeadersOrSecretLogs() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val secretCookie = "sessionid=super_secret_session_value_12345; sid_tt=secret_sid_67890"
            val logs = mutableListOf<String>()
            val fixedNow = 1_750_000_000_000L
            val client = QishuiMobileClient(
                client = noProxyClient(),
                deviceId = "1234567890123456789",
                installId = "9876543210987654321",
                apiBaseUrl = server.url("/").toString(),
                beatBaseUrl = server.url("/").toString(),
                clockMs = { fixedNow },
                minIntervalMs = 0L,
                log = logs::add,
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status_code":0,"items":[]}"""))
            val body = buildJsonObject {
                put("count", 6)
                put("full_media", true)
            }
            client.postJson("/luna/pc/feed/song-tab", body, secretCookie)

            val recorded = server.takeRequest()
            val url = recorded.requestUrl!!
            assertEquals("POST", recorded.method)
            assertEquals("/luna/pc/feed/song-tab", url.encodedPath)
            assertEquals("386088", url.queryParameter("aid"))
            assertEquals("luna_pc", url.queryParameter("app_name"))
            assertEquals("30020100", url.queryParameter("version_code"))
            assertEquals("3.5.2", url.queryParameter("version_name"))
            assertEquals("windows", url.queryParameter("device_platform"))
            assertEquals("windows", url.queryParameter("os"))
            assertEquals("a", url.queryParameter("ssmix"))
            assertEquals("1234567890123456789", url.queryParameter("device_id"))
            assertEquals("9876543210987654321", url.queryParameter("iid"))
            assertEquals(fixedNow.toString(), url.queryParameter("_rticket"))
            assertEquals("zh", url.queryParameter("language"))

            val sentBody = recorded.body.readByteArray()
            assertEquals(QishuiMobileClient.md5Stub(sentBody), recorded.getHeader("X-SS-STUB"))
            assertEquals("2023-01-04", recorded.getHeader("x-luna-api-version"))
            assertEquals(secretCookie, recorded.getHeader("Cookie"))
            for (forbidden in listOf("X-Argus", "X-Gorgon", "X-Khronos", "X-Ladon", "X-Perseus", "X-Helios", "X-Medusa")) {
                assertNull("Must not send native signature header $forbidden", recorded.getHeader(forbidden))
            }
            assertTrue(logs.isNotEmpty())
            assertTrue("Cookie must never appear in logs: $logs", logs.none { "super_secret_session_value" in it || "secret_sid" in it })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun passportQrLoginAutomaticallyCapturesCookiePersistsAndUnlocksHiRes() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore()
            val logs = mutableListOf<String>()
            val fixedNow = 1_750_000_000_000L
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                log = logs::add,
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
                clockMs = { fixedNow },
            )
            val beforeIdentity = repository.audioIdentity
            assertEquals("qishui:1234567890123456789::0", beforeIdentity)

            // 1. get_qrcode
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "passport_csrf_token=csrf_abc; Path=/")
                    .setBody("""{"message":"success","data":{"token":"qr_token_secret_999","qrcode":"iVBORw0KGgo=","expire_time":1750000300,"copywriting":"请使用「抖音 APP」扫码验证"}}"""),
            )
            val qrSession = repository.startMobileQrLogin()
            assertTrue(qrSession.imageUrl.startsWith("data:image/png;base64,"))
            val qrReq = server.takeRequest()
            assertEquals("/passport/web/get_qrcode/", qrReq.requestUrl!!.encodedPath)
            assertEquals("386088", qrReq.requestUrl!!.queryParameter("aid"))
            assertEquals("1", qrReq.requestUrl!!.queryParameter("is_new_login"))

            // 2. check_qrconnect -> new -> scanned -> confirmed + Set-Cookie
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"message":"success","data":{"error_code":0,"status":"new"}}"""))
            assertEquals(QishuiQrStatus.WAITING, repository.pollMobileQrLogin(qrSession.key).status)
            val poll1 = server.takeRequest()
            assertEquals("/passport/web/check_qrconnect/", poll1.requestUrl!!.encodedPath)
            assertEquals("passport_csrf_token=csrf_abc", poll1.getHeader("Cookie"))
            assertTrue(poll1.body.readUtf8().contains("token=qr_token_secret_999"))

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"message":"success","data":{"error_code":0,"status":"scanned"}}"""))
            assertEquals(QishuiQrStatus.SCANNED, repository.pollMobileQrLogin(qrSession.key).status)
            server.takeRequest()

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "sessionid=live_qr_session_secret; Max-Age=86400; Path=/")
                    .addHeader("Set-Cookie", "sid_tt=live_qr_sid_secret; Path=/")
                    .setBody("""{"message":"success","data":{"error_code":0,"status":"confirmed"}}"""),
            )
            // /luna/me + /luna/commerce/v2/commerce_info
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status_code":0,"my_info":{"id":"987654321","nickname":"HiRes User","vip_stage":"svip","is_vip":true,"medium_avatar_url":{"uri":"avatar-uri","urls":["https://p3.douyinpic.com/"]}}}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status_code":0,"benefit_base":{"quality":{"max_level":5}}}"""),
            )
            val confirmed = repository.pollMobileQrLogin(qrSession.key)
            assertEquals(QishuiQrStatus.CONFIRMED, confirmed.status)
            server.takeRequest() // check_qrconnect
            server.takeRequest() // /luna/me
            server.takeRequest() // /luna/commerce/v2/commerce_info

            val state = repository.state.value
            assertFalse("Car session must remain independent", state.loggedIn)
            assertTrue(state.mobileLoggedIn)
            assertEquals("987654321", state.mobileUserId)
            assertEquals("HiRes User", state.mobileNickname)
            assertEquals(QishuiMembership.SVIP, state.mobileMembership)
            assertEquals("hi_res", state.mobileMaxQuality)
            assertEquals(fixedNow + 86_400_000L, state.mobileExpiresAt)
            assertNotEquals(beforeIdentity, repository.audioIdentity)

            // Verify persistence into TokenStore and restoration into a fresh repository
            val persisted = Json.parseToJsonElement(store.value!!) as JsonObject
            assertTrue(persisted.containsKey("mobileCookie"))
            assertEquals("987654321", QishuiParsing.run { persisted.text("mobileUserId") })
            assertFalse("Car account block should stay untouched", persisted.containsKey("account"))

            val restoredRepo = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "9999999999999999999" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
                clockMs = { fixedNow },
            )
            assertTrue(restoredRepo.state.value.mobileLoggedIn)
            assertEquals("987654321", restoredRepo.state.value.mobileUserId)
            assertEquals(QishuiMembership.SVIP, restoredRepo.state.value.mobileMembership)
            assertEquals("hi_res", restoredRepo.state.value.mobileMaxQuality)

            // Fetch mobile feed & verify secondary JSON parsing + CENC key registration + tier routing
            val expectedKeyHex = "00112233445566778899aabbccddeeff"
            val expectedKeyBytes = ByteArray(16) { idx ->
                expectedKeyHex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
            val spadeA = encodeTestSpadeKey(expectedKeyHex)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        sampleFeedResponse(
                            spadeA = spadeA,
                            hiresUrl = "http://untrusted.example.com/bad.m4a",
                            hiresBackupUrl = "https://v26-luna.douyinvod.com/hires_backup.m4a",
                        ),
                    ),
            )
            val songs = restoredRepo.personalFm(limit = 6)
            assertEquals(1, songs.size)
            val song = songs.first()

            val hires = restoredRepo.source(song, AudioQuality.HIRES)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, hires.source)
            assertEquals(AudioQuality.HIRES.value, hires.level)
            assertEquals("https://v26-luna.douyinvod.com/hires_backup.m4a", hires.url)
            assertArrayEquals(expectedKeyBytes, restoredRepo.cencKeyFor(hires.url))

            val spatial = restoredRepo.source(song, AudioQuality.SKY)
            assertEquals(AudioQuality.SKY.value, spatial.level)
            assertEquals("https://v26-luna.douyinvod.com/spatial.m4a", spatial.url)

            val lossless = restoredRepo.source(song, AudioQuality.LOSSLESS)
            assertEquals(AudioQuality.LOSSLESS.value, lossless.level)
            assertEquals("https://v26-luna.douyinvod.com/lossless.mp4", lossless.url)

            // Verify zero secrets in logs
            assertTrue(
                "Secrets must never leak into logs: $logs",
                logs.none { "live_qr_session_secret" in it || "live_qr_sid_secret" in it || "qr_token_secret_999" in it },
            )

            // Logout mobile and verify audioIdentity returns to legacy format
            restoredRepo.logoutMobile()
            assertFalse(restoredRepo.state.value.mobileLoggedIn)
            assertEquals("qishui:1234567890123456789::0", restoredRepo.audioIdentity)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun passportQrLoginFollowsTrustedRedirectWhenCookieDeferred() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val redirectUrl = server.url("/passport/callback").toString()
            val repository = QishuiMusicRepository(
                tokenStore = MemoryTokenStore(),
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"message":"success","data":{"token":"tok_redir","qrcode":"iVBORw0KGgo="}}"""))
            val qr = repository.startMobileQrLogin()

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"message":"success","data":{"error_code":0,"status":"confirmed","redirect_url":"$redirectUrl"}}"""))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "sessionid=from_redirect_cookie; Path=/")
                    .setBody("ok"),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status_code":0,"my_info":{"id":"555666777","nickname":"Redirect User","vip_stage":"vip","is_vip":true}}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status_code":0,"benefit_base":{"quality":{"max_level":4}}}"""))

            val poll = repository.pollMobileQrLogin(qr.key)
            assertEquals(QishuiQrStatus.CONFIRMED, poll.status)
            assertTrue(repository.state.value.mobileLoggedIn)
            assertEquals("555666777", repository.state.value.mobileUserId)
            assertEquals("lossless", repository.state.value.mobileMaxQuality)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun expiredCookieAndCacheMissFallBackCleanlyToCarChannel() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val initialStore = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=expired_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = initialStore,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )
            assertTrue(repository.state.value.mobileLoggedIn)

            // 1. Mobile cache miss + failed online check-update falls back to cached Car player_info without crashing
            server.enqueue(MockResponse().setResponseCode(500).setBody("""{"status_code":500,"status_info":{"status_msg":"busy"}}"""))
            val carRow = Json.parseToJsonElement("""
                {"media_id":"7000000000000000099","track_entity":{"base_info":{"id":"7000000000000000099","name":"Car Fallback"},
                  "player_info":{"full":{"video_model_info":{"video_model":{"video_list":[{"main_url":"https://audio.douyinvod.com/car_lossless.m4a","video_meta":{"quality":"lossless","bitrate":800000}}]}}}}}}
            """.trimIndent())
            repository.rememberPlayerInfo(carRow, repository.state.value.revision)
            val fallbackSource = repository.source(QishuiParsing.requiredTrack(carRow), AudioQuality.HIRES)
            assertEquals("qishui", fallbackSource.source)
            assertEquals("https://audio.douyinvod.com/car_lossless.m4a", fallbackSource.url)
            assertEquals("/luna/check-update", server.takeRequest().requestUrl!!.encodedPath)

            // 2. status_code=1000016 on verifyMobileSession invalidates mobile session with explicit error
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status_code":1000016,"status_info":{"status_msg":"session expired"}}"""))
            try {
                repository.verifyMobileSession()
                fail("Expected Unauthorized when mobile session returns 1000016")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Unauthorized, error.kind)
            }
            assertFalse(repository.state.value.mobileLoggedIn)
            assertNotNull(repository.state.value.mobileAuthorizationError)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun renewMobileSessionMergesRotatedCookieFromHeartbeat() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=old_session","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "sessionid=rotated_session; Path=/")
                    .setBody("""{"data":{"error_code":0,"error_name":"success"},"message":"success"}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status_code":0,"my_info":{"id":"987654321","nickname":"Renewed User","vip_stage":"svip","is_vip":true}}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status_code":0,"benefit_base":{"quality":{"max_level":5}}}"""),
            )

            val updated = repository.renewMobileSession()
            assertTrue(updated.mobileLoggedIn)
            assertEquals("Renewed User", updated.mobileNickname)

            val beatReq = server.takeRequest()
            assertEquals("/passport/token/beat/v2/", beatReq.requestUrl!!.encodedPath)
            val meReq = server.takeRequest()
            assertEquals("sessionid=rotated_session", meReq.getHeader("Cookie"))
            assertTrue(store.value!!.contains("sessionid=rotated_session"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun silentAuthExpiryInFeedCheckContextMarksMobileSessionExpired() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
            val client = QishuiMobileClient(
                client = noProxyClient(),
                deviceId = "1234567890123456789",
                apiBaseUrl = base,
                beatBaseUrl = base,
                minIntervalMs = 0L,
            )
            val mobileRepo = QishuiMobileRepository(client)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(sampleFeedResponse(spadeA = spadeA, checkContextUserId = "")),
            )
            val result = mobileRepo.fetchFeedSongTab(cookie = "sessionid=stale", sessionRevision = 0L)
            assertFalse("Missing user_id in check_context must flag unauthenticated response", result.serverRecognizedAccount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun officialScanUrlAndCompleteMobileCookieLoginWorkEndToEnd() = runBlocking {
        val scanUrl = QishuiMobileRepository.officialScanUrl("tok_12345_lq", "Current Music")
        assertEquals(
            "https://bff-pc.qishui.com/light/invoke/scan_login?token=tok_12345_lq&os=Windows&computer_name=Current%20Music",
            scanUrl,
        )
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore()
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status_code":0,"my_info":{"id":"112233445","nickname":"WebView User","vip_stage":"svip","is_vip":true}}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status_code":0,"benefit_base":{"quality":{"max_level":5}}}"""),
            )
            val state = repository.completeMobileCookieLogin("sessionid=webview_cookie_abc; sid_tt=webview_sid")
            assertTrue(state.mobileLoggedIn)
            assertEquals("112233445", state.mobileUserId)
            assertEquals("WebView User", state.mobileNickname)
            assertEquals(QishuiMembership.SVIP, state.mobileMembership)
            assertEquals("hi_res", state.mobileMaxQuality)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun mobileOnlySessionServesPlaylistsLikedSongsRecentAndComments() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=lib_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )
            assertFalse(repository.state.value.loggedIn)
            assertTrue(repository.state.value.hasAccountSession)
            assertEquals("987654321", repository.state.value.effectiveUserId)

            // 1. playlists() -> /luna/pc/me/playlist + /luna/me/collection/mixed (empty)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "playlists": [
                        {"id": "7000000000000000101", "title": "我喜欢的音乐", "type": 1, "count_tracks": 1, "owner": {"id": "987654321"}},
                        {"id": "7000000000000000102", "title": "深夜歌单", "type": 0, "count_tracks": 12, "owner": {"id": "987654321"}}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status_info":{"status_msg":"ok"}}"""))
            val playlists = repository.playlists()
            assertEquals(2, playlists.size)
            assertTrue(playlists.first().nativeLiked)
            assertEquals("深夜歌单", playlists[1].name)

            // 2. likedSongs() reuses cached playlist index and fetches /luna/pc/playlist/detail
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "playlist": {"id": "7000000000000000101", "title": "我喜欢的音乐", "type": 1, "count_tracks": 1, "owner": {"id": "987654321"}},
                      "media_resources": [
                        {
                          "type": "track",
                          "entity": {
                            "track_wrapper": {
                              "track": {
                                "id": "7000000000000000201",
                                "name": "Liked Song",
                                "duration": 210000,
                                "artists": [{"id": "7100000000000000001", "name": "Artist A"}],
                                "album": {"id": "7200000000000000001", "name": "Album A"}
                              }
                            }
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val liked = repository.likedSongs()
            assertEquals(1, liked.size)
            assertEquals("Liked Song", liked.first().name)
            assertTrue(repository.isLiked(liked.first()))

            // 3. recent() -> /luna/pc/me/recently-played-media
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "media": [
                        {
                          "type": "track",
                          "entity": {
                            "track_wrapper": {
                              "track": {
                                "id": "7000000000000000202",
                                "name": "Recent Song",
                                "duration": 180000,
                                "artists": [{"id": "7100000000000000002", "name": "Artist B"}],
                                "album": {"id": "7200000000000000002", "name": "Album B"}
                              }
                            }
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val recent = repository.recent()
            assertEquals(1, recent.songs.size)
            assertEquals("Recent Song", recent.songs.first().name)

            // 4. Write rejection (empty body -> Parse) maps to Forbidden WITHOUT invalidating mobile session
            server.enqueue(MockResponse().setResponseCode(200).setBody(""))
            try {
                repository.setLiked(recent.songs.first(), true)
                fail("Expected Forbidden when unsigned write returns empty body")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Forbidden, error.kind)
            }
            assertTrue("Unsigned write rejection must not clear active mobile session", repository.state.value.mobileLoggedIn)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sourceWithRefreshRetainsMobileHighResChannelForQualitySwitch() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=svip_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
                clockMs = { fixedNow },
            )
            val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        sampleFeedResponse(
                            spadeA = spadeA,
                            hiresUrl = "https://v26-luna.douyinvod.com/hires_main.m4a",
                            hiresBackupUrl = "https://v26-luna.douyinvod.com/hires_backup.m4a",
                            spatialUrl = "https://v26-luna.douyinvod.com/spatial_main.m4a",
                            losslessUrl = "https://v26-luna.douyinvod.com/lossless_main.mp4",
                        ),
                    ),
            )
            val song = repository.personalFm(limit = 6).single()

            // Normal resolution prefers main_url
            val initialHires = repository.source(song, AudioQuality.HIRES, refresh = false)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, initialHires.source)
            assertEquals(AudioQuality.HIRES.value, initialHires.level)
            assertEquals("https://v26-luna.douyinvod.com/hires_main.m4a", initialHires.url)

            // Quality switches pass refresh = true (matching PlayerController.qualityChanged) and must stay on mobile channel
            val refreshedHires = repository.source(song, AudioQuality.HIRES, refresh = true)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, refreshedHires.source)
            assertEquals(AudioQuality.HIRES.value, refreshedHires.level)
            assertEquals("https://v26-luna.douyinvod.com/hires_backup.m4a", refreshedHires.url)

            val switchedLossless = repository.source(song, AudioQuality.LOSSLESS, refresh = true)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, switchedLossless.source)
            assertEquals(AudioQuality.LOSSLESS.value, switchedLossless.level)
            assertEquals("https://v26-luna.douyinvod.com/lossless_main.mp4", switchedLossless.url)

            val switchedSpatial = repository.source(song, AudioQuality.SKY, refresh = true)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, switchedSpatial.source)
            assertEquals(AudioQuality.SKY.value, switchedSpatial.level)
            assertEquals("https://v26-luna.douyinvod.com/spatial_main.m4a", switchedSpatial.url)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun staleInFlightRequestDoesNotPolluteNewAccountCookieAfterRelogin() = runBlocking {
        val server = MockWebServer()
        val recentEntered = CountDownLatch(1)
        val releaseRecent = CountDownLatch(1)
        val observedCookies = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                val cookie = request.getHeader("Cookie").orEmpty()
                return when (path) {
                    "/luna/pc/me/recently-played-media" -> {
                        synchronized(observedCookies) { observedCookies += cookie }
                        if ("account_a" in cookie) {
                            recentEntered.countDown()
                            releaseRecent.await(5, TimeUnit.SECONDS)
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("Set-Cookie", "sessionid=account_a_rotated; Path=/")
                                .setBody("""{"status_code":0,"has_more":false,"media":[]}""")
                        } else {
                            MockResponse()
                                .setResponseCode(200)
                                .setBody("""{"status_code":0,"has_more":false,"media":[]}""")
                        }
                    }
                    "/luna/pc/me" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"status_code":0,"my_info":{"id":"222222222","nickname":"Account B","vip_stage":"svip","is_vip":true}}""")
                    "/luna/commerce/v2/commerce_info" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"status_code":0,"benefit_base":{"quality":{"max_level":5}}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=account_a_cookie","mobileUserId":"111111111","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )

            val staleRecent = async(Dispatchers.IO) {
                runCatching { repository.recent(limit = 10) }
            }
            assertTrue("Account A recent request should start", recentEntered.await(5, TimeUnit.SECONDS))

            // Switch to Account B while Account A's request is still in-flight
            val accountB = repository.completeMobileCookieLogin("sessionid=account_b_cookie")
            assertEquals("222222222", accountB.mobileUserId)

            // Let Account A's stale response complete with a rotated Set-Cookie header
            releaseRecent.countDown()
            val staleResult = staleRecent.await()
            val error = staleResult.exceptionOrNull() as? ApiException
            assertNotNull("Stale request must be rejected on revision mismatch", error)
            assertEquals(ErrorKind.AudioSourceChanged, error!!.kind)

            // Account B's persisted cookie must remain uncontaminated by Account A
            val persisted = Json.parseToJsonElement(store.value!!) as JsonObject
            assertEquals("222222222", QishuiParsing.run { persisted.text("mobileUserId") })
            assertEquals("sessionid=account_b_cookie", QishuiParsing.run { persisted.text("mobileCookie") })

            // Subsequent request must carry Account B's cookie, never Account A's
            repository.recent(limit = 10)
            val lastCookie = synchronized(observedCookies) { observedCookies.last() }
            assertEquals("sessionid=account_b_cookie", lastCookie)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun collectedOtherUserPlaylistIsNotMarkedOwnedInMobileChannel() = runBlocking {
        // Direct parser check: fallbackOwnerId only populates ownerId and must never imply isOwned = true
        val parsedOther = QishuiMobileRepository.parseMobilePlaylistEntry(
            raw = Json.parseToJsonElement("""{"id":"7000000000000000301","title":"他人歌单","type":0,"count_tracks":5}"""),
            fallbackOwnerId = "888888888",
            isOwned = false,
        )
        assertNotNull(parsedOther)
        assertEquals("888888888", parsedOther!!.ownerId)
        assertFalse(parsedOther.isOwned)

        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=lib_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )

            // 1. playlists() indexes own playlist + two collected playlists owned by other users
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "playlists": [
                        {"id": "7000000000000000102", "title": "我的自建歌单", "type": 0, "count_tracks": 1, "owner": {"id": "987654321"}}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "mixed_collections": [
                        {"playlist": {"id": "7000000000000000301", "title": "收藏他人歌单A", "type": 0, "count_tracks": 1, "owner": {"id": "888888888"}}},
                        {"playlist": {"id": "7000000000000000302", "title": "收藏他人歌单B", "type": 0, "count_tracks": 1, "owner": {"id": "777777777"}}}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val playlists = repository.playlists()
            assertEquals(3, playlists.size)
            assertTrue(playlists.first { it.name == "我的自建歌单" }.nativeOwned)
            assertFalse(playlists.first { it.name == "收藏他人歌单A" }.nativeOwned)
            assertFalse(playlists.first { it.name == "收藏他人歌单B" }.nativeOwned)

            // 2. Opening collected playlist A (detail echoes owner.id = 888888888) must keep nativeOwned = false
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "playlist": {"id": "7000000000000000301", "title": "收藏他人歌单A", "type": 0, "count_tracks": 1, "owner": {"id": "888888888"}},
                      "media_resources": [
                        {"type": "track", "entity": {"track_wrapper": {"track": {"id": "7000000000000000901", "name": "Other Song A", "duration": 180000, "artists": [{"id": "7100000000000000001", "name": "Artist"}]}}}}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val otherPageA = repository.playlistTracks("7000000000000000301")
            assertNotNull(otherPageA.playlist)
            assertFalse("Collected playlist with other owner must not be marked nativeOwned", otherPageA.playlist!!.nativeOwned)

            // 3. Opening collected playlist B (detail omits owner and falls back to cachedOwner = 777777777) must keep nativeOwned = false
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "playlist": {"id": "7000000000000000302", "title": "收藏他人歌单B", "type": 0, "count_tracks": 1},
                      "media_resources": [
                        {"type": "track", "entity": {"track_wrapper": {"track": {"id": "7000000000000000902", "name": "Other Song B", "duration": 180000, "artists": [{"id": "7100000000000000001", "name": "Artist"}]}}}}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val otherPageB = repository.playlistTracks("7000000000000000302")
            assertNotNull(otherPageB.playlist)
            assertFalse("Collected playlist using fallbackOwnerId must not be marked nativeOwned", otherPageB.playlist!!.nativeOwned)

            // 4. Opening own playlist (detail omits owner and falls back to cachedOwner = 987654321 == activeMobile.userId) must be nativeOwned = true
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status_code": 0,
                      "has_more": false,
                      "playlist": {"id": "7000000000000000102", "title": "我的自建歌单", "type": 0, "count_tracks": 1},
                      "media_resources": [
                        {"type": "track", "entity": {"track_wrapper": {"track": {"id": "7000000000000000903", "name": "Own Song", "duration": 180000, "artists": [{"id": "7100000000000000001", "name": "Artist"}]}}}}
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val ownPage = repository.playlistTracks("7000000000000000102")
            assertNotNull(ownPage.playlist)
            assertTrue("Own playlist matching activeMobile.userId should be marked nativeOwned", ownPage.playlist!!.nativeOwned)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun mobilePlaylistPaginationContinuesPast2000TracksUsingCachedCursors() = runBlocking {
        val likedPlaylistId = "7000000000000000101"
        val coldPlaylistId = "7000000000000000205"
        val likedTotalPages = 25 // 2,500 tracks
        val coldTotalPages = 22  // 2,200 tracks
        val pageSize = 100
        val requestedCursorsByPlaylist = mutableMapOf<String, MutableList<String>>()

        fun buildPlaylistPageJson(
            playlistId: String,
            title: String,
            type: Int,
            totalPages: Int,
            pageIndex: Int,
            includePlaylistHeader: Boolean,
        ): String {
            val startIdx = pageIndex * pageSize
            val tracksJson = (0 until pageSize).joinToString(",") { i ->
                val globalIndex = startIdx + i
                val trackId = (7000000000000010000L + (if (playlistId == coldPlaylistId) 100_000L else 0L) + globalIndex).toString()
                """{"type":"track","entity":{"track_wrapper":{"track":{"id":"$trackId","name":"Track #$globalIndex","duration":180000,"artists":[{"id":"7100000000000000001","name":"Artist"}]}}}}"""
            }
            val hasMore = pageIndex + 1 < totalPages
            val nextCursor = if (hasMore) "c${pageIndex + 1}" else ""
            val playlistField = if (includePlaylistHeader) {
                """"playlist":{"id":"$playlistId","title":"$title","type":$type,"count_tracks":${totalPages * pageSize},"owner":{"id":"987654321"}},"""
            } else {
                ""
            }
            return """{"status_code":0,$playlistField"has_more":$hasMore,"next_cursor":"$nextCursor","media_resources":[$tracksJson]}"""
        }

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                return when (url.encodedPath) {
                    "/luna/pc/me/playlist" -> MockResponse().setResponseCode(200).setBody(
                        """{"status_code":0,"has_more":false,"playlists":[{"id":"$likedPlaylistId","title":"我喜欢的音乐","type":1,"count_tracks":${likedTotalPages * pageSize},"owner":{"id":"987654321"}}]}""",
                    )
                    "/luna/me/collection/mixed" -> MockResponse().setResponseCode(200).setBody(
                        """{"status_info":{"status_msg":"ok"}}""",
                    )
                    "/luna/pc/playlist/detail" -> {
                        val playlistId = url.queryParameter("playlist_id").orEmpty()
                        val cursor = url.queryParameter("cursor").orEmpty()
                        synchronized(requestedCursorsByPlaylist) {
                            requestedCursorsByPlaylist.getOrPut(playlistId) { mutableListOf() }.add(cursor)
                        }
                        val pageIndex = if (cursor.isBlank() || cursor == "0") 0 else cursor.removePrefix("c").toInt()
                        when (playlistId) {
                            likedPlaylistId -> MockResponse().setResponseCode(200).setBody(
                                buildPlaylistPageJson(
                                    playlistId = likedPlaylistId,
                                    title = "我喜欢的音乐",
                                    type = 1,
                                    totalPages = likedTotalPages,
                                    pageIndex = pageIndex,
                                    includePlaylistHeader = pageIndex == 0,
                                ),
                            )
                            coldPlaylistId -> MockResponse().setResponseCode(200).setBody(
                                buildPlaylistPageJson(
                                    playlistId = coldPlaylistId,
                                    title = "超长歌单",
                                    type = 0,
                                    totalPages = coldTotalPages,
                                    pageIndex = pageIndex,
                                    includePlaylistHeader = pageIndex == 0,
                                ),
                            )
                            else -> MockResponse().setResponseCode(404)
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=lib_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )

            // 1. loadLikedSongs() loads all 2,500 tracks without truncating at 2,000 and reuses cached cursors (25 requests total)
            val liked = repository.likedSongs()
            assertEquals(2500, liked.size)
            assertEquals("Track #0", liked.first().name)
            assertEquals("Track #2000", liked[2000].name)
            assertEquals("Track #2499", liked.last().name)
            val likedCursors = synchronized(requestedCursorsByPlaylist) {
                requestedCursorsByPlaylist[likedPlaylistId].orEmpty().toList()
            }
            assertEquals(25, likedCursors.size)
            assertEquals("", likedCursors.first())
            assertEquals("c20", likedCursors[20])
            assertEquals("c24", likedCursors.last())

            // 2. Subsequent playlistTracks(offset = 2000) resumes directly from cached cursor c20 in 1 request
            val resumedPage = repository.playlistTracks(likedPlaylistId, offset = 2000, limit = 100)
            assertEquals(100, resumedPage.songs.size)
            assertEquals("Track #2000", resumedPage.songs.first().name)
            assertEquals("Track #2099", resumedPage.songs.last().name)
            assertEquals(2100, resumedPage.total)
            assertTrue(resumedPage.hasMore)
            assertNotNull("Cached page-0 playlist metadata should survive resumed pagination", resumedPage.playlist)
            assertEquals("我喜欢的音乐", resumedPage.playlist!!.name)
            val likedCursorsAfterResume = synchronized(requestedCursorsByPlaylist) {
                requestedCursorsByPlaylist[likedPlaylistId].orEmpty().toList()
            }
            assertEquals(26, likedCursorsAfterResume.size)
            assertEquals("c20", likedCursorsAfterResume.last())

            // 3. Cold jump to offset = 2000 on an uncached playlist also succeeds past 2,000 tracks, then caches c21 for offset = 2100
            val coldPage = repository.playlistTracks(coldPlaylistId, offset = 2000, limit = 100)
            assertEquals(100, coldPage.songs.size)
            assertEquals("Track #2000", coldPage.songs.first().name)
            assertEquals("Track #2099", coldPage.songs.last().name)
            assertEquals(2100, coldPage.total)
            assertTrue(coldPage.hasMore)

            val afterColdPage = repository.playlistTracks(coldPlaylistId, offset = 2100, limit = 100)
            assertEquals(100, afterColdPage.songs.size)
            assertEquals("Track #2100", afterColdPage.songs.first().name)
            assertEquals("Track #2199", afterColdPage.songs.last().name)
            assertEquals(2200, afterColdPage.total)
            assertFalse(afterColdPage.hasMore)
            val coldCursors = synchronized(requestedCursorsByPlaylist) {
                requestedCursorsByPlaylist[coldPlaylistId].orEmpty().toList()
            }
            assertEquals(22, coldCursors.size)
            assertEquals("c21", coldCursors.last())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun concurrentMobileRequestsPreserveMinIntervalWithoutBurst() = runBlocking {
        val server = MockWebServer()
        val realArrivalNanos = Collections.synchronizedList(mutableListOf<Long>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.requestUrl?.encodedPath == "/luna/pc/me/real") {
                    realArrivalNanos.add(System.nanoTime())
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"status_code":0,"my_info":{"id":"987654321"}}""")
            }
        }
        server.start()
        try {
            val base = server.url("/").toString()

            // 1. Deterministic virtual clock: 4 concurrent requests must produce 3 consecutive 250ms waits (no negative-elapsed burst)
            val virtualNowMs = AtomicLong(1_000L)
            val observedWaits = Collections.synchronizedList(mutableListOf<Long>())
            val pacedClient = QishuiMobileClient(
                client = noProxyClient(),
                deviceId = "1234567890123456789",
                apiBaseUrl = base,
                beatBaseUrl = base,
                passportBaseUrl = base,
                clockMs = { virtualNowMs.get() },
                minIntervalMs = 250L,
                sleepMs = { wait ->
                    observedWaits.add(wait)
                    virtualNowMs.addAndGet(wait)
                    yield()
                },
            )
            (1..4).map {
                async(Dispatchers.IO) { pacedClient.get("/luna/pc/me", "sessionid=ok") }
            }.awaitAll()
            assertEquals(listOf(250L, 250L, 250L), observedWaits.toList())
            assertEquals(1_750L, virtualNowMs.get())

            // 2. Cancelling a waiting coroutine must not burn a future slot for the next request
            val cancelNowMs = AtomicLong(5_000L)
            val cancelWaits = Collections.synchronizedList(mutableListOf<Long>())
            val sleepCalls = AtomicInteger(0)
            val secondWaiting = CompletableDeferred<Unit>()
            val neverFinish = CompletableDeferred<Unit>()
            val cancelClient = QishuiMobileClient(
                client = noProxyClient(),
                deviceId = "1234567890123456789",
                apiBaseUrl = base,
                beatBaseUrl = base,
                passportBaseUrl = base,
                clockMs = { cancelNowMs.get() },
                minIntervalMs = 250L,
                sleepMs = { wait ->
                    cancelWaits.add(wait)
                    if (sleepCalls.incrementAndGet() == 1) {
                        secondWaiting.complete(Unit)
                        neverFinish.await()
                    } else {
                        cancelNowMs.addAndGet(wait)
                    }
                },
            )
            cancelClient.get("/luna/pc/me", "sessionid=ok")
            val cancelledReq = async(Dispatchers.IO) {
                cancelClient.get("/luna/pc/me", "sessionid=ok")
            }
            secondWaiting.await()
            cancelNowMs.addAndGet(50L) // 50ms elapsed before cancellation
            cancelledReq.cancel()
            cancelledReq.join()

            cancelClient.get("/luna/pc/me", "sessionid=ok")
            assertEquals(listOf(250L, 200L), cancelWaits.toList())
            assertEquals(5_250L, cancelNowMs.get())

            // 3. Real coroutine delay under concurrent Dispatchers.IO calls maintains spacing across all 4 requests
            val realClient = QishuiMobileClient(
                client = noProxyClient(),
                deviceId = "1234567890123456789",
                apiBaseUrl = base,
                beatBaseUrl = base,
                passportBaseUrl = base,
                minIntervalMs = 60L,
            )
            (1..4).map {
                async(Dispatchers.IO) { realClient.get("/luna/pc/me/real", "sessionid=ok") }
            }.awaitAll()
            val sortedArrivals = realArrivalNanos.toList().sorted()
            assertEquals(4, sortedArrivals.size)
            val totalSpanMs = (sortedArrivals.last() - sortedArrivals.first()) / 1_000_000L
            assertTrue("Expected 4 paced requests (60ms interval) to span >= 150ms, was ${totalSpanMs}ms", totalSpanMs >= 150L)
            for (i in 1 until sortedArrivals.size) {
                val gapMs = (sortedArrivals[i] - sortedArrivals[i - 1]) / 1_000_000L
                assertTrue("Expected gap >= 35ms between request ${i - 1} and $i, was ${gapMs}ms", gapMs >= 35L)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun mobileSessionInvalidationAdvancesRevisionClearsCachesAndRejectsStaleWrites() = runBlocking {
        val recentEntered = CountDownLatch(1)
        val releaseRecent = CountDownLatch(1)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/luna/pc/me/playlist" -> MockResponse().setResponseCode(200).setBody(
                        """{"status_code":0,"has_more":false,"playlists":[{"id":"7000000000000000101","title":"我喜欢的音乐","type":1,"count_tracks":1,"owner":{"id":"987654321"}}]}""",
                    )
                    "/luna/me/collection/mixed" -> MockResponse().setResponseCode(200).setBody(
                        """{"status_info":{"status_msg":"ok"}}""",
                    )
                    "/luna/pc/playlist/detail" -> MockResponse().setResponseCode(200).setBody(
                        """{"status_code":0,"has_more":false,"playlist":{"id":"7000000000000000101","title":"我喜欢的音乐","type":1,"count_tracks":1,"owner":{"id":"987654321"}},"media_resources":[{"type":"track","entity":{"track_wrapper":{"track":{"id":"7000000000000000201","name":"Cached Liked Song","duration":200000,"artists":[{"id":"7100000000000000001","name":"Artist"}]}}}}]}""",
                    )
                    "/luna/pc/me/recently-played-media" -> {
                        recentEntered.countDown()
                        releaseRecent.await(5, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(200).setBody(
                            """{"status_code":0,"has_more":false,"media":[{"type":"track","entity":{"track_wrapper":{"track":{"id":"7000000000000000202","name":"Stale Recent Song","duration":180000,"artists":[{"id":"7100000000000000001","name":"Artist"}]}}}}]}""",
                        )
                    }
                    "/passport/token/beat/v2/" -> MockResponse().setResponseCode(200).setBody(
                        """{"data":{"error_code":401,"error_name":"session_expired","description":"expired"}}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString()
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=active_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
            val repository = QishuiMusicRepository(
                tokenStore = store,
                httpClient = noProxyClient(),
                newDeviceId = { "1234567890123456789" },
                mobileApiBaseUrl = base,
                mobileBeatBaseUrl = base,
                mobilePassportBaseUrl = base,
                mobileMinIntervalMs = 0L,
            )

            // Populate account caches (playlists, likedSongs, homeSnapshot)
            val playlists = repository.playlists()
            val liked = repository.likedSongs()
            val likedSong = liked.single()
            assertTrue(repository.isLiked(likedSong))

            val initialRevision = repository.state.value.revision
            val initialPlaylistRev = repository.playlistRevision.value
            val initialLikedPlaylistRev = repository.likedPlaylistRevision.value
            repository.cacheHome(
                QishuiHomeSnapshot(playlists = playlists, recent = liked, complete = true),
                expectedRevision = initialRevision,
            )
            assertTrue(repository.cachedHome().playlists.isNotEmpty())

            // Start an in-flight request under the old revision
            val staleRecent = async(Dispatchers.IO) {
                runCatching { repository.recent(limit = 10) }
            }
            assertTrue("In-flight recent request should start", recentEntered.await(5, TimeUnit.SECONDS))

            // Renew returns Unauthorized -> must invalidate mobile session, bump revision, and clear all account caches
            try {
                repository.renewMobileSession()
                fail("Expected Unauthorized from expired renewMobileSession")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Unauthorized, error.kind)
            }

            assertFalse(repository.state.value.mobileLoggedIn)
            assertNotNull(repository.state.value.mobileAuthorizationError)
            assertTrue(
                "Revision must advance on mobile session invalidation",
                repository.state.value.revision > initialRevision,
            )
            assertTrue(repository.playlistRevision.value > initialPlaylistRev)
            assertTrue(repository.likedPlaylistRevision.value > initialLikedPlaylistRev)
            assertEquals(QishuiHomeSnapshot(), repository.cachedHome())
            assertFalse("Liked status must be cleared on invalidation", repository.isLiked(likedSong))
            assertTrue(repository.likedState.value.isEmpty())
            assertTrue(repository.knownLikeState.value.isEmpty())

            // Stale home snapshot write under old revision must be ignored
            repository.cacheHome(
                QishuiHomeSnapshot(playlists = playlists, recent = liked, complete = true),
                expectedRevision = initialRevision,
            )
            assertEquals(QishuiHomeSnapshot(), repository.cachedHome())

            // Stale in-flight request must fail requireRevision() instead of returning expired account data
            releaseRecent.countDown()
            val recentError = staleRecent.await().exceptionOrNull() as? ApiException
            assertNotNull("In-flight request under invalidated revision must be rejected", recentError)
            assertEquals(ErrorKind.AudioSourceChanged, recentError!!.kind)

            // Subsequent likedSongs() must not serve stale likedCache
            try {
                repository.likedSongs()
                fail("Expected Unauthorized after mobile session invalidation")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Unauthorized, error.kind)
            }
        } finally {
            server.shutdown()
        }
    }
}
