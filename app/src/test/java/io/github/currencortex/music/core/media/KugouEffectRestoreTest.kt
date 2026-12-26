package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.effects.KugouEffectChoice
import io.github.currencortex.music.data.effects.KugouEffectEntitlement
import io.github.currencortex.music.data.effects.KugouOnlineSoundEffect
import io.github.currencortex.music.data.effects.KugouSoundEffect
import io.github.currencortex.music.data.effects.findSavedOnlineEffect
import io.github.currencortex.music.data.settings.SavedKugouSoundEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class KugouEffectRestoreTest {
    private val account = KugouEffectsAccount.of(loggedIn = true, userId = 7)
    private val paid = KugouSoundEffect.entries.first { it.privilege > 0 }
    private val free = KugouSoundEffect.entries.first { it.privilege == 0 }
    private val cloud = SavedKugouSoundEffect("online:42", "云端音效", account.ownerKey)
    private val offline = ApiException(ErrorKind.Network)

    private var saved: SavedKugouSoundEffect? = null

    private fun save(effect: KugouSoundEffect) =
        SavedKugouSoundEffect(effect.id, effect.displayName, account.ownerKey).also { saved = it }

    private fun launchApp(
        entitlement: KugouEffectEntitlement = KugouEffectEntitlement(allowed = true),
        prepare: suspend (KugouEffectChoice) -> KugouOriginalPreset = {
            KugouOriginalPreset(id = it.id, displayName = it.displayName, privilege = it.privilege)
        },
        resolve: suspend (SavedKugouSoundEffect) -> KugouEffectChoice? = {
            KugouSoundEffect.byId(it.effectId)?.let(KugouEffectChoice::BuiltIn)
        },
    ) = KugouSoundEffectsController(
        accounts = flowOf(account),
        readSaved = { saved },
        writeSaved = { saved = it },
        speakerRoute = flowOf(false),
        engineAvailable = MutableStateFlow(true),
        verifyEntitlement = { entitlement },
        prepare = { choice, _ -> prepare(choice) },
        resolveSaved = resolve,
        scope = CoroutineScope(Dispatchers.Unconfined),
        beforeSelection = {},
    )

    @Test fun offlineLaunchKeepsCloudEffectForTheNextOne() {
        saved = cloud
        val controller = launchApp(resolve = { throw offline })
        assertEquals(cloud, saved)
        assertNull(controller.selection.value)
        assertNotNull(controller.state.value.error)

        val online = KugouOnlineSoundEffect(id = "42", name = "云端音效")
        assertEquals("online:42", launchApp(resolve = { KugouEffectChoice.Online(online) }).selection.value?.id)
    }

    @Test fun failedDownloadKeepsSavedEffect() {
        val expected = save(free)
        val controller = launchApp(prepare = { throw java.io.IOException("offline") })
        assertEquals(expected, saved)
        assertNull(controller.selection.value)
        assertEquals("offline", controller.state.value.error)
    }

    @Test fun unfinishedMembershipCheckKeepsSavedEffectButDoesNotEnableIt() {
        val expected = save(paid)
        val controller = launchApp(entitlement = KugouEffectEntitlement(allowed = false, unverified = true))
        assertEquals(expected, saved)
        assertNull(controller.selection.value)
    }

    @Test fun deniedMembershipStillForgetsSavedEffect() {
        save(paid)
        assertNull(launchApp(entitlement = KugouEffectEntitlement(allowed = false)).selection.value)
        assertNull(saved)
    }

    @Test fun removedCloudEffectIsStillForgotten() {
        saved = cloud
        launchApp(resolve = { null })
        assertNull(saved)
    }

    @Test fun lookupReportsAMissOnlyWhenEveryCatalogAnswered() = runBlocking {
        val wanted = KugouOnlineSoundEffect(id = "42", name = "云端音效")
        assertEquals(wanted, findSavedOnlineEffect("42", listOf({ throw offline }, { listOf(wanted) })))
        assertNull(findSavedOnlineEffect("42", listOf({ emptyList() }, { emptyList() })))
        assertThrows(ApiException::class.java) {
            runBlocking { findSavedOnlineEffect("42", listOf({ emptyList() }, { throw offline })) }
        }
        Unit
    }
}
