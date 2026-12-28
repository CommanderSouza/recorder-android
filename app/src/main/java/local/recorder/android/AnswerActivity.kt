package local.recorder.android

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import local.escale.theme.EscaleTheme

/** For an app that asks for a sound, as a messenger does: makes one recording, and hands it over when the user says so. */
class AnswerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            EscaleTheme {
                val shelf = rememberShelf()
                val state by Recorder.state.collectAsStateWithLifecycle()
                val playing by Player.state.collectAsStateWithLifecycle()
                var made by rememberSaveable { mutableStateOf<Uri?>(null) }
                var name by rememberSaveable { mutableStateOf("") }
                SayFinished(shelf) {
                    made = it.uri
                    name = it.name
                }
                AnswerScreen(name.takeIf { made != null }, state, playing.runs, shelf, ::finish, {
                    if (playing.uri == made) Player.toggle() else made?.let { Player.play(it, name) }
                }, {
                    Player.stop()
                    made?.let { shelf.trash(listOf(it)) }
                    made = null
                    shelf.record()
                }) {
                    Player.stop()
                    made?.let(::answer)
                }
            }
        }
    }

    private fun answer(uri: Uri) {
        setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(null, uri) })
        finish()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnswerScreen(made: String?, state: State, plays: Boolean, shelf: Shelf, onBack: () -> Unit, onPlay: () -> Unit, onAgain: () -> Unit, onUse: () -> Unit) = Scaffold(
    containerColor = ScreenColor,
    topBar = { CenterAlignedTopAppBar({ Text(stringResource(R.string.record)) }, colors = barColors(), navigationIcon = { SymButton(R.drawable.sym_close, stringResource(R.string.cancel), onClick = onBack) }) },
    bottomBar = { AnimatedVisibility(state.busy) { RecordingPanel(state) } },
    snackbarHost = { SnackbarHost(shelf.snack) },
) { padding ->
    Column(Modifier.padding(padding).fillMaxSize(), Arrangement.Center) {
        when {
            state.busy -> {}
            made == null -> Empty(R.drawable.sym_mic, stringResource(R.string.asked)) { Act(stringResource(R.string.record), R.drawable.sym_mic, main = true, onClick = shelf::record) }
            else -> {
                Section { row { Line(made, null, if (plays) R.drawable.sym_pause else R.drawable.sym_play_arrow, onClick = onPlay) } }
                Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp)) {
                    Act(stringResource(R.string.again), null, Modifier.weight(1f), onClick = onAgain)
                    Act(stringResource(R.string.use), R.drawable.sym_check, Modifier.weight(1f), main = true, onClick = onUse)
                }
            }
        }
    }
}
