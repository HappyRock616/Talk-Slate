package app.talkslate.tts.audio

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoudnessTest {

    /** A sine whose peaks are at [dbfs]. */
    private fun sine(dbfs: Float, hz: Double = 997.0, seconds: Float = 3f, rate: Int = 48_000) =
        FloatArray((seconds * rate).toInt()) { (10.0.pow(dbfs / 20.0) * sin(2 * PI * hz * it / rate)).toFloat() }

    /** The standard's own check: 0 dBFS at 997 Hz in one channel reads -3.01. */
    @Test
    fun `a 997 Hz sine reads 3 below its peaks, at every rate in use`() {
        for (rate in listOf(22_050, 24_000, 48_000)) {
            assertEquals("$rate Hz", -23.0f, Loudness.lufs(sine(-20f, rate = rate), rate)!!, 0.1f)
        }
        assertEquals(-3.0f, Loudness.lufs(sine(0f), 48_000)!!, 0.1f)
    }

    @Test
    fun `high tones count for more and rumble for less`() {
        val middle = Loudness.lufs(sine(-20f), 48_000)!!
        assertEquals(3.3f, Loudness.lufs(sine(-20f, hz = 8_000.0), 48_000)!! - middle, 0.4f)
        assertEquals(-14f, Loudness.lufs(sine(-20f, hz = 20.0), 48_000)!! - middle, 1.5f)
    }

    @Test
    fun `pauses don't count`() {
        val spoken = sine(-20f)
        assertEquals(-23f, Loudness.lufs(spoken + FloatArray(10 * 48_000) + spoken, 48_000)!!, 0.3f)
    }

    @Test
    fun `silence and very short audio have no loudness`() {
        assertNull(Loudness.lufs(FloatArray(48_000), 48_000))
        assertNull(Loudness.lufs(sine(-90f), 48_000))
        assertNull(Loudness.lufs(sine(-20f, seconds = 0.39f), 48_000))
        assertNull(Loudness.lufs(FloatArray(0), 48_000))
    }

    @Test
    fun `gainTo makes up the difference, within limits`() {
        assertEquals(8f, Loudness.gainTo(-15f, sine(-20f), 48_000), 0.1f)
        assertEquals(-12f, Loudness.gainTo(-15f, sine(0f), 48_000), 0.1f)
        assertEquals(24f, Loudness.gainTo(-15f, sine(-50f), 48_000), 0f)
        assertEquals("silence stays", 0f, Loudness.gainTo(-15f, FloatArray(48_000), 48_000), 0f)
    }
}
