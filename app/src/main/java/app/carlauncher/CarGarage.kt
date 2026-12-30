package app.carlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class CarBrand(val id: String, val label: String) {
    HONDA("honda", "Honda"),
    TOYOTA("toyota", "Toyota");
}

data class WheelSpec(
    val rearCx: Float, val rearCy: Float, val rearRx: Float, val rearRy: Float,
    val frontCx: Float, val frontCy: Float, val frontRx: Float, val frontRy: Float,
)

enum class CarModel(
    val id: String,
    val brand: CarBrand,
    val modelName: String,
    @DrawableRes val rearRes: Int,
    @DrawableRes val rearMaskRes: Int,
    @DrawableRes val frontRes: Int?,
    @DrawableRes val frontMaskRes: Int?,
    val wheels: WheelSpec?,
) {
    HONDA_CITY(
        id = "city",
        brand = CarBrand.HONDA,
        modelName = "City",
        rearRes = R.drawable.car_city_rear,
        rearMaskRes = R.drawable.car_city_rear_mask,
        frontRes = R.drawable.car_city_front,
        frontMaskRes = R.drawable.car_city_front_mask,
        wheels = WheelSpec(0.062f, 0.668f, 0.024f, 0.120f, 0.364f, 0.771f, 0.034f, 0.136f),
    ),
    HONDA_CIVIC(
        id = "civic",
        brand = CarBrand.HONDA,
        modelName = "Civic",
        rearRes = R.drawable.car_civic_rear,
        rearMaskRes = R.drawable.car_civic_rear_mask,
        frontRes = R.drawable.car_civic_front,
        frontMaskRes = R.drawable.car_civic_front_mask,
        wheels = WheelSpec(0.060f, 0.660f, 0.024f, 0.118f, 0.366f, 0.768f, 0.035f, 0.138f),
    ),
    HONDA_JAZZ(
        id = "jazz",
        brand = CarBrand.HONDA,
        modelName = "Jazz",
        rearRes = R.drawable.car_jazz_rear,
        rearMaskRes = R.drawable.car_jazz_rear_mask,
        frontRes = R.drawable.car_jazz_front,
        frontMaskRes = R.drawable.car_jazz_front_mask,
        wheels = WheelSpec(0.062f, 0.682f, 0.024f, 0.118f, 0.374f, 0.784f, 0.034f, 0.134f),
    ),
    HONDA_HRV(
        id = "hrv",
        brand = CarBrand.HONDA,
        modelName = "HR-V",
        rearRes = R.drawable.car_hrv_rear,
        rearMaskRes = R.drawable.car_hrv_rear_mask,
        frontRes = R.drawable.car_hrv_front,
        frontMaskRes = R.drawable.car_hrv_front_mask,
        wheels = WheelSpec(0.060f, 0.680f, 0.025f, 0.122f, 0.376f, 0.782f, 0.036f, 0.138f),
    ),
    TOYOTA_YARIS_ATIV(
        id = "yaris_ativ",
        brand = CarBrand.TOYOTA,
        modelName = "Yaris Ativ",
        rearRes = R.drawable.car_yaris_ativ_rear,
        rearMaskRes = R.drawable.car_yaris_ativ_rear_mask,
        frontRes = R.drawable.car_yaris_ativ_front,
        frontMaskRes = R.drawable.car_yaris_ativ_front_mask,
        wheels = WheelSpec(0.062f, 0.672f, 0.024f, 0.118f, 0.366f, 0.774f, 0.035f, 0.136f),
    ),
    TOYOTA_ALTIS(
        id = "altis",
        brand = CarBrand.TOYOTA,
        modelName = "Corolla Altis",
        rearRes = R.drawable.car_altis_rear,
        rearMaskRes = R.drawable.car_altis_rear_mask,
        frontRes = R.drawable.car_altis_front,
        frontMaskRes = R.drawable.car_altis_front_mask,
        wheels = WheelSpec(0.060f, 0.668f, 0.024f, 0.118f, 0.368f, 0.774f, 0.035f, 0.136f),
    ),
    TOYOTA_FORTUNER(
        id = "fortuner",
        brand = CarBrand.TOYOTA,
        modelName = "Fortuner",
        rearRes = R.drawable.car_fortuner_rear,
        rearMaskRes = R.drawable.car_fortuner_rear_mask,
        frontRes = null,
        frontMaskRes = null,
        wheels = null,
    ),
    TOYOTA_REVO(
        id = "revo",
        brand = CarBrand.TOYOTA,
        modelName = "Hilux Revo",
        rearRes = R.drawable.car_revo_rear,
        rearMaskRes = R.drawable.car_revo_rear_mask,
        frontRes = R.drawable.car_revo_front,
        frontMaskRes = R.drawable.car_revo_front_mask,
        wheels = WheelSpec(0.074f, 0.714f, 0.026f, 0.118f, 0.390f, 0.790f, 0.038f, 0.142f),
    );

    val fullName: String get() = "${brand.label} $modelName"

    companion object {
        fun fromId(id: String?): CarModel = entries.firstOrNull { it.id == id } ?: HONDA_CITY
        fun byBrand(brand: CarBrand): List<CarModel> = entries.filter { it.brand == brand }
    }
}

enum class CarPaint(
    val id: String,
    @StringRes val nameRes: Int,
    val swatch: Color,
    /** RGB hex to paint body panels, or null to keep the untouched Pearl White studio illustration. */
    val paintRgb: Int?,
) {
    WHITE("white", R.string.car_color_white, Color(0xFFF3F5F8), null),
    SILVER("silver", R.string.car_color_silver, Color(0xFFB8C0CC), 0xB8C0CC),
    GRAY("gray", R.string.car_color_gray, Color(0xFF6B7380), 0x6B7380),
    BLACK("black", R.string.car_color_black, Color(0xFF22262E), 0x22262E),
    RED("red", R.string.car_color_red, Color(0xFFD61E2A), 0xD61E2A),
    BLUE("blue", R.string.car_color_blue, Color(0xFF1C66E0), 0x1C66E0),
    BRONZE("bronze", R.string.car_color_bronze, Color(0xFF8C6239), 0x8C6239),
    YELLOW("yellow", R.string.car_color_yellow, Color(0xFFE8B41A), 0xE8B41A);

    companion object {
        fun fromId(id: String?): CarPaint = entries.firstOrNull { it.id == id } ?: WHITE
    }
}

/**
 * Pure-Kotlin metallic showroom car-paint shader: repaints only pixels inside [maskPixels]
 * while preserving studio shading, dark tinted glass, ruby taillights, chrome emblems, and tires.
 */
fun recolorCarPixels(pixels: IntArray, maskPixels: IntArray, paintRgb: Int) {
    val tr = ((paintRgb ushr 16) and 0xFF) / 255f
    val tg = ((paintRgb ushr 8) and 0xFF) / 255f
    val tb = (paintRgb and 0xFF) / 255f
    val targetLum = 0.299f * tr + 0.587f * tg + 0.114f * tb
    val specBoost = if (targetLum < 0.35f) 0.42f else 0.28f

    val count = min(pixels.size, maskPixels.size)
    for (i in 0 until count) {
        val m = maskPixels[i] and 0xFF // grayscale mask channel
        if (m == 0) continue
        val px = pixels[i]
        val a = (px ushr 24) and 0xFF
        if (a == 0) continue

        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF
        val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        val shade = (lum / 0.90f).coerceIn(0.18f, 1.12f)
        val specRaw = max(0f, (lum - 0.88f) / 0.12f)
        val spec = specRaw * specRaw * specBoost

        val nr = min(1f, tr * shade + spec)
        val ng = min(1f, tg * shade + spec)
        val nb = min(1f, tb * shade + spec)

        val t = m / 255f
        val inv = 1f - t
        val fr = ((r / 255f * inv + nr * t) * 255f).roundToInt().coerceIn(0, 255)
        val fg = ((g / 255f * inv + ng * t) * 255f).roundToInt().coerceIn(0, 255)
        val fb = ((b / 255f * inv + nb * t) * 255f).roundToInt().coerceIn(0, 255)
        pixels[i] = (a shl 24) or (fr shl 16) or (fg shl 8) or fb
    }
}

/** Small in-memory LRU cache of painted car bitmaps so Home, Map, and Garage render at 60 FPS with zero flicker. */
private object CarPaintCache {
    private val map = object : LinkedHashMap<Pair<Int, String>, ImageBitmap>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, String>, ImageBitmap>?): Boolean = size > 12
    }

    @Synchronized
    fun get(baseRes: Int, paintId: String): ImageBitmap? = map[baseRes to paintId]

    @Synchronized
    fun put(baseRes: Int, paintId: String, bmp: ImageBitmap) {
        map[baseRes to paintId] = bmp
    }
}

private fun decodePaintedCar(context: Context, @DrawableRes baseRes: Int, @DrawableRes maskRes: Int, paint: CarPaint): ImageBitmap {
    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inMutable = true }
    val base = BitmapFactory.decodeResource(context.resources, baseRes, opts)
        ?: return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
    val rgb = paint.paintRgb
    if (rgb != null) {
        val maskOpts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val mask = BitmapFactory.decodeResource(context.resources, maskRes, maskOpts)
        if (mask != null) {
            val w = base.width
            val h = base.height
            val pixels = IntArray(w * h)
            val scaledMask = if (mask.width == w && mask.height == h) mask else Bitmap.createScaledBitmap(mask, w, h, true)
            val maskPixels = IntArray(w * h)
            base.getPixels(pixels, 0, w, 0, 0, w, h)
            scaledMask.getPixels(maskPixels, 0, w, 0, 0, w, h)
            recolorCarPixels(pixels, maskPixels, rgb)
            base.setPixels(pixels, 0, w, 0, 0, w, h)
            if (scaledMask !== mask) scaledMask.recycle()
            mask.recycle()
        }
    }
    return base.asImageBitmap()
}

/** Loads and caches a car model painted in [paint] off the main thread (instant on cache hit). */
@Composable
fun rememberPaintedCar(@DrawableRes baseRes: Int, @DrawableRes maskRes: Int, paint: CarPaint): ImageBitmap? {
    val context = LocalContext.current
    val cached = remember(baseRes, paint.id) { CarPaintCache.get(baseRes, paint.id) }
    val state = produceState(initialValue = cached, key1 = baseRes, key2 = maskRes, key3 = paint.id) {
        if (value == null) {
            val loaded = withContext(Dispatchers.Default) {
                CarPaintCache.get(baseRes, paint.id) ?: decodePaintedCar(context, baseRes, maskRes, paint).also {
                    CarPaintCache.put(baseRes, paint.id, it)
                }
            }
            value = loaded
        }
    }
    return state.value
}

/** Full-screen "My Car" garage sheet: live studio preview + Brand selector + Popular models + Car paint picker. */
@Composable
fun MyCarSheet(
    model: CarModel,
    paint: CarPaint,
    accent: Accent,
    onSelectModel: (CarModel) -> Unit,
    onSelectPaint: (CarPaint) -> Unit,
    onClose: () -> Unit,
) {
    var selectedBrand by remember(model) { mutableStateOf(model.brand) }
    var previewFront by remember(model) { mutableStateOf(false) }
    val hasFront = model.frontRes != null && model.frontMaskRes != null
    val showFront = previewFront && hasFront
    val previewBmp = rememberPaintedCar(
        baseRes = if (showFront) model.frontRes!! else model.rearRes,
        maskRes = if (showFront) model.frontMaskRes!! else model.rearMaskRes,
        paint = paint,
    )
    val dark = LocalPalette.current.dark

    Sheet(stringResource(R.string.my_car), onClose) {
        Row(Modifier.fillMaxSize().padding(bottom = 32.dp), Arrangement.spacedBy(32.dp)) {
            // Left: Live showroom preview of the selected car & paint
            Column(
                Modifier.width(700.dp).fillMaxHeight().card(36).padding(28.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterHorizontally,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(model.fullName, 44, bold = true)
                    Txt(stringResource(paint.nameRes), 30, Dim)
                }
                Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val cx = size.width * 0.5f
                        val glowC = Offset(cx, size.height * 0.56f)
                        val glowR = size.width * 0.48f
                        drawCircle(
                            Brush.radialGradient(
                                0f to accent.color.copy(alpha = if (dark) 0.34f else 0.16f),
                                1f to Color.Transparent,
                                center = glowC,
                                radius = glowR,
                            ),
                            glowR,
                            glowC,
                        )
                        val shadowC = Offset(cx, size.height * 0.80f)
                        val shadowR = size.width * 0.38f
                        withTransform({ scale(1f, 0.22f, shadowC) }) {
                            drawCircle(
                                Brush.radialGradient(
                                    0f to Color.Black.copy(alpha = if (dark) 0.72f else 0.34f),
                                    1f to Color.Transparent,
                                    center = shadowC,
                                    radius = shadowR,
                                ),
                                shadowR,
                                shadowC,
                            )
                        }
                    }
                    if (previewBmp != null) {
                        Image(
                            bitmap = previewBmp,
                            contentDescription = model.fullName,
                            modifier = if (showFront) {
                                Modifier.fillMaxWidth(0.94f).aspectRatio(960f / 543f)
                            } else {
                                Modifier.fillMaxWidth(0.76f).aspectRatio(600f / 540f)
                            },
                        )
                    }
                }
                if (hasFront) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Pill(
                            text = stringResource(R.string.car_view_rear),
                            fill = if (!showFront) accent.color else Tile,
                            ink = if (!showFront) accent.on else Ink,
                        ) { previewFront = false }
                        Pill(
                            text = stringResource(R.string.car_view_front),
                            fill = if (showFront) accent.color else Tile,
                            ink = if (showFront) accent.on else Ink,
                        ) { previewFront = true }
                    }
                } else {
                    Txt(stringResource(R.string.car_rear_only_note), 24, Dim)
                }
            }

            // Right: Brand selector + Model grid + Car paint swatches
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(24.dp),
            ) {
                // 1) Brand selector
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Txt(stringResource(R.string.car_brand), 30, Dim)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        CarBrand.entries.forEach { brand ->
                            val on = brand == selectedBrand
                            Pill(
                                text = brand.label,
                                fill = if (on) accent.color else Tile,
                                ink = if (on) accent.on else Ink,
                            ) {
                                selectedBrand = brand
                                if (model.brand != brand) {
                                    onSelectModel(CarModel.byBrand(brand).first())
                                }
                            }
                        }
                    }
                }

                // 2) Popular models for selected brand (2-column grid with thumbnails)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Txt(stringResource(R.string.car_model), 30, Dim)
                    val models = CarModel.byBrand(selectedBrand)
                    models.chunked(2).forEach { rowModels ->
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                            rowModels.forEach { m ->
                                val on = m == model
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .height(126.dp)
                                        .card(26, if (on) accent.color.copy(alpha = if (dark) 0.24f else 0.14f) else Tile)
                                        .border(if (on) 3.dp else 0.dp, if (on) accent.color else Color.Transparent, RoundedCornerShape(26.dp))
                                        .tap(26) { onSelectModel(m) }
                                        .padding(horizontal = 20.dp, vertical = 12.dp),
                                    Arrangement.spacedBy(18.dp),
                                    Alignment.CenterVertically,
                                ) {
                                    Image(
                                        painter = painterResource(m.rearRes),
                                        contentDescription = m.fullName,
                                        modifier = Modifier.size(96.dp),
                                    )
                                    Column {
                                        Txt(m.brand.label, 22, Dim)
                                        Txt(m.modelName, 32, bold = true)
                                    }
                                }
                            }
                            if (rowModels.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }

                // 3) Car body paint colors (2 rows x 4 swatches)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Txt(stringResource(R.string.car_color), 30, Dim)
                    CarPaint.entries.chunked(4).forEach { rowPaints ->
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
                            rowPaints.forEach { p ->
                                val on = p == paint
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .height(122.dp)
                                        .card(24, Tile)
                                        .border(if (on) 3.dp else 0.dp, if (on) accent.color else Color.Transparent, RoundedCornerShape(24.dp))
                                        .tap(24) { onSelectPaint(p) }
                                        .padding(horizontal = 12.dp, vertical = 14.dp),
                                    Arrangement.spacedBy(10.dp),
                                    Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(p.swatch)
                                            .border(2.dp, if (dark) Color(0x44FFFFFF) else Color(0x33000000), CircleShape),
                                    )
                                    Txt(stringResource(p.nameRes), 24, if (on) Ink else Dim, bold = on)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
