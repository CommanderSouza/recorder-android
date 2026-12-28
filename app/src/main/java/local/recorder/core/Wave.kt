package local.recorder.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A WAV file: 44 bytes that say what follows, then the sound as it came from the microphone. */
object Wave {
    const val HEADER = 44

    /** The most sound that fits: a WAV file counts its bytes with 32 bits. */
    const val LONGEST = 0xFFFF_FFFFL - HEADER

    /** The start of a file with [length] bytes of 16-bit sound. */
    fun header(rate: Int, channels: Int, length: Long): ByteArray {
        val sound = length.coerceIn(0, LONGEST)
        return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt((sound + HEADER - 8).toInt()).put("WAVE".toByteArray())
            put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort())
            putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
            put("data".toByteArray()).putInt(sound.toInt())
        }.array()
    }
}
