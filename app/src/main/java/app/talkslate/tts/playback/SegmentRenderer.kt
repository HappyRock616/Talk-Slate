package app.talkslate.tts.playback

import app.talkslate.tts.engine.EngineNotInstalledException
import app.talkslate.tts.engine.SentenceGaps
import app.talkslate.tts.engine.SynthAudio
import app.talkslate.tts.engine.TtsEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.first

/** What one render job reports back to the Narrator's loop. */
internal sealed interface RenderEvent {
    /**
     * One engine chunk, raw (no speed, no effects — those run in the writer).
     * [renderMs] excludes any wait for a budget permit. [skewed] marks every
     * chunk collected after the job's first such wait: the engines render
     * ahead into their own buffer (a 64-chunk channelFlow) while the collector
     * waits, so those chunks arrive with near-zero gaps and would drag the
     * RTF far below the truth — they are neither sampled nor recorded. That
     * buffer is cut to [SegmentRenderer.ENGINE_AHEAD_CHUNKS].
     */
    class Chunk(val index: Int, val audio: SynthAudio, val renderMs: Long, val skewed: Boolean) : RenderEvent

    data object Done : RenderEvent

    data class Failed(val kind: FailureKind, val message: String?) : RenderEvent
}

/**
 * Renders one segment: prepare the text (rules, emoji strip, per-segment
 * phonemizer language), stream the engine at 1.0 (the session speed is a
 * time-stretch in the writer), and hand each chunk to [emit] as it arrives.
 * Between chunks it waits for [permit] — the Narrator's ahead budget — so the
 * engine is at most one chunk ahead of what the Narrator allowed.
 *
 * It records one warm, unskewed RTF sample per job.
 *
 * The alias's pause between sentences: the engine adds it inside the
 * segment ([ResolvedVoice.sentencePauseMs]); a segment followed by another
 * (a paragraph break) ends with [pauseAfterMs] of silence, a chunk of its own
 * that is neither a resume point nor an RTF sample.
 */
internal class SegmentRenderer(
    private val preparer: SegmentPreparer,
    private val stats: SynthStatsPort,
    private val clock: () -> Long,
) {
    suspend fun render(
        engine: TtsEngine,
        voice: ResolvedVoice,
        text: String,
        playbackRate: Float,
        permit: StateFlow<Boolean>,
        pauseAfterMs: Int = 0,
        emit: (RenderEvent) -> Unit,
    ) {
        try {
            val prepared = preparer.prepare(text, voice)
            if (prepared.isBlank()) {
                // Nothing to say is no error, but an engine that isn't downloaded still is.
                if (text.isNotBlank() && !engine.isInstalled()) engine.ensureModelLoaded()
                emit(RenderEvent.Done)
                return
            }
            // Model load is not render speed: load first, then time chunks.
            val warm = engine.isLoaded()
            engine.ensureModelLoaded()
            // Fuses with the engines' channelFlow (64 by default): while the
            // permit is closed the engine renders at most this far ahead.
            val stream = engine.synthesizeStream(
                prepared, voice.voiceId, 1f, playbackRate, voice.sentencePauseMs,
            ).buffer(ENGINE_AHEAD_CHUNKS)
            var lastResume = clock()
            var waited = false
            var index = 0
            var renderSum = 0L
            var audioSum = 0.0
            var rate = 0
            stream.collect { audio ->
                rate = audio.sampleRate
                val now = clock()
                val renderMs = now - lastResume
                if (!waited) {
                    // Chunk mode's extra generator calls don't count.
                    renderSum += (renderMs - audio.extraRenderMs).coerceAtLeast(0)
                    // An alias's added pause renders in no time: it isn't the engine's pace.
                    audioSum += audio.renderedMs
                }
                emit(RenderEvent.Chunk(index++, audio, renderMs, skewed = waited))
                if (!permit.value) {
                    permit.first { it }
                    waited = true
                }
                lastResume = clock()
            }
            if (warm && audioSum >= MIN_RTF_AUDIO_MS && renderSum > 0) {
                stats.recordRtf(renderSum / audioSum)
            }
            if (pauseAfterMs > 0 && rate > 0) {
                emit(RenderEvent.Chunk(index, SentenceGaps.silence(pauseAfterMs, rate), 0, skewed = true))
            }
            emit(RenderEvent.Done)
        } catch (e: CancellationException) {
            throw e
        } catch (e: EngineNotInstalledException) {
            emit(RenderEvent.Failed(FailureKind.MODEL_MISSING, e.message))
        } catch (t: Throwable) {
            emit(RenderEvent.Failed(FailureKind.FAILED, t.message))
        }
    }

    companion object {
        /** Same floor as the service's RTF sampling: shorter audio is too noisy. */
        const val MIN_RTF_AUDIO_MS = 200.0

        /**
         * Chunks an engine may render past a closed permit — the old service's
         * SYNTH_BUFFER_CHUNKS bound, until C3 makes it RENDEZVOUS.
         */
        const val ENGINE_AHEAD_CHUNKS = 8
    }
}
