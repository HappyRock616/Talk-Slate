package app.talkslate.tts.model

import java.net.URLDecoder
import java.net.URLEncoder
import javax.inject.Inject
import org.json.JSONArray
import org.json.JSONObject

/** A model that can be downloaded. */
data class ModelOffer(val info: ModelInfo, val files: List<RemoteFile>, val encoder: RemoteFile?) {
    val bytes: Long get() = files.sumOf { it.size }
}

class NoModelException : Exception("No Pocket TTS model there")

/** Finds Pocket TTS models, as ONNX files with a bundle.json, in a Hugging Face repository. */
class HuggingFace @Inject constructor(private val downloader: Downloader) {

    data class Link(val repo: String, val revision: String, val folder: String)

    /** The models behind [link]: the English ones, or all of them when none says so. */
    suspend fun find(link: String): List<ModelOffer> {
        val at = parse(link) ?: throw NoModelException()
        val repo = JSONObject(downloader.text("$API/${at.repo}/revision/${encoded(at.revision)}"))
        val commit = repo.getString("sha")
        val names = repo.getJSONArray("siblings").let { a -> List(a.length()) { a.getJSONObject(it).getString("rfilename") } }
        val folders = names.filter { it.substringAfterLast('/') == ModelDir.BUNDLE }.map { it.substringBeforeLast('/', "") }
            .filter { it == at.folder || at.folder.isEmpty() || it.startsWith(at.folder + "/") }
        val english = folders.filter { "english" in it.lowercase() }
        val offers = english.ifEmpty { folders }.sortedDescending().take(MAX_OFFERS).mapNotNull { folder ->
            val inside = if (folder.isEmpty()) "" else "/" + address(folder)
            offer(at.repo, commit, folder, JSONArray(downloader.text("$API/${at.repo}/tree/$commit$inside")))
        }
        return offers.ifEmpty { throw NoModelException() }
    }

    companion object {
        private const val API = "https://huggingface.co/api/models"
        private const val MAX_OFFERS = 8
        private val REPO = Regex("[\\w.-]+/[\\w.-]+")
        private val ADDRESS = Regex("^(?:https?://)?(?:www\\.)?(?:huggingface\\.co|hf\\.co)/(.+)$")

        /** "owner/repo", or the address of a repository, a folder in it, or its bundle.json. */
        fun parse(link: String): Link? {
            val text = link.trim().substringBefore('?').substringBefore('#').trimEnd('/')
            val path = if (REPO.matches(text)) text else ADDRESS.find(text)?.groupValues?.get(1) ?: return null
            val parts = try {
                path.split('/').map { URLDecoder.decode(it, "UTF-8") }.filter { it.isNotEmpty() }
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (parts.size < 2 || !REPO.matches("${parts[0]}/${parts[1]}") || ".." in parts) return null
            val inside = parts.size > 3 && parts[2] in setOf("tree", "blob", "resolve")
            val folder = if (inside) parts.drop(4).joinToString("/").removeSuffix(ModelDir.BUNDLE).trimEnd('/') else ""
            return Link("${parts[0]}/${parts[1]}", if (inside) parts[3] else "main", folder)
        }

        private fun encoded(name: String) = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        private fun address(path: String) = path.split('/').joinToString("/", transform = ::encoded)

        /** The model in [folder], or null when a file is missing. [tree] is Hugging Face's listing of it. */
        internal fun offer(repo: String, commit: String, folder: String, tree: JSONArray): ModelOffer? {
            val files = HashMap<String, RemoteFile>()
            for (i in 0 until tree.length()) {
                val f = tree.getJSONObject(i)
                if (f.optString("type") != "file") continue
                val path = f.getString("path")
                val lfs = f.optJSONObject("lfs")
                val name = path.substringAfterLast('/')
                files[name] = RemoteFile(
                    url = "https://huggingface.co/$repo/resolve/$commit/${address(path)}",
                    name = name,
                    size = f.getLong("size"),
                    sha256 = lfs?.getString("oid"),
                    gitSha1 = if (lfs == null) f.getString("oid") else null,
                )
            }
            // The same choice as PocketBundle's: the main graph as int8, the others in full.
            fun graph(first: String, second: String) = files[first] ?: files[second]
            val graphs = listOf("text_conditioner", "flow_lm_flow", "mimi_decoder")
                .map { graph("$it.onnx", "${it}_int8.onnx") } + graph("flow_lm_main_int8.onnx", "flow_lm_main.onnx")
            val all = ModelDir.REQUIRED.map { files[it] } + graphs
            if (all.any { it == null }) return null
            val name = folder.substringAfterLast('/').ifEmpty { repo.substringAfter('/') }
            return ModelOffer(ModelInfo(name, repo, commit), all.filterNotNull(), files[ModelDir.ENCODER])
        }
    }
}
