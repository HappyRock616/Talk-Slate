package app.talkslate.tts.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.talkslate.tts.audio.Loudness
import app.talkslate.tts.audio.SincResampler
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The sample a voice is made from: a few seconds of someone speaking, mono, 24 kHz. */
object VoiceClip {
    const val SAMPLE_RATE = 24_000
    const val MIN_SECONDS = 5f
    const val MAX_SECONDS = 15f

    /** The encoder hears in steps of 80 ms. */
    private const val STEP = 1_920
    private const val PEAK = 0.89f

    /** [audio] from [from] to [to] seconds, at an even level and with soft ends. */
    fun cut(audio: FloatArray, from: Float, to: Float): FloatArray {
        val start = (from * SAMPLE_RATE).toInt().coerceIn(0, audio.size)
        val end = (to * SAMPLE_RATE).toInt().coerceIn(start, audio.size)
        val clip = audio.copyOfRange(start, start + (end - start) / STEP * STEP)
        if (clip.isEmpty()) return clip
        val middle = clip.average().toFloat()
        for (i in clip.indices) clip[i] -= middle
        val wanted = 10f.pow(Loudness.gainTo(Loudness.CLIP_LUFS, clip, SAMPLE_RATE) / 20)
        val gain = minOf(wanted, PEAK / clip.maxOf { abs(it) }.coerceAtLeast(1e-6f))
        val fade = minOf(SAMPLE_RATE / 100, clip.size / 2)
        for (i in clip.indices) {
            val edge = minOf(i, clip.size - 1 - i)
            clip[i] *= gain * if (edge < fade) edge / fade.toFloat() else 1f
        }
        return clip
    }

    /** Where in [audio] the speaking begins and ends, in seconds, at most [MAX_SECONDS] apart. */
    fun speech(audio: FloatArray): ClosedFloatingPointRange<Float> {
        val levels = levels(audio, maxOf(1, audio.size / (SAMPLE_RATE / 20)))
        val step = audio.size.toFloat() / levels.size / SAMPLE_RATE
        val floor = (levels.maxOrNull() ?: 0f) * 0.06f
        val first = levels.indexOfFirst { it > floor }.coerceAtLeast(0)
        val last = levels.indexOfLast { it > floor }.coerceAtLeast(first)
        val length = audio.size.toFloat() / SAMPLE_RATE
        val from = (first * step - 0.15f).coerceAtLeast(0f)
        val to = ((last + 1) * step + 0.25f).coerceAtMost(length)
        // Too short a stretch grows as far as the recording allows.
        val end = maxOf(to, minOf(from + MIN_SECONDS, length))
        val start = minOf(from, maxOf(0f, end - MIN_SECONDS))
        return start..minOf(end, start + MAX_SECONDS)
    }

    /** [bars] levels, 0 to 1, to draw [audio] with. */
    fun levels(audio: FloatArray, bars: Int): FloatArray = FloatArray(bars) { b ->
        val from = (b.toLong() * audio.size / bars).toInt()
        val to = ((b + 1L) * audio.size / bars).toInt()
        if (to <= from) return@FloatArray 0f
        var sum = 0.0
        for (i in from until to) sum += audio[i] * audio[i]
        sqrt(sum / (to - from)).toFloat()
    }

    /** Records until [goOn] says no, telling [level] how loud it is. The microphone must be allowed. */
    @SuppressLint("MissingPermission")
    suspend fun record(maxSeconds: Int, goOn: () -> Boolean, level: (seconds: Float, level: Float) -> Unit): FloatArray =
        withContext(Dispatchers.IO) {
            val size = AudioRecord.getMinBufferSize(MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            // The recogniser's microphone: Android changes its sound the least.
            val mic = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, MIC_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(size, MIC_RATE),
            )
            if (mic.state != AudioRecord.STATE_INITIALIZED) {
                mic.release()
                throw IOException("the microphone is not available")
            }
            val all = ShortArray(MIC_RATE * maxSeconds)
            var n = 0
            try {
                mic.startRecording()
                while (goOn() && n < all.size) {
                    val got = mic.read(all, n, minOf(MIC_RATE / 20, all.size - n))
                    if (got <= 0) throw IOException("the microphone stopped ($got)")
                    var peak = 0
                    for (i in n until n + got) peak = maxOf(peak, abs(all[i].toInt()))
                    n += got
                    level(n.toFloat() / MIC_RATE, peak / 32768f)
                }
            } finally {
                runCatching { mic.stop() }
                mic.release()
            }
            SincResampler(MIC_RATE, SAMPLE_RATE).process(FloatArray(n) { all[it] / 32768f })
        }

    private const val MIC_RATE = 48_000
}

/** The samples of the voices made here, kept so that they can be made again for a new model. */
@Singleton
class ClipStore internal constructor(private val dir: File) {

    @Inject constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "clips"))

    private fun file(sound: String) = File(dir, "$sound.wav")

    fun save(sound: String, clip: FloatArray) {
        dir.mkdirs()
        val bytes = clip.size * 2
        val out = ByteBuffer.allocate(HEADER + bytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(VoiceClip.SAMPLE_RATE).putInt(VoiceClip.SAMPLE_RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        for (v in clip) out.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        file(sound).writeBytes(out.array())
    }

    fun read(sound: String): FloatArray? {
        val f = file(sound).takeIf { it.length() > HEADER } ?: return null
        val pcm = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).position(HEADER) as ByteBuffer
        return pcm.asShortBuffer().let { s -> FloatArray(s.remaining()) { s.get(it) / 32768f } }
    }

    fun remove(sound: String) {
        file(sound).delete()
    }

    private companion object {
        const val HEADER = 44
    }
}
