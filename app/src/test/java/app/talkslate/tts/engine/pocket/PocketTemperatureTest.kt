package app.talkslate.tts.engine.pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sqrt

/** The temperature speech is made at, and the debug knob over it. */
class PocketTemperatureTest {

    @Test
    fun `it is 0_3 unless the debug knob says otherwise`() {
        assertEquals(PocketTemperature.Choice(0.3f, fromKnob = false), PocketTemperature.choose(null))
        assertEquals(PocketTemperature.Choice(0.9f, fromKnob = true), PocketTemperature.choose(0.9f))
    }

    @Test
    fun `the noise std is the square root of the temperature`() {
        assertEquals(sqrt(0.3f), PocketTemperature.choose(null).noiseStd, 1e-6f)
        assertEquals(1f, PocketTemperature.choose(1f).noiseStd, 0f)
    }

    @Test
    fun `a usable knob is a positive number, anything else is none`() {
        assertEquals(0.45f, PocketTemperature.override("0.45")!!, 0f)
        assertEquals(1.0f, PocketTemperature.override("1.0")!!, 0f)
        for (junk in listOf(null, "", "warm", "0", "-0.3", "NaN", "Infinity")) assertNull(junk, PocketTemperature.override(junk))
    }
}
