package app.marmalade.tts.devbench

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import app.marmalade.tts.devbench.BenchSupport.TAG
import java.io.File
import java.util.Locale

/**
 * Has another speech engine on the phone read the bench sentences into WAVs,
 * for a listening comparison. DEBUG BUILDS ONLY, started like
 * [EngineBenchService]; plays nothing and changes no setting of that engine.
 *
 *   --es package <engine package> --es sentences sentences.txt --es run <name>
 */
class OtherEngineBenchService : Service() {

    private var tts: TextToSpeech? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        BenchDevice.startForeground(this, NOTIFICATION_ID, "Comparison recording running")
        val engine = intent?.getStringExtra("package")
        val run = intent?.getStringExtra("run") ?: "other"
        val file = intent?.getStringExtra("sentences")?.let { File(filesDir, "bench/$it") }
        if (engine == null || tts != null || file?.isFile != true) {
            Log.e(TAG, "bad request package=$engine sentences=$file")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val sentences = BenchSupport.parseSentences(file.readText())
        val out = File(filesDir, "bench/out/$run").apply { mkdirs() }
        tts = TextToSpeech(this, { status -> if (status == TextToSpeech.SUCCESS) start(sentences, out, run) else finish("failed run=$run: no engine") }, engine)
        return START_NOT_STICKY
    }

    private fun start(sentences: List<String>, out: File, run: String) {
        val t = tts ?: return
        t.language = Locale.US
        Log.i(TAG, "start run=$run voice=${t.voice?.name}")
        val started = LongArray(sentences.size)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { started[id.toInt()] = System.nanoTime() }
            override fun onDone(id: String) {
                val i = id.toInt()
                val ms = (System.nanoTime() - started[i]) / 1_000_000
                Log.i(TAG, "other run=$run idx=$i ms=$ms bytes=${File(out, name(i)).length()}")
                if (i == sentences.lastIndex) finish("done run=$run")
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) = finish("failed run=$run: utterance $id")
        })
        sentences.forEachIndexed { i, s -> t.synthesizeToFile(s, Bundle(), File(out, name(i)), "$i") }
    }

    private fun name(i: Int) = String.format(Locale.ROOT, "%02d.wav", i)

    private fun finish(line: String) {
        Log.i(TAG, line)
        stopSelf()
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val NOTIFICATION_ID = 0xB2
    }
}
