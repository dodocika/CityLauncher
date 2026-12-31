package app.carlauncher.lite

import android.content.Context
import android.location.Location
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class LiteCameraKind {
    SPEED,
    RED_LIGHT,
}

data class LiteSpeedCamera(
    val id: Long,
    val lat: Double,
    val lon: Double,
    val kind: LiteCameraKind,
    val maxSpeedKmh: Int?,
    val directionDeg: Double?,
    val roadName: String?,
)

data class LiteCameraAlert(
    val camera: LiteSpeedCamera,
    val distanceMeters: Double,
    val overspeed: Boolean,
    val isPreview: Boolean = false,
)

private const val LITE_CAMERA_FETCH_RADIUS_M = 40_000
private const val LITE_CAMERA_REFETCH_MOVE_M = 18_000.0
private const val LITE_CAMERA_CACHE_MAX_AGE_MS = 12 * 60 * 60 * 1000L
private const val LITE_CAMERA_CACHE_FILE = "lite_speed_cameras.json"

private val LITE_OVERPASS_ENDPOINTS = listOf(
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
)

fun formatLiteDistance(meters: Double, thai: Boolean): String {
    val m = meters.coerceAtLeast(0.0)
    return if (m >= 1000.0) {
        val km = m / 1000.0
        if (thai) String.format(Locale.US, "%.1f กม.", km) else String.format(Locale.US, "%.1f km", km)
    } else {
        val rounded = ((m / 10.0).roundToInt() * 10).coerceAtLeast(10)
        if (thai) "$rounded ม." else "$rounded m"
    }
}

fun parseLiteMaxSpeedKmh(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    val m = Regex("""(\d{2,3})""").find(raw) ?: return null
    val v = m.groupValues[1].toIntOrNull() ?: return null
    return v.takeIf { it in 20..160 }
}

fun parseLiteDirectionDeg(raw: String?): Double? {
    if (raw.isNullOrBlank()) return null
    val first = raw.split(';', ',', '/').firstOrNull()?.trim()?.uppercase(Locale.US) ?: return null
    first.toDoubleOrNull()?.let { deg -> return ((deg % 360.0) + 360.0) % 360.0 }
    return when (first) {
        "N" -> 0.0; "NNE" -> 22.5; "NE" -> 45.0; "ENE" -> 67.5
        "E" -> 90.0; "ESE" -> 112.5; "SE" -> 135.0; "SSE" -> 157.5
        "S" -> 180.0; "SSW" -> 202.5; "SW" -> 225.0; "WSW" -> 247.5
        "W" -> 270.0; "WNW" -> 292.5; "NW" -> 315.0; "NNW" -> 337.5
        else -> null
    }
}

fun parseLiteOverpassCameras(json: String): List<LiteSpeedCamera> = runCatching {
    val elements = JSONObject(json).optJSONArray("elements") ?: return emptyList()
    val seen = HashSet<Long>()
    val out = ArrayList<LiteSpeedCamera>(elements.length())
    for (i in 0 until elements.length()) {
        val el = elements.optJSONObject(i) ?: continue
        val id = el.optLong("id", 0L)
        if (id != 0L && !seen.add(id)) continue
        val lat = el.optDouble("lat", Double.NaN)
        val lon = el.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
        val tags = el.optJSONObject("tags")
        val enforcement = tags?.optString("enforcement", "")?.lowercase(Locale.US).orEmpty()
        val kind = if (enforcement == "traffic_signals") LiteCameraKind.RED_LIGHT else LiteCameraKind.SPEED
        val maxSpeed = parseLiteMaxSpeedKmh(
            tags?.optString("maxspeed")?.takeIf { it.isNotBlank() }
                ?: tags?.optString("maxspeed:forward")?.takeIf { it.isNotBlank() },
        )
        val dir = parseLiteDirectionDeg(
            tags?.optString("direction")?.takeIf { it.isNotBlank() }
                ?: tags?.optString("camera:direction")?.takeIf { it.isNotBlank() },
        )
        val roadName = tags?.optString("name:th")?.takeIf { it.isNotBlank() }
            ?: tags?.optString("name")?.takeIf { it.isNotBlank() }
            ?: tags?.optString("ref")?.takeIf { it.isNotBlank() }
        out += LiteSpeedCamera(id, lat, lon, kind, maxSpeed, dir, roadName)
    }
    out
}.getOrDefault(emptyList())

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

fun findLiteApproachingCamera(
    cameras: List<LiteSpeedCamera>,
    carLat: Double,
    carLon: Double,
    carBearingDeg: Float?,
    speedKmh: Int?,
    alertDistanceMeters: Int,
): LiteCameraAlert? {
    if (cameras.isEmpty()) return null
    val moving = (speedKmh ?: 0) >= 6 && carBearingDeg != null
    var bestCam: LiteSpeedCamera? = null
    var bestDist = Double.POSITIVE_INFINITY

    for (cam in cameras) {
        val d = approxMeters(carLat, carLon, cam.lat, cam.lon)
        if (d > alertDistanceMeters || d < 12.0) continue

        if (moving) {
            val brgToCam = bearingDeg(carLat, carLon, cam.lat, cam.lon)
            val delta = angleDiffDeg(carBearingDeg!!.toDouble(), brgToCam)
            val maxCone = if (d <= 90.0) 75.0 else 50.0
            if (delta > maxCone) continue
            val lateral = d * sin(Math.toRadians(delta))
            if (lateral > 95.0) continue

            val camDir = cam.directionDeg
            if (camDir != null && d > 110.0) {
                val alignSame = angleDiffDeg(carBearingDeg.toDouble(), camDir)
                val alignOpp = angleDiffDeg(carBearingDeg.toDouble(), (camDir + 180.0) % 360.0)
                if (minOf(alignSame, alignOpp) > 65.0) continue
            }
        } else {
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
    return LiteCameraAlert(chosen, bestDist, overspeed)
}

fun buildLiteThaiSpeech(alert: LiteCameraAlert): String {
    val cam = alert.camera
    val typeWord = if (cam.kind == LiteCameraKind.RED_LIGHT) "กล้องฝ่าไฟแดง" else "กล้องจับความเร็ว"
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

private suspend fun fetchNearbyLiteCameras(lat: Double, lon: Double): List<LiteSpeedCamera>? = withContext(Dispatchers.IO) {
    val query = String.format(
        Locale.US,
        "[out:json][timeout:12];(" +
            "node[\"highway\"=\"speed_camera\"](around:%d,%.5f,%.5f);" +
            "node[\"enforcement\"=\"maxspeed\"](around:%d,%.5f,%.5f);" +
            "node[\"enforcement\"=\"traffic_signals\"](around:%d,%.5f,%.5f);" +
            ");out body;",
        LITE_CAMERA_FETCH_RADIUS_M, lat, lon,
        LITE_CAMERA_FETCH_RADIUS_M, lat, lon,
        LITE_CAMERA_FETCH_RADIUS_M, lat, lon,
    )
    val encoded = URLEncoder.encode(query, "UTF-8")
    for (endpoint in LITE_OVERPASS_ENDPOINTS) {
        val result = runCatching {
            val conn = (URL("$endpoint?data=$encoded").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 14_000
                setRequestProperty("User-Agent", "CityLauncherLite/1.0 (Android)")
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseLiteOverpassCameras(body)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (result != null) return@withContext result
    }
    null
}

/**
 * Low-RAM audio player: ToneGenerator beeps use zero extra processes.
 * Android TextToSpeech is ONLY initialized lazily when user selects VOICE_AND_BEEP,
 * and shut down immediately if switched back to BEEP_ONLY or SILENT.
 */
private class LiteCameraAudio(private val appContext: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    fun playBeep(urgent: Boolean) {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, if (urgent) 95 else 80)
            val tone = if (urgent) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_PROP_BEEP2
            tg.startTone(tone, if (urgent) 340 else 200)
            mainHandler.postDelayed({ runCatching { tg.release() } }, 550L)
        }
    }

    fun speakLazy(text: String) {
        if (ttsReady && tts != null) {
            runCatching {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "lite_cam_${System.currentTimeMillis()}")
            }
            return
        }
        pendingSpeech = text
        if (tts != null) return
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = tts?.setLanguage(Locale.forLanguageTag("th-TH"))
                    ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                    if (!ttsReady) {
                        tts?.setLanguage(Locale.US)
                        ttsReady = true
                    }
                    tts?.setSpeechRate(1.05f)
                    pendingSpeech?.let { msg ->
                        pendingSpeech = null
                        runCatching {
                            tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "lite_cam_${System.currentTimeMillis()}")
                        }
                    }
                }
            }
        }
    }

    fun releaseTts() {
        pendingSpeech = null
        ttsReady = false
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}

class LiteSpeedCameraController(
    private val appContext: Context,
    private val onChanged: () -> Unit,
) {
    var cameras: List<LiteSpeedCamera> = emptyList()
        private set
    var activeAlert: LiteCameraAlert? = null
        private set
    var loading: Boolean = false
        private set
    val loadedCount: Int get() = cameras.size

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audio = LiteCameraAudio(appContext)
    private var fetchJob: Job? = null
    private var previewJob: Job? = null
    private var lastFetchLat: Double? = null
    private var lastFetchLon: Double? = null
    private var lastFetchMs: Long = 0L
    private val lastAlertedMs = HashMap<Long, Long>()
    private val lastUrgentBeepMs = HashMap<Long, Long>()

    init {
        scope.launch { loadCache() }
    }

    fun close() {
        scope.cancel()
        audio.releaseTts()
    }

    fun onSoundModeChanged(mode: LiteCameraSound) {
        if (mode != LiteCameraSound.VOICE_AND_BEEP) {
            audio.releaseTts()
        }
    }

    fun dismissPreview() {
        if (activeAlert?.isPreview == true) {
            previewJob?.cancel()
            activeAlert = null
            onChanged()
        }
    }

    fun triggerTestAlert(soundMode: LiteCameraSound) {
        previewJob?.cancel()
        val demo = LiteSpeedCamera(
            id = -999L,
            lat = 0.0,
            lon = 0.0,
            kind = LiteCameraKind.SPEED,
            maxSpeedKmh = 90,
            directionDeg = null,
            roadName = "ทางหลวงตัวอย่าง",
        )
        val alert = LiteCameraAlert(demo, distanceMeters = 450.0, overspeed = false, isPreview = true)
        activeAlert = alert
        onChanged()
        playAlertAudio(alert, soundMode, urgent = false)
        previewJob = scope.launch {
            delay(6_000L)
            if (activeAlert?.isPreview == true) {
                activeAlert = null
                onChanged()
            }
        }
    }

    fun onLocation(
        location: Location?,
        speedKmh: Int?,
        enabled: Boolean,
        alertDistMeters: Int,
        soundMode: LiteCameraSound,
    ) {
        if (!enabled) {
            if (activeAlert != null && activeAlert?.isPreview != true) {
                activeAlert = null
                onChanged()
            }
            return
        }
        if (location == null) return

        val now = System.currentTimeMillis()
        val movedFar = lastFetchLat == null || lastFetchLon == null ||
            approxMeters(lastFetchLat!!, lastFetchLon!!, location.latitude, location.longitude) > LITE_CAMERA_REFETCH_MOVE_M
        val stale = now - lastFetchMs > LITE_CAMERA_CACHE_MAX_AGE_MS
        if ((movedFar || stale) && fetchJob?.isActive != true) {
            fetchJob = scope.launch {
                loading = true
                onChanged()
                val fresh = fetchNearbyLiteCameras(location.latitude, location.longitude)
                loading = false
                if (fresh != null) {
                    cameras = fresh
                    lastFetchLat = location.latitude
                    lastFetchLon = location.longitude
                    lastFetchMs = System.currentTimeMillis()
                    saveCache(location.latitude, location.longitude, lastFetchMs, fresh)
                }
                onChanged()
            }
        }

        if (activeAlert?.isPreview == true) return

        val bearing = if (location.hasBearing() && location.speed > 1.5f) location.bearing else null
        val found = findLiteApproachingCamera(cameras, location.latitude, location.longitude, bearing, speedKmh, alertDistMeters)
        val changed = found?.camera?.id != activeAlert?.camera?.id ||
            found?.overspeed != activeAlert?.overspeed ||
            (found != null && activeAlert != null && abs(found.distanceMeters - activeAlert!!.distanceMeters) >= 10.0) ||
            (found == null) != (activeAlert == null)
        activeAlert = found
        if (changed) onChanged()

        if (found != null && soundMode != LiteCameraSound.SILENT) {
            val camId = found.camera.id
            val lastSpoken = lastAlertedMs[camId] ?: 0L
            if (now - lastSpoken > 90_000L) {
                lastAlertedMs[camId] = now
                playAlertAudio(found, soundMode, urgent = found.overspeed)
            } else if (found.overspeed && found.distanceMeters <= 300.0) {
                val lastBeep = lastUrgentBeepMs[camId] ?: 0L
                if (now - lastBeep > 5_000L) {
                    lastUrgentBeepMs[camId] = now
                    audio.playBeep(urgent = true)
                }
            }
        }
    }

    private fun playAlertAudio(alert: LiteCameraAlert, soundMode: LiteCameraSound, urgent: Boolean) {
        when (soundMode) {
            LiteCameraSound.SILENT -> Unit
            LiteCameraSound.BEEP_ONLY -> audio.playBeep(urgent)
            LiteCameraSound.VOICE_AND_BEEP -> {
                audio.playBeep(urgent)
                audio.speakLazy(buildLiteThaiSpeech(alert))
            }
        }
    }

    private suspend fun loadCache() = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(appContext.filesDir, LITE_CAMERA_CACHE_FILE)
            if (!f.exists()) return@runCatching
            val obj = JSONObject(f.readText())
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            val ts = obj.optLong("ts", 0L)
            val arr = obj.optJSONArray("items") ?: return@runCatching
            val list = ArrayList<LiteSpeedCamera>(arr.length())
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                list += LiteSpeedCamera(
                    id = c.optLong("id", 0L),
                    lat = c.optDouble("lat"),
                    lon = c.optDouble("lon"),
                    kind = if (c.optString("kind") == "RED_LIGHT") LiteCameraKind.RED_LIGHT else LiteCameraKind.SPEED,
                    maxSpeedKmh = if (c.has("max") && !c.isNull("max")) c.optInt("max") else null,
                    directionDeg = if (c.has("dir") && !c.isNull("dir")) c.optDouble("dir") else null,
                    roadName = c.optString("road").takeIf { it.isNotBlank() },
                )
            }
            withContext(Dispatchers.Main) {
                cameras = list
                if (!lat.isNaN() && !lon.isNaN()) {
                    lastFetchLat = lat
                    lastFetchLon = lon
                    lastFetchMs = ts
                }
                onChanged()
            }
        }
    }

    private suspend fun saveCache(lat: Double, lon: Double, ts: Long, list: List<LiteSpeedCamera>) = withContext(Dispatchers.IO) {
        runCatching {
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
            val root = JSONObject().apply {
                put("lat", lat)
                put("lon", lon)
                put("ts", ts)
                put("items", arr)
            }
            File(appContext.filesDir, LITE_CAMERA_CACHE_FILE).writeText(root.toString())
        }
    }
}
