package io.github.currencortex.music.data.roaming

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import kotlinx.coroutines.flow.first

data class RoamingSettings(
    val selection: String = "DEFAULT",
    val preload: Boolean = true,
    val restoreQueue: Boolean = true,
    val remembered: Boolean = false,
    val directPlay: Boolean = true,
)
class RoamingPreferences(private val store: DataStore<Preferences>, private val namespace: String = "roaming") {
    private fun key(uid: Long, field: String) = "$namespace.$uid.$field"
    suspend fun load(uid: Long): RoamingSettings {
        val p = store.data.first()
        val savedChoice = p[stringPreferencesKey(key(uid, "choice"))]
        return RoamingSettings(
            selection = savedChoice ?: "DEFAULT",
            preload = p[booleanPreferencesKey(key(uid, "preload"))] ?: true,
            restoreQueue = p[booleanPreferencesKey(key(uid, "restore"))] ?: true,
            // A persisted "DEFAULT" is not evidence of a choice: updateSettings also writes the
            // current selection, so someone who only toggled preload/queue restore has it too.
            // Any other persisted key can only come from a completed start.
            remembered = p[booleanPreferencesKey(key(uid, "remembered"))]
                ?: (savedChoice != null && savedChoice != "DEFAULT"),
            directPlay = p[booleanPreferencesKey(key(uid, "direct_play"))] ?: true,
        )
    }
    suspend fun save(uid: Long, settings: RoamingSettings) {
        if (uid < 0) return
        store.edit { p ->
            p[stringPreferencesKey(key(uid, "choice"))] = settings.selection
            p[booleanPreferencesKey(key(uid, "preload"))] = settings.preload
            p[booleanPreferencesKey(key(uid, "restore"))] = settings.restoreQueue
            p[booleanPreferencesKey(key(uid, "remembered"))] = settings.remembered
            p[booleanPreferencesKey(key(uid, "direct_play"))] = settings.directPlay
        }
    }
}
