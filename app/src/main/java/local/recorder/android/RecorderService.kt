package local.recorder.android

import android.Manifest.permission
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps Recorder awake and allowed to use the microphone while it records, and has an ear for calls. It lives for one
 * recording. When Android ends it all the same, [Recorder.init] saves what there is the next time the app runs, which is
 * soon: Android starts this again, though without the microphone.
 */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val wake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "recorder:recording").apply { setReferenceCounted(false) } }
    private val calls = AudioManager.OnModeChangedListener { Recorder.call(it in CALLS) }
    private var recording = false
    private var last = 0
    private var watching: Job? = null

    /** The phone is turned off: the end comes a little sooner, and nothing is lost. */
    private val shutdown = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Recorder.stop()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        last = startId
        when (intent?.action) {
            START -> start()
            PAUSE -> Recorder.pause()
            RESUME -> Recorder.resume()
            STOP -> Recorder.stop()
        }
        if (!recording) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun start() {
        if (recording) return
        if (!has(permission.RECORD_AUDIO)) return
        try {
            startForeground(Notices.RECORDING, Notices.recording(this, State(Phase.Recording, since = SystemClock.elapsedRealtime())), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: RuntimeException) {
            // Android allows this only while something of the app is on the screen
            Log.e("Recorder", "Android does not allow to record now", e)
            return
        }
        Player.pause()
        if (!Recorder.begin()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            return
        }
        recording = true
        wake.acquire(LONGEST)
        audio.addOnModeChangedListener(mainExecutor, calls)
        if (audio.mode in CALLS) Recorder.call(true)
        registerReceiver(shutdown, IntentFilter(Intent.ACTION_SHUTDOWN), RECEIVER_NOT_EXPORTED)
        if (Settings.of(this).place) Place.ask(this, Recorder::nameAfter)
        watching = scope.launch {
            Recorder.state.collect { state ->
                if (state.busy) getSystemService(NotificationManager::class.java).notify(Notices.RECORDING, Notices.recording(this@RecorderService, state)) else finish()
            }
        }
    }

    private fun finish() {
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(last) // Unless the next recording was asked for already
    }

    private fun release() {
        if (!recording) return
        recording = false
        watching?.cancel()
        audio.removeOnModeChangedListener(calls)
        unregisterReceiver(shutdown)
        wake.release()
    }

    override fun onDestroy() {
        // Only when Android stops the service by itself; otherwise it is over already
        if (recording) Recorder.stop()
        release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val START = "local.recorder.action.START"
        const val PAUSE = "local.recorder.action.PAUSE"
        const val RESUME = "local.recorder.action.RESUME"
        const val STOP = "local.recorder.action.STOP"
        private const val LONGEST = 24 * 60 * 60 * 1000L
        private val CALLS = setOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)

        /** To be called while the app is on the screen, or Android refuses the microphone. */
        fun start(context: Context) {
            context.startService(Intent(context, RecorderService::class.java).setAction(START))
        }

        fun inCall(context: Context) = context.getSystemService(AudioManager::class.java).mode in CALLS
    }
}
