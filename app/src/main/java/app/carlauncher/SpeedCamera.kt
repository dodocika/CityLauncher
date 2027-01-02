package app.carlauncher

import android.app.PendingIntent
import android.content.Context
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class CameraSource(val id: String) {
    BUILT_IN("builtin"),
    RADARBOT("radarbot"),
    OFF("off");

    companion object {
        fun fromId(id: String?): CameraSource = entries.firstOrNull { it.id == id } ?: BUILT_IN
    }
}

enum class CameraKind {
    SPEED,
    RED_LIGHT,
}

enum class CameraSoundMode(val id: String) {
    VOICE_AND_BEEP("voice_beep"),
    BEEP_ONLY("beep"),
    SILENT("silent");

    companion object {
        fun fromId(id: String?): CameraSoundMode = entries.firstOrNull { it.id == id } ?: VOICE_AND_BEEP
    }
}

data class SpeedCamera(
    val id: Long,
    val lat: Double,
    val lon: Double,
    val kind: CameraKind,
    val maxSpeedKmh: Int?,
    val directionDeg: Double?,
    val roadName: String?,
)

data class CameraAlert(
    val camera: SpeedCamera,
    val distanceMeters: Double,
    val overspeed: Boolean,
    val isPreview: Boolean = false,
    val sourceLabel: String? = null,
    val customTitle: String? = null,
)

/** Known Radarbot Android package IDs (Free, Pro, Gold). */
val RADARBOT_PACKAGES = setOf(
    "com.vialsoft.radarbot_free",
    "com.vialsoft.radarbot",
    "com.vialsoft.radarbot_gold",
)

/** Returns the installed Radarbot package name, or null if not installed. */
fun findInstalledRadarbotPackage(context: Context): String? {
    val pm = context.packageManager
    for (pkg in RADARBOT_PACKAGES) {
        if (runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess) return pkg
    }
    return null
}

/** Live speed-camera or hazard warning bridged from Radarbot's background notification. */
data class RadarbotAlert(
    val title: String,
    val detail: String?,
    val distanceMeters: Double?,
    val speedLimitKmh: Int?,
    val kind: CameraKind,
    val openIntent: PendingIntent?,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun toCameraAlert(currentKmh: Int?): CameraAlert {
        val overspeed = speedLimitKmh != null && currentKmh != null && currentKmh > speedLimitKmh + 3
        val cam = SpeedCamera(
            id = -700L,
            lat = 0.0,
            lon = 0.0,
            kind = kind,
            maxSpeedKmh = speedLimitKmh,
            directionDeg = null,
            roadName = detail,
        )
        return CameraAlert(
            camera = cam,
            distanceMeters = distanceMeters ?: 0.0,
            overspeed = overspeed,
            isPreview = false,
            sourceLabel = "Radarbot",
            customTitle = title,
        )
    }
}

/** Shared reactive state updated by [MediaAccess] whenever Radarbot posts or clears an alert. */
object RadarbotState {
    private val main = Handler(Looper.getMainLooper())
    var running by mutableStateOf(false)
        private set
    var alert by mutableStateOf<RadarbotAlert?>(null)
        private set

    fun update(running: Boolean, alert: RadarbotAlert?) {
        val apply = {
            this.running = running
            this.alert = alert
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else main.post(apply)
    }
}

private val RADARBOT_APP_NAMES = setOf(
    "radarbot", "radarbot free", "radarbot pro", "radarbot gold",
)

private val RADARBOT_IDLE_HINTS = listOf(
    "running in background", "working in background", "background mode", "background service",
    "searching for gps", "waiting for gps", "gps connected", "tap to open", "touch to open",
    "service running", "working properly", "driving mode",
    "ทำงานอยู่เบื้องหลัง", "ทำงานเบื้องหลัง", "โหมดพื้นหลัง", "กำลังค้นหาสัญญาณ", "รอสัญญาณ",
    "แตะเพื่อเปิด", "กดเพื่อเปิด", "เปิดใช้งานอยู่",
)

private val RADARBOT_ALERT_KEYWORDS = listOf(
    "กล้อง", "เรดาร์", "จับความเร็ว", "ฝ่าไฟแดง", "ไฟแดง", "ด่าน", "ตรวจจับ", "อุโมงค์", "จุดอันตราย", "ลดความเร็ว",
    "speed camera", "fixed camera", "mobile camera", "red light", "traffic light", "average speed",
    "radar", "camera", "police", "checkpoint", "tunnel", "danger", "hazard", "speed trap", "section",
)

private val RADARBOT_PROMO_HINTS = listOf(
    "go premium", "upgrade to premium", "get premium", "radarbot pro", "radarbot gold",
    "subscribe", "subscription", "unlock all", "free trial",
    "อัปเกรด", "สมัครพรีเมียม", "พรีเมียม", "ทดลองใช้ฟรี",
)

private val RADARBOT_REDLIGHT_KEYWORDS = listOf(
    "ฝ่าไฟแดง", "ไฟแดง", "red light", "red-light", "traffic light", "traffic signal",
)

/** Extracts a speed limit (20..160 km/h) from Radarbot notification text when explicitly tagged. */
fun parseRadarbotSpeedLimit(text: String): Int? {
    val patterns = listOf(
        Regex("""(\d{2,3})\s*(?:กม\.?/ชม\.?|(?:km/h|kmh|kph|mph)\b)""", RegexOption.IGNORE_CASE),
        Regex("""(?:จำกัดความเร็ว|จำกัด|ความเร็ว|limit|max)\s*[:.]?\s*(\d{2,3})\b""", RegexOption.IGNORE_CASE),
    )
    for (p in patterns) {
        val v = p.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (v != null && v in 20..160) return v
    }
    return null
}

/**
 * Parses text lines from a Radarbot notification into a live [RadarbotAlert], returning null
 * for idle background-service notifications, "Go Premium!" upsells, or unrelated status messages.
 */
fun parseRadarbotNotification(lines: List<String>, openIntent: PendingIntent? = null): RadarbotAlert? {
    val cleaned = lines
        .flatMap { it.split('\n') }
        .map { it.trim().replace(Regex("\\s+"), " ") }
        .filter { it.isNotEmpty() && it.lowercase(Locale.US) !in RADARBOT_APP_NAMES }
        .distinct()
    if (cleaned.isEmpty()) return null

    val joined = cleaned.joinToString(" ")
    val lower = joined.lowercase(Locale.US)
    if (RADARBOT_PROMO_HINTS.any { it in lower }) return null

    val hasAlertKeyword = RADARBOT_ALERT_KEYWORDS.any { it in lower }
    val distMeters = extractTurnDistanceMeters(*cleaned.toTypedArray())
    val limitKmh = parseRadarbotSpeedLimit(joined)

    // Ignore idle background-service status unless a real camera alert/distance/limit is present
    if (!hasAlertKeyword && distMeters == null && limitKmh == null) return null
    if (!hasAlertKeyword && RADARBOT_IDLE_HINTS.any { it in lower }) return null
    if (cleaned.all { line -> RADARBOT_IDLE_HINTS.any { it in line.lowercase(Locale.US) } }) return null

    val kind = if (RADARBOT_REDLIGHT_KEYWORDS.any { it in lower }) CameraKind.RED_LIGHT else CameraKind.SPEED
    val title = cleaned.first()
    val detail = cleaned.drop(1)
        .filterNot { line -> RADARBOT_IDLE_HINTS.any { it in line.lowercase(Locale.US) } }
        .joinToString(" · ")
        .ifBlank { null }

    return RadarbotAlert(
        title = title,
        detail = detail,
        distanceMeters = distMeters,
        speedLimitKmh = limitKmh,
        kind = kind,
        openIntent = openIntent,
    )
}

/** Reads a live Radarbot StatusBarNotification into a [RadarbotAlert] (null if idle/promo status). */
fun extractRadarbotNotification(context: Context, sbn: StatusBarNotification): RadarbotAlert? {
    val (texts, _) = extractNotificationTextsAndBitmap(context, sbn)
    return parseRadarbotNotification(texts, sbn.notification.contentIntent)
}

/**
 * Parses speed-camera files commonly shared in Thailand:
 * - iGO / Primo `SpeedCam.txt` (`X,Y,TYPE,SPEED,DIRTYPE,DIRECTION`)
 * - Garmin POI `.csv` (`lon,lat,"Speedcam@90"` or `lat,lon,speed,name`)
 * - Standard `.gpx` waypoints (`<wpt lat="..." lon="...">`)
 */
fun parseSpeedCameraFile(rawText: String): List<SpeedCamera> {
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return emptyList()
    val parsed = if ("<wpt" in trimmed.lowercase(Locale.US)) {
        parseGpxCameras(trimmed)
    } else {
        parseCsvOrIgoCameras(trimmed)
    }
    return deduplicateCameras(parsed, minSepMeters = 20.0)
}

private fun parseGpxCameras(xml: String): List<SpeedCamera> {
    val out = ArrayList<SpeedCamera>()
    val wptRegex = Regex(
        """<wpt\b([^>]*)>(.*?)</wpt>|<wpt\b([^>]*)/?>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    val latRegex = Regex("""\blat\s*=\s*["'](-?\d+(?:\.\d+)?)["']""", RegexOption.IGNORE_CASE)
    val lonRegex = Regex("""\blon\s*=\s*["'](-?\d+(?:\.\d+)?)["']""", RegexOption.IGNORE_CASE)
    fun tagText(body: String, tag: String): String? =
        Regex("""<$tag\b[^>]*>(.*?)</$tag>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(body)?.groupValues?.getOrNull(1)
            ?.replace(Regex("<!\\[CDATA\\[(.*?)]]>"), "$1")
            ?.replace(Regex("<[^>]+>"), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    for (m in wptRegex.findAll(xml)) {
        val attrs = m.groupValues[1].ifEmpty { m.groupValues[3] }
        val body = m.groupValues[2]
        val lat = latRegex.find(attrs)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: continue
        val lon = lonRegex.find(attrs)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: continue
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) continue

        val name = tagText(body, "name")
        val desc = tagText(body, "desc") ?: tagText(body, "cmt")
        val joined = listOfNotNull(name, desc).joinToString(" ")
        val lower = joined.lowercase(Locale.US)
        val kind = if (RADARBOT_REDLIGHT_KEYWORDS.any { it in lower }) CameraKind.RED_LIGHT else CameraKind.SPEED
        val speed = parseCameraSpeedFromText(joined) ?: tagText(body, "maxspeed")?.let(::parseOsmMaxSpeedKmh)
        val label = name?.take(48) ?: desc?.take(48)
        out += SpeedCamera(
            id = customCameraId(lat, lon),
            lat = lat,
            lon = lon,
            kind = kind,
            maxSpeedKmh = speed,
            directionDeg = null,
            roadName = label,
        )
    }
    return out
}

private fun parseCsvOrIgoCameras(text: String): List<SpeedCamera> {
    val out = ArrayList<SpeedCamera>()
    var headerLatIdx: Int? = null
    var headerLonIdx: Int? = null
    var headerTypeIdx: Int? = null
    var headerSpeedIdx: Int? = null
    var headerDirIdx: Int? = null
    var headerNameIdx: Int? = null
    var isIgoHeader = false

    for (rawLine in text.lineSequence()) {
        val line = rawLine.trim().removePrefix("\uFEFF")
        if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
        val cols = splitCsvRow(line)
        if (cols.size < 2) continue

        // Detect header row (iGO X,Y,TYPE,SPEED,DIRTYPE,DIRECTION or generic lat,lon,...)
        val c0 = cols[0].lowercase(Locale.US)
        val c1 = cols[1].lowercase(Locale.US)
        if (cols[0].toDoubleOrNull() == null || cols[1].toDoubleOrNull() == null) {
            if (c0 == "x" && c1 == "y") {
                isIgoHeader = true
                headerLonIdx = 0
                headerLatIdx = 1
                headerTypeIdx = cols.indexOfFirst { it.equals("type", true) }.takeIf { it >= 0 } ?: 2
                headerSpeedIdx = cols.indexOfFirst { it.equals("speed", true) }.takeIf { it >= 0 } ?: 3
                headerDirIdx = cols.indexOfFirst { it.equals("direction", true) }.takeIf { it >= 0 } ?: 5
            } else {
                cols.forEachIndexed { i, col ->
                    val lc = col.trim().lowercase(Locale.US)
                    when {
                        lc in setOf("lat", "latitude", "y") -> headerLatIdx = i
                        lc in setOf("lon", "lng", "long", "longitude", "x") -> headerLonIdx = i
                        lc in setOf("type", "kind", "category") -> headerTypeIdx = i
                        lc in setOf("speed", "maxspeed", "limit", "speed_limit") -> headerSpeedIdx = i
                        lc in setOf("dir", "direction", "bearing", "heading") -> headerDirIdx = i
                        lc in setOf("name", "road", "label", "desc", "description", "title") -> headerNameIdx = i
                    }
                }
            }
            continue
        }

        val firstNum = cols[0].toDoubleOrNull() ?: continue
        val secondNum = cols[1].toDoubleOrNull() ?: continue

        val lat: Double
        val lon: Double
        if (headerLatIdx != null && headerLonIdx != null) {
            lat = cols.getOrNull(headerLatIdx!!)?.toDoubleOrNull() ?: continue
            lon = cols.getOrNull(headerLonIdx!!)?.toDoubleOrNull() ?: continue
        } else {
            // Heuristic: Thailand/Asia & Garmin/iGO standard puts lon (~97..106) first and lat (~5..21) second
            val looksLonLat = (abs(firstNum) > 45.0 && abs(secondNum) <= 45.0) ||
                (cols.size >= 4 && cols[2].toIntOrNull() in 1..15 && cols[3].toIntOrNull() in 0..160 && abs(firstNum) > abs(secondNum))
            if (looksLonLat) {
                lon = firstNum
                lat = secondNum
            } else {
                lat = firstNum
                lon = secondNum
            }
        }
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) continue

        val isIgoRow = isIgoHeader || (headerLatIdx == null && cols.size >= 4 && cols[2].toIntOrNull() in 1..15 && cols[3].toIntOrNull() != null)
        val rawType = cols.getOrNull(headerTypeIdx ?: if (isIgoRow) 2 else -1)?.trim().orEmpty()
        val rawSpeed = cols.getOrNull(headerSpeedIdx ?: if (isIgoRow) 3 else -1)?.trim()
        val rawDir = cols.getOrNull(headerDirIdx ?: if (isIgoRow) 5 else -1)?.trim()
        val extraTexts = if (headerNameIdx != null) {
            listOfNotNull(cols.getOrNull(headerNameIdx!!))
        } else if (!isIgoRow && cols.size > 2) {
            cols.drop(2)
        } else {
            emptyList()
        }
        val extraJoined = extraTexts.joinToString(" ").trim()
        val lowerAll = "$rawType $extraJoined".lowercase(Locale.US)

        val igoTypeInt = rawType.toIntOrNull()
        val kind = when {
            igoTypeInt == 2 || igoTypeInt == 3 -> CameraKind.RED_LIGHT
            RADARBOT_REDLIGHT_KEYWORDS.any { it in lowerAll } -> CameraKind.RED_LIGHT
            else -> CameraKind.SPEED
        }
        val speed = parseOsmMaxSpeedKmh(rawSpeed)
            ?: parseCameraSpeedFromText(extraJoined)
            ?: extraTexts.firstNotNullOfOrNull { it.trim().toIntOrNull()?.takeIf { v -> v in 20..160 } }
        val dir = parseOsmDirectionDeg(rawDir)
        val roadName = extraTexts
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && it.toIntOrNull() == null }
            ?.take(48)

        out += SpeedCamera(
            id = customCameraId(lat, lon),
            lat = lat,
            lon = lon,
            kind = kind,
            maxSpeedKmh = speed,
            directionDeg = dir,
            roadName = roadName,
        )
    }
    return out
}

private fun splitCsvRow(line: String): List<String> {
    val out = ArrayList<String>()
    val cur = StringBuilder()
    var inQuotes = false
    for (ch in line) {
        when {
            ch == '"' -> inQuotes = !inQuotes
            ch == ',' && !inQuotes -> {
                out += cur.toString().trim()
                cur.setLength(0)
            }
            else -> cur.append(ch)
        }
    }
    out += cur.toString().trim()
    return out
}

/** Extracts speed limit from Garmin `@90`, `90 km/h`, `90 กม./ชม.`, or `Speed 80` labels. */
private fun parseCameraSpeedFromText(text: String): Int? {
    if (text.isBlank()) return null
    Regex("""@\s*(\d{2,3})\b""").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 20..160 }?.let { return it }
    parseRadarbotSpeedLimit(text)?.let { return it }
    return null
}

/** Deterministic negative ID for user-pinned / imported cameras so they never collide with positive OSM IDs. */
internal fun customCameraId(lat: Double, lon: Double): Long {
    val latE5 = (lat * 100_000.0).roundToInt().toLong()
    val lonE5 = (lon * 100_000.0).roundToInt().toLong()
    val mixed = ((latE5 + 9_000_000L) * 40_000_000L) + (lonE5 + 18_000_000L)
    return -(mixed.coerceAtLeast(1L) + 10_000L)
}

/** Deduplicates cameras within [minSepMeters], keeping earlier entries first (custom/imported beat OSM). */
internal fun deduplicateCameras(list: List<SpeedCamera>, minSepMeters: Double = 30.0): List<SpeedCamera> {
    if (list.size <= 1) return list
    val out = ArrayList<SpeedCamera>(list.size)
    // Grid bucket (~110m cells) keeps deduplication fast even for 5,000+ imported Thailand cameras
    val grid = HashMap<Long, MutableList<SpeedCamera>>()
    fun bucketKey(bx: Int, by: Int): Long = (bx.toLong() shl 32) or (by.toLong() and 0xFFFF_FFFFL)
    for (cam in list) {
        val bx = (cam.lat * 1000.0).toInt()
        val by = (cam.lon * 1000.0).toInt()
        var dup = false
        outer@ for (dx in -1..1) {
            for (dy in -1..1) {
                val cell = grid[bucketKey(bx + dx, by + dy)] ?: continue
                for (existing in cell) {
                    if (cameraDistMeters(cam.lat, cam.lon, existing.lat, existing.lon) < minSepMeters) {
                        dup = true
                        break@outer
                    }
                }
            }
        }
        if (!dup) {
            out += cam
            grid.getOrPut(bucketKey(bx, by)) { ArrayList(2) }.add(cam)
        }
    }
    return out
}

/** Merges custom/imported cameras (highest priority) with nearby OSM cameras without near-duplicates. */
internal fun mergeCameraDatabases(custom: List<SpeedCamera>, osm: List<SpeedCamera>): List<SpeedCamera> {
    if (custom.isEmpty()) return osm
    if (osm.isEmpty()) return custom
    return deduplicateCameras(custom + osm, minSepMeters = 35.0)
}

private const val CAMERA_FETCH_RADIUS_M = 40_000
private const val CAMERA_REFETCH_MOVE_M = 18_000.0
private const val CAMERA_CACHE_MAX_AGE_MS = 12 * 60 * 60 * 1000L
private const val CAMERA_CACHE_FILE = "speed_cameras_cache.json"

private val OVERPASS_ENDPOINTS = listOf(
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
)

/** Parses OSM maxspeed tags such as "90", "80 km/h", "120;100", or "TH:highway" safely into km/h. */
fun parseOsmMaxSpeedKmh(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    val m = Regex("""(\d{2,3})""").find(raw) ?: return null
    val v = m.groupValues[1].toIntOrNull() ?: return null
    return v.takeIf { it in 20..160 }
}

/** Parses OSM direction/camera:direction tags (degrees or compass abbreviations like N, NE, SSW). */
fun parseOsmDirectionDeg(raw: String?): Double? {
    if (raw.isNullOrBlank()) return null
    val first = raw.split(';', ',', '/').firstOrNull()?.trim()?.uppercase(Locale.US) ?: return null
    first.toDoubleOrNull()?.let { deg ->
        return ((deg % 360.0) + 360.0) % 360.0
    }
    return when (first) {
        "N" -> 0.0
        "NNE" -> 22.5
        "NE" -> 45.0
        "ENE" -> 67.5
        "E" -> 90.0
        "ESE" -> 112.5
        "SE" -> 135.0
        "SSE" -> 157.5
        "S" -> 180.0
        "SSW" -> 202.5
        "SW" -> 225.0
        "WSW" -> 247.5
        "W" -> 270.0
        "WNW" -> 292.5
        "NW" -> 315.0
        "NNW" -> 337.5
        else -> null
    }
}

/** Parses OpenStreetMap Overpass JSON response into deduplicated [SpeedCamera] items. */
fun parseOverpassCamerasJson(json: String): List<SpeedCamera> = runCatching {
    val root = JSONObject(json)
    val elements = root.optJSONArray("elements") ?: return emptyList()
    val seen = HashSet<Long>()
    val out = ArrayList<SpeedCamera>(elements.length())
    for (i in 0 until elements.length()) {
        val el = elements.optJSONObject(i) ?: continue
        val id = el.optLong("id", 0L)
        if (id != 0L && !seen.add(id)) continue
        val lat = el.optDouble("lat", Double.NaN)
        val lon = el.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
        val tags = el.optJSONObject("tags")
        val enforcement = tags?.optString("enforcement", "")?.lowercase(Locale.US).orEmpty()
        val kind = if (enforcement == "traffic_signals") CameraKind.RED_LIGHT else CameraKind.SPEED
        val maxSpeed = parseOsmMaxSpeedKmh(
            tags?.optString("maxspeed")?.takeIf { it.isNotBlank() }
                ?: tags?.optString("maxspeed:forward")?.takeIf { it.isNotBlank() },
        )
        val dir = parseOsmDirectionDeg(
            tags?.optString("direction")?.takeIf { it.isNotBlank() }
                ?: tags?.optString("camera:direction")?.takeIf { it.isNotBlank() },
        )
        val roadName = tags?.optString("name:th")?.takeIf { it.isNotBlank() }
            ?: tags?.optString("name")?.takeIf { it.isNotBlank() }
            ?: tags?.optString("ref")?.takeIf { it.isNotBlank() }
        out += SpeedCamera(id, lat, lon, kind, maxSpeed, dir, roadName)
    }
    out
}.getOrDefault(emptyList())

private fun cameraDistMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val midLat = Math.toRadians((lat1 + lat2) * 0.5)
    val dx = (lon2 - lon1) * cos(midLat) * 111_320.0
    val dy = (lat2 - lat1) * 111_320.0
    return hypot(dx, dy)
}

private fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val midLat = Math.toRadians((lat1 + lat2) * 0.5)
    val dx = (lon2 - lon1) * cos(midLat)
    val dy = lat2 - lat1
    val deg = Math.toDegrees(atan2(dx, dy))
    return ((deg % 360.0) + 360.0) % 360.0
}

private fun angleDiffDeg(a: Double, b: Double): Double {
    val d = abs(a - b) % 360.0
    return if (d > 180.0) 360.0 - d else d
}

/**
 * Finds the nearest speed or red-light camera ahead of the vehicle within [alertDistanceMeters].
 * Filters out cameras behind the car or on far parallel roads using heading cone + lateral offset.
 */
fun findApproachingCamera(
    cameras: List<SpeedCamera>,
    carLat: Double,
    carLon: Double,
    carBearingDeg: Float?,
    speedKmh: Int?,
    alertDistanceMeters: Int,
): CameraAlert? {
    if (cameras.isEmpty()) return null
    val moving = (speedKmh ?: 0) >= 6 && carBearingDeg != null
    var bestCam: SpeedCamera? = null
    var bestDist = Double.POSITIVE_INFINITY

    for (cam in cameras) {
        val d = cameraDistMeters(carLat, carLon, cam.lat, cam.lon)
        if (d > alertDistanceMeters || d < 12.0) continue

        if (moving) {
            val brgToCam = bearingDeg(carLat, carLon, cam.lat, cam.lon)
            val delta = angleDiffDeg(carBearingDeg!!.toDouble(), brgToCam)
            val maxCone = if (d <= 90.0) 75.0 else 50.0
            if (delta > maxCone) continue
            val lateral = d * sin(Math.toRadians(delta))
            if (lateral > 95.0) continue

            // If OSM tagged a perpendicular camera direction (cross-street camera), ignore when far
            val camDir = cam.directionDeg
            if (camDir != null && d > 110.0) {
                val alignSame = angleDiffDeg(carBearingDeg.toDouble(), camDir)
                val alignOpp = angleDiffDeg(carBearingDeg.toDouble(), (camDir + 180.0) % 360.0)
                if (minOf(alignSame, alignOpp) > 65.0) continue
            }
        } else {
            // Parked / slow: only show if very close (<= 250m)
            if (d > 250.0) continue
        }

        if (d < bestDist) {
            bestDist = d
            bestCam = cam
        }
    }

    val chosen = bestCam ?: return null
    val limit = chosen.maxSpeedKmh
    val overspeed = limit != null && speedKmh != null && speedKmh > limit + 3
    return CameraAlert(chosen, bestDist, overspeed)
}

/** Formats the spoken Thai TTS announcement for an approaching camera. */
fun buildThaiCameraSpeech(alert: CameraAlert): String {
    val cam = alert.camera
    val typeWord = if (cam.kind == CameraKind.RED_LIGHT) "กล้องฝ่าไฟแดง" else "กล้องจับความเร็ว"
    val distMeters = ((alert.distanceMeters / 50.0).roundToInt() * 50).coerceAtLeast(50)
    val distPart = if (distMeters >= 1000) {
        String.format(Locale.US, "%.1f กิโลเมตร", distMeters / 1000.0)
    } else {
        "$distMeters เมตร"
    }
    val limitPart = cam.maxSpeedKmh?.let { " จำกัดความเร็ว $it กิโลเมตรต่อชั่วโมง" }.orEmpty()
    return if (alert.overspeed) {
        "ระวัง $typeWord ข้างหน้า ระยะ $distPart$limitPart กรุณาลดความเร็ว"
    } else {
        "ข้างหน้า มี$typeWord ระยะ $distPart$limitPart"
    }
}

/** Queries OpenStreetMap Overpass API for speed & red-light cameras within 40 km of (lat, lon). */
suspend fun fetchNearbyCameras(lat: Double, lon: Double): List<SpeedCamera>? = withContext(Dispatchers.IO) {
    val query = String.format(
        Locale.US,
        "[out:json][timeout:12];(" +
            "node[\"highway\"=\"speed_camera\"](around:%d,%.5f,%.5f);" +
            "node[\"enforcement\"=\"maxspeed\"](around:%d,%.5f,%.5f);" +
            "node[\"enforcement\"=\"traffic_signals\"](around:%d,%.5f,%.5f);" +
            ");out body;",
        CAMERA_FETCH_RADIUS_M, lat, lon,
        CAMERA_FETCH_RADIUS_M, lat, lon,
        CAMERA_FETCH_RADIUS_M, lat, lon,
    )
    val encoded = URLEncoder.encode(query, "UTF-8")
    for (endpoint in OVERPASS_ENDPOINTS) {
        val result = runCatching {
            val conn = (URL("$endpoint?data=$encoded").openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "CityLauncher/0.7.32 (Android)")
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseOverpassCamerasJson(body)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (result != null) return@withContext result
    }
    null
}

/**
 * Synthesizes a crisp 16-bit mono PCM Radarbot-style radar tone that works reliably across all
 * Android 6–15 car head units without depending on device-specific ToneGenerator HAL support.
 */
internal fun synthesizeRadarBeepPcm(urgent: Boolean, sampleRate: Int = 22_050): ShortArray {
    val segments: List<Pair<Double, Int>> = if (urgent) {
        listOf(2093.0 to 95, 0.0 to 45, 2093.0 to 95, 0.0 to 45, 2349.0 to 130)
    } else {
        listOf(1480.0 to 110, 0.0 to 55, 1975.0 to 140)
    }
    val totalSamples = segments.sumOf { (_, ms) -> (sampleRate * ms) / 1000 }
    val out = ShortArray(totalSamples)
    val fadeSamples = ((sampleRate * 8) / 1000).coerceAtLeast(1)
    var cursor = 0
    for ((freqHz, ms) in segments) {
        val count = (sampleRate * ms) / 1000
        if (freqHz > 0.0) {
            val omega = 2.0 * Math.PI * freqHz / sampleRate
            for (i in 0 until count) {
                val env = when {
                    i < fadeSamples -> i.toDouble() / fadeSamples
                    i >= count - fadeSamples -> (count - 1 - i).toDouble() / fadeSamples
                    else -> 1.0
                }
                val raw = 0.85 * sin(omega * i) + 0.15 * sin(2.0 * omega * i)
                val sample = (raw * env * 28_000.0).roundToInt().coerceIn(-32_767, 32_767)
                if (cursor + i < out.size) out[cursor + i] = sample.toShort()
            }
        }
        cursor += count
    }
    return out
}

/**
 * Plays Radarbot-style PCM radar beeps and Thai TTS voice alerts over the navigation audio stream.
 * Initializes TextToSpeech lazily (never touches audio at app startup or Home press) and requests
 * transient ducking audio focus only while an alert is actively playing.
 */
private class CameraAudioPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val focusListener = AudioManager.OnAudioFocusChangeListener { }

    private val beepAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val speechAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private var tts: TextToSpeech? = null
    private var ttsInitializing = false
    private var ttsReady = false
    private var triedGoogleFallback = false
    private var pendingSpeech: String? = null
    private var focusRequestObj: Any? = null
    private var focusHeld = false
    private var scheduledSpeech: Runnable? = null
    private var scheduledFocusRelease: Runnable? = null

    fun playAlert(urgent: Boolean, speech: String?) {
        scheduledSpeech?.let { mainHandler.removeCallbacks(it) }
        scheduledSpeech = null
        requestDuckFocus(maxHoldMs = if (speech != null) 7_000L else 1_200L)

        if (speech != null) {
            ensureTts()
        }

        val sampleRate = 22_050
        val pcm = synthesizeRadarBeepPcm(urgent, sampleRate)
        val durationMs = ((pcm.size * 1000L) / sampleRate).coerceAtLeast(250L)

        Thread {
            playPcmBuffer(pcm, sampleRate, durationMs)
            if (speech == null) {
                mainHandler.postDelayed({ abandonDuckFocus() }, 120L)
            }
        }.start()

        if (speech != null) {
            val task = Runnable {
                scheduledSpeech = null
                speakInternal(speech)
            }
            scheduledSpeech = task
            mainHandler.postDelayed(task, durationMs + 45L)
        }
    }

    private fun playPcmBuffer(pcm: ShortArray, sampleRate: Int, durationMs: Long) {
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val byteLen = pcm.size * 2

        fun createTrack(attrs: AudioAttributes): AudioTrack? = runCatching {
            val t = AudioTrack(attrs, format, byteLen, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE)
            if (t.state == AudioTrack.STATE_INITIALIZED) t else {
                t.release()
                null
            }
        }.getOrNull()

        val fallbackAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val track = createTrack(beepAttrs) ?: createTrack(fallbackAttrs) ?: return
        try {
            track.write(pcm, 0, pcm.size)
            track.setVolume(1.0f)
            track.play()
            Thread.sleep(durationMs + 50L)
            runCatching { track.stop() }
        } catch (_: Throwable) {
        } finally {
            runCatching { track.release() }
        }
    }

    private fun ensureTts(enginePkg: String? = null) {
        if (ttsReady || ttsInitializing) return
        ttsInitializing = true
        runCatching {
            val listener = TextToSpeech.OnInitListener { status ->
                mainHandler.post { onTtsInit(status) }
            }
            tts = if (enginePkg != null) {
                TextToSpeech(appContext, listener, enginePkg)
            } else {
                TextToSpeech(appContext, listener)
            }
        }.onFailure {
            ttsInitializing = false
            ttsReady = false
        }
    }

    private fun onTtsInit(status: Int) {
        ttsInitializing = false
        if (status != TextToSpeech.SUCCESS) {
            runCatching { tts?.shutdown() }
            tts = null
            ttsReady = false
            if (!triedGoogleFallback) {
                triedGoogleFallback = true
                ensureTts("com.google.android.tts")
                return
            }
            pendingSpeech = null
            abandonDuckFocus()
            return
        }
        val engine = tts ?: return
        runCatching {
            engine.setAudioAttributes(speechAttrs)
            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        mainHandler.post { abandonDuckFocus() }
                    }
                    @Deprecated("Required by API < 23 UtteranceProgressListener")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post { abandonDuckFocus() }
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post { abandonDuckFocus() }
                    }
                },
            )
            val thRes = engine.setLanguage(Locale.forLanguageTag("th-TH"))
            if (thRes == TextToSpeech.LANG_MISSING_DATA || thRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                val defRes = engine.setLanguage(Locale.getDefault())
                if (defRes == TextToSpeech.LANG_MISSING_DATA || defRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.US)
                }
            }
            engine.setSpeechRate(1.05f)
            ttsReady = true
        }
        val queued = pendingSpeech
        if (queued != null && scheduledSpeech == null) {
            pendingSpeech = null
            speakInternal(queued)
        }
    }

    private fun speakInternal(text: String) {
        if (!ttsReady) {
            pendingSpeech = text
            ensureTts()
            return
        }
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val rc = runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "cam_alert_${System.currentTimeMillis()}")
        }.getOrNull()
        if (rc != TextToSpeech.SUCCESS) {
            abandonDuckFocus()
        }
    }

    private fun requestDuckFocus(maxHoldMs: Long) {
        scheduledFocusRelease?.let { mainHandler.removeCallbacks(it) }
        val releaseTask = Runnable { abandonDuckFocus() }
        scheduledFocusRelease = releaseTask
        mainHandler.postDelayed(releaseTask, maxHoldMs)

        if (focusHeld) return
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(speechAttrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                focusRequestObj = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                )
            }
            focusHeld = true
        }
    }

    private fun abandonDuckFocus() {
        scheduledFocusRelease?.let { mainHandler.removeCallbacks(it) }
        scheduledFocusRelease = null
        if (!focusHeld) return
        focusHeld = false
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (focusRequestObj as? AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
                focusRequestObj = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusListener)
            }
        }
    }

    fun release() {
        scheduledSpeech?.let { mainHandler.removeCallbacks(it) }
        scheduledSpeech = null
        pendingSpeech = null
        abandonDuckFocus()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
        ttsInitializing = false
    }
}

/** Reactive controller managing custom/imported offline cameras, OSM cache, real-time alerts, and test preview. */
class SpeedCameraController(private val appContext: Context) {
    var cameras by mutableStateOf<List<SpeedCamera>>(emptyList())
        private set
    var activeAlert by mutableStateOf<CameraAlert?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var loadedCount by mutableIntStateOf(0)
        private set
    var customCount by mutableIntStateOf(0)
        private set
    var osmCount by mutableIntStateOf(0)
        private set

    private var customCameras: List<SpeedCamera> = emptyList()
    private var osmCameras: List<SpeedCamera> = emptyList()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audio = CameraAudioPlayer(appContext)
    private var fetchJob: Job? = null
    private var previewJob: Job? = null
    private var lastFetchLat: Double? = null
    private var lastFetchLon: Double? = null
    private var lastFetchMs: Long = 0L
    private val lastAlertedMs = HashMap<Long, Long>()
    private val lastUrgentBeepMs = HashMap<Long, Long>()

    init {
        scope.launch {
            loadCustomCameras()
            loadCache()
        }
    }

    private fun rebuildMerged() {
        val merged = mergeCameraDatabases(customCameras, osmCameras)
        cameras = merged
        customCount = customCameras.size
        osmCount = osmCameras.size
        loadedCount = merged.size
    }

    fun close() {
        scope.cancel()
        audio.release()
    }

    fun dismissPreview() {
        if (activeAlert?.isPreview == true) {
            previewJob?.cancel()
            activeAlert = null
        }
    }

    /** Pins a speed or red-light camera at [location] immediately and persists it offline. */
    fun pinCameraHere(
        location: Location?,
        kind: CameraKind = CameraKind.SPEED,
        maxSpeedKmh: Int? = null,
        roadName: String? = null,
    ): Boolean {
        val loc = location ?: return false
        val id = customCameraId(loc.latitude, loc.longitude)
        val dir = if (loc.hasBearing() && loc.speed > 1.5f) loc.bearing.toDouble() else null
        val entry = SpeedCamera(
            id = id,
            lat = loc.latitude,
            lon = loc.longitude,
            kind = kind,
            maxSpeedKmh = maxSpeedKmh,
            directionDeg = dir,
            roadName = roadName?.takeIf { it.isNotBlank() },
        )
        // Put the newest pin first so it overrides any previous entry within 20m at the same spot
        customCameras = deduplicateCameras(listOf(entry) + customCameras, minSepMeters = 20.0)
        // Do not blast an alert for the camera the driver just pinned right now
        lastAlertedMs[id] = System.currentTimeMillis()
        rebuildMerged()
        val snapshot = customCameras
        scope.launch { saveCustomCameras(snapshot) }
        return true
    }

    /** Imports cameras from `.csv`, `.gpx`, or iGO `SpeedCam.txt` text; returns count of newly added points. */
    suspend fun importCamerasFromText(rawText: String): Int {
        val parsed = withContext(Dispatchers.Default) { parseSpeedCameraFile(rawText) }
        if (parsed.isEmpty()) return 0
        val before = customCameras.size
        val mergedCustom = withContext(Dispatchers.Default) {
            deduplicateCameras(customCameras + parsed, minSepMeters = 25.0)
        }
        customCameras = mergedCustom
        rebuildMerged()
        saveCustomCameras(mergedCustom)
        return (mergedCustom.size - before).coerceAtLeast(if (parsed.isNotEmpty() && before == 0) mergedCustom.size else 0)
    }

    /** Clears all user-pinned and imported cameras while keeping live OSM cameras intact. */
    fun clearCustomCameras() {
        customCameras = emptyList()
        rebuildMerged()
        scope.launch(Dispatchers.IO) {
            runCatching { File(appContext.filesDir, CUSTOM_CAMERA_FILE).delete() }
        }
    }

    /** Triggers a 6-second sample Radarbot alert + audio so the user can test right from Settings. */
    fun triggerTestAlert(soundMode: CameraSoundMode) {
        previewJob?.cancel()
        val demoCam = SpeedCamera(
            id = -999L,
            lat = 0.0,
            lon = 0.0,
            kind = CameraKind.SPEED,
            maxSpeedKmh = 90,
            directionDeg = null,
            roadName = "ทางหลวงตัวอย่าง",
        )
        val demoAlert = CameraAlert(demoCam, distanceMeters = 450.0, overspeed = false, isPreview = true)
        activeAlert = demoAlert
        playAlertAudio(demoAlert, soundMode, urgent = false)
        previewJob = scope.launch {
            delay(6_000L)
            if (activeAlert?.isPreview == true) activeAlert = null
        }
    }

    fun onLocation(
        location: Location?,
        speedKmh: Int?,
        enabled: Boolean,
        alertDistMeters: Int,
        soundMode: CameraSoundMode,
    ) {
        if (!enabled) {
            if (activeAlert?.isPreview != true) activeAlert = null
            return
        }
        if (location == null) return

        // Refresh local 40 km OSM camera cache when moved > 18 km or cache expired
        val now = System.currentTimeMillis()
        val movedFar = lastFetchLat == null || lastFetchLon == null ||
            cameraDistMeters(lastFetchLat!!, lastFetchLon!!, location.latitude, location.longitude) > CAMERA_REFETCH_MOVE_M
        val stale = now - lastFetchMs > CAMERA_CACHE_MAX_AGE_MS
        if ((movedFar || stale) && fetchJob?.isActive != true) {
            fetchJob = scope.launch {
                loading = true
                val fresh = fetchNearbyCameras(location.latitude, location.longitude)
                loading = false
                if (fresh != null) {
                    osmCameras = fresh
                    lastFetchLat = location.latitude
                    lastFetchLon = location.longitude
                    lastFetchMs = System.currentTimeMillis()
                    rebuildMerged()
                    saveCache(location.latitude, location.longitude, lastFetchMs, fresh)
                }
            }
        }

        if (activeAlert?.isPreview == true) return

        val bearing = if (location.hasBearing() && location.speed > 1.5f) location.bearing else null
        val found = findApproachingCamera(cameras, location.latitude, location.longitude, bearing, speedKmh, alertDistMeters)
        activeAlert = found

        if (found != null && soundMode != CameraSoundMode.SILENT) {
            val camId = found.camera.id
            val lastSpoken = lastAlertedMs[camId] ?: 0L
            if (now - lastSpoken > 90_000L) {
                lastAlertedMs[camId] = now
                playAlertAudio(found, soundMode, urgent = found.overspeed)
            } else if (found.overspeed && found.distanceMeters <= 300.0) {
                val lastBeep = lastUrgentBeepMs[camId] ?: 0L
                if (now - lastBeep > 5_000L) {
                    lastUrgentBeepMs[camId] = now
                    audio.playAlert(urgent = true, speech = null)
                }
            }
        }
    }

    private fun playAlertAudio(alert: CameraAlert, soundMode: CameraSoundMode, urgent: Boolean) {
        when (soundMode) {
            CameraSoundMode.SILENT -> Unit
            CameraSoundMode.BEEP_ONLY -> audio.playAlert(urgent = urgent, speech = null)
            CameraSoundMode.VOICE_AND_BEEP -> audio.playAlert(urgent = urgent, speech = buildThaiCameraSpeech(alert))
        }
    }

    private fun parseCameraItemsJson(arr: JSONArray): List<SpeedCamera> {
        val list = ArrayList<SpeedCamera>(arr.length())
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            list += SpeedCamera(
                id = c.optLong("id", 0L),
                lat = c.optDouble("lat"),
                lon = c.optDouble("lon"),
                kind = if (c.optString("kind") == "RED_LIGHT") CameraKind.RED_LIGHT else CameraKind.SPEED,
                maxSpeedKmh = if (c.has("max") && !c.isNull("max")) c.optInt("max") else null,
                directionDeg = if (c.has("dir") && !c.isNull("dir")) c.optDouble("dir") else null,
                roadName = c.optString("road").takeIf { it.isNotBlank() },
            )
        }
        return list
    }

    private fun serializeCameraItemsJson(list: List<SpeedCamera>): JSONArray {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("lat", c.lat)
                    put("lon", c.lon)
                    put("kind", c.kind.name)
                    c.maxSpeedKmh?.let { put("max", it) }
                    c.directionDeg?.let { put("dir", it) }
                    c.roadName?.let { put("road", it) }
                },
            )
        }
        return arr
    }

    private suspend fun loadCustomCameras() = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(appContext.filesDir, CUSTOM_CAMERA_FILE)
            if (!f.exists()) return@runCatching
            val obj = JSONObject(f.readText())
            val arr = obj.optJSONArray("items") ?: return@runCatching
            val list = parseCameraItemsJson(arr)
            withContext(Dispatchers.Main) {
                customCameras = list
                rebuildMerged()
            }
        }
    }

    private suspend fun saveCustomCameras(list: List<SpeedCamera>) = withContext(Dispatchers.IO) {
        runCatching {
            val root = JSONObject().apply {
                put("items", serializeCameraItemsJson(list))
            }
            File(appContext.filesDir, CUSTOM_CAMERA_FILE).writeText(root.toString())
        }
    }

    private suspend fun loadCache() = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(appContext.filesDir, CAMERA_CACHE_FILE)
            if (!f.exists()) return@runCatching
            val obj = JSONObject(f.readText())
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            val ts = obj.optLong("ts", 0L)
            val arr = obj.optJSONArray("items") ?: return@runCatching
            val list = parseCameraItemsJson(arr)
            withContext(Dispatchers.Main) {
                osmCameras = list
                if (!lat.isNaN() && !lon.isNaN()) {
                    lastFetchLat = lat
                    lastFetchLon = lon
                    lastFetchMs = ts
                }
                rebuildMerged()
            }
        }
    }

    private suspend fun saveCache(lat: Double, lon: Double, ts: Long, list: List<SpeedCamera>) = withContext(Dispatchers.IO) {
        runCatching {
            val root = JSONObject().apply {
                put("lat", lat)
                put("lon", lon)
                put("ts", ts)
                put("items", serializeCameraItemsJson(list))
            }
            File(appContext.filesDir, CAMERA_CACHE_FILE).writeText(root.toString())
        }
    }

    private companion object {
        const val CUSTOM_CAMERA_FILE = "custom_speed_cameras.json"
    }
}
