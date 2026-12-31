package app.talkslate.tts.engine.pocket

import kotlin.math.pow

/**
 * The decoder's float output → PCM16 at the voice's level: [scale] by the
 * gain measured when the voice arrived ([app.talkslate.tts.model.ModelDir.gainDb]),
 * then [PocketLimiter], then [toPcm16].
 */
internal object PocketPcm {

    fun dbToLinear(db: Float): Float = 10f.pow(db / 20f)

    /** Multiplies [samples] by [gain] in place. */
    fun scale(samples: FloatArray, gain: Float) {
        if (gain == 1f) return
        for (i in samples.indices) samples[i] *= gain
    }

    /** Limited samples (|x| ≤ −1.5 dBFS) → PCM16, truncating; the clamp only guards against misuse. */
    fun toPcm16(samples: FloatArray): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            // A NaN becomes 0 in toInt().
            out[i] = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        return out
    }
}
