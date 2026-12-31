package app.carlauncher

import android.location.Location
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

enum class CarView(val id: String) {
    REAR_ROAD("rear"),
    FRONT_ROLLING("front");

    companion object {
        fun fromId(id: String?): CarView = entries.firstOrNull { it.id == id } ?: REAR_ROAD
    }
}

/**
 * Top-left (or right in Right Rudder) driving card supporting two user-selectable scene styles:
 * - [CarSceneStyle.LIVING]: Real-time solar sky (Dawn/Day/Sunset/Night), selectable Night Sky
 *   (City Lights vs Starry Sky), live weather (Fog/Rain/Storm/Clouds/Snow), and GPS compass ribbon.
 * - [CarSceneStyle.CLASSIC]: Sleek studio neon highway with accent rails and pulsing radar rings.
 * Both modes track true GPS speed — when stopped (0 km/h), the road and wheels come to a full stop.
 */
@Composable
fun CarPanel(
    carModel: CarModel,
    carPaint: CarPaint,
    view: CarView,
    sceneStyle: CarSceneStyle,
    accent: Accent,
    nightSky: NightSky,
    weather: Weather?,
    location: Location?,
    ready: Boolean,
    kmh: Int?,
    onAllowLocation: () -> Unit,
    onToggleView: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val speedState = rememberUpdatedState(kmh ?: 0)
    val bearingState = rememberUpdatedState(if (location != null && location.hasBearing() && (kmh ?: 0) >= 3) location.bearing else null)
    val navState = rememberUpdatedState(NavState.current)
    var roadPhase by remember { mutableFloatStateOf(0f) }
    var envSec by remember { mutableFloatStateOf(0f) }
    var radarPhase by remember { mutableFloatStateOf(0f) }
    var wheelDeg by remember { mutableFloatStateOf(0f) }
    var bobPhase by remember { mutableFloatStateOf(0f) }
    var smoothSpeed by remember { mutableFloatStateOf(0f) }
    var smoothHeading by remember { mutableFloatStateOf(0f) }
    var roadCurve by remember { mutableFloatStateOf(0f) }

    var phaseTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            phaseTick++
        }
    }
    val dayPhase = remember(location?.latitude, location?.longitude, phaseTick) {
        resolveDayPhase(location?.latitude, location?.longitude)
    }
    val sceneWeather = remember(weather?.textRes) { resolveSceneWeather(weather) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastNs = 0L
            while (true) {
                withFrameNanos { now ->
                    if (lastNs != 0L) {
                        val dt = ((now - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        envSec += dt
                        radarPhase = (radarPhase + dt * 0.40f) % 1f

                        // True GPS speed: decelerate smoothly all the way to 0 (road & wheels stop completely!)
                        val target = speedState.value.coerceAtLeast(0).toFloat()
                        smoothSpeed += (target - smoothSpeed) * (dt * 4.5f).coerceAtMost(1f)
                        if (target == 0f && smoothSpeed < 0.35f) smoothSpeed = 0f

                        if (smoothSpeed > 0f) {
                            roadPhase = (roadPhase + dt * (smoothSpeed * 0.022f)) % 1f
                            wheelDeg = (wheelDeg + dt * (smoothSpeed * 7.2f)) % 360f
                            bobPhase = (bobPhase + dt * (3.5f + smoothSpeed * 0.075f)) % (2f * PI.toFloat())
                        }

                        // Smooth shortest-arc compass heading & lightweight road bend on curves
                        var targetCurve = 0f
                        bearingState.value?.let { b ->
                            var diff = ((b - smoothHeading + 540f) % 360f) - 180f
                            if (diff < -180f) diff += 360f
                            smoothHeading = (smoothHeading + diff * (dt * 5f).coerceAtMost(1f) + 360f) % 360f
                            if (smoothSpeed >= 5f) {
                                targetCurve = (diff / 22f).coerceIn(-1f, 1f)
                            }
                        }
                        if (smoothSpeed >= 5f && abs(targetCurve) < 0.15f) {
                            val nav = navState.value
                            val dist = nav?.turnDistMeters
                            if (dist != null && dist in 1.0..140.0) {
                                targetCurve = when (nav.turnDir) {
                                    TurnDir.LEFT -> -0.38f
                                    TurnDir.RIGHT -> 0.38f
                                    else -> targetCurve
                                }
                            }
                        }
                        roadCurve += (targetCurve - roadCurve) * (dt * 2.8f).coerceAtMost(1f)
                        if (abs(roadCurve) < 0.004f && targetCurve == 0f) roadCurve = 0f
                    }
                    lastNs = now
                }
            }
        }
    }

    val stopped = smoothSpeed < 1.0f
    val bounceScale = if (stopped) 0f else (smoothSpeed / 90f).coerceIn(0.15f, 1.35f)
    val bobDp = sin(bobPhase) * 2.0f * bounceScale
    val swayDp = sin(bobPhase * 0.5f) * 1.4f * bounceScale
    val dark = LocalPalette.current.dark

    val effectiveView = if (view == CarView.FRONT_ROLLING && carModel.frontRes != null && carModel.frontMaskRes != null) {
        CarView.FRONT_ROLLING
    } else {
        CarView.REAR_ROAD
    }

    Box(
        modifier
            .card(36, CardFill)
            .pointerInput(onToggleView) {
                detectTapGestures(onLongPress = { onToggleView() })
            },
    ) {
        when (effectiveView) {
            CarView.REAR_ROAD -> RearHighwayCardContent(
                carModel = carModel,
                carPaint = carPaint,
                sceneStyle = sceneStyle,
                accent = accent.color,
                dark = dark,
                phase = dayPhase,
                weather = sceneWeather,
                nightSky = nightSky,
                roadPhase = roadPhase,
                radarPhase = radarPhase,
                roadCurve = roadCurve,
                envSec = envSec,
                stopped = stopped,
                bobDp = bobDp,
                swayDp = swayDp,
            )
            CarView.FRONT_ROLLING -> FrontRollingCardContent(
                carModel = carModel,
                carPaint = carPaint,
                sceneStyle = sceneStyle,
                accent = accent.color,
                dark = dark,
                phase = dayPhase,
                weather = sceneWeather,
                nightSky = nightSky,
                roadPhase = roadPhase,
                radarPhase = radarPhase,
                envSec = envSec,
                stopped = stopped,
                wheelDeg = wheelDeg,
                bobDp = bobDp,
            )
        }

        if (sceneStyle == CarSceneStyle.LIVING) {
            // Foreground atmospheric weather overlay (rain streaks, storm lightning, fog, snow)
            Canvas(Modifier.fillMaxSize()) {
                drawLivingWeatherOverlay(dayPhase, sceneWeather, envSec, size.height * 0.44f)
            }

            // Live GPS compass ribbon + high-contrast GPS speed HUD at the top of the card
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CompassRibbon(smoothHeading, Modifier.fillMaxWidth(0.86f).height(34.dp))
                Spacer(Modifier.height(4.dp))
                val textShadow = Shadow(Color(0xA6000000), Offset(0f, 3f), 10f)
                when {
                    !ready -> Pill(stringResource(R.string.gps_off), onClick = onAllowLocation)
                    kmh == null -> {
                        BasicText(
                            "0",
                            style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 104.sp, lineHeight = 98.sp, fontFamily = Digits, shadow = textShadow),
                        )
                        BasicText(
                            stringResource(R.string.gps_wait),
                            style = TextStyle(color = Color.White.copy(alpha = 0.85f), fontSize = 24.sp, fontWeight = FontWeight.Medium, shadow = textShadow),
                        )
                    }
                    else -> {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BasicText(
                                kmh.toString(),
                                style = TextStyle(color = Color.White, fontSize = 108.sp, lineHeight = 100.sp, fontFamily = Digits, shadow = textShadow),
                            )
                            BasicText(
                                stringResource(R.string.kmh),
                                style = TextStyle(color = Color.White.copy(alpha = 0.90f), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, shadow = textShadow),
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                        }
                    }
                }
            }
        } else {
            // Classic centered GPS speed readout matching Light/Dark palette
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when {
                    !ready -> Pill(stringResource(R.string.gps_off), onClick = onAllowLocation)
                    kmh == null -> {
                        BasicText("0", style = TextStyle(color = Ink.copy(alpha = 0.45f), fontSize = 112.sp, lineHeight = 104.sp, fontFamily = Digits))
                        Txt(stringResource(R.string.gps_wait), 26, Dim)
                    }
                    else -> {
                        BasicText(kmh.toString(), style = TextStyle(color = Ink, fontSize = 116.sp, lineHeight = 108.sp, fontFamily = Digits))
                        Txt(stringResource(R.string.kmh), 28, Dim)
                    }
                }
            }
        }
    }
}

private val COMPASS_LABELS = listOf(
    0f to "N", 45f to "NE", 90f to "E", 135f to "SE",
    180f to "S", 225f to "SW", 270f to "W", 315f to "NW",
)

/** Compact scrolling heading ribbon inspired by modern automotive digital clusters. */
@Composable
private fun CompassRibbon(headingDeg: Float, modifier: Modifier = Modifier) {
    val shadow = Shadow(Color(0xA0000000), Offset(0f, 2f), 6f)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val wDp = maxWidth
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val tri = Path().apply {
                moveTo(cx, 8f)
                lineTo(cx - 7f, 0f)
                lineTo(cx + 7f, 0f)
                close()
            }
            drawPath(tri, Color.White.copy(alpha = 0.92f))
            for (deg in 0 until 360 step 15) {
                var delta = ((deg - headingDeg + 540f) % 360f) - 180f
                if (delta < -180f) delta += 360f
                if (abs(delta) > 78f || deg % 45 == 0) continue
                val frac = 0.5f + delta / 160f
                val fade = (1f - abs(delta) / 78f).coerceIn(0f, 1f)
                val x = frac * size.width
                drawLine(Color.White.copy(alpha = 0.45f * fade), Offset(x, size.height * 0.42f), Offset(x, size.height * 0.72f), 2f)
            }
        }
        for ((deg, label) in COMPASS_LABELS) {
            var delta = ((deg - headingDeg + 540f) % 360f) - 180f
            if (delta < -180f) delta += 360f
            if (abs(delta) > 78f) continue
            val fade = (1f - abs(delta) / 78f).coerceIn(0f, 1f)
            val offsetX = wDp * (delta / 160f)
            val bold = abs(delta) < 18f
            BasicText(
                label,
                style = TextStyle(
                    color = Color.White.copy(alpha = (0.35f + 0.65f * fade)),
                    fontSize = if (bold) 24.sp else 20.sp,
                    fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
                    shadow = shadow,
                ),
                modifier = Modifier.offset(x = offsetX, y = 4.dp),
            )
        }
    }
}

@Composable
private fun BoxScope.RearHighwayCardContent(
    carModel: CarModel,
    carPaint: CarPaint,
    sceneStyle: CarSceneStyle,
    accent: Color,
    dark: Boolean,
    phase: DayPhase,
    weather: SceneWeather,
    nightSky: NightSky,
    roadPhase: Float,
    radarPhase: Float,
    roadCurve: Float,
    envSec: Float,
    stopped: Boolean,
    bobDp: Float,
    swayDp: Float,
) {
    val carBmp = rememberPaintedCar(carModel.rearRes, carModel.rearMaskRes, carPaint)
    Canvas(Modifier.fillMaxSize()) {
        if (sceneStyle == CarSceneStyle.LIVING) {
            val horizonY = size.height * 0.44f
            drawLivingSkyAndHorizon(phase, weather, nightSky, envSec, horizonY)
            drawLivingRearRoad(phase, weather, nightSky, accent, roadPhase, envSec, stopped, horizonY, roadCurve)
        } else {
            drawClassicRearHighway(accent, dark, roadPhase, radarPhase, roadCurve)
        }
    }

    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 26.dp)
            .offset(x = (swayDp + roadCurve * 7f).dp, y = bobDp.dp)
            .graphicsLayer { rotationZ = roadCurve * 2.2f }
            .fillMaxWidth(0.57f)
            .aspectRatio(600f / 540f),
    ) {
        if (carBmp != null) {
            Image(carBmp, carModel.fullName, Modifier.fillMaxSize())
        }
        val lampBoost = if (sceneStyle == CarSceneStyle.LIVING) {
            (if (stopped) 1.35f else 0.78f) * (if (phase == DayPhase.DAY) 0.55f else 1.0f)
        } else {
            if (stopped) 1.25f else 0.90f
        }
        Canvas(Modifier.fillMaxSize()) {
            val r = size.width * (if (stopped) 0.155f else 0.130f)
            val leftLamp = Offset(size.width * 0.145f, size.height * 0.525f)
            val rightLamp = Offset(size.width * 0.855f, size.height * 0.525f)
            val coreAlpha = (0.48f * lampBoost).coerceAtMost(0.78f)
            val midAlpha = (0.20f * lampBoost).coerceAtMost(0.38f)
            drawCircle(
                Brush.radialGradient(0f to Color(0xFFFF2030).copy(alpha = coreAlpha), 0.5f to Color(0xFFFF1020).copy(alpha = midAlpha), 1f to Color.Transparent, center = leftLamp, radius = r),
                r,
                leftLamp,
            )
            drawCircle(
                Brush.radialGradient(0f to Color(0xFFFF2030).copy(alpha = coreAlpha), 0.5f to Color(0xFFFF1020).copy(alpha = midAlpha), 1f to Color.Transparent, center = rightLamp, radius = r),
                r,
                rightLamp,
            )
        }
    }
}

@Composable
private fun BoxScope.FrontRollingCardContent(
    carModel: CarModel,
    carPaint: CarPaint,
    sceneStyle: CarSceneStyle,
    accent: Color,
    dark: Boolean,
    phase: DayPhase,
    weather: SceneWeather,
    nightSky: NightSky,
    roadPhase: Float,
    radarPhase: Float,
    envSec: Float,
    stopped: Boolean,
    wheelDeg: Float,
    bobDp: Float,
) {
    val frontRes = carModel.frontRes ?: return
    val frontMaskRes = carModel.frontMaskRes ?: return
    val carBmp = rememberPaintedCar(frontRes, frontMaskRes, carPaint)
    Canvas(Modifier.fillMaxSize()) {
        if (sceneStyle == CarSceneStyle.LIVING) {
            val horizonY = size.height * 0.44f
            drawLivingSkyAndHorizon(phase, weather, nightSky, envSec, horizonY)
            drawLivingFrontRoad(phase, weather, accent, roadPhase, horizonY)
        } else {
            drawClassicFrontRoad(accent, dark, roadPhase, radarPhase)
        }
    }

    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 26.dp)
            .offset(y = bobDp.dp)
            .fillMaxWidth(0.91f)
            .aspectRatio(960f / 543f),
    ) {
        if (carBmp != null) {
            Image(carBmp, carModel.fullName, Modifier.fillMaxSize())
        }
        val wheels = carModel.wheels
        if (wheels != null && !stopped) {
            Canvas(Modifier.fillMaxSize()) {
                drawSpinningWheel(
                    cx = size.width * wheels.rearCx,
                    cy = size.height * wheels.rearCy,
                    rx = size.width * wheels.rearRx,
                    ry = size.height * wheels.rearRy,
                    angleDeg = wheelDeg,
                )
                drawSpinningWheel(
                    cx = size.width * wheels.frontCx,
                    cy = size.height * wheels.frontCy,
                    rx = size.width * wheels.frontRx,
                    ry = size.height * wheels.frontRy,
                    angleDeg = wheelDeg,
                )
            }
        }
    }
}

private fun DrawScope.drawClassicRearHighway(accent: Color, dark: Boolean, roadPhase: Float, radarPhase: Float, roadCurve: Float = 0f) {
    val w = size.width
    val h = size.height
    val cx = w * 0.50f
    val horizonY = h * 0.34f
    val bottomY = h
    val roadH = bottomY - horizonY
    val topHalfW = w * 0.045f
    val botHalfW = w * 0.52f

    fun yAt(z: Float): Float = horizonY + roadH * z.pow(2.1f)
    fun halfWAt(z: Float): Float = topHalfW + (botHalfW - topHalfW) * z.pow(2.1f)
    fun centerAt(z: Float): Float = cx + roadCurve * w * 0.40f * (1f - z).pow(2.0f)

    // 1) Studio theme glow behind the car & horizon
    val glowCenter = Offset(cx, h * 0.62f)
    val glowR = w * 0.68f
    drawCircle(
        Brush.radialGradient(
            0f to accent.copy(alpha = if (dark) 0.42f else 0.20f),
            0.52f to accent.copy(alpha = if (dark) 0.16f else 0.07f),
            1f to Color.Transparent,
            center = glowCenter,
            radius = glowR,
        ),
        glowR,
        glowCenter,
    )

    // 2) Perspective curved road surface (10 lightweight steps)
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
    val roadTop = if (dark) Color(0xFF14161E).copy(alpha = 0.72f) else Color(0xFFD6DFEB).copy(alpha = 0.75f)
    val roadMid = if (dark) Color(0xFF0E1016).copy(alpha = 0.90f) else Color(0xFFC3CFE0).copy(alpha = 0.92f)
    val roadBot = if (dark) Color(0xFF0A0B0F).copy(alpha = 0.95f) else Color(0xFFB3C2D6).copy(alpha = 0.96f)
    drawPath(
        roadPath,
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.16f to roadTop,
            0.85f to roadMid,
            1f to roadBot,
            startY = horizonY,
            endY = bottomY,
        ),
    )

    // 3) Subtle scrolling perspective ribs following the curve
    val ribCount = 6
    for (i in 0 until ribCount) {
        val z = ((i + roadPhase) / ribCount).coerceIn(0.04f, 1f)
        val y = yAt(z)
        val hw = halfWAt(z) * 0.96f
        val rcx = centerAt(z)
        val alpha = (sin(z * PI).toFloat() * (if (dark) 0.12f else 0.18f)).coerceIn(0f, 0.20f)
        drawLine(accent.copy(alpha = alpha), Offset(rcx - hw, y), Offset(rcx + hw, y), strokeWidth = (1.5f + 2f * z) * density)
    }

    // 4) Crisp glowing curved outer highway rails
    val railBrush = Brush.verticalGradient(
        0f to Color.Transparent,
        0.18f to accent.copy(alpha = 0.65f),
        0.85f to accent.copy(alpha = 0.92f),
        1f to accent.copy(alpha = 0.50f),
        startY = horizonY,
        endY = bottomY,
    )
    for (side in floatArrayOf(-1f, 1f)) {
        val railPath = Path().apply {
            for (s in 0..steps) {
                val z = s.toFloat() / steps
                val x = centerAt(z) + halfWAt(z) * side
                val y = yAt(z)
                if (s == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(railPath, railBrush, style = Stroke(width = 4.5f * density))
    }

    // 5) Streaming white perspective lane dashes following the curve
    val dashCount = 5
    for (lane in floatArrayOf(-0.40f, 0.40f)) {
        for (i in 0 until dashCount) {
            val z0 = (i + roadPhase) / dashCount
            val z1 = (z0 + 0.095f).coerceAtMost(1f)
            if (z0 <= 0.05f || z0 >= 0.97f) continue
            val y0 = yAt(z0)
            val y1 = yAt(z1)
            val x0 = centerAt(z0) + halfWAt(z0) * lane
            val x1 = centerAt(z1) + halfWAt(z1) * lane
            val alpha = (sin(z0 * PI).toFloat() * 0.88f).coerceIn(0f, 0.88f)
            drawLine(
                Color.White.copy(alpha = alpha),
                Offset(x0, y0),
                Offset(x1, y1),
                strokeWidth = (2.2f + 6.0f * z0) * density,
                cap = StrokeCap.Round,
            )
        }
    }

    // 6) Pulsing elliptical radar rings + dotted sonar circle beneath the car
    val radarCenter = Offset(cx, h * 0.86f)
    for (i in 0 until 3) {
        val p = (radarPhase + i / 3f) % 1f
        val rx = w * (0.16f + p * 0.28f)
        val ry = rx * 0.23f
        val a = ((1f - p).pow(1.4f) * 0.58f).coerceIn(0f, 0.58f)
        drawOval(
            color = accent.copy(alpha = a),
            topLeft = Offset(radarCenter.x - rx, radarCenter.y - ry),
            size = Size(rx * 2f, ry * 2f),
            style = Stroke(width = (3.0f * (1f - p * 0.35f)) * density),
        )
    }
    val dotRx = w * 0.29f
    val dotRy = dotRx * 0.22f
    val dots = 30
    for (i in 0 until dots) {
        val ang = (i.toFloat() / dots + radarPhase * 0.15f) * 2f * PI.toFloat()
        val dx = radarCenter.x + cos(ang) * dotRx
        val dy = radarCenter.y + sin(ang) * dotRy
        val a = 0.30f + 0.35f * ((sin(ang) + 1f) * 0.5f)
        drawCircle(accent.copy(alpha = a), radius = 2.6f * density, center = Offset(dx, dy))
    }

    // 7) Ground contact shadow & subtle red taillight ground reflection
    val shadowCenter = Offset(cx, h * 0.90f)
    val shadowRx = w * 0.28f
    withTransform({ scale(1f, 0.22f, shadowCenter) }) {
        drawCircle(
            Brush.radialGradient(
                0f to Color.Black.copy(alpha = if (dark) 0.85f else 0.45f),
                0.65f to Color.Black.copy(alpha = if (dark) 0.50f else 0.22f),
                1f to Color.Transparent,
                center = shadowCenter,
                radius = shadowRx,
            ),
            shadowRx,
            shadowCenter,
        )
    }
    val tailRef = Offset(cx, h * 0.94f)
    val tailR = w * 0.22f
    withTransform({ scale(1f, 0.22f, tailRef) }) {
        drawCircle(
            Brush.radialGradient(0f to Color(0x40FF1E2D), 0.6f to Color(0x16FF1E2D), 1f to Color.Transparent, center = tailRef, radius = tailR),
            tailR,
            tailRef,
        )
    }
}

private fun DrawScope.drawClassicFrontRoad(accent: Color, dark: Boolean, roadPhase: Float, radarPhase: Float) {
    val w = size.width
    val h = size.height
    val glowCenter = Offset(w * 0.50f, h * 0.64f)
    val glowR = w * 0.65f
    drawCircle(
        Brush.radialGradient(
            0f to accent.copy(alpha = if (dark) 0.36f else 0.18f),
            0.55f to accent.copy(alpha = if (dark) 0.12f else 0.06f),
            1f to Color.Transparent,
            center = glowCenter,
            radius = glowR,
        ),
        glowR,
        glowCenter,
    )

    val center = Offset(w * 0.48f, h * 0.86f)
    for (i in 0 until 3) {
        val p = (radarPhase + i / 3f) % 1f
        val rx = w * (0.20f + p * 0.30f)
        val ry = rx * 0.22f
        val a = ((1f - p).pow(1.4f) * 0.48f).coerceIn(0f, 0.48f)
        drawOval(
            color = accent.copy(alpha = a),
            topLeft = Offset(center.x - rx, center.y - ry),
            size = Size(rx * 2f, ry * 2f),
            style = Stroke(width = (2.8f * (1f - p * 0.4f)) * density),
        )
    }

    val streakTracks = listOf(
        Pair(Offset(w * 0.98f, h * 0.78f), Offset(w * 0.02f, h * 0.64f)),
        Pair(Offset(w * 1.00f, h * 0.89f), Offset(w * 0.00f, h * 0.74f)),
        Pair(Offset(w * 0.96f, h * 0.98f), Offset(w * 0.04f, h * 0.85f)),
    )
    val dashCount = 4
    val mainLineColor = if (dark) Color.White else Color(0xFF64748B)
    streakTracks.forEachIndexed { idx, (start, end) ->
        val phaseShift = (roadPhase + idx * 0.27f) % 1f
        for (i in 0 until dashCount) {
            val t0 = (i + phaseShift) / dashCount
            val t1 = (t0 + 0.12f).coerceAtMost(1f)
            val p0 = Offset(start.x + (end.x - start.x) * t0, start.y + (end.y - start.y) * t0)
            val p1 = Offset(start.x + (end.x - start.x) * t1, start.y + (end.y - start.y) * t1)
            val alpha = (sin(t0 * PI).toFloat() * (if (idx == 1) 0.50f else 0.30f)).coerceIn(0f, 0.52f)
            drawLine(
                color = if (idx == 1) mainLineColor.copy(alpha = alpha) else accent.copy(alpha = alpha),
                start = p0,
                end = p1,
                strokeWidth = (if (idx == 1) 4.5f else 3.0f) * density,
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun DrawScope.drawLivingFrontRoad(
    phase: DayPhase,
    weather: SceneWeather,
    accent: Color,
    roadPhase: Float,
    horizonY: Float,
) {
    val w = size.width
    val h = size.height
    val wet = weather == SceneWeather.RAIN || weather == SceneWeather.STORM
    val roadTop = when {
        wet && phase == DayPhase.NIGHT -> Color(0xFF141B29)
        wet -> Color(0xFF434C5A)
        phase == DayPhase.DAY -> Color(0xFF5D6572)
        phase == DayPhase.DAWN -> Color(0xFF51464E)
        phase == DayPhase.SUNSET -> Color(0xFF503A38)
        else -> Color(0xFF161B26)
    }
    val roadBot = when {
        phase == DayPhase.DAY -> Color(0xFF343A44)
        phase == DayPhase.NIGHT -> Color(0xFF0A0D14)
        else -> Color(0xFF231E24)
    }
    drawRect(
        brush = Brush.verticalGradient(0f to roadTop, 1f to roadBot, startY = horizonY, endY = h),
        topLeft = Offset(0f, horizonY),
        size = Size(w, h - horizonY),
    )

    val streakTracks = listOf(
        Pair(Offset(w * 0.98f, h * 0.78f), Offset(w * 0.02f, h * 0.64f)),
        Pair(Offset(w * 1.00f, h * 0.89f), Offset(w * 0.00f, h * 0.74f)),
        Pair(Offset(w * 0.96f, h * 0.98f), Offset(w * 0.04f, h * 0.85f)),
    )
    val dashCount = 4
    streakTracks.forEachIndexed { idx, (start, end) ->
        val phaseShift = (roadPhase + idx * 0.27f) % 1f
        for (i in 0 until dashCount) {
            val t0 = (i + phaseShift) / dashCount
            val t1 = (t0 + 0.12f).coerceAtMost(1f)
            val p0 = Offset(start.x + (end.x - start.x) * t0, start.y + (end.y - start.y) * t0)
            val p1 = Offset(start.x + (end.x - start.x) * t1, start.y + (end.y - start.y) * t1)
            val alpha = (sin(t0 * PI).toFloat() * (if (idx == 1) 0.56f else 0.30f)).coerceIn(0f, 0.58f)
            drawLine(
                color = if (idx == 1) Color.White.copy(alpha = alpha) else accent.copy(alpha = alpha),
                start = p0,
                end = p1,
                strokeWidth = (if (idx == 1) 4.5f else 3.0f) * density,
                cap = StrokeCap.Round,
            )
        }
    }

    val sc = Offset(w * 0.48f, h * 0.89f)
    val sr = w * 0.42f
    withTransform({ scale(1f, 0.20f, sc) }) {
        drawCircle(
            Brush.radialGradient(0f to Color.Black.copy(alpha = 0.68f), 1f to Color.Transparent, center = sc, radius = sr),
            sr,
            sc,
        )
    }
}

private fun DrawScope.drawSpinningWheel(cx: Float, cy: Float, rx: Float, ry: Float, angleDeg: Float) {
    withTransform({
        translate(cx, cy)
        scale(rx, ry, Offset.Zero)
    }) {
        drawCircle(Color(0xE0181C24), radius = 0.96f, center = Offset.Zero)
        drawCircle(Color(0xFFC8D0DC), radius = 0.93f, center = Offset.Zero, style = Stroke(width = 0.12f))
        drawCircle(Color(0x38DCE4F0), radius = 0.68f, center = Offset.Zero, style = Stroke(width = 0.34f))
        withTransform({ rotate(angleDeg, Offset.Zero) }) {
            for (s in 0 until 5) {
                val baseRad = s * (2f * PI.toFloat() / 5f)
                for (delta in floatArrayOf(-0.14f, 0.14f)) {
                    val a = baseRad + delta
                    drawLine(
                        color = Color(0xFFD6DCE6),
                        start = Offset(cos(a) * 0.22f, sin(a) * 0.22f),
                        end = Offset(cos(a) * 0.88f, sin(a) * 0.88f),
                        strokeWidth = 0.13f,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        drawCircle(Color(0xFF232731), radius = 0.24f, center = Offset.Zero)
        drawCircle(Color(0xFF9AA2B2), radius = 0.24f, center = Offset.Zero, style = Stroke(width = 0.05f))
    }
}
