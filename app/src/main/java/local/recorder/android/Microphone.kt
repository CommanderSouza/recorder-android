package local.recorder.android

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import java.io.IOException

/** Where the sound comes from: 16-bit samples. */
interface Microphone : AutoCloseable {
    val rate: Int
    val channels: Int

    /** Waits for the next sound. Below zero when the microphone has to be opened again. */
    fun read(into: ByteArray): Int

    /** Whether Android gives silence instead, as another app or a switch in the quick settings has the microphone. */
    val silenced: Boolean
}

/** The phone's own microphone, or the one of a headset. Needs the permission. */
@SuppressLint("MissingPermission")
class PhoneMicrophone private constructor(private val record: AudioRecord, override val rate: Int, override val channels: Int) : Microphone {
    @Volatile
    override var silenced = false
        private set

    private val watch = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            silenced = record.activeRecordingConfiguration?.isClientSilenced == true
        }
    }

    private fun start() {
        record.registerAudioRecordingCallback(Runnable::run, watch)
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("The microphone does not start")
    }

    override fun read(into: ByteArray) = record.read(into, 0, into.size)

    override fun close() {
        try {
            record.unregisterAudioRecordingCallback(watch)
            record.stop()
        } catch (_: IllegalStateException) {
            // It never started, or is gone
        }
        record.release()
    }

    companion object {
        private const val RATE = 44100

        /** In stereo where the phone can, unless [channels] are asked for: a recording that goes on keeps those it began with. */
        fun open(context: Context, channels: Int? = null): PhoneMicrophone {
            var failure: Exception? = null
            for (count in channels?.let(::listOf) ?: listOf(2, 1)) {
                try {
                    return open(context, count)
                } catch (e: IOException) {
                    failure = e
                }
            }
            throw failure!!
        }

        private fun open(context: Context, channels: Int): PhoneMicrophone {
            val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val least = AudioRecord.getMinBufferSize(RATE, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (least <= 0) throw IOException("No microphone with $channels channels")
            val record = try {
                AudioRecord.Builder().setContext(context).setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    // Half a second, so that a slow disk loses nothing
                    .setBufferSizeInBytes(maxOf(least * 2, RATE * channels)).build()
            } catch (e: UnsupportedOperationException) {
                throw IOException("The microphone cannot be used", e)
            }
            val microphone = PhoneMicrophone(record, RATE, channels)
            try {
                microphone.start()
            } catch (e: Exception) {
                microphone.close()
                throw if (e is IllegalStateException) IOException("The microphone does not start", e) else e
            }
            return microphone
        }
    }
}
