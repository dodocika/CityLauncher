package app.carlauncher

import android.location.Location
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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

/** A picture of where the car is. Touches go to the card, which opens the real navigation app. */
@Composable
fun LiveMap(location: Location?, accent: Accent, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var drawn by remember { mutableStateOf(false) }
    var late by remember { mutableStateOf(false) }

    val view = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true) // a SurfaceView would ignore the card's rounded corners
            .compassEnabled(false).logoEnabled(false).attributionEnabled(false)
            .foregroundLoadColor(0xFF121317.toInt())
            .camera(CameraPosition.Builder().target(LatLng(13.5, 101.0)).zoom(4.5).build())
        MapView(context, options).apply {
            onCreate(null)
            addOnDidFinishRenderingMapListener { complete -> if (complete) drawn = true }
            getMapAsync {
                it.uiSettings.setAllGesturesEnabled(false)
                // our own copy of the style: right colours from the first frame, and nothing to wait for on a slow hotspot
                it.setStyle(Style.Builder().fromUri("asset://map.json"))
                map = it
            }
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); view.onDestroy() }
    }
    LaunchedEffect(Unit) { delay(8_000); late = true }
    LaunchedEffect(location, map) {
        val m = map ?: return@LaunchedEffect
        val l = location ?: return@LaunchedEffect
        val far = m.cameraPosition.zoom < 10
        val heading = if (l.hasBearing() && l.speed > 2f) l.bearing.toDouble() else m.cameraPosition.bearing
        val update = CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder().target(LatLng(l.latitude, l.longitude)).zoom(15.5).bearing(heading).build(),
        )
        if (far) m.moveCamera(update) else m.easeCamera(update, 700, false)
    }

    Box(modifier.background(Color(0xFF121317))) {
        AndroidView({ view }, Modifier.fillMaxSize())
        if (late && !drawn) {
            Txt(stringResource(R.string.map_offline), 28, Dim, Modifier.align(Alignment.TopCenter).padding(top = 60.dp))
        } else if (location != null) {
            Box(Modifier.align(Alignment.Center).size(96.dp).background(accent.color.copy(alpha = .28f), CircleShape), Alignment.Center) {
                Glyph(Icons.Arrow, null, 48, Color.White)
            }
        }
        Txt("© OpenStreetMap", 20, Dim, Modifier.align(Alignment.TopEnd).padding(14.dp))
    }
}
