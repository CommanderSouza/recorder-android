package local.recorder.android

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Starts and stops a recording from the quick settings, on the lock screen too. */
class RecordTile : TileService() {
    override fun onStartListening() = show(Recorder.state.value)

    override fun onClick() {
        val state = Recorder.state.value
        if (state.busy) Recorder.stop() else startActivityAndCollapse(StartActivity.pending(this))
    }

    private fun show(state: State) {
        val tile = qsTile ?: return
        tile.state = if (state.busy) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(if (state.busy) R.string.stop_recording else R.string.record)
        tile.subtitle = if (state.busy) getString(Notices.status(state)) else null
        tile.icon = Icon.createWithResource(this, if (state.busy) R.drawable.sym_stop else R.drawable.sym_mic)
        tile.updateTile()
    }

    companion object {
        fun component(context: Context) = ComponentName(context, RecordTile::class.java)
        fun refresh(context: Context) = requestListeningState(context, component(context))
    }
}
