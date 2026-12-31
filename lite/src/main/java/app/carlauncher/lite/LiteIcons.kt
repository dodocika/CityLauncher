package app.carlauncher.lite

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser

/** Zero-bitmap vector icon drawable parsed once from clean 24x24 SVG path data. */
class LiteVectorDrawable(
    pathData: String,
    private val filled: Boolean = false,
    color: Int = Color.WHITE,
) : Drawable() {
    private val rawPath: Path = PathParser.createPathFromPathData(pathData) ?: Path()
    private val scaledPath = Path()
    private val matrix = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (filled) {
            style = Paint.Style.FILL
        } else {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    }

    fun setIconColor(color: Int) {
        if (paint.color != color) {
            paint.color = color
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h) / 24f
        val dx = b.left + (w - 24f * s) * 0.5f
        val dy = b.top + (h - 24f * s) * 0.5f
        matrix.reset()
        matrix.postScale(s, s)
        matrix.postTranslate(dx, dy)
        rawPath.transform(matrix, scaledPath)
        if (!filled) paint.strokeWidth = 1.9f * s
        canvas.drawPath(scaledPath, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

object LiteIcons {
    private const val CLOUD_BASE = "M7 15.5a3.8 3.8 0 0 1-.3-7.6A5.5 5.5 0 0 1 17.2 8.6a3.5 3.5 0 0 1 .3 6.9z"

    const val PHONE = "M6 3h3l1.5 5-2 1.5a12 12 0 0 0 6 6l1.5-2 5 1.5v3a2.5 2.5 0 0 1-2.7 2.5C10.5 20 4 13.5 3.5 5.7A2.5 2.5 0 0 1 6 3z"
    const val RADIO = "M5.5 8h13a2.5 2.5 0 0 1 2.5 2.5v7a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5v-7A2.5 2.5 0 0 1 5.5 8zM7 8l10-5M7 12h10M14 16h3M7.5 16a1 1 0 1 0 2 0a1 1 0 1 0-2 0"
    const val SETTINGS = "M4 7h8.8M17.2 7H20M4 17h2.8M11.2 17H20M12.8 7a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0M6.8 17a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0"
    const val SCREEN_OFF = "M20 14.5A8.5 8.5 0 1 1 9.5 4 7 7 0 0 0 20 14.5z"
    const val ALL_APPS = "M5.5 4h3A1.5 1.5 0 0 1 10 5.5v3A1.5 1.5 0 0 1 8.5 10h-3A1.5 1.5 0 0 1 4 8.5v-3A1.5 1.5 0 0 1 5.5 4zM15.5 4h3A1.5 1.5 0 0 1 20 5.5v3A1.5 1.5 0 0 1 18.5 10h-3A1.5 1.5 0 0 1 14 8.5v-3A1.5 1.5 0 0 1 15.5 4zM5.5 14h3a1.5 1.5 0 0 1 1.5 1.5v3A1.5 1.5 0 0 1 8.5 20h-3A1.5 1.5 0 0 1 4 18.5v-3A1.5 1.5 0 0 1 5.5 14zM15.5 14h3a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1-1.5 1.5h-3a1.5 1.5 0 0 1-1.5-1.5v-3a1.5 1.5 0 0 1 1.5-1.5z"
    const val SUN = "M7.8 12a4.2 4.2 0 1 0 8.4 0a4.2 4.2 0 1 0-8.4 0M12 3v1.8M12 19.2V21M3 12h1.8M19.2 12H21M5.6 5.6l1.3 1.3M17.1 17.1l1.3 1.3M5.6 18.4l1.3-1.3M17.1 6.9l1.3-1.3"
    const val CLOUD = "M7 18.5a3.8 3.8 0 0 1-.3-7.6A5.5 5.5 0 0 1 17.2 11.6a3.5 3.5 0 0 1 .3 6.9z"
    const val RAIN = CLOUD_BASE + "M8.5 18.5l-1 2.5M12.5 18.5l-1 2.5M16.5 18.5l-1 2.5"
    const val STORM = CLOUD_BASE + "M13 14l-2.5 4h3l-2 3.5"
    const val FOG = CLOUD_BASE + "M5 18.5h14M8 21.5h8"
    const val SNOW = CLOUD_BASE + "M8 19.5h.01M12 19.5h.01M16 19.5h.01M10 22h.01M14 22h.01"
    const val CAMERA_360 = "M11 6h2a2.5 2.5 0 0 1 2.5 2.5v7a2.5 2.5 0 0 1-2.5 2.5h-2a2.5 2.5 0 0 1-2.5-2.5v-7A2.5 2.5 0 0 1 11 6zM8.5 10h7M5 6a9.5 9.5 0 0 0 0 12M19 6a9.5 9.5 0 0 1 0 12"
    const val WIFI = "M2.5 9.5a13.5 13.5 0 0 1 19 0M5.7 13a9 9 0 0 1 12.6 0M8.9 16.3a4.5 4.5 0 0 1 6.2 0M12 19.7h.01"
    const val MOBILE = "M5 20v-4M10 20v-8M15 20V8M20 20V4"
    const val OFFLINE = "M4 4l16 16M2.5 9.5a13.5 13.5 0 0 1 4-2.7M10.5 5.7a13.5 13.5 0 0 1 11 3.8M5.7 13a9 9 0 0 1 4.3-2.4M8.9 16.3a4.5 4.5 0 0 1 6.2 0M12 19.7h.01"
    const val BLUETOOTH = "M7 7.5l10 9-5 4.5V3l5 4.5-10 9"
    const val YOUTUBE = "M6.5 5.5h11a4 4 0 0 1 4 4v5a4 4 0 0 1-4 4h-11a4 4 0 0 1-4-4v-5a4 4 0 0 1 4-4zM10.2 9.3v5.4l4.6-2.7z"
    const val YT_MUSIC = "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M6.2 12a5.8 5.8 0 1 0 11.6 0a5.8 5.8 0 1 0-11.6 0M10.3 9.4v5.2l4.5-2.6z"
    const val PHONE_LINK = "M6 3h5a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM7.7 17.8h1.6M16 9.2a4 4 0 0 1 0 5.6M18.7 6.7a7.5 7.5 0 0 1 0 10.6"
    const val ROUTE = "M3.5 18.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0M15.5 5.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0M8.5 18.5H16a3.5 3.5 0 0 0 0-7H8a3 3 0 0 1 0-6h7.5"
    const val ADD = "M12 5v14M5 12h14"
    const val MINUS = "M5 12h14"
    const val CLOSE = "M6 6l12 12M18 6L6 18"
    const val ARROW = "M12 3l7 17-7-4-7 4z"
    const val PIN = "M12 2.5C8.4 2.5 5.5 5.4 5.5 9c0 4.9 6.5 12.5 6.5 12.5S18.5 13.9 18.5 9c0-3.6-2.9-6.5-6.5-6.5zM12 11.4a2.4 2.4 0 1 1 0-4.8 2.4 2.4 0 0 1 0 4.8z"
    const val PLAY = "M7 4.5v15L19.5 12z"
    const val PAUSE = "M6.5 5h4v14h-4zM13.5 5h4v14h-4z"
    const val PREVIOUS = "M19 5v14L8.5 12zM5 5h2.5v14H5z"
    const val NEXT = "M5 5v14l10.5-7zM16.5 5H19v14h-2.5z"
    const val TURN_STRAIGHT = "M12 20V5M7 10l5-5 5 5"
    const val TURN_LEFT = "M17 20v-7a3 3 0 0 0-3-3H6M10 6l-4 4 4 4"
    const val TURN_RIGHT = "M7 20v-7a3 3 0 0 1 3-3h8M14 6l4 4-4 4"
    const val TURN_UTURN = "M17 20V9a4 4 0 0 0-8 0v8M5 13l4 4 4-4"
    const val TURN_ROUNDABOUT = "M12 20v-4M12 7a4.5 4.5 0 1 0 4.5 4.5M12 7V3M9 6l3-3 3 3"
    const val RADAR_CAMERA = "M4 8.5A2.5 2.5 0 0 1 6.5 6h2l1.4-2h4.2l1.4 2h2A2.5 2.5 0 0 1 20 8.5v8a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 16.5v-8zM12 9.2a3.3 3.3 0 1 0 0 6.6a3.3 3.3 0 1 0 0-6.6z"

    fun weatherDrawable(key: String, color: Int): LiteVectorDrawable = when (key) {
        "sun" -> LiteVectorDrawable(SUN, false, color)
        "moon" -> LiteVectorDrawable(SCREEN_OFF, false, color)
        "fog" -> LiteVectorDrawable(FOG, false, color)
        "rain" -> LiteVectorDrawable(RAIN, false, color)
        "storm" -> LiteVectorDrawable(STORM, false, color)
        "snow" -> LiteVectorDrawable(SNOW, false, color)
        else -> LiteVectorDrawable(CLOUD, false, color)
    }

    fun turnDrawable(dir: LiteTurnDir, color: Int): LiteVectorDrawable = when (dir) {
        LiteTurnDir.LEFT -> LiteVectorDrawable(TURN_LEFT, false, color)
        LiteTurnDir.RIGHT -> LiteVectorDrawable(TURN_RIGHT, false, color)
        LiteTurnDir.UTURN -> LiteVectorDrawable(TURN_UTURN, false, color)
        LiteTurnDir.ROUNDABOUT -> LiteVectorDrawable(TURN_ROUNDABOUT, false, color)
        LiteTurnDir.STRAIGHT -> LiteVectorDrawable(TURN_STRAIGHT, false, color)
        LiteTurnDir.UNKNOWN -> LiteVectorDrawable(ARROW, true, color)
    }
}
