package app.talkslate.tts.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * What the rest of the app needs from the speech engine, so tests can stand
 * in for it. Thread-safe; expensive to load, so [ensureModelLoaded] is called
 * lazily and as often as needed.
 */
interface TtsEngine {
    val engineName: String

    /** Of the audio it makes, in Hz. */
    val sampleRate: Int

    /** False: the caller changes the speed of the finished audio instead (`applySpeedFallback`). */
    val supportsNativeSpeed: Boolean get() = true

    /** The model is on the phone and complete. Doesn't load it. */
    fun isInstalled(): Boolean

    /** The next synthesis pays no load. Never blocks: the UI asks on the main thread. */
    fun isLoaded(): Boolean

    /** @throws EngineNotInstalledException without a model. */
    fun ensureModelLoaded()

    /**
     * [text] spoken by [voiceId]. [sentencePauseMs]: silence added after each
     * sentence but the last; 0 leaves the voice's own pauses.
     */
    suspend fun synthesize(text: String, voiceId: String, speed: Float, sentencePauseMs: Int = 0): SynthAudio

    /** Frees the model's memory. Any thread; does nothing when it isn't loaded. */
    fun release()

    /**
     * [synthesize] in pieces, as soon as each is ready; stops when the
     * collector does. [playbackRate] is how fast the audio will be played:
     * it changes only how much is held back before the first sound.
     */
    fun synthesizeStream(
        text: String,
        voiceId: String,
        speed: Float,
        playbackRate: Float = 1f,
        sentencePauseMs: Int = 0,
    ): Flow<SynthAudio> = flow { emit(synthesize(text, voiceId, speed, sentencePauseMs)) }
}

/** Named span of measured work. */
data class PhaseSpan(val name: String, val ms: Long, val detail: String? = null)
