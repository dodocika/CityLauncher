package app.carlauncher.lite

import android.content.Context
import android.graphics.Color
import androidx.core.content.edit
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

data class LiteAccent(val color: Int) {
    /** Readable foreground color (dark or white) on top of [color]. */
    val on: Int
        get() {
            val lum = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
            return if (lum > 0.58) 0xFF14100A.toInt() else Color.WHITE
        }
}

val LITE_PRESETS = listOf(
    "Lite Green" to LiteAccent(0xFF22C55E.toInt()),
    "RS Red" to LiteAccent(0xFFE5203B.toInt()),
    "e:HEV Blue" to LiteAccent(0xFF2684FF.toInt()),
    "Amber" to LiteAccent(0xFFFFAA28.toInt()),
)

enum class LiteThemeMode(val id: String) {
    AUTO("auto"),
    LIGHT("light"),
    DARK("dark");

    fun next(): LiteThemeMode = when (this) {
        AUTO -> LIGHT
        LIGHT -> DARK
        DARK -> AUTO
    }

    companion object {
        fun fromId(id: String?): LiteThemeMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class LiteCameraSound(val id: String) {
    /** Default for 2GB RAM devices: ToneGenerator beep uses zero TTS process memory. */
    BEEP_ONLY("beep"),
    VOICE_AND_BEEP("voice_beep"),
    SILENT("silent");

    companion object {
        fun fromId(id: String?): LiteCameraSound = entries.firstOrNull { it.id == id } ?: BEEP_ONLY
    }
}

fun Context.inLiteLanguage(): Context {
    val lang = LitePrefs(this).language
    val cfg = resources.configuration
    cfg.setLocale(Locale.forLanguageTag(lang))
    return createConfigurationContext(cfg)
}

/**
 * Lightweight astronomical solar elevation (degrees) for automatic Day/Night switching.
 */
fun solarElevationDeg(lat: Double, lon: Double, timeMillis: Long = System.currentTimeMillis()): Double {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = timeMillis }
    val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
    val utcHours = cal.get(Calendar.HOUR_OF_DAY) +
        cal.get(Calendar.MINUTE) / 60.0 +
        cal.get(Calendar.SECOND) / 3600.0
    val gamma = 2.0 * Math.PI / 365.0 * (dayOfYear - 1 + (utcHours - 12.0) / 24.0)
    val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
        0.006758 * cos(2 * gamma) + 0.000907 * sin(2 * gamma)
    val eqTimeMin = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
        0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
    val solarTimeMin = (utcHours * 60.0 + eqTimeMin + 4.0 * lon).let { ((it % 1440.0) + 1440.0) % 1440.0 }
    val hourAngleRad = Math.toRadians(solarTimeMin / 4.0 - 180.0)
    val latRad = Math.toRadians(lat)
    val sinElev = (sin(latRad) * sin(decl) + cos(latRad) * cos(decl) * cos(hourAngleRad)).coerceIn(-1.0, 1.0)
    return Math.toDegrees(asin(sinElev))
}

fun isDaylightNow(
    lat: Double?,
    lon: Double?,
    timeMillis: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault(),
): Boolean {
    if (lat == null || lon == null) {
        val hour = Calendar.getInstance(tz).apply { timeInMillis = timeMillis }.get(Calendar.HOUR_OF_DAY)
        return hour in 6..17
    }
    return solarElevationDeg(lat, lon, timeMillis) > -1.0
}

class LitePrefs(context: Context) {
    private val sp = context.getSharedPreferences("lite_launcher", Context.MODE_PRIVATE)

    var accent: LiteAccent
        get() = LiteAccent(sp.getInt("accent", 0xFF22C55E.toInt()))
        set(value) = sp.edit { putInt("accent", value.color) }

    var themeMode: LiteThemeMode
        get() = LiteThemeMode.fromId(sp.getString("theme_mode", LiteThemeMode.AUTO.id))
        set(value) = sp.edit { putString("theme_mode", value.id) }

    var hideBar: Boolean
        get() = sp.getBoolean("hide_bar", true)
        set(value) = sp.edit { putBoolean("hide_bar", value) }

    var language: String
        get() = sp.getString("lang", "th") ?: "th"
        set(value) = sp.edit(commit = true) { putString("lang", value) }

    var mapZoom: Int
        get() = sp.getInt("map_zoom", 15).coerceIn(11, 18)
        set(value) = sp.edit { putInt("map_zoom", value.coerceIn(11, 18)) }

    var cameraAlerts: Boolean
        get() = sp.getBoolean("camera_alerts", true)
        set(value) = sp.edit { putBoolean("camera_alerts", value) }

    var cameraAlertDist: Int
        get() = sp.getInt("camera_alert_dist", 800).let { if (it in listOf(500, 800, 1200)) it else 800 }
        set(value) = sp.edit { putInt("camera_alert_dist", value) }

    var cameraSound: LiteCameraSound
        get() = LiteCameraSound.fromId(sp.getString("camera_sound", LiteCameraSound.BEEP_ONLY.id))
        set(value) = sp.edit { putString("camera_sound", value.id) }

    var askedLocation: Boolean
        get() = sp.getBoolean("asked_location", false)
        set(value) = sp.edit { putBoolean("asked_location", value) }

    fun slot(id: String): String? = sp.getString("slot_$id", null)
    fun setSlot(id: String, component: String?) = sp.edit {
        if (component == null) remove("slot_$id") else putString("slot_$id", component)
    }

    // Current-trip lightweight persistence (no route points, just 4 scalar numbers)
    fun loadTrip(): LiteTrip? {
        val start = sp.getLong("trip_start", 0L)
        if (start <= 0L) return null
        val end = sp.getLong("trip_end", start)
        val meters = sp.getFloat("trip_meters", 0f).toDouble()
        val movingMs = sp.getLong("trip_moving_ms", 0L)
        return LiteTrip(start, end, meters, movingMs)
    }

    fun saveTrip(trip: LiteTrip?) = sp.edit {
        if (trip == null) {
            remove("trip_start")
            remove("trip_end")
            remove("trip_meters")
            remove("trip_moving_ms")
        } else {
            putLong("trip_start", trip.startMs)
            putLong("trip_end", trip.endMs)
            putFloat("trip_meters", trip.meters.toFloat())
            putLong("trip_moving_ms", trip.movingMs)
        }
    }
}
