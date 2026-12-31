package app.talkslate.tts.voice

import android.media.AudioFormat
import android.media.AudioTrack
import app.talkslate.tts.service.AudioFocusPort
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay

/** Plays a recording back as it is. Only while the app is in front. */
@Singleton
class ClipPlayer @Inject constructor() {

    @Volatile private var track: AudioTrack? = null

    /** Returns when [clip] has been heard, or [stop] was called. */
    suspend fun play(clip: FloatArray) {
        stop()
        if (clip.isEmpty()) return
        val pcm = ShortArray(clip.size) { (clip[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioFocusPort.SPEECH_ATTRIBUTES)
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(VoiceClip.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        track = t
        try {
            t.write(pcm, 0, pcm.size)
            t.play()
            while (track === t && t.playbackHeadPosition < pcm.size) delay(50)
        } finally {
            if (track === t) track = null
            t.release()
        }
    }

    fun stop() {
        track = null
    }
}
