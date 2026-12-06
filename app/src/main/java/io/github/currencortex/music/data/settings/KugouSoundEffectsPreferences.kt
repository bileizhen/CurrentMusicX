package io.github.currencortex.music.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.github.currencortex.music.data.effects.KugouSoundEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Saved free Kugou effect ID. All NetEase original effect keys are cleared atomically on write. */
class KugouSoundEffectsSettingsRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val idKey = OriginalEffectPreferenceKeys.kugouId

    private fun decode(p: Preferences): String? =
        KugouSoundEffect.byId(p[idKey])?.id

    val state: StateFlow<String?> = store.data.map(::decode)
        .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun snapshot(): String? = decode(store.data.first())

    suspend fun set(effectId: String?) {
        require(effectId == null || KugouSoundEffect.byId(effectId) != null)
        store.edit { p ->
            if (effectId == null) {
                OriginalEffectPreferenceKeys.clearKugou(p)
            } else {
                OriginalEffectPreferenceKeys.clearMaster(p)
                OriginalEffectPreferenceKeys.clearMood(p)
                OriginalEffectPreferenceKeys.clearSmart(p)
                OriginalEffectPreferenceKeys.clearSingle(p)
                p[idKey] = effectId
            }
        }
    }
}
