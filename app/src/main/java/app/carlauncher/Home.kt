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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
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
    val openPlayer: () -> Unit,
    val openSlot: (Slot) -> Unit,
    val changeSlot: (Slot) -> Unit,
    val screenOff: () -> Unit,
    val allApps: () -> Unit,
    val settings: () -> Unit,
    val trips: () -> Unit,
    val newTrip: () -> Unit,
)

/**
 * Right-hand drive: the driver sits at the right edge of the screen, so what is read or pressed on the move is there
 * (speed, clock, 360 camera, radio, phone). The car is decoration and takes the middle.
 */
@Composable
fun Home(accent: Accent, drive: Drive, media: Media, status: Status, air: Air, trip: Trip?, barShown: Boolean, slots: Map<String, AppEntry?>, repicked: Set<String>, act: HomeActions) {
    val top = if (barShown) 8.dp else 44.dp // without the bar the cards need their own margin from the screen edge
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.align(Alignment.BottomStart).padding(start = 690.dp, bottom = 310.dp).width(860.dp).aspectRatio(1680f / 950f)) {
            Image(painterResource(R.drawable.car_body), null, Modifier.fillMaxSize())
            Image(painterResource(R.drawable.car_accent), null, Modifier.fillMaxSize(), colorFilter = ColorFilter.tint(accent.color))
        }
        Column(Modifier.padding(start = 48.dp, top = top, bottom = 260.dp).width(620.dp).fillMaxHeight(), Arrangement.spacedBy(24.dp)) {
            MapPanel(drive, accent, act.openMaps, Modifier.weight(1f))
            Music(media, accent, act)
        }
        Row(Modifier.padding(start = 692.dp, top = top), Arrangement.spacedBy(16.dp)) {
            AirCard(air.nearest)
            TripCard(trip, act)
        }
        Clock(drive.weather, status, barShown, Modifier.align(Alignment.TopEnd).padding(top = top, end = 64.dp))
        Speed(drive, act.allowLocation, Modifier.align(Alignment.BottomEnd).padding(end = 64.dp, bottom = 292.dp))
        Bar(slots, repicked, act, Modifier.align(Alignment.BottomCenter).padding(start = 48.dp, end = 48.dp, bottom = 44.dp))
    }
}

/** Dark studio: coloured haze behind the car and on the floor, and a shadow under it. */
fun Modifier.studio(accent: Color) = drawBehind {
    fun haze(fromBottom: Int, w: Int, h: Int, c: Color, solid: Float = 0f) {
        val center = Offset(1120.dp.toPx(), size.height - fromBottom.dp.toPx())
        val r = w.dp.toPx() / 2
        withTransform({ scale(1f, h / w.toFloat(), center) }) {
            drawCircle(Brush.radialGradient(0f to c, solid to c, 1f to Color.Transparent, center = center, radius = r), r, center)
        }
    }
    haze(560, 1700, 860, accent.copy(alpha = .28f))
    haze(345, 1500, 320, accent.copy(alpha = .28f))
    haze(350, 960, 130, Color.Black, solid = .35f)
}

@Composable
private fun Clock(weather: Weather?, status: Status, barShown: Boolean, modifier: Modifier) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(60_000 - System.currentTimeMillis() % 60_000) } }
    val locale = LocalConfiguration.current.locales[0]
    Column(modifier, horizontalAlignment = Alignment.End) {
        // the bar has a clock and these icons of its own
        if (!barShown) Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (status.bluetooth) Glyph(Icons.Bluetooth, stringResource(R.string.bluetooth_on), 44, Dim)
            when (status.net) {
                Net.WIFI -> Glyph(Icons.Wifi, stringResource(R.string.net_wifi), 48, Dim)
                Net.MOBILE -> Glyph(Icons.Mobile, stringResource(R.string.net_mobile), 44, Dim)
                Net.NONE -> Glyph(Icons.Offline, stringResource(R.string.net_none), 48, Dim)
            }
            Txt(SimpleDateFormat("HH:mm", locale).format(now), 88, bold = true, modifier = Modifier.padding(start = 8.dp))
        }
        Txt(SimpleDateFormat("EEE d MMM", locale).format(now), 36, Dim)
        if (weather != null) Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Glyph(weather.icon, stringResource(weather.textRes), 52)
            Txt("${weather.celsius}°", 42)
        }
    }
}

@Composable
private fun InfoCard(icon: ImageVector, title: String, footer: String?, modifier: Modifier = Modifier, value: @Composable RowScope.() -> Unit) =
    Column(Modifier.size(420.dp, 264.dp).card().then(modifier).padding(horizontal = 32.dp, vertical = 24.dp), Arrangement.SpaceBetween) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { Glyph(icon, null, 44, Dim); Txt(title, 32, Dim) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = value)
        Txt(footer.orEmpty(), 30, Dim) // kept when empty, so nothing moves once the first reading arrives
    }

@Composable
private fun Big(text: String) = BasicText(text, style = TextStyle(color = Ink, fontSize = 104.sp, lineHeight = 104.sp, fontFamily = Digits))

@Composable
private fun AirCard(nearest: Pair<Station, Double>?) {
    if (nearest == null) return InfoCard(Icons.Air, stringResource(R.string.air), null) { Big("–") }
    val (station, km) = nearest
    val (level, color) = airLevel(station.pm25)
    // a far-away station says little about the air here, so then the distance is part of the reading
    val footer = if (km > 15) "${station.time} · ${km.toInt()} ${stringResource(R.string.km)}" else station.time
    InfoCard(Icons.Air, stringResource(R.string.air), footer) {
        Big("${station.pm25.roundToInt()}")
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(24.dp).background(color, CircleShape))
        Txt(stringResource(level), 34, bold = true, modifier = Modifier.padding(start = 12.dp))
    }
}

/** Tap for the history, hold to start counting anew. */
@Composable
private fun TripCard(trip: Trip?, act: HomeActions) {
    val press = Modifier.tap(40, stringResource(R.string.history), act.newTrip, act.trips)
    if (trip == null) return InfoCard(Icons.Route, stringResource(R.string.trip), null, press) { Big("0.0"); Txt(stringResource(R.string.km), 34, Dim, Modifier.padding(start = 14.dp)) }
    val over = System.currentTimeMillis() - trip.end > TRIP_BREAK_MS
    val footer = "${durationText(trip.end - trip.start)} · ${stringResource(R.string.trip_average, trip.averageKmh.roundToInt())}"
    InfoCard(Icons.Route, stringResource(if (over) R.string.trip_last else R.string.trip), footer, press) { Big(kmText(trip.meters)); Txt(stringResource(R.string.km), 34, Dim, Modifier.padding(start = 14.dp)) }
}

@Composable
private fun Speed(drive: Drive, allow: () -> Unit, modifier: Modifier) {
    val l = drive.location
    // re-check while parked in a tunnel or garage, when no new fixes arrive
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    val kmh = remember(l, tick) { l?.let { speedKmh(it.speed, it.hasSpeed(), ageMs(it)) } }
    Column(modifier, horizontalAlignment = Alignment.End) {
        if (kmh != null) BasicText(kmh.toString(), style = TextStyle(color = Ink, fontSize = 240.sp, lineHeight = 220.sp, fontFamily = Digits))
        when {
            !drive.ready -> Pill(stringResource(R.string.gps_off), onClick = allow)
            kmh == null -> Txt(stringResource(R.string.gps_wait), 32, Dim)
            else -> Txt(stringResource(R.string.kmh), 40, Dim)
        }
    }
}

@Composable
private fun MapPanel(drive: Drive, accent: Accent, open: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxWidth().card()) {
        LiveMap(drive.location, accent, Modifier.fillMaxSize())
        Row(
            Modifier.align(Alignment.BottomStart).padding(24.dp).height(104.dp).card(32, Color(0xEB0C0D10)).border(2.dp, Color(0x24FFFFFF), RoundedCornerShape(32.dp)).padding(start = 32.dp, end = 40.dp),
            Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
        ) {
            Glyph(Icons.Arrow, null, 48, accent.color)
            Txt(stringResource(R.string.open_maps), 38, bold = true)
        }
        Box(Modifier.fillMaxSize().tap(40, stringResource(R.string.open_maps), onClick = open))
    }
}

@Composable
private fun Music(media: Media, accent: Accent, act: HomeActions) {
    val now = media.now
    val title = when { !media.hasAccess -> stringResource(R.string.music_access); now == null -> stringResource(R.string.music_none); else -> now.title ?: stringResource(R.string.music_playing) }
    val sub = when { !media.hasAccess -> stringResource(R.string.music_access_sub); now == null -> stringResource(R.string.music_none_sub); else -> now.artist }
    Column(Modifier.fillMaxWidth().card().padding(32.dp), Arrangement.spacedBy(24.dp)) {
        Row(
            Modifier.fillMaxWidth().tap { if (media.hasAccess) act.openPlayer() else act.allowMusic() },
            Arrangement.spacedBy(28.dp), Alignment.CenterVertically,
        ) {
            val art = Modifier.size(132.dp).clip(RoundedCornerShape(24.dp))
            if (now?.art != null) Image(now.art, null, art, contentScale = ContentScale.Crop)
            else Box(art.background(Brush.linearGradient(listOf(accent.color, Color(0xFF24262D)))), Alignment.Center) { Glyph(Icons.Note, null, 60, Color.White) }
            Column(Modifier.weight(1f)) {
                Txt(title, 44, bold = true)
                Txt(sub, 34, Dim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val playing = now?.playing == true
            Key(Icons.Previous, R.string.previous, Tile, Ink) { media.previous() }
            Key(if (playing) Icons.Pause else Icons.Play, if (playing) R.string.pause else R.string.play, accent.color, accent.on, 1.35f) { media.toggle() }
            Key(Icons.Next, R.string.next, Tile, Ink) { media.next() }
        }
    }
}

@Composable
private fun RowScope.Key(icon: ImageVector, label: Int, fill: Color, ink: Color, weight: Float = 1f, onClick: () -> Unit) =
    Box(Modifier.weight(weight).height(112.dp).card(30, fill).tap(30, onClick = onClick), Alignment.Center) {
        Glyph(icon, stringResource(label), 56, ink)
    }

@Composable
private fun Bar(slots: Map<String, AppEntry?>, repicked: Set<String>, act: HomeActions, modifier: Modifier) {
    Row(modifier.fillMaxWidth().height(192.dp), Arrangement.spacedBy(16.dp)) {
        val cell = Modifier.weight(1f).fillMaxHeight()
        @Composable fun slot(s: Slot, glyph: ImageVector, fill: Color = CardFill) {
            // A button the user pointed at another app takes that app's name. An app button takes its icon too;
            // phone, radio and camera keep their sign, whichever app does the job.
            val own = slots[s.id]?.takeIf { s.id in repicked }
            BarTile(own?.label ?: s.name ?: stringResource(s.nameRes), glyph, own.takeIf { s.name != null }, cell, fill, { act.changeSlot(s) }) { act.openSlot(s) }
        }
        // holding it goes straight to Settings, also reachable if a system bar should cover the top of the screen
        BarTile(stringResource(R.string.all_apps), Icons.AllApps, null, cell, onLong = act.settings, onClick = act.allApps)
        slot(YOUTUBE, Icons.YouTube)
        slot(SPOTIFY, Icons.Spotify)
        slot(PHONE_LINK, Icons.PhoneLink)
        BarTile(stringResource(R.string.screen_off), Icons.ScreenOff, null, cell, onClick = act.screenOff)
        slot(PHONE, Icons.Phone)
        slot(RADIO, Icons.Radio)
        slot(CAMERA_360, Icons.Camera360, Tile)
    }
}
