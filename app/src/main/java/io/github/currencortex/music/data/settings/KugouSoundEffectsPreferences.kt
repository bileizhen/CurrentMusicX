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

data class SavedKugouSoundEffect(
    val effectId: String,
    val name: String,
    val ownerKey: String,
)

/** Saved Kugou effect selection scoped by account owner. All NetEase effect keys are cleared atomically on write. */
class KugouSoundEffectsSettingsRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val idKey = OriginalEffectPreferenceKeys.kugouId
    private val nameKey = OriginalEffectPreferenceKeys.kugouName
    private val ownerKey = OriginalEffectPreferenceKeys.kugouOwner

    private fun decode(p: Preferences): SavedKugouSoundEffect? {
        val id = p[idKey]?.takeIf { it.isNotBlank() } ?: return null
        val builtin = KugouSoundEffect.byId(id)
        if (builtin == null && !id.startsWith("online:")) return null
        val name = p[nameKey]?.takeIf { it.isNotBlank() } ?: builtin?.displayName ?: return null
        val owner = p[ownerKey] ?: ""
        return SavedKugouSoundEffect(effectId = id, name = name, ownerKey = owner)
    }

    val state: StateFlow<SavedKugouSoundEffect?> = store.data.map(::decode)
        .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun snapshot(): SavedKugouSoundEffect? = decode(store.data.first())

    suspend fun set(saved: SavedKugouSoundEffect?) {
        if (saved != null) {
            require(KugouSoundEffect.byId(saved.effectId) != null || saved.effectId.startsWith("online:"))
            require(saved.name.isNotBlank())
        }
        store.edit { p ->
            if (saved == null) {
                OriginalEffectPreferenceKeys.clearKugou(p)
            } else {
                OriginalEffectPreferenceKeys.clearMaster(p)
                OriginalEffectPreferenceKeys.clearMood(p)
                OriginalEffectPreferenceKeys.clearSmart(p)
                OriginalEffectPreferenceKeys.clearSingle(p)
                p[idKey] = saved.effectId
                p[nameKey] = saved.name
                p[ownerKey] = saved.ownerKey
            }
        }
    }
}
