package app.talkslate.tts.service

import android.media.AudioFormat
import android.os.Process
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice as SystemVoice
import android.util.Log
import app.talkslate.tts.R
import app.talkslate.tts.audio.Effect
import app.talkslate.tts.audio.StreamingEffectChain
import app.talkslate.tts.audio.watermark.Watermark
import app.talkslate.tts.audio.watermark.markedInOrder
import app.talkslate.tts.data.SettingsRepository
import app.talkslate.tts.engine.RenderMeter
import app.talkslate.tts.engine.TtsEngine
import app.talkslate.tts.model.ModelStore
import app.talkslate.tts.perf.RenderPace
import app.talkslate.tts.preprocessing.CleanUp
import app.talkslate.tts.preprocessing.Preprocessor
import app.talkslate.tts.voice.Library
import app.talkslate.tts.voice.Voice
import app.talkslate.tts.voice.VoiceLibrary
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * The phone's text-to-speech engine: speaks what other apps send to Android.
 *
 * Apps see "Talk Slate", which is whichever voice the user set for them, and
 * every voice by its name. A voice set for the app always wins, so it also
 * works with apps that remember a voice of their own.
 *
 * Android calls [onSynthesizeText] on one thread, a request at a time, and
 * [onStop] on another.
 */
@AndroidEntryPoint
class TalkSlateTtsService : TextToSpeechService() {

    @Inject lateinit var engine: TtsEngine
    @Inject lateinit var store: ModelStore
    @Inject lateinit var library: VoiceLibrary
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var preprocessor: Preprocessor
    @Inject lateinit var residency: EngineResidency
    @Inject lateinit var warmup: EngineWarmup
    @Inject lateinit var watermark: Watermark

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var speaking: Job? = null

    /** A stop can arrive before [speaking] is set. */
    @Volatile private var stopped = false

    private val ownName: String get() = getString(R.string.app_name)

    // -- which languages and voices there are -------------------------------------

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int =
        TtsLocales.availability(lang, country, ready = store.state.value.ready)

    override fun onGetLanguage(): Array<String> = arrayOf("eng", "USA", "")

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int =
        onIsLanguageAvailable(lang, country, variant).also { if (it >= TextToSpeech.LANG_AVAILABLE) warm() }

    override fun onGetVoices(): List<SystemVoice> {
        if (!store.state.value.ready) return emptyList()
        return (listOf(ownName) + library.now.voices.map { it.name }).distinct().map {
            SystemVoice(it, Locale.US, SystemVoice.QUALITY_VERY_HIGH, SystemVoice.LATENCY_NORMAL, false, emptySet())
        }
    }

    override fun onIsValidVoiceName(voiceName: String?): Int =
        if (voiceName == ownName || named(library.now, voiceName) != null) TextToSpeech.SUCCESS else TextToSpeech.ERROR

    override fun onLoadVoice(voiceName: String?): Int =
        onIsValidVoiceName(voiceName).also { if (it == TextToSpeech.SUCCESS) warm() }

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String? =
        ownName.takeIf { TtsLocales.isEnglish(lang) && store.state.value.ready }

    private fun warm() {
        // The app's own session (TopAppHold) comes with a reading that loads the model itself.
        if (!TopAppHold.connecting) warmup.warmAsync()
    }

    // -- speaking -----------------------------------------------------------------

    public override fun onStop() {
        stopped = true
        speaking?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    public override fun onSynthesizeText(request: SynthesisRequest, callback: SynthesisCallback) {
        stopped = false
        val raw = request.charSequenceText?.toString().orEmpty()
        val voice = voiceFor(library.now, packagesOf(request.callerUid), request.voiceName)
        if (voice == null || !store.state.value.ready) {
            Log.i(TAG, "nothing to speak with yet")
            callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET)
            callback.done()
            return
        }
        val rate = request.speechRate.let { if (it > 0) it / 100f else 1f }
        val speed = (voice.speed * rate).coerceIn(MIN_SPEED, MAX_SPEED)
        // Never the text itself.
        Log.i(TAG, "speaking ${raw.length} characters with ${voice.sound} at $speed")
        // Started with the first sound, so a failure before it can still be reported as one.
        val out = StartAtFirstAudio(callback)
        out.start(engine.sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1)
        try {
            runBlocking {
                val job = coroutineContext[Job]!!
                speaking = job
                if (stopped) job.cancel()
                try {
                    ensureActive()
                    val text = preprocessor.prepare(raw, CleanUp.rules(settings.cleanUp.first())).text
                    if (text.isBlank()) return@runBlocking
                    residency.beginSynth()
                    try {
                        ensureActive()
                        stream(text, voice, speed, out)
                    } finally {
                        residency.endSynth()
                    }
                } finally {
                    speaking = null
                }
            }
            out.done()
        } catch (e: CancellationException) {
            out.done()
        } catch (e: RejectedException) {
            // The app stopped listening, or the file it wanted can't be written.
            Log.i(TAG, "stopped: ${e.message}")
            out.error()
        } catch (e: Exception) {
            Log.e(TAG, "speaking failed", e)
            out.error()
        }
    }

    private suspend fun stream(text: String, voice: Voice, speed: Float, out: SynthesisCallback) {
        val rate = engine.sampleRate
        val plan = applySpeedFallback(engine, speed, Effect.blocksFor(voice.effectId))
        val effects = StreamingEffectChain(plan.blocks, rate)
        val meter = RenderMeter()
        var warm = false
        markedInOrder<Unit>(
            // At most a second is marked at once, which keeps the first sound early.
            stage = { ready -> watermark.stage(rate, minWindowMs = 0, maxWindowMs = 1_000, onReady = ready) },
            delayMs = watermark::delayMs,
            produce = { emit ->
                engine.synthesizeStream(text, voice.sound, plan.speed, plan.playbackRate, voice.pauseMs)
                    .flowOn(meter)
                    .onStart { warm = engine.isLoaded() }
                    // The first speech after a load is slower, so it doesn't count.
                    .onCompletion { if (warm) meter.rtf()?.let(::recordPace) }
                    .collect { audio -> effects.process(audio.pcm).let { if (it.isNotEmpty()) emit(it, Unit) } }
                effects.flush().let { if (it.isNotEmpty()) emit(it, Unit) }
            },
            consume = { pcm, _, _ -> send(out, pcm) },
        )
    }

    private fun recordPace(rtf: Double) {
        scope.launch {
            runCatching {
                settings.recordSystemTtsRtf(rtf, seed = RenderPace.estimate(settings, systemTts = true)?.rtf)
            }
        }
    }

    private fun send(out: SynthesisCallback, pcm: ShortArray) {
        val bytes = littleEndian(pcm)
        val most = out.maxBufferSize.coerceAtLeast(2)
        var at = 0
        while (at < bytes.size) {
            val n = minOf(most, bytes.size - at)
            val result = out.audioAvailable(bytes, at, n)
            if (result != TextToSpeech.SUCCESS) throw RejectedException(result)
            at += n
        }
    }

    private class RejectedException(code: Int) : RuntimeException("audio refused ($code)")

    /** The apps behind [uid]: none for Android's own, which share one. */
    private fun packagesOf(uid: Int): List<String> {
        if (uid % UIDS_PER_USER < Process.FIRST_APPLICATION_UID) return emptyList()
        return runCatching { packageManager.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()
    }

    companion object {
        private const val TAG = "TalkSlateTtsService"
        private const val MIN_SPEED = 0.25f
        private const val MAX_SPEED = 4f
        private const val UIDS_PER_USER = 100_000

        /** The voice set for the app, else the one it asks for by name, else the default. */
        internal fun voiceFor(library: Library, packages: Collection<String>, asked: String?): Voice? =
            library.forApp(packages) ?: named(library, asked) ?: library.default

        internal fun named(library: Library, name: String?): Voice? =
            name?.let { library.voices.firstOrNull { v -> v.name == it } }

        internal fun littleEndian(pcm: ShortArray): ByteArray {
            val out = ByteArray(pcm.size * 2)
            for (i in pcm.indices) {
                out[i * 2] = pcm[i].toByte()
                out[i * 2 + 1] = (pcm[i].toInt() shr 8).toByte()
            }
            return out
        }
    }
}
