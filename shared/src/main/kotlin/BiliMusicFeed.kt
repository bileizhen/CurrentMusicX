// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.bilibili

import kotlinx.serialization.json.*

internal object BiliMusicFeed {
    // PromX's home endpoints also return editorial content, even in the music section.
    private val performanceSections = setOf(28, 29, 30, 31, 59, 193, 194, 265)
    private val songSections = setOf(28, 30, 193)
    private val mixedSections = setOf(0, 3, 130, 266, 267)
    private val editorial = Regex(
        "综艺|解说|乐评|盘点|吐槽|锐评|reaction|听后感|解析|逐帧|鉴赏|点评|看完|教学|教程|幕后|访谈|采访|花絮|预告|" +
            "脱口秀|相声|小品|混剪|剪辑|挑战|热搜|爆料|娱乐新闻|音乐ID|唱功分析|歌曲分析|开箱|拆解|背后的故事|" +
            "一分钟带你|谁能忍住|猜歌|侵权|争议|模仿秀|搞笑|恶搞|整活|一口气看|音乐人反应|复盘|歌手排名|歌曲背后|逐句|为什么|深度解读|看懂|绝了|决赛点评|喜人奇妙夜|快乐大本营|奔跑吧兄弟|王牌对王牌|向往的生活|" +
            "trailer|introduction film|第[一二三四五六七八九十0-9]+期|^video[_-]",
        RegexOption.IGNORE_CASE,
    )
    private val performance = Regex(
        "原创曲|原创歌曲|翻唱|演奏|弹唱|演唱会|音乐会|纯音乐|钢琴曲|吉他曲|伴奏|交响曲|完整版音源|官方音源|高音质|" +
            "无损音质|歌词版|音乐现场|官方MV|巡演|官摄|填词|歌曲合集|现场版|官方完整版|原创】|纯享舞台|" +
            "\\b(mv|live|cover|remix|instrumental|ost|official audio|music video|lyrics?)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val songTitle = Regex("《[^》]+》|\\S +[-–—] +\\S")

    fun accepts(tid: Int, title: String, seconds: Int): Boolean {
        if (seconds < 60 || title.isBlank() || editorial.containsMatchIn(title)) return false
        val explicit = performance.containsMatchIn(title)
        if (tid in mixedSections) return explicit
        if (tid !in performanceSections) return false
        return explicit || songTitle.containsMatchIn(title) ||
            (tid in songSections && seconds in 120..600 && title.length <= 50)
    }

    fun candidates(data: JsonObject, key: String): List<JsonObject> =
        (data[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { row ->
            accepts(row["tid"]?.jsonPrimitive?.intOrNull ?: 0,
                row["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                row["duration"]?.jsonPrimitive?.intOrNull ?: 0)
        }.sortedByDescending { row ->
            val title = row["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val duration = row["duration"]?.jsonPrimitive?.intOrNull ?: 0
            val signal = performance.containsMatchIn(title) || songTitle.containsMatchIn(title)
            (if (signal) 2 else 0) + (if (duration in 120..600) 1 else 0)
        }
}
