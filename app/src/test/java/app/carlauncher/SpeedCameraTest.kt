package app.carlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedCameraTest {

    @Test
    fun parsesMaxSpeedAndDirectionTags() {
        assertEquals(90, parseOsmMaxSpeedKmh("90"))
        assertEquals(120, parseOsmMaxSpeedKmh("120 km/h"))
        assertEquals(80, parseOsmMaxSpeedKmh("80;60"))
        assertNull(parseOsmMaxSpeedKmh("TH:urban"))

        assertEquals(0.0, parseOsmDirectionDeg("N")!!, 0.01)
        assertEquals(135.0, parseOsmDirectionDeg("SE")!!, 0.01)
        assertEquals(270.0, parseOsmDirectionDeg("270")!!, 0.01)
        assertEquals(10.0, parseOsmDirectionDeg("370")!!, 0.01)
    }

    @Test
    fun parsesOverpassCameraJsonAndDeduplicates() {
        val sample = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 1001,
                  "lat": 17.2856,
                  "lon": 101.7623,
                  "tags": { "highway": "speed_camera", "maxspeed": "90", "direction": "N", "name:th": "ทางหลวง 201" }
                },
                {
                  "type": "node",
                  "id": 1001,
                  "lat": 17.2856,
                  "lon": 101.7623,
                  "tags": { "highway": "speed_camera" }
                },
                {
                  "type": "node",
                  "id": 1002,
                  "lat": 17.3000,
                  "lon": 101.7700,
                  "tags": { "enforcement": "traffic_signals", "maxspeed": "60" }
                }
              ]
            }
        """.trimIndent()
        val cams = parseOverpassCamerasJson(sample)
        assertEquals(2, cams.size)
        assertEquals(CameraKind.SPEED, cams[0].kind)
        assertEquals(90, cams[0].maxSpeedKmh)
        assertEquals(0.0, cams[0].directionDeg!!, 0.01)
        assertEquals("ทางหลวง 201", cams[0].roadName)
        assertEquals(CameraKind.RED_LIGHT, cams[1].kind)
        assertEquals(60, cams[1].maxSpeedKmh)
    }

    @Test
    fun detectsAheadCameraIgnoresBehindAndFlagsOverspeed() {
        val camAhead = SpeedCamera(1L, 17.0036, 101.0000, CameraKind.SPEED, 90, 0.0, "ทางหลวง 201")
        val camBehind = SpeedCamera(2L, 16.9980, 101.0000, CameraKind.SPEED, 80, 0.0, null)
        val camSideRoad = SpeedCamera(3L, 17.0020, 101.0025, CameraKind.SPEED, 80, null, null)

        // Heading North (0 deg) at 105 km/h -> detects camAhead (~400m) and flags overspeed (> 90 + 3)
        val alert = findApproachingCamera(
            cameras = listOf(camAhead, camBehind, camSideRoad),
            carLat = 17.0000,
            carLon = 101.0000,
            carBearingDeg = 0f,
            speedKmh = 105,
            alertDistanceMeters = 800,
        )
        assertNotNull(alert)
        assertEquals(1L, alert!!.camera.id)
        assertTrue(alert.overspeed)
        assertTrue(alert.distanceMeters in 350.0..450.0)

        val speech = buildThaiCameraSpeech(alert)
        assertTrue(speech.contains("กล้องจับความเร็ว"))
        assertTrue(speech.contains("90"))
        assertTrue(speech.contains("ลดความเร็ว"))

        // Heading South (180 deg) at 70 km/h -> detects camBehind (~222m), NOT camAhead, NOT overspeed
        val southAlert = findApproachingCamera(
            cameras = listOf(camAhead, camBehind),
            carLat = 17.0000,
            carLon = 101.0000,
            carBearingDeg = 180f,
            speedKmh = 70,
            alertDistanceMeters = 800,
        )
        assertNotNull(southAlert)
        assertEquals(2L, southAlert!!.camera.id)
        assertFalse(southAlert.overspeed)

        // Camera far off to the side road only -> ignored
        val none = findApproachingCamera(
            cameras = listOf(camSideRoad),
            carLat = 17.0000,
            carLon = 101.0000,
            carBearingDeg = 0f,
            speedKmh = 80,
            alertDistanceMeters = 800,
        )
        assertNull(none)
    }

    @Test
    fun radarBeepPcmGeneratesNonSilentUrgentAndNormalWaveforms() {
        val normal = synthesizeRadarBeepPcm(urgent = false)
        val urgent = synthesizeRadarBeepPcm(urgent = true)
        assertTrue(normal.size > 5_000)
        assertTrue(urgent.size > normal.size)
        val peakNormal = normal.maxOf { kotlin.math.abs(it.toInt()) }
        val peakUrgent = urgent.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected audible normal beep peak, got $peakNormal", peakNormal > 15_000)
        assertTrue("Expected audible urgent beep peak, got $peakUrgent", peakUrgent > 15_000)
        // Endpoints stay near zero to avoid speaker pop
        assertTrue(kotlin.math.abs(normal.first().toInt()) < 500)
        assertTrue(kotlin.math.abs(normal.last().toInt()) < 500)
    }

    @Test
    fun parsesRadarbotNotificationsAndIgnoresIdleStatus() {
        assertEquals(CameraSource.BUILT_IN, CameraSource.fromId("builtin"))
        assertEquals(CameraSource.RADARBOT, CameraSource.fromId("radarbot"))
        assertEquals(CameraSource.OFF, CameraSource.fromId("off"))
        assertEquals(CameraSource.BUILT_IN, CameraSource.fromId(null))

        // Idle background & "Go Premium!" upsell notifications must NOT trigger an alert banner
        assertNull(parseRadarbotNotification(listOf("Radarbot", "Running in background")))
        assertNull(parseRadarbotNotification(listOf("Radarbot", "ทำงานอยู่เบื้องหลัง", "แตะเพื่อเปิด")))
        assertNull(parseRadarbotNotification(listOf("Radarbot", "Searching for GPS")))
        assertNull(
            parseRadarbotNotification(
                listOf("Go Premium!", "View speed camera warnings while Radarbot is running in the background"),
            ),
        )

        // Thai speed camera notification from Radarbot
        val thaiAlert = parseRadarbotNotification(listOf("Radarbot", "กล้องจับความเร็วคงที่", "450 ม. · 90 กม./ชม."))
        assertNotNull(thaiAlert)
        assertEquals(CameraKind.SPEED, thaiAlert!!.kind)
        assertEquals(450.0, thaiAlert.distanceMeters!!, 0.1)
        assertEquals(90, thaiAlert.speedLimitKmh)
        val banner = thaiAlert.toCameraAlert(currentKmh = 105)
        assertTrue(banner.overspeed)
        assertEquals("Radarbot", banner.sourceLabel)
        assertEquals("กล้องจับความเร็วคงที่", banner.customTitle)

        // English red-light camera notification
        val redLight = parseRadarbotNotification(listOf("Radarbot Free", "Red light camera", "300 m · Limit 60"))
        assertNotNull(redLight)
        assertEquals(CameraKind.RED_LIGHT, redLight!!.kind)
        assertEquals(300.0, redLight.distanceMeters!!, 0.1)
        assertEquals(60, redLight.speedLimitKmh)
        assertFalse(redLight.toCameraAlert(currentKmh = 55).overspeed)
    }

    @Test
    fun parsesIgoCsvAndGpxCameraFilesAndMergesOverOsm() {
        // 1) iGO SpeedCam.txt (X=lon, Y=lat, TYPE, SPEED, DIRTYPE, DIRECTION)
        val igo = """
            X,Y,TYPE,SPEED,DIRTYPE,DIRECTION
            101.76230,17.28560,1,90,1,180
            100.56120,13.73670,3,60,0,0
        """.trimIndent()
        val igoCams = parseSpeedCameraFile(igo)
        assertEquals(2, igoCams.size)
        assertEquals(17.2856, igoCams[0].lat, 0.0001)
        assertEquals(101.7623, igoCams[0].lon, 0.0001)
        assertEquals(CameraKind.SPEED, igoCams[0].kind)
        assertEquals(90, igoCams[0].maxSpeedKmh)
        assertEquals(180.0, igoCams[0].directionDeg!!, 0.1)
        assertEquals(CameraKind.RED_LIGHT, igoCams[1].kind)
        assertEquals(60, igoCams[1].maxSpeedKmh)

        // 2) Garmin POI .csv (lon, lat, description with @speed) & generic lat,lon,speed,name
        val csv = """
            101.7250,17.4860,"Speedcam Highway 201@90"
            18.1445,100.1403,80,"กล้องฝ่าไฟแดง แยกเด่นชัย"
        """.trimIndent()
        val csvCams = parseSpeedCameraFile(csv)
        assertEquals(2, csvCams.size)
        assertEquals(17.4860, csvCams[0].lat, 0.0001)
        assertEquals(90, csvCams[0].maxSpeedKmh)
        assertEquals(18.1445, csvCams[1].lat, 0.0001)
        assertEquals(100.1403, csvCams[1].lon, 0.0001)
        assertEquals(80, csvCams[1].maxSpeedKmh)
        assertEquals(CameraKind.RED_LIGHT, csvCams[1].kind)

        // 3) Standard GPX waypoints
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <wpt lat="17.3012" lon="101.7711">
                <name>กล้องทางหลวง 201 90 กม./ชม.</name>
              </wpt>
              <wpt lat="17.3500" lon="101.7800">
                <name>Red Light Camera 60 km/h</name>
              </wpt>
            </gpx>
        """.trimIndent()
        val gpxCams = parseSpeedCameraFile(gpx)
        assertEquals(2, gpxCams.size)
        assertEquals(CameraKind.SPEED, gpxCams[0].kind)
        assertEquals(90, gpxCams[0].maxSpeedKmh)
        assertEquals(CameraKind.RED_LIGHT, gpxCams[1].kind)
        assertEquals(60, gpxCams[1].maxSpeedKmh)

        // 4) Merging custom/imported over OSM deduplicates points within 35m and keeps custom first
        val osmDup = SpeedCamera(999L, 17.28561, 101.76231, CameraKind.SPEED, null, null, null)
        val osmFar = SpeedCamera(1000L, 17.40000, 101.80000, CameraKind.SPEED, 100, null, null)
        val merged = mergeCameraDatabases(igoCams, listOf(osmDup, osmFar))
        assertEquals(3, merged.size)
        assertEquals(90, merged.first().maxSpeedKmh)
    }
}
