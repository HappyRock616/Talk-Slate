package app.talkslate.tts.devbench

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import app.talkslate.tts.MainActivity
import app.talkslate.tts.ui.VoicesViewModel
import java.io.File

/** The app over the lock screen, DEBUG BUILDS ONLY, for testing a phone that nobody is there to unlock. `sample`: a file under files/bench to make a voice from. */
class OverLockActivity : MainActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        super.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val sample = intent.getStringExtra("sample") ?: return
        ViewModelProvider(this)[VoicesViewModel::class.java].import(Uri.fromFile(File(filesDir, "bench/$sample")))
    }
}
