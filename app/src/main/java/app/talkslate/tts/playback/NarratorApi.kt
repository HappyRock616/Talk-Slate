package app.talkslate.tts.playback

import app.talkslate.tts.audio.EffectBlock
import app.talkslate.tts.engine.SynthAudio
import app.talkslate.tts.engine.TtsEngine
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

// -----------------------------------------------------------------------------
// The Narrator's public surface: commands in (NarratorControl, NarratorShell),
// one StateFlow out, and the ports the service shell implements. See
// docs/release/READER-SESSION-PLAN.md (local) §2.4 for the design and
// REPO-MAP.md "Narrator" for the current wiring status.
// -----------------------------------------------------------------------------

/**
 * Commands from the reader, the Speak screen and the service shell. Every
 * method is a non-suspending `trySend` onto the Narrator's command loop, safe
 * from any thread (Main, binder, focus callback, notification).
 */
interface NarratorControl {
    val state: StateFlow<NarratorState>

    /** Load an article. The same [key] again is a rebind and changes nothing. */
    fun openArticle(
        key: String,
        segments: List<String>,
        voice: VoiceChoice,
        speed: Float,
        autoplay: Boolean,
    )

    /**
     * Idle → cursor, Finished → segment 0, Paused → resume (re-requests focus if lost).
     * Acts on the one-shot on air if there is one, else the article (the
     * notification and media keys: "the thing you hear").
     */
    fun play()

    /** [pause] for the one-shot on air if there is one, else the article; Navigation always the article. */
    fun pause(reason: PauseReason = PauseReason.User)

    fun togglePlayPause()

    /**
     * [play] for the article only — the reader's own button. With a one-shot
     * on air the article starts behind it (or, interrupted, resumes after it);
     * one the user paused is stopped, and the article is heard at once.
     */
    fun playArticle()

    /**
     * A user pause of the article only — the reader's own button. An article
     * a one-shot is reading over then stays paused after it instead of resuming.
     */
    fun pauseArticle()

    /** Tap / contents pick: `play = true`; a transport seek keeps a pause. */
    fun jumpTo(index: Int, play: Boolean)

    /**
     * The next segment; past the last one the article is Finished. Keeps a
     * pause; from Idle / Finished it starts playing at the target.
     */
    fun next()

    /**
     * Previous block within [NarratorConfig.restartWindowMs] of the segment's
     * first HEARD frame, else restart it. Keeps a pause; from Idle / Finished
     * it starts playing at the target.
     */
    fun previous()

    /**
     * The article session's speed, clamped to [MIN_SPEED]..[MAX_SPEED]; applied live, no re-render.
     * The speed it already has changes nothing but whether it is an override.
     */
    fun setSpeed(speed: Float)

    /**
     * Read the article [key] in [voice] from now on: the primary alias
     * changed under it, or the user picked an alias in the reader. The voice
     * is resolved afresh even when [voice] equals the old choice — the
     * primary it names is what changed. Every rendered chunk is dropped and
     * the listener's block restarts from its start in the new voice; a
     * playing article keeps playing, a paused one stays paused. The session
     * speed follows [startingSpeed] unless the user had set another with
     * [setSpeed] — an override, kept across voice changes until the user
     * picks the voice's own speed again.
     * Ignored when [key] is not the loaded article.
     */
    fun setArticleVoice(key: String, voice: VoiceChoice, startingSpeed: Float)

    /**
     * [voice] names the voice article [key] is already read in, so that
     * nothing else can turn up in its place later. Unlike
     * [setArticleVoice], what is resolved, rendered or heard stays.
     */
    fun pinArticleVoice(key: String, voice: VoiceChoice)

    /** Stop everything. The article stays loaded with its cursor kept. */
    fun stop()

    /**
     * Behind the one-shots being read, over a playing article; instead of
     * whatever the user has paused, article or one-shot.
     */
    fun speakOneShot(request: OneShotRequest): OneShotHandle

    /**
     * Stop one one-shot (the `ACTION_STOP_REQUEST` shim); others are untouched.
     * [forNewSpeech]: it makes way for a preview about to be spoken. If the
     * user had paused what is in front, everything waiting stops too, as it
     * does for the preview itself; else the next would start before it.
     */
    fun cancelOneShot(id: Long, forNewSpeech: Boolean = false)

    companion object {
        /** The article's speed range (the reader's slider uses 0.5–2 of it). */
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3.0f

        /**
         * A one-shot's speed range (Speak screen, previews, shares, the
         * intent's `EXTRA_SPEED`): what system TTS and the cloud engine accept. Before
         * C1 the intent's speed went to the engine or Tempo unclamped; the
         * writer's Tempo is tested across this range (StreamingEffectChainTest).
         */
        const val MIN_ONE_SHOT_SPEED = 0.25f
        const val MAX_ONE_SHOT_SPEED = 4.0f
    }
}

/** Android lifecycle signals, delivered by the service shell (implemented by the Narrator). */
interface NarratorShell {
    fun onFocusChange(change: FocusChange)

    /** The host service became foreground (true) or was demoted/destroyed (false). */
    fun onHostChanged(foreground: Boolean)

    /** The screen came on: anything that has rested past its time while the phone slept ends now. */
    fun onScreenOn()

    /**
     * The shell has shown [NarratorState.notice] for this one-shot; it is
     * cleared, so a later host (a new service instance) never posts it again.
     */
    fun onNoticeShown(oneShotId: Long)
}

enum class PauseReason {
    User,

    /** The user left the reader: pause AND stop preparing ahead. */
    Navigation,

    /**
     * Headphones unplugged: as [User], and a read a call has already paused
     * stays paused after it, or it would carry on over the loudspeaker.
     */
    Unplugged,
}

enum class PausedBy {
    User,

    /** Transient loss (call, notification duck): resumes on GAIN. */
    Focus,

    /**
     * Permanent loss (another app started playing, §6 Q6): paused with the
     * place kept; only an explicit play resumes, and the shell may make the
     * notification swipe-away-able ([NarratorState.focusHeld] is false).
     */
    FocusLoss,
    Navigation,

    /** A one-shot is reading over the article; it resumes when the one-shot ends. */
    Interrupt,
}

enum class FailureKind {
    MODEL_MISSING,
    FAILED,
    FOCUS_DENIED,

    /**
     * The foreground host never came up: Android refuses to start a
     * foreground service from the background (targetSdk 31+). Play works
     * again once the app is in front.
     */
    HOST_REFUSED,
}

sealed interface Status {
    data object Idle : Status
    data object Buffering : Status
    data object Playing : Status
    data class Paused(val by: PausedBy) : Status
    data object Finished : Status
    data class Failed(val kind: FailureKind) : Status
}

data class ArticleView(
    val key: String,
    val segmentCount: Int,
    /** The segment the listener is at: moves when a new segment is HEARD. */
    val index: Int,
    val speed: Float,
    val startingSpeed: Float,
    val status: Status,
    /** The text of segment [index] — what the notification quotes. */
    val text: String = "",
    /** How far into [text] the piece being heard is, 0 to 1 ([app.talkslate.tts.engine.TextPiece.at]). */
    val at: Float = 0f,
)

enum class Origin {
    /** Speak screen, previews, the reader's "read as-is": a UI shows errors. */
    InApp,

    /** Share sheet, PROCESS_TEXT: nothing on screen, so the shell posts errors. */
    External,
}

data class OneShotView(
    val id: Long,
    val origin: Origin,
    val status: Status,
    /** One-shots waiting behind this one. */
    val queued: Int,
    /** The text of the paragraph the listener is at — what the notification quotes. */
    val text: String = "",
)

/**
 * A failure the shell must surface as a notification (UI-less sessions only).
 * Held until the shell acknowledges it ([NarratorShell.onNoticeShown]) or the
 * next session is started. A [FailureKind.MODEL_MISSING] with no [engine] is
 * [NoVoiceException]: nothing can speak, so no engine is the one to name.
 */
data class ErrorNotice(val oneShotId: Long, val kind: FailureKind, val engine: String?)

/** What a resolver throws when there is no voice yet: the session fails as [FailureKind.MODEL_MISSING]. */
class NoVoiceException : Exception("No voice yet")

data class NarratorState(
    val article: ArticleView? = null,
    val oneShot: OneShotView? = null,
    val focusHeld: Boolean = false,
    val notice: ErrorNotice? = null,
)

data class OneShotRequest(
    val text: String,
    val voice: OneShotVoice,
    val origin: Origin,
    /** Absolute speed; null = the resolved voice's own (alias) speed. */
    val speed: Float? = null,
)

sealed interface OneShotVoice {
    /** Previews: exactly this voice, speed and effect. */
    data class Explicit(
        val sound: String,
        val effectBlocks: List<EffectBlock> = emptyList(),
        val speed: Float = 1f,
        /** Silence between sentences, ms ([app.talkslate.tts.data.SentencePause]); 0 = Natural. */
        val sentencePauseMs: Int = 0,
    ) : OneShotVoice

    data class Routed(val choice: VoiceChoice) : OneShotVoice
}

sealed interface Outcome {
    data object Played : Outcome
    data object Stopped : Outcome
    data class Failed(val kind: FailureKind, val message: String?) : Outcome
}

class OneShotHandle(val id: Long, val outcome: Deferred<Outcome>)

// -- ports ---------------------------------------------------------------------

/** What a session resolved to, once, off the loop. */
data class ResolvedVoice(
    val engine: String,
    /** The voice as the engine knows it ([app.talkslate.tts.voice.Voice.sound]). */
    val voiceId: String,
    /** The voice's effect; the session speed is applied separately (live Tempo). */
    val effectBlocks: List<EffectBlock>,
    /** The voice's own speed: a one-shot's when its request names none. */
    val aliasSpeed: Float,
    /** Text clean-up rules ([app.talkslate.tts.preprocessing.CleanUp]). */
    val rules: Set<String>,
    /**
     * Silence between sentences, ms: the engine adds it inside a segment, the
     * renderer 1.5× of it between segments (paragraphs). 0 = Natural.
     */
    val sentencePauseMs: Int = 0,
)

sealed interface ResolveTarget {
    data class Article(val choice: VoiceChoice, val sampleText: String) : ResolveTarget
    data class OneShot(val request: OneShotRequest) : ResolveTarget
}

/** Voice + rules resolution. Suspends; runs as a child job, never on the loop. */
fun interface SessionResolver {
    suspend fun resolve(target: ResolveTarget): ResolvedVoice
}

/** Text as the engine must see it. Runs in the render job. */
fun interface SegmentPreparer {
    suspend fun prepare(text: String, voice: ResolvedVoice): String
}

fun interface EngineLookup {
    fun engine(name: String): TtsEngine
}

interface FocusPort {
    /**
     * Request audio focus. Called only while not held (one request per hold);
     * a [FocusGrant.Delayed] request is held too, and its GAIN comes later.
     */
    fun request(): FocusGrant

    /** Abandon the held request (the same request object the grant was for). */
    fun abandon()
}

enum class FocusChange { LossTransient, LossTransientCanDuck, Loss, Gain }

enum class FocusGrant {
    Granted,

    /** Another app holds focus for now (a call ringing or going on): a GAIN follows when it lets go. */
    Delayed,
    Denied,
}

fun interface HostPort {
    /** True while the host service is foreground NOW (not merely attached). */
    fun isForeground(): Boolean
}

interface ResidencyPort {
    /** A synthesis on [engine] starts, so no sweep releases it. Never blocks: the loop thread calls it. */
    fun markSynth(engine: String)

    /**
     * Returns once [engine] isn't being released, which can take seconds (a
     * release waits for a load in progress). The render job calls it, off the
     * loop thread, before it touches the engine.
     */
    fun awaitRelease(engine: String)

    fun endSynth(engine: String)
}

/** Keep-warm: called once per session start, at its first on-device engine audio. */
fun interface KeepalivePort {
    fun onEngineSpoke()
}

/** The watermark seen from the Narrator; [None] for tests and builds without it. */
interface WatermarkPort {
    /** Load the marker now, so a session's first sound doesn't wait for it. */
    fun warmUp()

    /** How much later than emitted marked audio is heard (ms), or null when marking is off. */
    fun delay(): (() -> Long)?

    object None : WatermarkPort {
        override fun warmUp() {}
        override fun delay(): (() -> Long)? = null
    }
}

fun interface SynthStatsPort {
    /** Warm, unskewed render-time / audio-time of one render job. */
    fun recordRtf(rtf: Double)
}
