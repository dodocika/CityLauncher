package app.carlauncher

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.*

data class GeoPt(val lat: Double, val lon: Double)

data class RoadSeg(
    val points: List<GeoPt>,
    val rank: Int,
    val priority: Boolean = false,
)

/**
 * Traces ONE single continuous road polyline starting right under the car and continuing
 * forward along the road the car is driving on (never branching onto side roads).
 *
 * Works both on numbered highways (preferring [RoadSeg.priority] segments matching Google Maps'
 * route ref/name) and on unnamed rural/local roads using the rendered vector road geometry.
 */
fun traceForwardRoad(
    car: GeoPt,
    headingDeg: Double,
    segments: List<RoadSeg>,
    maxMeters: Double = 12_000.0,
): List<GeoPt> {
    if (segments.isEmpty()) return emptyList()
    val cosLat = cos(Math.toRadians(car.lat)).coerceAtLeast(0.1)

    fun dx(lon: Double) = (lon - car.lon) * cosLat * 111_320.0
    fun dy(lat: Double) = (lat - car.lat) * 110_540.0
    fun distM(a: GeoPt, b: GeoPt): Double = hypot((b.lon - a.lon) * cosLat * 111_320.0, (b.lat - a.lat) * 110_540.0)
    fun bearing(a: GeoPt, b: GeoPt): Double {
        val x = (b.lon - a.lon) * cosLat * 111_320.0
        val y = (b.lat - a.lat) * 110_540.0
        return (Math.toDegrees(atan2(x, y)) + 360.0) % 360.0
    }
    fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360.0
        return if (d > 180.0) 360.0 - d else d
    }

    // 1. Find the single best starting edge directly beneath the car aligned with travel heading
    var bestSegIdx = -1
    var bestEdgeIdx = 0
    var bestDir = 1
    var bestProj = car
    var bestScore = Double.POSITIVE_INFINITY

    val carX = 0.0
    val carY = 0.0
    for (sIdx in segments.indices) {
        val seg = segments[sIdx]
        val pts = seg.points
        if (pts.size < 2) continue
        for (i in 0 until pts.lastIndex) {
            val ax = dx(pts[i].lon); val ay = dy(pts[i].lat)
            val bx = dx(pts[i + 1].lon); val by = dy(pts[i + 1].lat)
            val vx = bx - ax; val vy = by - ay
            val len2 = vx * vx + vy * vy
            if (len2 < 0.25) continue
            val t = (((carX - ax) * vx + (carY - ay) * vy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * vx; val py = ay + t * vy
            val d = hypot(carX - px, carY - py)
            if (d > 65.0) continue

            val bFwd = (Math.toDegrees(atan2(vx, vy)) + 360.0) % 360.0
            val bRev = (bFwd + 180.0) % 360.0
            val diffFwd = angleDiff(headingDeg, bFwd)
            val diffRev = angleDiff(headingDeg, bRev)
            val dir = if (diffFwd <= diffRev) 1 else -1
            val ang = min(diffFwd, diffRev)

            val score = d + ang * 0.45 - (if (seg.priority) 22.0 else 0.0) - seg.rank * 3.5
            if (score < bestScore) {
                bestScore = score
                bestSegIdx = sIdx
                bestEdgeIdx = i
                bestDir = dir
                bestProj = GeoPt(
                    lat = pts[i].lat + t * (pts[i + 1].lat - pts[i].lat),
                    lon = pts[i].lon + t * (pts[i + 1].lon - pts[i].lon),
                )
            }
        }
    }
    if (bestSegIdx < 0) return emptyList()

    val used = BooleanArray(segments.size)
    val result = ArrayList<GeoPt>(128)
    var totalM = 0.0

    fun appendPt(p: GeoPt): Boolean {
        if (result.isEmpty()) {
            result.add(p)
            return true
        }
        val prev = result.last()
        val step = distM(prev, p)
        if (step < 0.5) return true
        if (totalM + step >= maxMeters) {
            val frac = ((maxMeters - totalM) / step).coerceIn(0.0, 1.0)
            result.add(GeoPt(prev.lat + frac * (p.lat - prev.lat), prev.lon + frac * (p.lon - prev.lon)))
            totalM = maxMeters
            return false
        }
        result.add(p)
        totalM += step
        return true
    }

    // Walk forward from the projected car position along the starting segment
    used[bestSegIdx] = true
    val startSeg = segments[bestSegIdx]
    var curRank = startSeg.rank
    appendPt(bestProj)
    if (bestDir > 0) {
        for (i in (bestEdgeIdx + 1) until startSeg.points.size) {
            if (!appendPt(startSeg.points[i])) break
        }
    } else {
        for (i in bestEdgeIdx downTo 0) {
            if (!appendPt(startSeg.points[i])) break
        }
    }

    fun tailBearing(): Double {
        if (result.size < 2) return headingDeg
        val tip = result.last()
        for (i in result.lastIndex - 1 downTo 0) {
            if (distM(result[i], tip) >= 15.0 || i == 0) {
                return bearing(result[i], tip)
            }
        }
        return headingDeg
    }

    fun remainingForward(pts: List<GeoPt>, origin: GeoPt, nextVertexIdx: Int, dir: Int): Pair<Double, Double?> {
        var acc = 0.0
        var prev = origin
        var outB: Double? = null
        var idx = nextVertexIdx
        while (idx in pts.indices) {
            val p = pts[idx]
            val d = distM(prev, p)
            acc += d
            if (outB == null && distM(origin, p) >= 12.0) {
                outB = bearing(origin, p)
            }
            prev = p
            idx += dir
            if (acc >= 80.0 && outB != null) break
        }
        if (outB == null && acc >= 1.5) outB = bearing(origin, prev)
        return acc to outB
    }

    // 2. Stitch ONE continuing segment at a time across tile boundaries, T-junctions & wide intersections
    var hops = 0
    while (totalM < maxMeters && hops < 220) {
        val tip = result.last()
        val tipX = dx(tip.lon)
        val tipY = dy(tip.lat)
        val curB = tailBearing()
        var nextSegIdx = -1
        var nextProj = tip
        var nextFirstIdx = 0
        var nextDir = 1
        var nextScore = Double.POSITIVE_INFINITY

        for (sIdx in segments.indices) {
            if (used[sIdx]) continue
            val seg = segments[sIdx]
            val pts = seg.points
            if (pts.size < 2) continue

            // Find closest projected point on ANY edge of this segment (handles mid-way splits & T-junctions)
            var nearEdge = -1
            var nearDist = 48.0
            var nearPt = pts[0]
            for (k in 0 until pts.lastIndex) {
                val ax = dx(pts[k].lon); val ay = dy(pts[k].lat)
                val bx = dx(pts[k + 1].lon); val by = dy(pts[k + 1].lat)
                val vx = bx - ax; val vy = by - ay
                val len2 = vx * vx + vy * vy
                val t = if (len2 < 0.25) 0.0 else (((tipX - ax) * vx + (tipY - ay) * vy) / len2).coerceIn(0.0, 1.0)
                val px = ax + t * vx; val py = ay + t * vy
                val d = hypot(tipX - px, tipY - py)
                if (d < nearDist) {
                    nearDist = d
                    nearEdge = k
                    nearPt = GeoPt(
                        lat = pts[k].lat + t * (pts[k + 1].lat - pts[k].lat),
                        lon = pts[k].lon + t * (pts[k + 1].lon - pts[k].lon),
                    )
                }
            }
            if (nearEdge < 0) continue

            // If jumping across a gap > 10m, ensure we jump roughly forward, not backward onto a parallel lane
            if (nearDist > 10.0) {
                val jumpAngle = angleDiff(curB, bearing(tip, nearPt))
                if (jumpAngle > 95.0) continue
            }

            for (dir in intArrayOf(1, -1)) {
                val firstIdx = if (dir > 0) nearEdge + 1 else nearEdge
                if (firstIdx !in pts.indices) continue
                val (remM, outB) = remainingForward(pts, nearPt, firstIdx, dir)
                if (remM < 8.0 || outB == null) continue
                val turn = angleDiff(curB, outB)
                val maxTurn = if (nearDist <= 26.0) 78.0 else 36.0
                if (turn > maxTurn) continue

                val score = nearDist * 1.35 +
                    turn * 0.85 -
                    (if (seg.priority) 38.0 else 0.0) -
                    (if (seg.rank == curRank) 14.0 else 0.0) -
                    seg.rank * 3.0
                if (score < nextScore) {
                    nextScore = score
                    nextSegIdx = sIdx
                    nextProj = nearPt
                    nextFirstIdx = firstIdx
                    nextDir = dir
                }
            }
        }

        if (nextSegIdx < 0) break
        used[nextSegIdx] = true
        val seg = segments[nextSegIdx]
        curRank = seg.rank
        val pts = seg.points
        if (!appendPt(nextProj)) break
        var idx = nextFirstIdx
        while (idx in pts.indices) {
            if (!appendPt(pts[idx])) break
            idx += nextDir
        }
        hops++
    }

    return if (result.size >= 2) result else emptyList()
}

/**
 * Returns true during daytime and false at night for Auto theme mode.
 * When GPS coordinates are available, computes actual solar elevation angle (switching right
 * around sunrise/sunset for Thailand or any location); falls back to 06:00–17:59 local time.
 */
fun isDaylightNow(
    lat: Double?,
    lon: Double?,
    timeMillis: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault(),
): Boolean {
    if (lat == null || lon == null) {
        val cal = Calendar.getInstance(tz).apply { timeInMillis = timeMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return hour in 6..17
    }
    return solarElevationDeg(lat, lon, timeMillis) > -0.8
}

/** NOAA-style approximate solar elevation angle in degrees (accurate to ~0.3 deg). */
internal fun solarElevationDeg(lat: Double, lon: Double, timeMillis: Long): Double {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = timeMillis }
    val dayOfYear = utc.get(Calendar.DAY_OF_YEAR)
    val utcHour = utc.get(Calendar.HOUR_OF_DAY) +
        utc.get(Calendar.MINUTE) / 60.0 +
        utc.get(Calendar.SECOND) / 3600.0
    val gamma = 2.0 * PI / 365.0 * (dayOfYear - 1 + (utcHour - 12.0) / 24.0)
    val eqTime = 229.18 * (
        0.000075 +
            0.001868 * cos(gamma) -
            0.032077 * sin(gamma) -
            0.014615 * cos(2 * gamma) -
            0.040849 * sin(2 * gamma)
        )
    val decl = 0.006918 -
        0.399912 * cos(gamma) +
        0.070257 * sin(gamma) -
        0.006758 * cos(2 * gamma) +
        0.000907 * sin(2 * gamma) -
        0.002697 * cos(3 * gamma) +
        0.00148 * sin(3 * gamma)
    val trueSolarMin = (utcHour * 60.0 + eqTime + 4.0 * lon + 1440.0) % 1440.0
    val hourAngleRad = Math.toRadians(trueSolarMin / 4.0 - 180.0)
    val latRad = Math.toRadians(lat)
    val sinElev = (sin(latRad) * sin(decl) + cos(latRad) * cos(decl) * cos(hourAngleRad)).coerceIn(-1.0, 1.0)
    return Math.toDegrees(asin(sinElev))
}
