package io.github.currencortex.music.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliMusicFeedTest {
    @Test fun commentaryAndShowsDoNotQualifyThroughSongNames() {
        listOf("喜人奇妙夜3《8K》纯享版", "深度解析《晴天》官方MV", "盘点十首翻唱", "综艺现场版", "《歌》侵权争议", "MV reaction")
            .forEach { assertFalse(it, BiliMusicFeed.accepts(29, it, 210)) }
        assertFalse(BiliMusicFeed.accepts(243, "十首官方MV", 300))
        assertFalse(BiliMusicFeed.accepts(244, "吉他演奏", 260))
        assertFalse(BiliMusicFeed.accepts(31, "翻唱《短片》", 20))
    }

    @Test fun fullTracksAndPerformancesQualify() {
        assertTrue(BiliMusicFeed.accepts(28, "安静的街道", 189))
        assertTrue(BiliMusicFeed.accepts(29, "巡演官摄《约定》", 310))
        assertTrue(BiliMusicFeed.accepts(59, "《白马》钢琴演奏", 163))
        assertTrue(BiliMusicFeed.accepts(130, "午后纯音乐", 3600))
        assertTrue(BiliMusicFeed.accepts(31, "Adele - Hello (Cover)", 280))
    }

    @Test fun generalFeedNeedsMusicalEvidence() {
        val data = Json.parseToJsonElement("""{"item":[
            {"title":"午后随笔","duration":220},
            {"title":"音乐解说","duration":220},
            {"title":"翻唱《光》","duration":210},
            {"title":"MV","duration":215,"tid":4}
        ]}""").jsonObject
        assertEquals(1, BiliMusicFeed.candidates(data, "item").size)
    }
}
