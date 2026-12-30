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

/** Hint extracted from Google Maps' upcoming turn banner so the route can bend at the target intersection. */
data class TurnHint(
    val distMeters: Double? = null,
    val dir: TurnDir = TurnDir.UNKNOWN,
    val hasPriorityTarget: Boolean = false,
)

/**
 * Traces ONE single continuous road polyline starting right under the car and continuing
 * forward along the road the car is driving on, bending onto the upcoming target road/turn
 * indicated by [turnHint] when approaching that intersection.
 */
fun traceForwardRoad(
    car: GeoPt,
    headingDeg: Double,
    segments: List<RoadSeg>,
    maxMeters: Double = 12_000.0,
    turnHint: TurnHint? = null,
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
    fun signedAngleDiff(from: Double, to: Double): Double {
        var d = (to - from + 540.0) % 360.0 - 180.0
        if (d <= -180.0) d += 360.0
        return d
    }
    fun angleDiff(a: Double, b: Double): Double = abs(signedAngleDiff(a, b))

    fun projectToEdge(px: Double, py: Double, a: GeoPt, b: GeoPt): Pair<Double, GeoPt> {
        val ax = dx(a.lon); val ay = dy(a.lat)
        val bx = dx(b.lon); val by = dy(b.lat)
        val vx = bx - ax; val vy = by - ay
        val len2 = vx * vx + vy * vy
        val t = if (len2 < 0.25) 0.0 else (((px - ax) * vx + (py - ay) * vy) / len2).coerceIn(0.0, 1.0)
        val qx = ax + t * vx; val qy = ay + t * vy
        return hypot(px - qx, py - qy) to GeoPt(
            lat = a.lat + t * (b.lat - a.lat),
            lon = a.lon + t * (b.lon - a.lon),
        )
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

    fun inTurnWindow(distSoFar: Double): Boolean {
        val target = turnHint?.distMeters ?: return distSoFar in 15.0..1_600.0
        val tol = max(160.0, target * 0.45)
        return distSoFar in max(10.0, target - tol)..(target + tol)
    }

    // Walk along a segment edge-by-edge, optionally stopping early if a priority target road crosses it
    // inside the upcoming turn window (e.g. a straight avenue crossed by Highway 2016 at 400m).
    val startSeg = segments[bestSegIdx]
    var turnedToPriority = startSeg.priority
    var turnTaken = false
    val priorityIndices = if (turnHint?.hasPriorityTarget == true && !turnedToPriority) {
        segments.indices.filter { segments[it].priority }
    } else {
        emptyList()
    }

    fun findCrossingPriorityPoint(a: GeoPt, b: GeoPt, baseDist: Double): GeoPt? {
        if (priorityIndices.isEmpty() || turnedToPriority) return null
        val segLen = distM(a, b)
        if (segLen < 1.0) return null
        val steps = (segLen / 20.0).toInt().coerceIn(1, 30)
        for (st in 1..steps) {
            val frac = st.toDouble() / steps
            val probeDist = baseDist + segLen * frac
            if (!inTurnWindow(probeDist)) continue
            val probe = GeoPt(a.lat + frac * (b.lat - a.lat), a.lon + frac * (b.lon - a.lon))
            val px = dx(probe.lon); val py = dy(probe.lat)
            for (pIdx in priorityIndices) {
                if (used[pIdx]) continue
                val pts = segments[pIdx].points
                for (k in 0 until pts.lastIndex) {
                    val (d, snap) = projectToEdge(px, py, pts[k], pts[k + 1])
                    if (d <= 22.0) return snap
                }
            }
        }
        return null
    }

    // Walk forward from the projected car position along the starting segment
    used[bestSegIdx] = true
    var curRank = startSeg.rank
    appendPt(bestProj)
    run {
        var prev = bestProj
        val indices: IntProgression = if (bestDir > 0) (bestEdgeIdx + 1) until startSeg.points.size else bestEdgeIdx downTo 0
        for (i in indices) {
            val next = startSeg.points[i]
            val cross = findCrossingPriorityPoint(prev, next, totalM)
            if (cross != null) {
                appendPt(cross)
                break
            }
            if (!appendPt(next)) break
            prev = next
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

    // 2. Stitch ONE continuing segment at a time across tile boundaries, target turns & wide intersections
    var hops = 0
    while (totalM < maxMeters && hops < 220) {
        val tip = result.last()
        val tipX = dx(tip.lon)
        val tipY = dy(tip.lat)
        val curB = tailBearing()
        val nearTurn = turnHint != null && !turnTaken && inTurnWindow(totalM)
        var nextSegIdx = -1
        var nextProj = tip
        var nextFirstIdx = 0
        var nextDir = 1
        var nextScore = Double.POSITIVE_INFINITY
        var nextIsIntentionalTurn = false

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
                val (d, proj) = projectToEdge(tipX, tipY, pts[k], pts[k + 1])
                if (d < nearDist) {
                    nearDist = d
                    nearEdge = k
                    nearPt = proj
                }
            }
            if (nearEdge < 0) continue

            // Switching onto a Google-Maps target road (priority) or executing an explicit left/right turn near turnDistMeters
            val joiningTargetPriority = !turnedToPriority && seg.priority && nearDist <= 34.0 &&
                (turnHint == null || turnHint.distMeters == null || inTurnWindow(totalM))

            // If jumping across a gap > 10m (without turning onto target road), ensure we jump roughly forward
            if (nearDist > 10.0 && !joiningTargetPriority) {
                val jumpAngle = angleDiff(curB, bearing(tip, nearPt))
                if (jumpAngle > 95.0) continue
            }

            for (dir in intArrayOf(1, -1)) {
                val firstIdx = if (dir > 0) nearEdge + 1 else nearEdge
                if (firstIdx !in pts.indices) continue
                val (remM, outB) = remainingForward(pts, nearPt, firstIdx, dir)
                if (remM < 8.0 || outB == null) continue
                val signed = signedAngleDiff(curB, outB)
                val turn = abs(signed)

                val matchesExplicitDir = nearTurn && nearDist <= 30.0 && when (turnHint?.dir) {
                    TurnDir.LEFT -> signed in -135.0..-32.0
                    TurnDir.RIGHT -> signed in 32.0..135.0
                    TurnDir.UTURN -> turn >= 120.0
                    else -> false
                }

                val maxTurn = when {
                    joiningTargetPriority && turnHint?.dir == TurnDir.UTURN -> 178.0
                    joiningTargetPriority -> 135.0
                    matchesExplicitDir -> 135.0
                    nearDist <= 26.0 -> 78.0
                    else -> 36.0
                }
                if (turn > maxTurn) continue

                val priorityBonus = when {
                    joiningTargetPriority -> {
                        val dirBonus = when {
                            turnHint?.dir == TurnDir.LEFT && signed < -15.0 -> 35.0
                            turnHint?.dir == TurnDir.RIGHT && signed > 15.0 -> 35.0
                            turnHint?.dir == TurnDir.UTURN && turn > 110.0 -> 45.0
                            else -> 0.0
                        }
                        110.0 + dirBonus
                    }
                    seg.priority -> 48.0
                    else -> 0.0
                }
                val explicitTurnBonus = if (matchesExplicitDir && !joiningTargetPriority) 65.0 else 0.0
                val turnWeight = if (joiningTargetPriority || matchesExplicitDir) 0.25 else 0.85

                val score = nearDist * 1.35 +
                    turn * turnWeight -
                    priorityBonus -
                    explicitTurnBonus -
                    (if (seg.rank == curRank) 14.0 else 0.0) -
                    seg.rank * 3.0
                if (score < nextScore) {
                    nextScore = score
                    nextSegIdx = sIdx
                    nextProj = nearPt
                    nextFirstIdx = firstIdx
                    nextDir = dir
                    nextIsIntentionalTurn = joiningTargetPriority || matchesExplicitDir
                }
            }
        }

        if (nextSegIdx < 0) break
        used[nextSegIdx] = true
        val seg = segments[nextSegIdx]
        if (seg.priority) turnedToPriority = true
        if (nextIsIntentionalTurn) turnTaken = true
        curRank = seg.rank
        val pts = seg.points
        if (!appendPt(nextProj)) break
        var prev = nextProj
        var idx = nextFirstIdx
        while (idx in pts.indices) {
            val pt = pts[idx]
            val cross = if (!turnedToPriority) findCrossingPriorityPoint(prev, pt, totalM) else null
            if (cross != null) {
                appendPt(cross)
                break
            }
            if (!appendPt(pt)) break
            prev = pt
            idx += nextDir
        }
        hops++
    }

    return if (result.size >= 2) result else emptyList()
}

/**
 * Splits a traced polyline at [meters] from the start into (frontSegment, tailSegment),
 * sharing the exact interpolated split point so traffic congestion and normal route layers join seamlessly.
 */
fun splitRouteAtDistance(points: List<GeoPt>, meters: Double): Pair<List<GeoPt>, List<GeoPt>> {
    if (points.size < 2 || meters <= 0.0) return emptyList<GeoPt>() to points
    val cosLat = cos(Math.toRadians(points.first().lat)).coerceAtLeast(0.1)
    fun distM(a: GeoPt, b: GeoPt) = hypot((b.lon - a.lon) * cosLat * 111_320.0, (b.lat - a.lat) * 110_540.0)

    val front = ArrayList<GeoPt>(points.size)
    front.add(points[0])
    var acc = 0.0
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val step = distM(a, b)
        if (acc + step >= meters && step > 0.01) {
            val frac = ((meters - acc) / step).coerceIn(0.0, 1.0)
            val split = GeoPt(a.lat + frac * (b.lat - a.lat), a.lon + frac * (b.lon - a.lon))
            front.add(split)
            val tail = ArrayList<GeoPt>(points.size - i + 1)
            tail.add(split)
            for (j in i until points.size) tail.add(points[j])
            return front to tail
        }
        front.add(b)
        acc += step
    }
    return front to emptyList()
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
