package app.carlauncher.lite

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
import java.util.concurrent.CopyOnWriteArrayList

enum class LiteTurnDir {
    STRAIGHT,
    LEFT,
    RIGHT,
    UTURN,
    ROUNDABOUT,
    UNKNOWN,
}

data class LiteNavInfo(
    val primary: String,
    val secondary: String?,
    val eta: String?,
    val turnDir: LiteTurnDir,
    val roadBadge: String?,
    val icon: Bitmap?,
    val tintIcon: Boolean,
    val openIntent: PendingIntent?,
)

object LiteNavState {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    var current: LiteNavInfo? = null
        private set

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun update(info: LiteNavInfo?) {
        val run = Runnable {
            current = info
            listeners.forEach { it() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }
}

val LITE_NAV_PACKAGES = setOf(
    "com.google.android.apps.maps",
    "com.waze",
)

private val IGNORED_NAV_LABELS = setOf(
    "ออกจากการนำทาง", "ออก", "ปิดเสียง", "เปิดเสียง", "หยุด",
    "exit navigation", "exit", "mute", "unmute", "stop", "google maps", "maps", "waze",
)

fun extractLiteTurnDirection(vararg lines: String?): LiteTurnDir {
    val joined = lines.filterNotNull().joinToString(" ").lowercase()
    return when {
        "กลับรถ" in joined || "u-turn" in joined || "u turn" in joined -> LiteTurnDir.UTURN
        "วงเวียน" in joined || "roundabout" in joined -> LiteTurnDir.ROUNDABOUT
        listOf("เลี้ยวซ้าย", "เบี่ยงซ้าย", "ชิดซ้าย", "หักซ้าย", "turn left", "slight left", "sharp left", "keep left").any { it in joined } -> LiteTurnDir.LEFT
        listOf("เลี้ยวขวา", "เบี่ยงขวา", "ชิดขวา", "หักขวา", "turn right", "slight right", "sharp right", "keep right").any { it in joined } -> LiteTurnDir.RIGHT
        listOf("ตรงไป", "มุ่งหน้า", "continue", "straight", "head ").any { it in joined } -> LiteTurnDir.STRAIGHT
        else -> LiteTurnDir.UNKNOWN
    }
}

fun cleanNavDisplayRoad(raw: String?): String? {
    val trimmed = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(Regex("""\s*/\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size <= 1) return trimmed
    val numbered = parts.firstOrNull { p ->
        Regex("""(?:ถนนหมายเลข|ทางหลวงหมายเลข|ทางหลวงชนบท|ทางหลวง|ทล\.?|Highway|Route)\s*[ก-ฮ]{0,3}\.?\s*\d{1,4}""", RegexOption.IGNORE_CASE)
            .containsMatchIn(p)
    }
    return numbered ?: parts.first()
}

fun extractLiteRouteBadge(vararg lines: String?): String? {
    val joined = lines.filterNotNull().joinToString(" ")
    val m = Regex("""(?:ถนนหมายเลข|ทางหลวงหมายเลข|ทางหลวงชนบท|ทางหลวง|ทล\.?|Highway|Route|Hwy\.?)\s*([ก-ฮ]{1,3}\.?\s*\d{3,4}|\d{1,4})""", RegexOption.IGNORE_CASE)
        .find(joined)
    if (m != null) return m.value.trim().replace(Regex("\\s+"), " ")
    return null
}

fun parseLiteNavLines(rawLines: List<String>, actionTitles: Set<String> = emptySet()): Triple<String, String?, String?>? {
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

fun extractLiteNavInfo(context: Context, sbn: StatusBarNotification): LiteNavInfo? {
    if (sbn.packageName !in LITE_NAV_PACKAGES) return null
    val n = sbn.notification ?: return null
    val ongoing = sbn.isOngoing || (n.flags and Notification.FLAG_ONGOING_EVENT) != 0 || n.category == Notification.CATEGORY_NAVIGATION
    if (!ongoing) return null

    val actionTitles = n.actions?.mapNotNull { it.title?.toString() }?.toSet().orEmpty()
    val texts = mutableListOf<String>()
    var turnBitmap: Bitmap? = null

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
        turnBitmap = runCatching { n.getLargeIcon()?.loadDrawable(context)?.toCompactBitmap(96) }.getOrNull()
    }

    val parsed = parseLiteNavLines(texts, actionTitles) ?: return null
    val primary = cleanNavDisplayRoad(parsed.first) ?: parsed.first
    val secondary = cleanNavDisplayRoad(parsed.second)
    val turnDir = extractLiteTurnDirection(parsed.first, parsed.second)
    val roadBadge = extractLiteRouteBadge(primary, secondary)
    val tint = turnBitmap?.hasTransparentCorners() == true
    return LiteNavInfo(
        primary = primary,
        secondary = secondary,
        eta = parsed.third,
        turnDir = turnDir,
        roadBadge = roadBadge,
        icon = turnBitmap,
        tintIcon = tint,
        openIntent = n.contentIntent,
    )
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
                if (w in 24..512 && h in 24..512) {
                    d.toCompactBitmap(96)?.let(onBitmap)
                }
            }
        }
        is ViewGroup -> {
            for (i in 0 until v.childCount) walkViews(v.getChildAt(i), texts, onBitmap)
        }
    }
}

private fun Drawable.toCompactBitmap(maxPx: Int): Bitmap? = runCatching {
    if (this is BitmapDrawable && bitmap != null && !bitmap.isRecycled) {
        val src = bitmap
        return@runCatching if (src.width <= maxPx && src.height <= maxPx) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            Bitmap.createScaledBitmap(src, maxPx, maxPx, true)
        }
    }
    val w = intrinsicWidth.coerceIn(36, maxPx)
    val h = intrinsicHeight.coerceIn(36, maxPx)
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
        val canvas = Canvas(bmp)
        setBounds(0, 0, w, h)
        draw(canvas)
    }
}.getOrNull()
