package app.talkslate.tts.service

import android.speech.tts.TextToSpeech
import app.talkslate.tts.voice.AppRoute
import app.talkslate.tts.voice.Library
import app.talkslate.tts.voice.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which voice another app gets, and which languages it is told of. */
class TalkSlateTtsServiceTest {

    private val alba = Voice("1", "Alba", "alba")
    private val eve = Voice("2", "Eve", "eve")
    private val mary = Voice("3", "Mary", "mary")
    private val library = Library(listOf(alba, eve, mary), listOf(AppRoute("org.example.maps", "Maps", eve.id)), defaultId = mary.id)

    private fun voiceFor(app: String?, asked: String?) = TalkSlateTtsService.voiceFor(library, listOfNotNull(app), asked)

    @Test
    fun `the voice set for the app wins, also over the one it asks for`() {
        assertEquals(eve, voiceFor("org.example.maps", null))
        assertEquals(eve, voiceFor("org.example.maps", "Alba"))
    }

    @Test
    fun `an app without a voice of its own gets the one it asks for, else the default`() {
        assertEquals(alba, voiceFor("org.example.mail", "Alba"))
        assertEquals(mary, voiceFor("org.example.mail", "Talk Slate"))
        assertEquals(mary, voiceFor("org.example.mail", "a voice since removed"))
        assertEquals(mary, voiceFor(null, null))
    }

    @Test
    fun `a voice only set for reading in the app stays there`() {
        assertEquals(mary, TalkSlateTtsService.voiceFor(library.copy(ownId = alba.id), emptyList(), null))
    }

    @Test
    fun `without voices there is none`() {
        assertNull(TalkSlateTtsService.voiceFor(Library(), listOf("org.example.maps"), "Alba"))
    }

    @Test
    fun `voices are named exactly`() {
        assertEquals(alba, TalkSlateTtsService.named(library, "Alba"))
        assertNull(TalkSlateTtsService.named(library, "alba"))
        assertNull(TalkSlateTtsService.named(library, null))
    }

    @Test
    fun `English is there once a model is, other languages never`() {
        fun ask(lang: String?, country: String?, ready: Boolean = true) = TtsLocales.availability(lang, country, ready)
        for (us in listOf("eng" to "USA", "en" to "US", "ENG" to "usa", "eng" to "GBR")) {
            assertEquals("$us", TextToSpeech.LANG_COUNTRY_AVAILABLE, ask(us.first, us.second))
        }
        assertEquals(TextToSpeech.LANG_AVAILABLE, ask("eng", ""))
        assertEquals(TextToSpeech.LANG_AVAILABLE, ask("eng", null))
        assertEquals(TextToSpeech.LANG_MISSING_DATA, ask("eng", "USA", ready = false))
        for (lang in listOf("deu", "", null)) assertEquals(TextToSpeech.LANG_NOT_SUPPORTED, ask(lang, "USA"))
        assertTrue(TtsLocales.isEnglish("eng"))
        assertFalse(TtsLocales.isEnglish("english"))
    }
}
