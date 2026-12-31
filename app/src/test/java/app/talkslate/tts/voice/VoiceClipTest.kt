package app.talkslate.tts.voice

import app.talkslate.tts.audio.Loudness
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceClipTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rate = VoiceClip.SAMPLE_RATE

    private fun tone(seconds: Float, level: Float = 0.1f) =
        FloatArray((seconds * rate).toInt()) { (level * sin(2 * PI * 440 * it / rate)).toFloat() }

    private fun silence(seconds: Float) = FloatArray((seconds * rate).toInt())

    // -- cut ------------------------------------------------------------------

    @Test
    fun `a cut is as long as asked, in whole steps of 80 ms`() {
        val clip = VoiceClip.cut(tone(20f), 2f, 9.05f)
        assertEquals(0, clip.size % 1_920)
        assertEquals((7.05f * rate).toInt() / 1_920 * 1_920, clip.size)
    }

    @Test
    fun `a cut stays inside the recording`() {
        assertEquals(6 * rate, VoiceClip.cut(tone(6f), -3f, 100f).size)
        assertEquals(0, VoiceClip.cut(tone(6f), 7f, 12f).size)
        assertEquals("the end before the start", 0, VoiceClip.cut(tone(6f), 4f, 2f).size)
        assertEquals("under one step", 0, VoiceClip.cut(tone(6f), 1f, 1.05f).size)
    }

    @Test
    fun `quiet and loud recordings come out equally loud`() {
        for (level in listOf(0.02f, 0.1f, 0.9f)) {
            val clip = VoiceClip.cut(tone(8f, level), 0f, 8f)
            assertEquals("level $level", Loudness.CLIP_LUFS, Loudness.lufs(clip, rate)!!, 0.2f)
        }
    }

    @Test
    fun `peaks stay below the limit, and an offset goes`() {
        // Quiet with one loud click: full loudness would clip it.
        val audio = tone(8f, 0.01f).also { it[4 * rate] = 0.9f }
        val clip = VoiceClip.cut(audio, 0f, 8f)
        assertEquals(0.89f, clip.maxOf { abs(it) }, 0.001f)

        val shifted = FloatArray(8 * rate) { 0.3f }.also { a -> tone(8f).forEachIndexed { i, v -> a[i] += v } }
        assertEquals(0.0, VoiceClip.cut(shifted, 0f, 8f).average(), 1e-3)
    }

    @Test
    fun `the ends are soft, and the recording isn't changed`() {
        val audio = FloatArray(6 * rate) { if (it % 2 == 0) 0.1f else -0.1f }
        val before = audio.copyOf()
        val clip = VoiceClip.cut(audio, 0f, 6f)
        assertEquals(0f, clip.first(), 0f)
        assertEquals(0f, clip.last(), 0f)
        assertTrue(abs(clip[50]) < abs(clip[1_000]) / 2)
        assertArrayEquals(before, audio, 0f)
    }

    @Test
    fun `silence stays silent`() {
        assertTrue(VoiceClip.cut(silence(6f), 0f, 6f).all { it == 0f })
    }

    // -- speech ---------------------------------------------------------------

    @Test
    fun `the silence around the speaking is left out, but for a little`() {
        val range = VoiceClip.speech(silence(2f) + tone(6f) + silence(4f))
        assertEquals(1.85f, range.start, 0.06f)
        assertEquals(8.25f, range.endInclusive, 0.06f)
    }

    @Test
    fun `it is never longer than the most a voice is made from`() {
        val range = VoiceClip.speech(silence(1f) + tone(40f))
        assertEquals(0.85f, range.start, 0.06f)
        assertEquals(VoiceClip.MAX_SECONDS, range.endInclusive - range.start, 0.001f)
    }

    @Test
    fun `a short stretch grows to the least a voice is made from`() {
        val range = VoiceClip.speech(silence(1f) + tone(2f) + silence(10f))
        assertEquals(VoiceClip.MIN_SECONDS, range.endInclusive - range.start, 0.001f)
    }

    @Test
    fun `a short stretch at the end grows backwards`() {
        val range = VoiceClip.speech(silence(10f) + tone(2f))
        assertEquals(12f, range.endInclusive, 0.001f)
        assertEquals(VoiceClip.MIN_SECONDS, range.endInclusive - range.start, 0.001f)
    }

    @Test
    fun `it stays inside the recording`() {
        for (audio in listOf(tone(2f), silence(3f), FloatArray(0), FloatArray(1) { 1f }, tone(8f))) {
            val range = VoiceClip.speech(audio)
            assertTrue("$range", range.start >= 0f && range.endInclusive >= range.start)
            assertTrue("$range", range.endInclusive <= audio.size.toFloat() / rate + 0.001f)
        }
    }

    @Test
    fun `levels show where it is loud`() {
        val levels = VoiceClip.levels(silence(1f) + tone(1f, 0.5f), 4)
        assertEquals(4, levels.size)
        assertEquals(0f, levels[0], 0f)
        assertEquals(0.354f, levels[3], 0.01f)
        assertEquals("more bars than samples", 10, VoiceClip.levels(FloatArray(3), 10).size)
    }

    // -- ClipStore ------------------------------------------------------------

    @Test
    fun `a kept sample reads back as it was, and goes when removed`() {
        val store = ClipStore(tmp.root)
        assertNull(store.read("own-1"))
        val clip = tone(1f, 0.5f)
        store.save("own-1", clip)
        assertArrayEquals(clip, ClipStore(tmp.root).read("own-1"), 1e-4f)
        store.remove("own-1")
        assertNull(store.read("own-1"))
    }
}
