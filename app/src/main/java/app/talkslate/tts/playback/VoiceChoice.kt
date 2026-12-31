package app.talkslate.tts.playback

/** Which voice reads. */
sealed interface VoiceChoice {
    /** The voice set for Talk Slate itself, whatever it is by then. */
    data object Own : VoiceChoice

    data class Saved(val voiceId: String) : VoiceChoice
}
