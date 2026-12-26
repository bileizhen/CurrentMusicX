package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.effects.KugouEffectChoice
import io.github.currencortex.music.data.effects.KugouEffectEntitlement
import io.github.currencortex.music.data.effects.KugouOnlineSoundEffect
import io.github.currencortex.music.data.effects.KugouSoundEffect
import io.github.currencortex.music.data.effects.findSavedOnlineEffect
import io.github.currencortex.music.data.settings.SavedKugouSoundEffect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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
    private val otherAccount = KugouEffectsAccount.of(loggedIn = true, userId = 8)
    private val paid = KugouSoundEffect.entries.first { it.privilege > 0 }
    private val free = KugouSoundEffect.entries.first { it.privilege == 0 }
    private val cloud = SavedKugouSoundEffect("online:42", "云端音效", account.ownerKey)
    private val offline = ApiException(ErrorKind.Network)

    private var saved: SavedKugouSoundEffect? = null

    private fun save(effect: KugouSoundEffect) =
        SavedKugouSoundEffect(effect.id, effect.displayName, account.ownerKey).also { saved = it }

    private fun launchApp(
        accounts: Flow<KugouEffectsAccount> = flowOf(account),
        engineAvailable: MutableStateFlow<Boolean> = MutableStateFlow(true),
        entitlement: KugouEffectEntitlement = KugouEffectEntitlement(allowed = true),
        prepare: suspend (KugouEffectChoice) -> KugouOriginalPreset = {
            KugouOriginalPreset(id = it.id, displayName = it.displayName, privilege = it.privilege)
        },
        resolve: suspend (SavedKugouSoundEffect) -> KugouEffectChoice? = {
            KugouSoundEffect.byId(it.effectId)?.let(KugouEffectChoice::BuiltIn)
        },
    ) = KugouSoundEffectsController(
        accounts = accounts,
        readSaved = { saved },
        writeSaved = { saved = it },
        speakerRoute = flowOf(false),
        engineAvailable = engineAvailable,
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

    @Test fun offlineLaunchAsDifferentAccountClearsForeignCloudEffect() {
        saved = cloud
        val controller = launchApp(accounts = flowOf(otherAccount), resolve = { throw offline })
        assertNull(saved)
        assertNull(controller.selection.value)
        assertNull(controller.state.value.error)

        val paidOnline = KugouOnlineSoundEffect(id = "42", name = "云端音效", privilege = 1)
        assertNull(launchApp(resolve = { KugouEffectChoice.Online(paidOnline) }).selection.value)
    }

    @Test fun offlineLaunchWhenLoggedOutClearsForeignCloudEffect() {
        saved = cloud
        val controller = launchApp(accounts = flowOf(KugouEffectsAccount()), resolve = { throw offline })
        assertNull(saved)
        assertNull(controller.selection.value)
        assertNull(controller.state.value.error)
    }

    @Test fun switchingAccountWhileCloudLookupIsInFlightClearsForeignEffect() {
        saved = cloud
        val accounts = MutableStateFlow(account)
        val lookupGate = CompletableDeferred<KugouEffectChoice?>()
        val controller = launchApp(accounts = accounts, resolve = { lookupGate.await() })
        assertEquals(cloud, saved)

        accounts.value = otherAccount
        assertNull(saved)
        assertNull(controller.selection.value)
        assertNull(controller.state.value.error)

        lookupGate.completeExceptionally(offline)
        assertNull(saved)
        assertNull(controller.state.value.error)

        val paidOnline = KugouOnlineSoundEffect(id = "42", name = "云端音效", privilege = 1)
        assertNull(launchApp(resolve = { KugouEffectChoice.Online(paidOnline) }).selection.value)
    }

    @Test fun switchingAccountAfterOfflineRestoreFailureClearsForeignSaves() {
        saved = cloud
        val cloudAccounts = MutableStateFlow(account)
        val cloudController = launchApp(accounts = cloudAccounts, resolve = { throw offline })
        assertEquals(cloud, saved)
        assertNotNull(cloudController.state.value.error)

        cloudAccounts.value = otherAccount
        assertNull(saved)
        assertNull(cloudController.state.value.error)

        val paidSaved = save(paid)
        val paidAccounts = MutableStateFlow(account)
        val paidController = launchApp(
            accounts = paidAccounts,
            entitlement = KugouEffectEntitlement(allowed = false, unverified = true),
        )
        assertEquals(paidSaved, saved)

        paidAccounts.value = KugouEffectsAccount()
        assertNull(saved)
        assertNull(paidController.state.value.error)
    }

    @Test fun accountSwitchKeepsFreeBuiltInAndActiveFreeOnlineEffect() {
        val expectedFree = save(free)
        val freeAccounts = MutableStateFlow(account)
        launchApp(accounts = freeAccounts, prepare = { throw java.io.IOException("offline") })
        freeAccounts.value = otherAccount
        assertEquals(expectedFree, saved)

        saved = null
        val onlineAccounts = MutableStateFlow(account)
        val freeOnline = KugouOnlineSoundEffect(id = "42", name = "免费云端", privilege = 0)
        val controller = launchApp(accounts = onlineAccounts)
        controller.selectOnline(freeOnline)
        assertEquals("online:42", controller.selection.value?.id)
        assertEquals("online:42", saved?.effectId)

        onlineAccounts.value = otherAccount
        assertEquals("online:42", controller.selection.value?.id)
        assertEquals("online:42", saved?.effectId)
    }

    @Test fun accountSwitchWhileEngineUnavailableClearsForeignSave() {
        saved = cloud
        val accounts = MutableStateFlow(account)
        launchApp(accounts = accounts, engineAvailable = MutableStateFlow(false))
        assertEquals(cloud, saved)

        accounts.value = otherAccount
        assertNull(saved)
    }
}
