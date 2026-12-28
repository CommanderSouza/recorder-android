package local.recorder.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import local.escale.theme.EscaleTheme

class MainActivity : ComponentActivity() {
    /** A recording that was asked for from outside, and whether to play it. */
    data class Wanted(val id: Long, val play: Boolean)

    private val wanted = mutableStateOf<Wanted?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) read(intent)
        setContent { EscaleTheme { Root(wanted) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    /** Only the number counts, whoever asks: it is looked for among the recordings. */
    private fun read(intent: Intent) {
        if (intent.action != OPEN && intent.action != PLAY) return
        val id = intent.data?.lastPathSegment?.toLongOrNull() ?: intent.getLongExtra("id", -1)
        if (id >= 0) wanted.value = Wanted(id, intent.action == PLAY)
    }

    companion object {
        /** Shows a recording: its number as `id`, or its address. */
        const val OPEN = "local.recorder.action.OPEN"

        /** Plays it as well. */
        const val PLAY = "local.recorder.action.PLAY"

        fun intent(context: Context, action: String, uri: Uri?): Intent =
            Intent(action, uri, context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

private enum class Sub { Settings, Deleted }

@Composable
private fun Root(wanted: MutableState<MainActivity.Wanted?>) {
    val context = LocalContext.current
    val shelf = rememberShelf()
    // Asks again when it comes back, as a permission may be there now
    var visit by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        visit++
        onPauseOrDispose {}
    }
    val recordings by remember(visit) { Library.follow(context) }.collectAsStateWithLifecycle(null)
    var shown by remember { mutableStateOf<List<Recording>?>(null) }
    recordings?.let { shown = it }
    var sub by rememberSaveable { mutableStateOf<Sub?>(null) }

    SayFinished(shelf)
    LaunchedEffect(wanted.value) { if (wanted.value != null) sub = null }

    Surface(Modifier.fillMaxSize(), color = ScreenColor) {
        val state by Recorder.state.collectAsStateWithLifecycle()
        val playing by Player.state.collectAsStateWithLifecycle()
        val kept by Recorder.kept.collectAsStateWithLifecycle()
        MainScreen(shown, state, playing, kept, shelf, wanted.value, { wanted.value = null }, { sub = Sub.Deleted }, { sub = Sub.Settings })
        if (sub != null) Box(Modifier.fillMaxSize()) {
            BackHandler { sub = null }
            when (sub) {
                Sub.Settings -> SettingsScreen(shelf) { sub = null }
                Sub.Deleted -> DeletedScreen(shelf) { sub = null }
                null -> {}
            }
        }
    }
}

/** While this is on the screen, it says what became of a recording, and no notification does. */
@Composable
fun SayFinished(shelf: Shelf, onSaved: (Finished) -> Unit = {}) {
    val context = LocalContext.current
    LifecycleStartEffect(Unit) {
        val app = context.applicationContext as? App
        app?.let { it.seen++ }
        onStopOrDispose { app?.let { it.seen-- } }
    }
    LaunchedEffect(Unit) {
        Recorder.finished.collect { what ->
            if ((context.applicationContext as? App)?.seen == 0) return@collect
            Notices.message(context, what)?.let { shelf.say(it) }
            if (what.uri != null) onSaved(what)
        }
    }
}
