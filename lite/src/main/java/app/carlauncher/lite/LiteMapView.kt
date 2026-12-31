package app.carlauncher.lite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

private const val TILE_SIZE_PX = 256
private const val MAX_MEM_CACHE_BYTES = 6 * 1024 * 1024 // Strict 6 MB RAM cap (~48 RGB_565 tiles)
private const val MAX_DISK_CACHE_BYTES = 15L * 1024L * 1024L // 15 MB disk cache

/** Pure Web Mercator projection: converts (lat, lon, zoom) to fractional tile coordinates (x, y). */
fun latLonToTileXY(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
    val clampedLat = lat.coerceIn(-85.0511, 85.0511)
    val n = 2.0.pow(zoom)
    val x = (lon + 180.0) / 360.0 * n
    val latRad = Math.toRadians(clampedLat)
    val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
    return x to y
}

/** Builds a clean CartoDB 2D raster tile URL (Voyager for Light, Dark Matter for Dark). */
fun buildLiteTileUrl(dark: Boolean, z: Int, x: Int, y: Int): String {
    val sub = arrayOf("a", "b", "c", "d")[((x + y) and 3)]
    val style = if (dark) "dark_all" else "rastertiles/voyager"
    return "https://$sub.basemaps.cartocdn.com/$style/$z/$x/$y.png"
}

/**
 * Bounded in-memory (6 MB RGB_565) + disk (15 MB) tile store for 2GB RAM head units.
 * Zero OpenGL / native heap usage; trims all in-memory tiles immediately on background.
 */
object LiteTileStore {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(3)
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private var diskDir: File? = null
    private var lastPruneMs = 0L

    private val memCache = object : LruCache<String, Bitmap>(MAX_MEM_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun init(context: Context) {
        if (diskDir == null) {
            diskDir = File(context.applicationContext.cacheDir, "lite_map_tiles").apply { mkdirs() }
        }
    }

    fun trimMemory() {
        memCache.evictAll()
    }

    fun clearAll(context: Context) {
        memCache.evictAll()
        val dir = diskDir ?: File(context.applicationContext.cacheDir, "lite_map_tiles")
        runCatching {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    fun diskCacheBytes(context: Context): Long {
        val dir = diskDir ?: File(context.applicationContext.cacheDir, "lite_map_tiles")
        return dir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    fun getOrFetch(dark: Boolean, z: Int, x: Int, y: Int, onReady: () -> Unit): Bitmap? {
        val prefix = if (dark) "d" else "l"
        val key = "${prefix}_${z}_${x}_${y}"
        memCache.get(key)?.let { bmp ->
            if (!bmp.isRecycled) return bmp
            memCache.remove(key)
        }
        if (!inFlight.add(key)) return null

        executor.execute {
            try {
                val bmp = loadFromDiskOrNetwork(dark, key, z, x, y)
                if (bmp != null) {
                    memCache.put(key, bmp)
                    mainHandler.post(onReady)
                }
            } finally {
                inFlight.remove(key)
            }
        }
        return null
    }

    private fun loadFromDiskOrNetwork(dark: Boolean, key: String, z: Int, x: Int, y: Int): Bitmap? {
        val file = diskDir?.let { File(it, "$key.png") }
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        if (file != null && file.exists() && file.length() > 100L) {
            file.setLastModified(System.currentTimeMillis())
            val cached = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
            if (cached != null) return cached
            runCatching { file.delete() }
        }

        val urls = listOf(
            buildLiteTileUrl(dark, z, x, y),
            "https://tile.openstreetmap.org/$z/$x/$y.png",
        )
        for (url in urls) {
            val bytes = downloadBytes(url) ?: continue
            val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
            if (bmp != null) {
                if (file != null) {
                    runCatching {
                        file.writeBytes(bytes)
                        pruneDiskIfNeeded()
                    }
                }
                return bmp
            }
        }
        return null
    }

    private fun downloadBytes(url: String): ByteArray? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", "CityLauncherLite/1.0 (Android Car Launcher)")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun pruneDiskIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - lastPruneMs < 60_000L) return
        lastPruneMs = now
        val dir = diskDir ?: return
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_CACHE_BYTES) return
        files.sortBy { it.lastModified() }
        val target = (MAX_DISK_CACHE_BYTES * 0.75).toLong()
        for (f in files) {
            if (total <= target) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }
}

/**
 * Pure 2D Android Canvas tile map view designed for 2GB RAM head units.
 * Zero 60fps loop: redraws ONLY when GPS fix arrives, tiles decode, or theme/zoom changes.
 */
class LiteMapView(context: Context) : View(context) {
    private var lat: Double = 13.7563 // Default Bangkok before first GPS fix
    private var lon: Double = 100.5018
    private var hasGpsFix: Boolean = false
    private var bearingDeg: Float? = null
    private var zoom: Int = 15
    private var darkMode: Boolean = true
    private var accentColor: Int = 0xFF22C55E.toInt()
    private var cameras: List<LiteSpeedCamera> = emptyList()
    private var showCameras: Boolean = true
    private var active: Boolean = true

    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val gridPaint = Paint().apply { strokeWidth = 1f }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val camFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF6D00.toInt() }
    private val camRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val tileRect = RectF()
    private val arrowPath = Path()

    init {
        LiteTileStore.init(context)
    }

    fun setActive(isActive: Boolean) {
        active = isActive
        if (active) invalidate()
    }

    fun updateState(
        lat: Double?,
        lon: Double?,
        bearing: Float?,
        zoom: Int,
        dark: Boolean,
        accent: Int,
        cameras: List<LiteSpeedCamera>,
        showCameras: Boolean,
    ) {
        var dirty = false
        if (lat != null && lon != null) {
            if (!hasGpsFix || kotlin.math.abs(this.lat - lat) > 1e-6 || kotlin.math.abs(this.lon - lon) > 1e-6) {
                this.lat = lat
                this.lon = lon
                hasGpsFix = true
                dirty = true
            }
        }
        val bChanged = (this.bearingDeg == null) != (bearing == null) ||
            (bearing != null && this.bearingDeg != null && kotlin.math.abs(bearing - this.bearingDeg!!) >= 3f)
        if (bChanged) {
            this.bearingDeg = bearing
            dirty = true
        }
        val clampedZoom = zoom.coerceIn(11, 18)
        if (this.zoom != clampedZoom) {
            this.zoom = clampedZoom
            dirty = true
        }
        if (this.darkMode != dark) {
            this.darkMode = dark
            dirty = true
        }
        if (this.accentColor != accent) {
            this.accentColor = accent
            dirty = true
        }
        if (this.showCameras != showCameras || this.cameras !== cameras) {
            this.showCameras = showCameras
            this.cameras = cameras
            dirty = true
        }
        if (dirty && active) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Base map backdrop (matches Carto Dark Matter / Voyager)
        canvas.drawColor(if (darkMode) 0xFF141820.toInt() else 0xFFE6ECF2.toInt())

        // Draw lightweight placeholder grid
        val tileDrawPx = (TILE_SIZE_PX * (resources.displayMetrics.density.coerceIn(1f, 1.8f))).coerceIn(256f, 384f)
        gridPaint.color = if (darkMode) 0x16FFFFFF else 0x14000000

        val (cxTile, cyTile) = latLonToTileXY(lat, lon, zoom)
        val centerX = w * 0.5f
        val centerY = h * 0.52f
        val maxTile = 1 shl zoom

        val leftTile = floor(cxTile - centerX / tileDrawPx).toInt()
        val rightTile = floor(cxTile + (w - centerX) / tileDrawPx).toInt()
        val topTile = floor(cyTile - centerY / tileDrawPx).toInt()
        val bottomTile = floor(cyTile + (h - centerY) / tileDrawPx).toInt()

        for (ty in topTile..bottomTile) {
            if (ty < 0 || ty >= maxTile) continue
            val py = centerY + ((ty - cyTile) * tileDrawPx).toFloat()
            for (tx in leftTile..rightTile) {
                val wrappedX = ((tx % maxTile) + maxTile) % maxTile
                val px = centerX + ((tx - cxTile) * tileDrawPx).toFloat()
                tileRect.set(px, py, px + tileDrawPx + 0.5f, py + tileDrawPx + 0.5f)
                val bmp = if (active) {
                    LiteTileStore.getOrFetch(darkMode, zoom, wrappedX, ty) { invalidate() }
                } else null
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, null, tileRect, tilePaint)
                } else {
                    canvas.drawRect(tileRect, gridPaint)
                }
            }
        }

        // Draw lightweight speed camera markers inside the visible viewport
        if (showCameras && cameras.isNotEmpty() && zoom >= 12) {
            val camR = (w * 0.0085f).coerceIn(6f, 11f)
            camRingPaint.strokeWidth = (camR * 0.34f).coerceAtLeast(2f)
            for (cam in cameras) {
                val (kx, ky) = latLonToTileXY(cam.lat, cam.lon, zoom)
                val sx = centerX + ((kx - cxTile) * tileDrawPx).toFloat()
                val sy = centerY + ((ky - cyTile) * tileDrawPx).toFloat()
                if (sx < -camR * 2 || sx > w + camR * 2 || sy < -camR * 2 || sy > h + camR * 2) continue
                canvas.drawCircle(sx, sy, camR, camFillPaint)
                canvas.drawCircle(sx, sy, camR, camRingPaint)
            }
        }

        // Draw user position marker (rotating navigation arrow when moving, or crisp puck when parked)
        val r = (minOf(w, h) * 0.042f).coerceIn(16f, 28f)
        haloPaint.color = (accentColor and 0x00FFFFFF) or 0x3A000000
        canvas.drawCircle(centerX, centerY, r * 1.65f, haloPaint)

        markerFillPaint.color = accentColor
        markerStrokePaint.strokeWidth = (r * 0.18f).coerceAtLeast(3f)

        val brg = bearingDeg
        if (hasGpsFix && brg != null) {
            canvas.save()
            canvas.translate(centerX, centerY)
            canvas.rotate(brg)
            arrowPath.reset()
            arrowPath.moveTo(0f, -r * 1.15f)
            arrowPath.lineTo(r * 0.88f, r * 0.92f)
            arrowPath.lineTo(0f, r * 0.42f)
            arrowPath.lineTo(-r * 0.88f, r * 0.92f)
            arrowPath.close()
            canvas.drawPath(arrowPath, markerFillPaint)
            canvas.drawPath(arrowPath, markerStrokePaint)
            canvas.restore()
        } else {
            canvas.drawCircle(centerX, centerY, r * 0.68f, markerFillPaint)
            canvas.drawCircle(centerX, centerY, r * 0.68f, markerStrokePaint)
        }
    }
}
