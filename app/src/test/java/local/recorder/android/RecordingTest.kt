package local.recorder.android

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import local.recorder.core.Adts
import local.recorder.core.Quality
import local.recorder.core.Room
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What must not lose a recording: a call, a full disk, a microphone that goes away, and the app being ended. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RecordingTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var media: FakeMediaStore
    private lateinit var folder: File
    private var free = 10_000_000_000L
    private val opened = AtomicInteger()
    private val closed = AtomicInteger()

    /** Sound that comes fifty times faster than it would. */
    private open inner class Fake(override val channels: Int = 2) : Microphone {
        init {
            opened.incrementAndGet()
        }

        override val rate = 44100
        override val silenced = false
        override fun read(into: ByteArray): Int {
            Thread.sleep(1)
            for (i in into.indices) into[i] = (i % 7 * 9).toByte()
            return into.size
        }

        override fun close() {
            closed.incrementAndGet()
        }
    }

    private val ends = CopyOnWriteArrayList<Finished>()
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    @Before
    fun setUp() {
        media = FakeMediaStore.install()
        folder = File(context.filesDir, "takes")
        start()
        scope.launch { Recorder.finished.collect { ends += it } }
    }

    @After
    fun tearDown() = scope.cancel()

    /** What a new process does. */
    private fun start(microphone: (Int?) -> Microphone = { Fake(it ?: 2) }) = Recorder.reset(context, Takes(context, folder) { free }, microphone)

    private fun quality(quality: Quality) = Settings.change(context) { it.copy(quality = quality) }
    private fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Waited too long: $what, ${Recorder.state.value}, $ends" }
            Thread.sleep(5)
        }
    }

    private fun sound(ms: Long) = until("$ms ms of sound") { Recorder.progress.value.elapsed >= ms }
    private fun over() = until("the end") { !Recorder.state.value.busy }.let { ends.last() }

    private fun wave(row: FakeMediaStore.Row): Int {
        val file = ByteBuffer.wrap(row.file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(file.array(), 0, 4))
        assertEquals(file.capacity() - 8, file.getInt(4))
        assertEquals(file.capacity() - 44, file.getInt(40))
        return file.getInt(40)
    }

    @Test
    fun aLosslessRecording() {
        quality(Quality.Lossless)
        assertTrue(Recorder.begin())
        assertFalse(Recorder.begin(), "one at a time")
        sound(1000)
        assertTrue(media.visible.isEmpty(), "other apps do not see it yet")
        Recorder.stop()
        val end = over()
        assertEquals(End.Asked, end.end)
        val row = media.visible.single()
        assertTrue(row.name.startsWith("Recording 20") && row.name.endsWith(".wav"), row.name)
        assertEquals(end.length, wave(row) * 1000L / 176400)
        assertTrue(folder.list().orEmpty().isEmpty())
        assertEquals(1, closed.get())
    }

    @Test
    fun aCompressedRecording() {
        quality(Quality.Compressed)
        Recorder.begin()
        sound(1000)
        Recorder.stop()
        assertNotNull(over().uri)
        assertTrue(media.visible.single().name.endsWith(".m4a"))
        assertTrue(folder.list().orEmpty().isEmpty())
    }

    @Test
    fun pausingGivesTheMicrophoneBack() {
        quality(Quality.Lossless)
        Recorder.begin()
        sound(500)
        Recorder.pause()
        until("the microphone") { closed.get() == 1 }
        val at = Recorder.progress.value.elapsed
        Thread.sleep(50)
        assertEquals(at, Recorder.progress.value.elapsed)
        Recorder.resume()
        sound(at + 500)
        Recorder.stop()
        assertEquals(over().length, wave(media.visible.single()) * 1000L / 176400)
        assertEquals(2, opened.get())
    }

    @Test
    fun aRecordingGoesOnAfterACall() {
        Recorder.begin()
        sound(300)
        Recorder.call(true)
        assertEquals(Phase.Paused, Recorder.state.value.phase)
        until("the microphone") { closed.get() == 1 }
        val at = Recorder.progress.value.elapsed
        Recorder.call(false)
        assertEquals(Phase.Recording, Recorder.state.value.phase)
        sound(at + 300)
        Recorder.stop()
        assertNotNull(over().uri)
    }

    @Test
    fun aRecordingPausedByHandStaysSoAfterACall() {
        Recorder.begin()
        sound(300)
        Recorder.pause()
        Recorder.call(true)
        Recorder.call(false)
        assertEquals(Phase.Paused, Recorder.state.value.phase)
        Recorder.call(true)
        Recorder.resume()
        assertEquals(Phase.Paused, Recorder.state.value.phase, "not during the call")
        Recorder.call(false)
        assertEquals(Phase.Recording, Recorder.state.value.phase)
        Recorder.stop()
        over()
    }

    @Test
    fun itCanBeStoppedDuringACall() {
        Recorder.begin()
        sound(300)
        Recorder.call(true)
        Recorder.stop()
        assertNotNull(over().uri)
    }

    @Test
    fun theDiskFillsUp() {
        for (quality in Quality.entries) {
            quality(quality)
            free = 10_000_000_000L
            Recorder.begin()
            sound(500)
            free = Room.MARGIN + 1000
            val end = over()
            assertEquals(End.Full, end.end)
            // The M4A needs its room once more: it has the margin for that
            assertNotNull(end.uri, "$quality")
        }
        assertEquals(2, media.visible.size)
    }

    @Test
    fun thereIsNoRoomToBegin() {
        free = Room.MARGIN
        Recorder.begin()
        val end = over()
        assertEquals(End.Full to Outcome.Empty, end.end to end.outcome)
        assertTrue(folder.list().orEmpty().isEmpty() && media.rows.isEmpty())
    }

    @Test
    fun withoutRoomForTheM4aItWaits() {
        quality(Quality.Compressed)
        Recorder.begin()
        sound(500)
        free = 1000
        Recorder.stop()
        assertEquals(Outcome.Kept(true), over().outcome)
        assertTrue(media.rows.isEmpty())
        assertEquals(1, Recorder.kept.value.size)
        free = 10_000_000_000L
        Recorder.saveKept()
        until("it is saved") { media.visible.size == 1 }
        until("nothing waits") { Recorder.kept.value.isEmpty() }
        assertTrue(folder.list().orEmpty().isEmpty())
    }

    @Test
    fun theMediaStoreRefuses() {
        quality(Quality.Compressed)
        media.refuses = true
        Recorder.begin()
        sound(500)
        Recorder.stop()
        assertEquals(Outcome.Kept(false), over().outcome)
        media.refuses = false
        Recorder.saveKept()
        until("it is saved") { media.visible.size == 1 }
    }

    /** /dev/full takes nothing, with the error of a full disk. */
    @Test
    fun aWriteFailsOnAFullDisk() {
        val ended = CopyOnWriteArrayList<End>()
        Capture({ Fake() }, { _, _ -> WaveSink(FileOutputStream("/dev/full")) }, { 1000 }, object : Capture.Listener {
            override fun onSound(millis: Long, loudness: Float) {}
            override fun onLeft(seconds: Long) {}
            override fun onSilenced(silenced: Boolean) {}
            override fun onEnd(end: End) {
                ended += end
            }
        }).start()
        until("the end") { ended.isNotEmpty() }
        assertEquals(listOf(End.Full), ended.toList())
    }

    @Test
    fun theMicrophoneComesBack() {
        quality(Quality.Lossless)
        var reads = 0
        // The audio service of the phone starts again after a while
        start { channels -> object : Fake(channels ?: 1) {
            override fun read(into: ByteArray) = if (++reads == 10) -6 else super.read(into)
        } }
        Recorder.begin()
        sound(1500)
        Recorder.stop()
        val end = over()
        assertEquals(End.Asked, end.end)
        assertEquals(2, opened.get())
        assertEquals(end.length, wave(media.visible.single()) * 1000L / 88200)
    }

    @Test
    fun noMicrophone() {
        start { throw IOException("taken") }
        Recorder.begin()
        until("the end") { !Recorder.state.value.busy }
        assertEquals(End.Microphone to Outcome.Empty, ends.last().let { it.end to it.outcome })
        assertTrue(folder.list().orEmpty().isEmpty())
    }

    @Test
    fun discarding() {
        for (quality in Quality.entries) {
            quality(quality)
            Recorder.begin()
            sound(300)
            Recorder.discard()
            until("the end") { !Recorder.state.value.busy }
        }
        assertTrue(media.rows.isEmpty() && folder.list().orEmpty().isEmpty())
        assertTrue(ends.isEmpty())
    }

    /** Leaves on the disk what is there when the process is killed in the middle of a recording. */
    private fun killed(quality: Quality): Takes {
        val takes = Takes(context, folder) { free }
        val (take, sink) = takes.begin("Talk", quality, 44100, 2)
        if (quality == Quality.Lossless) sink.write(ByteArray(176400) { 1 }, 176400)
        else {
            // Three frames, the last one torn
            val frame = Adts.header(300, 44100, 2) + ByteArray(300) { 5 }
            take.sound.writeBytes(frame + frame + frame.copyOf(100))
        }
        return Takes(context, folder) { free }
    }

    @Test
    fun aKilledWaveIsSavedLater() {
        val takes = killed(Quality.Lossless)
        media.rows.values.single().file.appendBytes(ByteArray(3)) // Half a sample
        assertIs<Outcome.Saved>(takes.save(takes.all().single()))
        val row = media.visible.single()
        assertEquals("Talk.wav", row.name)
        assertEquals(176400, ByteBuffer.wrap(row.file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).getInt(40))
        assertTrue(takes.all().isEmpty())
    }

    @Test
    fun aKilledCompressedOneIsSavedLater() {
        val takes = killed(Quality.Compressed)
        assertIs<Outcome.Saved>(takes.save(takes.all().single()))
        assertEquals("Talk.m4a", media.visible.single().name)
        assertTrue(media.visible.single().file.length() >= 600)
    }

    @Test
    fun aKilledOneThatWasDeletedMeanwhileIsForgotten() {
        val takes = killed(Quality.Lossless)
        media.rows.clear()
        assertEquals(Outcome.Empty, takes.save(takes.all().single()))
        assertTrue(takes.all().isEmpty())
    }

    @Test
    fun soundWithoutItsDetailsIsNotThrownAway() {
        val takes = killed(Quality.Compressed)
        val home = folder.listFiles()!!.single()
        File(home, "take.json").delete()
        assertTrue(takes.all().isEmpty())
        assertTrue(File(home, "sound.aac").length() > 0)
    }

    @Test
    fun thePlaceBecomesTheName() {
        quality(Quality.Lossless)
        Recorder.begin()
        sound(300)
        Recorder.nameAfter("Praça/Matriz")
        Recorder.stop()
        over()
        assertTrue(media.visible.single().name.startsWith("Praça Matriz 20"), media.visible.single().name)
    }

    @Test
    fun trashAndBack() {
        val uri: Uri = killed(Quality.Lossless).let { (it.save(it.all().single()) as Outcome.Saved).uri }
        assertEquals("Talk", Library.list(context).single().name)
        assertTrue(Library.trash(context, listOf(uri)).isEmpty())
        assertTrue(Library.list(context).isEmpty())
        assertEquals(1, Library.list(context, trash = true).size)
        Library.trash(context, listOf(uri), false)
        val recording = Library.list(context).single()
        assertEquals(Library.Renamed.Done, Library.rename(context, recording, "New"))
        assertEquals("New.wav", media.visible.single().name)
        media.foreign += recording.id
        assertEquals(Library.Renamed.Ask, Library.rename(context, recording, "Other"))
        assertEquals(listOf(uri), Library.trash(context, listOf(uri)))
    }

    @Test
    fun saysHowMuchRoomIsLeft() {
        quality(Quality.Lossless)
        free = Room.MARGIN + 176_400L * 605
        Recorder.begin()
        until("it says so") { Recorder.state.value.left != null }
        assertEquals(600, Recorder.state.value.left)
        Recorder.stop()
        runBlocking { withTimeout(5000) { Recorder.state.first { !it.busy } } }
    }
}
