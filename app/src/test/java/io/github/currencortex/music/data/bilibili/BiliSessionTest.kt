// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.core.alt.BiliPlayback
import io.github.currencortex.music.core.alt.BiliSessionStore
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.core.storage.isLyrics
import io.github.currencortex.music.feature.bilibili.biliAccountIdentifier
import io.github.currencortex.music.feature.bilibili.biliVipLabel
import io.github.currencortex.music.feature.bilibili.buildBiliGeetestHtml
import io.github.currencortex.music.feature.bilibili.formatBiliAmount
import io.github.currencortex.music.feature.bilibili.formatBiliExpiryDate
import io.github.currencortex.music.feature.bilibili.isAllowedGeetestHost
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher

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

    @Test fun metadataUpdatesDoNotInvalidatePendingRelogin() {
        assertTrue(store.login(0, cookies, account))
        val pendingRelogin = store.revision.value
        val profileRevBefore = store.profileRevision.value

        assertTrue(store.refreshProfile(pendingRelogin, account.copy(level = 5, vipStatus = 1, vipType = 2)))
        assertEquals(pendingRelogin, store.revision.value)
        assertTrue(store.profileRevision.value > profileRevBefore)
        val profileRevAfterRefresh = store.profileRevision.value

        assertTrue(store.markExpired(store.revision.value))
        assertTrue(store.expired)
        assertEquals(pendingRelogin, store.revision.value)
        assertTrue(store.profileRevision.value > profileRevAfterRefresh)

        val relogged = account.copy(mid = 99L, uname = "Relogged")
        assertTrue(store.login(pendingRelogin, mapOf("SESSDATA" to "fresh"), relogged))
        assertFalse(store.expired)
        assertEquals(relogged, store.profile)
        assertTrue(store.revision.value > pendingRelogin)

        // A second stale login from before the completed re-login must still be rejected.
        assertFalse(store.login(pendingRelogin, mapOf("SESSDATA" to "stale"), account))

        // Logout still invalidates any login started before clear().
        val beforeLogout = store.revision.value
        store.clear()
        assertTrue(store.revision.value > beforeLogout)
        assertFalse(store.login(beforeLogout, mapOf("SESSDATA" to "after-clear"), relogged))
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

    @Test fun navProfileParsingExtractsVipCoinsExpAndExpiredStates() {
        val vipBody = """{"code":0,"data":{
            "isLogin":true,"mid":123456,"uname":"bileizhen1672",
            "face":"http://i0.hdslb.com/bfs/face/avatar.jpg",
            "level_info":{"current_level":6,"current_exp":35000,"next_exp":"--"},
            "money":128.5,"vipStatus":1,"vipType":2,"vipDueDate":1798675200000,
            "vip_label":{"text":"年度大会员"},
            "wallet":{"bcoin_balance":5.0}
        }}"""
        val valid = BiliAuth.parseProfileCheck(vipBody) as BiliAuth.ProfileCheck.Valid
        val profile = valid.profile
        assertEquals("bileizhen1672", profile.uname)
        assertEquals("https://i0.hdslb.com/bfs/face/avatar.jpg", profile.face)
        assertEquals(6, profile.level)
        assertEquals(123456L, profile.mid)
        assertTrue(profile.isVip)
        assertEquals("年度大会员", profile.vipLabel)
        assertEquals(1798675200000L, profile.vipDueDate)
        assertEquals(128.5, profile.coins, 0.001)
        assertEquals(5.0, profile.bcoinBalance, 0.001)
        assertEquals(35000, profile.currentExp)
        assertEquals(0, profile.nextExp)
        assertTrue(profile.synced)

        assertEquals("UID 123456 · Lv6", biliAccountIdentifier(profile))
        assertEquals("年度大会员", biliVipLabel(profile, "大会员", "年度大会员"))
        assertNotNull(formatBiliExpiryDate(profile.vipDueDate))
        assertNull(formatBiliExpiryDate(0L))
        assertEquals("128.5", formatBiliAmount(128.5))
        assertEquals("5", formatBiliAmount(5.0))
        assertEquals("0", formatBiliAmount(0.0))

        assertTrue(BiliAuth.parseProfileCheck("""{"code":-101,"message":"账号未登录"}""") is BiliAuth.ProfileCheck.Expired)
        assertTrue(BiliAuth.parseProfileCheck("""{"code":0,"data":{"isLogin":false}}""") is BiliAuth.ProfileCheck.Expired)
        assertTrue(BiliAuth.parseProfileCheck("""{"code":-412,"message":"风控"}""") is BiliAuth.ProfileCheck.Error)
    }

    @Test fun sessionPersistsRichProfileAndVipChangesAudioIdentity() {
        val normal = BiliAuth.Profile("User", "http://i0.hdslb.com/a.jpg", 5, 42L, vipStatus = 0, vipType = 0, coins = 10.0, synced = true)
        assertTrue(store.login(0, cookies, normal))
        val normalIdentity = store.audioIdentity
        assertFalse(store.expired)

        assertTrue(store.markExpired(store.revision.value))
        assertTrue(store.expired)
        assertTrue(BiliSessionStore(storage).expired)

        val vip = normal.copy(vipStatus = 1, vipType = 2, vipLabel = "年度大会员", vipDueDate = 1798675200000L, coins = 12.5)
        assertTrue(store.refreshProfile(store.revision.value, vip))
        assertFalse(store.expired)
        assertNotEquals(normalIdentity, store.audioIdentity)

        val restored = BiliSessionStore(storage)
        assertEquals(vip.copy(face = "https://i0.hdslb.com/a.jpg"), restored.profile)
        assertFalse(restored.expired)
        assertTrue(restored.mediaHeaders("https://upos.bilivideo.net/audio.m4s".toHttpUrl()).containsKey("Cookie"))
    }

    @Test fun parseSpiCaptchaAndPasswordKeyAndEncryptWithRsa() {
        val spi = BiliAuth.parseSpiCookies("""{"code":0,"data":{"b_3":"B3-VALUE","b_4":"B4-VALUE"}}""")
        assertEquals(mapOf("buvid3" to "B3-VALUE", "buvid4" to "B4-VALUE"), spi)

        val captcha = BiliAuth.parseCaptchaChallenge(
            """{"code":0,"data":{"type":"geetest","token":"tok-1","geetest":{"gt":"gt-1","challenge":"ch-1"}}}""",
            spi,
        )
        assertNotNull(captcha)
        assertEquals("tok-1", captcha!!.token)
        assertEquals("gt-1", captcha.gt)
        assertEquals("ch-1", captcha.challenge)
        assertEquals("B3-VALUE", captcha.cookies["buvid3"])
        assertNull(BiliAuth.parseCaptchaChallenge("""{"code":-400,"data":{}}"""))

        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        val pem = "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keyPair.public.encoded) +
            "\n-----END PUBLIC KEY-----"
        val keyJson = """{"code":0,"data":{"hash":"abc123","key":${kotlinx.serialization.json.JsonPrimitive(pem)}}}"""
        val key = BiliAuth.parsePasswordKey(keyJson)
        assertNotNull(key)
        assertEquals("abc123", key!!.hash)

        val encrypted = BiliAuth.encryptPassword("p@ssw0rd!", key.hash, key.publicKeyPem)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.DECRYPT_MODE, keyPair.private)
        val plain = cipher.doFinal(Base64.getDecoder().decode(encrypted)).toString(Charsets.UTF_8)
        assertEquals("abc123p@ssw0rd!", plain)
    }

    @Test fun parseSmsSendAndCredentialLoginResults() {
        val sent = BiliAuth.parseSmsSendResult("""{"code":0,"data":{"captcha_key":"ck-999"}}""")
        assertTrue(sent is BiliAuth.SmsSendResult.Sent)
        assertEquals("ck-999", (sent as BiliAuth.SmsSendResult.Sent).captchaKey)

        val tooMany = BiliAuth.parseSmsSendResult("""{"code":86203,"message":"limit"}""")
        assertTrue(tooMany is BiliAuth.SmsSendResult.Error)
        assertTrue((tooMany as BiliAuth.SmsSendResult.Error).message.contains("上限"))

        val okByHeader = BiliAuth.parseCredentialLoginResult(
            """{"code":0,"data":{"status":0,"message":"","url":"","refresh_token":"rt-1"}}""",
            cookies = mapOf("SESSDATA" to "sess-1", "bili_jct" to "csrf-1"),
        )
        assertTrue(okByHeader is BiliAuth.CredentialLoginResult.Success)
        assertEquals("sess-1", (okByHeader as BiliAuth.CredentialLoginResult.Success).cookies["SESSDATA"])
        assertEquals("rt-1", okByHeader.refreshToken)

        val okByCrossDomain = BiliAuth.parseCredentialLoginResult(
            """{"code":0,"data":{"status":0,"url":"https://passport.biligame.com/x/passport-login/web/crossDomain?SESSDATA=abc%2C123&bili_jct=jct1&DedeUserID=42"}}""",
            sms = true,
        )
        assertTrue(okByCrossDomain is BiliAuth.CredentialLoginResult.Success)
        assertEquals("abc,123", (okByCrossDomain as BiliAuth.CredentialLoginResult.Success).cookies["SESSDATA"])
        assertEquals("42", okByCrossDomain.cookies["DedeUserID"])

        val risk = BiliAuth.parseCredentialLoginResult(
            """{"code":0,"data":{"status":2,"message":"需要安全验证","url":"https://passport.bilibili.com/h5-app/passport/risk/verify?tmp_token=t1"}}""",
        )
        assertTrue(risk is BiliAuth.CredentialLoginResult.NeedsRiskVerify)
        assertEquals("https://passport.bilibili.com/h5-app/passport/risk/verify?tmp_token=t1",
            (risk as BiliAuth.CredentialLoginResult.NeedsRiskVerify).url)

        val untrustedRisk = BiliAuth.parseCredentialLoginResult(
            """{"code":0,"data":{"status":2,"message":"需要安全验证","url":"https://evil.example/phish"}}""",
        )
        assertTrue(untrustedRisk is BiliAuth.CredentialLoginResult.Error)

        val wrongPwd = BiliAuth.parseCredentialLoginResult("""{"code":-629,"message":"bad"}""")
        assertTrue(wrongPwd is BiliAuth.CredentialLoginResult.Error)
        assertEquals("账号或密码错误", (wrongPwd as BiliAuth.CredentialLoginResult.Error).message)

        val expiredSms = BiliAuth.parseCredentialLoginResult("""{"code":1007,"message":"expired"}""", sms = true)
        assertTrue(expiredSms is BiliAuth.CredentialLoginResult.Error)
        assertTrue((expiredSms as BiliAuth.CredentialLoginResult.Error).message.contains("已过期"))
    }

    @Test fun parseCookieHeaderTrustedVerifyUrlsAndSafeGeetestHtml() {
        val parsed = BiliAuth.parseCookieHeader("buvid3=abc; SESSDATA=foo%2Cbar; empty=; bili_jct=xyz")
        assertEquals(mapOf("buvid3" to "abc", "SESSDATA" to "foo%2Cbar", "bili_jct" to "xyz"), parsed)

        assertTrue(BiliAuth.isTrustedBiliVerifyUrl("https://passport.bilibili.com/h5-app/passport/risk/verify?x=1"))
        assertTrue(BiliAuth.isTrustedBiliVerifyUrl("https://www.bilibili.com/"))
        assertFalse(BiliAuth.isTrustedBiliVerifyUrl("http://passport.bilibili.com/insecure"))
        assertFalse(BiliAuth.isTrustedBiliVerifyUrl("https://bilibili.com.evil.example/"))

        assertTrue(isAllowedGeetestHost("static.geetest.com"))
        assertTrue(isAllowedGeetestHost("passport.bilibili.com"))
        assertFalse(isAllowedGeetestHost("evil.example"))

        val html = buildBiliGeetestHtml("""gt"1""", """ch\n2""")
        assertTrue(html.contains("""var gt = "gt\"1";"""))
        assertTrue(html.contains("""var challenge = "ch\\n2";"""))
        assertTrue(html.contains("https://static.geetest.com/static/tools/gt.js"))
    }
}
