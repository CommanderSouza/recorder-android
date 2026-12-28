package local.recorder.android

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import local.recorder.core.Adts
import local.recorder.core.Quality
import java.io.FileOutputStream
import java.io.IOException

/** Where the sound of a recording goes. What was written stays readable, whatever happens next. */
interface Sink {
    /** Bytes in the file so far. */
    val written: Long

    /** Takes [count] bytes of 16-bit samples. */
    fun write(sound: ByteArray, count: Int)

    /** Has the disk really keep what was written. */
    fun sync()

    /** Writes what is still on its way, and closes the file. */
    fun finish()
}

/** The samples as they are. The header, which says how long the file is, comes when the recording is over. */
class WaveSink(private val out: FileOutputStream) : Sink {
    override var written = 0L
        private set

    override fun write(sound: ByteArray, count: Int) {
        out.write(sound, 0, count)
        written += count
    }

    override fun sync() = out.fd.sync()

    override fun finish() = out.use { sync() }
}

/** Compresses to AAC, frame by frame ([Adts]). */
class AacSink(private val out: FileOutputStream, private val rate: Int, private val channels: Int) : Sink {
    private val codec = encoder()
    private val info = MediaCodec.BufferInfo()
    private var fed = 0L
    private var frame = ByteArray(2048)
    override var written = 0L
        private set

    private fun encoder(): MediaCodec {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, Quality.bits(channels))
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: RuntimeException) {
            codec.release()
            throw e
        }
        return codec
    }

    override fun write(sound: ByteArray, count: Int) {
        var at = 0
        var since = System.nanoTime()
        while (at < count) {
            val index = codec.dequeueInputBuffer(WAIT)
            if (index >= 0) since = System.nanoTime() else if (System.nanoTime() - since > STUCK) throw IOException("The encoder takes nothing more")
            if (index >= 0) {
                val buffer = codec.getInputBuffer(index)!!
                buffer.clear()
                val part = minOf(buffer.remaining(), count - at).let { it - it % (2 * channels) }
                buffer.put(sound, at, part)
                codec.queueInputBuffer(index, 0, part, time(), 0)
                at += part
                fed += part / (2 * channels)
            }
            drain(0)
        }
    }

    private fun time() = fed * 1_000_000 / rate

    /** Writes the frames that are ready. True once the last one was among them. */
    private fun drain(wait: Long): Boolean {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, wait)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return false
            if (index < 0) continue
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val buffer = codec.getOutputBuffer(index)!!
                    val length = info.size + Adts.HEADER
                    if (frame.size < length) frame = ByteArray(length)
                    Adts.header(info.size, rate, channels).copyInto(frame)
                    buffer.position(info.offset)
                    buffer.get(frame, Adts.HEADER, info.size)
                    out.write(frame, 0, length)
                    written += length
                }
            } finally {
                codec.releaseOutputBuffer(index, false)
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
        }
    }

    override fun sync() = out.fd.sync()

    override fun finish() = out.use {
        try {
            end()
        } finally {
            codec.release()
            sync()
        }
    }

    private fun end() {
        val until = System.nanoTime() + STUCK
        var asked = false
        while (System.nanoTime() < until) {
            if (!asked) {
                val index = codec.dequeueInputBuffer(WAIT)
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, time(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    asked = true
                }
            }
            if (drain(WAIT)) return
        }
        throw IOException("The encoder does not end")
    }

    private companion object {
        /** In µs. */
        const val WAIT = 10_000L

        /** In ns. */
        const val STUCK = 2_000_000_000L
    }
}
