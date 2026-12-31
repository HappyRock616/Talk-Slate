package app.talkslate.tts.service

import android.content.Context
import android.util.Log
import app.talkslate.tts.data.SettingsRepository
import app.talkslate.tts.model.ModelStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Starts and stops [KeepReadyService] as the Keep ready setting says. */
@Singleton
class KeepaliveCoordinator internal constructor(
    private val keepaliveMode: suspend () -> KeepaliveMode,
    private val refresh: (KeepaliveMode) -> Unit,
    private val warm: () -> Unit,
    private val installed: () -> Boolean,
    private val scope: CoroutineScope,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
        warmup: EngineWarmup,
        store: ModelStore,
    ) : this(
        keepaliveMode = { settings.keepaliveMode.first() },
        refresh = { KeepReadyService.refresh(context, it) },
        warm = warmup::warmAsync,
        installed = { store.state.value.ready },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /** Something in the app spoke, or the setting changed: start, restart or stop. */
    fun onSynthCompleted() = launch {
        val mode = keepaliveMode()
        refresh(mode)
        if (mode == KeepaliveMode.Persistent && installed()) warm()
    }

    /** The app started: only Always comes back by itself. */
    fun onProcessStart() = launch {
        if (keepaliveMode() == KeepaliveMode.Persistent && installed()) {
            refresh(KeepaliveMode.Persistent)
            warm()
        }
    }

    private fun launch(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                Log.w("KeepaliveCoordinator", "keep ready failed: ${e.message}")
            }
        }
    }
}
