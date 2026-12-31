package app.talkslate.tts.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.talkslate.tts.audio.AudioFileReader
import app.talkslate.tts.audio.Effect
import app.talkslate.tts.model.ModelManager
import app.talkslate.tts.model.ModelState
import app.talkslate.tts.model.ModelStore
import app.talkslate.tts.model.Problem
import app.talkslate.tts.model.Progress
import app.talkslate.tts.playback.NarratorControl
import app.talkslate.tts.playback.OneShotRequest
import app.talkslate.tts.playback.OneShotVoice
import app.talkslate.tts.playback.Origin
import app.talkslate.tts.service.PlaybackHost
import app.talkslate.tts.voice.AppRoute
import app.talkslate.tts.voice.ClipPlayer
import app.talkslate.tts.voice.Library
import app.talkslate.tts.voice.ReadyVoice
import app.talkslate.tts.voice.ReadyVoices
import app.talkslate.tts.voice.Voice
import app.talkslate.tts.voice.VoiceClip
import app.talkslate.tts.voice.VoiceLibrary
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledApp(val packageName: String, val label: String)

/** A voice being made. */
data class Making(
    val recording: Boolean = false,
    /** What was recorded or imported, 24 kHz. */
    val audio: FloatArray? = null,
    val levels: FloatArray = FloatArray(0),
    /** While recording: how long so far, and how loud now. */
    val seconds: Float = 0f,
    val level: Float = 0f,
    val from: Float = 0f,
    val to: Float = 0f,
    val fileName: String? = null,
    val reading: Boolean = false,
    val playing: Boolean = false,
    /** The model is making the voice. */
    val progress: Progress? = null,
    /** Made from what is chosen now, not saved yet. */
    val sound: String? = null,
    val problem: MakingProblem? = null,
) {
    val length: Float get() = (audio?.size ?: 0) / VoiceClip.SAMPLE_RATE.toFloat()
    val chosen: Float get() = to - from
    val ready: Boolean get() = audio != null && chosen >= VoiceClip.MIN_SECONDS - 0.05f && progress == null
}

enum class MakingProblem { Microphone, File, TooShort, Network, Space, Failed }

/** The Voices tab, a voice's options, and making one. */
@HiltViewModel
class VoicesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val library: VoiceLibrary,
    private val manager: ModelManager,
    private val narrator: NarratorControl,
    private val host: PlaybackHost,
    private val player: ClipPlayer,
    store: ModelStore,
) : ViewModel() {

    val voices: StateFlow<Library> = library.library
    val downloads = manager.voices
    val model: StateFlow<ModelState> = store.state

    /** The ready-made voices that aren't on the phone. */
    fun more(library: Library): List<ReadyVoice> {
        val here = library.voices.mapTo(HashSet()) { it.sound }
        return ReadyVoices.all.filter { it.key !in here }
    }

    fun download(voice: ReadyVoice) = manager.download(voice)
    fun cancelDownload(voice: ReadyVoice) = manager.cancelDownload(voice.key)

    fun save(voice: Voice) = library.save(voice)
    fun duplicate(voice: Voice): Voice = library.duplicate(voice)
    fun remove(voice: Voice) = manager.remove(voice)
    fun setDefault(voice: Voice) = library.setDefault(voice.id)

    // -- trying a voice -----------------------------------------------------------

    private val _trying = MutableStateFlow<String?>(null)

    /** The voice being heard, by its id. */
    val trying: StateFlow<String?> = _trying.asStateFlow()
    private var shot: Long? = null

    /** Has [voice] say a sentence, or stops it. */
    fun tryOut(voice: Voice, text: String) {
        val again = _trying.value == voice.id
        shot?.let { narrator.cancelOneShot(it, forNewSpeech = !again) }
        _trying.value = null
        if (again || !host.start()) return
        val handle = narrator.speakOneShot(
            OneShotRequest(
                text,
                OneShotVoice.Explicit(voice.sound, Effect.blocksFor(voice.effectId), voice.speed, voice.pauseMs),
                Origin.InApp,
            ),
        )
        shot = handle.id
        _trying.value = voice.id
        viewModelScope.launch {
            handle.outcome.await()
            if (shot == handle.id) {
                shot = null
                _trying.value = null
            }
        }
    }

    fun stopTrying() {
        shot?.let { narrator.cancelOneShot(it) }
    }

    // -- apps ----------------------------------------------------------------------

    private val _apps = MutableStateFlow<List<InstalledApp>?>(null)

    /** The apps with an icon on the home screen, without those that have a voice. */
    val apps: StateFlow<List<InstalledApp>?> = _apps.asStateFlow()

    fun loadApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val pm = context.packageManager
            val taken = library.now.routes.mapTo(HashSet()) { it.packageName }
            _apps.value = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .filter { it.packageName != context.packageName && it.packageName !in taken }
                .distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
        }
    }

    fun addApp(app: InstalledApp) {
        library.now.default?.let { library.setRoute(app.packageName, app.label, it.id) }
    }

    fun setVoice(route: AppRoute, voice: Voice) = library.setRoute(route.packageName, route.label, voice.id)
    fun removeApp(route: AppRoute) = library.removeRoute(route.packageName)

    /** Null when the app is no longer installed. */
    suspend fun appIcon(packageName: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }

    // -- making a voice --------------------------------------------------------------

    private val _making = MutableStateFlow(Making())
    val making: StateFlow<Making> = _making.asStateFlow()
    private var job: Job? = null

    /** Bytes to fetch before the first voice can be made; 0 after that. */
    val encoderBytes: Long get() = manager.encoderBytes

    fun record() {
        if (_making.value.recording) {
            _making.update { it.copy(recording = false) }
            return
        }
        startOver()
        _making.value = Making(recording = true)
        job = viewModelScope.launch {
            val audio = try {
                VoiceClip.record(MAX_RECORDING, { _making.value.recording && job?.isActive != false }) { seconds, level ->
                    _making.update { if (it.recording) it.copy(seconds = seconds, level = level, levels = it.levels + level) else it }
                }
            } catch (e: IOException) {
                _making.value = Making(problem = MakingProblem.Microphone)
                return@launch
            }
            show(audio, null)
        }
    }

    fun import(uri: Uri) {
        startOver()
        _making.value = Making(reading = true)
        job = viewModelScope.launch {
            val name = withContext(Dispatchers.IO) {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }
            try {
                show(AudioFileReader.read(context, uri, VoiceClip.SAMPLE_RATE), name ?: "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _making.value = Making(problem = MakingProblem.File)
            }
        }
    }

    private suspend fun show(audio: FloatArray, file: String?) = withContext(Dispatchers.Default) {
        val speech = VoiceClip.speech(audio)
        val length = audio.size.toFloat() / VoiceClip.SAMPLE_RATE
        _making.value = Making(
            audio = audio, levels = VoiceClip.levels(audio, BARS), from = speech.start, to = speech.endInclusive, fileName = file,
            problem = MakingProblem.TooShort.takeIf { length < VoiceClip.MIN_SECONDS },
        )
    }

    /** Choose which part to use. */
    fun choose(from: Float, to: Float) {
        dropSound()
        player.stop()
        _making.update { it.copy(from = from, to = to, playing = false, problem = null) }
    }

    fun clear() {
        startOver()
        _making.value = Making()
    }

    /** Play back the chosen part. */
    fun hear() {
        val m = _making.value
        val audio = m.audio ?: return
        if (m.playing) return player.stop()
        _making.update { it.copy(playing = true) }
        viewModelScope.launch {
            player.play(VoiceClip.cut(audio, m.from, m.to))
            _making.update { it.copy(playing = false) }
        }
    }

    /** Has the new voice say [text]. */
    fun preview(text: String) = withSound { sound -> tryOut(Voice(PREVIEW, "", sound), text) }

    /** Keeps the voice under [name], then calls [done]. */
    fun saveVoice(name: String, done: () -> Unit) = withSound { sound ->
        manager.keep(sound, name)
        _making.value = Making()
        done()
    }

    private fun withSound(use: (String) -> Unit) {
        val m = _making.value
        m.sound?.let { return use(it) }
        val audio = m.audio ?: return
        if (!m.ready) return
        player.stop()
        _making.update { it.copy(progress = Progress(Progress.Stage.Checking), problem = null) }
        job = viewModelScope.launch {
            val clip = withContext(Dispatchers.Default) { VoiceClip.cut(audio, m.from, m.to) }
            val made = manager.make(clip) { p -> _making.update { it.copy(progress = p) } }
            made.onSuccess { sound ->
                _making.update { it.copy(progress = null, sound = sound) }
                use(sound)
            }.onFailure { e ->
                val problem = when (ModelManager.problem(e)) {
                    Problem.Network -> MakingProblem.Network
                    Problem.Space -> MakingProblem.Space
                    else -> MakingProblem.Failed
                }
                _making.update { it.copy(progress = null, problem = problem) }
            }
        }
    }

    private fun startOver() {
        job?.cancel()
        player.stop()
        stopTrying()
        dropSound()
    }

    private fun dropSound() {
        _making.value.sound?.let {
            stopTrying()
            manager.discard(it)
        }
        _making.update { it.copy(sound = null) }
    }

    override fun onCleared() {
        _making.update { it.copy(recording = false) }
        startOver()
    }

    private companion object {
        const val MAX_RECORDING = 60
        const val BARS = 58
        const val PREVIEW = "preview"
    }
}
