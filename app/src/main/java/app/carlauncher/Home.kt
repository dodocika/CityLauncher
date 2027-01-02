package app.carlauncher

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import android.graphics.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt

class HomeActions(
    val allowLocation: () -> Unit,
    val allowMusic: () -> Unit,
    val openMaps: () -> Unit,
    val openRadarbot: () -> Unit,
    val pinCamera: () -> Unit,
    val pinCameraDetailed: () -> Unit,
    val searchDest: () -> Unit,
    val stopTomTomNav: () -> Unit,
    val openPlayer: () -> Unit,
    val openSlot: (Slot) -> Unit,
    val changeSlot: (Slot) -> Unit,
    val screenOff: () -> Unit,
    val allApps: () -> Unit,
    val settings: () -> Unit,
    val trips: () -> Unit,
    val newTrip: () -> Unit,
    val toggleCarView: () -> Unit,
    val cycleThemeMode: () -> Unit,
    val refreshWeather: () -> Unit,
    val installUpdate: () -> Unit,
    val dismissUpdate: () -> Unit,
)

/**
 * Dashboard layout: animated Honda City + speed top-left, music player bottom-left,
 * weather + trip + clock top-right, and a maximized live 3D map taking the main right area.
 */
@Composable
fun Home(accent: Accent, carModel: CarModel, carPaint: CarPaint, carView: CarView, carScene: CarSceneStyle, mapLayout: MapLayout, nightSky: NightSky, themeMode: ThemeMode, mapLight: Boolean, mapViewMode: MapViewMode, routeStyle: RouteStyle, mapCarIcon: Boolean, mapCarBase: CarBaseStyle, mapTraffic: Boolean, tomtomKey: String, cameraSource: CameraSource, tomtomNav: TomTomNavController, speedCameras: SpeedCameraController, drive: Drive, media: Media, status: Status, air: Air, trip: Trip?, barShown: Boolean, slots: Map<String, AppEntry?>, repicked: Set<String>, readyUpdate: ReleaseUpdate?, act: HomeActions) {
    val rudder = mapLayout != MapLayout.NORMAL
    val top = if (barShown) 4.dp else if (rudder) 8.dp else 24.dp
    val bottomGap = if (rudder) 136.dp else 172.dp // Rudder: 112dp dock + 10dp bottom + 14dp gap (clears Maps PIP bottom cleanly)
    // re-check while parked in a tunnel or garage, when no new fixes arrive
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    val kmh = remember(drive.location, tick) { drive.location?.let { speedKmh(it.speed, it.hasSpeed(), ageMs(it)) } }
    val isDaylight = remember(drive.location?.latitude, drive.location?.longitude, tick / 60) {
        isDaylightNow(drive.location?.latitude, drive.location?.longitude)
    }
    val displayWeather = remember(drive.weather, isDaylight) { drive.weather?.forDaylight(isDaylight) }

    Box(Modifier.fillMaxSize()) {
        when (mapLayout) {
            MapLayout.NORMAL -> {
                // Left column: Speed + Animated My Car card on top, Music player card below
                Column(Modifier.padding(start = 40.dp, top = top, bottom = bottomGap).width(600.dp).fillMaxHeight(), Arrangement.spacedBy(18.dp)) {
                    CarPanel(
                        carModel = carModel,
                        carPaint = carPaint,
                        view = carView,
                        sceneStyle = carScene,
                        accent = accent,
                        nightSky = nightSky,
                        weather = displayWeather,
                        location = drive.location,
                        ready = drive.ready,
                        kmh = kmh,
                        onAllowLocation = act.allowLocation,
                        onToggleView = act.toggleCarView,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                    Music(media, accent, act, compact = false)
                }

                // Right column: Weather + Trip + Clock row on top, maximized live map card below
                Column(Modifier.padding(start = 660.dp, end = 40.dp, top = top, bottom = bottomGap).fillMaxSize(), Arrangement.spacedBy(18.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.Top) {
                        WeatherCard(displayWeather, isDaylight, act.refreshWeather)
                        TripCard(trip, act)
                        Spacer(Modifier.weight(1f))
                        Clock(drive.place, status, barShown, Modifier.padding(top = 4.dp, end = 8.dp))
                    }
                    MapPanel(drive, NavState.current, tomtomNav, speedCameras, cameraSource, kmh, accent, carModel, carPaint, nightSky, themeMode, mapLight, mapViewMode, routeStyle, mapCarIcon, mapCarBase, mapTraffic, tomtomKey, act.cycleThemeMode, act.openMaps, act.openRadarbot, act.pinCamera, act.pinCameraDetailed, act.searchDest, act.stopTomTomNav, Modifier.fillMaxWidth().weight(1f))
                }
            }
            MapLayout.LEFT_RUDDER -> {
                // Calibrated to TQ10 Left Rudder: Car + Music x=16..530 (clears Maps PIP x>=547), Top bar y=8..90 (clears Maps y>=101)
                Column(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = top, bottom = bottomGap).width(514.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
                    CarPanel(
                        carModel = carModel,
                        carPaint = carPaint,
                        view = carView,
                        sceneStyle = carScene,
                        accent = accent,
                        nightSky = nightSky,
                        weather = displayWeather,
                        location = drive.location,
                        ready = drive.ready,
                        kmh = kmh,
                        onAllowLocation = act.allowLocation,
                        onToggleView = act.toggleCarView,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                    Music(media, accent, act, compact = true)
                }
                Column(Modifier.padding(start = 546.dp, end = 16.dp, top = top, bottom = bottomGap).fillMaxSize(), Arrangement.spacedBy(10.dp)) {
                    CompactTopBar(displayWeather, isDaylight, trip, drive.place, status, barShown, act)
                    MapPanel(drive, NavState.current, tomtomNav, speedCameras, cameraSource, kmh, accent, carModel, carPaint, nightSky, themeMode, mapLight, mapViewMode, routeStyle, mapCarIcon, mapCarBase, mapTraffic, tomtomKey, act.cycleThemeMode, act.openMaps, act.openRadarbot, act.pinCamera, act.pinCameraDetailed, act.searchDest, act.stopTomTomNav, Modifier.fillMaxWidth().weight(1f))
                }
            }
            MapLayout.RIGHT_RUDDER -> {
                // Calibrated to TQ10 Right Rudder: Maps PIP x<=1453, Car + Music x=1470..1984, Top bar y=8..90 (clears Maps y>=101)
                Column(Modifier.padding(start = 16.dp, end = 546.dp, top = top, bottom = bottomGap).fillMaxSize(), Arrangement.spacedBy(10.dp)) {
                    CompactTopBar(displayWeather, isDaylight, trip, drive.place, status, barShown, act)
                    MapPanel(drive, NavState.current, tomtomNav, speedCameras, cameraSource, kmh, accent, carModel, carPaint, nightSky, themeMode, mapLight, mapViewMode, routeStyle, mapCarIcon, mapCarBase, mapTraffic, tomtomKey, act.cycleThemeMode, act.openMaps, act.openRadarbot, act.pinCamera, act.pinCameraDetailed, act.searchDest, act.stopTomTomNav, Modifier.fillMaxWidth().weight(1f))
                }
                Column(Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = top, bottom = bottomGap).width(514.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
                    CarPanel(
                        carModel = carModel,
                        carPaint = carPaint,
                        view = carView,
                        sceneStyle = carScene,
                        accent = accent,
                        nightSky = nightSky,
                        weather = displayWeather,
                        location = drive.location,
                        ready = drive.ready,
                        kmh = kmh,
                        onAllowLocation = act.allowLocation,
                        onToggleView = act.toggleCarView,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                    Music(media, accent, act, compact = true)
                }
            }
        }

        if (readyUpdate != null) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (rudder) 12.dp else 20.dp)
                    .height(68.dp)
                    .clip(RoundedCornerShape(34.dp))
                    .background(accent.color)
                    .border(2.dp, Color(0x40FFFFFF), RoundedCornerShape(34.dp))
                    .padding(start = 26.dp, end = 12.dp),
                Arrangement.spacedBy(14.dp),
                Alignment.CenterVertically,
            ) {
                Box(Modifier.tap(24, onClick = act.installUpdate).padding(vertical = 8.dp)) {
                    Txt(stringResource(R.string.update_ready_banner, readyUpdate.versionName), 26, accent.on, bold = true)
                }
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(accent.on.copy(alpha = 0.16f)).tap(24, onClick = act.dismissUpdate),
                    Alignment.Center,
                ) {
                    Glyph(Icons.Close, stringResource(R.string.close), 26, accent.on)
                }
            }
        }

        Bar(
            slots = slots,
            repicked = repicked,
            act = act,
            compact = rudder,
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = if (rudder) 16.dp else 40.dp, end = if (rudder) 16.dp else 40.dp, bottom = if (rudder) 10.dp else 22.dp),
        )
    }
}

/** Subtle studio glow behind the car column of the dashboard. */
@Composable
fun Modifier.studio(accent: Color, onRight: Boolean = false): Modifier {
    val alpha = if (LocalPalette.current.dark) 0.16f else 0.08f
    return drawBehind {
        val cx = if (onRight) size.width - 340.dp.toPx() else 340.dp.toPx()
        val center = Offset(cx, 300.dp.toPx())
        val r = 720.dp.toPx()
        drawCircle(Brush.radialGradient(0f to accent.copy(alpha = alpha), 1f to Color.Transparent, center = center, radius = r), r, center)
    }
}

/**
 * Single-row 82dp top status strip for Left/Right Rudder modes so Weather, Trip, Date, Place,
 * and Clock sit 100% ABOVE the TQ10 floating Google Maps window (which starts around y=96-101dp).
 */
@Composable
private fun CompactTopBar(weather: Weather?, isDaylight: Boolean, trip: Trip?, place: Place?, status: Status, barShown: Boolean, act: HomeActions) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(60_000 - System.currentTimeMillis() % 60_000) } }
    val locale = androidx.core.os.ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: java.util.Locale.getDefault()

    Row(Modifier.fillMaxWidth().height(82.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        // Compact Weather pill (tap to refresh)
        Row(
            Modifier.fillMaxHeight().card(22).tap(22, stringResource(R.string.weather), onClick = act.refreshWeather).padding(horizontal = 16.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            if (weather != null) {
                WeatherArtwork(weather.textRes, Modifier.size(48.dp), isDaylight = isDaylight)
                BasicText("${weather.celsius}°", style = TextStyle(color = Ink, fontSize = 42.sp, lineHeight = 42.sp, fontFamily = Digits))
                Column {
                    Txt(stringResource(weather.textRes), 21, Ink, bold = true)
                    Txt(weather.humidity?.let { stringResource(R.string.humidity, it) }.orEmpty(), 18, Dim)
                }
            } else {
                Glyph(if (isDaylight) Icons.Sun else Icons.ScreenOff, null, 32, Dim)
                Txt(stringResource(R.string.weather), 22, Dim)
            }
        }

        // Compact Trip pill (tap for history, long-press for new trip)
        Row(
            Modifier.fillMaxHeight().card(22).tap(22, stringResource(R.string.history), act.newTrip, act.trips).padding(horizontal = 16.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            Glyph(Icons.Route, null, 30, Dim)
            val km = if (trip == null) "0.0" else kmText(trip.meters)
            BasicText(km, style = TextStyle(color = Ink, fontSize = 40.sp, lineHeight = 40.sp, fontFamily = Digits))
            Column {
                Txt(stringResource(R.string.km), 20, Ink, bold = true)
                val sub = if (trip == null) stringResource(R.string.trip) else stringResource(R.string.trip_average, trip.averageKmh.roundToInt())
                Txt(sub, 18, Dim)
            }
        }

        Spacer(Modifier.weight(1f))

        // Compact Place + Date + Status + Clock
        Row(Modifier.padding(end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.End) {
                Txt(formatDashboardDate(now, locale), 20, Dim)
                if (place != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Glyph(Icons.Pin, null, 18, Ink)
                        Txt(place.full, 20, Dim)
                    }
                }
            }
            if (!barShown) {
                if (status.bluetooth) Glyph(Icons.Bluetooth, stringResource(R.string.bluetooth_on), 28, Dim)
                when (status.net) {
                    Net.WIFI -> Glyph(Icons.Wifi, stringResource(R.string.net_wifi), 30, Dim)
                    Net.MOBILE -> Glyph(Icons.Mobile, stringResource(R.string.net_mobile), 28, Dim)
                    Net.NONE -> Glyph(Icons.Offline, stringResource(R.string.net_none), 30, Dim)
                }
                Txt(SimpleDateFormat("HH:mm", locale).format(now), 54, bold = true)
            }
        }
    }
}

@Composable
private fun Clock(place: Place?, status: Status, barShown: Boolean, modifier: Modifier) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(60_000 - System.currentTimeMillis() % 60_000) } }
    val locale = androidx.core.os.ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: java.util.Locale.getDefault()
    Column(modifier, horizontalAlignment = Alignment.End) {
        // the bar has a clock and these icons of its own
        if (!barShown) Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            if (status.bluetooth) Glyph(Icons.Bluetooth, stringResource(R.string.bluetooth_on), 40, Dim)
            when (status.net) {
                Net.WIFI -> Glyph(Icons.Wifi, stringResource(R.string.net_wifi), 44, Dim)
                Net.MOBILE -> Glyph(Icons.Mobile, stringResource(R.string.net_mobile), 40, Dim)
                Net.NONE -> Glyph(Icons.Offline, stringResource(R.string.net_none), 44, Dim)
            }
            Txt(SimpleDateFormat("HH:mm", locale).format(now), 84, bold = true, modifier = Modifier.padding(start = 6.dp))
        }
        Txt(formatDashboardDate(now, locale), 28, Dim)
        if (place != null) {
            Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Glyph(Icons.Pin, null, 26, Ink)
                Txt(place.full, 28, Dim)
            }
        }
    }
}

@Composable
private fun InfoCard(icon: ImageVector, title: String, footer: String?, modifier: Modifier = Modifier, value: @Composable RowScope.() -> Unit) =
    Column(Modifier.size(410.dp, 224.dp).card(34).then(modifier).padding(horizontal = 28.dp, vertical = 18.dp), Arrangement.SpaceBetween) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { Glyph(icon, null, 40, Dim); Txt(title, 30, Dim) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = value)
        Txt(footer.orEmpty(), 28, Dim) // kept when empty, so nothing moves once the first reading arrives
    }

@Composable
private fun Big(text: String) = BasicText(text, style = TextStyle(color = Ink, fontSize = 94.sp, lineHeight = 94.sp, fontFamily = Digits))

@Composable
private fun WeatherCard(weather: Weather?, isDaylight: Boolean, onRefresh: () -> Unit) {
    Column(Modifier.size(410.dp, 224.dp).card(34).tap(34, stringResource(R.string.weather), onClick = onRefresh).padding(horizontal = 28.dp, vertical = 18.dp), Arrangement.SpaceBetween) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(weather?.icon ?: if (isDaylight) Icons.Sun else Icons.ScreenOff, null, 40, Dim)
            Txt(stringResource(R.string.weather), 30, Dim)
        }
        if (weather == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Big("–") }
            Txt("", 28, Dim)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Big("${weather.celsius}°")
                Spacer(Modifier.weight(1f))
                WeatherArtwork(weather.textRes, Modifier.size(102.dp), isDaylight = isDaylight)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Txt(weather.humidity?.let { stringResource(R.string.humidity, it) }.orEmpty(), 26, Dim)
                Spacer(Modifier.weight(1f))
                Txt(stringResource(weather.textRes), 26, Ink, bold = true)
            }
        }
    }
}

/** Tap for the history, hold to start counting anew. */
@Composable
private fun TripCard(trip: Trip?, act: HomeActions) {
    val press = Modifier.tap(34, stringResource(R.string.history), act.newTrip, act.trips)
    if (trip == null) return InfoCard(Icons.Route, stringResource(R.string.trip), null, press) { Big("0.0"); Txt(stringResource(R.string.km), 32, Dim, Modifier.padding(start = 12.dp)) }
    val over = System.currentTimeMillis() - trip.end > TRIP_BREAK_MS
    val footer = "${durationText(trip.end - trip.start)} · ${stringResource(R.string.trip_average, trip.averageKmh.roundToInt())}"
    InfoCard(Icons.Route, stringResource(if (over) R.string.trip_last else R.string.trip), footer, press) { Big(kmText(trip.meters)); Txt(stringResource(R.string.km), 32, Dim, Modifier.padding(start = 12.dp)) }
}

@Composable
private fun MapPanel(drive: Drive, nav: NavInfo?, tomtomNav: TomTomNavController, speedCameras: SpeedCameraController, cameraSource: CameraSource, kmh: Int?, accent: Accent, carModel: CarModel, carPaint: CarPaint, nightSky: NightSky, themeMode: ThemeMode, mapLight: Boolean, mapViewMode: MapViewMode, routeStyle: RouteStyle, mapCarIcon: Boolean, mapCarBase: CarBaseStyle, mapTraffic: Boolean, tomtomKey: String, onCycleThemeMode: () -> Unit, open: () -> Unit, onOpenRadarbot: () -> Unit, onPinCamera: () -> Unit, onPinCameraDetailed: () -> Unit, onSearchDest: () -> Unit, onStopTomTomNav: () -> Unit, modifier: Modifier) {
    var zoom by remember { mutableDoubleStateOf(16.6) }
    val btnFill = if (mapLight) Color(0xECFFFFFF) else Color(0xEB0C0D10)
    val btnBorder = if (mapLight) Color(0x28000000) else Color(0x24FFFFFF)
    val btnInk = if (mapLight) Color(0xFF1F242D) else Color(0xFFF3F3F5)
    val tomtomRoute = tomtomNav.activeRoute
    val tomtomProgress = tomtomNav.progress
    val tomtomLoading = tomtomNav.loadingLabel
    val tomtomNavInfo = remember(tomtomRoute, tomtomProgress) {
        if (tomtomRoute != null && tomtomProgress != null) buildTomTomNavInfo(tomtomRoute, tomtomProgress) else null
    }
    val displayNav = tomtomNavInfo ?: nav
    val isTomTomActive = tomtomNavInfo != null
    val radarbotLive = RadarbotState.alert
    val activeCameraAlert = when (cameraSource) {
        CameraSource.BUILT_IN -> speedCameras.activeAlert
        CameraSource.RADARBOT -> radarbotLive?.toCameraAlert(kmh)
        CameraSource.OFF -> null
    }
    val trafficLevel = remember(kmh, displayNav?.eta, mapTraffic) {
        if (mapTraffic && displayNav != null) estimateTrafficLevel(kmh, displayNav.eta) else TrafficLevel.FREE
    }
    val hasTomTom = remember(mapTraffic, tomtomKey) {
        mapTraffic && buildTomTomTrafficTileUrl(tomtomKey, true) != null
    }

    Box(modifier.fillMaxWidth().card(34)) {
        LiveMap(
            location = drive.location,
            nav = nav,
            accent = accent,
            carModel = carModel,
            carPaint = carPaint,
            light = mapLight,
            viewMode = mapViewMode,
            routeStyle = routeStyle,
            weather = drive.weather,
            nightSky = nightSky,
            carIcon = mapCarIcon,
            carBase = mapCarBase,
            showTraffic = mapTraffic,
            tomtomKey = tomtomKey,
            trafficLevel = trafficLevel,
            zoom = zoom,
            tomtomRoutePoints = tomtomProgress?.trimmedPoints ?: tomtomRoute?.points,
            tomtomDest = tomtomRoute?.dest,
            showCameras = cameraSource == CameraSource.BUILT_IN,
            speedCameras = if (cameraSource == CameraSource.BUILT_IN) speedCameras.cameras else emptyList(),
            modifier = Modifier.fillMaxSize(),
        )
        // Tap anywhere on the map body to open Google Maps
        Box(Modifier.fillMaxSize().tap(34, stringResource(R.string.open_maps), onClick = open))

        // Top overlay stack: Turn-by-Turn banner + Radarbot-style Speed Camera alert card (never overlap)
        val hasTopBanner = (tomtomLoading != null && tomtomNavInfo == null) || displayNav != null || activeCameraAlert != null
        if (hasTopBanner) {
            Column(
                Modifier.align(Alignment.TopStart).padding(18.dp).fillMaxWidth(),
                Arrangement.spacedBy(12.dp),
            ) {
                if (tomtomLoading != null && tomtomNavInfo == null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(28.dp))
                            .background(Color(0xF5005B52))
                            .padding(horizontal = 28.dp, vertical = 20.dp),
                        Arrangement.spacedBy(20.dp),
                        Alignment.CenterVertically,
                    ) {
                        Glyph(Icons.Search, null, 48, Color.White)
                        BasicText(
                            tomtomLoading,
                            style = TextStyle(color = Color.White, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(Color(0x33FFFFFF))
                                .tap(34, stringResource(R.string.stop_nav), onClick = onStopTomTomNav),
                            Alignment.Center,
                        ) {
                            Glyph(Icons.Close, null, 34, Color.White)
                        }
                    }
                } else if (displayNav != null) {
                    NavBanner(
                        nav = displayNav,
                        onClick = {
                            if (isTomTomActive) {
                                onSearchDest()
                            } else {
                                val sent = displayNav.openIntent?.let { runCatching { it.send(); true }.getOrDefault(false) } ?: false
                                if (!sent) open()
                            }
                        },
                        onStop = if (isTomTomActive) onStopTomTomNav else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (activeCameraAlert != null) {
                    CameraAlertBanner(
                        alert = activeCameraAlert,
                        onClick = {
                            when {
                                activeCameraAlert.isPreview -> speedCameras.dismissPreview()
                                cameraSource == CameraSource.RADARBOT -> {
                                    val sent = radarbotLive?.openIntent?.let { runCatching { it.send(); true }.getOrDefault(false) } ?: false
                                    if (!sent) onOpenRadarbot()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Google-Maps-style vivid blue road callout pill & live traffic status chip above the bottom-left buttons
        val roadBadge = displayNav?.roadBadgeLabel
        val showJamChip = mapTraffic && !hasTomTom && displayNav != null && trafficLevel != TrafficLevel.FREE
        if (roadBadge != null || showJamChip || hasTomTom) {
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 120.dp),
                Arrangement.spacedBy(10.dp),
            ) {
                if (roadBadge != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xF02848F2))
                            .border(2.dp, Color(0x55FFFFFF), RoundedCornerShape(20.dp))
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Txt(roadBadge, 28, Color.White, bold = true)
                    }
                }
                if (hasTomTom || showJamChip) {
                    val (dotColor, chipText) = when {
                        hasTomTom -> Color(0xFF34A853) to stringResource(R.string.traffic_live)
                        trafficLevel == TrafficLevel.HEAVY -> Color(0xFFEA4335) to stringResource(R.string.traffic_heavy)
                        else -> Color(0xFFFBBC04) to stringResource(R.string.traffic_moderate)
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(btnFill)
                            .border(1.5.dp, btnBorder, RoundedCornerShape(18.dp))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        Arrangement.spacedBy(10.dp),
                        Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(16.dp).background(dotColor, CircleShape))
                        Txt(chipText, 24, btnInk, bold = true)
                    }
                }
            }
        }

        // Floating Navigate (+ Pin Camera in built-in mode, + Stop when TomTom route active) pills in bottom-left
        Row(
            Modifier.align(Alignment.BottomStart).padding(20.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Row(
                Modifier.height(86.dp)
                    .card(26, btnFill).border(2.dp, btnBorder, RoundedCornerShape(26.dp))
                    .tap(26, stringResource(R.string.open_maps), onClick = open)
                    .padding(start = 22.dp, end = 28.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Glyph(Icons.Arrow, null, 38, accent.color)
                Txt(stringResource(R.string.open_maps), 30, btnInk, bold = true)
            }
            if (cameraSource == CameraSource.BUILT_IN) {
                Row(
                    Modifier.height(86.dp)
                        .card(26, btnFill).border(2.dp, btnBorder, RoundedCornerShape(26.dp))
                        .tap(26, stringResource(R.string.camera_pin_btn), onLong = onPinCameraDetailed, onClick = onPinCamera)
                        .padding(start = 20.dp, end = 24.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    Glyph(Icons.RadarCamera, null, 34, Color(0xFFFF6D00))
                    Txt(stringResource(R.string.camera_pin_btn), 28, btnInk, bold = true)
                }
            }
            if (tomtomNav.isActive) {
                Row(
                    Modifier.height(86.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(Color(0xEED93025))
                        .border(2.dp, Color(0x44FFFFFF), RoundedCornerShape(26.dp))
                        .tap(26, stringResource(R.string.stop_nav), onClick = onStopTomTomNav)
                        .padding(start = 20.dp, end = 24.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    Glyph(Icons.Close, null, 30, Color.White)
                    Txt(stringResource(R.string.stop_nav), 28, Color.White, bold = true)
                }
            }
        }
        // Floating unified theme (Auto/Light/Dark) & zoom buttons on the right side
        Column(
            Modifier.align(Alignment.BottomEnd).padding(20.dp),
            Arrangement.spacedBy(10.dp),
        ) {
            when (themeMode) {
                ThemeMode.AUTO -> Box(
                    Modifier.size(84.dp).card(24, btnFill).border(2.dp, btnBorder, RoundedCornerShape(24.dp)).tap(24, onClick = onCycleThemeMode),
                    Alignment.Center,
                ) {
                    Txt("A", 36, accent.color, bold = true)
                }
                ThemeMode.LIGHT -> MapBtn(Icons.Sun, btnFill, btnBorder, btnInk, onCycleThemeMode)
                ThemeMode.DARK -> MapBtn(Icons.ScreenOff, btnFill, btnBorder, btnInk, onCycleThemeMode)
            }
            MapBtn(Icons.Add, btnFill, btnBorder, btnInk) { zoom = (zoom + 1.0).coerceAtMost(18.5) }
            MapBtn(Icons.Minus, btnFill, btnBorder, btnInk) { zoom = (zoom - 1.0).coerceAtLeast(12.0) }
        }
    }
}

/** Google-Maps-style dark teal turn-by-turn banner overlaid on the map card while navigating. */
@Composable
private fun NavBanner(nav: NavInfo, onClick: () -> Unit, onStop: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val tealMain = Color(0xF5005B52)
    val tealSub = Color(0xF500423B)
    val mainShape = RoundedCornerShape(
        topStart = 28.dp,
        topEnd = 28.dp,
        bottomEnd = 28.dp,
        bottomStart = if (nav.eta != null) 0.dp else 28.dp,
    )
    val fallbackArrow = when (nav.turnDir) {
        TurnDir.LEFT -> Icons.TurnLeft
        TurnDir.RIGHT -> Icons.TurnRight
        TurnDir.UTURN -> Icons.TurnUTurn
        TurnDir.ROUNDABOUT -> Icons.TurnRoundabout
        TurnDir.STRAIGHT -> Icons.TurnStraight
        TurnDir.UNKNOWN -> Icons.Arrow
    }
    Column(modifier.tap(28, stringResource(R.string.open_maps), onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().clip(mainShape).background(tealMain).padding(horizontal = 32.dp, vertical = 22.dp),
            Arrangement.spacedBy(24.dp),
            Alignment.CenterVertically,
        ) {
            if (nav.icon != null) {
                Image(
                    nav.icon,
                    null,
                    Modifier.size(84.dp).clip(RoundedCornerShape(16.dp)),
                    colorFilter = if (nav.tintIcon) ColorFilter.tint(Color.White) else null,
                )
            } else {
                Glyph(fallbackArrow, null, 72, Color.White)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                BasicText(
                    nav.primary,
                    style = TextStyle(color = Color.White, fontSize = 44.sp, lineHeight = 52.sp, fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!nav.secondary.isNullOrBlank()) {
                    BasicText(
                        nav.secondary,
                        style = TextStyle(color = Color(0xFFE0F2F1), fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onStop != null) {
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                        .tap(36, stringResource(R.string.stop_nav), onClick = onStop),
                    Alignment.Center,
                ) {
                    Glyph(Icons.Close, null, 36, Color.White)
                }
            }
        }
        if (nav.eta != null) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
                    .background(tealSub)
                    .padding(horizontal = 28.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    nav.eta,
                    style = TextStyle(color = Color.White, fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Radarbot-style floating speed/red-light camera warning card with Thai circular speed-limit sign and live countdown. */
@Composable
private fun CameraAlertBanner(alert: CameraAlert, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cam = alert.camera
    val bgColor = if (alert.overspeed) Color(0xF2C62828) else Color(0xF2181C24)
    val borderColor = if (alert.overspeed) Color(0xFFFF8A80) else Color(0xFFFF6D00)
    val titleRes = if (cam.kind == CameraKind.RED_LIGHT) R.string.camera_type_redlight else R.string.camera_type_speed
    val distLabel = formatThaiDistance(alert.distanceMeters)

    Row(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .background(bgColor)
            .border(3.dp, borderColor, RoundedCornerShape(28.dp))
            .tap(28, stringResource(titleRes), onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp),
        Arrangement.spacedBy(20.dp),
        Alignment.CenterVertically,
    ) {
        // Authentic Thai circular speed limit sign (or vivid camera icon badge when speed limit is unspecified)
        val limit = cam.maxSpeedKmh
        if (limit != null) {
            Box(
                Modifier
                    .size(92.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(9.dp, Color(0xFFD93025), CircleShape),
                Alignment.Center,
            ) {
                BasicText(
                    limit.toString(),
                    style = TextStyle(color = Color(0xFF111318), fontSize = if (limit >= 100) 32.sp else 38.sp, fontWeight = FontWeight.ExtraBold),
                    maxLines = 1,
                )
            }
        } else {
            Box(
                Modifier
                    .size(92.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFD93025))
                    .border(4.dp, Color.White, CircleShape),
                Alignment.Center,
            ) {
                Glyph(Icons.RadarCamera, null, 48, Color.White)
            }
        }

        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Icons.RadarCamera, null, 30, if (alert.overspeed) Color(0xFFFFE082) else Color(0xFFFF9100))
                BasicText(
                    alert.customTitle ?: stringResource(titleRes),
                    style = TextStyle(color = Color.White, fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val badge = when {
                    alert.isPreview -> stringResource(R.string.camera_preview_tag)
                    !alert.sourceLabel.isNullOrBlank() -> alert.sourceLabel
                    else -> null
                }
                if (badge != null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (alert.sourceLabel != null) Color(0xCCFF6D00) else Color(0x33FFFFFF))
                            .padding(horizontal = 12.dp, vertical = 3.dp),
                    ) {
                        Txt(badge, 20, Color.White, bold = true)
                    }
                }
            }
            val subText = when {
                alert.overspeed -> stringResource(R.string.camera_slow_down)
                !cam.roadName.isNullOrBlank() -> cam.roadName
                else -> null
            }
            if (subText != null) {
                BasicText(
                    subText,
                    style = TextStyle(
                        color = if (alert.overspeed) Color(0xFFFFEE58) else Color(0xFFD0D6E0),
                        fontSize = 26.sp,
                        lineHeight = 32.sp,
                        fontWeight = if (alert.overspeed) FontWeight.Bold else FontWeight.Medium,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (alert.distanceMeters > 0.0) {
            BasicText(
                distLabel,
                style = TextStyle(
                    color = if (alert.overspeed) Color(0xFFFFEE58) else Color(0xFFFFAB40),
                    fontSize = 44.sp,
                    lineHeight = 50.sp,
                    fontWeight = FontWeight.ExtraBold,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MapBtn(icon: ImageVector, fill: Color, border: Color, ink: Color, onClick: () -> Unit) =
    Box(
        Modifier.size(84.dp).card(24, fill).border(2.dp, border, RoundedCornerShape(24.dp)).tap(24, onClick = onClick),
        Alignment.Center,
    ) {
        Glyph(icon, null, 40, ink)
    }

@Composable
private fun Music(media: Media, accent: Accent, act: HomeActions, compact: Boolean = false) {
    val now = media.now
    val title = when { !media.hasAccess -> stringResource(R.string.music_access); now == null -> stringResource(R.string.music_none); else -> now.title ?: stringResource(R.string.music_playing) }
    val sub = when { !media.hasAccess -> stringResource(R.string.music_access_sub); now == null -> stringResource(R.string.music_none_sub); else -> now.artist }
    Column(Modifier.fillMaxWidth().card().padding(if (compact) 22.dp else 32.dp), Arrangement.spacedBy(if (compact) 18.dp else 24.dp)) {
        Row(
            Modifier.fillMaxWidth().tap { if (media.hasAccess) act.openPlayer() else act.allowMusic() },
            Arrangement.spacedBy(if (compact) 20.dp else 28.dp), Alignment.CenterVertically,
        ) {
            val artSize = if (compact) 104.dp else 132.dp
            val art = Modifier.size(artSize).clip(RoundedCornerShape(22.dp))
            if (now?.art != null) Image(now.art, null, art, contentScale = ContentScale.Crop)
            else Box(art.background(Brush.linearGradient(listOf(accent.color, Color(0xFF24262D)))), Alignment.Center) { Glyph(Icons.YouTubeMusic, null, if (compact) 52 else 64, Color.White) }
            Column(Modifier.weight(1f)) {
                Txt(title, if (compact) 34 else 44, bold = true)
                Txt(sub, if (compact) 26 else 34, Dim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) {
            val playing = now?.playing == true
            val h = if (compact) 94 else 112
            Key(Icons.Previous, R.string.previous, Tile, Ink, heightDp = h) { media.previous() }
            Key(if (playing) Icons.Pause else Icons.Play, if (playing) R.string.pause else R.string.play, accent.color, accent.on, 1.35f, heightDp = h) { media.toggle() }
            Key(Icons.Next, R.string.next, Tile, Ink, heightDp = h) { media.next() }
        }
    }
}

@Composable
private fun RowScope.Key(icon: ImageVector, label: Int, fill: Color, ink: Color, weight: Float = 1f, heightDp: Int = 112, onClick: () -> Unit) =
    Box(Modifier.weight(weight).height(heightDp.dp).card(28, fill).tap(28, onClick = onClick), Alignment.Center) {
        Glyph(icon, stringResource(label), if (heightDp < 100) 48 else 56, ink)
    }

@Composable
private fun Bar(slots: Map<String, AppEntry?>, repicked: Set<String>, act: HomeActions, compact: Boolean = false, modifier: Modifier) {
    Row(modifier.fillMaxWidth().height(if (compact) 112.dp else 132.dp), Arrangement.spacedBy(if (compact) 10.dp else 12.dp)) {
        val cell = Modifier.weight(1f).fillMaxHeight()
        @Composable fun slot(s: Slot, glyph: ImageVector, fill: Color = CardFill) {
            // Any button the user pointed at another app takes both that app's name and its real icon.
            val own = slots[s.id]?.takeIf { s.id in repicked }
            BarTile(own?.label ?: s.name ?: stringResource(s.nameRes), glyph, own, cell, if (own != null) CardFill else fill, compact, { act.changeSlot(s) }) { act.openSlot(s) }
        }
        // holding it goes straight to Settings, also reachable if a system bar should cover the top of the screen
        BarTile(stringResource(R.string.all_apps), Icons.AllApps, null, cell, compact = compact, onLong = act.settings, onClick = act.allApps)
        slot(YOUTUBE, Icons.YouTube)
        slot(YT_MUSIC, Icons.YouTubeMusic)
        slot(PHONE_LINK, Icons.PhoneLink)
        BarTile(stringResource(R.string.screen_off), Icons.ScreenOff, null, cell, compact = compact, onClick = act.screenOff)
        slot(PHONE, Icons.Phone)
        slot(RADIO, Icons.Radio)
        slot(CAMERA_360, Icons.Camera360, Tile)
    }
}
