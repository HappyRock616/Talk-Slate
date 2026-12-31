package app.talkslate.tts.model

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModelStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val bundle = """{"schema_version":2,"conditioning_dim":1024,"latent_dim":32,"frame_rate":12.5,"sample_rate":24000,
        "samples_per_frame":1920,"max_token_per_chunk":50,"model_recommended_frames_after_eos":null}"""

    private val names = listOf(
        "tokenizer.model", "bos_before_voice.npy", "text_conditioner.onnx", "flow_lm_flow.onnx", "mimi_decoder.onnx", "flow_lm_main_int8.onnx",
    )

    /** Files as a complete model has them, but for [missing]. */
    private fun model(store: ModelStore, name: String, vararg voices: String = arrayOf("alba"), missing: String? = null): ModelDir {
        val dir = store.newDir(name)
        File(dir, ModelDir.VOICES).mkdirs()
        File(dir, ModelDir.BUNDLE).writeText(bundle)
        for (n in names - setOfNotNull(missing)) File(dir, n).writeText("x")
        for (v in voices) ModelDir(dir).voiceFile(v).writeText("x")
        return ModelDir(dir)
    }

    /** [ModelStore.use]. Its file is moved aside first: Android renames over a file, a Windows PC doesn't. */
    private fun ModelStore.switchTo(dir: ModelDir) {
        File(root, "current").renameTo(File(tmp.root, "was-${System.nanoTime()}"))
        use(dir)
    }

    private fun store() = ModelStore(tmp.root)
    private fun ModelStore.ids() = state.value.let { it.model?.id to it.previous?.id }

    @Test
    fun `a phone without a model isn't ready`() {
        val store = store()
        assertNull(store.current())
        assertFalse(store.state.value.ready)
    }

    @Test
    fun `the model put in use is there after a restart, with its voices`() {
        val store = store()
        store.use(model(store, "one", "alba", "eve"))
        for (s in listOf(store, store())) {
            assertEquals("one", s.current()?.id)
            assertEquals(setOf("alba", "eve"), s.state.value.voices)
            assertTrue(s.state.value.ready)
        }
    }

    @Test
    fun `the one before stays for going back, older ones go`() {
        val store = store()
        val one = model(store, "one").also { store.switchTo(it) }
        val two = model(store, "two").also { store.switchTo(it) }
        assertEquals("two" to "one", store.ids())

        val three = model(store, "three").also { store.switchTo(it) }
        assertEquals("three" to "two", store.ids())
        assertFalse(one.dir.exists())

        store.switchTo(two)
        assertEquals("and forth again", "two" to "three", store.ids())
        store.removePrevious()
        assertEquals("two" to null, store.ids())
        assertFalse(three.dir.exists())
    }

    @Test
    fun `an incomplete model is never put in use`() {
        val store = store()
        store.use(model(store, "one"))
        for (missing in names) {
            val broken = model(store, "broken", missing = missing)
            assertFalse(missing, broken.isComplete())
            assertThrows(IllegalArgumentException::class.java) { store.use(broken) }
        }
        store.refresh()
        assertEquals("nor offered to go back to", "one" to null, store.ids())
    }

    @Test
    fun `a model that lost a file is passed over, and a bundle no one can read too`() {
        val store = store()
        val one = model(store, "one").also(store::use)
        File(one.dir, "mimi_decoder.onnx").renameTo(File(tmp.root, "elsewhere"))
        store.refresh()
        assertNull(store.current())
        assertFalse(store().state.value.ready)

        val two = model(store, "two")
        File(two.dir, ModelDir.BUNDLE).writeText("not a bundle")
        assertFalse(two.isComplete())
    }

    @Test
    fun `without a voice it isn't ready, and each change is told`() {
        val store = store()
        val one = model(store, "one", *emptyArray()).also(store::use)
        assertFalse(store.state.value.ready)
        val before = store.state.value
        one.voiceFile("eve").writeText("x")
        store.refresh()
        assertTrue(store.state.value.ready)
        assertTrue(store.state.value.revision > before.revision)
        one.removeVoice("eve")
        store.refresh()
        assertFalse(store.state.value.ready)
    }

    @Test
    fun `half-fetched models are not counted`() {
        val store = store()
        File(store.incoming, "voices").mkdirs()
        File(store.incoming, ModelDir.BUNDLE).writeText(bundle)
        for (n in names) File(store.incoming, n).writeText("x")
        store.refresh()
        assertEquals(null to null, store.ids())
    }

    @Test
    fun `folder names are safe, and never one that is taken`() {
        val store = store()
        assertEquals("a-b-c", store.newDir("a/b c").name)
        assertEquals("model", store.newDir("../..").name)
        assertEquals("incoming-2", store.newDir("incoming").name)
        assertEquals("current-2", store.newDir("current").name)
        store.newDir("one").mkdirs()
        assertEquals("one-2", store.newDir("one").name)
        assertEquals(store.root, store.newDir("one").parentFile)
    }

    @Test
    fun `what is known of a model and its voices is kept beside it`() {
        val dir = model(store(), "one")
        assertEquals(ModelInfo("one"), dir.info)
        assertEquals(0f, dir.gainDb("alba"), 0f)
        assertFalse(dir.hasGain("alba"))
        val info = ModelInfo("english", "owner/repo", "c0", builtIn = true)
        dir.writeInfo(info)
        dir.writeGain("alba", -3.5f)
        val again = ModelDir(dir.dir)
        assertEquals(info, again.info)
        assertEquals(-3.5f, again.gainDb("alba"), 0f)
        again.removeVoice("alba")
        assertFalse(again.hasVoice("alba") || again.hasGain("alba"))
    }
}
