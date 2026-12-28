package local.recorder.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import local.escale.theme.EscaleTheme

/** What is being recorded: how loud, how long, and the buttons for it. */
@Composable
fun RecordingPanel(state: State) {
    val progress by Recorder.progress.collectAsStateWithLifecycle()
    RecordingPanel(state, progress, Recorder::pause, Recorder::resume, Recorder::stop, Recorder::discard)
}

@Composable
fun RecordingPanel(state: State, progress: Progress, onPause: () -> Unit, onResume: () -> Unit, onStop: () -> Unit, onDiscard: () -> Unit) {
    var discarding by remember { mutableStateOf(false) }
    val square = CornerSize(0.dp)
    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.extraLarge.copy(bottomStart = square, bottomEnd = square), MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val runs = state.phase == Phase.Recording
            Text(stringResource(Notices.status(state)), style = MaterialTheme.typography.titleSmall, color = if (runs) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(clock(progress.elapsed), Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"))
            Waves(progress.levels, if (runs) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, Modifier.fillMaxWidth().height(64.dp))
            val left = state.left
            val note = when {
                state.silenced -> stringResource(R.string.silenced)
                left != null -> (left / 60).toInt().let { pluralStringResource(R.plurals.room_left, it, it) }
                else -> null
            }
            // The place is kept, so that nothing moves under a finger
            Text(note.orEmpty(), Modifier.padding(top = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, minLines = 1)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                val active = state.phase != Phase.Saving
                Act(stringResource(R.string.discard), null, Modifier.weight(1f), enabled = active) { discarding = true }
                if (state.wanted) Act(stringResource(R.string.pause), R.drawable.sym_pause, Modifier.weight(1f), enabled = active, onClick = onPause)
                else Act(stringResource(R.string.resume), R.drawable.sym_mic, Modifier.weight(1f), enabled = active, onClick = onResume)
                Act(stringResource(R.string.save), R.drawable.sym_stop, Modifier.weight(1f), main = true, enabled = active, onClick = onStop)
            }
        }
    }
    if (discarding && state.phase != Phase.Saving) Confirm(stringResource(R.string.discard_title), stringResource(R.string.discard_text), stringResource(R.string.discard), { discarding = false }, onDiscard)
}

/** The loudness of the last moments, the newest at the end. */
@Composable
private fun Waves(levels: FloatArray, color: Color, modifier: Modifier) = Canvas(modifier) {
    val step = 5.dp.toPx()
    val width = 3.dp.toPx()
    val corner = CornerRadius(EscaleTheme.scaled(1.5.dp).toPx())
    var x = size.width - width
    for (i in levels.indices.reversed()) {
        if (x < 0) break
        val height = maxOf(width, levels[i] * size.height)
        drawRoundRect(color, Offset(x, (size.height - height) / 2), Size(width, height), corner)
        x -= step
    }
}
