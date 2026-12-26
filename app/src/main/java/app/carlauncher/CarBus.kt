package app.carlauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

/** One value that has changed. [group] is where it was seen, [name] the value itself. */
data class BusRow(val group: String, val name: String, val value: String, val before: String?, val count: Int, val at: Long)

private val CAN_APP = Regex("canbus|canbox|(^|[._])can([._]|$)|mcu|vehicle|car_?info|car_?service|(^|\\.)car(\\.|$)|tpms", RegexOption.IGNORE_CASE)
private val CAN_WORD = Regex(
    "canbus|canbox|(^|[._])can([._]|$)|mcu|vehicle|car_?info|door|trunk|tailgate|air_?con|hvac|climate|radar|revers|backcar|gear|brake|belt|steer|wheel|tpms|tyre|tire_|fuel|mileage|odometer|rpm|engine|speed|out(side)?_?temp|illumin|headlight|turn_?(light|signal|left|right)|acc_?(on|off)",
    RegexOption.IGNORE_CASE,
)
private val ACTION = Regex("[A-Za-z]\\w*(\\.\\w+)+|[A-Z][A-Z0-9_]{7,}")
private val STOCK = Regex("(android|androidx|java|javax|kotlin|kotlinx|dalvik|com\\.android|com\\.google|com\\.qualcomm|com\\.qti|org)\\..*")
private val PRIVATE = Regex(
    "serial|imei|imsi|meid|iccid|(^|[._])(mac|vin|lat|lon|lng)([._]|$)|macaddr|ssid|wifi|bluetooth|(^|[._])bt([._]|$)|phone|call|number|contact|sms|account|address|android_id|passw|token|latitude|longitude|location|plate|device_name",
    RegexOption.IGNORE_CASE,
)

fun isCanApp(pkg: String) = CAN_APP.containsMatchIn(pkg)

/** Values that say who or where the user is are never shown or saved. */
fun isPrivate(name: String) = PRIVATE.containsMatchIn(name)

/** Could this text from an app be the name of a broadcast about the car? In a CAN app any name will do. Listening for a wrong guess is harmless. */
fun maybeCarSignal(text: String, canApp: Boolean) =
    text.length in 6..120 && ACTION.matches(text) && !STOCK.matches(text) && !isPrivate(text) && ((canApp && '.' in text) || CAN_WORD.containsMatchIn(text))

/** Every text constant in a compiled Android file: names of broadcasts are written there and nowhere else. */
fun dexStrings(dex: ByteArray): Sequence<String> = sequence {
    if (dex.size < 0x70 || String(dex, 0, 4, Charsets.ISO_8859_1) != "dex\n") return@sequence
    val b = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
    val table = b.getInt(0x3C)
    for (i in 0 until b.getInt(0x38)) {
        val entry = table + i * 4
        if (entry < 0 || entry + 4 > dex.size) return@sequence
        var at = b.getInt(entry)
        if (at !in dex.indices) continue
        while (at < dex.size && dex[at] < 0) at++ // the length, one to five bytes; the last has no high bit
        val from = ++at
        while (at < dex.size && dex[at] != 0.toByte()) at++
        if (from < at && at < dex.size) yield(String(dex, from, at - from, Charsets.UTF_8))
    }
}

/** Newest first, but values that never rest (counters, clocks) go last so that a door is not buried under them. */
fun busOrder(rows: Collection<BusRow>) = rows.sortedWith(compareBy<BusRow> { it.count > 30 }.thenByDescending { it.at })

private fun show(value: Any?): String = when (value) {
    is ByteArray -> value.take(64).joinToString(" ") { "%02X".format(it) }
    is IntArray -> value.take(64).joinToString(" ")
    is Array<*> -> value.take(64).joinToString(" ")
    else -> value.toString().take(200)
}

/**
 * Looks for car data the head unit already hands out: broadcasts, settings and system properties.
 * It only listens. It never sends to, or connects to, the CAN box or the maker's services.
 */
class CarBus(private val context: Context) {
    private val handler by lazy { Handler(HandlerThread("carbus").apply { start() }.looper) }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false

    // below: only touched on the handler's thread
    private val receivers = mutableListOf<BroadcastReceiver>()
    private val seen = LinkedHashMap<String, BusRow>()
    private val log = ArrayDeque<String>()
    private var signals: Set<String>? = null
    private var known = emptyMap<String, String>()
    private var changed = false
    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    var rows by mutableStateOf(emptyList<BusRow>())
        private set

    /** The maker's apps that deal with the car; null while still searching. */
    var apps by mutableStateOf<List<String>?>(null)
        private set

    fun start() {
        running = true
        handler.post {
            if (receivers.isNotEmpty() || !running) return@post
            val names = signals ?: search() ?: return@post
            signals = names
            names.chunked(400).forEach { some -> listen(some) }
            known = values()
            note("listening for ${names.size} names")
            handler.post(tick)
        }
    }

    fun stop() {
        running = false
        handler.post {
            handler.removeCallbacks(tick)
            receivers.forEach { context.unregisterReceiver(it) }
            receivers.clear()
        }
    }

    /** What the user is doing in the car right now, to be matched with the values around it. */
    fun mark(what: String) {
        handler.post { note("=== $what ===") }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val now = values()
            now.forEach { (k, v) -> if (known[k] != v) record(k.substringBefore('/'), k.substringAfter('/'), v, known[k]) }
            known = now
            if (changed) {
                changed = false
                val list = busOrder(seen.values)
                main.post { rows = list }
            }
            handler.postDelayed(this, 1000)
        }
    }

    private fun listen(names: List<String>) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val action = i.action ?: return
                // a value of a class we do not have throws when touched; the others are still worth having
                val keys = runCatching { i.extras?.keySet()?.toList() }.getOrNull().orEmpty()
                if (keys.isEmpty()) record(action, "", "•", null, always = true)
                @Suppress("DEPRECATION") // the typed getters need to know the type, and here nobody does
                keys.forEach { k -> record(action, k, runCatching { show(i.extras?.get(k)) }.getOrDefault("?"), seen["$action/$k"]?.value) }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply { names.forEach(::addAction) }, null, handler, ContextCompat.RECEIVER_EXPORTED)
        receivers += receiver
    }

    private fun record(group: String, name: String, value: String, before: String?, always: Boolean = false) {
        if (value == before && !always) return
        val hide = isPrivate(name)
        val key = "$group/$name"
        val row = BusRow(group, name, if (hide) "•••" else value, if (hide) null else before, (seen[key]?.count ?: 0) + 1, System.currentTimeMillis())
        if (seen.size < 1000 || key in seen) seen[key] = row
        note("$group  $name  ${row.before.orEmpty()} -> ${row.value}")
        changed = true
    }

    private fun note(line: String) {
        if (log.size >= 20_000) log.removeFirst()
        log += "${clock.format(Date())}  ${line.replace('\n', ' ')}"
    }

    /** Settings and system properties, as "where/name". */
    private fun values(): Map<String, String> = buildMap {
        for (table in listOf("system", "global", "secure")) runCatching {
            context.contentResolver.query(Uri.parse("content://settings/$table"), arrayOf("name", "value"), null, null, null)?.use { c ->
                while (c.moveToNext()) put("settings $table/${c.getString(0)}", c.getString(1).orEmpty().take(200))
            }
        }
        runCatching {
            ProcessBuilder("getprop").redirectErrorStream(true).start().inputStream.bufferedReader().useLines { lines ->
                lines.forEach { l -> if (l.startsWith("[") && "]: [" in l && !l.startsWith("[cache_key.")) /* Android's own counters */ put("property/${l.substring(1).substringBefore("]: [")}", l.substringAfter("]: [").removeSuffix("]").take(200)) }
            }
        }
    }

    /** Reads the maker's own apps for names of broadcasts. Null when the page was closed meanwhile. */
    private fun search(): Set<String>? {
        val pm = context.packageManager
        val wanted = pm.getInstalledApplications(0).filter {
            it.packageName != context.packageName && (isCanApp(it.packageName) || (it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && !STOCK.matches(it.packageName)))
        }.sortedByDescending { isCanApp(it.packageName) }
        val names = LinkedHashSet<String>()
        val carApps = mutableListOf<String>()
        for (app in wanted) {
            if (!running) return null
            val own = isCanApp(app.packageName)
            val found = LinkedHashSet<String>()
            runCatching {
                ZipFile(app.sourceDir).use { zip ->
                    zip.entries().asSequence().filter { it.name.startsWith("classes") && it.name.endsWith(".dex") }.forEach { e ->
                        dexStrings(zip.getInputStream(e).use { it.readBytes() }).filterTo(found) { maybeCarSignal(it, own) }
                    }
                }
            }.onFailure { note("cannot read ${app.packageName}: $it") }
            if (own || found.isNotEmpty()) {
                carApps += app.packageName
                describe(app, found)
            }
            names += found
        }
        main.post { apps = carApps }
        return names.take(6000).toSet()
    }

    /** For the file: which doors into this app exist, so that a later version knows what it could use. */
    private fun describe(app: ApplicationInfo, found: Set<String>) {
        note("app ${app.packageName}  ${found.size} names")
        @Suppress("DEPRECATION")
        runCatching {
            val p = context.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or PackageManager.GET_RECEIVERS)
            p.services.orEmpty().filter { it.exported }.forEach { note("  service ${it.name}  needs ${it.permission}") }
            p.receivers.orEmpty().filter { it.exported }.forEach { note("  receiver ${it.name}  needs ${it.permission}") }
            p.providers.orEmpty().filter { it.exported }.forEach { note("  provider ${it.authority}  needs ${it.readPermission}") }
        }
        found.forEach { note("  name $it") }
    }

    /** Hands the finished text file to [done] on the main thread: its place, or null when it could not be written. */
    fun export(done: (String?) -> Unit) {
        handler.post {
            val text = buildString {
                appendLine("CarLauncher ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}")
                appendLine("automotive: ${context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)}")
                appendLine("ports: ${File("/dev").list().orEmpty().filter { it.startsWith("tty") || it.startsWith("can") }.sorted()}")
                appendLine("\n# now")
                known.filterKeys { k -> k.substringAfter('/').let { CAN_WORD.containsMatchIn(it) && !isPrivate(it) } }.toSortedMap().forEach { (k, v) -> appendLine("$k = $v") }
                appendLine("\n# log")
                log.forEach { appendLine(it) }
            }
            val name = "canbus-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".txt"
            val place = runCatching { context.saveToDownloads(name, "text/plain", text.toByteArray()) }.getOrNull()
            main.post { done(place) }
        }
    }
}
