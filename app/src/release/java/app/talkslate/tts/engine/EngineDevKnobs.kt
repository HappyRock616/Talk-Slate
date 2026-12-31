package app.talkslate.tts.engine

import java.io.File

/** Release twin of the debug source set's A/B knobs: never any override. */
object EngineDevKnobs {

    fun get(filesDir: File, key: String): String? = null
}
