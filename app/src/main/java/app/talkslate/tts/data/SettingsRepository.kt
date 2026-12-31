package app.talkslate.tts.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.talkslate.tts.perf.RollingRtf
import app.talkslate.tts.preprocessing.CleanUp
import app.talkslate.tts.service.KeepaliveMode
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { Dark, Light, System }

enum class AccentColor { Turquoise, Purple, Orange, Yellow, Forest }

/** The app's settings. Voices and which app uses which are in [app.talkslate.tts.voice.VoiceLibrary]. */
@Singleton
class SettingsRepository @Inject constructor(private val store: DataStore<Preferences>) {

    val theme: Flow<ThemeMode> = store.data.map { named(it[THEME], ThemeMode.Dark) }
    val accent: Flow<AccentColor> = store.data.map { named(it[ACCENT], AccentColor.Orange) }
    val keepaliveMode: Flow<KeepaliveMode> = store.data.map { named(it[KEEP_READY], KeepaliveMode.Smart) }
    val setupDone: Flow<Boolean> = store.data.map { it[SETUP_DONE] ?: false }
    val readerTextSize: Flow<Int> = store.data.map { it[READER_TEXT_SIZE] ?: DEFAULT_TEXT_SIZE }

    /** The clean-up groups that are on; all of them until one is switched off. */
    val cleanUp: Flow<Set<CleanUp>> = store.data.map { p ->
        CleanUp.entries.filterTo(LinkedHashSet()) { p[cleanUpKey(it)] ?: true }
    }

    suspend fun setTheme(value: ThemeMode) = put { it[THEME] = value.name }
    suspend fun setAccent(value: AccentColor) = put { it[ACCENT] = value.name }
    suspend fun setKeepaliveMode(value: KeepaliveMode) = put { it[KEEP_READY] = value.name }
    suspend fun setSetupDone() = put { it[SETUP_DONE] = true }
    suspend fun setReaderTextSize(sp: Int) = put { it[READER_TEXT_SIZE] = sp.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE) }
    suspend fun setCleanUp(group: CleanUp, on: Boolean) = put { it[cleanUpKey(group)] = on }

    // How fast this phone makes speech: seconds of work per second of audio, a
    // rolling average. In the app and for other apps apart, since Android gives
    // the two different processor cores.

    val engineRtf: Flow<Double?> = store.data.map { it[RTF_APP] }
    val systemTtsRtf: Flow<Double?> = store.data.map { it[RTF_SYSTEM] }

    suspend fun recordEngineRtf(sample: Double) = put { it[RTF_APP] = RollingRtf.update(it[RTF_APP], sample) }

    /** The figure in use after [sample]: it follows the average only once that has clearly moved. */
    suspend fun recordSystemTtsRtf(sample: Double, seed: Double?): Double {
        var used = sample
        put {
            val average = RollingRtf.update(it[RTF_SYSTEM_AVERAGE] ?: seed, sample)
            it[RTF_SYSTEM_AVERAGE] = average
            used = RollingRtf.settle(it[RTF_SYSTEM], average)
            it[RTF_SYSTEM] = used
        }
        return used
    }

    /** After a model change: the new one may run at another speed. */
    suspend fun clearRtf() = put { p -> listOf(RTF_APP, RTF_SYSTEM, RTF_SYSTEM_AVERAGE).forEach { p.remove(it) } }

    private suspend fun put(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit { change(it) }
    }

    companion object {
        const val MIN_TEXT_SIZE = 14
        const val MAX_TEXT_SIZE = 30
        const val DEFAULT_TEXT_SIZE = 18

        private val THEME = stringPreferencesKey("theme")
        private val ACCENT = stringPreferencesKey("accent")
        private val KEEP_READY = stringPreferencesKey("keep_ready")
        private val SETUP_DONE = booleanPreferencesKey("setup_done")
        private val READER_TEXT_SIZE = intPreferencesKey("reader_text_size")
        private val RTF_APP = doublePreferencesKey("rtf_app")
        private val RTF_SYSTEM = doublePreferencesKey("rtf_system")
        private val RTF_SYSTEM_AVERAGE = doublePreferencesKey("rtf_system_average")

        private fun cleanUpKey(group: CleanUp) = booleanPreferencesKey("clean_up_${group.name.lowercase()}")

        private inline fun <reified T : Enum<T>> named(name: String?, default: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: default
    }
}
