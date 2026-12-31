package app.carlauncher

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

data class Weather(val celsius: Int, val textRes: Int, val humidity: Int? = null) {
    val icon get() = when (textRes) {
        R.string.wx_clear -> Icons.Sun
        R.string.wx_clear_night -> Icons.ScreenOff
        R.string.wx_fog -> Icons.Fog
        R.string.wx_rain -> Icons.Rain
        R.string.wx_storm -> Icons.Storm
        R.string.wx_snow -> Icons.Snow
        else -> Icons.Cloud
    }

    /** Keeps clear-sky day/night icon and wording synced with real solar daylight even between refreshes. */
    fun forDaylight(isDaylight: Boolean): Weather = when {
        textRes == R.string.wx_clear && !isDaylight -> copy(textRes = R.string.wx_clear_night)
        textRes == R.string.wx_clear_night && isDaylight -> copy(textRes = R.string.wx_clear)
        else -> this
    }
}

/** Human-readable place name from reverse geocoding: [short] for cards (e.g. "เหมืองหม้อ"), [full] under clock (e.g. "เหมืองหม้อ · เมืองแพร่"). */
data class Place(val short: String, val full: String)

/** Position, speed, weather and place name for the screen. */
class Drive(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var weatherAt = 0L
    private var weatherLocation: Location? = null
    private var placeLocation: Location? = null
    private var placeLang: String? = null
    private var placeAttemptAt = 0L

    var hasPermission by mutableStateOf(false)
        private set
    /** The head unit's own location switch, separate from this app's permission. */
    private var switchedOn by mutableStateOf(true)
    val ready get() = hasPermission && switchedOn
    var location by mutableStateOf<Location?>(null)
        private set
    var weather by mutableStateOf<Weather?>(null)
        private set
    var place by mutableStateOf<Place?>(null)
        private set

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            // a coarse network fix must not replace a recent GPS one
            val old = location
            if (l.provider != LocationManager.GPS_PROVIDER && old?.provider == LocationManager.GPS_PROVIDER && ageMs(old) < 15_000) return
            location = l
        }
        override fun onProviderEnabled(provider: String) { switchedOn = LocationManagerCompat.isLocationEnabled(manager) }
        override fun onProviderDisabled(provider: String) { switchedOn = LocationManagerCompat.isLocationEnabled(manager) }
        @Suppress("OVERRIDE_DEPRECATION") // Android 9 crashes without it
        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    }

    @SuppressLint("MissingPermission") // checked first
    fun start() {
        switchedOn = LocationManagerCompat.isLocationEnabled(manager)
        hasPermission = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return
        manager.removeUpdates(listener)
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (p !in manager.allProviders) continue
            manager.getLastKnownLocation(p)?.let { l -> if (location.let { it == null || it.elapsedRealtimeNanos < l.elapsedRealtimeNanos }) location = l }
            manager.requestLocationUpdates(p, 500L, 0f, listener, Looper.getMainLooper())
        }
    }

    fun stop() = manager.removeUpdates(listener)

    /** Refreshes weather every 10 min, when moved >= 5 km, or immediately when [force] is true. */
    suspend fun refreshWeather(force: Boolean = false) {
        val l = location ?: return
        val now = SystemClock.elapsedRealtime()
        val movedFar = weatherLocation == null || l.distanceTo(weatherLocation!!) >= 5_000f
        if (!force && weather != null && !movedFar && now - weatherAt < 10 * 60_000) return
        val fresh = withContext(Dispatchers.IO) {
            val day = isDaylightNow(l.latitude, l.longitude)
            val fetched = runCatching { fetchMetarWeather(l.latitude, l.longitude, day) }.getOrNull()
                ?: runCatching { fetchWeather(l.latitude, l.longitude) }.getOrNull()
                ?: runCatching { fetchMetNorwayWeather(l.latitude, l.longitude, day) }.getOrNull()
            fetched?.forDaylight(day)
        }
        if (fresh != null) {
            weather = fresh
            weatherAt = now
            weatherLocation = Location(l)
        } else if (now - weatherAt > 3 * 60 * 60_000) {
            weather = null
        }
    }

    /** Updates [place] on first fix, language change, after moving >= 1.2 km, or when [force] is true. */
    suspend fun refreshPlace(lang: String, force: Boolean = false) {
        val l = location ?: return
        val now = SystemClock.elapsedRealtime()
        val prev = placeLocation
        val movedEnough = prev == null || l.distanceTo(prev) >= 1_200f
        val langChanged = placeLang != lang
        if (!force && place != null && !movedEnough && !langChanged) return
        if (!force && !langChanged && now - placeAttemptAt < 30_000 && place == null) return
        placeAttemptAt = now
        val fresh = withContext(Dispatchers.IO) {
            // Prefer Android Geocoder first (Google Maps exact Thai Tambon/Amphoe boundaries on head units with GMS)
            runCatching { fetchAndroidGeocoderPlace(context, l.latitude, l.longitude, lang) }.getOrNull()
                ?: runCatching { fetchNominatimPlace(l.latitude, l.longitude, lang) }.getOrNull()
                ?: runCatching { fetchBigDataCloudPlace(l.latitude, l.longitude, lang) }.getOrNull()
        }
        if (fresh != null) {
            place = fresh
            placeLocation = Location(l)
            placeLang = lang
        }
    }
}

fun ageMs(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

/** km/h, or null when there is no recent GPS reading. Tiny speeds are GPS noise while parked. */
fun speedKmh(metersPerSecond: Float, hasSpeed: Boolean, ageMs: Long): Int? = when {
    !hasSpeed || ageMs > 5_000 -> null
    metersPerSecond < 0.8f -> 0
    else -> (metersPerSecond * 3.6f).roundToInt()
}

private fun fetchMetarWeather(lat: Double, lon: Double, day: Boolean): Weather? {
    val d = 0.45 // ~50 km box around the car
    val url = "https://aviationweather.gov/api/data/metar?bbox=%.3f,%.3f,%.3f,%.3f&format=json"
        .format(Locale.US, lat - d, lon - d, lat + d, lon + d)
    return parseMetarWeather(httpGet(url), lat, lon, day)
}

private fun fetchWeather(lat: Double, lon: Double): Weather {
    // 3 decimals (~100 m) avoids mountain/valley mismatch in northern Thailand
    val url = "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,relative_humidity_2m,weather_code,is_day".format(Locale.US, lat, lon)
    return parseWeather(httpGet(url))
}

private fun fetchMetNorwayWeather(lat: Double, lon: Double, day: Boolean): Weather? {
    val url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.3f&lon=%.3f".format(Locale.US, lat, lon)
    return parseMetNorwayWeather(httpGet(url), day)
}

private fun fetchNominatimPlace(lat: Double, lon: Double, lang: String): Place? {
    val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.4f&lon=%.4f&zoom=13&accept-language=%s".format(Locale.US, lat, lon, lang)
    return parseNominatimPlace(httpGet(url))
}

private fun fetchBigDataCloudPlace(lat: Double, lon: Double, lang: String): Place? {
    val url = "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.4f&longitude=%.4f&localityLanguage=%s".format(Locale.US, lat, lon, lang)
    return parseBigDataCloudPlace(httpGet(url))
}

@Suppress("DEPRECATION")
private fun fetchAndroidGeocoderPlace(context: Context, lat: Double, lon: Double, lang: String): Place? {
    if (!Geocoder.isPresent()) return null
    val list = Geocoder(context, Locale.forLanguageTag(lang)).getFromLocation(lat, lon, 1) ?: return null
    val a = list.firstOrNull() ?: return null
    val sub = a.subLocality ?: a.locality
    val dist = a.subAdminArea ?: a.locality
    return buildPlace(sub, dist, a.adminArea)
}

/** Blocking. Throws on any failure, including an error status. */
fun httpGet(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", "CityLauncher/0.7.13 (Android Car Launcher)")
    c.connectTimeout = 8_000
    c.readTimeout = 15_000
    try {
        return c.inputStream.bufferedReader().readText()
    } finally {
        c.disconnect()
    }
}

private fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
    hypot((lat1 - lat2) * 111.2, (lon1 - lon2) * 111.2 * cos(Math.toRadians(lat1)))

/** Relative humidity (%) from air temperature and dew point (°C) via Magnus formula. */
fun humidityFromDewPoint(tempC: Double, dewC: Double): Int {
    val rh = 100.0 * exp((17.625 * dewC) / (243.04 + dewC)) / exp((17.625 * tempC) / (243.04 + tempC))
    return rh.roundToInt().coerceIn(0, 100)
}

/** Parses nearest recent METAR ground observation within ~45 km of ([lat], [lon]). */
fun parseMetarWeather(json: String, lat: Double, lon: Double, day: Boolean): Weather? {
    val arr = JSONArray(json)
    var best: JSONObject? = null
    var bestKm = 45.0
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        if (!o.has("temp") || o.isNull("temp")) continue
        val slat = o.optDouble("lat", Double.NaN)
        val slon = o.optDouble("lon", Double.NaN)
        val km = if (slat.isNaN() || slon.isNaN()) 0.0 else distanceKm(lat, lon, slat, slon)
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
    var overcastOrBroken = false
    if (clouds != null) {
        for (i in 0 until clouds.length()) {
            val cov = clouds.optJSONObject(i)?.optString("cover", "").orEmpty().uppercase(Locale.US)
            if (cov == "OVC" || cov == "BKN" || cov == "OVX") overcastOrBroken = true
        }
    }
    val textRes = when {
        "TS" in wx -> R.string.wx_storm
        "RA" in wx || "DZ" in wx || "SH" in wx -> R.string.wx_rain
        "SN" in wx -> R.string.wx_snow
        "FG" in wx || "BR" in wx || "HZ" in wx || "FU" in wx || visib < 3.0 -> R.string.wx_fog
        overcastOrBroken -> R.string.wx_cloudy
        else -> if (day) R.string.wx_clear else R.string.wx_clear_night
    }
    return Weather(temp.roundToInt(), textRes, humidity)
}

fun parseWeather(json: String): Weather {
    val o = JSONObject(json).getJSONObject("current")
    val humidity = if (o.has("relative_humidity_2m") && !o.isNull("relative_humidity_2m")) o.getDouble("relative_humidity_2m").roundToInt() else null
    return Weather(o.getDouble("temperature_2m").roundToInt(), weatherText(o.getInt("weather_code"), o.getInt("is_day") == 1), humidity)
}

fun parseMetNorwayWeather(json: String, day: Boolean): Weather? {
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
    return Weather(temp, textRes, humidity)
}

/** Strips common Thai & English administrative prefixes so place names stay crisp on a car dashboard. */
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

/** Builds a crisp [Place] from subdistrict, district, and province candidates. */
fun buildPlace(subdistrict: String?, district: String?, province: String?): Place? {
    val parts = listOfNotNull(cleanPlacePart(subdistrict), cleanPlacePart(district), cleanPlacePart(province))
        .fold(mutableListOf<String>()) { acc, p ->
            if (acc.none { it.equals(p, ignoreCase = true) }) acc.add(p)
            acc
        }
    if (parts.isEmpty()) return null
    val short = parts.first()
    val full = if (parts.size >= 2) "${parts[0]} · ${parts[1]}" else parts[0]
    return Place(short, full)
}

fun parseNominatimPlace(json: String): Place? {
    val a = JSONObject(json).optJSONObject("address") ?: return null
    fun firstOf(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> a.optString(k).trim().takeIf { it.isNotEmpty() } }
    // Prefer Tambon/municipality/suburb over small village/Moo Ban nodes
    val sub = firstOf("suburb", "municipality", "town", "quarter", "village", "neighbourhood", "hamlet")
    val dist = firstOf("city_district", "county", "city")
    val prov = firstOf("state", "province", "region")
    return buildPlace(sub, dist, prov)
}

fun parseBigDataCloudPlace(json: String): Place? {
    val o = JSONObject(json)
    fun opt(key: String) = o.optString(key).trim().takeIf { it.isNotEmpty() }
    val sub = opt("locality")
    val dist = opt("city")
    val prov = opt("principalSubdivision")
    return buildPlace(sub, dist, prov)
}

/** WMO weather codes as used by Open-Meteo. */
fun weatherText(code: Int, day: Boolean): Int = when (code) {
    0, 1 -> if (day) R.string.wx_clear else R.string.wx_clear_night
    2, 3 -> R.string.wx_cloudy
    45, 48 -> R.string.wx_fog
    in 51..67, in 80..82 -> R.string.wx_rain
    in 71..77, 85, 86 -> R.string.wx_snow
    in 95..99 -> R.string.wx_storm
    else -> R.string.wx_cloudy
}
