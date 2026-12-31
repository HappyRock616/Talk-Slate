package app.talkslate.tts.perf

import app.talkslate.tts.data.SettingsRepository
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/**
 * How fast this phone makes speech, as measured, and from it whether sound can
 * stream or a whole sentence has to be ready first
 * ([app.talkslate.tts.engine.RenderMode]).
 */
object RenderPace {

    /**
     * [rtf]: seconds of work per second of audio. [limit]: the most it may be,
     * times the playing speed, for sound to stream. [firstPieceStreams]: a
     * request's first piece streams even past that, when more follow.
     */
    data class Estimate(val rtf: Double, val source: String, val limit: Double = LIMIT, val firstPieceStreams: Boolean = false)

    /** For reading in the app. Its measure includes each piece's start, so it leaves more room than [SYSTEM_TTS_LIMIT]. */
    const val LIMIT: Double = 0.6

    /**
     * For speaking in other apps, whose measure leaves the start out: in 39
     * takes on a Pixel 6a none stalled up to 0.85 and 4 of 6 did above 0.87.
     */
    const val SYSTEM_TTS_LIMIT: Double = 0.8

    /** The fastest playing speed that streams while nothing has been measured yet. */
    const val UNMEASURED_MAX_SPEED = 1.35f

    fun ofSystem(rtf: Double): Estimate = Estimate(rtf, "system", SYSTEM_TTS_LIMIT, firstPieceStreams = true)

    suspend fun estimate(settings: SettingsRepository, systemTts: Boolean = false): Estimate? {
        if (systemTts) settings.systemTtsRtf.first()?.takeIf { it > 0.0 }?.let { return ofSystem(it) }
        return settings.engineRtf.first()?.takeIf { it > 0.0 }?.let { Estimate(it, "measured") }
    }

    /** Whether speech made at [rtf] can't keep up when played at [speed]. */
    fun behind(rtf: Double?, speed: Float, limit: Double = LIMIT): Boolean =
        if (rtf != null && rtf > 0.0) rtf * speed > limit else speed > UNMEASURED_MAX_SPEED
}

/** The running average of those measurements. */
object RollingRtf {

    /** The newest sample's weight: quick enough to notice a phone getting hot, slow enough to ignore one odd value. */
    const val ALPHA: Double = 0.3

    fun update(previous: Double?, sample: Double): Double =
        if (previous == null) sample else previous + ALPHA * (sample - previous)

    /** How far the average must move before it replaces the figure in use, so a phone right on the line doesn't flip back and forth. */
    const val DEADBAND: Double = 0.10

    fun settle(current: Double?, average: Double): Double =
        if (current != null && abs(average - current) <= DEADBAND * current) current else average
}
