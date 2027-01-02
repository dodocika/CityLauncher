package app.carlauncher

import android.graphics.RectF
import android.location.Location
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point as MapPoint

/** A map in our own style that follows the screen's lifecycle. [ready] runs once, when layers can be added. */
@android.annotation.SuppressLint("Range")
@Composable
fun rememberMapView(gestures: Boolean, light: Boolean = false, onDrawn: () -> Unit = {}, ready: (MapLibreMap, Style) -> Unit): MapView? {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val initialUri = if (light) "asset://map_light.json" else "asset://map.json"
    val initialBg = if (light) 0xFFE7ECF2.toInt() else 0xFF121317.toInt()
    val view = remember {
        runCatching {
            MapLibre.getInstance(context)
            val options = MapLibreMapOptions.createFromAttributes(context)
                .textureMode(true) // a SurfaceView would ignore the card's rounded corners
                .compassEnabled(false).logoEnabled(false).attributionEnabled(false)
                .foregroundLoadColor(initialBg)
                .camera(CameraPosition.Builder().target(LatLng(13.5, 101.0)).zoom(4.5).build())
            MapView(context, options).apply {
                onCreate(null)
                addOnDidFinishRenderingMapListener { complete -> if (complete) onDrawn() }
                getMapAsync { map ->
                    map.uiSettings.setAllGesturesEnabled(gestures)
                    // Unlock deep 3D horizon driving perspective (default MapLibre cap is 60 deg)
                    map.setMaxPitchPreference(80.0)
                    // our own copy of the style: right colours from the first frame, and nothing to wait for on a slow hotspot
                    map.setStyle(Style.Builder().fromUri(initialUri)) { ready(map, it) }
                }
            }
        }.getOrNull()
    }
    DisposableEffect(lifecycle, view) {
        val v = view ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, e ->
            runCatching {
                when (e) {
                    Lifecycle.Event.ON_START -> v.onStart()
                    Lifecycle.Event.ON_RESUME -> v.onResume()
                    Lifecycle.Event.ON_PAUSE -> v.onPause()
                    Lifecycle.Event.ON_STOP -> v.onStop()
                    else -> {}
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            // closing a page destroys the view while the screen lives on, so walk it down first
            runCatching {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) v.onPause()
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) v.onStop()
                v.onDestroy()
            }
        }
    }
    return view
}

private const val TOMTOM_TRAFFIC_SOURCE_ID = "tomtom_traffic_src"
private const val TOMTOM_TRAFFIC_LAYER_ID = "tomtom_traffic_layer"
private const val ROUTE_GEO_SOURCE_ID = "nav_route_geo_src"
private const val ROUTE_OUTER_SHADOW_ID = "nav_route_outer_shadow"
private const val ROUTE_CASING_ID = "nav_route_casing"
private const val ROUTE_INNER_ID = "nav_route_inner"
private const val ROUTE_JAM_SOURCE_ID = "nav_route_jam_src"
private const val ROUTE_JAM_CASING_ID = "nav_route_jam_casing"
private const val ROUTE_JAM_INNER_ID = "nav_route_jam_inner"
private const val ROUTE_DEST_SOURCE_ID = "nav_route_dest_src"
private const val ROUTE_DEST_LAYER_ID = "nav_route_dest_pin"
private const val SPEED_CAMERA_SOURCE_ID = "speed_cam_src"
private const val SPEED_CAMERA_LAYER_ID = "speed_cam_layer"
private const val AMAP_LANE_DASH_LAYER_ID = "amap_lane_dash"

/**
 * Restyles major highways into AMAP-inspired dark charcoal asphalt with crisp bright shoulders
 * and subtle white dashed centerlines when Horizon Sky 3D mode is active, or restores the
 * original clean theme road palette in classic 3D/2D modes.
 */
private fun applyHorizonRoadStyle(style: Style, horizonSky: Boolean, light: Boolean) {
    runCatching {
        if (horizonSky) {
            if (light) {
                style.getLayer("highway_motorway_inner")?.setProperties(PropertyFactory.lineColor("#2E3A4C"))
                style.getLayer("highway_motorway_casing")?.setProperties(PropertyFactory.lineColor("#E6ECF5"))
                style.getLayer("highway_major_inner")?.setProperties(PropertyFactory.lineColor("#3D495C"))
                style.getLayer("highway_major_casing")?.setProperties(PropertyFactory.lineColor("#DCE4F0"))
                style.getLayer("building_3d")?.setProperties(
                    PropertyFactory.fillExtrusionColor("#D6E2F2"),
                    PropertyFactory.fillExtrusionOpacity(0.78f),
                )
            } else {
                style.getLayer("highway_motorway_inner")?.setProperties(PropertyFactory.lineColor("#253044"))
                style.getLayer("highway_motorway_casing")?.setProperties(PropertyFactory.lineColor("#5A6B88"))
                style.getLayer("highway_major_inner")?.setProperties(PropertyFactory.lineColor("#2F3A4E"))
                style.getLayer("highway_major_casing")?.setProperties(PropertyFactory.lineColor("#4B5972"))
                style.getLayer("building_3d")?.setProperties(
                    PropertyFactory.fillExtrusionColor("#212B3F"),
                    PropertyFactory.fillExtrusionOpacity(0.84f),
                )
            }

            // Crisp white dashed highway lane divider along major highways/expressways
            val existing = style.getLayer(AMAP_LANE_DASH_LAYER_ID)
            val dashColor = if (light) "#DCE6F4" else "#8FA4C7"
            val dashOpacity = if (light) 0.78f else 0.56f
            if (existing != null) {
                existing.setProperties(
                    PropertyFactory.visibility(Property.VISIBLE),
                    PropertyFactory.lineColor(dashColor),
                    PropertyFactory.lineOpacity(dashOpacity),
                )
            } else if (style.getSource("openmaptiles") != null) {
                val dashLayer = LineLayer(AMAP_LANE_DASH_LAYER_ID, "openmaptiles").apply {
                    sourceLayer = "transportation"
                    setFilter(
                        Expression.any(
                            Expression.eq(Expression.get("class"), Expression.literal("motorway")),
                            Expression.eq(Expression.get("class"), Expression.literal("trunk")),
                            Expression.eq(Expression.get("class"), Expression.literal("primary")),
                        ),
                    )
                    withProperties(
                        PropertyFactory.lineColor(dashColor),
                        PropertyFactory.lineOpacity(dashOpacity),
                        PropertyFactory.lineDasharray(arrayOf(2.4f, 3.6f)),
                        PropertyFactory.lineWidth(
                            Expression.interpolate(
                                Expression.exponential(1.4f),
                                Expression.zoom(),
                                Expression.stop(12, 0.8f),
                                Expression.stop(16, 1.8f),
                                Expression.stop(19, 3.4f),
                            ),
                        ),
                    )
                }
                val anchor = listOf(TOMTOM_TRAFFIC_LAYER_ID, ROUTE_OUTER_SHADOW_ID, ROUTE_CASING_ID, "building_3d", "highway_name_other")
                    .firstOrNull { style.getLayer(it) != null }
                if (anchor != null) style.addLayerBelow(dashLayer, anchor) else style.addLayer(dashLayer)
            }
        } else {
            if (light) {
                style.getLayer("highway_motorway_inner")?.setProperties(PropertyFactory.lineColor("#FFD464"))
                style.getLayer("highway_motorway_casing")?.setProperties(PropertyFactory.lineColor("#D99B26"))
                style.getLayer("highway_major_inner")?.setProperties(PropertyFactory.lineColor("#FFFFFF"))
                style.getLayer("highway_major_casing")?.setProperties(PropertyFactory.lineColor("#9AA7BC"))
                style.getLayer("building_3d")?.setProperties(
                    PropertyFactory.fillExtrusionColor("#CFD9E6"),
                    PropertyFactory.fillExtrusionOpacity(0.84f),
                )
            } else {
                style.getLayer("highway_motorway_inner")?.setProperties(PropertyFactory.lineColor("#A5AEC4"))
                style.getLayer("highway_motorway_casing")?.setProperties(PropertyFactory.lineColor("rgba(60,60,60,0.8)"))
                style.getLayer("highway_major_inner")?.setProperties(PropertyFactory.lineColor("#7D869C"))
                style.getLayer("highway_major_casing")?.setProperties(PropertyFactory.lineColor("rgba(60,60,60,0.8)"))
                style.getLayer("building_3d")?.setProperties(
                    PropertyFactory.fillExtrusionColor("#262C3A"),
                    PropertyFactory.fillExtrusionOpacity(0.86f),
                )
            }
            style.getLayer(AMAP_LANE_DASH_LAYER_ID)?.setProperties(PropertyFactory.visibility(Property.NONE))
        }
    }
}

private fun syncSpeedCameraLayer(style: Style, cameras: List<SpeedCamera>, show: Boolean) {
    runCatching {
        if (style.getSource(SPEED_CAMERA_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(SPEED_CAMERA_SOURCE_ID, FeatureCollection.fromFeatures(emptyList())))
        }
        if (style.getLayer(SPEED_CAMERA_LAYER_ID) == null) {
            val layer = CircleLayer(SPEED_CAMERA_LAYER_ID, SPEED_CAMERA_SOURCE_ID).withProperties(
                PropertyFactory.circleColor("#FF6D00"),
                PropertyFactory.circleRadius(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(10, 4.5f),
                        Expression.stop(14, 7.5f),
                        Expression.stop(17, 10.5f),
                    ),
                ),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(3f),
            )
            val anchor = listOf("building_3d", "highway_name_other").firstOrNull { style.getLayer(it) != null }
            if (anchor != null) style.addLayerBelow(layer, anchor) else style.addLayer(layer)
        }
        val src = style.getSourceAs<GeoJsonSource>(SPEED_CAMERA_SOURCE_ID) ?: return
        if (!show || cameras.isEmpty()) {
            src.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        } else {
            val feats = cameras.map { Feature.fromGeometry(MapPoint.fromLngLat(it.lon, it.lat)) }
            src.setGeoJson(FeatureCollection.fromFeatures(feats))
        }
    }
}

enum class TomTomTrafficStatus { UNKNOWN, OK, QUOTA_EXCEEDED, INVALID_KEY }

/** Converts WGS84 lat/lon to Web Mercator slippy-map tile coordinates at [zoom]. */
fun tomtomTileXY(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> {
    val n = 1 shl zoom.coerceIn(0, 22)
    val clampedLat = lat.coerceIn(-85.0511, 85.0511)
    val x = (((lon + 180.0) / 360.0) * n).toInt().coerceIn(0, n - 1)
    val latRad = Math.toRadians(clampedLat)
    val y = ((1.0 - kotlin.math.ln(kotlin.math.tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / Math.PI) / 2.0 * n)
        .toInt().coerceIn(0, n - 1)
    return x to y
}

/**
 * Builds the TomTom Raster Traffic Flow v4 tile URL (transparent 512px PNG overlay).
 * Using 512px tiles with maxZoom=15 keeps crisp dual-carriageway resolution while cutting
 * tile requests by ~16x in deep 77.5-degree 3D horizon view so long highway trips stay well
 * inside TomTom's free quota.
 */
fun buildTomTomTrafficTileUrl(apiKey: String, light: Boolean): String? {
    val clean = apiKey.trim().filter { it.isLetterOrDigit() || it in "-_." }
    if (clean.length < 8) return null
    val style = if (light) "relative0" else "relative0-dark"
    return "https://api.tomtom.com/traffic/map/4/tile/flow/$style/{z}/{x}/{y}.png?tileSize=512&key=$clean"
}

/** Lightweight single-tile health check so we detect TomTom 429 quota exhaustion or 403 invalid key cleanly. */
suspend fun probeTomTomTrafficStatus(apiKey: String, lat: Double, lon: Double): TomTomTrafficStatus =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val clean = apiKey.trim().filter { it.isLetterOrDigit() || it in "-_." }
        if (clean.length < 8) return@withContext TomTomTrafficStatus.UNKNOWN
        val (x, y) = tomtomTileXY(lat, lon, 12)
        val url = "https://api.tomtom.com/traffic/map/4/tile/flow/relative0/12/$x/$y.png?tileSize=256&key=$clean"
        runCatching {
            val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 6_000
                useCaches = false
            }
            try {
                when (conn.responseCode) {
                    in 200..299 -> TomTomTrafficStatus.OK
                    429 -> TomTomTrafficStatus.QUOTA_EXCEEDED
                    401, 403 -> TomTomTrafficStatus.INVALID_KEY
                    else -> TomTomTrafficStatus.UNKNOWN
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(TomTomTrafficStatus.UNKNOWN)
    }

private fun syncTomTomTrafficLayer(style: Style, tileUrl: String?, light: Boolean) {
    runCatching {
        if (style.getLayer(TOMTOM_TRAFFIC_LAYER_ID) != null) style.removeLayer(TOMTOM_TRAFFIC_LAYER_ID)
        if (style.getSource(TOMTOM_TRAFFIC_SOURCE_ID) != null) style.removeSource(TOMTOM_TRAFFIC_SOURCE_ID)
        if (tileUrl == null) return

        val tileSet = TileSet("2.2.0", tileUrl).apply {
            minZoom = 6f
            maxZoom = 15f
        }
        style.addSource(RasterSource(TOMTOM_TRAFFIC_SOURCE_ID, tileSet, 512))
        val layer = RasterLayer(TOMTOM_TRAFFIC_LAYER_ID, TOMTOM_TRAFFIC_SOURCE_ID).withProperties(
            PropertyFactory.rasterOpacity(if (light) 0.96f else 0.92f),
            PropertyFactory.rasterFadeDuration(120f),
        )
        val anchor = listOf(ROUTE_OUTER_SHADOW_ID, ROUTE_CASING_ID, "building_3d", "highway_name_other").firstOrNull { style.getLayer(it) != null }
        if (anchor != null) style.addLayerBelow(layer, anchor) else style.addLayer(layer)
    }
}

/** Width tiers: 0 = outermost contrast shadow, 1 = colored border/casing, 2 = vivid inner core. */
private fun routeWidth(tier: Int) = Expression.interpolate(
    Expression.exponential(1.4f),
    Expression.zoom(),
    Expression.stop(10, when (tier) { 0 -> 9.5f; 1 -> 7.5f; else -> 4.5f }),
    Expression.stop(16, when (tier) { 0 -> 29f; 1 -> 24f; else -> 15.5f }),
    Expression.stop(20, when (tier) { 0 -> 52f; 1 -> 44f; else -> 30f }),
)

private fun ensureRouteLayers(style: Style, light: Boolean, routeStyle: RouteStyle, trafficLevel: TrafficLevel) {
    // 3 selectable route palettes: Driver-OS/iGO cyan-with-gold-border, classic Google blue, and AMAP emerald
    val showOuterShadow = routeStyle != RouteStyle.GOOGLE_BLUE
    val outerShadowColor: String
    val casingColor: String
    val innerColor: String
    when (routeStyle) {
        RouteStyle.IGO_NEON -> {
            outerShadowColor = if (light) "#0B1E40" else "#07132B"
            casingColor = if (light) "#FFD84D" else "#FFE042"
            innerColor = if (light) "#00A8FF" else "#18C0FF"
        }
        RouteStyle.GOOGLE_BLUE -> {
            outerShadowColor = "#0B1E40"
            casingColor = if (light) "#112B8F" else "#174EA6"
            innerColor = if (light) "#2A56F6" else "#5E97F6"
        }
        RouteStyle.AMAP_GREEN -> {
            outerShadowColor = if (light) "#064E35" else "#043826"
            casingColor = if (light) "#7BFFCA" else "#56F0B4"
            innerColor = if (light) "#00C875" else "#00D67F"
        }
    }
    val (jamInner, jamCasing) = when (trafficLevel) {
        TrafficLevel.HEAVY -> (if (light) "#D93025" else "#EA4335") to "#7F1D1D"
        TrafficLevel.MODERATE -> (if (light) "#F9AB00" else "#FBBC04") to "#9A5B00"
        TrafficLevel.FREE -> innerColor to casingColor
    }

    if (style.getSource(ROUTE_GEO_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_GEO_SOURCE_ID, FeatureCollection.fromFeatures(emptyList())))
    }
    if (style.getSource(ROUTE_JAM_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_JAM_SOURCE_ID, FeatureCollection.fromFeatures(emptyList())))
    }
    if (style.getSource(ROUTE_DEST_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_DEST_SOURCE_ID, FeatureCollection.fromFeatures(emptyList())))
    }

    val existingOuter = style.getLayer(ROUTE_OUTER_SHADOW_ID)
    val existingCasing = style.getLayer(ROUTE_CASING_ID)
    val existingInner = style.getLayer(ROUTE_INNER_ID)
    val existingJamCasing = style.getLayer(ROUTE_JAM_CASING_ID)
    val existingJamInner = style.getLayer(ROUTE_JAM_INNER_ID)
    val existingDest = style.getLayer(ROUTE_DEST_LAYER_ID)
    if (existingOuter != null && existingCasing != null && existingInner != null && existingJamCasing != null && existingJamInner != null && existingDest != null) {
        existingOuter.setProperties(
            PropertyFactory.visibility(if (showOuterShadow) Property.VISIBLE else Property.NONE),
            PropertyFactory.lineColor(outerShadowColor),
        )
        existingCasing.setProperties(PropertyFactory.lineColor(casingColor))
        existingInner.setProperties(PropertyFactory.lineColor(innerColor))
        existingJamCasing.setProperties(PropertyFactory.lineColor(jamCasing))
        existingJamInner.setProperties(PropertyFactory.lineColor(jamInner))
        return
    }

    val outerShadow = LineLayer(ROUTE_OUTER_SHADOW_ID, ROUTE_GEO_SOURCE_ID).withProperties(
        PropertyFactory.visibility(if (showOuterShadow) Property.VISIBLE else Property.NONE),
        PropertyFactory.lineColor(outerShadowColor),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineWidth(routeWidth(tier = 0)),
    )
    val casing = LineLayer(ROUTE_CASING_ID, ROUTE_GEO_SOURCE_ID).withProperties(
        PropertyFactory.lineColor(casingColor),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineWidth(routeWidth(tier = 1)),
    )
    val inner = LineLayer(ROUTE_INNER_ID, ROUTE_GEO_SOURCE_ID).withProperties(
        PropertyFactory.lineColor(innerColor),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineWidth(routeWidth(tier = 2)),
    )
    val jamCasingLayer = LineLayer(ROUTE_JAM_CASING_ID, ROUTE_JAM_SOURCE_ID).withProperties(
        PropertyFactory.lineColor(jamCasing),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineWidth(routeWidth(tier = 1)),
    )
    val jamInnerLayer = LineLayer(ROUTE_JAM_INNER_ID, ROUTE_JAM_SOURCE_ID).withProperties(
        PropertyFactory.lineColor(jamInner),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineWidth(routeWidth(tier = 2)),
    )
    val destPinLayer = CircleLayer(ROUTE_DEST_LAYER_ID, ROUTE_DEST_SOURCE_ID).withProperties(
        PropertyFactory.circleColor("#EA4335"),
        PropertyFactory.circleRadius(10f),
        PropertyFactory.circleStrokeColor("#FFFFFF"),
        PropertyFactory.circleStrokeWidth(3.5f),
    )
    val anchor = listOf("building_3d", "highway_name_other").firstOrNull { style.getLayer(it) != null }
    for (layer in listOf(outerShadow, casing, inner, jamCasingLayer, jamInnerLayer, destPinLayer)) {
        if (style.getLayer(layer.id) != null) continue
        if (anchor != null) style.addLayerBelow(layer, anchor) else style.addLayer(layer)
    }
}

private fun extractSegments(features: List<Feature>, priority: Boolean, defaultRank: Int): List<RoadSeg> {
    val out = ArrayList<RoadSeg>(features.size)
    for (f in features) {
        val rank = if (priority) {
            3
        } else {
            when (runCatching { f.getStringProperty("class") }.getOrNull()) {
                "motorway" -> 3
                "trunk", "primary", "secondary", "tertiary" -> 2
                else -> defaultRank
            }
        }
        when (val g = f.geometry()) {
            is LineString -> {
                val pts = g.coordinates().map { GeoPt(it.latitude(), it.longitude()) }
                if (pts.size >= 2) out.add(RoadSeg(pts, rank, priority))
            }
            is MultiLineString -> {
                for (line in g.coordinates()) {
                    val pts = line.map { GeoPt(it.latitude(), it.longitude()) }
                    if (pts.size >= 2) out.add(RoadSeg(pts, rank, priority))
                }
            }
        }
    }
    return out
}

/**
 * Draws the active route line:
 * - When a real TomTom route is active, renders the exact TomTom polyline + red destination pin.
 * - When TomTom API is configured without an active TomTom route, leaves the map clean (no legacy guessed lines).
 * - Otherwise (free mode without TomTom key), falls back to Google Maps notification road tracing.
 */
private fun updateTracedRoute(
    map: MapLibreMap,
    style: Style,
    view: MapView,
    location: Location?,
    nav: NavInfo?,
    light: Boolean,
    routeStyle: RouteStyle,
    showTraffic: Boolean,
    trafficLevel: TrafficLevel,
    tomtomConfigured: Boolean,
    tomtomRoutePoints: List<GeoPt>?,
    tomtomDest: TomTomDest?,
) {
    runCatching {
        val activeTraffic = if (showTraffic && !tomtomConfigured) trafficLevel else TrafficLevel.FREE
        ensureRouteLayers(style, light, routeStyle, activeTraffic)
        val source = style.getSourceAs<GeoJsonSource>(ROUTE_GEO_SOURCE_ID) ?: return
        val jamSource = style.getSourceAs<GeoJsonSource>(ROUTE_JAM_SOURCE_ID) ?: return
        val destSource = style.getSourceAs<GeoJsonSource>(ROUTE_DEST_SOURCE_ID) ?: return

        // 1) Exact TomTom Routing API blue line + destination pin (highest accuracy, zero guessing)
        if (!tomtomRoutePoints.isNullOrEmpty() && tomtomRoutePoints.size >= 2) {
            val line = LineString.fromLngLats(tomtomRoutePoints.map { MapPoint.fromLngLat(it.lon, it.lat) })
            source.setGeoJson(FeatureCollection.fromFeature(Feature.fromGeometry(line)))
            jamSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            if (tomtomDest != null) {
                destSource.setGeoJson(
                    FeatureCollection.fromFeature(Feature.fromGeometry(MapPoint.fromLngLat(tomtomDest.lon, tomtomDest.lat))),
                )
            } else {
                destSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            }
            return
        }

        destSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))

        // 2) When TomTom API is configured without an active TomTom route, skip legacy guessed route/jam lines
        if (tomtomConfigured || nav == null || location == null) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            jamSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }

        val segments = ArrayList<RoadSeg>()
        var hasPriorityTarget = false

        // 1) Priority segments matching Google Maps' upcoming highway number or street name
        val filter: Expression? = when {
            !nav.routeRef.isNullOrBlank() -> Expression.eq(Expression.get("ref"), Expression.literal(nav.routeRef))
            nav.roadNames.isNotEmpty() -> {
                val preds = nav.roadNames.flatMap { name ->
                    listOf(
                        Expression.eq(Expression.get("name"), Expression.literal(name)),
                        Expression.eq(Expression.get("name:th"), Expression.literal(name)),
                    )
                }
                Expression.any(*preds.toTypedArray())
            }
            else -> null
        }
        if (filter != null) {
            val named = runCatching {
                style.getSourceAs<VectorSource>("openmaptiles")
                    ?.querySourceFeatures(arrayOf("transportation_name"), filter)
                    .orEmpty()
            }.getOrDefault(emptyList())
            val extracted = extractSegments(named, priority = true, defaultRank = 3)
            if (extracted.isNotEmpty()) hasPriorityTarget = true
            segments += extracted
        }

        // 2) Full loaded vector tile road network (extends 5-12+ km past the 3D horizon, never clipped short!)
        val roadFilter = Expression.match(
            Expression.get("class"),
            Expression.literal("motorway"), Expression.literal(true),
            Expression.literal("trunk"), Expression.literal(true),
            Expression.literal("primary"), Expression.literal(true),
            Expression.literal("secondary"), Expression.literal(true),
            Expression.literal("tertiary"), Expression.literal(true),
            Expression.literal("minor"), Expression.literal(true),
            Expression.literal("service"), Expression.literal(true),
            Expression.literal(false),
        )
        val tileRoads = runCatching {
            style.getSourceAs<VectorSource>("openmaptiles")
                ?.querySourceFeatures(arrayOf("transportation"), roadFilter)
                .orEmpty()
        }.getOrDefault(emptyList())
        segments += extractSegments(tileRoads, priority = false, defaultRank = 1)

        // 3) Fallback rendered roads if source tile cache is still warming up
        if (tileRoads.isEmpty()) {
            val w = view.width.toFloat()
            val h = view.height.toFloat()
            if (w > 0f && h > 0f) {
                val rendered = runCatching {
                    map.queryRenderedFeatures(
                        RectF(0f, 0f, w, h),
                        "highway_motorway_inner",
                        "highway_major_inner",
                        "highway_minor",
                    )
                }.getOrDefault(emptyList())
                segments += extractSegments(rendered, priority = false, defaultRank = 1)
            }
        }

        if (segments.isEmpty()) return

        val heading = if (location.hasBearing() && location.speed > 2f) {
            location.bearing.toDouble()
        } else {
            map.cameraPosition.bearing
        }
        val hint = TurnHint(
            distMeters = nav.turnDistMeters,
            dir = nav.turnDir,
            hasPriorityTarget = hasPriorityTarget,
        )
        val traced = traceForwardRoad(GeoPt(location.latitude, location.longitude), heading, segments, turnHint = hint)
        if (traced.size >= 2) {
            val fullLine = LineString.fromLngLats(traced.map { MapPoint.fromLngLat(it.lon, it.lat) })
            source.setGeoJson(Feature.fromGeometry(fullLine))
            if (activeTraffic != TrafficLevel.FREE) {
                val jamDist = nav.turnDistMeters?.coerceIn(140.0, 550.0) ?: 360.0
                val (front, _) = splitRouteAtDistance(traced, jamDist)
                if (front.size >= 2) {
                    val jamLine = LineString.fromLngLats(front.map { MapPoint.fromLngLat(it.lon, it.lat) })
                    jamSource.setGeoJson(Feature.fromGeometry(jamLine))
                } else {
                    jamSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
                }
            } else {
                jamSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            }
        } else {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            jamSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        }
    }
}

/** A live 3D/2D navigation map following the car's GPS position and heading. */
@Composable
fun LiveMap(
    location: Location?,
    nav: NavInfo?,
    accent: Accent,
    carModel: CarModel = CarModel.HONDA_CITY,
    carPaint: CarPaint = CarPaint.WHITE,
    light: Boolean = true,
    viewMode: MapViewMode = MapViewMode.HORIZON_SKY,
    routeStyle: RouteStyle = RouteStyle.IGO_NEON,
    weather: Weather? = null,
    nightSky: NightSky = NightSky.CITY_LIGHTS,
    carIcon: Boolean = true,
    carBase: CarBaseStyle = CarBaseStyle.COMPASS,
    showTraffic: Boolean = true,
    tomtomKey: String = "",
    tomtomTrafficOk: Boolean = true,
    trafficLevel: TrafficLevel = TrafficLevel.FREE,
    zoom: Double = 16.6,
    tomtomRoutePoints: List<GeoPt>? = null,
    tomtomDest: TomTomDest? = null,
    showCameras: Boolean = false,
    speedCameras: List<SpeedCamera> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val is3d = viewMode != MapViewMode.FLAT_2D
    val isHorizon = viewMode == MapViewMode.HORIZON_SKY
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var appliedLight by remember { mutableStateOf(light) }
    var appliedTrafficUrl by remember { mutableStateOf<String?>(null) }
    var boxHeightPx by remember { mutableIntStateOf(0) }
    var drawn by remember { mutableStateOf(false) }
    var late by remember { mutableStateOf(false) }
    var routeTick by remember { mutableIntStateOf(0) }
    var lastRenderMs by remember { mutableLongStateOf(0L) }
    var cameraHeading by remember { mutableFloatStateOf(0f) }
    var skyTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            skyTick++
        }
    }
    val dayPhase = remember(location?.latitude, location?.longitude, skyTick) {
        resolveDayPhase(location?.latitude, location?.longitude)
    }
    val sceneWeather = remember(weather?.textRes) { resolveSceneWeather(weather) }

    val view = rememberMapView(
        gestures = false,
        light = light,
        onDrawn = {
            drawn = true
            val now = System.currentTimeMillis()
            if (now - lastRenderMs > 700L) {
                lastRenderMs = now
                routeTick++
            }
        },
    ) { m, s ->
        map = m
        style = s
        appliedTrafficUrl = null
        m.addOnCameraIdleListener { routeTick++ }
    }
    LaunchedEffect(Unit) { delay(8_000); late = true }
    LaunchedEffect(light, map) {
        val m = map ?: return@LaunchedEffect
        if (light != appliedLight) {
            appliedLight = light
            m.setStyle(Style.Builder().fromUri(if (light) "asset://map_light.json" else "asset://map.json")) { s ->
                style = s
                appliedTrafficUrl = null
                routeTick++
            }
        }
    }
    val tomtomConfigured = remember(tomtomKey, tomtomTrafficOk) {
        tomtomTrafficOk && buildTomTomTrafficTileUrl(tomtomKey, true) != null
    }
    val desiredTrafficUrl = remember(showTraffic, tomtomKey, light, tomtomTrafficOk) {
        if (showTraffic && tomtomTrafficOk) buildTomTomTrafficTileUrl(tomtomKey, light) else null
    }
    LaunchedEffect(style, desiredTrafficUrl, light) {
        val s = style ?: return@LaunchedEffect
        if (s.isFullyLoaded && (desiredTrafficUrl != appliedTrafficUrl || (desiredTrafficUrl != null && s.getLayer(TOMTOM_TRAFFIC_LAYER_ID) == null))) {
            syncTomTomTrafficLayer(s, desiredTrafficUrl, light)
            appliedTrafficUrl = desiredTrafficUrl
        }
    }
    LaunchedEffect(style, isHorizon, light) {
        val s = style ?: return@LaunchedEffect
        if (s.isFullyLoaded) applyHorizonRoadStyle(s, isHorizon, light)
    }
    LaunchedEffect(style, speedCameras, showCameras) {
        val s = style ?: return@LaunchedEffect
        if (s.isFullyLoaded) syncSpeedCameraLayer(s, speedCameras, showCameras)
    }
    LaunchedEffect(map, style, location, nav?.routeRef, nav?.roadNames, nav?.turnDistMeters, nav?.turnDir, nav != null, light, routeStyle, showTraffic, trafficLevel, tomtomConfigured, tomtomRoutePoints, tomtomDest, routeTick) {
        val m = map ?: return@LaunchedEffect
        val s = style ?: return@LaunchedEffect
        val v = view ?: return@LaunchedEffect
        if (s.isFullyLoaded) {
            updateTracedRoute(m, s, v, location, nav, light, routeStyle, showTraffic, trafficLevel, tomtomConfigured, tomtomRoutePoints, tomtomDest)
        }
    }
    // Lower car position (81% down in Horizon Sky, 78% in 3D, 62% in 2D) so the road stretches dramatically ahead
    val puckBias = when (viewMode) {
        MapViewMode.HORIZON_SKY -> 0.62f
        MapViewMode.TILT_3D -> 0.56f
        MapViewMode.FLAT_2D -> 0.24f
    }
    @android.annotation.SuppressLint("Range")
    LaunchedEffect(location, map, zoom, viewMode, boxHeightPx) {
        val m = map ?: return@LaunchedEffect
        val l = location ?: return@LaunchedEffect
        val far = m.cameraPosition.zoom < 10
        val heading = if (l.hasBearing() && l.speed > 2f) l.bearing.toDouble() else m.cameraPosition.bearing
        cameraHeading = heading.toFloat()
        val hPx = if (boxHeightPx > 0) boxHeightPx else (view?.height ?: 0)
        val topPad = if (hPx > 0) hPx * puckBias.toDouble() else 0.0
        val targetTilt = when (viewMode) {
            MapViewMode.HORIZON_SKY -> 77.5
            MapViewMode.TILT_3D -> 70.0
            MapViewMode.FLAT_2D -> 0.0
        }
        val targetZoom = if (isHorizon) (zoom + 0.35).coerceAtMost(18.8) else zoom
        val update = CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder()
                .target(LatLng(l.latitude, l.longitude))
                .zoom(targetZoom)
                .bearing(heading)
                .tilt(targetTilt)
                .padding(0.0, topPad, 0.0, 0.0)
                .build(),
        )
        if (far) m.moveCamera(update) else m.easeCamera(update, 600, false)
    }

    val bg = if (light) Color(0xFFE7ECF2) else Color(0xFF121317)
    val noteColor = if (light) Color(0xFF4A505C) else Dim
    val horizonTop = if (light) Color(0xE0CFE3FA) else Color(0xE80B0E16)
    Box(modifier.background(bg).onSizeChanged { boxHeightPx = it.height }) {
        if (view != null) {
            AndroidView({ view }, Modifier.fillMaxSize())
        } else {
            Txt(stringResource(R.string.map_offline), 28, noteColor, Modifier.align(Alignment.Center))
        }
        // Real-time Solar Sky + atmospheric horizon fog in AMAP-style 3D Horizon Sky mode,
        // or subtle top horizon mist in classic 3D mode
        if (isHorizon) {
            HorizonSkyOverlay(
                phase = dayPhase,
                weather = sceneWeather,
                nightSky = nightSky,
                mapLight = light,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(0.36f),
            )
        } else if (is3d) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(108.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to horizonTop,
                            0.45f to horizonTop.copy(alpha = 0.38f),
                            1f to Color.Transparent,
                        ),
                    ),
            )
        }
        if (late && !drawn) {
            Txt(stringResource(R.string.map_offline), 28, noteColor, Modifier.align(Alignment.TopCenter).padding(top = 60.dp))
        } else if (location != null) {
            val puckAlign = BiasAlignment(0f, puckBias)
            if (carIcon) {
                val baseSize = if (is3d) 172.dp else 138.dp
                val carSize = if (is3d) 114.dp else 90.dp
                Box(Modifier.align(puckAlign).size(baseSize), Alignment.Center) {
                    if (carBase != CarBaseStyle.NONE) {
                        MapCarBaseOverlay(
                            style = carBase,
                            accent = accent.color,
                            headingDeg = cameraHeading,
                            light = light,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    MapCarMarker(
                        carModel = carModel,
                        carPaint = carPaint,
                        is3d = is3d,
                        night = !light,
                        modifier = Modifier.size(carSize),
                    )
                }
            } else {
                Box(Modifier.align(puckAlign).size(116.dp).background(accent.color.copy(alpha = 0.22f), CircleShape), Alignment.Center) {
                    Box(
                        Modifier
                            .size(72.dp)
                            .background(Color.White, CircleShape)
                            .padding(6.dp)
                            .background(accent.color, CircleShape),
                        Alignment.Center,
                    ) {
                        Glyph(Icons.Arrow, null, 38, Color.White)
                    }
                }
            }
        }
        val credit = if (desiredTrafficUrl != null) "© OpenStreetMap · TomTom Traffic" else "© OpenStreetMap"
        Txt(credit, 16, noteColor.copy(alpha = 0.55f), Modifier.align(Alignment.TopEnd).padding(horizontal = 16.dp, vertical = 10.dp))
    }
}

/**
 * Compact ground base beneath the map car marker:
 * - [CarBaseStyle.HIGHLIGHT]: sleek luminous highlight halo ring snugly sized around the car.
 * - [CarBaseStyle.COMPASS]: compact automotive compass dial rotating live so N always points North.
 */
@Composable
private fun MapCarBaseOverlay(
    style: CarBaseStyle,
    accent: Color,
    headingDeg: Float,
    light: Boolean,
    modifier: Modifier = Modifier,
) {
    when (style) {
        CarBaseStyle.NONE -> Unit
        CarBaseStyle.HIGHLIGHT -> Canvas(modifier) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.52f
            val rOuter = size.minDimension * 0.48f
            val rRing = size.minDimension * 0.37f
            // Soft outer highlight aura
            drawCircle(
                Brush.radialGradient(
                    0f to accent.copy(alpha = if (light) 0.32f else 0.42f),
                    0.62f to accent.copy(alpha = if (light) 0.16f else 0.22f),
                    1f to Color.Transparent,
                    center = Offset(cx, cy),
                    radius = rOuter,
                ),
                radius = rOuter,
                center = Offset(cx, cy),
            )
            // Crisp highlight ring hugging the car
            drawCircle(
                color = accent.copy(alpha = if (light) 0.78f else 0.88f),
                radius = rRing,
                center = Offset(cx, cy),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.2f * density),
            )
            // Subtle bright inner rim
            drawCircle(
                color = Color.White.copy(alpha = if (light) 0.65f else 0.38f),
                radius = rRing - 2.2f * density,
                center = Offset(cx, cy),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.4f * density),
            )
        }
        CarBaseStyle.COMPASS -> {
            val dialFill = if (light) Color(0xDCEFF6FF) else Color(0xCC0F172A)
            val rimColor = if (light) Color(0xFF475569) else Color(0xFF94A3B8)
            val tickColor = if (light) Color(0x88334155) else Color(0x99CBD5E1)
            val northColor = if (light) Color(0xFF1D4ED8) else Color(0xFF60A5FA)
            val cardinalColor = if (light) Color(0xFF1E293B) else Color(0xFFE2E8F0)
            BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
                val radiusDp = maxWidth * 0.39f
                Canvas(Modifier.fillMaxSize()) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val r = size.minDimension * 0.45f
                    val rInner = size.minDimension * 0.31f

                    // Translucent compact compass disc
                    drawCircle(dialFill, radius = r, center = Offset(cx, cy))
                    drawCircle(
                        rimColor.copy(alpha = 0.72f),
                        radius = r,
                        center = Offset(cx, cy),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.0f * density),
                    )
                    drawCircle(
                        rimColor.copy(alpha = 0.32f),
                        radius = rInner,
                        center = Offset(cx, cy),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2f * density),
                    )

                    // Rotating degree ticks & cardinal spokes (-headingDeg keeps N pointing true North)
                    withTransform({ rotate(-headingDeg, Offset(cx, cy)) }) {
                        for (deg in 0 until 360 step 10) {
                            val rad = Math.toRadians(deg.toDouble() - 90.0)
                            val major = deg % 90 == 0
                            val mid = deg % 30 == 0
                            val innerFrac = when {
                                major -> 0.70f
                                mid -> 0.80f
                                else -> 0.87f
                            }
                            val cosA = kotlin.math.cos(rad).toFloat()
                            val sinA = kotlin.math.sin(rad).toFloat()
                            drawLine(
                                color = if (deg == 0) northColor else tickColor,
                                start = Offset(cx + cosA * r * innerFrac, cy + sinA * r * innerFrac),
                                end = Offset(cx + cosA * r * 0.96f, cy + sinA * r * 0.96f),
                                strokeWidth = (if (major) 2.2f else 1.2f) * density,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            )
                        }
                        // Small North indicator arrow tip at top of compass ring
                        val tipY = cy - r * 0.97f
                        val northTri = androidx.compose.ui.graphics.Path().apply {
                            moveTo(cx, tipY - 5.5f * density)
                            lineTo(cx - 5.0f * density, tipY + 2.5f * density)
                            lineTo(cx + 5.0f * density, tipY + 2.5f * density)
                            close()
                        }
                        drawPath(northTri, northColor)
                    }
                }
                // Crisp upright N / E / S / W letters positioned around the rotating compass rim
                val cardinals = listOf(0f to "N", 90f to "E", 180f to "S", 270f to "W")
                for ((deg, label) in cardinals) {
                    val rad = Math.toRadians((deg - headingDeg - 90f).toDouble())
                    val ox = radiusDp * kotlin.math.cos(rad).toFloat()
                    val oy = radiusDp * kotlin.math.sin(rad).toFloat()
                    Txt(
                        text = label,
                        size = if (label == "N") 19 else 16,
                        color = if (label == "N") northColor else cardinalColor,
                        bold = true,
                        modifier = Modifier.offset(x = ox, y = oy),
                    )
                }
            }
        }
    }
}

private fun shadeColor(c: Color, factor: Float): Color = Color(
    red = (c.red * factor).coerceIn(0f, 1f),
    green = (c.green * factor).coerceIn(0f, 1f),
    blue = (c.blue * factor).coerceIn(0f, 1f),
    alpha = c.alpha,
)

private fun tintHighlight(c: Color, amount: Float): Color = Color(
    red = (c.red + (1f - c.red) * amount).coerceIn(0f, 1f),
    green = (c.green + (1f - c.green) * amount).coerceIn(0f, 1f),
    blue = (c.blue + (1f - c.blue) * amount).coerceIn(0f, 1f),
    alpha = c.alpha,
)

/**
 * Google-Maps-style bird's-eye 3D chase / 2D top-down vector car marker matching the map's
 * camera angle, the user's chosen body style (Sedan / Hatchback / SUV / Pickup), and paint color.
 */
@Composable
private fun MapCarMarker(
    carModel: CarModel,
    carPaint: CarPaint,
    is3d: Boolean,
    night: Boolean,
    modifier: Modifier = Modifier,
) {
    val bodyBase = carPaint.swatch
    val bodyLight = tintHighlight(bodyBase, if (carPaint == CarPaint.BLACK) 0.28f else 0.32f)
    val bodySide = shadeColor(bodyBase, if (carPaint == CarPaint.WHITE) 0.84f else 0.72f)
    val bodyRear = shadeColor(bodyBase, if (carPaint == CarPaint.WHITE) 0.74f else 0.56f)
    val outline = Color(0xFF1A1F29)
    val glassTop = Color(0xFF2B3548)
    val glassBot = Color(0xFF161C27)

    val isPickup = carModel.bodyType == CarBodyType.PICKUP
    val isSuv = carModel.bodyType == CarBodyType.SUV
    val isHatch = carModel.bodyType == CarBodyType.HATCH

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f

        // 1) Subtle night headlight beams projecting forward on the road
        if (night) {
            for (side in floatArrayOf(-1f, 1f)) {
                val beam = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx + side * w * 0.14f, h * 0.18f)
                    lineTo(cx + side * w * 0.26f, 0f)
                    lineTo(cx + side * w * 0.04f, 0f)
                    close()
                }
                drawPath(
                    beam,
                    Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0x66FFF4CC), startY = 0f, endY = h * 0.20f),
                )
            }
        }

        // 2) Soft grounded drop shadow beneath the car
        val shadowC = Offset(cx, h * (if (is3d) 0.62f else 0.54f))
        val shadowR = w * 0.34f
        withTransform({ scale(1.02f, if (is3d) 1.38f else 1.48f, shadowC) }) {
            drawCircle(
                Brush.radialGradient(
                    0f to Color.Black.copy(alpha = 0.56f),
                    0.62f to Color.Black.copy(alpha = 0.28f),
                    1f to Color.Transparent,
                    center = shadowC,
                    radius = shadowR,
                ),
                shadowR,
                shadowC,
            )
        }

        // Perspective taper: slightly narrower at front hood, wider at rear in 3D chase view
        val frontHalf = w * (if (is3d) 0.175f else 0.205f)
        val midHalf = w * (if (is3d) 0.235f else 0.230f)
        val rearHalf = w * (if (is3d) 0.258f else 0.222f)
        val topY = h * 0.13f
        val botY = h * (if (is3d) 0.88f else 0.87f)
        val rearFaceH = if (is3d) h * 0.13f else h * 0.04f
        val deckY = botY - rearFaceH

        // 3) Side wing mirrors
        val mirrorY = h * 0.38f
        for (side in floatArrayOf(-1f, 1f)) {
            drawOval(
                color = bodySide,
                topLeft = Offset(cx + side * (midHalf + w * 0.01f) - (if (side < 0) w * 0.065f else 0f), mirrorY - h * 0.025f),
                size = androidx.compose.ui.geometry.Size(w * 0.065f, h * 0.046f),
            )
        }

        // 4) Main 3D body shell (angled perspective top + sides)
        val bodyPath = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - frontHalf, topY + h * 0.04f)
            quadraticTo(cx, topY - h * 0.02f, cx + frontHalf, topY + h * 0.04f)
            cubicTo(cx + midHalf * 1.03f, h * 0.34f, cx + rearHalf * 1.03f, h * 0.62f, cx + rearHalf, deckY)
            lineTo(cx + rearHalf * 0.96f, botY - h * 0.02f)
            quadraticTo(cx, botY + h * 0.02f, cx - rearHalf * 0.96f, botY - h * 0.02f)
            lineTo(cx - rearHalf, deckY)
            cubicTo(cx - rearHalf * 1.03f, h * 0.62f, cx - midHalf * 1.03f, h * 0.34f, cx - frontHalf, topY + h * 0.04f)
            close()
        }
        drawPath(
            bodyPath,
            Brush.horizontalGradient(
                0f to bodySide,
                0.24f to bodyBase,
                0.50f to bodyLight,
                0.76f to bodyBase,
                1f to bodySide,
                startX = cx - rearHalf,
                endX = cx + rearHalf,
            ),
        )

        // 5) Upright rear bumper/tailgate fascia visible in 3D chase angle
        if (is3d) {
            val rearFascia = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx - rearHalf, deckY)
                quadraticTo(cx, deckY + h * 0.025f, cx + rearHalf, deckY)
                lineTo(cx + rearHalf * 0.96f, botY - h * 0.02f)
                quadraticTo(cx, botY + h * 0.02f, cx - rearHalf * 0.96f, botY - h * 0.02f)
                close()
            }
            drawPath(rearFascia, bodyRear)
            // Subtle dark lower diffuser & plate shadow
            drawRoundRect(
                color = Color(0xFF232834),
                topLeft = Offset(cx - rearHalf * 0.34f, deckY + rearFaceH * 0.32f),
                size = androidx.compose.ui.geometry.Size(rearHalf * 0.68f, rearFaceH * 0.36f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f),
            )
        }

        // 6) Windshield, roof, rear glass / pickup cargo bed tailored to CarModel body style
        val windTopY = h * 0.27f
        val windBotY = h * 0.42f
        val windshield = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - frontHalf * 0.78f, windTopY)
            quadraticTo(cx, windTopY - h * 0.02f, cx + frontHalf * 0.78f, windTopY)
            lineTo(cx + midHalf * 0.72f, windBotY)
            quadraticTo(cx, windBotY - h * 0.015f, cx - midHalf * 0.72f, windBotY)
            close()
        }
        drawPath(windshield, Brush.verticalGradient(0f to glassTop, 1f to glassBot, startY = windTopY, endY = windBotY))

        val roofTopY = windBotY
        val roofBotY = when {
            isPickup -> h * 0.57f
            isSuv || isHatch -> h * 0.69f
            else -> h * 0.62f
        }
        val roofTopHalf = midHalf * 0.68f
        val roofBotHalf = rearHalf * (if (isSuv || isHatch) 0.72f else 0.66f)
        val roofPath = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - roofTopHalf, roofTopY)
            lineTo(cx + roofTopHalf, roofTopY)
            lineTo(cx + roofBotHalf, roofBotY)
            lineTo(cx - roofBotHalf, roofBotY)
            close()
        }
        drawPath(
            roofPath,
            Brush.verticalGradient(0f to bodyLight, 1f to bodyBase, startY = roofTopY, endY = roofBotY),
        )

        // Side greenhouse glass strips
        for (side in floatArrayOf(-1f, 1f)) {
            val sideGlass = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx + side * (roofTopHalf + w * 0.008f), roofTopY + h * 0.01f)
                lineTo(cx + side * (midHalf * 0.88f), roofTopY + h * 0.03f)
                lineTo(cx + side * (rearHalf * 0.86f), roofBotY - h * 0.01f)
                lineTo(cx + side * (roofBotHalf + w * 0.008f), roofBotY)
                close()
            }
            drawPath(sideGlass, glassBot.copy(alpha = 0.88f))
        }

        // SUV roof rails
        if (isSuv) {
            for (side in floatArrayOf(-1f, 1f)) {
                drawLine(
                    color = Color(0xCCCFD6E0),
                    start = Offset(cx + side * roofTopHalf * 0.84f, roofTopY + h * 0.02f),
                    end = Offset(cx + side * roofBotHalf * 0.84f, roofBotY - h * 0.02f),
                    strokeWidth = w * 0.022f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
            }
        }

        // Rear window or Pickup cargo bed
        if (isPickup) {
            val cabGlassBot = roofBotY + h * 0.045f
            drawRect(glassBot, Offset(cx - roofBotHalf * 0.90f, roofBotY), androidx.compose.ui.geometry.Size(roofBotHalf * 1.80f, cabGlassBot - roofBotY))
            // Open dark truck bed behind double cab
            val bedTop = cabGlassBot + h * 0.015f
            val bedBot = deckY - h * 0.025f
            drawRoundRect(
                color = Color(0xFF1F242E),
                topLeft = Offset(cx - rearHalf * 0.78f, bedTop),
                size = androidx.compose.ui.geometry.Size(rearHalf * 1.56f, (bedBot - bedTop).coerceAtLeast(4f)),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
            )
        } else {
            val rearGlassBot = if (isSuv || isHatch) deckY - h * 0.015f else h * 0.715f
            val rearGlass = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx - roofBotHalf * 0.95f, roofBotY)
                lineTo(cx + roofBotHalf * 0.95f, roofBotY)
                lineTo(cx + rearHalf * 0.82f, rearGlassBot)
                quadraticTo(cx, rearGlassBot + h * 0.015f, cx - rearHalf * 0.82f, rearGlassBot)
                close()
            }
            drawPath(rearGlass, Brush.verticalGradient(0f to glassBot, 1f to glassTop, startY = roofBotY, endY = rearGlassBot))
        }

        // 7) Ruby red LED taillights along rear edge
        val lampY = deckY + rearFaceH * 0.14f
        val lampH = (rearFaceH * 0.34f).coerceAtLeast(h * 0.032f)
        val lampW = rearHalf * 0.44f
        for (side in floatArrayOf(-1f, 1f)) {
            val lx = if (side < 0) cx - rearHalf * 0.92f else cx + rearHalf * 0.92f - lampW
            drawRoundRect(
                color = Color(0xFFE5192B),
                topLeft = Offset(lx, lampY),
                size = androidx.compose.ui.geometry.Size(lampW, lampH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
            )
            // Subtle taillight glow halo
            val glowC = Offset(lx + lampW * 0.5f, lampY + lampH * 0.5f)
            drawCircle(
                Brush.radialGradient(0f to Color(0x70FF2233), 1f to Color.Transparent, center = glowC, radius = lampW * 0.85f),
                lampW * 0.85f,
                glowC,
            )
        }
        // Full-width LED light bar for Honda HR-V
        if (carModel == CarModel.HONDA_HRV) {
            drawLine(
                color = Color(0xFFE5192B),
                start = Offset(cx - rearHalf * 0.82f, lampY + lampH * 0.45f),
                end = Offset(cx + rearHalf * 0.82f, lampY + lampH * 0.45f),
                strokeWidth = lampH * 0.45f,
            )
        }

        // 8) Crisp outer contour so white cars pop cleanly on daylight white/blue roads
        drawPath(bodyPath, outline.copy(alpha = 0.65f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f))
    }
}

/**
 * AMAP-inspired real-time atmospheric sky & horizon fog layered along the upper 36% of the
 * 77.5-degree tilted map. Syncs with the live solar phase (Dawn / Day / Sunset / Night) and
 * outside weather just like the left driving card, fading smoothly into the distant map horizon.
 */
@Composable
private fun HorizonSkyOverlay(
    phase: DayPhase,
    weather: SceneWeather,
    nightSky: NightSky,
    mapLight: Boolean,
    modifier: Modifier = Modifier,
) {
    val overcast = weather == SceneWeather.RAIN || weather == SceneWeather.STORM || weather == SceneWeather.FOG
    val (skyTop, skyMid, horizonMist) = when (phase) {
        DayPhase.DAWN -> if (overcast) {
            Triple(Color(0xFF475772), Color(0xFF9EA6B8), Color(0xFFDDE3EE))
        } else {
            Triple(Color(0xFF4A73B8), Color(0xFFF0B48C), Color(0xFFF8E5D4))
        }
        DayPhase.DAY -> when (weather) {
            SceneWeather.STORM -> Triple(Color(0xFF435066), Color(0xFF7B899E), Color(0xFFC5CFD9))
            SceneWeather.RAIN, SceneWeather.FOG -> Triple(Color(0xFF6B85A6), Color(0xFFA9BDD4), Color(0xFFDCE5EE))
            SceneWeather.CLOUDY -> Triple(Color(0xFF78AEE6), Color(0xFFC5DFF8), Color(0xFFE7EFF8))
            else -> Triple(Color(0xFF79BCEF), Color(0xFFCBE5FC), Color(0xFFEAF3FA))
        }
        DayPhase.SUNSET -> if (overcast) {
            Triple(Color(0xFF343E59), Color(0xFF7B6C7C), Color(0xFFBAC0CE))
        } else {
            Triple(Color(0xFF2E3F74), Color(0xFFE6835A), Color(0xFFF6C6A2))
        }
        DayPhase.NIGHT -> when {
            overcast -> Triple(Color(0xFF0A0F1D), Color(0xFF151E31), Color(0xFF1C263A))
            nightSky == NightSky.CITY_LIGHTS -> Triple(Color(0xFF070E20), Color(0xFF122342), Color(0xFF1D3254))
            else -> Triple(Color(0xFF050A18), Color(0xFF0E1B36), Color(0xFF162542))
        }
    }
    // Blend bottom mist smoothly toward the active map theme ground tone
    val mistBase = if (!mapLight && phase != DayPhase.NIGHT) horizonMist.copy(alpha = 0.72f) else horizonMist

    Canvas(modifier) {
        val w = size.width
        val h = size.height

        // 1) Main atmospheric sky -> horizon mist -> transparent fade into the 3D map
        drawRect(
            brush = Brush.verticalGradient(
                0.00f to skyTop,
                0.30f to skyMid,
                0.52f to mistBase.copy(alpha = 0.94f),
                0.74f to mistBase.copy(alpha = 0.42f),
                1.00f to Color.Transparent,
            ),
        )

        // 2) Subtle sun/sunset glow on the horizon or crisp twinkling stars at night
        when (phase) {
            DayPhase.DAWN, DayPhase.SUNSET -> if (!overcast) {
                val glowCenter = Offset(w * if (phase == DayPhase.DAWN) 0.72f else 0.28f, h * 0.44f)
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color(0x66FFE4B5),
                        0.55f to Color(0x28FFAE6B),
                        1f to Color.Transparent,
                        center = glowCenter,
                        radius = w * 0.26f,
                    ),
                    radius = w * 0.26f,
                    center = glowCenter,
                )
            }
            DayPhase.NIGHT -> if (!overcast) {
                val starAlpha = if (nightSky == NightSky.STARRY_SKY) 0.85f else 0.45f
                val stars = arrayOf(
                    0.08f to 0.14f, 0.17f to 0.26f, 0.25f to 0.10f, 0.34f to 0.22f,
                    0.44f to 0.12f, 0.53f to 0.25f, 0.62f to 0.09f, 0.71f to 0.20f,
                    0.80f to 0.13f, 0.89f to 0.24f, 0.94f to 0.11f, 0.13f to 0.07f,
                    0.39f to 0.31f, 0.67f to 0.29f, 0.84f to 0.30f,
                )
                for ((idx, pt) in stars.withIndex()) {
                    val radius = if (idx % 3 == 0) 2.2f else 1.4f
                    drawCircle(
                        color = Color.White.copy(alpha = starAlpha * if (idx % 2 == 0) 1f else 0.65f),
                        radius = radius,
                        center = Offset(w * pt.first, h * pt.second),
                    )
                }
            }
            DayPhase.DAY -> Unit
        }

        // 3) Soft wispy studio clouds along the upper horizon during daylight/dawn/sunset
        if (phase != DayPhase.NIGHT) {
            val cloudColor = when {
                weather == SceneWeather.STORM -> Color(0x5547556B)
                weather == SceneWeather.RAIN || weather == SceneWeather.FOG -> Color(0x66D6E0EC)
                phase == DayPhase.SUNSET -> Color(0x48FFD8BE)
                phase == DayPhase.DAWN -> Color(0x48FFF0E0)
                else -> Color(0x70FFFFFF)
            }
            val clouds = arrayOf(
                Triple(0.18f, 0.24f, 0.14f),
                Triple(0.52f, 0.18f, 0.18f),
                Triple(0.82f, 0.26f, 0.15f),
            )
            for ((cxF, cyF, rxF) in clouds) {
                val c = Offset(w * cxF, h * cyF)
                val rx = w * rxF
                val ry = h * 0.11f
                drawOval(
                    color = cloudColor,
                    topLeft = Offset(c.x - rx, c.y - ry),
                    size = androidx.compose.ui.geometry.Size(rx * 2f, ry * 2f),
                )
                drawOval(
                    color = cloudColor,
                    topLeft = Offset(c.x - rx * 0.55f, c.y - ry * 1.45f),
                    size = androidx.compose.ui.geometry.Size(rx * 1.1f, ry * 1.7f),
                )
            }
        }
    }
}
