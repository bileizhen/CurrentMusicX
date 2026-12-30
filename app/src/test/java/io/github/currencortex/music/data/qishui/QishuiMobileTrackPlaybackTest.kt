// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.testutil.LocalHttpRequest
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Proxy
import java.util.Base64
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies online mobile/PC single-track resolution via `POST /luna/check-update`
 * for tracks discovered outside `/luna/pc/feed/song-tab` (search, playlists, likes,
 * recent plays, artist pages, and shared links).
 */
class QishuiMobileTrackPlaybackTest {
    private class MemoryTokenStore(var value: String? = null) : TokenStore {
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

    private fun sampleCheckUpdateResponse(
        trackId: String = "7000000000000000501",
        spadeA: String,
        trackVid: String = "v10ad6e00000fullvid0000000000001",
        modelVid: String = trackVid,
        previewVid: String = "v10ad6g50000prevvid0000000000001",
        trackDurationMs: Long = 216_947L,
        modelDurationSec: Double = 216.994,
        previewStartMs: Long = 49_536L,
        previewDurationMs: Long = 30_001L,
        checkContextJson: String = """{"version":"1796627500-tag_ids","user_id":987654321,"req_time":1798566000,"vip":"svip"}""",
        hiresUrl: String = "https://v26-luna.douyinvod.com/cu_hires.m4a",
        hiresBackupUrl: String = "https://v26-luna.douyinvod.com/cu_hires_backup.m4a",
        losslessUrl: String = "https://v26-luna.douyinvod.com/cu_lossless.mp4",
        spatialUrl: String = "https://v26-luna.douyinvod.com/cu_spatial.m4a",
        highestUrl: String = "https://v26-luna.douyinvod.com/cu_highest.m4a",
        highestBackupUrl: String = "",
        previewOnlyTiers: Boolean = false,
        expireAtSec: Long = 1_900_000_000L,
    ): String {
        val highestBackupPart = if (highestBackupUrl.isNotBlank()) ""","backup_url":"$highestBackupUrl"""" else ""
        val videoList = if (previewOnlyTiers) {
            """[{"main_url":"$highestUrl"$highestBackupPart,"video_meta":{"quality":"higher","bitrate":132503,"codec_type":"aac","audio_sample_rate":44100,"size":497667},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}}]"""
        } else {
            """[
              {"main_url":"$highestUrl","video_meta":{"quality":"highest","bitrate":260271,"codec_type":"aac","audio_sample_rate":44100,"size":6337047},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
              {"main_url":"$losslessUrl","video_meta":{"quality":"lossless","bitrate":1580164,"codec_type":"flac","audio_sample_rate":44100,"size":38473639},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
              {"main_url":"$spatialUrl","video_meta":{"quality":"spatial","bitrate":324253,"codec_type":"aac","audio_sample_rate":44100,"size":7895251},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
              {"main_url":"$hiresUrl","backup_url":"$hiresBackupUrl","video_meta":{"quality":"hi_res","bitrate":322820,"codec_type":"aac","audio_sample_rate":44100,"size":7860840},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}}
            ]""".trimIndent().replace("\n", "")
        }
        val videoIdPart = if (modelVid.isNotBlank()) """"video_id":"$modelVid",""" else ""
        val videoModel = """{${videoIdPart}"video_duration":$modelDurationSec,"url_expire":$expireAtSec,"video_list":$videoList}"""
        val escapedModel = videoModel.replace("\\", "\\\\").replace("\"", "\\\"")
        val escapedContext = checkContextJson.replace("\"", "\\\"")
        val previewField = if (previewVid.isNotBlank() || previewDurationMs > 0L) {
            ""","preview":{"vid":"$previewVid","start":$previewStartMs,"duration":$previewDurationMs}"""
        } else {
            ""
        }
        return """
            {
              "status_info": {"now": 1750000000},
              "media_result": [
                {
                  "id": "$trackId",
                  "type": "track",
                  "risk_result": 0,
                  "has_update": true,
                  "entity": {
                    "track_wrapper": {
                      "track": {
                        "id": "$trackId",
                        "name": "Search Track",
                        "vid": "$trackVid",
                        "duration": $trackDurationMs$previewField,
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
    fun mobileOnlySearchOrPlaylistTrackFetchesFullVipAudioViaCheckUpdate() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<LocalHttpRequest>())
        val expectedKeyHex = "00112233445566778899aabbccddeeff"
        val expectedKeyBytes = ByteArray(16) { idx ->
            expectedKeyHex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        val spadeA = encodeTestSpadeKey(expectedKeyHex)
        val trackId = "7000000000000000501"
        val server = LocalHttpTestServer { request ->
            requests += request
            when (request.path) {
                "/luna/check-update" -> LocalHttpResponse(
                    code = 200,
                    body = sampleCheckUpdateResponse(trackId = trackId, spadeA = spadeA),
                    headers = listOf("Set-Cookie" to "sessionid=svip_cookie_rotated; Path=/"),
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val logs = Collections.synchronizedList(mutableListOf<String>())
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=svip_cookie_secret","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
            )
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
            // Simulate a search result with only a Car guest preview cached in playerInfoCache
            val guestSearchRow = Json.parseToJsonElement("""
                {"media_id":"$trackId","track_entity":{"base_info":{"id":"$trackId","name":"Search Track","duration_ms":216947},
                  "player_info":{"preview":{"duration":{"start_ms":49536,"duration_ms":30001},
                    "video_model_info":{"video_model":{"video_list":[{"main_url":"https://audio.douyinvod.com/guest_preview.m4a","video_meta":{"quality":"higher","bitrate":132000}}]}}}}}}
            """.trimIndent())
            repository.rememberPlayerInfo(guestSearchRow, repository.state.value.revision)
            val song = QishuiParsing.requiredTrack(guestSearchRow)

            val hires = repository.source(song, AudioQuality.HIRES)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, hires.source)
            assertFalse("VIP track resolved via /luna/check-update must not be marked preview", hires.preview)
            assertEquals(0L, hires.clipStartMs)
            assertEquals(216_947L, hires.durationMs)
            assertEquals(AudioQuality.HIRES.value, hires.level)
            assertEquals("https://v26-luna.douyinvod.com/cu_hires.m4a", hires.url)
            assertArrayEquals(expectedKeyBytes, repository.cencKeyFor(hires.url))

            assertEquals(1, requests.size)
            val recorded = requests.single()
            assertEquals("POST", recorded.method)
            assertEquals("/luna/check-update", recorded.path)
            assertEquals("sessionid=svip_cookie_secret", recorded.headers["cookie"])
            assertEquals(QishuiMobileClient.md5Stub(recorded.body.toByteArray(Charsets.UTF_8)), recorded.headers["x-ss-stub"])
            for (forbidden in listOf("x-argus", "x-gorgon", "x-khronos", "x-ladon", "x-perseus", "x-helios", "x-medusa")) {
                assertNull("Must not send native signature header $forbidden", recorded.headers[forbidden])
            }
            assertTrue(recorded.body.contains(trackId))
            assertTrue("Rotated cookie should be persisted", store.value!!.contains("sessionid=svip_cookie_rotated"))
            assertTrue("Cookie must never leak into logs", logs.none { "svip_cookie" in it })

            // Subsequent quality switches / probes must reuse cached mobile media with zero extra HTTP requests
            val lossless = repository.source(song, AudioQuality.LOSSLESS, refresh = true)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, lossless.source)
            assertFalse(lossless.preview)
            assertEquals("https://v26-luna.douyinvod.com/cu_lossless.mp4", lossless.url)

            val backupHires = repository.source(song, AudioQuality.HIRES, refresh = true)
            assertEquals("https://v26-luna.douyinvod.com/cu_hires_backup.m4a", backupHires.url)
            assertEquals("Expected single /luna/check-update call", 1, requests.size)
        }
    }

    @Test
    fun mobileCheckUpdateDetectsPreviewStreamByVidAndDuration() = runBlocking {
        val spadeA = encodeTestSpadeKey("11223344556677889900aabbccddeeff")
        val server = LocalHttpTestServer { request ->
            when {
                request.path == "/luna/check-update" && "7000000000000000502" in request.body -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = "7000000000000000502",
                        spadeA = spadeA,
                        trackVid = "v10ad6e00000fullvid0000000000002",
                        modelVid = "v10ad6g50000prevvid0000000000002",
                        previewVid = "v10ad6g50000prevvid0000000000002",
                        modelDurationSec = 30.047,
                        previewStartMs = 49_536L,
                        previewDurationMs = 30_001L,
                        checkContextJson = """{"version":"1798426696","user_id":987654321,"req_time":1798566090,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                request.path == "/luna/check-update" && "7000000000000000503" in request.body -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = "7000000000000000503",
                        spadeA = spadeA,
                        trackVid = "",
                        modelVid = "",
                        previewVid = "",
                        trackDurationMs = 194_783L,
                        modelDurationSec = 60.022,
                        previewStartMs = 123_648L,
                        previewDurationMs = 60_001L,
                        checkContextJson = """{"user_id":987654321,"req_time":1798566090,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=free_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"NONE","mobileMaxQuality":"highest"}""",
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

            val songByVid = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"7000000000000000502","name":"VIP Track","duration_ms":216947}}}"""),
            )
            val previewSource = repository.source(songByVid, AudioQuality.HIRES)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE_PREVIEW, previewSource.source)
            assertTrue("video_id == preview.vid must be flagged as preview", previewSource.preview)
            assertEquals(49_536L, previewSource.clipStartMs)
            assertEquals(30_001L, previewSource.durationMs)
            assertTrue("Authenticated free user must stay logged in", repository.state.value.mobileLoggedIn)

            val songByDuration = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"7000000000000000503","name":"VIP Track 2","duration_ms":194783}}}"""),
            )
            val durationPreview = repository.source(songByDuration, AudioQuality.HIRES)
            assertTrue("Short preview duration matching preview.duration must be flagged as preview", durationPreview.preview)
            assertEquals(123_648L, durationPreview.clipStartMs)
            assertEquals(60_001L, durationPreview.durationMs)
        }
    }

    @Test
    fun dualChannelPrefersCarFullTrackOverMobilePreview() = runBlocking {
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackId = "7000000000000000504"
        val server = LocalHttpTestServer { request ->
            when (request.path) {
                "/luna/check-update" -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full",
                        modelVid = "v_prev",
                        previewVid = "v_prev",
                        modelDurationSec = 30.0,
                        previewDurationMs = 30_000L,
                        checkContextJson = """{"user_id":987654321,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """
                {
                  "deviceId":"1234567890123456789",
                  "account":{
                    "accessCode":"code123","openId":"open123","ticket":"ticket123",
                    "guardKey":"key","guardCert":"cert","guardTsSign":"ts",
                    "expiresAt":4102444800000,"userId":"888888","nickname":"CarVIP",
                    "avatar":"","membership":"VIP","isVip":true
                  },
                  "mobileCookie":"sessionid=free_mobile",
                  "mobileUserId":"987654321",
                  "mobileExpiresAt":0,
                  "mobileMembership":"NONE",
                  "mobileMaxQuality":"highest"
                }
                """.trimIndent(),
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
            val carFullRow = Json.parseToJsonElement("""
                {"media_id":"$trackId","track_entity":{"base_info":{"id":"$trackId","name":"Dual Track","duration_ms":210000},
                  "player_info":{"full":{"video_model_info":{"video_model":{"video_list":[{"main_url":"https://audio.douyinvod.com/car_vip_full.flac","video_meta":{"quality":"lossless","bitrate":900000}}]}}}}}}
            """.trimIndent())
            repository.rememberPlayerInfo(carFullRow, repository.state.value.revision)
            val song = QishuiParsing.requiredTrack(carFullRow)

            val resolved = repository.source(song, AudioQuality.HIRES)
            assertEquals("qishui", resolved.source)
            assertFalse("Car full track must beat mobile preview when both channels are bound", resolved.preview)
            assertEquals("https://audio.douyinvod.com/car_vip_full.flac", resolved.url)
        }
    }

    @Test
    fun silentAuthExpiryInCheckUpdateAndFeedWithoutUserIdInvalidatesMobileSession() = runBlocking {
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackId = "7000000000000000505"
        // Real server guest/expired check_context omits both user_id and vip, keeping only version + req_time
        val expiredContext = """{"version":"1798155102-tag_ids","req_time":1798566047}"""
        val server = LocalHttpTestServer { request ->
            when (request.path) {
                "/luna/check-update" -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full",
                        modelVid = "v_prev",
                        previewVid = "v_prev",
                        modelDurationSec = 60.022,
                        previewDurationMs = 60_001L,
                        checkContextJson = expiredContext,
                        previewOnlyTiers = true,
                    ),
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=stale_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"SVIP","mobileMaxQuality":"hi_res"}""",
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
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$trackId","name":"Expired Session Track","duration_ms":194783}}}"""),
            )

            try {
                repository.source(song, AudioQuality.HIRES)
                fail("Expected Unauthorized when mobile-only session silently expires in check-update")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Unauthorized, error.kind)
                assertEquals(QishuiMobileSession.EXPIRED_MESSAGE, error.message)
            }
            assertFalse(repository.state.value.mobileLoggedIn)
            assertEquals(QishuiMobileSession.EXPIRED_MESSAGE, repository.state.value.mobileAuthorizationError)

            // Direct parser check for feed responses with version + req_time and no user_id
            val client = QishuiMobileClient(
                client = noProxyClient(),
                deviceId = "1234567890123456789",
                apiBaseUrl = base,
                beatBaseUrl = base,
                minIntervalMs = 0L,
                clockMs = { fixedNow },
            )
            val mobileRepo = QishuiMobileRepository(client, clockMs = { fixedNow })
            val feedRoot = Json.parseToJsonElement(
                """{"status_code":0,"items":[{"type":"track","entity":{"track_wrapper":{"track":{"id":"$trackId","name":"Expired Feed","duration":180000,"check_context":"{\"version\":\"1798155102\",\"req_time\":1798566047}"}}}}]}""",
            ) as JsonObject
            assertFalse(
                "Feed check_context with req_time/version and no user_id must be flagged unrecognized",
                mobileRepo.parseFeedResponse(feedRoot, fixedNow).serverRecognizedAccount,
            )
        }
    }

    @Test
    fun staleInFlightCheckUpdateDoesNotPolluteNewAccountAfterRelogin() = runBlocking {
        val checkEntered = CountDownLatch(1)
        val releaseCheck = CountDownLatch(1)
        val observedCheckCookies = Collections.synchronizedList(mutableListOf<String>())
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackId = "7000000000000000506"

        val server = LocalHttpTestServer(concurrent = true) { request ->
            val cookie = request.headers["cookie"].orEmpty()
            when (request.path) {
                "/luna/check-update" -> {
                    observedCheckCookies += cookie
                    if ("account_a" in cookie) {
                        checkEntered.countDown()
                        releaseCheck.await(5, TimeUnit.SECONDS)
                        LocalHttpResponse(
                            body = sampleCheckUpdateResponse(
                                trackId = trackId,
                                spadeA = spadeA,
                                hiresUrl = "https://v26-luna.douyinvod.com/account_a_hires.m4a",
                            ),
                            headers = listOf("Set-Cookie" to "sessionid=account_a_rotated; Path=/"),
                        )
                    } else {
                        LocalHttpResponse(
                            body = sampleCheckUpdateResponse(
                                trackId = trackId,
                                spadeA = spadeA,
                                hiresUrl = "https://v26-luna.douyinvod.com/account_b_hires.m4a",
                            ),
                        )
                    }
                }
                "/luna/pc/me" -> LocalHttpResponse(
                    body = """{"status_code":0,"my_info":{"id":"222222222","nickname":"Account B","vip_stage":"svip","is_vip":true}}""",
                )
                "/luna/commerce/v2/commerce_info" -> LocalHttpResponse(
                    body = """{"status_code":0,"benefit_base":{"quality":{"max_level":5}}}""",
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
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
                clockMs = { fixedNow },
            )
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$trackId","name":"Shared Track","duration_ms":216947}}}"""),
            )

            val staleSource = async(Dispatchers.IO) {
                runCatching { repository.source(song, AudioQuality.HIRES) }
            }
            assertTrue("Account A check-update should start", checkEntered.await(5, TimeUnit.SECONDS))

            val accountB = repository.completeMobileCookieLogin("sessionid=account_b_cookie")
            assertEquals("222222222", accountB.mobileUserId)

            releaseCheck.countDown()
            val staleError = staleSource.await().exceptionOrNull() as? ApiException
            assertNotNull("Stale check-update must be rejected after account switch", staleError)
            assertEquals(ErrorKind.AudioSourceChanged, staleError!!.kind)

            val persisted = Json.parseToJsonElement(store.value!!) as JsonObject
            assertEquals("sessionid=account_b_cookie", QishuiParsing.run { persisted.text("mobileCookie") })

            val freshSource = repository.source(song, AudioQuality.HIRES)
            assertEquals("https://v26-luna.douyinvod.com/account_b_hires.m4a", freshSource.url)
            assertEquals("sessionid=account_b_cookie", observedCheckCookies.last())
        }
    }

    @Test
    fun checkUpdateMissingEntityAndNonAuthFailureFallBackToCarWithoutInvalidatingSession() = runBlocking {
        val callCount = AtomicInteger(0)
        val server = LocalHttpTestServer { request ->
            if (request.path != "/luna/check-update") return@LocalHttpTestServer LocalHttpResponse(code = 404, body = "")
            when (callCount.incrementAndGet()) {
                1 -> LocalHttpResponse(
                    body = """{"status_info":{"now":1750000000},"media_result":[{"id":"7000000000000000507","type":"track","risk_result":0,"has_update":false}]}""",
                )
                else -> LocalHttpResponse(
                    code = 500,
                    body = """{"status_code":500,"status_info":{"status_msg":"busy"}}""",
                )
            }
        }
        server.use {
            val base = server.url("/")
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

            val track1 = "7000000000000000507"
            val carFallbackRow1 = Json.parseToJsonElement("""
                {"media_id":"$track1","track_entity":{"base_info":{"id":"$track1","name":"Missing Mobile Track"},
                  "player_info":{"full":{"video_model_info":{"video_model":{"video_list":[{"main_url":"https://audio.douyinvod.com/car_ok.m4a","video_meta":{"quality":"lossless","bitrate":800000}}]}}}}}}
            """.trimIndent())
            repository.rememberPlayerInfo(carFallbackRow1, repository.state.value.revision)
            val resolved1 = repository.source(QishuiParsing.requiredTrack(carFallbackRow1), AudioQuality.HIRES)
            assertEquals("qishui", resolved1.source)
            assertTrue("Missing track entity must not invalidate mobile session", repository.state.value.mobileLoggedIn)

            val track2 = "7000000000000000508"
            val carFallbackRow2 = Json.parseToJsonElement("""
                {"media_id":"$track2","track_entity":{"base_info":{"id":"$track2","name":"Server Error Fallback"},
                  "player_info":{"full":{"video_model_info":{"video_model":{"video_list":[{"main_url":"https://audio.douyinvod.com/car_ok_2.m4a","video_meta":{"quality":"lossless","bitrate":800000}}]}}}}}}
            """.trimIndent())
            repository.rememberPlayerInfo(carFallbackRow2, repository.state.value.revision)
            val resolved2 = repository.source(QishuiParsing.requiredTrack(carFallbackRow2), AudioQuality.HIRES)
            assertEquals("qishui", resolved2.source)
            assertEquals("https://audio.douyinvod.com/car_ok_2.m4a", resolved2.url)
            assertTrue("Non-auth check-update failure must not invalidate mobile session", repository.state.value.mobileLoggedIn)
        }
    }

    @Test
    fun mobileOnlyRefreshPreservesCachedPreviewWhenCheckUpdateFailsTemporarily() = runBlocking {
        val keyHex = "00112233445566778899aabbccddeeff"
        val keyBytes = ByteArray(16) { idx ->
            keyHex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        val spadeA = encodeTestSpadeKey(keyHex)
        val trackId = "7000000000000000509"
        val callCount = AtomicInteger(0)
        val server = LocalHttpTestServer { request ->
            if (request.path != "/luna/check-update") return@LocalHttpTestServer LocalHttpResponse(code = 404, body = "")
            when (callCount.incrementAndGet()) {
                1 -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full_509",
                        modelVid = "v_prev_509",
                        previewVid = "v_prev_509",
                        modelDurationSec = 30.0,
                        previewStartMs = 42_000L,
                        previewDurationMs = 30_000L,
                        checkContextJson = """{"user_id":987654321,"req_time":1798566090,"vip":"free"}""",
                        highestUrl = "https://v26-luna.douyinvod.com/prev_main.m4a",
                        highestBackupUrl = "https://v26-luna.douyinvod.com/prev_backup.m4a",
                        previewOnlyTiers = true,
                    ),
                )
                2 -> LocalHttpResponse(
                    code = 500,
                    body = """{"status_code":500,"status_info":{"status_msg":"temporary failure"}}""",
                )
                else -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full_509",
                        modelVid = "v_full_509",
                        previewVid = "v_prev_509",
                        checkContextJson = """{"user_id":987654321,"req_time":1798566100,"vip":"svip"}""",
                        hiresUrl = "https://v26-luna.douyinvod.com/upgraded_hires.m4a",
                        hiresBackupUrl = "https://v26-luna.douyinvod.com/upgraded_hires_backup.m4a",
                    ),
                )
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=free_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"NONE","mobileMaxQuality":"highest"}""",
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
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$trackId","name":"Preview Refresh Track","duration_ms":216947}}}"""),
            )

            // 1. Initial lookup caches a valid mobile preview.
            val initial = repository.source(song, AudioQuality.HIRES)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE_PREVIEW, initial.source)
            assertTrue(initial.preview)
            assertEquals("https://v26-luna.douyinvod.com/prev_main.m4a", initial.url)

            // 2. Refresh attempts /luna/check-update; on temporary 500 failure, falls back to the still-valid cached preview.
            val fallback = repository.source(song, AudioQuality.HIRES, refresh = true)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE_PREVIEW, fallback.source)
            assertTrue(fallback.preview)
            assertEquals(42_000L, fallback.clipStartMs)
            assertEquals("https://v26-luna.douyinvod.com/prev_backup.m4a", fallback.url)
            assertArrayEquals(keyBytes, repository.cencKeyFor(fallback.url))
            assertTrue("Temporary refresh failure must not invalidate mobile session", repository.state.value.mobileLoggedIn)

            // 3. Subsequent refresh succeeds once full VIP playback becomes available.
            val upgraded = repository.source(song, AudioQuality.HIRES, refresh = true)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, upgraded.source)
            assertFalse(upgraded.preview)
            assertEquals("https://v26-luna.douyinvod.com/upgraded_hires_backup.m4a", upgraded.url)
            assertEquals(3, callCount.get())
        }
    }

    @Test
    fun mobileOnlyRefreshDoesNotReuseCachedPreviewWhenSessionSilentlyExpires() = runBlocking {
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackId = "7000000000000000510"
        val callCount = AtomicInteger(0)
        val server = LocalHttpTestServer { request ->
            if (request.path != "/luna/check-update") return@LocalHttpTestServer LocalHttpResponse(code = 404, body = "")
            when (callCount.incrementAndGet()) {
                1 -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full_510",
                        modelVid = "v_prev_510",
                        previewVid = "v_prev_510",
                        modelDurationSec = 30.0,
                        previewDurationMs = 30_000L,
                        checkContextJson = """{"user_id":987654321,"req_time":1798566090,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                else -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full_510",
                        modelVid = "v_prev_510",
                        previewVid = "v_prev_510",
                        modelDurationSec = 30.0,
                        previewDurationMs = 30_000L,
                        checkContextJson = """{"version":"1798155102","req_time":1798566190}""",
                        previewOnlyTiers = true,
                    ),
                )
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=expiring_cookie","mobileUserId":"987654321","mobileExpiresAt":0,"mobileMembership":"NONE","mobileMaxQuality":"highest"}""",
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
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$trackId","name":"Expiring Preview Track","duration_ms":216947}}}"""),
            )

            val initial = repository.source(song, AudioQuality.HIRES)
            assertTrue(initial.preview)

            try {
                repository.source(song, AudioQuality.HIRES, refresh = true)
                fail("Expected Unauthorized when refresh discovers expired mobile session")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Unauthorized, error.kind)
                assertEquals(QishuiMobileSession.EXPIRED_MESSAGE, error.message)
            }
            assertFalse(repository.state.value.mobileLoggedIn)
        }
    }

    private fun LocalHttpRequest.param(name: String): String? = queryParams[name]?.firstOrNull()

    private fun sampleLikedFeedPage(
        tracks: List<String>,
        hasMore: Boolean = false,
        serverSessionId: String = "ss-liked-1",
        feedSessionId: Long = 8526856706050L,
    ): String = """
        {
          "status_info": {"now": 1750000000},
          "has_more": $hasMore,
          "server_session_id": "$serverSessionId",
          "feed_session_id": $feedSessionId,
          "items": [${tracks.joinToString(",")}]
        }
    """.trimIndent()

    private fun sampleLikedFeedTrackItem(
        trackId: String,
        name: String,
        spadeA: String,
        full: Boolean,
        onlyVipPlayable: Boolean = true,
        trackDurationMs: Long = 184_518L,
        previewStartMs: Long = 81_984L,
        previewDurationMs: Long = 29_002L,
        hiresUrl: String = "https://v26-luna.douyinvod.com/liked_${trackId}_hires.m4a",
        previewUrl: String = "https://v26-luna.douyinvod.com/liked_${trackId}_prev.m4a",
        checkContextJson: String = """{"version":"1798613890","user_id":1577113469327123,"req_time":1798645733,"vip":"free"}""",
        expireAtSec: Long = 1_900_000_000L,
    ): String {
        val trackVid = "v_full_$trackId"
        val prevVid = "v_prev_$trackId"
        val modelVid = if (full) trackVid else prevVid
        val modelDurationSec = if (full) trackDurationMs / 1000.0 else previewDurationMs / 1000.0
        val videoList = if (full) {
            """[
              {"main_url":"$previewUrl","video_meta":{"quality":"higher","bitrate":132000,"codec_type":"aac","audio_sample_rate":44100,"size":3000000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}},
              {"main_url":"$hiresUrl","video_meta":{"quality":"hi_res","bitrate":2100000,"codec_type":"flac","audio_sample_rate":96000,"size":42000000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}}
            ]""".trimIndent().replace("\n", "")
        } else {
            """[{"main_url":"$previewUrl","video_meta":{"quality":"higher","bitrate":132000,"codec_type":"aac","audio_sample_rate":44100,"size":480000},"encrypt_info":{"encrypt":true,"encryption_method":"cenc-aes-ctr","spade_a":"$spadeA"}}]"""
        }
        val videoModel = """{"video_id":"$modelVid","video_duration":$modelDurationSec,"url_expire":$expireAtSec,"video_list":$videoList}"""
        val escapedModel = videoModel.replace("\\", "\\\\").replace("\"", "\\\"")
        val escapedContext = checkContextJson.replace("\"", "\\\"")
        return """
            {
              "type": "track",
              "entity": {
                "track_wrapper": {
                  "track": {
                    "id": "$trackId",
                    "name": "$name",
                    "vid": "$trackVid",
                    "duration": $trackDurationMs,
                    "label_info": {"only_vip_playable": $onlyVipPlayable},
                    "preview": {"vid": "$prevVid", "start": $previewStartMs, "duration": $previewDurationMs},
                    "check_context": "$escapedContext",
                    "player_info": {
                      "expire_at": $expireAtSec,
                      "video_model": "$escapedModel"
                    }
                  }
                }
              }
            }
        """.trimIndent()
    }

    @Test
    fun freeVipLikedTrackUpgradesPreviewViaAndroidLikedFeedAndCachesBatch() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<LocalHttpRequest>())
        val keyHex = "00112233445566778899aabbccddeeff"
        val expectedKeyBytes = ByteArray(16) { idx ->
            keyHex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        val spadeA = encodeTestSpadeKey(keyHex)
        val track1 = "7536402895756101633"
        val track2 = "7652553663638980634"
        val server = LocalHttpTestServer { request ->
            requests += request
            when (request.path) {
                "/luna/check-update" -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = track1,
                        spadeA = spadeA,
                        trackVid = "v_full_$track1",
                        modelVid = "v_prev_$track1",
                        previewVid = "v_prev_$track1",
                        trackDurationMs = 184_518L,
                        modelDurationSec = 29.002,
                        previewStartMs = 81_984L,
                        previewDurationMs = 29_002L,
                        checkContextJson = """{"user_id":1577113469327123,"req_time":1798645733,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                "/luna/feed/playlist-media" -> LocalHttpResponse(
                    body = sampleLikedFeedPage(
                        tracks = listOf(
                            sampleLikedFeedTrackItem(trackId = track1, name = "Last Shot", spadeA = spadeA, full = true),
                            sampleLikedFeedTrackItem(trackId = track2, name = "Sions De Natal", spadeA = spadeA, full = true, trackDurationMs = 129_569L),
                        ),
                        hasMore = false,
                    ),
                    headers = listOf("Set-Cookie" to "sessionid=free_vip_rotated_secret; Path=/"),
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val logs = Collections.synchronizedList(mutableListOf<String>())
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=free_vip_cookie_secret","mobileUserId":"1577113469327123","mobileExpiresAt":0,"mobileMembership":"MEMBER","mobileMaxQuality":"highest"}""",
            )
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
            val song1 = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$track1","name":"Last Shot","duration_ms":184518}}}"""),
            )
            val song2 = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$track2","name":"Sions De Natal","duration_ms":129569}}}"""),
            )

            val resolved1 = repository.source(song1, AudioQuality.HIRES)
            assertEquals(QishuiMobileRepository.SOURCE_MOBILE, resolved1.source)
            assertFalse("Free-VIP liked track must upgrade from preview to full audio", resolved1.preview)
            assertEquals(0L, resolved1.clipStartMs)
            assertEquals(184_518L, resolved1.durationMs)
            assertEquals(AudioQuality.HIRES.value, resolved1.level)
            assertEquals("https://v26-luna.douyinvod.com/liked_${track1}_hires.m4a", resolved1.url)
            assertArrayEquals(expectedKeyBytes, repository.cencKeyFor(resolved1.url))

            val likedReq = requests.single { it.path == "/luna/feed/playlist-media" }
            assertEquals(QishuiMobileClient.ANDROID_AID, likedReq.param("aid"))
            assertEquals(QishuiMobileClient.ANDROID_APP_NAME, likedReq.param("app_name"))
            assertEquals(QishuiMobileClient.ANDROID_VERSION_CODE, likedReq.param("version_code"))
            assertEquals(QishuiMobileClient.ANDROID_VERSION_NAME, likedReq.param("version_name"))
            assertEquals(QishuiMobileClient.ANDROID_DEVICE_PLATFORM, likedReq.param("device_platform"))
            assertEquals(QishuiMobileClient.ANDROID_CHANNEL, likedReq.param("channel"))
            for (forbidden in listOf("x-argus", "x-gorgon", "x-khronos", "x-ladon", "x-perseus", "x-helios", "x-medusa")) {
                assertNull("Must not send signature header $forbidden", likedReq.headers[forbidden])
            }
            assertTrue("Rotated cookie must be persisted", store.value!!.contains("sessionid=free_vip_rotated_secret"))
            assertTrue("Cookie must never leak into logs", logs.none { "free_vip_cookie_secret" in it || "free_vip_rotated_secret" in it })

            // Sibling liked track returned in the same batch must hit cache directly with zero extra HTTP requests
            val countBeforeSong2 = requests.size
            val resolved2 = repository.source(song2, AudioQuality.HIRES)
            assertFalse(resolved2.preview)
            assertEquals("https://v26-luna.douyinvod.com/liked_${track2}_hires.m4a", resolved2.url)
            assertEquals(countBeforeSong2, requests.size)
        }
    }

    @Test
    fun freeVipLikedTrackPaginatesWithPlayedMediaAndSessionIds() = runBlocking {
        val likedRequests = Collections.synchronizedList(mutableListOf<LocalHttpRequest>())
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackA = "7000000000000000601"
        val trackB = "7000000000000000602"
        val targetTrack = "7000000000000000603"
        val server = LocalHttpTestServer { request ->
            when (request.path) {
                "/luna/check-update" -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = targetTrack,
                        spadeA = spadeA,
                        trackVid = "v_full_$targetTrack",
                        modelVid = "v_prev_$targetTrack",
                        previewVid = "v_prev_$targetTrack",
                        modelDurationSec = 30.0,
                        previewDurationMs = 30_000L,
                        checkContextJson = """{"user_id":1577113469327123,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                "/luna/feed/playlist-media" -> {
                    likedRequests += request
                    if (likedRequests.size == 1) {
                        LocalHttpResponse(
                            body = sampleLikedFeedPage(
                                tracks = listOf(
                                    sampleLikedFeedTrackItem(trackId = trackA, name = "Track A", spadeA = spadeA, full = true),
                                    sampleLikedFeedTrackItem(trackId = trackB, name = "Track B", spadeA = spadeA, full = true),
                                ),
                                hasMore = true,
                                serverSessionId = "ss-page-1",
                                feedSessionId = 9001L,
                            ),
                        )
                    } else {
                        LocalHttpResponse(
                            body = sampleLikedFeedPage(
                                tracks = listOf(
                                    sampleLikedFeedTrackItem(trackId = targetTrack, name = "Track C", spadeA = spadeA, full = true),
                                ),
                                hasMore = true,
                                serverSessionId = "ss-page-2",
                                feedSessionId = 9001L,
                            ),
                        )
                    }
                }
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=free_vip_cookie","mobileUserId":"1577113469327123","mobileExpiresAt":0,"mobileMembership":"MEMBER","mobileMaxQuality":"highest"}""",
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
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$targetTrack","name":"Track C","duration_ms":184518}}}"""),
            )

            val resolved = repository.source(song, AudioQuality.HIRES)
            assertFalse(resolved.preview)
            assertEquals("https://v26-luna.douyinvod.com/liked_${targetTrack}_hires.m4a", resolved.url)
            assertEquals("Must stop paginating immediately once target track is resolved", 2, likedRequests.size)
            val page2Body = likedRequests[1].body
            assertTrue("Page 2 must echo server_session_id", page2Body.contains(""""server_session_id":"ss-page-1""""))
            assertTrue("Page 2 must echo feed_session_id", page2Body.contains(""""feed_session_id":9001"""))
            assertTrue("Page 2 must pass played_media with media_id for track A", page2Body.contains(""""media_id":"$trackA""""))
            assertTrue("Page 2 must pass played_media with media_id for track B", page2Body.contains(""""media_id":"$trackB""""))
        }
    }

    @Test
    fun freeVipLikedFeedFallsBackToAndroidWebAndPcRetriesOn1000006() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<LocalHttpRequest>())
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackId = "7000000000000000604"
        val server = LocalHttpTestServer { request ->
            requests += request
            when {
                request.path == "/luna/check-update" && request.param("device_platform") == "windows" ->
                    LocalHttpResponse(body = """{"status_code":1000006,"status_info":{"status_msg":"ERR_REQUEST_FORBIDDEN"}}""")
                request.path == "/luna/check-update" && request.param("device_platform") == "web" ->
                    LocalHttpResponse(
                        body = sampleCheckUpdateResponse(
                            trackId = trackId,
                            spadeA = spadeA,
                            trackVid = "v_full_$trackId",
                            modelVid = "v_prev_$trackId",
                            previewVid = "v_prev_$trackId",
                            modelDurationSec = 30.0,
                            previewDurationMs = 30_000L,
                            checkContextJson = """{"user_id":1577113469327123,"vip":"free"}""",
                            previewOnlyTiers = true,
                        ),
                    )
                request.path == "/luna/feed/playlist-media" && request.param("device_platform") == "android" ->
                    LocalHttpResponse(body = """{"status_code":1000006,"status_info":{"status_msg":"ERR_REQUEST_FORBIDDEN"}}""")
                request.path == "/luna/feed/playlist-media" && request.param("device_platform") == "web" ->
                    LocalHttpResponse(
                        body = sampleLikedFeedPage(
                            tracks = listOf(sampleLikedFeedTrackItem(trackId = trackId, name = "Web Fallback Track", spadeA = spadeA, full = true)),
                            hasMore = false,
                        ),
                    )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=android_origin_cookie","mobileUserId":"1577113469327123","mobileExpiresAt":0,"mobileMembership":"MEMBER","mobileMaxQuality":"highest"}""",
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
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$trackId","name":"Web Fallback Track","duration_ms":184518}}}"""),
            )

            val resolved = repository.source(song, AudioQuality.HIRES)
            assertFalse("Fallback via PC_WEB + ANDROID_WEB must resolve full audio", resolved.preview)
            assertEquals("https://v26-luna.douyinvod.com/liked_${trackId}_hires.m4a", resolved.url)
            assertTrue("Session must remain active after 1000006 platform fallback", repository.state.value.mobileLoggedIn)
            assertEquals(
                listOf(
                    "/luna/check-update:386088:windows",
                    "/luna/check-update:386088:web",
                    "/luna/feed/playlist-media:8478:android",
                    "/luna/feed/playlist-media:8478:web",
                ),
                requests.map { "${it.path}:${it.param("aid")}:${it.param("device_platform")}" },
            )
        }
    }

    @Test
    fun feedSongTabUsesAndroidAid8478AndFallsBackToPcOnRiskControl() = runBlocking {
        val requests = Collections.synchronizedList(mutableListOf<LocalHttpRequest>())
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackAndroid = "7000000000000000605"
        val trackPc = "7000000000000000606"
        var blockAndroid = false
        val server = LocalHttpTestServer { request ->
            requests += request
            when {
                request.path == "/luna/feed/song-tab" && !blockAndroid -> LocalHttpResponse(
                    body = sampleLikedFeedPage(
                        tracks = listOf(sampleLikedFeedTrackItem(trackId = trackAndroid, name = "Android Feed VIP", spadeA = spadeA, full = true)),
                    ),
                )
                request.path == "/luna/feed/song-tab" && blockAndroid -> LocalHttpResponse(
                    body = """{"status_code":1000062,"status_info":{"status_msg":"risk"}}""",
                )
                request.path == "/luna/pc/feed/song-tab" -> LocalHttpResponse(
                    body = sampleLikedFeedPage(
                        tracks = listOf(sampleLikedFeedTrackItem(trackId = trackPc, name = "PC Feed Fallback", spadeA = spadeA, full = true)),
                    ),
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=feed_cookie","mobileUserId":"1577113469327123","mobileExpiresAt":0,"mobileMembership":"MEMBER","mobileMaxQuality":"highest"}""",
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

            val androidSongs = repository.personalFm(limit = 6)
            assertEquals(1, androidSongs.size)
            assertEquals(trackAndroid, androidSongs.single().qishui?.id)
            val firstSource = repository.source(androidSongs.single(), AudioQuality.HIRES)
            assertFalse(firstSource.preview)
            assertEquals(QishuiMobileClient.ANDROID_AID, requests.single().param("aid"))

            blockAndroid = true
            requests.clear()
            val fallbackSongs = repository.personalFm(limit = 6)
            assertEquals(1, fallbackSongs.size)
            assertEquals(trackPc, fallbackSongs.single().qishui?.id)
            assertEquals(
                listOf(
                    "/luna/feed/song-tab:8478:android",
                    "/luna/feed/song-tab:8478:web",
                    "/luna/pc/feed/song-tab:386088:windows",
                ),
                requests.map { "${it.path}:${it.param("aid")}:${it.param("device_platform")}" },
            )
        }
    }

    @Test
    fun genuineFreeAccountStopsLikedFeedAfterPage1AndRespectsCooldown() = runBlocking {
        val likedCalls = AtomicInteger(0)
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val track1 = "7000000000000000607"
        val track2 = "7000000000000000608"
        val server = LocalHttpTestServer { request ->
            when (request.path) {
                "/luna/check-update" -> {
                    val tid = if (track2 in request.body) track2 else track1
                    LocalHttpResponse(
                        body = sampleCheckUpdateResponse(
                            trackId = tid,
                            spadeA = spadeA,
                            trackVid = "v_full_$tid",
                            modelVid = "v_prev_$tid",
                            previewVid = "v_prev_$tid",
                            modelDurationSec = 30.0,
                            previewDurationMs = 30_000L,
                            checkContextJson = """{"user_id":1577113469327123,"vip":"free"}""",
                            previewOnlyTiers = true,
                        ),
                    )
                }
                "/luna/feed/playlist-media" -> {
                    likedCalls.incrementAndGet()
                    LocalHttpResponse(
                        body = sampleLikedFeedPage(
                            tracks = listOf(
                                sampleLikedFeedTrackItem(trackId = "7000000000000000699", name = "Other VIP", spadeA = spadeA, full = false, onlyVipPlayable = true),
                            ),
                            hasMore = true,
                        ),
                    )
                }
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=true_free_cookie","mobileUserId":"1577113469327123","mobileExpiresAt":0,"mobileMembership":"NONE","mobileMaxQuality":"highest"}""",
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
            val song1 = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$track1","name":"Free Track 1","duration_ms":184518}}}"""),
            )
            val song2 = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$track2","name":"Free Track 2","duration_ms":184518}}}"""),
            )

            assertTrue(repository.source(song1, AudioQuality.HIRES).preview)
            assertEquals("Must stop after page 1 when VIP tracks on aid=8478 are still preview-only", 1, likedCalls.get())

            assertTrue(repository.source(song2, AudioQuality.HIRES).preview)
            assertEquals("Must skip liked-feed scan during cooldown", 1, likedCalls.get())
            assertTrue(repository.state.value.mobileLoggedIn)
        }
    }

    @Test
    fun verifyMobileSessionEntitlementUpgradeClearsStalePreviewCacheAndPreventsDowngrade() = runBlocking {
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackId = "7000000000000000609"
        var freeVipActive = false
        val futureSec = 1_800_000_000L
        val server = LocalHttpTestServer { request ->
            when (request.path) {
                "/luna/pc/me" -> LocalHttpResponse(
                    body = """{"status_code":0,"my_info":{"id":"1577113469327123","nickname":"FreeVipUser","vip_stage":"free","is_vip":false}}""",
                )
                "/luna/commerce/v2/commerce_info" -> LocalHttpResponse(
                    body = if (freeVipActive) {
                        """{"status_code":0,"benefit_base":{"play_track":{"expire_time":$futureSec},"quality":{"max_level":3}},"incentive":{"available":true,"expire_time":$futureSec}}"""
                    } else {
                        """{"status_code":0,"benefit_base":{"quality":{"max_level":3}},"incentive":{"available":false,"expire_time":0}}"""
                    },
                )
                "/luna/check-update" -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full_$trackId",
                        modelVid = "v_prev_$trackId",
                        previewVid = "v_prev_$trackId",
                        modelDurationSec = 30.0,
                        previewDurationMs = 30_000L,
                        checkContextJson = """{"user_id":1577113469327123,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                "/luna/feed/playlist-media" -> LocalHttpResponse(
                    body = sampleLikedFeedPage(
                        tracks = listOf(sampleLikedFeedTrackItem(trackId = trackId, name = "Upgraded VIP", spadeA = spadeA, full = freeVipActive)),
                        hasMore = false,
                    ),
                )
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            val store = MemoryTokenStore(
                """{"deviceId":"1234567890123456789","mobileCookie":"sessionid=upgrade_cookie","mobileUserId":"1577113469327123","mobileExpiresAt":0,"mobileMembership":"NONE","mobileMaxQuality":"highest"}""",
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
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$trackId","name":"Upgraded VIP","duration_ms":184518}}}"""),
            )

            // 1. Before unlocking free VIP: returns preview and caches it.
            assertTrue(repository.source(song, AudioQuality.HIRES).preview)

            // 2. User unlocks free VIP and verifies session -> membership becomes MEMBER and stale preview cache + cooldown clear.
            freeVipActive = true
            val verified = repository.verifyMobileSession()
            assertEquals(QishuiMembership.MEMBER, verified.mobileMembership)

            // 3. Next source() call (even with refresh = false) upgrades to full audio!
            val upgraded = repository.source(song, AudioQuality.HIRES, refresh = false)
            assertFalse("After entitlement upgrade, source must resolve full audio instead of stale cached preview", upgraded.preview)
            assertEquals("https://v26-luna.douyinvod.com/liked_${trackId}_hires.m4a", upgraded.url)

            // 4. Subsequent check-update preview must never downgrade the unexpired full cache entry.
            val mobileClient = QishuiMobileClient(
                client = noProxyClient(),
                deviceId = "1234567890123456789",
                apiBaseUrl = base,
                beatBaseUrl = base,
                minIntervalMs = 0L,
                clockMs = { fixedNow },
            )
            val mobileRepo = QishuiMobileRepository(mobileClient, clockMs = { fixedNow })
            mobileRepo.fetchLikedTrackMedia("sessionid=upgrade_cookie", 1L, trackId)
            mobileRepo.fetchTrackMedia("sessionid=upgrade_cookie", 1L, trackId)
            assertFalse(
                "Preview response must not overwrite unexpired full media in cache",
                mobileRepo.cachedMedia(trackId, 1L)!!.preview,
            )
        }
    }

    @Test
    fun dualChannelDifferentAccountsDoesNotSkipMobileLikedFeedUpgradeOnCarNegativeLike() = runBlocking {
        val spadeA = encodeTestSpadeKey("00112233445566778899aabbccddeeff")
        val trackId = "7000000000000000610"
        val likedFeedCalls = AtomicInteger(0)
        val server = LocalHttpTestServer { request ->
            when (request.path) {
                "/luna/check-update" -> LocalHttpResponse(
                    body = sampleCheckUpdateResponse(
                        trackId = trackId,
                        spadeA = spadeA,
                        trackVid = "v_full_$trackId",
                        modelVid = "v_prev_$trackId",
                        previewVid = "v_prev_$trackId",
                        modelDurationSec = 30.0,
                        previewDurationMs = 30_000L,
                        checkContextJson = """{"user_id":1577113469327123,"vip":"free"}""",
                        previewOnlyTiers = true,
                    ),
                )
                "/luna/feed/playlist-media" -> {
                    likedFeedCalls.incrementAndGet()
                    LocalHttpResponse(
                        body = sampleLikedFeedPage(
                            tracks = listOf(sampleLikedFeedTrackItem(trackId = trackId, name = "Mobile Liked VIP", spadeA = spadeA, full = true)),
                            hasMore = false,
                        ),
                    )
                }
                else -> LocalHttpResponse(code = 404, body = "")
            }
        }
        server.use {
            val base = server.url("/")
            val fixedNow = 1_750_000_000_000L
            // Car account (888888) differs from Mobile account (1577113469327123).
            val store = MemoryTokenStore(
                """
                {
                  "deviceId":"1234567890123456789",
                  "account":{
                    "accessCode":"code123","openId":"open123","ticket":"ticket123",
                    "guardKey":"key","guardCert":"cert","guardTsSign":"ts",
                    "expiresAt":4102444800000,"userId":"888888","nickname":"CarUser",
                    "avatar":"","membership":"NONE","isVip":false
                  },
                  "mobileCookie":"sessionid=free_vip_mobile",
                  "mobileUserId":"1577113469327123",
                  "mobileExpiresAt":0,
                  "mobileMembership":"MEMBER",
                  "mobileMaxQuality":"highest"
                }
                """.trimIndent(),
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
            val song = QishuiParsing.requiredTrack(
                Json.parseToJsonElement("""{"track_entity":{"base_info":{"id":"$trackId","name":"Mobile Liked VIP","duration_ms":184518}}}"""),
            )
            // Simulate car account having evaluated like state as "not liked" for this song.
            val knownField = QishuiMusicRepository::class.java.getDeclaredField("mutableKnownLikes").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (knownField.get(repository) as kotlinx.coroutines.flow.MutableStateFlow<Set<Long>>).value = setOf(song.id)

            val resolved = repository.source(song, AudioQuality.HIRES)
            assertEquals("Mobile liked feed must not be skipped by a different car account's negative like", 1, likedFeedCalls.get())
            assertFalse(resolved.preview)
            assertEquals("https://v26-luna.douyinvod.com/liked_${trackId}_hires.m4a", resolved.url)
        }
    }
}
