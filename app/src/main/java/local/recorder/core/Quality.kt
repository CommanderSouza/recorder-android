package local.recorder.core

/** How a recording is kept. */
enum class Quality(val extension: String, val mime: String) {
    /** AAC in an M4A: about 1 MB a minute. */
    Compressed("m4a", "audio/mp4"),

    /** The sound as it is, in a WAV: about 10 MB a minute. */
    Lossless("wav", "audio/x-wav");

    /** Bytes of a second. */
    fun perSecond(rate: Int, channels: Int): Int = if (this == Compressed) bits(channels) / 8 else rate * channels * 2

    companion object {
        /** Bits of a second of AAC. */
        fun bits(channels: Int) = if (channels == 1) 96_000 else 160_000
    }
}
