package local.recorder.android

import android.Manifest.permission
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import local.recorder.core.Quality

@Composable
fun SettingsScreen(shelf: Shelf, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings by Settings.follow(context).collectAsStateWithLifecycle()
    var others by remember { mutableStateOf(context.has(permission.READ_MEDIA_AUDIO)) }
    var notifies by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        others = context.has(permission.READ_MEDIA_AUDIO)
        notifies = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    val details = Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    val denied = stringResource(R.string.not_allowed)
    val toSettings = stringResource(R.string.open_settings)
    val askPlace = rememberLauncherForActivityResult(RequestPermission()) { if (it) Settings.change(context) { s -> s.copy(place = true) } else shelf.say(denied, toSettings) { shelf.open(details) } }
    val askOthers = rememberLauncherForActivityResult(RequestPermission()) { if (it) others = true else shelf.say(denied, toSettings) { shelf.open(details) } }

    Page(stringResource(R.string.settings), onBack, shelf.snack) {
        Section(stringResource(R.string.quality)) {
            for (quality in Quality.entries) row {
                val choose = { Settings.change(context) { it.copy(quality = quality) } }
                Line(
                    stringResource(if (quality == Quality.Compressed) R.string.compressed else R.string.lossless), stringResource(if (quality == Quality.Compressed) R.string.compressed_text else R.string.lossless_text),
                    if (quality == Quality.Compressed) R.drawable.sym_graphic_eq else R.drawable.sym_high_quality, onClick = choose,
                ) { RadioButton(settings.quality == quality, choose) }
            }
        }
        Section(stringResource(R.string.recordings)) {
            row {
                SwitchLine(stringResource(R.string.name_place), stringResource(R.string.name_place_text), settings.place, R.drawable.sym_location_on) { on ->
                    if (on && !context.has(permission.ACCESS_COARSE_LOCATION)) askPlace.launch(permission.ACCESS_COARSE_LOCATION) else Settings.change(context) { it.copy(place = on) }
                }
            }
            row {
                SwitchLine(stringResource(R.string.others), stringResource(if (others) R.string.others_on else R.string.others_off), others, R.drawable.sym_library_music) { on ->
                    // Only Android's own page can take it back
                    if (on) askOthers.launch(permission.READ_MEDIA_AUDIO) else shelf.open(details)
                }
            }
        }
        Section(stringResource(R.string.reach)) {
            row {
                val label = stringResource(R.string.record)
                Line(stringResource(R.string.tile), stringResource(R.string.tile_text), R.drawable.sym_tile_small, onClick = {
                    context.getSystemService(StatusBarManager::class.java).requestAddTileService(RecordTile.component(context), label, Icon.createWithResource(context, R.drawable.sym_mic), context.mainExecutor) {}
                })
            }
            if (!notifies) row {
                Line(stringResource(R.string.no_notifications), stringResource(R.string.no_notifications_text), R.drawable.sym_notifications, onClick = {
                    shelf.open(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName))
                })
            }
        }
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        Text(stringResource(R.string.about, version.orEmpty()), Modifier.padding(24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The trash: Android empties it by itself, a month after something came in. */
@Composable
fun DeletedScreen(shelf: Shelf, onBack: () -> Unit) {
    val context = LocalContext.current
    val all by remember { Library.follow(context, trash = true) }.collectAsStateWithLifecycle(null)
    DeletedScreen(all, shelf, onBack)
}

@Composable
fun DeletedScreen(all: List<Recording>?, shelf: Shelf, onBack: () -> Unit) {
    var erasing by remember { mutableStateOf<List<Recording>>(emptyList()) }
    Page(stringResource(R.string.deleted_title), onBack, shelf.snack) {
        if (all == null) return@Page
        if (all.isEmpty()) Empty(R.drawable.sym_delete, stringResource(R.string.none_deleted))
        Section {
            for (recording in all) row {
                val days = ((recording.expires - System.currentTimeMillis()) / DateUtils.DAY_IN_MILLIS).toInt().coerceAtLeast(0) + 1
                Line(recording.name, joined(recording.length.takeIf { it > 0 }?.let(::clock), if (recording.expires > 0) pluralStringResource(R.plurals.days_left, days, days) else null)) {
                    SymButton(R.drawable.sym_restore_from_trash, stringResource(R.string.restore)) { shelf.restore(listOf(recording.uri)) }
                    SymButton(R.drawable.sym_delete_forever, stringResource(R.string.erase)) { erasing = listOf(recording) }
                }
            }
        }
        if (all.size > 1) Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { Act(stringResource(R.string.erase_all), R.drawable.sym_delete_forever) { erasing = all } }
    }
    if (erasing.isNotEmpty()) Confirm(stringResource(R.string.erase_title), stringResource(R.string.erase_text), stringResource(R.string.erase), { erasing = emptyList() }) { shelf.erase(erasing.map { it.uri }) }
}
