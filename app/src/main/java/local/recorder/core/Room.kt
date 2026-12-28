package local.recorder.core

/**
 * How long a recording may still go on before the disk is full. It ends while there is room to keep it: compressed sound is
 * needed twice for a moment, when it becomes an M4A.
 */
object Room {
    /** What is left to the phone, in bytes. */
    const val MARGIN = 64L * 1024 * 1024

    /** Seconds, with [free] bytes on the disk and [written] in the recording so far; 0 when it has to end. */
    fun left(quality: Quality, free: Long, written: Long, perSecond: Int): Long {
        val room = free - MARGIN
        val bytes = if (quality == Quality.Compressed) (room - written) / 2 else minOf(room, Wave.LONGEST - written)
        return (bytes / perSecond).coerceAtLeast(0)
    }

    /** Below this, the time that is left is worth showing. */
    const val SHOWN = 60L * 60
}
