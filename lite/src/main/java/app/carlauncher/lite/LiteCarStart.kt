package app.carlauncher.lite

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

fun Context.isLiteHome(): Boolean =
    packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName == packageName

class LiteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = LiteCarStart.check(c, "screen on")
        }, IntentFilter(Intent.ACTION_SCREEN_ON))
        LiteCarStart.check(this, "process")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            LiteTileStore.trimMemory()
            LiteIconCache.clear()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        LiteTileStore.trimMemory()
        LiteIconCache.clear()
    }
}

class LiteBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LiteCarStart.check(context, "boot completed")
}

private const val SPD_PACKAGE = "com.spd.carinfo"
private const val SPD_GET_INT = 9
private const val SPD_REVERSE = 140011

/** Checks SPD head unit reverse-gear status so auto-home never covers the reverse camera. */
private class LiteCarData(private val context: Context) {
    @Volatile private var service: IBinder? = null
    @Volatile private var bound = false
    @Volatile private var askedAt = 0L

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { service = binder }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    val pending get() = bound && service == null && SystemClock.elapsedRealtime() - askedAt < 8_000L

    fun connect() {
        askedAt = SystemClock.elapsedRealtime()
        if (!bound) bound = runCatching { context.bindService(Intent("$SPD_PACKAGE.service").setPackage(SPD_PACKAGE), connection, 0) }.getOrDefault(false)
    }

    fun disconnect() {
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        service = null
    }

    fun reversing(): Boolean {
        val binder = service ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken("$SPD_PACKAGE.ICarInfoAidlInterface")
            data.writeInt(SPD_REVERSE)
            data.writeInt(0)
            binder.transact(SPD_GET_INT, data, reply, 0) && reply.run { readException(); readInt() != 0 }
        } catch (_: Exception) {
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}

object LiteCarStart {
    private val handler by lazy { Handler(HandlerThread("lite_carstart").apply { start() }.looper) }
    private var busy = false

    @Volatile private var inFrontSince = 0L
    @Volatile private var touched = false

    private fun id(context: Context): String {
        val boot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        } else 0
        return "$boot/${Settings.System.getString(context.contentResolver, "SPD_ACC_OFF_TIME").orEmpty()}"
    }

    fun front(context: Context, isUp: Boolean) {
        inFrontSince = if (isUp) SystemClock.elapsedRealtime() else 0L
        if (isUp) check(context, "front")
    }

    fun touched() { touched = true }

    fun check(context: Context, why: String) {
        val app = context.applicationContext
        handler.post {
            if (busy || isDone(app)) return@post
            log("car started ($why)")
            if (!app.isLiteHome()) return@post done(app, "not home")
            if (!Settings.canDrawOverlays(app)) return@post done(app, "no overlay perm")
            busy = true
            touched = false
            watch(app, LiteCarData(app).apply { connect() }, tries = 0, covered = 0, wasUp = false)
        }
    }

    private fun watch(app: Context, car: LiteCarData, tries: Int, covered: Int, wasUp: Boolean) {
        fun next(wait: Long, t: Int = tries, c: Int = covered, up: Boolean = wasUp) =
            handler.postDelayed({ watch(app, car, t, c, up) }, wait)
        fun end(line: String) { done(app, line); car.disconnect(); busy = false }

        val since = inFrontSince
        val now = SystemClock.elapsedRealtime()
        when {
            since > 0 && (touched || (now - since > 8_000 && now > 60_000)) -> end("up")
            since > 0 -> next(1_000, up = true)
            wasUp && covered >= 2 -> end("covered")
            tries >= 8 -> end("gave up")
            app.getSystemService(PowerManager::class.java)?.isInteractive == false -> next(2_000)
            car.pending -> next(300)
            car.reversing() -> next(2_000)
            else -> {
                runCatching {
                    app.startActivity(Intent(app, LiteMainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                next(2_500, t = tries + 1, c = if (wasUp) covered + 1 else covered, up = false)
            }
        }
    }

    private fun isDone(app: Context) = prefs(app).getString("done", null) == id(app)
    private fun done(app: Context, line: String) {
        if (isDone(app)) return
        prefs(app).edit().putString("done", id(app)).apply()
        log(line)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("lite_start", Context.MODE_PRIVATE)
    private fun log(line: String) { Log.i("LiteCarStart", line) }
}
