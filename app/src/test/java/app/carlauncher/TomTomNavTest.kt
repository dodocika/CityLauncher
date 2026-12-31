package app.carlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TomTomNavTest {

    @Test
    fun extractsExactPinCoordsBeforeViewportCoords() {
        val url = "https://www.google.com/maps/place/%E0%B8%A7%E0%B8%B1%E0%B8%94%E0%B8%9E%E0%B8%A3%E0%B8%B0%E0%B8%98%E0%B8%B2%E0%B8%95%E0%B8%B8/@17.1000,101.5000,15z/data=!4m6!3m5!1s0x123!8m2!3d17.285612!4d101.762345!16s"
        val coords = extractCoordsFromMapText(url)
        assertNotNull(coords)
        assertEquals(17.285612, coords!!.first, 1e-6)
        assertEquals(101.762345, coords.second, 1e-6)
        assertEquals("วัดพระธาตุ", extractLabelFromMapUrl(url))
    }

    @Test
    fun parsesGeoUriAndRawShareText() {
        val geo = parseGoogleMapsShare("geo:17.2912,101.7711?q=17.2912,101.7711(%E0%B8%A7%E0%B8%B1%E0%B8%87%E0%B8%AA%E0%B8%B0%E0%B8%9E%E0%B8%B8%E0%B8%87)")
        assertEquals(17.2912, geo.lat!!, 1e-5)
        assertEquals(101.7711, geo.lon!!, 1e-5)
        assertEquals("วังสะพุง", geo.label)

        val shared = parseGoogleMapsShare("ปั๊ม ปตท. วังสะพุง\nhttps://maps.app.goo.gl/abc123XYZ")
        assertEquals("ปั๊ม ปตท. วังสะพุง", shared.label)
        assertEquals("https://maps.app.goo.gl/abc123XYZ", shared.url)
        assertEquals("ปั๊ม ปตท. วังสะพุง", shared.query)

        val rawCoords = extractCoordsFromMapText("17.2856, 101.7623")
        assertNotNull(rawCoords)
        assertEquals(17.2856, rawCoords!!.first, 1e-5)
        assertEquals(101.7623, rawCoords.second, 1e-5)
    }

    @Test
    fun parsesTomTomSearchResults() {
        val sample = """
            {
              "results": [
                {
                  "dist": 2450.5,
                  "poi": { "name": "เซ็นทรัล ขอนแก่น" },
                  "address": { "freeformAddress": "ถ.ศรีจันทร์ อ.เมืองขอนแก่น จ.ขอนแก่น" },
                  "position": { "lat": 16.4322, "lon": 102.8236 }
                }
              ]
            }
        """.trimIndent()
        val hits = parseTomTomSearchJson(sample)
        assertEquals(1, hits.size)
        assertEquals("เซ็นทรัล ขอนแก่น", hits[0].dest.name)
        assertEquals("ถ.ศรีจันทร์ อ.เมืองขอนแก่น จ.ขอนแก่น", hits[0].dest.address)
        assertEquals(16.4322, hits[0].dest.lat, 1e-5)
        assertEquals(102.8236, hits[0].dest.lon, 1e-5)
        assertEquals(2450.5, hits[0].distMeters!!, 0.1)
    }

    @Test
    fun parsesTomTomRouteAndTracksLiveProgress() {
        val sample = """
            {
              "routes": [
                {
                  "summary": { "lengthInMeters": 1000, "travelTimeInSeconds": 120 },
                  "legs": [
                    {
                      "points": [
                        { "latitude": 17.0000, "longitude": 101.0000 },
                        { "latitude": 17.0045, "longitude": 101.0000 },
                        { "latitude": 17.0090, "longitude": 101.0000 }
                      ]
                    }
                  ],
                  "guidance": {
                    "instructions": [
                      {
                        "routeOffsetInMeters": 0,
                        "travelTimeInSeconds": 0,
                        "maneuver": "DEPART",
                        "message": "มุ่งหน้าทางเหนือ",
                        "street": "ถนนมลิวรรณ",
                        "roadNumbers": ["201"],
                        "point": { "latitude": 17.0000, "longitude": 101.0000 }
                      },
                      {
                        "routeOffsetInMeters": 500,
                        "travelTimeInSeconds": 60,
                        "maneuver": "TURN_LEFT",
                        "message": "เลี้ยวซ้ายเข้าสู่ ถนนหมายเลข 201",
                        "street": "ถนนมลิวรรณ",
                        "roadNumbers": ["201"],
                        "point": { "latitude": 17.0045, "longitude": 101.0000 }
                      },
                      {
                        "routeOffsetInMeters": 1000,
                        "travelTimeInSeconds": 120,
                        "maneuver": "ARRIVE",
                        "message": "ถึงจุดหมายแล้ว",
                        "point": { "latitude": 17.0090, "longitude": 101.0000 }
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val dest = TomTomDest("ตลาดวังสะพุง", null, 17.0090, 101.0000)
        val route = parseTomTomRouteJson(sample, dest)
        assertNotNull(route)
        assertEquals(3, route!!.points.size)
        assertEquals(3, route.steps.size)

        // Car ~250m into the 1000m route -> next step should be TURN_LEFT ~250m ahead
        val prog = computeTomTomProgress(route, 17.00225, 101.0000)
        assertFalse(prog.arrived)
        assertTrue(prog.offRouteMeters < 5.0)
        assertEquals(TurnDir.LEFT, prog.nextStep?.turnDir)
        assertTrue(prog.distToNextStepMeters in 200.0..300.0)
        assertTrue(prog.trimmedPoints.size >= 2)

        val navInfo = buildTomTomNavInfo(route, prog)
        assertEquals(TurnDir.LEFT, navInfo.turnDir)
        assertEquals("ถนนหมายเลข 201", navInfo.roadBadgeLabel)
        assertTrue(navInfo.secondary!!.contains("เลี้ยวซ้าย"))

        // Car near destination -> arrived
        val arrived = computeTomTomProgress(route, 17.0089, 101.0000)
        assertTrue(arrived.arrived)
    }

    @Test
    fun formatsThaiDistancesCleanly() {
        assertEquals("250 ม.", formatThaiDistance(248.0))
        assertEquals("1.4 กม.", formatThaiDistance(1420.0))
        assertEquals("15 กม.", formatThaiDistance(15_200.0))
    }
}
