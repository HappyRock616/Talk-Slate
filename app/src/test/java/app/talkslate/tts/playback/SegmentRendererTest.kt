package app.talkslate.tts.playback

import app.talkslate.tts.engine.TtsEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentRendererTest {

    /** A render that held the model's load would make the engine look slow. */
    @Test
    fun `a render that loads the model isn't filed as warm`() = runTest {
        for (warm in listOf(true, false)) {
            var loads = 0
            val fake = FakeEngine("pocket", clock = { testScheduler.currentTime })
            val engine = object : TtsEngine by fake {
                override fun isLoaded(): Boolean = warm
                override fun ensureModelLoaded() {
                    loads++
                }
            }
            var filed = 0
            val renderer = SegmentRenderer(
                preparer = { text, _ -> text },
                stats = { filed++ },
                clock = { testScheduler.currentTime },
            )
            val voice = ResolvedVoice("pocket", "alba", emptyList(), 1f, rules = emptySet())
            renderer.render(engine, voice, "A sentence to read.", 1f, MutableStateFlow(true)) {}
            assertEquals(1, loads)
            assertEquals(if (warm) 1 else 0, filed)
        }
    }
}
