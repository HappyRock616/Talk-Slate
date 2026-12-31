package app.talkslate.tts.service

import android.util.Log
import app.talkslate.tts.audio.watermark.Watermark
import app.talkslate.tts.engine.TtsEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Loads the model before it is asked to speak, so the first sound comes sooner. */
@Singleton
class EngineWarmup @Inject constructor(
    private val engine: TtsEngine,
    private val watermark: Watermark,
    private val residency: EngineResidency,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun warmAsync() {
        scope.launch {
            if (!engine.isInstalled()) return@launch
            // Counted as use, so a model nobody then speaks with goes again.
            residency.beginSynth()
            try {
                engine.ensureModelLoaded()
                watermark.warmUpAsync()
            } catch (e: Exception) {
                // The first speech reports it to whoever asked.
                Log.w("EngineWarmup", "couldn't load the model early: ${e.message}")
            } finally {
                residency.endSynth()
            }
        }
    }
}
