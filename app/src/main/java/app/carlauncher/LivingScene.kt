package app.carlauncher

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.*

enum class DayPhase { DAWN, DAY, SUNSET, NIGHT }

enum class SceneWeather { CLEAR, CLOUDY, FOG, RAIN, STORM, SNOW }

/** Maps live [Weather.textRes] into a driving-scene weather condition. */
fun resolveSceneWeather(weather: Weather?): SceneWeather = when (weather?.textRes) {
    R.string.wx_fog -> SceneWeather.FOG
    R.string.wx_rain -> SceneWeather.RAIN
    R.string.wx_storm -> SceneWeather.STORM
    R.string.wx_snow -> SceneWeather.SNOW
    R.string.wx_cloudy -> SceneWeather.CLOUDY
    else -> SceneWeather.CLEAR
}

/**
 * Resolves real-time solar lighting phase (Dawn / Day / Sunset / Night) using exact solar
 * elevation when GPS coordinates are known, or local clock hour as a clean fallback.
 */
fun resolveDayPhase(
    lat: Double?,
    lon: Double?,
    timeMillis: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault(),
): DayPhase {
    val cal = Calendar.getInstance(tz).apply { timeInMillis = timeMillis }
    val hour = cal.get(Calendar.HOUR_OF_DAY)
    if (lat == null || lon == null) {
        return when (hour) {
            in 5..6 -> DayPhase.DAWN
            in 7..16 -> DayPhase.DAY
            in 17..18 -> DayPhase.SUNSET
            else -> DayPhase.NIGHT
        }
    }
    val elev = solarElevationDeg(lat, lon, timeMillis)
    return when {
        elev <= -4.0 -> DayPhase.NIGHT
        elev <= 12.0 -> if (hour < 12) DayPhase.DAWN else DayPhase.SUNSET
        else -> DayPhase.DAY
    }
}

private data class StarSeed(val x: Float, val y: Float, val r: Float, val freq: Float, val phase: Float, val warm: Boolean)
private data class TowerSeed(val x: Float, val w: Float, val h: Float, val cols: Int, val rows: Int, val seed: Int)
private data class DropSeed(val x: Float, val y: Float, val speed: Float, val len: Float, val alpha: Float)

private val STARS: List<StarSeed> = List(74) { i ->
    val s1 = ((i * 73 + 19) % 100) / 100f
    val s2 = ((i * 41 + 7) % 100) / 100f
    val s3 = ((i * 29 + 3) % 100) / 100f
    StarSeed(
        x = (s1 * 0.96f + 0.02f),
        y = (s2 * s2 * 0.92f + 0.03f), // denser higher in the sky
        r = 1.0f + (s3 * 2.1f),
        freq = 1.2f + (i % 5) * 0.65f,
        phase = i * 1.37f,
        warm = (i % 4 == 0),
    )
}

private val TOWERS: List<TowerSeed> = listOf(
    TowerSeed(0.01f, 0.055f, 0.14f, 3, 5, 11),
    TowerSeed(0.06f, 0.048f, 0.21f, 3, 8, 23),
    TowerSeed(0.105f, 0.062f, 0.16f, 4, 6, 37),
    TowerSeed(0.16f, 0.050f, 0.26f, 3, 10, 41),
    TowerSeed(0.205f, 0.070f, 0.18f, 4, 7, 53),
    TowerSeed(0.27f, 0.045f, 0.23f, 2, 9, 67),
    TowerSeed(0.31f, 0.060f, 0.15f, 4, 5, 71),
    TowerSeed(0.365f, 0.052f, 0.28f, 3, 11, 83),
    TowerSeed(0.415f, 0.045f, 0.17f, 3, 6, 97),
    TowerSeed(0.54f, 0.050f, 0.19f, 3, 7, 103),
    TowerSeed(0.585f, 0.064f, 0.27f, 4, 10, 113),
    TowerSeed(0.645f, 0.048f, 0.16f, 3, 6, 127),
    TowerSeed(0.69f, 0.058f, 0.24f, 3, 9, 139),
    TowerSeed(0.745f, 0.052f, 0.30f, 3, 12, 149),
    TowerSeed(0.795f, 0.060f, 0.18f, 4, 7, 163),
    TowerSeed(0.85f, 0.052f, 0.22f, 3, 8, 173),
    TowerSeed(0.898f, 0.056f, 0.15f, 3, 5, 191),
    TowerSeed(0.95f, 0.052f, 0.20f, 3, 7, 199),
)

private val DROPS: List<DropSeed> = List(84) { i ->
    val x = ((i * 61 + 17) % 100) / 100f
    val y = ((i * 37 + 11) % 100) / 100f
    val sp = 0.85f + ((i * 19) % 10) * 0.07f
    val len = 0.045f + ((i * 13) % 7) * 0.008f
    val alpha = 0.28f + ((i * 23) % 10) * 0.045f
    DropSeed(x, y, sp, len, alpha)
}

/** Periodic natural double-flash lightning intensity (0f..1f) during [SceneWeather.STORM]. */
internal fun stormLightningIntensity(envSec: Float): Float {
    val cycle = envSec % 6.8f
    return when {
        cycle in 4.10f..4.22f -> 0.85f * (1f - abs(cycle - 4.16f) / 0.06f)
        cycle in 4.28f..4.44f -> 0.55f * (1f - abs(cycle - 4.36f) / 0.08f)
        else -> 0f
    }.coerceIn(0f, 1f)
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val f = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * f,
        green = a.green + (b.green - a.green) * f,
        blue = a.blue + (b.blue - a.blue) * f,
        alpha = a.alpha + (b.alpha - a.alpha) * f,
    )
}

/** Draws the real-time sky, celestial bodies / city skyline, clouds, mountains, and horizon glow. */
fun DrawScope.drawLivingSkyAndHorizon(
    phase: DayPhase,
    weather: SceneWeather,
    nightSky: NightSky,
    envSec: Float,
    horizonY: Float,
) {
    val w = size.width
    val overcast = when (weather) {
        SceneWeather.STORM -> 0.65f
        SceneWeather.RAIN -> 0.48f
        SceneWeather.FOG -> 0.52f
        SceneWeather.CLOUDY -> 0.28f
        SceneWeather.SNOW -> 0.42f
        SceneWeather.CLEAR -> 0f
    }

    val (rawTop, rawMid, rawHor) = when (phase) {
        DayPhase.DAWN -> Triple(Color(0xFF283562), Color(0xFFAD687C), Color(0xFFF6BE88))
        DayPhase.DAY -> Triple(Color(0xFF2E79C9), Color(0xFF70B2EA), Color(0xFFD5EBF9))
        DayPhase.SUNSET -> Triple(Color(0xFF39274C), Color(0xFFC25E44), Color(0xFFF5B26B))
        DayPhase.NIGHT -> if (nightSky == NightSky.CITY_LIGHTS) {
            Triple(Color(0xFF070B18), Color(0xFF151C34), Color(0xFF352842))
        } else {
            Triple(Color(0xFF040712), Color(0xFF0B142C), Color(0xFF192848))
        }
    }

    val gloomTop = if (phase == DayPhase.NIGHT) Color(0xFF0B0E17) else Color(0xFF3E4B5E)
    val gloomMid = if (phase == DayPhase.NIGHT) Color(0xFF151A28) else Color(0xFF637082)
    val gloomHor = if (phase == DayPhase.NIGHT) Color(0xFF222938) else Color(0xFF8C98A8)

    val skyTop = lerpColor(rawTop, gloomTop, overcast)
    val skyMid = lerpColor(rawMid, gloomMid, overcast)
    val skyHor = lerpColor(rawHor, gloomHor, overcast)

    drawRect(
        brush = Brush.verticalGradient(
            0f to skyTop,
            0.55f to skyMid,
            1f to skyHor,
            startY = 0f,
            endY = horizonY + 12f,
        ),
        topLeft = Offset.Zero,
        size = Size(w, horizonY + 12f),
    )

    // Lightning sky flash during storm
    if (weather == SceneWeather.STORM) {
        val flash = stormLightningIntensity(envSec)
        if (flash > 0.01f) {
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color(0xFFD8E8FF).copy(alpha = flash * 0.42f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = horizonY * 1.1f,
                ),
                topLeft = Offset.Zero,
                size = Size(w, horizonY * 1.1f),
            )
        }
    }

    // Celestial layer (Sun at Dawn/Day/Sunset, or Starry Sky / City Lights at Night)
    val clearFactor = (1f - overcast * 1.2f).coerceIn(0f, 1f)
    when (phase) {
        DayPhase.DAWN, DayPhase.SUNSET -> {
            if (clearFactor > 0.15f) {
                val sunX = if (phase == DayPhase.DAWN) w * 0.24f else w * 0.80f
                val sunY = horizonY * (if (phase == DayPhase.DAWN) 0.72f else 0.64f)
                val haloR = w * 0.34f
                val sunCoreR = w * 0.072f
                val haloColor = if (phase == DayPhase.DAWN) Color(0xFFFFD8A6) else Color(0xFFFFA858)
                drawCircle(
                    Brush.radialGradient(
                        0f to haloColor.copy(alpha = 0.62f * clearFactor),
                        0.45f to haloColor.copy(alpha = 0.22f * clearFactor),
                        1f to Color.Transparent,
                        center = Offset(sunX, sunY),
                        radius = haloR,
                    ),
                    haloR,
                    Offset(sunX, sunY),
                )
                drawCircle(
                    Color(0xFFFFF4DC).copy(alpha = 0.86f * clearFactor),
                    sunCoreR,
                    Offset(sunX, sunY),
                )
            }
        }
        DayPhase.DAY -> {
            if (clearFactor > 0.2f) {
                val sunPos = Offset(w * 0.82f, horizonY * 0.28f)
                val haloR = w * 0.28f
                drawCircle(
                    Brush.radialGradient(
                        0f to Color(0xFFFFFBE6).copy(alpha = 0.65f * clearFactor),
                        0.4f to Color(0xFFFFEFA8).copy(alpha = 0.22f * clearFactor),
                        1f to Color.Transparent,
                        center = sunPos,
                        radius = haloR,
                    ),
                    haloR,
                    sunPos,
                )
                drawCircle(Color(0xFFFFFDF0).copy(alpha = 0.82f * clearFactor), w * 0.048f, sunPos)
            }
        }
        DayPhase.NIGHT -> {
            if (nightSky == NightSky.STARRY_SKY) {
                // Subtle diagonal Milky Way band
                if (clearFactor > 0.25f) {
                    val mwCenter = Offset(w * 0.48f, horizonY * 0.42f)
                    withTransform({ rotate(-22f, mwCenter); scale(2.2f, 0.36f, mwCenter) }) {
                        drawCircle(
                            Brush.radialGradient(
                                0f to Color(0xFF9EC5FF).copy(alpha = 0.16f * clearFactor),
                                0.6f to Color(0xFF6B8DD6).copy(alpha = 0.07f * clearFactor),
                                1f to Color.Transparent,
                                center = mwCenter,
                                radius = w * 0.28f,
                            ),
                            w * 0.28f,
                            mwCenter,
                        )
                    }
                    // Twinkling stars
                    for (s in STARS) {
                        val tw = 0.42f + 0.58f * ((sin(envSec * s.freq + s.phase) + 1f) * 0.5f)
                        val starColor = if (s.warm) Color(0xFFFFE9C4) else Color(0xFFE4F0FF)
                        drawCircle(
                            color = starColor.copy(alpha = tw * clearFactor * 0.92f),
                            radius = s.r * density * 0.55f,
                            center = Offset(s.x * w, s.y * horizonY * 0.88f),
                        )
                    }
                    // Soft luminous moon
                    val moonPos = Offset(w * 0.82f, horizonY * 0.32f)
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color(0xFFE6F0FF).copy(alpha = 0.42f * clearFactor),
                            1f to Color.Transparent,
                            center = moonPos,
                            radius = w * 0.16f,
                        ),
                        w * 0.16f,
                        moonPos,
                    )
                    drawCircle(Color(0xFFF6F8FF).copy(alpha = 0.92f * clearFactor), w * 0.036f, moonPos)
                    drawCircle(skyTop.copy(alpha = 0.95f), w * 0.030f, Offset(moonPos.x + w * 0.014f, moonPos.y - w * 0.008f))
                }
            } else {
                // City Lights: subtle upper stars + glowing warm/cyan urban horizon haze
                if (clearFactor > 0.25f) {
                    for (i in 0 until 24) {
                        val s = STARS[i]
                        val tw = 0.35f + 0.55f * ((sin(envSec * s.freq + s.phase) + 1f) * 0.5f)
                        drawCircle(
                            color = Color(0xFFDCE8FF).copy(alpha = tw * clearFactor * 0.45f),
                            radius = s.r * density * 0.45f,
                            center = Offset(s.x * w, s.y * horizonY * 0.45f),
                        )
                    }
                }
                // Warm city skyglow hugging the horizon
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to Color(0xFF4C3366).copy(alpha = 0.35f),
                        1f to Color(0xFFFF9848).copy(alpha = 0.34f),
                        startY = horizonY * 0.45f,
                        endY = horizonY,
                    ),
                    topLeft = Offset(0f, horizonY * 0.45f),
                    size = Size(w, horizonY * 0.55f),
                )
            }
        }
    }

    // Soft drifting clouds
    val cloudAlpha = when (weather) {
        SceneWeather.CLEAR -> if (phase == DayPhase.NIGHT) 0f else 0.16f
        SceneWeather.CLOUDY -> 0.42f
        SceneWeather.RAIN, SceneWeather.STORM -> 0.58f
        SceneWeather.FOG -> 0.35f
        SceneWeather.SNOW -> 0.45f
    }
    if (cloudAlpha > 0.01f) {
        val cloudColor = when {
            weather == SceneWeather.STORM -> Color(0xFF2B3242)
            weather == SceneWeather.RAIN -> Color(0xFF4B5568)
            phase == DayPhase.SUNSET -> Color(0xFFF6A578)
            phase == DayPhase.DAWN -> Color(0xFFF8C7B2)
            phase == DayPhase.NIGHT -> Color(0xFF2C354C)
            else -> Color.White
        }
        for (i in 0 until 5) {
            val speed = 0.008f + (i % 3) * 0.004f
            val cx = (((i * 0.24f + envSec * speed) % 1.35f) - 0.18f) * w
            val cy = horizonY * (0.20f + (i % 3) * 0.18f)
            val rx = w * (0.16f + (i % 2) * 0.08f)
            val ry = horizonY * 0.11f
            withTransform({ scale(1f, ry / rx, Offset(cx, cy)) }) {
                drawCircle(
                    Brush.radialGradient(
                        0f to cloudColor.copy(alpha = cloudAlpha),
                        0.65f to cloudColor.copy(alpha = cloudAlpha * 0.45f),
                        1f to Color.Transparent,
                        center = Offset(cx, cy),
                        radius = rx,
                    ),
                    rx,
                    Offset(cx, cy),
                )
            }
        }
    }

    // Horizon silhouettes: City skyline (Night + City Lights) OR layered mountain ridges
    if (phase == DayPhase.NIGHT && nightSky == NightSky.CITY_LIGHTS) {
        drawCitySkyline(w, horizonY, envSec)
    } else {
        drawMountainRidges(phase, overcast, w, horizonY)
    }
}

private fun DrawScope.drawMountainRidges(phase: DayPhase, overcast: Float, w: Float, horizonY: Float) {
    val farColor = when (phase) {
        DayPhase.DAWN -> Color(0xFF5A4C68)
        DayPhase.DAY -> Color(0xFF6B8FB4)
        DayPhase.SUNSET -> Color(0xFF5E3A49)
        DayPhase.NIGHT -> Color(0xFF10192D)
    }.let { lerpColor(it, Color(0xFF475161), overcast * 0.65f) }

    val nearColor = when (phase) {
        DayPhase.DAWN -> Color(0xFF393246)
        DayPhase.DAY -> Color(0xFF3E634D)
        DayPhase.SUNSET -> Color(0xFF3A242E)
        DayPhase.NIGHT -> Color(0xFF0A101E)
    }.let { lerpColor(it, Color(0xFF323B48), overcast * 0.60f) }

    val far = Path().apply {
        moveTo(0f, horizonY + 4f)
        lineTo(0f, horizonY * 0.84f)
        cubicTo(w * 0.16f, horizonY * 0.68f, w * 0.30f, horizonY * 0.86f, w * 0.46f, horizonY * 0.78f)
        cubicTo(w * 0.64f, horizonY * 0.66f, w * 0.82f, horizonY * 0.84f, w, horizonY * 0.74f)
        lineTo(w, horizonY + 4f)
        close()
    }
    drawPath(far, farColor.copy(alpha = 0.78f))

    val near = Path().apply {
        moveTo(0f, horizonY + 4f)
        lineTo(0f, horizonY * 0.90f)
        cubicTo(w * 0.22f, horizonY * 0.79f, w * 0.36f, horizonY * 0.94f, w * 0.52f, horizonY * 0.92f)
        cubicTo(w * 0.70f, horizonY * 0.80f, w * 0.88f, horizonY * 0.88f, w, horizonY * 0.85f)
        lineTo(w, horizonY + 4f)
        close()
    }
    drawPath(near, nearColor.copy(alpha = 0.92f))
}

private fun DrawScope.drawCitySkyline(w: Float, horizonY: Float, envSec: Float) {
    val bldgColor = Color(0xFF101628)
    for (t in TOWERS) {
        val bx = t.x * w
        val bw = t.w * w
        val bh = t.h * horizonY * 1.45f
        val by = horizonY - bh + 4f
        drawRect(bldgColor, Offset(bx, by), Size(bw, bh))

        // Tiny glowing city windows
        val padX = bw * 0.18f
        val padY = bh * 0.10f
        val cellW = (bw - padX * 2f) / t.cols
        val cellH = (bh - padY * 2f) / t.rows
        val winW = (cellW * 0.54f).coerceAtLeast(1.8f)
        val winH = (cellH * 0.46f).coerceAtLeast(1.8f)
        for (r in 0 until t.rows) {
            for (c in 0 until t.cols) {
                val hVal = (t.seed * 31 + r * 17 + c * 13) % 11
                if (hVal < 5) continue
                val warm = hVal % 3 != 0
                val pulse = 0.78f + 0.22f * sin(envSec * 0.8f + hVal)
                val winColor = if (warm) Color(0xFFFFCA68) else Color(0xFF7CD4FF)
                drawRect(
                    color = winColor.copy(alpha = 0.72f * pulse),
                    topLeft = Offset(bx + padX + c * cellW, by + padY + r * cellH),
                    size = Size(winW, winH),
                )
            }
        }
    }
}

/**
 * Draws the realistic perspective highway, roadside terrain, trees/streetlights, wet reflections,
 * and car ground shadow. Every motion element is driven strictly by [roadPhase] so when the car
 * stops (0 km/h), the road and roadside scenery come to a complete halt.
 */
fun DrawScope.drawLivingRearRoad(
    phase: DayPhase,
    weather: SceneWeather,
    nightSky: NightSky,
    accent: Color,
    roadPhase: Float,
    envSec: Float,
    stopped: Boolean,
    horizonY: Float,
    roadCurve: Float = 0f,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.50f
    val bottomY = h
    val roadH = bottomY - horizonY
    val topHalfW = w * 0.055f
    val botHalfW = w * 0.64f
    val wet = weather == SceneWeather.RAIN || weather == SceneWeather.STORM

    fun yAt(z: Float): Float = horizonY + roadH * z.pow(2.15f)
    fun halfWAt(z: Float): Float = topHalfW + (botHalfW - topHalfW) * z.pow(2.15f)
    // Anchored under the car (z=1 -> 0) and bends smoothly into the turn toward the horizon (z=0)
    fun centerAt(z: Float): Float = cx + roadCurve * w * 0.42f * (1f - z).pow(2.0f)

    // 1) Ground verge / roadside meadow or dark shoulder below horizon
    val groundTop = when (phase) {
        DayPhase.DAWN -> Color(0xFF3E3A3C)
        DayPhase.DAY -> Color(0xFF476944)
        DayPhase.SUNSET -> Color(0xFF462E2B)
        DayPhase.NIGHT -> Color(0xFF0E131F)
    }
    val groundBot = when (phase) {
        DayPhase.DAWN -> Color(0xFF232229)
        DayPhase.DAY -> Color(0xFF2C452C)
        DayPhase.SUNSET -> Color(0xFF251A1C)
        DayPhase.NIGHT -> Color(0xFF080A11)
    }
    drawRect(
        brush = Brush.verticalGradient(0f to groundTop, 1f to groundBot, startY = horizonY, endY = bottomY),
        topLeft = Offset(0f, horizonY),
        size = Size(w, roadH),
    )

    // 2) Perspective curved asphalt surface (10 lightweight steps)
    val steps = 10
    val roadPath = Path().apply {
        for (s in 0..steps) {
            val z = s.toFloat() / steps
            val x = centerAt(z) - halfWAt(z)
            val y = yAt(z)
            if (s == 0) moveTo(x, y) else lineTo(x, y)
        }
        for (s in steps downTo 0) {
            val z = s.toFloat() / steps
            lineTo(centerAt(z) + halfWAt(z), yAt(z))
        }
        close()
    }
    val asphaltTop = when {
        wet && phase == DayPhase.NIGHT -> Color(0xFF151C2B)
        wet -> Color(0xFF464E5C)
        phase == DayPhase.DAY -> Color(0xFF666E7A)
        phase == DayPhase.DAWN -> Color(0xFF5C4E54)
        phase == DayPhase.SUNSET -> Color(0xFF5A423E)
        else -> Color(0xFF1A1F2B)
    }
    val asphaltBot = when {
        wet && phase == DayPhase.NIGHT -> Color(0xFF0B0E16)
        wet -> Color(0xFF282E3A)
        phase == DayPhase.DAY -> Color(0xFF3E444E)
        phase == DayPhase.DAWN -> Color(0xFF2E2A33)
        phase == DayPhase.SUNSET -> Color(0xFF2E2224)
        else -> Color(0xFF0E1119)
    }
    drawPath(
        roadPath,
        Brush.verticalGradient(0f to asphaltTop, 1f to asphaltBot, startY = horizonY, endY = bottomY),
    )

    // Wet sheen specular reflection down the center of the road in rain/storm
    if (wet) {
        val sheenColor = when (phase) {
            DayPhase.SUNSET -> Color(0x40FFA866)
            DayPhase.DAWN -> Color(0x38FFD0A8)
            DayPhase.DAY -> Color(0x38C6D8EC)
            DayPhase.NIGHT -> if (nightSky == NightSky.CITY_LIGHTS) Color(0x30FFB366) else Color(0x2884B0E8)
        }
        drawPath(
            roadPath,
            Brush.verticalGradient(0f to sheenColor, 0.55f to sheenColor.copy(alpha = 0.08f), 1f to Color.Transparent, startY = horizonY, endY = bottomY),
        )
    }

    // 3) Crisp curved shoulder edge lines
    val edgeAlpha = if (phase == DayPhase.NIGHT) 0.58f else 0.78f
    val edgeColor = Color.White.copy(alpha = edgeAlpha)
    for (side in floatArrayOf(-0.90f, 0.90f)) {
        val edgePath = Path().apply {
            for (s in 0..steps) {
                val z = s.toFloat() / steps
                val x = centerAt(z) + halfWAt(z) * side
                val y = yAt(z)
                if (s == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(edgePath, edgeColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.0f * density))
    }

    // 4) Scrolling perspective lane dashes following the curve (FREEZES completely when speed == 0)
    val dashCount = 6
    val dashColor = if (phase == DayPhase.SUNSET) Color(0xFFFFEFE0) else Color.White
    for (lane in floatArrayOf(-0.34f, 0.34f)) {
        for (i in 0 until dashCount) {
            val z0 = (i + roadPhase) / dashCount
            val z1 = (z0 + 0.085f).coerceAtMost(1f)
            if (z0 <= 0.04f || z0 >= 0.97f) continue
            val y0 = yAt(z0)
            val y1 = yAt(z1)
            val x0 = centerAt(z0) + halfWAt(z0) * lane
            val x1 = centerAt(z1) + halfWAt(z1) * lane
            val alpha = (sin(z0 * PI).toFloat() * 0.85f).coerceIn(0f, 0.85f)
            drawLine(
                dashColor.copy(alpha = alpha),
                Offset(x0, y0),
                Offset(x1, y1),
                strokeWidth = (1.8f + 5.2f * z0) * density,
                cap = StrokeCap.Round,
            )
        }
    }

    // 5) Roadside scrolling trees and/or highway lamp posts (depth-sorted far -> near, following the curve)
    val propCount = 5
    val lampsLit = phase == DayPhase.NIGHT || phase == DayPhase.SUNSET || phase == DayPhase.DAWN || weather == SceneWeather.STORM || weather == SceneWeather.FOG
    val showTrees = !(phase == DayPhase.NIGHT && nightSky == NightSky.CITY_LIGHTS)
    val treeColor = when (phase) {
        DayPhase.DAY -> Color(0xFF2B4D2C)
        DayPhase.DAWN -> Color(0xFF2B2D38)
        DayPhase.SUNSET -> Color(0xFF2F2323)
        DayPhase.NIGHT -> Color(0xFF0B121D)
    }
    val poleColor = if (phase == DayPhase.NIGHT) Color(0xFF2D3548) else Color(0xFF525864)
    val lampColor = if (phase == DayPhase.NIGHT && nightSky == NightSky.STARRY_SKY) Color(0xFFFFD89A) else Color(0xFFFFBE64)

    for (i in 0 until propCount) {
        val z = (i + roadPhase) / propCount
        if (z < 0.07f || z > 0.98f) continue
        val y = yAt(z)
        val hw = halfWAt(z)
        val rcx = centerAt(z)
        val scale = (0.18f + z.pow(1.45f) * 1.15f)
        val alpha = (z * 3.5f).coerceIn(0f, 1f) * ((1f - z) * 6f).coerceIn(0f, 1f)

        for (side in intArrayOf(-1, 1)) {
            val baseX = rcx + side * (hw * 1.14f)
            // Roadside tree silhouette on outer side
            if (showTrees) {
                val tx = rcx + side * (hw * 1.38f)
                val tr = 24f * scale * density
                val trunkH = 20f * scale * density
                drawLine(Color(0xFF231D1A).copy(alpha = alpha * 0.85f), Offset(tx, y), Offset(tx, y - trunkH), strokeWidth = 4.2f * scale * density)
                drawCircle(treeColor.copy(alpha = alpha * 0.92f), tr, Offset(tx, y - trunkH - tr * 0.65f))
                drawCircle(treeColor.copy(alpha = alpha * 0.78f), tr * 0.72f, Offset(tx - side * tr * 0.45f, y - trunkH - tr * 0.35f))
            }
            // Highway lamp post
            val poleH = 66f * scale * density
            val armLen = 14f * scale * density
            drawLine(poleColor.copy(alpha = alpha * 0.9f), Offset(baseX, y), Offset(baseX, y - poleH), strokeWidth = (2.4f * scale).coerceAtLeast(1f) * density)
            val bulbPos = Offset(baseX - side * armLen, y - poleH + 2f * scale * density)
            drawLine(poleColor.copy(alpha = alpha * 0.9f), Offset(baseX, y - poleH), bulbPos, strokeWidth = (2.0f * scale).coerceAtLeast(1f) * density)
            if (lampsLit) {
                val glowR = 26f * scale * density
                drawCircle(
                    Brush.radialGradient(
                        0f to lampColor.copy(alpha = 0.78f * alpha),
                        0.4f to lampColor.copy(alpha = 0.25f * alpha),
                        1f to Color.Transparent,
                        center = bulbPos,
                        radius = glowR,
                    ),
                    glowR,
                    bulbPos,
                )
                drawCircle(Color(0xFFFFF7DC).copy(alpha = 0.95f * alpha), (2.6f * scale).coerceAtLeast(1.2f) * density, bulbPos)
            }
        }
    }

    // 6) Car ground contact shadow + red taillight / brake-light asphalt reflection
    val shadowCenter = Offset(cx, h * 0.90f)
    val shadowRx = w * 0.30f
    withTransform({ scale(1f, 0.22f, shadowCenter) }) {
        drawCircle(
            Brush.radialGradient(
                0f to Color.Black.copy(alpha = if (phase == DayPhase.DAY) 0.56f else 0.82f),
                0.65f to Color.Black.copy(alpha = if (phase == DayPhase.DAY) 0.28f else 0.48f),
                1f to Color.Transparent,
                center = shadowCenter,
                radius = shadowRx,
            ),
            shadowRx,
            shadowCenter,
        )
    }

    val tailIntensity = (if (stopped) 1.35f else 0.85f) * (if (wet) 1.35f else 1f) * (if (phase == DayPhase.DAY) 0.55f else 1f)
    val tailRef = Offset(cx, h * 0.945f)
    val tailR = w * (if (wet) 0.28f else 0.22f)
    withTransform({ scale(1f, if (wet) 0.30f else 0.22f, tailRef) }) {
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xFFFF1E2D).copy(alpha = (0.36f * tailIntensity).coerceAtMost(0.68f)),
                0.55f to Color(0xFFFF1E2D).copy(alpha = (0.14f * tailIntensity).coerceAtMost(0.32f)),
                1f to Color.Transparent,
                center = tailRef,
                radius = tailR,
            ),
            tailR,
            tailRef,
        )
    }

    // Subtle accent edge aura at very bottom corners to tie into user's Accent color
    drawRect(
        brush = Brush.verticalGradient(0f to Color.Transparent, 1f to accent.copy(alpha = 0.08f), startY = h * 0.85f, endY = h),
        topLeft = Offset(0f, h * 0.85f),
        size = Size(w, h * 0.15f),
    )
}

/** Draws atmospheric foreground weather effects (rain streaks, storm lightning, drifting fog, snow). */
fun DrawScope.drawLivingWeatherOverlay(
    phase: DayPhase,
    weather: SceneWeather,
    envSec: Float,
    horizonY: Float,
) {
    val w = size.width
    val h = size.height
    when (weather) {
        SceneWeather.FOG -> {
            val fogColor = if (phase == DayPhase.NIGHT) Color(0xFF94A4B8) else Color(0xFFEAF0F7)
            for (band in 0 until 3) {
                val drift = sin(envSec * (0.28f + band * 0.11f) + band * 2.1f) * w * 0.08f
                val cy = horizonY + (band - 0.3f) * (h * 0.16f)
                val bandH = h * (0.22f + band * 0.06f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to fogColor.copy(alpha = 0.34f - band * 0.05f),
                        1f to Color.Transparent,
                        startY = cy - bandH * 0.5f,
                        endY = cy + bandH * 0.5f,
                    ),
                    topLeft = Offset(drift - w * 0.1f, cy - bandH * 0.5f),
                    size = Size(w * 1.2f, bandH),
                )
            }
        }
        SceneWeather.RAIN, SceneWeather.STORM -> {
            val isStorm = weather == SceneWeather.STORM
            val count = if (isStorm) DROPS.size else 54
            val slant = if (isStorm) -0.055f else -0.028f
            val rainColor = if (phase == DayPhase.NIGHT) Color(0xFFB8D4F6) else Color(0xFFE6F0FA)
            for (i in 0 until count) {
                val d = DROPS[i]
                val progress = (d.y + envSec * d.speed * (if (isStorm) 1.55f else 1.15f)) % 1.05f
                val x0 = ((d.x + progress * slant + 1f) % 1f) * w
                val y0 = progress * h
                val lenPx = d.len * h * (if (isStorm) 1.25f else 0.92f)
                val x1 = x0 + slant * h * 0.25f
                val y1 = y0 + lenPx
                drawLine(
                    color = rainColor.copy(alpha = d.alpha * (if (isStorm) 0.95f else 0.72f)),
                    start = Offset(x0, y0),
                    end = Offset(x1, y1),
                    strokeWidth = (if (isStorm) 1.9f else 1.4f) * density,
                    cap = StrokeCap.Round,
                )
            }
            if (isStorm) {
                val flash = stormLightningIntensity(envSec)
                if (flash > 0.05f) {
                    drawRect(Color.White.copy(alpha = flash * 0.14f), Offset.Zero, Size(w, h))
                }
            }
        }
        SceneWeather.SNOW -> {
            for (i in 0 until 45) {
                val d = DROPS[i]
                val y = ((d.y + envSec * d.speed * 0.18f) % 1f) * h
                val sway = sin(envSec * 1.4f + i) * w * 0.025f
                val x = (d.x * w + sway + w) % w
                drawCircle(Color.White.copy(alpha = 0.72f), (2.2f + (i % 3)) * density * 0.55f, Offset(x, y))
            }
        }
        else -> {}
    }
}
