package app.talkslate.tts.preprocessing

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The clean-up switches. */
@RunWith(RobolectricTestRunner::class)
class CleanUpTest {

    private val preprocessor = Preprocessor()
    private val all = CleanUp.entries.toSet()

    private fun without(group: CleanUp, text: String) = preprocessor.prepare(text, CleanUp.rules(all - group)).text
    private fun with(text: String) = preprocessor.prepare(text, CleanUp.ALL_RULES).text

    @Test
    fun `every rule belongs to a switch or always runs`() {
        val known = PreprocessingRules.ALL.map { it.name }.toSet()
        assertEquals(known, CleanUp.rules(all) + CleanUp.rules(emptySet()))
        assertEquals(known - PreprocessingRules.EMOJI_NAMES, CleanUp.ALL_RULES)
    }

    @Test
    fun `each switch turns off its own part`() {
        assertEquals("Pay five dollars.", with("Pay $5"))
        assertEquals("Pay $5.", without(CleanUp.Numbers, "Pay $5"))
        assertEquals("See example dot com.", with("See https://example.com"))
        assertEquals("See https://example.com.", without(CleanUp.Links, "See https://example.com"))
        assertEquals("salt and pepper.", with("salt & pepper"))
        assertEquals("salt & pepper.", without(CleanUp.Symbols, "salt & pepper"))
    }

    @Test
    fun `emoji are skipped, or named once each when that is off`() {
        assertEquals("Well done.", with("Well done 👍👍"))
        assertEquals("Well done thumbs up sign.", without(CleanUp.Emoji, "Well done 👍👍"))
    }

    @Test
    fun `scene breaks and rating stars are never read out`() {
        for (mark in listOf("■■■", "────", "★★★★☆", "↔")) {
            val read = without(CleanUp.Emoji, "One $mark two.")
            assertEquals(mark, "One two.", read)
        }
    }
}
