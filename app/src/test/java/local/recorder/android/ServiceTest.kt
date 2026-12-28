package local.recorder.android

import android.Manifest.permission
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import local.recorder.core.Quality
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app around a recording: the page that begins it, the service, its notification, calls and what Escale is told. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServiceTest {
    private val context: App get() = ApplicationProvider.getApplicationContext()
    private lateinit var media: FakeMediaStore
    private val audio get() = context.getSystemService(AudioManager::class.java)
    private val notices get() = shadowOf(context.getSystemService(NotificationManager::class.java))

    @Before
    fun setUp() {
        media = FakeMediaStore.install()
        Player.init(context)
        Settings.change(context) { it.copy(quality = Quality.Lossless) }
        Recorder.reset(context, Takes(context, File(context.filesDir, "takes")) { 10_000_000_000L }) { channels ->
            object : Microphone {
                override val rate = 44100
                override val channels = channels ?: 2
                override val silenced = false
                override fun read(into: ByteArray) = into.size.also { Thread.sleep(1) }
                override fun close() {}
            }
        }
        shadowOf(context).grantPermissions(permission.RECORD_AUDIO)
    }

    @After
    fun tearDown() {
        Recorder.stop()
        until("the end") { !Recorder.state.value.busy }
        audio.mode = AudioManager.MODE_NORMAL
    }

    private fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Waited too long: $what, ${Recorder.state.value}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun service(action: String) = Robolectric.buildService(RecorderService::class.java, Intent(action)).create().startCommand(0, 1)

    @Test
    fun aCallPausesTheRecording() {
        val service = service(RecorderService.START)
        until("the sound") { Recorder.progress.value.elapsed > 300 }
        assertEquals(listOf("Pause", "Stop"), notices.getNotification(Notices.RECORDING).actions.map { it.title.toString() })
        audio.mode = AudioManager.MODE_IN_CALL
        until("the pause") { Recorder.state.value.phase == Phase.Paused }
        assertEquals("Paused for a call", shadowOf(notices.getNotification(Notices.RECORDING)).contentTitle.toString())
        audio.mode = AudioManager.MODE_NORMAL
        until("the sound again") { Recorder.state.value.phase == Phase.Recording }
        // A call by an app counts as well
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        until("the pause") { Recorder.state.value.phase == Phase.Paused }
        Recorder.stop()
        until("the file") { media.visible.size == 1 }
        until("the end of the service") { shadowOf(service.get()).isStoppedBySelf }
        // Nobody looks, so a notification tells what became of it
        until("the notification") { notices.allNotifications.any { shadowOf(it).contentText?.toString() == "Recording saved" } }
    }

    @Test
    fun androidEndsTheService() {
        val service = service(RecorderService.START)
        until("the sound") { Recorder.progress.value.elapsed > 300 }
        service.destroy()
        until("the file") { media.visible.size == 1 }
    }

    @Test
    fun startedAgainWithoutAnything() {
        val service = Robolectric.buildService(RecorderService::class.java, null).create().startCommand(0, 1)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun anOlderRunIsSavedWhenTheAppStarts() {
        val folder = File(context.filesDir, "takes")
        val (_, sink) = Takes(context, folder) { 10_000_000_000L }.begin("Lost", Quality.Lossless, 44100, 2)
        sink.write(ByteArray(8000), 8000)
        val takes = Takes(context, folder) { 10_000_000_000L }
        for (take in takes.all()) takes.save(take)
        assertEquals("Lost.wav", media.visible.single().name)
    }

    @Test
    fun thePageBeginsARecordingAndGoes() {
        val page = Robolectric.buildActivity(StartActivity::class.java).setup()
        until("the service") { shadowOf(context).peekNextStartedService() != null }
        assertEquals(RecorderService.START, shadowOf(context).nextStartedService.action)
        Recorder.begin()
        until("the end of the page") { page.get().isFinishing }
    }

    @Test
    fun thePageAsksForTheMicrophone() {
        shadowOf(context).denyPermissions(permission.RECORD_AUDIO)
        val page = Robolectric.buildActivity(StartActivity::class.java).setup()
        assertEquals(permission.RECORD_AUDIO, shadowOf(page.get()).lastRequestedPermission.requestedPermissions[0])
        assertNull(shadowOf(context).peekNextStartedService())
    }

    @Test
    fun thePageRefusesDuringACall() {
        audio.mode = AudioManager.MODE_IN_CALL
        val page = Robolectric.buildActivity(StartActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(shadowOf(context).peekNextStartedService())
        assertTrue(!page.get().isFinishing)
    }

    /** Without the check of who asks, which is Escale's own file. */
    private fun ask(method: String, extras: Bundle? = null): Bundle? {
        val provider = ShareWithEscale()
        return ShareWithEscale::class.java.getDeclaredMethod("answer", Context::class.java, String::class.java, String::class.java, Bundle::class.java)
            .apply { isAccessible = true }.invoke(provider, context, method, null, extras) as Bundle?
    }

    @Test
    fun whatEscaleHears() {
        val before = ask("recent")!!
        assertTrue(before.getBoolean("ready"))
        assertEquals(0, before.getInt("phase"))
        assertNotNull(ask("record")!!.getParcelable("ask", PendingIntent::class.java))
        Recorder.begin()
        until("the sound") { Recorder.progress.value.elapsed > 300 }
        assertEquals(Phase.Recording.ordinal, ask("recent")!!.getInt("phase"))
        assertTrue(ask("pause")!!.getBoolean("done"))
        assertEquals(Phase.Paused.ordinal, ask("recent")!!.getInt("phase"))
        ask("resume")
        ask("stop")
        until("the file") { media.visible.size == 1 }
        val after = ask("recent", Bundle().apply { putInt("limit", 4) })!!
        assertEquals(1, after.getLongArray("ids")!!.size)
        assertTrue(after.getStringArray("names")!!.single().startsWith("Recording 20"))
        assertNull(ask("anything"))
    }
}
