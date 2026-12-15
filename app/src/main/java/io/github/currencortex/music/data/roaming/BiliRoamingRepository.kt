// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.roaming

import io.github.currencortex.music.core.alt.BiliSessionStore
import io.github.currencortex.music.data.bilibili.BiliHome
import io.github.currencortex.music.data.bilibili.BilibiliRepository
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.roaming.RoamingRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun BiliHome.roamingTracks(mode: String, excluded: List<Long>): List<Song> {
    val candidates = when (mode) {
        "CHART" -> chart + picks + latest
        "EXPLORE" -> latest + picks + chart
        else -> picks + latest + chart
    }
    val seen = excluded.toMutableSet()
    val authors = mutableMapOf<String, Int>()
    return candidates.asSequence().filter { seen.add(it.id) }.filter {
        val count = authors.getOrDefault(it.artists, 0)
        authors[it.artists] = count + 1
        count < 2 || it.artists.isBlank()
    }.take(10).toList()
}

class BiliRoamingRepository(private val repository: BilibiliRepository,
    private val session: BiliSessionStore) : RoamingRepository {
    companion object {
        val initialCatalog = RoamingCatalog(listOf(
            RoamingChoice("DEFAULT", "默认模式", "精选音乐推荐和新投稿"),
            RoamingChoice("CHART", "热榜模式", "优先播放音乐区热门作品"),
            RoamingChoice("EXPLORE", "探索模式", "优先发现音乐区新投稿"),
        ), emptyList())
    }

    private var page = 0
    override suspend fun catalog() = initialCatalog
    override suspend fun songs(choice: RoamingChoice, excluded: List<Long>): List<Song> {
        val revision = session.revision.value
        var next = if (excluded.isEmpty()) 1 else page + 1
        repeat(3) {
            val result = repository.home(revision, next, rememberFeed = false).roamingTracks(choice.code, excluded)
            currentCoroutineContext().ensureActive()
            page = next++
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }
}
