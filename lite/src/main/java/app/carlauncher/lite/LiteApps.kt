package app.carlauncher.lite

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator

/** Metadata only (no eager bitmap!) so holding 100+ installed apps uses < 30 KB RAM. */
data class LiteAppEntry(val label: String, val component: String) {
    val pkg: String get() = component.substringBefore('/')
}

data class LiteSlot(val id: String, val name: String?, val nameRes: Int, val packages: List<String>, val labels: List<String>)

val SLOT_YT_MUSIC = LiteSlot("ytmusic", "YT Music", 0, listOf("com.google.android.apps.youtube.music", "com.vanced.android.apps.youtube.music", "app.revanced.android.apps.youtube.music"), listOf("yt music", "youtube music"))
val SLOT_YOUTUBE = LiteSlot("youtube", "YouTube", 0, listOf("com.google.android.youtube"), listOf("youtube"))
val SLOT_PHONE_LINK = LiteSlot("link", "Phone Link", 0, emptyList(), listOf("phone link", "phonelink"))
val SLOT_CAMERA_360 = LiteSlot("avm", null, R.string.avm, emptyList(), listOf("avm", "360"))
val SLOT_PHONE = LiteSlot("phone", null, R.string.phone, emptyList(), listOf("bt phone", "bluetooth phone", "bluetooth", "phone", "โทรศัพท์", "บลูทูธ"))
val SLOT_RADIO = LiteSlot("radio", null, R.string.radio, emptyList(), listOf("radio", "fm radio", "fm", "วิทยุ"))
val SLOT_UNIT_SETTINGS = LiteSlot("unit", null, R.string.unit_settings, emptyList(), listOf("car settings", "settings", "การตั้งค่า", "ตั้งค่า"))
val LITE_SLOTS = listOf(SLOT_YT_MUSIC, SLOT_YOUTUBE, SLOT_PHONE_LINK, SLOT_CAMERA_360, SLOT_PHONE, SLOT_RADIO, SLOT_UNIT_SETTINGS)

fun resolveLiteSlot(slot: LiteSlot, chosen: String?, apps: List<LiteAppEntry>): LiteAppEntry? {
    chosen?.let { c -> apps.firstOrNull { it.component == c }?.let { return it } }
    slot.packages.forEach { p -> apps.firstOrNull { it.pkg == p }?.let { return it } }
    fun norm(a: LiteAppEntry) = a.label.trim().lowercase()
    slot.labels.forEach { l -> apps.firstOrNull { norm(it) == l }?.let { return it } }
    return null
}

/**
 * Bounded 3 MB LruCache of 72x72 app icons loaded lazily on demand.
 * Automatically evicted in onTrimMemory() so background RAM stays minimal.
 */
object LiteIconCache {
    private val cache = object : LruCache<String, Bitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(component: String): Bitmap? = cache.get(component)

    suspend fun load(context: Context, component: String, sizePx: Int = 72): Bitmap? {
        cache.get(component)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val cn = ComponentName.unflattenFromString(component) ?: return@runCatching null
                val d = context.packageManager.getActivityIcon(cn)
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                d.setBounds(0, 0, sizePx, sizePx)
                d.draw(c)
                cache.put(component, bmp)
                bmp
            }.getOrNull()
        }
    }

    fun clear() = cache.evictAll()
}

suspend fun loadLiteApps(context: Context): List<LiteAppEntry> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val collator = Collator.getInstance()
    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.packageName != context.packageName }
        .map {
            val label = it.loadLabel(pm).toString()
            val component = ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString()
            LiteAppEntry(label, component)
        }
        .distinctBy { it.component }
        .sortedWith { a, b -> collator.compare(a.label, b.label) }
}

fun Context.openLiteApp(app: LiteAppEntry) = tryStartLite(
    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName.unflattenFromString(app.component))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
)

fun Context.openLiteDialer() = tryStartLite(Intent(Intent.ACTION_DIAL))
fun Context.openLiteAndroidSettings() = tryStartLite(Intent(Settings.ACTION_SETTINGS))

fun Context.openLiteMaps() {
    val maps = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
    tryStartLite(maps ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")))
}

fun Context.tryStartLite(vararg options: Intent) {
    for (intent in options) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    Toast.makeText(this, R.string.not_found, Toast.LENGTH_SHORT).show()
}
