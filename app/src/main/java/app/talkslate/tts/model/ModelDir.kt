package app.talkslate.tts.model

import app.talkslate.tts.engine.pocket.PocketBundle
import java.io.File
import org.json.JSONObject

/** Where a model came from, kept beside it. */
data class ModelInfo(
    /** The model's own name, e.g. english_2026-10_wer_rl: also the folder its ready-made voices are in. */
    val name: String,
    /** "owner/repo", or empty for one from a file. */
    val repo: String = "",
    val revision: String = "",
    val builtIn: Boolean = false,
)

/** One model on the phone: its files, and the voices made for it. */
class ModelDir(val dir: File) {

    val id: String get() = dir.name

    val info: ModelInfo by lazy {
        runCatching { JSONObject(File(dir, INFO).readText()) }.map {
            ModelInfo(it.optString("name"), it.optString("repo"), it.optString("revision"), it.optBoolean("builtIn"))
        }.getOrDefault(ModelInfo(dir.name))
    }

    fun writeInfo(info: ModelInfo) = File(dir, INFO).writeText(
        JSONObject().put("name", info.name).put("repo", info.repo).put("revision", info.revision).put("builtIn", info.builtIn).toString(),
    )

    fun voiceFile(sound: String) = File(dir, "$VOICES/$sound.safetensors")
    fun hasVoice(sound: String): Boolean = voiceFile(sound).isFile
    fun voices(): Set<String> = File(dir, VOICES).listFiles().orEmpty()
        .filter { it.name.endsWith(".safetensors") }.mapTo(LinkedHashSet()) { it.name.removeSuffix(".safetensors") }

    private fun gainFile(sound: String) = File(dir, "$VOICES/$sound.gain")

    /** How much [sound] is turned up or down so that all voices are equally loud; measured when it arrived. */
    fun gainDb(sound: String): Float =
        runCatching { gainFile(sound).readText().trim().toFloat() }.getOrNull()?.takeIf { it.isFinite() } ?: 0f

    fun writeGain(sound: String, db: Float) = gainFile(sound).writeText(db.toString())
    fun hasGain(sound: String): Boolean = gainFile(sound).isFile

    fun removeVoice(sound: String) {
        voiceFile(sound).delete()
        gainFile(sound).delete()
    }

    val encoder: File get() = File(dir, ENCODER)
    val hasEncoder: Boolean get() = encoder.isFile

    /** Everything the engine opens is here. */
    fun isComplete(): Boolean {
        if (REQUIRED.any { !File(dir, it).isFile }) return false
        val graphs = runCatching { PocketBundle.load(File(dir, BUNDLE)).onnxFiles }.getOrNull() ?: return false
        return listOf(graphs.textConditioner, graphs.mimiDecoder, graphs.flowLmMain, graphs.flowLmFlow).all { File(dir, it).isFile }
    }

    fun bytes(): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    companion object {
        const val BUNDLE = "bundle.json"
        const val TOKENIZER = "tokenizer.model"
        const val BOS = "bos_before_voice.npy"
        const val ENCODER = "mimi_encoder.onnx"
        const val VOICES = "voices"
        val REQUIRED = listOf(BUNDLE, TOKENIZER, BOS)
        private const val INFO = "talkslate.json"
    }
}
