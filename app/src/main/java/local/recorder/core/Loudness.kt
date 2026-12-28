package local.recorder.core

import kotlin.math.abs
import kotlin.math.log10

object Loudness {
    private const val QUIET = 50f

    /** The loudest of [count] bytes of 16-bit sound, from 0 (silent, or below -50 dB) to 1. */
    fun of(sound: ByteArray, count: Int): Float {
        var peak = 0
        for (i in 0 until count - 1 step 2) peak = maxOf(peak, abs((sound[i + 1].toInt() shl 8) or (sound[i].toInt() and 0xFF)))
        if (peak == 0) return 0f
        return ((20 * log10(peak / 32768f) + QUIET) / QUIET).coerceIn(0f, 1f)
    }
}
