package app.carlauncher

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun icon(name: String, path: String, filled: Boolean = false) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = addPathNodes(path),
        fill = if (filled) SolidColor(Color.White) else null,
        stroke = if (filled) null else SolidColor(Color.White),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()

object Icons {
    val Phone = icon("phone", "M6 3h3l1.5 5-2 1.5a12 12 0 0 0 6 6l1.5-2 5 1.5v3a2.500 2.500 0 0 1-2.700 2.500C10.500 20 4 13.500 3.500 5.700A2.500 2.500 0 0 1 6 3z")
    val Radio = icon("radio", "M5.500 8h13a2.500 2.500 0 0 1 2.500 2.500v7a2.500 2.500 0 0 1-2.500 2.500h-13A2.500 2.500 0 0 1 3 17.500v-7A2.500 2.500 0 0 1 5.500 8zM7 8l10-5M7 12h10M14 16h3M7.500 16a1 1 0 1 0 2 0a1 1 0 1 0-2 0")
    val Settings = icon("settings", "M4 7h8.800M17.200 7H20M4 17h2.800M11.200 17H20M12.800 7a2.200 2.200 0 1 0 4.400 0a2.200 2.200 0 1 0-4.400 0M6.800 17a2.200 2.200 0 1 0 4.400 0a2.200 2.200 0 1 0-4.400 0")
    val ScreenOff = icon("off", "M20 14.500A8.500 8.500 0 1 1 9.500 4 7 7 0 0 0 20 14.500z")
    val AllApps = icon("all", "M5.500 4h3A1.500 1.500 0 0 1 10 5.500v3A1.500 1.500 0 0 1 8.500 10h-3A1.500 1.500 0 0 1 4 8.500v-3A1.500 1.500 0 0 1 5.500 4zM15.500 4h3A1.500 1.500 0 0 1 20 5.500v3A1.500 1.500 0 0 1 18.500 10h-3A1.500 1.500 0 0 1 14 8.500v-3A1.500 1.500 0 0 1 15.500 4zM5.500 14h3a1.500 1.500 0 0 1 1.500 1.500v3A1.500 1.500 0 0 1 8.500 20h-3A1.500 1.500 0 0 1 4 18.500v-3A1.500 1.500 0 0 1 5.500 14zM15.500 14h3a1.500 1.500 0 0 1 1.500 1.500v3a1.500 1.500 0 0 1-1.500 1.500h-3a1.500 1.500 0 0 1-1.500-1.500v-3a1.500 1.500 0 0 1 1.500-1.500z")
    val Sun = icon("sun", "M7.800 12a4.200 4.200 0 1 0 8.400 0a4.200 4.200 0 1 0-8.400 0M12 3v1.800M12 19.200V21M3 12h1.800M19.200 12H21M5.600 5.600l1.300 1.300M17.100 17.100l1.300 1.300M5.600 18.400l1.300-1.300M17.100 6.900l1.300-1.300")
    private const val CLOUD = "M7 15.500a3.800 3.800 0 0 1-.300-7.600A5.500 5.500 0 0 1 17.200 8.600a3.500 3.500 0 0 1 .300 6.900z"
    val Cloud = icon("cloud", "M7 18.500a3.800 3.800 0 0 1-.300-7.600A5.500 5.500 0 0 1 17.200 11.600a3.500 3.500 0 0 1 .300 6.900z")
    val Rain = icon("rain", CLOUD + "M8.500 18.500l-1 2.500M12.500 18.500l-1 2.500M16.500 18.500l-1 2.500")
    val Storm = icon("storm", CLOUD + "M13 14l-2.500 4h3l-2 3.500")
    val Fog = icon("fog", CLOUD + "M5 18.500h14M8 21.500h8")
    val Snow = icon("snow", CLOUD + "M8 19.500h.01M12 19.500h.01M16 19.500h.01M10 22h.01M14 22h.01")
    val Camera360 = icon("camera360", "M11 6h2a2.500 2.500 0 0 1 2.500 2.500v7a2.500 2.500 0 0 1-2.500 2.500h-2a2.500 2.500 0 0 1-2.500-2.500v-7A2.500 2.500 0 0 1 11 6zM8.500 10h7M5 6a9.500 9.500 0 0 0 0 12M19 6a9.500 9.500 0 0 1 0 12")
    val Wifi = icon("wifi", "M2.500 9.500a13.500 13.500 0 0 1 19 0M5.700 13a9 9 0 0 1 12.600 0M8.900 16.300a4.500 4.500 0 0 1 6.200 0M12 19.700h.01")
    val Mobile = icon("mobile", "M5 20v-4M10 20v-8M15 20V8M20 20V4")
    val Offline = icon("offline", "M4 4l16 16M2.500 9.500a13.500 13.500 0 0 1 4-2.700M10.500 5.700a13.500 13.500 0 0 1 11 3.800M5.700 13a9 9 0 0 1 4.300-2.400M8.900 16.300a4.500 4.500 0 0 1 6.200 0M12 19.700h.01")
    val Bluetooth = icon("bluetooth", "M7 7.500l10 9-5 4.500V3l5 4.500-10 9")
    val YouTube = icon("youtube", "M6.500 5.500h11a4 4 0 0 1 4 4v5a4 4 0 0 1-4 4h-11a4 4 0 0 1-4-4v-5a4 4 0 0 1 4-4zM10.200 9.300v5.400l4.600-2.700z")
    val YouTubeMusic = icon("ytmusic", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M6.200 12a5.800 5.800 0 1 0 11.600 0a5.800 5.800 0 1 0-11.600 0M10.300 9.400v5.200l4.500-2.600z")
    val Spotify = icon("spotify", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M7.200 9.700c3.300-.9 6.700-.6 9.600.9M7.800 12.700c2.700-.7 5.400-.4 7.800.8M8.400 15.500c2.100-.5 4.100-.3 5.900.6")
    val PhoneLink = icon("phonelink", "M6 3h5a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM7.700 17.800h1.600M16 9.200a4 4 0 0 1 0 5.600M18.700 6.700a7.500 7.500 0 0 1 0 10.600")
    val Air = icon("air", "M3 8h10.500a2.800 2.800 0 1 0-2.700-3.500M3 12h15.500a2.800 2.800 0 1 1-2.700 3.500M3 16h7.500a2.400 2.400 0 1 1-2.300 3")
    val Route = icon("route", "M3.500 18.500a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0M15.500 5.500a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0M8.500 18.500H16a3.500 3.500 0 0 0 0-7H8a3 3 0 0 1 0-6h7.500")
    val Add = icon("add", "M12 5v14M5 12h14")
    val Minus = icon("minus", "M5 12h14")
    val Close = icon("close", "M6 6l12 12M18 6L6 18")
    val Note = icon("note", "M9 18V6l10-2v12M4 18a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0M14 16a2.500 2.500 0 1 0 5 0a2.500 2.500 0 1 0-5 0")
    val Arrow = icon("arrow", "M12 3l7 17-7-4-7 4z", filled = true)
    val Pin = icon("pin", "M12 2.5C8.4 2.5 5.5 5.4 5.5 9c0 4.9 6.5 12.5 6.5 12.5S18.5 13.9 18.5 9c0-3.6-2.9-6.5-6.5-6.5zM12 11.4a2.4 2.4 0 1 1 0-4.8 2.4 2.4 0 0 1 0 4.8z", filled = true)
    val Play = icon("play", "M7 4.500v15L19.500 12z", filled = true)
    val Pause = icon("pause", "M6.500 5h4v14h-4zM13.500 5h4v14h-4z", filled = true)
    val Previous = icon("previous", "M19 5v14L8.500 12zM5 5h2.500v14H5z", filled = true)
    val Next = icon("next", "M5 5v14l10.500-7zM16.500 5H19v14h-2.500z", filled = true)
    val Search = icon("search", "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13zM15.4 15.4L20.5 20.5")
    val TurnStraight = icon("turn_straight", "M12 20V5M7 10l5-5 5 5")
    val TurnLeft = icon("turn_left", "M17 20v-7a3 3 0 0 0-3-3H6M10 6l-4 4 4 4")
    val TurnRight = icon("turn_right", "M7 20v-7a3 3 0 0 1 3-3h8M14 6l4 4-4 4")
    val TurnUTurn = icon("turn_uturn", "M17 20V9a4 4 0 0 0-8 0v8M5 13l4 4 4-4")
    val TurnRoundabout = icon("turn_roundabout", "M12 20v-4M12 7a4.5 4.5 0 1 0 4.5 4.5M12 7V3M9 6l3-3 3 3")
    val RadarCamera = icon("radar_camera", "M4 8.5A2.5 2.5 0 0 1 6.5 6h2l1.4-2h4.2l1.4 2h2A2.5 2.5 0 0 1 20 8.5v8a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 16.5v-8zM12 9.2a3.3 3.3 0 1 0 0 6.6a3.3 3.3 0 1 0 0-6.6z")
}
