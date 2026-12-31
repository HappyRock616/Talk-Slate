package app.talkslate.tts.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SentencesTest {

    private fun parts(text: String, spoken: (String) -> String = { it }) =
        Sentences.of(text, spoken).map { text.substring(it.start, it.end) }

    @Test
    fun `text is cut between sentences, without the space between them`() {
        assertEquals(listOf("One.", "Two!", "Three?", "Four…", "Five"), parts("One. Two!  Three? Four… Five"))
        assertEquals(listOf("Only one"), parts("Only one"))
        assertEquals(listOf("She said \"Go.\"", "He went."), parts("She said \"Go.\" He went."))
        assertEquals(listOf("A line", "Another line"), parts("A line\nAnother line"))
        assertEquals(listOf("In 2001.", "3 came."), parts("In 2001. 3 came."))
    }

    @Test
    fun `a dot that ends no sentence cuts nothing`() {
        assertEquals(listOf("It is 3.5 miles, e.g. to the park."), parts("It is 3.5 miles, e.g. to the park."))
    }

    @Test
    fun `nothing to read gives no sentences`() {
        assertTrue(parts("").isEmpty())
        assertTrue(parts("  \n ").isEmpty())
    }

    @Test
    fun `each starts where its speech does, by how long the ones before it are aloud`() {
        val even = Sentences.of("Aaaa. Bbbb. Cccc. Dddd.") { it }
        assertEquals(listOf(0f, 0.25f, 0.5f, 0.75f), even.map { it.at })

        // Short on the screen, long to say.
        val money = Sentences.of("Pay $5. Now go.") { if ("$" in it) "x".repeat(30) else "x".repeat(10) }
        assertEquals(listOf(0f, 0.75f), money.map { it.at })
    }

    @Test
    fun `a sentence with nothing to say takes no time`() {
        val s = Sentences.of("One. Two. Three.") { if (it == "Two.") "" else "xxxx" }
        assertEquals(listOf(0f, 0.5f, 0.5f), s.map { it.at })
        assertEquals(listOf(0f, 0f), Sentences.of("One. Two.") { "" }.map { it.at })
    }

    // -- the text box, in paragraphs ------------------------------------------

    @Test
    fun `a blank line parts paragraphs, a line end doesn't`() {
        assertEquals(listOf("One\ntwo", "three"), ReadViewModel.paragraphsOf("  One\r\ntwo\r\n \r\n\r\nthree\n"))
        assertEquals(emptyList<String>(), ReadViewModel.paragraphsOf(" \n\n \n"))
    }

    @Test
    fun `a very long paragraph is split, and nothing of it is lost`() {
        val long = List(300) { "This is sentence number $it." }.joinToString(" ")
        val parts = ReadViewModel.paragraphsOf(long)
        assertTrue(parts.size > 1 && parts.all { it.length <= 2_000 })
        assertEquals(long.filterNot { it.isWhitespace() }, parts.joinToString("").filterNot { it.isWhitespace() })
    }
}
