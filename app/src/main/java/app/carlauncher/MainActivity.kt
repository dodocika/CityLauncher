package app.carlauncher

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface Page {
    data object Home : Page
    data object Drawer : Page
    data object Settings : Page
    data object Garage : Page
    data object Dark : Page
    data class Pick(val slot: Slot) : Page
    data object Trips : Page
    data class OneTrip(val trip: Trip) : Page
}

/** What must outlive the screen, which Android rebuilds when the language changes. */
internal class Model(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val drive = Drive(app)
    val media = Media(app)
    val status = Status(app)
    val air = Air()
    val trips = TripLog.get(app)
    val updater = AppUpdater(app)
    val speedCameras = SpeedCameraController(app)
    var page by mutableStateOf<Page>(Page.Home)
    var apps by mutableStateOf<List<AppEntry>?>(null) // null until the first load is done

    override fun onCleared() {
        speedCameras.close()
        super.onCleared()
    }
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<Model>()
    private val prefs get() = model.prefs
    private val drive get() = model.drive
    private val media get() = model.media
    private var page
        get() = model.page
        set(value) { model.page = value }
    private var isHome by mutableStateOf(false)
    private var opensItself by mutableStateOf(false)
    private var pendingInstallAfterPerm = false
    private val homeAlias by lazy { ComponentName(this, "app.carlauncher.HomeAlias") }

    private companion object { var latest: WeakReference<MainActivity>? = null }

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { drive.start(); recordTrips() }
    private val pickCameraFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importCameraFileUri(uri)
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base.inAppLanguage())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Home and CarStart start us in tasks of a different kind; two of us would do everything twice
        latest?.get()?.let { if (it.taskId != taskId) it.finishAndRemoveTask() }
        latest = WeakReference(this)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        setContent { Root() }
        if (!prefs.askedLocation) {
            prefs.askedLocation = true
            showLocationDialog()
        }
    }

    override fun onStart() {
        super.onStart()
        runCatching { drive.start() }
        runCatching { media.start() }
        runCatching { model.status.start() }
    }

    override fun onResume() {
        super.onResume()
        runCatching { recordTrips() }
        runCatching { CarStart.front(this, true) }
        isHome = runCatching { isOurHome() }.getOrDefault(false)
        opensItself = runCatching { Settings.canDrawOverlays(this) }.getOrDefault(false)
        if (pendingInstallAfterPerm && model.updater.canRequestInstall() && model.updater.state is UpdateState.ReadyToInstall) {
            pendingInstallAfterPerm = false
            model.updater.install(this)
        }
    }

    override fun onPause() {
        super.onPause()
        runCatching { CarStart.front(this, false) }
    }

    // not onUserInteraction: Android also calls that when another screen covers ours
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        CarStart.touched()
        return super.dispatchTouchEvent(event)
    }

    override fun onStop() {
        super.onStop()
        runCatching { drive.stop() }
        runCatching { media.stop() }
        runCatching { model.status.stop() }
    }

    private fun recordTrips() {
        if (drive.hasPermission) ContextCompat.startForegroundService(this, Intent(this, TripService::class.java))
    }

    /** Pressing Home while already here closes whatever is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        page = Page.Home
    }

    @Composable
    private fun Root() {
        val loaded = model.apps
        val apps = loaded.orEmpty()
        var pending by remember { mutableStateOf<Slot?>(null) } // tapped before the apps were known
        var slotVersion by remember { mutableIntStateOf(0) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(Unit) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                pending = null
                // right after boot Android can fail to hand out an icon, so look again before giving up
                for (attempt in 1..3) {
                    val fresh = loadApps(this@MainActivity, model.apps.orEmpty())
                    model.apps = fresh
                    if (fresh.all { it.icon != null }) break
                    delay(5_000)
                }
            }
        }
        var refreshTick by remember { mutableIntStateOf(0) }
        LaunchedEffect(drive.location != null, prefs.language) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    drive.refreshWeather()
                    drive.refreshPlace(prefs.language)
                    delay(30_000)
                }
            }
        }
        LaunchedEffect(drive.location, prefs.cameraAlerts, prefs.cameraAlertDist, prefs.cameraSoundMode) {
            if (drive.location != null) drive.refreshPlace(prefs.language)
            val liveKmh = drive.location?.let { speedKmh(it.speed, it.hasSpeed(), ageMs(it)) }
            model.speedCameras.onLocation(
                location = drive.location,
                speedKmh = liveKmh,
                enabled = prefs.cameraAlerts,
                alertDistMeters = prefs.cameraAlertDist,
                soundMode = prefs.cameraSoundMode,
            )
        }
        LaunchedEffect(refreshTick) {
            if (refreshTick > 0) {
                drive.refreshWeather(force = true)
                drive.refreshPlace(prefs.language, force = true)
                message(R.string.weather_updated)
            }
        }
        LaunchedEffect(Unit) { withContext(Dispatchers.IO) { model.trips.load() } }
        // measured, not assumed: a head unit may refuse to hide its bar, and then the bar keeps its space and its clock
        val barShown = WindowInsets.safeDrawing.getTop(LocalDensity.current) > 0

        val slots = remember(apps, slotVersion) {
            SLOTS.associate { it.id to resolve(it, prefs.slot(it.id), apps) }
        }
        // picking the very app the button would have found anyway does not count as a change
        val repicked = remember(slots) {
            SLOTS.filter { s -> slots[s.id].let { it != null && it.component == prefs.slot(s.id) && it != resolve(s, null, apps) } }.map { it.id }.toSet()
        }
        val openSlot = { s: Slot ->
            val app = slots[s.id]
            when {
                loaded == null -> pending = s
                app != null -> open(app)
                s === PHONE -> openDialer()
                else -> page = Page.Pick(s)
            }
        }
        LaunchedEffect(loaded) { if (loaded != null) pending?.let { pending = null; openSlot(it) } }
        BackHandler {
            when (page) {
                is Page.OneTrip -> page = Page.Trips
                Page.Garage -> page = Page.Settings
                Page.Home -> if (!isHome) moveTaskToBack(true)
                else -> page = Page.Home
            }
        }

        var themeTick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(60_000)
                    themeTick++
                }
            }
        }
        val scope = rememberCoroutineScope()
        LaunchedEffect(prefs.autoUpdate, model.status.net) {
            if (prefs.autoUpdate && model.status.net != Net.NONE) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    delay(4_000)
                    model.updater.check(prefs, force = false, autoDownload = true)
                }
            }
        }
        val readyUpdate = (model.updater.state as? UpdateState.ReadyToInstall)
            ?.takeIf { !model.updater.bannerDismissed }
            ?.release
        val accent = prefs.accent
        val isLight = remember(prefs.themeMode, drive.location?.latitude, drive.location?.longitude, themeTick) {
            when (prefs.themeMode) {
                ThemeMode.LIGHT -> true
                ThemeMode.DARK -> false
                ThemeMode.AUTO -> isDaylightNow(drive.location?.latitude, drive.location?.longitude)
            }
        }
        LaunchedEffect(page == Page.Dark, prefs.hideBar, isLight) { showSystem(dark = page == Page.Dark, hideBar = prefs.hideBar, lightBars = isLight) }
        val palette = if (isLight) LightPalette else DarkPalette
        CompositionLocalProvider(LocalPalette provides palette) {
            BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
                // Lay out in design pixels (2000 wide), whatever density the head unit reports.
                val scale = minOf(constraints.maxWidth / 2000f, constraints.maxHeight / 1180f)
                CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding().studio(accent.color, onRight = prefs.mapLayout == MapLayout.RIGHT_RUDDER)) {
                        Home(
                            accent, prefs.carModel, prefs.carPaint, prefs.carView, prefs.carScene, prefs.mapLayout, prefs.nightSky, prefs.themeMode, isLight, prefs.mapViewMode, prefs.routeStyle, prefs.mapCarIcon, prefs.mapCarBase, prefs.mapTraffic, prefs.cameraAlerts, model.speedCameras, drive, media, model.status, model.air, model.trips.current, barShown, slots, repicked, readyUpdate,
                            HomeActions(
                                allowLocation = ::requestLocation, allowMusic = ::requestMusic, openMaps = { openMaps() },
                                openPlayer = { openPlayer(apps) { openSlot(YT_MUSIC) } },
                                openSlot = openSlot, changeSlot = { page = Page.Pick(it) },
                                screenOff = { page = Page.Dark }, allApps = { page = Page.Drawer }, settings = { page = Page.Settings },
                                trips = { page = Page.Trips }, newTrip = { model.trips.finish(); message(R.string.trip_new) },
                                toggleCarView = {
                                    val next = if (prefs.carView == CarView.REAR_ROAD) CarView.FRONT_ROLLING else CarView.REAR_ROAD
                                    prefs.chooseCarView(next)
                                    message(if (next == CarView.REAR_ROAD) R.string.car_view_rear else R.string.car_view_front)
                                },
                                cycleThemeMode = {
                                    val next = prefs.themeMode.next()
                                    prefs.chooseThemeMode(next)
                                    message(
                                        when (next) {
                                            ThemeMode.AUTO -> R.string.theme_mode_auto_toast
                                            ThemeMode.LIGHT -> R.string.theme_mode_light_toast
                                            ThemeMode.DARK -> R.string.theme_mode_dark_toast
                                        },
                                    )
                                },
                                refreshWeather = { refreshTick++ },
                                installUpdate = ::installPendingUpdate,
                                dismissUpdate = { model.updater.dismissBanner() },
                            ),
                        )
                    }
                    if (page != Page.Home) Box(Modifier.fillMaxSize().background(Night).safeDrawingPadding()) {
                        when (val p = page) {
                            Page.Drawer -> Drawer(apps, { open(it) }, { page = Page.Settings }, ::goHome)
                            is Page.Pick -> Picker(p.slot.name ?: getString(p.slot.nameRes), apps, { prefs.setSlot(p.slot.id, it?.component); slotVersion++; goHome() }, ::goHome)
                            Page.Settings -> SettingsSheet(
                                accent, prefs.carModel, prefs.carPaint, prefs.themeMode, prefs.mapLayout, prefs.carScene, prefs.nightSky, prefs.carView, prefs.mapViewMode, prefs.routeStyle, prefs.mapCarIcon, prefs.mapCarBase, prefs.mapTraffic, prefs.cameraAlerts, prefs.cameraAlertDist, prefs.cameraSoundMode, model.speedCameras.loadedCount, model.speedCameras.customCount, model.speedCameras.osmCount, model.speedCameras.loading, prefs.language, prefs.hideBar, prefs.keepRoute, prefs.autoUpdate, model.updater.state, drive.ready, media.hasAccess, isHome, opensItself,
                                SettingsActions(
                                    openGarage = { page = Page.Garage },
                                    setAccent = prefs::chooseAccent, setThemeMode = prefs::chooseThemeMode, setMapLayout = prefs::chooseMapLayout, setCarScene = prefs::chooseCarScene, setNightSky = prefs::chooseNightSky, setCarView = prefs::chooseCarView, setMapViewMode = prefs::chooseMapViewMode, setRouteStyle = prefs::chooseRouteStyle, setMapCarIcon = prefs::chooseMapCarIcon, setMapCarBase = prefs::chooseMapCarBase, setMapTraffic = prefs::chooseMapTraffic,
                                    setCameraAlerts = prefs::chooseCameraAlerts,
                                    setCameraAlertDist = prefs::chooseCameraAlertDist,
                                    setCameraSoundMode = prefs::chooseCameraSoundMode,
                                    testCameraAlert = {
                                        model.speedCameras.triggerTestAlert(prefs.cameraSoundMode)
                                        page = Page.Home
                                    },
                                    importCameraFile = {
                                        runCatching { pickCameraFile.launch(arrayOf("*/*")) }
                                            .onFailure { message(R.string.not_found) }
                                    },
                                    clearCustomCameras = {
                                        model.speedCameras.clearCustomCameras()
                                        message(R.string.camera_cleared_toast)
                                    },
                                    setLanguage = { prefs.language = it; recreate() }, setHideBar = prefs::chooseHideBar, setKeepRoute = prefs::chooseKeepRoute,
                                    setAutoUpdate = { on ->
                                        prefs.chooseAutoUpdate(on)
                                        if (on && model.status.net != Net.NONE) {
                                            scope.launch { model.updater.check(prefs, force = false, autoDownload = true) }
                                        }
                                    },
                                    checkUpdate = {
                                        scope.launch { model.updater.check(prefs, force = true, autoDownload = prefs.autoUpdate) }
                                    },
                                    downloadUpdate = { rel ->
                                        scope.launch { model.updater.download(rel) }
                                    },
                                    installUpdate = ::installPendingUpdate,
                                    allowLocation = ::requestLocation, allowMusic = ::requestMusic, setHome = ::useAsHome,
                                    openItself = { tryStart(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION), Intent(Settings.ACTION_SETTINGS)) },
                                    unitSettings = { slots[UNIT_SETTINGS.id]?.let { open(it) } ?: openAndroidSettings() }, close = ::goHome,
                                ),
                            )
                            Page.Garage -> MyCarSheet(
                                model = prefs.carModel,
                                paint = prefs.carPaint,
                                accent = accent,
                                onSelectModel = prefs::chooseCarModel,
                                onSelectPaint = prefs::chooseCarPaint,
                                onClose = { page = Page.Settings },
                            )
                            Page.Trips -> TripList(model.trips, { page = Page.OneTrip(it) }, ::goHome)
                            is Page.OneTrip -> TripDetail(model.trips, p.trip, ::message) { page = Page.Trips }
                            else -> {}
                        }
                    }
                    if (page == Page.Dark) Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { goHome() } })
                }
            }
        }
    }

    private fun goHome() { page = Page.Home }

    private fun installPendingUpdate() {
        if (!model.updater.canRequestInstall()) {
            pendingInstallAfterPerm = true
            message(R.string.update_allow_unknown)
            model.updater.install(this)
        } else {
            pendingInstallAfterPerm = false
            if (!model.updater.install(this)) {
                message(R.string.update_install_failed)
            }
        }
    }

    private fun message(text: Int, value: String? = null) = Toast.makeText(this, getString(text, value), Toast.LENGTH_LONG).show()

    /** Dark: an app cannot switch the panel off, so black at the lowest brightness. A hidden bar comes back with a swipe from the edge. */
    private fun showSystem(dark: Boolean, hideBar: Boolean, lightBars: Boolean = false) {
        window.attributes = window.attributes.apply { screenBrightness = if (dark) 0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = lightBars && !dark
        bars.isAppearanceLightNavigationBars = lightBars && !dark
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val all = WindowInsetsCompat.Type.systemBars()
        if (dark || hideBar) bars.hide(all) else bars.show(all)
    }

    /** The player's own screen, then its icon. With a player we cannot open, say so rather than open another app. */
    private fun openPlayer(apps: List<AppEntry>, nothingPlaying: () -> Unit) {
        val pkg = media.playerPackage
        if (pkg == null) nothingPlaying()
        else if (!media.openPlayer()) apps.firstOrNull { it.pkg == pkg }?.let { open(it) } ?: tryStart()
    }

    private fun requestLocation() {
        if (drive.hasPermission) return tryStart(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        // After two refusals Android stops showing the dialog, so go to the app's own page instead.
        if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) showLocationDialog()
        else tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun showLocationDialog() =
        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))

    private fun requestMusic() = tryStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    private fun useAsHome(on: Boolean) {
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        packageManager.setComponentEnabledSetting(homeAlias, state, PackageManager.DONT_KILL_APP)
        if (!on) isHome = false // turning on is only true once the user has picked us, see onResume
        if (on) tryStart(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS))
    }

    /** Reads a user-selected `.csv`, `.gpx`, or iGO `SpeedCam.txt` file safely and imports its speed cameras offline. */
    private fun importCameraFileUri(uri: Uri) {
        Toast.makeText(this, R.string.camera_importing_toast, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val rawText = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        val maxBytes = 10 * 1024 * 1024 // 10 MB safety cap for low-RAM head units
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16_384)
                        var total = 0
                        while (total < maxBytes) {
                            val n = stream.read(chunk, 0, minOf(chunk.size, maxBytes - total))
                            if (n <= 0) break
                            buf.write(chunk, 0, n)
                            total += n
                        }
                        buf.toString("UTF-8")
                    }
                }.getOrNull()
            }
            if (rawText.isNullOrBlank()) {
                message(R.string.camera_import_empty_toast)
                return@launch
            }
            val added = model.speedCameras.importCamerasFromText(rawText)
            if (added > 0) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.camera_imported_toast, added, model.speedCameras.customCount),
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                message(R.string.camera_import_empty_toast)
            }
        }
    }
}
