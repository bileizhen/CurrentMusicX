package io.github.currencortex.music.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.currencortex.music.ui.shouldPromptNotificationPermission
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NotificationPermissionPromptTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun notificationPermissionPromptStatePersistsAcrossRepositoryInstances() = runTest {
        val file = temp.root.resolve("music.preferences_pb")
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { file }
        val settings = MusicSettingsRepository(store, backgroundScope)

        assertFalse(settings.isNotificationPermissionPrompted())
        settings.markNotificationPermissionPrompted()
        assertTrue(MusicSettingsRepository(store, backgroundScope).isNotificationPermissionPrompted())
    }

    @Test fun promptDecisionOnlyTriggersOnceOnAndroid13PlusWithoutPermission() {
        assertTrue(shouldPromptNotificationPermission(sdkInt = 33, alreadyPrompted = false, permissionGranted = false))
        assertFalse(shouldPromptNotificationPermission(sdkInt = 33, alreadyPrompted = true, permissionGranted = false))
        assertFalse(shouldPromptNotificationPermission(sdkInt = 33, alreadyPrompted = false, permissionGranted = true))
        assertFalse(shouldPromptNotificationPermission(sdkInt = 32, alreadyPrompted = false, permissionGranted = false))
    }
}
