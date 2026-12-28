package local.recorder.android

import android.Manifest.permission
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import local.recorder.core.Quality

data class Settings(
    val quality: Quality = Quality.Compressed,
    /** Names a recording after the place it was made at. */
    val place: Boolean = false,
) {
    companion object {
        private var known: MutableStateFlow<Settings>? = null

        private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

        @Synchronized
        private fun flow(context: Context) = known ?: MutableStateFlow(
            prefs(context).let { Settings(Quality.entries.find { q -> q.name == it.getString("quality", null) } ?: Quality.Compressed, it.getBoolean("place", false)) }
        ).also { known = it }

        fun follow(context: Context): StateFlow<Settings> = flow(context).asStateFlow()
        fun of(context: Context): Settings = flow(context).value

        fun change(context: Context, how: (Settings) -> Settings) {
            val new = how(of(context))
            flow(context).value = new
            prefs(context).edit().putString("quality", new.quality.name).putBoolean("place", new.place).apply()
        }
    }
}

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** The name of where the phone was seen last. After LineageOS's Recorder (Apache-2.0, The LineageOS Project). */
object Place {
    /** Calls [found] on some thread, or never. */
    fun ask(context: Context, found: (String) -> Unit) {
        if (!context.has(permission.ACCESS_COARSE_LOCATION) || !Geocoder.isPresent()) return
        val manager = context.getSystemService(LocationManager::class.java)
        val last = try {
            manager.getProviders(true).mapNotNull(manager::getLastKnownLocation).filter { System.currentTimeMillis() - it.time < OLD }.maxByOrNull { it.time }
        } catch (_: SecurityException) {
            null
        } ?: return
        Geocoder(context).getFromLocation(last.latitude, last.longitude, 1) { all ->
            val address = all.firstOrNull() ?: return@getFromLocation
            // A short one is a house number
            (address.featureName?.takeIf { it.length > 3 && !it.first().isDigit() } ?: address.subLocality ?: address.locality ?: address.countryName)?.let(found)
        }
    }

    private const val OLD = 30 * 60 * 1000L
}
