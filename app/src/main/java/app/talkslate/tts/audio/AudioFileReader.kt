package app.talkslate.tts.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** Reads the sound out of an audio or video file the user picked, with Android's own decoders. */
object AudioFileReader {

    /** Only so much of a longer file is read: a voice needs seconds. */
    const val MAX_SECONDS = 180

    private const val TAG = "AudioFileReader"
    private const val PLAIN_BYTES = 1 shl 18
    private val PLAIN = setOf(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_FLOAT)
    private const val WAIT_US = 10_000L
    private const val GIVE_UP_MS = 60_000L

    /** [uri]'s sound as mono at [sampleRate]. @throws IOException when there is none it can read. */
    suspend fun read(context: Context, uri: Uri, sampleRate: Int): FloatArray = runInterruptible(Dispatchers.IO) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("no sound in this file")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val started = System.nanoTime()
            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW && encoding(format) in PLAIN) {
                val (sound, rate) = plain(extractor, format)
                return@runInterruptible done(sound, rate, sampleRate, mime, started)
            }
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val (sound, rate) = decode(codec, extractor, format)
                done(sound, rate, sampleRate, mime, started)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } catch (e: IllegalStateException) {
            throw IOException("this file can't be read", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("this file can't be read", e)
        } finally {
            extractor.release()
        }
    }

    private fun done(sound: FloatArray, rate: Int, sampleRate: Int, mime: String, started: Long): FloatArray {
        if (sound.isEmpty()) throw IOException("no sound in this file")
        return SincResampler(rate, sampleRate).process(sound).also {
            Log.i(TAG, "read ${sound.size / rate} s of $mime in ${(System.nanoTime() - started) / 1_000_000} ms")
        }
    }

    private fun encoding(format: MediaFormat): Int =
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT

    /** WAV and FLAC come out of the extractor as plain samples. Android's "decoder" for those only copies them, and takes longer than FLAC itself. */
    private fun plain(extractor: MediaExtractor, format: MediaFormat): Pair<FloatArray, Int> {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val float = encoding(format) == AudioFormat.ENCODING_PCM_FLOAT
        val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        val buf = ByteBuffer.allocateDirect(maxOf(size, PLAIN_BYTES)).order(ByteOrder.LITTLE_ENDIAN)
        val blocks = ArrayList<FloatArray>()
        var frames = 0
        while (frames < MAX_SECONDS * rate) {
            if (Thread.interrupted()) throw InterruptedException()
            buf.clear()
            val n = extractor.readSampleData(buf, 0)
            if (n < 0) break
            buf.position(0)
            buf.limit(n)
            blocks += mono(buf.slice().order(ByteOrder.LITTLE_ENDIAN), channels, float).also { frames += it.size }
            extractor.advance()
        }
        return joined(blocks, frames) to rate
    }

    private fun joined(blocks: List<FloatArray>, frames: Int): FloatArray {
        val all = FloatArray(frames)
        var at = 0
        for (b in blocks) {
            b.copyInto(all, at)
            at += b.size
        }
        return all
    }

    private fun decode(codec: MediaCodec, extractor: MediaExtractor, input: MediaFormat): Pair<FloatArray, Int> {
        // The decoder's own word counts: some files say half the real rate.
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var float = false
        val blocks = ArrayList<FloatArray>()
        var frames = 0
        val info = MediaCodec.BufferInfo()
        var fed = false
        val giveUp = System.nanoTime() + GIVE_UP_MS * 1_000_000
        while (true) {
            if (Thread.interrupted()) throw InterruptedException()
            if (System.nanoTime() > giveUp) throw IOException("this file takes too long to read")
            if (!fed) {
                val i = codec.dequeueInputBuffer(WAIT_US)
                if (i >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, WAIT_US)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            }
            if (o < 0) continue
            if (info.size > 0) {
                val buf = codec.getOutputBuffer(o)!!
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                blocks += mono(buf.order(ByteOrder.LITTLE_ENDIAN), channels, float).also { frames += it.size }
            }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || frames >= MAX_SECONDS * rate) break
        }
        return joined(blocks, frames) to rate
    }

    /** All channels as one, -1 to 1. */
    internal fun mono(buf: ByteBuffer, channels: Int, float: Boolean): FloatArray {
        val shorts = if (float) null else buf.asShortBuffer()
        val floats = if (float) buf.asFloatBuffer() else null
        val n = (shorts?.remaining() ?: floats!!.remaining()) / channels
        return FloatArray(n) { f ->
            var sum = 0f
            for (c in 0 until channels) sum += shorts?.get(f * channels + c)?.div(32768f) ?: floats!!.get(f * channels + c)
            sum / channels
        }
    }
}
