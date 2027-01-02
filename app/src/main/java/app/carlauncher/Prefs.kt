package app.carlauncher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.core.content.edit
import java.util.Locale

data class Accent(val color: Color) {
    /** Text and icons drawn on top of the accent. */
    val on: Color get() = if (color.luminance() > 0.35f) Color(0xFF14100A) else Color.White
}

val PRESETS = listOf(
    "RS Red" to Accent(Color(0xFFE5203B)),
    "e:HEV Blue" to Accent(Color(0xFF2684FF)),
    "Amber" to Accent(Color(0xFFFFAA28)),
    "Mono" to Accent(Color(0xFFD6D9E0)),
)

/** The head unit is often left in English, so the app has its own language switch. */
fun Context.inAppLanguage(): Context =
    createConfigurationContext(resources.configuration.apply { setLocale(Locale.forLanguageTag(Prefs(this@inAppLanguage).language)) })

enum class ThemeMode(val id: String) {
    AUTO("auto"),
    LIGHT("light"),
    DARK("dark");

    fun next(): ThemeMode = when (this) {
        AUTO -> LIGHT
        LIGHT -> DARK
        DARK -> AUTO
    }

    companion object {
        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class MapLayout(val id: String) {
    NORMAL("normal"),
    LEFT_RUDDER("left_rudder"),
    RIGHT_RUDDER("right_rudder");

    companion object {
        fun fromId(id: String?): MapLayout = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class NightSky(val id: String) {
    CITY_LIGHTS("city"),
    STARRY_SKY("stars");

    companion object {
        fun fromId(id: String?): NightSky = entries.firstOrNull { it.id == id } ?: CITY_LIGHTS
    }
}

enum class CarSceneStyle(val id: String) {
    LIVING("living"),
    CLASSIC("classic");

    companion object {
        fun fromId(id: String?): CarSceneStyle = entries.firstOrNull { it.id == id } ?: LIVING
    }
}

enum class CarBaseStyle(val id: String) {
    NONE("none"),
    HIGHLIGHT("highlight"),
    COMPASS("compass");

    companion object {
        fun fromId(id: String?): CarBaseStyle = entries.firstOrNull { it.id == id } ?: COMPASS
    }
}

enum class MapViewMode(val id: String) {
    FLAT_2D("2d"),
    TILT_3D("3d"),
    HORIZON_SKY("horizon");

    companion object {
        fun fromId(id: String?): MapViewMode = entries.firstOrNull { it.id == id } ?: HORIZON_SKY
    }
}

enum class RouteStyle(val id: String) {
    IGO_NEON("igo_neon"),
    GOOGLE_BLUE("google_blue"),
    AMAP_GREEN("amap_green");

    companion object {
        fun fromId(id: String?): RouteStyle = entries.firstOrNull { it.id == id } ?: IGO_NEON
    }
}

/** Everything the launcher remembers, except trips. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    var accent by mutableStateOf(Accent(Color(sp.getInt("accent", 0xFFE5203B.toInt()))))
        private set

    fun chooseAccent(value: Accent) {
        accent = value
        val c = value.color
        sp.edit { putInt("accent", android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())) }
    }

    /** Hide the system bar while this launcher is on screen. */
    var hideBar by mutableStateOf(sp.getBoolean("hide_bar", true))
        private set

    fun chooseHideBar(hide: Boolean) {
        hideBar = hide
        sp.edit { putBoolean("hide_bar", hide) }
    }

    /** Off: trips are still counted, but the route and speeds are not kept. */
    var keepRoute by mutableStateOf(sp.getBoolean("keep_route", true))
        private set

    fun chooseKeepRoute(keep: Boolean) {
        keepRoute = keep
        sp.edit { putBoolean("keep_route", keep) }
    }

    /** Selected car brand & model in My Car garage. */
    var carModel by mutableStateOf(CarModel.fromId(sp.getString("car_model", CarModel.HONDA_CITY.id)))
        private set

    fun chooseCarModel(model: CarModel) {
        carModel = model
        sp.edit { putString("car_model", model.id) }
    }

    /** Selected car body paint color in My Car garage. */
    var carPaint by mutableStateOf(CarPaint.fromId(sp.getString("car_paint", CarPaint.WHITE.id)))
        private set

    fun chooseCarPaint(paint: CarPaint) {
        carPaint = paint
        sp.edit { putString("car_paint", paint.id) }
    }

    /** Rear 3D highway chase view or 3/4 rolling front view. */
    var carView by mutableStateOf(CarView.fromId(sp.getString("car_view", CarView.REAR_ROAD.id)))
        private set

    fun chooseCarView(view: CarView) {
        carView = view
        sp.edit { putString("car_view", view.id) }
    }

    /** Unified theme mode controlling screen UI, map style, and navigation route together. */
    var themeMode by mutableStateOf(ThemeMode.fromId(sp.getString("theme_mode", ThemeMode.AUTO.id)))
        private set

    fun chooseThemeMode(mode: ThemeMode) {
        themeMode = mode
        sp.edit { putString("theme_mode", mode.id) }
    }

    /** Dashboard layout matched to normal view or TQ10 Left/Right Rudder Google Maps PIP window. */
    var mapLayout by mutableStateOf(MapLayout.fromId(sp.getString("map_layout", MapLayout.NORMAL.id)))
        private set

    fun chooseMapLayout(layout: MapLayout) {
        mapLayout = layout
        sp.edit { putString("map_layout", layout.id) }
    }

    /** Driving card background style: living real-time sky/weather or classic studio neon highway. */
    var carScene by mutableStateOf(CarSceneStyle.fromId(sp.getString("car_scene", CarSceneStyle.LIVING.id)))
        private set

    fun chooseCarScene(style: CarSceneStyle) {
        carScene = style
        sp.edit { putString("car_scene", style.id) }
    }

    /** Night sky style for the animated driving stage: glowing city skyline or starry night sky. */
    var nightSky by mutableStateOf(NightSky.fromId(sp.getString("night_sky", NightSky.CITY_LIGHTS.id)))
        private set

    fun chooseNightSky(sky: NightSky) {
        nightSky = sky
        sp.edit { putString("night_sky", sky.id) }
    }

    /** Map perspective mode: 2D overview, 3D tilted driving view, or 3D Horizon Sky (AMAP style). */
    var mapViewMode by mutableStateOf(
        sp.getString("map_view_mode", null)?.let { MapViewMode.fromId(it) }
            ?: if (!sp.getBoolean("map_3d", true)) MapViewMode.FLAT_2D else MapViewMode.HORIZON_SKY,
    )
        private set

    fun chooseMapViewMode(mode: MapViewMode) {
        mapViewMode = mode
        sp.edit {
            putString("map_view_mode", mode.id)
            putBoolean("map_3d", mode != MapViewMode.FLAT_2D)
        }
    }

    /** Navigation route line style (Cyan-Gold iGO Neon, Google Blue, or AMAP Emerald Green). */
    var routeStyle by mutableStateOf(RouteStyle.fromId(sp.getString("route_style", RouteStyle.IGO_NEON.id)))
        private set

    fun chooseRouteStyle(style: RouteStyle) {
        routeStyle = style
        sp.edit { putString("route_style", style.id) }
    }

    /** Navigation marker on the map: Honda City car (true) or classic arrow (false). */
    var mapCarIcon by mutableStateOf(sp.getBoolean("map_car_icon", true))
        private set

    fun chooseMapCarIcon(car: Boolean) {
        mapCarIcon = car
        sp.edit { putBoolean("map_car_icon", car) }
    }

    /** Ground base drawn beneath the car icon on the live map (None, Highlight Glow, or Compact Compass). */
    var mapCarBase by mutableStateOf(CarBaseStyle.fromId(sp.getString("map_car_base", CarBaseStyle.COMPASS.id)))
        private set

    fun chooseMapCarBase(style: CarBaseStyle) {
        mapCarBase = style
        sp.edit { putString("map_car_base", style.id) }
    }

    /** Show traffic congestion colors on the route and TomTom live traffic overlay when configured. */
    var mapTraffic by mutableStateOf(sp.getBoolean("map_traffic", true))
        private set

    fun chooseMapTraffic(on: Boolean) {
        mapTraffic = on
        sp.edit { putBoolean("map_traffic", on) }
    }

    /** Optional free personal TomTom Developer API key for live traffic flow tiles across all roads. */
    var tomtomKey by mutableStateOf(sp.getString("tomtom_key", "") ?: "")
        private set

    fun chooseTomTomKey(key: String) {
        val cleaned = key.trim()
        tomtomKey = cleaned
        sp.edit { putString("tomtom_key", cleaned) }
    }

    /** Speed camera alert source: Built-in (OSM), Radarbot app bridge/overlay, or Off. */
    var cameraSource by mutableStateOf(
        sp.getString("camera_source", null)?.let { CameraSource.fromId(it) }
            ?: if (sp.getBoolean("camera_alerts", true)) CameraSource.BUILT_IN else CameraSource.OFF,
    )
        private set

    fun chooseCameraSource(source: CameraSource) {
        cameraSource = source
        sp.edit {
            putString("camera_source", source.id)
            putBoolean("camera_alerts", source != CameraSource.OFF)
        }
    }

    /** Automatically launch Radarbot once on car start so its background radar & floating widget activate. */
    var radarbotAutoStart by mutableStateOf(sp.getBoolean("radarbot_auto_start", false))
        private set

    fun chooseRadarbotAutoStart(on: Boolean) {
        radarbotAutoStart = on
        sp.edit { putBoolean("radarbot_auto_start", on) }
    }

    /** Advance warning distance for speed cameras in meters (500 / 800 / 1200). */
    var cameraAlertDist by mutableStateOf(sp.getInt("camera_alert_dist", 800).let { if (it in listOf(500, 800, 1200)) it else 800 })
        private set

    fun chooseCameraAlertDist(meters: Int) {
        cameraAlertDist = meters
        sp.edit { putInt("camera_alert_dist", meters) }
    }

    /** Audio feedback style for speed camera alerts (Thai voice + beep, beep only, or silent). */
    var cameraSoundMode by mutableStateOf(CameraSoundMode.fromId(sp.getString("camera_sound_mode", CameraSoundMode.VOICE_AND_BEEP.id)))
        private set

    fun chooseCameraSoundMode(mode: CameraSoundMode) {
        cameraSoundMode = mode
        sp.edit { putString("camera_sound_mode", mode.id) }
    }

    var language: String
        get() = sp.getString("lang", "th")!!
        set(v) = sp.edit(commit = true) { putString("lang", v) } // the activity restarts right after

    /** Component chosen for a dock button, or null for the built-in guess. */
    fun slot(id: String): String? = sp.getString("slot_$id", null)
    fun setSlot(id: String, component: String?) = sp.edit { putString("slot_$id", component) }

    /** Automatically check & download newer CityLauncher APKs from GitHub Releases in the background. */
    var autoUpdate by mutableStateOf(sp.getBoolean("auto_update", true))
        private set

    fun chooseAutoUpdate(on: Boolean) {
        autoUpdate = on
        sp.edit { putBoolean("auto_update", on) }
    }

    var lastUpdateCheckMs: Long
        get() = sp.getLong("last_update_check_ms", 0L)
        set(v) = sp.edit { putLong("last_update_check_ms", v) }

    var askedLocation: Boolean
        get() = sp.getBoolean("asked_location", false)
        set(v) = sp.edit { putBoolean("asked_location", v) }
}
