package app.talkslate.tts.engine.pocket

import kotlin.math.sqrt

/**
 * How lively or steady Pocket speaks: the std of the flow head's starting
 * noise is `sqrt(temperature)`. Debug builds take the `temperature` knob
 * ([app.talkslate.tts.engine.EngineDevKnobs]).
 */
internal object PocketTemperature {

    /** Kyutai's recommendation. */
    const val DEFAULT: Float = 0.3f
    const val KNOB: String = "temperature"

    data class Choice(val temperature: Float, val fromKnob: Boolean) {
        val noiseStd: Float get() = sqrt(temperature)
    }

    fun choose(knob: Float?): Choice = Choice(knob ?: DEFAULT, knob != null)

    /** A usable knob value, or null (absent, not a number, or not above 0). */
    fun override(knob: String?): Float? = knob?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }
}
