package local.recorder.android

import android.app.Application
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class App : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The screen says what became of a recording; when none is there, a notification does. */
    @Volatile
    var seen = 0

    override fun onCreate() {
        super.onCreate()
        Notices.init(this)
        Player.init(this)
        scope.launch(Dispatchers.Unconfined) { Recorder.finished.collect { if (seen == 0) Notices.finished(this@App, it) } }
        Recorder.init(this)
        scope.launch {
            // The tile, and Escale's widget
            Recorder.state.map { it.copy(left = null) }.distinctUntilChanged().drop(1).collect {
                RecordTile.refresh(this@App)
                ShareWithEscale.changed(this@App)
            }
        }
        scope.launch {
            getSystemService(ShortcutManager::class.java).setDynamicShortcuts(listOf(
                ShortcutInfo.Builder(this@App, "record").setShortLabel(getString(R.string.record)).setIcon(Icon.createWithResource(this@App, R.drawable.ic_shortcut))
                    .setIntent(Intent(this@App, StartActivity::class.java).setAction(Intent.ACTION_VIEW)).build(),
            ))
        }
    }
}
