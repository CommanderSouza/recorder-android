package local.recorder.android

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import local.recorder.core.Names
import local.recorder.core.Room
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

enum class Phase { Idle, Recording, Paused, Saving }

data class State(
    val phase: Phase = Phase.Idle,
    /** Ms of sound when [since] was, which is on the clock that no one can change. */
    val elapsed: Long = 0,
    val since: Long = 0,
    /** A call has the microphone. The recording goes on by itself after it, unless [wanted] says no. */
    val call: Boolean = false,
    val wanted: Boolean = true,
    /** Android gives silence instead of sound. */
    val silenced: Boolean = false,
    /** Seconds until the disk is full, when that is near. */
    val left: Long? = null,
) {
    val busy get() = phase != Phase.Idle
}

/** What the screen draws while it records: how long, and the loudness of the last moments. */
class Progress(val elapsed: Long = 0, val levels: FloatArray = FloatArray(0))

/** What became of a recording. [uri] is null when it was not saved. */
data class Finished(val outcome: Outcome, val end: End, val name: String, val length: Long, val lateSaved: Boolean = false) {
    val uri: Uri? get() = (outcome as? Outcome.Saved)?.uri
}

/**
 * The recording that is being made. [RecorderService] keeps the app awake for it; the screen, the tile, the notification and
 * Escale all look here.
 */
@SuppressLint("StaticFieldLeak") // The application's context
object Recorder {
    private const val TAG = "Recorder"
    private const val LEVELS = 160

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private lateinit var context: Context
    internal lateinit var takes: Takes
    internal var microphone: (Int?) -> Microphone = { PhoneMicrophone.open(context, it) }

    private val now = MutableStateFlow(State())
    val state: StateFlow<State> = now.asStateFlow()
    private val moving = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = moving.asStateFlow()
    private val done = MutableSharedFlow<Finished>(extraBufferCapacity = 16)
    val finished: SharedFlow<Finished> = done.asSharedFlow()

    /** Recordings that could not be saved yet. */
    private val waiting = MutableStateFlow<List<Take>>(emptyList())
    val kept: StateFlow<List<Take>> = waiting.asStateFlow()

    private var capture: Capture? = null
    private var take: Take? = null
    private var discard = false

    /** The place to name it after, if that was asked for and is known before the end. */
    @Volatile
    private var place: String? = null

    /** Saves what an earlier run of the app left behind. */
    fun init(context: Context) {
        if (::context.isInitialized) return
        this.context = context.applicationContext
        takes = Takes(this.context)
        // Looked up before anything new can begin, so the new recording is never among them
        val old = takes.all()
        if (old.isNotEmpty()) scope.launch { old.forEach { save(it, End.Failed, late = true) } }
    }

    /** Tries again to save what is still waiting. */
    fun saveKept() {
        scope.launch { waiting.value.forEach { save(it, End.Asked, late = true) } }
    }

    fun discardKept(take: Take) {
        waiting.update { it - take }
        scope.launch { takes.discard(take) }
    }

    /** Begins, unless something is being recorded. For [RecorderService], as Android has to know of it. */
    fun begin(): Boolean = synchronized(lock) {
        if (now.value.busy) return false
        record()
        true
    }

    private fun record() {
        val quality = Settings.of(context).quality
        val name = Names.of(context.getString(R.string.recording), LocalDateTime.now())
        discard = false
        place = null
        take = null
        moving.value = Progress()
        now.value = State(Phase.Recording, since = SystemClock.elapsedRealtime())
        var began: Take? = null
        var length = 0L
        val listener = object : Capture.Listener {
            override fun onSound(millis: Long, loudness: Float) {
                length = millis
                val levels = moving.value.levels
                val from = if (levels.size < LEVELS) 0 else 1
                moving.value = Progress(millis, FloatArray(levels.size - from + 1).also { levels.copyInto(it, 0, from); it[it.lastIndex] = loudness })
            }

            override fun onLeft(seconds: Long) = now.update { it.copy(left = seconds.takeIf { left -> left < Room.SHOWN }?.let { left -> left - left % 60 }) }
            override fun onSilenced(silenced: Boolean) = now.update { it.copy(silenced = silenced) }
            override fun onEnd(end: End) = ended(began, name, end, length)
        }
        capture = Capture(
            { microphone(it) },
            { rate, channels -> takes.begin(name, quality, rate, channels).let { (new, sink) -> began = new; synchronized(lock) { take = new }; sink } },
            { sink -> began!!.let { Room.left(it.quality, takes.free(), sink.written, it.quality.perSecond(it.rate, it.channels)) } },
            listener,
        ).also { it.start() }
    }

    fun nameAfter(place: String) {
        this.place = place
    }

    fun pause() = change { it.copy(wanted = false) }
    fun resume() = change { it.copy(wanted = true) }

    /** During a call Android gives other apps silence, so there is nothing to record. */
    fun call(on: Boolean) = change { it.copy(call = on) }

    private fun change(how: (State) -> State) = synchronized(lock) {
        val before = now.value
        if (before.phase != Phase.Recording && before.phase != Phase.Paused) return@synchronized
        val wish = how(before)
        val phase = if (wish.wanted && !wish.call) Phase.Recording else Phase.Paused
        if (phase != before.phase) capture?.pause(phase == Phase.Paused)
        now.value = if (phase == before.phase) wish else wish.copy(phase = phase, elapsed = moving.value.elapsed, since = SystemClock.elapsedRealtime())
    }

    fun stop() = finish(false)
    fun discard() = finish(true)

    private fun finish(discarding: Boolean) = synchronized(lock) {
        if (now.value.phase != Phase.Recording && now.value.phase != Phase.Paused) return@synchronized
        discard = discarding
        now.update { it.copy(phase = Phase.Saving, elapsed = moving.value.elapsed) }
        capture?.end()
    }

    /** On the recording's thread, after its last sound was written. */
    private fun ended(take: Take?, name: String, end: End, length: Long) {
        now.update { it.copy(phase = Phase.Saving, elapsed = length) }
        when {
            take == null && !discard -> done.tryEmit(Finished(Outcome.Empty, end, name, 0))
            take == null -> {}
            discard -> takes.discard(take)
            else -> save(place?.let { takes.rename(take, Names.of(it, LocalDateTime.ofInstant(Instant.ofEpochMilli(take.started), ZoneId.systemDefault()))) } ?: take, end, length)
        }
        synchronized(lock) {
            capture = null
            this.take = null
            // A WAV cannot be longer than this, so the next one takes over at once
            if (end == End.Longest && !discard) record() else now.value = State()
        }
    }

    private fun save(take: Take, end: End, length: Long = 0, late: Boolean = false) {
        val outcome = takes.save(take)
        Log.i(TAG, "${take.name}: $end, $outcome")
        waiting.update { list -> list.filter { it.folder != take.folder } + if (outcome is Outcome.Kept) listOf(take) else emptyList() }
        done.tryEmit(Finished(outcome, end, take.name, length, late))
    }

    /** For tests, which start over in one process. */
    internal fun reset(context: Context, takes: Takes, microphone: (Int?) -> Microphone) {
        this.context = context.applicationContext
        this.takes = takes
        this.microphone = microphone
        now.value = State()
        waiting.value = emptyList()
    }
}
