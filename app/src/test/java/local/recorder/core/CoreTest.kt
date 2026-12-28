package local.recorder.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreTest {
    @Test
    fun aWaveSaysHowLongItIs() {
        val header = ByteBuffer.wrap(Wave.header(44100, 2, 1000)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1036, header.getInt(4))
        assertEquals(176400, header.getInt(28))
        assertEquals(1000, header.getInt(40))
    }

    @Test
    fun aWaveOfFourGigabytesStillFits() {
        val header = ByteBuffer.wrap(Wave.header(44100, 2, Long.MAX_VALUE)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xFFFF_FFFFL - 8, header.getInt(4).toLong() and 0xFFFF_FFFFL)
        assertEquals(Wave.LONGEST, header.getInt(40).toLong() and 0xFFFF_FFFFL)
    }

    private fun frames(vararg sizes: Int) = ByteArrayOutputStream().apply {
        for ((i, size) in sizes.withIndex()) {
            write(Adts.header(size, 44100, 2))
            write(ByteArray(size) { i.toByte() })
        }
    }.toByteArray()

    @Test
    fun framesComeBackAsTheyWere() {
        val back = Adts.frames(ByteArrayInputStream(frames(1, 300, 8000))).toList()
        assertEquals(listOf(1, 300, 8000), back.map { it.size })
        assertTrue(back[2].all { it == 2.toByte() })
    }

    /** `tone.aac` was made by ffmpeg. */
    @Test
    fun framesAreWrittenAsOthersWriteThem() {
        val file = javaClass.getResourceAsStream("/tone.aac")!!.readBytes()
        val again = ByteArrayOutputStream()
        for (frame in Adts.frames(ByteArrayInputStream(file))) {
            again.write(Adts.header(frame.size, 44100, 2))
            again.write(frame)
        }
        assertContentEquals(file, again.toByteArray())
    }

    /** ffmpeg reads `build/tone1.m4a` as the same sound as `tone.aac`; here the numbers in it are checked. */
    @Test
    fun anM4aOfTheSameFrames() {
        val frames = Adts.frames(javaClass.getResourceAsStream("/tone.aac")!!).toList()
        for (times in listOf(1, 10)) {
            val all = List(times) { frames }.flatten()
            val out = ByteArrayOutputStream()
            M4a.write(out, 44100, 2, all.map { it.size }.toIntArray(), 1_798_416_000_000, all.asSequence())
            val file = out.toByteArray()
            File("build/tone$times.m4a").writeBytes(file)
            val sound = file.size - all.sumOf { it.size }
            assertEquals("mdat", String(file, sound - 4, 4))
            assertContentEquals(all.last(), file.copyOfRange(file.size - all.last().size, file.size))
            // The first chunk begins where the sound does
            val table = String(file, Charsets.ISO_8859_1).indexOf("stco")
            assertEquals(sound, ByteBuffer.wrap(file).getInt(table + 12))
        }
    }

    @Test
    fun aFrameThatWasCutShortIsLeftOut() {
        val whole = frames(200, 300)
        for (cut in listOf(1, 299, 303)) assertEquals(1, Adts.frames(ByteArrayInputStream(whole.copyOf(whole.size - cut))).count(), "cut by $cut")
    }

    @Test
    fun zerosAfterAPowerCutEndTheFrames() = assertEquals(2, Adts.frames(ByteArrayInputStream(frames(200, 300) + ByteArray(4096))).count())

    /** The two bytes that every M4A with AAC-LC at 44.1 kHz in stereo has. */
    @Test
    fun configOfStereo() = assertContentEquals(byteArrayOf(0x12, 0x10), Adts.config(44100, 2))

    @Test
    fun thereIsRoomForTheM4aToo() {
        val free = Room.MARGIN + 1_000_000
        assertEquals(50, Room.left(Quality.Compressed, free, 0, 10_000))
        assertEquals(0, Room.left(Quality.Compressed, free, 1_000_000, 10_000))
        assertEquals(100, Room.left(Quality.Lossless, free, 1_000_000, 10_000))
        assertEquals(0, Room.left(Quality.Lossless, 1000, 0, 10_000))
        assertEquals(0, Room.left(Quality.Lossless, Long.MAX_VALUE, Wave.LONGEST, 10_000))
    }

    @Test
    fun names() {
        assertEquals("Recording 2026-12-27 14.05.33", Names.of("Recording", LocalDateTime.of(2026, 12, 27, 14, 5, 33)))
        assertEquals("a b c", Names.clean(" a/b:\nc "))
        assertEquals("hidden", Names.clean(".hidden"))
        assertNull(Names.clean(" / "))
        assertEquals("a".repeat(119), Names.clean("a".repeat(119) + "🎤🎤"))
    }

    @Test
    fun loudness() {
        assertEquals(0f, Loudness.of(ByteArray(100), 100))
        assertEquals(1f, Loudness.of(byteArrayOf(0, 0, 0, -128), 4), 0.001f)
        assertTrue(Loudness.of(byteArrayOf(0, 8), 2) in 0.4f..0.7f)
    }

    @Test
    fun periods() {
        val today = LocalDate.of(2026, 1, 1)
        fun of(day: LocalDate) = Period.of(day.atTime(23, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), today, ZoneId.of("UTC"))
        assertEquals(Period.Today, of(today))
        assertEquals(Period.Today, of(today.plusDays(3)))
        assertEquals(Period.Yesterday, of(today.minusDays(1)))
        assertEquals(Period.Month(YearMonth.of(2025, 12)), of(today.minusDays(2)))
    }
}
