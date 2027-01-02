package app.carlauncher

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Full-screen page over Home. Opaque: at a glance, two overlapping layers are unreadable. */
@Composable
fun Sheet(title: String, onClose: () -> Unit, extra: @Composable RowScope.() -> Unit = {}, body: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().background(Night).pointerInput(Unit) { detectTapGestures { } }.padding(horizontal = 64.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 32.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Txt(title, 54, bold = true, modifier = Modifier.weight(1f))
            extra()
            Box(Modifier.size(104.dp).clip(RoundedCornerShape(28.dp)).background(Tile).tap(28, onClick = onClose), Alignment.Center) {
                Glyph(Icons.Close, stringResource(R.string.close), 48)
            }
        }
        body()
    }

@Composable
fun Drawer(apps: List<AppEntry>, onOpen: (AppEntry) -> Unit, onSettings: () -> Unit, onClose: () -> Unit) =
    Sheet(stringResource(R.string.all_apps), onClose, { Pill(stringResource(R.string.settings), onClick = onSettings) }) {
        Txt(stringResource(R.string.pick_hint), 32, Dim, Modifier.padding(bottom = 24.dp))
        AppGrid(apps, onOpen)
    }

@Composable
fun Picker(slotName: String, apps: List<AppEntry>, onPick: (AppEntry?) -> Unit, onClose: () -> Unit) =
    Sheet(stringResource(R.string.pick_app, slotName), onClose, { Pill(stringResource(R.string.reset)) { onPick(null) } }) {
        AppGrid(apps, onPick)
    }

@Composable
private fun AppGrid(apps: List<AppEntry>, onClick: (AppEntry) -> Unit) =
    LazyVerticalGrid(GridCells.Fixed(7), contentPadding = PaddingValues(bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(28.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(apps, key = { it.component }) { app -> AppTile(app) { onClick(app) } }
    }

class SettingsActions(
    val openGarage: () -> Unit,
    val setAccent: (Accent) -> Unit,
    val setThemeMode: (ThemeMode) -> Unit,
    val setMapLayout: (MapLayout) -> Unit,
    val setCarScene: (CarSceneStyle) -> Unit,
    val setNightSky: (NightSky) -> Unit,
    val setCarView: (CarView) -> Unit,
    val setMapViewMode: (MapViewMode) -> Unit,
    val setRouteStyle: (RouteStyle) -> Unit,
    val setMapCarIcon: (Boolean) -> Unit,
    val setMapCarBase: (CarBaseStyle) -> Unit,
    val setMapTraffic: (Boolean) -> Unit,
    val editTomTomKey: () -> Unit,
    val setCameraSource: (CameraSource) -> Unit,
    val setRadarbotAutoStart: (Boolean) -> Unit,
    val openRadarbot: () -> Unit,
    val openRadarbotOverlay: () -> Unit,
    val setCameraAlertDist: (Int) -> Unit,
    val setCameraSoundMode: (CameraSoundMode) -> Unit,
    val testCameraAlert: () -> Unit,
    val importCameraFile: () -> Unit,
    val clearCustomCameras: () -> Unit,
    val setLanguage: (String) -> Unit,
    val setHideBar: (Boolean) -> Unit,
    val setKeepRoute: (Boolean) -> Unit,
    val setAutoUpdate: (Boolean) -> Unit,
    val checkUpdate: () -> Unit,
    val downloadUpdate: (ReleaseUpdate) -> Unit,
    val installUpdate: () -> Unit,
    val allowLocation: () -> Unit,
    val allowMusic: () -> Unit,
    val setHome: (Boolean) -> Unit,
    val openItself: () -> Unit,
    val unitSettings: () -> Unit,
    val close: () -> Unit,
)

@Composable
fun SettingsSheet(accent: Accent, carModel: CarModel, carPaint: CarPaint, themeMode: ThemeMode, mapLayout: MapLayout, carScene: CarSceneStyle, nightSky: NightSky, carView: CarView, mapViewMode: MapViewMode, routeStyle: RouteStyle, mapCarIcon: Boolean, mapCarBase: CarBaseStyle, mapTraffic: Boolean, tomtomKey: String, cameraSource: CameraSource, radarbotAutoStart: Boolean, radarbotInstalled: Boolean, radarbotRunning: Boolean, cameraAlertDist: Int, cameraSoundMode: CameraSoundMode, cameraCount: Int, customCameraCount: Int, osmCameraCount: Int, cameraLoading: Boolean, language: String, hideBar: Boolean, keepRoute: Boolean, autoUpdate: Boolean, updateState: UpdateState, location: Boolean, music: Boolean, isHome: Boolean, opensItself: Boolean, act: SettingsActions) =
    Sheet(stringResource(R.string.settings), act.close) {
        val carThumb = rememberPaintedCar(carModel.rearRes, carModel.rearMaskRes, carPaint)
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(20.dp)) {
            Line(R.string.my_car) {
                Row(
                    Modifier
                        .height(104.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(Tile)
                        .tap(26, onClick = act.openGarage)
                        .padding(horizontal = 24.dp),
                    Arrangement.spacedBy(18.dp),
                    Alignment.CenterVertically,
                ) {
                    if (carThumb != null) {
                        Image(carThumb, carModel.fullName, Modifier.size(80.dp))
                    }
                    Column {
                        Txt(carModel.fullName, 30, bold = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(carPaint.swatch)
                                    .border(1.dp, Color(0x44808080), CircleShape),
                            )
                            Txt(stringResource(carPaint.nameRes), 24, Dim)
                        }
                    }
                }
                Pill(stringResource(R.string.choose_car), accent.color, accent.on, onClick = act.openGarage)
            }
            Line(R.string.map_layout) {
                listOf(
                    MapLayout.NORMAL to R.string.layout_normal,
                    MapLayout.LEFT_RUDDER to R.string.layout_left_rudder,
                    MapLayout.RIGHT_RUDDER to R.string.layout_right_rudder,
                ).forEach { (layout, name) ->
                    Choice(stringResource(name), layout == mapLayout, accent) { act.setMapLayout(layout) }
                }
            }
            Line(R.string.accent) {
                PRESETS.forEach { (name, a) ->
                    val on = a.color == accent.color
                    Row(
                        Modifier.height(96.dp).clip(RoundedCornerShape(24.dp)).background(Tile)
                            .border(if (on) 3.dp else 0.dp, if (on) Ink else Color.Transparent, RoundedCornerShape(24.dp))
                            .tap { act.setAccent(a) }.padding(horizontal = 28.dp),
                        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp).background(a.color, CircleShape)); Txt(name, 28)
                    }
                }
            }
            Line(R.string.custom_color) { HueBar { act.setAccent(Accent(Color.hsv(it, .82f, 1f))) } }
            Line(R.string.theme_mode) {
                listOf(
                    ThemeMode.AUTO to R.string.theme_auto,
                    ThemeMode.LIGHT to R.string.theme_light,
                    ThemeMode.DARK to R.string.theme_dark,
                ).forEach { (mode, name) ->
                    Choice(stringResource(name), mode == themeMode, accent) { act.setThemeMode(mode) }
                }
            }
            Line(R.string.car_scene) {
                listOf(
                    CarSceneStyle.LIVING to R.string.scene_living,
                    CarSceneStyle.CLASSIC to R.string.scene_classic,
                ).forEach { (style, name) ->
                    Choice(stringResource(name), style == carScene, accent) { act.setCarScene(style) }
                }
            }
            if (carScene == CarSceneStyle.LIVING) {
                Line(R.string.night_sky) {
                    listOf(
                        NightSky.CITY_LIGHTS to R.string.night_sky_city,
                        NightSky.STARRY_SKY to R.string.night_sky_stars,
                    ).forEach { (sky, name) ->
                        Choice(stringResource(name), sky == nightSky, accent) { act.setNightSky(sky) }
                    }
                }
            }
            Line(R.string.car_view) {
                listOf(CarView.REAR_ROAD to R.string.car_view_rear, CarView.FRONT_ROLLING to R.string.car_view_front).forEach { (view, name) ->
                    Choice(stringResource(name), view == carView, accent) { act.setCarView(view) }
                }
            }
            Line(R.string.map_mode) {
                listOf(
                    MapViewMode.HORIZON_SKY to R.string.map_horizon,
                    MapViewMode.TILT_3D to R.string.map_3d,
                    MapViewMode.FLAT_2D to R.string.map_2d,
                ).forEach { (mode, name) ->
                    Choice(stringResource(name), mode == mapViewMode, accent) { act.setMapViewMode(mode) }
                }
            }
            Line(R.string.route_style) {
                listOf(
                    RouteStyle.IGO_NEON to R.string.route_style_igo,
                    RouteStyle.GOOGLE_BLUE to R.string.route_style_google,
                    RouteStyle.AMAP_GREEN to R.string.route_style_amap,
                ).forEach { (style, name) ->
                    Choice(stringResource(name), style == routeStyle, accent) { act.setRouteStyle(style) }
                }
            }
            Line(R.string.nav_icon) {
                listOf(true to R.string.nav_icon_car, false to R.string.nav_icon_arrow).forEach { (car, name) ->
                    Choice(stringResource(name), car == mapCarIcon, accent) { act.setMapCarIcon(car) }
                }
            }
            if (mapCarIcon) {
                Line(R.string.map_car_base) {
                    listOf(
                        CarBaseStyle.NONE to R.string.car_base_none,
                        CarBaseStyle.HIGHLIGHT to R.string.car_base_highlight,
                        CarBaseStyle.COMPASS to R.string.car_base_compass,
                    ).forEach { (style, name) ->
                        Choice(stringResource(name), style == mapCarBase, accent) { act.setMapCarBase(style) }
                    }
                }
            }
            Line(R.string.map_traffic) {
                listOf(true to R.string.auto_update_on, false to R.string.auto_update_off).forEach { (on, name) ->
                    Choice(stringResource(name), on == mapTraffic, accent) { act.setMapTraffic(on) }
                }
            }
            if (mapTraffic) {
                Line(R.string.tomtom_traffic_key) {
                    val hasKey = buildTomTomTrafficTileUrl(tomtomKey, true) != null
                    Pill(
                        stringResource(if (hasKey) R.string.tomtom_key_edit else R.string.tomtom_key_set),
                        if (hasKey) Tile else accent.color,
                        if (hasKey) Ink else accent.on,
                        onClick = act.editTomTomKey,
                    )
                    val status = if (hasKey) {
                        stringResource(R.string.tomtom_key_connected, tomtomKey.trim().takeLast(4))
                    } else {
                        stringResource(R.string.tomtom_key_free_mode)
                    }
                    Txt(status, 26, Dim)
                }
            }
            Line(R.string.camera_alerts) {
                listOf(
                    CameraSource.BUILT_IN to R.string.camera_source_builtin,
                    CameraSource.RADARBOT to R.string.camera_source_radarbot,
                    CameraSource.OFF to R.string.auto_update_off,
                ).forEach { (src, name) ->
                    Choice(stringResource(name), src == cameraSource, accent) { act.setCameraSource(src) }
                }
            }
            if (cameraSource == CameraSource.BUILT_IN) {
                Line(R.string.camera_alert_dist) {
                    listOf(
                        500 to R.string.camera_dist_500,
                        800 to R.string.camera_dist_800,
                        1200 to R.string.camera_dist_1200,
                    ).forEach { (meters, name) ->
                        Choice(stringResource(name), meters == cameraAlertDist, accent) { act.setCameraAlertDist(meters) }
                    }
                }
                Line(R.string.camera_sound_mode) {
                    listOf(
                        CameraSoundMode.VOICE_AND_BEEP to R.string.camera_sound_voice_beep,
                        CameraSoundMode.BEEP_ONLY to R.string.camera_sound_beep,
                        CameraSoundMode.SILENT to R.string.camera_sound_silent,
                    ).forEach { (mode, name) ->
                        Choice(stringResource(name), mode == cameraSoundMode, accent) { act.setCameraSoundMode(mode) }
                    }
                }
                Line(R.string.camera_test_row) {
                    Pill(stringResource(R.string.camera_test_btn), accent.color, accent.on, onClick = act.testCameraAlert)
                    val dbStatus = if (cameraLoading) {
                        stringResource(R.string.camera_loading)
                    } else {
                        stringResource(R.string.camera_loaded_breakdown, cameraCount, customCameraCount, osmCameraCount)
                    }
                    Txt(dbStatus, 26, Dim)
                }
                Line(R.string.camera_import_row) {
                    Pill(stringResource(R.string.camera_import_btn), accent.color, accent.on, onClick = act.importCameraFile)
                    if (customCameraCount > 0) {
                        Pill(stringResource(R.string.camera_clear_btn, customCameraCount), onClick = act.clearCustomCameras)
                    }
                }
                Txt(stringResource(R.string.camera_import_tip), 24, Dim, Modifier.padding(start = 12.dp))
            } else if (cameraSource == CameraSource.RADARBOT) {
                Line(R.string.radarbot_auto_start) {
                    listOf(true to R.string.auto_update_on, false to R.string.auto_update_off).forEach { (on, name) ->
                        Choice(stringResource(name), on == radarbotAutoStart, accent) { act.setRadarbotAutoStart(on) }
                    }
                }
                Line(R.string.radarbot_setup) {
                    Pill(
                        stringResource(if (radarbotInstalled) R.string.radarbot_open_btn else R.string.radarbot_install_btn),
                        accent.color,
                        accent.on,
                        onClick = act.openRadarbot,
                    )
                    if (radarbotInstalled) {
                        Pill(stringResource(R.string.radarbot_overlay_btn), onClick = act.openRadarbotOverlay)
                    }
                    if (!music) {
                        Pill(stringResource(R.string.radarbot_notif_btn), onClick = act.allowMusic)
                    }
                }
                val rbStatus = when {
                    !radarbotInstalled -> stringResource(R.string.radarbot_status_missing)
                    radarbotRunning -> stringResource(R.string.radarbot_status_running)
                    else -> stringResource(R.string.radarbot_status_ready)
                }
                Txt(rbStatus + " · " + stringResource(R.string.radarbot_tip), 24, Dim, Modifier.padding(start = 12.dp))
            }
            Line(R.string.language) {
                listOf("th" to "ไทย", "en" to "English").forEach { (code, name) -> Choice(name, code == language, accent) { act.setLanguage(code) } }
            }
            Line(R.string.top_bar) {
                listOf(true to R.string.hide, false to R.string.show).forEach { (hide, name) -> Choice(stringResource(name), hide == hideBar, accent) { act.setHideBar(hide) } }
            }
            Line(R.string.keep_route) {
                listOf(true to R.string.keep, false to R.string.dont_keep).forEach { (keep, name) -> Choice(stringResource(name), keep == keepRoute, accent) { act.setKeepRoute(keep) } }
            }
            Line(R.string.perm_gps) { Permission(location, accent, act.allowLocation) }
            Line(R.string.perm_music) { Permission(music, accent, act.allowMusic) }
            Line(R.string.home_screen) { Pill(stringResource(if (isHome) R.string.stop_home else R.string.use_as_home)) { act.setHome(!isHome) } }
            if (isHome) Line(R.string.auto_home) { Permission(opensItself, accent, act.openItself) }
            Line(R.string.auto_update) {
                listOf(true to R.string.auto_update_on, false to R.string.auto_update_off).forEach { (on, name) ->
                    Choice(stringResource(name), on == autoUpdate, accent) { act.setAutoUpdate(on) }
                }
            }
            Line(R.string.app_update) {
                when (updateState) {
                    UpdateState.Idle -> {
                        Pill(stringResource(R.string.update_check), onClick = act.checkUpdate)
                        Txt("v${BuildConfig.VERSION_NAME}", 28, Dim)
                    }
                    UpdateState.Checking -> {
                        Txt(stringResource(R.string.update_checking), 30, Dim)
                    }
                    is UpdateState.UpToDate -> {
                        Pill(stringResource(R.string.update_check), onClick = act.checkUpdate)
                        Txt(stringResource(R.string.update_up_to_date, BuildConfig.VERSION_NAME), 28, Dim)
                    }
                    is UpdateState.Available -> {
                        Pill(stringResource(R.string.update_download, updateState.release.versionName), accent.color, accent.on) {
                            act.downloadUpdate(updateState.release)
                        }
                    }
                    is UpdateState.Downloading -> {
                        val label = if (updateState.progress >= 0) {
                            stringResource(R.string.update_downloading, updateState.release.versionName, updateState.progress)
                        } else {
                            stringResource(R.string.update_downloading_unknown, updateState.release.versionName)
                        }
                        Txt(label, 30, accent.color, bold = true)
                    }
                    is UpdateState.ReadyToInstall -> {
                        Pill(stringResource(R.string.update_install, updateState.release.versionName), accent.color, accent.on, onClick = act.installUpdate)
                    }
                    is UpdateState.Failed -> {
                        Pill(stringResource(R.string.update_retry), onClick = act.checkUpdate)
                        Txt(stringResource(R.string.update_failed), 28, Dim)
                    }
                }
            }
            Line(R.string.unit_settings) { Pill(stringResource(R.string.unit_settings), onClick = act.unitSettings) }
            Txt(stringResource(R.string.credits) + " · v" + BuildConfig.VERSION_NAME, 24, Dim, Modifier.padding(vertical = 20.dp))
        }
    }

@Composable
private fun Line(label: Int, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 96.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(stringResource(label), 32, Dim, Modifier.width(620.dp))
        Row(Modifier.weight(1f), Arrangement.spacedBy(16.dp), Alignment.CenterVertically, content)
    }

@Composable
private fun Choice(name: String, on: Boolean, accent: Accent, choose: () -> Unit) =
    Pill(name, if (on) accent.color else Tile, if (on) accent.on else Ink) { if (!on) choose() }

@Composable
private fun Permission(granted: Boolean, accent: Accent, allow: () -> Unit) =
    if (granted) Txt(stringResource(R.string.on), 32) else Pill(stringResource(R.string.turn_on), accent.color, accent.on, onClick = allow)

@Composable
private fun HueBar(onHue: (Float) -> Unit) = Box(
    Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(24.dp))
        .background(Brush.horizontalGradient((0..12).map { Color.hsv(it * 30f % 360f, .82f, 1f) }))
        .pointerInput(Unit) { detectTapGestures { onHue((it.x / size.width * 359f).coerceIn(0f, 359f)) } }
        .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> onHue((c.position.x / size.width * 359f).coerceIn(0f, 359f)) } },
)
