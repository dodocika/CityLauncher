package app.carlauncher.lite

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LitePalette(
    val dark: Boolean,
    val bg: Int,
    val card: Int,
    val tile: Int,
    val ink: Int,
    val dim: Int,
    val border: Int,
    val ripple: Int,
    val mapBtnFill: Int,
    val mapBtnBorder: Int,
    val mapBtnInk: Int,
)

val LiteDarkPalette = LitePalette(
    dark = true,
    bg = 0xFF08090B.toInt(),
    card = 0xFF15161A.toInt(),
    tile = 0xFF212329.toInt(),
    ink = 0xFFF3F3F5.toInt(),
    dim = 0xFFAAB0BC.toInt(),
    border = 0x1AFFFFFF,
    ripple = 0x2EFFFFFF,
    mapBtnFill = 0xEA0C0E12.toInt(),
    mapBtnBorder = 0x28FFFFFF,
    mapBtnInk = 0xFFF3F3F5.toInt(),
)

val LiteLightPalette = LitePalette(
    dark = false,
    bg = 0xFFE9EFF6.toInt(),
    card = 0xFFFFFFFF.toInt(),
    tile = 0xFFE2E8F0.toInt(),
    ink = 0xFF111827.toInt(),
    dim = 0xFF526074.toInt(),
    border = 0x1C0F172A,
    ripple = 0x1F0F172A,
    mapBtnFill = 0xECFFFFFF.toInt(),
    mapBtnBorder = 0x28000000,
    mapBtnInk = 0xFF1F242D.toInt(),
)

/**
 * Resolution-independent scaler anchored to a 1280x720 landscape car head unit.
 * Scales cleanly across 1024x600, 1280x720, 1280x800, 1920x1080, and 2000x1200 screens.
 */
class UiScale(val scale: Float) {
    fun px(designPx: Float): Int = (designPx * scale).toInt().coerceAtLeast(1)
    fun px(designPx: Int): Int = (designPx * scale).toInt().coerceAtLeast(1)
    fun px0(designPx: Int): Int = (designPx * scale).toInt()
    fun spPx(designPx: Float): Float = designPx * scale
}

val CONDENSED_BOLD: Typeface by lazy { Typeface.create("sans-serif-condensed", Typeface.BOLD) }
val SANS_MEDIUM: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

fun roundedDrawable(
    fillColor: Int,
    radiusPx: Float,
    strokeWidthPx: Int = 0,
    strokeColor: Int = Color.TRANSPARENT,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = radiusPx
    setColor(fillColor)
    if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
}

fun rippleRounded(
    fillColor: Int,
    rippleColor: Int,
    radiusPx: Float,
    strokeWidthPx: Int = 0,
    strokeColor: Int = Color.TRANSPARENT,
): Drawable {
    val content = roundedDrawable(fillColor, radiusPx, strokeWidthPx, strokeColor)
    val mask = roundedDrawable(Color.WHITE, radiusPx)
    return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
}

fun View.clipRounded(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
        }
    }
    clipToOutline = true
}

fun makeText(
    context: Context,
    text: String = "",
    sizePx: Float,
    color: Int,
    bold: Boolean = false,
    condensed: Boolean = false,
    maxLines: Int = 1,
): TextView = TextView(context).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx)
    setTextColor(color)
    this.maxLines = maxLines
    ellipsize = android.text.TextUtils.TruncateAt.END
    includeFontPadding = false
    typeface = when {
        condensed -> CONDENSED_BOLD
        bold -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        else -> SANS_MEDIUM
    }
}

fun makeIcon(context: Context, drawable: Drawable, sizePx: Int): ImageView = ImageView(context).apply {
    setImageDrawable(drawable)
    scaleType = ImageView.ScaleType.FIT_CENTER
    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
}

fun makePillButton(
    context: Context,
    label: String,
    u: UiScale,
    fillColor: Int,
    textColor: Int,
    rippleColor: Int,
    strokeWidthPx: Int = 0,
    strokeColor: Int = Color.TRANSPARENT,
    onClick: () -> Unit,
): TextView = makeText(context, label, u.spPx(18f), textColor, bold = true).apply {
    gravity = Gravity.CENTER
    setPadding(u.px(20), u.px(12), u.px(20), u.px(12))
    background = rippleRounded(fillColor, rippleColor, u.px(14).toFloat(), strokeWidthPx, strokeColor)
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

/** Compact Thai (Buddhist Era) or English date label for the dashboard clock header. */
fun formatLiteDate(date: Date, locale: Locale): String {
    return if (locale.language == "th") {
        val cal = java.util.Calendar.getInstance().apply { time = date }
        val dayName = SimpleDateFormat("EEE", locale).format(date)
        val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
        val month = SimpleDateFormat("MMM", locale).format(date)
        val yearBe = cal.get(java.util.Calendar.YEAR) + 543
        "$dayName $day $month $yearBe"
    } else {
        SimpleDateFormat("EEE, d MMM yyyy", locale).format(date)
    }
}

/** Lightweight rainbow hue picker bar for selecting a custom accent color. */
class LiteHueBar(context: Context, private val u: UiScale, private val onHueSelected: (Int) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private var shaderBuilt = false
    private var dragFrac: Float? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            val colors = intArrayOf(
                0xFFFF3B30.toInt(), 0xFFFF9500.toInt(), 0xFFFFCC00.toInt(),
                0xFF34C759.toInt(), 0xFF00C7BE.toInt(), 0xFF007AFF.toInt(),
                0xFF5856D6.toInt(), 0xFFFF2D55.toInt(), 0xFFFF3B30.toInt(),
            )
            paint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
            shaderBuilt = true
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!shaderBuilt) return
        val r = u.px(12).toFloat()
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        dragFrac?.let { frac ->
            val cx = (frac * width).coerceIn(height * 0.45f, width - height * 0.45f)
            val cy = height * 0.5f
            val tr = height * 0.42f
            thumbFill.color = Color.HSVToColor(floatArrayOf(frac * 360f, 0.82f, 1f))
            thumbStroke.strokeWidth = u.px(3).toFloat()
            canvas.drawCircle(cx, cy, tr, thumbFill)
            canvas.drawCircle(cx, cy, tr, thumbStroke)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val frac = (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragFrac = frac
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                dragFrac = frac
                invalidate()
                onHueSelected(Color.HSVToColor(floatArrayOf(frac * 360f, 0.82f, 1f)))
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragFrac = null
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
