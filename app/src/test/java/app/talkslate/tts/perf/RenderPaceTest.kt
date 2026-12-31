package app.talkslate.tts.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When speech can't keep up, and the running average that decision reads. */
class RenderPaceTest {

    @Test
    fun `the measured pace times the speed is held against the limit`() {
        assertFalse(RenderPace.behind(0.43, 1.25f)) // 0.54
        assertTrue(RenderPace.behind(0.43, 1.5f)) // 0.65
        assertTrue(RenderPace.behind(0.9, 1f))
        assertFalse("exactly at the limit", RenderPace.behind(0.6, 1f))
    }

    @Test
    fun `other apps' speech has its own limit`() {
        val estimate = RenderPace.ofSystem(0.7)
        assertFalse(RenderPace.behind(estimate.rtf, 1f, estimate.limit))
        assertTrue(RenderPace.behind(estimate.rtf, 1.2f, estimate.limit))
        assertTrue(estimate.firstPieceStreams)
    }

    @Test
    fun `with nothing measured the speed alone decides`() {
        for (nothing in listOf(null, 0.0)) {
            assertFalse(RenderPace.behind(nothing, 1.3f))
            assertFalse("exactly at the line", RenderPace.behind(nothing, RenderPace.UNMEASURED_MAX_SPEED))
            assertTrue(RenderPace.behind(nothing, 1.4f))
        }
    }

    @Test
    fun `first sample becomes the average outright`() {
        assertEquals(0.5, RollingRtf.update(previous = null, sample = 0.5), 1e-9)
    }

    @Test
    fun `later samples count for three tenths`() {
        assertEquals(0.65, RollingRtf.update(previous = 0.5, sample = 1.0), 1e-9)
        assertEquals("one odd value moves it only partway", 0.7, RollingRtf.update(previous = 0.4, sample = 1.4), 1e-9)
    }

    @Test
    fun `a run of identical samples converges to that value`() {
        var avg: Double? = null
        repeat(50) { avg = RollingRtf.update(avg, 0.42) }
        assertEquals(0.42, avg!!, 1e-6)
    }

    @Test
    fun `the figure in use follows the average only once that has clearly moved`() {
        assertEquals(0.8, RollingRtf.settle(null, 0.8), 0.0)
        assertEquals(0.8, RollingRtf.settle(0.8, 0.87), 0.0)
        assertEquals(0.8, RollingRtf.settle(0.8, 0.73), 0.0)
        assertEquals(0.89, RollingRtf.settle(0.8, 0.89), 0.0)
        assertEquals(0.71, RollingRtf.settle(0.8, 0.71), 0.0)
    }
}
