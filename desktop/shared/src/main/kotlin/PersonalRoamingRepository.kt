package io.github.currencortex.music.data.roaming

import io.github.currencortex.music.core.netease.*
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.song.Song
import kotlinx.serialization.json.*

data class RoamingChoice(val code: String, val title: String, val subtitle: String = "",
    val scene: Boolean = false, val icon: String = "", val cascade: String = "",
    val poolId: String = "") {
    val key get() = if (scene) "scene:$code" else code
    val mode get() = if (scene) "SCENE_RCMD" else code
    val subMode get() = if (scene) code else ""
}
data class RoamingCatalog(val modes: List<RoamingChoice>, val scenes: List<RoamingChoice>) {
    val choices get() = modes + scenes
    companion object {
        val fallback = RoamingCatalog(listOf(
            RoamingChoice("DEFAULT", "默认模式", "沿着目前喜好继续聆听"),
            RoamingChoice("FAMILIAR", "熟悉模式", "喜欢过的歌曲与相似推荐"),
            RoamingChoice("EXPLORE", "探索模式", "偏好曲风与潜力好歌"),
            RoamingChoice("PUZZLE_MODE_RCMD", "拼图模式", "边听歌边拼歌曲封面")),
            listOf("NIGHT_EMO" to "伤感", "EXERCISE" to "运动", "SLEEP_HELP" to "助眠",
                "RELAX" to "放松", "FOCUS" to "专注", "COMMUTE" to "出行").map { (code, title) ->
                RoamingChoice(code, title, scene = true) })
    }
}
