// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.core.alt.BiliMediaApi
import io.github.currencortex.music.core.alt.BiliPlayback
import org.junit.Assert.*
import org.junit.Test

class BiliMediaTest {
    @Test fun viewUsesSignedMetadataEndpoint() {
        val media = BiliMediaApi { path, params, cookie ->
            assertEquals("/x/web-interface/wbi/view", path)
            assertEquals(mapOf("bvid" to "BVexample"), params)
            assertEquals("account", cookie)
            """{"code":0,"data":{"aid":1,"cid":2,"stat":{"reply":3}}}"""
        }
        val view = requireNotNull(media.view("BVexample", "account"))
        assertTrue(view.keys.containsAll(listOf("aid", "cid", "stat")))
        assertNull(BiliMediaApi { _, _, _ -> """{"code":-101,"data":{}}""" }.view("BVexample", ""))
    }

    @Test fun dashBackupPreventsRedundantFallbackRequests() {
        val calls = mutableListOf<String>()
        val media = BiliMediaApi { path, params, _ ->
            calls.add(path + ":" + params["fnval"])
            """{"code":0,"data":{"dash":{"audio":[{"base_url":"a","backup_url":["b"]}]}}}"""
        }
        val result = BiliPlayback.resolveAudio("BVexample", "2", "", media) { url, _ ->
            if (url == "b") 206 else 403
        }
        assertEquals("b", result.url)
        assertEquals(listOf("/x/player/wbi/playurl:16"), calls)
    }

    @Test fun everyFallbackKeepsIdentityAndSignedEndpoint() {
        val calls = mutableListOf<String>()
        val media = BiliMediaApi { path, params, cookie ->
            assertEquals("/x/player/wbi/playurl", path)
            assertEquals("BVexample", params["bvid"])
            assertEquals("2", params["cid"])
            assertEquals("account", cookie)
            calls.add(params.getValue("fnval") + ":" + params.getValue("platform"))
            when (params["fnval"]) {
                "16" -> """{"code":0,"data":{"dash":{"audio":null}}}"""
                "1" -> """{"code":0,"data":{"durl":[{"url":"first"}]}}"""
                else -> """{"code":0,"data":{"durl":[{"url":"second"}]}}"""
            }
        }
        val result = BiliPlayback.resolveAudio("BVexample", "2", "account", media) { url, _ ->
            if (url == "second") 200 else 403
        }
        assertEquals("second", result.url)
        assertEquals(listOf("16:pc", "1:pc", "0:html5"), calls)
    }
}
