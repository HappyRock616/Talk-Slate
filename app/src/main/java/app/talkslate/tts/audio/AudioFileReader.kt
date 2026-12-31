package app.talkslate.tts.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** Reads the sound out of an audio or video file the user picked, with Android's own decoders. */
object AudioFileReader {

    /** Only so much of a longer file is read: a voice needs seconds. */
    const val MAX_SECONDS = 180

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
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val (sound, rate) = decode(codec, extractor, format)
                if (sound.isEmpty()) throw IOException("no sound in this file")
                SincResampler(rate, sampleRate).process(sound)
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
        val all = FloatArray(frames)
        var at = 0
        for (b in blocks) {
            b.copyInto(all, at)
            at += b.size
        }
        return all to rate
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
