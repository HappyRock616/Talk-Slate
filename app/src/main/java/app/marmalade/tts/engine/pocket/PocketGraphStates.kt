package app.marmalade.tts.engine.pocket

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo

/**
 * State manifests read from a graph's own inputs, for a bundle whose
 * `bundle.json` has none (schema 2, the October 2026 English model on).
 *
 * That exporter's convention: every `state_N` input has an `out_state_N`
 * output, and all of them start at zero. flow_lm_main's come in threes per
 * transformer layer: keys and values `[1, rows, heads, dim]` in half
 * precision, then the position.
 */
internal object PocketGraphStates {

    fun manifestOf(session: OrtSession): List<PocketBundle.StateSpec> =
        manifestOf(
            session.inputInfo.mapValues { (name, node) ->
                val info = node.info as TensorInfo
                val dtype = when (info.type) {
                    OnnxJavaType.FLOAT -> PocketBundle.StateDtype.FLOAT32
                    OnnxJavaType.FLOAT16 -> PocketBundle.StateDtype.FLOAT16
                    OnnxJavaType.INT64 -> PocketBundle.StateDtype.INT64
                    OnnxJavaType.BOOL -> PocketBundle.StateDtype.BOOL
                    else -> if (name.startsWith(PREFIX)) error("$name has unsupported type ${info.type}") else PocketBundle.StateDtype.INT64
                }
                dtype to info.shape
            },
            session.outputNames,
        )

    internal fun manifestOf(
        inputs: Map<String, Pair<PocketBundle.StateDtype, LongArray>>,
        outputs: Set<String>,
    ): List<PocketBundle.StateSpec> =
        inputs.keys.filter { it.startsWith(PREFIX) }
            .sortedBy { it.removePrefix(PREFIX).toInt() }
            .mapIndexed { i, name ->
                val (dtype, declared) = inputs.getValue(name)
                check("out_$name" in outputs) { "graph has $name but no out_$name" }
                // A symbolic axis (-1) starts empty.
                val shape = LongArray(declared.size) { maxOf(0L, declared[it]) }
                val empty = shape.any { it == 0L }
                PocketBundle.StateSpec(
                    index = i,
                    inputName = name,
                    outputName = "out_$name",
                    dtype = dtype,
                    fill = if (empty) PocketBundle.StateFill.EMPTY else PocketBundle.StateFill.ZEROS,
                    shape = shape,
                )
            }

    /** Whether [manifest] is the keys, values, position layout a saved voice maps onto. */
    fun isSplitCache(manifest: List<PocketBundle.StateSpec>): Boolean =
        manifest.isNotEmpty() && manifest.size % 3 == 0 && manifest.chunked(3).all { (k, v, step) ->
            PocketCacheShapes.isHalfCache(k) && PocketCacheShapes.isHalfCache(v) && k.shape.contentEquals(v.shape) &&
                step.dtype == PocketBundle.StateDtype.INT64
        }

    private const val PREFIX = "state_"
}
