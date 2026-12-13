package io.github.currencortex.music.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CopiedSongLinkPreferenceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun theOptInDefaultsOffAndEachChangeIsPersisted() = runTest {
        val file = temp.root.resolve("music.preferences_pb")
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { file }
        val settings = MusicSettingsRepository(store, backgroundScope)

        assertFalse(settings.snapshot().openCopiedSongLinks)
        settings.setOpenCopiedSongLinks(true)
        assertTrue(MusicSettingsRepository(store, backgroundScope).snapshot().openCopiedSongLinks)
        settings.setOpenCopiedSongLinks(false)
        assertFalse(MusicSettingsRepository(store, backgroundScope).snapshot().openCopiedSongLinks)
    }
}
