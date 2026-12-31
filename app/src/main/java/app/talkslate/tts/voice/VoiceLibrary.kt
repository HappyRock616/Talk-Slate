package app.talkslate.tts.voice

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * A voice the user can pick: which [sound] it has and how it speaks. Two
 * voices can share a sound, one slow for books and one quick for messages.
 */
data class Voice(
    val id: String,
    val name: String,
    /** The voice file's name in the model folder, see [app.talkslate.tts.model.ModelDir.voiceFile]. */
    val sound: String,
    val speed: Float = 1f,
    /** Extra silence between sentences, ms; 0 leaves the voice's own pauses. */
    val pauseMs: Int = 0,
    val effectId: String? = null,
)

/** An app that has its own voice. */
data class AppRoute(val packageName: String, val label: String, val voiceId: String)

data class Library(
    val voices: List<Voice> = emptyList(),
    val routes: List<AppRoute> = emptyList(),
    /** Speaks for every app without a voice of its own. */
    val defaultId: String? = null,
    /** Speaks inside Talk Slate; null follows [defaultId]. */
    val ownId: String? = null,
) {
    fun byId(id: String?): Voice? = id?.let { voices.firstOrNull { v -> v.id == it } }
    val default: Voice? get() = byId(defaultId) ?: voices.firstOrNull()
    val own: Voice? get() = byId(ownId) ?: default

    /** The voice set for the app with [packages] (one app can run under several names); null when none is. */
    fun forApp(packages: Collection<String>): Voice? =
        routes.firstOrNull { it.packageName in packages }?.let { byId(it.voiceId) }
}

/**
 * The user's voices and which app speaks with which, in one small file. Read
 * at once when first needed: the system speech service asks before it speaks.
 */
@Singleton
class VoiceLibrary internal constructor(private val file: File) {

    @Inject constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "voices.json"))

    private val _library = MutableStateFlow(read())
    val library: StateFlow<Library> = _library.asStateFlow()
    val now: Library get() = _library.value

    /** Adds a voice with [sound] unless there is one; the first voice becomes the default. */
    fun addSound(sound: String, name: String): Voice {
        now.voices.firstOrNull { it.sound == sound }?.let { return it }
        val voice = Voice(newId(), freeName(name), sound)
        change { it.copy(voices = it.voices + voice, defaultId = it.defaultId ?: voice.id) }
        return voice
    }

    fun save(voice: Voice) = change { lib ->
        val named = voice.copy(name = freeName(voice.name.trim().ifEmpty { lib.byId(voice.id)?.name ?: "Voice" }, voice.id))
        lib.copy(voices = lib.voices.map { if (it.id == voice.id) named else it })
    }

    fun duplicate(voice: Voice): Voice {
        val copy = voice.copy(id = newId(), name = freeName(voice.name))
        change { lib ->
            val at = lib.voices.indexOfFirst { it.id == voice.id }
            lib.copy(voices = lib.voices.toMutableList().apply { add(at + 1, copy) })
        }
        return copy
    }

    /** Removes the voice; apps that used it go back to the default. */
    fun remove(id: String) = change { lib ->
        val left = lib.voices.filter { it.id != id }
        lib.copy(
            voices = left,
            routes = lib.routes.filter { it.voiceId != id },
            defaultId = if (lib.defaultId == id) left.firstOrNull()?.id else lib.defaultId,
            ownId = lib.ownId.takeIf { it != id },
        )
    }

    fun setDefault(id: String) = change { it.copy(defaultId = id) }
    fun setOwn(id: String) = change { it.copy(ownId = id) }

    fun setRoute(packageName: String, label: String, voiceId: String) = change { lib ->
        val route = AppRoute(packageName, label, voiceId)
        val at = lib.routes.indexOfFirst { it.packageName == packageName }
        lib.copy(routes = if (at < 0) lib.routes + route else lib.routes.toMutableList().also { it[at] = route })
    }

    fun removeRoute(packageName: String) =
        change { lib -> lib.copy(routes = lib.routes.filter { it.packageName != packageName }) }

    /** [name], or "name 2", "name 3"…: apps pick a voice by its name. The voice [own] may keep its. */
    fun freeName(name: String, own: String? = null): String {
        val base = name.trim().ifEmpty { "Voice" }.replace(Regex(" \\d+$"), "")
        val taken = now.voices.filter { it.id != own }.mapTo(HashSet()) { it.name.lowercase() }
        if (name.trim().isNotEmpty() && name.trim().lowercase() !in taken) return name.trim()
        return generateSequence(2) { it + 1 }.map { "$base $it" }.first { it.lowercase() !in taken }
    }

    private fun newId() = UUID.randomUUID().toString()

    @Synchronized
    private fun change(edit: (Library) -> Library) {
        val next = edit(_library.value)
        if (next == _library.value) return
        write(next)
        _library.value = next
    }

    private fun write(lib: Library) {
        val json = JSONObject()
            .put("voices", JSONArray(lib.voices.map { v ->
                JSONObject().put("id", v.id).put("name", v.name).put("sound", v.sound).put("speed", v.speed.toDouble())
                    .put("pauseMs", v.pauseMs).putOpt("effect", v.effectId)
            }))
            .put("apps", JSONArray(lib.routes.map { r ->
                JSONObject().put("package", r.packageName).put("label", r.label).put("voice", r.voiceId)
            }))
            .putOpt("default", lib.defaultId)
            .putOpt("own", lib.ownId)
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(json.toString().toByteArray())
            atomic.finishWrite(out)
        } catch (t: Throwable) {
            atomic.failWrite(out)
            throw t
        }
    }

    private fun read(): Library {
        if (!file.isFile) return Library()
        return try {
            val json = JSONObject(AtomicFile(file).readFully().decodeToString())
            fun list(name: String): List<JSONObject> =
                json.optJSONArray(name)?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
            fun JSONObject.text(name: String) = optString(name).ifEmpty { null }
            val voices = list("voices").map {
                Voice(
                    it.getString("id"), it.getString("name"), it.getString("sound"),
                    it.optDouble("speed", 1.0).toFloat().coerceIn(MIN_SPEED, MAX_SPEED), it.optInt("pauseMs"), it.text("effect"),
                )
            }
            val routes = list("apps").map { AppRoute(it.getString("package"), it.getString("label"), it.getString("voice")) }
            Library(voices, routes, json.text("default"), json.text("own"))
        } catch (e: Exception) {
            Log.w("VoiceLibrary", "the voice list is unreadable; starting with an empty one", e)
            Library()
        }
    }

    companion object {
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3f
    }
}
