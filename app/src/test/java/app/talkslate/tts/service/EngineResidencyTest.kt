package app.talkslate.tts.service

import android.content.ComponentCallbacks2
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the model leaves memory. The clock and the waits run on virtual time. */
class EngineResidencyTest {

    private var releases = 0
    private var mode = KeepaliveMode.Smart
    private var lowMemory = false

    private fun TestScope.residency() = EngineResidency(
        release = { releases++ },
        keepaliveMode = { mode },
        clock = { testScheduler.currentTime },
        lowMemory = { lowMemory },
        scope = backgroundScope,
    )

    private fun TestScope.run(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun EngineResidency.speak() {
        beginSynth()
        endSynth()
    }

    // -- idle -----------------------------------------------------------------

    @Test
    fun `the model goes once nothing has spoken for the whole timeout`() = runTest {
        residency().speak()
        run(SMART_TIMEOUT_MS - 1)
        assertEquals(0, releases)
        run(1)
        assertEquals(1, releases)
        run(10 * SMART_TIMEOUT_MS)
        assertEquals("once", 1, releases)
    }

    @Test
    fun `speaking again starts the timeout over`() = runTest {
        val residency = residency()
        residency.speak()
        run(SMART_TIMEOUT_MS - 1_000)
        residency.speak()
        run(SMART_TIMEOUT_MS - 1)
        assertEquals(0, releases)
        run(1)
        assertEquals(1, releases)
    }

    @Test
    fun `a model released and used again is released again`() = runTest {
        val residency = residency()
        repeat(2) {
            residency.speak()
            run(SMART_TIMEOUT_MS)
        }
        assertEquals(2, releases)
    }

    @Test
    fun `nothing is released before anything spoke`() = runTest {
        val residency = residency()
        run(SMART_TIMEOUT_MS)
        residency.releaseIfIdle()
        residency.releaseIfIdle(pressure = true)
        assertEquals(0, releases)
    }

    @Test
    fun `nothing is released during speech, however long or short of memory`() = runTest {
        lowMemory = true
        val residency = residency()
        residency.speak()
        residency.beginSynth()
        residency.beginSynth()
        run(3 * SMART_TIMEOUT_MS)
        residency.releaseIfIdle(pressure = true)
        residency.endSynth()
        residency.releaseIfIdle(pressure = true)
        run(SMART_TIMEOUT_MS)
        assertEquals("the second one is still speaking", 0, releases)
        residency.endSynth()
        run(EngineResidency.PRESSURE_IDLE_MS)
        assertEquals(1, releases)
    }

    // -- short of memory ------------------------------------------------------

    @Test
    fun `short of memory it goes after a minute`() = runTest {
        lowMemory = true
        residency().speak()
        run(EngineResidency.PRESSURE_IDLE_MS - 1)
        assertEquals(0, releases)
        run(1)
        assertEquals(1, releases)
    }

    @Test
    fun `Android's call for memory releases a model unused for a minute, not one just used`() = runTest {
        val residency = residency()
        residency.speak()
        run(EngineResidency.PRESSURE_IDLE_MS - 1)
        residency.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        runCurrent()
        assertEquals(0, releases)
        run(1)
        residency.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        runCurrent()
        assertEquals("a routine level", 0, releases)
        residency.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        runCurrent()
        assertEquals(1, releases)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `only the critical levels count as short of memory`() {
        val critical = setOf(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        val levels = critical + setOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
        )
        for (level in levels) assertEquals("level $level", level in critical, EngineResidency.isMemoryPressure(level))
    }

    // -- Always ---------------------------------------------------------------

    @Test
    fun `Always keeps it for good while there is memory`() = runTest {
        mode = KeepaliveMode.Persistent
        val residency = residency()
        residency.speak()
        run(10 * SMART_TIMEOUT_MS)
        residency.releaseIfIdle()
        assertEquals(0, releases)
    }

    @Test
    fun `Always lets it go when memory is short`() = runTest {
        mode = KeepaliveMode.Persistent
        val residency = residency()
        residency.speak()
        run(10 * SMART_TIMEOUT_MS)
        residency.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        runCurrent()
        assertEquals(1, releases)

        lowMemory = true
        residency.speak()
        run(EngineResidency.PRESSURE_IDLE_MS)
        assertEquals(2, releases)
    }

    // -- switching models -----------------------------------------------------

    @Test
    fun `whileReleased releases before the change and again after it`() = runTest {
        val steps = ArrayList<String>()
        val residency = EngineResidency(
            release = { steps += "release" }, keepaliveMode = { mode }, clock = { 0 }, scope = backgroundScope,
        )
        residency.whileReleased { steps += "change" }
        assertEquals(listOf("release", "change", "release"), steps)
    }

    @Test(timeout = 20_000)
    fun `speech asked for during a change waits for it, also when the change fails`() {
        val steps = Collections.synchronizedList(ArrayList<String>())
        val residency = EngineResidency(release = {}, keepaliveMode = { mode }, clock = { 0 })
        for (fails in listOf(false, true)) {
            steps.clear()
            lateinit var speech: Thread
            val change = {
                residency.whileReleased {
                    val asked = CountDownLatch(1)
                    speech = thread {
                        residency.markSynth("")
                        asked.countDown() // marking doesn't wait
                        residency.awaitRelease("")
                        steps += "speech"
                        residency.endSynth()
                    }
                    assertTrue(asked.await(5, TimeUnit.SECONDS))
                    awaitWaiting(speech)
                    steps += "change"
                    if (fails) error("the change failed")
                }
            }
            if (fails) assertThrows(IllegalStateException::class.java) { change() } else change()
            speech.join(5_000)
            assertFalse("the speech never went on", speech.isAlive)
            assertEquals(listOf("change", "speech"), steps)
        }
    }

    @Test(timeout = 20_000)
    fun `speech asked for during an idle release waits for it`() {
        val steps = Collections.synchronizedList(ArrayList<String>())
        val releasing = CountDownLatch(1)
        val letGo = CountDownLatch(1)
        var now = 0L
        val residency = EngineResidency(
            release = {
                releasing.countDown()
                letGo.await(10, TimeUnit.SECONDS)
                steps += "released"
            },
            keepaliveMode = { mode },
            clock = { now },
        )
        residency.speak()
        now = SMART_TIMEOUT_MS
        val release = thread { runBlocking { residency.releaseIfIdle() } }
        assertTrue(releasing.await(5, TimeUnit.SECONDS))
        val speech = thread {
            residency.beginSynth()
            steps += "speech"
            residency.endSynth()
        }
        awaitWaiting(speech)
        letGo.countDown()
        release.join(5_000)
        speech.join(5_000)
        assertEquals(listOf("released", "speech"), steps)
    }

    private fun awaitWaiting(thread: Thread) {
        while (thread.state != Thread.State.WAITING) {
            assertTrue("the speech didn't wait", thread.isAlive)
            Thread.sleep(1)
        }
    }
}
