package app.talkslate.tts.service

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.talkslate.tts.audio.watermark.Watermark
import app.talkslate.tts.data.SettingsRepository
import app.talkslate.tts.engine.TtsEngine
import app.talkslate.tts.playback.ResidencyPort
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Decides how long the model stays in memory (about 440 MB). It goes
 * [idleTimeoutMs] after the last speech, or sooner when the phone runs out of
 * memory, and never while something is speaking. With keep-ready set to
 * Always it goes only when memory is short.
 *
 * [markSynth] and [endSynth] may be called from any thread and never block;
 * [awaitRelease] and [beginSynth] wait while the model is being released.
 */
@Singleton
class EngineResidency internal constructor(
    private val release: () -> Unit,
    private val keepaliveMode: suspend () -> KeepaliveMode,
    private val clock: () -> Long,
    private val idleTimeoutMs: Long = SMART_TIMEOUT_MS,
    private val lowMemory: () -> Boolean = { false },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ResidencyPort {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        settings: SettingsRepository,
        engine: TtsEngine,
        watermark: Watermark,
    ) : this(
        release = {
            engine.release()
            watermark.release()
        },
        keepaliveMode = { settings.keepaliveMode.first() },
        clock = SystemClock::elapsedRealtime,
        lowMemory = { systemLowOnMemory(context) },
    )

    private val lock = Object()
    private var speaking = 0
    private var releasing = false

    /** When something last spoke; null once released. */
    private var lastUsed: Long? = null
    private var idleCheck: Job? = null

    /** [markSynth] and then [awaitRelease], for callers that may block. */
    fun beginSynth() {
        markSynth(NAME)
        awaitRelease(NAME)
    }

    fun endSynth() = endSynth(NAME)

    override fun markSynth(engine: String) = synchronized(lock) {
        speaking++
        lastUsed = clock()
    }

    override fun awaitRelease(engine: String) = synchronized(lock) {
        while (releasing) lock.wait()
    }

    override fun endSynth(engine: String) = synchronized(lock) {
        speaking = (speaking - 1).coerceAtLeast(0)
        lastUsed = clock()
        if (speaking == 0) {
            idleCheck?.cancel()
            idleCheck = scope.launch {
                delay(PRESSURE_IDLE_MS)
                releaseIfIdle()
                delay((idleTimeoutMs - PRESSURE_IDLE_MS).coerceAtLeast(0))
                releaseIfIdle()
            }
        }
    }

    /** The Application's `onTrimMemory`. */
    fun onTrimMemory(level: Int) {
        if (!isMemoryPressure(level)) return
        Log.i(TAG, "low on memory ($level)")
        scope.launch { releaseIfIdle(pressure = true) }
    }

    /** Releases the model if nothing has used it for long enough. */
    internal suspend fun releaseIfIdle(pressure: Boolean = false) {
        val short = pressure || lowMemory()
        if (!short && keepaliveMode() == KeepaliveMode.Persistent) return
        val limit = if (short) minOf(PRESSURE_IDLE_MS, idleTimeoutMs) else idleTimeoutMs
        synchronized(lock) {
            val last = lastUsed ?: return
            if (speaking > 0 || releasing || clock() - last < limit) return
            releasing = true
            lastUsed = null
        }
        Log.i(TAG, "releasing the model${if (short) ": low on memory" else ""}")
        try {
            release()
        } finally {
            finished()
        }
    }

    /**
     * Runs [change], such as a switch to another model, with the model out of
     * memory. Whatever is speaking stops; speech asked for meanwhile waits and
     * then loads what [change] left.
     */
    fun whileReleased(change: () -> Unit) {
        synchronized(lock) {
            while (releasing) lock.wait()
            releasing = true
        }
        try {
            release()
            change()
            // Speech cut off a moment ago may have loaded the old model again.
            release()
        } finally {
            finished()
        }
    }

    private fun finished() = synchronized(lock) {
        releasing = false
        lock.notifyAll()
    }

    companion object {
        private const val TAG = "EngineResidency"
        private const val NAME = ""

        /** How long the model stays unused when memory is short. */
        const val PRESSURE_IDLE_MS = 60_000L

        /** The serious levels only; both reach Android 13 and lower. */
        @Suppress("DEPRECATION")
        internal fun isMemoryPressure(level: Int): Boolean =
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE

        /** Android 14 and up no longer send those levels, so memory is asked for instead. */
        private fun systemLowOnMemory(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
            val am = context.getSystemService(ActivityManager::class.java) ?: return false
            return ActivityManager.MemoryInfo().also(am::getMemoryInfo).lowMemory
        }
    }
}
