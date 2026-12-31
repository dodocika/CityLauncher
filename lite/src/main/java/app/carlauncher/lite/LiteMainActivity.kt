package app.carlauncher.lite

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface LitePage {
    data object Home : LitePage
    data object Drawer : LitePage
    data object Settings : LitePage
    data object Dark : LitePage
    data class Pick(val slot: LiteSlot) : LitePage
}

/**
 * Pure Android View launcher built specifically for 2GB RAM Android car head units.
 * - Zero MapLibre GL / OpenGL TextureView
 * - Zero Jetpack Compose runtime
 * - Zero 60fps animation loop (100% event-driven redraws)
 * - Releases map tiles & app icon bitmaps automatically in onStop() / onTrimMemory()
 */
class LiteMainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var prefs: LitePrefs
    private lateinit var drive: LiteDrive
    private lateinit var media: LiteMedia
    private lateinit var status: LiteStatus
    private lateinit var speedCameras: LiteSpeedCameraController
    private val homeAlias by lazy { ComponentName(this, "app.carlauncher.lite.HomeAlias") }

    private var apps: List<LiteAppEntry>? = null
    private var pendingSlot: LiteSlot? = null
    private var page: LitePage = LitePage.Home
    private var isHome: Boolean = false
    private var opensItself: Boolean = false
    private var isLight: Boolean = false
    private var palette: LitePalette = LiteDarkPalette
    private var u: UiScale = UiScale(1f)
    private var weatherJob: Job? = null
    private var staleSpeedJob: Job? = null

    // Root containers
    private lateinit var rootFrame: FrameLayout
    private lateinit var dashboardRoot: LinearLayout
    private lateinit var overlayHost: FrameLayout
    private lateinit var darkOverlay: View

    // Speed card views
    private lateinit var speedCard: LinearLayout
    private lateinit var speedAccentBar: View
    private lateinit var speedHeaderText: TextView
    private lateinit var speedCompassText: TextView
    private lateinit var speedDigits: TextView
    private lateinit var speedUnitText: TextView
    private lateinit var speedGpsBtn: TextView

    // Music card views
    private lateinit var musicCard: LinearLayout
    private lateinit var musicArt: ImageView
    private lateinit var musicTitle: TextView
    private lateinit var musicArtist: TextView
    private lateinit var btnPrev: ImageView
    private lateinit var btnPlayPause: ImageView
    private lateinit var btnNext: ImageView

    // Top info strip views
    private lateinit var weatherCard: LinearLayout
    private lateinit var weatherIcon: ImageView
    private lateinit var weatherTemp: TextView
    private lateinit var weatherDesc: TextView
    private lateinit var weatherHumidity: TextView

    private lateinit var tripCard: LinearLayout
    private lateinit var tripTitle: TextView
    private lateinit var tripKm: TextView
    private lateinit var tripUnit: TextView
    private lateinit var tripSub: TextView

    private lateinit var btIcon: ImageView
    private lateinit var netIcon: ImageView
    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var placeRow: LinearLayout
    private lateinit var placeIcon: ImageView
    private lateinit var placeText: TextView

    // Map card views
    private lateinit var mapCard: FrameLayout
    private lateinit var mapView: LiteMapView
    private lateinit var navBanner: LinearLayout
    private lateinit var navMainRow: LinearLayout
    private lateinit var navIconView: ImageView
    private lateinit var navPrimaryText: TextView
    private lateinit var navSecondaryText: TextView
    private lateinit var navEtaChip: TextView

    private lateinit var camBanner: LinearLayout
    private lateinit var camSignBox: FrameLayout
    private lateinit var camSignText: TextView
    private lateinit var camSignIcon: ImageView
    private lateinit var camTitleText: TextView
    private lateinit var camSubText: TextView
    private lateinit var camDistText: TextView

    private lateinit var roadBadgePill: TextView
    private lateinit var offlineBadgePill: TextView
    private lateinit var navOpenPill: LinearLayout
    private lateinit var navOpenIcon: ImageView
    private lateinit var navOpenLabel: TextView
    private lateinit var btnThemeMode: FrameLayout
    private lateinit var btnThemeText: TextView
    private lateinit var btnThemeIcon: ImageView
    private lateinit var btnZoomIn: ImageView
    private lateinit var btnZoomOut: ImageView

    // Bottom dock bar
    private lateinit var dockBar: LinearLayout
    private val dockCells = ArrayList<DockCell>()

    private data class DockCell(
        val root: LinearLayout,
        val icon: ImageView,
        val label: TextView,
        val slot: LiteSlot?, // null for AllApps & ScreenOff
        val defaultPath: String,
        val isAllApps: Boolean = false,
        val isScreenOff: Boolean = false,
    )

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateClockAndTheme()
        }
    }

    private val navListener: () -> Unit = { renderNavBanner() }

    private companion object {
        const val REQ_LOCATION = 401
        var latest: WeakReference<LiteMainActivity>? = null
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base.inLiteLanguage())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        latest?.get()?.let { if (it.taskId != taskId) it.finishAndRemoveTask() }
        latest = WeakReference(this)

        prefs = LitePrefs(this)
        drive = LiteDrive(this, prefs) { onDriveUpdated() }
        media = LiteMedia(this) { renderMusic() }
        status = LiteStatus(this) { renderStatusAndOffline() }
        speedCameras = LiteSpeedCameraController(applicationContext) { onCameraUpdated() }

        computeScale()
        resolveTheme(forceApply = false)
        buildLayout()
        setContentView(rootFrame)
        applyThemeColors()
        renderAll()

        if (!prefs.askedLocation) {
            prefs.askedLocation = true
            requestLocationPermission()
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.setActive(true)
        runCatching { drive.start() }
        runCatching { media.start() }
        runCatching { status.start() }
        LiteNavState.addListener(navListener)
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            registerReceiver(timeReceiver, filter)
        }
        loadAppsAsync()
        startWeatherAndStaleJobs()
        updateClockAndTheme()
        renderAll()
    }

    override fun onResume() {
        super.onResume()
        runCatching { LiteCarStart.front(this, true) }
        isHome = runCatching { isLiteHome() }.getOrDefault(false)
        opensItself = runCatching { Settings.canDrawOverlays(this) }.getOrDefault(false)
        applySystemBars()
        if (page == LitePage.Settings) showPage(LitePage.Settings)
    }

    override fun onPause() {
        super.onPause()
        runCatching { LiteCarStart.front(this, false) }
    }

    override fun onStop() {
        super.onStop()
        mapView.setActive(false)
        weatherJob?.cancel()
        staleSpeedJob?.cancel()
        LiteNavState.removeListener(navListener)
        runCatching { unregisterReceiver(timeReceiver) }
        runCatching { drive.stop() }
        runCatching { media.stop() }
        runCatching { status.stop() }
        // Immediately release RAM caches when switching to Google Maps / YouTube on 2GB head unit
        LiteTileStore.trimMemory()
        LiteIconCache.clear()
    }

    override fun onDestroy() {
        scope.cancel()
        speedCameras.close()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            LiteTileStore.trimMemory()
            LiteIconCache.clear()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        computeScale()
        applySystemBars()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        LiteCarStart.touched()
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showPage(LitePage.Home)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page != LitePage.Home) {
            showPage(LitePage.Home)
        } else if (!isHome) {
            moveTaskToBack(true)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION) {
            runCatching { drive.start() }
            renderAll()
        }
    }

    private fun computeScale() {
        val dm = resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val h = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        u = UiScale(minOf(w / 1280f, h / 720f).coerceIn(0.65f, 2.2f))
    }

    private fun resolveTheme(forceApply: Boolean = true) {
        val nextLight = when (prefs.themeMode) {
            LiteThemeMode.LIGHT -> true
            LiteThemeMode.DARK -> false
            LiteThemeMode.AUTO -> isDaylightNow(drive.location?.latitude, drive.location?.longitude)
        }
        val changed = nextLight != isLight
        isLight = nextLight
        palette = if (isLight) LiteLightPalette else LiteDarkPalette
        if (forceApply && changed && ::rootFrame.isInitialized) {
            applyThemeColors()
            renderAll()
            if (page != LitePage.Home) showPage(page)
        }
    }

    private fun applySystemBars() {
        val dark = page == LitePage.Dark
        window.attributes = window.attributes.apply {
            screenBrightness = if (dark) 0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = isLight && !dark
        bars.isAppearanceLightNavigationBars = isLight && !dark
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val all = WindowInsetsCompat.Type.systemBars()
        if (dark || prefs.hideBar) bars.hide(all) else bars.show(all)
    }

    private fun startWeatherAndStaleJobs() {
        weatherJob?.cancel()
        weatherJob = scope.launch {
            while (isActive) {
                drive.refreshWeather()
                drive.refreshPlace(prefs.language)
                delay(60_000L)
            }
        }
        // Only check once every 2 seconds whether GPS speed aged out (zero 60fps loop!)
        staleSpeedJob?.cancel()
        staleSpeedJob = scope.launch {
            while (isActive) {
                delay(2_000L)
                renderSpeed()
            }
        }
    }

    private fun loadAppsAsync() {
        scope.launch {
            apps = loadLiteApps(this@LiteMainActivity)
            renderDock()
            pendingSlot?.let { s ->
                pendingSlot = null
                openSlot(s)
            }
        }
    }

    // region Layout construction

    private fun buildLayout() {
        rootFrame = FrameLayout(this)

        dashboardRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(u.px(20), u.px(14), u.px(20), u.px(12))
        }

        // Main 2-column content area
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        // Left column (~31%): Speedometer + Music Player
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        leftCol.addView(
            buildSpeedCard(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = u.px(12)
            },
        )
        leftCol.addView(
            buildMusicCard(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // Right column (~69%): Top Info Strip + 2D Lite Map Card
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        rightCol.addView(
            buildTopInfoStrip(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, u.px(116)).apply {
                bottomMargin = u.px(12)
            },
        )
        rightCol.addView(
            buildMapCard(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        mainRow.addView(
            leftCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.315f).apply {
                marginEnd = u.px(14)
            },
        )
        mainRow.addView(
            rightCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.685f),
        )

        dashboardRoot.addView(
            mainRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = u.px(12)
            },
        )

        dockBar = buildDockBar()
        dashboardRoot.addView(
            dockBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, u.px(82)),
        )

        rootFrame.addView(dashboardRoot, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        overlayHost = FrameLayout(this).apply { visibility = View.GONE }
        rootFrame.addView(overlayHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        darkOverlay = View(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            setOnClickListener { showPage(LitePage.Home) }
        }
        rootFrame.addView(darkOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun buildSpeedCard(): View {
        speedCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(u.px(22), u.px(18), u.px(22), u.px(20))
        }

        // Top row: LITE badge + Compass heading
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        speedHeaderText = makeText(this, getString(R.string.lite_badge), u.spPx(14f), palette.dim, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        speedCompassText = makeText(this, "", u.spPx(16f), palette.ink, bold = true)
        topRow.addView(speedHeaderText)
        topRow.addView(speedCompassText)
        speedCard.addView(topRow)

        // Subtle static accent bar (zero animation!)
        speedAccentBar = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(u.px(52), u.px(4)).apply {
                topMargin = u.px(8)
            }
        }
        speedCard.addView(speedAccentBar)

        // Center speed readout
        val centerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        speedDigits = makeText(this, "0", u.spPx(124f), palette.ink, condensed = true).apply {
            gravity = Gravity.CENTER
        }
        speedUnitText = makeText(this, getString(R.string.kmh), u.spPx(22f), palette.dim, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, u.px(4), 0, 0)
        }
        speedGpsBtn = makePillButton(
            this,
            getString(R.string.gps_off),
            u,
            palette.tile,
            palette.ink,
            palette.ripple,
        ) { requestOrOpenLocation() }.apply {
            visibility = View.GONE
        }
        centerBox.addView(speedDigits)
        centerBox.addView(speedUnitText)
        centerBox.addView(speedGpsBtn)
        speedCard.addView(centerBox)
        return speedCard
    }

    private fun buildMusicCard(): View {
        musicCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(u.px(18), u.px(16), u.px(18), u.px(16))
        }

        val infoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                if (media.hasAccess) openActivePlayer() else requestNotificationAccess()
            }
        }

        val artSize = u.px(74)
        musicArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipRounded(u.px(14).toFloat())
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(u.px(14), 0, 0, 0)
        }
        musicTitle = makeText(this, getString(R.string.music_none), u.spPx(22f), palette.ink, bold = true)
        musicArtist = makeText(this, getString(R.string.music_none_sub), u.spPx(16f), palette.dim).apply {
            setPadding(0, u.px(4), 0, 0)
        }
        textCol.addView(musicTitle)
        textCol.addView(musicArtist)

        infoRow.addView(musicArt, LinearLayout.LayoutParams(artSize, artSize))
        infoRow.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        musicCard.addView(
            infoRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = u.px(14)
            },
        )

        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnH = u.px(62)
        val iconPad = u.px(16)

        btnPrev = ImageView(this).apply {
            setPadding(iconPad, iconPad, iconPad, iconPad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.previous)
            setOnClickListener { media.previous() }
        }
        btnPlayPause = ImageView(this).apply {
            setPadding(iconPad, iconPad, iconPad, iconPad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.play)
            setOnClickListener { media.toggle() }
        }
        btnNext = ImageView(this).apply {
            setPadding(iconPad, iconPad, iconPad, iconPad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.next)
            setOnClickListener { media.next() }
        }

        ctrlRow.addView(btnPrev, LinearLayout.LayoutParams(0, btnH, 1f).apply { marginEnd = u.px(8) })
        ctrlRow.addView(btnPlayPause, LinearLayout.LayoutParams(0, btnH, 1.35f).apply { marginEnd = u.px(8) })
        ctrlRow.addView(btnNext, LinearLayout.LayoutParams(0, btnH, 1f))
        musicCard.addView(ctrlRow)
        return musicCard
    }

    private fun buildTopInfoStrip(): View {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // 1. Weather Card (tap to force refresh)
        weatherCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u.px(18), u.px(12), u.px(18), u.px(12))
            setOnClickListener {
                scope.launch {
                    drive.refreshWeather(force = true)
                    drive.refreshPlace(prefs.language, force = true)
                    showToast(R.string.weather_updated)
                }
            }
        }
        weatherIcon = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        weatherTemp = makeText(this, "–", u.spPx(44f), palette.ink, condensed = true).apply {
            setPadding(u.px(12), 0, u.px(12), 0)
        }
        val wxCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        weatherDesc = makeText(this, getString(R.string.weather), u.spPx(18f), palette.ink, bold = true)
        weatherHumidity = makeText(this, "", u.spPx(15f), palette.dim).apply {
            setPadding(0, u.px(2), 0, 0)
        }
        wxCol.addView(weatherDesc)
        wxCol.addView(weatherHumidity)
        weatherCard.addView(weatherIcon, LinearLayout.LayoutParams(u.px(44), u.px(44)))
        weatherCard.addView(weatherTemp)
        weatherCard.addView(wxCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // 2. Current Trip Card (long-press to reset)
        tripCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u.px(18), u.px(12), u.px(18), u.px(12))
            setOnClickListener { showToast(R.string.trip_reset_hint) }
            setOnLongClickListener {
                drive.resetTrip()
                showToast(R.string.trip_new)
                true
            }
        }
        tripTitle = makeText(this, getString(R.string.trip), u.spPx(15f), palette.dim)
        val tripValRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        tripKm = makeText(this, "0.0", u.spPx(40f), palette.ink, condensed = true)
        tripUnit = makeText(this, getString(R.string.km), u.spPx(17f), palette.dim, bold = true).apply {
            setPadding(u.px(6), 0, 0, u.px(4))
        }
        tripValRow.addView(tripKm)
        tripValRow.addView(tripUnit)
        tripSub = makeText(this, "", u.spPx(15f), palette.dim)
        tripCard.addView(tripTitle)
        tripCard.addView(tripValRow)
        tripCard.addView(tripSub)

        // 3. Clock + Status + Date + Place (right aligned)
        val clockCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(u.px(12), 0, u.px(4), 0)
        }
        val clockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        btIcon = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        netIcon = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        clockText = makeText(this, "00:00", u.spPx(46f), palette.ink, bold = true).apply {
            setPadding(u.px(10), 0, 0, 0)
        }
        clockRow.addView(btIcon, LinearLayout.LayoutParams(u.px(24), u.px(24)).apply { marginEnd = u.px(8) })
        clockRow.addView(netIcon, LinearLayout.LayoutParams(u.px(26), u.px(26)))
        clockRow.addView(clockText)

        dateText = makeText(this, "", u.spPx(16f), palette.dim)
        placeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(0, u.px(2), 0, 0)
            visibility = View.GONE
        }
        placeIcon = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        placeText = makeText(this, "", u.spPx(16f), palette.dim).apply { setPadding(u.px(5), 0, 0, 0) }
        placeRow.addView(placeIcon, LinearLayout.LayoutParams(u.px(16), u.px(16)))
        placeRow.addView(placeText)

        clockCol.addView(clockRow)
        clockCol.addView(dateText)
        clockCol.addView(placeRow)

        strip.addView(
            weatherCard,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f).apply { marginEnd = u.px(12) },
        )
        strip.addView(
            tripCard,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.90f).apply { marginEnd = u.px(12) },
        )
        strip.addView(
            clockCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f),
        )
        return strip
    }

    private fun buildMapCard(): View {
        mapCard = FrameLayout(this).apply {
            clipRounded(u.px(22).toFloat())
        }

        // Pure 2D lightweight Canvas map
        mapView = LiteMapView(this).apply {
            setOnClickListener { openLiteMaps() }
        }
        mapCard.addView(mapView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Top overlay stack: Turn-by-Turn banner + Speed Camera alert banner
        val topStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(u.px(14), u.px(14), u.px(14), 0)
        }

        // Turn-by-Turn Google Maps / Waze Banner
        navBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setOnClickListener {
                val sent = LiteNavState.current?.openIntent?.let { runCatching { it.send(); true }.getOrDefault(false) } ?: false
                if (!sent) openLiteMaps()
            }
        }
        navMainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u.px(18), u.px(14), u.px(18), u.px(14))
            background = roundedDrawable(0xF5005B52.toInt(), u.px(18).toFloat())
        }
        navIconView = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val navTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(u.px(14), 0, 0, 0)
        }
        navPrimaryText = makeText(this, "", u.spPx(26f), Color.WHITE, bold = true, maxLines = 2)
        navSecondaryText = makeText(this, "", u.spPx(19f), 0xFFE0F2F1.toInt(), maxLines = 1).apply {
            setPadding(0, u.px(2), 0, 0)
        }
        navTexts.addView(navPrimaryText)
        navTexts.addView(navSecondaryText)
        navMainRow.addView(navIconView, LinearLayout.LayoutParams(u.px(48), u.px(48)))
        navMainRow.addView(navTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        navEtaChip = makeText(this, "", u.spPx(17f), Color.WHITE, bold = true).apply {
            setPadding(u.px(16), u.px(7), u.px(16), u.px(7))
            background = roundedDrawable(0xF500423B.toInt(), u.px(14).toFloat())
            visibility = View.GONE
        }
        navBanner.addView(navMainRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        navBanner.addView(
            navEtaChip,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = u.px(4)
            },
        )
        topStack.addView(
            navBanner,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = u.px(8)
            },
        )

        // Speed Camera Alert Banner
        camBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u.px(16), u.px(12), u.px(16), u.px(12))
            visibility = View.GONE
            setOnClickListener { speedCameras.dismissPreview() }
        }
        val signSize = u.px(56)
        camSignBox = FrameLayout(this)
        camSignText = makeText(this, "90", u.spPx(22f), 0xFF111318.toInt(), bold = true).apply {
            gravity = Gravity.CENTER
        }
        camSignIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(u.px(12), u.px(12), u.px(12), u.px(12))
            setImageDrawable(LiteVectorDrawable(LiteIcons.RADAR_CAMERA, false, Color.WHITE))
        }
        camSignBox.addView(camSignText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        camSignBox.addView(camSignIcon, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val camCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(u.px(14), 0, u.px(10), 0)
        }
        camTitleText = makeText(this, "", u.spPx(22f), Color.WHITE, bold = true)
        camSubText = makeText(this, "", u.spPx(16f), 0xFFD0D6E0.toInt()).apply {
            setPadding(0, u.px(2), 0, 0)
        }
        camCol.addView(camTitleText)
        camCol.addView(camSubText)

        camDistText = makeText(this, "", u.spPx(26f), 0xFFFFAB40.toInt(), bold = true)

        camBanner.addView(camSignBox, LinearLayout.LayoutParams(signSize, signSize))
        camBanner.addView(camCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        camBanner.addView(camDistText)
        topStack.addView(camBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        mapCard.addView(topStack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // Bottom-left stack: road badge + offline chip + Navigate pill
        val bottomLeft = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(u.px(14), 0, 0, u.px(14))
        }
        roadBadgePill = makeText(this, "", u.spPx(17f), Color.WHITE, bold = true).apply {
            setPadding(u.px(14), u.px(7), u.px(14), u.px(7))
            background = roundedDrawable(0xF02848F2.toInt(), u.px(12).toFloat(), 2, 0x55FFFFFF)
            visibility = View.GONE
        }
        offlineBadgePill = makeText(this, getString(R.string.map_offline), u.spPx(15f), Color.WHITE, bold = true).apply {
            setPadding(u.px(12), u.px(6), u.px(12), u.px(6))
            background = roundedDrawable(0xCC1E242E.toInt(), u.px(12).toFloat())
            visibility = View.GONE
        }
        navOpenPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u.px(16), u.px(12), u.px(20), u.px(12))
            setOnClickListener { openLiteMaps() }
        }
        navOpenIcon = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        navOpenLabel = makeText(this, getString(R.string.open_maps), u.spPx(19f), palette.mapBtnInk, bold = true).apply {
            setPadding(u.px(8), 0, 0, 0)
        }
        navOpenPill.addView(navOpenIcon, LinearLayout.LayoutParams(u.px(24), u.px(24)))
        navOpenPill.addView(navOpenLabel)

        bottomLeft.addView(
            roadBadgePill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = u.px(8) },
        )
        bottomLeft.addView(
            offlineBadgePill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = u.px(8) },
        )
        bottomLeft.addView(navOpenPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        mapCard.addView(bottomLeft, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))

        // Bottom-right controls: Theme cycle + Zoom In + Zoom Out
        val bottomRight = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, u.px(14), u.px(14))
        }
        val btnSz = u.px(52)
        val btnPad = u.px(13)

        btnThemeMode = FrameLayout(this).apply {
            setOnClickListener {
                val next = prefs.themeMode.next()
                prefs.themeMode = next
                resolveTheme(forceApply = false)
                applyThemeColors()
                renderAll()
                showToast(
                    when (next) {
                        LiteThemeMode.AUTO -> R.string.theme_mode_auto_toast
                        LiteThemeMode.LIGHT -> R.string.theme_mode_light_toast
                        LiteThemeMode.DARK -> R.string.theme_mode_dark_toast
                    },
                )
            }
        }
        btnThemeText = makeText(this, "A", u.spPx(22f), prefs.accent.color, bold = true).apply { gravity = Gravity.CENTER }
        btnThemeIcon = ImageView(this).apply {
            setPadding(btnPad, btnPad, btnPad, btnPad)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        btnThemeMode.addView(btnThemeText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        btnThemeMode.addView(btnThemeIcon, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        btnZoomIn = ImageView(this).apply {
            setPadding(btnPad, btnPad, btnPad, btnPad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener {
                prefs.mapZoom = (prefs.mapZoom + 1).coerceAtMost(18)
                renderMap()
            }
        }
        btnZoomOut = ImageView(this).apply {
            setPadding(btnPad, btnPad, btnPad, btnPad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener {
                prefs.mapZoom = (prefs.mapZoom - 1).coerceAtLeast(11)
                renderMap()
            }
        }

        bottomRight.addView(btnThemeMode, LinearLayout.LayoutParams(btnSz, btnSz).apply { bottomMargin = u.px(8) })
        bottomRight.addView(btnZoomIn, LinearLayout.LayoutParams(btnSz, btnSz).apply { bottomMargin = u.px(8) })
        bottomRight.addView(btnZoomOut, LinearLayout.LayoutParams(btnSz, btnSz))
        mapCard.addView(bottomRight, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))

        return mapCard
    }

    private fun buildDockBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dockCells.clear()

        fun addDockButton(
            label: String,
            path: String,
            slot: LiteSlot?,
            isAllApps: Boolean = false,
            isScreenOff: Boolean = false,
            isLast: Boolean = false,
            onClick: () -> Unit,
            onLong: (() -> Unit)? = null,
        ) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(u.px(6), u.px(8), u.px(6), u.px(8))
                setOnClickListener { onClick() }
                if (onLong != null) {
                    setOnLongClickListener { onLong(); true }
                }
            }
            val iconSz = u.px(32)
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                clipRounded(u.px(8).toFloat())
            }
            val tv = makeText(this, label, u.spPx(15f), palette.ink).apply {
                gravity = Gravity.CENTER
                setPadding(0, u.px(5), 0, 0)
            }
            cell.addView(iv, LinearLayout.LayoutParams(iconSz, iconSz))
            cell.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            bar.addView(
                cell,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (!isLast) marginEnd = u.px(8)
                },
            )
            dockCells += DockCell(cell, iv, tv, slot, path, isAllApps, isScreenOff)
        }

        addDockButton(getString(R.string.all_apps), LiteIcons.ALL_APPS, null, isAllApps = true, onClick = { showPage(LitePage.Drawer) }, onLong = { showPage(LitePage.Settings) })
        addDockButton(SLOT_YOUTUBE.name!!, LiteIcons.YOUTUBE, SLOT_YOUTUBE, onClick = { openSlot(SLOT_YOUTUBE) }, onLong = { showPage(LitePage.Pick(SLOT_YOUTUBE)) })
        addDockButton(SLOT_YT_MUSIC.name!!, LiteIcons.YT_MUSIC, SLOT_YT_MUSIC, onClick = { openSlot(SLOT_YT_MUSIC) }, onLong = { showPage(LitePage.Pick(SLOT_YT_MUSIC)) })
        addDockButton(SLOT_PHONE_LINK.name!!, LiteIcons.PHONE_LINK, SLOT_PHONE_LINK, onClick = { openSlot(SLOT_PHONE_LINK) }, onLong = { showPage(LitePage.Pick(SLOT_PHONE_LINK)) })
        addDockButton(getString(R.string.screen_off), LiteIcons.SCREEN_OFF, null, isScreenOff = true, onClick = { showPage(LitePage.Dark) })
        addDockButton(getString(R.string.phone), LiteIcons.PHONE, SLOT_PHONE, onClick = { openSlot(SLOT_PHONE) }, onLong = { showPage(LitePage.Pick(SLOT_PHONE)) })
        addDockButton(getString(R.string.radio), LiteIcons.RADIO, SLOT_RADIO, onClick = { openSlot(SLOT_RADIO) }, onLong = { showPage(LitePage.Pick(SLOT_RADIO)) })
        addDockButton(getString(R.string.avm), LiteIcons.CAMERA_360, SLOT_CAMERA_360, isLast = true, onClick = { openSlot(SLOT_CAMERA_360) }, onLong = { showPage(LitePage.Pick(SLOT_CAMERA_360)) })

        return bar
    }

    // endregion

    // region Theme & Rendering (100% event-driven, zero 60fps loop)

    private fun applyThemeColors() {
        val p = palette
        val accent = prefs.accent
        val cardRadius = u.px(22).toFloat()
        val strokeW = if (p.dark) 0 else 2

        rootFrame.setBackgroundColor(p.bg)
        dashboardRoot.setBackgroundColor(p.bg)

        speedCard.background = roundedDrawable(p.card, cardRadius, strokeW, p.border)
        speedAccentBar.background = roundedDrawable(accent.color, u.px(2).toFloat())
        speedHeaderText.setTextColor(p.dim)
        speedCompassText.setTextColor(accent.color)
        speedDigits.setTextColor(p.ink)
        speedUnitText.setTextColor(p.dim)
        speedGpsBtn.background = rippleRounded(p.tile, p.ripple, u.px(14).toFloat())
        speedGpsBtn.setTextColor(p.ink)

        musicCard.background = roundedDrawable(p.card, cardRadius, strokeW, p.border)
        musicTitle.setTextColor(p.ink)
        musicArtist.setTextColor(p.dim)
        btnPrev.background = rippleRounded(p.tile, p.ripple, u.px(16).toFloat())
        btnPrev.setImageDrawable(LiteVectorDrawable(LiteIcons.PREVIOUS, true, p.ink))
        btnPlayPause.background = rippleRounded(accent.color, p.ripple, u.px(16).toFloat())
        btnNext.background = rippleRounded(p.tile, p.ripple, u.px(16).toFloat())
        btnNext.setImageDrawable(LiteVectorDrawable(LiteIcons.NEXT, true, p.ink))

        weatherCard.background = rippleRounded(p.card, p.ripple, u.px(20).toFloat(), strokeW, p.border)
        weatherTemp.setTextColor(p.ink)
        weatherDesc.setTextColor(p.ink)
        weatherHumidity.setTextColor(p.dim)

        tripCard.background = rippleRounded(p.card, p.ripple, u.px(20).toFloat(), strokeW, p.border)
        tripTitle.setTextColor(p.dim)
        tripKm.setTextColor(p.ink)
        tripUnit.setTextColor(p.dim)
        tripSub.setTextColor(p.dim)

        clockText.setTextColor(p.ink)
        dateText.setTextColor(p.dim)
        placeText.setTextColor(p.dim)
        placeIcon.setImageDrawable(LiteVectorDrawable(LiteIcons.PIN, true, p.ink))

        navOpenPill.background = rippleRounded(p.mapBtnFill, p.ripple, u.px(16).toFloat(), 2, p.mapBtnBorder)
        navOpenIcon.setImageDrawable(LiteVectorDrawable(LiteIcons.ARROW, true, accent.color))
        navOpenLabel.setTextColor(p.mapBtnInk)

        btnThemeMode.background = rippleRounded(p.mapBtnFill, p.ripple, u.px(14).toFloat(), 2, p.mapBtnBorder)
        btnZoomIn.background = rippleRounded(p.mapBtnFill, p.ripple, u.px(14).toFloat(), 2, p.mapBtnBorder)
        btnZoomIn.setImageDrawable(LiteVectorDrawable(LiteIcons.ADD, false, p.mapBtnInk))
        btnZoomOut.background = rippleRounded(p.mapBtnFill, p.ripple, u.px(14).toFloat(), 2, p.mapBtnBorder)
        btnZoomOut.setImageDrawable(LiteVectorDrawable(LiteIcons.MINUS, false, p.mapBtnInk))

        applySystemBars()
    }

    private fun renderAll() {
        renderSpeed()
        renderMusic()
        renderWeather()
        renderTrip()
        renderClockAndPlace()
        renderStatusAndOffline()
        renderMap()
        renderNavBanner()
        renderCameraBanner()
        renderThemeButton()
        renderDock()
    }

    private fun onDriveUpdated() {
        val loc = drive.location
        val kmh = loc?.let { speedKmh(it.speed, it.hasSpeed(), ageMs(it)) }
        speedCameras.onLocation(
            location = loc,
            speedKmh = kmh,
            enabled = prefs.cameraAlerts,
            alertDistMeters = prefs.cameraAlertDist,
            soundMode = prefs.cameraSound,
        )
        if (loc != null) {
            scope.launch {
                drive.refreshWeather()
                drive.refreshPlace(prefs.language)
            }
        }
        renderSpeed()
        renderWeather()
        renderTrip()
        renderClockAndPlace()
        renderMap()
    }

    private fun onCameraUpdated() {
        renderCameraBanner()
        renderMap()
    }

    private fun updateClockAndTheme() {
        resolveTheme(forceApply = true)
        renderClockAndPlace()
    }

    private fun renderSpeed() {
        val loc = drive.location
        val kmh = loc?.let { speedKmh(it.speed, it.hasSpeed(), ageMs(it)) }
        if (!drive.ready) {
            speedDigits.visibility = View.GONE
            speedUnitText.visibility = View.GONE
            speedGpsBtn.visibility = View.VISIBLE
            speedCompassText.text = ""
        } else {
            speedGpsBtn.visibility = View.GONE
            speedDigits.visibility = View.VISIBLE
            speedUnitText.visibility = View.VISIBLE
            if (kmh == null) {
                speedDigits.text = "0"
                speedDigits.alpha = 0.45f
                speedUnitText.text = getString(R.string.gps_wait)
                speedCompassText.text = ""
            } else {
                speedDigits.text = kmh.toString()
                speedDigits.alpha = 1f
                speedUnitText.text = getString(R.string.kmh)
                speedCompassText.text = if (loc.hasBearing() && kmh >= 3) formatCompassDir(loc.bearing) else ""
            }
        }
    }

    private fun renderMusic() {
        val now = media.now
        val accent = prefs.accent
        val title = when {
            !media.hasAccess -> getString(R.string.music_access)
            now == null -> getString(R.string.music_none)
            else -> now.title ?: getString(R.string.music_playing)
        }
        val sub = when {
            !media.hasAccess -> getString(R.string.music_access_sub)
            now == null -> getString(R.string.music_none_sub)
            else -> now.artist
        }
        musicTitle.text = title
        musicArtist.text = sub
        musicArtist.visibility = if (sub.isBlank()) View.GONE else View.VISIBLE

        if (now?.art != null && !now.art.isRecycled) {
            musicArt.setPadding(0, 0, 0, 0)
            musicArt.background = null
            musicArt.setImageBitmap(now.art)
        } else {
            val pad = u.px(16)
            musicArt.setPadding(pad, pad, pad, pad)
            musicArt.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(accent.color, 0xFF24262D.toInt()),
            ).apply { cornerRadius = u.px(14).toFloat() }
            musicArt.setImageDrawable(LiteVectorDrawable(LiteIcons.YT_MUSIC, false, Color.WHITE))
        }

        val playing = now?.playing == true
        btnPlayPause.setImageDrawable(LiteVectorDrawable(if (playing) LiteIcons.PAUSE else LiteIcons.PLAY, true, accent.on))
        btnPlayPause.contentDescription = getString(if (playing) R.string.pause else R.string.play)
    }

    private fun renderWeather() {
        val w = drive.weather
        if (w == null) {
            weatherIcon.setImageDrawable(LiteVectorDrawable(LiteIcons.SUN, false, palette.dim))
            weatherTemp.text = "–"
            weatherDesc.text = getString(R.string.weather)
            weatherHumidity.text = ""
        } else {
            weatherIcon.setImageDrawable(LiteIcons.weatherDrawable(w.iconKey, prefs.accent.color))
            weatherTemp.text = "${w.celsius}°"
            weatherDesc.text = getString(w.textRes)
            weatherHumidity.text = w.humidity?.let { getString(R.string.humidity, it) }.orEmpty()
        }
    }

    private fun renderTrip() {
        val t = drive.trip
        if (t == null) {
            tripTitle.text = getString(R.string.trip)
            tripKm.text = "0.0"
            tripSub.text = getString(R.string.trip_reset_hint)
        } else {
            val over = System.currentTimeMillis() - t.endMs > LITE_TRIP_BREAK_MS
            tripTitle.text = getString(if (over) R.string.trip_last else R.string.trip)
            tripKm.text = formatKm(t.meters)
            val dur = formatTripDuration(this, (t.endMs - t.startMs).coerceAtLeast(60_000L))
            tripSub.text = "$dur · ${getString(R.string.trip_average, t.averageKmh.roundToInt())}"
        }
    }

    private fun renderClockAndPlace() {
        val now = Date()
        val locale = Locale.forLanguageTag(prefs.language)
        clockText.text = SimpleDateFormat("HH:mm", locale).format(now)
        dateText.text = formatLiteDate(now, locale)

        val place = drive.place
        if (place != null) {
            placeRow.visibility = View.VISIBLE
            placeText.text = place.full
        } else {
            placeRow.visibility = View.GONE
        }
    }

    private fun renderStatusAndOffline() {
        btIcon.visibility = if (status.bluetooth) View.VISIBLE else View.GONE
        if (status.bluetooth) btIcon.setImageDrawable(LiteVectorDrawable(LiteIcons.BLUETOOTH, false, palette.dim))

        val netPath = when (status.net) {
            LiteNet.WIFI -> LiteIcons.WIFI
            LiteNet.MOBILE -> LiteIcons.MOBILE
            LiteNet.NONE -> LiteIcons.OFFLINE
        }
        netIcon.setImageDrawable(LiteVectorDrawable(netPath, false, palette.dim))
        offlineBadgePill.visibility = if (status.net == LiteNet.NONE) View.VISIBLE else View.GONE
    }

    private fun renderThemeButton() {
        when (prefs.themeMode) {
            LiteThemeMode.AUTO -> {
                btnThemeText.visibility = View.VISIBLE
                btnThemeText.setTextColor(prefs.accent.color)
                btnThemeIcon.visibility = View.GONE
            }
            LiteThemeMode.LIGHT -> {
                btnThemeText.visibility = View.GONE
                btnThemeIcon.visibility = View.VISIBLE
                btnThemeIcon.setImageDrawable(LiteVectorDrawable(LiteIcons.SUN, false, palette.mapBtnInk))
            }
            LiteThemeMode.DARK -> {
                btnThemeText.visibility = View.GONE
                btnThemeIcon.visibility = View.VISIBLE
                btnThemeIcon.setImageDrawable(LiteVectorDrawable(LiteIcons.SCREEN_OFF, false, palette.mapBtnInk))
            }
        }
    }

    private fun renderMap() {
        val loc = drive.location
        val brg = if (loc != null && loc.hasBearing() && loc.speed >= 1.2f) loc.bearing else null
        mapView.updateState(
            lat = loc?.latitude,
            lon = loc?.longitude,
            bearing = brg,
            zoom = prefs.mapZoom,
            dark = !isLight,
            accent = prefs.accent.color,
            cameras = speedCameras.cameras,
            showCameras = prefs.cameraAlerts,
        )
    }

    private fun renderNavBanner() {
        val nav = LiteNavState.current
        if (nav == null) {
            navBanner.visibility = View.GONE
            roadBadgePill.visibility = View.GONE
            return
        }
        navBanner.visibility = View.VISIBLE
        if (nav.icon != null && !nav.icon.isRecycled) {
            navIconView.setImageBitmap(nav.icon)
            if (nav.tintIcon) navIconView.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            else navIconView.clearColorFilter()
        } else {
            navIconView.clearColorFilter()
            navIconView.setImageDrawable(LiteIcons.turnDrawable(nav.turnDir, Color.WHITE))
        }
        navPrimaryText.text = nav.primary
        if (!nav.secondary.isNullOrBlank()) {
            navSecondaryText.visibility = View.VISIBLE
            navSecondaryText.text = nav.secondary
        } else {
            navSecondaryText.visibility = View.GONE
        }
        if (!nav.eta.isNullOrBlank()) {
            navEtaChip.visibility = View.VISIBLE
            navEtaChip.text = nav.eta
        } else {
            navEtaChip.visibility = View.GONE
        }
        if (!nav.roadBadge.isNullOrBlank()) {
            roadBadgePill.visibility = View.VISIBLE
            roadBadgePill.text = nav.roadBadge
        } else {
            roadBadgePill.visibility = View.GONE
        }
    }

    private fun renderCameraBanner() {
        val alert = speedCameras.activeAlert
        if (alert == null) {
            camBanner.visibility = View.GONE
            return
        }
        camBanner.visibility = View.VISIBLE
        val bgColor = if (alert.overspeed) 0xF2C62828.toInt() else 0xF2181C24.toInt()
        val borderColor = if (alert.overspeed) 0xFFFF8A80.toInt() else 0xFFFF6D00.toInt()
        camBanner.background = roundedDrawable(bgColor, u.px(18).toFloat(), u.px(2), borderColor)

        val cam = alert.camera
        val limit = cam.maxSpeedKmh
        if (limit != null) {
            camSignBox.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(u.px(5), 0xFFD93025.toInt())
            }
            camSignText.visibility = View.VISIBLE
            camSignText.text = limit.toString()
            camSignIcon.visibility = View.GONE
        } else {
            camSignBox.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFD93025.toInt())
                setStroke(u.px(3), Color.WHITE)
            }
            camSignText.visibility = View.GONE
            camSignIcon.visibility = View.VISIBLE
        }

        val baseTitle = getString(if (cam.kind == LiteCameraKind.RED_LIGHT) R.string.camera_type_redlight else R.string.camera_type_speed)
        camTitleText.text = if (alert.isPreview) "$baseTitle (${getString(R.string.camera_preview_tag)})" else baseTitle
        val sub = when {
            alert.overspeed -> getString(R.string.camera_slow_down)
            !cam.roadName.isNullOrBlank() -> cam.roadName
            else -> ""
        }
        camSubText.text = sub
        camSubText.visibility = if (sub.isBlank()) View.GONE else View.VISIBLE
        camSubText.setTextColor(if (alert.overspeed) 0xFFFFEE58.toInt() else 0xFFD0D6E0.toInt())

        camDistText.text = formatLiteDistance(alert.distanceMeters, prefs.language == "th")
        camDistText.setTextColor(if (alert.overspeed) 0xFFFFEE58.toInt() else 0xFFFFAB40.toInt())
    }

    private fun renderDock() {
        val loaded = apps.orEmpty()
        val p = palette
        val radius = u.px(16).toFloat()
        val strokeW = if (p.dark) 0 else 2

        for (cell in dockCells) {
            val isCam360 = cell.slot === SLOT_CAMERA_360
            val defaultFill = if (isCam360) p.tile else p.card
            val chosenComp = cell.slot?.let { prefs.slot(it.id) }
            val resolved = cell.slot?.let { resolveLiteSlot(it, chosenComp, loaded) }
            val defaultMatch = cell.slot?.let { resolveLiteSlot(it, null, loaded) }
            val repickedApp = resolved?.takeIf { chosenComp == it.component && it != defaultMatch }

            cell.root.background = rippleRounded(
                if (repickedApp != null) p.card else defaultFill,
                p.ripple,
                radius,
                strokeW,
                p.border,
            )
            cell.label.setTextColor(p.ink)

            if (repickedApp != null) {
                cell.label.text = repickedApp.label
                val cached = LiteIconCache.get(repickedApp.component)
                if (cached != null) {
                    cell.icon.setImageBitmap(cached)
                } else {
                    cell.icon.setImageDrawable(LiteVectorDrawable(cell.defaultPath, false, p.ink))
                    scope.launch {
                        val bmp = LiteIconCache.load(this@LiteMainActivity, repickedApp.component, 72)
                        if (bmp != null) cell.icon.setImageBitmap(bmp)
                    }
                }
            } else {
                cell.label.text = when {
                    cell.isAllApps -> getString(R.string.all_apps)
                    cell.isScreenOff -> getString(R.string.screen_off)
                    cell.slot != null -> cell.slot.name ?: getString(cell.slot.nameRes)
                    else -> ""
                }
                cell.icon.setImageDrawable(LiteVectorDrawable(cell.defaultPath, false, p.ink))
            }
        }
    }

    // endregion

    // region Navigation & Pages

    private fun showPage(next: LitePage) {
        page = next
        overlayHost.removeAllViews()
        darkOverlay.visibility = if (next == LitePage.Dark) View.VISIBLE else View.GONE

        when (next) {
            LitePage.Home, LitePage.Dark -> {
                overlayHost.visibility = View.GONE
            }
            LitePage.Drawer -> {
                overlayHost.visibility = View.VISIBLE
                overlayHost.addView(
                    buildLiteAppDrawerView(
                        context = this,
                        title = getString(R.string.all_apps),
                        hint = getString(R.string.pick_hint),
                        apps = apps.orEmpty(),
                        u = u,
                        palette = palette,
                        scope = scope,
                        extraLabel = getString(R.string.settings),
                        onExtra = { showPage(LitePage.Settings) },
                        onPick = { app ->
                            showPage(LitePage.Home)
                            openLiteApp(app)
                        },
                        onClose = { showPage(LitePage.Home) },
                    ),
                )
            }
            is LitePage.Pick -> {
                overlayHost.visibility = View.VISIBLE
                val slotName = next.slot.name ?: getString(next.slot.nameRes)
                overlayHost.addView(
                    buildLiteAppDrawerView(
                        context = this,
                        title = getString(R.string.pick_app, slotName),
                        hint = null,
                        apps = apps.orEmpty(),
                        u = u,
                        palette = palette,
                        scope = scope,
                        extraLabel = getString(R.string.reset),
                        onExtra = {
                            prefs.setSlot(next.slot.id, null)
                            renderDock()
                            showPage(LitePage.Home)
                        },
                        onPick = { app ->
                            prefs.setSlot(next.slot.id, app.component)
                            renderDock()
                            showPage(LitePage.Home)
                        },
                        onClose = { showPage(LitePage.Home) },
                    ),
                )
            }
            LitePage.Settings -> {
                overlayHost.visibility = View.VISIBLE
                overlayHost.addView(
                    buildLiteSettingsView(
                        context = this,
                        prefs = prefs,
                        u = u,
                        palette = palette,
                        locationReady = drive.ready,
                        musicReady = media.hasAccess,
                        isHome = isHome,
                        opensItself = opensItself,
                        cameraCount = speedCameras.loadedCount,
                        cameraLoading = speedCameras.loading,
                        cb = LiteSettingsCallbacks(
                            onAccent = { a ->
                                prefs.accent = a
                                applyThemeColors()
                                renderAll()
                                showPage(LitePage.Settings)
                            },
                            onThemeMode = { m ->
                                prefs.themeMode = m
                                resolveTheme(forceApply = false)
                                applyThemeColors()
                                renderAll()
                                showPage(LitePage.Settings)
                            },
                            onCameraAlerts = { on ->
                                prefs.cameraAlerts = on
                                onDriveUpdated()
                                showPage(LitePage.Settings)
                            },
                            onCameraDist = { d ->
                                prefs.cameraAlertDist = d
                                onDriveUpdated()
                                showPage(LitePage.Settings)
                            },
                            onCameraSound = { s ->
                                prefs.cameraSound = s
                                speedCameras.onSoundModeChanged(s)
                                showPage(LitePage.Settings)
                            },
                            onTestCamera = {
                                speedCameras.triggerTestAlert(prefs.cameraSound)
                                showPage(LitePage.Home)
                            },
                            onLanguage = { lang ->
                                if (prefs.language != lang) {
                                    prefs.language = lang
                                    recreate()
                                }
                            },
                            onHideBar = { hide ->
                                prefs.hideBar = hide
                                applySystemBars()
                                showPage(LitePage.Settings)
                            },
                            onAllowLocation = ::requestOrOpenLocation,
                            onAllowMusic = ::requestNotificationAccess,
                            onSetHome = ::useAsHome,
                            onAutoOpen = {
                                tryStartLite(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
                                    Intent(Settings.ACTION_SETTINGS),
                                )
                            },
                            onUnitSettings = {
                                val unitApp = resolveLiteSlot(SLOT_UNIT_SETTINGS, prefs.slot(SLOT_UNIT_SETTINGS.id), apps.orEmpty())
                                if (unitApp != null) openLiteApp(unitApp) else openLiteAndroidSettings()
                            },
                            onClearCache = {
                                LiteTileStore.clearAll(this)
                                showToast(R.string.cache_cleared)
                                renderMap()
                                showPage(LitePage.Settings)
                            },
                            onClose = { showPage(LitePage.Home) },
                        ),
                    ),
                )
            }
        }
        applySystemBars()
    }

    private fun openSlot(slot: LiteSlot) {
        val loaded = apps
        if (loaded == null) {
            pendingSlot = slot
            return
        }
        val app = resolveLiteSlot(slot, prefs.slot(slot.id), loaded)
        when {
            app != null -> openLiteApp(app)
            slot === SLOT_PHONE -> openLiteDialer()
            else -> showPage(LitePage.Pick(slot))
        }
    }

    private fun openActivePlayer() {
        val pkg = media.playerPackage
        if (pkg == null) {
            openSlot(SLOT_YT_MUSIC)
        } else if (!media.openPlayer()) {
            apps.orEmpty().firstOrNull { it.pkg == pkg }?.let { openLiteApp(it) } ?: tryStartLite()
        }
    }

    private fun requestLocationPermission() {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQ_LOCATION,
        )
    }

    private fun requestOrOpenLocation() {
        if (drive.hasPermission) {
            tryStartLite(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), Intent(Settings.ACTION_SETTINGS))
            return
        }
        if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            requestLocationPermission()
        } else {
            tryStartLite(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun requestNotificationAccess() {
        tryStartLite(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), Intent(Settings.ACTION_SETTINGS))
    }

    private fun useAsHome(on: Boolean) {
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        packageManager.setComponentEnabledSetting(homeAlias, state, PackageManager.DONT_KILL_APP)
        if (!on) {
            isHome = false
            showPage(LitePage.Settings)
        } else {
            tryStartLite(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun showToast(resId: Int) = Toast.makeText(this, getString(resId), Toast.LENGTH_SHORT).show()

    // endregion
}
