package app.carlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private fun app(label: String, pkg: String) = AppEntry(label, "$pkg/$pkg.Main")

    @Test fun speedHidesOldOrMissingReadings() {
        assertNull(speedKmh(20f, true, 6_000))
        assertNull(speedKmh(0f, false, 0))
        assertEquals(0, speedKmh(0.5f, true, 0))
        assertEquals(72, speedKmh(20f, true, 100))
    }

    @Test fun slotPrefersUserThenPackageThenName() {
        val spotify = app("Spotify", "com.spotify.music")
        val other = app("Spotify", "com.fake")
        val slot = SPOTIFY
        assertEquals(spotify, resolve(slot, null, listOf(other, spotify)))
        assertEquals(other, resolve(slot, other.component, listOf(other, spotify)))
        assertEquals(spotify, resolve(slot, "removed/app", listOf(spotify)))
    }

    @Test fun headUnitNamesMatch() {
        val avm = CAMERA_360
        assertEquals("AVM", resolve(avm, null, listOf(app("AVM", "x.avm")))?.label)
        assertNull(resolve(YOUTUBE, null, listOf(app("YouTubeish", "a"))))
        // "FM" must win over an unrelated app that merely contains the letters
        assertEquals("FM", resolve(RADIO, null, listOf(app("FMovies", "a"), app("FM", "b")))?.label)
    }

    @Test fun phoneButtonNeverOpensPhoneLink() {
        assertNull(resolve(PHONE, null, listOf(app("BT", "a"), app("Phone Link", "b"), app("Bluetooth Music", "c"))))
        assertEquals("Bluetooth", resolve(PHONE, null, listOf(app("Phone Link", "b"), app("Bluetooth", "a")))?.label)
    }

    @Test fun soundWithoutTitleCanStillBePaused() {
        assertEquals(1, choosePlayer(listOf(false to "paused song", true to null)))
        assertEquals(1, choosePlayer(listOf(false to null, false to "paused song")))
        assertEquals(-1, choosePlayer(listOf(false to null)))
        assertEquals(-1, choosePlayer(emptyList()))
        // just paused, still untitled: play must resume it, not the other app
        assertEquals(1, choosePlayer(listOf(false to "other", false to null), current = 1))
    }

    @Test fun blankTitlesAreSkipped() {
        assertEquals("song", firstTitle("  ", "song"))
        assertNull(firstTitle("", null))
    }

    @Test fun weatherCodes() {
        assertEquals(R.string.wx_clear, weatherText(0, true))
        assertEquals(R.string.wx_clear_night, weatherText(1, false))
        assertEquals(R.string.wx_rain, weatherText(61, true))
        assertEquals(R.string.wx_storm, weatherText(95, true))
    }

    @Test fun weatherParsesHumidityAndYtMusicSlot() {
        val w = parseWeather("""{"current":{"temperature_2m":31.4,"relative_humidity_2m":68.2,"weather_code":2,"is_day":1}}""")
        assertEquals(31, w.celsius)
        assertEquals(68, w.humidity)
        assertEquals(R.string.wx_cloudy, w.textRes)

        val ytm = app("YT Music", "com.google.android.apps.youtube.music")
        assertEquals(ytm, resolve(YT_MUSIC, null, listOf(ytm)))
        assertEquals(CarView.REAR_ROAD, CarView.fromId(null))
        assertEquals(CarView.FRONT_ROLLING, CarView.fromId("front"))
    }

    @Test fun thaiPlaceNamesAreCleanedAndFormatted() {
        val phrae = parseNominatimPlace("""{"address":{"village":"ตำบลเหมืองหม้อ","county":"อำเภอเมืองแพร่","state":"จังหวัดแพร่"}}""")
        assertEquals(Place("เหมืองหม้อ", "เหมืองหม้อ · เมืองแพร่"), phrae)

        val loei = parseBigDataCloudPlace("""{"locality":"ตำบลกุดป่อง","city":"อำเภอเมืองเลย","principalSubdivision":"จังหวัดเลย"}""")
        assertEquals(Place("กุดป่อง", "กุดป่อง · เมืองเลย"), loei)

        val provinceOnly = parseBigDataCloudPlace("""{"locality":"","city":"","principalSubdivision":"จังหวัดแพร่"}""")
        assertEquals(Place("แพร่", "แพร่"), provinceOnly)

        val dedup = buildPlace("เมืองเลย", "อำเภอเมืองเลย", "จังหวัดเลย")
        assertEquals(Place("เมืองเลย", "เมืองเลย · เลย"), dedup)
    }

    @Test fun dashboardDateFormatsThaiBuddhistEraAndEnglish() {
        val cal = java.util.GregorianCalendar(2026, java.util.Calendar.DECEMBER, 29, 8, 44)
        assertEquals("วันอังคารที่ 29 ธ.ค. 2569", formatDashboardDate(cal.time, java.util.Locale.forLanguageTag("th")))
        assertEquals("Tuesday, 29 Dec 2026", formatDashboardDate(cal.time, java.util.Locale.US))
    }

    @Test fun metarWeatherParsesPhraeFog() {
        val json = """[{"icaoId":"VTCP","lat":18.132,"lon":100.165,"temp":17,"dewp":16,"visib":0.43,"wxString":"FG","clouds":[{"cover":"OVX","base":200}]}]"""
        val w = parseMetarWeather(json, 18.173, 100.165, day = true)
        assertEquals(17, w?.celsius)
        assertEquals(R.string.wx_fog, w?.textRes)
        assertEquals(94, w?.humidity)
    }

    @Test fun navLinesParseThaiGoogleMaps() {
        val p1 = parseNavLines(listOf("250 ม.", "เลี้ยวขวาเข้าสู่ ถนนยันตรกิจโกศล", "15 นาที · 8.4 กม. · 14:45 น.", "ออกจากการนำทาง"))
        assertEquals(Triple("250 ม.", "เลี้ยวขวาเข้าสู่ ถนนยันตรกิจโกศล", "15 นาที · 8.4 กม. · 14:45 น."), p1)

        val p2 = parseNavLines(listOf("มุ่งหน้าทางตะวันตกเฉียงเหนือ", "10 นาที · 5.2 กม. · 14:40 น."))
        assertEquals(Triple("มุ่งหน้าทางตะวันตกเฉียงเหนือ", null, "10 นาที · 5.2 กม. · 14:40 น."), p2)

        assertEquals("21", extractRouteRef("13 กม.", "อยู่บน ถนนหมายเลข 21"))
        assertEquals("2016", extractRouteRef("9.9 กม.", "ถนนหมายเลข 2016"))
        assertEquals("2002", extractRouteRef("อีก 13 กม. ถึง 2002"))
        assertEquals(null, extractRouteRef("250 ม.", "เลี้ยวขวาเข้าสู่ ถนนยันตรกิจโกศล"))
        assertTrue("ถนนยันตรกิจโกศล" in extractRoadNames("250 ม.", "เลี้ยวขวาเข้าสู่ ถนนยันตรกิจโกศล"))
        assertTrue("ถนนสุขุมวิท" in extractRoadNames("300 ม.", "เลี้ยวซ้ายเข้าสู่ ถ.สุขุมวิท"))
        assertTrue(extractRoadNames("200 ม.", "เลี้ยวซ้าย").isEmpty())
    }

    @Test fun traceForwardRoadFollowsSingleLineWithoutBranching() {
        // Straight north road split across two tiles + two side branches going east and west
        val seg1 = RoadSeg(listOf(GeoPt(17.3000, 101.7000), GeoPt(17.3050, 101.7000)), rank = 2)
        val seg2 = RoadSeg(listOf(GeoPt(17.3050, 101.7000), GeoPt(17.3100, 101.7000)), rank = 2)
        val branchEast = RoadSeg(listOf(GeoPt(17.3050, 101.7000), GeoPt(17.3050, 101.7060)), rank = 2)
        val branchWest = RoadSeg(listOf(GeoPt(17.3050, 101.7000), GeoPt(17.3050, 101.6940)), rank = 2)

        val path = traceForwardRoad(GeoPt(17.3010, 101.7000), headingDeg = 0.0, listOf(seg1, seg2, branchEast, branchWest))
        assertTrue(path.size >= 3)
        // Starts right at the car (~17.3010) and continues north to 17.3100 without touching east/west branches
        assertEquals(17.3010, path.first().lat, 0.0002)
        assertEquals(17.3100, path.last().lat, 0.0002)
        assertTrue(path.all { kotlin.math.abs(it.lon - 101.7000) < 0.0003 })
    }

    @Test fun autoDaylightMatchesThailandSun() {
        val tz = java.util.TimeZone.getTimeZone("Asia/Bangkok")
        val noon = java.util.Calendar.getInstance(tz).apply { set(2026, 11, 29, 12, 0, 0) }.timeInMillis
        val lateAfternoon = java.util.Calendar.getInstance(tz).apply { set(2026, 11, 29, 17, 10, 0) }.timeInMillis
        val earlyEvening = java.util.Calendar.getInstance(tz).apply { set(2026, 11, 31, 18, 40, 0) }.timeInMillis
        val night = java.util.Calendar.getInstance(tz).apply { set(2026, 11, 29, 19, 30, 0) }.timeInMillis
        // Wang Saphung, Loei
        assertTrue(isDaylightNow(17.30, 101.77, noon, tz))
        assertTrue(isDaylightNow(17.30, 101.77, lateAfternoon, tz))
        assertEquals(false, isDaylightNow(17.30, 101.77, earlyEvening, tz))
        assertEquals(false, isDaylightNow(17.30, 101.77, night, tz))
        // Fallback without GPS
        assertTrue(isDaylightNow(null, null, noon, tz))
        assertEquals(false, isDaylightNow(null, null, earlyEvening, tz))
        assertEquals(false, isDaylightNow(null, null, night, tz))

        // Clear-sky weather automatically flips between day and night icons/labels with solar daylight
        val clearDay = Weather(24, R.string.wx_clear, 69)
        assertEquals(R.string.wx_clear_night, clearDay.forDaylight(false).textRes)
        assertEquals(Icons.ScreenOff, clearDay.forDaylight(false).icon)
        assertEquals(R.string.wx_clear, clearDay.forDaylight(false).forDaylight(true).textRes)
        assertEquals(R.string.wx_cloudy, Weather(24, R.string.wx_cloudy, 69).forDaylight(false).textRes)
    }

    @Test fun garageCatalogAndPaintShaderWorkCleanly() {
        assertEquals(6, CarBrand.entries.size)
        assertEquals(5, CarModel.byBrand(CarBrand.TOYOTA).size)
        assertEquals(6, CarModel.byBrand(CarBrand.HONDA).size)
        assertEquals(4, CarModel.byBrand(CarBrand.MITSUBISHI).size)
        assertEquals(2, CarModel.byBrand(CarBrand.FORD).size)
        assertEquals(6, CarModel.byBrand(CarBrand.MAZDA).size)
        assertEquals(2, CarModel.byBrand(CarBrand.SPORT).size)
        assertEquals(25, CarModel.entries.size)
        assertEquals(CarModel.TOYOTA_CAMRY, CarModel.fromId("camry"))
        assertEquals(CarModel.HONDA_JAZZ, CarModel.fromId("jazz"))
        assertEquals(CarModel.SPORT_LUXURY_GT, CarModel.fromId("sport_gt"))
        assertEquals(CarModel.SPORT_SUPERCAR, CarModel.fromId("supercar"))
        assertEquals(5, CarPaint.entries.size)
        assertEquals(0xC0C0C0, CarPaint.SILVER.paintRgb)
        assertEquals(0x6E7278, CarPaint.GRAY.paintRgb)
        assertEquals(0x1A1A1A, CarPaint.BLACK.paintRgb)
        assertEquals(0xB22222, CarPaint.RED.paintRgb)
        assertEquals(CarModel.HONDA_CITY, CarModel.fromId("unknown"))
        assertEquals(CarPaint.WHITE, CarPaint.fromId(null))

        // White pixel inside mask becomes red (#B22222); pixel outside mask (e.g. dark window/trim) stays untouched
        val pixels = intArrayOf(0xFFF2F2F2.toInt(), 0xFF282C34.toInt())
        val mask = intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt())
        recolorCarPixels(pixels, mask, 0xB22222)
        val r0 = (pixels[0] ushr 16) and 0xFF
        val b0 = pixels[0] and 0xFF
        assertTrue(r0 > 160 && b0 < 90)
        assertEquals(0xFF282C34.toInt(), pixels[1])

        assertEquals(MapLayout.LEFT_RUDDER, MapLayout.fromId("left_rudder"))
        assertEquals(MapLayout.RIGHT_RUDDER, MapLayout.fromId("right_rudder"))
        assertEquals(MapLayout.NORMAL, MapLayout.fromId(null))
        assertEquals(NightSky.STARRY_SKY, NightSky.fromId("stars"))
        assertEquals(NightSky.CITY_LIGHTS, NightSky.fromId(null))
        assertEquals(CarSceneStyle.CLASSIC, CarSceneStyle.fromId("classic"))
        assertEquals(CarSceneStyle.LIVING, CarSceneStyle.fromId(null))
        assertEquals(CarBaseStyle.HIGHLIGHT, CarBaseStyle.fromId("highlight"))
        assertEquals(CarBaseStyle.NONE, CarBaseStyle.fromId("none"))
        assertEquals(CarBaseStyle.COMPASS, CarBaseStyle.fromId(null))
        assertEquals(MapViewMode.FLAT_2D, MapViewMode.fromId("2d"))
        assertEquals(MapViewMode.TILT_3D, MapViewMode.fromId("3d"))
        assertEquals(MapViewMode.HORIZON_SKY, MapViewMode.fromId("horizon"))
        assertEquals(MapViewMode.HORIZON_SKY, MapViewMode.fromId(null))
        assertEquals(RouteStyle.IGO_NEON, RouteStyle.fromId("igo_neon"))
        assertEquals(RouteStyle.GOOGLE_BLUE, RouteStyle.fromId("google_blue"))
        assertEquals(RouteStyle.AMAP_GREEN, RouteStyle.fromId("amap_green"))
        assertEquals(RouteStyle.IGO_NEON, RouteStyle.fromId(null))

        // Verify wide intersection gap (35m) continues straight cleanly without stopping short
        val a = RoadSeg(listOf(GeoPt(17.3000, 101.7000), GeoPt(17.3050, 101.7000)), rank = 2)
        val b = RoadSeg(listOf(GeoPt(17.3053, 101.7000), GeoPt(17.3150, 101.7000)), rank = 2)
        val bridged = traceForwardRoad(GeoPt(17.3010, 101.7000), 0.0, listOf(a, b))
        assertEquals(17.3150, bridged.last().lat, 0.0002)
    }

    @Test fun livingSceneDayPhasesMatchThailandSun() {
        val tz = java.util.TimeZone.getTimeZone("Asia/Bangkok")
        fun t(h: Int, m: Int) = java.util.Calendar.getInstance(tz).apply { set(2026, 11, 29, h, m, 0) }.timeInMillis
        assertEquals(DayPhase.DAWN, resolveDayPhase(17.30, 101.77, t(6, 45), tz))
        assertEquals(DayPhase.DAY, resolveDayPhase(17.30, 101.77, t(12, 0), tz))
        assertEquals(DayPhase.SUNSET, resolveDayPhase(17.30, 101.77, t(17, 25), tz))
        assertEquals(DayPhase.NIGHT, resolveDayPhase(17.30, 101.77, t(20, 30), tz))

        assertEquals(SceneWeather.RAIN, resolveSceneWeather(Weather(26, R.string.wx_rain)))
        assertEquals(SceneWeather.STORM, resolveSceneWeather(Weather(25, R.string.wx_storm)))
        assertEquals(SceneWeather.FOG, resolveSceneWeather(Weather(20, R.string.wx_fog)))
        assertTrue(stormLightningIntensity(4.16f) > 0.5f)
        assertEquals(0f, stormLightningIntensity(1.0f), 0.001f)
    }

    @Test fun autoUpdaterComparesVersionsAndParsesGitHubRelease() {
        assertTrue(isNewerVersion("v0.7.25-city", "0.7.24-city"))
        assertTrue(isNewerVersion("0.8.0-city", "0.7.25-city"))
        assertTrue(isNewerVersion("1.0.0", "0.9.99-city"))
        assertEquals(false, isNewerVersion("v0.7.25-city", "0.7.25-city"))
        assertEquals(false, isNewerVersion("v0.7.24-city", "0.7.25-city"))
        assertEquals(false, isNewerVersion("", "0.7.25-city"))

        assertTrue(isTrustedReleaseUrl("https://github.com/dodocika/CityLauncher/releases/download/v0.7.25-city/CityLauncher-0.7.25-city.apk"))
        assertTrue(isTrustedReleaseUrl("https://objects.githubusercontent.com/github-production-release-asset-2e65be/test.apk"))
        assertEquals(false, isTrustedReleaseUrl("http://github.com/dodocika/CityLauncher/releases/download/v1/app.apk"))
        assertEquals(false, isTrustedReleaseUrl("https://evil.example.com/CityLauncher.apk"))

        val releaseJson = """
            {
              "tag_name": "v0.7.26-city",
              "draft": false,
              "prerelease": false,
              "body": "Bug fixes and improvements",
              "assets": [
                {"name": "source.zip", "size": 2400000, "browser_download_url": "https://github.com/dodocika/CityLauncher/releases/download/v0.7.26-city/source.zip"},
                {"name": "CityLauncher-0.7.26-city.apk", "size": 16200000, "browser_download_url": "https://github.com/dodocika/CityLauncher/releases/download/v0.7.26-city/CityLauncher-0.7.26-city.apk"}
              ]
            }
        """.trimIndent()
        val parsed = parseLatestRelease(releaseJson)
        assertEquals("v0.7.26-city", parsed?.tag)
        assertEquals("0.7.26-city", parsed?.versionName)
        assertEquals(16200000L, parsed?.sizeBytes)
        assertEquals("https://github.com/dodocika/CityLauncher/releases/download/v0.7.26-city/CityLauncher-0.7.26-city.apk", parsed?.apkUrl)

        val draftJson = """{"tag_name":"v0.7.27-city","draft":true,"prerelease":false,"assets":[{"name":"CityLauncher.apk","browser_download_url":"https://github.com/dodocika/CityLauncher/releases/download/v0.7.27-city/CityLauncher.apk"}]}"""
        assertNull(parseLatestRelease(draftJson))

        val manifestJson = """{"tag_name":"v0.7.25-city","apk_url":"https://raw.githubusercontent.com/dodocika/CityLauncher/apk/CityLauncher-0.7.25-city.apk","size":17000000,"notes":"Auto-update"}"""
        val manifestParsed = parseLatestRelease(manifestJson)
        assertEquals("0.7.25-city", manifestParsed?.versionName)
        assertEquals("https://raw.githubusercontent.com/dodocika/CityLauncher/apk/CityLauncher-0.7.25-city.apk", manifestParsed?.apkUrl)
    }

    @Test fun turnAwareRouteBendsOntoTargetHighwayAndEstimatesTraffic() {
        // Real scenario from Wang Saphung: driving north, turning 90 deg right at ~400m onto Highway 2016
        assertEquals(400.0, extractTurnDistanceMeters("400 ม.", "ถนนหมายเลข 2016")!!, 0.1)
        assertEquals(1300.0, extractTurnDistanceMeters("1.3 กม.", "เลี้ยวขวาเข้าสู่ ถนนหมายเลข 21")!!, 0.1)
        assertEquals(TurnDir.RIGHT, extractTurnDirection("400 ม.", "เลี้ยวขวาเข้าสู่ ถนนหมายเลข 2016"))
        assertEquals(TurnDir.LEFT, extractTurnDirection("250 ม.", "เบี่ยงซ้ายเข้าสู่ ถนนสุขุมวิท"))
        assertEquals(TurnDir.UTURN, extractTurnDirection("300 ม.", "กลับรถข้างหน้า"))
        assertEquals("ถนนหมายเลข 2016", extractRoadBadgeLabel("2016", emptyList(), "400 ม.", "ถนนหมายเลข 2016"))

        // Clean redundant slash-separated Google Maps road aliases for display while keeping all aliases for map matching
        val noisyLine = "ซอย9ถนนมะลวัลย์ / ถ. มลิวรรณ / ถ. มะลิวัลย์ / ถ. สายสีคิ้ว - เชียงคาน"
        assertEquals("ซอย9ถนนมะลวัลย์", cleanNavDisplayRoad(noisyLine))
        val aliases = extractRoadNames("250 ม.", noisyLine)
        assertTrue("ถนนมลิวรรณ" in aliases)
        assertTrue("ถนนมะลิวัลย์" in aliases)

        // Straight road continues north past 400m, while priority Highway 2016 branches 90 deg east at 400m (~0.0036 deg lat)
        val mainNorth = RoadSeg(listOf(GeoPt(17.3000, 101.7000), GeoPt(17.3100, 101.7000)), rank = 2, priority = false)
        val hwy2016East = RoadSeg(listOf(GeoPt(17.3036, 101.7000), GeoPt(17.3036, 101.7120)), rank = 3, priority = true)
        val hint = TurnHint(distMeters = 400.0, dir = TurnDir.UNKNOWN, hasPriorityTarget = true)
        val traced = traceForwardRoad(GeoPt(17.3000, 101.7000), headingDeg = 0.0, segments = listOf(mainNorth, hwy2016East), turnHint = hint)
        assertTrue(traced.size >= 3)
        // Must turn east onto Highway 2016 instead of going straight north
        assertTrue(traced.last().lon > 101.7100)

        // Split route cleanly at 350m for congestion highlight
        val (front, tail) = splitRouteAtDistance(traced, 350.0)
        assertTrue(front.size >= 2 && tail.size >= 2)
        assertEquals(front.last().lat, tail.first().lat, 1e-6)
        assertEquals(front.last().lon, tail.first().lon, 1e-6)

        // ETA + GPS traffic congestion estimation (14 min / 5.4 km = ~23.1 km/h + slow 3 km/h GPS -> HEAVY red)
        val avg = parseEtaAvgSpeedKmh("14 นาที · 5.4 กม. · จะมาถึง 16:27 น.")!!
        assertEquals(23.14, avg, 0.2)
        assertEquals(TrafficLevel.HEAVY, estimateTrafficLevel(3, "14 นาที · 5.4 กม. · จะมาถึง 16:27 น."))
        assertEquals(TrafficLevel.MODERATE, estimateTrafficLevel(24, "14 นาที · 5.4 กม. · จะมาถึง 16:27 น."))
        assertEquals(TrafficLevel.FREE, estimateTrafficLevel(68, "10 นาที · 11.2 กม. · จะมาถึง 16:23 น."))

        // Right-side 2-line ETA splitting & Thai wording ("จะมาถึง" -> "จะถึงเวลา")
        assertEquals(
            "2 ชม. 9 นาที · 102 กม." to "จะถึงเวลา 17:37 น.",
            splitNavEta("2 ชม. 9 นาที · 102 กม. · จะมาถึง 17:37 น."),
        )
        assertEquals(
            "15 นาที · 8.4 กม." to "จะถึงเวลา 14:45 น.",
            splitNavEta("15 นาที · 8.4 กม. · 14:45 น."),
        )
        assertEquals(
            "5 ชม. 14 นาที · 367 กม." to "จะถึงเวลา 18:34 น.",
            splitNavEta("5 ชม. 14 นาที · 367 กม. · 18:34"),
        )
        assertEquals(
            "15 min · 8.4 km" to "ETA 2:45 PM",
            splitNavEta("15 min · 8.4 km · 2:45 PM"),
        )
        assertEquals("15 นาที · 8.4 กม." to null, splitNavEta("15 นาที · 8.4 กม."))
        assertEquals("250 ม.", formatThaiDistance(248.0))
        assertEquals("1.4 กม.", formatThaiDistance(1420.0))
        assertEquals("15 กม.", formatThaiDistance(15_200.0))
    }
}
