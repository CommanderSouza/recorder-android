package local.recorder.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Writes AAC-LC frames as an M4A (ISO 14496-12 and -14): a table that says where each frame is, then the frames. The table
 * comes first, so an app that gets the file over the network can play it at once. Unlike Android's own muxer, this one says
 * when the disk is full.
 */
object M4a {
    /** Frames that lie together, about a second. Players look for a place in the sound by these. */
    private const val CHUNK = 43

    /** [sizes] of the frames that [frames] gives, in the same order. */
    fun write(out: OutputStream, rate: Int, channels: Int, sizes: IntArray, made: Long, frames: Sequence<ByteArray>) {
        val type = box("ftyp") { text("M4A "); int(0); text("M4A "); text("mp42"); text("isom") }
        val sound = sizes.sumOf { it.toLong() }
        // The table is as long as it is, whatever the numbers in it say
        val length = moov(rate, channels, sizes, made, 0).size
        out.write(type)
        out.write(moov(rate, channels, sizes, made, type.size + length + 8L))
        out.write(ByteBuffer.allocate(8).putInt((sound + 8).toInt()).put("mdat".toByteArray()).array())
        var count = 0
        for (frame in frames) {
            require(frame.size == sizes[count++]) { "Frame $count is another one" }
            out.write(frame)
        }
        require(count == sizes.size) { "$count frames of ${sizes.size}" }
    }

    private class Box(private val out: ByteArrayOutputStream) {
        private val data = DataOutputStream(out)
        fun int(vararg values: Int) = values.forEach(data::writeInt)
        fun long(vararg values: Long) = values.forEach(data::writeLong)
        fun short(vararg values: Int) = values.forEach(data::writeShort)
        fun byte(vararg values: Int) = values.forEach(data::writeByte)
        fun bytes(value: ByteArray) = data.write(value)
        fun text(value: String) = bytes(value.toByteArray())
        fun matrix() = int(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)
        fun box(name: String, content: Box.() -> Unit) = bytes(M4a.box(name, content))
    }

    private fun box(name: String, content: Box.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        Box(out).apply { int(0); text(name) }.content()
        return out.toByteArray().also { ByteBuffer.wrap(it).putInt(0, it.size) }
    }

    private fun moov(rate: Int, channels: Int, sizes: IntArray, made: Long, start: Long): ByteArray {
        val samples = sizes.size.toLong() * Adts.SAMPLES
        val millis = (samples * 1000 / rate).toInt()
        val date = made / 1000 + 2_082_844_800 // Counted from 1904
        return box("moov") {
            box("mvhd") {
                int(0, date.toInt(), date.toInt(), 1000, millis, 0x10000)
                short(0x100, 0); int(0, 0); matrix(); int(0, 0, 0, 0, 0, 0)
                int(2)
            }
            box("trak") {
                box("tkhd") {
                    int(7, date.toInt(), date.toInt(), 1, 0, millis, 0, 0)
                    short(0, 0, 0x100, 0); matrix(); int(0, 0)
                }
                box("mdia") {
                    // The long form: more than 27 hours do not fit into the short one
                    box("mdhd") { int(1 shl 24); long(date, date); int(rate); long(samples); short(0x55C4, 0) }
                    box("hdlr") { int(0, 0); text("soun"); int(0, 0, 0); text("Sound"); byte(0) }
                    box("minf") {
                        box("smhd") { int(0, 0) }
                        box("dinf") { box("dref") { int(0, 1); box("url ") { int(1) } } }
                        box("stbl") { table(rate, channels, sizes, start) }
                    }
                }
            }
        }
    }

    private fun Box.table(rate: Int, channels: Int, sizes: IntArray, start: Long) {
        box("stsd") {
            int(0, 1)
            box("mp4a") {
                int(0); short(0, 1); int(0, 0)
                short(channels, 16, 0, 0); int(rate shl 16)
                box("esds") { int(0); describe(rate, channels, sizes) }
            }
        }
        box("stts") { int(0, 1, sizes.size, Adts.SAMPLES) }
        val chunks = (sizes.size + CHUNK - 1) / CHUNK
        val last = sizes.size - (chunks - 1) * CHUNK
        box("stsc") {
            if (chunks == 1 || last == CHUNK) int(0, 1, 1, minOf(CHUNK, sizes.size), 1)
            else int(0, 2, 1, CHUNK, 1, chunks, last, 1)
        }
        box("stsz") { int(0, 0, sizes.size); int(*sizes) }
        box("stco") {
            int(0, chunks)
            var at = start
            for (i in sizes.indices) {
                if (i % CHUNK == 0) int(at.toInt())
                at += sizes[i]
            }
        }
    }

    /** The descriptors of MPEG-4, one in the other, each with its length. */
    private fun Box.describe(rate: Int, channels: Int, sizes: IntArray) {
        val config = Adts.config(rate, channels)
        val average = (sizes.sumOf { it.toLong() } * 8 * rate / (sizes.size.toLong() * Adts.SAMPLES)).toInt()
        byte(3, 3 + 2 + 13 + 2 + config.size + 3); short(1); byte(0)
        byte(4, 13 + 2 + config.size, 0x40, 0x15, 0, 0x18, 0); int(maxOf(average, Quality.bits(channels)), average)
        byte(5, config.size); bytes(config)
        byte(6, 1, 2)
    }
}
