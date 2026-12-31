package app.talkslate.tts.engine.pocket

import java.io.File
import java.io.RandomAccessFile

/**
 * Declares a shorter KV cache on flow_lm_main, in place.
 *
 * The export declares 1000 rows, and every generated frame copies the whole
 * cache. A chunk needs the voice (at most ~200 rows), its text (50) and its
 * audio (234), so 512 is enough. The graph only reads the length through
 * `Shape`, so the output is bit-identical (checked on the desktop,
 * tools/pocket-check).
 *
 * Only the two bytes of each declared cache length change: the file is walked
 * with small reads that skip the weights. Running it again changes nothing.
 *
 * After OnnxShapePatcher in Pocket TTS for Android (MIT, see CREDITS.md).
 */
internal object PocketCachePatch {

    /** Sets every `[1, rows, heads, dim]` state length equal to [from] to [to]. Returns how many changed. */
    fun apply(file: File, from: Int, to: Int): Int {
        require(from in TWO_BYTES && to in TWO_BYTES) { "cache lengths must take two bytes" }
        if (from == to) return 0
        RandomAccessFile(file, "rw").use { raf ->
            val at = lengths(raf, from)
            val bytes = byteArrayOf(((to and 0x7f) or 0x80).toByte(), (to ushr 7).toByte())
            for (p in at) {
                raf.seek(p)
                raf.write(bytes)
            }
            if (at.isNotEmpty()) raf.fd.sync()
            return at.size
        }
    }

    private val TWO_BYTES = 128..16383

    /** File offsets of the length of every state input and output declared as [rows] long. */
    private fun lengths(raf: RandomAccessFile, rows: Int): List<Long> {
        val r = Reader(raf)
        val out = ArrayList<Long>()
        r.fields(0, raf.length()) { model, s, e ->
            if (model == GRAPH) r.fields(s, e) { graph, vs, ve ->
                if (graph in VALUE_INFOS) {
                    var name = ""
                    val dims = ArrayList<Pair<Long, Long>>()
                    r.fields(vs, ve) { f, a, b ->
                        when (f) {
                            1 -> name = r.text(a, b)
                            2 -> r.fields(a, b) { tensor, ts, te -> // TypeProto.tensor_type
                                if (tensor == 1) r.fields(ts, te) { shape, ss, se ->
                                    if (shape == 2) r.fields(ss, se) { dim, ds, de ->
                                        if (dim == 1) r.fields(ds, de) { v, p, _ -> if (v == 1) dims += p to r.varint(p).first }
                                    }
                                }
                            }
                        }
                    }
                    if (dims.size == 4 && dims[1].second == rows.toLong() && STATE.matches(name)) out += dims[1].first
                }
            }
        }
        return out
    }

    private const val GRAPH = 7
    private val VALUE_INFOS = 11..13 // input, output, value_info
    private val STATE = Regex("(out_)?state_\\d+")

    /** The protobuf wire format, read through a small window. */
    private class Reader(private val raf: RandomAccessFile) {
        private val window = ByteArray(4096)
        private var start = -1L
        private var len = 0

        private fun byte(at: Long): Int {
            if (start < 0 || at < start || at >= start + len) {
                raf.seek(at)
                len = raf.read(window)
                start = at
                check(len > 0) { "model file is cut short" }
            }
            return window[(at - start).toInt()].toInt() and 0xff
        }

        fun varint(at: Long): Pair<Long, Long> {
            var p = at
            var v = 0L
            var shift = 0
            while (true) {
                val b = byte(p++)
                v = v or ((b and 0x7f).toLong() shl shift)
                if (b < 0x80) return v to p
                shift += 7
                check(shift < 64) { "model file is damaged" }
            }
        }

        fun text(from: Long, to: Long): String =
            String(ByteArray((to - from).toInt().coerceAtMost(256)) { byte(from + it).toByte() }, Charsets.UTF_8)

        /** [each] gets every field's number and the range of its value. */
        fun fields(from: Long, to: Long, each: (Int, Long, Long) -> Unit) {
            var p = from
            while (p < to) {
                val (key, value) = varint(p)
                val (s, e) = when ((key and 7).toInt()) {
                    0 -> value to varint(value).second
                    1 -> value to value + 8
                    2 -> varint(value).let { (n, q) -> q to q + n }
                    5 -> value to value + 4
                    else -> error("model file is damaged")
                }
                check(e in s..to) { "model file is damaged" }
                each((key ushr 3).toInt(), s, e)
                p = e
            }
        }
    }
}
