package local.recorder.core

import java.io.BufferedInputStream
import java.io.InputStream

/**
 * AAC sound as a row of frames that each say their own length. Such a file is whole at every moment, unlike an M4A, which
 * cannot be played before its end was written. So compressed sound is kept this way until the recording is over.
 */
object Adts {
    const val HEADER = 7

    /** How many samples of each channel one frame holds. */
    const val SAMPLES = 1024

    private val RATES = listOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /** What goes before a frame of AAC-LC with [size] bytes. */
    fun header(size: Int, rate: Int, channels: Int): ByteArray {
        val length = size + HEADER
        require(length < 1 shl 13) { "A frame of $size bytes" }
        val index = index(rate)
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(), // MPEG-4, no checksum
            (1 shl 6 or (index shl 2) or (channels shr 2)).toByte(),
            (channels and 3 shl 6 or (length shr 11)).toByte(),
            (length shr 3).toByte(),
            (length and 7 shl 5 or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }

    /** What an M4A says about its sound (the AudioSpecificConfig of AAC-LC). */
    fun config(rate: Int, channels: Int): ByteArray {
        val bits = 2 shl 11 or (index(rate) shl 7) or (channels shl 3)
        return byteArrayOf((bits shr 8).toByte(), bits.toByte())
    }

    /** The frames without their headers. A last one that was cut short, or anything that is no frame, ends the row. */
    fun frames(file: InputStream): Sequence<ByteArray> = sequence {
        val input = if (file is BufferedInputStream) file else BufferedInputStream(file, 1 shl 16)
        while (true) {
            val head = input.readNBytes(HEADER)
            if (head.size < HEADER || head[0] != 0xFF.toByte() || head[1] != 0xF1.toByte()) return@sequence
            val size = ((head[3].toInt() and 3 shl 11) or (head[4].toInt() and 0xFF shl 3) or (head[5].toInt() and 0xFF shr 5)) - HEADER
            if (size <= 0) return@sequence
            val frame = input.readNBytes(size)
            if (frame.size < size) return@sequence
            yield(frame)
        }
    }

    private fun index(rate: Int) = RATES.indexOf(rate).also { require(it >= 0) { "No AAC at $rate Hz" } }
}
