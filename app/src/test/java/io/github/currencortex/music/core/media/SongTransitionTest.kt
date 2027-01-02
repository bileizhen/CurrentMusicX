package io.github.currencortex.music.core.media

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.currencortex.music.data.settings.MusicSettings
import io.github.currencortex.music.data.settings.MusicSettingsRepository
import io.github.currencortex.music.data.settings.MusicTransitionMode
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SongTransitionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun smartDefaultAndExplicitChoicesSurviveReload() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { temp.root.resolve("music.preferences_pb") }
        fun repository() = MusicSettingsRepository(store, backgroundScope)
        assertEquals(MusicTransitionMode.SMART, MusicSettings().transitionMode)
        assertEquals(MusicTransitionMode.SMART, repository().snapshot().transitionMode)
        for (mode in MusicTransitionMode.entries) {
            repository().setTransitionMode(mode)
            assertEquals(mode, repository().snapshot().transitionMode)
        }
    }

    @Test fun networkBudgetHonorsOptInAndForegroundBuffer() {
        val network = PreloadNetworkStatus(online = true, metered = true)
        assertFalse(network.allowsPreload(false))
        assertTrue(network.allowsPreload(true))
        assertTrue(network.copy(metered = false).allowsPreload(false))
        assertFalse(network.copy(online = false).allowsPreload(true))
        val budget = AudioPreloadBudget()
        assertFalse(budget.allow("a", 0, 5000, 30000))
        assertTrue(budget.allow("a", 0, 20000, 30000))
        assertFalse(budget.allow("a", 16000, 20000, 30000))
        assertTrue(budget.allow("a", 26000, 30000, 30000))
    }

    @Test fun matchingIdsAcrossProvidersStillPlanTheCorrectTrack() {
        val queue = PlaybackQueue()
        val sources = listOf(MusicSource.NETEASE, MusicSource.QQ_MUSIC, MusicSource.KUGOU,
            MusicSource.BILIBILI, MusicSource.LOCAL, MusicSource.EMBY, MusicSource.NAVIDROME)
        val songs = sources.map { Song(42, it.name, musicSource = it) }
        queue.replace(songs, 0)
        for (next in songs.drop(1) + songs.first()) {
            assertEquals(next, queue.previewNext())
            assertTrue(queue.next(automatic = true))
            assertEquals(next, queue.state.value.current)
        }
        queue.state.value = queue.state.value.copy(mode = PlaybackMode.ONE)
        assertNull(queue.previewNext())
        queue.replace(listOf(songs.first(), songs.first().copy(name = "renamed", musicSource = MusicSource.QQ_MUSIC)), 0)
        queue.state.value = queue.state.value.copy(mode = PlaybackMode.LIST)
        assertNotNull(queue.previewNext())
        queue.replace(listOf(songs.first(), songs.first().copy(name = "same", musicSource = songs.first().musicSource)), 0)
        assertNull(queue.previewNext())
    }
}
