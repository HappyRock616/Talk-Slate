package app.talkslate.tts.service

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** What must run in the foreground before the app may make a sound: Android 16 mutes everything else. */
fun interface PlaybackHost {
    /** False when Android refuses, because the app is in the background. */
    fun start(): Boolean
}

class ServicePlaybackHost @Inject constructor(
    @ApplicationContext private val context: Context,
    private val host: ServiceHost,
) : PlaybackHost {
    override fun start(): Boolean = try {
        ContextCompat.startForegroundService(
            context, Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_HOST),
        )
        true
    } catch (e: RuntimeException) {
        Log.w("PlaybackHost", "the playback service couldn't start: ${e.message}")
        host.foreground
    }
}
