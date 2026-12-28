package local.recorder.android

import android.content.Context
import android.os.Bundle
import local.escale.integration.EscaleProvider

/**
 * What Escale can ask: `recent`, with a `limit`, for the newest recordings and what goes on now; and to `pause`, `resume` or
 * `stop` the one that is being made. For `record` it gets a page to open instead, as Android gives the microphone only to an
 * app that is on the screen.
 */
class ShareWithEscale : EscaleProvider() {
    override fun answer(context: Context, method: String, arg: String?, extras: Bundle?): Bundle? {
        when (method) {
            "recent" -> {}
            "record" -> return Bundle().apply { putParcelable("ask", StartActivity.pending(context)) }
            "pause" -> Recorder.pause()
            "resume" -> Recorder.resume()
            "stop" -> Recorder.stop()
            else -> return null
        }
        if (method != "recent") return Bundle().apply { putBoolean("done", true) }
        val all = Library.list(context, limit = (extras?.getInt("limit", 10) ?: 10).coerceIn(1, 50))
        val state = Recorder.state.value
        return Bundle().apply {
            putBoolean("ready", true)
            putLongArray("ids", LongArray(all.size) { all[it].id })
            putStringArray("names", Array(all.size) { all[it].name })
            putLongArray("times", LongArray(all.size) { all[it].added })
            putLongArray("lengths", LongArray(all.size) { all[it].length })
            putInt("phase", state.phase.ordinal)
            putLong("elapsed", state.elapsed)
            putLong("since", state.since)
            putBoolean("wanted", state.wanted)
        }
    }

    companion object {
        fun changed(context: Context) = EscaleProvider.changed(context)
    }
}
