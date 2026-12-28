package local.recorder.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.SystemClock
import android.text.format.DateUtils
import kotlin.concurrent.thread

/** What Recorder shows in the status bar. */
object Notices {
    const val RECORDING = 1
    const val PLAYING = 2
    private const val KEPT = 3
    private const val ONGOING = "recording"
    private const val DONE = "done"
    const val LISTENING = "listening"

    fun init(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
        // Silent, as a sound would be in the recording
        NotificationChannel(ONGOING, context.getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        NotificationChannel(DONE, context.getString(R.string.channel_done), NotificationManager.IMPORTANCE_LOW),
        NotificationChannel(LISTENING, context.getString(R.string.channel_listening), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
    ))

    private fun service(context: Context, action: String) =
        PendingIntent.getService(context, 0, Intent(context, RecorderService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Opens the app; each [action] has an intent of its own, told apart by [uri]. */
    fun open(context: Context, action: String = Intent.ACTION_MAIN, uri: Uri? = null): PendingIntent =
        PendingIntent.getActivity(context, 0, MainActivity.intent(context, action, uri), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun action(context: Context, icon: Int, label: Int, intent: PendingIntent): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(context, icon), context.getString(label), intent).build()

    fun recording(context: Context, state: State): Notification = Notification.Builder(context, ONGOING).apply {
        val runs = state.phase == Phase.Recording
        setSmallIcon(if (runs) R.drawable.sym_mic else R.drawable.sym_pause)
        setContentTitle(context.getString(status(state)))
        if (runs) {
            setUsesChronometer(true).setShowWhen(true)
            setWhen(System.currentTimeMillis() - state.elapsed - (SystemClock.elapsedRealtime() - state.since))
        } else {
            setShowWhen(false).setContentText(DateUtils.formatElapsedTime(state.elapsed / 1000))
        }
        if (runs && state.silenced) setContentText(context.getString(R.string.silenced))
        setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setOnlyAlertOnce(true)
        setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        setContentIntent(open(context))
        if (state.phase == Phase.Saving) return@apply
        when {
            state.wanted -> addAction(action(context, R.drawable.sym_pause, R.string.pause, service(context, RecorderService.PAUSE)))
            else -> addAction(action(context, R.drawable.sym_mic, R.string.resume, service(context, RecorderService.RESUME)))
        }
        addAction(action(context, R.drawable.sym_stop, R.string.stop, service(context, RecorderService.STOP)))
    }.build()

    fun status(state: State): Int = when {
        state.phase == Phase.Saving -> R.string.saving
        state.phase == Phase.Recording -> R.string.recording_now
        state.call && state.wanted -> R.string.paused_for_call
        else -> R.string.paused
    }

    /** After a recording: what became of it, and what can be done with it. */
    fun finished(context: Context, what: Finished) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val uri = what.uri
        val text = message(context, what) ?: return
        val notice = Notification.Builder(context, DONE).setSmallIcon(if (uri == null) R.drawable.sym_error else R.drawable.sym_mic)
            .setContentTitle(if (uri == null) context.getString(R.string.not_saved) else what.name)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
            .setContentIntent(open(context, if (uri == null) Intent.ACTION_MAIN else MainActivity.OPEN, uri))
        if (uri != null) {
            notice.addAction(action(context, R.drawable.sym_play_arrow, R.string.play, open(context, MainActivity.PLAY, uri)))
            notice.addAction(action(context, R.drawable.sym_share, R.string.share, PendingIntent.getActivity(context, Takes.idOf(uri).toInt(), Library.share(listOf(uri)), PendingIntent.FLAG_IMMUTABLE)))
            notice.addAction(action(context, R.drawable.sym_delete, R.string.delete, PendingIntent.getBroadcast(
                context, 0, Intent(DeleteReceiver.DELETE, uri, context, DeleteReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )))
        }
        manager.notify(uri?.toString(), KEPT, notice.build())
    }

    fun forget(context: Context, uri: Uri) = context.getSystemService(NotificationManager::class.java).cancel(uri.toString(), KEPT)

    /** One line about a recording that ended, or null when there is nothing to say. */
    fun message(context: Context, what: Finished): String? = when (val outcome = what.outcome) {
        is Outcome.Saved -> when {
            what.lateSaved -> context.getString(if (what.end == End.Failed) R.string.saved_late else R.string.saved)
            what.end == End.Full -> context.getString(R.string.saved_full)
            what.end == End.Microphone || what.end == End.Failed -> context.getString(R.string.saved_broken)
            else -> context.getString(R.string.saved)
        }
        is Outcome.Kept -> context.getString(if (outcome.full) R.string.kept_full else R.string.kept)
        Outcome.Empty -> when {
            what.lateSaved -> null
            what.end == End.Full -> context.getString(R.string.no_room)
            what.end == End.Asked -> context.getString(R.string.too_short)
            else -> context.getString(R.string.no_microphone)
        }
    }
}

/** The notification's own button. What it deletes can be brought back in the app. */
class DeleteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uri = intent.data ?: return
        Notices.forget(context, uri)
        if (Player.state.value.uri == uri) Player.stop()
        val pending = goAsync()
        thread {
            Library.trash(context, listOf(uri))
            pending.finish()
        }
    }

    companion object {
        const val DELETE = "local.recorder.action.DELETE"
    }
}
