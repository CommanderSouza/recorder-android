package local.recorder.android

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import local.escale.theme.EscaleTheme
import local.recorder.core.Quality
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.sin

/**
 * The screens with made-up recordings, drawn on the JVM in light and dark and with Escale's square and round corners.
 * `gradle :app:recordRoborazziDebug` redraws src/test/screenshots.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w400dp-h800dp-xhdpi", application = Application::class)
class ScreensTest(private val dark: Boolean, private val corner: Int) {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val name = (if (dark) "dark" else "light") + "_r$corner"

    @Before
    fun setUp() {
        if (dark) RuntimeEnvironment.setQualifiers("+night")
        SampleTheme.use(context, corner)
        FakeMediaStore.install()
        Player.init(context)
        Recorder.reset(context, Takes(context)) { error("No microphone here") }
    }

    private fun shoot(file: String, content: @Composable (Shelf) -> Unit) = captureRoboImage("src/test/screenshots/${file}_$name.png") {
        EscaleTheme { Surface(Modifier.fillMaxSize(), color = ScreenColor) { content(rememberShelf()) } }
    }

    private fun at(day: LocalDate, hour: Int, minute: Int) = day.atTime(LocalTime.of(hour, minute)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun recording(id: Long, name: String, seconds: Long, at: Long, wave: Boolean = false, expires: Long = 0) = Recording(
        Uri.parse("content://media/external/audio/media/$id"), name, if (wave) "wav" else "m4a", "audio/mp4", seconds * 1000, seconds * if (wave) 176_400 else 20_000, at, expires,
    )

    private val today = LocalDate.now()
    private val old = LocalDate.of(2025, 3, 14)
    private val all = listOf(
        recording(9, "Standup", 754, at(today, 0, 5)),
        recording(8, "Recording 2026-12-27 14.05.33", 63, at(today, 0, 1)),
        recording(7, "Interview with the neighbour about the old station, second part", 4210, at(today.minusDays(1), 17, 40), wave = true),
        recording(6, "Guitar idea", 41, at(today.minusDays(1), 9, 12)),
        recording(5, "Santa Rita do Sapucaí 2025-03-14 10.20.00", 1203, at(old, 10, 20)),
    )
    private val sound = Progress(754_000, FloatArray(160) { abs(sin(it / 7f) * sin(it / 31f)) * 0.9f + 0.05f })
    private val playing = Playing(all[2].uri, all[2].name, false, 1_260_000, 4_210_000, 1.5f)

    @Test
    fun recordings() = shoot("recordings") { MainScreen(all, State(), playing, emptyList(), it) }

    @Test
    fun noRecordings() = shoot("recordings_none") { MainScreen(emptyList(), State(), Playing(), emptyList(), it) }

    @Test
    fun chosen() = shoot("recordings_chosen") { MainScreen(all, State(), Playing(), emptyList(), it, choose = setOf(8, 6)) }

    @Test
    fun waiting() = shoot("recordings_waiting") { MainScreen(all, State(), Playing(), listOf(Take(File("x"), "x", Quality.Compressed, 44100, 2, 0, null)), it) }

    private fun panel(file: String, state: State, progress: Progress = sound) = shoot(file) {
        Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { RecordingPanel(state, progress, {}, {}, {}, {}) }
    }

    @Test
    fun recording() = panel("recording", State(Phase.Recording, left = 720))

    @Test
    fun pausedForACall() = panel("recording_call", State(Phase.Paused, call = true), Progress(7_321_000, sound.levels))

    @Test
    fun paused() = panel("recording_paused", State(Phase.Paused, wanted = false))

    @Test
    fun settings() = shoot("settings") { SettingsScreen(it) {} }

    @Test
    fun deleted() = shoot("deleted") { shelf ->
        DeletedScreen(all.takeLast(2).map { it.copy(expires = System.currentTimeMillis() + 20 * 86_400_000L) }, shelf) {}
    }

    @Test
    fun asked() = shoot("asked") { AnswerScreen("Recording 2026-12-27 14.05.33", State(), false, it, {}, {}, {}, {}) }

    @Test
    @Config(qualifiers = "pt-rBR-w400dp-h800dp-xhdpi")
    fun portuguese() {
        if (dark || corner != 0) return
        shoot("settings_pt") { SettingsScreen(it) {} }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0} corner={1}")
        fun cases() = listOf(arrayOf<Any>(false, 0), arrayOf<Any>(false, 24), arrayOf<Any>(true, 0), arrayOf<Any>(true, 24))
    }
}
