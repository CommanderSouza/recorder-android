package local.recorder.android

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the screens do with recordings, with a word about it afterwards. */
class Shelf(private val context: Context, private val scope: CoroutineScope, val snack: SnackbarHostState, private val ask: (PendingIntent, () -> Unit) -> Unit) {
    fun say(text: String, action: String? = null, onAction: () -> Unit = {}) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar(text, action, duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long) == SnackbarResult.ActionPerformed) onAction()
        }
    }

    private fun work(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    /** To the trash, where they stay for a month. */
    fun trash(uris: List<Uri>) = work {
        if (Player.state.value.uri in uris) Player.stop()
        uris.forEach { Notices.forget(context, it) }
        val others = withContext(Dispatchers.IO) { Library.trash(context, uris) }
        if (others.size < uris.size) {
            val done = uris - others.toSet()
            say(context.resources.getQuantityString(R.plurals.deleted, done.size, done.size), context.getString(R.string.undo)) { restore(done) }
        }
        if (others.isNotEmpty()) ask(Library.askToTrash(context, others, true)) {}
    }

    fun restore(uris: List<Uri>) = work {
        val others = withContext(Dispatchers.IO) { Library.trash(context, uris, false) }
        if (others.isNotEmpty()) ask(Library.askToTrash(context, others, false)) {}
    }

    /** For good. */
    fun erase(uris: List<Uri>) = work {
        val others = withContext(Dispatchers.IO) { Library.delete(context, uris) }
        if (others.isNotEmpty()) ask(Library.askToDelete(context, others)) {}
    }

    fun rename(recording: Recording, name: String): Unit = work {
        when (withContext(Dispatchers.IO) { Library.rename(context, recording, name) }) {
            Library.Renamed.Done -> {}
            Library.Renamed.Taken -> say(context.getString(R.string.not_renamed))
            Library.Renamed.Ask -> ask(Library.askToWrite(context, listOf(recording.uri))) { rename(recording, name) }
        }
    }

    fun share(all: List<Recording>) = open(Library.share(all.map { it.uri }, all.map { it.mime }.distinct().singleOrNull() ?: "audio/*"))
    fun openWith(recording: Recording) = open(Library.openWith(recording))

    fun open(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            say(context.getString(R.string.no_app))
        }
    }

    fun record() = context.startActivity(StartActivity.intent(context))
}

@Composable
fun rememberShelf(): Shelf {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var after by remember { mutableStateOf({}) }
    val launcher = rememberLauncherForActivityResult(StartIntentSenderForResult()) { if (it.resultCode == android.app.Activity.RESULT_OK) after() }
    val current by rememberUpdatedState(launcher)
    return remember {
        Shelf(context, scope, SnackbarHostState()) { question, then ->
            after = then
            current.launch(IntentSenderRequest.Builder(question.intentSender).build())
        }
    }
}
