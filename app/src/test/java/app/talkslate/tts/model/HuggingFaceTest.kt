package app.talkslate.tts.model

import app.talkslate.tts.model.HuggingFace.Link
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HuggingFaceTest {

    private val needed = listOf(
        "bundle.json", "tokenizer.model", "bos_before_voice.npy",
        "text_conditioner.onnx", "flow_lm_flow.onnx", "mimi_decoder.onnx", "flow_lm_main_int8.onnx",
    )

    /** Hugging Face's listing of [folder]: large files with a SHA-256, small ones with git's checksum. */
    private fun tree(folder: String, names: List<String>) = names.joinToString(",", "[", "]") {
        val path = if (folder.isEmpty()) it else "$folder/$it"
        if (it.endsWith(".onnx")) """{"type":"file","path":"$path","size":1000,"oid":"g-$it","lfs":{"oid":"s-$it","size":1000}}"""
        else """{"type":"file","path":"$path","size":10,"oid":"g-$it"}"""
    }

    private fun offer(names: List<String>, folder: String = "onnx/english") =
        HuggingFace.offer("owner/repo", "c0", folder, JSONArray(tree(folder, names)))

    // -- links ----------------------------------------------------------------

    @Test
    fun `a repository is found by name or address`() {
        val repo = Link("owner/my-repo.v2", "main", "")
        for (link in listOf(
            "owner/my-repo.v2", "  owner/my-repo.v2/ ", "https://huggingface.co/owner/my-repo.v2", "http://www.huggingface.co/owner/my-repo.v2/",
            "huggingface.co/owner/my-repo.v2?library=onnx", "https://hf.co/owner/my-repo.v2#files", "https://huggingface.co/owner/my-repo.v2/tree/main",
        )) assertEquals(link, repo, HuggingFace.parse(link))
    }

    @Test
    fun `a folder or a file in it names the folder and the revision`() {
        val folder = Link("owner/repo", "v1", "onnx/english 2026")
        for (link in listOf(
            "https://huggingface.co/owner/repo/tree/v1/onnx/english%202026",
            "https://huggingface.co/owner/repo/blob/v1/onnx/english%202026/bundle.json",
            "https://huggingface.co/owner/repo/resolve/v1/onnx/english%202026/bundle.json?download=true",
        )) assertEquals(link, folder, HuggingFace.parse(link))
        assertEquals(Link("owner/repo", "main", ""), HuggingFace.parse("https://huggingface.co/owner/repo/blob/main/bundle.json"))
        assertEquals("another page of it", Link("owner/repo", "main", ""), HuggingFace.parse("https://huggingface.co/owner/repo/discussions/4"))
    }

    @Test
    fun `other links lead nowhere`() {
        for (link in listOf(
            "", "owner", "https://huggingface.co/owner", "https://example.org/owner/repo", "https://huggingface.co.example.org/owner/repo",
            "https://huggingface.co/owner/repo/tree/main/../../other", "owner/repo/extra", "two words/repo", "https://huggingface.co/owner/repo/tree/main/100%",
        )) assertNull(link, HuggingFace.parse(link))
    }

    // -- offers ---------------------------------------------------------------

    @Test
    fun `a complete folder is offered with its files at that commit`() {
        val offer = offer(needed + listOf("mimi_encoder.onnx", "README.md"))!!
        assertEquals(ModelInfo("english", "owner/repo", "c0"), offer.info)
        assertEquals(needed.toSet(), offer.files.map { it.name }.toSet())
        assertEquals("the encoder is fetched later", 4 * 1000L + 3 * 10, offer.bytes)
        assertEquals("mimi_encoder.onnx", offer.encoder?.name)
        val graph = offer.files.first { it.name == "mimi_decoder.onnx" }
        assertEquals("https://huggingface.co/owner/repo/resolve/c0/onnx/english/mimi_decoder.onnx", graph.url)
        assertEquals("s-mimi_decoder.onnx" to null, graph.sha256 to graph.gitSha1)
        val small = offer.files.first { it.name == "bundle.json" }
        assertEquals(null to "g-bundle.json", small.sha256 to small.gitSha1)
    }

    @Test
    fun `the main graph is taken small and the others whole, with the other kind as a second choice`() {
        val both = offer(needed + listOf("flow_lm_main.onnx", "mimi_decoder_int8.onnx"))!!.files.map { it.name }
        assertEquals(needed.toSet(), both.toSet())
        val second = needed - "flow_lm_main_int8.onnx" - "mimi_decoder.onnx" + "flow_lm_main.onnx" + "mimi_decoder_int8.onnx"
        assertEquals(second.toSet(), offer(second)!!.files.map { it.name }.toSet())
    }

    @Test
    fun `a folder with something missing is no offer`() {
        for (name in needed) assertNull(name, offer(needed - name))
        assertNull("without the encoder it is", offer(needed)!!.encoder)
    }

    @Test
    fun `a model at the top of a repository is named after it`() {
        val offer = offer(needed, folder = "")!!
        assertEquals("repo", offer.info.name)
        assertEquals("https://huggingface.co/owner/repo/resolve/c0/bundle.json", offer.files.first().url)
    }

    // -- find, with the answers made up ---------------------------------------

    private fun web(vararg folders: String) = FakeWeb { url, _ ->
        val root = "https://huggingface.co/api/models/owner/repo"
        when {
            url.startsWith("$root/revision/") -> Answer(
                """{"sha":"c0","siblings":[${folders.flatMap { f -> needed.map { "{\"rfilename\":\"$f/$it\"}" } }.joinToString(",")}]}""",
            )
            url.startsWith("$root/tree/c0/") -> url.removePrefix("$root/tree/c0/").let { Answer(tree(it, needed)) }
            else -> Answer(404)
        }
    }

    private fun FakeWeb.find(link: String) = runBlocking { HuggingFace(downloader).find(link).map { it.info.name } }

    @Test
    fun `English models are offered, newest name first, the others only without them`() {
        assertEquals(listOf("english_2026-10", "english_2026-04"), web("a/english_2026-04", "a/german", "a/english_2026-10").find("owner/repo"))
        assertEquals(listOf("german", "french"), web("a/french", "a/german").find("owner/repo"))
    }

    @Test
    fun `a link to a folder offers what is in it only`() {
        val web = web("a/english", "ab/english", "a/more/english_2")
        assertEquals(listOf("english_2", "english"), web.find("https://huggingface.co/owner/repo/tree/v1/a"))
        assertEquals("the revision asked for", "https://huggingface.co/api/models/owner/repo/revision/v1", web.asked.first().first)
    }

    @Test
    fun `a folder with a space in its name is asked for as an address`() {
        val web = web("my models/english")
        assertEquals(listOf("english"), web.find("https://huggingface.co/owner/repo/tree/main/my%20models"))
        assertTrue(web.asked.last().first.endsWith("/my%20models/english"))
    }

    @Test
    fun `nothing found is told as such`() {
        assertThrows(NoModelException::class.java) { web().find("owner/repo") }
        assertThrows(NoModelException::class.java) { web("a/english").find("https://huggingface.co/owner/repo/tree/main/b") }
        assertThrows(NoModelException::class.java) { web("a/english").find("https://example.org") }
        assertThrows(HttpStatusException::class.java) { web("a/english").find("owner/other") }
    }
}
