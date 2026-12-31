package app.talkslate.tts.devbench

import android.app.Service
import android.content.Intent
import android.os.BatteryManager
import android.os.Debug
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.util.Log
import app.talkslate.tts.devbench.BenchSupport.TAG
import app.talkslate.tts.engine.PocketEngine
import app.talkslate.tts.engine.TtsEngine
import app.talkslate.tts.service.TopAppHold
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Measures the engine without playing anything, DEBUG BUILDS ONLY; see
 * tools/phone-check/bench.sh. Reads the sentences of a file under files/bench
 * and writes them to files/bench/out/<run> as WAVs, with the times in logcat.
 *
 * `voice`, `sentences`, `run`, `passes`; `pace` (default on) waits as long as
 * each sentence lasts, as when it is played; `stopAfter` measures how quickly
 * a sentence can be stopped; `exit` ends the app afterwards, so that the next
 * run starts afresh; `rate` and `pauseMs` as the player asks for them;
 * `topApp` renders the way the app in front does; `cold` doesn't wait for the
 * warm-up. A line of the sentences may be a paragraph, and "\n" a line break.
 */
@AndroidEntryPoint
class EngineBenchService : Service() {

    @Inject lateinit var engine: PocketEngine

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        BenchDevice.startForeground(this, NOTIFICATION_ID, "Engine benchmark running")
        if (intent == null || running) {
            Log.w(TAG, "ignored start (intent=${intent != null}, running=$running)")
            if (!running) stopSelf(startId)
            return START_NOT_STICKY
        }
        val voice = intent.getStringExtra(EXTRA_VOICE)
        val sentencesFile = intent.getStringExtra(EXTRA_SENTENCES)?.let { File(benchDir(), it) }
        if (voice == null || sentencesFile == null || !sentencesFile.isFile) {
            Log.e(TAG, "bad request voice=$voice sentences=$sentencesFile")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val config = RunConfig(
            run = intent.getStringExtra(EXTRA_RUN) ?: "run",
            engine = engine,
            voice = voice,
            sentences = BenchSupport.parseSentences(sentencesFile.readText()),
            passes = intent.getIntExtra(EXTRA_PASSES, 1).coerceAtLeast(1),
            pace = intent.getBooleanExtra(EXTRA_PACE, true),
            stopAfterMs = intent.getIntExtra(EXTRA_STOP_AFTER, 0).toLong(),
            exit = intent.getBooleanExtra(EXTRA_EXIT, false),
            rate = intent.getFloatExtra(EXTRA_RATE, 1f).takeIf { it > 0f } ?: 1f,
            pauseMs = intent.getIntExtra(EXTRA_PAUSE_MS, 0).coerceAtLeast(0),
            cold = intent.getBooleanExtra(EXTRA_COLD, false),
        )
        running = true
        val topApp = if (intent.getBooleanExtra(EXTRA_TOP_APP, false)) TopAppHold.selfSession(this) else null
        scope.launch {
            val wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "talkslate:bench")
            wake.acquire(WAKE_TIMEOUT_MS)
            try {
                runBench(config)
            } catch (t: Throwable) {
                Log.e(TAG, "failed run=${config.run}: ${t.message}", t)
            } finally {
                if (wake.isHeld) wake.release()
                topApp?.let { withContext(Dispatchers.Main + NonCancellable) { it.shutdown() } }
                running = false
                stopSelf(startId)
                if (config.exit) {
                    // stopSelf cancels this scope in onDestroy: the wait must not be cancellable.
                    withContext(NonCancellable) { delay(1_000) } // let logcat drain the done line
                    Process.killProcess(Process.myPid())
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private data class RunConfig(
        val run: String,
        val engine: TtsEngine,
        val voice: String,
        val sentences: List<String>,
        val passes: Int,
        val pace: Boolean,
        val stopAfterMs: Long,
        val exit: Boolean,
        val rate: Float,
        val pauseMs: Int,
        val cold: Boolean,
    )

    private fun benchDir(): File = File(filesDir, "bench")

    private suspend fun runBench(c: RunConfig) {
        val name = c.engine.engineName
        Log.i(TAG, "start run=${c.run} engine=$name voice=${c.voice} sentences=${c.sentences.size} passes=${c.passes} rate=${c.rate} pace=${c.pace} stopAfter=${c.stopAfterMs} ${thermal()}")

        // From nothing loaded.
        engine.release()
        System.gc()
        delay(1_500)
        val pssBeforeKb = Debug.getPss()
        val peak = PeakPss.start(scope)
        val t0 = System.nanoTime()
        c.engine.ensureModelLoaded()
        val loadMs = (System.nanoTime() - t0) / 1_000_000
        if (!c.cold) delay(WARMUP_SETTLE_MS) // the engine's async warm-up synth holds its lock meanwhile
        val pssAfterKb = if (c.cold) -1 else Debug.getPss() // getPss takes long enough to skew a cold first sound
        Log.i(TAG, "load run=${c.run} engine=$name cold=${c.cold} loadMs=$loadMs pssBeforeKb=$pssBeforeKb pssAfterKb=$pssAfterKb pssDeltaKb=${pssAfterKb - pssBeforeKb}")
        render(c, peak)
    }

    private suspend fun render(c: RunConfig, peak: PeakPss) {
        val name = c.engine.engineName

        val cpuStartMs = Process.getElapsedCpuTime()
        val chargeStartUah = chargeCounterUah()
        val renderStartNs = System.nanoTime()
        val outDir = File(benchDir(), "out/${c.run}").apply { mkdirs() }
        for (pass in 1..c.passes) {
            val results = ArrayList<BenchSupport.SentenceResult>()
            for ((idx, text) in c.sentences.withIndex()) {
                if (c.stopAfterMs > 0) {
                    measureStop(c, pass, idx, text)
                    delay(PACE_EXTRA_MS)
                    continue
                }
                val pcm = ArrayList<ShortArray>()
                val start = System.nanoTime()
                var firstNs = 0L
                c.engine.synthesizeStream(text, c.voice, 1f, c.rate, sentencePauseMs = c.pauseMs).collect {
                    if (firstNs == 0L) firstNs = System.nanoTime()
                    pcm.add(it.pcm)
                }
                val totalMs = (System.nanoTime() - start) / 1_000_000
                val merged = ShortArray(pcm.sumOf { it.size }).also { out ->
                    var pos = 0
                    for (p in pcm) { p.copyInto(out, pos); pos += p.size }
                }
                val audioMs = merged.size * 1000L / c.engine.sampleRate
                val r = BenchSupport.SentenceResult(
                    index = idx,
                    chars = text.length,
                    ttfaMs = if (firstNs == 0L) -1 else (firstNs - start) / 1_000_000,
                    totalMs = totalMs,
                    audioMs = audioMs,
                )
                results += r
                Log.i(TAG, BenchSupport.sentenceLine(c.run, name, pass, r))
                if (pass == 1) {
                    File(outDir, String.format(Locale.ROOT, "%02d.wav", idx))
                        .writeBytes(BenchSupport.wavBytes(merged, c.engine.sampleRate))
                }
                if (c.pace) delay((audioMs / c.rate).toLong() + PACE_EXTRA_MS)
            }
            Log.i(TAG, BenchSupport.passSummaryLine(c.run, name, pass, results) + " ${thermal()}")
        }
        val renderMs = (System.nanoTime() - renderStartNs) / 1_000_000
        val cpuMs = Process.getElapsedCpuTime() - cpuStartMs
        val chargeUah = chargeStartUah - chargeCounterUah()
        Log.i(
            TAG,
            "done run=${c.run} engine=$name pssKb=${Debug.getPss()} peakPssKb=${peak.stop()} " +
                "vmHwmKb=${vmHwmKb()} renderWallMs=$renderMs cpuMs=$cpuMs chargeUah=$chargeUah ${thermal()}",
        )
    }

    /** Start [text], cancel it [RunConfig.stopAfterMs] in, and log how long the cancel takes to land. */
    private suspend fun measureStop(c: RunConfig, pass: Int, idx: Int, text: String) = coroutineScope {
        var samples = 0L
        val job = launch {
            c.engine.synthesizeStream(text, c.voice, 1f, 1f).collect { samples += it.pcm.size }
        }
        delay(c.stopAfterMs)
        val finishedFirst = job.isCompleted
        val t0 = System.nanoTime()
        job.cancelAndJoin()
        val stopMs = (System.nanoTime() - t0) / 1_000_000
        Log.i(
            TAG,
            "stop run=${c.run} engine=${c.engine.engineName} pass=$pass idx=$idx chars=${text.length} " +
                "stopAfterMs=${c.stopAfterMs} stopMs=$stopMs audioBeforeStopMs=${samples * 1000 / c.engine.sampleRate} " +
                "finishedFirst=$finishedFirst",
        )
    }

    private fun thermal(): String = BenchDevice.thermal(this)

    private fun chargeCounterUah(): Long =
        getSystemService(BatteryManager::class.java).getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)

    /** Peak resident set of this process so far (fresh per run with `exit`). */
    private fun vmHwmKb(): Long =
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }
            ?.filter(Char::isDigit)?.toLongOrNull() ?: -1

    /** Highest PSS seen every [PEAK_SAMPLE_MS] until [stop]. */
    private class PeakPss private constructor(private val job: kotlinx.coroutines.Job, private val max: AtomicLong) {
        fun stop(): Long {
            job.cancel()
            return max.get()
        }

        companion object {
            fun start(scope: CoroutineScope): PeakPss {
                val max = AtomicLong(0)
                val job = scope.launch {
                    while (true) {
                        max.accumulateAndGet(Debug.getPss(), ::maxOf)
                        delay(PEAK_SAMPLE_MS)
                    }
                }
                return PeakPss(job, max)
            }
        }
    }

    companion object {
        const val EXTRA_VOICE = "voice"
        const val EXTRA_SENTENCES = "sentences"
        const val EXTRA_RUN = "run"
        const val EXTRA_PASSES = "passes"
        const val EXTRA_PACE = "pace"
        const val EXTRA_STOP_AFTER = "stopAfter"
        const val EXTRA_EXIT = "exit"
        const val EXTRA_RATE = "rate"
        const val EXTRA_TOP_APP = "topApp"
        const val EXTRA_PAUSE_MS = "pauseMs"
        const val EXTRA_COLD = "cold"

        private const val NOTIFICATION_ID = 0xB1
        private const val WARMUP_SETTLE_MS = 3_000L
        private const val PACE_EXTRA_MS = 250L
        private const val WAKE_TIMEOUT_MS = 30 * 60 * 1000L
        private const val PEAK_SAMPLE_MS = 500L
    }
}
