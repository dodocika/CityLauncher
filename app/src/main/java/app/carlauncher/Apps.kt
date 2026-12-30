package app.carlauncher

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator

/** [source] is the APK path. It changes when the app is updated, which is when its icon may change. */
data class AppEntry(val label: String, val component: String, val icon: ImageBitmap? = null, val source: String = "") {
    val pkg get() = component.substringBefore('/')
}

/** A dock button: known package names first, then the app names a head unit is likely to use. */
data class Slot(val id: String, val name: String?, val nameRes: Int, val packages: List<String>, val labels: List<String>)

val SPOTIFY = Slot("spotify", "Spotify", 0, listOf("com.spotify.music"), listOf("spotify"))
val YT_MUSIC = Slot("ytmusic", "YT Music", 0, listOf("com.google.android.apps.youtube.music", "com.vanced.android.apps.youtube.music", "app.revanced.android.apps.youtube.music"), listOf("yt music", "youtube music"))
val YOUTUBE = Slot("youtube", "YouTube", 0, listOf("com.google.android.youtube"), listOf("youtube"))
val PHONE_LINK = Slot("link", "Phone Link", 0, emptyList(), listOf("phone link", "phonelink"))
val CAMERA_360 = Slot("avm", null, R.string.avm, emptyList(), listOf("avm", "360"))
val PHONE = Slot("phone", null, R.string.phone, emptyList(), listOf("bt phone", "bluetooth phone", "bluetooth", "phone", "โทรศัพท์", "บลูทูธ"))
val RADIO = Slot("radio", null, R.string.radio, emptyList(), listOf("radio", "fm radio", "fm", "วิทยุ"))
val UNIT_SETTINGS = Slot("unit", null, R.string.unit_settings, emptyList(), listOf("car settings", "settings", "การตั้งค่า", "ตั้งค่า"))
val SLOTS = listOf(YT_MUSIC, YOUTUBE, PHONE_LINK, CAMERA_360, PHONE, RADIO, UNIT_SETTINGS)

/** The user's pick wins, then package, then an exact name. No looser guess: "Phone Link" is not the phone. */
fun resolve(slot: Slot, chosen: String?, apps: List<AppEntry>): AppEntry? {
    chosen?.let { c -> apps.firstOrNull { it.component == c }?.let { return it } }
    slot.packages.forEach { p -> apps.firstOrNull { it.pkg == p }?.let { return it } }
    fun norm(a: AppEntry) = a.label.trim().lowercase()
    slot.labels.forEach { l -> apps.firstOrNull { norm(it) == l }?.let { return it } }
    return null
}

/** Entries in [known] that have not changed are reused, so coming back to Home draws no icons again. A missing icon is retried. */
suspend fun loadApps(context: Context, known: List<AppEntry>): List<AppEntry> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val collator = Collator.getInstance()
    val old = known.associateBy { it.component }
    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.packageName != context.packageName }
        .map {
            val label = it.loadLabel(pm).toString()
            val component = ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString()
            val source = it.activityInfo.applicationInfo.sourceDir.orEmpty()
            old[component]?.takeIf { o -> o.icon != null && o.label == label && o.source == source } ?: AppEntry(
                label, component,
                // one broken icon must not empty the whole drawer
                icon = runCatching { it.loadIcon(pm).toBitmap(144, 144).asImageBitmap() }.getOrNull(),
                source = source,
            )
        }
        .distinctBy { it.component }
        .sortedWith { a, b -> collator.compare(a.label, b.label) }
}

fun Context.open(app: AppEntry) = tryStart(
    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName.unflattenFromString(app.component))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
)

fun Context.openDialer() = tryStart(Intent(Intent.ACTION_DIAL))
fun Context.openAndroidSettings() = tryStart(Intent(Settings.ACTION_SETTINGS))

fun Context.openMaps() {
    val maps = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
    tryStart(maps ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")))
}

/**
 * Experimental: asks Android to open Google Maps inside [bounds] as a freeform window.
 * Works on head units that allow freeform windows; falls back cleanly to standard launch otherwise.
 */
fun Context.openMapsInBounds(bounds: Rect) {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N || bounds.isEmpty) return openMaps()
    fun mapsIntent() = (packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q="))).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
    }
    // 1) Try with WINDOWING_MODE_FREEFORM (5) + launchBounds
    val freeform = ActivityOptions.makeBasic().setLaunchBounds(bounds)
    val setMode = runCatching {
        ActivityOptions::class.java.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
            .invoke(freeform, 5)
        true
    }.getOrDefault(false)
    if (setMode) {
        try {
            startActivity(mapsIntent(), freeform.toBundle())
            return
        } catch (_: Exception) {
        }
    }
    // 2) Fallback: public SDK launchBounds only
    try {
        startActivity(mapsIntent(), ActivityOptions.makeBasic().setLaunchBounds(bounds).toBundle())
        return
    } catch (_: Exception) {
    }
    // 3) Final fallback: normal full-screen launch
    openMaps()
}

fun Context.tryStart(vararg options: Intent) {
    for (intent in options) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) { // some vendor apps are not exported
        }
    }
    Toast.makeText(this, R.string.not_found, Toast.LENGTH_SHORT).show()
}
