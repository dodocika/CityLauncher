package app.carlauncher.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class LiteLogicTest {

    @Test
    fun webMercatorTileCoordinates_bangkokZoom15() {
        val (tx, ty) = latLonToTileXY(13.7563, 100.5018, 15)
        // Bangkok (13.7563, 100.5018) at zoom 15 is x=25531.897, y=15119.665
        assertEquals(25531, tx.toInt())
        assertEquals(15119, ty.toInt())
        val lightUrl = buildLiteTileUrl(dark = false, z = 15, x = 25531, y = 15119)
        val darkUrl = buildLiteTileUrl(dark = true, z = 15, x = 25531, y = 15119)
        assertTrue(lightUrl.contains("rastertiles/voyager/15/25531/15119.png"))
        assertTrue(darkUrl.contains("dark_all/15/25531/15119.png"))
    }

    @Test
    fun tripAccumulation_tracksDistanceAndResetsAfterBreak() {
        val t0 = 1_700_000_000_000L
        var trip = accumulateTrip(null, null, null, 0L, 13.7500, 100.5000, 15f, t0)
        assertEquals(0.0, trip.meters, 0.01)

        // Move ~111 meters north in 5 seconds (~80 km/h)
        trip = accumulateTrip(trip, 13.7500, 100.5000, t0, 13.7510, 100.5000, 22f, t0 + 5_000L)
        assertTrue("Expected ~111m, got ${trip.meters}", trip.meters in 105.0..118.0)
        assertTrue("Expected avg speed > 70, got ${trip.averageKmh}", trip.averageKmh in 70.0..88.0)

        // Parked drift (< 0.8 m/s) should not add distance
        val afterPark = accumulateTrip(trip, 13.7510, 100.5000, t0 + 5_000L, 13.7511, 100.5000, 0.3f, t0 + 10_000L)
        assertEquals(trip.meters, afterPark.meters, 0.001)

        // After 31-minute break, starts a new trip
        val afterBreak = accumulateTrip(trip, 13.7510, 100.5000, t0 + 5_000L, 13.7520, 100.5000, 10f, t0 + 31 * 60_000L)
        assertEquals(0.0, afterBreak.meters, 150.0)
        assertEquals(t0 + 31 * 60_000L, afterBreak.startMs)
    }

    @Test
    fun speedCameraParsingAndApproachCone() {
        val json = """
            {
              "elements": [
                {"id": 101, "lat": 13.7550, "lon": 100.5000, "tags": {"highway": "speed_camera", "maxspeed": "90", "name:th": "ทางด่วน"}},
                {"id": 102, "lat": 13.7450, "lon": 100.5000, "tags": {"enforcement": "traffic_signals"}}
              ]
            }
        """.trimIndent()
        val cams = parseLiteOverpassCameras(json)
        assertEquals(2, cams.size)
        assertEquals(LiteCameraKind.SPEED, cams[0].kind)
        assertEquals(90, cams[0].maxSpeedKmh)
        assertEquals(LiteCameraKind.RED_LIGHT, cams[1].kind)

        // Heading north (0 deg) from 13.7500 -> camera 101 is ~556m ahead, camera 102 is behind
        val alert = findLiteApproachingCamera(cams, 13.7500, 100.5000, 0f, 100, 800)
        assertNotNull(alert)
        assertEquals(101L, alert!!.camera.id)
        assertTrue(alert.overspeed)
        assertTrue(buildLiteThaiSpeech(alert).contains("ลดความเร็ว"))

        // Heading south (180 deg) -> camera 102 is ~556m ahead
        val southAlert = findLiteApproachingCamera(cams, 13.7500, 100.5000, 180f, 60, 800)
        assertNotNull(southAlert)
        assertEquals(102L, southAlert!!.camera.id)
        assertFalse(southAlert.overspeed)
    }

    @Test
    fun googleMapsNavNotificationParsing() {
        val parsed = parseLiteNavLines(
            listOf("400 ม. · เลี้ยวซ้าย", "ซอย9 / ถนนหมายเลข 2016", "14 นาที · 5.4 กม.", "ออกจากการนำทาง"),
            setOf("ออกจากการนำทาง"),
        )
        assertNotNull(parsed)
        assertEquals("400 ม. · เลี้ยวซ้าย", parsed!!.first)
        assertEquals("ซอย9 / ถนนหมายเลข 2016", parsed.second)
        assertEquals("14 นาที · 5.4 กม.", parsed.third)
        assertEquals(LiteTurnDir.LEFT, extractLiteTurnDirection(parsed.first, parsed.second))
        assertEquals("ถนนหมายเลข 2016", cleanNavDisplayRoad(parsed.second))
        assertEquals("ถนนหมายเลข 2016", extractLiteRouteBadge(parsed.first, parsed.second))
    }

    @Test
    fun weatherAndPlaceParsing() {
        val wx = parseOpenMeteoWeather("""{"current":{"temperature_2m":33.4,"relative_humidity_2m":68.2,"weather_code":0,"is_day":1}}""")
        assertEquals(33, wx.celsius)
        assertEquals(68, wx.humidity)
        assertEquals(R.string.wx_clear, wx.textRes)

        val place = buildLitePlace("ตำบลเหมืองหม้อ", "อำเภอเมืองแพร่", "จังหวัดแพร่")
        assertNotNull(place)
        assertEquals("เหมืองหม้อ", place!!.short)
        assertEquals("เหมืองหม้อ · เมืองแพร่", place.full)
    }

    @Test
    fun solarDaylightDetection_bangkokNoonVsMidnight() {
        val tz = TimeZone.getTimeZone("Asia/Bangkok")
        val noon = Calendar.getInstance(tz).apply { set(2026, Calendar.JUNE, 15, 12, 0, 0) }.timeInMillis
        val midnight = Calendar.getInstance(tz).apply { set(2026, Calendar.JUNE, 15, 0, 0, 0) }.timeInMillis
        assertTrue(isDaylightNow(13.7563, 100.5018, noon, tz))
        assertFalse(isDaylightNow(13.7563, 100.5018, midnight, tz))
    }

    @Test
    fun slotResolution_prefersChosenThenPackageThenLabel() {
        val apps = listOf(
            LiteAppEntry("YouTube", "com.google.android.youtube/.Home"),
            LiteAppEntry("Custom App", "com.example.custom/.Main"),
        )
        assertEquals("com.google.android.youtube/.Home", resolveLiteSlot(SLOT_YOUTUBE, null, apps)?.component)
        assertEquals("com.example.custom/.Main", resolveLiteSlot(SLOT_YOUTUBE, "com.example.custom/.Main", apps)?.component)
        assertNull(resolveLiteSlot(SLOT_RADIO, null, apps))
    }
}
