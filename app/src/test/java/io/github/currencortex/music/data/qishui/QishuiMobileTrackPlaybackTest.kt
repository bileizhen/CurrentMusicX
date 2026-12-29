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
}
