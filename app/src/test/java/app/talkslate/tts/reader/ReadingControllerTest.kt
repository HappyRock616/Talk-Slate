package app.talkslate.tts.reader

import app.talkslate.tts.playback.FailureKind
import app.talkslate.tts.playback.NarratorHarness
import app.talkslate.tts.playback.NarratorHarness.Companion.paragraph
import app.talkslate.tts.playback.OneShotRequest
import app.talkslate.tts.playback.OneShotVoice
import app.talkslate.tts.playback.Origin
import app.talkslate.tts.playback.ResolveTarget
import app.talkslate.tts.voice.Library
import app.talkslate.tts.voice.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reading of a text, over the real Narrator with a made-up engine. */
class ReadingControllerTest {

    private val alba = Voice("1", "Alba", "alba", speed = 1.25f)
    private val text = List(4) { paragraph(2, fill = 'a' + it) }

    private inner class Rig(test: TestScope) {
        val h = NarratorHarness(test)
        val library = MutableStateFlow(Library(listOf(alba), defaultId = alba.id))
        var hostStarts = 0
        var hostRefuses = false
        val reading = ReadingController(
            h.narrator,
            { hostStarts++; !hostRefuses },
            library,
            { library.value.own?.speed ?: 1f },
            test.backgroundScope + h.dispatcher,
        )
        val state get() = reading.state.value

        fun until(what: String, cond: (ReadingState) -> Boolean) = h.runUntil(what = what) { cond(state) }
        fun articles() = h.resolveTargets.count { it is ResolveTarget.Article }

        fun read(key: String = "k", play: Boolean = true) {
            h.settle()
            reading.open(ReadingSource.Speak, key, text, play)
            h.settle()
        }

        fun done() {
            h.checkInvariants()
            h.narrator.close()
        }
    }

    @Test
    fun `a text is read from start to end, at the voice's speed`() = runTest {
        val r = Rig(this)
        r.h.settle()
        assertEquals(ReadingState(), r.state)
        r.read()
        assertEquals(ReadingStatus.Preparing, r.state.status)
        assertEquals("the service comes first", 1, r.hostStarts)
        r.until("playing") { it.status == ReadingStatus.Playing }
        assertEquals(ReadingState(ReadingSource.Speak, "k", 4, status = ReadingStatus.Playing, speed = 1.25f), r.state.copy(at = 0f))
        assertTrue(r.state.active)

        val seen = sortedSetOf<Int>()
        r.until("finished") { seen += it.index; it.status == ReadingStatus.Finished }
        assertEquals(setOf(0, 1, 2, 3), seen.toSet())
        assertFalse(r.state.active)
        r.done()
    }

    @Test
    fun `the place within a paragraph moves on`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("the first sentence") { it.at > 0f }
        assertEquals("its middle", 0.25f, r.state.at, 0.01f)
        r.until("the second") { it.at > 0.5f }
        assertEquals(0.75f, r.state.at, 0.01f)
        assertEquals(0, r.state.index)
        r.until("the next paragraph") { it.index == 1 }
        assertTrue(r.state.at < 0.5f)
        r.done()
    }

    @Test
    fun `toggle pauses, goes on and starts again after the end`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("playing") { it.status == ReadingStatus.Playing }
        r.reading.toggle()
        r.h.settle()
        assertEquals(ReadingStatus.Paused, r.state.status)
        r.reading.toggle()
        r.until("playing again") { it.status == ReadingStatus.Playing }
        r.until("finished") { it.status == ReadingStatus.Finished }
        r.reading.toggle()
        r.until("from the start") { it.status == ReadingStatus.Playing }
        assertEquals(0, r.state.index)
        r.done()
    }

    @Test
    fun `opening the same text again keeps the place, another one replaces it`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("the second paragraph") { it.index == 1 }
        r.reading.pause()
        r.read(play = false)
        assertEquals(1 to ReadingStatus.Paused, r.state.index to r.state.status)
        r.read(play = true)
        r.until("on from there") { it.status == ReadingStatus.Playing }
        assertEquals(1, r.state.index)

        r.read(key = "other", play = false)
        assertEquals("other" to 0, r.state.key to r.state.index)
        assertEquals("not by itself", ReadingStatus.Idle, r.state.status)
        r.done()
    }

    @Test
    fun `a tapped paragraph is read on from, also when paused or never started`() = runTest {
        val r = Rig(this)
        r.read(play = false)
        r.reading.playFrom(2)
        r.until("the third paragraph") { it.status == ReadingStatus.Playing }
        assertEquals(2, r.state.index)
        r.reading.pause()
        r.h.settle()
        r.reading.playFrom(1)
        r.until("the second") { it.status == ReadingStatus.Playing && it.index == 1 }
        val starts = r.hostStarts
        r.reading.playFrom(4)
        r.reading.playFrom(-1)
        r.h.settle()
        assertEquals("there is no such paragraph", 1, r.state.index)
        assertEquals(starts, r.hostStarts)
        r.done()
    }

    @Test
    fun `next and previous step through the text, and keep a pause`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("playing") { it.status == ReadingStatus.Playing }
        r.reading.next()
        r.h.settle()
        assertEquals(1, r.state.index)
        r.reading.pause()
        r.h.settle()
        val starts = r.hostStarts
        r.reading.next()
        r.h.settle()
        assertEquals(2 to ReadingStatus.Paused, r.state.index to r.state.status)
        r.reading.previous()
        r.h.settle()
        assertEquals(1 to ReadingStatus.Paused, r.state.index to r.state.status)
        assertEquals("nothing is heard, so no service", starts, r.hostStarts)
        r.done()
    }

    @Test
    fun `without the service nothing plays, and it says why`() = runTest {
        val r = Rig(this)
        r.hostRefuses = true
        r.read()
        r.h.run(5_000)
        assertEquals(ReadingStatus.Idle, r.state.status)
        assertEquals(FailureKind.HOST_REFUSED, r.state.error)
        assertTrue(r.h.engine.renders.isEmpty())

        r.hostRefuses = false
        r.reading.toggle()
        r.until("playing") { it.status == ReadingStatus.Playing }
        assertEquals(null, r.state.error)
        r.done()
    }

    @Test
    fun `without a model it says so`() = runTest {
        val r = Rig(this)
        r.h.engine.installed = false
        r.read()
        r.until("failed") { it.error != null }
        assertEquals(FailureKind.MODEL_MISSING, r.state.error)
        assertFalse(r.state.active)
        r.done()
    }

    @Test
    fun `another voice reads on at once, a new name changes nothing`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("the second paragraph") { it.index == 1 }
        assertEquals(1, r.articles())
        r.library.value = Library(listOf(alba.copy(name = "Books")), defaultId = alba.id)
        r.h.settle()
        assertEquals(1, r.articles())

        r.library.value = Library(listOf(alba.copy(sound = "eve", speed = 0.75f)), defaultId = alba.id)
        r.h.settle()
        assertEquals(2, r.articles())
        assertEquals(1 to 0.75f, r.state.index to r.state.speed)
        r.until("finished") { it.status == ReadingStatus.Finished }
        r.done()
    }

    @Test
    fun `a speed set for this text stays when the voice's own changes`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("playing") { it.status == ReadingStatus.Playing }
        r.reading.setSpeed(2f)
        r.h.settle()
        assertEquals(2f, r.state.speed, 0f)
        r.library.value = Library(listOf(alba.copy(speed = 0.75f)), defaultId = alba.id)
        r.h.settle()
        assertEquals(2f, r.state.speed, 0f)
        r.done()
    }

    @Test
    fun `a voice being tried out doesn't show as a pause`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("playing") { it.status == ReadingStatus.Playing }
        val shot = r.h.narrator.speakOneShot(OneShotRequest(paragraph(1, fill = 'q'), OneShotVoice.Explicit("eve"), Origin.InApp))
        r.h.settle()
        assertEquals(ReadingStatus.Playing, r.state.status)
        r.h.runUntil(what = "tried") { shot.outcome.isCompleted }
        r.until("finished") { it.status == ReadingStatus.Finished }
        r.done()
    }

    @Test
    fun `a text the Narrator has let go of goes on where it was`() = runTest {
        val r = Rig(this)
        r.read()
        r.until("the second paragraph") { it.index == 1 }
        r.reading.pause()
        r.h.run(31 * 60_000L)
        assertEquals(ReadingStatus.Idle to 1, r.state.status to r.state.index)
        r.reading.toggle()
        r.until("playing") { it.status == ReadingStatus.Playing }
        assertEquals(1, r.state.index)
        assertEquals("k" to 4, r.state.key to r.state.count)
        r.done()
    }

    @Test
    fun `stop ends it, and an empty text is no text`() = runTest {
        val r = Rig(this)
        r.h.settle()
        r.reading.open(ReadingSource.Reader, "empty", emptyList(), play = true)
        r.reading.toggle()
        r.reading.next()
        r.h.settle()
        assertEquals(ReadingState(), r.state)
        assertEquals(0, r.hostStarts)

        r.read()
        r.until("playing") { it.status == ReadingStatus.Playing }
        r.reading.stop()
        r.h.settle()
        assertEquals(ReadingStatus.Idle, r.state.status)
        r.done()
    }
}
