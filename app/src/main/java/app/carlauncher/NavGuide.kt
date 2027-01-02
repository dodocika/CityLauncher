package app.carlauncher

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

enum class TurnDir {
    STRAIGHT,
    LEFT,
    RIGHT,
    UTURN,
    ROUNDABOUT,
    UNKNOWN,
}

enum class TrafficLevel {
    FREE,
    MODERATE,
    HEAVY,
}

/** Live turn-by-turn guidance extracted from Google Maps' ongoing navigation notification. */
data class NavInfo(
    val primary: String,
    val secondary: String?,
    val eta: String?,
    val routeRef: String?,
    val roadNames: List<String> = emptyList(),
    val turnDistMeters: Double? = null,
    val turnDir: TurnDir = TurnDir.UNKNOWN,
    val roadBadgeLabel: String? = null,
    val icon: ImageBitmap?,
    val tintIcon: Boolean,
    val openIntent: PendingIntent?,
)

/** Shared reactive state updated by [MediaAccess] whenever Google Maps posts or clears navigation guidance. */
object NavState {
    private val main = Handler(Looper.getMainLooper())
    var current by mutableStateOf<NavInfo?>(null)
        private set

    fun update(info: NavInfo?) {
        if (Looper.myLooper() == Looper.getMainLooper()) current = info
        else main.post { current = info }
    }
}

val NAV_PACKAGES = setOf(
    "com.google.android.apps.maps",
    "com.waze",
)

private val IGNORED_NAV_LABELS = setOf(
    "ออกจากการนำทาง", "ออก", "ปิดเสียง", "เปิดเสียง", "หยุด",
    "exit navigation", "exit", "mute", "unmute", "stop", "google maps", "maps", "waze",
)

/** Extracts highway number (e.g. "21", "2016", "ลย.3011") from navigation text for single-road blue highlighting. */
fun extractRouteRef(vararg lines: String?): String? {
    val joined = lines.filterNotNull().joinToString(" ")
    val patterns = listOf(
        Regex("""(?:ถนนหมายเลข|ทางหลวงหมายเลข|ทางหลวงชนบท|ทางหลวง|ทล\.?|Highway|Route|Hwy\.?)\s*([ก-ฮ]{1,3}\.?\s*\d{3,4}|\d{1,4})""", RegexOption.IGNORE_CASE),
        Regex("""(?:อยู่บน|เข้าสู่|ถึง|on|onto)\s+(\d{1,4})(?:\s|$)""", RegexOption.IGNORE_CASE),
    )
    for (p in patterns) {
        p.find(joined)?.groupValues?.getOrNull(1)?.replace(" ", "")?.let { return it }
    }
    return null
}

/** Extracts distance to the next maneuver in meters from Thai/English Google Maps text (e.g. "400 ม." -> 400.0, "1.3 กม." -> 1300.0). */
fun extractTurnDistanceMeters(vararg lines: String?): Double? {
    val joined = lines.filterNotNull().joinToString(" ")
    val kmMatch = Regex("""(\d+(?:[.,]\d+)?)\s*(?:กม\.|กม(?![./])|กิโลเมตร|km\b)(?!\s*/)""", RegexOption.IGNORE_CASE).find(joined)
    if (kmMatch != null) {
        val v = kmMatch.groupValues[1].replace(',', '.').toDoubleOrNull()
        if (v != null && v > 0.0) return v * 1_000.0
    }
    val mMatch = Regex("""(\d+(?:[.,]\d+)?)\s*(?:ม\.|เมตร|\bm\b)""", RegexOption.IGNORE_CASE).find(joined)
    if (mMatch != null) {
        val v = mMatch.groupValues[1].replace(',', '.').toDoubleOrNull()
        if (v != null && v >= 0.0) return v
    }
    val miMatch = Regex("""(\d+(?:[.,]\d+)?)\s*(?:mi\b|miles?\b)""", RegexOption.IGNORE_CASE).find(joined)
    if (miMatch != null) {
        val v = miMatch.groupValues[1].replace(',', '.').toDoubleOrNull()
        if (v != null && v > 0.0) return v * 1_609.34
    }
    val ftMatch = Regex("""(\d+(?:[.,]\d+)?)\s*(?:ft\b|feet\b)""", RegexOption.IGNORE_CASE).find(joined)
    if (ftMatch != null) {
        val v = ftMatch.groupValues[1].replace(',', '.').toDoubleOrNull()
        if (v != null && v >= 0.0) return v * 0.3048
    }
    return null
}

/** Extracts maneuver turn direction from Thai/English navigation instruction text when present. */
fun extractTurnDirection(vararg lines: String?): TurnDir {
    val joined = lines.filterNotNull().joinToString(" ").lowercase()
    return when {
        "กลับรถ" in joined || "u-turn" in joined || "u turn" in joined -> TurnDir.UTURN
        "วงเวียน" in joined || "roundabout" in joined -> TurnDir.ROUNDABOUT
        listOf("เลี้ยวซ้าย", "เบี่ยงซ้าย", "ชิดซ้าย", "หักซ้าย", "turn left", "slight left", "sharp left", "keep left").any { it in joined } -> TurnDir.LEFT
        listOf("เลี้ยวขวา", "เบี่ยงขวา", "ชิดขวา", "หักขวา", "turn right", "slight right", "sharp right", "keep right").any { it in joined } -> TurnDir.RIGHT
        listOf("ตรงไป", "มุ่งหน้า", "continue", "straight", "head ").any { it in joined } -> TurnDir.STRAIGHT
        else -> TurnDir.UNKNOWN
    }
}

/**
 * Google Maps notifications often list multiple road aliases separated by " / " (e.g.
 * "ซอย9ถนนมะลวัลย์ / ถ. มลิวรรณ / ถ. มะลิวัลย์ / ถ. สายสีคิ้ว - เชียงคาน").
 * Keeps ONLY the single concise primary road name (matching Google Maps' own banner).
 */
fun cleanNavDisplayRoad(raw: String?): String? {
    val trimmed = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(Regex("""\s*/\s*"""))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (parts.size <= 1) return trimmed
    // Prefer an official highway number if present, otherwise use the first primary road name.
    val numbered = parts.firstOrNull { p ->
        Regex("""(?:ถนนหมายเลข|ทางหลวงหมายเลข|ทางหลวงชนบท|ทางหลวง|ทล\.?|Highway|Route)\s*[ก-ฮ]{0,3}\.?\s*\d{1,4}""", RegexOption.IGNORE_CASE)
            .containsMatchIn(p)
    }
    return numbered ?: parts.first()
}

/** Builds a short Google-Maps-style route callout badge (e.g. "ถนนหมายเลข 2016" or "ถนนมลิวรรณ"). */
fun extractRoadBadgeLabel(routeRef: String?, roadNames: List<String>, vararg lines: String?): String? {
    if (!routeRef.isNullOrBlank()) {
        val joined = lines.filterNotNull().joinToString(" ")
        val matched = Regex("""(?:ถนนหมายเลข|ทางหลวงหมายเลข|ทางหลวงชนบท|ทางหลวง|ทล\.?|Highway|Route)\s*[ก-ฮ]{0,3}\.?\s*${Regex.escape(routeRef)}""", RegexOption.IGNORE_CASE)
            .find(joined)?.value?.trim()?.replace(Regex("\\s+"), " ")
        return matched ?: "ถนนหมายเลข $routeRef"
    }
    val primaryRoad = cleanNavDisplayRoad(lines.lastOrNull { !it.isNullOrBlank() })
    if (!primaryRoad.isNullOrBlank()) {
        val cleaned = extractRoadNames(primaryRoad).firstOrNull()
        if (!cleaned.isNullOrBlank()) return cleaned
    }
    return roadNames.firstOrNull()
}

/** Computes implied average speed (km/h) from Google Maps' ETA string (e.g. "14 นาที · 5.4 กม." -> 23.1 km/h). */
fun parseEtaAvgSpeedKmh(eta: String?): Double? {
    if (eta.isNullOrBlank()) return null
    val distKm = run {
        val km = Regex("""(\d+(?:[.,]\d+)?)\s*(?:กม\.?|km\b)""", RegexOption.IGNORE_CASE).find(eta)
            ?.groupValues?.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
        if (km != null && km > 0.0) km
        else {
            val m = Regex("""(\d+(?:[.,]\d+)?)\s*(?:ม\.|เมตร|\bm\b)""", RegexOption.IGNORE_CASE).find(eta)
                ?.groupValues?.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
            if (m != null && m > 0.0) m / 1_000.0 else null
        }
    } ?: return null

    var minutes = 0.0
    Regex("""(\d+)\s*(?:ชม\.?|ชั่วโมง|hr|hrs|hour|hours)""", RegexOption.IGNORE_CASE).find(eta)
        ?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { minutes += it * 60.0 }
    Regex("""(\d+)\s*(?:นาที|min|mins|minute|minutes)""", RegexOption.IGNORE_CASE).find(eta)
        ?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { minutes += it }

    if (minutes <= 0.0) return null
    return distKm / (minutes / 60.0)
}

/** Formats remaining distance cleanly in Thai (e.g. "350 ม.", "2.4 กม."). */
fun formatThaiDistance(meters: Double): String = when {
    meters < 950.0 -> "${(kotlin.math.round(meters / 10.0).toInt() * 10).coerceAtLeast(10)} ม."
    meters < 10_000.0 -> String.format(java.util.Locale.US, "%.1f กม.", meters / 1_000.0)
    else -> "${kotlin.math.round(meters / 1_000.0).toInt()} กม."
}

/**
 * Splits a Google Maps ETA line (e.g. "2 ชม. 9 นาที · 102 กม. · จะมาถึง 17:37 น.")
 * into (topLine = duration & distance, bottomLine = arrival clock formatted as "จะถึงเวลา 17:37 น.").
 */
fun splitNavEta(eta: String?): Pair<String, String?>? {
    val clean = eta?.trim()?.replace(Regex("\\s+"), " ") ?: return null
    if (clean.isEmpty()) return null
    val parts = clean.split(Regex("""\s*[·•]\s*"""))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null

    val hasThai = clean.any { it in '\u0E00'..'\u0E7F' }
    val clockRegex = Regex("""\b\d{1,2}[:.]\d{2}(?:\s*(?:น\.|AM|PM|am|pm))?""")
    fun formatArrival(raw: String): String {
        val normalized = raw
            .replace("จะมาถึง", "จะถึงเวลา")
            .replace(Regex("""^ถึงเวลา\s*"""), "จะถึงเวลา ")
            .replace(Regex("""^ถึง\s+"""), "จะถึงเวลา ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if ("จะถึงเวลา" in normalized) {
            return if (hasThai && !normalized.endsWith("น.") && Regex("""\d{1,2}[:.]\d{2}$""").containsMatchIn(normalized)) {
                "$normalized น."
            } else normalized
        }
        val isClockOnly = clockRegex.containsMatchIn(normalized)
        return when {
            hasThai && isClockOnly -> {
                val withSuffix = if (normalized.endsWith("น.")) normalized else "$normalized น."
                "จะถึงเวลา $withSuffix"
            }
            !hasThai && isClockOnly && !normalized.startsWith("ETA", ignoreCase = true) && !normalized.startsWith("Arrive", ignoreCase = true) ->
                "ETA $normalized"
            else -> normalized
        }
    }

    if (parts.size == 1) {
        val single = parts.first()
        val isArrival = "จะมาถึง" in single || "จะถึง" in single || clockRegex.containsMatchIn(single)
        return (if (isArrival) formatArrival(single) else single) to null
    }

    val last = parts.last()
    val lastIsArrival = "จะมาถึง" in last || "จะถึง" in last || "ถึง " in last ||
        "eta" in last.lowercase() || "arrive" in last.lowercase() || clockRegex.containsMatchIn(last)
    return if (lastIsArrival) {
        parts.dropLast(1).joinToString(" · ") to formatArrival(last)
    } else {
        parts.joinToString(" · ") to null
    }
}

/**
 * Estimates traffic congestion along the active route using live GPS speed and Google Maps' ETA
 * average speed.
 */
fun estimateTrafficLevel(speedKmh: Int?, eta: String?): TrafficLevel {
    val etaAvg = parseEtaAvgSpeedKmh(eta)
    if (etaAvg != null && etaAvg < 16.0) return TrafficLevel.HEAVY
    if (speedKmh != null) {
        if (speedKmh <= 12 && (etaAvg == null || etaAvg < 34.0)) return TrafficLevel.HEAVY
        if (speedKmh <= 18 && etaAvg != null && etaAvg < 24.0) return TrafficLevel.HEAVY
        if (speedKmh in 13..28 && (etaAvg == null || etaAvg < 38.0)) return TrafficLevel.MODERATE
    }
    if (etaAvg != null && etaAvg < 28.0) return TrafficLevel.MODERATE
    return TrafficLevel.FREE
}

/** Extracts all candidate street names (including slash-separated aliases like "ถ. มลิวรรณ") for route matching. */
fun extractRoadNames(vararg lines: String?): List<String> {
    val segments = lines.filterNotNull()
        .flatMap { it.split(Regex("""\s*/\s*""")) }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val thai = Regex("""(?:ถนน|ถ\.|ซอย|ซ\.|ทางด่วน|ทางพิเศษ|สะพาน)\s*[^\n,·•()/]{2,40}""")
    val eng = Regex("""[A-Z][A-Za-z0-9'\- ]{1,30}\s+(?:Rd\.?|Road|St\.?|Street|Ave\.?|Avenue|Soi|Blvd\.?|Expressway|Bridge)""")
    val out = linkedSetOf<String>()
    for (seg in segments) {
        val raw = thai.find(seg)?.value ?: eng.find(seg)?.value ?: continue
        val cleaned = raw
            .replace(Regex("""\s+(?:เพื่อ|ไปยัง|มุ่งหน้า|ไปทาง|towards|toward|to)\b.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
            .replace(Regex("""\s+"""), " ")
        if (cleaned.length < 4) continue
        out += cleaned
        when {
            cleaned.startsWith("ถ.") -> {
                val rest = cleaned.removePrefix("ถ.").trim()
                if (rest.length >= 2) {
                    out += "ถนน$rest"
                    out += "ถนน $rest"
                    out += "ถ.$rest"
                }
            }
            cleaned.startsWith("ถนน") -> {
                val rest = cleaned.removePrefix("ถนน").trim()
                if (rest.length >= 2) {
                    out += "ถนน$rest"
                    out += "ถ.$rest"
                }
            }
            cleaned.startsWith("ซ.") -> {
                val rest = cleaned.removePrefix("ซ.").trim()
                if (rest.length >= 2) {
                    out += "ซอย$rest"
                    out += "ซอย $rest"
                    out += "ซ.$rest"
                }
            }
            cleaned.startsWith("ซอย") -> {
                val rest = cleaned.removePrefix("ซอย").trim()
                if (rest.length >= 2) {
                    out += "ซอย$rest"
                    out += "ซ.$rest"
                }
            }
        }
    }
    return out.toList()
}

/** Cleanly classifies raw text lines from a navigation notification into (primary, secondary, eta). */
fun parseNavLines(rawLines: List<String>, actionTitles: Set<String> = emptySet()): Triple<String, String?, String?>? {
    val skip = actionTitles.map { it.trim().lowercase() }.toSet() + IGNORED_NAV_LABELS
    val lines = rawLines
        .flatMap { it.split('\n') }
        .map { it.trim().replace(Regex("\\s+"), " ") }
        .filter { it.isNotEmpty() && it.lowercase() !in skip }
        .fold(mutableListOf<String>()) { acc, line ->
            if (acc.none { it.equals(line, ignoreCase = true) }) acc.add(line)
            acc
        }
    if (lines.isEmpty()) return null

    fun looksLikeEta(s: String): Boolean {
        val low = s.lowercase()
        val hasDot = "·" in s || "•" in s || " - " in s
        val hasTime = listOf("นาที", "ชม.", "min", "hr", "eta", "น.").any { it in low }
        val hasDist = listOf("กม.", "km", "mi").any { it in low }
        return (hasDot && (hasTime || hasDist)) || (hasTime && hasDist)
    }

    val eta = lines.lastOrNull { looksLikeEta(it) }
    val body = if (eta != null && lines.size > 1) lines.filterNot { it === eta } else lines
    val primary = body.firstOrNull() ?: return null
    val secondary = body.getOrNull(1)
    return Triple(primary, secondary, eta?.takeIf { it != primary && it != secondary })
}

/** Extracts turn-by-turn [NavInfo] from an ongoing navigation notification, prioritizing the expanded bigContentView maneuver arrow. */
fun extractNavInfo(context: Context, sbn: StatusBarNotification): NavInfo? {
    if (sbn.packageName !in NAV_PACKAGES) return null
    val n = sbn.notification ?: return null
    val ongoing = sbn.isOngoing || (n.flags and Notification.FLAG_ONGOING_EVENT) != 0 || n.category == Notification.CATEGORY_NAVIGATION
    if (!ongoing) return null

    val actionTitles = n.actions?.mapNotNull { it.title?.toString() }?.toSet().orEmpty()
    val (texts, turnBitmap) = extractNotificationTextsAndBitmap(context, sbn)
    val parsed = parseNavLines(texts, actionTitles) ?: return null
    val routeRef = extractRouteRef(parsed.first, parsed.second)
    val roadNames = if (routeRef == null) extractRoadNames(parsed.first, parsed.second) else emptyList()
    val turnDistMeters = extractTurnDistanceMeters(parsed.first, parsed.second)
    val turnDir = extractTurnDirection(parsed.first, parsed.second)
    val displayPrimary = cleanNavDisplayRoad(parsed.first) ?: parsed.first
    val displaySecondary = cleanNavDisplayRoad(parsed.second)
    val roadBadgeLabel = extractRoadBadgeLabel(routeRef, roadNames, displayPrimary, displaySecondary)
    val tint = turnBitmap?.hasTransparentCorners() == true
    return NavInfo(
        primary = displayPrimary,
        secondary = displaySecondary,
        eta = parsed.third,
        routeRef = routeRef,
        roadNames = roadNames,
        turnDistMeters = turnDistMeters,
        turnDir = turnDir,
        roadBadgeLabel = roadBadgeLabel,
        icon = turnBitmap?.asImageBitmap(),
        tintIcon = tint,
        openIntent = n.contentIntent,
    )
}

/** Extracts text lines from RemoteViews + standard Notification extras and optional large icon bitmap. */
internal fun extractNotificationTextsAndBitmap(context: Context, sbn: StatusBarNotification): Pair<List<String>, Bitmap?> {
    val n = sbn.notification
    val texts = mutableListOf<String>()
    var turnBitmap: Bitmap? = null

    // 1) Inspect RemoteViews first (bigContentView has the richest turn maneuver arrow & instruction lines)
    @Suppress("DEPRECATION")
    val rvList = listOfNotNull(n.bigContentView, n.contentView)
    if (rvList.isNotEmpty()) {
        val pkgCtx = runCatching { context.createPackageContext(sbn.packageName, 0) }.getOrDefault(context)
        for (rv in rvList) {
            val (rvTexts, rvBmp) = inspectRemoteViews(pkgCtx, rv)
            rvTexts.forEach { if (it !in texts) texts.add(it) }
            if (turnBitmap == null && rvBmp != null) turnBitmap = rvBmp
        }
    }

    // 2) Complement with standard Notification.extras & largeIcon
    val extras = n.extras
    if (extras != null) {
        for (key in listOf(
            Notification.EXTRA_TITLE_BIG,
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_INFO_TEXT,
        )) {
            extras.getCharSequence(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (it !in texts) texts.add(it)
            }
        }
    }
    if (turnBitmap == null) {
        turnBitmap = runCatching { n.getLargeIcon()?.loadDrawable(context)?.toSafeBitmap() }.getOrNull()
    }
    return texts to turnBitmap
}

private fun Bitmap.hasTransparentCorners(): Boolean {
    if (width < 4 || height < 4) return false
    val corners = intArrayOf(
        getPixel(0, 0),
        getPixel(width - 1, 0),
        getPixel(0, height - 1),
        getPixel(width - 1, height - 1),
    )
    return corners.all { (it ushr 24) < 30 }
}

private fun inspectRemoteViews(context: Context, rv: RemoteViews): Pair<List<String>, Bitmap?> {
    val texts = mutableListOf<String>()
    var bestBmp: Bitmap? = null
    var bestArea = 0
    runCatching {
        val root = rv.apply(context, FrameLayout(context))
        walkViews(root, texts) { bmp ->
            val area = bmp.width * bmp.height
            if (area > bestArea) {
                bestArea = area
                bestBmp = bmp
            }
        }
    }
    return texts to bestBmp
}

private fun walkViews(v: View, texts: MutableList<String>, onBitmap: (Bitmap) -> Unit) {
    if (v.visibility != View.VISIBLE) return
    when (v) {
        is TextView -> {
            val t = v.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && !v.isClickable) texts.add(t)
        }
        is ImageView -> {
            v.drawable?.let { d ->
                val w = d.intrinsicWidth
                val h = d.intrinsicHeight
                if (w >= 28 && h >= 28 && w <= 512 && h <= 512) {
                    d.toSafeBitmap()?.let(onBitmap)
                }
            }
        }
        is ViewGroup -> {
            for (i in 0 until v.childCount) walkViews(v.getChildAt(i), texts, onBitmap)
        }
    }
}

private fun Drawable.toSafeBitmap(): Bitmap? = runCatching {
    if (this is BitmapDrawable && bitmap != null && !bitmap.isRecycled) {
        return@runCatching bitmap.copy(Bitmap.Config.ARGB_8888, false)
    }
    val w = intrinsicWidth.coerceIn(48, 192)
    val h = intrinsicHeight.coerceIn(48, 192)
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
        val canvas = Canvas(bmp)
        setBounds(0, 0, w, h)
        draw(canvas)
    }
}.getOrNull()
