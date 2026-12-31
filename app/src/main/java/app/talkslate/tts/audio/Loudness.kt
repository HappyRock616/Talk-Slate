package app.talkslate.tts.audio

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/** How loud speech sounds, by ITU-R BS.1770: LUFS, for mono audio. */
object Loudness {

    /** All voices are brought to this, about as loud as the phone's other speech. */
    const val VOICE_LUFS = -15f

    /** A recording a voice is made from. */
    const val CLIP_LUFS = -22f

    /** Null for silence, or audio under 0.4 s. */
    fun lufs(audio: FloatArray, sampleRate: Int): Float? {
        val block = sampleRate * 2 / 5
        val step = block / 4
        if (audio.size < block) return null
        val x = highPass(sampleRate).run(shelf(sampleRate).run(audio))
        val powers = ArrayList<Double>()
        for (start in 0..x.size - block step step) {
            var sum = 0.0
            for (i in start until start + block) sum += x[i].toDouble() * x[i]
            powers += sum / block
        }
        val heard = powers.filter { level(it) > -70.0 }
        if (heard.isEmpty()) return null
        val gate = level(heard.average()) - 10
        return level(heard.filter { level(it) > gate }.average()).toFloat()
    }

    /** The gain in dB that brings [audio] to [target]; 0 for silence. */
    fun gainTo(target: Float, audio: FloatArray, sampleRate: Int): Float =
        lufs(audio, sampleRate)?.let { (target - it).coerceIn(-24f, 24f) } ?: 0f

    private fun level(power: Double) = -0.691 + 10 * log10(power)

    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        fun run(x: FloatArray): FloatArray {
            var x1 = 0.0
            var x2 = 0.0
            var y1 = 0.0
            var y2 = 0.0
            return FloatArray(x.size) {
                val v = x[it].toDouble()
                val y = b0 * v + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1
                x1 = v
                y2 = y1
                y1 = y
                y.toFloat()
            }
        }
    }

    // The standard gives both filters at 48 kHz only; these are the same curves at any rate.

    private fun shelf(rate: Int): Biquad {
        val k = tan(PI * 1681.974450955533 / rate)
        val q = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1 + k / q + k * k
        return Biquad(
            (vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0,
            2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0,
        )
    }

    private fun highPass(rate: Int): Biquad {
        val k = tan(PI * 38.13547087602444 / rate)
        val q = 0.5003270373238773
        val a0 = 1 + k / q + k * k
        return Biquad(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }
}
