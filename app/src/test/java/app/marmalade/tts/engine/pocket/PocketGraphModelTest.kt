package app.marmalade.tts.engine.pocket

import app.marmalade.tts.engine.pocket.PocketBundle.StateDtype
import app.marmalade.tts.engine.pocket.PocketBundle.StateFill
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Schema 2 models (October 2026 on): states read from the graphs, saved voices, the shorter cache. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PocketGraphModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun layerInputs(rows: Long = 8, layers: Int = 2) = buildMap {
        put("sequence", StateDtype.FLOAT32 to longArrayOf(1, -1, 32))
        for (l in 0 until layers) {
            put("state_${l * 3}", StateDtype.FLOAT16 to longArrayOf(1, rows, 2, 2))
            put("state_${l * 3 + 1}", StateDtype.FLOAT16 to longArrayOf(1, rows, 2, 2))
            put("state_${l * 3 + 2}", StateDtype.INT64 to longArrayOf(1))
        }
    }

    private fun manifest(rows: Long = 8, layers: Int = 2) =
        layerInputs(rows, layers).let { i -> PocketGraphStates.manifestOf(i, i.keys.mapTo(HashSet()) { "out_$it" }) }

    @Test fun `a schema 2 bundle names no states and finds its graphs`() {
        val json = """{"schema_version":2,"conditioning_dim":1024,"latent_dim":32,"frame_rate":12.5,"sample_rate":24000,
            "samples_per_frame":1920,"max_token_per_chunk":50,"model_recommended_frames_after_eos":null,
            "insert_bos_before_voice":true,"replace_characters":{"’":"'"}}"""
        val file = tmp.newFile("bundle.json").apply { writeText(json) }
        tmp.newFile("mimi_decoder_int8.onnx")
        val b = PocketBundle.load(file)
        assertTrue(b.statesFromGraphs)
        assertFalse(b.onnxFiles.namesEncoder)
        assertEquals("flow_lm_main_int8.onnx", b.onnxFiles.flowLmMain)
        assertEquals("flow_lm_flow.onnx", b.onnxFiles.flowLmFlow)
        assertEquals("the only decoder there", "mimi_decoder_int8.onnx", b.onnxFiles.mimiDecoder)
    }

    @Test fun `states come from the graph in number order and start at zero`() {
        val m = manifest(layers = 4)
        assertEquals((0 until 12).map { "state_$it" }, m.map { it.inputName })
        assertTrue(m.all { it.fill == StateFill.ZEROS })
        assertTrue(PocketGraphStates.isSplitCache(m))
        assertEquals(8, PocketCacheShapes.flowRows(m))
        val growing = PocketGraphStates.manifestOf(mapOf("state_0" to (StateDtype.FLOAT32 to longArrayOf(1, 4, -1))), setOf("out_state_0"))
        assertEquals(StateFill.EMPTY, growing.single().fill)
        assertThrows(IllegalStateException::class.java) { PocketGraphStates.manifestOf(layerInputs(), emptySet()) }
    }

    @Test fun `a ring as long as the context decodes one frame at a time`() {
        val m = manifest(rows = 250)
        assertEquals(1, PocketMimiBatch.maxExactBatch(PocketMimiBatch.ringCapacity(m)))
    }

    private fun voiceFile(rows: Int, layers: Int = 2, value: (Int) -> Float = { it / 8f }): File {
        val header = JSONObject()
        val data = ByteArrayOutputStream()
        fun put(name: String, dtype: String, shape: List<Int>, bytes: ByteArray) {
            header.put(name, JSONObject().put("dtype", dtype).put("shape", JSONArray(shape))
                .put("data_offsets", JSONArray(listOf(data.size(), data.size() + bytes.size))))
            data.write(bytes)
        }
        for (l in 0 until layers) {
            val n = 2 * rows * 4
            put("transformer.layers.$l.self_attn/cache", "F32", listOf(2, 1, rows, 2, 2),
                ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN).apply { repeat(n) { putFloat(value(it)) } }.array())
            put("transformer.layers.$l.self_attn/offset", "I64", listOf(1),
                ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(rows.toLong()).array())
        }
        val h = header.toString().toByteArray()
        return tmp.newFile().apply {
            writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array() + h + data.toByteArray())
        }
    }

    @Test fun `a saved voice fits its own model only`() {
        val v = PocketSavedVoice.read(voiceFile(rows = 3))
        assertEquals(3, v.rows)
        assertEquals(6, v.states(manifest()).size)
        assertThrows(IllegalArgumentException::class.java) { v.states(manifest(layers = 3)) }
        assertThrows("no room left to speak", IllegalArgumentException::class.java) { v.states(manifest(rows = 3)) }
    }

    @Test fun `a damaged voice file is refused`() {
        val good = voiceFile(rows = 3)
        val cut = tmp.newFile().apply { writeBytes(good.readBytes().copyOf(good.length().toInt() - 9)) }
        assertThrows(IllegalArgumentException::class.java) { PocketSavedVoice.read(cut) }
        val junk = tmp.newFile().apply { writeBytes(ByteArray(64) { 0x7f }) }
        assertThrows(IllegalArgumentException::class.java) { PocketSavedVoice.read(junk) }
    }

    @Test fun `half precision matches the platform's`() {
        val values = listOf(0f, -0f, 1f, -2.5f, 0.1f, 65504f, 65520f, 1e9f, 6.1e-5f, 3e-6f, 5.9e-8f, 2.9e-8f, 1e-9f, 2047.5f, Float.POSITIVE_INFINITY)
        for (f in values + (1..2000).map { (it - 1000) * 0.00737f }) {
            assertEquals("$f", android.util.Half.toHalf(f), PocketSavedVoice.floatToHalf(f))
        }
    }

    // -- a tiny model file, written by hand --

    private fun varint(v: Int): ByteArray = ByteArrayOutputStream().apply {
        var x = v
        while (x >= 0x80) { write(x and 0x7f or 0x80); x = x ushr 7 }
        write(x)
    }.toByteArray()

    private fun msg(field: Int, body: ByteArray) = varint(field shl 3 or 2) + varint(body.size) + body
    private fun num(field: Int, v: Int) = varint(field shl 3) + varint(v)

    private fun value(name: String, vararg dims: Int): ByteArray {
        val shape = dims.fold(ByteArray(0)) { a, d -> a + msg(1, num(1, d)) }
        return msg(1, name.toByteArray()) + msg(2, msg(1, num(1, 10) + msg(2, shape)))
    }

    @Test fun `only the cache lengths change, there and back`() {
        val graph = msg(5, ByteArray(9000) { 0x5a }) + // weights, longer than the read window
            msg(11, value("sequence", 1, 1000, 32)) +
            msg(11, value("state_0", 1, 1000, 16, 64)) +
            msg(11, value("state_2", 1000)) +
            msg(12, value("out_state_0", 1, 1000, 16, 64)) +
            msg(13, value("inner", 1, 1000, 16, 64))
        val original = num(1, 8) + msg(7, graph)
        val f = tmp.newFile().apply { writeBytes(original) }
        assertEquals(2, PocketCachePatch.apply(f, 1000, 512))
        assertEquals("a second run finds nothing", 0, PocketCachePatch.apply(f, 1000, 512))
        val patched = f.readBytes()
        assertEquals(original.size, patched.size)
        assertEquals("two bytes for each of two lengths", 4, original.indices.count { original[it] != patched[it] })
        assertEquals(2, PocketCachePatch.apply(f, 512, 1000))
        assertArrayEquals(original, f.readBytes())
    }
}
