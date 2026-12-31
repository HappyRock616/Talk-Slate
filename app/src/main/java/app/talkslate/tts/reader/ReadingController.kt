package app.talkslate.tts.reader

import app.talkslate.tts.playback.FailureKind
import app.talkslate.tts.playback.NarratorControl
import app.talkslate.tts.playback.NarratorState
import app.talkslate.tts.playback.PausedBy
import app.talkslate.tts.playback.Status
import app.talkslate.tts.playback.VoiceChoice
import app.talkslate.tts.service.PlaybackHost
import app.talkslate.tts.voice.Library
import app.talkslate.tts.voice.VoiceLibrary
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which tab the text being read is from. */
enum class ReadingSource { Speak, Reader }

enum class ReadingStatus { Idle, Preparing, Playing, Paused, Finished }

data class ReadingState(
    val source: ReadingSource? = null,
    /** Tells one text from another; an article's is its address. */
    val key: String? = null,
    val count: Int = 0,
    /** The paragraph being heard. */
    val index: Int = 0,
    /** How far into it, 0 to 1. */
    val at: Float = 0f,
    val status: ReadingStatus = ReadingStatus.Idle,
    val speed: Float = 1f,
    /** Why it stopped by itself. */
    val error: FailureKind? = null,
) {
    val active: Boolean
        get() = status == ReadingStatus.Preparing || status == ReadingStatus.Playing || status == ReadingStatus.Paused
}

/**
 * The text the app is reading, in paragraphs. The playing itself is the
 * Narrator's, and goes on when no screen is open; this hands it texts and
 * commands, starts the playback service first, and follows changes to the
 * app's own voice.
 */
@Singleton
class ReadingController internal constructor(
    private val narrator: NarratorControl,
    private val host: PlaybackHost,
    library: Flow<Library>,
    private val ownSpeed: () -> Float,
    scope: CoroutineScope,
) {
    @Inject
    constructor(narrator: NarratorControl, host: PlaybackHost, library: VoiceLibrary) : this(
        narrator, host, library.library, { library.now.own?.speed ?: 1f }, CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    private data class Held(
        val source: ReadingSource,
        val key: String,
        val segments: List<String>,
        /** The paragraph last heard: where to go on when the Narrator has let go of the text. */
        val place: Int = 0,
        /** The playback service couldn't start. */
        val refused: Boolean = false,
    )

    private val held = MutableStateFlow<Held?>(null)

    val state: StateFlow<ReadingState> =
        combine(narrator.state, held, ::project).stateIn(scope, SharingStarted.Eagerly, ReadingState())

    init {
        scope.launch {
            narrator.state.collect { s ->
                val a = s.article ?: return@collect
                val place = if (a.status == Status.Finished) 0 else a.index
                held.update { if (it != null && it.key == a.key) it.copy(place = place) else it }
            }
        }
        scope.launch {
            // A new name changes nothing one can hear.
            library.map { it.own?.copy(id = "", name = "") }.distinctUntilChanged().drop(1).collect { voice ->
                val h = held.value ?: return@collect
                if (voice != null) narrator.setArticleVoice(h.key, VoiceChoice.Own, voice.speed)
            }
        }
    }

    /** Read [segments] from now on. The same [key] again changes nothing but, with [play], goes on reading. */
    fun open(source: ReadingSource, key: String, segments: List<String>, play: Boolean) {
        if (segments.isEmpty()) return
        val same = held.value?.key == key
        if (!same) held.value = Held(source, key, segments)
        if (play) play() else if (!same) load(autoplay = false)
    }

    fun play() {
        val h = held.value ?: return
        if (!startHost()) return
        // The Narrator lets go of a text half an hour after it was last heard.
        if (narrator.state.value.article?.key == h.key) narrator.playArticle() else resume(h)
    }

    private fun resume(h: Held) {
        if (h.place == 0) return load(autoplay = true)
        load(autoplay = false)
        narrator.jumpTo(h.place, play = true)
    }

    fun pause() = narrator.pauseArticle()

    fun toggle() {
        when (now().status) {
            ReadingStatus.Preparing, ReadingStatus.Playing -> pause()
            else -> play()
        }
    }

    /** Read on from paragraph [index], also from a pause. */
    fun playFrom(index: Int) {
        val h = held.value ?: return
        if (index !in h.segments.indices || !startHost()) return
        if (narrator.state.value.article?.key != h.key) load(autoplay = false)
        narrator.jumpTo(index, play = true)
    }

    fun next() {
        if (canStep()) narrator.next()
    }

    fun previous() {
        if (canStep()) narrator.previous()
    }

    /** For this text only. */
    fun setSpeed(speed: Float) = narrator.setSpeed(speed)

    fun stop() = narrator.stop()

    private fun load(autoplay: Boolean) {
        val h = held.value ?: return
        narrator.openArticle(h.key, h.segments, VoiceChoice.Own, ownSpeed(), autoplay)
    }

    /** A step keeps a pause, and then nothing is heard that would need the service. */
    private fun canStep(): Boolean = held.value != null && (now().status == ReadingStatus.Paused || startHost())

    private fun startHost(): Boolean {
        val ok = host.start()
        held.value = held.value?.copy(refused = !ok)
        return ok
    }

    private fun now() = project(narrator.state.value, held.value)

    private companion object {
        fun project(narrator: NarratorState, held: Held?): ReadingState {
            held ?: return ReadingState()
            val base = ReadingState(held.source, held.key, held.segments.size, held.place, error = FailureKind.HOST_REFUSED.takeIf { held.refused })
            val view = narrator.article?.takeIf { it.key == held.key } ?: return base
            val shown = base.copy(index = view.index, at = view.at, speed = view.speed)
            return when (val s = view.status) {
                Status.Idle -> shown
                Status.Buffering -> shown.copy(status = ReadingStatus.Preparing)
                Status.Playing -> shown.copy(status = ReadingStatus.Playing)
                // A voice being tried out over it: it goes on by itself.
                is Status.Paused ->
                    shown.copy(status = if (s.by == PausedBy.Interrupt) ReadingStatus.Playing else ReadingStatus.Paused)
                Status.Finished -> shown.copy(status = ReadingStatus.Finished)
                is Status.Failed -> shown.copy(error = s.kind)
            }
        }
    }
}
