package local.recorder.android

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** What is being listened to. [at] is where it was when this changed last; [Player.position] knows it now. */
data class Playing(val uri: Uri? = null, val name: String = "", val runs: Boolean = false, val at: Long = 0, val length: Long = 0, val speed: Float = 1f)

/** Plays one recording. Only for the main thread. [PlayerService] is there while it runs, so it goes on with the screen off. */
@SuppressLint("StaticFieldLeak") // The application's context
object Player {
    val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)
    const val JUMP = 10_000L

    private val now = MutableStateFlow(Playing())
    val state: StateFlow<Playing> = now.asStateFlow()
    private lateinit var context: Context
    private var player: MediaPlayer? = null
    private val audio get() = context.getSystemService(AudioManager::class.java)
    private val speech = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /** It stops for a call, and goes on by itself only when that was short. */
    private var goOn = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(speech).setWillPauseWhenDucked(true).setOnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> if (goOn) resume()
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            else -> if (now.value.runs) {
                hold()
                goOn = true
            }
        }
    }.build()

    fun init(context: Context) {
        this.context = context.applicationContext
    }

    fun play(uri: Uri, name: String) {
        if (Recorder.state.value.busy) return // It would be in the recording
        stop()
        val new = MediaPlayer()
        try {
            new.setAudioAttributes(speech)
            new.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            new.setDataSource(context, uri)
            new.prepare()
        } catch (e: Exception) {
            if (e !is IOException && e !is IllegalStateException && e !is SecurityException && e !is IllegalArgumentException) throw e
            Log.w("Recorder", "$name cannot be played", e)
            new.release()
            return
        }
        new.setOnCompletionListener {
            it.seekTo(0)
            audio.abandonAudioFocusRequest(focus)
            now.update { p -> p.copy(runs = false, at = 0) }
        }
        new.setOnErrorListener { _, _, _ -> stop(); true }
        player = new
        now.value = Playing(uri, name, length = new.duration.toLong().coerceAtLeast(0), speed = now.value.speed)
        resume()
    }

    fun toggle() = if (now.value.runs) pause() else resume()

    fun resume() {
        goOn = false
        val player = player ?: return
        if (Recorder.state.value.busy || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        player.start()
        player.playbackParams = PlaybackParams().setSpeed(now.value.speed)
        now.update { it.copy(runs = true, at = position()) }
        PlayerService.start(context)
    }

    fun pause() {
        goOn = false
        hold()
        if (player != null) audio.abandonAudioFocusRequest(focus)
    }

    private fun hold() {
        if (!now.value.runs) return
        player?.pause()
        now.update { it.copy(runs = false, at = position()) }
    }

    fun seek(to: Long) {
        val player = player ?: return
        player.seekTo(to.coerceIn(0, now.value.length), MediaPlayer.SEEK_CLOSEST)
        now.update { it.copy(at = to.coerceIn(0, it.length)) }
    }

    fun jump(by: Long) = seek(position() + by)

    fun speed(speed: Float) {
        now.update { it.copy(speed = speed, at = position()) }
        // Setting it would start a player that is paused
        if (now.value.runs) player?.playbackParams = PlaybackParams().setSpeed(speed)
    }

    fun position(): Long = player?.currentPosition?.toLong() ?: 0

    fun stop() {
        val old = player ?: return
        goOn = false
        player = null
        old.release()
        audio.abandonAudioFocusRequest(focus)
        now.update { Playing(speed = it.speed) }
    }
}

/** Keeps the app playing out of sight, and shows it to the lock screen, to headsets and to Escale's music widget. */
class PlayerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession

    /** The headphones were pulled out. */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Player.pause()
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED)
        session = MediaSession(this, "Recorder").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Player.resume()
                override fun onPause() = Player.pause()
                override fun onStop() = Player.stop()
                override fun onSeekTo(pos: Long) = Player.seek(pos)
                override fun onRewind() = Player.jump(-Player.JUMP)
                override fun onFastForward() = Player.jump(Player.JUMP)
            })
            isActive = true
        }
        scope.launch { Player.state.collect(::show) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TOGGLE) Player.toggle()
        if (Player.state.value.uri == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun show(playing: Playing) {
        if (playing.uri == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, playing.name).putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name))
            .putLong(MediaMetadata.METADATA_KEY_DURATION, playing.length).build())
        session.setPlaybackState(
            PlaybackState.Builder().setState(if (playing.runs) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, playing.at, if (playing.runs) playing.speed else 0f)
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD).build()
        )
        val notice = notice(playing)
        if (playing.runs) try {
            startForeground(Notices.PLAYING, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: RuntimeException) {
            // It goes on only while the app is on the screen, then
            Log.w("Recorder", "Android does not allow to play out of sight now", e)
        } else {
            // A paused one can be swiped away
            stopForeground(STOP_FOREGROUND_DETACH)
            getSystemService(NotificationManager::class.java).notify(Notices.PLAYING, notice)
        }
    }

    private fun notice(playing: Playing): Notification = Notification.Builder(this, Notices.LISTENING).setSmallIcon(R.drawable.sym_graphic_eq).setContentTitle(playing.name)
        .setContentIntent(Notices.open(this)).setVisibility(Notification.VISIBILITY_PUBLIC).setShowWhen(false)
        .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0))
        .addAction(Notification.Action.Builder(
            Icon.createWithResource(this, if (playing.runs) R.drawable.sym_pause else R.drawable.sym_play_arrow), getString(if (playing.runs) R.string.pause else R.string.play),
            android.app.PendingIntent.getService(this, 0, Intent(this, PlayerService::class.java).setAction(TOGGLE), android.app.PendingIntent.FLAG_IMMUTABLE),
        ).build()).build()

    /** Closed from the list of apps: a recording that is paused is over then. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!Player.state.value.runs) Player.stop()
    }

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(noisy)
        session.release()
        getSystemService(NotificationManager::class.java).cancel(Notices.PLAYING)
        super.onDestroy()
    }

    companion object {
        private const val TOGGLE = "toggle"

        fun start(context: Context) {
            try {
                context.startService(Intent(context, PlayerService::class.java))
            } catch (e: IllegalStateException) {
                Log.w("Recorder", "Android does not start the player now", e)
            }
        }
    }
}
