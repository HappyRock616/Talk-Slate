package app.talkslate.tts.model

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import app.talkslate.tts.audio.Loudness
import app.talkslate.tts.data.SettingsRepository
import app.talkslate.tts.engine.PocketEngine
import app.talkslate.tts.engine.TtsEngine
import app.talkslate.tts.engine.pocket.VoiceEmbeddingFile
import app.talkslate.tts.playback.NarratorControl
import app.talkslate.tts.service.EngineResidency
import app.talkslate.tts.voice.ClipStore
import app.talkslate.tts.voice.ReadyVoice
import app.talkslate.tts.voice.ReadyVoices
import app.talkslate.tts.voice.Voice
import app.talkslate.tts.voice.VoiceLibrary
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why something didn't work, for the screens to say. */
enum class Problem { Network, Space, NoModel, NoVoice, Silent, Damaged }

/** What a long job is at. */
data class Progress(val stage: Stage, val done: Long = 0, val total: Long = 0) {
    enum class Stage { Downloading, Unpacking, Checking }

    val part: Float? get() = if (total > 0) done.toFloat() / total else null
}

/** [progress] while it runs, [problem] after it failed, neither when there is nothing to tell. */
data class JobState(val progress: Progress? = null, val problem: Problem? = null) {
    val running: Boolean get() = progress != null
}

private class ProblemException(val problem: Problem) : Exception(problem.name)

/**
 * Everything that changes which model and voices are on the phone. A new
 * model is put together beside the old one and has to speak a sentence before
 * it takes over, so a bad download never leaves the phone mute.
 */
@Singleton
class ModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: ModelStore,
    private val library: VoiceLibrary,
    private val clips: ClipStore,
    private val downloader: Downloader,
    private val huggingFace: HuggingFace,
    private val settings: SettingsRepository,
    private val engine: PocketEngine,
    private val residency: EngineResidency,
    private val narrator: NarratorControl,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The voice files of the model in use change one at a time. */
    private val voicesLock = Mutex()

    private val _install = MutableStateFlow(JobState())

    /** A new model being fetched and tried. */
    val install: StateFlow<JobState> = _install.asStateFlow()
    private var installing: Job? = null

    private val _voices = MutableStateFlow<Map<String, JobState>>(emptyMap())

    /** Voices being fetched, by their key. */
    val voices: StateFlow<Map<String, JobState>> = _voices.asStateFlow()
    private val fetching = HashMap<String, Job>()

    // -- models -------------------------------------------------------------------

    fun installBuiltIn() = install(BuiltInModel.OFFER)

    /** @throws NoModelException when [link] leads to none; @throws IOException without a connection. */
    suspend fun find(link: String): List<ModelOffer> = huggingFace.find(link)

    fun install(offer: ModelOffer) = installing {
        needSpace(offer.bytes)
        val dir = File(store.incoming, offer.info.name.replace(Regex("[^\\w.-]"), "-"))
        downloader.fetch(offer.files, dir) { done, total -> _install.value = JobState(Progress(Progress.Stage.Downloading, done, total)) }
        finish(ModelDir(dir), offer.info, offer.encoder)
    }

    /** A model as one zip file. */
    fun installZip(uri: Uri) = installing {
        val dir = File(store.incoming, "zip")
        dir.deleteRecursively()
        val (name, size) = describe(uri)
        needSpace(size)
        val folder = unpack(uri, dir, size)
        finish(ModelDir(dir), ModelInfo(folder ?: name.removeSuffix(".zip")), null)
    }

    fun cancelInstall() {
        installing?.cancel()
    }

    fun clearProblem() {
        _install.update { if (it.running) it else JobState() }
    }

    /** Back to the model used before this one. */
    fun goBack() = installing {
        val previous = store.state.value.previous ?: return@installing
        _install.value = JobState(Progress(Progress.Stage.Checking))
        fillVoices(previous, null)
        takeOver(previous)
        for (sound in previous.voices()) if (!previous.hasGain(sound)) settle(previous, sound)
    }

    private fun installing(work: suspend () -> Unit) {
        if (installing?.isActive == true) return
        _install.value = JobState(Progress(Progress.Stage.Downloading))
        installing = scope.launch { _install.value = JobState(problem = problemOf(work)) }
    }

    private suspend fun problemOf(work: suspend () -> Unit): Problem? = try {
        work()
        null
    } catch (e: CancellationException) {
        null
    } catch (e: ProblemException) {
        e.problem
    } catch (e: NoModelException) {
        Problem.NoModel
    } catch (e: IOException) {
        Log.w(TAG, "failed: ${e.message}")
        if (context.filesDir.usableSpace < SPARE) Problem.Space else Problem.Network
    } catch (e: Exception) {
        Log.e(TAG, "failed", e)
        Problem.Damaged
    }

    private suspend fun finish(dir: ModelDir, info: ModelInfo, encoder: RemoteFile?) {
        if (!dir.isComplete()) throw ProblemException(Problem.NoModel)
        dir.writeInfo(info)
        fillVoices(dir, encoder)
        _install.value = JobState(Progress(Progress.Stage.Checking))
        if (dir.voices().isEmpty()) throw ProblemException(Problem.NoVoice)
        // Two loaded models are more than a small phone holds.
        narrator.stop()
        engine.release()
        val trial = PocketEngine(context, settings) { dir }
        try {
            for (sound in dir.voices()) {
                try {
                    measure(trial, dir, sound)
                } catch (e: ProblemException) {
                    // Made for another model: that voice stays out, the rest goes on.
                    dir.removeVoice(sound)
                }
            }
        } finally {
            trial.release()
        }
        if (dir.voices().isEmpty()) throw ProblemException(Problem.Silent)
        currentCoroutineContext().ensureActive()
        val home = store.newDir(info.name)
        if (!dir.dir.renameTo(home)) throw IOException("couldn't move the model")
        takeOver(ModelDir(home))
    }

    private suspend fun takeOver(model: ModelDir) {
        narrator.stop()
        residency.whileReleased { store.use(model) }
        settings.clearRtf()
        val sounds = store.state.value.voices
        if (library.now.voices.none { it.sound in sounds }) {
            sounds.sorted().firstOrNull()?.let { library.addSound(it, ReadyVoices.byKey(it)?.name ?: it) }
        }
        store.incoming.deleteRecursively()
    }

    /** The user's voices for [dir]: Kyutai's fetched, the user's own made again from their samples. */
    private suspend fun fillVoices(dir: ModelDir, encoder: RemoteFile?) {
        File(dir.dir, ModelDir.VOICES).mkdirs()
        val builtIn = dir.info.builtIn
        if (library.now.voices.isEmpty()) fetchVoice(ReadyVoices.KATHLEEN, dir)
        val wanted = library.now.voices.map { it.sound }.distinct().filterNot(dir::hasVoice)
        for (sound in wanted) {
            val ready = ReadyVoices.byKey(sound)
            val clip = if (ready == null) clips.read(sound) else null
            when {
                ready != null -> fetchVoice(ready, dir)
                clip != null -> {
                    val file = encoder ?: BuiltInModel.ENCODER.takeIf { builtIn }
                    if (!dir.hasEncoder && file != null) {
                        downloader.fetch(listOf(file), dir.dir) { done, total ->
                            _install.value = JobState(Progress(Progress.Stage.Downloading, done, total))
                        }
                    }
                    if (dir.hasEncoder) VoiceEmbeddingFile.write(dir.voiceFile(sound), encode(clip, dir.encoder), DIM)
                }
            }
        }
        if (dir.voices().isEmpty()) ReadyVoices.downloads.firstOrNull { fetchVoice(it, dir) }
    }

    /** False when there is no such voice for this model. */
    private suspend fun fetchVoice(voice: ReadyVoice, dir: ModelDir, progress: (Long, Long) -> Unit = { _, _ -> }): Boolean {
        if (voice == ReadyVoices.KATHLEEN) {
            // This one comes with the app. Other English models are likely to know it too; the trial tells.
            context.assets.open("voices/${voice.key}.safetensors").use { from ->
                dir.voiceFile(voice.key).outputStream().use { from.copyTo(it) }
            }
            return true
        }
        return try {
            val file = ReadyVoices.file(voice, dir.info.name, dir.info.builtIn)
            downloader.fetch(listOf(file), File(dir.dir, ModelDir.VOICES), progress)
            true
        } catch (e: HttpStatusException) {
            Log.i(TAG, "no ${voice.key} for ${dir.info.name}: ${e.message}")
            false
        }
    }

    /** Has [sound] say something, and notes how much it must be turned up to be as loud as the others. */
    private suspend fun measure(engine: TtsEngine, dir: ModelDir, sound: String) {
        if (dir.hasGain(sound)) return
        val said = engine.synthesize(TRIAL, sound, 1f)
        val audio = FloatArray(said.pcm.size) { said.pcm[it] / 32768f }
        val seconds = audio.size.toFloat() / said.sampleRate
        val loud = Loudness.lufs(audio, said.sampleRate)
        Log.i(TAG, "$sound: $seconds s, $loud LUFS")
        if (loud == null || loud < -60 || seconds !in 2f..25f) throw ProblemException(Problem.Silent)
        dir.writeGain(sound, Loudness.gainTo(Loudness.VOICE_LUFS, audio, said.sampleRate))
    }

    /** Only the files a model needs, whatever folders they are in. Returns the folder the model was in. */
    private suspend fun unpack(uri: Uri, into: File, size: Long): String? {
        into.mkdirs()
        val voices = File(into, ModelDir.VOICES).apply { mkdirs() }
        var folder: String? = null
        var done = 0L
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("can't open the file")
        ZipInputStream(stream.buffered()).use { zip ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/').substringAfterLast('/')
                val target = when {
                    entry.isDirectory -> null
                    name.endsWith(".safetensors") -> File(voices, name)
                    name.endsWith(".onnx") || name in ModelDir.REQUIRED -> File(into, name)
                    else -> null
                }
                if (target == null || target.exists()) continue
                if (name == ModelDir.BUNDLE) folder = entry.name.substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { null }
                target.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > MAX_ZIP) throw ProblemException(Problem.NoModel)
                        out.write(buf, 0, n)
                        currentCoroutineContext().ensureActive()
                    }
                }
                _install.value = JobState(Progress(Progress.Stage.Unpacking, minOf(done, size), size))
            }
        }
        return folder
    }

    private fun describe(uri: Uri): Pair<String, Long> =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) (it.getString(0) ?: "model") to it.getLong(1) else null
        } ?: ("model" to 0L)

    private fun needSpace(bytes: Long) {
        if (context.filesDir.usableSpace < bytes + SPARE) throw ProblemException(Problem.Space)
    }

    // -- voices -------------------------------------------------------------------

    /** Fetches [voice] and adds it to the user's. */
    fun download(voice: ReadyVoice) {
        if (fetching[voice.key]?.isActive == true) return
        fun show(state: JobState?) = _voices.update { if (state == null) it - voice.key else it + (voice.key to state) }
        show(JobState(Progress(Progress.Stage.Downloading)))
        fetching[voice.key] = scope.launch {
            val problem = problemOf {
                val dir = store.current() ?: throw ProblemException(Problem.NoModel)
                val there = fetchVoice(voice, dir) { done, total -> show(JobState(Progress(Progress.Stage.Downloading, done, total))) }
                if (!there) throw ProblemException(Problem.NoVoice)
                show(JobState(Progress(Progress.Stage.Checking)))
                settle(dir, voice.key)
                library.addSound(voice.key, voice.name)
            }
            show(problem?.let { JobState(problem = it) })
        }
    }

    fun cancelDownload(key: String) {
        fetching[key]?.cancel()
    }

    /** Measures a voice that has just arrived. One that can't speak is removed again. */
    private suspend fun settle(dir: ModelDir, sound: String) = voicesLock.withLock {
        engine.forgetVoice(sound)
        residency.beginSynth()
        try {
            measure(engine, dir, sound)
        } catch (e: Exception) {
            dir.removeVoice(sound)
            throw e
        } finally {
            residency.endSynth()
        }
        store.refresh()
    }

    /** Whether making a voice needs a download first, and how large it is. */
    val encoderBytes: Long get() = if (store.current()?.hasEncoder == true) 0 else BuiltInModel.ENCODER.size

    /**
     * Makes a voice from [clip] and returns its sound, ready to be tried. It
     * is kept only once [keep] is called with it.
     */
    suspend fun make(clip: FloatArray, progress: (Progress) -> Unit): Result<String> = withContext(Dispatchers.IO) {
        var made: String? = null
        val problem = problemOf {
            val dir = store.current() ?: throw ProblemException(Problem.NoModel)
            if (!dir.hasEncoder) {
                val file = if (dir.info.builtIn) BuiltInModel.ENCODER else encoderOf(dir.info)
                downloader.fetch(listOf(file), dir.dir) { done, total -> progress(Progress(Progress.Stage.Downloading, done, total)) }
            }
            progress(Progress(Progress.Stage.Checking))
            val sound = OWN + UUID.randomUUID().toString().take(8)
            VoiceEmbeddingFile.write(dir.voiceFile(sound), encode(clip, dir.encoder), DIM)
            settle(dir, sound)
            clips.save(sound, clip)
            made = sound
        }
        made?.let { Result.success(it) } ?: Result.failure(ProblemException(problem ?: Problem.Damaged))
    }

    fun keep(sound: String, name: String): Voice = library.addSound(sound, name)

    private suspend fun encoderOf(info: ModelInfo): RemoteFile =
        info.repo.ifEmpty { null }?.let { repo -> huggingFace.find("https://huggingface.co/$repo/tree/${info.revision}") }
            ?.firstOrNull { it.info.name == info.name }?.encoder ?: throw ProblemException(Problem.NoModel)

    /** Removes [voice], and its sound when no other voice has it. */
    fun remove(voice: Voice) {
        library.remove(voice.id)
        if (library.now.voices.none { it.sound == voice.sound }) discard(voice.sound)
    }

    /** Removes a sound from the phone. */
    fun discard(sound: String) {
        scope.launch {
            voicesLock.withLock {
                store.current()?.removeVoice(sound)
                clips.remove(sound)
                engine.forgetVoice(sound)
                store.refresh()
            }
        }
    }

    /** At the start of the app: voices that were tried but never saved go. */
    fun tidy() {
        val used = library.now.voices.mapTo(HashSet()) { it.sound }
        store.state.value.voices.filter { it.startsWith(OWN) && it !in used }.forEach(::discard)
    }

    companion object {
        private const val TAG = "ModelManager"
        private const val OWN = "own-"
        private const val SPARE = 60_000_000L
        private const val MAX_ZIP = 2_000_000_000L

        /** The size of a step in a voice embedding. */
        private const val DIM = 1024

        /** Long enough to judge how loud a voice is. */
        private const val TRIAL =
            "The weather is lovely today, so we could walk by the river, and talk about our plans for the summer."

        /** What a failed [make] reports. */
        fun problem(e: Throwable?): Problem = (e as? ProblemException)?.problem ?: Problem.Damaged

        /** [clip] as the model hears a voice: a row of [DIM] numbers for every 80 ms. */
        internal fun encode(clip: FloatArray, encoder: File): FloatArray {
            val env = OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(4)
                env.createSession(encoder.path, options).use { session ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(clip), longArrayOf(1, 1, clip.size.toLong())).use { audio ->
                        session.run(mapOf(session.inputNames.first() to audio)).use { result ->
                            val out = result[0] as OnnxTensor
                            check(out.info.shape.last() == DIM.toLong()) { "an unknown kind of encoder" }
                            return FloatArray(out.floatBuffer.remaining()).also { out.floatBuffer.get(it) }
                        }
                    }
                }
            }
        }
    }
}
