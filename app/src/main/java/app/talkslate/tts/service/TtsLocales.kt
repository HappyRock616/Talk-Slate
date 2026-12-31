package app.talkslate.tts.service

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import app.talkslate.tts.R
import app.talkslate.tts.model.ModelStore
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** The one language there is, in the forms Android asks for it. */
internal object TtsLocales {
    /** "en-US", as CHECK_TTS_DATA reports it. */
    val LISTED = arrayListOf("eng-USA", "eng-GBR")
    private val COUNTRIES = setOf("USA", "US", "GBR", "GB")

    fun isEnglish(lang: String?): Boolean = lang.equals("eng", ignoreCase = true) || lang.equals("en", ignoreCase = true)

    fun availability(lang: String?, country: String?, ready: Boolean): Int = when {
        !isEnglish(lang) -> TextToSpeech.LANG_NOT_SUPPORTED
        !ready -> TextToSpeech.LANG_MISSING_DATA
        country?.uppercase() in COUNTRIES -> TextToSpeech.LANG_COUNTRY_AVAILABLE
        else -> TextToSpeech.LANG_AVAILABLE
    }
}

/** Answers Android's settings: which languages are ready to speak. */
@AndroidEntryPoint
class CheckVoiceDataActivity : ComponentActivity() {
    @Inject lateinit var store: ModelStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ready = store.state.value.ready
        val none = ArrayList<String>()
        setResult(
            if (ready) TextToSpeech.Engine.CHECK_VOICE_DATA_PASS else TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL,
            Intent()
                .putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, if (ready) TtsLocales.LISTED else none)
                .putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, if (ready) none else TtsLocales.LISTED),
        )
        finish()
    }
}

/** The sentence Android's settings play as an example. */
class GetSampleTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(
            TextToSpeech.LANG_AVAILABLE,
            Intent().putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT, getString(R.string.sample_text)),
        )
        finish()
    }
}
