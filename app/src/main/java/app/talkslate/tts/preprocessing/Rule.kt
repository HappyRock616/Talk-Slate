package app.talkslate.tts.preprocessing

/** One text clean-up. [transform] never throws: what it can't handle comes back unchanged. */
data class PreprocessingRule(val name: String, val transform: (String) -> String)
