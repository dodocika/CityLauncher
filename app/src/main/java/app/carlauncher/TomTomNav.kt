package app.carlauncher

import android.location.Location
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class TomTomDest(
    val name: String,
    val address: String?,
    val lat: Double,
    val lon: Double,
)

data class TomTomSearchHit(
    val dest: TomTomDest,
    val distMeters: Double?,
)

data class TomTomStep(
    val routeOffsetMeters: Int,
    val travelTimeSec: Int,
    val maneuver: String,
    val turnDir: TurnDir,
    val message: String,
    val street: String?,
    val roadNumber: String?,
    val lat: Double,
    val lon: Double,
)

data class TomTomRoute(
    val dest: TomTomDest,
    val points: List<GeoPt>,
    val cumDistMeters: DoubleArray,
    val totalMeters: Int,
    val totalSeconds: Int,
    val steps: List<TomTomStep>,
)

data class TomTomProgress(
    val snappedPoint: GeoPt,
    val trimmedPoints: List<GeoPt>,
    val traveledMeters: Double,
    val remainingMeters: Double,
    val remainingSeconds: Int,
    val offRouteMeters: Double,
    val arrived: Boolean,
    val nextStep: TomTomStep?,
    val distToNextStepMeters: Double,
)

data class ParsedMapShare(
    val lat: Double?,
    val lon: Double?,
    val label: String?,
    val url: String?,
    val query: String?,
)

private const val TOMTOM_UA = "CityLauncher/0.7.31 (Android)"

/** Maps TomTom maneuver strings to our unified TurnDir enum. */
fun mapTomTomManeuver(maneuver: String?): TurnDir {
    val m = maneuver?.uppercase(Locale.US).orEmpty()
    return when {
        "UTURN" in m -> TurnDir.UTURN
        "ROUNDABOUT" in m -> TurnDir.ROUNDABOUT
        "LEFT" in m -> TurnDir.LEFT
        "RIGHT" in m -> TurnDir.RIGHT
        m.isNotEmpty() -> TurnDir.STRAIGHT
        else -> TurnDir.UNKNOWN
    }
}

private fun isValidLatLon(lat: Double, lon: Double): Boolean =
    lat in -90.0..90.0 && lon in -180.0..180.0 && !(abs(lat) < 0.0001 && abs(lon) < 0.0001)

/** Extracts exact (lat, lon) coordinates from Google Maps / geo URIs or raw coordinate text. */
fun extractCoordsFromMapText(text: String): Pair<Double, Double>? {
    // 1) Google Maps exact pin data parameter (!3dLAT!4dLON) - use LAST match as it is the selected place pin
    val bangMatches = Regex("""!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)""").findAll(text).toList()
    for (m in bangMatches.asReversed()) {
        val lat = m.groupValues[1].toDoubleOrNull()
        val lon = m.groupValues[2].toDoubleOrNull()
        if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
    }
    // 2) Query parameters: ?q=lat,lon / &ll=lat,lon / &destination=lat,lon / &center=lat,lon
    Regex("""[?&](?:q|ll|destination|daddr|query|center)=(-?\d{1,2}\.\d+)(?:,|%2C)\s*(-?\d{1,3}\.\d+)""", RegexOption.IGNORE_CASE)
        .find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }
    // 3) Google Maps /search/lat,lon
    Regex("""/search/(-?\d{1,2}\.\d+)[,+%20]+(-?\d{1,3}\.\d+)""")
        .find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }
    // 4) Google Maps viewport /@lat,lon,zoom
    Regex("""/@(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)""")
        .find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }
    // 5) Android geo:lat,lon URI
    Regex("""geo:(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)""", RegexOption.IGNORE_CASE)
        .find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }
    // 6) Plain "lat, lon" string
    Regex("""^\s*(-?\d{1,2}\.\d{3,})\s*,\s*(-?\d{1,3}\.\d{3,})\s*$""")
        .find(text)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }
    return null
}

/** Extracts a readable place label from a Google Maps URL or geo URI when present. */
fun extractLabelFromMapUrl(url: String): String? {
    Regex("""/maps/place/([^/@?#]+)""").find(url)?.groupValues?.getOrNull(1)?.let { raw ->
        val decoded = runCatching { URLDecoder.decode(raw.replace('+', ' '), "UTF-8") }.getOrNull()?.trim()
        if (!decoded.isNullOrBlank() && extractCoordsFromMapText(decoded) == null) return decoded
    }
    Regex("""geo:[^?]*\?q=[^()]*\(([^)]+)\)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.getOrNull(1)?.let { raw ->
        val decoded = runCatching { URLDecoder.decode(raw.replace('+', ' '), "UTF-8") }.getOrNull()?.trim()
        if (!decoded.isNullOrBlank()) return decoded
    }
    Regex("""[?&](?:q|query)=([^&#]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.getOrNull(1)?.let { raw ->
        val decoded = runCatching { URLDecoder.decode(raw.replace('+', ' '), "UTF-8") }.getOrNull()?.trim()
        if (!decoded.isNullOrBlank() && extractCoordsFromMapText(decoded) == null) return decoded
    }
    return null
}

/** Parses raw shared text or URI from Google Maps (or clipboard) into coords, URL, and human label. */
fun parseGoogleMapsShare(raw: String, subject: String? = null): ParsedMapShare {
    val trimmed = raw.trim()
    val urlMatch = Regex("""https?://\S+""").find(trimmed)?.value?.trimEnd(',', '.', ')', ']')
    val directCoords = extractCoordsFromMapText(trimmed) ?: urlMatch?.let { extractCoordsFromMapText(it) }

    val nonUrlLines = trimmed.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("http://") && !it.startsWith("https://") && !it.startsWith("geo:", ignoreCase = true) }
        .filterNot { it.equals("Shared route", ignoreCase = true) || it.equals("เส้นทางที่แชร์", ignoreCase = true) }

    val urlLabel = urlMatch?.let { extractLabelFromMapUrl(it) } ?: extractLabelFromMapUrl(trimmed)
    val textLabel = subject?.trim()?.takeIf { it.isNotEmpty() }
        ?: nonUrlLines.firstOrNull()
        ?: urlLabel
    val fullQuery = nonUrlLines.take(2).joinToString(" ").ifBlank { urlLabel ?: subject?.trim() }

    return ParsedMapShare(
        lat = directCoords?.first,
        lon = directCoords?.second,
        label = textLabel,
        url = urlMatch,
        query = fullQuery?.takeIf { it.isNotBlank() },
    )
}

/** Follows Google Maps short links (maps.app.goo.gl / goo.gl/maps) to extract exact coordinates and place title. */
suspend fun resolveGoogleMapsShare(
    raw: String,
    subject: String?,
    apiKey: String,
    nearLat: Double?,
    nearLon: Double?,
): TomTomDest? = withContext(Dispatchers.IO) {
    val parsed = parseGoogleMapsShare(raw, subject)
    var lat = parsed.lat
    var lon = parsed.lon
    var label = parsed.label
    var query = parsed.query

    if ((lat == null || lon == null) && parsed.url != null) {
        var currentUrl = parsed.url
        for (hop in 0 until 8) {
            val conn = runCatching {
                (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", TOMTOM_UA)
                    setRequestProperty("Accept-Language", "th-TH,th;q=0.9,en;q=0.8")
                }
            }.getOrNull() ?: break
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: break
                    currentUrl = runCatching { URL(URL(currentUrl), loc).toString() }.getOrDefault(loc)
                    extractCoordsFromMapText(currentUrl)?.let { (la, lo) ->
                        lat = la
                        lon = lo
                    }
                    if (label.isNullOrBlank()) {
                        label = extractLabelFromMapUrl(currentUrl)
                    }
                    if (lat != null && lon != null) break
                } else {
                    if (code in 200..299 && (lat == null || lon == null)) {
                        val body = runCatching {
                            conn.inputStream.bufferedReader().use { r ->
                                val buf = CharArray(32_768)
                                val n = r.read(buf)
                                if (n > 0) String(buf, 0, n) else ""
                            }
                        }.getOrDefault("")
                        extractCoordsFromMapText(body)?.let { (la, lo) ->
                            lat = la
                            lon = lo
                        }
                        if (label.isNullOrBlank()) {
                            Regex("""property=["']og:title["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                                .find(body)?.groupValues?.getOrNull(1)
                                ?.replace(" · Google Maps", "")
                                ?.replace(" - Google Maps", "")
                                ?.trim()
                                ?.takeIf { it.isNotEmpty() && !it.equals("Google Maps", ignoreCase = true) }
                                ?.let { label = it }
                        }
                    }
                    break
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    if (lat != null && lon != null) {
        return@withContext TomTomDest(
            name = label?.takeIf { it.isNotBlank() } ?: "จุดหมายจาก Google Maps",
            address = null,
            lat = lat,
            lon = lon,
        )
    }

    // Fallback: if Google Maps only shared a place name (no coords), resolve via TomTom Fuzzy Search
    val fallbackQuery = query ?: label
    if (!fallbackQuery.isNullOrBlank() && buildTomTomTrafficTileUrl(apiKey, true) != null) {
        return@withContext searchTomTomPlaces(apiKey, fallbackQuery, nearLat, nearLon, limit = 1)
            .firstOrNull()?.dest
    }
    null
}

/** Searches Thai places/POIs/addresses via TomTom Fuzzy Search API v2 using the user's TomTom key. */
suspend fun searchTomTomPlaces(
    apiKey: String,
    query: String,
    nearLat: Double?,
    nearLon: Double?,
    limit: Int = 6,
): List<TomTomSearchHit> = withContext(Dispatchers.IO) {
    val cleanKey = apiKey.trim()
    val cleanQuery = query.trim()
    if (cleanKey.isEmpty() || cleanQuery.isEmpty()) return@withContext emptyList()

    val encodedQuery = URLEncoder.encode(cleanQuery, "UTF-8").replace("+", "%20")
    val encodedKey = URLEncoder.encode(cleanKey, "UTF-8")
    val bias = if (nearLat != null && nearLon != null) {
        String.format(Locale.US, "&lat=%.6f&lon=%.6f", nearLat, nearLon)
    } else ""
    val url = "https://api.tomtom.com/search/2/search/$encodedQuery.json?key=$encodedKey&language=th-TH&countrySet=TH&limit=$limit&typeahead=true$bias"

    val body = httpGetText(url) ?: return@withContext emptyList()
    parseTomTomSearchJson(body)
}

/** Parses TomTom Search v2 JSON payload into a clean list of place results. */
fun parseTomTomSearchJson(json: String): List<TomTomSearchHit> = runCatching {
    val root = JSONObject(json)
    val results = root.optJSONArray("results") ?: return emptyList()
    val out = ArrayList<TomTomSearchHit>(results.length())
    for (i in 0 until results.length()) {
        val item = results.optJSONObject(i) ?: continue
        val pos = item.optJSONObject("position") ?: continue
        val lat = pos.optDouble("lat", Double.NaN)
        val lon = pos.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN() || !isValidLatLon(lat, lon)) continue
        val poiName = item.optJSONObject("poi")?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        val freeform = item.optJSONObject("address")?.optString("freeformAddress")?.trim()?.takeIf { it.isNotEmpty() }
        val name = poiName ?: freeform ?: continue
        val address = if (poiName != null && freeform != null && freeform != poiName) freeform else null
        val dist = if (item.has("dist")) item.optDouble("dist", Double.NaN).takeIf { !it.isNaN() } else null
        out += TomTomSearchHit(TomTomDest(name, address, lat, lon), dist)
    }
    out
}.getOrDefault(emptyList())

/** Fetches a traffic-aware fastest driving route with Thai turn-by-turn guidance from TomTom Routing API v1. */
suspend fun fetchTomTomRoute(
    apiKey: String,
    originLat: Double,
    originLon: Double,
    dest: TomTomDest,
    headingDeg: Int? = null,
): TomTomRoute? = withContext(Dispatchers.IO) {
    val cleanKey = apiKey.trim()
    if (cleanKey.isEmpty()) return@withContext null
    val encodedKey = URLEncoder.encode(cleanKey, "UTF-8")
    val locPair = String.format(Locale.US, "%.6f,%.6f:%.6f,%.6f", originLat, originLon, dest.lat, dest.lon)
    val headingParam = headingDeg?.let { "&vehicleHeading=${((it % 360) + 360) % 360}" }.orEmpty()
    val url = "https://api.tomtom.com/routing/1/calculateRoute/$locPair/json?key=$encodedKey&traffic=true&travelMode=car&routeType=fastest&instructionsType=text&language=th-TH$headingParam"
    val body = httpGetText(url) ?: return@withContext null
    parseTomTomRouteJson(body, dest)
}

/** Parses TomTom Routing API v1 JSON response into a full polyline + cumulative distances + Thai guidance steps. */
fun parseTomTomRouteJson(json: String, dest: TomTomDest): TomTomRoute? = runCatching {
    val root = JSONObject(json)
    val route = root.optJSONArray("routes")?.optJSONObject(0) ?: return null
    val summary = route.optJSONObject("summary") ?: return null
    val totalMeters = summary.optInt("lengthInMeters", 0)
    val totalSeconds = summary.optInt("travelTimeInSeconds", 0)

    val legs = route.optJSONArray("legs") ?: return null
    val points = ArrayList<GeoPt>()
    for (li in 0 until legs.length()) {
        val ptsArr = legs.optJSONObject(li)?.optJSONArray("points") ?: continue
        for (pi in 0 until ptsArr.length()) {
            val pt = ptsArr.optJSONObject(pi) ?: continue
            val lat = pt.optDouble("latitude", Double.NaN)
            val lon = pt.optDouble("longitude", Double.NaN)
            if (!lat.isNaN() && !lon.isNaN()) {
                val geo = GeoPt(lat, lon)
                if (points.isEmpty() || points.last() != geo) points += geo
            }
        }
    }
    if (points.size < 2) return null

    val cum = DoubleArray(points.size)
    var acc = 0.0
    for (i in 1 until points.size) {
        acc += geoDistMeters(points[i - 1], points[i])
        cum[i] = acc
    }
    val effectiveTotal = if (totalMeters > 0) totalMeters else acc.roundToInt()

    val steps = ArrayList<TomTomStep>()
    val instrArr = route.optJSONObject("guidance")?.optJSONArray("instructions")
    if (instrArr != null) {
        for (i in 0 until instrArr.length()) {
            val obj = instrArr.optJSONObject(i) ?: continue
            val maneuver = obj.optString("maneuver", "")
            val offset = obj.optInt("routeOffsetInMeters", 0)
            val timeSec = obj.optInt("travelTimeInSeconds", 0)
            val message = obj.optString("message", "").trim()
            val street = obj.optString("street", "").trim().takeIf { it.isNotEmpty() }
            val roadNum = obj.optJSONArray("roadNumbers")?.optString(0)?.trim()?.takeIf { it.isNotEmpty() }
            val p = obj.optJSONObject("point")
            val lat = p?.optDouble("latitude", dest.lat) ?: dest.lat
            val lon = p?.optDouble("longitude", dest.lon) ?: dest.lon
            steps += TomTomStep(
                routeOffsetMeters = offset,
                travelTimeSec = timeSec,
                maneuver = maneuver,
                turnDir = mapTomTomManeuver(maneuver),
                message = message,
                street = street,
                roadNumber = roadNum,
                lat = lat,
                lon = lon,
            )
        }
    }

    TomTomRoute(
        dest = dest,
        points = points,
        cumDistMeters = cum,
        totalMeters = effectiveTotal,
        totalSeconds = totalSeconds,
        steps = steps,
    )
}.getOrNull()

private fun geoDistMeters(a: GeoPt, b: GeoPt): Double {
    val midLat = Math.toRadians((a.lat + b.lat) * 0.5)
    val dx = (b.lon - a.lon) * cos(midLat) * 111_320.0
    val dy = (b.lat - a.lat) * 111_320.0
    return hypot(dx, dy)
}

/** Projects live GPS onto the TomTom polyline, trims passed segments behind the car, and selects the next maneuver. */
fun computeTomTomProgress(route: TomTomRoute, carLat: Double, carLon: Double): TomTomProgress {
    val pts = route.points
    val cosLat = cos(Math.toRadians(carLat)).coerceAtLeast(0.1)
    var bestSeg = 0
    var bestT = 0.0
    var bestDist = Double.POSITIVE_INFINITY
    var bestPt = pts.first()

    for (i in 0 until pts.lastIndex) {
        val a = pts[i]
        val b = pts[i + 1]
        val ax = (a.lon - carLon) * cosLat * 111_320.0
        val ay = (a.lat - carLat) * 111_320.0
        val bx = (b.lon - carLon) * cosLat * 111_320.0
        val by = (b.lat - carLat) * 111_320.0
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq > 1e-6) (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
        val px = ax + t * dx
        val py = ay + t * dy
        val d = hypot(px, py)
        if (d < bestDist) {
            bestDist = d
            bestSeg = i
            bestT = t
            bestPt = GeoPt(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon))
        }
    }

    val segLen = geoDistMeters(pts[bestSeg], pts[bestSeg + 1])
    val traveled = (route.cumDistMeters[bestSeg] + bestT * segLen).coerceAtLeast(0.0)
    val polyTotal = route.cumDistMeters.last().coerceAtLeast(1.0)
    val remaining = (polyTotal - traveled).coerceAtLeast(0.0)
    val ratio = (remaining / polyTotal).coerceIn(0.0, 1.0)
    val remainingSec = (route.totalSeconds * ratio).roundToInt()

    // Keep route line starting cleanly under the car and continuing smoothly to destination
    val trimmed = ArrayList<GeoPt>(pts.size - bestSeg + 1)
    trimmed += bestPt
    for (i in (bestSeg + 1) until pts.size) {
        trimmed += pts[i]
    }

    val arrived = remaining <= 45.0 && geoDistMeters(GeoPt(carLat, carLon), GeoPt(route.dest.lat, route.dest.lon)) <= 70.0
    val nextStep = route.steps.firstOrNull { step ->
        !step.maneuver.equals("DEPART", ignoreCase = true) && step.routeOffsetMeters > traveled + 12.0
    } ?: route.steps.lastOrNull()
    val distToNext = if (nextStep != null) (nextStep.routeOffsetMeters - traveled).coerceAtLeast(0.0) else remaining

    return TomTomProgress(
        snappedPoint = bestPt,
        trimmedPoints = trimmed,
        traveledMeters = traveled,
        remainingMeters = remaining,
        remainingSeconds = remainingSec,
        offRouteMeters = bestDist,
        arrived = arrived,
        nextStep = nextStep,
        distToNextStepMeters = distToNext,
    )
}

/** Formats remaining distance cleanly in Thai (e.g. "350 ม.", "2.4 กม."). */
fun formatThaiDistance(meters: Double): String = when {
    meters < 950.0 -> "${((meters / 10.0).roundToInt() * 10).coerceAtLeast(10)} ม."
    meters < 10_000.0 -> String.format(Locale.US, "%.1f กม.", meters / 1_000.0)
    else -> "${(meters / 1_000.0).roundToInt()} กม."
}

/** Formats remaining duration + distance + arrival clock (e.g. "18 นาที · 12.4 กม. · ถึง 10:15"). */
fun formatThaiEta(remainingSeconds: Int, remainingMeters: Double, nowMs: Long = System.currentTimeMillis()): String {
    val totalMin = (remainingSeconds / 60.0).roundToInt().coerceAtLeast(1)
    val dur = when {
        totalMin >= 60 -> {
            val h = totalMin / 60
            val m = totalMin % 60
            if (m == 0) "$h ชม." else "$h ชม. $m นาที"
        }
        else -> "$totalMin นาที"
    }
    val dist = formatThaiDistance(remainingMeters)
    val arrival = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs + remainingSeconds * 1_000L))
    return "$dur · $dist · ถึง $arrival"
}

/** Converts active TomTom route progress into the unified NavInfo shown in the top NavBanner. */
fun buildTomTomNavInfo(route: TomTomRoute, progress: TomTomProgress, nowMs: Long = System.currentTimeMillis()): NavInfo {
    val step = progress.nextStep
    val isArrive = progress.arrived || step?.maneuver?.startsWith("ARRIVE", ignoreCase = true) == true
    val primary = if (progress.arrived) {
        "ถึงจุดหมายแล้ว"
    } else {
        formatThaiDistance(progress.distToNextStepMeters)
    }
    val secondary = when {
        progress.arrived -> route.dest.name
        !step?.message.isNullOrBlank() -> step!!.message
        !step?.street.isNullOrBlank() -> step!!.street
        isArrive -> route.dest.name
        else -> route.dest.name
    }
    val badge = when {
        !step?.roadNumber.isNullOrBlank() -> "ถนนหมายเลข ${step!!.roadNumber}"
        !step?.street.isNullOrBlank() -> cleanNavDisplayRoad(step!!.street)
        else -> route.dest.name
    }
    val eta = if (progress.arrived) route.dest.name else formatThaiEta(progress.remainingSeconds, progress.remainingMeters, nowMs)
    return NavInfo(
        primary = primary,
        secondary = secondary,
        eta = eta,
        routeRef = step?.roadNumber,
        roadNames = listOfNotNull(step?.street),
        turnDistMeters = progress.distToNextStepMeters,
        turnDir = step?.turnDir ?: TurnDir.STRAIGHT,
        roadBadgeLabel = badge,
        icon = null,
        tintIcon = true,
        openIntent = null,
    )
}

private fun httpGetText(url: String): String? = runCatching {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
        setRequestProperty("User-Agent", TOMTOM_UA)
        setRequestProperty("Accept", "application/json")
    }
    try {
        if (conn.responseCode !in 200..299) return null
        conn.inputStream.bufferedReader().use { it.readText() }
    } finally {
        conn.disconnect()
    }
}.getOrNull()

/** Reactive controller holding the active TomTom blue route and auto-rerouting state across the app. */
class TomTomNavController {
    var activeRoute by mutableStateOf<TomTomRoute?>(null)
        private set
    var progress by mutableStateOf<TomTomProgress?>(null)
        private set
    var pendingDest by mutableStateOf<TomTomDest?>(null)
        private set
    var loadingLabel by mutableStateOf<String?>(null)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var lastRouteCalcMs = 0L

    val isActive: Boolean get() = activeRoute != null || pendingDest != null || loadingLabel != null

    fun clearStatusMessage() {
        statusMessage = null
    }

    fun close() {
        scope.cancel()
    }

    fun stop() {
        job?.cancel()
        job = null
        activeRoute = null
        progress = null
        pendingDest = null
        loadingLabel = null
    }

    fun search(query: String, apiKey: String, near: Location?, onResults: (List<TomTomSearchHit>) -> Unit) {
        scope.launch {
            val hits = searchTomTomPlaces(apiKey, query, near?.latitude, near?.longitude, limit = 6)
            onResults(hits)
        }
    }

    fun startFromShare(rawText: String, subject: String?, apiKey: String, locationProvider: () -> Location?) {
        if (buildTomTomTrafficTileUrl(apiKey, true) == null) {
            statusMessage = "กรุณาใส่คีย์ TomTom ในตั้งค่าก่อนใช้งานเส้นนำทาง"
            return
        }
        job?.cancel()
        loadingLabel = "กำลังอ่านพิกัดจาก Google Maps..."
        job = scope.launch {
            val near = locationProvider()
            val dest = resolveGoogleMapsShare(rawText, subject, apiKey, near?.latitude, near?.longitude)
            if (dest == null) {
                loadingLabel = null
                statusMessage = "ไม่พบพิกัดสถานที่จากลิงก์ที่ส่งมา"
                return@launch
            }
            startTo(dest, apiKey, locationProvider())
        }
    }

    fun startTo(dest: TomTomDest, apiKey: String, location: Location?) {
        if (buildTomTomTrafficTileUrl(apiKey, true) == null) {
            statusMessage = "กรุณาใส่คีย์ TomTom ในตั้งค่าก่อนใช้งานเส้นนำทาง"
            return
        }
        if (location == null) {
            pendingDest = dest
            loadingLabel = "รอสัญญาณ GPS เพื่อนำทางไป ${dest.name}..."
            statusMessage = "รับจุดหมาย \"${dest.name}\" แล้ว — รอสัญญาณ GPS สักครู่"
            return
        }
        pendingDest = null
        job?.cancel()
        loadingLabel = "กำลังคำนวณเส้นทางไป ${dest.name}..."
        lastRouteCalcMs = System.currentTimeMillis()
        val heading = if (location.hasBearing() && location.speed > 2f) location.bearing.roundToInt() else null
        job = scope.launch {
            val route = fetchTomTomRoute(apiKey, location.latitude, location.longitude, dest, heading)
            loadingLabel = null
            if (route == null) {
                statusMessage = "คำนวณเส้นทาง TomTom ไม่สำเร็จ กรุณาลองใหม่"
                return@launch
            }
            activeRoute = route
            progress = computeTomTomProgress(route, location.latitude, location.longitude)
            statusMessage = "เริ่มนำทางไป ${dest.name} (${formatThaiDistance(route.totalMeters.toDouble())})"
        }
    }

    fun onLocation(location: Location?, apiKey: String) {
        if (location == null) return
        pendingDest?.let { dest ->
            if (job?.isActive != true) {
                startTo(dest, apiKey, location)
            }
            return
        }
        val route = activeRoute ?: return
        val nextProgress = computeTomTomProgress(route, location.latitude, location.longitude)
        progress = nextProgress

        // Auto-reroute if driver went > 75m off the blue line (throttled to >= 15s)
        val now = System.currentTimeMillis()
        if (!nextProgress.arrived && nextProgress.offRouteMeters > 75.0 && now - lastRouteCalcMs > 15_000L && job?.isActive != true) {
            lastRouteCalcMs = now
            val heading = if (location.hasBearing() && location.speed > 2f) location.bearing.roundToInt() else null
            job = scope.launch {
                val rerouted = fetchTomTomRoute(apiKey, location.latitude, location.longitude, route.dest, heading)
                if (rerouted != null && activeRoute != null) {
                    activeRoute = rerouted
                    progress = computeTomTomProgress(rerouted, location.latitude, location.longitude)
                }
            }
        }
    }
}
