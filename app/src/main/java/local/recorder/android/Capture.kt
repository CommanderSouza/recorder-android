package local.recorder.android

import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import local.recorder.core.Loudness
import java.io.IOException
import kotlin.concurrent.thread

/** Why a recording ended. */
enum class End { Asked, Full, Longest, Microphone, Failed }

/** One recording while it is made. It has a thread of its own, on which [microphone] is read and [Sink] written. */
class Capture(
    private val microphone: (channels: Int?) -> Microphone,
    /** Makes the file once it is known what the microphone gives. */
    private val sink: (rate: Int, channels: Int) -> Sink,
    /** Seconds that may still be written, asked every second or so. */
    private val left: (Sink) -> Long,
    private val listener: Listener,
) {
    /** Called on the recording's thread. */
    interface Listener {
        fun onSound(millis: Long, loudness: Float)
        fun onLeft(seconds: Long)
        fun onSilenced(silenced: Boolean)
        fun onEnd(end: End)
    }

    private val lock = Object()
    private var paused = false
    private var ending = false
    private var running: Thread? = null

    fun start() {
        running = thread(name = "recording", priority = Thread.MAX_PRIORITY, block = ::run)
    }

    /** While it is paused, nobody listens: the microphone is given back. */
    fun pause(on: Boolean) = synchronized(lock) {
        paused = on
        lock.notifyAll()
    }

    fun end() = synchronized(lock) {
        ending = true
        lock.notifyAll()
    }

    /** False when it is time to end. */
    private fun go(beforeWaiting: () -> Unit): Boolean = synchronized(lock) {
        if (paused && !ending) beforeWaiting()
        while (paused && !ending) lock.wait()
        !ending
    }

    private fun run() {
        var source: Microphone? = null
        var target: Sink? = null
        var channels: Int? = null
        var silenced = false
        fun hush(now: Boolean) {
            if (now != silenced) listener.onSilenced(now)
            silenced = now
        }

        fun release() {
            source?.close()
            source = null
            hush(false)
        }

        fun record(): End {
            var buffer = ByteArray(0)
            var bytes = 0L
            var looked = 0L
            var failures = 0
            while (go(::release)) {
                val from = source ?: try {
                    microphone(channels).also { source = it }
                } catch (e: IOException) {
                    Log.w(TAG, "No microphone", e)
                    null
                }
                if (from != null && buffer.isEmpty()) {
                    channels = from.channels
                    buffer = ByteArray(from.rate / PARTS * from.channels * 2)
                }
                val count = from?.read(buffer) ?: -1
                if (from == null || count < 0) {
                    // The audio service of the phone may have started again, or a headset is gone
                    release()
                    if (++failures > TRIES) return End.Microphone
                    synchronized(lock) { if (!ending) lock.wait(300) }
                    continue
                }
                failures = 0
                if (count == 0) continue
                val to = target ?: sink(from.rate, from.channels).also { target = it }
                to.write(buffer, count)
                bytes += count
                val perSecond = from.rate * from.channels * 2L
                listener.onSound(bytes * 1000 / perSecond, Loudness.of(buffer, count))
                hush(from.silenced)
                if (bytes - looked >= perSecond * LOOK) {
                    looked = bytes
                    to.sync()
                    val seconds = left(to)
                    listener.onLeft(seconds)
                    if (seconds <= LOOK) return if (to.written > FOUR_GB) End.Longest else End.Full
                }
            }
            return End.Asked
        }

        val end = try {
            record()
        } catch (e: IOException) {
            Log.e(TAG, "The recording cannot go on", e)
            if (isFull(e)) End.Full else End.Failed
        } catch (e: RuntimeException) {
            // The encoder and the microphone throw these
            Log.e(TAG, "The recording cannot go on", e)
            End.Failed
        }
        release()
        val last = try {
            target?.finish()
            end
        } catch (e: IOException) {
            Log.e(TAG, "The last sound is lost", e)
            if (end == End.Asked && isFull(e)) End.Full else end
        } catch (e: RuntimeException) {
            Log.e(TAG, "The last sound is lost", e)
            end
        }
        listener.onEnd(last)
    }

    companion object {
        private const val TAG = "Recorder"

        /** Reads a second in so many parts. */
        private const val PARTS = 20
        private const val TRIES = 10

        /** Seconds between two looks at the disk. */
        const val LOOK = 2
        private const val FOUR_GB = 4_000_000_000L

        fun isFull(e: IOException): Boolean = generateSequence<Throwable>(e) { it.cause }.any { it is NoRoom || it is ErrnoException && it.errno == OsConstants.ENOSPC || it.message?.contains("ENOSPC") == true || it.message?.contains("No space left") == true }
    }
}
