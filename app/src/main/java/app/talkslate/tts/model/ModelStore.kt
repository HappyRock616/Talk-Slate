package app.talkslate.tts.model

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What is on the phone now; a new value after every change. */
data class ModelState(
    val model: ModelDir?,
    val voices: Set<String> = emptySet(),
    val previous: ModelDir? = null,
    val revision: Int = 0,
) {
    val ready: Boolean get() = model != null && voices.isNotEmpty()
}

/**
 * The models on this phone: files/models/<id>, with the one in use named in
 * files/models/current. The one before it stays until the next change, so a
 * new model that sounds worse can be undone.
 */
@Singleton
class ModelStore internal constructor(filesDir: File) {

    @Inject constructor(@ApplicationContext context: Context) : this(context.filesDir)

    val root = File(filesDir, "models")

    /** Models are downloaded and unpacked here before they are tried. */
    val incoming = File(root, "incoming")
    private val pointer = File(root, "current")

    private val _state = MutableStateFlow(scan(0))
    val state: StateFlow<ModelState> = _state.asStateFlow()

    fun current(): ModelDir? = _state.value.model

    /** Read the disk again, after a file came or went. */
    fun refresh() {
        _state.value = scan(_state.value.revision + 1)
    }

    /** Use [dir], which must be in [root]. Any model but this one and the one before it is removed. */
    fun use(dir: ModelDir) {
        val old = current()
        require(dir.isComplete()) { "the model is not complete" }
        val next = File(root, "current.new")
        next.writeText(dir.id)
        check(next.renameTo(pointer)) { "couldn't switch models" }
        models().filter { it.id != dir.id && it.id != old?.id }.forEach { it.dir.deleteRecursively() }
        refresh()
    }

    fun removePrevious() {
        _state.value.previous?.dir?.deleteRecursively()
        refresh()
    }

    /** A folder for a model called [name] that isn't taken. */
    fun newDir(name: String): File {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-', '.').ifEmpty { "model" }.take(60)
        return generateSequence(1) { it + 1 }.map { File(root, if (it == 1) safe else "$safe-$it") }
            .first { !it.exists() && it.name != incoming.name && it.name != pointer.name }
    }

    private fun models(): List<ModelDir> =
        root.listFiles().orEmpty().filter { it.isDirectory && it.name != incoming.name }.map(::ModelDir)

    private fun scan(revision: Int): ModelState {
        val id = runCatching { pointer.readText().trim() }.getOrNull()
        val all = models()
        val now = all.firstOrNull { it.id == id }?.takeIf { it.isComplete() }
        return ModelState(now, now?.voices().orEmpty(), all.firstOrNull { it.id != id && it.isComplete() }, revision)
    }
}
