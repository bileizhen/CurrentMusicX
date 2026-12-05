package io.github.currencortex.music.data.roaming

import io.github.currencortex.music.data.qishui.QishuiMusicRepository
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.roaming.RoamingRepository

internal fun qishuiRoamingPreference(code: String): String? = when (code) {
    "FAMILIAR" -> "familiar"
    "EXPLORE" -> "fresh"
    else -> null
}

/** Qishui FM keeps the three car-protocol preferences and live scene modes returned by feed_modes. */
class QishuiRoamingRepository(private val repository: QishuiMusicRepository) : RoamingRepository {
    override suspend fun catalog(): RoamingCatalog {
        val modes = listOf(
            RoamingChoice("FAMILIAR", "熟悉模式", "沿着熟悉偏好推荐"),
            RoamingChoice("EXPLORE", "探索模式", "探索新的曲风与歌曲"),
            RoamingChoice("DEFAULT", "默认模式", "按当前喜好继续推荐"),
        )
        val scenes = repository.feedModes().map { scene ->
            RoamingChoice(scene.id, scene.name, scene.group, scene = true, icon = scene.cover)
        }
        return RoamingCatalog(modes, scenes)
    }

    override suspend fun songs(choice: RoamingChoice, excluded: List<Long>): List<Song> {
        return repository.personalFm(
            scene = choice.code.takeIf { choice.scene && it.matches(Regex("[0-9]{1,18}")) },
            preference = qishuiRoamingPreference(choice.code),
            queue = if (choice.code == "EXPLORE") "explore" else "fm",
            first = excluded.isEmpty(),
        ).filterNot { it.id in excluded }.distinctBy(Song::id)
    }
}
