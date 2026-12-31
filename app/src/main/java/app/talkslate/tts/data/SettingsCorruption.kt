package app.talkslate.tts.data

import android.util.Log
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences

/** An unreadable settings file starts over empty, instead of crashing the app at every start. The voices are kept elsewhere. */
internal val SettingsCorruptionHandler = ReplaceFileCorruptionHandler<Preferences> { e ->
    Log.w("SettingsCorruption", "settings file unreadable (${e.javaClass.simpleName}); starting with empty settings")
    emptyPreferences()
}
