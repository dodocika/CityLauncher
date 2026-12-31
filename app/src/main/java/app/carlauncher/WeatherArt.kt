package app.carlauncher

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val THAI_DAYS = arrayOf(
    "วันอาทิตย์", "วันจันทร์", "วันอังคาร", "วันพุธ", "วันพฤหัสบดี", "วันศุกร์", "วันเสาร์",
)
private val THAI_MONTHS = arrayOf(
    "ม.ค.", "ก.พ.", "มี.ค.", "เม.ย.", "พ.ค.", "มิ.ย.",
    "ก.ค.", "ส.ค.", "ก.ย.", "ต.ค.", "พ.ย.", "ธ.ค.",
)

/** Full dashboard date: Thai uses full weekday + Buddhist Era year (e.g. "วันอังคารที่ 29 ธ.ค. 2569"). */
fun formatDashboardDate(now: Date, locale: Locale): String {
    if (locale.language.equals("th", ignoreCase = true)) {
        val cal = GregorianCalendar().apply { time = now }
        val dow = THAI_DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1]
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val month = THAI_MONTHS[cal.get(Calendar.MONTH)]
        val yearBe = cal.get(Calendar.YEAR) + 543
        return "${dow}ที่ $day $month $yearBe"
    }
    return SimpleDateFormat("EEEE, d MMM yyyy", locale).format(now)
}

/** Vivid, colorful weather illustration for the hero WeatherCard. */
@Composable
fun WeatherArtwork(textRes: Int, modifier: Modifier = Modifier, isDaylight: Boolean = true) {
    Canvas(modifier) {
        when (textRes) {
            R.string.wx_clear -> if (isDaylight) drawSun(center, size.minDimension * 0.48f) else drawMoonNight()
            R.string.wx_clear_night -> drawMoonNight()
            R.string.wx_rain -> drawRainCloud()
            R.string.wx_storm -> drawStormCloud()
            R.string.wx_fog -> drawFogCloud()
            R.string.wx_snow -> drawSnowCloud()
            else -> if (isDaylight) drawPartlyCloudy() else drawPartlyCloudyNight()
        }
    }
}

private fun DrawScope.drawSun(c: Offset, radius: Float) {
    // Soft warm outer glow
    drawCircle(
        Brush.radialGradient(
            0f to Color(0x66FFB300),
            0.65f to Color(0x28FF8F00),
            1f to Color.Transparent,
            center = c,
            radius = radius * 1.15f,
        ),
        radius * 1.15f,
        c,
    )
    // 16 sharp golden sun burst rays
    val rayCount = 16
    val innerR = radius * 0.62f
    val outerR = radius * 0.98f
    val burst = Path().apply {
        for (i in 0 until rayCount * 2) {
            val ang = (i * PI / rayCount - PI / 2).toFloat()
            val r = if (i % 2 == 0) outerR else innerR
            val x = c.x + cos(ang) * r
            val y = c.y + sin(ang) * r
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    drawPath(
        burst,
        Brush.radialGradient(
            0f to Color(0xFFFFEA00),
            0.65f to Color(0xFFFFB300),
            1f to Color(0xFFFF6D00),
            center = c,
            radius = outerR,
        ),
    )
    // Bright spherical sun core with top-left specular highlight
    val coreR = radius * 0.60f
    drawCircle(
        Brush.radialGradient(
            0f to Color(0xFFFFF59D),
            0.45f to Color(0xFFFFD600),
            1f to Color(0xFFFF9100),
            center = Offset(c.x - coreR * 0.25f, c.y - coreR * 0.25f),
            radius = coreR * 1.35f,
        ),
        coreR,
        c,
    )
}

private fun DrawScope.drawMoonNight() {
    val w = size.width
    val h = size.height
    val c = Offset(w * 0.48f, h * 0.52f)
    val r = size.minDimension * 0.36f
    // Soft moonlight aura
    drawCircle(
        Brush.radialGradient(0f to Color(0x4480B8FF), 1f to Color.Transparent, center = c, radius = r * 1.45f),
        r * 1.45f,
        c,
    )
    // Golden-silver crescent moon using even-odd difference
    val moon = Path.combine(
        PathOperation.Difference,
        Path().apply { addOval(androidx.compose.ui.geometry.Rect(c.x - r, c.y - r, c.x + r, c.y + r)) },
        Path().apply {
            val cut = Offset(c.x + r * 0.42f, c.y - r * 0.26f)
            val cr = r * 0.86f
            addOval(androidx.compose.ui.geometry.Rect(cut.x - cr, cut.y - cr, cut.x + cr, cut.y + cr))
        },
    )
    drawPath(
        moon,
        Brush.linearGradient(
            listOf(Color(0xFFFFF3B0), Color(0xFFFFCA3A)),
            start = Offset(c.x - r, c.y - r),
            end = Offset(c.x + r, c.y + r),
        ),
    )
    // Twinkling stars
    drawStar(Offset(w * 0.78f, h * 0.24f), w * 0.08f, Color(0xFFFFF59D))
    drawStar(Offset(w * 0.66f, h * 0.38f), w * 0.045f, Color(0xFFE0F2FE))
    drawStar(Offset(w * 0.84f, h * 0.46f), w * 0.05f, Color(0xFFFFF59D))
}

private fun DrawScope.drawStar(c: Offset, r: Float, color: Color) {
    val p = Path().apply {
        moveTo(c.x, c.y - r)
        lineTo(c.x + r * 0.28f, c.y - r * 0.28f)
        lineTo(c.x + r, c.y)
        lineTo(c.x + r * 0.28f, c.y + r * 0.28f)
        lineTo(c.x, c.y + r)
        lineTo(c.x - r * 0.28f, c.y + r * 0.28f)
        lineTo(c.x - r, c.y)
        lineTo(c.x - r * 0.28f, c.y - r * 0.28f)
        close()
    }
    drawPath(p, color)
}

private fun DrawScope.drawCloud(cx: Float, cy: Float, scale: Float, dark: Boolean = false) {
    val topColor = if (dark) Color(0xFFB0BEC5) else Color(0xFFFFFFFF)
    val botColor = if (dark) Color(0xFF546E7A) else Color(0xFFB8C9DC)
    val brush = Brush.verticalGradient(
        listOf(topColor, botColor),
        startY = cy - scale * 0.55f,
        endY = cy + scale * 0.42f,
    )
    drawCircle(brush, scale * 0.34f, Offset(cx - scale * 0.36f, cy + scale * 0.05f))
    drawCircle(brush, scale * 0.44f, Offset(cx - scale * 0.04f, cy - scale * 0.12f))
    drawCircle(brush, scale * 0.32f, Offset(cx + scale * 0.36f, cy + scale * 0.06f))
    drawRoundRect(
        brush = brush,
        topLeft = Offset(cx - scale * 0.66f, cy - scale * 0.02f),
        size = Size(scale * 1.32f, scale * 0.41f),
        cornerRadius = CornerRadius(scale * 0.20f, scale * 0.20f),
    )
}

private fun DrawScope.drawPartlyCloudy() {
    val w = size.width
    val h = size.height
    drawSun(Offset(w * 0.64f, h * 0.34f), size.minDimension * 0.28f)
    drawCloud(w * 0.46f, h * 0.58f, size.minDimension * 0.52f)
}

private fun DrawScope.drawPartlyCloudyNight() {
    val w = size.width
    val h = size.height
    val c = Offset(w * 0.66f, h * 0.34f)
    val r = size.minDimension * 0.22f
    drawCircle(
        Brush.radialGradient(0f to Color(0x4480B8FF), 1f to Color.Transparent, center = c, radius = r * 1.5f),
        r * 1.5f,
        c,
    )
    val moon = Path.combine(
        PathOperation.Difference,
        Path().apply { addOval(androidx.compose.ui.geometry.Rect(c.x - r, c.y - r, c.x + r, c.y + r)) },
        Path().apply {
            val cut = Offset(c.x + r * 0.42f, c.y - r * 0.26f)
            val cr = r * 0.86f
            addOval(androidx.compose.ui.geometry.Rect(cut.x - cr, cut.y - cr, cut.x + cr, cut.y + cr))
        },
    )
    drawPath(
        moon,
        Brush.linearGradient(
            listOf(Color(0xFFFFF3B0), Color(0xFFFFCA3A)),
            start = Offset(c.x - r, c.y - r),
            end = Offset(c.x + r, c.y + r),
        ),
    )
    drawStar(Offset(w * 0.86f, h * 0.22f), w * 0.055f, Color(0xFFFFF59D))
    drawCloud(w * 0.46f, h * 0.60f, size.minDimension * 0.52f, dark = true)
}

private fun DrawScope.drawRainCloud() {
    val w = size.width
    val h = size.height
    drawCloud(w * 0.50f, h * 0.42f, size.minDimension * 0.52f, dark = true)
    val dropBrush = Brush.verticalGradient(listOf(Color(0xFF81D4FA), Color(0xFF0288D1)), startY = h * 0.64f, endY = h * 0.92f)
    val strokeW = size.minDimension * 0.065f
    for (fx in floatArrayOf(0.28f, 0.44f, 0.60f, 0.74f)) {
        val sx = w * fx
        val sy = h * 0.67f
        drawLine(dropBrush, Offset(sx, sy), Offset(sx - w * 0.06f, sy + h * 0.20f), strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawStormCloud() {
    val w = size.width
    val h = size.height
    drawCloud(w * 0.50f, h * 0.40f, size.minDimension * 0.52f, dark = true)
    val bolt = Path().apply {
        moveTo(w * 0.54f, h * 0.52f)
        lineTo(w * 0.38f, h * 0.75f)
        lineTo(w * 0.50f, h * 0.75f)
        lineTo(w * 0.42f, h * 0.96f)
        lineTo(w * 0.66f, h * 0.68f)
        lineTo(w * 0.53f, h * 0.68f)
        close()
    }
    drawPath(
        bolt,
        Brush.verticalGradient(listOf(Color(0xFFFFF176), Color(0xFFFFAB00)), startY = h * 0.52f, endY = h * 0.96f),
    )
}

private fun DrawScope.drawFogCloud() {
    val w = size.width
    val h = size.height
    drawCloud(w * 0.50f, h * 0.42f, size.minDimension * 0.50f)
    val strokeW = size.minDimension * 0.065f
    drawLine(Color(0xCCCFD8DC), Offset(w * 0.16f, h * 0.72f), Offset(w * 0.84f, h * 0.72f), strokeW, StrokeCap.Round)
    drawLine(Color(0x99B0BEC5), Offset(w * 0.24f, h * 0.85f), Offset(w * 0.76f, h * 0.85f), strokeW, StrokeCap.Round)
}

private fun DrawScope.drawSnowCloud() {
    val w = size.width
    val h = size.height
    drawCloud(w * 0.50f, h * 0.42f, size.minDimension * 0.52f)
    val r = size.minDimension * 0.055f
    for ((fx, fy) in listOf(0.30f to 0.74f, 0.50f to 0.82f, 0.70f to 0.74f, 0.40f to 0.90f, 0.62f to 0.90f)) {
        drawCircle(Color(0xFFB3E5FC), r, Offset(w * fx, h * fy))
    }
}
