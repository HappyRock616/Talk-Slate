package app.talkslate.tts.engine.pocket

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What a chunk starts from: a voice embedding still to run through the model, or one that already has. */
internal sealed interface PocketVoice {
    /** `[frames, conditioningDim]`, flat. */
    class Embedding(val data: FloatArray) : PocketVoice

    class Saved(val voice: PocketSavedVoice) : PocketVoice

    companion object {
        /** The voice in [file]: one of Kyutai's, or an embedding made on the phone ([VoiceEmbeddingFile]). */
        fun read(file: File, dim: Int): PocketVoice =
            VoiceEmbeddingFile.read(file, dim)?.let(::Embedding) ?: Saved(PocketSavedVoice.read(file))
    }
}

/**
 * A voice as the encoder hears it: tensor `audio_prompt`, F16 or F32
 * `[frames, dim]`, in a safetensors file. The same format Kyutai's older
 * voices use.
 */
internal object VoiceEmbeddingFile {
    private const val TENSOR = "audio_prompt"

    /** Null when [file] isn't an embedding. */
    fun read(file: File, dim: Int): FloatArray? {
        val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.capacity() > 8) { "$file is not a voice file" }
        val headerSize = bytes.getLong(0)
        require(headerSize in 2..minOf(bytes.capacity() - 8L, 1L shl 20)) { "$file is not a voice file" }
        val t = JSONObject(String(bytes.array(), 8, headerSize.toInt(), Charsets.UTF_8)).optJSONObject(TENSOR) ?: return null
        val shape = t.getJSONArray("shape").let { a -> List(a.length()) { a.getInt(it) } }
        require(shape.last() == dim) { "this voice was made for another model" }
        val n = shape.fold(1) { a, b -> Math.multiplyExact(a, b) }
        val from = 8 + headerSize.toInt() + t.getJSONArray("data_offsets").getInt(0)
        return when (t.getString("dtype")) {
            "F16" -> FloatArray(n) { halfToFloat(bytes.getShort(from + it * 2)) }
            "F32" -> FloatArray(n) { bytes.getFloat(from + it * 4) }
            else -> throw IllegalArgumentException("$file has an unknown number format")
        }
    }

    fun write(file: File, data: FloatArray, dim: Int) {
        val header = """{"$TENSOR":{"dtype":"F16","shape":[${data.size / dim},$dim],"data_offsets":[0,${data.size * 2}]}}""".toByteArray()
        val out = ByteBuffer.allocate(8 + header.size + data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        out.putLong(header.size.toLong()).put(header)
        for (v in data) out.putShort(PocketSavedVoice.floatToHalf(v))
        file.writeBytes(out.array())
    }

    internal fun halfToFloat(h: Short): Float {
        val bits = h.toInt() and 0xffff
        val sign = if (bits and 0x8000 != 0) -1f else 1f
        val exp = (bits ushr 10) and 0x1f
        val m = bits and 0x3ff
        return sign * when (exp) {
            0 -> m * (1f / (1 shl 24))
            31 -> if (m == 0) Float.POSITIVE_INFINITY else Float.NaN
            else -> Float.fromBits(((exp + 112) shl 23) or (m shl 13))
        }
    }
}

/**
 * A voice as the model remembers it: Kyutai's `embeddings/<voice>.safetensors`,
 * the transformer's keys and values after reading the voice prompt. Loading
 * one skips the prompt run, so the first sound comes sooner.
 *
 * Per layer the file holds `transformer.layers.N.self_attn/cache`, float32
 * `[2, 1, frames, heads, dim]` (keys, then values), and `…/offset`, the
 * number of rows written. It fits only the model it was made with.
 */
internal class PocketSavedVoice private constructor(
    /** Cache rows the voice takes. */
    val rows: Int,
    private val rowSize: Int,
    /** Per layer: keys and values, half precision, `rows × rowSize` each. */
    private val layers: List<Pair<ShortArray, ShortArray>>,
) {
    /** Fresh states for [manifest] ([PocketGraphStates.isSplitCache]) holding this voice. */
    fun states(manifest: List<PocketBundle.StateSpec>): PocketStates {
        require(PocketGraphStates.isSplitCache(manifest) && manifest.size == layers.size * 3) { WRONG_MODEL }
        val states = initStates(manifest)
        for ((i, layer) in layers.withIndex()) {
            val (k, v, step) = manifest.subList(i * 3, i * 3 + 3)
            require(k.shape[1] > rows && k.shape[2] * k.shape[3] == rowSize.toLong()) { WRONG_MODEL }
            states.getValue(k.inputName).write(layer.first)
            states.getValue(v.inputName).write(layer.second)
            states.getValue(step.inputName).write(rows.toLong())
        }
        return states
    }

    companion object {
        private const val WRONG_MODEL = "this voice was made for another model"
        private const val MAX_HEADER = 1 shl 20

        fun read(file: File): PocketSavedVoice = RandomAccessFile(file, "r").use { raf ->
            fun bytes(at: Long, size: Int): ByteBuffer {
                require(at >= 0 && size >= 0 && at + size <= raf.length()) { "$file is cut short" }
                val b = ByteArray(size)
                raf.seek(at)
                raf.readFully(b)
                return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            }
            val headerSize = bytes(0, 8).long
            require(headerSize in 2..MAX_HEADER) { "$file is not a voice file" }
            val header = JSONObject(String(bytes(8, headerSize.toInt()).array(), Charsets.UTF_8))
            fun tensor(name: String, dtype: String): Pair<LongArray, ByteBuffer> {
                val t = header.optJSONObject(name)
                require(t != null && t.getString("dtype") == dtype) { WRONG_MODEL }
                val shape = t.getJSONArray("shape").let { a -> LongArray(a.length()) { a.getLong(it) } }
                val at = t.getJSONArray("data_offsets")
                return shape to bytes(8 + headerSize + at.getLong(0), Math.toIntExact(at.getLong(1) - at.getLong(0)))
            }
            var rows = -1
            var rowSize = -1
            val layers = ArrayList<Pair<ShortArray, ShortArray>>()
            while (header.has("transformer.layers.${layers.size}.self_attn/cache")) {
                val layer = "transformer.layers.${layers.size}.self_attn"
                val (shape, data) = tensor("$layer/cache", "F32")
                require(shape.size == 5 && shape[0] == 2L && shape[1] == 1L) { WRONG_MODEL }
                val n = tensor("$layer/offset", "I64").second.long
                val size = Math.toIntExact(shape[3] * shape[4])
                require(n in 1..shape[2] && (rows < 0 || (n == rows.toLong() && size == rowSize))) { WRONG_MODEL }
                rows = n.toInt()
                rowSize = size
                val floats = data.asFloatBuffer()
                val half = Math.toIntExact(shape[2]) * size
                require(floats.remaining() == 2 * half) { "$file is damaged" }
                fun part(start: Int) = ShortArray(rows * size) { floatToHalf(floats.get(start + it)) }
                layers += part(0) to part(half)
            }
            require(layers.isNotEmpty()) { WRONG_MODEL }
            PocketSavedVoice(rows, rowSize, layers)
        }

        /** IEEE half precision, rounding to nearest even ([android.util.Half] isn't on the test JVM). */
        internal fun floatToHalf(value: Float): Short {
            val bits = value.toRawBits()
            val sign = (bits ushr 16) and 0x8000
            val exp = (bits ushr 23) and 0xff
            var mantissa = bits and 0x7fffff
            if (exp == 0xff) return (sign or 0x7c00 or (if (mantissa != 0) 0x200 else 0)).toShort()
            val e = exp - 112
            if (e >= 31) return (sign or 0x7c00).toShort()
            if (e <= 0) {
                if (e < -10) return sign.toShort()
                mantissa = mantissa or 0x800000
                val shift = 14 - e
                val half = 1 shl (shift - 1)
                var m = mantissa ushr shift
                val rest = mantissa and ((1 shl shift) - 1)
                if (rest > half || (rest == half && m and 1 == 1)) m++
                return (sign or m).toShort()
            }
            var h = (e shl 10) or (mantissa ushr 13)
            val rest = mantissa and 0x1fff
            if (rest > 0x1000 || (rest == 0x1000 && h and 1 == 1)) h++ // may carry into the exponent, which is right
            return (sign or h).toShort()
        }
    }
}
