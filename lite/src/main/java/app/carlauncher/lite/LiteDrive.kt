package app.carlauncher.lite

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

const val LITE_TRIP_BREAK_MS = 30 * 60 * 1000L

data class LiteWeather(val celsius: Int, val textRes: Int, val humidity: Int? = null) {
    val iconKey: String
        get() = when (textRes) {
            R.string.wx_clear -> "sun"
            R.string.wx_clear_night -> "moon"
            R.string.wx_fog -> "fog"
            R.string.wx_rain -> "rain"
            R.string.wx_storm -> "storm"
            R.string.wx_snow -> "snow"
            else -> "cloud"
        }
}

data class LitePlace(val short: String, val full: String)

/** Current trip summary only: zero GPS track points kept in RAM or disk. */
data class LiteTrip(
    val startMs: Long,
    val endMs: Long,
    val meters: Double,
    val movingMs: Long,
) {
    val averageKmh: Double
        get() {
            val hours = movingMs / 3_600_000.0
            return if (hours <= 0.0005 || meters < 20.0) 0.0 else (meters / 1000.0) / hours
        }
}

/** Pure helper to accumulate a new GPS fix into the current trip without storing track points. */
fun accumulateTrip(
    current: LiteTrip?,
    prevLat: Double?,
    prevLon: Double?,
    prevTimeMs: Long,
    lat: Double,
    lon: Double,
    speedMps: Float,
    nowMs: Long,
): LiteTrip {
    val base = if (current == null || nowMs - current.endMs > LITE_TRIP_BREAK_MS) {
        LiteTrip(startMs = nowMs, endMs = nowMs, meters = 0.0, movingMs = 0L)
    } else {
        current
    }
    if (prevLat == null || prevLon == null || prevTimeMs <= 0L) return base
    val dt = (nowMs - prevTimeMs).coerceIn(0L, 15_000L)
    if (dt <= 0L) return base
    val step = approxMeters(prevLat, prevLon, lat, lon)
    // Reject GPS teleport spikes (> 65 m/s ~ 234 km/h) and parked drift (< 0.8 m/s)
    val moving = speedMps >= 0.8f && step in 0.5..(dt / 1000.0 * 65.0 + 15.0)
    return if (moving) {
        base.copy(endMs = nowMs, meters = base.meters + step, movingMs = base.movingMs + dt)
    } else {
        base
    }
}

fun approxMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val mid = Math.toRadians((lat1 + lat2) * 0.5)
    val dx = (lon2 - lon1) * cos(mid) * 111_320.0
    val dy = (lat2 - lat1) * 111_320.0
    return hypot(dx, dy)
}

fun formatKm(meters: Double): String {
    val km = meters / 1000.0
    return if (km >= 100.0) String.format(Locale.US, "%.0f", km) else String.format(Locale.US, "%.1f", km)
}

fun formatTripDuration(context: Context, ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(1L).toInt()
    return if (totalMin < 60) {
        context.getString(R.string.trip_minutes, totalMin)
    } else {
        context.getString(R.string.trip_hours, totalMin / 60, totalMin % 60)
    }
}

fun formatCompassDir(bearingDeg: Float): String {
    val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    val idx = (((bearingDeg % 360f) + 360f) % 360f / 45f).roundToInt() % 8
    return dirs[idx]
}

fun ageMs(l: Location): Long = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000L

fun speedKmh(metersPerSecond: Float, hasSpeed: Boolean, ageMs: Long): Int? = when {
    !hasSpeed || ageMs > 5_000L -> null
    metersPerSecond < 0.8f -> 0
    else -> (metersPerSecond * 3.6f).roundToInt()
}

/**
 * Low-RAM GPS, weather, place name, and current-trip tracker.
 * Runs ONLY while the launcher Activity is started (zero background foreground service!).
 */
class LiteDrive(
    private val context: Context,
    private val prefs: LitePrefs,
    private val onChanged: () -> Unit,
) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var weatherAt = 0L
    private var weatherLocation: Location? = null
    private var placeLocation: Location? = null
    private var placeLang: String? = null
    private var placeAttemptAt = 0L
    private var prevTripLat: Double? = null
    private var prevTripLon: Double? = null
    private var prevTripMs: Long = 0L
    private var lastTripSaveMs: Long = 0L

    var hasPermission: Boolean = false
        private set
    private var switchedOn: Boolean = true
    val ready: Boolean get() = hasPermission && switchedOn

    var location: Location? = null
        private set
    var weather: LiteWeather? = null
        private set
    var place: LitePlace? = null
        private set
    var trip: LiteTrip? = prefs.loadTrip()
        private set

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val old = location
            if (l.provider != LocationManager.GPS_PROVIDER && old?.provider == LocationManager.GPS_PROVIDER && ageMs(old) < 15_000L) {
                return
            }
            location = l
            if (l.provider == LocationManager.GPS_PROVIDER && l.hasSpeed()) {
                val now = System.currentTimeMillis()
                val updated = accumulateTrip(trip, prevTripLat, prevTripLon, prevTripMs, l.latitude, l.longitude, l.speed, now)
                trip = updated
                prevTripLat = l.latitude
                prevTripLon = l.longitude
                prevTripMs = now
                if (now - lastTripSaveMs >= 10_000L) {
                    lastTripSaveMs = now
                    prefs.saveTrip(updated)
                }
            }
            onChanged()
        }

        override fun onProviderEnabled(provider: String) {
            switchedOn = manager != null && LocationManagerCompat.isLocationEnabled(manager)
            onChanged()
        }

        override fun onProviderDisabled(provider: String) {
            switchedOn = manager != null && LocationManagerCompat.isLocationEnabled(manager)
            onChanged()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val mgr = manager ?: return
        switchedOn = LocationManagerCompat.isLocationEnabled(mgr)
        hasPermission = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            onChanged()
            return
        }
        runCatching { mgr.removeUpdates(listener) }
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (p !in mgr.allProviders) continue
            runCatching {
                mgr.getLastKnownLocation(p)?.let { l ->
                    if (location.let { it == null || it.elapsedRealtimeNanos < l.elapsedRealtimeNanos }) {
                        location = l
                    }
                }
                // 1000ms interval (instead of 500ms) halves UI redraws and CPU wakes on 2GB head units
                mgr.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
            }
        }
        onChanged()
    }

    fun stop() {
        runCatching { manager?.removeUpdates(listener) }
        trip?.let { prefs.saveTrip(it) }
    }

    fun resetTrip() {
        trip = null
        prevTripLat = null
        prevTripLon = null
        prevTripMs = 0L
        prefs.saveTrip(null)
        onChanged()
    }

    suspend fun refreshWeather(force: Boolean = false) {
        val l = location ?: return
        val now = SystemClock.elapsedRealtime()
        val movedFar = weatherLocation == null || l.distanceTo(weatherLocation!!) >= 5_000f
        if (!force && weather != null && !movedFar && now - weatherAt < 10 * 60_000L) return
        val fresh = withContext(Dispatchers.IO) {
            val day = isLocalDaytime()
            runCatching { fetchMetarWeather(l.latitude, l.longitude, day) }.getOrNull()
                ?: runCatching { fetchOpenMeteoWeather(l.latitude, l.longitude) }.getOrNull()
                ?: runCatching { fetchMetNorwayWeather(l.latitude, l.longitude, day) }.getOrNull()
        }
        if (fresh != null) {
            weather = fresh
            weatherAt = now
            weatherLocation = Location(l)
            onChanged()
        } else if (now - weatherAt > 3 * 60 * 60_000L) {
            weather = null
            onChanged()
        }
    }

    suspend fun refreshPlace(lang: String, force: Boolean = false) {
        val l = location ?: return
        val now = SystemClock.elapsedRealtime()
        val prev = placeLocation
        val movedEnough = prev == null || l.distanceTo(prev) >= 1_200f
        val langChanged = placeLang != lang
        if (!force && place != null && !movedEnough && !langChanged) return
        if (!force && !langChanged && now - placeAttemptAt < 30_000L && place == null) return
        placeAttemptAt = now
        val fresh = withContext(Dispatchers.IO) {
            runCatching { fetchAndroidGeocoderPlace(context, l.latitude, l.longitude, lang) }.getOrNull()
                ?: runCatching { fetchNominatimPlace(l.latitude, l.longitude, lang) }.getOrNull()
                ?: runCatching { fetchBigDataCloudPlace(l.latitude, l.longitude, lang) }.getOrNull()
        }
        if (fresh != null) {
            place = fresh
            placeLocation = Location(l)
            placeLang = lang
            onChanged()
        }
    }
}

private fun isLocalDaytime(): Boolean {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return hour in 6..18
}

fun liteHttpGet(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", "CityLauncherLite/1.0 (Android Car Launcher)")
    c.connectTimeout = 8_000
    c.readTimeout = 12_000
    try {
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

private fun fetchMetarWeather(lat: Double, lon: Double, day: Boolean): LiteWeather? {
    val d = 0.45
    val url = "https://aviationweather.gov/api/data/metar?bbox=%.3f,%.3f,%.3f,%.3f&format=json"
        .format(Locale.US, lat - d, lon - d, lat + d, lon + d)
    return parseMetarWeather(liteHttpGet(url), lat, lon, day)
}

private fun fetchOpenMeteoWeather(lat: Double, lon: Double): LiteWeather {
    val url = "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,relative_humidity_2m,weather_code,is_day"
        .format(Locale.US, lat, lon)
    return parseOpenMeteoWeather(liteHttpGet(url))
}

private fun fetchMetNorwayWeather(lat: Double, lon: Double, day: Boolean): LiteWeather? {
    val url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.3f&lon=%.3f".format(Locale.US, lat, lon)
    return parseMetNorwayWeather(liteHttpGet(url), day)
}

private fun fetchNominatimPlace(lat: Double, lon: Double, lang: String): LitePlace? {
    val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.4f&lon=%.4f&zoom=13&accept-language=%s"
        .format(Locale.US, lat, lon, lang)
    return parseNominatimPlace(liteHttpGet(url))
}

private fun fetchBigDataCloudPlace(lat: Double, lon: Double, lang: String): LitePlace? {
    val url = "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.4f&longitude=%.4f&localityLanguage=%s"
        .format(Locale.US, lat, lon, lang)
    return parseBigDataCloudPlace(liteHttpGet(url))
}

@Suppress("DEPRECATION")
private fun fetchAndroidGeocoderPlace(context: Context, lat: Double, lon: Double, lang: String): LitePlace? {
    if (!Geocoder.isPresent()) return null
    val list = Geocoder(context, Locale.forLanguageTag(lang)).getFromLocation(lat, lon, 1) ?: return null
    val a = list.firstOrNull() ?: return null
    return buildLitePlace(a.subLocality ?: a.locality, a.subAdminArea ?: a.locality, a.adminArea)
}

fun humidityFromDewPoint(tempC: Double, dewC: Double): Int {
    val rh = 100.0 * exp((17.625 * dewC) / (243.04 + dewC)) / exp((17.625 * tempC) / (243.04 + tempC))
    return rh.roundToInt().coerceIn(0, 100)
}

fun parseMetarWeather(json: String, lat: Double, lon: Double, day: Boolean): LiteWeather? {
    val arr = JSONArray(json)
    var best: JSONObject? = null
    var bestKm = 45.0
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        if (!o.has("temp") || o.isNull("temp")) continue
        val slat = o.optDouble("lat", Double.NaN)
        val slon = o.optDouble("lon", Double.NaN)
        val km = if (slat.isNaN() || slon.isNaN()) 0.0 else approxMeters(lat, lon, slat, slon) / 1000.0
        if (km < bestKm) {
            bestKm = km
            best = o
        }
    }
    val o = best ?: return null
    val temp = o.getDouble("temp")
    val humidity = if (o.has("dewp") && !o.isNull("dewp")) humidityFromDewPoint(temp, o.getDouble("dewp")) else null
    val wx = o.optString("wxString", "").uppercase(Locale.US)
    val visib = o.optDouble("visib", 10.0)
    val clouds = o.optJSONArray("clouds")
    var overcast = false
    if (clouds != null) {
        for (i in 0 until clouds.length()) {
            val cov = clouds.optJSONObject(i)?.optString("cover", "").orEmpty().uppercase(Locale.US)
            if (cov == "OVC" || cov == "BKN" || cov == "OVX") overcast = true
        }
    }
    val textRes = when {
        "TS" in wx -> R.string.wx_storm
        "RA" in wx || "DZ" in wx || "SH" in wx -> R.string.wx_rain
        "SN" in wx -> R.string.wx_snow
        "FG" in wx || "BR" in wx || "HZ" in wx || "FU" in wx || visib < 3.0 -> R.string.wx_fog
        overcast -> R.string.wx_cloudy
        else -> if (day) R.string.wx_clear else R.string.wx_clear_night
    }
    return LiteWeather(temp.roundToInt(), textRes, humidity)
}

fun parseOpenMeteoWeather(json: String): LiteWeather {
    val o = JSONObject(json).getJSONObject("current")
    val humidity = if (o.has("relative_humidity_2m") && !o.isNull("relative_humidity_2m")) {
        o.getDouble("relative_humidity_2m").roundToInt()
    } else null
    return LiteWeather(o.getDouble("temperature_2m").roundToInt(), weatherTextRes(o.getInt("weather_code"), o.getInt("is_day") == 1), humidity)
}

fun parseMetNorwayWeather(json: String, day: Boolean): LiteWeather? {
    val first = JSONObject(json).optJSONObject("properties")?.optJSONArray("timeseries")?.optJSONObject(0) ?: return null
    val data = first.optJSONObject("data") ?: return null
    val details = data.optJSONObject("instant")?.optJSONObject("details") ?: return null
    if (!details.has("air_temperature")) return null
    val temp = details.getDouble("air_temperature").roundToInt()
    val humidity = if (details.has("relative_humidity")) details.getDouble("relative_humidity").roundToInt() else null
    val sym = data.optJSONObject("next_1_hours")?.optJSONObject("summary")?.optString("symbol_code").orEmpty().lowercase(Locale.US)
    val textRes = when {
        "thunder" in sym -> R.string.wx_storm
        "rain" in sym || "sleet" in sym -> R.string.wx_rain
        "snow" in sym -> R.string.wx_snow
        "fog" in sym -> R.string.wx_fog
        "cloudy" in sym -> R.string.wx_cloudy
        else -> if (day) R.string.wx_clear else R.string.wx_clear_night
    }
    return LiteWeather(temp, textRes, humidity)
}

fun cleanPlacePart(raw: String?): String? {
    val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val prefixes = listOf(
        "ตำบล", "ต.", "แขวง", "เทศบาลตำบล", "เทศบาลเมือง", "เทศบาลนคร",
        "อำเภอ", "อ.", "เขต", "จังหวัด", "จ.",
        "Tambon ", "Subdistrict ", "Amphoe ", "District ", "Changwat ", "Province ",
    )
    var out = s
    for (p in prefixes) {
        if (out.startsWith(p, ignoreCase = true) && out.length > p.length) {
            out = out.substring(p.length).trim()
            break
        }
    }
    return out.removeSuffix(" Province").removeSuffix(" District").trim().takeIf { it.isNotEmpty() }
}

fun buildLitePlace(subdistrict: String?, district: String?, province: String?): LitePlace? {
    val parts = listOfNotNull(cleanPlacePart(subdistrict), cleanPlacePart(district), cleanPlacePart(province))
        .fold(mutableListOf<String>()) { acc, p ->
            if (acc.none { it.equals(p, ignoreCase = true) }) acc.add(p)
            acc
        }
    if (parts.isEmpty()) return null
    val short = parts.first()
    val full = if (parts.size >= 2) "${parts[0]} · ${parts[1]}" else parts[0]
    return LitePlace(short, full)
}

fun parseNominatimPlace(json: String): LitePlace? {
    val a = JSONObject(json).optJSONObject("address") ?: return null
    fun firstOf(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> a.optString(k).trim().takeIf { it.isNotEmpty() } }
    val sub = firstOf("suburb", "municipality", "town", "quarter", "village", "neighbourhood", "hamlet")
    val dist = firstOf("city_district", "county", "city")
    val prov = firstOf("state", "province", "region")
    return buildLitePlace(sub, dist, prov)
}

fun parseBigDataCloudPlace(json: String): LitePlace? {
    val o = JSONObject(json)
    fun opt(key: String) = o.optString(key).trim().takeIf { it.isNotEmpty() }
    return buildLitePlace(opt("locality"), opt("city"), opt("principalSubdivision"))
}

fun weatherTextRes(code: Int, day: Boolean): Int = when (code) {
    0, 1 -> if (day) R.string.wx_clear else R.string.wx_clear_night
    2, 3 -> R.string.wx_cloudy
    45, 48 -> R.string.wx_fog
    in 51..67, in 80..82 -> R.string.wx_rain
    in 71..77, 85, 86 -> R.string.wx_snow
    in 95..99 -> R.string.wx_storm
    else -> R.string.wx_cloudy
}
