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
    override suspend fun catalog(): RoamingCatalog = initialCatalog.copy(scenes = repository.feedModes().map { scene ->
        RoamingChoice(scene.id, scene.name, scene.group, scene = true, icon = scene.cover)
    })

    companion object {
        val initialCatalog = RoamingCatalog(listOf(
            RoamingChoice("DEFAULT", "默认模式", "按当前喜好继续推荐"),
            RoamingChoice("FAMILIAR", "熟悉模式", "沿着熟悉偏好推荐"),
            RoamingChoice("EXPLORE", "探索模式", "探索新的曲风与歌曲"),
        ), emptyList())
    }

    override suspend fun songs(choice: RoamingChoice, excluded: List<Long>): List<Song> {
        require(choice.scene || initialCatalog.modes.any { it.code == choice.code })
        return repository.personalFm(
            scene = choice.code.takeIf { choice.scene },
            preference = qishuiRoamingPreference(choice.code),
            queue = if (choice.code == "EXPLORE") "explore" else "fm",
            first = excluded.isEmpty(),
        ).filterNot { it.id in excluded }.distinctBy(Song::id)
    }
}
