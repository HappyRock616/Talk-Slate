package app.talkslate.tts.service

/**
 * How long the app stays running after it spoke, so the model needn't load
 * again: not at all, [SMART_TIMEOUT_MS], or always.
 */
enum class KeepaliveMode { Off, Smart, Persistent }

const val SMART_TIMEOUT_MS: Long = 10L * 60L * 1000L
