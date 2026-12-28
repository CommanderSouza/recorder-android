package local.recorder.android

import android.Manifest.permission
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Icon
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import local.escale.theme.EscaleTheme

/**
 * Begins a recording, and is gone again. Android gives the microphone only to an app that is on the screen, so the tile, the
 * shortcut, Escale and the app itself all come by this page, which nobody sees unless something is in the way.
 */
class StartActivity : ComponentActivity() {
    private enum class Trouble { Permission, Call }

    private var trouble by mutableStateOf<Trouble?>(null)
    private val ask = registerForActivityResult(RequestMultiplePermissions()) { if (has(permission.RECORD_AUDIO)) begin() else trouble = Trouble.Permission }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setContent { trouble?.let { EscaleTheme { Explain(it) } } }
        if (savedInstanceState != null) return // The question for the permission is still there
        if (has(permission.RECORD_AUDIO)) begin() else ask.launch(arrayOf(permission.RECORD_AUDIO, permission.POST_NOTIFICATIONS))
    }

    private fun begin() {
        if (RecorderService.inCall(this)) {
            trouble = Trouble.Call
            return
        }
        lifecycleScope.launch {
            withResumed { RecorderService.start(this@StartActivity) }
            // Stays until the service has the microphone
            withTimeoutOrNull(3000) { Recorder.state.first { it.busy } }
            finish()
        }
    }

    @Composable
    private fun Explain(trouble: Trouble) = AlertDialog(
        ::finish,
        icon = { Icon(painterResource(if (trouble == Trouble.Call) R.drawable.sym_call else R.drawable.sym_mic_off), null) },
        title = { Text(stringResource(if (trouble == Trouble.Call) R.string.in_call else R.string.needs_microphone)) },
        text = { Text(stringResource(if (trouble == Trouble.Call) R.string.in_call_text else R.string.needs_microphone_text)) },
        confirmButton = {
            if (trouble == Trouble.Call) TextButton(::finish) { Text(stringResource(R.string.ok)) }
            else TextButton({
                startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                finish()
            }) { Text(stringResource(R.string.open_settings)) }
        },
        dismissButton = { if (trouble == Trouble.Permission) TextButton(::finish) { Text(stringResource(R.string.cancel)) } },
    )

    companion object {
        fun intent(context: Context): Intent = Intent(context, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        fun pending(context: Context): PendingIntent = PendingIntent.getActivity(context, 0, intent(context), PendingIntent.FLAG_IMMUTABLE)
    }
}
