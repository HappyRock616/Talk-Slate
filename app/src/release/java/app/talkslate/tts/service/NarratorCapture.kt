package app.talkslate.tts.service

import app.talkslate.tts.playback.PcmTrack
import java.io.File

/** Release twin of the debug source set's reader capture: never captures. */
object NarratorCapture {

    fun wrap(track: PcmTrack, filesDir: File): PcmTrack = track
}
